package de.yoxcu.stoandl.language

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The published-manifest cache. The GUI lists the catalog on every Watch details → Language, so a missed
 * cache hit is a github.com request each time, and a stale one hides a new release of translations; a failed
 * fetch must not empty the list either. Served by a local HttpServer, against a fake clock.
 */
class PublishedLanguagePacksTest {
    /** The `If-None-Match` of each request the server saw (null: none). */
    private val seen = CopyOnWriteArrayList<String?>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val dir: File = Files.createTempDirectory("stoandl-langmanifest").toFile()
    private val cacheFile = File(dir, "language-manifest.json")
    private val clock = AtomicLong(System.currentTimeMillis())

    @Volatile private var manifest = LanguagePackCatalogTest.SAMPLE_MANIFEST
    @Volatile private var down = false
    private val packDownloads = AtomicLong()

    init {
        server.createContext("/") { ex ->
            val inm = ex.requestHeaders.getFirst("If-None-Match")
            seen += inm
            try {
                val etag = "\"${manifest.hashCode()}\""
                when {
                    down -> send(ex, 503, "down".toByteArray())
                    inm == etag -> send(ex, 304, ByteArray(0))
                    else -> send(ex, 200, manifest.toByteArray(), "ETag" to etag)
                }
            } finally { ex.close() }
        }
        server.createContext("/pack.pbl") { ex ->
            packDownloads.incrementAndGet()
            try { send(ex, 200, "abc".toByteArray()) } finally { ex.close() }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    /** A source as a daemon start makes it; each test asks its own path, so the shared ETag store doesn't leak. */
    private fun source(path: String) = PublishedLanguagePacks("$base/$path/manifest.json", cacheFile, nowMs = { clock.get() })

    @Test
    fun aSecondListingInsideTheTtlAsksNothing() {
        val packs = source("ttl")
        assertEquals(listOf("de_DE", "uk_UA", "ca_ES"), packs.packs().map { it.isoLocal })
        clock.addAndGet(PublishedLanguagePacks.TTL_MS - 1)
        packs.packs()
        assertEquals(1, seen.size)
    }

    @Test
    fun anExpiredManifestIsRevalidatedWithItsEtag() {
        val packs = source("etag")
        val first = packs.packs()
        clock.addAndGet(PublishedLanguagePacks.TTL_MS)
        assertEquals(first, packs.packs(), "a 304 answers the kept manifest")
        assertEquals(listOf(null, "\"${manifest.hashCode()}\""), seen.toList())
        // A new release: the next expiry fetches it whole.
        manifest = manifest.replace("\"Ukrainian\"", "\"Ukrainian (new)\"")
        clock.addAndGet(PublishedLanguagePacks.TTL_MS)
        assertTrue(packs.packs().any { it.name == "Ukrainian (new)" })
    }

    @Test
    fun aRestartReadsTheKeptManifestUntilItExpires() {
        source("disk").packs()
        assertTrue(cacheFile.isFile)
        cacheFile.setLastModified(clock.get())
        assertEquals(3, source("disk").packs().size, "a new daemon answers from the disk copy")
        assertEquals(1, seen.size)
        clock.addAndGet(PublishedLanguagePacks.TTL_MS)
        source("disk").packs()
        assertEquals(2, seen.size, "an expired disk copy is asked for again")
    }

    @Test
    fun aFailureKeepsTheLastPacksAndIsRetriedSoon() {
        val packs = source("fail")
        val good = packs.packs()
        down = true
        clock.addAndGet(PublishedLanguagePacks.TTL_MS)
        assertEquals(good, packs.packs())
        assertEquals(good, packs.packs(), "a failure is reused briefly")
        assertEquals(2, seen.size)
        down = false
        clock.addAndGet(PublishedLanguagePacks.ERROR_TTL_MS)
        assertEquals(good, packs.packs())
        assertEquals(3, seen.size)
    }

    /** A lasting failure must not ask github.com every minute: each retry waits twice as long, up to the TTL. */
    @Test
    fun failuresInARowBackOff() {
        down = true
        val packs = source("backoff")
        packs.packs()
        var wait = PublishedLanguagePacks.ERROR_TTL_MS
        repeat(12) { n ->
            clock.addAndGet(wait - 1)
            packs.packs()
            assertEquals(n + 1, seen.size, "nothing asked before the retry")
            clock.addAndGet(1)
            packs.packs()
            assertEquals(n + 2, seen.size)
            wait = (wait * 2).coerceAtMost(PublishedLanguagePacks.TTL_MS)
        }
        assertEquals(PublishedLanguagePacks.TTL_MS, wait)
        down = false
        clock.addAndGet(wait)
        assertEquals(3, packs.packs().size)
        clock.addAndGet(PublishedLanguagePacks.ERROR_TTL_MS)
        packs.packs()
        assertEquals(14, seen.size, "a good answer stands for the TTL again")
    }

    /** A manifest that answers but isn't one this daemon reads won't parse a minute later either. */
    @Test
    fun aManifestOfAnUnknownKindWaitsTheTtl() {
        manifest = manifest.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")
        val packs = source("unknown")
        assertEquals(emptyList(), packs.packs())
        clock.addAndGet(PublishedLanguagePacks.TTL_MS - 1)
        packs.packs()
        assertEquals(1, seen.size)
        clock.addAndGet(1)
        packs.packs()
        assertEquals(2, seen.size)
    }

    @Test
    fun nothingFetchedIsNoPacks() {
        down = true
        assertEquals(emptyList(), source("none").packs())
    }

    @Test
    fun aDownloadIsCheckedAgainstTheManifest() {
        val pack = PublishedLanguagePacks.parseManifest(manifest)!!.first().copy(file = "$base/pack.pbl")
        val file = PublishedLanguagePacks.downloadVerified(pack, dir)
        assertEquals("abc", file.readText())
        assertEquals(File(dir, "${pack.isoLocal}.pbl"), file, "one file per locale, not one per install")
        assertEquals(1, packDownloads.get())
        assertEquals(file, PublishedLanguagePacks.downloadVerified(pack, dir))
        assertEquals(1, packDownloads.get(), "the kept file is still this pack: nothing downloaded")
        file.writeText("abd")
        assertEquals("abc", PublishedLanguagePacks.downloadVerified(pack, dir).readText(), "a changed file is replaced")
        assertEquals(2, packDownloads.get())
        file.delete()
        assertFailsWith<IOException> { PublishedLanguagePacks.downloadVerified(pack.copy(sha256 = "0".repeat(64)), dir) }
        assertFailsWith<IOException> { PublishedLanguagePacks.downloadVerified(pack.copy(size = 4), dir) }
        assertTrue(dir.list()!!.none { it.endsWith(".part") }, "nothing half-written is left")
    }

    /** A bundled pack with a checksum (the manifest's legacyLanguages) is checked the same way, kept under a
     *  name of its own: a published and a bundled pack of one locale never overwrite each other's file. */
    @Test
    fun aBundledPackIsCheckedUnderItsOwnName() {
        val published = PublishedLanguagePacks.parseManifest(manifest)!!.first().copy(file = "$base/pack.pbl")
        val bundled = LanguagePack(
            isoLocal = published.isoLocal, file = "$base/pack.pbl", hardware = "silk", localName = "Deutsch",
            name = "German", version = 34, id = "57be419c5fe5b7001ab59167", sha256 = LanguagePackCatalogTest.SHA, size = 3,
        )
        val community = bundled.copy(hardware = null, id = "community-de")
        val b = PublishedLanguagePacks.downloadVerified(bundled, dir)
        val p = PublishedLanguagePacks.downloadVerified(published, dir)
        val c = PublishedLanguagePacks.downloadVerified(community, dir)
        assertEquals(File(dir, "de_DE-silk-57be419c5fe5b7001ab59167.pbl"), b)
        assertEquals(File(dir, "de_DE.pbl"), p)
        assertEquals(File(dir, "de_DE-any-community-de.pbl"), c)
        assertEquals(3, packDownloads.get())
        assertEquals(b, PublishedLanguagePacks.downloadVerified(bundled, dir))
        assertEquals(3, packDownloads.get(), "each kept file still is its pack")
        // A checksum that doesn't match (a raw URL that changed under the frozen catalog) is refused, nothing kept.
        assertFailsWith<IOException> { PublishedLanguagePacks.downloadVerified(bundled.copy(hardware = "snowy_dvt", sha256 = "1".repeat(64)), dir) }
        assertTrue(!File(dir, "de_DE-snowy_dvt-57be419c5fe5b7001ab59167.pbl").exists() && dir.list()!!.none { it.endsWith(".part") })
    }

    private fun send(ex: HttpExchange, status: Int, body: ByteArray, vararg headers: Pair<String, String>) {
        headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
    }
}
