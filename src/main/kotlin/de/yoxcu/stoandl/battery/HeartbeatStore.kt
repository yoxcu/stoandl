package de.yoxcu.stoandl.battery

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.util.toNdjson
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64

private val log = KotlinLogging.logger {}

/**
 * The **primary** battery source: the watch's analytics *native heartbeat*.
 *
 * PebbleOS emits one `native_heartbeat_record` per hour over the DataLogging Service (system tag 87,
 * all-zero UUID). libpebble3 already routes those items to `WebServices.uploadAnalyticsHeartbeat`,
 * which stoandl owns — so capturing them needs no fork change. The official Core app forwards the same
 * blob to a cloud service that computes its battery insights; stoandl decodes the battery fields
 * locally instead.
 *
 * The record is a `struct PACKED native_heartbeat_record` (little-endian ARM, copied raw to the DLS
 * byte array): a 29 B header (`version:u8 @0 | timestamp:u64 @1 | build_id:u8[20] @9`) followed by
 * the metrics of PebbleOS `analytics.def` in declaration order. Which metrics, and so every offset,
 * depends on the firmware release: [HeartbeatLayouts] holds the table and derives the offsets for
 * each released `(size, version)`, and everything here reads fields **by name** through it. On
 * current firmware (≥ 4.48.0) the record is 573 B / version 3 with 103 metrics.
 *
 * [decode] reads the battery block (state of charge, voltage, time-to-empty, charge/discharge time).
 * [decodeActivity] reads the per-subsystem on-times, CPU residency and event counters behind the
 * drop / power-attribution / notification views, from the stored raw blob.
 *
 * Decoding is **strictly guarded**: we decode only when `(size, version)` names a released layout
 * (see `HeartbeatLayouts.LAYOUTS`), the on-wire scale fields match the compile-time constants, and
 * the values are physically plausible. [decode] alone also accepts an unknown layout whose battery
 * block proves itself (see there). On any mismatch we still persist the **raw** blob (base64) +
 * header so the exact firmware build can be identified and the layout added later — we never emit a
 * guessed value. Every record (decoded or not) keeps its raw bytes, so the file is a lossless local
 * capture, and adding a layout to `HeartbeatLayouts` retroactively recovers every record already on disk.
 *
 * Layout: one append-only NDJSON file per watch, keyed by serial:
 *
 *     <configDir>/battery/heartbeat/<serial>.ndjson
 */
class HeartbeatStore(
    private val retentionDays: Int,
    private val baseDir: File = defaultDir(),
) {
    fun start() {
        baseDir.mkdirs()
        runCatching { baseDir.listFiles { f -> f.isFile && f.name.endsWith(".ndjson") }?.forEach { pruneFile(it.name.removeSuffix(".ndjson")) } }
            .onFailure { log.warn(it) { "heartbeat prune failed" } }
        log.info { "Battery analytics-heartbeat capture enabled → ${baseDir.path} (retention ${retentionDays}d)" }
    }

    /** Handle one `native_heartbeat_record` payload (called from the WebServices override). Decodes the
     *  battery fields when the layout is trusted; always persists the raw blob + header. */
    fun record(payload: ByteArray, serial: String, fwVersion: String) {
        runCatching { store(payload, serial, fwVersion) }.onFailure { log.warn(it) { "heartbeat record failed" } }
    }

    private fun store(payload: ByteArray, serial: String, fwVersion: String) {
        val rx = System.currentTimeMillis() / 1000
        val key = keyFor(serial)
        val version = if (payload.isNotEmpty()) payload[0].toInt() and 0xFF else -1
        val hasHeader = payload.size >= HeartbeatLayouts.HEADER_SIZE
        val buildId = if (hasHeader) payload.hex(HeartbeatLayouts.BUILD_ID_OFF, HeartbeatLayouts.BUILD_ID_LEN) else ""
        val snap = decode(payload, rx)

        val row = buildJsonObject {
            put("rx", rx)
            put("decoded", snap != null)
            if (version >= 0) put("version", version)
            if (buildId.isNotEmpty()) put("build_id", buildId)
            put("fw", fwVersion)
            put("size", payload.size)
            if (snap != null) {
                put("watch_ts", snap.watchTs)
                put("soc", snap.socPct)
                put("voltage", snap.voltage)
                put("voltage_delta", snap.voltageDelta)
                put("tte_s", snap.tteSeconds)
                put("charge_ms", snap.chargeMs)
                put("discharge_ms", snap.dischargeMs)
                put("charging", snap.charging)
            } else if (hasHeader) {
                put("watch_ts", payload.u64le(1))
            }
            put("raw", Base64.getEncoder().encodeToString(payload))
        }
        File(baseDir, "$key.ndjson").let { f -> BatteryFileLocks.withLock(f) { f.appendText(listOf(row).toNdjson()) } }

        if (snap != null) {
            log.debug { "heartbeat $serial: ${snap.socPct}% ${snap.voltage}V charging=${snap.charging} (tte=${snap.tteSeconds}s)" }
        } else {
            log.warn {
                "analytics heartbeat undecodable (size=${payload.size} version=$version " +
                    "first16=${payload.hex(0, minOf(16, payload.size))}) — captured raw for $serial"
            }
        }
        runCatching { pruneFile(key) }.onFailure { log.debug(it) { "heartbeat prune failed" } }
    }

    /**
     * Decode the richer subsystem-activity + event-counter fields (drop / power / notifications), or
     * null when the layout isn't trusted. Same trust gate as [decode] plus the CPU-percent scale
     * field, but no structural fallback: these fields reach past the region that moves between
     * layouts, so they cannot be validated in place. Every value read here lives in the same guarded
     * record, so it backfills from the stored raw. A metric the watch's release does not emit yet
     * (the speaker and per-task CPU metrics on the oldest layouts) reads as 0.
     */
    private fun decodeActivity(p: ByteArray): HeartbeatActivity? {
        val l = HeartbeatLayouts.of(p) ?: return null
        if (l.scale(p, SOC) != 100 || l.scale(p, VOLTAGE) != 1000) return null
        if (l.scale(p, "cpu_running_pct") != 100) return null // a mismatch signals layout drift
        val soc = (l.u32(p, SOC) ?: return null) / 100.0
        if (soc !in 0.0..100.0) return null
        fun u32(name: String): Long = l.u32(p, name) ?: 0L
        fun pct(name: String): Int = u32(name).toInt().coerceIn(0, 100)
        // Scaled percentages carry an inline u16 scale right after the u32 value; divide by it.
        fun scaled(name: String): Double = l.scaled(p, name) ?: 0.0
        // Before fw 4.39 the face strings were cleared after every heartbeat and set only when a face
        // launched, so a record named a face only for an hour that launched one (PebbleOS 8f40b2ab5).
        val namesFace = compareReleases(l.fw, FACE_EVERY_HEARTBEAT) >= 0
        return HeartbeatActivity(
            ts = p.u64le(1),
            socPct = soc,
            socDropPct = l.scaled(p, SOC_DROP)?.takeIf { it in 0.0..100.0 },
            intervalMs = u32(CHARGE_MS) + u32(DISCHARGE_MS),
            chargeMs = u32(CHARGE_MS),
            backlightMs = u32("backlight_on_time_ms"),
            backlightIntensityPct = pct("backlight_avg_intensity_pct"),
            vibratorMs = u32("vibrator_on_time_ms"),
            vibratorStrengthPct = pct("vibrator_avg_strength_pct"),
            speakerMs = u32("speaker_on_time_ms"),
            speakerVolumePct = pct("speaker_avg_volume_pct"),
            hrmMs = u32("hrm_on_time_ms"),
            phoneCallMs = u32("phone_call_time_ms"),
            watchfaceMs = u32("watchface_time_ms"),
            watchfaceUuid = if (namesFace) faceUuid(l.str(p, "watchface_uuid")) else null,
            watchfaceName = if (namesFace) l.str(p, "watchface_name")?.ifEmpty { null } else null,
            btConnectedMs = u32("connectivity_connected_time_ms"),
            cpuRunningPct = scaled("cpu_running_pct"),
            cpuAppPct = scaled("task_cpu_app_pct"),
            cpuBtPct = scaled("task_cpu_bt_host_pct") + scaled("task_cpu_bt_controller_pct") +
                scaled("task_cpu_bt_hci_pct"),
            cpuWorkerPct = scaled("task_cpu_worker_pct"),
            cpuKernelPct = scaled("task_cpu_kernel_main_pct") + scaled("task_cpu_kernel_background_pct"),
            notifCount = u32("notification_received_count"),
            notifDndCount = u32("notification_received_dnd_count"),
            phoneCallCount = u32("phone_call_incoming_count"),
        )
    }

    /** Whether we have at least one *decoded* heartbeat for [serialQuery] — the gate the read layer uses
     *  to decide "heartbeat is the source of truth for this watch" vs. falling back to the GATT series. */
    fun hasData(serialQuery: String): Boolean = readDecoded(resolveKey(serialQuery)).isNotEmpty()

    /** The battery %-over-time series (soc + voltage), newest last, filtered to `ts >= sinceEpoch`. */
    fun history(serialQuery: String, sinceEpoch: Long): List<BatteryPoint> =
        readDecoded(resolveKey(serialQuery)).filter { it.ts >= sinceEpoch }.sortedBy { it.ts }
            .map { BatteryPoint(ts = it.ts, level = it.soc, source = SOURCE, voltage = it.voltage) }

    /** Derived insights from the heartbeat series, or null when there are no decoded records. */
    fun insights(serialQuery: String): BatteryInsights? {
        val rows = readDecoded(resolveKey(serialQuery)).sortedBy { it.ts }
        if (rows.isEmpty()) return null
        val last = rows.last()
        val now = last.ts

        // Discharge rate from soc drops over discharging intervals in the recent window.
        var dropSum = 0.0
        var dischargeSecs = 0.0
        val w = rows.filter { it.ts >= now - RATE_WINDOW_S }
        for (k in 1 until w.size) {
            val dl = w[k].soc - w[k - 1].soc
            val dt = (w[k].ts - w[k - 1].ts).toDouble()
            if (dl < 0 && dt > 0) { dropSum += -dl; dischargeSecs += dt }
        }
        val dischargePerHour = if (dischargeSecs > 0) dropSum / (dischargeSecs / 3600.0) else 0.0
        val hoursRemaining = when {
            last.charging -> -1.0
            last.tteS > 0 -> last.tteS / 3600.0 // firmware's own time-to-empty estimate
            dischargePerHour > 0 -> last.soc / dischargePerHour
            else -> -1.0
        }

        // Charge sessions in the last 7 days: maximal runs of charging heartbeats (charge_ms > 0).
        var sessions = 0
        var lastCharged = -1L
        var inCharge = false
        for (r in rows.filter { it.ts >= now - WEEK_S }) {
            if (r.chargeMs > 0) { if (!inCharge) { sessions++; inCharge = true }; lastCharged = r.ts }
            else inCharge = false
        }
        if (lastCharged < 0) rows.lastOrNull { it.chargeMs > 0 }?.let { lastCharged = it.ts }

        val day = rows.filter { it.ts >= now - DAY_S }
        return BatteryInsights(
            level = last.soc,
            charging = last.charging,
            dischargePerHour = dischargePerHour,
            hoursRemaining = hoursRemaining,
            chargeSessions7d = sessions,
            lastChargedEpoch = lastCharged,
            min24h = day.minOfOrNull { it.soc } ?: last.soc,
            max24h = day.maxOfOrNull { it.soc } ?: last.soc,
            sampleCount = rows.size,
            voltage = last.voltage,
            source = SOURCE,
        )
    }

    /** Per-interval subsystem activity (drop, notifications, on-times), newest last, `ts >= sinceEpoch`.
     *  Re-decoded from each row's stored raw blob, so it backfills across the whole retained history. */
    fun activity(serialQuery: String, sinceEpoch: Long): List<HeartbeatActivity> =
        readRaw(resolveKey(serialQuery)).mapNotNull { decodeActivity(it) }
            .filter { it.ts >= sinceEpoch }.sortedBy { it.ts }

    /**
     * Aggregate the window's subsystem activity into a battery-drain attribution breakdown (the pie).
     *
     * Two steps. **(1) Energy model:** each subsystem's active time is weighted by an estimated average
     * current ([MA_BACKLIGHT] etc.) to turn "time on" into "charge drawn" (mA × on-time ∝ energy) —
     * analog loads by on-time × intensity (backlight/speaker) or raw on-time (vibration/HRM), compute by
     * CPU-active fraction × interval. BT uses the BT-stack CPU time (`bt_host+controller+hci`), not the
     * connected on-time (an idle-but-connected link draws little). A [CAT_SYSTEM] floor
     * ([idleFloorMa] of the watch's [board] × the whole interval) models the always-on baseline (MCU
     * sleep, LCD retention), so measured drain has somewhere to go other than the load that merely
     * happens to be on the longest.
     *
     * **(2) Anchor to measured drain:** each interval's own measured SoC drop (`soc_pct_drop`) is split
     * across its subsystems by their charge weight, and the results summed. So [PowerSlice.estDrainPct]
     * is a real percent of battery (all slices sum to the window's measured drop) and [PowerSlice.sharePct]
     * is its share of it. A window with no measured discharge (all charging) falls back to the unanchored
     * charge model for the shares, reporting `estDrainPct = 0` (no measured magnitude to give).
     *
     * Still an estimate, not metered energy: currents are representative constants (see [MA_BACKLIGHT]) and
     * drain in intervals with no modeled activity isn't attributed. Returns slices sorted by share desc,
     * dropping zero contributors; empty when there's no data.
     */
    fun power(serialQuery: String, sinceEpoch: Long, board: WatchHardwarePlatform? = null): List<PowerSlice> {
        val rows = activity(serialQuery, sinceEpoch)
        if (rows.isEmpty()) return emptyList()
        val floorMa = idleFloorMa(board)
        // drain: measured SoC drop (%) apportioned by the energy model (the anchored, honest number).
        // model: raw modeled charge (mA·ms), the fallback for windows with no measured discharge.
        // Insertion order = stable legend order on ties.
        val drain = LinkedHashMap<String, Double>()
        val model = LinkedHashMap<String, Double>()
        fun accum(map: LinkedHashMap<String, Double>, cat: String, v: Double) {
            if (v > 0) map[cat] = (map[cat] ?: 0.0) + v
        }
        for (r in rows) {
            val period = if (r.intervalMs > 0) r.intervalMs.toDouble() else HEARTBEAT_PERIOD_MS
            // Per-subsystem modeled charge for this interval (mA × on-time ∝ energy).
            val q = LinkedHashMap<String, Double>()
            fun draw(cat: String, onMs: Double, mA: Double) { if (onMs > 0 && mA > 0) q[cat] = mA * onMs }
            draw(CAT_SYSTEM, period, floorMa) // always-on floor across the whole interval
            draw(CAT_DISPLAY, r.backlightMs * (r.backlightIntensityPct / 100.0), MA_BACKLIGHT)
            draw(CAT_VIBRATION, r.vibratorMs.toDouble(), MA_VIBRATION)
            draw(CAT_SPEAKER, r.speakerMs * (r.speakerVolumePct / 100.0), MA_SPEAKER)
            draw(CAT_HRM, r.hrmMs.toDouble(), MA_HRM)
            draw(CAT_BLUETOOTH, (r.cpuBtPct / 100.0) * period, MA_BLE)
            draw(CAT_CPU, ((r.cpuAppPct + r.cpuWorkerPct + r.cpuKernelPct) / 100.0) * period, MA_CPU)
            val qTotal = q.values.sum()
            if (qTotal <= 0) continue
            for ((c, v) in q) accum(model, c, v)
            // Anchor: apportion this interval's measured drop across subsystems by their charge weight.
            val drop = r.socDropPct ?: 0.0
            if (drop > 0) for ((c, v) in q) accum(drain, c, drop * v / qTotal)
        }
        val anchored = drain.values.sum() > 0
        val src = if (anchored) drain else model
        val total = src.values.sum()
        if (total <= 0) return emptyList()
        return src.entries
            .map { PowerSlice(it.key, if (anchored) it.value else 0.0, 100.0 * it.value / total) }
            .sortedByDescending { it.sharePct }
    }

    /**
     * The measured drain per watchface over the window (the Battery page's Watchfaces card), most
     * hours first.
     *
     * An hourly record counts for face X only when it and the record right before it (an hour
     * earlier, not after a gap) both name X, so the face did not change during the hour; it was off
     * the charger (`charge_ms` 0) with a measured `soc_pct_drop`; and the face was in the foreground
     * for at least [FACE_FOREGROUND_MIN] of it (`watchface_time_ms`), which drops hours a workout or
     * other app took over (the record goes on naming the face the user returns to). Per face the
     * counted drops are summed and divided by the counted hours. A face with fewer than [FEW_HOURS]
     * counted hours is kept but marked `few`. Only fw ≥ 4.39 names the face in every record (see
     * [HeartbeatActivity.watchfaceUuid]); older records count for no face.
     *
     * This is measured, not modeled, but it is the whole watch's drain in those hours: backlight,
     * notifications and heart-rate hours differ from day to day and count for whichever face was on.
     */
    fun watchfaces(serialQuery: String, sinceEpoch: Long): List<WatchfaceDrain> {
        val rows = activity(serialQuery, 0)
        val current = rows.lastOrNull()?.watchfaceUuid
        class Acc(var drop: Double = 0.0, var ms: Long = 0, var lastSeen: Long = 0, var name: String? = null)
        val faces = LinkedHashMap<String, Acc>()
        for ((prev, r) in rows.zipWithNext()) {
            if (r.ts < sinceEpoch) continue
            val face = r.watchfaceUuid ?: continue
            if (prev.watchfaceUuid != face) continue // switched during the hour, or no face before
            if (r.ts - prev.ts !in 1..INTERVAL_MAX_MS / 1000) continue // records missing in between
            val drop = r.socDropPct ?: continue
            if (r.chargeMs != 0L || r.intervalMs <= 0) continue
            if (r.watchfaceMs < FACE_FOREGROUND_MIN * r.intervalMs) continue
            val a = faces.getOrPut(face) { Acc() }
            a.drop += drop
            a.ms += r.intervalMs
            if (r.ts >= a.lastSeen) { a.lastSeen = r.ts; a.name = r.watchfaceName ?: a.name }
        }
        return faces.map { (uuid, a) ->
            val hours = a.ms / 3_600_000.0
            WatchfaceDrain(uuid, a.name, hours, a.drop / hours, a.lastSeen, hours < FEW_HOURS, uuid == current)
        }.sortedByDescending { it.hours }
    }

    // ---- internals -----------------------------------------------------------------------------

    /**
     * The most recent stored record for [serialQuery], with **every** metric its layout defines
     * decoded — the `Debug → Heartbeat` surface.
     *
     * Reads from the stored raw blob, so it shows every metric (104 on fw ≥ 4.39) even for records
     * that predate a layout being known (they decode as soon as the layout is added). Returns null when
     * the watch has no records at all; a record whose layout is unknown comes back with
     * [HeartbeatDump.known] false and no metrics, rather than guessed values.
     */
    fun latestDump(serialQuery: String): HeartbeatDump? {
        val file = File(baseDir, "${resolveKey(serialQuery)}.ndjson")
        if (!file.isFile) return null
        val last = BatteryFileLocks.withLock(file) { file.readLines() }.lastOrNull { it.isNotBlank() } ?: return null
        return runCatching {
            val o = Json.parseToJsonElement(last).jsonObject
            val raw = o["raw"]?.jsonPrimitive?.content?.let { Base64.getDecoder().decode(it) } ?: ByteArray(0)
            HeartbeatDump(
                watchTs = o["watch_ts"]?.jsonPrimitive?.long ?: 0L,
                rx = o["rx"]?.jsonPrimitive?.long ?: 0L,
                size = o["size"]?.jsonPrimitive?.int ?: raw.size,
                version = o["version"]?.jsonPrimitive?.int ?: -1,
                buildId = o["build_id"]?.jsonPrimitive?.content ?: "",
                fw = o["fw"]?.jsonPrimitive?.content ?: "",
                known = HeartbeatLayouts.of(raw) != null,
                metrics = HeartbeatLayouts.decodeAll(raw),
            )
        }.getOrNull()
    }

    private data class HbRow(
        val ts: Long, val soc: Double, val voltage: Double, val tteS: Long, val chargeMs: Long, val charging: Boolean,
    )

    private fun readDecoded(key: String): List<HbRow> {
        val file = File(baseDir, "$key.ndjson")
        if (!file.isFile) return emptyList()
        return BatteryFileLocks.withLock(file) { file.readLines() }.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@mapNotNull null
            runCatching {
                val o = Json.parseToJsonElement(line).jsonObject
                if (o["decoded"]?.jsonPrimitive?.booleanOrNull != true) {
                    // Retroactive backfill. A row captured under a layout we did not trust yet was
                    // written with decoded=false but KEPT its raw bytes (see [store]). Once that
                    // layout is added to HeartbeatLayouts the record becomes readable, so decode it here
                    // rather than leaving it stranded — no file rewrite, and every historical row
                    // recovers the moment its layout is known.
                    val b64 = o["raw"]?.jsonPrimitive?.content ?: return@runCatching null
                    val snap = decode(Base64.getDecoder().decode(b64), o["rx"]?.jsonPrimitive?.long ?: 0L)
                        ?: return@runCatching null
                    return@runCatching HbRow(
                        ts = snap.watchTs, soc = snap.socPct, voltage = snap.voltage,
                        tteS = snap.tteSeconds, chargeMs = snap.chargeMs, charging = snap.charging,
                    )
                }
                HbRow(
                    ts = o.getValue("watch_ts").jsonPrimitive.long,
                    soc = o.getValue("soc").jsonPrimitive.double,
                    voltage = o.getValue("voltage").jsonPrimitive.double,
                    tteS = o["tte_s"]?.jsonPrimitive?.long ?: 0L,
                    chargeMs = o["charge_ms"]?.jsonPrimitive?.long ?: 0L,
                    charging = o["charging"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }.getOrNull()
        }
    }

    /** The raw (base64-decoded) blob of every stored record for [key], in file order. Used by
     *  [activity]/[power] to re-decode the richer fields retroactively — every row keeps its raw bytes. */
    private fun readRaw(key: String): List<ByteArray> {
        val file = File(baseDir, "$key.ndjson")
        if (!file.isFile) return emptyList()
        return BatteryFileLocks.withLock(file) { file.readLines() }.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty()) return@mapNotNull null
            runCatching {
                val b64 = Json.parseToJsonElement(line).jsonObject["raw"]?.jsonPrimitive?.content ?: return@runCatching null
                Base64.getDecoder().decode(b64)
            }.getOrNull()
        }
    }

    private fun resolveKey(query: String): String {
        val want = keyFor(query)
        val keys = baseDir.listFiles { f -> f.isFile && f.name.endsWith(".ndjson") }
            ?.map { it.name.removeSuffix(".ndjson") } ?: emptyList()
        return keys.firstOrNull { it == want }
            ?: keys.firstOrNull { it.contains(want, ignoreCase = true) }
            ?: want
    }

    private fun pruneFile(key: String) {
        val file = File(baseDir, "$key.ndjson")
        if (!file.isFile) return
        val cutoff = System.currentTimeMillis() / 1000 - retentionDays.toLong() * DAY_S
        BatteryFileLocks.withLock(file) {
            val lines = file.readLines()
            val kept = lines.filter { raw ->
                val rx = runCatching { Json.parseToJsonElement(raw.trim()).jsonObject["rx"]?.jsonPrimitive?.long }.getOrNull()
                rx == null || rx >= cutoff // keep unparseable lines rather than lose data
            }
            if (kept.size != lines.size) file.writeText(kept.joinToString("") { "$it\n" })
        }
    }

    companion object {
        private const val SOURCE = "heartbeat"
        private const val DAY_S = 24L * 3600
        private const val WEEK_S = 7L * DAY_S
        private const val RATE_WINDOW_S = DAY_S
        private const val HEARTBEAT_PERIOD_MS = 3_600_000.0 // firmware HEARTBEAT_PERIOD_SEC, ms

        // Battery-drain attribution categories (see `power`). Display is proxied by the backlight (the
        // record has no display-on-time metric); Bluetooth is the BT-stack CPU time; System is the
        // always-on floor (MCU sleep + LCD retention) that would otherwise be misattributed to the
        // load with the longest on-time.
        internal const val CAT_SYSTEM = "System"
        internal const val CAT_DISPLAY = "Display"
        internal const val CAT_VIBRATION = "Vibration"
        internal const val CAT_SPEAKER = "Speaker"
        internal const val CAT_HRM = "Heart rate"
        internal const val CAT_BLUETOOTH = "Bluetooth"
        internal const val CAT_CPU = "CPU"

        // Representative average current per subsystem, milliamps — the power model. The record carries
        // only on-time / CPU-residency, never energy, so we weight each subsystem's active time by an
        // estimated draw to turn "time on" into "charge drawn" (mA × on-time ∝ energy). These are
        // ESTIMATES for a Pebble-class device (single-cell ~150 mAh, Cortex-M MCU) — representative,
        // not metered. Only the *ratios* between them shape the pie (the absolute magnitude is fixed by
        // the measured SoC drop we anchor to), and getting them wrong only re-skews shares — it never
        // touches the lossless raw capture. Tune against a hardware `analytics native metrics_dump` or
        // the official app's own breakdown. The always-on floor is per board, see idleFloorMa.
        private const val MA_BACKLIGHT = 25.0 // backlight LED at full intensity (scaled by intensity %)
        private const val MA_VIBRATION = 80.0 // ERM vibration motor (short, high-draw bursts)
        private const val MA_SPEAKER = 30.0   // speaker at full volume (scaled by volume %)
        private const val MA_HRM = 2.0        // PPG optical HR front-end (pulsed LED + AFE), averaged
        private const val MA_BLE = 8.0        // BLE radio averaged over BT-stack active CPU time
        private const val MA_CPU = 12.0       // MCU running non-BT tasks, averaged over active CPU time

        /** The always-on floor of a board without a measured idle current: MCU sleep + Sharp-LCD
         *  retention + RTC. The other MA_* constants were tuned against it. */
        private const val MA_SYSTEM = 1.0

        /**
         * The always-on floor (the [CAT_SYSTEM] slice's current) for [board], milliamps. Obelix and
         * Asterix use the idle current PebbleOS measured on them, which from 4.48.0 it hands their nRF
         * fuel gauge (fw 35251233b, `CONFIG_SERVICE_BATTERY_IDLE_CURRENT_UA`: Obelix 130 µA, Asterix
         * 84 µA); every other board (Getafix, the classic watches, an unknown one) keeps [MA_SYSTEM].
         *
         * One step of the open calibration (TESTING §5.29L): the other MA_* are still relative to
         * the old 1 mA floor, and the firmware's value may include the idle BLE link's overhead, which
         * [CAT_BLUETOOTH] also models.
         */
        internal fun idleFloorMa(board: WatchHardwarePlatform?): Double = when (board) {
            WatchHardwarePlatform.CORE_OBELIX_EVT, WatchHardwarePlatform.CORE_OBELIX_DVT,
            WatchHardwarePlatform.CORE_OBELIX_PVT, WatchHardwarePlatform.CORE_OBELIX_BIGBOARD,
            WatchHardwarePlatform.CORE_OBELIX_BIGBOARD_2 -> 0.13
            WatchHardwarePlatform.CORE_ASTERIX -> 0.084
            else -> MA_SYSTEM
        }

        // The battery-block metrics, by their analytics.def names (offsets come from HeartbeatLayouts).
        private const val SOC = "battery_soc_pct"
        private const val SOC_DROP = "battery_soc_pct_drop"
        private const val VOLTAGE = "battery_voltage"
        private const val VOLTAGE_DELTA = "battery_voltage_delta"
        private const val CHARGE_MS = "battery_charge_time_ms"
        private const val DISCHARGE_MS = "battery_discharge_duration_ms"

        /** The first release whose every heartbeat names the face on the wrist (PebbleOS 8f40b2ab5). */
        private const val FACE_EVERY_HEARTBEAT = "4.39.0"

        /** An hour counts for its face only when the face was in the foreground this share of it. */
        private const val FACE_FOREGROUND_MIN = 0.8

        /** Below this many counted hours a face's rate is marked `few`. */
        private const val FEW_HOURS = 6.0

        /** The watch's `{xxxxxxxx-…}` uuid string as stoandl writes uuids, or null when it is none. */
        private fun faceUuid(s: String?): String? =
            s?.removePrefix("{")?.removeSuffix("}")?.lowercase()
                ?.takeIf { runCatching { java.util.UUID.fromString(it) }.isSuccess && it.length == 36 }

        /** One-hour reporting interval, with slack for a partial first record after boot. */
        private const val INTERVAL_MIN_MS = 1_800_000L // 0.5 h
        private const val INTERVAL_MAX_MS = 5_040_000L // 1.4 h

        /**
         * Decode the battery block, or null when the layout isn't trusted (see class docs).
         *
         * A known `(size, version)` is read at its own offsets under the normal guard. An unknown one
         * is NOT given up on — that is what left records stranded when the record grew on 2026-07-14,
         * and it made insights silently replay a stale decode for days. Instead it is read at the
         * newest known layout's offsets (the battery block has not moved since fw 4.13, because every
         * metric since has been added behind it) and must prove itself there. The block is
         * *self-describing*: each scaled metric carries its scale as a `u16` right after the value. So
         * BOTH scale pairs must equal their compile-time constants (100/100 and 1000/1000), soc and
         * voltage must be physically plausible, and charge+discharge must add up to roughly the one-hour
         * reporting interval. Passing seven independent structural constraints at once is
         * verification, not a guess; failing any one of them still refuses.
         */
        internal fun decode(p: ByteArray, rx: Long): BatterySnapshot? {
            val known = HeartbeatLayouts.of(p)
            val l = known ?: HeartbeatLayouts.NEWEST
            // Wire scale fields must match the compile-time constants (a mismatch signals layout drift).
            if (l.scale(p, SOC) != 100 || l.scale(p, VOLTAGE) != 1000) return null
            val soc = (l.u32(p, SOC) ?: return null) / 100.0
            val voltage = (l.u32(p, VOLTAGE) ?: return null) / 1000.0
            if (soc !in 0.0..100.0) return null
            if (voltage !in VOLT_MIN..VOLT_MAX) return null
            val chargeMs = l.u32(p, CHARGE_MS) ?: return null
            val dischargeMs = l.u32(p, DISCHARGE_MS) ?: return null
            if (known == null) {
                // Unknown layout: only accept on the stricter self-validation described above.
                if (l.scale(p, SOC_DROP) != 100 || l.scale(p, VOLTAGE_DELTA) != 1000) return null
                if (chargeMs + dischargeMs !in INTERVAL_MIN_MS..INTERVAL_MAX_MS) return null
                val key = p.size to (p[0].toInt() and 0xFF)
                if (warnedUnknown.add(key)) {
                    log.info {
                        "analytics heartbeat layout ${key.first}B/v${key.second} is not in the verified table; " +
                            "the battery block validated structurally so insights still work, but the " +
                            "power/activity view needs the layout added (tools/hb_layouts_from_source.py)"
                    }
                }
            }
            return BatterySnapshot(
                watchTs = p.u64le(1),
                socPct = soc,
                voltage = voltage,
                voltageDelta = (l.i32(p, VOLTAGE_DELTA) ?: return null) / 1000.0,
                tteSeconds = l.u32(p, "battery_tte_s") ?: 0L,
                chargeMs = chargeMs,
                dischargeMs = dischargeMs,
                charging = chargeMs > 0,
                rxTs = rx,
            )
        }

        /** Remembers which unknown `(size, version)` pairs we have already logged about. */
        private val warnedUnknown = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<Int, Int>>()

        private const val VOLT_MIN = 3.0 // plausible single-cell Li-ion range
        private const val VOLT_MAX = 4.5

        fun defaultDir(): File = File(StoandlConfig.configDir(), "battery/heartbeat")

        /** Filesystem-safe form of a watch serial (the per-watch file key). */
        internal fun keyFor(serial: String): String =
            serial.map { if (it.isLetterOrDigit() || it == '-' || it == '_' || it == '.') it else '_' }
                .joinToString("").ifEmpty { "watch" }
    }
}

private fun ByteArray.hex(o: Int, len: Int): String = buildString { for (i in 0 until len) append("%02x".format(this@hex[o + i])) }
