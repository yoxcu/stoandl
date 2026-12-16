package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.store.StoreHosts.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The source table is the whole of what the store may contact: the host checks, the fork gate's hosts and the
 *  schema's egress text all come from it, so they must agree with it and with each other. */
class StoreSourcesTest {
    private val core = StoreSources.CORE
    private val rebble = StoreSources.REBBLE

    private fun cfg(enabled: Boolean, vararg sources: StoreSourceId) =
        StoandlConfig.defaults().copy(storeEnabled = enabled, storeSources = sources.toList())

    @Test
    fun `the table has both stores, and chosen follows store_sources only while on`() {
        assertEquals(listOf(StoreSourceId.CORE, StoreSourceId.REBBLE), StoreSources.all.map { it.id })
        assertSame(rebble, StoreSources.of(StoreSourceId.REBBLE))
        assertEquals(listOf(rebble, core), StoreSources.chosen(cfg(true, StoreSourceId.REBBLE, StoreSourceId.CORE)))
        assertEquals(emptyList(), StoreSources.chosen(cfg(false, StoreSourceId.REBBLE, StoreSourceId.CORE)))
        assertEquals(emptyList(), StoreSources.chosen(cfg(true)))
        assertFalse(StoandlConfig.defaults().storeEnabled)
        assertEquals(emptyList(), StoandlConfig.defaults().storeSources)
    }

    @Test
    fun `an installed entry's store is read back from its pbw link`() {
        assertSame(core, StoreSources.ofPbwLink("https://appstore-api.repebble.com/api/assets/pbw/31cfe29ecd814df4b5ca8bb4/1.81/x.pbw"))
        assertSame(rebble, StoreSources.ofPbwLink("https://storage.googleapis.com/rebble-pbws/pbw/5736de18b0b8780ea4000008.pbw"))
        assertNull(StoreSources.ofPbwLink("https://storage.googleapis.com/other-bucket/pbw/x.pbw"))
        assertNull(StoreSources.ofPbwLink("http://storage.googleapis.com/rebble-pbws/pbw/x.pbw"))
        assertNull(StoreSources.ofPbwLink(""))
        assertNull(StoreSources.ofPbwLink(null))
    }

    @Test
    fun `source tokens parse, and store_sources rejects unknown and repeated ones`() {
        assertEquals(StoreSourceId.CORE, StoreSourceId.of(" Core "))
        assertNull(StoreSourceId.of("pebble"))
        assertNull(StoreSourceId.invalid(emptyList()))
        assertNull(StoreSourceId.invalid(listOf("rebble", "core")))
        assertEquals("expected core, rebble or both (comma-separated)", StoreSourceId.invalid(listOf("core", "apple")))
        assertEquals("core is listed twice", StoreSourceId.invalid(listOf("core", "CORE")))
        val dropped = ArrayList<String>()
        assertEquals(listOf(StoreSourceId.REBBLE, StoreSourceId.CORE),
            StoreSourceId.parseList(listOf("rebble", "nope", "core", "rebble")) { dropped += it })
        assertEquals(listOf("nope", "rebble"), dropped)
    }

    @Test
    fun `REST is the store's API host under api`() {
        assertTrue(StoreHosts.allowed(core, Kind.REST, "https://appstore-api.repebble.com/api/v1/apps/id/31cfe29ecd814df4b5ca8bb4?hardware=emery"))
        assertTrue(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io/api/v1/apps/id/52a207a0a38509f36600003c"))
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.repebble.com/api/v1/apps/id/x"), "the other store's host")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "http://appstore-api.rebble.io/api/v1/apps/id/x"), "http")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io/other/x"), "outside /api/")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io/api/../admin"), "..")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io/api/%2e%2e/admin"), "encoded ..")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://user@appstore-api.rebble.io/api/v1/x"), "user info")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io:8443/api/v1/x"), "a port")
        assertTrue(StoreHosts.allowed(rebble, Kind.REST, "https://appstore-api.rebble.io:443/api/v1/x"), "the default port")
        assertFalse(StoreHosts.allowed(rebble, Kind.REST, "not a url"))
    }

    @Test
    fun `SEARCH is exactly the search URL`() {
        assertTrue(StoreHosts.allowed(core, Kind.SEARCH, core.searchUrl))
        assertTrue(StoreHosts.allowed(rebble, Kind.SEARCH, "https://7683OW76EQ-dsn.algolia.net/1/indexes/rebble-appstore-production/query"))
        assertFalse(StoreHosts.allowed(rebble, Kind.SEARCH, "https://7683ow76eq-1.algolianet.com/1/indexes/rebble-appstore-production/query"),
            "the fallback hosts are never used")
        assertFalse(StoreHosts.allowed(rebble, Kind.SEARCH, rebble.searchUrl + "?x=1"))
        assertFalse(StoreHosts.allowed(rebble, Kind.SEARCH, core.searchUrl))
    }

    @Test
    fun `IMAGE is the store's picture host`() {
        assertTrue(StoreHosts.allowed(core, Kind.IMAGE, "https://assets.repebble.com/icons/543448c932035c992b000019.png"))
        assertTrue(StoreHosts.allowed(rebble, Kind.IMAGE, "https://assets2.rebble.io/exact/144x144/L91W5NXTCKaDirw4KtQA"))
        assertFalse(StoreHosts.allowed(rebble, Kind.IMAGE, "https://assets.repebble.com/icons/x.png"))
        assertFalse(StoreHosts.allowed(core, Kind.IMAGE, "http://assets.repebble.com/icons/x.png"))
        assertFalse(StoreHosts.allowed(core, Kind.IMAGE, "https://example.com/x.png"))
    }

    @Test
    fun `PBW is the store's download prefix, and Core's storage host only as a redirect`() {
        val r2 = "https://pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com/pbw/x/1.81/y.pbw?X-Amz-Signature=z"
        assertTrue(StoreHosts.allowed(core, Kind.PBW, "https://appstore-api.repebble.com/api/assets/pbw/31cfe29ecd814df4b5ca8bb4/1.81/x.pbw"))
        assertFalse(StoreHosts.allowed(core, Kind.PBW, r2), "not as the first request")
        assertTrue(StoreHosts.allowed(core, Kind.PBW, r2, hop = true))
        assertFalse(StoreHosts.allowed(rebble, Kind.PBW, r2, hop = true), "not Rebble's")
        assertTrue(StoreHosts.allowed(rebble, Kind.PBW, "https://storage.googleapis.com/rebble-pbws/pbw/5736de18b0b8780ea4000008.pbw"))
        assertFalse(StoreHosts.allowed(rebble, Kind.PBW, "https://storage.googleapis.com/evil-bucket/pbw/x.pbw"), "another bucket")
        assertFalse(StoreHosts.allowed(rebble, Kind.PBW, "https://storage.googleapis.com/rebble-pbws/../evil/x.pbw"))
        assertFalse(StoreHosts.allowed(rebble, Kind.PBW, "http://storage.googleapis.com/rebble-pbws/pbw/x.pbw"))
        assertFalse(StoreHosts.allowed(core, Kind.PBW, "https://appstore-api.repebble.com/api/v1/apps/id/x"), "the API isn't a download")
    }

    @Test
    fun `the fork gate's hosts are the chosen stores' download hosts, none while off`() {
        assertEquals(emptyList(), StoreHosts.pbwDownloadHosts(cfg(false, StoreSourceId.CORE, StoreSourceId.REBBLE)))
        assertEquals(emptyList(), StoreHosts.pbwDownloadHosts(cfg(true)))
        assertEquals(listOf("storage.googleapis.com"), StoreHosts.pbwDownloadHosts(cfg(true, StoreSourceId.REBBLE)))
        assertEquals(
            listOf("appstore-api.repebble.com", "pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com",
                "storage.googleapis.com"),
            StoreHosts.pbwDownloadHosts(cfg(true, StoreSourceId.CORE, StoreSourceId.REBBLE)))
    }

    @Test
    fun `the egress texts name exactly the table's hosts`() {
        val hostPattern = Regex("""[a-z0-9-]+(\.[a-z0-9-]+)+""")
        val all = StoreSources.all.flatMap(StoreHosts::hostsOf).toSet()
        assertEquals(all, hostPattern.findAll(StoreHosts.egressText()).map { it.value }.toSet())
        assertEquals(
            "appstore-api.repebble.com, appsearch.cluster.repebble.com, assets.repebble.com and " +
                "pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com (Pebble App Store); " +
                "appstore-api.rebble.io, 7683ow76eq-dsn.algolia.net, assets2.rebble.io and storage.googleapis.com " +
                "(Rebble App Store); only those of the stores chosen",
            StoreHosts.egressText())
        val rest = StoreSources.all.map { java.net.URI(it.restBase).host }.toSet()
        assertEquals(rest, hostPattern.findAll(StoreHosts.updateCheckEgressText()).map { it.value }.toSet())
        assertEquals("appstore-api.repebble.com (Pebble App Store), appstore-api.rebble.io (Rebble App Store); " +
            "only those of the stores chosen", StoreHosts.updateCheckEgressText())
    }

    @Test
    fun `the gate refuses until a store is on and chosen`() {
        assertTrue(storeRefusal(StoandlConfig.defaults())!!.startsWith("disabled:The app store is off."))
        assertTrue(storeRefusal(cfg(true))!!.startsWith("disabled:No store chosen."))
        assertNull(storeRefusal(cfg(true, StoreSourceId.CORE)))
    }
}
