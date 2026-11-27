package de.yoxcu.stoandl.health

import io.rebble.libpebblecommon.connection.HealthDataApi
import io.rebble.libpebblecommon.database.entity.OverlayDataEntity
import io.rebble.libpebblecommon.health.OverlayType
import kotlin.math.roundToInt

/**
 * The heart rate during one workout: the average and highest reading, in bpm, and the minutes in the
 * watch's zones 1 to 3 (Fat Burn, Endurance, Performance; zone 0, below Fat Burn, is left out). All null
 * and empty when the workout has no reading: the watch measured none (only every 10 minutes or less
 * often without `hrm_activity`, so a short walk often has none).
 */
data class SessionHr(val avg: Int?, val max: Int?, val zoneMin: Map<Int, Long>) {
    companion object {
        val NONE = SessionHr(null, null, emptyMap())
    }
}

/**
 * [SessionHr] from what libpebble3 has for the workout's minutes: [avg] (getAverageHeartRate), the
 * minutes' [heartRates] (0 = no reading) and [zoneMinutes] (getHRZoneMinutes, zone → minutes). The
 * zones always carry 1 to 3 when there is a reading, 0 minutes where libpebble3 has none.
 */
internal fun foldSessionHr(avg: Double?, heartRates: List<Int>, zoneMinutes: Map<Int, Long>): SessionHr {
    val readings = heartRates.filter { it > 0 }
    val max = readings.maxOrNull() ?: return SessionHr.NONE
    return SessionHr(
        avg = (avg ?: readings.average()).roundToInt(),
        max = max,
        zoneMin = (1..3).associateWith { zoneMinutes[it] ?: 0L },
    )
}

/** The heart rate in [start, end) (epoch seconds), from libpebble3's minute records. */
suspend fun sessionHr(lp: HealthDataApi, start: Long, end: Long): SessionHr = foldSessionHr(
    lp.getAverageHeartRate(start, end),
    lp.getHealthDataForRange(start, end).map { it.heartRate },
    lp.getHRZoneMinutes(start, end),
)

/**
 * One workout (a Walk, Run or OpenWorkout overlay), in the units stoandl hands out: [durationSec] in
 * seconds, [distanceM] in metres, [activeKcal] in kcal. The one shape `activities.ndjson`, the
 * `activities` health series and through them the CLI and the GUI read.
 */
data class ActivitySession(
    val start: Long,
    val durationSec: Long,
    val type: String,
    val steps: Int,
    val distanceM: Int,
    val activeKcal: Int,
    val hr: SessionHr,
) {
    val end: Long get() = start + durationSec
    val durationMin: Int get() = (durationSec / 60.0).roundToInt()
}

/** This overlay as an [ActivitySession] with its [hr]. */
internal fun OverlayDataEntity.toSession(hr: SessionHr) = ActivitySession(
    start = startTime,
    durationSec = duration,
    type = OverlayType.fromValue(type)?.name ?: type.toString(),
    steps = steps,
    // Metres despite the name: the overlay record carries distance_meters, which libpebble3 stores in its
    // distanceCm column (minute records really are cm).
    distanceM = distanceCm,
    activeKcal = activeKiloCalories,
    hr = hr,
)

/** The workouts that start in [start, end) (epoch seconds), oldest first, each with its heart rate. */
suspend fun activitySessions(lp: HealthDataApi, start: Long, end: Long): List<ActivitySession> =
    lp.getActivitySessions(start, end).sortedBy { it.startTime }.map { o ->
        o.toSession(sessionHr(lp, o.startTime, o.startTime + o.duration))
    }

/**
 * The `GetHealthSeries("activities")` row of a workout:
 * `start \t durationMin \t type \t steps \t distanceM \t kcal \t avgHr \t maxHr \t z1 \t z2 \t z3`,
 * the five heart-rate fields empty when it has no reading.
 */
internal fun ActivitySession.seriesRow(): String {
    val h = hr.avg?.let { avg -> listOf(avg, hr.max ?: "", hr.zoneMin[1] ?: 0, hr.zoneMin[2] ?: 0, hr.zoneMin[3] ?: 0) }
        ?: List(5) { "" }
    return (listOf(start, durationMin, type, steps, distanceM, activeKcal) + h).joinToString("\t")
}
