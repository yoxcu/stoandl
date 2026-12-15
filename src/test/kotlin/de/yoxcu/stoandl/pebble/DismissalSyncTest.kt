@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.dbus.NotifSource
import de.yoxcu.stoandl.dbus.NotificationEvent
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.freedesktop.dbus.types.UInt32
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** Desktop → watch dismissals, the route table that finds the watch item, and what we claim to the watch. */
class DismissalSyncTest {
    private val routes = NotifRouteTable()
    private val retracted = mutableListOf<Uuid>()
    private var sync = true
    private val owner = DesktopNotifOwner(routes, syncDismissals = { sync }, retract = { retracted += it })

    private fun sent(ref: DesktopNotifRef): Uuid =
        Uuid.random().also { routes.put(it, NotifRoute(ownerId = "desktop", ownerToken = ref.encode())) }

    private fun closed(owner: String?, id: Long, reason: Long) =
        NotificationEvent.Closed(owner, UInt32(id), UInt32(reason))

    @Test
    fun `closed by the user or the app clears the watch item`() = runBlocking {
        val a = sent(DesktopNotifRef.Fdo(":1.5", 7))
        val b = sent(DesktopNotifRef.Fdo(":1.5", 8))
        owner.onEvent(closed(":1.5", 7, 2))
        owner.onEvent(closed(":1.5", 8, 3))
        assertEquals(listOf(a, b), retracted)
    }

    @Test
    fun `an expired popup or an undefined reason stays on the watch`() = runBlocking {
        sent(DesktopNotifRef.Fdo(":1.5", 7))
        owner.onEvent(closed(":1.5", 7, 1))
        owner.onEvent(closed(":1.5", 7, 4))
        assertTrue(retracted.isEmpty())
    }

    @Test
    fun `a close from another server instance doesn't hit a reused id`() = runBlocking {
        sent(DesktopNotifRef.Fdo(":1.5", 7))
        owner.onEvent(closed(":1.99", 7, 2))
        assertTrue(retracted.isEmpty())
        // An unknown server on either side matches by id.
        val c = sent(DesktopNotifRef.Fdo(null, 9))
        owner.onEvent(closed(":1.5", 9, 2))
        assertEquals(listOf(c), retracted)
    }

    @Test
    fun `portal and GTK withdrawals clear their own item only`() = runBlocking {
        val p = sent(DesktopNotifRef.Portal(":1.20", "org.kde.neochat", "1"))
        val g = sent(DesktopNotifRef.Gtk("org.gnome.Fractal", "1"))
        owner.onEvent(NotificationEvent.Removed(NotifSource.GTK, "org.kde.neochat", "1"))
        assertTrue(retracted.isEmpty())
        owner.onEvent(NotificationEvent.Removed(NotifSource.PORTAL, "org.kde.neochat", "1"))
        owner.onEvent(NotificationEvent.Removed(NotifSource.GTK, "org.gnome.Fractal", "1"))
        assertEquals(listOf(p, g), retracted)
    }

    @Test
    fun `nothing propagates with sync_dismissals off`() = runBlocking {
        sync = false
        sent(DesktopNotifRef.Fdo(":1.5", 7))
        owner.onEvent(closed(":1.5", 7, 2))
        assertTrue(retracted.isEmpty())
    }

    @Test
    fun `a wrist dismiss leaves no route, so the server's close report is not echoed`() = runBlocking {
        val item = sent(DesktopNotifRef.Fdo(":1.5", 7))
        routes.remove(item) // WatchActionRouter drops the route before closing the desktop original
        owner.onEvent(closed(":1.5", 7, 3))
        assertTrue(retracted.isEmpty())
    }

    /** F38: a plugin's showNotification goes straight into libpebble3's notification table, with no route, and
     *  carries the Dismiss the fork adds to every plugin notification: a wrist Dismiss of it must clear it on the
     *  watch and close nothing on the desktop. Every wrist Dismiss (and the ANCS one) only marks the item read:
     *  since upstream 02e8cab9 markForDeletion deletes it from the watch's history, which is the watch's own
     *  notifDismissalSync choice. */
    @Test
    fun `a wrist dismiss marks the item read and closes only a desktop original`() = runBlocking {
        val dismissed = mutableListOf<Pair<Uuid, String?>>()
        val owners = NotifOwnerRegistry().apply {
            register(object : NotifOwner {
                override val id = "desktop"
                override suspend fun onAction(itemId: Uuid, token: String?, actionId: String) = Unit
                override suspend fun onReply(itemId: Uuid, token: String?, text: String) = Unit
                override suspend fun onDismiss(itemId: Uuid, token: String?) { dismissed += itemId to token }
            })
        }
        val read = mutableListOf<Uuid>()
        val dao = strictStub<TimelineNotificationRealDao> { method, args ->
            // markForDeletion falls through to the strict stub's refusal, which the router swallows: the
            // `read` list below is what proves it was never the call.
            if (method != "markNotificationRead") throw UnsupportedOperationException(method)
            read += args!![0] as Uuid
            Unit
        }
        val router = WatchActionRouter(routes, owners, null, dao, CoroutineScope(Dispatchers.Unconfined))
        val dismiss = BaseAction(0u, TimelineActionType.Dismiss, emptyList())

        val fromPlugin = Uuid.random()
        val result = router.invoke(fromPlugin, dismiss, emptyList())
        assertTrue(result.success)
        assertEquals(listOf(fromPlugin), read)
        assertTrue(dismissed.isEmpty(), "no desktop notification behind a plugin's")

        val fromDesktop = sent(DesktopNotifRef.Fdo(":1.5", 7))
        router.invoke(fromDesktop, dismiss, emptyList())
        assertEquals(listOf(fromDesktop), dismissed.map { it.first }, "a desktop one is closed through its route")

        val ancs = Uuid.random()
        router.invoke(ancs, BaseAction(0u, TimelineActionType.AncsDismiss, emptyList()), emptyList())
        assertEquals(listOf(fromPlugin, fromDesktop, ancs), read, "each dismiss marked read, none deleted")
    }

    @Test
    fun `routes expire by age and the oldest go first past the cap`() {
        var now = 0L
        val table = NotifRouteTable(ttlMs = 1000, maxRoutes = 3, now = { now })
        val ids = List(4) { Uuid.random() }
        ids.forEachIndexed { i, id -> now = i * 10L; table.put(id, NotifRoute(ownerId = "x")) }
        assertNull(table.get(ids[0]), "evicted past the cap")
        assertEquals(3, table.size)
        now = 1015
        assertNull(table.get(ids[1]), "older than the TTL")
        assertEquals(NotifRoute(ownerId = "x"), table.get(ids[3]))
        // A re-send refreshes the entry's age.
        table.put(ids[2], NotifRoute(ownerId = "x"))
        now = 1035
        assertEquals(NotifRoute(ownerId = "x"), table.get(ids[2]))
    }

    @Test
    fun `removeOwner and findItem only see the owner's routes`() {
        val a = Uuid.random(); val b = Uuid.random()
        routes.put(a, NotifRoute(ownerId = "matrix", ownerToken = "t"))
        routes.put(b, NotifRoute(ownerId = "desktop", ownerToken = "t"))
        assertEquals(b, routes.findItem("desktop") { it == "t" })
        assertEquals(1, routes.removeOwner("matrix"))
        assertNull(routes.findItem("matrix") { true })
    }

    @Test
    fun `the watch is told about two-way dismissal, so history items keep their actions`() {
        assertTrue(ProtocolCapsFlag.SupportsTwoWayDismissal in WatchClaims.phoneCapabilities)
        assertTrue(ProtocolCapsFlag.SupportsExtendedMusicProtocol in WatchClaims.phoneCapabilities)
        assertTrue(ProtocolCapsFlag.SupportsImageFetch in WatchClaims.phoneCapabilities)
        assertFalse(closesOnWatch(1))
    }
}
