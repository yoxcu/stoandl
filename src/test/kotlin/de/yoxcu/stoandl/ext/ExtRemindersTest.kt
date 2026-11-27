@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.ext

import io.rebble.libpebblecommon.SystemAppIDs.REMINDERS_APP_UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** An extension's `addReminder`: one pin with a reminder at the instant asked for. */
class ExtRemindersTest {
    private val now = Instant.parse("2026-11-27T13:00:00Z")

    @Test
    fun `one pin with a reminder at the instant`() {
        val at = extReminderAt("2026-11-27T14:10:00+01:00", now).getOrThrow()
        assertEquals(now + 10.minutes, at)
        val r = extReminder("assistant", "Take the tea out", at, "green tea")
        assertEquals(at, r.pin.content.timestamp.instant)
        assertEquals(REMINDERS_APP_UUID, r.pin.content.parentId)
        assertEquals(at, r.reminder.content.timestamp.instant)
        assertEquals(r.pin.itemId, r.reminder.content.parentId)
        assertEquals(1, r.reminder.content.actions.size)
    }

    @Test
    fun `a repeat gives the same uuids, another title or moment new ones`() {
        val at = now + 10.minutes
        val a = extReminder("assistant", "Take the tea out", at, null)
        val b = extReminder("assistant", "Take the tea out", at, "a note doesn't change it")
        assertEquals(a.pin.itemId, b.pin.itemId)
        assertEquals(a.reminder.itemId, b.reminder.itemId)
        assertNotEquals(a.pin.itemId, extReminder("assistant", "Call Alice", at, null).pin.itemId)
        assertNotEquals(a.pin.itemId, extReminder("assistant", "Take the tea out", at + 1.minutes, null).pin.itemId)
        assertNotEquals(a.pin.itemId, extReminder("other", "Take the tea out", at, null).pin.itemId)
        // A timer asked for again seconds later: its moment has other seconds, the same minute.
        val again = extReminder("assistant", "Take the tea out", at + 30.seconds, null)
        assertEquals(a.pin.itemId, again.pin.itemId)
        assertEquals(at + 30.seconds, again.reminder.content.timestamp.instant)
    }

    @Test
    fun `a request without a title or a usable at is refused`() {
        fun req(json: String) = extReminderRequest("assistant", Json.parseToJsonElement(json).jsonObject, now)
        val r = req("""{"title":" Tea ","at":"2026-11-27T13:10:00Z","note":"green"}""").getOrThrow()
        assertEquals(extReminder("assistant", "Tea", now + 10.minutes, null).pin.itemId, r.pin.itemId)
        assertEquals(now + 10.minutes, r.reminder.content.timestamp.instant)
        assertEquals("missing title", req("""{"at":"2026-11-27T13:10:00Z"}""").exceptionOrNull()!!.message)
        assertEquals("missing title", extReminderRequest("assistant", null, now).exceptionOrNull()!!.message)
        assertEquals("missing at", req("""{"title":"Tea"}""").exceptionOrNull()!!.message)
    }

    @Test
    fun `an at without an offset, unparsable or gone is an error`() {
        assertTrue(extReminderAt("2026-11-27T14:10", now).exceptionOrNull()!!.message!!.contains("ISO-8601"))
        assertTrue(extReminderAt("in ten minutes", now).isFailure)
        assertEquals("missing at", extReminderAt(null, now).exceptionOrNull()!!.message)
        assertEquals("at '2026-11-27T12:50:00Z' has passed", extReminderAt("2026-11-27T12:50:00Z", now).exceptionOrNull()!!.message)
        // A few seconds late (a slow request) is still taken.
        assertEquals(now - 30.seconds, extReminderAt("2026-11-27T12:59:30Z", now).getOrThrow())
    }
}
