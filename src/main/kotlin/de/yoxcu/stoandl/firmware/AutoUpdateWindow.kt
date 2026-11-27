package de.yoxcu.stoandl.firmware

import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import kotlinx.datetime.toKotlinLocalTime
import java.time.LocalDateTime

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
