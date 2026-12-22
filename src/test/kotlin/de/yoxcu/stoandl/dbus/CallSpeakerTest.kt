package de.yoxcu.stoandl.dbus

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration

/** call.answer_on_speaker: only a call the watch answered moves to the loudspeaker, once it is ACTIVE, and
 *  never over a headset; and pactl's answers that say which. */
class CallSpeakerTest {
    private val switched = AtomicInteger()

    /** Run [block] against a [CallSpeaker] and return after its switch, if any, is done. */
    private fun speaker(
        on: Boolean = true,
        headset: Boolean? = false,
        block: (CallSpeaker) -> Unit,
    ) = runBlocking {
        coroutineScope {
            block(CallSpeaker(this, { on }, { headset }, { switched.incrementAndGet(); SpeakerSwitch("the dialer", true) }, settleMs = 0))
        }
    }

    @Test
    fun `a call the watch answered switches once it is active, and only once`() {
        speaker { s ->
            s.answeredOnWatch(CALL)
            assertEquals(0, switched.get(), "not before ACTIVE")
            s.active(CALL)
            s.active(CALL) // HELD → ACTIVE again
        }
        assertEquals(1, switched.get())
    }

    @Test
    fun `a call answered on the phone stays as it is`() {
        speaker { it.active(CALL) }
        assertEquals(0, switched.get())
    }

    @Test
    fun `never while the key is off`() {
        speaker(on = false) { it.answeredOnWatch(CALL); it.active(CALL) }
        assertEquals(0, switched.get())
    }

    @Test
    fun `never over a headset, nor when that can't be told`() {
        speaker(headset = true) { it.answeredOnWatch(CALL); it.active(CALL) }
        speaker(headset = null) { it.answeredOnWatch(CALL); it.active(CALL) }
        assertEquals(0, switched.get())
    }

    @Test
    fun `a call that ended unanswered leaves nothing behind`() {
        speaker { it.answeredOnWatch(CALL); it.forget(CALL); it.active(CALL) }
        assertEquals(0, switched.get())
    }

    @Test
    fun `the call state reports a call going active`() {
        val active = mutableListOf<String>()
        val state = ModemCallState(
            readState = { MMCallState.RINGING_IN }, readNumber = { "+4915123456789" }, resolveName = { null },
            publish = { _, _ -> }, recordMissed = { _, _ -> }, accept = {}, hangup = {}, onActive = { active += it },
        )
        runBlocking {
            val consumer = launch(Dispatchers.IO) { state.run() }
            state.post(CallEvent.Added(CALL))
            state.post(CallEvent.StateChanged(CALL, MMCallState.ACTIVE))
            state.close()
            withTimeout(5_000) { consumer.join() }
        }
        assertEquals(listOf(CALL), active)
    }

    @Test
    fun `NeoChat is asked once more when it has no route to switch yet`() = runBlocking {
        val answers = ArrayDeque(listOf(false, true))
        assertEquals(SpeakerSwitch("NeoChat", true), neoChatSpeaker({ answers.removeFirst() }, retry = Duration.ZERO))
        assertEquals(0, answers.size)
        var asked = 0
        assertEquals(SpeakerSwitch("NeoChat", false), neoChatSpeaker({ asked++; false }, retry = Duration.ZERO))
        assertEquals(2, asked)
    }

    // --- pactl ---

    @Test
    fun `a Bluetooth default sink is a headset`() {
        assertEquals(true, headsetIn("bluez_output.AA_BB_CC_DD_EE_FF.1", SINKS))
        assertEquals(true, headsetIn("alsa_output.bt_by_property", SINKS))
        assertEquals(true, headsetActive(pactl = { File("/usr/bin/pactl") }, run = { cmd ->
            if ("get-default-sink" in cmd) "bluez_output.AA_BB_CC_DD_EE_FF.1\n" else error("not needed")
        }))
    }

    @Test
    fun `an active headphones or headset port is a headset`() {
        assertEquals(true, headsetIn("alsa_output.headphones", SINKS))
        assertEquals(true, headsetIn("alsa_output.ucm_headset", SINKS))
    }

    @Test
    fun `the speaker or earpiece is not`() {
        assertEquals(false, headsetIn("alsa_output.speaker", SINKS))
        assertEquals(false, headsetIn("alsa_output.ucm_earpiece", SINKS))
        assertEquals(false, headsetIn("alsa_output.unknown", SINKS))
        val run: (List<String>) -> String? = { cmd -> if ("get-default-sink" in cmd) "alsa_output.speaker" else SINKS }
        assertEquals(false, headsetActive(pactl = { File("/usr/bin/pactl") }, run = run))
    }

    @Test
    fun `no pactl, or an answer that doesn't parse, can't tell`() {
        assertNull(headsetActive(pactl = { null }, run = { error("never run") }))
        assertNull(headsetActive(pactl = { File("/usr/bin/pactl") }, run = { null }))
        assertNull(headsetIn("alsa_output.speaker", "Failed to connect"))
        assertFalse(headsetIn("alsa_output.speaker", "[]") == true)
    }

    private companion object {
        const val CALL = "/org/freedesktop/ModemManager1/Call/3"

        /** `pactl --format=json list sinks`, cut to the fields read (PipeWire's pactl, a UCM phone and a PC). */
        val SINKS = """
            [
             {"index":40,"state":"RUNNING","name":"alsa_output.speaker","description":"Built-in Audio",
              "properties":{"device.api":"alsa","device.bus":"pci"},
              "ports":[{"name":"analog-output-speaker","description":"Speakers","type":"Speaker","availability":"availability unknown"},
                       {"name":"analog-output-headphones","description":"Headphones","type":"Headphones","availability":"not available"}],
              "active_port":"analog-output-speaker"},
             {"index":41,"name":"alsa_output.headphones","properties":{"device.api":"alsa"},
              "ports":[{"name":"analog-output-speaker","description":"Speakers","type":"Speaker"},
                       {"name":"analog-output-headphones","description":"Headphones","type":"Headphones","availability":"available"}],
              "active_port":"analog-output-headphones"},
             {"index":42,"name":"alsa_output.ucm_earpiece","properties":{"device.api":"alsa"},
              "ports":[{"name":"[Out] Earpiece","description":"Earpiece","type":"Earpiece"},
                       {"name":"[Out] Headset","description":"Headset","type":"Headset"}],
              "active_port":"[Out] Earpiece"},
             {"index":43,"name":"alsa_output.ucm_headset","properties":{"device.api":"alsa"},
              "ports":[{"name":"[Out] Earpiece","description":"Earpiece","type":"Earpiece"},
                       {"name":"[Out] Headset","description":"Headset","type":"Headset"}],
              "active_port":"[Out] Headset"},
             {"index":44,"name":"alsa_output.bt_by_property","properties":{"device.api":"bluez5","device.bus":"bluetooth"},
              "ports":[],"active_port":null}
            ]
        """.trimIndent()
    }
}
