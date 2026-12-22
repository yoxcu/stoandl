@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.ExperimentalUnsignedTypes::class)

package de.yoxcu.stoandl.firmware

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.pebble.isCoreDevice
import de.yoxcu.stoandl.pebble.sendWatchNotice
import de.yoxcu.stoandl.util.connectedDevice
import de.yoxcu.stoandl.util.watchesNow
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.CommonConnectedDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.PebbleIdentifier
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateErrorStarting
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateTrigger
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.connection.endpointmanager.PendingFirmwareInstalls
import io.rebble.libpebblecommon.connection.endpointmanager.isRelease
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.toKotlinLocalTime
import kotlinx.io.files.Path
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Instant

private val log = KotlinLogging.logger {}

/**
 * Firmware install for the connected watch. Two layers:
 *
 *  - **Local sideload** ([sideload]) — flash a `.pbz` already on disk. Offline, always available.
 *  - **Online update** ([check]/[update]) — resolve the firmware bundle matching the watch's board
 *    and flash it. The source is chosen by the watch's generation ([isCoreDevice]): Core devices pull
 *    from the PebbleOS GitHub releases ([GithubFirmwareSource], gated by `firmware.github`), classic /
 *    Rebble devices from cohorts.rebble.io ([CohortsFirmwareSource], gated by `firmware.cohorts`).
 *    Both are opt-in egress. [autoUpdateOrNotify] alerts when newer firmware appears — a watch notification
 *    AND a (non-bridged) host desktop notification, each with an "Update" button — or, with
 *    `firmware.auto_update`, installs a release by itself and says so once the watch runs it.
 *
 * libpebble3's [CommonConnectedDevice] (normal *or* recovery) does the real work — PutBytes transfer,
 * the FIRMWARE_START/COMPLETE handshake, and safety checks (board match, CRC, slot). The flash runs
 * asynchronously; callers observe [status] to follow progress. Every method returns a status-prefixed
 * string (`ok:` / `error:` / `notready:` / …) so the CLI can render the real outcome.
 *
 * A build the watch wouldn't boot from its other slot (a downgrade on a dual-slot watch) is libpebble3's
 * alone to finish: it reboots the watch into recovery (PRF) with nothing transferred
 * (`WaitingForReboot.viaPrf`, our `prf:`) and installs the same `.pbz` itself once the watch reconnects
 * there (upstream 5f24440b, `PendingFirmwareInstalls`). A watch that comes back on its normal firmware
 * instead ends as an `Idle` failure (our `failed:`). stoandl only reports those states and refuses a new
 * flash while one is under way ([busyReason]), so it never flashes a second time.
 *
 * An install a disconnection cuts off is libpebble3's too (the fork's `resumeSideload`): it goes on by itself
 * when the watch is back, as long as it is the same file on the same firmware; [status] says `interrupted:`
 * until then. Only an automatic one is retried from here, by [autoUpdateOrNotify] and inside its window; from
 * the watch's return until then it is `Postponed` and no longer `interrupted:`. In recovery it goes on by itself too.
 */
internal class FirmwareControl(
    private val libPebbleRef: AtomicReference<LibPebble?>,
    private val scope: CoroutineScope,
    /**
     * The daemon's **live** config — a getter over the reloaded-on-write `ConfigStore`, not a startup
     * snapshot, so a `firmware.*` change from the GUI/CLI applies at the next check instead of only
     * after a daemon restart.
     */
    private val configOf: () -> StoandlConfig,
    /**
     * Hook to post the "firmware available" alert (and the "updated" notice of an automatic install) as a
     * host *desktop* notification, in addition to the direct watch notification. It's tagged with the
     * `stoandl-desktop` app name so the passive monitor doesn't bridge it to the watch — so the alert shows
     * once on each surface, each with its own working button. Args: summary, body, and the action button
     * (its label and the callback to run when tapped), null for none. Null when no session bus is wired
     * (truly headless) — then only the watch notification is sent.
     */
    private val notifyDesktop: ((summary: String, body: String, action: Pair<String, () -> Unit>?) -> Unit)? = null,
    /** Test seam: the source for a Core (`true`) or classic watch instead of the configured ones. */
    private val sourceOverride: ((core: Boolean) -> FirmwareSource)? = null,
    /** Test seam: the clock behind [CHECK_TTL_MS], the daily throttle and `firmware.auto_update_window`. */
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** libpebble3's unfinished installs per watch: the one record of an interrupted one. */
    private val pendingInstalls: PendingFirmwareInstalls = PendingFirmwareInstalls(),
) {
    private val config: StoandlConfig get() = configOf()

    // Stateless value holders (repo/URL + a suspend resolve()), so they're rebuilt per use rather than
    // cached — that's what lets a live firmware.github_repo / firmware.cohorts_url edit take effect. The
    // answers are cached instead, under each source's cacheKey (see [resolveShared]).
    private fun sourceFor(core: Boolean): FirmwareSource = sourceOverride?.invoke(core)
        ?: if (core) GithubFirmwareSource(config.firmwareGithubRepo, config.firmwareGithubPrereleases)
        else CohortsFirmwareSource(config.firmwareCohortsUrl)

    /**
     * The check cache: what a source last answered for a board, per running firmware. A check downloads
     * the GitHub release list (megabytes before gzip) and the GUI asks on every Watch page, so
     * [check]/[update]/[autoUpdateOrNotify] share one answer for [CHECK_TTL_MS] ([ERROR_TTL_MS] for a failure)
     * and one in-flight lookup per key. The running version is part of the key, so a flash re-checks.
     */
    private data class CheckKey(val source: String, val board: String, val firmware: String)
    private class CachedCheck(val resolution: FirmwareSource.Resolution, val atMs: Long)
    private val checkLock = Mutex()
    // Written under checkLock; [status] reads it without the lock.
    private val checkCache = java.util.concurrent.ConcurrentHashMap<CheckKey, CachedCheck>()
    private val checksInFlight = HashMap<CheckKey, Deferred<FirmwareSource.Resolution>>()  // under checkLock

    /** An online update before the watch takes over: downloading, or the reason it stopped there. */
    private sealed interface Prep {
        data class Downloading(val name: String) : Prep
        data class Failed(val reason: String) : Prep
    }

    // [status] reports this while the device is still Idle; cleared once a flash starts.
    private val prep = MutableStateFlow<Prep?>(null)

    // [autoUpdateOrNotify] throttling: when we last hit the network, and the version we last notified about
    // (so a reconnect on the same day, or a second day with no new release, doesn't re-notify).
    @Volatile private var lastCheckMs = 0L
    @Volatile private var lastNotifiedVersion: String? = null

    // Guards [autoUpdateOrNotify] so overlapping connect callbacks can't both pass the throttle and run two
    // concurrent network checks (the throttle's read-then-write is otherwise racy).
    private val notifying = AtomicBoolean(false)

    /**
     * Per watch (serial), the version an automatic install last handed to libpebble3, and how often. It is the
     * "once per version and watch" rule — a watch that keeps booting its old build (libpebble3's DidNotBoot) is
     * not flashed again with the same version, only an install the link dropped is started again, up to
     * [MAX_AUTO_STARTS] times — and, once the watch reconnects running it, the "updated" notice, which removes
     * the entry. In memory: a daemon restart allows one more try.
     */
    private data class AutoTarget(val version: String, val starts: Int)
    private val autoTargets = ConcurrentHashMap<String, AutoTarget>()

    /** Outcome of an online firmware check, shared by [check]/[update]/[autoUpdateOrNotify]. */
    private sealed class CheckResult {
        /** The source for this watch is off; [hint] names the config key to enable it. */
        data class Disabled(val hint: String) : CheckResult()
        object NoWatch : CheckResult()
        data class Error(val message: String) : CheckResult()
        /** The source is reachable but ships nothing for this board. [source] is where we looked. */
        data class NoAsset(val board: String, val current: String, val source: String) : CheckResult()
        data class UpToDate(
            val board: String,
            val current: String,
            val latest: String,
            val source: String,
        ) : CheckResult()
        data class Update(
            val board: String,
            val current: String,
            val latest: String,
            val bundle: FirmwareBundle,
            val source: String,
        ) : CheckResult()
    }

    private fun device(): CommonConnectedDevice? = libPebbleRef.connectedDevice()

    /** Flash a local `.pbz` at [path]. The path must be absolute (the daemon's cwd differs from the CLI's). */
    fun sideload(path: String): String {
        val dev = device() ?: return "notready:No watch connected"
        if (!File(path).isFile) return "error:No such file: $path"
        busyReason(dev)?.let { return "busy:$it" }
        return try {
            flash(dev, path, FirmwareUpdateTrigger.Sideload)
            "ok:Flashing ${File(path).name}"
        } catch (e: Exception) {
            log.warn(e) { "sideloadFirmware($path) failed" }
            "error:${e.message ?: "sideload failed"}"
        }
    }

    /** Every flash goes through here. libpebble3 picks the route (direct, or through recovery). */
    private fun flash(dev: CommonConnectedDevice, pbz: String, trigger: FirmwareUpdateTrigger) {
        prep.value = null
        dev.sideloadFirmware(Path(pbz), trigger)
    }

    /**
     * Why [dev] can't take a new flash now, or null. libpebble3 runs one install at a time and drops a
     * second one silently, and while a downgrade goes through recovery (`viaPrf`, then the install it
     * starts itself in PRF) the latest release must not be offered: one tap would undo the downgrade.
     */
    private fun busyReason(dev: CommonConnectedDevice): String? = when (val st = dev.firmwareUpdateState) {
        is FirmwareUpdateStatus.WaitingForReboot ->
            if (st.viaPrf) "A downgrade to ${st.update.version.stringVersion} is pending: the watch installs it from recovery"
            else "The watch is rebooting to apply its new firmware"
        is FirmwareUpdateStatus.Active -> "A firmware install is already in progress"
        is FirmwareUpdateStatus.NotInProgress -> null
    }

    /** [dev]'s install that a disconnection cut off and that may still go on, or null. */
    private fun unfinishedInstall(dev: PebbleDevice): PendingFirmwareInstalls.Pending? = pendingInstalls.get(dev.identifier)
        ?.takeIf { it.reason == PendingFirmwareInstalls.Reason.Interrupted || it.reason == PendingFirmwareInstalls.Reason.Postponed }

    /** What [status] and [statusFlow] report on: the connected watch, and the version of its interrupted
     *  install; with no watch connected, that of whichever watch has one. */
    private class Seen(val dev: CommonConnectedDevice?, val interrupted: String?)

    private fun seen(devs: List<PebbleDevice>, installs: Map<PebbleIdentifier, PendingFirmwareInstalls.Pending>): Seen {
        val dev = devs.filterIsInstance<CommonConnectedDevice>().firstOrNull()
        val pending = if (installs.isEmpty()) null else (if (dev != null) listOf(dev) else devs).firstNotNullOfOrNull {
            installs[it.identifier]?.takeIf { p -> p.reason == PendingFirmwareInstalls.Reason.Interrupted }
        }
        return Seen(dev, pending?.install?.update?.version?.stringVersion)
    }

    private fun statusString(seen: Seen): String {
        val st = seen.dev?.firmwareUpdateState
            ?: return seen.interrupted?.let { "interrupted:$it" } ?: "notready:No watch connected"
        // The transfer broke, and libpebble3 waits a few seconds to see whether the link is going too (then it is
        // `interrupted:` and goes on later) before it drops the install (then this is its `failed:`). An unusable
        // file is no broken transfer, and starts no install: the record is then another one's.
        val undecided = seen.interrupted != null && (
            (st is FirmwareUpdateStatus.NotInProgress.ErrorStarting && st.error == FirmwareUpdateErrorStarting.ErrorDownloading) ||
            (st is FirmwareUpdateStatus.NotInProgress.Idle && st.lastFailure != null && prep.value == null))
        return if (undecided) "waiting:" else statusString(st)
    }

    /**
     * Current firmware-update state of the connected watch, as a status-prefixed string:
     * `idle:`, `downloading:<asset>`, `waiting:`, `inprogress:<percent>`, `reboot:` (success, watch
     * rebooting), `prf:<version>` (a downgrade: the watch is rebooting into recovery, nothing flashed
     * yet; libpebble3 installs it there), `failed:<reason>` (also a downgrade the watch dropped by coming
     * back on its normal firmware), `interrupted:<version>` (the watch disconnected before the install was
     * done; libpebble3 goes on when it is back, an automatic one waits for its window and is `idle:` from then
     * on, so a later disconnection is a plain `notready:`), or `notready:` (no
     * watch). An `idle:` reads `idle:available
     * <version>` while the check cache knows newer firmware for the watch: never a network call, so a
     * status poll can't cost egress.
     */
    fun status(): String {
        val seen = seen(libPebbleRef.get()?.watchesNow().orEmpty(), pendingInstalls.all.value)
        val s = statusString(seen)
        if (seen.dev == null || s != "idle:") return s
        return cachedUpdate(seen.dev)?.let { "idle:available $it" } ?: s
    }

    /** The newer firmware version a fresh cached check found for [dev], or null (nothing cached, up to
     *  date, the source off). Reads only the cache. */
    private fun cachedUpdate(dev: CommonConnectedDevice): String? {
        val (_, key) = checkTarget(dev) ?: return null
        val found = checkCache[key]?.takeIf { isFresh(it) }?.resolution as? FirmwareSource.Resolution.Found ?: return null
        return found.version.takeIf { needsUpdate(it, dev.watchInfo.runningFwVersion) }
    }

    /** The source that answers for [dev] and its check-cache key, or null while that source is off. */
    private fun checkTarget(dev: CommonConnectedDevice): Pair<FirmwareSource, CheckKey>? {
        val platform = dev.watchInfo.platform
        val core = platform.isCoreDevice()
        if (!(if (core) config.firmwareGithub else config.firmwareCohorts)) return null
        val source = sourceFor(core)
        val running = dev.watchInfo.runningFwVersion
        val current = running.stringVersion
        return source to CheckKey(source.cacheKey, platform.revision, if (running.isRecovery) "$current/prf" else current)
    }

    /** Map a [FirmwareUpdateStatus] to the status-prefixed string (shared by [status] and [statusFlow]).
     *  For `InProgress` it samples the current percentage; [statusFlow] re-emits live as that ticks. */
    private fun statusString(st: FirmwareUpdateStatus): String = when (st) {
        is FirmwareUpdateStatus.NotInProgress.Idle -> when (val p = prep.value) {
            is Prep.Downloading -> "downloading:${p.name}"
            is Prep.Failed -> "failed:${p.reason}"
            // Also a downgrade the watch dropped: libpebble3 says so as the reconnect's lastFailure.
            null -> st.lastFailure?.let { "failed:${it.message ?: it::class.simpleName ?: "firmware update failed"}" }
                ?: "idle:"
        }
        is FirmwareUpdateStatus.NotInProgress.ErrorStarting -> "failed:${st.error}"
        is FirmwareUpdateStatus.WaitingToStart -> "waiting:"
        is FirmwareUpdateStatus.InProgress -> "inprogress:${(st.progress.value * 100).toInt().coerceIn(0, 100)}"
        // viaPrf: rebooting into recovery with nothing flashed yet, not the success of `reboot:`.
        is FirmwareUpdateStatus.WaitingForReboot ->
            if (st.viaPrf) "prf:${st.update.version.stringVersion}" else "reboot:"
    }

    /**
     * Reactive [status]: the same status-prefixed strings, but as a Flow that emits on every change —
     * phase transitions AND each in-progress percentage tick. The percentage lives in a nested
     * `InProgress.progress: StateFlow<Float>` that the outer device/watches flow does NOT re-surface, so
     * we [flatMapLatest] into it while flashing. Drives the `FirmwareProgress` D-Bus signal. Emits
     * `notready:` when no watch is connected (and follows connect/disconnect via `watches`), or
     * `interrupted:` (following [pendingInstalls]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun statusFlow(): Flow<String> {
        val lp = libPebbleRef.get() ?: return flowOf("notready:")
        return lp.watches
            // CommonConnectedDevice (not ConnectedPebbleDevice) so this matches status()/device() and
            // also covers a watch connected in recovery (PRF) — the un-brick flash must report progress.
            .combine(pendingInstalls.all, ::seen)
            .distinctUntilChanged { a, b -> a.dev === b.dev && a.interrupted == b.interrupted }
            .combine(prep) { seen, _ -> seen }
            .flatMapLatest { seen ->
                when (val st = seen.dev?.firmwareUpdateState) {
                    is FirmwareUpdateStatus.InProgress ->
                        st.progress.map { "inprogress:${(it * 100).toInt().coerceIn(0, 100)}" }
                    null -> flowOf(if (seen.interrupted != null) statusString(seen) else "notready:")
                    else -> flowOf(statusString(seen))
                }
            }
            .distinctUntilChanged()
    }

    /**
     * Check the matching source for the latest firmware for the connected watch's board, answered from
     * the check cache unless [force] (an explicit refresh: `firmware check --refresh`, `CheckFirmwareForce`).
     * Returns `ok:<board>\t<current>\t<latest>\t<asset>\t<yes|no>\t<source>\t<changelogUrl>\t<flags>` (yes =
     * newer than running; the 7th field is the PebbleOS changelog page for the GUI's "What's new" link
     * and is the same on both `ok:` branches; the 8th is comma-joined flags about the update, so far only
     * `dropslanguages`, [dropsBuiltInLanguages]), `noasset:<board>\t<current>\t<source>` when the source
     * ships nothing for this board, or `disabled:`/`notready:`/`error:`.
     */
    suspend fun check(force: Boolean = false): String = when (val r = doCheck(force)) {
        is CheckResult.Disabled -> "disabled:${r.hint}"
        CheckResult.NoWatch -> "notready:No watch connected"
        is CheckResult.Error -> "error:${r.message}"
        is CheckResult.NoAsset -> "noasset:${r.board}\t${r.current}\t${r.source}"
        is CheckResult.UpToDate -> "ok:${r.board}\t${r.current}\t${r.latest}\t-\tno\t${r.source}\t$CHANGELOG_URL\t"
        is CheckResult.Update -> {
            val flags = if (dropsBuiltInLanguages(r.board, r.current, r.latest)) "dropslanguages" else ""
            "ok:${r.board}\t${r.current}\t${r.latest}\t${r.bundle.name}\tyes\t${r.source}\t$CHANGELOG_URL\t$flags"
        }
    }

    /**
     * Check the matching source and, if newer firmware is available for the watch's board, download
     * it and start flashing. Returns `ok:<board>\t<current>\t<latest>\t<asset>` once the
     * download+flash is kicked off (poll [status] to follow it), `uptodate:<msg>`, `noasset:<msg>`,
     * `busy:<msg>` (also while a downgrade goes through recovery, [busyReason]), or
     * `disabled:`/`notready:`/`error:`.
     *
     * Always asks the source afresh (and refreshes the cache): an update is explicit and about to
     * download megabytes anyway, so it must not act on a cached "up to date" from before a release.
     */
    suspend fun update(): String {
        device()?.let(::busyReason)?.let { return "busy:$it" }
        return updateTo(doCheck(force = true))
    }

    private fun updateTo(check: CheckResult): String = when (val r = check) {
        is CheckResult.Disabled -> "disabled:${r.hint}"
        CheckResult.NoWatch -> "notready:No watch connected"
        is CheckResult.Error -> "error:${r.message}"
        is CheckResult.NoAsset -> "noasset:No firmware available for board '${r.board}' from ${r.source}"
        is CheckResult.UpToDate -> "uptodate:${r.current} is current (latest ${r.latest} from ${r.source})"
        is CheckResult.Update -> startFlash(r, FirmwareUpdateTrigger.Ui)
    }

    /**
     * The one proactive entry, on each fresh connect and from the daily (or window) loop. First the "updated"
     * notice, when the watch now runs the version an automatic install gave it. Then it checks the matching
     * source and, with newer firmware there:
     *  - installs it (`firmware.auto_update`, inside `firmware.auto_update_window` if one is set) when
     *    [autoInstallRefusal] has nothing against it, through libpebble3's [FirmwareUpdateTrigger.AutoUpdate];
     *  - else, with `firmware.notify`, posts a watch notification AND a (non-bridged) desktop notification,
     *    each with an "Update" action button, once per version.
     * Safe to call on every connect: outside an install window it checks at most once per [minIntervalMs]
     * and asks the source afresh; inside one a reconnect must not wait a day, so the check cache
     * ([CHECK_TTL_MS]) bounds the lookups instead.
     */
    suspend fun autoUpdateOrNotify(minIntervalMs: Long) {
        device()?.let { announceAutoUpdate(it) }
        if (!config.firmwareGithub && !config.firmwareCohorts) return
        val install = config.firmwareAutoUpdate && autoUpdateWindowOpen()
        if (!install && !config.firmwareNotify) return
        // Offering the latest release now would invite undoing the downgrade (or any flash) in flight.
        if (device()?.let(::busyReason) != null) return
        device()?.let { dev ->
            val unfinished = unfinishedInstall(dev) ?: return@let
            // Nor over the user's own interrupted install, which libpebble3 is about to go on with.
            if (unfinished.install.trigger != FirmwareUpdateTrigger.AutoUpdate) return
            // An automatic one that won't be started again is over.
            val startsLeft = autoTargets[dev.serial]?.let { mayRestart(dev, it) } == true
            if (!config.firmwareAutoUpdate || !startsLeft) pendingInstalls.clear(dev.identifier, unfinished)
        }
        if (!notifying.compareAndSet(false, true)) return
        try {
            val now = nowMs()
            if (!install && lastCheckMs != 0L && now - lastCheckMs < minIntervalMs) return
            lastCheckMs = now
            // Forced outside the window: the cache may hold an answer the GUI fetched up to CHECK_TTL_MS ago,
            // from before a release, and this runs once a day. A lookup already in flight is still joined.
            val res = doCheck(force = !install)
            if (res !is CheckResult.Update) return
            if (install) {
                val dev = device() ?: return
                val refusal = autoInstallRefusal(dev, res)
                if (refusal == null) {
                    log.info { "Installing firmware ${res.latest} automatically on ${dev.displayName()} (running ${res.current})" }
                    // The download takes a while: the watch connected by then must still be this one, and
                    // still have nothing against it (`watch connect` may have switched to another meanwhile).
                    val started = startFlash(res, FirmwareUpdateTrigger.AutoUpdate) { then ->
                        if (then.serial != dev.serial) "${then.displayName()} is connected now, not ${dev.displayName()}"
                        else autoInstallRefusal(then, res)
                    }
                    if (!started.startsWith("ok:")) log.info { "Automatic firmware install: $started" }
                    return
                }
                log.info { "Not installing firmware ${res.latest} automatically: $refusal" }
            }
            if (config.firmwareNotify && res.latest != lastNotifiedVersion) {
                sendUpdateNotification(res)
                lastNotifiedVersion = res.latest
            }
        } finally {
            notifying.set(false)
        }
    }

    /**
     * Why [update] mustn't be installed on [dev] without asking, or null. Never from recovery (that flash is
     * the user's), never over a development build nor one onto the watch, never a pre-release (even
     * with `firmware.github_prereleases` on: those are offered, not installed), and each version once per
     * watch ([autoTargets]: that also covers libpebble3's DidNotBoot, which would send the same version
     * through recovery next time, and lasts as long as this daemon too), unless the link dropped during it: then
     * it is started again, and goes on where the watch stopped, up to [MAX_AUTO_STARTS] times in all.
     *
     * A dual-slot watch boots whichever slot pblboot ranks higher, so there both builds must be releases by
     * its rule (libpebble3's [isRelease]: no 4-part backport tag); a newer release over a release then always
     * boots after the direct install. A single-slot watch (the classic ones, from cohorts) boots what it is
     * given, and Rebble's releases carry a `-rbl` suffix: there only a development build is refused.
     */
    private fun autoInstallRefusal(dev: CommonConnectedDevice, update: CheckResult.Update): String? {
        val running = dev.watchInfo.runningFwVersion
        val target = FirmwareTag.parse(update.latest)
        return when {
            dev !is ConnectedPebbleDevice || running.isRecovery -> "the watch is in recovery"
            isDevBuild(running.stringVersion) || (running.isDualSlot && !running.isRelease) ->
                "the watch runs ${running.stringVersion}, not a release"
            target == null || isDevBuild(update.latest) || (running.isDualSlot && !isDualSlotRelease(update.latest)) ->
                "${update.latest} is not a release"
            target.suffix?.let(PRE_RELEASE::matches) == true -> "${update.latest} is a pre-release"
            autoTargets[dev.serial]?.let { it.version == update.latest && !mayRestart(dev, it) } == true ->
                "it was installed automatically once already"
            else -> null
        }
    }

    /** Whether the automatic install [target] was cut off by a disconnection and has a start left. */
    private fun mayRestart(dev: CommonConnectedDevice, target: AutoTarget): Boolean {
        val install = unfinishedInstall(dev)?.install ?: return false
        return target.starts < MAX_AUTO_STARTS && install.trigger == FirmwareUpdateTrigger.AutoUpdate &&
            FirmwareTag.parse(target.version)?.compareNumbers(FirmwareTag.of(install.update.version)) == 0
    }

    /** Whether `firmware.auto_update_window` holds the local time now: always when it is empty, never when it
     *  doesn't parse (the GUI and SetConfig refuse such a value; only a hand edit gets one in). */
    private fun autoUpdateWindowOpen(): Boolean {
        val raw = config.firmwareAutoUpdateWindow
        if (raw.isEmpty()) return true
        val window = QuietTimeSchedule.parse(raw) ?: run {
            log.warn { "firmware.auto_update_window '$raw' is not from-to in 24-hour time; nothing is installed automatically" }
            return false
        }
        val now = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs()), ZoneId.systemDefault())
        return window.contains(now.toLocalTime().toKotlinLocalTime())
    }

    /** The "updated" notice, once, when [dev] reconnects running the version an automatic install gave it. */
    private suspend fun announceAutoUpdate(dev: CommonConnectedDevice) {
        val target = autoTargets[dev.serial] ?: return
        val running = dev.watchInfo.runningFwVersion
        if (running.isRecovery || FirmwareTag.parse(target.version)?.compareNumbers(FirmwareTag.of(running)) != 0) return
        if (!autoTargets.remove(dev.serial, target)) return
        val body = "${dev.displayName()} was updated to ${running.stringVersion}."
        watchNotice("PebbleOS updated", body, updateButton = false)
        log.info { "Sent firmware-updated notification: $body" }
        notifyDesktop?.invoke("PebbleOS updated", body, null)
    }

    /** Download [update] and flash it on the watch connected then. [recheck], for an install nobody asked
     *  for, says why that watch mustn't get it after all (the flash is then dropped, with a log line). */
    private fun startFlash(
        update: CheckResult.Update,
        trigger: FirmwareUpdateTrigger,
        recheck: ((CommonConnectedDevice) -> String?)? = null,
    ): String {
        if (prep.value is Prep.Downloading) return "busy:A firmware update is already being prepared"
        prep.value = Prep.Downloading(update.bundle.name)
        scope.launch {
            val name = update.bundle.name
            try {
                val file = update.bundle.download()
                val dev = device()
                // Another install that began during the download: libpebble3 would drop this one silently.
                val busy = dev?.let(::busyReason)
                val refusal = if (dev != null && busy == null) recheck?.invoke(dev) else null
                if (dev == null) {
                    log.warn { "Watch disconnected before flashing $name" }
                    prep.value = Prep.Failed("The watch disconnected before $name could be flashed; update again")
                } else if (busy != null) {
                    prep.value = Prep.Failed("$busy; update again once it has finished")
                } else if (refusal != null) {
                    log.info { "Not installing firmware ${update.latest} automatically after all: $refusal" }
                    prep.value = null
                } else {
                    if (trigger == FirmwareUpdateTrigger.AutoUpdate) autoTargets.compute(dev.serial) { _, last ->
                        AutoTarget(update.latest, if (last?.version == update.latest) last.starts + 1 else 1)
                    }
                    flash(dev, file.absolutePath, trigger)
                }
            } catch (e: CancellationException) {
                prep.value = null
                throw e
            } catch (e: FirmwareDownloadException) {
                log.warn { "Firmware update ($name): ${e.message}" }
                prep.value = Prep.Failed(e.message ?: "Couldn't download $name")
            } catch (e: Exception) {
                log.warn(e) { "Firmware update ($name) failed" }
                prep.value = Prep.Failed(e.message ?: "Firmware update failed")
            }
        }
        return "ok:${update.board}\t${update.current}\t${update.latest}\t${update.bundle.name}"
    }

    /**
     * Resolve the latest firmware for the connected watch from the source matching its generation:
     * Core devices → GitHub ([GithubFirmwareSource]), classic / Rebble devices → cohorts.rebble.io
     * ([CohortsFirmwareSource]). Each source is independently opt-in. [force] skips the check cache.
     */
    private suspend fun doCheck(force: Boolean = false): CheckResult {
        val dev = device() ?: return CheckResult.NoWatch
        val (source, key) = checkTarget(dev)
            ?: return CheckResult.Disabled(sourceFor(dev.watchInfo.platform.isCoreDevice()).disabledHint)
        val running = dev.watchInfo.runningFwVersion
        val current = running.stringVersion
        val board = key.board
        return when (val r = resolveShared(source, key, force)) {
            is FirmwareSource.Resolution.Unreachable -> CheckResult.Error(r.message)
            FirmwareSource.Resolution.NoFirmware -> CheckResult.NoAsset(board, current, source.label)
            is FirmwareSource.Resolution.Found ->
                if (needsUpdate(r.version, running)) {
                    CheckResult.Update(board, current, r.version, r.bundle, source.label)
                } else {
                    CheckResult.UpToDate(board, current, r.version, source.label)
                }
        }
    }

    /**
     * [source]'s answer for [key]: from the check cache while it is fresh (unless [force]), else from the
     * lookup already in flight for the key, else from a new one. The lookup runs in [scope], not in the
     * caller, so a D-Bus caller that gives up doesn't cancel it for the others, and it fills the cache
     * whoever started it. A forced call still joins a lookup in flight: that one is fresh too. A lookup
     * that fails while the cache still holds a fresh good answer answers that one and keeps it.
     */
    private suspend fun resolveShared(source: FirmwareSource, key: CheckKey, force: Boolean): FirmwareSource.Resolution {
        val lookup = checkLock.withLock {
            if (!force) checkCache[key]?.takeIf { isFresh(it) }?.let {
                log.debug { "Firmware check for ${key.board} answered from the cache" }
                return it.resolution
            }
            // isActive: a lookup cancelled with the daemon's scope never removed itself.
            checksInFlight[key]?.takeIf { it.isActive } ?: run {
                scope.async {
                    val r = try {
                        source.resolve(key.board)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log.warn(e) { "Firmware lookup for ${key.board} failed" }
                        FirmwareSource.Resolution.Unreachable(e.message ?: "firmware check failed")
                    }
                    checkLock.withLock {
                        checksInFlight.remove(key)
                        checkCache.values.removeAll { !isFresh(it) }
                        // A failed refresh (GitHub's 403 once the unauthenticated 60/h are used up, a
                        // network blip) doesn't throw away a good answer that is still fresh: that one
                        // is kept and answered instead.
                        val kept = checkCache[key]?.takeIf { r is FirmwareSource.Resolution.Unreachable && it.resolution !is FirmwareSource.Resolution.Unreachable }
                        if (kept != null) {
                            log.warn { "Firmware lookup for ${key.board} failed (${(r as FirmwareSource.Resolution.Unreachable).message}); keeping the answer from ${(nowMs() - kept.atMs) / 60_000} min ago" }
                            kept.resolution
                        } else {
                            checkCache[key] = CachedCheck(r, nowMs())
                            r
                        }
                    }
                }.also { checksInFlight[key] = it }
            }
        }
        return lookup.await()
    }

    private fun isFresh(c: CachedCheck): Boolean {
        val ttl = if (c.resolution is FirmwareSource.Resolution.Unreachable) ERROR_TTL_MS else CHECK_TTL_MS
        return nowMs() - c.atMs < ttl
    }

    /**
     * Alert that newer firmware is available, with an "Update" action that flashes it. Posted on BOTH
     * surfaces, each with a working button, without double-notifying the watch:
     *  - a **direct watch** notification (Update button → flash, via a per-item action handler);
     *  - a **host desktop** notification ([notifyDesktop]) tagged with the `stoandl-desktop` app name, so
     *    stoandl's passive monitor does NOT bridge it to the watch (the watch already has the direct one).
     */
    private suspend fun sendUpdateNotification(info: CheckResult.Update) {
        val languageNote = if (dropsBuiltInLanguages(info.board, info.current, info.latest)) {
            " It removes the built-in translations: a watch not in English needs a language pack afterwards."
        } else ""
        val sent = watchNotice(
            "Firmware update",
            "${info.latest} is available (you're on ${info.current}). Choose Update to install it.$languageNote",
            updateButton = true,
        )
        if (sent) log.info { "Sent firmware-update notification to watch: ${info.current} → ${info.latest}" }

        // Also a host desktop notification with the same Update button — tagged so it is NOT bridged to
        // the watch (the watch already has the direct notification above), so it shows once on each.
        notifyDesktop?.invoke(
            "Firmware update available",
            "${info.latest} is available — you're on ${info.current}. " +
                "Click Update to install, or run: stoandl firmware update.$languageNote",
            "Update" to {
                scope.launch {
                    val result = update()
                    log.info { "Desktop-triggered firmware update: $result" }
                }
            },
        )
    }

    /** A direct watch notification from stoandl ([de.yoxcu.stoandl.pebble.sendWatchNotice]), with an Update
     *  button (it flashes the latest firmware) or only Dismiss. False when libpebble3 isn't there. */
    private suspend fun watchNotice(title: String, body: String, updateButton: Boolean): Boolean {
        val lp = libPebbleRef.get() ?: return false
        val action: Pair<String, suspend () -> Unit>? = if (!updateButton) null else "Update" to {
            val result = update()
            log.info { "Watch-triggered firmware update: $result" }
        }
        sendWatchNotice(lp, config.notificationAppName, scope, title, body, action, actionDone = "Updating…")
        return true
    }

    companion object {
        /** A build someone made rather than a published one: `git describe`'s `-<n>-g<hash>`, or a dirty tree. */
        private val DEV_BUILD = Regex("""-\d+-g\p{XDigit}+|-dirty""")

        /** How often one version is started automatically on one watch, the restarts after a lost link included. */
        internal const val MAX_AUTO_STARTS = 3

        /** A [FirmwareTag.suffix] that marks a beta or a release candidate. */
        private val PRE_RELEASE = Regex("""(?:beta|rc)\d*""")

        private fun isDevBuild(tag: String): Boolean = DEV_BUILD.containsMatchIn(tag)

        /** Whether pblboot ranks [tag] as a release (libpebble3's [isRelease]), not as a dev build. */
        private fun isDualSlotRelease(tag: String): Boolean = FirmwareVersion.from(
            tag, isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = true, isSlot0 = false,
        )?.isRelease == true

        /**
         * How long a firmware check answer is reused. PebbleOS releases a few times a month, so three
         * hours costs little freshness while the GUI asks on every Watch page. The daily connect-time
         * notification ([autoUpdateOrNotify] outside an install window) and [update] skip the cache and
         * ask the source afresh (and refresh it).
         */
        const val CHECK_TTL_MS = 3 * 60 * 60 * 1000L

        /** How long a failed check is reused: enough to stop hammering an unreachable source. */
        const val ERROR_TTL_MS = 60 * 1000L

        /**
         * Whether to offer [candidate] over the [running] firmware. We offer when the watch is in recovery
         * (PRF) — it needs a normal-firmware reflash to leave it, regardless of version, which is why the
         * sources must resolve the highest release rather than whatever GitHub marks latest — when we can't
         * parse the candidate version (surface a downloadable build rather than silently hide it), or when
         * its numeric version ([FirmwareTag], all four parts) is newer. The build timestamp and suffix are
         * ignored, so a same-numbered re-spin isn't re-offered in a loop.
         */
        internal fun needsUpdate(candidate: String, running: FirmwareVersion): Boolean {
            if (running.isRecovery) return true
            val tag = FirmwareTag.parse(candidate) ?: return true
            return tag.compareNumbers(FirmwareTag.of(running)) > 0
        }

        /**
         * Whether flashing [latest] over [current] on [board] drops the watch's built-in translations:
         * PebbleOS removed German, French, Italian, Spanish, Portuguese, Dutch, Catalan and Polish in
         * 4.38.0 (on asterix, the Pebble 2 Duo, already in 4.37.0). A watch using one falls back to
         * English and needs a language pack ([BUILT_IN_LANGUAGES_NOTE]).
         */
        fun dropsBuiltInLanguages(board: String, current: String, latest: String): Boolean {
            val from = FirmwareTag.parse(current) ?: return false
            val to = FirmwareTag.parse(latest) ?: return false
            val removedIn = FirmwareTag(listOf(4, if (board.startsWith("asterix")) 37 else 38, 0, 0), null)
            return from.compareNumbers(removedIn) < 0 && to.compareNumbers(removedIn) >= 0
        }

        const val BUILT_IN_LANGUAGES_NOTE =
            "Note: this firmware no longer has the built-in German, French, Italian, Spanish, Portuguese, " +
                "Dutch, Catalan and Polish. A watch using one of them falls back to English; install a language " +
                "pack afterwards, e.g. from https://github.com/coredevices/pebbleos-translations/releases with " +
                "'stoandl language sideload <file.pbl>'."

        /** The human-readable PebbleOS changelog page, appended to [check]'s `ok:` records as the
         *  "What's new" link for the GUI's firmware banner. There is no per-release URL source, so this
         *  is a single constant (matches `docs/pebbleos-changelog-review.md`). */
        const val CHANGELOG_URL = "https://ndocs.repebble.com/PebbleOS-Changelog-25efbb55ea84801da04bfcf73c9346e1"
    }
}
