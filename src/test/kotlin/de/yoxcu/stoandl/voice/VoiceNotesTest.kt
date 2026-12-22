package de.yoxcu.stoandl.voice

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.config.StoandlConfig.VoiceBackend
import de.yoxcu.stoandl.secret.FileSecretStore
import de.yoxcu.stoandl.testutil.opusVoiceNote
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A voice message named by a notification: which file is read, which engine hears it, and what comes back. */
class VoiceNotesTest {
    private val dir = Files.createTempDirectory("notes").toFile()

    @AfterTest
    fun clean() { dir.deleteRecursively() }

    private fun backends(
        primary: VoiceBackend,
        fallback: VoiceBackend = VoiceBackend.OFF,
        command: String = "echo Bin gleich da",
        model: String = "",
        language: String = "en",
        engines: Set<SpeechEngine> = SpeechEngine.entries.toSet(),
    ): VoiceBackends {
        val config = StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false).copy(
            voiceBackend = primary, voiceFallbackBackend = fallback, voiceCommand = command, voiceLocalModel = model,
            voiceLanguage = language, voiceUrl = "http://127.0.0.1:9/v1/audio/transcriptions",
        )
        return VoiceBackends(ConfigStore(config), FileSecretStore(File(dir, "secrets")),
            VoiceModels(kotlinx.coroutines.GlobalScope, dir) { if (it in engines) File("/bin/true") else null })
    }

    /** A stand-in for libopus: [seconds] of silence at 100 Hz, so a WAV's size tells how much of it came. */
    private fun notes(command: String, seconds: Int = 5, deadlineMs: Long = 20_000) = VoiceNotes(
        backends(VoiceBackend.COMMAND, command = command),
        ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false).copy(voiceLanguage = "de")),
        deadlineMs,
    ) { _, max -> ShortArray(minOf(seconds, max) * 100) to 100 }

    private val ogg = "OggS and more".toByteArray()

    // --- The file --------------------------------------------------------------------------------

    @Test
    fun `an Ogg file is read by path or URI`() {
        val f = File(dir, "a note.ogg").apply { writeBytes(ogg) }
        assertContentEquals(ogg, notes("true").read(f.path))
        assertContentEquals(ogg, notes("true").read(f.toPath().toUri().toString()))
        assertTrue("%20" in f.toPath().toUri().toString())
    }

    @Test
    fun `anything else a notification may name is refused`() {
        val n = notes("true")
        val real = File(dir, "real.ogg").apply { writeBytes(ogg) }
        val link = Files.createSymbolicLink(File(dir, "link.ogg").toPath(), real.toPath())
        assertNull(n.read(link.toString()), "a link")
        assertNull(n.read(dir.path), "a directory")
        val fifo = File(dir, "fifo.ogg")
        assertEquals(0, ProcessBuilder("mkfifo", fifo.path).start().waitFor())
        assertNull(n.read(fifo.path), "a FIFO, without waiting for its writer")
        assertNull(n.read(File(dir, "gone.ogg").path))
        assertNull(n.read(File(dir, "x.ogg").apply { writeText("ID3 not Ogg") }.path))
        assertNull(n.read(File(dir, "empty.ogg").apply { createNewFile() }.path))
        assertNull(n.read(File(dir, "big.ogg").apply { writeBytes(ogg + ByteArray(2 * 1024 * 1024)) }.path))
        assertNull(n.read("file://elsewhere/a.ogg"))
        assertNull(n.read("file:not a uri"))
        assertNull(n.read("/a\u0000b"))
    }

    // --- The engine ------------------------------------------------------------------------------

    @Test
    fun `the HTTP service never hears a note`() {
        assertNull(backends(VoiceBackend.OFF, VoiceBackend.COMMAND).forNotes(), "voice is off")
        assertNull(backends(VoiceBackend.HTTP).forNotes())
        assertNull(backends(VoiceBackend.HTTP, VoiceBackend.HTTP).forNotes())
        assertIs<CommandStt>(backends(VoiceBackend.HTTP, VoiceBackend.COMMAND).forNotes(), "the local second engine")
        assertIs<CommandStt>(backends(VoiceBackend.COMMAND, VoiceBackend.HTTP).forNotes(), "without the service behind it")
        assertNull(backends(VoiceBackend.COMMAND, VoiceBackend.HTTP, command = "not-installed").forNotes())
        assertIs<CommandStt>(backends(VoiceBackend.LOCAL, VoiceBackend.COMMAND).forNotes(), "no model is downloaded")
    }

    /** Canary told `en` turns a German note into an English one: a Parakeet that detects the language hears it. */
    @Test
    fun `an installed Parakeet stands in for a model that must be told the language`() {
        fun install(id: String) = File(dir, "stt/${SPEECH_MODELS.single { it.id == id }.file}").apply { parentFile.mkdirs() }.writeText("x")
        fun engine(model: String, language: String = "en", engines: Set<SpeechEngine> = SpeechEngine.entries.toSet()) =
            backends(VoiceBackend.LOCAL, model = model, language = language, engines = engines).forNotes()?.label
        install("canary-180m"); install("whisper-small")
        assertEquals("local (Canary 180M flash)", engine("canary-180m"))
        assertNull(engine("canary-180m", language = "auto"))
        install("parakeet-v2-en")
        assertEquals("local (Canary 180M flash)", engine("canary-180m"), "v2 knows only English")
        install("parakeet-v3-small")
        assertEquals("local (Parakeet v3 (smaller))", engine("canary-180m"))
        assertEquals("local (Parakeet v3 (smaller))", engine("canary-180m", language = "auto"))
        assertEquals("local (Canary 180M flash)", engine("canary-180m", engines = setOf(SpeechEngine.CANARY)), "whisper.cpp is gone")
        assertEquals("local (Whisper small)", engine("whisper-small"), "the chosen one otherwise")
        assertEquals("local (Parakeet v3 (smaller))", engine("parakeet-v2-en"), "v2 knows only English")
        File(dir, "stt/${SPEECH_MODELS.single { it.id == "parakeet-v3-small" }.file}").delete()
        assertEquals("local (Parakeet v2 (English only))", engine("parakeet-v2-en"), "all there is")
    }

    // --- The text --------------------------------------------------------------------------------

    @Test
    fun `a note becomes its text, in the background`() = runBlocking {
        assertEquals("Bin gleich da", notes("echo Bin gleich da").text(ogg))
        assertEquals("de 19", notes("""sh -c 'echo "$1 $(nice)"' x {lang}""").text(ogg))
    }

    @Test
    fun `only the first 30 seconds are heard, and the text says so`() = runBlocking {
        // 16 kHz mono 16 bit: 32000 bytes a second and the header.
        val size = """sh -c 'echo $(($(wc -c < "$1") / 32000))' x {wav}"""
        assertEquals("30", notes(size, seconds = 30).text(ogg))
        assertEquals("30 …", notes(size, seconds = 300).text(ogg))
    }

    @Test
    fun `nothing said, a failure, a wrong file and a slow engine all give no text`() = runBlocking {
        assertNull(notes("true").text(ogg))
        assertNull(notes("false").text(ogg))
        assertNull(VoiceNotes(backends(VoiceBackend.COMMAND), ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false))) { _, _ -> null }.text(ogg))
        assertNull(VoiceNotes(backends(VoiceBackend.HTTP), ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)))
            { _, _ -> error("not even decoded") }.text(ogg))
        val start = System.nanoTime()
        assertNull(notes("sleep 30", deadlineMs = 500).text(ogg))
        assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000, "the engine is stopped at the deadline")
    }

    @Test
    fun `notes run one after the other, the wait counting against the deadline`() = runBlocking {
        val running = File(dir, "running").path
        val n = notes("sh -c 'mkdir $running && sleep 0.3 && rmdir $running && echo ok'")
        assertEquals(listOf<String?>("ok", "ok", "ok"), List(3) { async { n.text(ogg) } }.awaitAll())
        val slow = notes("sh -c 'sleep 2; echo ok'", deadlineMs = 3_000)
        assertEquals(1, List(2) { async { slow.text(ogg) } }.awaitAll().count { it == "ok" })
    }

    @Test
    fun `a real Ogg Opus note reaches the engine`() = runBlocking {
        assumeTrue(OggOpus.available, "libopus not installed")
        val b = backends(VoiceBackend.COMMAND, command = """sh -c 'echo $(($(wc -c < "$1") / 32000))' x {wav}""")
        val n = VoiceNotes(b, ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)))
        val f = File(dir, "note.ogg").apply { writeBytes(opusVoiceNote(33)) }
        assertEquals("30 …", n.text(assertNotNull(n.read(f.path))))
        assertFalse(n.text(ogg) != null, "no Opus in it")
    }

    /** `voice.language` is what the user speaks, not who wrote. */
    @Test
    fun `Whisper detects a note's language, and is told a dictation's`() = runBlocking {
        val whisper = SPEECH_MODELS.single { it.id == "whisper-small" }
        File(dir, "stt/${whisper.file}").apply { parentFile.mkdirs() }.writeText("x")
        val exe = File(dir, "whisper").apply { writeText("#!/bin/sh\necho \"\$@\"\n"); setExecutable(true) }
        val config = ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
            .copy(voiceBackend = VoiceBackend.LOCAL, voiceLocalModel = "whisper-small", voiceLanguage = "en"))
        val b = VoiceBackends(config, FileSecretStore(File(dir, "secrets")), VoiceModels(kotlinx.coroutines.GlobalScope, dir) { exe })
        val heard = assertNotNull(VoiceNotes(b, config) { _, _ -> ShortArray(1600) to 16_000 }.text(ogg))
        assertTrue("-l auto" in heard, heard)
        val dictated = assertIs<SttOutcome.Text>(assertNotNull(b.current()).transcribe(SttAudio.Pcm16(ShortArray(1600), 16_000), "en", 5_000)).text
        assertTrue("-l en" in dictated, dictated)
    }
}
