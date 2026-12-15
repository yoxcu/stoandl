@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** What the wrist shows after a named action: chosen when the notification is sent, from the action's key or
 *  English label, and kept in its route so the answer survives a daemon restart. */
class ActionResultTest {
    @Test
    fun `an action's key, then its English label, picks the result`() {
        val table = mapOf(
            NotifAction("mark-as-read", "Gelesen") to ActionResult.MarkedRead,
            NotifAction("mark_read", "x") to ActionResult.MarkedRead,
            NotifAction("READ", "x") to ActionResult.MarkedRead,
            NotifAction("delete", "Löschen") to ActionResult.Deleted,
            NotifAction("trash", "x") to ActionResult.Deleted,
            NotifAction("archive", "x") to ActionResult.Archived,
            NotifAction("like", "x") to ActionResult.Liked,
            // No known key: the label, exact and in any case.
            NotifAction("action-1", "Mark as read") to ActionResult.MarkedRead,
            NotifAction("2", " mark as READ ") to ActionResult.MarkedRead,
            NotifAction("3", "Move to Trash") to ActionResult.Deleted,
            NotifAction("4", "Archive") to ActionResult.Archived,
            NotifAction("5", "Like") to ActionResult.Liked,
            // Anything else is Done: another language, a longer label, Open.
            NotifAction("6", "Als gelesen markieren") to ActionResult.Done,
            NotifAction("7", "Mark all as read") to ActionResult.Done,
            NotifAction("default", "Open") to ActionResult.Done,
            NotifAction("preview", "Preview") to ActionResult.Done,
        )
        for ((action, result) in table) assertEquals(result, ActionResult.of(action), "$action")
        assertEquals(TimelineIcon.NotificationGoogleInbox, ActionResult.MarkedRead.icon)
        assertEquals("Marked as read", ActionResult.MarkedRead.text)
        assertEquals(TimelineIcon.ResultDeleted, ActionResult.Deleted.icon)
        assertEquals(TimelineIcon.ThumbsUp, ActionResult.Liked.icon)
        assertEquals(TimelineIcon.GenericConfirmation, ActionResult.Done.icon)
        assertEquals("Done", ActionResult.Done.text)
    }

    private val acted = mutableListOf<String>()
    private val owners = NotifOwnerRegistry().apply {
        register(object : NotifOwner {
            override val id = "desktop"
            override suspend fun onAction(itemId: Uuid, token: String?, actionId: String) { acted += actionId }
            override suspend fun onReply(itemId: Uuid, token: String?, text: String) {}
            override suspend fun onDismiss(itemId: Uuid, token: String?) {}
        })
    }

    private fun answer(routes: NotifRouteTable, item: Uuid, actionId: Int) = runBlocking {
        WatchActionRouter(routes, owners, null, strictStub<TimelineNotificationRealDao>(), CoroutineScope(Dispatchers.Unconfined))
            .invoke(item, BaseAction(actionId.toUByte(), TimelineActionType.Generic, emptyList()), emptyList())
    }

    @Test
    fun `the sent notification's route carries the results and the router shows them`() {
        val lp = strictStub<LibPebble> { method, _ ->
            if (method == "sendNotification") Unit else throw UnsupportedOperationException("LibPebble.$method")
        }
        val nowhere = File("/nonexistent/stoandl-test")
        val config = StoandlConfig.load(File(nowhere, "stoandl.conf"), logResult = false).copy(notificationPerApp = false)
        val routes = NotifRouteTable()
        val notifier = WatchNotifier(
            AtomicReference(lp), routes, null, strictStub(), ConfigStore(config),
            NotificationFilters(File(nowhere, "filters")), AppNamePlacements(File(nowhere, "app-name")),
        )
        val actions = listOf(NotifAction("default", "Open"), NotifAction("mark-as-read", "Mark as read"), NotifAction("x", "Delete"))
        val item = runBlocking { notifier.push(NotifRequest("Thunderbird", "Bob", "hi", actions = actions), "desktop", null) }!!
        assertEquals(mapOf(1 to "MarkedRead", 2 to "Deleted"), routes.get(item)?.namedResults)

        val open = answer(routes, item, 0)
        assertTrue(open.success)
        assertEquals(TimelineIcon.GenericConfirmation to "Done", open.icon to open.title)
        val read = answer(routes, item, 1)
        assertEquals(TimelineIcon.NotificationGoogleInbox to "Marked as read", read.icon to read.title)
        val deleted = answer(routes, item, 2)
        assertEquals(TimelineIcon.ResultDeleted to "Deleted", deleted.icon to deleted.title)
        assertEquals(listOf("default", "mark-as-read", "x"), acted)
    }

    @Test
    fun `a route saved before the results answers Done`() {
        // A route as NotifRouteStore wrote it before namedResults existed.
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(
            NotifRoute.serializer(), """{"ownerId":"desktop","namedActions":{"0":"mark-as-read"}}""",
        )
        assertEquals(emptyMap(), old.namedResults)
        val routes = NotifRouteTable()
        val item = Uuid.random()
        routes.put(item, old)
        val result = answer(routes, item, 0)
        assertTrue(result.success)
        assertEquals(TimelineIcon.GenericConfirmation to "Done", result.icon to result.title)
        assertEquals(listOf("mark-as-read"), acted)
    }
}
