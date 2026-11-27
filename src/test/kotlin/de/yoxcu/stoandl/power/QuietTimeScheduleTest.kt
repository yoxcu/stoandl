package de.yoxcu.stoandl.power

import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.AlertMask
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.database.entity.QuietTimeSlot
import io.rebble.libpebblecommon.database.entity.QuietTimeSlotWatchPref
import io.rebble.libpebblecommon.database.entity.ScheduleWatchPref
import io.rebble.libpebblecommon.services.FirmwareVersion
import java.time.LocalDateTime
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuietTimeScheduleTest {
    // 2026-10-02 is a Friday.
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 10, day, hour, minute)
    private val friday = 2
    private val saturday = 3
    private val monday = 5

    private val night = QuietTimeSchedule(22, 0, 7, 0)
    private val lateMorning = QuietTimeSchedule(0, 0, 9, 30)

    private fun prefs(
        weekday: QuietTimeSchedule? = null,
        weekend: QuietTimeSchedule? = null,
        mask: AlertMask? = null,
    ) = buildList<WatchPreference<*>> {
        add(WatchPreference(BoolWatchPref.QuietTimeWeekdayScheduleEnabled, weekday != null))
        add(WatchPreference(BoolWatchPref.QuietTimeWeekendScheduleEnabled, weekend != null))
        weekday?.let { add(WatchPreference(ScheduleWatchPref.QuietTimeWeekdaySchedule, it)) }
        weekend?.let { add(WatchPreference(ScheduleWatchPref.QuietTimeWeekendSchedule, it)) }
        mask?.let { add(WatchPreference(EnumWatchPref.QuietTimeInterruptions, it)) }
    }

    @Test
    fun `an overnight window covers both sides of midnight`() {
        val p = prefs(weekday = night)
        assertEquals(night, scheduledQuietTime(p, at(monday, 23)))
        assertEquals(night, scheduledQuietTime(p, at(monday + 1, 6, 59)))
        assertNull(scheduledQuietTime(p, at(monday + 1, 7, 0)))
        assertNull(scheduledQuietTime(p, at(monday, 21, 59)))
    }

    @Test
    fun `a same-day window ends exclusively`() {
        val p = prefs(weekday = lateMorning)
        assertEquals(lateMorning, scheduledQuietTime(p, at(monday, 0, 0)))
        assertEquals(lateMorning, scheduledQuietTime(p, at(monday, 9, 29)))
        assertNull(scheduledQuietTime(p, at(monday, 9, 30)))
    }

    @Test
    fun `start equal to end is never`() {
        assertNull(scheduledQuietTime(prefs(weekday = QuietTimeSchedule(22, 0, 22, 0)), at(monday, 22, 0)))
    }

    @Test
    fun `the day's own schedule decides, like the watch`() {
        // Friday 22:00 starts the weekday window; after midnight it is Saturday, whose schedule is off.
        val weekdayOnly = prefs(weekday = night)
        assertEquals(night, scheduledQuietTime(weekdayOnly, at(friday, 23)))
        assertNull(scheduledQuietTime(weekdayOnly, at(saturday, 1)))
        // With a weekend schedule, Saturday 01:00 uses it.
        val both = prefs(weekday = night, weekend = lateMorning)
        assertEquals(lateMorning, scheduledQuietTime(both, at(saturday, 1)))
    }

    @Test
    fun `a disabled schedule is never active, and the default schedule applies when only enabled`() {
        assertNull(scheduledQuietTime(prefs(), at(monday, 3)))
        val enabledDefault = listOf<WatchPreference<*>>(WatchPreference(BoolWatchPref.QuietTimeWeekdayScheduleEnabled, true))
        // libpebble3's default weekday schedule is 00:00–06:00.
        assertEquals(ScheduleWatchPref.QuietTimeWeekdaySchedule.defaultValue, scheduledQuietTime(enabledDefault, at(monday, 3)))
    }

    // ---- PebbleOS 4.42: five schedule slots, used once one is stored on slot firmware---------------------------------

    private fun slot(kind: Int, window: QuietTimeSchedule, days: Int = 0, enabled: Boolean = true, legacy: Boolean = false) =
        QuietTimeSlot(true, enabled, kind, days, window, legacy)

    private fun slots(vararg stored: Pair<QuietTimeSlotWatchPref, QuietTimeSlot>, weekday: QuietTimeSchedule? = null) =
        prefs(weekday = weekday) + QuietTimeSlotWatchPref.entries.map { pref ->
            WatchPreference(pref, stored.firstOrNull { it.first == pref }?.second)
        }

    @Test
    fun `once a slot is stored the slots decide, not the legacy keys`() {
        // The legacy weekday key says Monday 23:00 is quiet; slot firmware no longer reads it.
        val p = slots(QuietTimeSlotWatchPref.QuietTimeSlot0 to QuietTimeSlot.UNUSED, weekday = night)
        assertNull(scheduledQuietTime(p, at(monday, 23)))
        // Without any stored slot the legacy path is unchanged.
        assertEquals(night, scheduledQuietTime(slots(weekday = night), at(monday, 23)))
    }

    private fun firmware(minor: Int) = FirmwareVersion(
        stringVersion = "v4.$minor.0", timestamp = Instant.DISTANT_PAST, major = 4, minor = minor, patch = 0,
        suffix = null, gitHash = "", isRecovery = false, isDualSlot = false, isSlot0 = false,
    )

    @Test
    fun `a watch below 4_42 keeps the legacy rule with slots stored`() {
        // Wednesday 00:00-09:30 in slot 2 (set ahead of an update, or synced from a newer watch); the weekday
        // schedule is what the 4.41 watch follows.
        val p = slots(
            QuietTimeSlotWatchPref.QuietTimeSlot2 to slot(QuietTimeSlot.KIND_CUSTOM, lateMorning, days = 0x08),
            weekday = night,
        )
        assertEquals(night, scheduledQuietTime(p, at(monday, 23), firmware(41)))
        assertNull(scheduledQuietTime(p, at(monday + 2, 9), firmware(41)))
        // On 4.42 the slots decide.
        assertNull(scheduledQuietTime(p, at(monday, 23), firmware(42)))
        assertEquals(lateMorning, scheduledQuietTime(p, at(monday + 2, 9), firmware(42)))
    }

    @Test
    fun `a slot watch with no slot stored yet follows the legacy keys it mirrors`() {
        assertEquals(night, scheduledQuietTime(slots(weekday = night), at(monday, 23), firmware(47)))
    }

    @Test
    fun `any of the five slots puts the watch in Quiet Time`() {
        val wednesday = 0x08
        val p = slots(
            QuietTimeSlotWatchPref.QuietTimeSlot0 to slot(QuietTimeSlot.KIND_WEEKENDS, lateMorning),
            QuietTimeSlotWatchPref.QuietTimeSlot3 to slot(QuietTimeSlot.KIND_CUSTOM, night, days = wednesday),
        )
        // Wednesday 2026-10-07 22:00 to Thursday 07:00, by the slot in the fourth place.
        assertEquals(night, scheduledQuietTime(p, at(monday + 3, 2)))
        assertNull(scheduledQuietTime(p, at(monday + 2, 2)), "Wednesday 02:00 belongs to Tuesday")
        assertEquals(lateMorning, scheduledQuietTime(p, at(saturday, 9)))
        assertNull(scheduledQuietTime(p, at(monday, 9)))
    }

    @Test
    fun `unused and disabled slots are ignored`() {
        val p = slots(
            QuietTimeSlotWatchPref.QuietTimeSlot1 to slot(QuietTimeSlot.KIND_EVERY_DAY, night, enabled = false),
            QuietTimeSlotWatchPref.QuietTimeSlot2 to QuietTimeSlot.UNUSED.copy(schedule = night),
        )
        assertNull(scheduledQuietTime(p, at(monday, 23)))
    }

    @Test
    fun `a migrated weekday slot keeps the old rule`() {
        val p = slots(QuietTimeSlotWatchPref.QuietTimeSlot0 to slot(QuietTimeSlot.KIND_WEEKDAYS, night, legacy = true))
        assertEquals(night, scheduledQuietTime(p, at(monday, 2)), "Monday 02:00, as the weekday schedule had it")
        assertNull(scheduledQuietTime(p, at(saturday, 1)))
    }

    @Test
    fun `calls interrupt only with a mask that includes phone calls`() {
        assertFalse(callsMayInterrupt(prefs()))
        assertFalse(callsMayInterrupt(prefs(mask = AlertMask.AllOff)))
        assertTrue(callsMayInterrupt(prefs(mask = AlertMask.PhoneCalls)))
        assertTrue(callsMayInterrupt(prefs(mask = AlertMask.AllOn)))
    }
}
