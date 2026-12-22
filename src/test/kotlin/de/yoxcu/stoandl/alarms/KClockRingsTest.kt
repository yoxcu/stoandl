@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.alarms

import io.rebble.libpebblecommon.database.entity.TimelinePin
import kotlinx.coroutines.runBlocking
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** [KClockRings] without a bus: what kclockd says, in its order, and what the watch gets. */
class KClockRingsTest {
    private val alarm = "/Alarms/a1"
    private val timer = "/Timers/t1"
    private var now = Instant.parse("2026-12-22T07:00:00Z")
    private val shown = mutableListOf<Pair<String, String>>()
    /** The cards on the watch: path to item. */
    private val cards = LinkedHashMap<Uuid, String>()
    private val cleared = mutableListOf<Uuid>()
    private val reads = ArrayDeque<String>()
    private val finds = mutableListOf<String>()
    private val next = mutableListOf<ClockItem?>()
    private var holds = 0
    private class RingTimer(val path: String, val ring: Int, val after: Duration, var open: Boolean = true)
    private val timers = mutableListOf<RingTimer>()

    private fun rings(alerts: Boolean = true) = KClockRings(
        alerts = alerts,
        find = { finds += it },
        read = { _, path -> reads += path },
        show = { path, itemId, item -> shown += path to item.title; cards[itemId] = path },
        clear = { cards.remove(it); cleared += it },
        cardOf = { path -> cards.entries.lastOrNull { it.value == path }?.key },
        clearAllBut = { paths -> cards.entries.removeIf { it.value !in paths } },
        startRingTimer = { path, ring, after ->
            val t = RingTimer(path, ring, after).also { timers += it }
            AutoCloseable { t.open = false }
        },
        onNext = { next += it },
        holdAwake = { holds++; AutoCloseable { holds-- } },
        now = { now }, zone = { ZoneOffset.UTC },
    )

    private fun alarm(
        ringing: Boolean = false, name: String = "Work", next: Instant? = now + 24.hours, hours: Int = 7, ringMinutes: Int = 5,
    ) = ClockItem(ClockKind.ALARM, name, ringing, hours, 0, ringMinutes, next?.epochSeconds ?: 0)

    private fun timer(ringing: Boolean) = ClockItem(ClockKind.TIMER, "", ringing, lengthS = 600)

    /** Answer the read that is on its way. */
    private suspend fun KClockRings.answer(path: String, item: ClockItem?, gone: Boolean = false) {
        assertTrue(reads.remove(path), "$path was read")
        handle(KClockEvent.Item(":1", path, item, gone))
    }

    private suspend fun KClockRings.signal(path: String, ringing: Boolean = true) = handle(KClockEvent.Changed(":1", path, ringing))

    private suspend fun KClockRings.ringing(path: String, item: ClockItem) { signal(path); answer(path, item) }

    /** kclockd is there with these; nothing rings. */
    private suspend fun KClockRings.load(vararg items: Pair<String, ClockItem>) {
        handle(KClockEvent.Owner(":1"))
        assertEquals(":1", finds.last())
        handle(KClockEvent.Found(":1", items.map { it.first }))
        items.forEach { (path, item) -> answer(path, item) }
    }

    @Test
    fun `a ring is one card, which goes when it stops`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm(), timer to timer(false))
        assertEquals(0, shown.size)

        rings.signal(alarm)
        assertEquals(1, holds, "awake until the watch was alerted")
        rings.answer(alarm, alarm(ringing = true))
        assertEquals(0, holds)
        // nextRingTimeChanged follows right after.
        rings.signal(alarm, ringing = false)
        rings.answer(alarm, alarm(ringing = true))
        rings.ringing(timer, timer(true))
        assertEquals(listOf(alarm to "Work", timer to "Timer"), shown.toList())
        assertEquals(listOf(alarm, timer), cards.values.toList())

        val card = cards.keys.first()
        assertTrue(rings.isRinging(alarm, card))
        rings.ringing(alarm, alarm())
        assertEquals(listOf(card), cleared.toList())
        assertFalse(rings.isRinging(alarm, card), "a late press is refused")
        assertFalse(timers.single().open, "only the alarm's end is timed, and not any longer")
        assertEquals(listOf(timer), cards.values.toList())
    }

    @Test
    fun `an alarm still marked ringing after its ring duration is cleared, and rings again the next day`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm(next = now + 1.seconds))
        now += 1.seconds
        rings.ringing(alarm, alarm(ringing = true, next = now + 24.hours))
        val t = timers.single()
        assertEquals(5.minutes, t.after)
        now += 5.minutes
        rings.handle(KClockEvent.RingOver(alarm, t.ring))
        assertEquals(0, cards.size)
        // Renaming it, or changing its time while it is still ahead, is no ring.
        rings.signal(alarm, ringing = false)
        rings.answer(alarm, alarm(ringing = true, next = now + 20.hours))
        assertEquals(1, shown.size)

        // kclockd says nothing about ringing now, only that the next ring moved on.
        now += 20.hours
        rings.signal(alarm, ringing = false)
        rings.answer(alarm, alarm(ringing = true, next = now + 24.hours))
        assertEquals(2, shown.size)
        assertEquals(1, cards.size)
        // The first ring's timer is not this one's.
        rings.handle(KClockEvent.RingOver(alarm, t.ring))
        assertEquals(1, cards.size)
    }

    @Test
    fun `a snoozed alarm rings as a new card`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm())
        rings.ringing(alarm, alarm(ringing = true))
        val first = cards.keys.single()
        rings.ringing(alarm, alarm(next = now + 5.minutes))
        now += 5.minutes
        rings.ringing(alarm, alarm(ringing = true))
        assertEquals(2, shown.size)
        assertFalse(rings.isRinging(alarm, first), "a press on the first card doesn't act on the second ring")
    }

    @Test
    fun `an alarm without a ring duration rings until it is stopped`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm())
        rings.ringing(alarm, alarm(ringing = true, ringMinutes = -1))
        assertEquals(1, cards.size)
        assertEquals(0, timers.size)
    }

    @Test
    fun `signals during a read cost one more, and none is lost`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm())
        rings.signal(alarm, ringing = false)
        rings.signal(alarm)
        rings.signal(alarm, ringing = false)
        assertEquals(1, reads.size)
        // Answered from before the ring.
        rings.answer(alarm, alarm())
        assertEquals(0, shown.size)
        assertEquals(1, holds, "still awake for the ring")
        rings.answer(alarm, alarm(ringing = true))
        assertEquals(1, shown.size)
        assertEquals(0, reads.size)
        assertEquals(0, holds)
    }

    @Test
    fun `an alarm created since rings without having been listed`() = runBlocking {
        val rings = rings()
        rings.load()
        // Set to 6:00, so by its time alone its ring would be over.
        rings.ringing(alarm, alarm(ringing = true, hours = 6))
        assertEquals(1, shown.size)
    }

    @Test
    fun `a timer whose command keeps kclockd busy rings at once, and once`() = runBlocking {
        val rings = rings()
        rings.load(timer to timer(false), alarm to alarm())
        rings.signal(timer)
        rings.answer(timer, null)
        assertEquals(listOf(timer to "Timer"), shown.toList())
        assertTrue(rings.rings(ClockKind.TIMER, 50.milliseconds), "KClock's own notification is dropped")
        // Read once more, then only at its next signal: the command may run for hours.
        rings.answer(timer, null)
        assertEquals(0 to 0, reads.size to holds)
        rings.signal(timer, ringing = false)
        rings.answer(timer, timer(true))
        assertEquals(1, shown.size)
        rings.ringing(timer, timer(false))
        assertEquals(0, cards.size)

        // It did stop, and the answer was only late.
        rings.signal(timer)
        rings.answer(timer, null)
        rings.answer(timer, timer(false))
        assertEquals(0, cards.size)
        // An alarm runs no command.
        rings.signal(alarm)
        rings.answer(alarm, null)
        assertEquals(0, cards.size)
    }

    @Test
    fun `kclockd or the alarm going away ends the ring`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm(), timer to timer(false))
        rings.ringing(alarm, alarm(ringing = true))
        rings.ringing(timer, timer(true))
        rings.handle(KClockEvent.Removed(":1", alarm))
        assertEquals(listOf(timer), cards.values.toList())
        rings.handle(KClockEvent.Owner(null))
        assertEquals(0, cards.size)
        assertEquals(null, next.last())

        // Deleted while it was being read.
        rings.load(alarm to alarm())
        rings.signal(alarm)
        rings.handle(KClockEvent.Removed(":1", alarm))
        assertEquals(0, holds)
        rings.answer(alarm, alarm(ringing = true))
        assertEquals(0, cards.size)
    }

    @Test
    fun `only the owner of the name counts`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm())
        rings.handle(KClockEvent.Changed(":9", alarm, true))
        assertEquals(0, reads.size)
        rings.signal(alarm)
        rings.handle(KClockEvent.Item(":9", alarm, alarm(ringing = true)))
        assertEquals(0, shown.size)
        // The first answer to "who owns it" is older than the signal.
        rings.handle(KClockEvent.Owner(null, read = true))
        rings.answer(alarm, alarm(ringing = true))
        assertEquals(1, shown.size)
    }

    @Test
    fun `after a restart a card is kept while it rings and cleared when it doesn't`() = runBlocking {
        val ringing = Uuid.random()
        val stopped = Uuid.random()
        cards[ringing] = alarm
        cards[stopped] = timer
        val rings = rings()
        now += 2.minutes
        rings.load(alarm to alarm(ringing = true), timer to timer(false))
        assertEquals(setOf(ringing), cards.keys.toSet())
        assertEquals(0, shown.size, "no second alert")
        assertTrue(rings.isRinging(alarm, ringing))

        // And without kclockd nothing can ring.
        rings().handle(KClockEvent.Owner(null, read = true))
        assertEquals(0, cards.size)
    }

    @Test
    fun `a restart keeps the card of a snoozed ring, long after the alarm's own time`() = runBlocking {
        cards[Uuid.random()] = alarm
        now += 20.minutes
        val rings = rings()
        rings.load(alarm to alarm(ringing = true))
        assertEquals(1 to 0, cards.size to shown.size)
        rings.handle(KClockEvent.RingOver(alarm, timers.single().ring))
        assertEquals(0, cards.size)
    }

    @Test
    fun `on a start in the middle of a ring it alerts, but not for an alarm left alone hours ago`() = runBlocking {
        now += 4.minutes
        rings().load(alarm to alarm(ringing = true), timer to timer(true))
        assertEquals(listOf(alarm to "Work", timer to "Timer"), shown.toList())
        shown.clear()
        now += 2.minutes
        rings().load(alarm to alarm(ringing = true))
        assertEquals(0, shown.size)
    }

    @Test
    fun `KClock's own notification waits for the ring it is about`() = runBlocking {
        val rings = rings()
        rings.load(alarm to alarm(), timer to timer(false))
        assertFalse(rings.rings(ClockKind.ALARM, 50.milliseconds))
        rings.signal(alarm)
        assertTrue(rings.rings(ClockKind.ALARM, 50.milliseconds), "reported, not read yet")
        assertFalse(rings.rings(ClockKind.TIMER, 50.milliseconds))
        rings.answer(alarm, alarm(ringing = true))
        assertTrue(rings.rings(ClockKind.ALARM, 50.milliseconds))
        rings.handle(KClockEvent.RingOver(alarm, timers.single().ring))
        assertFalse(rings.rings(ClockKind.ALARM, 50.milliseconds))
        // A read that failed is no ring.
        rings.signal(alarm)
        rings.answer(alarm, null)
        assertFalse(rings.rings(ClockKind.ALARM, 50.milliseconds))
        assertEquals(0, holds)
    }

    @Test
    fun `the next alarm is told once all are read, and follows each change`() = runBlocking {
        val rings = rings(alerts = false)
        val other = "/Alarms/a2"
        rings.handle(KClockEvent.Owner(":1"))
        rings.handle(KClockEvent.Found(":1", listOf(alarm, other)))
        rings.answer(alarm, alarm(next = now + 24.hours))
        assertEquals(0, next.size, "half a list isn't the next alarm")
        rings.answer(other, alarm(name = "Gym", next = now + 2.hours))
        assertEquals("Gym", next.last()?.title)
        // Turned off.
        rings.signal(other, ringing = false)
        rings.answer(other, alarm(name = "Gym", next = null))
        assertEquals("Work", next.last()?.title)
        rings.handle(KClockEvent.Removed(":1", alarm))
        assertEquals(null, next.last())
        rings.ringing(other, alarm(ringing = true))
        assertEquals(0, shown.size + holds, "the alerts are off")
    }

    @Test
    fun `the pin is written only when it changes, under one uuid`() {
        val inserted = mutableListOf<TimelinePin>()
        var deleted = 0
        val pin = AlarmPin({ inserted += it }, { assertEquals(ALARM_PIN_UUID, it); deleted++ })
        pin.set(null)
        pin.set(null)
        assertEquals(1, deleted, "one from before a restart goes")
        pin.set(alarm())
        pin.set(alarm(ringing = true))
        pin.set(alarm(name = ""))
        assertEquals(2, inserted.size)
        assertEquals(setOf(ALARM_PIN_UUID), inserted.map { it.itemId }.toSet())
        assertEquals(now + 24.hours, inserted.last().content.timestamp.instant)
        pin.set(null)
        assertEquals(2, deleted)
    }
}
