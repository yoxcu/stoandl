package de.yoxcu.stoandl.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A captured store answer under `src/test/resources/store/` (trimmed live JSON, 2026-12-16). */
internal fun storeFixture(name: String): String =
    StoreParsingTest::class.java.getResource("/store/$name")?.readText() ?: error("no fixture store/$name")

/**
 * Based on MopMonkee47's StoreParsingTest (stoandl PR #4). The stores have two JSON dialects: the search index
 * (`compatibility` a per-board object, `list_image` a URL string) and REST (`compatibility` the same object,
 * `list_image` a size→URL map); both are normalized here. The earlier cases are kept on hand-written JSON; the
 * later ones run on both stores' captured answers.
 */
class StoreParsingTest {

    @Test
    fun `a search hit keeps the id, author, version and the boards it has builds for`() {
        val page = parseSearchResponse(ALGOLIA)
        assertEquals(2, page.total)
        assertEquals(20, page.pages)
        assertEquals(1, page.page)
        assertEquals(listOf("60803d141342ae009528070f", "6241bec931bc3600098fec19"), page.hits.map { it.id })

        val hit = page.hits.first()
        assertEquals("TicToc+", hit.title)
        assertEquals("Nikki", hit.author)
        assertEquals("watchface", hit.type)
        assertEquals(68, hit.hearts)
        assertEquals("1.3", hit.version)
        // ios/android are in compatibility too, and emery has no binary; only boards with a build count.
        assertEquals(listOf("aplite", "basalt", "chalk", "diorite"), hit.binaries)
        assertEquals("https://assets2.rebble.io/exact/144x144/60803d251342ae009528071a", hit.listImage)
    }

    @Test
    fun `an older search page with a compatibility array still parses`() {
        val hit = parseSearchResponse(
            """{"hits":[{"id":"abc","title":"Legacy",
               "compatibility":["ios","aplite","emery"]}]}"""
        ).hits.single()
        assertEquals(listOf("aplite", "emery"), hit.binaries)
    }

    @Test
    fun `a hit without a usable id is skipped instead of failing the page`() {
        val page = parseSearchResponse(
            """{"hits":[{"title":"No id"},{"id":"ddeeff","title":"Good"}],"nbHits":2}"""
        )
        assertEquals(listOf("ddeeff"), page.hits.map { it.id })
    }

    @Test
    fun `REST detail normalizes the map-shaped images, compatibility and PBW URL`() {
        val app = parseDetailResponse(DETAIL)!!
        assertEquals("60803d141342ae009528070f", app.id)
        assertEquals("TicToc+", app.title)
        assertEquals(68, app.hearts)
        assertEquals("1.3", app.version)
        assertEquals("https://storage.googleapis.com/rebble-pbws/pbw/6241bec931bc3600098fec19.pbw", app.pbwUrl)
        // 144x144 is preferred over 80x80.
        assertEquals("https://assets2.rebble.io/exact/144x144/60803d251342ae009528071a", app.listImage)
        // has_binary is the build; `supported` only says where a build runs, so diorite's build counts and chalk
        // (supported, no binary) doesn't. (The PR read `supported: false` as no build; Rebble's API computes
        // has_binary from the release's binaries and supported from the boards they run on.)
        assertEquals(listOf("aplite", "basalt", "diorite"), app.binaries)
    }

    @Test
    fun `an app with no release has no PBW and an omitted compatibility map is unknown`() {
        val app = parseDetailResponse(
            """{"data":[{"id":"abc","title":"Bare","type":"watchface"}]}"""
        )!!
        assertNull(app.pbwUrl)
        assertEquals(emptyList(), app.binaries, "unknown, not unsupported: the pbw decides")
        assertEquals(0, app.hearts)
    }

    @Test
    fun `a detail response with no data is a missing app`() {
        assertNull(parseDetailResponse("""{"data":[]}"""))
        assertNull(parseDetailResponse(storeFixture("rebble-empty.json")))
    }

    @Test
    fun `store type accepts the CLI spellings and rejects junk`() {
        assertEquals(StoreItemType.FACES, StoreItemType.parse("watchface"))
        assertEquals(StoreItemType.FACES, StoreItemType.parse("Faces"))
        assertEquals(StoreItemType.APPS, StoreItemType.parse("apps"))
        assertNull(StoreItemType.parse("bogus"))
    }

    // ---- both stores' captured answers -------------------------------------------------------------

    @Test
    fun `Core's detail carries the new fields`() {
        val app = parseDetailResponse(storeFixture("core-detail.json"), "emery")!!
        assertEquals("31cfe29ecd814df4b5ca8bb4", app.id)
        assertEquals("770c45ec-5c7d-4198-8334-d261ec515ffb", app.uuid)
        assertEquals("Quartz by Dalpek", app.title)
        assertEquals("1.81", app.version)
        assertEquals("814d4100282948f3bb239329", app.releaseId)
        assertEquals("55023b8faab67cd8c7000049", app.developerId)
        assertEquals(42, app.iconResourceId)
        assertEquals(listOf("emery", "gabbro"), app.binaries, "hardware_platforms' names")
        assertEquals(listOf("configurable", "health", "location"), app.capabilities)
        assertEquals(emptyList(), app.companions)
        assertEquals("https://appstore-api.repebble.com/api/assets/pbw/31cfe29ecd814df4b5ca8bb4/1.81/d6d7a5e5-385a-492f-8a57-6c3f891ec41e.pbw", app.pbwUrl)
        assertEquals("https://apps.repebble.com/31cfe29ecd814df4b5ca8bb4", app.shareLink)
        assertEquals(2, app.screenshots.size)
        assertTrue(app.screenshots.all { it.startsWith("https://assets.repebble.com/screenshots/") })
        assertTrue(app.releaseNotes!!.startsWith("New LCD-inspired face colors"))
        assertNull(app.sourceCode)
        assertEquals("31cfe29ecd814df4b5ca8bb4", app.raw["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Rebble's detail carries the new fields`() {
        val app = parseDetailResponse(storeFixture("rebble-detail.json"))!!
        assertEquals("52a207a0a38509f36600003c", app.id)
        assertEquals("Clipped", app.title)
        assertEquals("3.2", app.version)
        assertEquals("5736de18b0b8780ea4000008", app.releaseId)
        assertEquals(1, app.iconResourceId)
        assertEquals(listOf("aplite", "basalt", "chalk"), app.binaries)
        assertEquals("https://storage.googleapis.com/rebble-pbws/pbw/5736de18b0b8780ea4000008.pbw", app.pbwUrl)
        assertEquals("https://github.com/Jnmattern/Clipped_2.0", app.sourceCode)
        assertEquals("https://apps.rebble.io/application/52a207a0a38509f36600003c", app.shareLink)
        assertEquals(listOf("https://assets2.rebble.io/exact/144x168/L91W5NXTCKaDirw4KtQA"), app.screenshots)
        assertEquals("Added option for BT Alerts", app.releaseNotes)
        assertEquals("Faces", app.category)
    }

    @Test
    fun `the same app differs between the stores`() {
        val core = parseDetailResponse(storeFixture("core-clipped.json"))!!
        val rebble = parseDetailResponse(storeFixture("rebble-detail.json"))!!
        assertEquals(core.uuid, rebble.uuid)
        assertEquals(core.version, rebble.version)
        assertEquals(setOf("aplite", "basalt", "chalk", "diorite", "emery", "flint", "gabbro"), core.binaries.toSet())
        assertEquals(listOf("aplite", "basalt", "chalk"), rebble.binaries)
    }

    @Test
    fun `both stores' search pages parse, Core's full hits too`() {
        // Core ignores attributesToRetrieve: its hits carry everything and still parse.
        val core = parseSearchResponse(storeFixture("core-search.json"))
        assertEquals(1407, core.total)
        assertEquals(704, core.pages)
        val weatherPlus = core.hits.first()
        assertEquals("543448c932035c992b000019", weatherPlus.id)
        assertEquals("1.4", weatherPlus.version)
        assertEquals(listOf("aplite"), weatherPlus.binaries, "has_binary false for the boards it only runs on")
        assertEquals("https://assets.repebble.com/icons/543448c932035c992b000019.png", weatherPlus.listImage)

        val rebble = parseSearchResponse(storeFixture("rebble-search.json"))
        assertEquals(1132, rebble.total)
        assertEquals(4, rebble.hits.size)
        assertEquals(weatherPlus.uuid, rebble.hits.first().uuid)
        assertEquals(listOf("aplite", "basalt", "chalk"), rebble.hits[1].binaries)
    }

    @Test
    fun `Core's bulk answer is by id`() {
        val apps = parseBulkResponse(storeFixture("core-bulk.json"))
        assertEquals(setOf("31cfe29ecd814df4b5ca8bb4", "52a207a0a38509f36600003c"), apps.keys)
        assertEquals("1.81", apps["31cfe29ecd814df4b5ca8bb4"]!!.version)
    }

    @Test
    fun `binaries come from has_binary, or from supported where has_binary is absent`() {
        val hit = parseSearchResponse("""{"hits":[{"id":"a","compatibility":{
            "aplite":{"supported":true,"has_binary":false},
            "basalt":{"supported":false,"has_binary":true},
            "chalk":{"supported":true},
            "diorite":{"supported":false},
            "emery":{"supported":true,"has_binary":{}},
            "android":{"supported":true}}}]}""").hits.single()
        assertEquals(listOf("basalt", "chalk", "emery"), hit.binaries)
    }

    @Test
    fun `the search body ANDs the type with any one of the boards`() {
        fun filters(body: String) = Json.parseToJsonElement(body).jsonObject["tagFilters"]?.toString()
        val boards = listOf("emery", "basalt", "diorite", "aplite")
        assertEquals("""["watchface",["emery","basalt","diorite","aplite"]]""", filters(searchBody("w", StoreItemType.FACES, boards, 0, 20)))
        assertEquals("""["watchapp"]""", filters(searchBody("w", StoreItemType.APPS, emptyList(), 0, 20)))
        assertEquals("""[["chalk"]]""", filters(searchBody("w", null, listOf("chalk"), 0, 20)))
        assertNull(filters(searchBody("w", null, emptyList(), 0, 20)))
        val body = Json.parseToJsonElement(searchBody("weather", StoreItemType.FACES, boards, 2, 20)).jsonObject
        assertEquals("weather", body["query"]!!.jsonPrimitive.content)
        assertEquals("2", body["page"]!!.jsonPrimitive.content)
        assertEquals("20", body["hitsPerPage"]!!.jsonPrimitive.content)
        assertTrue(body["attributesToRetrieve"]!!.jsonArray.map { it.jsonPrimitive.content }.containsAll(listOf("uuid", "version", "compatibility")))
        assertEquals(mapOf("X-Algolia-Application-Id" to "7683OW76EQ", "X-Algolia-API-Key" to "252f4938082b8693a8a9fc0157d1d24f",
            "Content-Type" to "application/json"), searchHeaders(StoreSources.REBBLE))
    }

    @Test
    fun `detail URLs take only a store id and a known board`() {
        assertEquals("https://appstore-api.repebble.com/api/v1/apps/id/31cfe29ecd814df4b5ca8bb4?hardware=emery",
            detailUrl(StoreSources.CORE, "31cfe29ecd814df4b5ca8bb4", "emery"))
        assertEquals("https://appstore-api.rebble.io/api/v1/apps/id/52a207a0a38509f36600003c",
            detailUrl(StoreSources.REBBLE, "52a207a0a38509f36600003c"))
        assertFailsWith<StoreException> { detailUrl(StoreSources.REBBLE, "../../v1/locker") }
        assertFailsWith<StoreException> { detailUrl(StoreSources.REBBLE, "52A207A0A38509F36600003C") }
        assertFailsWith<StoreException> { detailUrl(StoreSources.REBBLE, "52a207a0a38509f36600003c", "pebble") }
        assertEquals("https://appstore-api.repebble.com/api/v1/apps/bulk", bulkUrl(StoreSources.CORE))
        assertEquals("""{"ids":["a","b"]}""", bulkBody(listOf("a", "b")))
    }

    private companion object {
        val ALGOLIA = """
            {
              "hits": [
                {
                  "id": "60803d141342ae009528070f",
                  "uuid": "0bcee2c3-a857-40ea-a0fb-7efd2dcc0125",
                  "title": "TicToc+",
                  "author": "Nikki",
                  "type": "watchface",
                  "category": "Faces",
                  "hearts": 68,
                  "version": "1.3",
                  "compatibility": {
                    "ios": {"supported": true},
                    "android": {"supported": true},
                    "aplite": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                    "basalt": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                    "chalk": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                    "diorite": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                    "emery": {"firmware": {"major": 3}, "has_binary": false, "supported": true}
                  },
                  "list_image": "https://assets2.rebble.io/exact/144x144/60803d251342ae009528071a"
                },
                {
                  "objectID": "6241bec931bc3600098fec19",
                  "uuid": "0bcee2c3-a857-40ea-a0fb-7efd2dcc0125",
                  "title": "Second",
                  "author": "Someone",
                  "type": "watchface",
                  "hearts": 3,
                  "compatibility": {"aplite": {"supported": true, "has_binary": true}},
                  "list_image": "https://example.invalid/second"
                }
              ],
              "nbHits": 2,
              "page": 1,
              "nbPages": 20
            }
        """.trimIndent()

        val DETAIL = """
            {
              "data": [{
                "id": "60803d141342ae009528070f",
                "uuid": "0bcee2c3-a857-40ea-a0fb-7efd2dcc0125",
                "title": "TicToc+",
                "author": "Nikki",
                "type": "watchface",
                "category": "Faces",
                "hearts": 68,
                "description": "An extension of the default watchface.",
                "compatibility": {
                  "android": {"supported": true},
                  "aplite": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                  "basalt": {"firmware": {"major": 3}, "has_binary": true, "supported": true},
                  "chalk": {"firmware": {"major": 3}, "has_binary": false, "supported": true},
                  "diorite": {"firmware": {"major": 3}, "has_binary": true, "supported": false}
                },
                "list_image": {
                  "144x144": "https://assets2.rebble.io/exact/144x144/60803d251342ae009528071a",
                  "80x80": "https://assets2.rebble.io/exact/80x80/60803d251342ae009528071a"
                },
                "latest_release": {
                  "id": "6241bec931bc3600098fec19",
                  "pbw_file": "https://storage.googleapis.com/rebble-pbws/pbw/6241bec931bc3600098fec19.pbw",
                  "published_date": "Mon, 28 Mar 2022 13:57:29 GMT",
                  "version": "1.3"
                }
              }]
            }
        """.trimIndent()
    }

    @Test
    fun `a store's web links are kept only as http(s), and its uuid only when it is one`() {
        val body = storeFixture("rebble-detail.json")
        assertNull(parseDetailResponse(body.replace("https://github.com/Jnmattern/Clipped_2.0", "file:///etc/passwd"))!!.sourceCode)
        assertNull(parseDetailResponse(body.replace("https://github.com/Jnmattern/Clipped_2.0", "smb://host/share"))!!.sourceCode)
        assertNull(parseDetailResponse(body.replace("https://github.com/Jnmattern/Clipped_2.0", "https:no-host"))!!.sourceCode)
        val site = parseDetailResponse(body.replace("\"website\": null", "\"website\": \"http://clipped.example/\""))!!
        assertEquals("http://clipped.example/", site.website)
        assertEquals("", parseDetailResponse(body.replace("4b92dabd-6f7d-462c-879b-e21ae0dd69ef", "../../../.local/x"))!!.uuid)
        assertEquals("4b92dabd-6f7d-462c-879b-e21ae0dd69ef",
            parseDetailResponse(body.replace("4b92dabd-6f7d-462c-879b-e21ae0dd69ef", "4B92DABD-6F7D-462C-879B-E21AE0DD69EF"))!!.uuid)
    }
}
