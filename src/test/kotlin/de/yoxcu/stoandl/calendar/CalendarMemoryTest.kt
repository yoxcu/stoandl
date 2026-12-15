package de.yoxcu.stoandl.calendar

import io.rebble.libpebblecommon.database.entity.CalendarEntity
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A calendar's enabled flag, pin icon and colour come back with it after libpebble3 deleted its row: a sync
 * with `calendar.enabled` off, a failed discovery, its source removed and added again, across a restart.
 */
class CalendarMemoryTest {
    private val tmp = Files.createTempDirectory("calmemory").toFile()
    private val file = File(tmp, "calendar-memory.json")

    @AfterTest
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private fun row(platformId: String, enabled: Boolean = true, icon: String? = null, color: Int = 0) =
        CalendarEntity(platformId = platformId, name = platformId, ownerName = "", ownerId = "", color = color, enabled = enabled, iconCode = icon)

    @Test
    fun `a calendar gone from the rows keeps what it had, across a restart`() {
        val memory = CalendarMemory(file)
        memory.remember(listOf(row("/a.ics", enabled = false, icon = "system://images/GENERIC_EMAIL", color = 0xFF0088CC.toInt()), row("/b.ics")))
        memory.remember(emptyList())
        val again = CalendarMemory(file)
        assertEquals(CalendarMemory.Remembered(false, "system://images/GENERIC_EMAIL", 0xFF0088CC.toInt()), again["/a.ics"])
        assertNull(again["/b.ics"], "nothing to remember for a calendar at its defaults")
    }

    @Test
    fun `a row back at its defaults is forgotten, and nothing is written for nothing`() {
        val memory = CalendarMemory(file)
        memory.remember(listOf(row("/b.ics")))
        assertFalse(file.exists(), "no file while there is nothing to remember")
        memory.remember(listOf(row("/a.ics", icon = "system://images/GENERIC_EMAIL")))
        memory.remember(listOf(row("/a.ics")))
        assertNull(CalendarMemory(file)["/a.ics"])
    }

    @Test
    fun `an unreadable file starts empty`() {
        file.writeText("{not json")
        assertNull(CalendarMemory(file)["/a.ics"])
    }

    @Test
    fun `a calendar that comes back gets its new row's enabled flag, icon and colour from before`() = runBlocking {
        var rows = listOf(row("/cal/a.ics", enabled = false, icon = "system://images/GENERIC_EMAIL", color = 0xFF112233.toInt()))
        var enabled = true
        val source = object : CalendarSource {
            override suspend fun calendars() = listOf(
                RawCalendar("/cal/a.ics", "a", SourceId.DISCOVER, fetchEvents = { _, _ -> emptyList() }, color = { null }),
                RawCalendar("/cal/new.ics", "new", SourceId.DISCOVER, fetchEvents = { _, _ -> emptyList() }, color = { null }),
            )
        }
        val reader = LinuxSystemCalendar(
            sources = { listOf(source) }, intervalMinutes = { 30 }, watchDirs = { emptyList() },
            isEnabled = { enabled }, storedCalendars = { rows }, memory = CalendarMemory(file),
        )
        // calendar.enabled off: no calendars, and libpebble3 then deletes every row.
        enabled = false
        assertTrue(reader.getCalendars().isEmpty())
        rows = emptyList()
        enabled = true
        val back = reader.getCalendars().associateBy { it.platformId }
        assertEquals(false, back.getValue("/cal/a.ics").enabled)
        assertEquals("system://images/GENERIC_EMAIL", back.getValue("/cal/a.ics").iconCode)
        assertEquals(0xFF112233.toInt(), back.getValue("/cal/a.ics").color)
        assertEquals(true, back.getValue("/cal/new.ics").enabled, "a new calendar defaults on")
        assertNull(back.getValue("/cal/new.ics").iconCode)
        assertEquals(0, back.getValue("/cal/new.ics").color)
    }
}
