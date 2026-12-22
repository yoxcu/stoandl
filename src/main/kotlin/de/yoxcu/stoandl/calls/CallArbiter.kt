package de.yoxcu.stoandl.calls

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.calls.Call
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Who reports a call. [TEST] is `fakecall` and `findwatch`, rung by hand. */
internal enum class CallSource { MODEM, NEOCHAT, TEST }

/** One call of one source; [id] is the source's own and stays the same for the whole call. */
internal data class CallKey(val source: CallSource, val id: String)

/** `fakecall` and `findwatch`: one at a time, a new one replaces the last. */
internal val TEST_CALL = CallKey(CallSource.TEST, "")

/**
 * The one writer of libpebble3's [currentCall] (besides libpebble3 itself, which clears it on a wrist hang-up):
 * several sources report calls ([update]), the watch shows one.
 *
 * PebbleOS ignores an incoming call while another is in progress, so a second call written over the first would
 * leave the first on screen with buttons that act on the second. A call that rang on the watch therefore keeps
 * it until its source ends it; the others are remembered, and the newest ringing one follows. Three calls don't
 * keep it, so a ringing one takes over at once: one that never rang there (outgoing, already active when stoandl
 * started, kept off the watch by Do Not Disturb, or with no watch connected: it draws nothing for it), one the
 * wrist hung up, and a [CallSource.TEST] ring, which never keeps a real call off the watch. A test ring that
 * another call keeps off the watch is dropped: nobody wants it when that call ends.
 *
 * A call the wrist hung up is not rung again while the hang-up is still on its way to its source.
 */
internal class CallArbiter(
    private val currentCall: MutableStateFlow<Call?>,
    /** Whether the watch was told of the call with this cookie (libpebble3's `WatchCallScreen`). */
    private val onWatch: (cookie: UInt) -> Boolean = { true },
) {
    private val log = KotlinLogging.logger {}

    private class Entry(var call: Call) {
        /** Was written to [currentCall] as ringing. */
        var rang = false
        var hungUpOnWrist = false
        val rings get() = call is Call.RingingCall && !hungUpOnWrist
    }

    private val calls = LinkedHashMap<CallKey, Entry>() // oldest first

    private val _shown = MutableStateFlow<CallKey?>(null)

    /** The call the watch was given, until its source ends it (also after a wrist hang-up). */
    val shown: StateFlow<CallKey?> = _shown.asStateFlow()

    /** The [call] at [key] now, null once it is over. Whether the watch is given it. Safe from any thread. */
    @Synchronized
    fun update(key: CallKey, call: Call?): Boolean {
        val current = _shown.value
        // libpebble3 cleared the call: a wrist hang-up.
        if (current != null && currentCall.value == null) calls[current]?.hungUpOnWrist = true

        if (call == null) {
            calls.remove(key)
            if (key == current) showNext()
            return false
        }
        val entry = calls.getOrPut(key) { Entry(call) }
        entry.call = call
        when {
            current == null || key == current -> if (entry.rings || call !is Call.RingingCall) show(key, entry)
            entry.rings && !keepsWatch(current) -> {
                if (current.source == CallSource.TEST) calls.remove(current)
                show(key, entry)
            }
            entry.rings -> {
                log.info { "A call from ${key.source} doesn't ring the watch: another call has it" }
                if (key.source == CallSource.TEST) calls.remove(key)
            }
        }
        return key == _shown.value
    }

    /** The name of the app (not modem) call the watch shows from [number], "" if it has none; null when [number]
     *  isn't such a call's. */
    @Synchronized
    fun appCaller(number: String): String? {
        val key = _shown.value?.takeIf { it.source == CallSource.NEOCHAT } ?: return null
        val call = calls[key]?.call?.takeIf { it.contactNumber == number } ?: return null
        return call.contactName.orEmpty()
    }

    private fun keepsWatch(key: CallKey): Boolean =
        key.source != CallSource.TEST && calls[key]?.let { it.rang && !it.hungUpOnWrist && onWatch(it.call.cookie) } == true

    private fun showNext() {
        val (key, entry) = calls.entries.lastOrNull { it.value.rings }
            ?: calls.entries.lastOrNull { it.value.call !is Call.RingingCall }
            ?: run {
                _shown.value = null
                currentCall.value = null
                return
            }
        show(key, entry)
    }

    private fun show(key: CallKey, entry: Entry) {
        if (entry.call is Call.RingingCall) entry.rang = true
        // First: libpebble3's collector asks the call filter, which reads appCaller, as soon as the call is out.
        _shown.value = key
        currentCall.value = entry.call
    }
}

/** Whether [this] shows a call of [source], now or within [waitMs]. An app's call notification and its call
 *  reach stoandl at about the same moment, over different connections. */
internal suspend fun Flow<CallKey?>.showsCallOf(source: CallSource, waitMs: Long): Boolean =
    withTimeoutOrNull(waitMs) { first { it?.source == source } } != null
