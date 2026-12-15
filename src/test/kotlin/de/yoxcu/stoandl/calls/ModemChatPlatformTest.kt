package de.yoxcu.stoandl.calls

import de.yoxcu.stoandl.dbus.MM_BUS_NAME
import de.yoxcu.stoandl.dbus.MM_MESSAGING_IFACE
import de.yoxcu.stoandl.dbus.MM_MODEM_IFACE
import de.yoxcu.stoandl.dbus.MM_OBJECT_PATH
import de.yoxcu.stoandl.dbus.ModemMessaging
import de.yoxcu.stoandl.dbus.ModemSms
import de.yoxcu.stoandl.testutil.connect
import de.yoxcu.stoandl.testutil.withPrivateBus
import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.unwrapVariant
import io.rebble.libpebblecommon.chat.ChatAvailability
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.ObjectManager
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val MODEM = "/org/freedesktop/ModemManager1/Modem/0"

/** [ModemChatPlatform] against a mock ModemManager on a private bus: the SMS it creates, sends and deletes, and
 *  its availability as the modem comes and goes. */
class ModemChatPlatformTest {
    private class FakeModemManager : ObjectManager {
        @Volatile var objects: Map<DBusPath, Map<String, Map<String, Variant<*>>>> = emptyMap()
        val reads = AtomicInteger()
        override fun GetManagedObjects() = objects.also { reads.incrementAndGet() }
        override fun getObjectPath() = MM_OBJECT_PATH
    }

    /** polkit's refusal as ModemManager answers it: an error whose name ends in `.Unauthorized`, which dbus-java
     *  on the other end can't map back to this class by that name (as with ModemManager's own). */
    class Unauthorized(message: String) : DBusExecutionException(message)

    private class FakeMessaging(private val bus: DBusConnection, private val sendDelayMs: Long) : ModemMessaging {
        @Volatile var refuse = false
        val created = CopyOnWriteArrayList<Map<String, Any?>>()
        val sent = CopyOnWriteArrayList<String>()
        val deleted = CopyOnWriteArrayList<String>()
        private val next = AtomicInteger()

        override fun Create(properties: Map<String, Variant<*>>): DBusPath {
            if (refuse) throw Unauthorized("PolicyKit authorization failed: not authorized for 'org.freedesktop.ModemManager1.Messaging'")
            created += properties.mapValues { unwrapVariant(it.value) }
            val path = "/org/freedesktop/ModemManager1/SMS/${next.getAndIncrement()}"
            bus.exportObject(path, object : ModemSms {
                override fun Send() {
                    Thread.sleep(sendDelayMs)
                    sent += path
                }
                override fun getObjectPath() = path
            })
            return DBusPath(path)
        }

        override fun Delete(path: DBusPath) {
            deleted += path.path
            bus.unExportObject(path.path)
        }

        override fun getObjectPath() = MODEM
    }

    private fun modem(state: Int, messaging: Boolean = true): Map<DBusPath, Map<String, Map<String, Variant<*>>>> =
        mapOf(DBusPath(MODEM) to buildMap {
            put(MM_MODEM_IFACE, mapOf("State" to Variant(state)))
            if (messaging) put(MM_MESSAGING_IFACE, emptyMap())
        })

    /** A private bus with ModemManager on it (one modem, [state]), and a started [ModemChatPlatform] on a second
     *  connection. */
    private fun withModemManager(
        state: Int = 8,
        sendDelayMs: Long = 0,
        sendTimeout: Duration = 10.seconds,
        refusalHold: Duration = 10.seconds,
        body: suspend (mm: FakeModemManager, messaging: FakeMessaging, bus: DBusConnection, chat: ModemChatPlatform) -> Unit,
    ) = withPrivateBus { address ->
        val bus = connect(address)
        val client = connect(address)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val mm = FakeModemManager().apply { objects = modem(state) }
            val messaging = FakeMessaging(bus, sendDelayMs)
            bus.exportObject(MM_OBJECT_PATH, mm)
            bus.exportObject(MODEM, messaging)
            bus.requestBusName(MM_BUS_NAME)
            val chat = ModemChatPlatform(scope, openBus = { WatchedBus(client, CompletableDeferred()) },
                sendTimeout = sendTimeout, refusalHold = refusalHold)
            chat.start()
            runBlocking { body(mm, messaging, bus, chat) }
        } finally {
            scope.cancel()
            client.disconnect()
            bus.disconnect()
        }
    }

    private suspend fun ModemChatPlatform.awaitAvailability(wanted: ChatAvailability) {
        withTimeout(10_000) { availability.first { it == wanted } }
    }

    @Test
    fun `a message is created with its number and text, sent, and deleted from the modem`() =
        withModemManager { _, messaging, _, chat ->
            chat.awaitAvailability(ChatAvailability.Ready)
            // The separators a favourite keeps are not digits of the address.
            assertTrue(chat.send("+49 (170) 123-4567", "On the way!"))
            assertEquals(listOf(mapOf<String, Any?>("number" to "+491701234567", "text" to "On the way!")), messaging.created.toList())
            assertEquals(listOf("/org/freedesktop/ModemManager1/SMS/0"), messaging.sent.toList())
            assertEquals(listOf("/org/freedesktop/ModemManager1/SMS/0"), messaging.deleted.toList())
        }

    @Test
    fun `a Send the modem doesn't answer in time counts as failed and is deleted`() =
        withModemManager(sendDelayMs = 3_000, sendTimeout = 500.milliseconds) { _, messaging, _, chat ->
            chat.awaitAvailability(ChatAvailability.Ready)
            val started = System.nanoTime()
            assertFalse(chat.send("+491701234567", "Ready?"))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_500, "the send waited for the modem")
            assertEquals(listOf("/org/freedesktop/ModemManager1/SMS/0"), messaging.deleted.toList())
        }

    @Test
    fun `availability follows the modem's interfaces and state through ModemManager's signals`() =
        withModemManager(state = 8) { mm, _, bus, chat ->
            chat.awaitAvailability(ChatAvailability.Ready)

            // The modem is disabled: Unsupported, and nothing can be sent.
            mm.objects = modem(state = 3)
            bus.sendMessage(Properties.PropertiesChanged(MODEM, MM_MODEM_IFACE, mapOf("State" to Variant(3)), emptyList()))
            chat.awaitAvailability(ChatAvailability.Unsupported)
            assertFalse(chat.send("+491701234567", "Ready?"))

            // Enabled again.
            mm.objects = modem(state = 8)
            bus.sendMessage(Properties.PropertiesChanged(MODEM, MM_MODEM_IFACE, mapOf("State" to Variant(8)), emptyList()))
            chat.awaitAvailability(ChatAvailability.Ready)

            // Its Messaging interface goes, then comes back.
            mm.objects = modem(state = 8, messaging = false)
            bus.sendMessage(ObjectManager.InterfacesRemoved(MM_OBJECT_PATH, DBusPath(MODEM), listOf(MM_MESSAGING_IFACE)))
            chat.awaitAvailability(ChatAvailability.Unsupported)
            mm.objects = modem(state = 8)
            bus.sendMessage(ObjectManager.InterfacesAdded(MM_OBJECT_PATH, DBusPath(MODEM), mapOf(MM_MESSAGING_IFACE to emptyMap())))
            chat.awaitAvailability(ChatAvailability.Ready)

            // ModemManager stops (NameOwnerChanged).
            bus.releaseBusName(MM_BUS_NAME)
            chat.awaitAvailability(ChatAvailability.Unsupported)
        }

    @Test
    fun `a polkit refusal takes the app off the watch for a while, not for good`() =
        withModemManager(refusalHold = 1.seconds) { _, messaging, _, chat ->
            chat.awaitAvailability(ChatAvailability.Ready)
            messaging.refuse = true
            assertFalse(chat.send("+491701234567", "Ready?"))
            assertEquals(ChatAvailability.NeedsPermission, chat.availability.value)

            // polkit is fixed meanwhile: once the hold is over the next message goes out.
            messaging.refuse = false
            chat.awaitAvailability(ChatAvailability.Ready)
            assertTrue(chat.send("+491701234567", "Ready?"))
            assertEquals(1, messaging.sent.size)
        }

    @Test
    fun `only a modem's State re-reads the modems, not its other properties`() =
        withModemManager(state = 8) { mm, _, bus, chat ->
            chat.awaitAvailability(ChatAvailability.Ready)
            withTimeout(10_000) { while (mm.reads.get() == 0) delay(20) }
            val reads = mm.reads.get()

            mm.objects = modem(state = 3)
            bus.sendMessage(Properties.PropertiesChanged(MODEM, MM_MODEM_IFACE, mapOf("SignalQuality" to Variant(70)), emptyList()))
            delay(500)
            assertEquals(reads, mm.reads.get(), "a SignalQuality change re-read the modems")
            assertEquals(ChatAvailability.Ready, chat.availability.value)

            bus.sendMessage(Properties.PropertiesChanged(MODEM, MM_MODEM_IFACE, emptyMap(), listOf("State")))
            chat.awaitAvailability(ChatAvailability.Unsupported)
        }

    @Test
    fun `only an enabled modem with Messaging is ready`() {
        assertNull(ModemChatPlatform.readyModem(emptyMap()), "no modem")
        assertNull(ModemChatPlatform.readyModem(modem(state = 8, messaging = false)), "no Messaging")
        assertNull(ModemChatPlatform.readyModem(modem(state = 3)), "disabled")
        assertNull(ModemChatPlatform.readyModem(modem(state = 5)), "enabling")
        assertEquals(MODEM, ModemChatPlatform.readyModem(modem(state = 6)), "enabled")
        assertEquals(MODEM, ModemChatPlatform.readyModem(modem(state = 11)), "connected")
    }
}
