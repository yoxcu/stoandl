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
 * the phone never switches.
 */
internal class CallSpeaker(
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    /** [headsetActive]. */
    private val headset: () -> Boolean? = ::headsetActive,
    /** Ask callaudiod for the loudspeaker: true done, false refused, null no callaudiod. */
    private val enableSpeaker: () -> Boolean? = ::enableCallAudioSpeaker,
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
            when (enableSpeaker()) {
                true -> log.info { "[call] answered on the watch → loudspeaker" }
                false -> log.info { "[call] callaudiod refused the loudspeaker" }
                null -> log.info { "[call] no callaudiod ($CALL_AUDIO_BUS_NAME) on the session bus; the call stays on the earpiece" }
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 500L
    }
}

/** [CallAudio.EnableSpeaker] on a short-lived session-bus connection; null when callaudiod isn't there. */
private fun enableCallAudioSpeaker(): Boolean? {
    val conn = try {
        openSessionBus()
    } catch (e: Exception) {
        log.debug { "No session bus for callaudiod: ${e.message}" }
        return null
    }
    return try {
        conn.getRemoteObject(CALL_AUDIO_BUS_NAME, CALL_AUDIO_OBJECT_PATH, CallAudio::class.java).EnableSpeaker(true)
    } catch (e: ServiceUnknown) {
        null
    } catch (e: Exception) {
        log.info { "callaudiod EnableSpeaker failed: ${e.message}" }
        false
    } finally {
        try { conn.disconnect() } catch (_: Exception) {}
    }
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
