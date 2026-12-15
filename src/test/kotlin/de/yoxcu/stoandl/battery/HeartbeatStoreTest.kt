package de.yoxcu.stoandl.battery

import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.putU16
import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.putU32
import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.synthetic567
import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.synthetic569
import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.synthetic573
import de.yoxcu.stoandl.battery.HeartbeatLayoutTest.Companion.synthetic579
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The heartbeat store end to end: a record goes in through [HeartbeatStore.record] exactly as the
 * watch sends it, and comes back out through the read surface the D-Bus methods use. Fw ≥ 4.33
 * sends 567 B / v3, which no layout row covered, so the activity views read nothing from it.
 */
class HeartbeatStoreTest {
    private val dir: File = Files.createTempDirectory("stoandl-hb").toFile()
    private val store = HeartbeatStore(retentionDays = 36500, baseDir = dir).also { it.start() }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A plausible hour on fw 4.38: 73.42 %, 3.912 V, 1.5 % measured drop, discharging all hour. */
    private val hour = mapOf(
        "battery_soc_pct" to 7342L,
        "battery_soc_pct_drop" to 150L,
        "battery_voltage" to 3912L,
        "battery_voltage_delta" to 12L,
        "battery_tte_s" to 36_000L,
        "battery_charge_time_ms" to 0L,
        "battery_discharge_duration_ms" to 3_600_000L,
        "backlight_on_time_ms" to 60_000L,
        "backlight_avg_intensity_pct" to 50L,
        "hrm_on_time_ms" to 900_000L,
        "notification_received_count" to 7L,
        "notification_received_dnd_count" to 2L,
        "connectivity_connected_time_ms" to 3_500_000L,
    )

    @Test
    fun v3RecordFeedsEveryView() {
        store.record(synthetic567(overrides = hour), "SER1", "v4.38.2")

        val point = store.history("SER1", 0).single()
        assertEquals(73.42, point.level)
        assertEquals(3.912, point.voltage)

        val a = store.activity("SER1", 0).single()
        assertEquals(1_790_000_000L, a.ts)
        assertEquals(1.5, a.socDropPct)
        assertEquals(3_600_000L, a.intervalMs)
        assertEquals(60_000L, a.backlightMs)
        assertEquals(50, a.backlightIntensityPct)
        assertEquals(900_000L, a.hrmMs)
        assertEquals(7L, a.notifCount)
        assertEquals(2L, a.notifDndCount)
        assertEquals(3_500_000L, a.btConnectedMs, "connectivity_connected_time_ms @515 on v3, not @519")

        val slices = store.power("SER1", 0)
        assertTrue(slices.isNotEmpty())
        assertTrue(abs(slices.sumOf { it.estDrainPct } - 1.5) < 1e-9, "slices sum to the measured drop")

        val dump = assertNotNull(store.latestDump("SER1"))
        assertTrue(dump.known)
        assertEquals(567 to 3, dump.size to dump.version)
        assertEquals(101, dump.metrics.size)
        assertEquals((0 until 20).joinToString("") { "%02x".format(0xA0 + it) }, dump.buildId)
    }

    @Test
    fun fw446RecordFeedsEveryView() {
        // 569 B / v3 (fw 4.46.0 through 4.47.3): two mid-record metrics gone, so the counters sit 10 B earlier.
        store.record(synthetic569(overrides = hour), "T2", "v4.47.3")

        assertEquals(73.42, store.history("T2", 0).single().level)
        val a = store.activity("T2", 0).single()
        assertEquals(1.5, a.socDropPct)
        assertEquals(900_000L, a.hrmMs)
        assertEquals(7L, a.notifCount, "notification_received_count @292")
        assertEquals(2L, a.notifDndCount)
        assertEquals(3_500_000L, a.btConnectedMs, "connectivity_connected_time_ms @505")
        assertTrue(store.power("T2", 0).isNotEmpty())

        val dump = assertNotNull(store.latestDump("T2"))
        assertTrue(dump.known)
        assertEquals(569 to 3, dump.size to dump.version)
        assertEquals(102, dump.metrics.size)
    }

    @Test
    fun fw448RecordFeedsEveryView() {
        // 573 B / v3 (fw 4.48.0 on): ram_used_ms inserted @413, so the counters behind it sit 4 B later.
        val texts = mapOf("watchface_name" to "Tic Toc", "watchface_uuid" to "{$A}")
        store.record(synthetic573(overrides = hour, texts = texts), "T2", "v4.48.1")

        assertEquals(73.42, store.history("T2", 0).single().level)
        val a = store.activity("T2", 0).single()
        assertEquals(1.5, a.socDropPct)
        assertEquals(7L, a.notifCount, "notification_received_count @292, in front of the insert")
        assertEquals(3_500_000L, a.btConnectedMs, "connectivity_connected_time_ms @509")
        assertEquals(A, a.watchfaceUuid)
        assertEquals("Tic Toc", a.watchfaceName)

        val dump = assertNotNull(store.latestDump("T2"))
        assertTrue(dump.known)
        assertEquals(573 to 3, dump.size to dump.version)
        assertEquals(103, dump.metrics.size)
        assertEquals(8001L, dump.metrics.single { it.name == "ram_used_ms" }.raw, "ram_used_ms @413")
    }

    @Test
    fun powerFloorFollowsTheBoard() {
        // The System slice's current is the board's idle current: 0.13 mA on a Time 2 (obelix)
        // against the 1 mA default, so the same hours give System a smaller share there.
        store.record(synthetic573(overrides = hour), "T2", "v4.48.3")
        val fallback = store.power("T2", 0)
        val obelix = store.power("T2", 0, WatchHardwarePlatform.CORE_OBELIX_PVT)
        fun system(s: List<PowerSlice>) = s.single { it.category == HeartbeatStore.CAT_SYSTEM }.sharePct
        assertTrue(system(obelix) < system(fallback), "${system(obelix)} vs ${system(fallback)}")
        for (s in listOf(fallback, obelix)) {
            assertTrue(abs(s.sumOf { it.estDrainPct } - 1.5) < 1e-9, "slices sum to the measured drop")
        }
        assertEquals(0.13, HeartbeatStore.idleFloorMa(WatchHardwarePlatform.CORE_OBELIX_BIGBOARD_2))
        assertEquals(0.084, HeartbeatStore.idleFloorMa(WatchHardwarePlatform.CORE_ASTERIX))
        assertEquals(1.0, HeartbeatStore.idleFloorMa(WatchHardwarePlatform.CORE_GETAFIX_DVT2))
        assertEquals(1.0, HeartbeatStore.idleFloorMa(WatchHardwarePlatform.PEBBLE_SNOWY_DVT))

        // An hour with nothing but the floor: System gets the whole measured drop.
        val idle = listOf(
            "backlight_on_time_ms", "vibrator_on_time_ms", "speaker_on_time_ms", "hrm_on_time_ms",
            "task_cpu_bt_host_pct", "task_cpu_bt_controller_pct", "task_cpu_bt_hci_pct", "task_cpu_app_pct",
            "task_cpu_worker_pct", "task_cpu_kernel_main_pct", "task_cpu_kernel_background_pct",
        ).associateWith { 0L }
        store.record(synthetic573(overrides = hour + idle), "IDLE", "v4.48.3")
        val only = store.power("IDLE", 0, WatchHardwarePlatform.CORE_OBELIX_PVT).single()
        assertEquals(HeartbeatStore.CAT_SYSTEM, only.category)
        assertEquals(1.5, only.estDrainPct, 1e-9)
        assertEquals(100.0, only.sharePct, 1e-9)
    }

    @Test
    fun oldLayoutReadsTheBatteryBlockAtItsOwnOffsets() {
        // fw 4.10.0 (507 B / v1) has no stack_free_*_syscall_bytes, so its battery block starts
        // at 94, not 102. Offsets from `hb_layouts_from_source.py --offsets v4.10.0`.
        val p = ByteArray(507).also { it[0] = 1 }
        p.putU32(94, 5000); p.putU16(98, 100) // battery_soc_pct
        p.putU32(100, 100); p.putU16(104, 100) // battery_soc_pct_drop
        p.putU32(106, 3800); p.putU16(110, 1000) // battery_voltage
        p.putU16(116, 1000) // battery_voltage_delta scale
        p.putU32(126, 3_600_000) // battery_discharge_duration_ms
        p.putU16(190, 100) // cpu_running_pct scale @186
        p.putU32(290, 4) // notification_received_count
        store.record(p, "OLD", "v4.10.0")

        assertEquals(50.0, store.history("OLD", 0).single().level)
        val a = store.activity("OLD", 0).single()
        assertEquals(1.0, a.socDropPct)
        assertEquals(4L, a.notifCount)
        assertEquals(0L, a.speakerMs, "fw 4.10.0 emits speaker metrics, all zero here")
        assertEquals(87, assertNotNull(store.latestDump("OLD")).metrics.size)
    }

    @Test
    fun unknownLayoutKeepsBatteryButDecodesNoMetrics() {
        // A future layout that appended metrics: the battery block still sits where the newest
        // known layout has it and proves itself, but nothing past it is trusted.
        val p = synthetic567(overrides = hour).copyOf(571).also { it[0] = 4 }
        store.record(p, "NEW", "v4.40.0")

        assertEquals(73.42, store.history("NEW", 0).single().level)
        assertTrue(store.activity("NEW", 0).isEmpty())
        assertTrue(store.power("NEW", 0).isEmpty())
        val dump = assertNotNull(store.latestDump("NEW"))
        assertFalse(dump.known)
        assertTrue(dump.metrics.isEmpty())
    }

    @Test
    fun unknownLayoutWithoutAValidBatteryBlockIsNotDecoded() {
        // Charge + discharge is not about an hour, so the structural fallback refuses.
        val p = synthetic567(overrides = hour + ("battery_discharge_duration_ms" to 60_000L)).copyOf(571)
            .also { it[0] = 4 }
        store.record(p, "BAD", "v4.40.0")

        assertFalse(store.hasData("BAD"))
        assertTrue(store.history("BAD", 0).isEmpty())
        assertFalse(assertNotNull(store.latestDump("BAD")).known)
    }

    /** An hour with [face] on the wrist the whole time, [drop] % used; [extra] overrides metrics. */
    private fun faceHour(k: Int, face: String, drop: Double, extra: Map<String, Long> = emptyMap(), fw446: Boolean = false): ByteArray {
        val values = hour + mapOf(
            "battery_soc_pct_drop" to Math.round(drop * 100),
            "watchface_time_ms" to 3_600_000L,
        ) + extra
        val texts = mapOf("watchface_name" to (FACES[face] ?: ""), "watchface_uuid" to (if (face.isEmpty()) "" else "{$face}"))
        val ts = T0 + k * 3600L
        return if (fw446) synthetic569(ts, values, texts) else synthetic579(ts, values, texts)
    }

    @Test
    fun watchfaceDrainCountsOnlyWholeDischargingHoursOfOneFace() {
        val hours = listOf(
            faceHour(0, A, 9.0), // no hour before it: not counted
            faceHour(1, A, 1.0),
            faceHour(2, A, 1.2, fw446 = true), // a 4.46 record in the middle reads the same
            faceHour(3, A, 1.4),
            faceHour(4, B, 5.0), // switched to B during this hour
            faceHour(5, B, 2.0),
            faceHour(6, B, 3.0),
            faceHour(7, B, 4.0, mapOf("battery_charge_time_ms" to 1_800_000L, "battery_discharge_duration_ms" to 1_800_000L)),
            faceHour(8, B, 9.0, mapOf("watchface_time_ms" to 1_000_000L)), // a workout app took the hour
            faceHour(9, "", 1.0), // names no face
            faceHour(10, A, 1.0), // the hour before named none
            faceHour(12, A, 7.0), // hour 11 is missing: the face may have changed in between
        )
        hours.forEach { store.record(it, "T2", "v4.41.1") }

        assertEquals(A, store.activity("T2", 0).first().watchfaceUuid, "braces stripped")
        assertEquals("Tic Toc", store.activity("T2", 0).first().watchfaceName)
        assertNull(store.activity("T2", 0)[9].watchfaceUuid)

        val faces = store.watchfaces("T2", 0)
        assertEquals(listOf(A, B), faces.map { it.uuid })
        val a = faces[0]
        assertEquals("Tic Toc", a.name)
        assertEquals(3.0, a.hours, 1e-9)
        assertEquals(1.2, a.dropPerHour, 1e-9)
        assertEquals(T0 + 3 * 3600L, a.lastSeen)
        assertTrue(a.few, "under six hours")
        assertTrue(a.current, "the newest record names A")
        val b = faces[1]
        assertEquals("Kalk", b.name)
        assertEquals(2.0, b.hours, 1e-9)
        assertEquals(2.5, b.dropPerHour, 1e-9)
        assertFalse(b.current)

        // The window filters the counted hours, not the hour before them (hour 4, before the window).
        assertEquals(listOf(B to 2.0), store.watchfaces("T2", T0 + 5 * 3600L).map { it.uuid to it.hours })
    }

    @Test
    fun watchfaceDrainIgnoresFirmwareThatNamesTheFaceOnlyAtLaunch() {
        // Before 4.39 (567 B) a record named the face only in an hour that launched one.
        val texts = mapOf("watchface_name" to "Kalk", "watchface_uuid" to "{$B}")
        val values = hour + ("watchface_time_ms" to 3_600_000L)
        for (k in 0..3) store.record(synthetic567(T0 + k * 3600L, values, texts), "OLD", "v4.38.2")

        assertNull(store.activity("OLD", 0).last().watchfaceUuid)
        assertTrue(store.watchfaces("OLD", 0).isEmpty())
    }

    private companion object {
        const val T0 = 1_790_000_000L
        const val A = "8f3c8985-1a2b-4c3d-9e8f-0123456789ab"
        const val B = "5e5da3f1-0000-4000-8000-00000000000b"
        val FACES = mapOf(A to "Tic Toc", B to "Kalk")
    }
}
