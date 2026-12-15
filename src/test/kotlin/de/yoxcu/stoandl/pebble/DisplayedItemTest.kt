@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.ext.replyToDisplayedResult
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.DisplayedNotificationReplyResult
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.buildTimelineNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The watch's notification window state (PebbleOS 4.40+): which notification is on screen, who is told,
 *  and where a reply to "the one on screen" goes. A wrong pick replies to the wrong conversation. */
class DisplayedItemTest {
    private val t0 = Instant.fromEpochSeconds(1_800_000_000)
    private val a = Uuid.random()
    private val b = Uuid.random()

    @Test
    fun `the item on screen is the newest report not after the time asked`() {
        val history = listOf(DisplayedItem(t0, a), DisplayedItem(t0 + 5.seconds, b), DisplayedItem(t0 + 9.seconds, null))
        assertNull(displayedAt(history, t0 - 1.seconds))
        assertEquals(a, displayedAt(history, t0))
        assertEquals(a, displayedAt(history, t0 + 4.seconds))
        assertEquals(b, displayedAt(history, t0 + 5.seconds))
        assertNull(displayedAt(history, t0 + 9.seconds), "the window closed")
        assertNull(displayedAt(emptyList(), t0))
        // Two reports at the same instant: the later one is what the window shows.
        assertEquals(b, displayedAt(listOf(DisplayedItem(t0, a), DisplayedItem(t0, b)), t0))
    }

    private class Owner(override val id: String, private val fail: Boolean = false) : NotifOwner {
        val displayed = mutableListOf<Pair<Uuid, String?>>()
        val replies = mutableListOf<Triple<Uuid, String?, String>>()
        override suspend fun onAction(itemId: Uuid, token: String?, actionId: String) = Unit
        override suspend fun onReply(itemId: Uuid, token: String?, text: String) {
            if (fail) throw IllegalStateException("the service is down")
            replies += Triple(itemId, token, text)
        }
        override suspend fun onDismiss(itemId: Uuid, token: String?) = Unit
        override suspend fun onDisplayed(itemId: Uuid, token: String?) { displayed += itemId to token }
    }

    private var now = t0
    private val routes = NotifRouteTable()
    private val owners = NotifOwnerRegistry()
    private val chat = Owner("chat").also(owners::register)
    private val other = Owner("other").also(owners::register)
    private val broken = Owner("broken", fail = true).also(owners::register)
    private val dao = strictStub<TimelineNotificationRealDao> { method, args ->
        if (method != "getEntry") throw UnsupportedOperationException(method)
        val id = args!![0] as Uuid
        buildTimelineNotification(parentId = SystemAppIDs.ANDROID_NOTIFICATIONS_UUID, timestamp = t0) {
            itemID = id
            attributes { title { "Alice" } }
        }
    }
    private val router = WatchActionRouter(routes, owners, null, dao, CoroutineScope(Dispatchers.Unconfined), now = { now })

    private fun show(itemId: Uuid?, at: Instant) { now = at; router.onDisplayedItem(itemId) }

    @Test
    fun `only the owner of the item on screen is told, with its token`() {
        routes.put(a, NotifRoute(ownerId = "chat", ownerToken = "!room", replyActionId = 1))
        show(a, t0)
        show(Uuid.random(), t0 + 1.seconds) // an item stoandl has no route for
        show(null, t0 + 2.seconds)
        assertEquals(listOf<Pair<Uuid, String?>>(a to "!room"), chat.displayed)
        assertTrue(other.displayed.isEmpty())
    }

    @Test
    fun `a reply goes to the owner of the notification on screen then`() = runBlocking {
        routes.put(a, NotifRoute(ownerId = "chat", ownerToken = "!room", replyActionId = 1))
        routes.put(b, NotifRoute(ownerId = "other", replyActionId = 1))
        show(a, t0)
        show(b, t0 + 10.seconds)
        assertEquals(DisplayedNotificationReplyResult.Sent("Alice"), router.replyToDisplayedNotification("On my way", t0 + 3.seconds))
        assertEquals(listOf<Triple<Uuid, String?, String>>(Triple(a, "!room", "On my way")), chat.replies)
        assertTrue(other.replies.isEmpty())
    }

    @Test
    fun `a notification without a Reply action is not replyable`() = runBlocking {
        routes.put(a, NotifRoute(ownerId = "chat"))
        show(a, t0)
        assertEquals(DisplayedNotificationReplyResult.NotReplyable, router.replyToDisplayedNotification("hi", t0))
        assertTrue(chat.replies.isEmpty())
    }

    @Test
    fun `nothing on screen, a closed window or an unrouted item is no notification`() = runBlocking {
        assertEquals(DisplayedNotificationReplyResult.NoNotificationDisplayed, router.replyToDisplayedNotification("hi", t0))
        routes.put(a, NotifRoute(ownerId = "chat", replyActionId = 1))
        show(a, t0)
        show(null, t0 + 1.seconds)
        assertEquals(DisplayedNotificationReplyResult.NoNotificationDisplayed, router.replyToDisplayedNotification("hi", t0 + 2.seconds))
        show(Uuid.random(), t0 + 3.seconds)
        assertEquals(DisplayedNotificationReplyResult.NoNotificationDisplayed, router.replyToDisplayedNotification("hi", t0 + 3.seconds))
        assertTrue(chat.replies.isEmpty())
    }

    @Test
    fun `a reply is possible only to a routed Reply item whose owner is still there`() {
        val noReply = Uuid.random()
        val orphan = Uuid.random()
        routes.put(a, NotifRoute(ownerId = "chat", ownerToken = "!room", replyActionId = 1))
        routes.put(noReply, NotifRoute(ownerId = "chat"))
        routes.put(orphan, NotifRoute(ownerId = "gone", replyActionId = 1)) // e.g. an extension since stopped
        assertFalse(router.canReplyToDisplayedNotification(t0), "nothing on screen")
        show(a, t0)
        assertTrue(router.canReplyToDisplayedNotification(t0 + 1.seconds))
        show(Uuid.random(), t0 + 2.seconds)
        assertFalse(router.canReplyToDisplayedNotification(t0 + 2.seconds), "no route")
        show(noReply, t0 + 3.seconds)
        assertFalse(router.canReplyToDisplayedNotification(t0 + 3.seconds), "no Reply action")
        show(orphan, t0 + 4.seconds)
        assertFalse(router.canReplyToDisplayedNotification(t0 + 4.seconds), "owner gone")
        show(a, t0 + 5.seconds)
        show(null, t0 + 6.seconds)
        assertFalse(router.canReplyToDisplayedNotification(t0 + 7.seconds), "the window closed")
        assertTrue(router.canReplyToDisplayedNotification(t0 + 5.seconds), "still known for the time it was on screen")
        assertTrue(chat.replies.isEmpty(), "asking replies nothing")
    }

    @Test
    fun `an owner failing the reply is Failed`() = runBlocking {
        routes.put(a, NotifRoute(ownerId = "broken", replyActionId = 1))
        show(a, t0)
        assertEquals(DisplayedNotificationReplyResult.Failed, router.replyToDisplayedNotification("hi", t0))
    }

    @Test
    fun `the history keeps the newest reports only`() = runBlocking {
        routes.put(a, NotifRoute(ownerId = "chat", replyActionId = 1))
        show(a, t0)
        repeat(MAX_DISPLAYED_ITEMS) { i -> show(null, t0 + (i + 1).seconds) }
        // The report of a fell out: nothing is known before the oldest one kept.
        assertEquals(DisplayedNotificationReplyResult.NoNotificationDisplayed, router.replyToDisplayedNotification("hi", t0))
    }

    @Test
    fun `an extension's replyToDisplayed gets one word per outcome`() {
        assertEquals("sent", replyToDisplayedResult(DisplayedNotificationReplyResult.Sent(null)))
        assertEquals("none", replyToDisplayedResult(DisplayedNotificationReplyResult.NoNotificationDisplayed))
        assertEquals("not_replyable", replyToDisplayedResult(DisplayedNotificationReplyResult.NotReplyable))
        assertEquals("failed", replyToDisplayedResult(DisplayedNotificationReplyResult.Failed))
        assertEquals("unsupported", replyToDisplayedResult(DisplayedNotificationReplyResult.Unsupported))
        // The `at` forms docs/extensions.md promises: Z or an offset, the same instant.
        assertEquals(Instant.parse("2026-11-27T09:14:05Z"), Instant.parse("2026-11-27T10:14:05+01:00"))
    }
}
