package de.yoxcu.stoandl.store

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A store's detail becomes libpebble3's web LockerEntry (decoded with libpebble3's own serializer), the record
 *  the fork turns into a real locker entry. */
class StoreLockerEntryTest {
    private val core = parseDetailResponse(storeFixture("core-detail.json"))!!
    private val rebble = parseDetailResponse(storeFixture("rebble-detail.json"))!!

    @Test
    fun `a Core app maps to a locker entry that names Core`() {
        val e = storeLockerEntry(core, StoreSources.CORE)
        assertEquals("31cfe29ecd814df4b5ca8bb4", e.id)
        assertEquals("770c45ec-5c7d-4198-8334-d261ec515ffb", e.uuid)
        assertEquals("Quartz by Dalpek", e.title)
        assertEquals("watchface", e.type)
        assertEquals("Faces", e.category)
        assertEquals("1.81", e.version)
        assertEquals(2584, e.hearts)
        assertNull(e.userToken, "no account")
        assertEquals("https://appstore-api.repebble.com/api/v1/locker/770c45ec-5c7d-4198-8334-d261ec515ffb", e.links.remove)
        assertEquals(e.links.remove, e.links.href)
        assertEquals("https://apps.repebble.com/31cfe29ecd814df4b5ca8bb4", e.links.share)
        assertEquals("55023b8faab67cd8c7000049", e.developer.id)
        assertEquals("Dalpek", e.developer.name)
        val pbw = assertNotNull(e.pbw)
        assertEquals(core.pbwUrl, pbw.file)
        assertEquals(42, pbw.iconResourceId)
        assertEquals("814d4100282948f3bb239329", pbw.releaseId)
        assertSame(StoreSources.CORE, StoreSources.ofPbwLink(pbw.file), "the link names the store")
        assertTrue(e.isConfigurable, "configurable in capabilities")
        assertEquals(false, e.isTimelineEnabled)
        assertEquals(listOf("configurable", "health", "location"), e.capabilities)
        assertEquals(listOf("emery", "gabbro"), e.hardwarePlatforms.map { it.name })
        assertEquals(329, e.hardwarePlatforms.first().pebbleProcessInfoFlags)
        assertTrue(e.hardwarePlatforms.first().images.screenshot.startsWith("https://assets.repebble.com/"))
        assertEquals(core.description, e.hardwarePlatforms[1].description, "gabbro's empty description is the app's")
        assertEquals(true, e.compatibility.emery.supported)
        assertEquals(false, e.compatibility.aplite.supported)
        assertNull(e.companions.android)
        assertEquals(1, e.manifestVersion)
        assertEquals(emptyList(), e.usesPermissions)
        assertNull(e.source)
    }

    @Test
    fun `a Rebble app maps to a locker entry that names Rebble`() {
        val e = storeLockerEntry(rebble, StoreSources.REBBLE)
        assertEquals("3.2", e.version)
        assertEquals(1088, e.hearts)
        assertEquals("https://appstore-api.rebble.io/api/v1/locker/4b92dabd-6f7d-462c-879b-e21ae0dd69ef", e.links.remove)
        assertEquals("https://apps.rebble.io/application/52a207a0a38509f36600003c", e.links.share)
        assertEquals("https://storage.googleapis.com/rebble-pbws/pbw/5736de18b0b8780ea4000008.pbw", e.pbw?.file)
        assertEquals("5736de18b0b8780ea4000008", e.pbw?.releaseId)
        assertEquals(1, e.pbw?.iconResourceId)
        assertSame(StoreSources.REBBLE, StoreSources.ofPbwLink(e.pbw?.file))
        assertEquals("https://github.com/Jnmattern/Clipped_2.0", e.source)
        assertEquals("529994c0e627ce7ba1000050", e.developer.id)
        assertEquals(listOf("aplite", "basalt", "chalk"), e.hardwarePlatforms.map { it.name })
        assertEquals(true, e.compatibility.chalk.hasBinary)
        assertEquals(false, e.compatibility.emery.hasBinary)
        assertNull(e.manifestVersion, "Rebble sends none")
    }

    @Test
    fun `configurable from a config page, timeline from the capabilities`() {
        val raw = JsonObject(rebble.raw + ("config_page" to JsonPrimitive("https://example.org/config")))
        val e = storeLockerEntry(rebble.copy(capabilities = listOf("timeline"), raw = raw), StoreSources.REBBLE)
        assertTrue(e.isConfigurable)
        assertEquals("https://example.org/config", e.configPage)
        assertEquals(true, e.isTimelineEnabled)

        val plain = storeLockerEntry(rebble.copy(capabilities = emptyList()), StoreSources.REBBLE)
        assertFalse(plain.isConfigurable)
        assertNull(plain.capabilities)
    }

    @Test
    fun `a record missing parts the locker's shape needs still decodes`() {
        val raw = JsonObject(mapOf("id" to JsonPrimitive(rebble.id)))
        val e = storeLockerEntry(rebble.copy(raw = raw), StoreSources.REBBLE)
        assertEquals(emptyList(), e.hardwarePlatforms)
        assertEquals(false, e.compatibility.basalt.supported)
        assertNull(e.compatibility.flint)
    }

    @Test
    fun `no version, uuid or download is refused`() {
        assertFailsWith<StoreException> { storeLockerEntry(rebble.copy(version = null), StoreSources.REBBLE) }
        assertFailsWith<StoreException> { storeLockerEntry(rebble.copy(uuid = ""), StoreSources.REBBLE) }
        assertFailsWith<StoreException> { storeLockerEntry(rebble.copy(pbwUrl = null), StoreSources.REBBLE) }
    }
}
