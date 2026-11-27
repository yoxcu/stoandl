package de.yoxcu.stoandl.health

import io.rebble.libpebblecommon.connection.HealthDataApi
import io.rebble.libpebblecommon.services.SleepInterval
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The rows of `GetHealthSeries` (and the windows `GetHealthSummary` shares), built from libpebble3's
 * HealthDataApi. [healthSeries] does the reads; the row builders below it take plain values, so their
 * layouts are tested off the watch.
 */

/** The calendar days + epoch bounds + bar labels for a (periodType, offset) selection.
 *  `day`: one day (today − offset); `week`: 7 days ending today − offset·7; `month`: the calendar
 *  month offset months back (current month = 1st → today, a past month = the whole month). */
internal data class HealthWindow(
    val start: Long, val end: Long, val days: List<LocalDate>, val labels: List<String>,
)

/** Whether [periodType] is a single day (anything but `week` and `month`). */
internal fun isDayPeriod(periodType: String) = periodType != "week" && periodType != "month"

internal fun healthWindow(periodType: String, offset: Int, today: LocalDate, zone: ZoneId): HealthWindow {
    val off = offset.coerceAtLeast(0).toLong()
    fun dayStart(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
    fun dow(d: LocalDate) = "${d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.dayOfMonth}"
    return when (periodType) {
        "week" -> {
            val end = today.minusDays(off * 7)
            val start = end.minusDays(6)
            val days = (0L..6L).map { start.plusDays(it) }
            HealthWindow(dayStart(start), dayStart(end.plusDays(1)), days, days.map { dow(it) })
        }
        "month" -> {
            val anchor = today.minusMonths(off)
            val start = anchor.withDayOfMonth(1)
            val last = if (off == 0L) today else anchor.withDayOfMonth(anchor.lengthOfMonth())
            val n = (last.toEpochDay() - start.toEpochDay()).toInt()
            val days = (0..n).map { start.plusDays(it.toLong()) }
            HealthWindow(dayStart(start), dayStart(last.plusDays(1)), days, days.map { "${it.dayOfMonth}" })
        }
        else -> {  // "day"
            val d = today.minusDays(off)
            HealthWindow(dayStart(d), dayStart(d.plusDays(1)), listOf(d), listOf(dow(d)))
        }
    }
}

/** How far back Today's sleep card looks for the most recent recorded night when today has none. */
private const val SLEEP_LOOKBACK_DAYS = 45

/** The night to show for a `day` sleep view. Only **Today** (offset 0) falls back to the most recent
 *  recorded night (within [SLEEP_LOOKBACK_DAYS]) when today has none yet; a specific past day shows
 *  its own (possibly empty) night. stoandl's sleep data is inherently a night-or-more behind — the
 *  watch finalizes/hands off each night's overlay late and overlays are consume-once — so a strict
 *  today-only window leaves the launch view perpetually empty. The GUI dates the shown night from its
 *  wake epoch and labels it "Last recorded night", so no extra D-Bus field is needed to flag it. */
internal suspend fun resolveSleepDay(lp: HealthDataApi, offset: Int, today: LocalDate, zone: ZoneId): LocalDate {
    val requested = today.minusDays(offset.coerceAtLeast(0).toLong())
    val requestedHas = (lp.getDailySleepSession(requested.atStartOfDay(zone).toEpochSecond())?.totalSleep ?: 0L) > 0L
    if (offset != 0 || requestedHas) return requested
    for (back in 1..SLEEP_LOOKBACK_DAYS) {
        val d = requested.minusDays(back.toLong())
        if ((lp.getDailySleepSession(d.atStartOfDay(zone).toEpochSecond())?.totalSleep ?: 0L) > 0L) return d
    }
    return requested
}

/** The `GetHealthSeries` rows of [metric] for (periodType, offset); see `StoandlControl.GetHealthSeries`.
 *  An unknown metric has none. */
internal suspend fun healthSeries(
    lp: HealthDataApi,
    metric: String,
    periodType: String,
    offset: Int,
    today: LocalDate,
    zone: ZoneId,
): List<String> {
    val win = healthWindow(periodType, offset, today, zone)
    val isDay = isDayPeriod(periodType)
    fun bounds(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond() to d.plusDays(1).atStartOfDay(zone).toEpochSecond()
    return when (metric) {
        "steps" -> if (isDay) {
            hourlyStepRows(win.start, lp.getHealthDataForRange(win.start, win.end).map { it.timestamp to it.steps })
        } else {
            val byDay = lp.getDailyAggregates(win.start, win.end).associateBy { it.day }
            val typByDow = HashMap<Int, Long>()   // memoize: typical depends only on the weekday
            for (dow in win.days.map { it.dayOfWeek.ordinal }.distinct())
                typByDow[dow] = lp.getTypicalSteps(dow).sum()
            dailyStepRows(
                win.labels,
                win.days.map { byDay[it.toString()]?.steps },
                win.days.map { typByDow[it.dayOfWeek.ordinal] ?: 0L },
            )
        }
        "sleep" -> if (isDay) {
            // Same Today→most-recent-night fallback as GetHealthSummary, so the timeline and the
            // headline always describe the same night (see resolveSleepDay).
            val ds = resolveSleepDay(lp, offset, today, zone).atStartOfDay(zone).toEpochSecond()
            sleepTimelineRows(ds, lp.getDailySleepSession(ds)?.intervals ?: emptyList())
        } else {
            nightRows(win.labels, win.days.map { d ->
                lp.getDailySleepSession(d.atStartOfDay(zone).toEpochSecond()).let { (it?.totalSleep ?: 0L) to (it?.deepSleep ?: 0L) }
            })
        }
        "heart" -> if (isDay) {
            heartMinuteRows(win.start, lp.getHealthDataForRange(win.start, win.end).map { it.timestamp to it.heartRate })
        } else {
            dailyAvgRows(win.labels, win.days.map { d -> bounds(d).let { (s, e) -> lp.getAverageHeartRate(s, e) } })
        }
        "activities" -> activitySessions(lp, win.start, win.end).map { it.seriesRow() }
        "spo2" -> if (isDay) {
            spo2MinuteRows(win.start, lp.getHealthDataForRange(win.start, win.end)
                .map { Triple(it.timestamp, it.spo2Percent, it.spo2Quality) })
        } else {
            dailySpo2Rows(win.labels, win.days.map { d ->
                bounds(d).let { (s, e) -> spo2Stats(lp.getHealthDataForRange(s, e).map { it.spo2Percent }) }
            })
        }
        else -> emptyList()
    }
}

/** A day's steps as 24 `hour \t steps` rows, from its minute records `(epochSec, steps)`. */
internal fun hourlyStepRows(dayStart: Long, minutes: List<Pair<Long, Int>>): List<String> {
    val buckets = IntArray(24)
    minutes.forEach { (ts, steps) -> buckets[((ts - dayStart) / 3600L).toInt().coerceIn(0, 23)] += steps }
    return (0..23).map { "$it\t${buckets[it]}" }
}

/** One `label \t steps \t typical` bar per day; an empty steps field for a day without data, an empty
 *  typical when the weekday has none. */
internal fun dailyStepRows(labels: List<String>, steps: List<Long?>, typical: List<Long>): List<String> =
    labels.indices.map { i -> "${labels[i]}\t${steps[i] ?: ""}\t${typical[i].takeIf { it > 0 } ?: ""}" }

/** A night's sleep timeline as `startFraction\twidthFraction\tisDeep` rows over an 18 h window
 *  (6 PM → noon of that day); light intervals first, deep last (so the GUI draws deep over light). */
internal fun sleepTimelineRows(dayStart: Long, intervals: List<SleepInterval>): List<String> {
    val windowStart = dayStart - 6 * 3600L
    val windowSpan = 18 * 3600.0
    fun seg(start: Long, end: Long, deep: Boolean): String? {
        val sf = ((start - windowStart) / windowSpan).coerceIn(0.0, 1.0)
        val ef = ((end - windowStart) / windowSpan).coerceIn(0.0, 1.0)
        if (ef <= sf) return null
        return String.format(Locale.ROOT, "%.4f\t%.4f\t%d", sf, ef - sf, if (deep) 1 else 0)
    }
    return intervals.filter { !it.isDeep }.mapNotNull { seg(it.start, it.end, false) } +
        intervals.filter { it.isDeep }.mapNotNull { seg(it.start, it.end, true) }
}

/** One `label \t totalMin \t deepMin` bar per night, from each night's `(totalSec, deepSec)`. */
internal fun nightRows(labels: List<String>, nights: List<Pair<Long, Long>>): List<String> =
    labels.indices.map { i -> "${labels[i]}\t${(nights[i].first / 60L).toInt()}\t${(nights[i].second / 60L).toInt()}" }

/** A day's minute-level heart rate as `minuteOfDay \t bpm` rows, only the minutes with a reading,
 *  from its minute records `(epochSec, bpm)` (0 = no reading). Empty = no heart rate that day. */
internal fun heartMinuteRows(dayStart: Long, minutes: List<Pair<Long, Int>>): List<String> =
    minutes.filter { it.second > 0 }.map { (ts, bpm) -> "${((ts - dayStart) / 60L).toInt().coerceIn(0, 1439)}\t$bpm" }

/** One `label \t avgBpm` bar per day; an empty average for a day without a reading. */
internal fun dailyAvgRows(labels: List<String>, avgs: List<Double?>): List<String> =
    labels.indices.map { i -> "${labels[i]}\t${avgs[i]?.roundToInt() ?: ""}" }

/** A day's blood oxygen as `minuteOfDay \t pct \t quality` rows, only the minutes with a reading, from
 *  its minute records `(epochSec, pct, quality)` (pct 0 = no reading; quality is the firmware's
 *  HeartRateQuality code). Empty = no SpO2 that day. */
internal fun spo2MinuteRows(dayStart: Long, minutes: List<Triple<Long, Int, Int>>): List<String> =
    minutes.filter { it.second > 0 }
        .map { (ts, pct, quality) -> "${((ts - dayStart) / 60L).toInt().coerceIn(0, 1439)}\t$pct\t$quality" }

/** The rounded average and the minimum of the SpO2 readings in [percents] (0 = no reading), or null
 *  without one. Shared by `GetHealthSeries` and the daily export. */
internal fun spo2Stats(percents: List<Int>): Pair<Int, Int>? {
    val readings = percents.filter { it > 0 }
    if (readings.isEmpty()) return null
    return readings.average().roundToInt() to readings.min()
}

/** One `label \t avgPct \t minPct` bar per day; empty fields for a day without a reading. */
internal fun dailySpo2Rows(labels: List<String>, stats: List<Pair<Int, Int>?>): List<String> =
    labels.indices.map { i -> "${labels[i]}\t${stats[i]?.first ?: ""}\t${stats[i]?.second ?: ""}" }
