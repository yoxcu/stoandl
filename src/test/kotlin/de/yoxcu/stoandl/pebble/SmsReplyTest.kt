@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.ExperimentalUnsignedTypes::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.contacts.DialerNameCache
import de.yoxcu.stoandl.dbus.FreedesktopNotifications
import de.yoxcu.stoandl.dbus.KdeNotificationManager
import de.yoxcu.stoandl.dbus.NotificationEvent
import de.yoxcu.stoandl.dbus.NotificationMonitorState
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.ChatMutes
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.secret.FileSecretStore
import de.yoxcu.stoandl.testutil.connect
import de.yoxcu.stoandl.testutil.strictStub
import de.yoxcu.stoandl.testutil.withPrivateBus
import de.yoxcu.stoandl.voice.VoiceBackends
import de.yoxcu.stoandl.voice.VoiceModels
import de.yoxcu.stoandl.voice.VoiceNotes
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.database.entity.BaseAttribute
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Plasma's notification server, as far as the wrist needs it; [KdeNotificationManager] only when patched
 *  (a real stock one has its `InvokeAction`). */
private open class StockPlasma : FreedesktopNotifications {
    val closed = CopyOnWriteArrayList<Long>()
    override fun Notify(app_name: String, replaces_id: UInt32, app_icon: String, summary: String, body: String,
        actions: List<String>, hints: Map<String, Variant<*>>, expire_timeout: Int): UInt32 = UInt32(1)
    override fun CloseNotification(id: UInt32) { closed += id.toLong() }
    override fun GetCapabilities(): List<String> = listOf("actions", "body-markup", "inline-reply")
    override fun GetServerInformation(): Array<String> = arrayOf("Plasma", "KDE", "6.8.0", "1.2")
    override fun getObjectPath() = "/org/freedesktop/Notifications"
}

private class PatchedPlasma : StockPlasma(), KdeNotificationManager {
    val replies = CopyOnWriteArrayList<Pair<Long, String>>()
    override fun InvokeAction(id: UInt32, action_key: String) {}
    override fun InvokeReply(id: UInt32, text: String) { replies += id.toLong() to text }
}

/**
 * An SMS answered from the watch: what KNotifications sends for Spacebar's incoming message (with the patch that
 * gives it a `KNotificationReplyAction`), through the monitor and the notifier, and the wrist's text back through
 * Plasma's `InvokeReply`, which hands it to Spacebar.
 */
class SmsReplyTest {
    private val dir = Files.createTempDirectory("smsreply").toFile()
    private val sent = CopyOnWriteArrayList<TimelineNotification>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "sendNotification") { sent += args!![0] as TimelineNotification; Unit }
        else throw UnsupportedOperationException("LibPebble.$method")
    }

    private inner class Env(address: String, server: StockPlasma, private val scope: CoroutineScope) : AutoCloseable {
        private val events = MutableSharedFlow<NotificationEvent>()
        private val state = NotificationMonitorState(emit = { e -> runBlocking { events.emit(e) } })
        private val routes = NotifRouteTable()
        private val client = connect(address)
        private val plasma = connect(address).apply {
            exportObject("/org/freedesktop/Notifications", server)
            requestBusName("org.freedesktop.Notifications")
        }
        private val owner = DesktopNotifOwner(routes, openBus = { client })
        private val router = WatchActionRouter(
            routes, NotifOwnerRegistry().apply { register(owner) }, null, strictStub<TimelineNotificationRealDao>(), scope,
        )
        private var serial = 1L

        suspend fun start() {
            val config = ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false).copy(notificationPerApp = false))
            val notifier = WatchNotifier(AtomicReference(lp), routes, null, strictStub(), config, NotificationFilters(File(dir, "filters")),
                AppNamePlacements(File(dir, "app-name")), chatMutes = ChatMutes(File(dir, "mutes")))
            DbusNotificationListenerConnection(
                // The default call.dialer_apps: Spacebar is no dialer.
                events, scope, dialerApps = { config.current().dialerApps }, dialerNameCache = DialerNameCache(), watchNotifier = { notifier },
                desktopOwner = owner, openActionOn = { config.current().notificationOpenAction }, callShown = { flowOf(null) },
                voiceNotes = VoiceNotes(VoiceBackends(config, FileSecretStore(File(dir, "secrets")), VoiceModels(scope, dir)), config) { _, _ -> null },
            ).init(lp)
            events.subscriptionCount.first { it > 0 }
        }

        /** `Notify` as `NotifyByPopup::sendNotificationToServer` fills it for Spacebar's daemon. */
        suspend fun sms(id: Long, title: String, body: String, event: String = "incomingMessage", reply: String? = "Reply",
            app: String = "Spacebar"): TimelineNotification {
            val before = sent.size
            val hints = buildMap<String, Variant<*>> {
                put("x-kde-appname", Variant("spacebar")); put("x-kde-eventId", Variant(event))
                if (reply != null) { put("x-kde-reply-placeholder-text", Variant("Reply…")); put("x-kde-reply-submit-button-icon-name", Variant("")) }
            }
            val actions = listOf("default", "Open") + if (reply != null) listOf("inline-reply", reply) else emptyList()
            state.onNotifyCall(":1.900", serial, arrayOf(app, UInt32(0), "message-new", title, body, actions, hints, -1))
            state.onReturn(plasma.uniqueName, ":1.900", serial++) { arrayOf(UInt32(id)) }
            withTimeout(10_000) { while (sent.size == before) delay(10) }
            return sent.last()
        }

        suspend fun closed(id: Long, reason: Long) = owner.onEvent(NotificationEvent.Closed(plasma.uniqueName, UInt32(id), UInt32(reason)))

        /** The wrist's Reply: the text comes back NUL-terminated in a Title attribute. */
        suspend fun reply(n: TimelineNotification, text: String) = n.content.actions.indexOfFirst { it.type == TimelineActionType.Response }.let { id ->
            router.invoke(n.itemId, BaseAction(id.toUByte(), TimelineActionType.Response, emptyList()),
                listOf(TimelineItem.Attribute(TimelineAttribute.Title.id, (text + "\u0000").encodeToByteArray().toUByteArray())))
        }

        override fun close() { plasma.disconnect(); client.disconnect() }
    }

    private fun with(server: StockPlasma, body: suspend Env.() -> Unit) = withPrivateBus { address ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking { Env(address, server, scope).use { it.start(); it.body() } }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    private fun titles(n: TimelineNotification) = n.content.actions.map { a -> text(a.attributes, TimelineAttribute.Title) }
    private fun text(attributes: List<BaseAttribute>, which: TimelineAttribute) =
        attributes.filterIsInstance<BaseAttribute.TextAttribute>().singleOrNull { it.attribute == which }?.text

    @Test
    fun `a dictated reply reaches Spacebar whole, once`() {
        val plasma = PatchedPlasma()
        with(plasma) {
            val n = sms(7, "Message from Ann", "Tom &amp; I are late, a < b")
            assertEquals("Message from Ann", text(n.content.attributes, TimelineAttribute.Title))
            assertEquals("Tom & I are late, a < b", text(n.content.attributes, TimelineAttribute.Body))
            assertEquals(listOf("Open", "Reply", "Mute Ann 1h", "Dismiss"), titles(n))
            // A messaging icon: a Time 2 from 4.48 lays it out as a message.
            assertTrue(n.content.attributes.filterIsInstance<BaseAttribute.IconAttribute>().any { it.icon == TimelineIcon.GenericSms })

            val dictated = "Kein Problem, ich warte. Bring bitte Milch mit 🥛 & Brot"
            val answer = reply(n, dictated)
            assertEquals(true to "Sent", answer.success to answer.title)
            assertEquals(listOf(7L to dictated), plasma.replies.toList())

            // Plasma closes an answered notification: a second answer has nowhere to go.
            closed(7, reason = 3)
            assertEquals(false to "Already closed", reply(n, "again").let { it.success to it.title })
            // The same once it has expired, when KNotifications no longer listens.
            val late = sms(8, "Message from Ann", "Still there?")
            closed(8, reason = 1)
            assertEquals("Already closed", reply(late, "yes").title)
            assertEquals(1, plasma.replies.size)
        }
    }

    @Test
    fun `a sender that is a name, and a failed reply, take none`() = with(PatchedPlasma()) {
        val parcel = sms(9, "Message from DHL", "Your parcel", reply = null)
        assertEquals(listOf("Open", "Mute DHL 1h", "Dismiss"), titles(parcel))
        val failed = sms(10, "Message not sent", "Your reply to Ann could not be sent.", event = "messageNotSent", reply = null)
        assertEquals(listOf("Open", "Dismiss"), titles(failed))
        assertFalse(reply(failed, "x").success)
    }

    /** KNotifications sends the `Comment` of `spacebar.notifyrc` as the app name, in the user's language. */
    @Test
    fun `Spacebar is known by its hint where its name is translated`() = with(PatchedPlasma()) {
        val n = sms(7, "Message de Ann", "salut", app = "Barre d'espace")
        assertEquals(listOf("Open", "Reply", "Mute Ann 1h", "Dismiss"), titles(n))
        assertTrue(n.content.attributes.filterIsInstance<BaseAttribute.IconAttribute>().any { it.icon == TimelineIcon.GenericSms })
        assertEquals(listOf("Open", "Reply", "Dismiss"), titles(sms(8, "Nouveau message", "salut", app = "Barre d'espace")))
    }

    @Test
    fun `without InvokeReply there is no Reply`() = with(StockPlasma()) {
        assertEquals(listOf("Mute Ann 1h", "Dismiss"), titles(sms(7, "Message from Ann", "hi")))
    }
}
