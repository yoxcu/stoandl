package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.calls.CallArbiter
import de.yoxcu.stoandl.calls.CallSource
import de.yoxcu.stoandl.calls.MissedCallLog
import de.yoxcu.stoandl.calls.NeoChatAnswer
import de.yoxcu.stoandl.testutil.connect
import de.yoxcu.stoandl.testutil.withPrivateBus
import de.yoxcu.stoandl.util.DbusCallError
import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.callWithReply
import io.rebble.libpebblecommon.calls.Call
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** [NeoChatCallMonitor] against a fake NeoChat on a private bus. */
class NeoChatCallMonitorTest {
    /** As NeoChat's: an error dbus-java has no class for. */
    class WrongState(message: String) : DBusExecutionException(message)

    private class FakeNeoChat(private val bus: DBusConnection) : NeoChatCall, Properties {
        @Volatile var state = ""
        @Volatile var refuse = false
        val asked = CopyOnWriteArrayList<String>()
        val reads = AtomicInteger()

        private fun props(): Map<String, Variant<*>> = mapOf(
            "Id" to Variant(if (state.isEmpty()) "" else "\$ring"), "State" to Variant(state), "Incoming" to Variant(state.isNotEmpty()),
            "RemoteName" to Variant("Alice"), "RemoteId" to Variant("@alice:example.org"),
            "EndReason" to Variant(if (state == "disconnected") "missed" else ""),
        )

        fun signal(state: String, from: DBusConnection = bus) {
            if (from === bus) this.state = state
            val props = props() + ("State" to Variant(state)) + ("Id" to Variant("\$ring"))
            from.sendMessage(Properties.PropertiesChanged(NEOCHAT_CALL_PATH, NEOCHAT_CALL_IFACE, props, emptyList()))
        }

        private fun ask(what: String) {
            asked += what
            if (refuse) throw WrongState("not now")
        }

        override fun Accept(id: String) = ask("Accept $id")
        override fun Hangup(id: String) = ask("Hangup $id")
        override fun SetSpeakerphone(id: String, on: Boolean?) = ask("SetSpeakerphone $id $on")
        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(iface: String, name: String): A = props()[name]?.value as A
        override fun <A : Any?> Set(iface: String, name: String, value: A) = Unit
        override fun GetAll(iface: String): Map<String, Variant<*>> = props().also { reads.incrementAndGet() }
        override fun getObjectPath() = NEOCHAT_CALL_PATH
        override fun isRemote() = false
    }

    private inner class Env(val address: String, scope: CoroutineScope, client: DBusConnection) {
        val currentCall = MutableStateFlow<Call?>(null)
        val arbiter = CallArbiter(currentCall)
        val missed = MissedCallLog()

        init {
            NeoChatCallMonitor(scope, arbiter, missed, answerOnSpeaker = { false }, holdAwake = { AutoCloseable {} },
                openBus = { WatchedBus(client, CompletableDeferred()) }).start()
        }

        suspend inline fun <reified T : Call> await(): T = withTimeout(10_000) { currentCall.first { it is T } as T }
        suspend fun awaitOver() { withTimeout(10_000) { arbiter.shown.first { it == null } } }
    }

    private fun withMonitor(activates: File? = null, body: suspend Env.() -> Unit) =
        withPrivateBus(activates?.let { NEOCHAT_BUS_NAME to it }) { address ->
            val client = connect(address)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                runBlocking { Env(address, scope, client).body() }
            } finally {
                scope.cancel()
                client.disconnect()
            }
        }

    /** A process on the bus that serves the interface and owns NeoChat's name. */
    private fun Env.neoChat(state: String = "", ownsName: Boolean = true): Pair<DBusConnection, FakeNeoChat> {
        val bus = connect(address)
        val fake = FakeNeoChat(bus).apply { this.state = state }
        bus.exportObject(NEOCHAT_CALL_PATH, fake)
        if (ownsName) bus.requestBusName(NEOCHAT_BUS_NAME)
        return bus to fake
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(20) }

    @Test
    fun `a call is read on start, answered and hung up from the wrist, and missed ones are logged`() = withMonitor {
        val (bus, fake) = neoChat("incoming")
        val ring = await<Call.RingingCall>()
        assertEquals("Alice" to "@alice:example.org", ring.contactName to ring.contactNumber)
        assertEquals(CallSource.NEOCHAT, arbiter.shown.value?.source)

        ring.answerCall()
        await<Call.ActiveCall>()
        until { fake.asked.isNotEmpty() }
        fake.signal("active")
        await<Call.ActiveCall>().endCall()
        until { fake.asked.size == 2 }
        assertEquals(listOf("Accept \$ring", "Hangup \$ring"), fake.asked.toList())
        fake.signal("disconnected")
        awaitOver()
        assertEquals(emptyList(), missed.getMissedCalls(Clock.System.now() - 60.seconds))

        fake.signal("incoming")
        await<Call.RingingCall>()
        fake.signal("disconnected")
        awaitOver()
        withTimeout(10_000) { while (missed.getMissedCalls(Clock.System.now() - 60.seconds).isEmpty()) delay(20) }
        assertEquals("Alice", missed.getMissedCalls(Clock.System.now() - 60.seconds).single().callerNumber)
        assertEquals(1, fake.reads.get(), "read once per owner, then only signals")
        bus.disconnect()
    }

    @Test
    fun `a signal from anyone but the owner of the name is ignored`() = withMonitor {
        val (bus, fake) = neoChat()
        until { fake.reads.get() == 1 }
        val forger = connect(address)
        fake.signal("incoming", from = forger)
        delay(500)
        assertNull(currentCall.value)
        fake.signal("incoming")
        await<Call.RingingCall>()
        forger.disconnect()
        bus.disconnect()
    }

    @Test
    fun `a ringing call passes to the next owner of the name`() = withMonitor {
        val (helperBus, _) = neoChat("incoming")
        val ring = await<Call.RingingCall>()
        val (mainBus, main) = neoChat("incoming", ownsName = false)
        helperBus.releaseBusName(NEOCHAT_BUS_NAME)
        helperBus.disconnect()
        // Answered while nobody has the call.
        ring.answerCall()
        await<Call.ActiveCall>()
        mainBus.requestBusName(NEOCHAT_BUS_NAME)
        until { main.asked.isNotEmpty() }
        assertEquals(listOf("Accept \$ring"), main.asked.toList())
        assertEquals(ring.cookie, currentCall.value?.cookie)
        mainBus.disconnect()
    }

    @Test
    fun `an answer NeoChat refuses ends the call on the watch`() = withMonitor {
        val (bus, fake) = neoChat("incoming")
        fake.refuse = true
        await<Call.RingingCall>().answerCall()
        awaitOver()
        assertNull(currentCall.value)
        bus.disconnect()
    }

    @Test
    fun `a call answered on the watch moves to NeoChat's loudspeaker`() = withPrivateBus { address ->
        val client = connect(address)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking {
                val bus = connect(address)
                val fake = FakeNeoChat(bus)
                bus.exportObject(NEOCHAT_CALL_PATH, fake)
                bus.requestBusName(NEOCHAT_BUS_NAME)
                val currentCall = MutableStateFlow<Call?>(null)
                NeoChatCallMonitor(scope, CallArbiter(currentCall), MissedCallLog(), answerOnSpeaker = { true },
                    holdAwake = { AutoCloseable {} }, openBus = { WatchedBus(client, CompletableDeferred()) },
                    headset = { false }).start()
                until { fake.reads.get() == 1 }
                fake.signal("incoming")
                (withTimeout(10_000) { currentCall.first { it is Call.RingingCall } } as Call.RingingCall).answerCall()
                until { fake.asked.isNotEmpty() }
                fake.signal("active")
                until { fake.asked.size == 2 }
                assertEquals("SetSpeakerphone \$ring true", fake.asked.last())
                bus.disconnect()
            }
        } finally {
            scope.cancel()
            client.disconnect()
        }
    }

    @Test
    fun `a NeoChat without the interface shows nothing here`() = withMonitor {
        val bus = connect(address)
        bus.requestBusName(NEOCHAT_BUS_NAME)
        delay(500)
        assertNull(currentCall.value)
        bus.disconnect()
        // The next one has it.
        val (newBus, _) = neoChat("incoming")
        await<Call.RingingCall>()
        newBus.disconnect()
    }

    @Test
    fun `NeoChat is never started`() {
        val marker = File(kotlin.io.path.createTempDirectory("stoandl-activation").toFile(), "activated")
        try {
            withMonitor(activates = marker) {
                delay(700)
                // Nor to answer a call whose NeoChat is gone.
                val (bus, _) = neoChat("incoming")
                val ring = await<Call.RingingCall>()
                bus.disconnect()
                ring.answerCall()
                await<Call.ActiveCall>()
                delay(700)
            }
            assertFalse(marker.exists(), "NeoChat was D-Bus-activated")
        } finally {
            marker.parentFile.deleteRecursively()
        }
    }

    @Test
    fun `a request to a process that is gone may go to the next one`() = withPrivateBus { address ->
        val gone = connect(address)
        val name = gone.uniqueName
        gone.disconnect()
        val conn = connect(address)
        try {
            val error = assertFailsWith<DbusCallError> {
                runBlocking {
                    callWithReply(conn, conn.getRemoteObject(name, NEOCHAT_CALL_PATH, NeoChatCall::class.java), "Accept", 5.seconds, "\$ring")
                }
            }
            assertEquals(NeoChatAnswer.ASK_NEXT_OWNER, neoChatAnswer(error.name), error.name)
        } finally {
            conn.disconnect()
        }
    }

    @Test
    fun `an error's name says whether another owner may take the request`() {
        assertEquals(NeoChatAnswer.NO_SUCH_CALL, neoChatAnswer("org.kde.neochat.Call.Error.NoSuchCall"))
        assertEquals(NeoChatAnswer.REFUSED, neoChatAnswer("org.kde.neochat.Call.Error.WrongState"))
        assertEquals(NeoChatAnswer.REFUSED, neoChatAnswer("org.freedesktop.DBus.Error.AccessDenied"))
        for (name in listOf("org.kde.neochat.Call.Error.HandingOver", "org.freedesktop.DBus.Error.NoReply",
            "org.freedesktop.DBus.Error.ServiceUnknown", "org.freedesktop.dbus.errors.ServiceUnknown")) {
            assertEquals(NeoChatAnswer.ASK_NEXT_OWNER, neoChatAnswer(name), name)
        }
    }
}
