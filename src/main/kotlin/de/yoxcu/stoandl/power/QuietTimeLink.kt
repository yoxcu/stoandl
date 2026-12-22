package de.yoxcu.stoandl.power

import de.yoxcu.stoandl.util.watchesNow
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.ActiveDevice
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.WatchConnector
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.AlertMask
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.database.entity.QuietTimeSlot
import io.rebble.libpebblecommon.database.entity.QuietTimeSlotWatchPref
import io.rebble.libpebblecommon.database.entity.ScheduleWatchPref
import io.rebble.libpebblecommon.database.entity.WatchPref
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinLocalDateTime
import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val log = KotlinLogging.logger {}

/**
 * `power.quiet_time_link_off`: no watch link during the watch's scheduled Quiet Time.
 *
 * An idle BLE link still costs the phone a radio exchange every 30–60 ms (the watch's own idle set;
 * the central transmits at every connection event), all night. At night the watch mutes almost
 * everything anyway, so the link is paused instead: stoandl takes a [WatchConnector.holdDisconnected]
 * (in memory, the persisted connect goal is untouched) and releases it when Quiet Time is over.
 *
 * The hold is wanted while all of these are true, and taken once no watch traffic is owed:
 *  - the switch is on (read live);
 *  - the watch's *scheduled* window is active ([scheduledQuietTime]; manual and calendar Quiet Time are
 *    usually short and in the day, and the watch-local "turned off by hand" override isn't synced);
 *  - calls can't interrupt Quiet Time ([callsMayInterrupt]): if they can, the watch would buzz for a
 *    call, so the link stays (said once per window);
 *  - the display has been off for [SCREEN_OFF_MIN] (someone using the phone at 23:00 keeps the link,
 *    and the link doesn't flap with the screen); a display that is off when stoandl starts counts as off
 *    long enough, so a restart inside the window stays paused;
 *  - nothing else needs the link ([mustStayOn]: a pairing window, a firmware or language update, a call).
 * Any of them turning false releases the hold: the window ends, the display comes on, the switch goes off.
 *
 * Evaluated every [TICK] while awake, on every resume and on every display change, but only while the
 * switch is on: off, it follows neither the clock nor the display, so it costs no wakeups (switching it on
 * while the display is off counts as off long enough, like a start). On a phone that sleeps through the
 * window's edges, the hold starts and ends at the first wake after them. The disconnect and, for a short while,
 * the reconnect after a release are reported as pending work ([pendingDescription]), so the sleep guard
 * lets them finish before a suspend. Notifications posted while paused reach the watch on reconnect:
 * paused time doesn't count towards the catch-up window (libpebble3 NotificationCatchUp).
 */
internal class QuietTimeLink(
    private val scope: CoroutineScope,
    private val libPebble: LibPebble,
    private val watchConnector: WatchConnector,
    /** `power.quiet_time_link_off`, live. */
    private val enabled: StateFlow<Boolean>,
    /** The shared display state ([DisplayState.on], fresh samples only); followed only while [enabled]. */
    private val display: Flow<Boolean?>,
    /** Why the link must stay up right now regardless of Quiet Time, or null. */
    private val mustStayOn: () -> String?,
    /** Watch traffic still owed (not counting this class's own), records still to sync included; the hold
     *  waits until it is null. */
    private val pendingWork: () -> String?,
    private val wakeups: Flow<Unit>,
    /** The connected watch's firmware, else the most recently connected one's (null when none is known):
     *  whose Quiet Time rule [scheduledQuietTime] applies. */
    private val firmware: () -> FirmwareVersion? = { null },
) {
    @Volatile private var hold: AutoCloseable? = null
    @Volatile private var releasedAtMs: Long? = null
    private var screenOffSinceMs: Long? = null
    @Volatile private var screenOn = true // unknown counts as on: never pause blind
    private var callsNoted = false
    @Volatile private var prefs: List<WatchPreference<*>> = emptyList()

    private val _heldState = MutableStateFlow(false)
    /** Whether the link is paused right now. */
    val heldState: StateFlow<Boolean> = _heldState.asStateFlow()
    val held: Boolean get() = hold != null

    /**
     * Decides once before libpebble3 connects anything (a restart inside the window stays paused), then
     * follows the watch prefs and re-evaluates every [TICK] and on every resume.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        prefs = runBlocking { libPebble.watchPrefs.first() }
        noteDisplay(ScreenState.isOn(), offLongEnough = true)
        evaluate()
        scope.launch { libPebble.watchPrefs.collect { prefs = it } }
        scope.launch {
            var atStart = true
            enabled.collectLatest { on ->
                val switchedOn = !atStart
                atStart = false
                if (!on) { evaluate(); return@collectLatest } // releases a hold; then nothing to follow
                if (switchedOn) noteDisplay(ScreenState.isOn(), offLongEnough = true)
                coroutineScope {
                    launch { display.distinctUntilChanged().collect { noteDisplay(it); evaluate() } }
                    while (true) {
                        withTimeoutOrNull(TICK) { wakeups.first() }
                        evaluate()
                    }
                }
            }
        }
    }

    /** Track how long the display has been off; [offLongEnough] dates an off display back past
     *  [SCREEN_OFF_MIN] (at start, or when switched on, nothing measured it). */
    @Synchronized
    private fun noteDisplay(state: Boolean?, offLongEnough: Boolean = false) {
        screenOn = state != false
        screenOffSinceMs = when {
            screenOn -> null
            offLongEnough -> 0L
            else -> screenOffSinceMs ?: System.currentTimeMillis()
        }
    }

    /** For the sleep guard: the pause's own disconnect, or the reconnect right after it, still running. */
    fun pendingDescription(): String? {
        val active = libPebble.watchesNow().any { it is ActiveDevice }
        if (hold != null) return if (active) "Quiet Time disconnect" else null
        val released = releasedAtMs ?: return null
        if (System.currentTimeMillis() - released > RECONNECT_GRACE.inWholeMilliseconds ||
            libPebble.watchesNow().any { it is ConnectedPebbleDevice }
        ) {
            releasedAtMs = null
            return null
        }
        return "reconnect after Quiet Time"
    }

    @Synchronized
    private fun evaluate() {
        val nowMs = System.currentTimeMillis()
        val window = scheduledQuietTime(prefs, LocalDateTime.now(), firmware())
        if (window == null) callsNoted = false

        val stayReason: String? = when {
            !enabled.value -> "switched off"
            window == null -> "Quiet Time over"
            callsMayInterrupt(prefs) -> {
                if (!callsNoted) {
                    callsNoted = true
                    log.info { "Quiet Time: watch connection stays on — calls may interrupt Quiet Time (dndInterruptionsMask)" }
                }
                "calls may interrupt Quiet Time"
            }
            screenOn -> "display on"
            nowMs - (screenOffSinceMs ?: nowMs) < SCREEN_OFF_MIN.inWholeMilliseconds -> "display off only briefly"
            else -> mustStayOn()
        }

        val current = hold
        if (current != null && stayReason != null) {
            hold = null
            _heldState.value = false
            releasedAtMs = nowMs
            current.close()
            log.info { "Quiet Time: watch connection back on ($stayReason)" }
        } else if (current == null && stayReason == null && window != null) {
            pendingWork()?.let { owed ->
                log.debug { "Quiet Time: pausing the watch connection once this is delivered: $owed" }
                return
            }
            hold = watchConnector.holdDisconnected("Quiet Time")
            _heldState.value = true
            releasedAtMs = null
            log.info { "Quiet Time: watch connection paused until ${window.toTime()}" }
        }
    }

    private companion object {
        private val TICK = 5.seconds
        private val SCREEN_OFF_MIN = 10.minutes
        // After a release, suspends wait (each up to the sleep guard's cap) for the reconnect this long.
        private val RECONNECT_GRACE = 20.seconds
    }
}

private fun <T> List<WatchPreference<*>>.valueOf(pref: WatchPref<T>): T {
    @Suppress("UNCHECKED_CAST")
    return (firstOrNull { it.pref == pref } as WatchPreference<T>?)?.valueOrDefault() ?: pref.defaultValue
}

/**
 * The watch's active *scheduled* Quiet Time at [now] (watch-local time = host time, the watch's clock
 * is synced from the host), or null.
 *
 * PebbleOS 4.42 has five schedule slots (`qtSchedule0` to `qtSchedule4`). On a watch with them ([firmware], the
 * connected or last connected watch's, is 4.42 or later; with no watch known, once any slot is stored: the watch
 * writes slots 0 and 1 when it migrates) and a slot stored, Quiet Time is on while any used, enabled slot is in
 * its period (`prv_update_schedule_mode`, the rule is the fork's `QuietTimeSlot.isActiveAt`): a period past
 * midnight belongs to the day it starts, except in a slot migrated from an old weekday or weekend schedule. The
 * prefs are one table for every watch, so an older watch keeps the older rule even with slots stored (by a newer
 * watch, or set for after its update), and a slot watch with none stored yet is judged by the legacy keys it
 * mirrors from slots 0 and 1.
 *
 * Otherwise the older rule (`do_not_disturb.c` `prv_is_in_schedule_period` before 4.42): today's schedule
 * decides — Saturday and Sunday the weekend one, other days the weekday one — and only if it is enabled; a
 * window whose end is before its start runs overnight; start = end is never. So at 01:00 on a Saturday the
 * weekend schedule applies, even if Friday's weekday window started at 22:00.
 */
internal fun scheduledQuietTime(
    prefs: List<WatchPreference<*>>,
    now: LocalDateTime,
    firmware: FirmwareVersion? = null,
): QuietTimeSchedule? {
    val slots = prefs.filter { it.pref is QuietTimeSlotWatchPref && it.value != null }
    val slotFirmware = firmware?.let { QuietTimeSlotWatchPref.QuietTimeSlot0.minFirmware.isMetBy(it) } ?: true
    if (slotFirmware && slots.isNotEmpty()) {
        val watchNow = now.toKotlinLocalDateTime()
        return slots.firstNotNullOfOrNull { stored ->
            (stored.value as QuietTimeSlot).takeIf { it.isActiveAt(watchNow) }?.schedule
        }
    }
    val weekend = now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY
    val enabled = prefs.valueOf(
        if (weekend) BoolWatchPref.QuietTimeWeekendScheduleEnabled else BoolWatchPref.QuietTimeWeekdayScheduleEnabled,
    )
    if (!enabled) return null
    val schedule = prefs.valueOf(
        if (weekend) ScheduleWatchPref.QuietTimeWeekendSchedule else ScheduleWatchPref.QuietTimeWeekdaySchedule,
    )
    val from = schedule.fromHour * 60 + schedule.fromMinute
    val to = schedule.toHour * 60 + schedule.toMinute
    val minute = now.hour * 60 + now.minute
    val inside = if (from < to) minute in from until to else from != to && (minute >= from || minute < to)
    return schedule.takeIf { inside }
}

/** Whether calls may interrupt Quiet Time (`dndInterruptionsMask` includes phone calls). */
internal fun callsMayInterrupt(prefs: List<WatchPreference<*>>): Boolean =
    (prefs.valueOf(EnumWatchPref.QuietTimeInterruptions).code.toInt() and AlertMask.PhoneCalls.code.toInt()) != 0
