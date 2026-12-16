package de.yoxcu.stoandl.store

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.yoxcu.stoandl.util.LOOPBACK_V4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The transport against a loopback server standing in for a store (the test-only `allowLoopbackHttp`). */
class StoreHttpTest {
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val headers = ConcurrentHashMap<String, String>()
    private var postedBody = ""
    private val server = HttpServer.create(InetSocketAddress(LOOPBACK_V4, 0), 0).apply {
        createContext("/") { ex -> handle(ex) }
        executor = Executors.newCachedThreadPool()
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val source = StoreSource(
        id = StoreSourceId.REBBLE, title = "Test Store", shortTitle = "Test Store",
        restBase = "$base/api", searchUrl = "$base/1/indexes/apps/query", searchAppId = "APP", searchKey = "KEY",
        pbwPrefixes = listOf("$base/pbw/"), pbwRedirectHosts = emptyList(), imageHosts = listOf("127.0.0.1"),
        webPrefixes = listOf("$base/web/"), bulk = false,
    )
    private val http = StoreHttp(allowLoopbackHttp = true)
    private val dir = Files.createTempDirectory("store-http").toFile()
    private val out = File(dir, "app.pbw")
    private val part = File(dir, "app.pbw.part")
    private val big = ByteArray(300 * 1024) { (it % 251).toByte() }

    /** Holds `/pbw/stall`'s body until the test ends. */
    private val stall = CountDownLatch(1)

    @AfterTest
    fun stop() {
        stall.countDown()
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun handle(ex: HttpExchange) = try {
        serve(ex)
    } catch (_: java.io.IOException) {
        ex.close() // the client hung up (a capped download)
    }

    private fun serve(ex: HttpExchange) {
        val path = ex.requestURI.path
        hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
        ex.requestHeaders.forEach { (k, v) -> headers[k.lowercase()] = v.joinToString(",") }
        when {
            path == "/api/v1/json" -> respond(ex, 200, """{"ok":true}""".toByteArray())
            path == "/api/v1/gzip" -> {
                val gz = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write("""{"zipped":true}""".toByteArray()) } }
                ex.responseHeaders.add("Content-Encoding", "gzip")
                respond(ex, 200, gz.toByteArray())
            }
            path == "/api/v1/huge" -> {
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { s -> repeat(StoreHttp.MAX_JSON_BYTES / (64 * 1024) + 1) { s.write(ByteArray(64 * 1024) { ' '.code.toByte() }) } }
                ex.close()
            }
            path == "/api/v1/bomb" -> {
                val gz = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(ByteArray(StoreHttp.MAX_JSON_BYTES + 1)) } }
                ex.responseHeaders.add("Content-Encoding", "gzip")
                respond(ex, 200, gz.toByteArray())
            }
            path == "/pbw/stall" -> {
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.write(ByteArray(1024))
                ex.responseBody.flush()
                stall.await(30, TimeUnit.SECONDS)
                ex.close()
            }
            path == "/1/indexes/apps/query" -> {
                postedBody = ex.requestBody.readBytes().decodeToString()
                respond(ex, 200, """{"hits":[]}""".toByteArray())
            }
            path == "/pbw/big" -> respond(ex, 200, big, chunked = true)
            path == "/pbw/sized" -> respond(ex, 200, big)
            path == "/pbw/missing" -> respond(ex, 404, ByteArray(0))
            path == "/pbw/hop" -> redirect(ex, "/pbw/big")
            path == "/pbw/away" -> redirect(ex, "http://localhost:${server.address.port}/pbw/evil")
            path.startsWith("/pbw/chain") -> {
                val n = path.removePrefix("/pbw/chain").toInt()
                redirect(ex, if (n < 4) "/pbw/chain${n + 1}" else "/pbw/big")
            }
            path == "/img/pic" -> respond(ex, 200, ByteArray(100) { 1 })
            path == "/img/moved" -> redirect(ex, "/img/pic")
            else -> respond(ex, 404, ByteArray(0))
        }
    }

    private fun respond(ex: HttpExchange, status: Int, body: ByteArray, chunked: Boolean = false) {
        ex.sendResponseHeaders(status, if (chunked) 0 else if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { s -> body.toList().chunked(16 * 1024).forEach { s.write(it.toByteArray()); s.flush() } }
        ex.close()
    }

    private fun redirect(ex: HttpExchange, location: String) {
        ex.responseHeaders.add("Location", location)
        ex.sendResponseHeaders(307, -1)
        ex.close()
    }

    private fun download(path: String, max: Long = 16L * 1024 * 1024, progress: MutableList<Long> = ArrayList()) =
        runBlocking { http.download(source, "$base$path", out, max) { read, _ -> progress += read } }

    @Test
    fun `a download is written whole with rising progress, and no part is left`() {
        val progress = ArrayList<Long>()
        download("/pbw/big", progress = progress)
        assertContentEquals(big, out.readBytes())
        assertFalse(part.exists())
        assertTrue(progress.zipWithNext().all { (a, b) -> b > a }, "monotonic")
        assertEquals(big.size.toLong(), progress.last())
    }

    @Test
    fun `the cap holds mid-stream without a length, and the part is gone`() {
        val e = assertFailsWith<StoreException> { download("/pbw/big", max = 100 * 1024) }
        assertTrue("over the" in e.message!!)
        assertFalse(out.exists())
        assertFalse(part.exists())
    }

    @Test
    fun `a declared length over the cap fails before the read`() {
        val progress = ArrayList<Long>()
        assertFailsWith<StoreException> { download("/pbw/sized", max = 100 * 1024, progress = progress) }
        assertEquals(emptyList(), progress)
        assertFalse(out.exists())
        assertFalse(part.exists())
    }

    @Test
    fun `an HTTP error fails the download`() {
        assertEquals("Test Store answered HTTP 404 for the download", assertFailsWith<StoreException> { download("/pbw/missing") }.message)
        assertFalse(out.exists())
    }

    @Test
    fun `a redirect to an allowed link is followed, one elsewhere refused undialled, more than 3 refused`() {
        download("/pbw/hop")
        assertContentEquals(big, out.readBytes())
        out.delete()

        val away = assertFailsWith<StoreException> { download("/pbw/away") }
        assertEquals("Test Store sent the download to localhost, which isn't allowed", away.message)
        assertNull(hits["/pbw/evil"], "never dialled")

        hits.clear()
        val chain = assertFailsWith<StoreException> { download("/pbw/chain1") }
        assertTrue("more than 3" in chain.message!!)
        assertNull(hits["/pbw/big"])
        assertFalse(out.exists())
    }

    @Test
    fun `a download outside the store's prefix is refused undialled`() {
        assertFailsWith<StoreException> { runBlocking { http.download(source, "$base/api/v1/json", out, 1000) { _, _ -> } } }
        assertNull(hits["/api/v1/json"])
    }

    @Test
    fun `JSON asks for gzip and decodes it`() {
        val r = runBlocking { http.getJson(source, "$base/api/v1/gzip") }
        assertEquals(HttpResult(200, """{"zipped":true}"""), r)
        assertEquals("gzip", headers["accept-encoding"])
        assertTrue(headers["user-agent"]!!.startsWith("stoandl-store/"))
        assertEquals(HttpResult(200, """{"ok":true}"""), runBlocking { http.getJson(source, "$base/api/v1/json") })
        assertEquals(404, runBlocking { http.getJson(source, "$base/api/v1/nothing") }.status)
    }

    @Test
    fun `a JSON answer over the cap is refused, compressed or unpacked`() {
        assertFailsWith<StoreException> { runBlocking { http.getJson(source, "$base/api/v1/huge") } }
        val bomb = assertFailsWith<StoreException> { runBlocking { http.getJson(source, "$base/api/v1/bomb") } }
        assertTrue("unpacked" in bomb.message.orEmpty(), bomb.message)
    }

    @Test
    fun `a stalled body gives way to its caller's cancellation, and no part is left`() {
        val started = System.nanoTime()
        assertNull(runBlocking { withTimeoutOrNull(1_000) { http.download(source, "$base/pbw/stall", out, 1 shl 20) { _, _ -> } } })
        assertTrue(System.nanoTime() - started < 10_000_000_000L, "the blocked read was interrupted")
        assertFalse(part.exists())
        assertFalse(out.exists())
    }

    @Test
    fun `a search POST carries its headers and body`() {
        val r = runBlocking {
            http.postJson(source, StoreHosts.Kind.SEARCH, source.searchUrl, searchHeaders(source), """{"query":"w"}""")
        }
        assertEquals(200, r.status)
        assertEquals("""{"query":"w"}""", postedBody)
        assertEquals("APP", headers["x-algolia-application-id"])
        assertEquals("KEY", headers["x-algolia-api-key"])
        assertEquals("application/json", headers["content-type"])
    }

    @Test
    fun `a request to a host the store doesn't name is refused undialled`() {
        assertFailsWith<StoreException> { runBlocking { http.getJson(source, "http://localhost:${server.address.port}/api/v1/json") } }
        assertFailsWith<StoreException> {
            runBlocking { http.postJson(source, StoreHosts.Kind.SEARCH, "$base/1/indexes/other/query", emptyMap(), "{}") }
        }
        assertNull(hits["/api/v1/json"])
        assertNull(hits["/1/indexes/other/query"])
        assertFailsWith<StoreException> { runBlocking { StoreHttp().getJson(source, "$base/api/v1/json") } }
        assertNull(hits["/api/v1/json"], "http is for tests only")
    }

    @Test
    fun `a picture comes back whole, nothing for a redirect, an error or one too big`() {
        assertEquals(100, runBlocking { http.getBytes(source, "$base/img/pic", 1000) }?.size)
        assertNull(runBlocking { http.getBytes(source, "$base/img/pic", 99) })
        assertNull(runBlocking { http.getBytes(source, "$base/img/moved", 1000) })
        assertNull(runBlocking { http.getBytes(source, "$base/img/none", 1000) })
        assertNull(runBlocking { http.getBytes(source, "http://localhost:${server.address.port}/img/pic", 1000) })
    }
}
