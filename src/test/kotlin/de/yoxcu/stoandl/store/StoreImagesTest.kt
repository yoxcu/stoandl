package de.yoxcu.stoandl.store

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Base64
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The picture proxy: only a chosen store's picture hosts, only real pictures, a bounded memory cache. */
class StoreImagesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_000_000L
    private val requests = Collections.synchronizedList(ArrayList<String>())
    private var answer: (String) -> ByteArray? = { PNG }
    private var gate: CompletableDeferred<Unit>? = null

    private val transport = object : StoreTransport {
        override suspend fun getJson(source: StoreSource, url: String) = error("not used")
        override suspend fun postJson(source: StoreSource, kind: StoreHosts.Kind, url: String, headers: Map<String, String>, body: String) = error("not used")
        override suspend fun download(source: StoreSource, url: String, out: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit) = error("not used")
        override suspend fun getBytes(source: StoreSource, url: String, maxBytes: Int): ByteArray? {
            requests += "${source.id.token} $url"
            gate?.await()
            return answer(url)?.takeIf { it.size <= maxBytes }
        }
    }

    private val images = StoreImages(transport, scope, nowMs = { now }, maxCacheBytes = 4096)
    private val both = listOf(StoreSources.CORE, StoreSources.REBBLE)

    @AfterTest
    fun stop() = scope.cancel()

    private fun get(url: String, sources: List<StoreSource> = both) = runBlocking { images.get(sources, url) }

    @Test
    fun `a picture on a chosen store's host comes back as a data URI, from memory the second time`() {
        val url = "https://assets.repebble.com/144x144/a.png"
        assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(PNG), get(url))
        assertEquals(get(url), get(url))
        assertEquals(listOf("core $url"), requests)
    }

    @Test
    fun `only the chosen stores' picture hosts are asked`() {
        assertNull(get("https://assets.repebble.com/a.png", listOf(StoreSources.REBBLE)))
        assertNull(get("https://example.com/a.png"))
        assertNull(get("http://assets2.rebble.io/a.png"))
        assertEquals(emptyList(), requests)
        assertTrue(get("https://assets2.rebble.io/a.png", listOf(StoreSources.REBBLE))!!.startsWith("data:image/png"))
    }

    @Test
    fun `only PNG, JPEG, GIF and WebP pass, by their magic bytes`() {
        assertEquals("image/png", StoreImages.mimeOf(PNG))
        assertEquals("image/jpeg", StoreImages.mimeOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertEquals("image/gif", StoreImages.mimeOf("GIF89a".toByteArray()))
        assertEquals("image/webp", StoreImages.mimeOf("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray()))
        assertNull(StoreImages.mimeOf("<svg xmlns=…>".toByteArray()))
        answer = { "<html>".toByteArray() }
        assertNull(get("https://assets.repebble.com/page.png"))
    }

    @Test
    fun `a picture over 1 MiB is none`() {
        answer = { ByteArray(StoreImages.MAX_PICTURE_BYTES + 1).also { PNG.copyInto(it) } }
        assertNull(get("https://assets.repebble.com/huge.png"))
    }

    @Test
    fun `none is remembered for 10 minutes, a picture for a day`() {
        answer = { null }
        val url = "https://assets.repebble.com/gone.png"
        assertNull(get(url)); assertNull(get(url))
        assertEquals(1, requests.size)
        now += StoreImages.NONE_TTL_MS
        answer = { PNG }
        assertTrue(get(url)!!.startsWith("data:"))
        assertEquals(2, requests.size)
        now += StoreImages.TTL_MS - 1
        get(url)
        assertEquals(2, requests.size)
        now += 1
        get(url)
        assertEquals(3, requests.size)
    }

    @Test
    fun `the cache holds a bounded number of bytes, least recently used out first`() {
        // Each URI is ~ 1.4 KiB: three fit in 4 KiB.
        answer = { ByteArray(1000).also { PNG.copyInto(it) } }
        val urls = (1..4).map { "https://assets.repebble.com/$it.png" }
        urls.take(3).forEach { get(it) }
        get(urls[0])                       // used again: not the oldest any more
        get(urls[3])                       // evicts urls[1]
        assertTrue(images.cachedBytes() <= 4096)
        requests.clear()
        get(urls[0]); get(urls[2]); get(urls[3])
        assertEquals(emptyList(), requests)
        get(urls[1])
        assertEquals(1, requests.size)
    }

    @Test
    fun `one fetch in flight per picture, and clear forgets them all`() {
        val url = "https://assets.repebble.com/slow.png"
        gate = CompletableDeferred()
        val a = scope.async { images.get(both, url) }
        val b = scope.async { images.get(both, url) }
        Thread.sleep(100)
        gate!!.complete(Unit)
        runBlocking { assertEquals(a.await(), b.await()) }
        assertEquals(1, requests.size)
        images.clear()
        assertEquals(0, images.cachedBytes())
        get(url)
        assertEquals(2, requests.size)
    }

    private companion object {
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13)
    }

    @Test
    fun `the cache also holds a bounded number of answers, a none included`() {
        answer = { null }
        val urls = (0..StoreImages.MAX_ENTRIES).map { "https://assets.repebble.com/none-$it.png" }
        urls.forEach { get(it) }
        requests.clear()
        get(urls.last())
        assertEquals(emptyList(), requests, "the newest none is still remembered")
        get(urls.first())
        assertEquals(1, requests.size, "the oldest went")
    }
}
