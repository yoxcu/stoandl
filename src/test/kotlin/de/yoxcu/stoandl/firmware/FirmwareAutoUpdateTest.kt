package de.yoxcu.stoandl.firmware

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.testutil.FAKE_SERIAL
import de.yoxcu.stoandl.testutil.fakeConnectedWatch
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.CommonConnectedDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDeviceInRecovery
import io.rebble.libpebblecommon.connection.FirmwareUpdateCheckResult
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.PebbleDevice
import io.rebble.libpebblecommon.connection.PebbleSocketIdentifier
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareInstall
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdateTrigger
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater
import io.rebble.libpebblecommon.connection.endpointmanager.FirmwareUpdater.FirmwareUpdateStatus
import io.rebble.libpebblecommon.connection.endpointmanager.PendingFirmwareInstalls
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.metadata.WatchColor
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.services.WatchInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.files.Path
import java.io.File
import java.lang.reflect.Proxy
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * `firmware.auto_update`: an unattended flash of a watch on someone's wrist, at night. A mistake installs a
 * build nobody chose (a dev build's watch, one in recovery, a version that already failed to boot, outside
 * the window), flashes in a loop, or never says it happened. Driven through a fake source and fake watches.
 */
class FirmwareAutoUpdateTest {
    private val watches = MutableStateFlow<List<PebbleDevice>>(emptyList())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val config = AtomicReference(
        StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
            .copy(firmwareGithub = true, firmwareCohorts = true, firmwareAutoUpdate = true),
    )
    private val clock = AtomicLong(at(12, 0))
    private val pbz = File.createTempFile("normal_asterix", ".pbz")
    private val source = FakeSource(pbz)

    /** Every sideloadFirmware() call's trigger. */
    private val flashed = CopyOnWriteArrayList<FirmwareUpdateTrigger>()
    private val watchNotifications = AtomicInteger()
    /** Desktop notifications, as "summary|body|button" (button empty for none). */
    private val desktop = CopyOnWriteArrayList<String>()

    /** libpebble3's record of unfinished installs. */
    private val pending = PendingFirmwareInstalls()

    private val control = FirmwareControl(
        AtomicReference(fakeLibPebble()), scope, { config.get() },
        notifyDesktop = { summary, body, action -> desktop.add("$summary|$body|${action?.first.orEmpty()}") },
        sourceOverride = { source }, nowMs = { clock.get() }, pendingInstalls = pending,
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
        pbz.delete()
    }

    @Test
    fun installsOncePerWatchAndVersion() = runBlocking {
        connect(watch("v4.41.1"))
        awaitFlashes(1)
        assertEquals(listOf(FirmwareUpdateTrigger.AutoUpdate), flashed)
        assertEquals(emptyList(), desktop, "an automatic install asks nothing")

        // The watch came back on its old build (libpebble3's DidNotBoot): the same version isn't flashed again,
        // the user is told instead.
        connect(watch("v4.41.1"))
        settle()
        assertEquals(1, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') })

        // A newer release is a new version: installed once more (once the cached answer has expired).
        source.latest = "v4.43.0"
        clock.addAndGet(FirmwareControl.CHECK_TTL_MS)
        connect(watch("v4.41.1"))
        awaitFlashes(2)
    }

    @Test
    fun anInstallTheLinkDroppedIsStartedAgainThreeTimesInAll() = runBlocking {
        config.set(config.get().copy(firmwareNotify = false))
        repeat(FirmwareControl.MAX_AUTO_STARTS) { n ->
            connect(watch("v4.41.1"))
            awaitFlashes(n + 1)
            recordInstall(PendingFirmwareInstalls.Reason.Interrupted)
        }
        connect(watch("v4.41.1"))
        settle()
        assertEquals(FirmwareControl.MAX_AUTO_STARTS, flashed.size)
        assertEquals(setOf(FirmwareUpdateTrigger.AutoUpdate), flashed.toSet())
        assertEquals(emptyMap(), pending.all.value, "given up: no longer an interrupted install")
    }

    @Test
    fun aDroppedInstallWaitsForTheWindow() = runBlocking {
        config.set(config.get().copy(firmwareAutoUpdateWindow = "02:00-05:00", firmwareNotify = false))
        clock.set(at(4, 50))
        connect(watch("v4.41.1"))
        awaitFlashes(1)
        recordInstall(PendingFirmwareInstalls.Reason.Interrupted)
        // Back after the window closed: not now.
        clock.set(at(5, 10))
        connect(watch("v4.41.1"))
        settle()
        assertEquals(1, flashed.size)
        clock.set(at(3, 0))
        connect(watch("v4.41.1"))
        awaitFlashes(2)
    }

    @Test
    fun aPostponedInstallIsStartedAgain() = runBlocking {
        // What libpebble3 makes of the interrupted record once the watch is back on its normal firmware.
        config.set(config.get().copy(firmwareNotify = false))
        repeat(FirmwareControl.MAX_AUTO_STARTS) { n ->
            connect(watch("v4.41.1"))
            awaitFlashes(n + 1)
            recordInstall(PendingFirmwareInstalls.Reason.Postponed)
        }
        connect(watch("v4.41.1"))
        settle()
        assertEquals(FirmwareControl.MAX_AUTO_STARTS, flashed.size)
        assertEquals(emptyMap(), pending.all.value)
    }

    @Test
    fun aBuildThatDidNotBootIsNotStartedAgain() = runBlocking {
        config.set(config.get().copy(firmwareNotify = false))
        connect(watch("v4.41.1"))
        awaitFlashes(1)
        recordInstall(PendingFirmwareInstalls.Reason.DidNotBoot)
        connect(watch("v4.41.1"))
        settle()
        assertEquals(1, flashed.size)
    }

    @Test
    fun nothingComesOverTheUsersInterruptedInstall() = runBlocking {
        recordInstall(PendingFirmwareInstalls.Reason.Interrupted, FirmwareUpdateTrigger.Sideload, "v4.40.0")
        connect(watch("v4.41.1"))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(emptyList(), desktop, "nor is another version offered")
        assertEquals(0, source.lookups.get())
        // The user may still start something else.
        assertEquals("ok:", control.update().take(3))
        awaitFlashes(1)
        assertEquals(listOf(FirmwareUpdateTrigger.Ui), flashed)
    }

    @Test
    fun theUpdatedNoticeComesOnceOnTheReconnectRunningIt() = runBlocking {
        connect(watch("v4.41.1"))
        awaitFlashes(1)
        // Rebooting into the new firmware: nothing yet.
        connect(watch("v4.41.1", FirmwareUpdateStatus.WaitingForReboot(found("v4.42.0"), FirmwareUpdateTrigger.AutoUpdate, viaPrf = false)))
        settle()
        assertEquals(emptyList(), desktop)

        connect(watch("v4.42.0"))
        settle()
        assertEquals(listOf("PebbleOS updated|Pebble Time 2 1A2B was updated to v4.42.0.|"), desktop)
        assertEquals(1, watchNotifications.get(), "the watch is told too")

        connect(watch("v4.42.0"))
        settle()
        assertEquals(1, desktop.size, "once")
        assertEquals(1, flashed.size)
    }

    @Test
    fun aWindowHoldsTheInstallUntilItOpens() = runBlocking {
        config.set(config.get().copy(firmwareAutoUpdateWindow = "02:00-05:00"))
        connect(watch("v4.41.1"))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') }, "outside it, notify as before")

        // At the window's start the loop calls again: no daily throttle inside it.
        clock.set(at(2, 0))
        control.autoUpdateOrNotify(DAILY)
        awaitFlashes(1)
    }

    @Test
    fun aWindowPastMidnight() = runBlocking {
        config.set(config.get().copy(firmwareAutoUpdateWindow = "23:00-02:00", firmwareNotify = false))
        clock.set(at(22, 59))
        connect(watch("v4.41.1"))
        settle()
        assertEquals(0, flashed.size)
        clock.set(at(2, 0))
        control.autoUpdateOrNotify(DAILY)
        settle()
        assertEquals(0, flashed.size, "the end is outside")
        clock.set(at(1, 30))
        control.autoUpdateOrNotify(DAILY)
        awaitFlashes(1)
        assertEquals(emptyList(), desktop)
    }

    @Test
    fun anUnreadableWindowInstallsNothing() = runBlocking {
        config.set(config.get().copy(firmwareAutoUpdateWindow = "night", firmwareNotify = false))
        connect(watch("v4.41.1"))
        settle()
        assertEquals(0, flashed.size)
    }

    @Test
    fun aDevBuildIsNotReplaced() = runBlocking {
        connect(watch("v4.41.1-12-gabcdef-dirty"))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') })
    }

    @Test
    fun aTargetThatIsNoReleaseIsNotInstalled() = runBlocking {
        // A backport tag libpebble3 can't order as a release.
        source.latest = "v4.41.1.4"
        connect(watch("v4.41.1", dualSlot = true))
        settle()
        assertEquals(0, flashed.size)
    }

    @Test
    fun aDualSlotWatchTakesANewerRelease() = runBlocking {
        connect(watch("v4.41.1", dualSlot = true))
        awaitFlashes(1)
    }

    @Test
    fun aClassicWatchTakesRebblesRelease() = runBlocking {
        // cohorts.rebble.io tags every release `-rbl`; a single-slot watch has no boot order to mind.
        source.latest = "v4.4.3-rbl"
        connect(watch("v4.4.2-rbl", platform = WatchHardwarePlatform.PEBBLE_SNOWY_DVT))
        awaitFlashes(1)
        assertEquals(listOf(FirmwareUpdateTrigger.AutoUpdate), flashed)
        connect(watch("v4.4.2-rbl", platform = WatchHardwarePlatform.PEBBLE_SNOWY_DVT))
        settle()
        assertEquals(1, flashed.size, "once per version and watch there too")
    }

    @Test
    fun aClassicDevBuildIsNotReplaced() = runBlocking {
        source.latest = "v4.4.3-rbl"
        connect(watch("v4.4.2-3-g1a2b3c4", platform = WatchHardwarePlatform.PEBBLE_SNOWY_DVT))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') })
    }

    @Test
    fun aPreReleaseIsOfferedNotInstalled() = runBlocking {
        // firmware.github_prereleases makes the source answer one; it still asks first.
        source.latest = "v4.42.0-rc1"
        connect(watch("v4.41.1", dualSlot = true))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') })
    }

    @Test
    fun aWatchConnectedDuringTheDownloadIsNotFlashed() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        connect(watch("v4.41.1"))
        withTimeout(5.seconds) { while (source.downloads.get() == 0) delay(10) }
        // `stoandl watch connect` to another watch while the download runs.
        watches.value = listOf(watch("v4.41.1", serial = "Q000000000009", name = "Pebble Time 2 9Z9Z"))
        gate.complete(Unit)
        settle()
        assertEquals(0, flashed.size)
        assertEquals(emptyList(), desktop)

        // The checked watch is still owed it.
        source.gate = null
        connect(watch("v4.41.1"))
        awaitFlashes(1)
    }

    @Test
    fun aWatchInRecoveryIsLeftToTheUser() = runBlocking {
        connect(recoveryWatch())
        settle()
        assertEquals(0, flashed.size)
        assertEquals(listOf("Firmware update available"), desktop.map { it.substringBefore('|') })
    }

    @Test
    fun aBusyWatchIsLeftAlone() = runBlocking {
        connect(watch("v4.41.1", FirmwareUpdateStatus.InProgress(found("v4.42.0"), MutableStateFlow(0.3f), FirmwareUpdateTrigger.Ui)))
        settle()
        assertEquals(0, flashed.size)
        assertEquals(emptyList(), desktop)
        assertEquals(0, source.lookups.get())
    }

    @Test
    fun autoOffOnlyNotifies() = runBlocking {
        config.set(config.get().copy(firmwareAutoUpdate = false))
        connect(watch("v4.41.1"))
        settle()
        assertEquals(0, flashed.size)
        val alert = desktop.single()
        assertEquals("Firmware update available", alert.substringBefore('|'))
        assertEquals("Update", alert.substringAfterLast('|'), "with its Update button")

        // The user's Update is the Ui trigger.
        assertEquals("ok:", control.update().take(3))
        awaitFlashes(1)
        assertEquals(listOf(FirmwareUpdateTrigger.Ui), flashed)
    }

    @Test
    fun windowOpenings() {
        val night = QuietTimeSchedule(23, 0, 2, 0)
        val day = LocalDateTime.of(2026, 11, 27, 0, 0)
        assertEquals(day.minusDays(1).withHour(23), night.openedAt(day.withHour(1).withMinute(30)))
        assertEquals(day.withHour(23), night.openedAt(day.withHour(23).withMinute(10)))
        assertNull(night.openedAt(day.withHour(2)))
        assertNull(night.openedAt(day.withHour(22).withMinute(59)))
        assertEquals(day.withHour(23), night.nextOpening(day.withHour(1)))
        assertEquals(day.plusDays(1).withHour(23), night.nextOpening(day.withHour(23)))

        val early = QuietTimeSchedule(2, 0, 5, 0)
        assertEquals(day.withHour(2), early.openedAt(day.withHour(4).withMinute(59)))
        assertEquals(day.plusDays(1).withHour(2), early.nextOpening(day.withHour(3)))
    }

    // --- fakes ---------------------------------------------------------------------------------

    /** A watch connects: the fresh-connect check runs, as PebbleIntegration's onFreshConnect calls it. */
    private suspend fun connect(dev: CommonConnectedDevice) {
        watches.value = emptyList()
        watches.value = listOf(dev)
        control.autoUpdateOrNotify(DAILY)
    }

    /** What libpebble3 records about the test watch's install. */
    private fun recordInstall(
        reason: PendingFirmwareInstalls.Reason,
        trigger: FirmwareUpdateTrigger = FirmwareUpdateTrigger.AutoUpdate,
        version: String = "v4.42.0",
    ) {
        pending.record(watch("v4.41.1").identifier, FirmwareInstall(found(version), Path(pbz.path), trigger), reason)
    }

    private suspend fun awaitFlashes(n: Int) = withTimeout(5.seconds) {
        while (flashed.size < n) delay(10)
        delay(100)
        assertEquals(n, flashed.size)
    }

    /** Long enough for a download and flash that wrongly started to show up. */
    private suspend fun settle() = delay(200)

    private fun watch(
        running: String,
        state: FirmwareUpdateStatus = FirmwareUpdateStatus.NotInProgress.Idle(),
        dualSlot: Boolean = false,
        platform: WatchHardwarePlatform = WatchHardwarePlatform.CORE_ASTERIX,
        serial: String = FAKE_SERIAL,
        name: String = "Pebble Time 2 1A2B",
    ) = fakeConnectedWatch(
        platform = platform, firmware = running, dualSlot = dualSlot, firmwareUpdateState = state,
        firmwareUpdater = updater(), name = name, serial = serial,
    )

    private fun updater(): FirmwareUpdater = strictStub { method, args ->
        if (method == "sideloadFirmware") flashed.add(args!![1] as FirmwareUpdateTrigger).let { null }
        else throw UnsupportedOperationException("FirmwareUpdater.$method")
    }

    private fun recoveryWatch(): CommonConnectedDevice {
        val type = ConnectedPebbleDeviceInRecovery::class.java
        val running = FirmwareVersion.from(
            "v4.9.9", isRecovery = true, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = true, isSlot0 = true,
        )!!
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "getSerial" -> "Q000000000003"
                "getIdentifier" -> PebbleSocketIdentifier("AA:BB:CC:DD:EE:03")
                "getFirmwareUpdateState" -> FirmwareUpdateStatus.NotInProgress.Idle()
                "getWatchInfo" -> recoveryInfo(running)
                "sideloadFirmware" -> flashed.add(args!![1] as FirmwareUpdateTrigger).let { null }
                "toString" -> "fake watch in recovery"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("ConnectedPebbleDeviceInRecovery.${method.name}")
            }
        } as CommonConnectedDevice
    }

    private fun fakeLibPebble(): LibPebble =
        Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
            when (method.name) {
                "getWatches" -> watches
                "sendNotification" -> watchNotifications.incrementAndGet().let { Unit }
                "toString" -> "fake LibPebble"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("LibPebble.${method.name}")
            }
        } as LibPebble

    private class FakeSource(private val pbz: File) : FirmwareSource {
        val lookups = AtomicInteger()
        val downloads = AtomicInteger()
        @Volatile var latest = "v4.42.0"
        /** When set, a download waits for it. */
        @Volatile var gate: CompletableDeferred<Unit>? = null
        override val label = "fake"
        override val disabledHint = "fake is off"
        override val cacheKey = "fake"
        override suspend fun resolve(boardRevision: String): FirmwareSource.Resolution {
            lookups.incrementAndGet()
            val bundle = object : FirmwareBundle {
                override val name = "normal_${boardRevision}_$latest.pbz"
                override suspend fun download(): File {
                    downloads.incrementAndGet()
                    gate?.await()
                    return pbz
                }
            }
            return FirmwareSource.Resolution.Found(latest, bundle)
        }
    }

    private companion object {
        val DAILY = 1.days.inWholeMilliseconds

        /** Today at [hour]:[minute] local time, as the epoch ms the control's clock reads. */
        fun at(hour: Int, minute: Int): Long =
            LocalDateTime.of(2026, 11, 27, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        fun found(tag: String) = FirmwareUpdateCheckResult.FoundUpdate(
            version = FirmwareVersion.from(tag, isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = false, isSlot0 = false)!!,
            url = "", notes = "", installsDirectly = true,
        )

        fun recoveryInfo(running: FirmwareVersion) = WatchInfo(
            runningFwVersion = running,
            recoveryFwVersion = null,
            platform = WatchHardwarePlatform.CORE_ASTERIX,
            bootloaderTimestamp = Instant.DISTANT_PAST,
            board = "",
            serial = "Q000000000003",
            btAddress = "",
            resourceCrc = 0,
            resourceTimestamp = Instant.DISTANT_PAST,
            language = "",
            languageVersion = 0,
            capabilities = emptySet(),
            isUnfaithful = false,
            healthInsightsVersion = null,
            javascriptVersion = null,
            color = WatchColor.Unknown,
        )
    }
}
