package de.yoxcu.stoandl.calls

import io.rebble.libpebblecommon.calls.Call
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Which call the watch gets. PebbleOS ignores an incoming call while another is in progress, so a mistake here
 *  leaves one call on its screen and another behind its buttons. */
class CallArbiterTest {
    private val currentCall = MutableStateFlow<Call?>(null)
    /** Whether a ringing call gets through to the watch. */
    private var onWatch = true
    private val arbiter = CallArbiter(currentCall, onWatch = { onWatch })

    private val modem = CallKey(CallSource.MODEM, "/Call/0")
    private val waiting = CallKey(CallSource.MODEM, "/Call/1")
    private val neochat = CallKey(CallSource.NEOCHAT, "1")

    private fun ringing(number: String = "1", name: String? = "A", onEnd: () -> Unit = {}) =
        Call.RingingCall(name, number, 1u, { onEnd() }, {})
    private fun active() = Call.ActiveCall("A", "1", 1u, {})
    private fun dialing() = Call.DialingCall("A", "1", 1u, {})

    /** libpebble3's side of a wrist hang-up (PhoneControlManager). */
    private fun wristHangup() {
        val call = currentCall.value
        (call as Call.EndableCall).endCall()
        currentCall.compareAndSet(call, null)
    }

    @Test
    fun `a call that rang keeps the watch until it ends, then the ringing one follows`() {
        val first = active()
        val second = ringing()
        arbiter.update(modem, ringing())
        arbiter.update(neochat, second)
        assertEquals(modem, arbiter.shown.value)
        arbiter.update(modem, first)
        assertSame(first, currentCall.value, "the same call's next state")
        arbiter.update(modem, null)
        assertSame(second, currentCall.value)
        assertEquals(neochat, arbiter.shown.value)
        arbiter.update(neochat, null)
        assertNull(currentCall.value)
        assertNull(arbiter.shown.value)
    }

    @Test
    fun `the end of a call that only waited changes nothing`() {
        val first = ringing()
        arbiter.update(modem, first)
        arbiter.update(neochat, ringing())
        arbiter.update(neochat, null)
        assertSame(first, currentCall.value)
        arbiter.update(modem, null)
        assertNull(currentCall.value)
    }

    @Test
    fun `an outgoing call, or one active from the start, gives way to a ringing one`() {
        for (silent in listOf(dialing(), active())) {
            val ring = ringing()
            arbiter.update(modem, silent)
            arbiter.update(waiting, ring)
            assertSame(ring, currentCall.value)
            arbiter.update(waiting, null)
            assertSame(silent, currentCall.value, "still going on, so the link stays up")
            arbiter.update(modem, null)
            assertNull(currentCall.value)
        }
    }

    @Test
    fun `the newest ringing call comes before a call that only goes on`() {
        val ring = ringing()
        arbiter.update(modem, ringing())
        arbiter.update(neochat, ring)
        arbiter.update(waiting, dialing())
        arbiter.update(modem, null)
        assertSame(ring, currentCall.value)
    }

    @Test
    fun `a call hung up on the wrist doesn't ring again, and gives way at once`() {
        arbiter.update(modem, ringing())
        wristHangup()
        arbiter.update(modem, ringing())
        assertNull(currentCall.value, "its source reported it once more before it ended it")
        assertEquals(modem, arbiter.shown.value)

        val next = ringing()
        arbiter.update(neochat, next)
        assertSame(next, currentCall.value)
        arbiter.update(modem, ringing())
        assertSame(next, currentCall.value)
        arbiter.update(neochat, null)
        assertNull(currentCall.value, "nor when it is the only one left")
        arbiter.update(modem, null)
        assertNull(arbiter.shown.value)
    }

    @Test
    fun `a source that ends its call inside the hang-up doesn't take the next one with it`() {
        val next = ringing()
        arbiter.update(modem, ringing(onEnd = { arbiter.update(modem, null) }))
        arbiter.update(neochat, next)
        wristHangup()
        assertSame(next, currentCall.value)
    }

    @Test
    fun `a test ring never keeps a real call off the watch, and doesn't come back`() {
        val real = ringing()
        arbiter.update(TEST_CALL, ringing())
        arbiter.update(modem, real)
        assertSame(real, currentCall.value)
        arbiter.update(modem, null)
        assertNull(currentCall.value)
    }

    @Test
    fun `an app call is known by its number, a modem call isn't one`() {
        arbiter.update(neochat, ringing("@a:example.org", "Alice"))
        assertEquals("Alice", arbiter.appCaller("@a:example.org"))
        assertNull(arbiter.appCaller("123"))
        arbiter.update(neochat, ringing("@a:example.org", null))
        assertEquals("", arbiter.appCaller("@a:example.org"))
        arbiter.update(neochat, null)
        arbiter.update(modem, ringing("123"))
        assertNull(arbiter.appCaller("123"))
    }

    @Test
    fun `a call's notification waits for its own source's call`() = runBlocking {
        arbiter.update(modem, ringing())
        assertTrue(arbiter.shown.showsCallOf(CallSource.MODEM, 50))
        assertFalse(arbiter.shown.showsCallOf(CallSource.NEOCHAT, 50), "another call has the watch")
        arbiter.update(modem, null)
        val late = launch { arbiter.update(neochat, ringing()) }
        assertTrue(arbiter.shown.showsCallOf(CallSource.NEOCHAT, 5_000))
        late.join()
    }

    /** Do Not Disturb kept it off the watch, or no watch was connected: the watch would never ring for the other. */
    @Test
    fun `a call the watch never got doesn't keep another one off it`() {
        for (answered in listOf(false, true)) {
            onWatch = false
            arbiter.update(neochat, ringing())
            if (answered) arbiter.update(neochat, active())
            val ring = ringing()
            assertTrue(arbiter.update(modem, ring))
            assertSame(ring, currentCall.value)
            arbiter.update(modem, null)
            assertEquals(neochat, arbiter.shown.value, "still going on")
            arbiter.update(neochat, null)
            assertNull(currentCall.value)
        }
    }

    @Test
    fun `a test ring during a call says so, and doesn't ring when that call ends`() {
        assertTrue(arbiter.update(modem, ringing()))
        val talk = active()
        arbiter.update(modem, talk)
        assertFalse(arbiter.update(TEST_CALL, ringing()))
        assertSame(talk, currentCall.value)
        arbiter.update(modem, null)
        assertNull(currentCall.value)
        assertTrue(arbiter.update(TEST_CALL, ringing()))
    }
}
