@file:OptIn(kotlin.ExperimentalUnsignedTypes::class)

package de.yoxcu.stoandl.calls

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.calls.Call
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlin.random.Random
import kotlin.random.nextUInt

/** `org.kde.neochat.Call`'s properties: NeoChat always sends all of them, so each is the whole state. */
internal data class NeoChatCallInfo(
    val id: String = "",
    val state: String = "",
    val incoming: Boolean = false,
    val name: String = "",
    val remoteId: String = "",
    val endReason: String = "",
)

/** What the wrist asks of the call. */
internal enum class NeoChatRequest { ACCEPT, HANGUP }

/** How NeoChat answered a request. */
internal enum class NeoChatAnswer {
    OK,
    NO_SUCH_CALL,
    /** This process can't: it is passing the call on, starting, or gone. The next owner of the name may. */
    ASK_NEXT_OWNER,
    REFUSED,
}

internal sealed interface NeoChatEvent {
    /** The unique name that owns org.kde.neochat; null for none. [read]: asked for on connecting, not signalled. */
    data class Owner(val name: String?, val read: Boolean = false) : NeoChatEvent
    /** The call as [sender] reports it. [read]: a GetAll answer, not a signal. */
    data class Snapshot(val sender: String, val info: NeoChatCallInfo, val read: Boolean = false) : NeoChatEvent
    /** The [grace]th hand-over took too long. */
    data class GraceOver(val grace: Int) : NeoChatEvent
    /** A button on the watch, for the call it was shown for. */
    data class Wrist(val cookie: UInt, val request: NeoChatRequest) : NeoChatEvent
    /** The outcome of the [ask]th request. */
    data class Answered(val ask: Int, val answer: NeoChatAnswer) : NeoChatEvent
    data object BusLost : NeoChatEvent
}

/**
 * NeoChat's call as a call on the watch, without a bus ([de.yoxcu.stoandl.dbus.NeoChatCallMonitor] has that):
 * turns [NeoChatEvent]s, handled one at a time in bus order as in [de.yoxcu.stoandl.dbus.ModemCallState], into
 * [Call]s, and the wrist's buttons into requests.
 *
 * NeoChat has at most one call, but two processes that own its bus name in turn: while it isn't running, its push
 * process rings and hands the call over, with the same id, to a NeoChat that takes seconds to start. So a call
 * whose owner goes away while it rings or connects stays on the watch until the next owner reports it, or
 * [startGrace]'s time is up; a wrist button pressed meanwhile is kept for that owner.
 *
 * A published [Call] is a new object, and each RingingCall rings again, so one goes out only when the kind of
 * call changes. Once answered (on either side) a call never goes back to ringing: the watch left its ringing
 * screen, and the next owner's first report still says incoming.
 */
internal class NeoChatCalls(
    private val publish: (CallKey, Call?) -> Unit,
    private val recordMissed: (number: String, name: String?) -> Unit,
    /** Read the call from [owner], then post the Snapshot. */
    private val read: (owner: String) -> Unit,
    /** Ask [owner], then post the Answered with [ask]. */
    private val request: (ask: Int, owner: String, id: String, request: NeoChatRequest) -> Unit,
    /** Post the GraceOver with [grace] once a hand-over took too long. */
    private val startGrace: (grace: Int) -> Unit,
    /** Keep this device awake during a hand-over: neither process of NeoChat does. */
    private val holdAwake: () -> AutoCloseable = { AutoCloseable {} },
    private val onAnsweredOnWatch: (CallKey) -> Unit = {},
    /** After all it was this device that answered, at the same moment. */
    private val onAnsweredHere: (CallKey) -> Unit = {},
    private val onActive: (CallKey) -> Unit = {},
    private val onOver: (CallKey) -> Unit = {},
) {
    private val log = KotlinLogging.logger {}
    private val queue = Channel<NeoChatEvent>(Channel.UNLIMITED)

    /** The call and who has it, for a request from outside (the loudspeaker). */
    data class Target(val owner: String, val id: String)

    @Volatile var target: Target? = null
        private set

    private class Tracked(var id: String, val cookie: UInt) {
        /** Stays when NeoChat replaces the ring by a second one of the same caller. */
        val key = CallKey(CallSource.NEOCHAT, cookie.toString())
        var name = ""
        var remoteId = ""
        var state = ""
        var incoming = false
        var answered = false
        /** Who reported it last. */
        var owner = ""
        var published: Kind? = null
        /** The wrist's request NeoChat hasn't taken yet, and the owner that couldn't take it. */
        var wanted: NeoChatRequest? = null
        var askedOwner: String? = null
        /** The [ask] on its way, null for none. */
        var asking: Int? = null
    }

    private enum class Kind { RINGING, ACTIVE, DIALING }

    // Only touched by handle(), which run()'s single consumer calls.
    private var owner: String? = null
    private var ownerSignalled = false
    private var callSignalled = false
    private var call: Tracked? = null
    /** A call that can't be answered any more, which NeoChat may still report as ringing. */
    private var deadId: String? = null
    /** A call declined on the wrist during a hand-over that took too long: its next owner is still to be told. */
    private var declinedId: String? = null
    private var hold: AutoCloseable? = null
    private var grace = 0
    private var ask = 0

    /** Queue [event]; never blocks, so it's safe from a D-Bus signal handler. */
    fun post(event: NeoChatEvent) {
        queue.trySend(event)
    }

    suspend fun run() {
        for (event in queue) {
            try {
                handle(event)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn(e) { "NeoChat call: failed to handle $event" }
            }
        }
    }

    internal fun handle(event: NeoChatEvent) {
        when (event) {
            is NeoChatEvent.Owner -> onOwner(event)
            is NeoChatEvent.Snapshot -> onSnapshot(event)
            is NeoChatEvent.GraceOver -> if (hold != null && event.grace == grace) {
                log.info { "NeoChat call: no one took the call over, ending it on the watch" }
                call?.let { if (it.wanted == NeoChatRequest.HANGUP) declinedId = it.id }
                end()
            }
            is NeoChatEvent.Wrist -> onWrist(event)
            is NeoChatEvent.Answered -> onAnswered(event)
            NeoChatEvent.BusLost -> {
                end()
                owner = null
                ownerSignalled = false
            }
        }
        target = call?.let { Target(it.owner, it.id) }
    }

    private fun onOwner(event: NeoChatEvent.Owner) {
        // The answer to a read can be older than a signal that overtook it.
        if (event.read && ownerSignalled) return
        if (!event.read) ownerSignalled = true
        if (event.name == owner) return
        owner = event.name
        callSignalled = false
        call?.let { c ->
            if (c.state == INCOMING || c.state == CONNECTING) startGrace(c)
            else {
                log.info { "NeoChat went away during the call" }
                end()
            }
        }
        event.name?.let(read)
    }

    private fun startGrace(c: Tracked) {
        if (hold != null) return
        log.info { "NeoChat call ${c.id}: its process went away while it was ${c.state}, waiting for the next one" }
        hold = holdAwake()
        startGrace(++grace)
    }

    private fun onSnapshot(event: NeoChatEvent.Snapshot) {
        // Any process can send the signal.
        if (event.sender != owner) return
        if (event.read && callSignalled) return
        if (!event.read) callSignalled = true
        val info = event.info
        val c = call
        when {
            info.state == "" || info.id == "" -> if (hold == null) end() // the next owner starts without the call
            info.state == DISCONNECTED -> {
                if (c == null) return
                log.info { "NeoChat call ${c.id}: over (${info.endReason.ifEmpty { "no reason" }})" }
                val missed = c.id == info.id && c.incoming && !c.answered && info.endReason == "missed"
                val name = info.name.ifEmpty { c.name }
                val number = name.ifEmpty { c.remoteId }.ifEmpty { "NeoChat" }
                end()
                // The pin's text is made of the number, where a Matrix ID says less than the name.
                if (missed) recordMissed(number, name.ifEmpty { null })
            }
            info.state !in LIVE -> log.info { "NeoChat call: unknown state '${info.state}', keeping the last one" }
            info.state == INCOMING && info.id == declinedId -> {
                log.info { "NeoChat call ${info.id}: declined on the watch before NeoChat was up" }
                declinedId = null
                deadId = info.id
                request(++ask, event.sender, info.id, NeoChatRequest.HANGUP)
            }
            info.state == INCOMING && info.id == deadId -> {}
            else -> update(event.sender, info)
        }
    }

    private fun update(sender: String, info: NeoChatCallInfo) {
        call?.let { c ->
            // An older client rings twice, in two formats of the same ring.
            val sameRing = c.state == INCOMING && info.state == INCOMING &&
                info.remoteId.isNotEmpty() && info.remoteId == c.remoteId
            if (info.id != c.id && !sameRing) end()
        }
        val c = call ?: Tracked(info.id, Random.nextUInt()).also { call = it }
        endGrace()
        c.id = info.id
        c.owner = sender
        c.state = info.state
        // A NeoChat that is still starting may not know the caller yet.
        if (info.name.isNotEmpty()) c.name = info.name
        if (info.remoteId.isNotEmpty()) c.remoteId = info.remoteId
        if (info.incoming || info.state == INCOMING) c.incoming = true
        if (info.state == CONNECTING || info.state == ACTIVE) c.answered = true
        publish(c)
        if (info.state == ACTIVE) onActive(c.key)
        deliver(c)
    }

    private fun publish(c: Tracked) {
        val kind = when (c.state) {
            DIALING, ALERTING -> Kind.DIALING
            else -> if (c.answered) Kind.ACTIVE else Kind.RINGING
        }
        if (kind == c.published) return
        c.published = kind
        val name = c.name.ifEmpty { null }
        val hangup: (Any) -> Unit = { post(NeoChatEvent.Wrist(c.cookie, NeoChatRequest.HANGUP)) }
        val call = when (kind) {
            Kind.RINGING -> Call.RingingCall(name, c.remoteId, c.cookie, onCallEnd = hangup,
                onCallAnswer = { post(NeoChatEvent.Wrist(c.cookie, NeoChatRequest.ACCEPT)) })
            Kind.ACTIVE -> Call.ActiveCall(name, c.remoteId, c.cookie, onCallEnd = hangup)
            Kind.DIALING -> Call.DialingCall(name, c.remoteId, c.cookie, onCallEnd = hangup)
        }
        log.info { "NeoChat call ${c.id}: ${c.state} name=${c.name.ifEmpty { "?" }}" }
        publish(c.key, call)
    }

    private fun onWrist(event: NeoChatEvent.Wrist) {
        val c = call?.takeIf { it.cookie == event.cookie } ?: return
        log.info { "[call] watch ${if (event.request == NeoChatRequest.ACCEPT) "answered" else "hung up"} → NeoChat ${c.id}" }
        c.wanted = event.request
        c.askedOwner = null
        c.asking = null // a hang-up doesn't wait for the answer to an Accept
        if (event.request == NeoChatRequest.ACCEPT) {
            c.answered = true
            onAnsweredOnWatch(c.key)
            publish(c)
        }
        deliver(c)
    }

    /** Send the wrist's request to the current owner, once it has reported the call; one owner is asked once. */
    private fun deliver(c: Tracked) {
        val wanted = c.wanted ?: return
        if (c.asking != null || c.owner != owner || c.owner == c.askedOwner) return
        if (wanted == NeoChatRequest.ACCEPT && c.state != INCOMING) {
            c.wanted = null // answered already
            onAnsweredHere(c.key)
            return
        }
        c.askedOwner = c.owner
        c.asking = ++ask
        request(ask, c.owner, c.id, wanted)
    }

    private fun onAnswered(event: NeoChatEvent.Answered) {
        val c = call?.takeIf { it.asking == event.ask } ?: return
        c.asking = null
        when (event.answer) {
            NeoChatAnswer.OK -> c.wanted = null
            NeoChatAnswer.ASK_NEXT_OWNER -> deliver(c)
            NeoChatAnswer.NO_SUCH_CALL -> {
                log.info { "NeoChat call ${c.id}: already gone" }
                deadId = c.id
                end()
            }
            NeoChatAnswer.REFUSED -> {
                val accept = c.wanted == NeoChatRequest.ACCEPT
                c.wanted = null
                // Answered on this device at the same moment: nothing went wrong.
                if (accept && c.state != INCOMING) onAnsweredHere(c.key)
                else if (accept) {
                    // The watch is on its call screen, and can't go back to ringing.
                    log.warn { "NeoChat call ${c.id}: couldn't be answered, ending it on the watch" }
                    deadId = c.id
                    end()
                }
            }
        }
    }

    private fun end() {
        endGrace()
        val c = call ?: return
        call = null
        onOver(c.key)
        publish(c.key, null)
    }

    private fun endGrace() {
        hold?.close()
        hold = null
    }

    private companion object {
        const val INCOMING = "incoming"
        const val CONNECTING = "connecting"
        const val DIALING = "dialing"
        const val ALERTING = "alerting"
        const val ACTIVE = "active"
        const val DISCONNECTED = "disconnected"
        val LIVE = setOf(INCOMING, CONNECTING, DIALING, ALERTING, ACTIVE)
    }
}
