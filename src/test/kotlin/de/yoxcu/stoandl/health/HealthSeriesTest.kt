package de.yoxcu.stoandl.health

import io.rebble.libpebblecommon.services.SleepInterval
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** The `GetHealthSeries` row layouts and windows (moved out of PebbleIntegration unchanged). */
class HealthSeriesTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 11, 27)   // a Friday
    private val dayStart = today.atStartOfDay(zone).toEpochSecond()

    @Test
    fun `windows`() {
        val day = healthWindow("day", 1, today, zone)
        assertEquals(listOf("Thu 26"), day.labels)
        assertEquals(86_400L, day.end - day.start)
        val week = healthWindow("week", 0, today, zone)
        assertEquals(listOf("Sat 21", "Sun 22", "Mon 23", "Tue 24", "Wed 25", "Thu 26", "Fri 27"), week.labels)
        assertEquals(dayStart + 86_400L, week.end)
        assertEquals(27, healthWindow("month", 0, today, zone).days.size)          // the 1st to today
        assertEquals(31, healthWindow("month", 1, today, zone).days.size)          // all of October
        assertEquals(healthWindow("day", 0, today, zone), healthWindow("day", -3, today, zone))
        assertEquals(listOf(true, false, false), listOf("day", "week", "month").map(::isDayPeriod))
    }

    @Test
    fun `hourly steps`() {
        val rows = hourlyStepRows(dayStart, listOf(dayStart + 60 to 10, dayStart + 3599 to 5, dayStart + 7 * 3600 to 80,
            dayStart + 90_000 to 3))
        assertEquals(24, rows.size)
        assertEquals("0\t15", rows[0])
        assertEquals("7\t80", rows[7])
        assertEquals("23\t3", rows[23])   // clamped into the day
    }

    @Test
    fun `daily bars`() {
        assertEquals(listOf("Mon 23\t8000\t6200", "Tue 24\t\t"),
            dailyStepRows(listOf("Mon 23", "Tue 24"), listOf(8000L, null), listOf(6200L, 0L)))
        assertEquals(listOf("1\t420\t95", "2\t0\t0"), nightRows(listOf("1", "2"), listOf(25_200L to 5_700L, 0L to 0L)))
        assertEquals(listOf("1\t62", "2\t"), dailyAvgRows(listOf("1", "2"), listOf(61.6, null)))
    }

    @Test
    fun `minute heart rate`() {
        assertEquals(listOf("0\t61", "90\t74"),
            heartMinuteRows(dayStart, listOf(dayStart to 61, dayStart + 60 to 0, dayStart + 5400 to 74)))
    }

    @Test
    fun `spo2 minutes and daily bars`() {
        assertEquals(listOf("0\t97\t4", "180\t94\t2"),
            spo2MinuteRows(dayStart, listOf(Triple(dayStart, 97, 4), Triple(dayStart + 60, 0, 0),
                Triple(dayStart + 10_800, 94, 2))))
        assertEquals(96 to 94, spo2Stats(listOf(0, 97, 94, 98, 0)))
        assertEquals(null, spo2Stats(listOf(0, 0)))
        assertEquals(listOf("Mon 23\t96\t94", "Tue 24\t\t"),
            dailySpo2Rows(listOf("Mon 23", "Tue 24"), listOf(96 to 94, null)))
    }

    @Test
    fun `sleep timeline puts deep last`() {
        val bed = dayStart - 2 * 3600   // 22:00, 4 h into the 6 PM window
        val rows = sleepTimelineRows(dayStart, listOf(
            SleepInterval(bed, bed + 3600, isDeep = true),
            SleepInterval(bed, dayStart + 7 * 3600, isDeep = false),
            SleepInterval(dayStart + 13 * 3600, dayStart + 14 * 3600, isDeep = false),   // past noon: dropped
        ))
        assertEquals(listOf("0.2222\t0.5000\t0", "0.2222\t0.0556\t1"), rows)
    }
}
