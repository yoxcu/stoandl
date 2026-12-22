package de.yoxcu.stoandl.calls

import io.rebble.libpebblecommon.calls.Call
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** NeoChat's call on the watch, event by event: no bus, no clock. */
class NeoChatCallsTest {
    private val published = mutableListOf<Pair<CallKey, Call?>>()
    private val missed = mutableListOf<Pair<String, String?>>()
    private val reads = mutableListOf<String>()
    private data class Asked(val ask: Int, val owner: String, val id: String, val request: NeoChatRequest)
    private val asked = mutableListOf<Asked>()
    private val graces = mutableListOf<Int>()
    private var holds = 0
    private val speaker = mutableListOf<String>()

    private val calls = NeoChatCalls(
        publish = { key, call -> published += key to call },
        recordMissed = { number, name -> missed += number to name },
        read = { reads += it },
        request = { ask, owner, id, request -> asked += Asked(ask, owner, id, request) },
        startGrace = { graces += it },
        holdAwake = { holds++; AutoCloseable { holds-- } },
        onAnsweredOnWatch = { speaker += "answered" },
        onAnsweredHere = { speaker += "here" },
        onActive = { speaker += "active" },
        onOver = { speaker += "over" },
    )

    private fun owner(name: String?) = calls.handle(NeoChatEvent.Owner(name))
    private fun report(
        state: String, id: String = "\$ring", from: String = HELPER, name: String = "Alice",
        remoteId: String = "@alice:example.org", reason: String = "", incoming: Boolean = true, read: Boolean = false,
    ) = calls.handle(NeoChatEvent.Snapshot(from, NeoChatCallInfo(id, state, incoming, name, remoteId, reason), read))
    private fun nothing(from: String, read: Boolean = false) =
        calls.handle(NeoChatEvent.Snapshot(from, NeoChatCallInfo(), read))
    private fun wrist(request: NeoChatRequest) =
        calls.handle(NeoChatEvent.Wrist(published.last().second!!.cookie, request))
    private fun answer(answer: NeoChatAnswer) = calls.handle(NeoChatEvent.Answered(asked.last().ask, answer))

    private fun kinds() = published.map { it.second?.let { c -> c::class.simpleName } ?: "over" }

    @Test
    fun `ring, answer on the wrist, talk, hang up on the wrist`() {
        owner(HELPER)
        assertEquals(listOf(HELPER), reads)
        report("incoming")
        val ring = assertIs<Call.RingingCall>(published.single().second)
        assertEquals("Alice" to "@alice:example.org", ring.contactName to ring.contactNumber)

        wrist(NeoChatRequest.ACCEPT)
        assertIs<Call.ActiveCall>(published.last().second, "at once: the watch is on its call screen")
        assertEquals(Asked(1, HELPER, "\$ring", NeoChatRequest.ACCEPT), asked.single())
        answer(NeoChatAnswer.OK)
        report("connecting")
        assertEquals(listOf("answered"), speaker, "no audio route while connecting")
        report("active")
        wrist(NeoChatRequest.HANGUP)
        assertEquals(NeoChatRequest.HANGUP, asked.last().request)
        answer(NeoChatAnswer.OK)
        report("disconnected", reason = "hangup")
        nothing(HELPER)

        assertEquals(listOf("RingingCall", "ActiveCall", "over"), kinds())
        assertEquals(1, published.mapNotNull { it.second?.cookie }.toSet().size)
        assertEquals(listOf("answered", "active", "over"), speaker)
        assertEquals(emptyList(), missed)
    }

    @Test
    fun `the watch's buttons reach the queue`() = runBlocking {
        owner(HELPER)
        report("incoming")
        val run = async { calls.run() }
        (published.last().second as Call.RingingCall).answerCall()
        while (asked.isEmpty()) delay(5)
        assertEquals(NeoChatRequest.ACCEPT, asked.single().request)
        run.cancel()
    }

    @Test
    fun `a button of an earlier call does nothing`() {
        owner(HELPER)
        report("incoming")
        val old = published.last().second!!.cookie
        report("disconnected", reason = "remote-hangup")
        report("incoming", id = "\$two")
        calls.handle(NeoChatEvent.Wrist(old, NeoChatRequest.ACCEPT))
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `only a call NeoChat calls missed becomes one, under its name`() {
        owner(HELPER)
        for (reason in listOf("declined", "answered-elsewhere", "remote-hangup", "")) {
            report("incoming")
            report("disconnected", reason = reason)
        }
        assertEquals(emptyList(), missed)
        report("incoming")
        report("disconnected", reason = "missed")
        report("incoming", id = "\$2", name = "")
        report("disconnected", id = "\$2", name = "", reason = "missed")
        assertEquals(listOf("Alice" to "Alice", "@alice:example.org" to null), missed)

        report("incoming", id = "\$3")
        report("connecting", id = "\$3")
        report("disconnected", id = "\$3", reason = "missed")
        report("alerting", id = "\$4", incoming = false)
        report("disconnected", id = "\$4", incoming = false, reason = "missed")
        assertEquals(2, missed.size)
    }

    @Test
    fun `the push process hands a ringing call to NeoChat`() {
        owner(HELPER)
        report("incoming")
        owner(null)
        assertEquals(1, holds)
        owner(MAIN)
        nothing(MAIN, read = true) // it doesn't know the call yet
        assertEquals(1, holds)
        report("incoming", from = MAIN, name = "", remoteId = "")
        assertEquals(0, holds)
        calls.handle(NeoChatEvent.GraceOver(graces.single()))
        assertEquals(listOf("RingingCall"), kinds(), "one ring, and it goes on")

        // An empty name doesn't wipe the known one.
        report("active", from = MAIN, name = "")
        assertEquals("Alice", published.last().second!!.contactName)
    }

    @Test
    fun `the name can pass on without a moment between the owners`() {
        owner(HELPER)
        report("incoming")
        owner(MAIN)
        assertEquals(1, graces.size)
        report("incoming", from = HELPER) // too late, not its call any more
        assertEquals(1, holds)
        report("incoming", from = MAIN)
        assertEquals(listOf("RingingCall"), kinds())
    }

    @Test
    fun `an answer during the hand-over goes to the next owner, once`() {
        owner(HELPER)
        report("incoming")
        wrist(NeoChatRequest.ACCEPT)
        answer(NeoChatAnswer.ASK_NEXT_OWNER)
        report("incoming") // still the same process
        assertEquals(1, asked.size)
        owner(null)
        owner(MAIN)
        assertEquals(1, asked.size)
        report("incoming", from = MAIN)
        assertEquals(Asked(2, MAIN, "\$ring", NeoChatRequest.ACCEPT), asked.last())
        answer(NeoChatAnswer.OK)
        report("incoming", from = MAIN)
        assertEquals(2, asked.size)
        assertEquals(listOf("RingingCall", "ActiveCall"), kinds(), "the next owner's incoming doesn't ring again")
    }

    @Test
    fun `the old owner's refusal can come after the next one's first report`() {
        owner(HELPER)
        report("incoming")
        wrist(NeoChatRequest.HANGUP)
        owner(MAIN)
        report("incoming", from = MAIN)
        assertEquals(1, asked.size)
        answer(NeoChatAnswer.ASK_NEXT_OWNER)
        assertEquals(Asked(2, MAIN, "\$ring", NeoChatRequest.HANGUP), asked.last())
    }

    @Test
    fun `an answer NeoChat already has isn't sent again, and a hang-up replaces it`() {
        owner(HELPER)
        report("incoming")
        owner(null)
        wrist(NeoChatRequest.ACCEPT)
        assertEquals(emptyList(), asked, "nobody to ask")
        owner(MAIN)
        report("connecting", from = MAIN)
        assertEquals(emptyList(), asked)
        assertEquals(listOf("answered", "here"), speaker, "answered on this device")

        report("disconnected", from = MAIN)
        report("incoming", from = MAIN, id = "\$2")
        owner(null)
        wrist(NeoChatRequest.ACCEPT)
        wrist(NeoChatRequest.HANGUP)
        owner(HELPER)
        report("incoming", id = "\$2")
        assertEquals(NeoChatRequest.HANGUP, asked.single().request)
    }

    @Test
    fun `a hand-over that takes too long ends the call and drops the wrist's answer`() {
        owner(HELPER)
        report("incoming")
        owner(null)
        wrist(NeoChatRequest.ACCEPT)
        calls.handle(NeoChatEvent.GraceOver(graces.last()))
        assertEquals("over", kinds().last())
        assertEquals(0, holds)
        assertEquals(emptyList(), missed)
        // NeoChat comes after all: it rings, nothing answers it by itself.
        owner(MAIN)
        report("incoming", from = MAIN)
        assertEquals(listOf("RingingCall", "ActiveCall", "over", "RingingCall"), kinds())
        assertEquals(emptyList(), asked)
        // A stale timer is nobody's.
        calls.handle(NeoChatEvent.GraceOver(graces.last()))
        assertEquals("RingingCall", kinds().last())
    }

    @Test
    fun `an empty report ends a call outside a hand-over, without a missed one`() {
        owner(HELPER)
        report("incoming")
        nothing(HELPER)
        assertEquals(listOf("RingingCall", "over"), kinds())
        assertEquals(emptyList(), missed)
    }

    @Test
    fun `NeoChat going away during a call ends it`() {
        for (state in listOf("active", "alerting")) {
            published.clear()
            owner(MAIN)
            report(state, from = MAIN)
            owner(null)
            assertEquals("over", kinds().last())
        }
        assertEquals(emptyList(), graces)
    }

    @Test
    fun `a second ring of the same caller is the same call`() {
        owner(HELPER)
        report("incoming")
        report("incoming", id = "\$newer")
        assertEquals(1, published.size)
        wrist(NeoChatRequest.ACCEPT)
        assertEquals("\$newer", asked.single().id)
        assertEquals(NeoChatCalls.Target(HELPER, "\$newer"), calls.target)

        // Someone else's is another call.
        report("incoming", id = "\$other", remoteId = "@bob:example.org")
        assertEquals(listOf("RingingCall", "ActiveCall", "over", "RingingCall"), kinds())
        assertNotEquals(published.first().first, published.last().first)
    }

    @Test
    fun `an outgoing call is a dialing one`() {
        owner(MAIN)
        report("dialing", from = MAIN, incoming = false)
        report("alerting", from = MAIN, incoming = false)
        report("active", from = MAIN, incoming = false)
        assertEquals(listOf("DialingCall", "ActiveCall"), kinds())
    }

    @Test
    fun `an unknown state keeps the call as it is`() {
        owner(MAIN)
        report("incoming", from = MAIN)
        report("held", from = MAIN)
        assertEquals(listOf("RingingCall"), kinds())
    }

    @Test
    fun `reports of others, and answers overtaken by a signal, are dropped`() {
        owner(MAIN)
        report("incoming", from = ":1.666")
        assertEquals(emptyList(), published)
        report("incoming", from = MAIN)
        nothing(MAIN, read = true)
        assertEquals(listOf("RingingCall"), kinds())

        calls.handle(NeoChatEvent.Owner(HELPER, read = true)) // GetNameOwner's, older than the signal
        report("active", from = MAIN)
        assertEquals(listOf("RingingCall", "ActiveCall"), kinds())
    }

    @Test
    fun `a call going on when stoandl starts is read`() {
        calls.handle(NeoChatEvent.Owner(MAIN, read = true))
        report("incoming", from = MAIN, read = true)
        assertEquals(listOf("RingingCall"), kinds())
        calls.handle(NeoChatEvent.BusLost)
        assertEquals("over", kinds().last())
        assertNull(calls.target)
        calls.handle(NeoChatEvent.Owner(MAIN, read = true))
        assertEquals(listOf(MAIN, MAIN), reads)
    }

    @Test
    fun `a call that can't be answered ends on the watch and doesn't ring again`() {
        for (refusal in listOf(NeoChatAnswer.REFUSED, NeoChatAnswer.NO_SUCH_CALL)) {
            published.clear()
            owner(MAIN)
            report("incoming", from = MAIN, id = "\$$refusal")
            wrist(NeoChatRequest.ACCEPT)
            answer(refusal)
            report("incoming", from = MAIN, id = "\$$refusal", name = "Alice B")
            assertEquals(listOf("RingingCall", "ActiveCall", "over"), kinds())
            owner(null)
        }
    }

    @Test
    fun `answering a call just answered on the phone keeps it`() {
        owner(MAIN)
        report("incoming", from = MAIN)
        wrist(NeoChatRequest.ACCEPT)
        report("connecting", from = MAIN)
        answer(NeoChatAnswer.REFUSED)
        assertEquals(listOf("RingingCall", "ActiveCall"), kinds())
        assertTrue(calls.target != null)
        report("active", from = MAIN)
        assertEquals(listOf("answered", "here", "active"), speaker, "held to the ear: not on the loudspeaker")
    }

    private companion object {
        const val HELPER = ":1.10"
        const val MAIN = ":1.20"
    }

    @Test
    fun `a decline outlives a hand-over that takes too long`() {
        owner(HELPER)
        report("incoming")
        owner(null)
        wrist(NeoChatRequest.HANGUP)
        calls.handle(NeoChatEvent.GraceOver(graces.last()))
        assertEquals("over", kinds().last())
        assertEquals(emptyList(), asked)
        owner(MAIN)
        report("incoming", from = MAIN)
        report("incoming", from = MAIN, name = "Alice B")
        assertEquals(Asked(1, MAIN, "\$ring", NeoChatRequest.HANGUP), asked.single())
        assertEquals(listOf("RingingCall", "over"), kinds(), "it doesn't ring again")
        // Another call does.
        report("incoming", from = MAIN, id = "\$2")
        assertEquals("RingingCall", kinds().last())
        assertEquals(1, asked.size)
    }

    /** NeoChat couldn't fetch the ring its push process handed over, and then got it with a sync. */
    @Test
    fun `a call reported over can ring again under its id`() {
        owner(MAIN)
        report("incoming", from = MAIN)
        report("disconnected", from = MAIN, reason = "missed")
        report("incoming", from = MAIN)
        wrist(NeoChatRequest.ACCEPT)
        assertEquals(NeoChatRequest.ACCEPT, asked.single().request)
        assertEquals(listOf("RingingCall", "over", "RingingCall", "ActiveCall"), kinds())
    }
}
