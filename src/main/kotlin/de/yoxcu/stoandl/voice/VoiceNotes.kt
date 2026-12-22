package de.yoxcu.stoandl.voice

import de.yoxcu.stoandl.config.ConfigStore
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URI
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption

private val log = KotlinLogging.logger {}

/** Largest file read: twice what NeoChat downloads. */
private const val MAX_NOTE_BYTES = 2 * 1024 * 1024
/** How much of a note is transcribed: about what the watch's 512 body bytes hold, and what the models take. */
private const val MAX_NOTE_SECONDS = 30
/** How long a notification waits for its text. */
private const val NOTE_DEADLINE_MS = 25_000L

/**
 * A voice message a notification names (NeoChat's `x-neochat-voice-message` hint) as text, for the notification
 * to carry to the watch. One at a time, by an engine on this machine ([VoiceBackends.forNotes]).
 *
 * Any program on the session bus can name a file here, so [read] takes only a plain Ogg file of this user's. The
 * text goes to the user's own watch and nowhere else, the log included.
 */
class VoiceNotes(
    private val backends: VoiceBackends,
    private val configStore: ConfigStore,
    private val deadlineMs: Long = NOTE_DEADLINE_MS,
    private val decode: (ByteArray, maxSeconds: Int) -> Pair<ShortArray, Int>? = OggOpus::decode,
) {
    private val oneAtATime = Mutex()

    /** Whether an engine is there to transcribe a note (cheap: no process, no network). */
    fun ready(): Boolean = backends.forNotes() != null

    /** The file behind [ref] (a `file:` URI or an absolute path), or null when it isn't a voice note to trust. */
    fun read(ref: String): ByteArray? = try {
        val path = if (ref.startsWith("/")) Path.of(ref) else Path.of(URI(ref))
        // Looked at before it is opened: opening a FIFO would wait for its writer.
        val attrs = Files.readAttributes(path, "unix:isRegularFile,size,uid", NOFOLLOW_LINKS)
        when {
            attrs["isRegularFile"] != true -> refuse("not a regular file")
            attrs["uid"] != Files.getAttribute(Path.of("/proc/self"), "unix:uid") -> refuse("another user's file")
            (attrs["size"] as Long) > MAX_NOTE_BYTES -> refuse("too big")
            else -> Files.newByteChannel(path, setOf(StandardOpenOption.READ, NOFOLLOW_LINKS))
                .use { Channels.newInputStream(it).readNBytes(MAX_NOTE_BYTES) }
                .takeIf { it.size > 4 && String(it, 0, 4, Charsets.ISO_8859_1) == "OggS" } ?: refuse("not an Ogg file")
        }
    } catch (e: Exception) {
        refuse(e.javaClass.simpleName)
    }

    private fun refuse(why: String): ByteArray? {
        log.debug { "Voice message not read: $why" }
        return null
    }

    /** What the note says, "…" after it when only its start was transcribed; null when no engine is ready, it
     *  fails or hears nothing, or the deadline passes. */
    suspend fun text(ogg: ByteArray): String? {
        val end = System.nanoTime() + deadlineMs * 1_000_000
        fun left() = (end - System.nanoTime()) / 1_000_000
        return try {
            // The engine's process blocks its thread and only stops at its own timeout, so it gets the time left.
            withTimeoutOrNull(deadlineMs) { oneAtATime.withLock { transcribe(ogg, ::left) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Voice message not transcribed: ${e.message ?: e.javaClass.simpleName}" }
            null
        }
    }

    private suspend fun transcribe(ogg: ByteArray, leftMs: () -> Long): String? {
        val stt = backends.forNotes() ?: return null
        val (all, rate) = withContext(Dispatchers.IO) { decode(ogg, MAX_NOTE_SECONDS + 1) } ?: run {
            log.info { "Voice message not transcribed: not Ogg/Opus, or libopus is missing" }
            return null
        }
        val limit = MAX_NOTE_SECONDS * rate
        val pcm = if (all.size > limit) all.copyOf(limit) else all
        val timeoutMs = leftMs()
        if (timeoutMs <= 0) return null
        val outcome = stt.transcribe(SttAudio.Pcm16(pcm, rate), configStore.current().voiceLanguage, timeoutMs)
        val text = (outcome as? SttOutcome.Text)?.text?.trim().orEmpty()
        log.info {
            val result = when (outcome) {
                is SttOutcome.Text -> "${text.split(' ').count { it.isNotEmpty() }} words"
                is SttOutcome.Failed -> outcome.message
                is SttOutcome.Unreachable -> outcome.message
            }
            "Voice message: ${pcm.size / rate} s audio, ${stt.label}, ${timeoutMs - leftMs()} ms, $result"
        }
        return when {
            text.isEmpty() -> null
            all.size > limit -> "$text …"
            else -> text
        }
    }
}
