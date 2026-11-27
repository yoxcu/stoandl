package de.yoxcu.stoandl.firmware

import de.yoxcu.stoandl.config.StoandlConfig
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.datetime.toKotlinLocalTime
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * `firmware.auto_update_window`: a daily from-to window in local time, read with the watch's Quiet Time
 * schedule type (a window whose end is before its start runs past midnight). The firmware loop runs once
 * when a window opens; these say which opening that is.
 */

/** When the window that holds [now] opened, or null when [now] is outside the window. */
internal fun QuietTimeSchedule.openedAt(now: LocalDateTime): LocalDateTime? {
    if (!contains(now.toLocalTime().toKotlinLocalTime())) return null
    val today = now.toLocalDate().atTime(fromHour, fromMinute)
    return if (today <= now) today else today.minusDays(1)
}

/** The next time the window opens after [now]. */
internal fun QuietTimeSchedule.nextOpening(now: LocalDateTime): LocalDateTime {
    val today = now.toLocalDate().atTime(fromHour, fromMinute)
    return if (today > now) today else today.plusDays(1)
}

/**
 * The firmware loop beside the fresh-connect check: [check] every [intervalMs] or, with `firmware.auto_update`
 * on and a window set, once each time the window opens (at once when it starts inside one; a re-plan inside
 * the same opening doesn't run it again). A change of either auto-update key in [config] re-plans the wait.
 * [waitUntil] waits for a wall-clock deadline (epoch ms) and may return a little early: the next pass then
 * finds the window still shut and waits for the same opening again.
 */
internal suspend fun firmwareCheckLoop(
    config: StateFlow<StoandlConfig>,
    intervalMs: Long,
    nowMs: () -> Long,
    waitUntil: suspend (deadlineMs: Long) -> Unit,
    zone: () -> ZoneId = { ZoneId.systemDefault() },
    check: suspend () -> Unit,
): Nothing {
    var ranIn: LocalDateTime? = null  // the opening of the window it last ran in
    while (true) {
        val cfg = config.value
        val settings = cfg.firmwareAutoUpdate to cfg.firmwareAutoUpdateWindow
        val window = QuietTimeSchedule.parse(cfg.firmwareAutoUpdateWindow)?.takeIf { cfg.firmwareAutoUpdate }
        val at = nowMs()
        val tz = zone()
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), tz)
        val opened = window?.openedAt(now)
        if (opened != null && opened != ranIn) {
            ranIn = opened
        } else {
            val deadline = window?.nextOpening(now)?.atZone(tz)?.toInstant()?.toEpochMilli() ?: (at + intervalMs)
            val elapsed = merge(
                flow { waitUntil(deadline); emit(true) },
                config.filter { (it.firmwareAutoUpdate to it.firmwareAutoUpdateWindow) != settings }.map { false },
            ).first()
            // A window's next pass finds it open and runs there.
            if (!elapsed || window != null) continue
        }
        check()
    }
}
