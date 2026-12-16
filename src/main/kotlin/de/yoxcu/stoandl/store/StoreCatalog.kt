package de.yoxcu.stoandl.store

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.coroutines.cancellation.CancellationException

private val log = KotlinLogging.logger {}

/** A detail lookup's outcome. */
sealed interface DetailResult {
    data class Found(val app: StoreApp) : DetailResult
    data object NotFound : DetailResult
    data class Failed(val message: String) : DetailResult
}

/** One store's hit for an app, and whether the watch runs one of its builds (null: unknown). */
data class Offer(val source: StoreSourceId, val hit: StoreHit, val fits: Boolean?)

/** One app in a merged search: the [offer] to show (and install), and the other stores' hits for it. */
data class StoreRow(val uuid: String, val offer: Offer, val also: List<Offer>)

/** A merged search page. [totals]: each source's hit count, null for a source that failed. */
data class SearchResult(
    val rows: List<StoreRow>,
    val boards: List<String>,
    val more: Boolean,
    val totals: Map<StoreSourceId, Int?>,
)

/**
 * The stores as the daemon reads them: search (several stores merged by uuid), details and the update check's
 * latest versions, all over one [StoreTransport] and cached in memory only:
 *  - a search page for 10 minutes (the last 64);
 *  - a detail for an hour, a not-found for 10 minutes, a failure for 60 s; a failed refresh keeps an answer
 *    still inside its time;
 *  - one lookup in flight per key, run in [scope], so a D-Bus caller that gives up doesn't cancel it for the next.
 * `force` skips the cache (an install wants the store's answer now). [clear] empties it all (the store turned off).
 *
 * Paging (from MopMonkee47's catalog, stoandl PR #4): `offset / limit` is the same search page in each store.
 */
class StoreCatalog(
    private val transport: StoreTransport,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The pause between two per-id lookups of the update check that reached the network. */
    private val perIdGapMs: Long = 500,
) {
    private data class SearchKey(val source: StoreSourceId, val query: String, val type: StoreItemType?,
                                 val boards: List<String>, val page: Int, val hitsPerPage: Int)
    private data class DetailKey(val source: StoreSourceId, val id: String, val board: String?)
    private class Timed<T>(val at: Long, val value: T)

    private val lock = Any()
    private val searches = lru<SearchKey, Timed<StoreSearchPage>>(MAX_SEARCHES)
    private val details = lru<DetailKey, Timed<DetailResult>>(MAX_DETAILS)
    /** The hits searches returned, by lowercased uuid: a detail's "also in" without a request. */
    private val seen = lru<String, MutableMap<StoreSourceId, StoreHit>>(MAX_SEEN)
    private val inflight = HashMap<Any, Deferred<Result<Any?>>>()

    /**
     * Search [sources] (in `store.sources` order) for [query] (`""`: the stores' popular apps) among [type] (null:
     * both) for [boards] (empty: any), the rows' fits judged for [fitsFor]. Rows are interleaved round robin in
     * source order; a hit whose uuid is already in a row joins it, and a row's offer is the first store's hit the
     * watch runs, else the first unknown, else the first. A store that fails is left out (`totals` null); all
     * failing throws [StoreException].
     */
    suspend fun search(
        sources: List<StoreSource>, query: String, type: StoreItemType?, boards: List<String>,
        fitsFor: WatchType?, offset: Int, limit: Int, force: Boolean = false,
    ): SearchResult {
        val size = limit.coerceIn(1, MAX_LIMIT)
        if (offset < 0 || offset % size != 0) throw StoreException("offset must be a multiple of limit")
        val page = offset / size
        val q = query.trim().take(MAX_QUERY)
        val results: List<Pair<StoreSource, Result<StoreSearchPage>>> = coroutineScope {
            sources.map { s -> s to async { catching { searchOne(s, SearchKey(s.id, q, type, boards, page, size), force) } } }
                .map { (s, d) -> s to d.await() }
        }
        val failed = results.filter { it.second.isFailure }
        if (sources.isNotEmpty() && failed.size == sources.size) {
            val (only, why) = failed.singleOrNull()?.let { it.first to it.second.exceptionOrNull()?.message } ?: (null to null)
            throw StoreException(when {
                only == null || why == null -> titles(sources) + " didn't answer"
                why.startsWith(only.title) -> why
                else -> "${only.title} didn't answer: $why"
            })
        }
        val pages = results.mapNotNull { (s, r) -> r.getOrNull()?.let { s.id to it } }
        synchronized(lock) {
            pages.forEach { (src, p) -> p.hits.forEach { h -> if (h.uuid.isNotEmpty()) seen.getOrPut(h.uuid.lowercase()) { HashMap() }[src] = h } }
        }
        return SearchResult(
            rows = merge(pages, fitsFor),
            boards = boards,
            more = pages.any { (_, p) -> p.page < p.pages - 1 },
            totals = results.associate { (s, r) -> s.id to r.getOrNull()?.total },
        )
    }

    /** [id]'s detail in [source], for [board]'s builds and screenshots (null: no hint). */
    suspend fun details(source: StoreSource, id: String, board: WatchType?, force: Boolean = false): DetailResult =
        detailsCounted(source, id, board, force).first

    /**
     * The latest record of each of [ids] in [source] (null: the store doesn't have it), for the update check: Core
     * in bulk (100 ids a request), Rebble one id at a time, [perIdGapMs] apart (a cached detail costs nothing). At
     * most 300 ids. Throws [StoreException] when the store doesn't answer.
     */
    suspend fun latest(source: StoreSource, ids: List<String>): Map<String, StoreApp?> {
        val wanted = ids.map { it.lowercase() }.filter(::isStoreId).distinct().take(MAX_LATEST)
        val out = LinkedHashMap<String, StoreApp?>()
        if (source.bulk) {
            wanted.chunked(BULK_CHUNK).forEach { chunk ->
                val r = transport.postJson(source, StoreHosts.Kind.REST, bulkUrl(source), mapOf("Content-Type" to "application/json"), bulkBody(chunk))
                if (r.status !in 200..299) throw StoreException("${source.title} answered HTTP ${r.status}")
                val found = runCatching { parseBulkResponse(r.body) }.getOrElse { throw StoreException("${source.title} sent an unreadable answer") }
                chunk.forEach { out[it] = found[it] }
            }
        } else {
            var lastFromNetwork = false
            wanted.forEach { id ->
                if (lastFromNetwork && perIdGapMs > 0) delay(perIdGapMs)
                val (result, fromNetwork) = detailsCounted(source, id, null, force = false)
                lastFromNetwork = fromNetwork
                out[id] = when (result) {
                    is DetailResult.Found -> result.app
                    DetailResult.NotFound -> null
                    is DetailResult.Failed -> throw StoreException(result.message)
                }
            }
        }
        return out
    }

    /** The hits searches have seen for [uuid], by store; no request. */
    fun seenHits(uuid: String): Map<StoreSourceId, StoreHit> = synchronized(lock) { seen[uuid.lowercase()]?.toMap().orEmpty() }

    /** Forget everything cached (the store was turned off or a store removed). Lookups in flight finish. */
    fun clear() = synchronized(lock) {
        searches.clear()
        details.clear()
        seen.clear()
    }

    // ---- internals ----------------------------------------------------------------------------------

    private suspend fun searchOne(source: StoreSource, key: SearchKey, force: Boolean): StoreSearchPage {
        if (!force) synchronized(lock) { searches[key]?.takeIf { nowMs() - it.at < SEARCH_TTL_MS }?.value }?.let {
            log.debug { "Store: search ${source.id.token} \"${key.query}\" page ${key.page} from the cache" }
            return it
        }
        return shared(key) {
            log.info {
                "Store: search ${source.id.token} \"${key.query}\" ${key.type?.wire ?: "any"} " +
                    "[${key.boards.joinToString(",")}] page ${key.page}"
            }
            val r = transport.postJson(source, StoreHosts.Kind.SEARCH, source.searchUrl, searchHeaders(source),
                searchBody(key.query, key.type, key.boards, key.page, key.hitsPerPage))
            if (r.status !in 200..299) throw StoreException("${source.title} answered HTTP ${r.status}")
            val page = runCatching { parseSearchResponse(r.body) }
                .getOrElse { throw StoreException("${source.title} sent an unreadable answer") }
            synchronized(lock) { searches[key] = Timed(nowMs(), page) }
            page
        }
    }

    /** The detail, and whether it took a request. */
    private suspend fun detailsCounted(source: StoreSource, id: String, board: WatchType?, force: Boolean): Pair<DetailResult, Boolean> {
        val url = detailUrl(source, id.lowercase(), board?.codename)
        val key = DetailKey(source.id, id.lowercase(), board?.codename)
        if (!force) synchronized(lock) { details[key]?.takeIf { fresh(it) }?.value }?.let { return it to false }
        val result = shared(key) {
            val fetched = fetchDetail(source, url, board)
            synchronized(lock) {
                val kept = details[key]?.takeIf { it.value !is DetailResult.Failed && fresh(it) }
                if (fetched is DetailResult.Failed && kept != null) {
                    log.debug { "Store: keeping ${source.id.token}:$id's answer after a failed refresh (${fetched.message})" }
                    kept.value
                } else {
                    details[key] = Timed(nowMs(), fetched)
                    fetched
                }
            }
        }
        return result to true
    }

    private suspend fun fetchDetail(source: StoreSource, url: String, board: WatchType?): DetailResult {
        val r = try {
            transport.getJson(source, url)
        } catch (e: StoreException) {
            return DetailResult.Failed(e.message ?: "${source.title} didn't answer")
        }
        return when (r.status) {
            200 -> runCatching { parseDetailResponse(r.body, board?.codename) }
                .fold({ it?.let(DetailResult::Found) ?: DetailResult.NotFound }, { DetailResult.Failed("${source.title} sent an unreadable answer") })
            404 -> DetailResult.NotFound // Core's not-found (Rebble answers 200 with no data)
            else -> DetailResult.Failed("${source.title} answered HTTP ${r.status}")
        }
    }

    private fun fresh(t: Timed<DetailResult>): Boolean = nowMs() - t.at < when (t.value) {
        is DetailResult.Found -> DETAIL_TTL_MS
        DetailResult.NotFound -> NOT_FOUND_TTL_MS
        is DetailResult.Failed -> FAILED_TTL_MS
    }

    /** Run [block] once per [key] at a time in [scope]: a second caller awaits the first's answer. */
    private suspend fun <T> shared(key: Any, block: suspend () -> T): T {
        val deferred = synchronized(lock) {
            inflight[key] ?: scope.async { catching<Any?> { block() } }.also { d ->
                inflight[key] = d
                d.invokeOnCompletion { synchronized(lock) { if (inflight[key] === d) inflight.remove(key) } }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return deferred.await().getOrThrow() as T
    }

    private fun merge(pages: List<Pair<StoreSourceId, StoreSearchPage>>, fitsFor: WatchType?): List<StoreRow> {
        val order = pages.map { it.first }
        val rows = LinkedHashMap<String, MutableList<Offer>>()
        val longest = pages.maxOfOrNull { it.second.hits.size } ?: 0
        for (i in 0 until longest) {
            pages.forEach { (src, p) ->
                val hit = p.hits.getOrNull(i) ?: return@forEach
                val key = hit.uuid.lowercase().ifEmpty { "${src.token}:${hit.id}" }
                rows.getOrPut(key) { ArrayList() } += Offer(src, hit, StoreCompat.fits(fitsFor, hit.binaries))
            }
        }
        return rows.map { (key, offers) ->
            val sorted = offers.sortedBy { order.indexOf(it.source) }.distinctBy { it.source }
            val offer = sorted.firstOrNull { it.fits == true } ?: sorted.firstOrNull { it.fits == null } ?: sorted.first()
            StoreRow(uuid = if (':' in key) "" else key, offer = offer, also = sorted - offer)
        }
    }

    private companion object {
        const val MAX_LIMIT = 50
        const val MAX_QUERY = 100
        const val MAX_SEARCHES = 64
        const val MAX_DETAILS = 512
        const val MAX_SEEN = 2000
        const val MAX_LATEST = 300
        const val BULK_CHUNK = 100
        const val SEARCH_TTL_MS = 10 * 60_000L
        const val DETAIL_TTL_MS = 60 * 60_000L
        const val NOT_FOUND_TTL_MS = 10 * 60_000L
        const val FAILED_TTL_MS = 60_000L

        fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }

        fun titles(sources: List<StoreSource>): String = sources.map { it.title }.let {
            if (it.size <= 1) it.joinToString() else it.dropLast(1).joinToString(", ") + " and " + it.last()
        }

        /** [block]'s value or its failure; a cancellation stays one. */
        suspend fun <T> catching(block: suspend () -> T): Result<T> = try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
