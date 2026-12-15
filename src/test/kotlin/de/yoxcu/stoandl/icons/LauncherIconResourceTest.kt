package de.yoxcu.stoandl.icons

import io.rebble.libpebblecommon.metadata.WatchType
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The watch loads the menu icon its binary header names, and the SDK numbers resources per platform: a
 * `png-trans` entry becomes two resources, an entry limited to other platforms gets none and `publishedMedia`
 * puts `TIMELINE_LUT` at id 1. So the `menuIcon` entry's position in `appinfo.json` is often not the icon's
 * id, and measuring it made `apps install` note an oversized icon for the wrong resource (or miss one).
 */
class LauncherIconResourceTest {
    private val dir = createTempDirectory("stoandl-launcher-icon").toFile()

    @AfterTest
    fun tearDown() { dir.deleteRecursively() }

    /** media [BG (png-trans), ICON (menuIcon)]: BG is ids 2 and 3 (`_WHITE`, `_BLACK`), so ICON is 4, not 2. */
    private val pngTransFirst = """[
        {"type": "png-trans", "name": "BG", "file": "bg.png"},
        {"type": "png", "name": "ICON", "file": "icon.png", "menuIcon": true}]"""

    @Test
    fun theHeaderIdIsMeasuredNotTheMediaPosition() {
        val pbw = pbw(pngTransFirst, "emery" to Build(icon = 4, resources = mapOf(2 to 9_000, 3 to 9_000, 4 to 500)))
        assertEquals(500, launcherIconSize(pbw, WatchType.EMERY))

        val big = pbw(pngTransFirst, "emery" to Build(icon = 4, resources = mapOf(2 to 100, 3 to 100, 4 to 9_000)))
        assertEquals(9_000, launcherIconSize(big, WatchType.EMERY))
    }

    @Test
    fun aHeaderWithoutAnIconMeansNoneWhateverAppinfoSays() {
        val pbw = pbw(pngTransFirst, "emery" to Build(icon = 0, resources = mapOf(2 to 9_000, 4 to 9_000)))
        assertNull(launcherIconSize(pbw, WatchType.EMERY))
    }

    @Test
    fun theBuildIsTheOneTheInstallPicksNotAppinfoTargetPlatforms() {
        // targetPlatforms says chalk only, yet the pbw ships a basalt build an emery watch runs.
        val pbw = pbw(
            pngTransFirst, targetPlatforms = """["chalk"]""",
            builds = arrayOf(
                "basalt" to Build(icon = 3, resources = mapOf(3 to 9_000)),
                "chalk" to Build(icon = 3, resources = mapOf(3 to 200)),
            ),
        )
        assertEquals(9_000, launcherIconSize(pbw, WatchType.EMERY))
        assertEquals(200, launcherIconSize(pbw, WatchType.CHALK))
    }

    @Test
    fun theGuiIconIsTheHeaderOneToo() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val cache = File(dir, "config/pbw-cache").apply { mkdirs() }
        pbw(
            pngTransFirst, file = File(cache, "${UUID}_1.0.pbw"),
            builds = arrayOf("basalt" to Build(icon = 4, resources = mapOf(2 to 50, 3 to 50), bytes = mapOf(4 to png))),
        )
        val path = assertNotNull(AppIconExtractor(File(dir, "config")).iconPngPath(UUID))
        assertContentEquals(png, File(path).readBytes())
    }

    private class Build(val icon: Int, val resources: Map<Int, Int>, val bytes: Map<Int, ByteArray> = emptyMap())

    private fun pbw(media: String, vararg builds: Pair<String, Build>) = pbw(media, builds = builds)

    private fun pbw(
        media: String,
        targetPlatforms: String? = null,
        file: File = File(dir, "app.pbw"),
        builds: Array<out Pair<String, Build>>,
    ): File {
        val platforms = targetPlatforms?.let { """"targetPlatforms": $it,""" } ?: ""
        ZipOutputStream(file.outputStream()).use { zip ->
            fun put(name: String, data: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(data) }
            put("appinfo.json", """{"uuid": "$UUID", "shortName": "t", "versionLabel": "1.0", $platforms
                "resources": {"media": $media}}""".toByteArray())
            for ((platform, build) in builds) {
                val pack = pbpack(build.resources.mapValues { (_, n) -> ByteArray(n) { 7 } } + build.bytes)
                put("$platform/manifest.json", manifest(pack.size).toByteArray())
                put("$platform/pebble-app.bin", header(build.icon))
                put("$platform/app_resources.pbpack", pack)
            }
        }
        return file
    }

    private fun manifest(packSize: Int) = """{"manifestVersion": 2, "generatedBy": "t", "generatedAt": 0,
        "debug": {}, "type": "application",
        "application": {"timestamp": 0, "crc": 0, "name": "pebble-app.bin", "size": 120},
        "resources": {"timestamp": 0, "crc": 0, "name": "app_resources.pbpack", "size": $packSize}}"""

    /** A 120-byte `PBLAPP` header; the icon's resource id is the little-endian u32 at 88. */
    private fun header(icon: Int): ByteArray = ByteBuffer.allocate(120).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("PBLAPP".toByteArray()); put(0); put(0)
        putInt(88, icon)
    }.array()

    /** A pbpack: the 12-byte header, 16-byte TOC entries `id, offset, length, crc`, data from 0x100C. */
    private fun pbpack(resources: Map<Int, ByteArray>): ByteArray {
        val data = ByteArrayOutputStream()
        val toc = ByteBuffer.allocate(0x100C).order(ByteOrder.LITTLE_ENDIAN).putInt(resources.size).putInt(0).putInt(0)
        for ((id, bytes) in resources.toSortedMap()) {
            toc.putInt(id).putInt(data.size()).putInt(bytes.size).putInt(0)
            data.write(bytes)
        }
        return toc.array() + data.toByteArray()
    }

    private companion object {
        const val UUID = "0b73b76a-cd65-4dc2-9585-aaa213320858"
    }
}
