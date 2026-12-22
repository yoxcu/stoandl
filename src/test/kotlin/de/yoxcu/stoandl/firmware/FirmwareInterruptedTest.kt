package de.yoxcu.stoandl.firmware

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.testutil.fakeConnectedWatch
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.FirmwareUpdateCheckResult
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareInstall
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateErrorStarting
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateTrigger
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.connection.endpointmanager.PendingFirmwareInstalls
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * An install the watch's disconnection cuts off. Every client reads a disconnect after progress as the reboot into
 * the new firmware, so without `interrupted:` a drop at 40 % shows as a success. libpebble3 owns the install
 * (fork `FirmwareSideloadResumeTest`); this is what stoandl says about it.
 */
class FirmwareInterruptedTest {
    private val watches = MutableStateFlow<List<PebbleDevice>>(emptyList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val config = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
    private val pending = PendingFirmwareInstalls()
    private val libPebble: LibPebble = strictStub { method, _ ->
        if (method == "getWatches") watches else throw UnsupportedOperationException(method)
    }
    private val control = FirmwareControl(AtomicReference(libPebble), scope, { config }, pendingInstalls = pending)

    @AfterTest
    fun tearDown() = scope.cancel()

    private val found = FirmwareUpdateCheckResult.FoundUpdate(
        version = FirmwareVersion.from("v4.48.0", isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = false, isSlot0 = false)!!,
        url = "", notes = "Sideloaded", installsDirectly = true,
    )
    private val broken = FirmwareUpdateStatus.NotInProgress.ErrorStarting(FirmwareUpdateErrorStarting.ErrorDownloading, FirmwareUpdateTrigger.Sideload)

    private fun connected(state: FirmwareUpdateStatus = FirmwareUpdateStatus.NotInProgress.Idle()): ConnectedPebbleDevice =
        fakeConnectedWatch(firmwareUpdateState = state)

    private val away: PebbleDevice = connected().identifier.let { id ->
        strictStub<KnownPebbleDevice> { method, _ -> if (method == "getIdentifier") id else throw UnsupportedOperationException(method) }
    }

    private fun record(trigger: FirmwareUpdateTrigger = FirmwareUpdateTrigger.Sideload) =
        pending.record(away.identifier, FirmwareInstall(found, Path("/nonexistent.pbz"), trigger))

    @Test
    fun aWatchThatLeftMidInstallIsInterruptedNotRebooting() {
        watches.value = listOf(away)
        assertEquals("notready:No watch connected", control.status())
        FirmwareUpdateTrigger.entries.forEach {
            record(it)
            assertEquals("interrupted:v4.48.0", control.status(), "$it")
        }
        // Installed, the watch is only rebooting: the disconnect clients read as success.
        pending.record(away.identifier, FirmwareInstall(found, Path("/nonexistent.pbz"), FirmwareUpdateTrigger.Sideload),
            PendingFirmwareInstalls.Reason.AwaitingBoot)
        assertEquals("notready:No watch connected", control.status())
    }

    @Test
    fun theFlowFollowsADropAndItsResume() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        scope.launch { control.statusFlow().collect(seen::add) }
        suspend fun next(status: String) = withTimeout(5.seconds) { while (seen.lastOrNull() != status) delay(5) }

        val progress = FirmwareUpdateStatus.InProgress(found, MutableStateFlow(0.4f), FirmwareUpdateTrigger.Sideload)
        record()
        watches.value = listOf(connected(progress))
        next("inprogress:40")
        // The transfer breaks a moment before the watch is seen gone: not a failure yet.
        watches.value = listOf(connected(broken))
        next("waiting:")
        watches.value = listOf(away)
        next("interrupted:v4.48.0")
        watches.value = listOf(connected(progress))
        next("inprogress:40")
        assertEquals(emptyList(), seen.filter { it.startsWith("failed:") || it == "notready:" && seen.indexOf(it) > 0 })
    }

    @Test
    fun aFailureShowsOnceLibpebble3DropsTheInstall() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        scope.launch { control.statusFlow().collect(seen::add) }
        suspend fun next(status: String) = withTimeout(5.seconds) { while (seen.lastOrNull() != status) delay(5) }
        record()
        watches.value = listOf(connected(FirmwareUpdateStatus.NotInProgress.Idle(IllegalStateException("Cancelled"), FirmwareUpdateTrigger.Sideload)))
        next("waiting:")
        assertEquals("waiting:", control.status())
        // Only the record changes; the watch's state doesn't.
        pending.clear(away.identifier)
        next("failed:Cancelled")
        assertEquals("failed:Cancelled", control.status())
    }

    @Test
    fun aConnectedIdleWatchIsIdle() {
        // An automatic install waiting for its window.
        record(FirmwareUpdateTrigger.AutoUpdate)
        watches.value = listOf(connected())
        assertEquals("idle:", control.status())
    }

    @Test
    fun aPostponedAutomaticInstallIsNotInterruptedByALaterDisconnection() {
        // The watch has been back since the cut: nothing is under way that this disconnection could interrupt, and
        // nothing may ever retry it (auto_update turned off meanwhile).
        pending.record(away.identifier, FirmwareInstall(found, Path("/nonexistent.pbz"), FirmwareUpdateTrigger.AutoUpdate),
            PendingFirmwareInstalls.Reason.Postponed)
        watches.value = listOf(connected())
        assertEquals("idle:", control.status())
        watches.value = listOf(away)
        assertEquals("notready:No watch connected", control.status())
        // Another file's failure is its own.
        watches.value = listOf(connected(broken))
        assertEquals("failed:ErrorDownloading", control.status())
    }

    @Test
    fun anUnusableFileFailsWhateverIsOnRecord() {
        listOf(PendingFirmwareInstalls.Reason.Interrupted, PendingFirmwareInstalls.Reason.Postponed).forEach {
            pending.record(away.identifier, FirmwareInstall(found, Path("/nonexistent.pbz"), FirmwareUpdateTrigger.AutoUpdate), it)
            watches.value = listOf(connected(FirmwareUpdateStatus.NotInProgress.ErrorStarting(
                FirmwareUpdateErrorStarting.ErrorParsingPbz, FirmwareUpdateTrigger.Sideload)))
            assertEquals("failed:ErrorParsingPbz", control.status(), "$it")
        }
    }

    @Test
    fun withoutARecordABrokenTransferIsAFailure() {
        watches.value = listOf(connected(broken))
        assertEquals("failed:ErrorDownloading", control.status())
    }
}
