@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.database.asMillisecond
import io.rebble.libpebblecommon.database.dao.NotificationAppRealDao
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.database.entity.MuteState
import io.rebble.libpebblecommon.database.entity.NotificationAppItem
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The wrist's "Mute <app>" action: one press mutes for [WRIST_MUTE], never for good. */
class WristMuteTest {
    private val now = Instant.parse("2026-11-30T10:01:30Z")
    private val neoChat = NotificationAppItem(
        packageName = "NeoChat", name = "NeoChat", muteState = MuteState.Never,
        channelGroups = emptyList(), stateUpdated = Instant.fromEpochMilliseconds(0).asMillisecond(),
        lastNotified = Instant.fromEpochMilliseconds(0).asMillisecond(), muteExpiration = null,
        vibePatternName = null, colorName = null, iconCode = null,
    )

    @Test
    fun `the wrist Mute action mutes the app for an hour`() = runBlocking {
        val written = mutableListOf<NotificationAppItem>()
        val apps = strictStub<NotificationAppRealDao> { method, args ->
            when (method) {
                "getEntry" -> neoChat.takeIf { args!![0] == "NeoChat" }
                "insertOrReplace" -> { written += args!![0] as NotificationAppItem; Unit }
                else -> throw UnsupportedOperationException(method)
            }
        }
        val routes = NotifRouteTable()
        val item = Uuid.random()
        // Reply 0, Mute 1, Dismiss 2, as WatchNotifier numbers them.
        routes.put(item, NotifRoute(ownerId = "desktop", mutePkg = "NeoChat", muteActionId = 1, replyActionId = 0))
        val router = WatchActionRouter(
            routes, NotifOwnerRegistry(), apps, strictStub<TimelineNotificationRealDao>(),
            CoroutineScope(Dispatchers.Unconfined), now = { now },
        )

        val result = router.invoke(item, BaseAction(1u, TimelineActionType.Generic, emptyList()), emptyList())

        assertTrue(result.success)
        val muted = written.single()
        assertEquals(MuteState.Always, muted.muteState)
        assertEquals(now + 1.hours, muted.muteExpiration?.instant)
        assertTrue(isMutedNow(muted, now + 59.minutes))
        assertFalse(isMutedNow(muted, now + 61.minutes), "the mute ends on its own")
    }

    @Test
    fun `the title names the app and the hour, cutting only the name`() {
        assertEquals("Mute NeoChat 1h", wristMuteTitle("NeoChat"))
        val long = wristMuteTitle("Ä".repeat(60))
        assertTrue(long.encodeToByteArray().size <= 64, long)
        assertTrue(long.startsWith("Mute Ä") && long.endsWith("Ä 1h"), long)
    }
}
