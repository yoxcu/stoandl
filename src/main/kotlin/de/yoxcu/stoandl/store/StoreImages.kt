package de.yoxcu.stoandl.store

import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Base64

private val log = KotlinLogging.logger {}

/**
 * The store's pictures (list images, screenshots) as `data:` URIs, so the GUI never contacts a store host
 * itself: fetched only when a client asks for one, only from a picture host of a store that is chosen, and
 * kept in memory only:
 *  - at most [maxCacheBytes] of pictures and [MAX_ENTRIES] answers in all (least recently used out first), each
 *    for a day;
 *  - a picture that couldn't be had (a host not allowed, a redirect, over [MAX_PICTURE_BYTES], not PNG, JPEG,
 *    GIF or WebP, an HTTP error) is remembered as none for 10 minutes;
 *  - one fetch in flight per URL, run in [scope], so a caller that gives up doesn't cancel it for the next, and
 *    at most [MAX_FETCHES] fetches at once (the rest wait their turn in [scope], holding no caller's thread).
 * [clear] empties it (the store turned off).
 */
internal class StoreImages(
    private val transport: StoreTransport,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val maxCacheBytes: Long = MAX_CACHE_BYTES,
) {
    private class Entry(val at: Long, val dataUri: String?) {
        val bytes: Int get() = dataUri?.length ?: 0
    }

    private val lock = Any()
    private val cache = LinkedHashMap<String, Entry>(64, 0.75f, true)
    private var cachedBytes = 0L
    private val inflight = HashMap<String, Deferred<String?>>()
    private val fetches = Semaphore(MAX_FETCHES)

    /** [url] as a `data:` URI, or null for none. [sources]: the chosen stores; a URL on none of their picture
     *  hosts is refused without a request. */
    suspend fun get(sources: List<StoreSource>, url: String): String? = fetch(sources, url).await()

    /** [get]'s answer as a [Deferred]: done at once from the cache or for a refused host, else the fetch (new
     *  or the one in flight for [url]). */
    fun fetch(sources: List<StoreSource>, url: String): Deferred<String?> {
        val source = sources.firstOrNull { StoreHosts.allowed(it, StoreHosts.Kind.IMAGE, url) } ?: run {
            log.debug { "Store: picture $url isn't on a chosen store's picture host" }
            return answered(null)
        }
        return synchronized(lock) {
            cache[url]?.let { e ->
                val ttl = if (e.dataUri == null) NONE_TTL_MS else TTL_MS
                if (nowMs() - e.at < ttl) return answered(e.dataUri)
                remove(url)
            }
            inflight.getOrPut(url) {
                scope.async {
                    try {
                        val bytes = fetches.withPermit { transport.getBytes(source, url, MAX_PICTURE_BYTES) }
                        val uri = bytes?.let(::dataUri)
                        if (bytes != null && uri == null) log.debug { "Store: picture $url isn't PNG, JPEG, GIF or WebP" }
                        synchronized(lock) { put(url, Entry(nowMs(), uri)) }
                        uri
                    } finally {
                        synchronized(lock) { inflight.remove(url) }
                    }
                }
            }
        }
    }

    /** (`CompletableDeferred(null)` would be the parent-job constructor, never completed.) */
    private fun answered(dataUri: String?): Deferred<String?> = CompletableDeferred<String?>().apply { complete(dataUri) }

    /** Forget every picture (the store was turned off or a store removed). Fetches in flight finish. */
    fun clear() = synchronized(lock) {
        cache.clear()
        cachedBytes = 0
    }

    /** How many bytes the cached pictures take (their `data:` URIs), for tests. */
    internal fun cachedBytes(): Long = synchronized(lock) { cachedBytes }

    private fun put(url: String, e: Entry) {
        remove(url)
        if (e.bytes > maxCacheBytes) return
        cache[url] = e
        cachedBytes += e.bytes
        val it = cache.entries.iterator()
        while ((cachedBytes > maxCacheBytes || cache.size > MAX_ENTRIES) && it.hasNext()) {
            val oldest = it.next()
            if (oldest.key == url) continue
            cachedBytes -= oldest.value.bytes
            it.remove()
        }
    }

    private fun remove(url: String) {
        cache.remove(url)?.let { cachedBytes -= it.bytes }
    }

    companion object {
        const val MAX_PICTURE_BYTES = 1024 * 1024
        const val MAX_CACHE_BYTES = 16L * 1024 * 1024
        /** Answers kept in all, a remembered none included (it takes no bytes). */
        const val MAX_ENTRIES = 512
        const val MAX_FETCHES = 4
        const val TTL_MS = 24 * 60 * 60 * 1000L
        const val NONE_TTL_MS = 10 * 60 * 1000L

        /** [bytes] as a `data:` URI by their magic bytes; null for anything but PNG, JPEG, GIF and WebP. */
        fun dataUri(bytes: ByteArray): String? {
            val mime = mimeOf(bytes) ?: return null
            return "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes)
        }

        fun mimeOf(b: ByteArray): String? {
            fun at(i: Int, vararg v: Int) = b.size >= i + v.size && v.indices.all { b[i + it] == v[it].toByte() }
            return when {
                at(0, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
                at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
                at(0, 'G'.code, 'I'.code, 'F'.code, '8'.code) -> "image/gif"
                at(0, 'R'.code, 'I'.code, 'F'.code, 'F'.code) && at(8, 'W'.code, 'E'.code, 'B'.code, 'P'.code) -> "image/webp"
                else -> null
            }
        }
    }
}
