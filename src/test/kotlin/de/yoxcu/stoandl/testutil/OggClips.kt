package de.yoxcu.stoandl.testutil

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT
import kotlin.math.sin

/** One Ogg page (no checksum: stoandl's demuxer reads none) of whole [packets]. */
internal fun oggPage(serial: Int, vararg packets: ByteArray): ByteArray {
    val lacing = packets.flatMap { p -> List(p.size / 255) { 255 } + (p.size % 255) }
    val header = ByteArray(27).also {
        "OggS".toByteArray().copyInto(it)
        it[14] = serial.toByte(); it[26] = lacing.size.toByte()
    }
    return header + lacing.map { it.toByte() }.toByteArray() + packets.reduce { a, b -> a + b }
}

/** [seconds] of a tone as Ogg/Opus, encoded by libopus as a voice note is (mono, 20 ms frames, [preSkip]). */
internal fun opusVoiceNote(seconds: Int, preSkip: Int = 312): ByteArray {
    val lib = SymbolLookup.libraryLookup("libopus.so.0", Arena.global())
    val l = Linker.nativeLinker()
    fun h(n: String, d: FunctionDescriptor) = l.downcallHandle(lib.find(n).orElseThrow(), d)
    val create = h("opus_encoder_create", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS))
    val encode = h("opus_encode", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT))
    val destroy = h("opus_encoder_destroy", FunctionDescriptor.ofVoid(ADDRESS))
    val packets = Arena.ofConfined().use { a ->
        val enc = create.invoke(48_000, 1, 2048, a.allocate(JAVA_INT)) as MemorySegment // OPUS_APPLICATION_VOIP
        val pcm = a.allocate(JAVA_SHORT, 960); val out = a.allocate(4000)
        List(seconds * 50) { f ->
            for (i in 0 until 960) pcm.setAtIndex(JAVA_SHORT, i.toLong(), (8000 * sin(2 * Math.PI * 220 * (f * 960 + i) / 48_000.0)).toInt().toShort())
            val n = encode.invoke(enc, pcm, 960, out, 4000) as Int
            ByteArray(n).also { MemorySegment.copy(out, JAVA_BYTE, 0, it, 0, n) }
        }.also { destroy.invoke(enc) }
    }
    val head = "OpusHead".toByteArray() + byteArrayOf(1, 1, preSkip.toByte(), (preSkip shr 8).toByte()) + ByteArray(7)
    val pages = packets.chunked(50).map { oggPage(7, *it.toTypedArray()) }
    return (listOf(oggPage(7, head), oggPage(7, "OpusTags".toByteArray())) + pages).reduce { a, b -> a + b }
}
