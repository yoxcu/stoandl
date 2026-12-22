@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlin.ExperimentalUnsignedTypes::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.ext.notifRequestOf
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.ChatKey
import de.yoxcu.stoandl.notification.ChatMutes
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.NotificationAppRealDao
import io.rebble.libpebblecommon.database.dao.TimelineNotificationRealDao
import io.rebble.libpebblecommon.database.entity.BaseAction
import io.rebble.libpebblecommon.database.entity.BaseAttribute
import io.rebble.libpebblecommon.database.entity.NotificationAppItem
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineActionType
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import io.rebble.libpebblecommon.packets.blobdb.TimelineItem
import io.rebble.libpebblecommon.services.blobdb.TimelineActionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/** The wrist's "Mute <chat> 1h", from the notification that offers it to the next one of that chat. */
class ChatMuteActionTest {
    private val dir = Files.createTempDirectory("chatmute").toFile()
    private val sent = mutableListOf<TimelineNotification>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "sendNotification") { sent += args!![0] as TimelineNotification; Unit }
        else throw UnsupportedOperationException("LibPebble.$method")
    }
    private val tracked = HashMap<String, NotificationAppItem>()
    private val apps = strictStub<NotificationAppRealDao> { method, args ->
        when (method) {
            "getEntry" -> tracked[args!![0]]
            "insertOrReplace" -> (args!![0] as NotificationAppItem).let { tracked[it.packageName] = it }
            else -> throw UnsupportedOperationException(method)
        }
    }
    private val routes = NotifRouteTable()
    private val mutes = ChatMutes(File(dir, "mutes.json"))
    private val filters = NotificationFilters(File(dir, "filters"))
    private val base = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
    private val config = ConfigStore(base)
    private fun notifier(config: ConfigStore = this.config) = WatchNotifier(
        AtomicReference(lp), routes, apps, strictStub(), config, filters, AppNamePlacements(File(dir, "app-name")), chatMutes = mutes,
    )
    private val router = WatchActionRouter(
        routes, NotifOwnerRegistry(), apps, strictStub<TimelineNotificationRealDao>(), CoroutineScope(Dispatchers.Unconfined), chatMutes = mutes,
    )

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun message(app: String = "NeoChat", chat: String? = "Book club", body: String = "hi", finish: (suspend (String) -> String?)? = null) =
        NotifRequest(app, "Ann", body, actions = listOf(NotifAction("a", "A")), reply = ReplySpec(), chat = chat, finishBody = finish)

    private fun push(req: NotifRequest, by: WatchNotifier = notifier()): Uuid? = runBlocking { by.push(req, "desktop", null) }

    private fun titles(n: TimelineNotification = sent.last()) = n.content.actions.map { a ->
        a.attributes.filterIsInstance<BaseAttribute.TextAttribute>().single { it.attribute == TimelineAttribute.Title }.text
    }

    private fun press(item: Uuid, label: String): TimelineActionResult = runBlocking {
        router.invoke(item, BaseAction(titles().indexOf(label).toUByte(), TimelineActionType.Generic, emptyList()), emptyList())
    }

    @Test
    fun `it sits before the app's and mutes that chat of that app for an hour`() {
        val item = push(message())!!
        assertEquals(listOf("A", "Reply", "Mute Book club 1h", "Mute NeoChat 1h", "Dismiss"), titles())
        val answer = press(item, "Mute Book club 1h")
        assertEquals(Triple(true, TimelineIcon.ResultMute, "Muted for 1h"), Triple(answer.success, answer.icon, answer.title))
        val until = assertNotNull(mutes.mutedUntil(ChatKey("NeoChat", "Book club")))
        assertTrue(until - Clock.System.now() in 59.minutes..60.minutes)

        assertNull(push(message(finish = { error("a muted chat's voice message is not transcribed") })))
        assertNotNull(push(message(chat = "Book club 2")))
        assertNotNull(push(message(app = "Matrix")))
        assertNotNull(push(message(chat = null)), "the app itself isn't muted")

        // An allow filter wins, as over the app's mute.
        filters.add("urgent", "allow")
        assertNotNull(push(message(body = "urgent: call me")))
    }

    @Test
    fun `the app's own action still mutes the app`() {
        val item = push(message())!!
        assertTrue(press(item, "Mute NeoChat 1h").success)
        assertEquals(emptyList(), mutes.list())
        assertNull(push(message(chat = "Another")))
    }

    @Test
    fun `with per-app settings off only the chat's is offered, and holds`() {
        val by = notifier(ConfigStore(base.copy(notificationPerApp = false)))
        val item = push(message(), by)!!
        assertEquals(listOf("A", "Reply", "Mute Book club 1h", "Dismiss"), titles())
        press(item, "Mute Book club 1h")
        assertNull(push(message(), by))
        assertEquals(emptyMap(), tracked)
    }

    @Test
    fun `what isn't a chat, or a chat called like its app, offers the app's only`() {
        push(message(chat = null))
        assertEquals(listOf("A", "Reply", "Mute NeoChat 1h", "Dismiss"), titles())
        push(message(chat = "neochat "))
        assertEquals(listOf("A", "Reply", "Mute NeoChat 1h", "Dismiss"), titles())
    }

    @Test
    fun `an extension's room and direct chat are its own chats`() {
        fun params(title: String, sender: String?) = buildJsonObject {
            put("title", title); put("iconCode", "NotificationElement"); sender?.let { put("sender", it) }; put("appName", "Matrix")
        }
        press(push(notifRequestOf(params("Ann", "Book club"), "matrix"))!!, "Mute Book club 1h")
        assertNull(push(notifRequestOf(params("Ben", "Book club"), "matrix")))
        assertNotNull(push(notifRequestOf(params("Ann", null), "matrix")))
        assertEquals(listOf("Mute Ann 1h", "Mute Matrix 1h", "Dismiss"), titles())
    }

    @Test
    fun `the route carries it across a restart, and an older route has none`() {
        val item = push(message())!!
        val json = Json { ignoreUnknownKeys = true }
        val saved = json.encodeToString(NotifRoute.serializer(), routes.get(item)!!)
        routes.put(item, json.decodeFromString(NotifRoute.serializer(), saved))
        assertTrue(press(item, "Mute Book club 1h").success)
        assertNotNull(mutes.mutedUntil(ChatKey("NeoChat", "Book club")))

        val old = json.decodeFromString(NotifRoute.serializer(), """{"ownerId":"desktop","mutePkg":"NeoChat","muteActionId":2,"replyActionId":1,"namedActions":{"0":"a"}}""")
        assertNull(old.muteChatActionId)
        routes.put(item, old)
        val app = runBlocking { router.invoke(item, BaseAction(2u, TimelineActionType.Generic, emptyList()), emptyList()) }
        assertTrue(app.success)
        assertNotNull(tracked.getValue("NeoChat").muteExpiration)
    }

    /** The firmware counts actions in a byte and takes at most 2044 bytes in one message (`PBL_PP_MAX_INBOUND_PAYLOAD_PRIVATE`),
     *  23 of them the BlobDB insert around the item. */
    @Test
    fun `the fullest notification still fits into one message to the watch`() {
        val long = "x".repeat(600)
        val by = notifier(ConfigStore(base.copy(notificationCannedReplies = List(30) { "y".repeat(20) })))
        val names = "c".repeat(100)
        push(NotifRequest(names, long, long, subtitle = long, actions = List(4) { NotifAction("$it", long) },
            reply = ReplySpec(label = long), sender = long, chat = long), by)
        assertEquals(8, titles().size)
        assertTrue(titles()[5].endsWith("x 1h") && titles()[6].endsWith("c 1h"), titles().toString())
        val size = itemBytes(sent.last())
        assertTrue(size + 23 <= 2044, "$size bytes")
    }

    /** The item as it goes over the wire. */
    private fun itemBytes(n: TimelineNotification): Int = TimelineItem(
        attributes = n.content.attributes.map { it.asAttribute() }, actions = n.content.actions.map { it.asAction() },
    ).toBytes().size
}
