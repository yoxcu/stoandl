@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.alarms

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import kotlin.uuid.Uuid

/** What of KClock's rings. kclockd exports each one under [root], as [iface]. */
internal enum class ClockKind(val root: String, val iface: String, val fallbackName: String) {
    ALARM("/Alarms", "org.kde.kclock.Alarm", "Alarm"),
    TIMER("/Timers", "org.kde.kclock.Timer", "Timer");

    companion object {
        /** The kind of the alarm or timer at the object path [path]; null for the lists themselves. */
        fun of(path: String): ClockKind? = entries.firstOrNull { path.startsWith("${it.root}/") }
    }
}

/** An alarm or timer as kclockd's properties have it. */
internal data class ClockItem(
    val kind: ClockKind,
    val name: String,
    val ringing: Boolean,
    /** ALARM: the time it is set to. */
    val hours: Int = 0,
    val minutes: Int = 0,
    /** ALARM: how long it rings, in minutes; -1 for KClock's "None". */
    val ringMinutes: Int = 0,
    /** ALARM: when it rings next (epoch seconds, a snooze included), 0 for never. */
    val nextRing: Long = 0,
    /** TIMER: its length in seconds. */
    val lengthS: Int = 0,
) {
    val title: String get() = name.trim().ifEmpty { kind.fallbackName }
}

internal sealed interface KClockEvent {
    /** The unique name that owns org.kde.kclockd; null for none. [read]: asked for on connecting, not signalled. */
    data class Owner(val name: String?, val read: Boolean = false) : KClockEvent
    /** Every alarm and timer [owner] has. */
    data class Found(val owner: String, val paths: List<String>) : KClockEvent
    /** The alarm or timer at [path] changed; [ringing]: it began or stopped to ring, which the signal doesn't say. */
    data class Changed(val sender: String, val path: String, val ringing: Boolean) : KClockEvent
    data class Removed(val sender: String, val path: String) : KClockEvent
    /** The answer to a read: null when it couldn't be read, [gone] when there is no such alarm or timer. */
    data class Item(val owner: String, val path: String, val item: ClockItem?, val gone: Boolean = false) : KClockEvent
    /** The [ring]th ring has lasted as long as its alarm rings. */
    data class RingOver(val path: String, val ring: Int) : KClockEvent
    data object BusLost : KClockEvent
}

/**
 * What rings in KClock as cards on the watch, and its next alarm, without a bus
 * ([de.yoxcu.stoandl.dbus.KClockMonitor] has that): [KClockEvent]s handled one at a time, in bus order.
 *
 * kclockd's signals carry no values, so each one is answered by reading the whole alarm or timer again; signals
 * that arrive during a read cost one more read. Three things kclockd doesn't tell:
 * - An alarm's ring duration only stops its sound. `ringing` stays on until somebody dismisses or snoozes it, so the
 *   end is timed here ([startRingTimer]), and an alarm left like that rings the next day without `ringingChanged`:
 *   only the ring time it had has passed.
 * - After a (re)start of stoandl, whether an alarm that says `ringing` still sounds: taken so with a card on the watch,
 *   else only while its set time is less than its ring duration ago.
 * - Anything while it runs a finished timer's command, which it waits for: a timer that signalled `ringing` and then
 *   can't be read has begun to ring ([ringsUnread]).
 */
internal class KClockRings(
    /** Show rings on the watch. Off, only the next alarm is followed. */
    private val alerts: Boolean,
    /** Ask [owner] for every alarm and timer, then post the Found. */
    private val find: (owner: String) -> Unit,
    /** Read one from [owner], then post the Item. */
    private val read: (owner: String, path: String) -> Unit,
    /** Alert the watch as [itemId]. */
    private val show: suspend (path: String, itemId: Uuid, item: ClockItem) -> Unit,
    private val clear: suspend (itemId: Uuid) -> Unit,
    /** The card on the watch for the ring at [path] from before a restart. */
    private val cardOf: (path: String) -> Uuid?,
    /** Clear every card but those of [paths]. */
    private val clearAllBut: suspend (paths: Set<String>) -> Unit,
    /** Post the RingOver after [after], unless closed before. */
    private val startRingTimer: (path: String, ring: Int, after: Duration) -> AutoCloseable,
    /** The alarm that rings next, null for none; repeats included. */
    private val onNext: (ClockItem?) -> Unit,
    /** Keep this device awake until the watch was alerted: the alarm may have woken it just for that. */
    private val holdAwake: () -> AutoCloseable = { AutoCloseable {} },
    private val now: () -> Instant = Clock.System::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val log = KotlinLogging.logger {}
    private val queue = Channel<KClockEvent>(Channel.UNLIMITED)

    private class Ring(val number: Int, val itemId: Uuid, val timer: AutoCloseable?)

    /** What rings, and what may have begun to ring but isn't read yet. */
    private data class Ringing(val rings: Set<String> = emptySet(), val unread: Set<String> = emptySet())
    private val ringing = MutableStateFlow(Ringing())

    @Volatile var owner: String? = null
        private set

    // Read by a wrist action; written, like everything below, only by handle(), which run()'s single consumer calls.
    private val rings = ConcurrentHashMap<String, Ring>()
    private var ownerSignalled = false
    private var ownerKnown = false
    private val items = HashMap<String, ClockItem>()
    /** The reads on their way, and whether a signal came since each was asked for. */
    private val reading = HashMap<String, Boolean>()
    /** `ringingChanged` came and the read that says which way hasn't. */
    private val unread = HashSet<String>()
    private val holds = HashMap<String, AutoCloseable>()
    /** What the first look at this owner still has to read; null before and after it. */
    private var loading: MutableSet<String>? = null
    private var loaded = false
    private var ringNumber = 0

    /** Queue [event]; never blocks, so it's safe from a D-Bus signal handler. */
    fun post(event: KClockEvent) {
        queue.trySend(event)
    }

    suspend fun run() {
        try {
            for (event in queue) {
                try {
                    handle(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn(e) { "KClock: failed to handle $event" }
                }
            }
        } finally {
            rings.values.forEach { it.timer?.close() }
            releaseHolds()
        }
    }

    /** Whether the card [itemId] is of what rings at [path] now. */
    fun isRinging(path: String, itemId: Uuid): Boolean = rings[path]?.itemId == itemId

    /** Whether a [kind] rings, waiting up to [wait] for one that is about to be reported: kclockd posts its
     *  notification just before it says so. */
    suspend fun rings(kind: ClockKind, wait: Duration): Boolean {
        fun Set<String>.has() = any { ClockKind.of(it) == kind }
        return withTimeoutOrNull(wait) { ringing.first { it.rings.has() } } != null || ringing.value.unread.has()
    }

    internal suspend fun handle(event: KClockEvent) {
        try {
            when (event) {
                is KClockEvent.Owner -> onOwner(event)
                is KClockEvent.Found -> if (event.owner == owner) {
                    loading = event.paths.toMutableSet()
                    event.paths.forEach(::requestRead)
                    checkLoaded()
                }
                is KClockEvent.Changed -> if (event.sender == owner) {
                    if (event.ringing && alerts) {
                        unread += event.path
                        if (event.path !in holds) holds[event.path] = holdAwake()
                    }
                    requestRead(event.path)
                }
                is KClockEvent.Removed -> if (event.sender == owner) {
                    reading -= event.path // a read answered before it went is dropped
                    remove(event.path)
                    settle(event.path)
                }
                is KClockEvent.Item -> if (event.owner == owner) onItem(event)
                is KClockEvent.RingOver -> if (rings[event.path]?.number == event.ring) {
                    log.info { "KClock: ${items[event.path]?.title} stopped ringing by itself" }
                    end(event.path)
                }
                KClockEvent.BusLost -> {
                    reset()
                    owner = null
                    ownerSignalled = false
                    ownerKnown = false
                }
            }
        } finally {
            ringing.value = Ringing(rings.keys.toSet(), unread.toSet())
        }
    }

    private suspend fun onOwner(event: KClockEvent.Owner) {
        // The answer to a read can be older than a signal that overtook it.
        if (event.read && ownerSignalled) return
        if (!event.read) ownerSignalled = true
        if (ownerKnown && event.name == owner) return
        ownerKnown = true
        reset()
        owner = event.name
        if (event.name == null) {
            // Not running: it exits by itself once no alarm is on and no timer runs.
            clearAllBut(emptySet())
            onNext(null)
        } else find(event.name)
    }

    private suspend fun reset() {
        rings.keys.toList().forEach { end(it) }
        items.clear()
        reading.clear()
        unread.clear()
        releaseHolds()
        loading = null
        loaded = false
    }

    private fun requestRead(path: String) {
        val owner = owner ?: return
        if (path in reading) reading[path] = true
        else {
            reading[path] = false
            read(owner, path)
        }
    }

    private suspend fun onItem(event: KClockEvent.Item) {
        val path = event.path
        val again = reading.remove(path) ?: return
        val signalled = unread.remove(path)
        val assumed = if (signalled && event.item == null && !event.gone) ringsUnread(path) else null
        val item = event.item ?: assumed
        try {
            when {
                item != null -> update(path, item, signalled)
                event.gone -> remove(path)
            }
        } finally {
            if (again || assumed != null) {
                // What came meanwhile may be the ring.
                if (signalled && assumed == null) unread += path
                requestRead(path)
            } else settle(path)
        }
    }

    /** The timer at [path] as ringing, when it didn't when last read. */
    private fun ringsUnread(path: String): ClockItem? =
        items[path]?.takeIf { it.kind == ClockKind.TIMER && !it.ringing }?.copy(ringing = true)

    /** Nothing more to read about [path] for now. */
    private suspend fun settle(path: String) {
        unread -= path
        holds.remove(path)?.close()
        loading?.remove(path)
        checkLoaded()
    }

    private suspend fun checkLoaded() {
        val left = loading
        if (left != null) {
            if (left.isNotEmpty()) return
            loading = null
            loaded = true
            // What rang when stoandl stopped and doesn't any more.
            clearAllBut(rings.keys.toSet())
        }
        if (loaded) onNext(items.values.filter { it.nextRing > 0 }.minWithOrNull(compareBy({ it.nextRing }, { it.title })))
    }

    private suspend fun update(path: String, item: ClockItem, signalled: Boolean) {
        val before = items.put(path, item)
        when {
            !item.ringing -> end(path)
            !alerts -> {}
            before?.ringing == true -> if (before.nextRing in 1..now().epochSeconds) start(path, item)
            before == null && !signalled -> resume(path, item)
            else -> start(path, item)
        }
    }

    private suspend fun start(path: String, item: ClockItem) {
        end(path)
        val ring = track(path, item, Uuid.random())
        log.info { "KClock: ${item.kind.fallbackName.lowercase()} '${item.title}' rings" }
        show(path, ring.itemId, item)
    }

    /** It already rang when stoandl first looked. */
    private suspend fun resume(path: String, item: ClockItem) {
        val card = cardOf(path)
        when {
            // Kept without asking the clock, which can't tell a snoozed ring; at worst it stays one ring duration.
            card != null -> track(path, item, card)
            rangOut(item) -> log.debug { "KClock: '${item.title}' says it rings, but its ring is over" }
            else -> start(path, item)
        }
    }

    private fun track(path: String, item: ClockItem, itemId: Uuid): Ring {
        val number = ++ringNumber
        val timer = item.ringMinutes.takeIf { it > 0 }?.let { startRingTimer(path, number, it.minutes) }
        return Ring(number, itemId, timer).also { rings[path] = it }
    }

    private fun rangOut(item: ClockItem): Boolean {
        if (item.kind != ClockKind.ALARM || item.ringMinutes <= 0) return false
        val now = now().toJavaInstant().atZone(zone())
        var set = now.with(LocalTime.of(item.hours.coerceIn(0, 23), item.minutes.coerceIn(0, 59)))
        if (set > now) set = set.minusDays(1)
        return now.toInstant().toKotlinInstant() - set.toInstant().toKotlinInstant() > item.ringMinutes.minutes
    }

    private suspend fun remove(path: String) {
        items -= path
        end(path)
    }

    private suspend fun end(path: String) {
        val ring = rings.remove(path) ?: return
        ring.timer?.close()
        clear(ring.itemId)
    }

    private fun releaseHolds() {
        holds.values.forEach { it.close() }
        holds.clear()
    }
}
