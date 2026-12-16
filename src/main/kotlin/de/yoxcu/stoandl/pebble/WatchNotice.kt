package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.notification.AppNamePlacement
import de.yoxcu.stoandl.notification.watchFields
import de.yoxcu.stoandl.notification.watchText
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.connection.endpointmanager.timeline.CustomTimelineActionHandler
import io.rebble.libpebblecommon.database.entity.buildTimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.services.blobdb.TimelineActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * A notice from stoandl itself, sent straight to the watch (not through the desktop bridge): the firmware
 * update and "PebbleOS updated" notices, the store's app updates. Laid out like every forwarded notification,
 * with stoandl as the app ([placement] is `notification.app_name`), under the parent the desktop notifications
 * use, so the watch round-trips its action. [action] (a label and what it runs, in [scope]) is action 0, then
 * Dismiss; the wrist then shows [actionDone]. The send is libpebble3's (queued while no watch is connected, as
 * any notification).
 */
internal suspend fun sendWatchNotice(
    lp: LibPebble,
    placement: AppNamePlacement,
    scope: CoroutineScope,
    title: String,
    body: String,
    action: Pair<String, suspend () -> Unit>? = null,
    actionDone: String = "Done",
) {
    val fields = watchFields(appName = "stoandl", title = title, subtitle = null, body = body, placement = placement)
    val notif = buildTimelineNotification(
        parentId = SystemAppIDs.ANDROID_NOTIFICATIONS_UUID,
        timestamp = Clock.System.now(),
    ) {
        attributes {
            watchText(fields)
            tinyIcon { TimelineIcon.NotificationFlag }
        }
        actions {
            if (action != null) action(TimelineActionType.Generic) { attributes { title { action.first } } }   // actionId 0
            action(TimelineActionType.Dismiss) { attributes { title { "Dismiss" } } }
        }
    }
    // A per-item handler (no global one needed): the action runs in [scope], the wrist gets its answer at once.
    val handlers = action?.let { (_, run) ->
        mapOf<UByte, CustomTimelineActionHandler>(
            0.toUByte() to {
                scope.launch { run() }
                TimelineActionResult(true, TimelineIcon.ResultSent, actionDone)
            }
        )
    }
    lp.sendNotification(notif, handlers)
}
