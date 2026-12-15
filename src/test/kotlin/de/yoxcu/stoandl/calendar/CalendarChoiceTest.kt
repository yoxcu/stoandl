package de.yoxcu.stoandl.calendar

import io.rebble.libpebblecommon.database.entity.CalendarEntity
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** `calendar enable|disable|icon`: which calendar a query names, and what an icon argument stores. */
class CalendarChoiceTest {
    private fun cal(id: Int, name: String) =
        CalendarEntity(id = id, platformId = "/cal/$name.ics", name = name, ownerName = "", ownerId = "", color = 0, enabled = true)

    private val cals = listOf(cal(1, "Work"), cal(2, "Workout"), cal(3, "Family"), cal(12, "Holidays 2"))

    private fun found(query: String) = assertIs<CalendarMatch.Found>(resolveCalendar(cals, query)).calendar.name

    @Test
    fun `an id wins, then the exact name in any case, then a part of one name`() {
        // Id 2, though "Holidays 2" has a 2 in its name.
        assertEquals("Workout", found("2"))
        // "Work" is part of "Workout" too.
        assertEquals("Work", found("work"))
        assertEquals("Family", found("fam"))
        assertEquals("Holidays 2", found("days 2"))
    }

    @Test
    fun `nothing or several matching is refused`() {
        assertTrue(assertIs<CalendarMatch.Refused>(resolveCalendar(cals, "School")).status.startsWith("notfound:"))
        val several = assertIs<CalendarMatch.Refused>(resolveCalendar(cals, "or")).status
        assertTrue(several.startsWith("ambiguous:1:Work; 2:Workout"), several)
        assertTrue(assertIs<CalendarMatch.Refused>(resolveCalendar(emptyList(), "1")).status.startsWith("notfound:"))
    }

    @Test
    fun `an icon by name or code is stored as its system code`() {
        assertEquals(CalendarIconChoice.Store(TimelineIcon.GenericEmail.code), calendarIconChoice("genericemail"))
        assertEquals(CalendarIconChoice.Store("system://images/SETTINGS"), calendarIconChoice(" system://images/SETTINGS "))
    }

    @Test
    fun `default or none goes back to the calendar icon`() {
        assertEquals(CalendarIconChoice.Store(null), calendarIconChoice("default"))
        assertEquals(CalendarIconChoice.Store(null), calendarIconChoice("None"))
    }

    @Test
    fun `an icon without a small version or an unknown one is refused`() {
        val noTiny = assertIs<CalendarIconChoice.Refused>(calendarIconChoice("ThumbsUp")).status
        assertTrue(noTiny.startsWith("error:Icon 'ThumbsUp' has no small version"), noTiny)
        val unknown = assertIs<CalendarIconChoice.Refused>(calendarIconChoice("Banana")).status
        assertTrue(unknown.startsWith("error:Unknown icon 'Banana'"), unknown)
        assertIs<CalendarIconChoice.Refused>(calendarIconChoice(""))
    }
}
