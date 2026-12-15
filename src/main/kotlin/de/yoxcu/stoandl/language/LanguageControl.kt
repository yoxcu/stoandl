package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.util.connectedDevice
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.UserFacingError
import io.rebble.libpebblecommon.connection.endpointmanager.InstalledLanguagePack
import io.rebble.libpebblecommon.connection.endpointmanager.LanguagePackInstallState
import io.rebble.libpebblecommon.connection.endpointmanager.WatchLanguagePack
import io.rebble.libpebblecommon.packets.MAX_LANGUAGE_PACKS
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.files.Path
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val log = KotlinLogging.logger {}

/**
 * Language-pack install for the connected watch. Three entry points, mirroring [FirmwareControl]:
 *
 *  - **Sideload** ([sideload]) — install a `.pbl` already on disk. Offline, always available.
 *  - **Catalog** ([list]) — show the packs the bundled [LanguagePackCatalog] offers for this watch's
 *    board, flagging the one currently installed. Offline, unless `language.download` is on: then the
 *    published PebbleOS translations ([PublishedLanguagePacks], cached) are merged in.
 *  - **Install** ([install], [add]) — auto-pick a pack for a locale/name/id, download it and install. Opt-in
 *    egress (gated by `language.download`), since it fetches from Rebble's CDN / GitHub. A pack the catalog
 *    names a checksum for (every published one, and the bundled ones the manifest's `legacyLanguages` carry)
 *    is downloaded here and checked against its size and SHA-256 before libpebble3 installs it.
 *
 * libpebble3's `ConnectedPebbleDevice.installLanguagePack(...)` does the real work — for a URL it
 * downloads first, then PutBytes-transfers the file and tells the watch to install it. Firmware that
 * keeps several packs (`SupportsMultipleLanguagePacks`, PebbleOS 4.42) adds it to a free slot of
 * [MAX_LANGUAGE_PACKS] and switches to it, except an English font pack ([isEnglishFontPack]: characters for
 * another script, no translation) and an [add], which leave the watch's language as it is; older firmware
 * replaces its one pack, font pack or not, which then is the watch's language. On the former the packs
 * on the watch are managed here too: [packs] lists them, [use] picks the watch's language among them and
 * built-in English, [remove] frees a slot. [update] replaces a pack with a newer one ([LanguageAutoUpdate]).
 * The transfer runs asynchronously; callers poll [status] to follow it. Every method returns a
 * status-prefixed string (`ok:` / `error:` / `notready:` / …) so the CLI renders the real outcome.
 */
class LanguageControl internal constructor(
    private val libPebbleRef: AtomicReference<LibPebble?>,
    /** Runs the two followers behind [attempt]; started with the first install. */
    private val scope: CoroutineScope,
    /** The daemon's **live** config (a getter over the reloaded-on-write `ConfigStore`), so toggling
     *  `language.download` from the GUI/CLI applies at once rather than only after a restart. */
    private val configOf: () -> StoandlConfig,
    /** The published translations, merged in while `language.download` is on (a test's own, offline). */
    private val published: PublishedLanguagePacks = PublishedLanguagePacks(),
    /** The fonts-only slots this daemon filled, which the watch lists without a locale. */
    private val fontSlots: LanguageFontSlots = LanguageFontSlots(),
    /** Fetches and checks a pack that names its checksum (a test's own, offline). */
    private val download: (LanguagePack) -> File = { PublishedLanguagePacks.downloadVerified(it) },
) {
    private val config: StoandlConfig get() = configOf()
    private val bundled by lazy { LanguagePackCatalog.load() }

    /** The bundled catalog, with the published packs merged in while `language.download` is on (which may
     *  fetch the manifest: up to 10 s, at most every [PublishedLanguagePacks.TTL_MS]). */
    private fun catalog(): LanguagePackCatalog =
        bundled.withPublished(if (config.languageDownload) published.packs() else emptyList())

    /**
     * The last install this daemon started, and how it ended. libpebble3 keeps only the active language
     * now (`Idle.activeLanguage`, upstream dropped `previousError`/`successfullyInstalledLanguage`) and
     * reports a failure as a [UserFacingError.FailedToInstallLanguagePack] that names no watch, so the
     * `done:`/`failed:` outcome is ours. Only stoandl starts installs, so a failure is this attempt's.
     * [ran]: its watch was seen installing; [activated]: whether the watch's language was this pack
     * once it was idle again (libpebble3 sets the pack's name on success and keeps the previous one when
     * the install failed or the added pack wasn't switched to), so a failure whose report was lost (the
     * error stream drops events when a subscriber lags) still isn't taken for `done:`.
     * [isoLocal]: the catalog pack's locale (null for a sideload), which [list] shows as installed before
     * the watch reconnects (libpebble3's `WatchInfo` is a connect-time snapshot), and [version] its version
     * (null for a sideload), which [installedPack] reports with it. Cleared once its watch's
     * connection ends, as libpebble3's own state is.
     * [fetching]: a pack with a checksum this daemon downloads and checks before handing it to libpebble3
     * (whose state stays idle meanwhile); [startedAtMs] is then the handover.
     * [activate]: whether the install switches the watch to the pack; false for a pack added beside the
     * watch's language (a font pack or an [add], on firmware that keeps several), which is `done:` once its
     * watch is idle again without a failure. [fontSlot]: such a font pack, whose slot is recorded afterwards.
     */
    private data class Attempt(
        val deviceId: String,
        val name: String,
        val isoLocal: String?,
        val startedAtMs: Long,
        val version: Int? = null,
        val ran: Boolean = false,
        val failure: String? = null,
        val activated: Boolean? = null,
        val fetching: Boolean = false,
        val activate: Boolean = true,
        val fontSlot: PendingFontSlot? = null,
    ) {
        /** libpebble3 started it (or is about to) but no `watches` snapshot shows that yet. */
        fun justStarted(now: Long) = fetching || (!ran && failure == null && now - startedAtMs < START_GRACE_MS)
    }
    private val attempt = MutableStateFlow<Attempt?>(null)

    /** A font pack being added: the slots taken before it ([occupied]), so the new one can be told after, and
     *  what to record for it. */
    private data class PendingFontSlot(val occupied: Set<Int>, val slot: LanguageFontSlots.Slot)

    /** The watch's language as [use] or [remove] last left it on [deviceId] (null [locale]: built-in
     *  English); [list] shows it until the watch reconnects. Cleared with the connection, like [attempt]. */
    private data class Chosen(val deviceId: String, val locale: String?)
    private val chosen = MutableStateFlow<Chosen?>(null)
    private val following = AtomicBoolean(false)

    /** Start [dev]'s install of [name] through [start], recording it as the current [attempt]; a status
     *  string when it can't start. One at a time: libpebble3 drops an install asked for while one runs. */
    @Synchronized
    private fun begin(
        dev: ConnectedPebbleDevice, name: String, isoLocal: String?, version: Int? = null, fetching: Boolean = false,
        activate: Boolean = true, fontSlot: LanguageFontSlots.Slot? = null, start: (Attempt) -> Unit,
    ): String? {
        busy(dev)?.let { return it }
        val occupied = when (val c = addCheck(dev, isoLocal)) {
            is AddCheck.Refused -> return c.status
            is AddCheck.Fits -> c.occupied
        }
        follow()
        val a = Attempt(
            dev.identifier.asString, name, isoLocal, System.currentTimeMillis(), version, fetching = fetching, activate = activate,
            fontSlot = fontSlot?.let { PendingFontSlot(occupied.orEmpty(), it) },
        )
        attempt.value = a
        start(a)
        return null
    }

    /** Whether [a] is still the attempt [started] began, waiting for its download. */
    private fun fetchingFor(started: Attempt, a: Attempt?) =
        a != null && a.deviceId == started.deviceId && a.startedAtMs == started.startedAtMs && a.fetching

    /** The checked file of [pack] for [started], or null after ending [started] as `failed:`. */
    private fun fetch(pack: LanguagePack, started: Attempt): File? = try {
        download(pack)
    } catch (e: Exception) {
        log.warn { "Language pack ${pack.displayName()}: ${e.message}" }
        attempt.update { a -> if (fetchingFor(started, a)) a!!.copy(fetching = false, failure = e.message ?: "download failed") else a }
        null
    }

    /** Hand [started] over to libpebble3: the attempt as handed, or null when it is no longer the current one
     *  (its watch disconnected). */
    private fun handOver(started: Attempt): Attempt? {
        var handed: Attempt? = null
        attempt.update { a ->
            if (fetchingFor(started, a)) a!!.copy(fetching = false, startedAtMs = System.currentTimeMillis()).also { handed = it } else a
        }
        return handed
    }

    /**
     * Download [pack] for [dev] and check it ([PublishedLanguagePacks.downloadVerified]), then hand the file to
     * libpebble3; a failure ends [started] as `failed:` and installs nothing. Nothing is installed either when
     * [started] is no longer the current attempt by then (its watch disconnected).
     */
    private fun fetchThenInstall(dev: ConnectedPebbleDevice, pack: LanguagePack, started: Attempt) {
        scope.launch(Dispatchers.IO) {
            val file = fetch(pack, started) ?: return@launch
            // Not handed (superseded): the file stays, the pack's next install reuses it.
            if (handOver(started) != null) dev.installLanguagePack(Path(file.path), pack.displayName(), started.activate)
        }
    }

    /** Whether [dev] installs a pack now (or one was just started), for [LanguageAutoUpdate]. */
    internal fun installing(dev: ConnectedPebbleDevice): Boolean = busy(dev) != null

    /** `busy:` while [dev] installs a pack (or one was just started), else null. */
    private fun busy(dev: ConnectedPebbleDevice): String? {
        val running = dev.languagePackInstallState.takeIf { it !is LanguagePackInstallState.Idle }
            ?.let { libPebbleName(it) }
            ?: attempt.value?.takeIf { it.deviceId == dev.identifier.asString && it.justStarted(System.currentTimeMillis()) }?.name
            ?: return null
        return "busy:The watch is installing $running; wait for it to finish ('stoandl language status')"
    }

    private fun libPebbleName(st: LanguagePackInstallState): String = when (st) {
        is LanguagePackInstallState.Downloading -> st.language
        is LanguagePackInstallState.Installing -> st.language
        is LanguagePackInstallState.Idle -> ""
    }

    /** Whether [dev]'s firmware keeps several packs (it adds an install to a free slot). */
    private fun multiPack(dev: ConnectedPebbleDevice) = ProtocolCapsFlag.SupportsMultipleLanguagePacks in dev.watchInfo.capabilities

    private sealed interface AddCheck {
        data class Refused(val status: String) : AddCheck
        /** It fits; [occupied]: the slots taken now, null on firmware with one pack. */
        data class Fits(val occupied: Set<Int>?) : AddCheck
    }

    /**
     * Whether a pack (of [isoLocal], null when unknown: a sideload) can be added to [dev]. Only firmware that
     * keeps several packs can refuse: libpebble3 would fail the install once the slots are full, and a locale
     * already there would take a second slot (upstream's picker leaves installed locales out), a font pack this
     * daemon added ([LanguageFontSlots]) included.
     */
    private fun addCheck(dev: ConnectedPebbleDevice, isoLocal: String?): AddCheck {
        if (!multiPack(dev)) return AddCheck.Fits(null)
        val onWatch = try {
            onWatch(dev, watchCall { dev.listLanguagePacks() })
        } catch (e: Exception) {
            log.warn(e) { "listLanguagePacks failed" }
            return AddCheck.Refused("error:Couldn't read the language packs on the watch: ${e.message ?: e::class.simpleName}")
        }
        if (onWatch.packs.size >= MAX_LANGUAGE_PACKS) {
            return AddCheck.Refused("error:All $MAX_LANGUAGE_PACKS language-pack slots on the watch are in use; remove one first " +
                "('stoandl language installed', then 'stoandl language remove <slot>')")
        }
        val same = isoLocal?.let { loc -> onWatch.located().firstOrNull { sameLocale(it.locale, loc) } }
        if (same != null) {
            return AddCheck.Refused("error:${same.name} (${same.locale}) is already on the watch, in slot ${same.slot}; to replace it, " +
                "remove it first ('stoandl language remove ${same.slot}')")
        }
        return AddCheck.Fits(onWatch.packs.map { it.slot }.toSet())
    }

    /**
     * The packs on a watch: [packs] as it lists them, but a fonts-only slot this daemon added named by its
     * [LanguageFontSlots] record (the firmware lists one without a locale); [raw] as listed, which a remove or
     * switch must send (the firmware checks the locale and version it names); [recorded]: those named slots.
     */
    private class OnWatch(val raw: List<WatchLanguagePack>, val packs: List<WatchLanguagePack>, val recorded: Set<Int>) {
        /** The packs whose locale is known: the translations and the recorded font packs. */
        fun located() = packs.filter { it.hasTranslation || it.slot in recorded }
        fun raw(p: WatchLanguagePack) = raw.first { it.slot == p.slot }
    }

    private fun onWatch(dev: ConnectedPebbleDevice, raw: List<WatchLanguagePack>): OnWatch {
        val slots = fontSlots.reconcile(dev.serial, raw)
        val packs = raw.map { p ->
            slots[p.slot]?.takeIf { !p.hasTranslation }?.let { p.copy(locale = it.locale, name = it.name, version = it.version) } ?: p
        }
        return OnWatch(raw, packs, slots.keys)
    }

    /** Subscribe once, before the first install, to what [attempt] is derived from. */
    private fun follow() {
        val lp = libPebbleRef.get() ?: return
        if (!following.compareAndSet(false, true)) return
        // Unconfined: the collector runs inside libpebble3's report, which comes before it sets the
        // Idle state, so a reported failure is in [attempt] before that Idle can be read. (A report the
        // error stream dropped is caught by [Attempt.activated].)
        lp.userFacingErrors
            .filterIsInstance<UserFacingError.FailedToInstallLanguagePack>()
            .onEach { e -> attempt.update { it?.copy(failure = e.message) } }
            .launchIn(scope + Dispatchers.Unconfined)
        lp.watches
            .onEach { devs ->
                val connected = devs.filterIsInstance<ConnectedPebbleDevice>()
                chosen.update { c -> c?.takeIf { connected.any { it.identifier.asString == c.deviceId } } }
                while (true) {
                    val a = attempt.value ?: break
                    val dev = connected.firstOrNull { it.identifier.asString == a.deviceId }
                    val st = dev?.languagePackInstallState
                    val next = when {
                        dev == null -> null  // its connection ended: a new one starts from a plain idle
                        !a.ran && st !is LanguagePackInstallState.Idle -> a.copy(ran = true)
                        // The end, kept: a later `use` changes the watch's language, not this outcome.
                        a.ran && a.activated == null && st is LanguagePackInstallState.Idle ->
                            a.copy(activated = st.activeLanguage == a.name)
                        else -> a
                    }
                    if (!attempt.compareAndSet(a, next)) continue
                    if (dev != null && next != null && a.activated == null && next.activated != null) ended(dev, next)
                    break
                }
            }
            .launchIn(scope)
    }

    /** [a] just ended on [dev]: a font pack that went in gets its slot recorded. */
    private fun ended(dev: ConnectedPebbleDevice, a: Attempt) {
        val font = a.fontSlot ?: return
        if (a.failure != null) return
        scope.launch(Dispatchers.IO) {
            val added = try {
                withTimeout(WATCH_CALL_TIMEOUT) { dev.listLanguagePacks() }
                    .filter { it.slot !in font.occupied && it.readable && !it.hasTranslation }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                log.warn(e) { "listLanguagePacks after adding ${a.name} failed; its slot stays unnamed" }
                return@launch
            }
            val slot = added.singleOrNull()?.slot ?: run {
                log.warn { "Can't tell the slot ${a.name} went into (new fonts-only slots: ${added.map { it.slot }}); it stays unnamed" }
                return@launch
            }
            fontSlots.record(dev.serial, slot, font.slot)
            log.info { "Language font pack ${a.name} is in slot $slot" }
        }
    }

    /** Language packs need a *normal* connection ([ConnectedPebbleDevice]); a recovery-mode watch
     *  (firmware-only) can't take one. */
    private fun device(): ConnectedPebbleDevice? = libPebbleRef.connectedDevice()

    /** Install a local `.pbl` at [path] (absolute — the daemon's cwd differs from the CLI's). */
    fun sideload(path: String): String {
        val dev = device() ?: return "notready:No watch connected"
        val file = File(path)
        if (!file.isFile) return "error:No such file: $path"
        if (!file.name.endsWith(".pbl")) return "error:Not a language pack (expected a .pbl): ${file.name}"
        return try {
            begin(dev, file.name, isoLocal = null) { dev.installLanguagePack(Path(path), file.name) }
                ?: "ok:Installing ${file.name}"
        } catch (e: Exception) {
            log.warn(e) { "installLanguagePack($path) failed" }
            "error:${e.message ?: "language pack install failed"}"
        }
    }

    /**
     * List the catalog packs available for the connected watch's board, best-match-for-the-system-
     * locale first. Each record is tab-separated:
     * `id \t isoLocal \t displayName \t installed(yes|no) \t source(rebble|github|pebbleos) \t slot \t
     * kind(translation|fonts)` (pebbleos: a published PebbleOS translation, listed only while `language.download`
     * is on; slot: on firmware that keeps several packs, the slot holding this locale (a translation, or a font
     * pack this daemon added), the active one of two, else empty; fonts: an English font pack,
     * [isEnglishFontPack]). Locales compare as [sameLocale] does, so a client needs no locale rule of its own.
     * Returns an empty list when no watch is connected or the catalog is empty (the CLI explains).
     */
    fun list(): List<String> {
        val dev = device() ?: return emptyList()
        // Match on locale only — the watch's languageVersion rarely equals the catalog's newest pack
        // version, so requiring both would wrongly flag the installed language as "not installed".
        val installedLocale = installedLocale(dev)
        val onWatch = locatedOnWatch(dev)
        return catalog().forWatch(dev.watchInfo.platform, systemLocale()).map { pack ->
            val isInstalled = installedLocale != null && sameLocale(installedLocale, pack.isoLocal)
            // A locale in two slots (a sideload adds one beside it): the active one, else the first.
            val slot = onWatch.filter { sameLocale(it.locale, pack.isoLocal) }
                .let { same -> same.firstOrNull { it.isActive } ?: same.firstOrNull() }?.slot
            val source = when {
                pack.published -> "pebbleos"
                pack.file.startsWith("https://binaries.rebble.io") -> "rebble"
                else -> "github"
            }
            listOf(
                pack.id,
                pack.isoLocal,
                pack.displayName(),
                if (isInstalled) "yes" else "no",
                source,
                slot?.toString().orEmpty(),
                if (isEnglishFontPack(pack.isoLocal)) "fonts" else "translation",
            ).joinToString("\t")
        }
    }

    /** The packs on [dev] whose locale is known, for [list]'s slot column: none on firmware that keeps one pack,
     *  while an install runs (the watch answers after it) or when the watch doesn't answer. */
    private fun locatedOnWatch(dev: ConnectedPebbleDevice): List<WatchLanguagePack> {
        if (!multiPack(dev) || busy(dev) != null) return emptyList()
        return try {
            onWatch(dev, watchCall { dev.listLanguagePacks() }).located()
        } catch (e: Exception) {
            log.warn(e) { "listLanguagePacks failed" }
            emptyList()
        }
    }

    /** The catalog's packs for [dev], best first, as [list] and [install] see them (for [LanguageAutoUpdate]). */
    internal fun packsFor(dev: ConnectedPebbleDevice): List<LanguagePack> =
        catalog().forWatch(dev.watchInfo.platform, systemLocale())

    /**
     * Auto-pick a pack for [query] (an ISO locale like `de_DE`/`de`, a language name like `German`,
     * or a catalog id), download it and install it. A blank [query] uses the daemon's system locale.
     * Opt-in egress: returns `disabled:` unless `language.download = true`. Other returns:
     * `ok:<displayName>` once kicked off (poll [status]), `notfound:`, `notready:`, `busy:` (an install
     * runs), or `error:` (also: every slot in use, or the locale already on the watch). On firmware that keeps
     * several packs an English font pack is added beside the watch's language; on older firmware it replaces
     * the one pack and is the watch's language from then on.
     */
    fun install(query: String?): String = install(query, add = false)

    /**
     * [install] without switching: add the pack [query] names to a free slot and leave the watch's language as
     * it is (`stoandl language use` switches later). `unavailable:` on firmware with one pack, whose install
     * replaces it; otherwise [install]'s returns.
     */
    fun add(query: String): String = install(query, add = true)

    private fun install(query: String?, add: Boolean): String {
        if (!config.languageDownload) return DISABLED
        val dev = device() ?: return "notready:No watch connected"
        val multi = multiPack(dev)
        if (add && !multi) {
            return "unavailable:This watch's firmware holds one language pack, which an install replaces and switches " +
                "to ('stoandl language install'); adding one beside it needs PebbleOS 4.42 or later"
        }
        val wanted = query?.trim().orEmpty().ifEmpty { systemLocale() }
        val candidates = catalog().forWatch(dev.watchInfo.platform, systemLocale())
        if (candidates.isEmpty()) {
            return "notfound:No language packs for this watch's board (${dev.watchInfo.platform.languagePackBoard()})"
        }
        val pack = pick(candidates, wanted)
            ?: return "notfound:No language pack matching '$wanted' for this watch " +
                "(try 'stoandl language list')"
        // A font pack adds characters, not a language: on firmware that keeps several it goes beside the
        // watch's language (as upstream's picker installs one), and its slot is recorded once it is in.
        val fonts = multi && isEnglishFontPack(pack.isoLocal)
        val activate = !(multi && (add || fonts))
        return try {
            // The target locale lets `list` reflect it once the (async) install completes, without
            // waiting for a reconnect; installedLocale() gates it on the outcome.
            begin(
                dev, pack.displayName(), pack.isoLocal, pack.version, fetching = pack.sha256 != null, activate = activate,
                fontSlot = if (fonts) LanguageFontSlots.Slot(pack.isoLocal, pack.localName.ifBlank { pack.name }, pack.version) else null,
            ) { a ->
                if (a.fetching) fetchThenInstall(dev, pack, a) else dev.installLanguagePack(pack.file, pack.displayName(), activate)
            } ?: "ok:${pack.displayName()}"
        } catch (e: Exception) {
            log.warn(e) { "installLanguagePack(${pack.file}) failed" }
            "error:${e.message ?: "language pack install failed"}"
        }
    }

    /**
     * Replace [old] on [dev] with [pack] (one that names its checksum: a published pack), for
     * [LanguageAutoUpdate]; [old] null: firmware with one pack, whose install replaces it. It runs as an install
     * does ([attempt], `busy:`, `LanguageProgress`) but without [addCheck]'s same-locale refusal: [pack] is
     * downloaded and checked first, then installed into a free slot (the watch's language when [old] was) and
     * [old] removed by its slot once the watch is idle again; with every slot in use [old] goes first
     * ([languageUpdatePlan]). Waits up to [UPDATE_TIMEOUT] for the install, or until the watch disconnects.
     * Returns null once [pack] is in and [old] gone, else why not.
     */
    internal suspend fun update(dev: ConnectedPebbleDevice, pack: LanguagePack, old: WatchLanguagePack?): String? {
        val plan = old?.let { languageUpdatePlan(withTimeout(WATCH_CALL_TIMEOUT) { dev.listLanguagePacks() }.size, it) }
        val activate = plan?.activate ?: true
        val started = synchronized(this) {
            busy(dev)?.let { return it.substringAfter(':') }
            follow()
            Attempt(
                dev.identifier.asString, pack.displayName(), pack.isoLocal, System.currentTimeMillis(), pack.version,
                fetching = true, activate = activate,
            )
                .also { attempt.value = it }
        }
        val (handed, file) = try {
            val file = withContext(Dispatchers.IO) { fetch(pack, started) } ?: return "couldn't download ${pack.displayName()}"
            if (old != null && plan?.removeFirst == true) {
                log.warn {
                    "All $MAX_LANGUAGE_PACKS language-pack slots are in use: removing ${old.name} (slot ${old.slot}) before " +
                        "installing ${pack.displayName()}; if that install fails, the watch " +
                        (if (old.isActive) "is left on English" else "keeps its language without ${old.name}")
                }
                if (!withTimeout(WATCH_CALL_TIMEOUT) { dev.removeLanguagePack(old) }) {
                    return "the watch didn't remove ${old.name} to make room".also { fail(started, it) }
                }
            }
            (handOver(started) ?: return "its watch disconnected") to file
        } finally {
            // Cancelled or thrown before the handover: no attempt may stay "downloading" (busy) for good.
            attempt.update { a -> if (fetchingFor(started, a)) a!!.copy(fetching = false, failure = "stopped") else a }
        }
        dev.installLanguagePack(Path(file.path), pack.displayName(), activate)
        fun mine(a: Attempt?) = a != null && a.deviceId == handed.deviceId && a.startedAtMs == handed.startedAtMs
        val end = withTimeoutOrNull(UPDATE_TIMEOUT) { attempt.first { !mine(it) || it!!.failure != null || it.activated != null } }
        when {
            end == null -> return "the watch didn't finish installing ${pack.displayName()} within $UPDATE_TIMEOUT"
            !mine(end) -> return "its watch disconnected"
            end.failure != null -> return end.failure
            activate && end.activated != true -> return "${pack.displayName()} isn't the watch's language after the install"
        }
        if (old == null || plan?.removeFirst == true) return null
        val stale = withTimeout(WATCH_CALL_TIMEOUT) { dev.listLanguagePacks() }
            .firstOrNull { it.slot == old.slot && it.hasTranslation && sameLocale(it.locale, old.locale) && it.version == old.version }
            ?: return null
        return if (withTimeout(WATCH_CALL_TIMEOUT) { dev.removeLanguagePack(stale) }) null
        else "the watch didn't remove the old ${old.name} from slot ${old.slot}"
    }

    /** End [a] (still the current attempt) as `failed:` [why]. */
    private fun fail(a: Attempt, why: String) =
        attempt.update { c -> if (c != null && c.deviceId == a.deviceId && c.startedAtMs == a.startedAtMs) c.copy(fetching = false, failure = why) else c }

    /**
     * Current language-pack install state of the connected watch, as a status-prefixed string:
     * `idle:`, `downloading:<name>`, `installing:<percent>`, `done:<name>` (just finished), or
     * `failed:<reason>`; `notready:` when no watch is connected.
     */
    fun status(): String {
        val dev = device() ?: return "notready:No watch connected"
        return statusString(dev, attempt.value)
    }

    /** [a] when it is [dev]'s, ended (its watch is idle again) and made its pack the watch's language; else
     *  null. A pack added beside the language (a font pack, an [add]) never is. */
    private fun succeeded(dev: ConnectedPebbleDevice, a: Attempt?): Attempt? =
        a?.takeIf { it.deviceId == dev.identifier.asString && it.ran && it.failure == null && it.activate }
            ?.takeIf { activated(dev, it) == true }

    /** Whether the ended [a] left [dev] on its pack (null while [dev] isn't idle): kept once the follower saw
     *  the end, else read off the Idle state now. */
    private fun activated(dev: ConnectedPebbleDevice, a: Attempt): Boolean? {
        val st = dev.languagePackInstallState as? LanguagePackInstallState.Idle ?: return null
        return a.activated ?: (st.activeLanguage == a.name)
    }

    /** Map [dev]'s [LanguagePackInstallState] and the [attempt] to the status-prefixed string (shared
     *  by [status] and [statusFlow]). For `Installing` it samples the current percentage; [statusFlow]
     *  re-emits live. */
    private fun statusString(dev: ConnectedPebbleDevice, a: Attempt?): String = when (val st = dev.languagePackInstallState) {
        is LanguagePackInstallState.Idle -> {
            val mine = a?.takeIf { it.deviceId == dev.identifier.asString }
            when {
                mine == null -> "idle:"
                mine.failure != null -> "failed:${mine.failure}"
                mine.fetching -> "downloading:${mine.name}"
                !mine.ran -> "idle:"
                !mine.activate -> "done:${mine.name} added (" +
                    (if (isEnglishFontPack(mine.isoLocal.orEmpty())) "characters only; " else "") + "the watch's language is unchanged)"
                // Only firmware with one pack switches to a font pack: say what became of the language.
                activated(dev, mine) == true -> "done:${mine.name}" + if (isEnglishFontPack(mine.isoLocal.orEmpty())) {
                    " (this watch holds one language pack: it replaced it, and the watch's language is English with its characters)"
                } else ""
                else -> "failed:${mine.name} isn't the watch's language after the install " +
                    "(the watch is on ${st.activeLanguage ?: "its previous language"}; see 'stoandl language installed')"
            }
        }
        is LanguagePackInstallState.Downloading -> "downloading:${st.language}"
        is LanguagePackInstallState.Installing ->
            "installing:${(st.progress.value * 100).toInt().coerceIn(0, 100)}"
    }

    /**
     * Reactive [status]: the same status-prefixed strings as a Flow that emits on every change — phase
     * transitions AND each install percentage tick (the % is in a nested `Installing.progress:
     * StateFlow<Float>` the outer flow doesn't re-surface, so we [flatMapLatest] into it). Drives the
     * `LanguageProgress` D-Bus signal. Filters [ConnectedPebbleDevice] — like [device], a recovery-mode
     * watch can't install a language pack — and emits `notready:` when none is connected.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun statusFlow(): Flow<String> {
        val lp = libPebbleRef.get() ?: return flowOf("notready:")
        return lp.watches
            .map { devs -> devs.filterIsInstance<ConnectedPebbleDevice>().firstOrNull() }
            .distinctUntilChanged { a, b -> a === b }
            // The outcome (done/failed) lives in [attempt], so re-evaluate when it changes too.
            .combine(attempt) { dev, a -> dev to a }
            .flatMapLatest { (dev, a) ->
                if (dev == null) return@flatMapLatest flowOf("notready:")
                when (val st = dev.languagePackInstallState) {
                    is LanguagePackInstallState.Installing ->
                        st.progress.map { "installing:${(it * 100).toInt().coerceIn(0, 100)}" }
                    else -> flowOf(statusString(dev, a))
                }
            }
            .distinctUntilChanged()
    }

    /**
     * Resolve [query] against [candidates] (already board-filtered): an exact catalog id wins, then
     * an exact ISO-locale match, then a same-language (first two chars) match, then a name substring.
     * Within a tie the highest pack [version] is chosen.
     */
    private fun pick(candidates: List<LanguagePack>, query: String): LanguagePack? {
        candidates.firstOrNull { it.id.equals(query, ignoreCase = true) }?.let { return it }
        val byBest = { sel: (LanguagePack) -> Boolean ->
            candidates.filter(sel).maxByOrNull { it.version }
        }
        return byBest { sameLocale(it.isoLocal, query) }
            ?: byBest { it.isoLocal.take(2).equals(query.take(2), ignoreCase = true) }
            ?: byBest { it.name.contains(query, ignoreCase = true) || it.localName.contains(query, ignoreCase = true) }
    }

    /**
     * The locale currently installed on [dev]. libpebble3's `WatchInfo` is captured once at connect
     * and never re-queried, so right after an install it still reports the old language until the watch
     * reconnects. To avoid that lag we prefer the locale of a catalog pack we installed on this
     * connection — but only once it finished without a failure (so a failed/in-flight install doesn't
     * show as installed) — then the language [use] or [remove] left it on. A reconnect clears both, so we
     * fall back to the now-correct connect-time snapshot.
     */
    private fun installedLocale(dev: ConnectedPebbleDevice): String? {
        succeeded(dev, attempt.value)?.let { return it.isoLocal ?: dev.installedLanguagePack?.isoLocal }
        chosen.value?.takeIf { it.deviceId == dev.identifier.asString }?.let { return it.locale }
        return dev.installedLanguagePack?.isoLocal
    }

    /**
     * The pack on [dev] when its firmware keeps one, for [LanguageAutoUpdate]. Corrected as [installedLocale]
     * is: the catalog pack an install of this daemon made the watch's language on this connection, else
     * libpebble3's connect-time snapshot, which an install doesn't change. Null when there is none, or when it
     * isn't known: an install on this connection that was a sideload or didn't end in a switch to its pack
     * (the latest one is all [attempt] keeps, so an earlier success may lie behind it).
     */
    internal fun installedPack(dev: ConnectedPebbleDevice): InstalledLanguagePack? {
        val a = attempt.value?.takeIf { it.deviceId == dev.identifier.asString } ?: return dev.installedLanguagePack
        val locale = succeeded(dev, a)?.isoLocal ?: return null
        return a.version?.let { InstalledLanguagePack(locale, it) }
    }

    // ---- the packs on the watch (firmware that keeps several) -------------------------------------

    /**
     * The language packs on the connected watch, one tab-separated record per line after `ok:`:
     * `slot \t locale \t name \t version \t active(yes|no) \t kind(translation|fonts|unreadable)` (no
     * pack active: built-in English). `notready:`, `unavailable:` (firmware with one pack, which an
     * install replaces), `busy:` (an install runs) or `error:`.
     */
    fun packs(): String {
        val dev = device() ?: return "notready:No watch connected"
        packsRefusal(dev)?.let { return it }
        return try {
            "ok:" + onWatch(dev, watchCall { dev.listLanguagePacks() }).packs.joinToString("\n") { p ->
                listOf(
                    p.slot.toString(), p.locale, p.name, p.version.toString(), if (p.isActive) "yes" else "no",
                    when {
                        p.hasTranslation -> "translation"
                        p.readable -> "fonts"
                        else -> "unreadable"
                    },
                ).joinToString("\t")
            }
        } catch (e: Exception) {
            log.warn(e) { "listLanguagePacks failed" }
            "error:Couldn't read the language packs on the watch: ${e.message ?: e::class.simpleName}"
        }
    }

    /**
     * Make [query] the watch's language: a pack on the watch by slot, locale or name, or `english` (the
     * built-in language; the packs stay). `ok:<message>`, `notfound:`, `ambiguous:`, `failed:` (the watch
     * refused), `notready:`, `unavailable:`, `busy:` or `error:`.
     */
    fun use(query: String): String {
        val dev = device() ?: return "notready:No watch connected"
        packsRefusal(dev)?.let { return it }
        return try {
            val english = query.trim().equals(ENGLISH, ignoreCase = true)
            val onWatch = if (english) null else onWatch(dev, watchCall { dev.listLanguagePacks() })
            val pack = if (onWatch == null) null else when (val m = matchPack(onWatch.packs, query)) {
                is PackMatch.Found -> m.pack
                is PackMatch.Refused -> return m.status
            }
            if (pack != null && !pack.hasTranslation) {
                return "error:Slot ${pack.slot} holds fonts only, no translation to switch to"
            }
            val label = pack?.name ?: "English"
            if (!watchCall { dev.setActiveLanguage(pack?.let { onWatch?.raw(it) }) }) return "failed:The watch didn't switch to $label"
            settled(dev, pack?.locale)
            "ok:The watch's language is $label"
        } catch (e: Exception) {
            log.warn(e) { "setActiveLanguage($query) failed" }
            "error:${e.message ?: "couldn't change the watch's language"}"
        }
    }

    /**
     * Remove a pack from the watch by slot, locale or name; removing the active one switches the watch to
     * English. Same returns as [use].
     */
    fun remove(query: String): String {
        val dev = device() ?: return "notready:No watch connected"
        packsRefusal(dev)?.let { return it }
        return try {
            val onWatch = onWatch(dev, watchCall { dev.listLanguagePacks() })
            val pack = when (val m = matchPack(onWatch.packs, query)) {
                is PackMatch.Found -> m.pack
                is PackMatch.Refused -> return m.status
            }
            // The pack as the watch listed it: the firmware checks the locale and version a remove names.
            if (!watchCall { dev.removeLanguagePack(onWatch.raw(pack)) }) return "failed:The watch didn't remove ${pack.name}"
            fontSlots.forget(dev.serial, pack.slot)
            if (pack.isActive) settled(dev, locale = null)
            "ok:Removed ${pack.name} from slot ${pack.slot}" + if (pack.isActive) "; the watch's language is English" else ""
        } catch (e: Exception) {
            log.warn(e) { "removeLanguagePack($query) failed" }
            "error:${e.message ?: "couldn't remove the language pack"}"
        }
    }

    /** Why [packs], [use] or [remove] can't run on [dev] now, or null. */
    private fun packsRefusal(dev: ConnectedPebbleDevice): String? {
        if (!multiPack(dev)) {
            return "unavailable:This watch's firmware holds one language pack; installing another replaces it " +
                "(several packs need PebbleOS 4.42 or later)"
        }
        return busy(dev)
    }

    /** After a [use] or [remove] that changed the language: [list] shows [locale], and the last install's
     *  `done:` (about the language before) gives way to `idle:`. */
    private fun settled(dev: ConnectedPebbleDevice, locale: String?) {
        follow()
        chosen.value = Chosen(dev.identifier.asString, locale)
        attempt.update { a -> a?.takeUnless { it.deviceId == dev.identifier.asString } }
    }

    private fun <T> watchCall(call: suspend () -> T): T = runBlocking { withTimeout(WATCH_CALL_TIMEOUT) { call() } }

    /** The daemon's locale as an `xx_YY` tag (e.g. `de_DE`), matching the catalog's `ISOLocal`. */
    private fun systemLocale(): String {
        val l = Locale.getDefault()
        return if (l.country.isNotEmpty()) "${l.language}_${l.country}" else l.language
    }

    companion object {
        /** How long a call to the watch (list, switch, remove) may take; libpebble3 waits 5 s per answer. */
        private val WATCH_CALL_TIMEOUT = 15.seconds
        /** How long [update] waits for its install to end. */
        private val UPDATE_TIMEOUT = 5.minutes
        /** How long after an install starts the watches snapshot may still show the watch idle. */
        private const val START_GRACE_MS = 5_000L
        /** [use]'s word for the watch's built-in language. */
        const val ENGLISH = "english"
        private const val DISABLED =
            "disabled:Language-pack download is off (set language.download = true in stoandl.conf). " +
                "Local 'stoandl language sideload <file.pbl>' always works."
    }
}

/** How [LanguageControl.update] replaces a pack on firmware that keeps several: into a free slot, the old one
 *  removed after, unless all [MAX_LANGUAGE_PACKS] are in use ([removeFirst]); the new pack is the watch's
 *  language when the old one was ([activate]). */
internal data class LanguageUpdatePlan(val removeFirst: Boolean, val activate: Boolean)

/** The [LanguageUpdatePlan] for replacing [old] on a watch with [slotsInUse] slots taken. */
internal fun languageUpdatePlan(slotsInUse: Int, old: WatchLanguagePack) =
    LanguageUpdatePlan(removeFirst = slotsInUse >= MAX_LANGUAGE_PACKS, activate = old.isActive)

internal sealed interface PackMatch {
    data class Found(val pack: WatchLanguagePack) : PackMatch
    /** `notfound:` or `ambiguous:`. */
    data class Refused(val status: String) : PackMatch
}

/** One locale as upstream compares a pack on the watch with the catalog ([canonicalLocale]): `de-DE`, `de_de`
 *  and `de_DE`, and also a Rebble pack's `bg` and the published `bg_BG`. */
internal fun sameLocale(a: String, b: String) = canonicalLocale(a) == canonicalLocale(b)

/**
 * The pack among [packs] that [query] names: its slot number, its locale, its name, or a unique part of its
 * name, in that order.
 */
internal fun matchPack(packs: List<WatchLanguagePack>, query: String): PackMatch {
    val q = query.trim()
    if (q.isEmpty()) return PackMatch.Refused("notfound:Name a pack by slot, locale or name ('stoandl language installed')")
    fun pick(found: List<WatchLanguagePack>): PackMatch? = when (found.size) {
        0 -> null
        1 -> PackMatch.Found(found.single())
        else -> PackMatch.Refused("ambiguous:'$q' matches slots ${found.joinToString(", ") { "${it.slot} (${it.name})" }}; name one by its slot")
    }
    return q.toIntOrNull()?.let { slot -> pick(packs.filter { it.slot == slot }) }
        ?: pick(packs.filter { sameLocale(it.locale, q) })
        ?: pick(packs.filter { it.name.equals(q, ignoreCase = true) })
        ?: pick(packs.filter { it.name.contains(q, ignoreCase = true) })
        ?: PackMatch.Refused("notfound:No language pack '$q' on the watch ('stoandl language installed' lists them)")
}
