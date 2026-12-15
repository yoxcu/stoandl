package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.power.delayUntilWallClock
import de.yoxcu.stoandl.power.delayWallClock
import de.yoxcu.stoandl.util.CacheDirs
import de.yoxcu.stoandl.util.LenientJson
import de.yoxcu.stoandl.util.writeTextAtomic
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.connection.endpointmanager.WatchLanguagePack
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val log = KotlinLogging.logger {}

/**
 * `language.auto_update`: a watch's language packs follow the published PebbleOS translations
 * ([PublishedLanguagePacks]), as the official app does since upstream 6a274a85. One job per connected watch
 * waits [START_DELAY] (wall clock, so a firmware update that wants PutBytes starts first), then checks at most
 * once per [INTERVAL] per watch while it stays connected. A check replaces each pack the catalog has a
 * different published version of ([languagePackUpdate]) through [LanguageControl.update]: on firmware with one
 * pack the installed one ([LanguageControl.installedPack]: libpebble3's connect-time snapshot, corrected for an
 * install on this connection), on firmware that keeps several every translation slot, keeping the active one
 * active (a font pack added beside the language is left as it is).
 * Each (watch, locale, version) is tried once ([LanguageAutoUpdateLog], written before the install), so a
 * manifest whose version the pack doesn't report can't reinstall on every check.
 *
 * Needs `language.download` (the manifest and the pack come from github.com); nothing runs during a firmware
 * install or another language install. A check skipped while either key is off waits for both to be on (no
 * restart, no wakeup meanwhile); one skipped for an install is tried again after [BUSY_RETRY]. A success is
 * said once on the desktop ([notifyDesktop]).
 */
internal class LanguageAutoUpdate(
    private val watches: Flow<List<PebbleDevice>>,
    private val control: LanguageControl,
    /** The daemon's live config (`ConfigStore.updates`). */
    private val config: StateFlow<StoandlConfig>,
    /** The resume signal behind the wall-clock waits (`SleepGuard.resumed`). */
    private val wakeups: () -> Flow<Unit>,
    private val notifyDesktop: (summary: String, body: String) -> Unit,
    private val tried: LanguageAutoUpdateLog = LanguageAutoUpdateLog(),
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** When each watch (serial) was last checked, for [INTERVAL] across reconnects. */
    private val checkedAtMs = ConcurrentHashMap<String, Long>()

    fun start(scope: CoroutineScope): Job = scope.launch {
        val jobs = HashMap<String, Job>()
        watches.collect { devices ->
            val connected = devices.filterIsInstance<ConnectedPebbleDevice>().associateBy { it.identifier.asString }
            (jobs.keys - connected.keys).forEach { jobs.remove(it)?.cancel() }
            connected.forEach { (id, dev) -> if (id !in jobs) jobs[id] = launch { follow(id, dev.serial) } }
        }
    }

    /** The job of the watch [id] while it is connected. */
    private suspend fun follow(id: String, serial: String) {
        delayWallClock(START_DELAY, wakeups())
        while (true) {
            checkedAtMs[serial]?.let { delayUntilWallClock(it + INTERVAL.inWholeMilliseconds, wakeups()) }
            val dev = watches.first().firstOrNull { it.identifier.asString == id } as? ConnectedPebbleDevice ?: return
            val ran = try {
                check(dev)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn(e) { "Language pack auto-update failed" }
                true
            }
            when {
                ran -> checkedAtMs[serial] = nowMs()
                !enabled(config.value) -> config.first { enabled(it) }
                else -> delayWallClock(BUSY_RETRY, wakeups())
            }
        }
    }

    /** Check [dev] once; false when it was skipped ([autoUpdateSkip]). */
    internal suspend fun check(dev: ConnectedPebbleDevice): Boolean {
        autoUpdateSkip(config.value, dev.firmwareUpdateState, control.installing(dev))?.let {
            log.debug { "Language pack auto-update skipped: $it" }
            return false
        }
        val available = withContext(Dispatchers.IO) { control.packsFor(dev) }
        fun updateFor(locale: String, version: Int) = languagePackUpdate(available, locale, version)
            ?.takeIf { tried.add(dev.serial, it.isoLocal, it.version) }
        if (ProtocolCapsFlag.SupportsMultipleLanguagePacks !in dev.watchInfo.capabilities) {
            val installed = control.installedPack(dev) ?: return true
            val update = updateFor(installed.isoLocal, installed.version) ?: return true
            apply(dev, update, installed.isoLocal, installed.version, null)
            return true
        }
        val slots = withTimeout(WATCH_CALL_TIMEOUT) { dev.listLanguagePacks() }.filter { it.hasTranslation }
        for (old in slots) {
            val update = updateFor(old.locale, old.version) ?: continue
            // Stop at a failure or a disconnect: the watch's packs aren't what this list says any more.
            if (!apply(dev, update, old.locale, old.version, old)) break
        }
        return true
    }

    private suspend fun apply(
        dev: ConnectedPebbleDevice, update: LanguagePack, locale: String, version: Int,
        old: WatchLanguagePack?,
    ): Boolean {
        log.info { "Auto-updating the $locale language pack v$version to ${update.displayName()}" }
        val failure = control.update(dev, update, old)
        if (failure != null) {
            log.warn { "Language pack auto-update to ${update.displayName()} failed: $failure" }
            return false
        }
        val body = "${update.name} language pack updated to v${update.version} on ${dev.displayName()}."
        log.info { body }
        notifyDesktop("Language pack updated", body)
        return true
    }

    companion object {
        /** Lets a firmware update start first after a connect: the two can't share PutBytes (upstream's 3 min). */
        val START_DELAY = 3.minutes
        val INTERVAL = 24.hours
        /** How soon a check that met a firmware or language install is tried again. */
        val BUSY_RETRY = 10.minutes
        private val WATCH_CALL_TIMEOUT = 15.seconds
    }
}

/** Whether [config] lets [LanguageAutoUpdate] check at all: `language.auto_update` and `language.download` on. */
private fun enabled(config: StoandlConfig) = config.languageAutoUpdate && config.languageDownload

/** Why an automatic language-pack check mustn't run now, or null. */
internal fun autoUpdateSkip(config: StoandlConfig, firmware: FirmwareUpdateStatus, installing: Boolean): String? = when {
    !config.languageAutoUpdate -> "language.auto_update is off"
    !config.languageDownload -> "language.download is off"
    firmware !is FirmwareUpdateStatus.NotInProgress -> "a firmware install is under way"
    installing -> "a language pack is being installed"
    else -> null
}

/**
 * The update for a pack of [locale] at [version] among [available] (a watch's catalog, best first, as
 * [LanguagePackCatalog.forWatch] orders it), or null: the first pack of the same locale ([canonicalLocale]),
 * when it is a published one ([LanguagePack.published]) of another version (upstream's `languagePackUpdate`).
 * A published pack replaces any pack of its locale, a Rebble or sideloaded community one too, whatever its
 * version (the two number theirs separately); where the bundled pack comes first (a classic watch) there is none.
 */
internal fun languagePackUpdate(available: List<LanguagePack>, locale: String, version: Int): LanguagePack? =
    available.firstOrNull { canonicalLocale(it.isoLocal) == canonicalLocale(locale) }
        ?.takeIf { it.published && it.version != version }

/**
 * The (watch serial, locale, version) updates [LanguageAutoUpdate] has tried, in
 * `~/.cache/stoandl/language-autoupdate.json`, so each is tried once even across daemon restarts.
 */
internal class LanguageAutoUpdateLog(private val file: File = File(CacheDirs.root(), "language-autoupdate.json")) {
    private var tried: MutableSet<String>? = null

    /** Note the update of watch [serial] to [locale] v[version]: false when it was tried before. */
    @Synchronized
    fun add(serial: String, locale: String, version: Int): Boolean {
        val all = tried ?: load().also { tried = it }
        if (!all.add("$serial/${canonicalLocale(locale)}/$version")) return false
        runCatching {
            file.parentFile?.mkdirs()
            file.writeTextAtomic(LenientJson.encodeToString<List<String>>(all.sorted()))
        }.onFailure { log.warn { "Couldn't keep the language auto-update log in $file: ${it.message}" } }
        return true
    }

    private fun load(): MutableSet<String> {
        val text = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() ?: return HashSet()
        return runCatching { LenientJson.decodeFromString<List<String>>(text).toHashSet() }
            .getOrElse { log.warn { "Ignoring an unreadable $file: ${it.message}" }; HashSet() }
    }
}
