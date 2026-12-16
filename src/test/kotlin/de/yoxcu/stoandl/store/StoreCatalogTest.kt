package de.yoxcu.stoandl.store

import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A transport answering from fixtures, counting requests; [fail] makes a store's requests throw. */
internal class FakeStoreTransport : StoreTransport {
    val requests = ArrayList<String>()
    val count = AtomicInteger()
    var fail: Set<StoreSourceId> = emptySet()
    var gate: CompletableDeferred<Unit>? = null
    var search: (StoreSource, String) -> HttpResult = { s, _ ->
        HttpResult(200, storeFixture(if (s.id == StoreSourceId.CORE) "core-search.json" else "rebble-search.json"))
    }
    var detail: (StoreSource, String) -> HttpResult = { _, _ -> HttpResult(200, storeFixture("rebble-empty.json")) }
    var bulk: (StoreSource, String) -> HttpResult = { _, _ -> HttpResult(200, storeFixture("core-bulk.json")) }
    var bytes: (StoreSource, String) -> ByteArray? = { _, _ -> error("not used") }

    private suspend fun record(source: StoreSource, what: String) {
        synchronized(requests) { requests += "${source.id.token} $what" }
        count.incrementAndGet()
        gate?.await()
        if (source.id in fail) throw StoreException("${source.title} didn't answer: connection refused")
    }

    override suspend fun getJson(source: StoreSource, url: String): HttpResult {
        record(source, "GET $url")
        return detail(source, url)
    }

    override suspend fun postJson(source: StoreSource, kind: StoreHosts.Kind, url: String, headers: Map<String, String>, body: String): HttpResult {
        record(source, "POST $kind $body")
        return if (kind == StoreHosts.Kind.SEARCH) search(source, body) else bulk(source, body)
    }

    override suspend fun getBytes(source: StoreSource, url: String, maxBytes: Int): ByteArray? {
        record(source, "PICTURE $url")
        return bytes(source, url)
    }

    override suspend fun download(source: StoreSource, url: String, out: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit) =
        error("not used")
}

class StoreCatalogTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_000_000L
    private val transport = FakeStoreTransport()
    private val catalog = StoreCatalog(transport, scope, nowMs = { now }, perIdGapMs = 0)
    private val core = StoreSources.CORE
    private val rebble = StoreSources.REBBLE
    private val boards = StoreCompat.boardsFor(WatchType.EMERY)

    @AfterTest
    fun stop() = scope.cancel()

    private fun search(sources: List<StoreSource>, query: String = "weather", offset: Int = 0, limit: Int = 20, force: Boolean = false) =
        runBlocking { catalog.search(sources, query, StoreItemType.FACES, boards, WatchType.EMERY, offset, limit, force) }

    private fun details(source: StoreSource, id: String, force: Boolean = false) =
        runBlocking { catalog.details(source, id, WatchType.EMERY, force) }

    @Test
    fun `rows interleave by store and merge by uuid, offering the first store with a build the watch runs`() {
        val r = search(listOf(core, rebble))
        // core: Weather+, Weather Land; rebble: Weather+, Weather Land, Weather (TWC), WeatherGraph.
        assertEquals(listOf("Weather+", "Weather Land", "Weather - powered by The Weather Channel"), r.rows.take(3).map { it.offer.hit.title })
        assertEquals(4, r.rows.size)
        val weatherPlus = r.rows[0]
        assertEquals(StoreSourceId.CORE, weatherPlus.offer.source, "both run on emery: the first store")
        assertEquals(true, weatherPlus.offer.fits)
        assertEquals(listOf(StoreSourceId.REBBLE), weatherPlus.also.map { it.source })
        assertEquals("606859d3-0af3-44b7-a63f-17c36e61b26a", weatherPlus.uuid)
        val land = r.rows[1]
        assertEquals(StoreSourceId.CORE, land.offer.source)
        assertEquals("5.0.3", land.offer.hit.version)
        assertEquals("4.0", land.also.single().hit.version)
        assertEquals(boards, r.boards)
        assertEquals(mapOf(StoreSourceId.CORE to 1407, StoreSourceId.REBBLE to 1132), r.totals)
        assertTrue(r.more)
    }

    @Test
    fun `the offer is the first store that fits, then unknown, then the first`() {
        // Rebble first, a Round 2 (gabbro, chalk): Weather+ has only aplite builds in both stores, Weather Land has
        // a chalk build in both.
        val r = runBlocking {
            catalog.search(listOf(rebble, core), "weather", StoreItemType.FACES, emptyList(), WatchType.GABBRO, 0, 20)
        }
        val weatherPlus = r.rows.first { it.offer.hit.title == "Weather+" }
        assertEquals(false, weatherPlus.offer.fits, "neither fits gabbro: the first store's")
        assertEquals(StoreSourceId.REBBLE, weatherPlus.offer.source)
        val land = r.rows.first { it.offer.hit.title == "Weather Land" }
        assertEquals(StoreSourceId.REBBLE, land.offer.source, "both fit (chalk): the first store")

        transport.search = { s, body ->
            if (s.id == StoreSourceId.REBBLE) HttpResult(200, """{"hits":[{"id":"aaaaaaaaaaaaaaaaaaaaaaaa","uuid":"AAAAAAAA-0000-4000-8000-0000000000B1","title":"A",
                "compatibility":{"chalk":{"supported":true,"has_binary":true}}}],"nbHits":1,"page":0,"nbPages":1}""")
            else HttpResult(200, """{"hits":[{"id":"bbbbbbbbbbbbbbbbbbbbbbbb","uuid":"aaaaaaaa-0000-4000-8000-0000000000b1","title":"A"}],"nbHits":1,"page":0,"nbPages":1}""")
        }
        catalog.clear()
        val row = search(listOf(rebble, core), query = "a").rows.single()
        assertEquals(StoreSourceId.CORE, row.offer.source, "Rebble's has no build for emery; Core's is unknown")
        assertNull(row.offer.fits)
        assertEquals("aaaaaaaa-0000-4000-8000-0000000000b1", row.uuid, "merged case-insensitively")
    }

    @Test
    fun `a store that fails is left out, all failing is an error`() {
        transport.fail = setOf(StoreSourceId.REBBLE)
        val r = search(listOf(core, rebble))
        assertEquals(mapOf(StoreSourceId.CORE to 1407, StoreSourceId.REBBLE to null), r.totals)
        assertTrue(r.rows.all { it.offer.source == StoreSourceId.CORE && it.also.isEmpty() })

        transport.fail = setOf(StoreSourceId.CORE, StoreSourceId.REBBLE)
        catalog.clear()
        assertEquals("Pebble App Store (Core Devices) and Rebble App Store didn't answer",
            assertFailsWith<StoreException> { search(listOf(core, rebble)) }.message)
        assertEquals("Rebble App Store didn't answer: connection refused",
            assertFailsWith<StoreException> { search(listOf(rebble)) }.message)
    }

    @Test
    fun `a search page is cached for 10 minutes, force skips it`() {
        search(listOf(rebble))
        search(listOf(rebble))
        assertEquals(1, transport.count.get())
        search(listOf(rebble), force = true)
        assertEquals(2, transport.count.get())
        now += 10 * 60_000L - 1
        search(listOf(rebble))
        assertEquals(2, transport.count.get())
        now += 1
        search(listOf(rebble))
        assertEquals(3, transport.count.get())
        search(listOf(rebble), query = "other")
        assertEquals(4, transport.count.get(), "another query is another key")
    }

    @Test
    fun `the search cache keeps the last 64 pages`() {
        (0 until 65).forEach { search(listOf(rebble), query = "q$it") }
        assertEquals(65, transport.count.get())
        search(listOf(rebble), query = "q64")
        assertEquals(65, transport.count.get(), "the newest is kept")
        search(listOf(rebble), query = "q0")
        assertEquals(66, transport.count.get(), "the oldest was dropped")
    }

    @Test
    fun `paging is the same page in each store and checks the offset`() {
        search(listOf(core, rebble), offset = 40, limit = 20)
        val pages = transport.requests.map { Json.parseToJsonElement(it.substringAfter("SEARCH ")).jsonObject["page"]!!.jsonPrimitive.int }
        assertEquals(listOf(2, 2), pages)
        assertEquals("offset must be a multiple of limit", assertFailsWith<StoreException> { search(listOf(rebble), offset = 10, limit = 20) }.message)
        assertFailsWith<StoreException> { search(listOf(rebble), offset = -20, limit = 20) }
        search(listOf(rebble), offset = 0, limit = 500)
        val last = Json.parseToJsonElement(transport.requests.last().substringAfter("SEARCH ")).jsonObject
        assertEquals(50, last["hitsPerPage"]!!.jsonPrimitive.int, "the limit is at most 50")
        assertEquals("weather", last["query"]!!.jsonPrimitive.content)
        assertEquals("""["watchface",["emery","basalt","diorite","aplite"]]""", last["tagFilters"]!!.toString())
    }

    @Test
    fun `a detail is kept an hour, a not-found 10 minutes, a failure 60 s`() {
        val id = "52a207a0a38509f36600003c"
        transport.detail = { _, _ -> HttpResult(200, storeFixture("rebble-detail.json")) }
        assertIs<DetailResult.Found>(details(rebble, id))
        assertIs<DetailResult.Found>(details(rebble, id))
        assertEquals(1, transport.count.get())
        now += 60 * 60_000L
        details(rebble, id)
        assertEquals(2, transport.count.get())

        val missing = "aaaaaaaaaaaaaaaaaaaaaaaa"
        transport.detail = { _, _ -> HttpResult(200, storeFixture("rebble-empty.json")) }
        assertEquals(DetailResult.NotFound, details(rebble, missing))
        now += 10 * 60_000L - 1
        details(rebble, missing)
        assertEquals(3, transport.count.get())
        now += 1
        details(rebble, missing)
        assertEquals(4, transport.count.get())

        transport.detail = { _, _ -> HttpResult(404, storeFixture("core-notfound.json")) }
        assertEquals(DetailResult.NotFound, details(core, missing), "Core's 404")

        val broken = "bbbbbbbbbbbbbbbbbbbbbbbb"
        transport.detail = { _, _ -> HttpResult(503, "") }
        assertEquals(DetailResult.Failed("Rebble App Store answered HTTP 503"), details(rebble, broken))
        now += 59_999
        details(rebble, broken)
        assertEquals(6, transport.count.get())
        now += 1
        details(rebble, broken)
        assertEquals(7, transport.count.get())
    }

    @Test
    fun `a failed refresh keeps a fresh answer`() {
        val id = "52a207a0a38509f36600003c"
        transport.detail = { _, _ -> HttpResult(200, storeFixture("rebble-detail.json")) }
        assertIs<DetailResult.Found>(details(rebble, id))
        transport.fail = setOf(StoreSourceId.REBBLE)
        assertIs<DetailResult.Found>(details(rebble, id, force = true))
        assertEquals(2, transport.count.get())
        now += 60 * 60_000L
        assertIs<DetailResult.Failed>(details(rebble, id), "past its hour the failure shows")
    }

    @Test
    fun `two callers share one lookup in flight`() {
        val gate = CompletableDeferred<Unit>()
        transport.gate = gate
        transport.detail = { _, _ -> HttpResult(200, storeFixture("rebble-detail.json")) }
        val results = runBlocking {
            val a = async(Dispatchers.Default) { catalog.details(rebble, "52a207a0a38509f36600003c", WatchType.EMERY) }
            val b = async(Dispatchers.Default) { catalog.details(rebble, "52a207a0a38509f36600003c", WatchType.EMERY) }
            while (transport.count.get() < 1) Thread.sleep(5)
            Thread.sleep(50)
            gate.complete(Unit)
            listOf(a.await(), b.await())
        }
        assertEquals(1, transport.count.get())
        assertTrue(results.all { it is DetailResult.Found })
    }

    @Test
    fun `a lookup outlives the caller that gave up`() {
        val gate = CompletableDeferred<Unit>()
        transport.gate = gate
        transport.detail = { _, _ -> HttpResult(200, storeFixture("rebble-detail.json")) }
        runBlocking {
            val caller = async(Dispatchers.Default) { catalog.details(rebble, "52a207a0a38509f36600003c", null) }
            while (transport.count.get() < 1) Thread.sleep(5)
            caller.cancel()
        }
        gate.complete(Unit)
        // The lookup finishes in the catalog's scope and is cached: the next caller makes no request.
        var tries = 0
        while (tries++ < 100) {
            if (runBlocking { catalog.details(rebble, "52a207a0a38509f36600003c", null) } is DetailResult.Found) break
            Thread.sleep(10)
        }
        assertEquals(1, transport.count.get())
    }

    @Test
    fun `latest asks Core in bulk chunks of 100 and Rebble per id, at most 300`() {
        val ids = (0 until 350).map { "%024x".format(it) }
        runBlocking { catalog.latest(core, ids) }
        val bulks = transport.requests.filter { it.startsWith("core POST REST") }
        assertEquals(3, bulks.size, "300 ids at most, 100 a request")
        assertEquals(100, Json.parseToJsonElement(bulks.first().substringAfter("REST ")).jsonObject["ids"]!!.jsonArray.size)

        transport.requests.clear()
        val found = runBlocking { catalog.latest(core, listOf("31cfe29ecd814df4b5ca8bb4", "cccccccccccccccccccccccc")) }
        assertEquals("1.81", found["31cfe29ecd814df4b5ca8bb4"]?.version)
        assertNull(found["cccccccccccccccccccccccc"])

        transport.requests.clear()
        transport.detail = { _, url ->
            if ("52a207a0a38509f36600003c" in url) HttpResult(200, storeFixture("rebble-detail.json"))
            else HttpResult(200, storeFixture("rebble-empty.json"))
        }
        val rebbleLatest = runBlocking { catalog.latest(rebble, listOf("52a207a0a38509f36600003c", "dddddddddddddddddddddddd", "not an id")) }
        assertEquals(listOf("rebble GET", "rebble GET"), transport.requests.map { it.substringBeforeLast(" ") })
        assertEquals("3.2", rebbleLatest["52a207a0a38509f36600003c"]?.version)
        assertNull(rebbleLatest["dddddddddddddddddddddddd"])
        assertEquals(2, rebbleLatest.size)

        transport.fail = setOf(StoreSourceId.REBBLE)
        catalog.clear()
        assertFailsWith<StoreException> { runBlocking { catalog.latest(rebble, listOf("52a207a0a38509f36600003c")) } }
    }

    @Test
    fun `seen hits give a detail's other stores without a request, and clear forgets everything`() {
        search(listOf(core, rebble))
        assertEquals(setOf(StoreSourceId.CORE, StoreSourceId.REBBLE), catalog.seenHits("606859D3-0AF3-44B7-A63F-17C36E61B26A").keys)
        catalog.clear()
        assertEquals(emptyMap(), catalog.seenHits("606859d3-0af3-44b7-a63f-17c36e61b26a"))
        search(listOf(core, rebble))
        assertEquals(4, transport.count.get(), "the cache went too")
    }
}
