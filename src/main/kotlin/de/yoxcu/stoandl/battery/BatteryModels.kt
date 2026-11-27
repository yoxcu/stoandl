package de.yoxcu.stoandl.battery

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide per-file locks for the battery NDJSON stores. Append, prune (read→truncate→rewrite) and
 * read all run on different threads (libpebble's DataLogging thread, the collector scope, the D-Bus
 * incoming thread), and a store may be rebuilt on a `battery.*` config change while the previous
 * instance still has an append in flight. Keying the lock by canonical path (not by instance) serialises
 * all access to a given file across every store instance, so a reader never sees a half-rewritten file
 * and a prune never clobbers a concurrent append. Locks are cheap and few (one per watch file).
 */
internal object BatteryFileLocks {
    private val locks = ConcurrentHashMap<String, Any>()
    private fun lockFor(file: File): Any = locks.getOrPut(runCatching { file.canonicalPath }.getOrDefault(file.path)) { Any() }
    fun <T> withLock(file: File, block: () -> T): T = synchronized(lockFor(file), block)
}

/**
 * Shared data shapes for the battery-insights feature, so the two data sources present a single,
 * uniform surface to the D-Bus/GUI layer.
 *
 * There are two sources, in priority order:
 *  - **heartbeat** ([HeartbeatStore]) — the watch's analytics native-heartbeat blob (soc at
 *    centi-percent, real voltage/mV, the firmware's own time-to-empty, a measured charge signal).
 *    This is the source of truth, and the only one that also works over Bluetooth Classic and
 *    backfills across disconnects.
 *  - **gatt** ([BatteryStore]) — the BLE GATT 0x180F battery level (integer %, level-only). A lean
 *    fallback used only when the heartbeat has no validated data for a watch (e.g. before the first
 *    hourly heartbeat arrives, or if a firmware layout change makes the blob undecodable).
 */

/** One point in a battery %-over-time series. [level] is 0–100 percent (heartbeat carries fractional
 *  centi-percent; GATT integers). [voltage] (volts) is present only for the heartbeat source. */
data class BatteryPoint(
    /** Epoch seconds — the watch's own record timestamp for heartbeat, host receive time for GATT. */
    val ts: Long,
    val level: Double,
    /** `heartbeat` or `gatt`. */
    val source: String,
    val voltage: Double? = null,
)

/** Derived battery insights, computed by whichever source is chosen for a watch. */
data class BatteryInsights(
    val level: Double,
    val charging: Boolean,
    /** Percent per hour while discharging; 0.0 when charging or not enough data. */
    val dischargePerHour: Double,
    /** Estimated hours until empty; -1.0 when charging or unknown. For the heartbeat source this is
     *  the firmware's own `battery_tte_s` when available, else a computed estimate. */
    val hoursRemaining: Double,
    val chargeSessions7d: Int,
    /** Epoch seconds of the most recent observed charge; -1 when never seen. */
    val lastChargedEpoch: Long,
    val min24h: Double,
    val max24h: Double,
    val sampleCount: Int,
    /** Battery voltage in volts; null for the GATT source (level-only). */
    val voltage: Double?,
    /** `heartbeat` or `gatt` — which source produced these insights. */
    val source: String,
)

/**
 * Per-interval subsystem activity + event counters decoded from one native-heartbeat record — the
 * richer fields beyond the battery block. These power the drop-per-hour bar, the power-attribution
 * breakdown and the notification overlay. Every field is already present in the record stoandl stores
 * raw (base64), so [HeartbeatStore.activity] re-decodes them across the whole retained history — no new
 * capture, retroactive by construction.
 *
 * On-times are milliseconds within the (~1 h) heartbeat interval; percentages are 0–100. CPU per-task
 * percentages are the firmware's `task_cpu_*_pct` (BT is `bt_host + bt_controller + bt_hci`, kernel is
 * `kernel_main + kernel_background`).
 */
data class HeartbeatActivity(
    /** The watch's own record timestamp (epoch seconds). */
    val ts: Long,
    /** State of charge at the record, 0–100 %. */
    val socPct: Double,
    /** Firmware's own SoC drop over the interval, percent; null when absent/implausible. */
    val socDropPct: Double?,
    /** Wall time the record covers, ms (`charge_time_ms + discharge_duration_ms`); ~3.6e6 for a full hour. */
    val intervalMs: Long,
    /** Of that, time on the charger, ms (`battery_charge_time_ms`); 0 for an hour off the charger. */
    val chargeMs: Long,
    val backlightMs: Long,
    val backlightIntensityPct: Int,
    val vibratorMs: Long,
    val vibratorStrengthPct: Int,
    val speakerMs: Long,
    val speakerVolumePct: Int,
    val hrmMs: Long,
    val phoneCallMs: Long,
    /** Time a watchface was in the foreground this interval, ms (`watchface_time_ms`). */
    val watchfaceMs: Long,
    /** The face on the wrist (`watchface_uuid`, lowercase, no braces) and its name; null before fw
     *  4.39, which named the face only in the hour it launched, and when the record names none. */
    val watchfaceUuid: String?,
    val watchfaceName: String?,
    /** BT connected on-time, ms (`connectivity_connected_time_ms`). */
    val btConnectedMs: Long,
    val cpuRunningPct: Double,
    val cpuAppPct: Double,
    val cpuBtPct: Double,
    val cpuWorkerPct: Double,
    val cpuKernelPct: Double,
    /** Notifications the watch received this interval (`notification_received_count`). */
    val notifCount: Long,
    /** Of those, ones received while in Quiet Time (`notification_received_dnd_count`). */
    val notifDndCount: Long,
    val phoneCallCount: Long,
)

/**
 * One slice of the battery-drain attribution breakdown (the "what drew power" pie). [estDrainPct] is the
 * subsystem's estimated share of battery drained over the window, in **percent of full charge** — the
 * window's measured SoC drop apportioned by a modeled current × on-time weight (0.0 when the window has
 * no measured discharge to anchor to, e.g. an all-charging window; then only [sharePct] is meaningful).
 * [sharePct] is its share of the modeled drain (the pie slice). This is a modeled **estimate**, not
 * metered energy: the record carries no per-subsystem mAh, so representative average currents weight the
 * on-times. "Display" is proxied by the backlight; "System" is the always-on floor.
 */
data class PowerSlice(val category: String, val estDrainPct: Double, val sharePct: Double)

/**
 * The measured drain while one watchface was on the wrist (the Battery page's Watchfaces card): the
 * firmware's hourly SoC drop summed over the hours that count for the face, divided by those hours.
 * An hour counts only when it and the hour before both name the face, it was off the charger, and
 * the face was in the foreground for most of it (see [HeartbeatStore.watchfaces]). Everything else
 * the watch did in those hours counts too, so it is not the face's own cost. [few] marks fewer than
 * six hours; [current] the face the newest record names.
 */
data class WatchfaceDrain(
    val uuid: String,
    val name: String?,
    val hours: Double,
    val dropPerHour: Double,
    /** Watch timestamp (epoch seconds) of the face's newest counted hour. */
    val lastSeen: Long,
    val few: Boolean,
    val current: Boolean,
)

/** The latest decoded battery fields from a single native-heartbeat record. */
data class BatterySnapshot(
    /** The watch's own record timestamp (epoch seconds). */
    val watchTs: Long,
    /** State of charge, 0–100 %. */
    val socPct: Double,
    /** Battery voltage in volts. */
    val voltage: Double,
    /** Change in voltage over the heartbeat interval, volts (signed). */
    val voltageDelta: Double,
    /** Firmware's own estimated time-to-empty in seconds (0 when not estimated / charging). */
    val tteSeconds: Long,
    /** Time spent charging during the interval, ms (>0 ⇒ was on charger). */
    val chargeMs: Long,
    /** Time spent discharging during the interval, ms. */
    val dischargeMs: Long,
    /** True when the watch was on the charger during the interval (`chargeMs > 0`). */
    val charging: Boolean,
    /** Host receive time (epoch seconds). */
    val rxTs: Long,
)
