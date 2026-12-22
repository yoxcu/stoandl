@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.alarms

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.SystemAppIDs.ALARMS_APP_UUID
import io.rebble.libpebblecommon.database.entity.TimelinePin
import io.rebble.libpebblecommon.database.entity.buildTimelinePin
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.packets.blobdb.TimelineItemLayout
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * The next alarm as one timeline pin (`alarms.pin`), under the watch's own Alarms source, which the timeline names
 * "Alarms". Its uuid is fixed, so a new alarm replaces it, and it is written only when it changes: every write is a
 * transfer and a flash write on the watch.
 */
internal class AlarmPin(private val insert: (TimelinePin) -> Unit, private val delete: (Uuid) -> Unit) {
    private val log = KotlinLogging.logger {}
    private data class Content(val title: String, val at: Long)
    private var shown: Content? = null
    private var known = false

    /** Show [next]; null removes the pin. */
    @Synchronized
    fun set(next: ClockItem?) {
        val content = next?.let { Content(it.title, it.nextRing) }
        if (known && content == shown) return
        known = true
        shown = content
        if (content == null) {
            log.debug { "No alarm pin" }
            delete(ALARM_PIN_UUID)
            return
        }
        val at = Instant.fromEpochSeconds(content.at)
        log.info { "Alarm pin: '${content.title}' at $at" }
        insert(buildTimelinePin(parentId = ALARMS_APP_UUID, timestamp = at) {
            itemID = ALARM_PIN_UUID
            duration = Duration.ZERO
            layout = TimelineItemLayout.GenericPin
            attributes {
                title { content.title }
                tinyIcon { TimelineIcon.AlarmClock }
            }
        })
    }
}

internal val ALARM_PIN_UUID = Uuid.parse("a1c0ffee-0007-4d07-8a07-7e6b5c4d3e27")
