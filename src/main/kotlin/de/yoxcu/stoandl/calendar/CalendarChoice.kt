package de.yoxcu.stoandl.calendar

import de.yoxcu.stoandl.pebble.STYLE_RESET_WORDS
import de.yoxcu.stoandl.pebble.iconWithoutTinyVariant
import de.yoxcu.stoandl.pebble.timelineIconOf
import io.rebble.libpebblecommon.database.entity.CalendarEntity

/** The calendar a `calendar enable|disable|icon` query names, or the status that refuses it. */
internal sealed interface CalendarMatch {
    data class Found(val calendar: CalendarEntity) : CalendarMatch
    /** `notfound:…` or `ambiguous:…`. */
    data class Refused(val status: String) : CalendarMatch
}

/**
 * The calendar [query] names among [cals]: its numeric id, else its exact name (any case), so a calendar
 * whose name is part of another's ("Work", "Workout") can be picked in full, else the one name containing it.
 */
internal fun resolveCalendar(cals: List<CalendarEntity>, query: String): CalendarMatch {
    val matches = query.toIntOrNull()?.let { id -> cals.filter { it.id == id } }?.takeIf { it.isNotEmpty() }
        ?: cals.filter { it.name.equals(query, ignoreCase = true) }.takeIf { it.isNotEmpty() }
        ?: cals.filter { it.name.contains(query, ignoreCase = true) }
    return when {
        matches.isEmpty() -> CalendarMatch.Refused("notfound:No calendar matching '$query'")
        matches.size > 1 -> CalendarMatch.Refused(
            "ambiguous:" + matches.joinToString("; ") { "${it.id}:${it.name}" } +
                " — type the exact name or the id to pick just one",
        )
        else -> CalendarMatch.Found(matches.single())
    }
}

/** What `SetCalendarIcon` stores for its icon argument, or the status that refuses it. */
internal sealed interface CalendarIconChoice {
    /** libpebble3's `iconCode`: the icon's `system://images/…` code, which its pin build reads back; null
     *  for the calendar icon. */
    data class Store(val code: String?) : CalendarIconChoice
    data class Refused(val status: String) : CalendarIconChoice
}

/**
 * A calendar pin's icon by [TimelineIcon][io.rebble.libpebblecommon.packets.blobdb.TimelineIcon] name or
 * `system://` code, the same set `notif style` takes (the icons the watch has a small version of, which a
 * pin's tiny icon needs); `default` or `none` goes back to the calendar icon.
 */
internal fun calendarIconChoice(arg: String): CalendarIconChoice {
    val name = arg.trim()
    if (name.lowercase() in STYLE_RESET_WORDS) return CalendarIconChoice.Store(null)
    timelineIconOf(name)?.let { return CalendarIconChoice.Store(it.code) }
    iconWithoutTinyVariant(name)?.let {
        return CalendarIconChoice.Refused("error:Icon '${it.name}' has no small version on the watch (stoandl notif styles lists those that do)")
    }
    return CalendarIconChoice.Refused("error:Unknown icon '$name' (stoandl notif styles lists them)")
}
