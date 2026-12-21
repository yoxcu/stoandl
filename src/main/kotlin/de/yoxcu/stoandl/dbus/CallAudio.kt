package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.util.onPath
import de.yoxcu.stoandl.util.openSessionBus
import de.yoxcu.stoandl.util.runCommand
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.errors.ServiceUnknown
import org.freedesktop.dbus.interfaces.DBusInterface
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

const val CALL_AUDIO_BUS_NAME = "org.mobian_project.CallAudio"
const val CALL_AUDIO_OBJECT_PATH = "/org/mobian_project/CallAudio"

/** callaudiod's control interface (session bus), which GNOME Calls and Plasma Dialer drive the call audio
 *  through. [EnableSpeaker] routes the call to the loudspeaker (true) or the earpiece; true when it did. */
@DBusInterfaceName("org.mobian_project.CallAudio")
interface CallAudio : DBusInterface {
    @Suppress("FunctionName")
    fun EnableSpeaker(enable: Boolean): Boolean
}

const val DIALER_UTILS_BUS_NAME = "org.kde.telephony.DialerUtils"
const val DIALER_UTILS_OBJECT_PATH = "/org/kde/telephony/DialerUtils/tel/mm"

/** Plasma Dialer's daemon (kde-telephony-daemon). It keeps the speaker state its call screen shows and never
 *  hears of a switch made on callaudiod directly, so where it runs the switch goes through [setSpeakerMode],
 *  which drives callaudiod itself. */
@DBusInterfaceName("org.kde.telephony.DialerUtils")
interface DialerUtils : DBusInterface {
    fun setSpeakerMode(enable: Boolean)
}

/**
 * `call.answer_on_speaker`: a call answered on the watch goes to the loudspeaker, as the official app's
 * "Answer calls on speaker" does, since the phone is usually out of reach. libpebble3's own switch for it
 * (`NotificationConfig.answerCallsFromWatchOnSpeaker`) is read by Android's call service only, so stoandl
 * owns this one.
 *
 * [ModemManagerCallMonitor] reports each watch Answer ([answeredOnWatch]) and each call going ACTIVE
 * ([active]). An ACTIVE call the watch answered switches once, [settleMs] later (the dialer selects the call
 * audio mode as the call starts, which would undo an earlier switch), and only while the key is on and no
 * headset or Bluetooth audio is in use ([headsetActive] false; unknown keeps the earpiece). A call answered on
 * the phone never switches. A NeoChat call has its own instance ([NeoChatCallMonitor]), which asks NeoChat.
 */
internal class CallSpeaker(
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    /** [headsetActive]. */
    private val headset: () -> Boolean? = ::headsetActive,
    /** Ask for the loudspeaker: what answered and whether it did, null when nothing did. */
    private val enableSpeaker: suspend () -> SpeakerSwitch? = { enableLoudspeaker() },
    private val settleMs: Long = SETTLE_MS,
) {
    private val answered = ConcurrentHashMap.newKeySet<String>()

    /** The watch answered the call at [path]. */
    fun answeredOnWatch(path: String) {
        answered += path
    }

    /** The call at [path] went nowhere (Accept failed, it ended). */
    fun forget(path: String) {
        answered -= path
    }

    /** Every call is gone. */
    fun forgetAll() {
        answered.clear()
    }

    /** The call at [path] is ACTIVE. */
    fun active(path: String) {
        if (!answered.remove(path)) return
        if (!enabled()) return
        scope.launch(Dispatchers.IO) {
            delay(settleMs)
            when (headset()) {
                true -> { log.info { "[call] answered on the watch; a headset is in use, keeping it" }; return@launch }
                null -> { log.info { "[call] answered on the watch; can't tell whether a headset is in use, keeping the earpiece" }; return@launch }
                false -> {}
            }
            val r = enableSpeaker()
            when {
                r == null -> log.info { "[call] no Plasma Dialer ($DIALER_UTILS_BUS_NAME) or callaudiod ($CALL_AUDIO_BUS_NAME) on the session bus; the call stays on the earpiece" }
                r.done -> log.info { "[call] answered on the watch → loudspeaker (${r.via})" }
                else -> log.info { "[call] ${r.via} refused the loudspeaker" }
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}

/** The loudspeaker switch's outcome: [via] what switched it ("the dialer", "callaudiod", "NeoChat"), [done] whether it did. */
internal data class SpeakerSwitch(val via: String, val done: Boolean)

/**
 * The loudspeaker, on a short-lived session-bus connection: through Plasma Dialer's [DialerUtils] when it is on
 * the bus (its call screen then shows the speaker on), else [CallAudio.EnableSpeaker]. Null when neither is.
 */
private fun enableLoudspeaker(): SpeakerSwitch? {
    val conn = try {
        openSessionBus()
    } catch (e: Exception) {
        log.debug { "No session bus for the call audio: ${e.message}" }
        return null
    }
    return try {
        dialerSpeaker(conn) ?: callAudioSpeaker(conn)
    } finally {
        try { conn.disconnect() } catch (_: Exception) {}
    }
}

/** Null when the dialer isn't on the bus (a plain call to a missing name is ServiceUnknown). */
private fun dialerSpeaker(conn: DBusConnection): SpeakerSwitch? = try {
    conn.getRemoteObject(DIALER_UTILS_BUS_NAME, DIALER_UTILS_OBJECT_PATH, DialerUtils::class.java).setSpeakerMode(true)
    SpeakerSwitch("the dialer", true)
} catch (e: ServiceUnknown) {
    null
} catch (e: Exception) {
    // An older dialer without the object or method: callaudiod directly still switches the audio.
    log.info { "Plasma Dialer's setSpeakerMode failed (${e.message}); asking callaudiod" }
    null
}

private fun callAudioSpeaker(conn: DBusConnection): SpeakerSwitch? = try {
    SpeakerSwitch("callaudiod", conn.getRemoteObject(CALL_AUDIO_BUS_NAME, CALL_AUDIO_OBJECT_PATH, CallAudio::class.java).EnableSpeaker(true))
} catch (e: ServiceUnknown) {
    null
} catch (e: Exception) {
    log.info { "callaudiod EnableSpeaker failed: ${e.message}" }
    SpeakerSwitch("callaudiod", false)
}

@Volatile private var pactlMissingLogged = false

/**
 * Whether the call's audio goes to a headset now: the default sink is Bluetooth, or its active port is
 * headphones or a headset. Null when it can't be told: no `pactl` (logged once), or it failed.
 */
internal fun headsetActive(
    pactl: () -> File? = { onPath("pactl") },
    run: (List<String>) -> String? = { runCommand(it, PACTL_TIMEOUT_S) },
): Boolean? {
    val exe = pactl()
    if (exe == null) {
        if (!pactlMissingLogged) {
            pactlMissingLogged = true
            log.info { "No pactl on PATH: can't tell a headset from the earpiece, so a watch-answered call stays on the earpiece" }
        }
        return null
    }
    val sink = run(listOf(exe.path, "get-default-sink"))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (sink.startsWith("bluez_output.")) return true // no list needed
    val sinks = run(listOf(exe.path, "--format=json", "list", "sinks")) ?: return null
    return headsetIn(sink, sinks)
}

/** [headsetActive] on `pactl`'s answers: [sink] the default sink's name, [sinksJson] `--format=json list
 *  sinks`. Null when the JSON doesn't parse. */
internal fun headsetIn(sink: String, sinksJson: String): Boolean? {
    if (sink.startsWith("bluez_output.")) return true
    val all = try {
        Json.parseToJsonElement(sinksJson) as? JsonArray ?: return null
    } catch (e: Exception) {
        log.debug { "pactl's sink list doesn't parse: ${e.message}" }
        return null
    }
    val s = all.filterIsInstance<JsonObject>().firstOrNull { it.str("name") == sink } ?: return false
    val props = s["properties"] as? JsonObject
    if (props?.str("device.bus") == "bluetooth" || props?.str("device.api") == "bluez5") return true
    val activePort = s.str("active_port") ?: return false
    val port = (s["ports"] as? JsonArray)?.filterIsInstance<JsonObject>()?.firstOrNull { it.str("name") == activePort }
    val words = listOfNotNull(activePort, port?.str("type"), port?.str("description")).joinToString(" ").lowercase()
    return HEADSET_WORDS.any { it in words }
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private val HEADSET_WORDS = listOf("headphone", "headset")
private const val PACTL_TIMEOUT_S = 3L
