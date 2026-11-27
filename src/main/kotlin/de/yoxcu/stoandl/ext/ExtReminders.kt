@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.ext

import io.rebble.libpebblecommon.SystemAppIDs.REMINDERS_APP_UUID
import io.rebble.libpebblecommon.database.entity.TimelinePin
import io.rebble.libpebblecommon.database.entity.TimelineReminder
import io.rebble.libpebblecommon.database.entity.buildTimelinePin
import io.rebble.libpebblecommon.database.entity.buildTimelineReminder
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.packets.blobdb.TimelineItemLayout
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** An `at` this far behind now is still taken ("in 0 minutes", a slow request); further back is refused. */
private val PAST_GRACE = 1.minutes

/** The longest title kept: a timeline title has no hard limit, but the watch shows two lines of it. */
private const val TITLE_MAX = 128

/** What an extension's `addReminder` puts on the watch: a timeline pin and its reminder, at the same moment. */
internal data class ExtReminder(val pin: TimelinePin, val reminder: TimelineReminder)

/**
 * The `at` of an `addReminder`: an ISO-8601 instant with an offset or Z ("2026-11-27T15:30:00+01:00").
 * A local time without an offset is refused, since the extension and the daemon may not share a zone;
 * so is a moment more than a minute ago. The failure's message is the error the extension gets.
 */
internal fun extReminderAt(raw: String?, now: Instant): Result<Instant> {
    val s = raw?.trim().orEmpty()
    if (s.isEmpty()) return Result.failure(IllegalArgumentException("missing at"))
    val at = runCatching { Instant.parse(s) }.getOrNull()
        ?: return Result.failure(IllegalArgumentException("at '$s' is not an ISO-8601 instant with an offset"))
    if (at < now - PAST_GRACE) return Result.failure(IllegalArgumentException("at '$s' has passed"))
    return Result.success(at)
}

/** One extension's reminder [title] at [at]'s minute: the same three give the same pin, so a repeat replaces
 *  it, also a timer asked for again seconds later (its `at` is now + the duration, seconds and all). */
internal fun extReminderUuid(extension: String, title: String, at: Instant): Uuid =
    nameUuid("stoandl-ext-reminder:$extension\u0000$title\u0000${at.toEpochMilliseconds() / 60_000 * 60_000}")

/** An `addReminder {title, at, note?}` request's reminder, or the failure whose message the extension gets. */
internal fun extReminderRequest(extension: String, params: JsonObject?, now: Instant): Result<ExtReminder> {
    val title = params?.str("title")?.trim().orEmpty()
    if (title.isEmpty()) return Result.failure(IllegalArgumentException("missing title"))
    val at = extReminderAt(params?.str("at"), now).getOrElse { return Result.failure(it) }
    return Result.success(extReminder(extension, title, at, params?.str("note")))
}

/**
 * The pin and reminder for [extension]'s `addReminder`. Both sit under the watch's Reminders data source,
 * so the timeline names them "Reminders" (the watch then offers no Snooze, as for its own reminders); the
 * reminder buzzes at [at] and has a Dismiss action, without which its popup would have no action menu. The
 * reminder's uuid is derived from the pin's, so a repeat replaces both.
 */
internal fun extReminder(extension: String, title: String, at: Instant, note: String?): ExtReminder {
    val text = title.trim().take(TITLE_MAX)
    val detail = note?.trim()?.takeIf { it.isNotEmpty() }
    val pinUuid = extReminderUuid(extension, text, at)
    val pin = buildTimelinePin(parentId = REMINDERS_APP_UUID, timestamp = at) {
        itemID = pinUuid
        duration = Duration.ZERO
        layout = TimelineItemLayout.GenericPin
        attributes {
            title { text }
            detail?.let { d -> body { d } }
            tinyIcon { TimelineIcon.NotificationReminder }
        }
    }
    val reminder = buildTimelineReminder(parentId = pinUuid, timestamp = at) {
        itemID = nameUuid("stoandl-ext-reminder-alert:$pinUuid")
        attributes {
            title { text }
            detail?.let { d -> body { d } }
            tinyIcon { TimelineIcon.NotificationReminder }
        }
        actions {
            action(TimelineActionType.Dismiss) { attributes { title { "Dismiss" } } }
        }
    }
    return ExtReminder(pin, reminder)
}

private fun nameUuid(name: String): Uuid {
    val d = MessageDigest.getInstance("SHA-256").digest(name.toByteArray())
    d[6] = ((d[6].toInt() and 0x0F) or 0x50).toByte()   // version 5-style
    d[8] = ((d[8].toInt() and 0x3F) or 0x80).toByte()   // RFC 4122 variant
    return Uuid.fromByteArray(d.copyOf(16))
}
