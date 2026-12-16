package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.BuildInfo
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.util.zip.GZIPInputStream
import kotlin.coroutines.cancellation.CancellationException

private val log = KotlinLogging.logger {}

/** An answer's HTTP [status] and its decoded [body]. */
data class HttpResult(val status: Int, val body: String)

/**
 * The store's only way out. Every call checks [StoreHosts.allowed] for its kind before it dials, and throws
 * [StoreException] (or answers null, for a picture) otherwise; redirects are never followed but by [download],
 * hop by hop. A fake stands in for it in tests.
 */
interface StoreTransport {
    /** A REST GET. */
    suspend fun getJson(source: StoreSource, url: String): HttpResult

    /** A search ([StoreHosts.Kind.SEARCH]) or Core's bulk lookup ([StoreHosts.Kind.REST]). */
    suspend fun postJson(source: StoreSource, kind: StoreHosts.Kind, url: String, headers: Map<String, String>, body: String): HttpResult

    /** A picture's bytes; null for a refused host, a redirect, an HTTP error, a failure or more than [maxBytes]. */
    suspend fun getBytes(source: StoreSource, url: String, maxBytes: Int): ByteArray?

    /** Download a .pbw to [out] (written as `<out>.part`, then moved), following at most 3 redirect hops, each
     *  checked; refused past [maxBytes]. [onProgress] gets the bytes read and the declared size. Throws
     *  [StoreException]; [out] doesn't exist after a failure. */
    suspend fun download(source: StoreSource, url: String, out: File, maxBytes: Long, onProgress: (read: Long, total: Long?) -> Unit)
}

/**
 * [StoreTransport] on its own `java.net.http` client: no redirects followed (the firmware client follows them, so
 * it isn't shared), 10 s to connect, 20 s for an answer's headers (2 min for a download's) and 30 s more for a
 * JSON answer's or a picture's body; gzip asked for and decoded on JSON, which is refused past [MAX_JSON_BYTES]
 * (compressed or not). Body reads are interruptible, so a cancelled caller (a download's task limit) never waits
 * on a stalled host. Built lazily: nothing may build an `HttpClient` before `main()` sets the keep-alive property.
 * [allowLoopbackHttp] is for tests only (a store row on `http://127.0.0.1:<port>`).
 */
class StoreHttp internal constructor(private val allowLoopbackHttp: Boolean) : StoreTransport {
    constructor() : this(false)

    private val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build()
    }

    private val userAgent = "stoandl-store/${BuildInfo.version}"

    private fun check(source: StoreSource, kind: StoreHosts.Kind, url: String, hop: Boolean = false) {
        if (!StoreHosts.allowed(source, kind, url, hop, allowLoopbackHttp)) {
            log.warn { "Store: refused $kind request to ${describe(url)} (not ${source.id.token}'s)" }
            throw StoreException("${hostOf(url)} isn't an allowed host for ${source.title}")
        }
    }

    override suspend fun getJson(source: StoreSource, url: String): HttpResult {
        check(source, StoreHosts.Kind.REST, url)
        log.info { "Store: GET ${describe(url)}" }
        val req = request(url, Duration.ofSeconds(20), gzip = true).header("Accept", "application/json").GET().build()
        return text(source, req)
    }

    override suspend fun postJson(
        source: StoreSource, kind: StoreHosts.Kind, url: String, headers: Map<String, String>, body: String,
    ): HttpResult {
        check(source, kind, url)
        if (kind == StoreHosts.Kind.REST) log.info { "Store: POST ${describe(url)}" }
        val req = request(url, Duration.ofSeconds(20), gzip = true).header("Accept", "application/json")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        return text(source, req)
    }

    override suspend fun getBytes(source: StoreSource, url: String, maxBytes: Int): ByteArray? {
        if (!StoreHosts.allowed(source, StoreHosts.Kind.IMAGE, url, loopbackHttp = allowLoopbackHttp)) {
            log.warn { "Store: refused picture $url (not ${source.id.token}'s)" }
            return null
        }
        log.debug { "Store: GET ${describe(url)}" }
        val resp = try {
            client.sendAsync(request(url, Duration.ofSeconds(20)).GET().build(), BodyHandlers.ofInputStream()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Store: picture $url failed: ${e.message ?: e::class.simpleName}" }
            return null
        }
        return resp.body().use { body ->
            if (resp.statusCode() != 200) {
                log.warn { "Store: picture $url answered HTTP ${resp.statusCode()}" }
                return@use null
            }
            try {
                readBody(body) { it.readNBytes(maxBytes + 1) }.takeIf { it.size <= maxBytes }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn { "Store: picture $url failed: ${e.message ?: e::class.simpleName}" }
                null
            }
        }
    }

    override suspend fun download(
        source: StoreSource, url: String, out: File, maxBytes: Long, onProgress: (read: Long, total: Long?) -> Unit,
    ) {
        val part = File(out.path + ".part")
        try {
            var current = url
            var hop = 0
            while (true) {
                if (!StoreHosts.allowed(source, StoreHosts.Kind.PBW, current, hop > 0, allowLoopbackHttp)) {
                    log.warn { "Store: refused download hop $hop to ${describe(current)}" }
                    throw StoreException(
                        if (hop == 0) "${hostOf(current)} isn't an allowed host for ${source.title}"
                        else "${source.title} sent the download to ${hostOf(current)}, which isn't allowed"
                    )
                }
                log.info { "Store: GET ${describe(current)}" }
                val resp = try {
                    client.sendAsync(request(current, Duration.ofMinutes(2)).GET().build(), BodyHandlers.ofInputStream()).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Store: download from ${hostOf(current)} failed: ${e.message ?: e::class.simpleName}" }
                    throw StoreException("Couldn't download from ${source.title}: ${e.message ?: e::class.simpleName}")
                }
                val status = resp.statusCode()
                if (status in REDIRECTS) {
                    val location = resp.headers().firstValue("Location").orElse(null)
                    resp.body().close()
                    if (location == null) throw StoreException("${source.title} answered HTTP $status without a location")
                    if (++hop > MAX_HOPS) throw StoreException("${source.title} redirected the download more than $MAX_HOPS times")
                    current = runCatching { URI(current).resolve(location).toString() }.getOrElse {
                        throw StoreException("${source.title} sent the download to an unreadable link")
                    }
                    continue
                }
                resp.body().use { body ->
                    if (status !in 200..299) {
                        log.warn { "Store: download from ${hostOf(current)} answered HTTP $status" }
                        throw StoreException("${source.title} answered HTTP $status for the download")
                    }
                    val declared = resp.headers().firstValueAsLong("Content-Length").let { if (it.isPresent) it.asLong else null }
                    if (declared != null && declared > maxBytes) throw tooLarge(declared, maxBytes)
                    try {
                        copyCapped(body, part, maxBytes, declared, onProgress)
                    } catch (e: IOException) {
                        log.warn { "Store: download from ${hostOf(current)} broke off: ${e.message ?: e::class.simpleName}" }
                        throw StoreException("The download from ${source.title} broke off: ${e.message ?: e::class.simpleName}")
                    }
                }
                Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                return
            }
        } finally {
            part.delete()
        }
    }

    /** No deadline of its own: a download runs under its task's limit, whose cancellation interrupts the read. */
    private suspend fun copyCapped(body: InputStream, part: File, maxBytes: Long, declared: Long?, onProgress: (Long, Long?) -> Unit) =
        interruptible {
            part.parentFile?.mkdirs()
            part.outputStream().use { sink ->
                val buf = ByteArray(CHUNK)
                var total = 0L
                while (true) {
                    val n = body.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw tooLarge(total, maxBytes)
                    sink.write(buf, 0, n)
                    onProgress(total, declared)
                }
            }
        }

    /** A JSON answer, its status left to the caller to judge (Core's 404 is its not-found). */
    private suspend fun text(source: StoreSource, req: HttpRequest): HttpResult {
        val where = describe(req.uri().toString())
        val resp: HttpResponse<InputStream> = try {
            client.sendAsync(req, BodyHandlers.ofInputStream()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn { "Store: ${req.method()} $where failed: ${e.message ?: e::class.simpleName}" }
            throw StoreException("${source.title} didn't answer: ${e.message ?: e::class.simpleName}")
        }
        val encoding = resp.headers().firstValue("Content-Encoding").orElse(null)
        val body = resp.body().use { stream ->
            try {
                val raw = readBody(stream) { it.readNBytes(MAX_JSON_BYTES + 1) }
                if (raw.size > MAX_JSON_BYTES) throw IOException("over ${MAX_JSON_BYTES / (1024 * 1024)} MB")
                decodeJson(raw, encoding)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn { "Store: ${req.method()} $where: unreadable answer (${e.message ?: e::class.simpleName})" }
                throw StoreException("${source.title} sent an unreadable answer: ${e.message ?: e::class.simpleName}")
            }
        }
        val status = resp.statusCode()
        if (status !in 200..299) {
            if (status == 404) log.debug { "Store: $where answered HTTP 404" } else log.warn { "Store: $where answered HTTP $status" }
        }
        return HttpResult(status, body)
    }

    /** [read] a body on an IO thread, interrupted (so the read throws) when the caller is cancelled or after
     *  [BODY_TIMEOUT_MS]; a timeout is an [IOException]. */
    private suspend fun <T> readBody(body: InputStream, read: (InputStream) -> T): T {
        // withTimeoutOrNull: only its own deadline ends in null; a cancelled caller stays cancelled.
        val box = withTimeoutOrNull(BODY_TIMEOUT_MS) { interruptible { listOf(read(body)) } }
            ?: throw IOException("the answer took over ${BODY_TIMEOUT_MS / 1000} s")
        return box.single()
    }

    /** [block] on an IO thread, interrupted when the caller is cancelled. The JDK's body stream answers an
     *  interrupt with an [IOException], which is the cancellation then, not a failure. */
    private suspend fun <T> interruptible(block: () -> T): T = try {
        runInterruptible(Dispatchers.IO, block)
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        throw e
    }

    /** [gzip]: JSON only; a picture or a .pbw is taken as the host stores it. */
    private fun request(url: String, timeout: Duration, gzip: Boolean = false): HttpRequest.Builder =
        HttpRequest.newBuilder(URI.create(url))
            .header("User-Agent", userAgent)
            .apply { if (gzip) header("Accept-Encoding", "gzip") }
            .timeout(timeout)

    private fun tooLarge(bytes: Long, max: Long) =
        StoreException("The app is ${bytes / (1024 * 1024)} MB, over the ${max / (1024 * 1024)} MB limit")

    internal companion object {
        /** The largest JSON answer read, compressed or decoded (a search page or detail is a few dozen KB). */
        const val MAX_JSON_BYTES = 8 * 1024 * 1024
        const val BODY_TIMEOUT_MS = 30_000L
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val MAX_HOPS = 3
        const val CHUNK = 64 * 1024

        fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url

        /** `host/path`, the query left out (a presigned link's query is a credential). */
        fun describe(url: String): String = runCatching { URI(url).let { "${it.host}${it.rawPath}" } }.getOrDefault(url)

        /** A JSON body by its `Content-Encoding` (only gzip is ever asked for) as UTF-8; a gzip body that
         *  inflates past [MAX_JSON_BYTES] throws [IOException]. */
        fun decodeJson(raw: ByteArray, encoding: String?): String {
            val bytes = when (encoding?.trim()?.lowercase()) {
                null, "", "identity" -> raw
                "gzip", "x-gzip" -> GZIPInputStream(ByteArrayInputStream(raw)).use { it.readNBytes(MAX_JSON_BYTES + 1) }
                    .also { if (it.size > MAX_JSON_BYTES) throw IOException("over ${MAX_JSON_BYTES / (1024 * 1024)} MB unpacked") }
                else -> throw IOException("Unsupported Content-Encoding: $encoding")
            }
            return bytes.decodeToString()
        }
    }
}
