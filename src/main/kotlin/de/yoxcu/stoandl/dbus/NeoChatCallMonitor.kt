package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.calls.CallArbiter
import de.yoxcu.stoandl.calls.MissedCallLog
import de.yoxcu.stoandl.calls.NeoChatAnswer
import de.yoxcu.stoandl.calls.NeoChatCallInfo
import de.yoxcu.stoandl.calls.NeoChatCalls
import de.yoxcu.stoandl.calls.NeoChatEvent
import de.yoxcu.stoandl.calls.NeoChatRequest
import de.yoxcu.stoandl.util.DbusCallError
import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.callWithReply
import de.yoxcu.stoandl.util.openWatchedSessionBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal const val NEOCHAT_BUS_NAME = "org.kde.neochat"
internal const val NEOCHAT_CALL_PATH = "/org/kde/neochat/Call"
internal const val NEOCHAT_CALL_IFACE = "org.kde.neochat.Call"

/** NeoChat's one call (session bus); its state is in the properties (Id, State, Incoming, RemoteName, RemoteId,
 *  EndReason), and each PropertiesChanged carries all of them. */
@DBusInterfaceName(NEOCHAT_CALL_IFACE)
@Suppress("FunctionName")
interface NeoChatCall : DBusInterface {
    fun Accept(id: String)
    /** Ends the call in any state; declines it while it rings. */
    fun Hangup(id: String)
    /** [on] nullable for a boxed Boolean: dbus-java's callMethodAsync finds the method by its arguments' classes. */
    fun SetSpeakerphone(id: String, on: Boolean?)
}

/**
 * Calls in NeoChat (Matrix) on the watch's call screen, over the `org.kde.neochat.Call` interface NeoChat and its
 * push process both serve; [NeoChatCalls] has the logic. Follows signals only, no polling.
 *
 * org.kde.neochat is D-Bus activatable, so every call goes to its owner's unique name: stoandl never starts
 * NeoChat. A NeoChat without the interface shows its calls as notifications, as before.
 */
internal class NeoChatCallMonitor(
    private val scope: CoroutineScope,
    arbiter: CallArbiter,
    missedCallLog: MissedCallLog,
    /** `call.answer_on_speaker`, read as each watch-answered call starts. */
    answerOnSpeaker: () -> Boolean,
    holdAwake: (why: String) -> AutoCloseable,
    private val openBus: () -> WatchedBus = ::openWatchedSessionBus,
    private val grace: Duration = HAND_OVER_GRACE,
    private val callTimeout: Duration = 20.seconds,
    private val reconnectDelay: Duration = 5.seconds,
    headset: () -> Boolean? = ::headsetActive,
) {
    private val log = KotlinLogging.logger {}

    @Volatile private var conn: DBusConnection? = null
    private val noInterfaceLogged = AtomicBoolean()

    private val speaker = CallSpeaker(scope, answerOnSpeaker, headset, enableSpeaker = { neoChatSpeaker(::speakerphone) })

    private val calls: NeoChatCalls = NeoChatCalls(
        publish = arbiter::update,
        recordMissed = missedCallLog::record,
        read = ::read,
        request = ::request,
        startGrace = { n -> scope.launch { delay(grace); graceOver(n) } },
        holdAwake = { holdAwake("a NeoChat call is being handed over") },
        onAnsweredOnWatch = { speaker.answeredOnWatch(it.id) },
        onAnsweredHere = { speaker.forget(it.id) },
        onActive = { speaker.active(it.id) },
        onOver = { speaker.forget(it.id) },
    )

    private fun graceOver(n: Int) = calls.post(NeoChatEvent.GraceOver(n))

    fun start() {
        scope.launch(Dispatchers.IO) { calls.run() }
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    follow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "NeoChat calls: session-bus connection failed: ${e.message}" }
                }
                calls.post(NeoChatEvent.BusLost)
                conn?.let { runCatching { it.disconnect() } }
                conn = null
                if (isActive) delay(reconnectDelay)
            }
        }
    }

    private suspend fun follow() {
        val bus = openBus()
        val c = bus.conn
        conn = c
        // dbus-java runs these on its one signal thread, in bus order; posting keeps that order. No sender in the
        // rules (dbus-java matches a well-known one against the unique name), so the handlers check it.
        c.addGenericSigHandler(
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus")
                .withMember("NameOwnerChanged").withArg0123(0, NEOCHAT_BUS_NAME).build(),
            DBusSigHandler<DBusSignal> { sig ->
                val p = sig.parameters
                if (sig.source == "org.freedesktop.DBus" && p?.getOrNull(0) == NEOCHAT_BUS_NAME) {
                    calls.post(NeoChatEvent.Owner((p.getOrNull(2) as? String)?.takeIf { it.isNotEmpty() }))
                }
            },
        )
        c.addGenericSigHandler(
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus.Properties")
                .withMember("PropertiesChanged").withPath(NEOCHAT_CALL_PATH).build(),
            DBusSigHandler<DBusSignal> { sig ->
                val p = sig.parameters
                val changed = p?.getOrNull(1) as? Map<*, *>
                if (p?.getOrNull(0) == NEOCHAT_CALL_IFACE && changed?.containsKey("State") == true) {
                    calls.post(NeoChatEvent.Snapshot(sig.source, neoChatCallInfo(changed)))
                }
            },
        )
        // Subscribed before the first read, so a change between the two isn't missed. GetNameOwner starts nothing.
        val owner = try {
            c.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java).GetNameOwner(NEOCHAT_BUS_NAME)
        } catch (e: Exception) {
            null // not running
        }
        calls.post(NeoChatEvent.Owner(owner, read = true))
        bus.awaitDisconnect()
        log.warn { "NeoChat calls: session-bus connection lost, reconnecting…" }
    }

    /** Off the event queue: a NeoChat that is starting answers late, or not in time. Its signals follow then. */
    private fun read(owner: String) {
        val c = conn ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val props = c.getRemoteObject(owner, NEOCHAT_CALL_PATH, Properties::class.java)
                val all = callWithReply(c, props, "GetAll", callTimeout, NEOCHAT_CALL_IFACE)?.reply as? Map<*, *>
                    ?: return@launch
                calls.post(NeoChatEvent.Snapshot(owner, neoChatCallInfo(all), read = true))
            } catch (e: DbusCallError) {
                if (e.name.substringAfterLast('.') in NO_INTERFACE) {
                    if (noInterfaceLogged.compareAndSet(false, true)) {
                        log.info { "This NeoChat has no call interface; its calls arrive as notifications" }
                    }
                } else {
                    log.debug { "NeoChat calls: no state from $owner: ${e.name} ${e.message}" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.debug { "NeoChat calls: no state from $owner: ${e.message}" }
            }
        }
    }

    private fun request(ask: Int, owner: String, id: String, request: NeoChatRequest) {
        scope.launch(Dispatchers.IO) {
            val answer = when (request) {
                NeoChatRequest.ACCEPT -> call(owner, "Accept", id)
                NeoChatRequest.HANGUP -> call(owner, "Hangup", id)
            }
            calls.post(NeoChatEvent.Answered(ask, answer))
        }
    }

    private suspend fun speakerphone(): Boolean {
        val target = calls.target ?: return false
        return call(target.owner, "SetSpeakerphone", target.id, true) == NeoChatAnswer.OK
    }

    private suspend fun call(owner: String, method: String, vararg args: Any): NeoChatAnswer {
        val c = conn ?: return NeoChatAnswer.ASK_NEXT_OWNER
        return try {
            val call = c.getRemoteObject(owner, NEOCHAT_CALL_PATH, NeoChatCall::class.java)
            if (callWithReply(c, call, method, callTimeout, *args) != null) NeoChatAnswer.OK
            else NeoChatAnswer.ASK_NEXT_OWNER
        } catch (e: DbusCallError) {
            neoChatAnswer(e.name).also {
                if (it == NeoChatAnswer.REFUSED) log.warn { "NeoChat $method failed: ${e.name} ${e.message}" }
                else log.info { "NeoChat $method: ${e.name}" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "NeoChat $method failed: ${e.message}" }
            if (c.isConnected) NeoChatAnswer.REFUSED else NeoChatAnswer.ASK_NEXT_OWNER
        }
    }

    private companion object {
        /** From the push process giving the call up to NeoChat reporting it: a cold start, with a margin. */
        val HAND_OVER_GRACE = 20.seconds

        val NO_INTERFACE = setOf("UnknownObject", "UnknownInterface", "UnknownMethod")
    }
}

internal fun neoChatCallInfo(props: Map<*, *>) = NeoChatCallInfo(
    id = dictString(props, "Id").orEmpty(),
    state = dictString(props, "State").orEmpty(),
    incoming = dictBool(props, "Incoming"),
    name = dictString(props, "RemoteName").orEmpty(),
    remoteId = dictString(props, "RemoteId").orEmpty(),
    endReason = dictString(props, "EndReason").orEmpty(),
)

/** What an error with this [name] means for a request to a call. The bus's own for a process that is gone come as
 *  dbus-java's classes or D-Bus names, by where they arise. */
internal fun neoChatAnswer(name: String): NeoChatAnswer = when (name.substringAfterLast('.')) {
    "NoSuchCall" -> NeoChatAnswer.NO_SUCH_CALL
    "HandingOver", "NoReply", "Timeout", "TimedOut", "ServiceUnknown", "NameHasNoOwner", "Disconnected" -> NeoChatAnswer.ASK_NEXT_OWNER
    else -> NeoChatAnswer.REFUSED
}

/** The loudspeaker through NeoChat, which routes its call audio itself. It has no route to switch until shortly
 *  after the call connects, so a refusal is asked once more. */
internal suspend fun neoChatSpeaker(switch: suspend () -> Boolean, retry: Duration = 1.seconds): SpeakerSwitch {
    if (switch()) return SpeakerSwitch("NeoChat", true)
    delay(retry)
    return SpeakerSwitch("NeoChat", switch())
}
