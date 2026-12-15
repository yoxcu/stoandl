package de.yoxcu.stoandl.language

import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bundled catalog is a frozen, checked-in resource, and [LanguagePackCatalog.load] answers a malformed one
 * with an empty catalog (the daemon must still start): a bad edit or merge of it would only log at runtime and
 * quietly empty `language list` and every install. This keeps the build failing on it instead, as the old
 * generator task did. With `language.download` on, the published manifest is merged over it: by locale, not
 * version (the two sources number versions separately), the published pack first on a Core watch. Every pack
 * that survives the dedupe carries the checksum the manifest's `legacyLanguages` named for it, so a download
 * of one is checked as a published pack's is.
 */
class LanguagePackCatalogTest {
    private val raw = LanguagePackCatalog::class.java.getResource("/language-packs.json")!!.readText()

    @Test
    fun `the frozen catalog parses whole`() {
        val root = Json.parseToJsonElement(raw).jsonObject
        assertTrue("_origin" in root, "the resource says where it was frozen from")
        assertEquals(137, root.getValue("languages").jsonArray.size, "the packs of the frozen copy")

        val packs = LanguagePackCatalog.load().all()
        // One per (locale, board, source) after dedupe; an empty list means the parse failed.
        assertEquals(98, packs.size)
        assertEquals(17, packs.map { it.isoLocal }.distinct().size)
        packs.forEach {
            assertTrue(it.isoLocal.isNotBlank() && it.name.isNotBlank() && it.version > 0, "incomplete pack $it")
            assertTrue(it.file.startsWith("https://"), "pack ${it.id} has no download URL: ${it.file}")
            assertTrue(it.sha256?.matches(Regex("[0-9a-f]{64}")) == true && it.size > 0, "pack ${it.id} has no checksum: $it")
            assertFalse(it.published, "a bundled pack isn't a published one: ${it.id}")
        }
    }

    /** Kuro's Japanese regular and light share a locale and board: each pack still gets a file of its own, so
     *  installing one never downloads over the other's. */
    @Test
    fun `every catalog pack has a cache file of its own`() {
        val names = LanguagePackCatalog.load().all().map { PublishedLanguagePacks.cacheName(it) }
        assertEquals(names.size, names.toSet().size, names.groupBy { it }.filterValues { it.size > 1 }.keys.toString())
        assertTrue(names.all { it.matches(Regex("[A-Za-z0-9._-]+\\.pbl")) }, names.toString())
    }

    @Test
    fun `an English font pack is any en_ locale but en_US`() {
        assertTrue(isEnglishFontPack("en_TW") && isEnglishFontPack("en-SA") && isEnglishFontPack("en_IL") && isEnglishFontPack("en_CN"))
        assertFalse(isEnglishFontPack("en_US") || isEnglishFontPack("en-us") || isEnglishFontPack("de_DE") || isEnglishFontPack("zh_TW"))
        // The frozen catalog's Rebble en_TW rows are font packs too.
        assertTrue(LanguagePackCatalog.load().all().filter { it.isoLocal == "en_TW" }.all { isEnglishFontPack(it.isoLocal) })
    }

    @Test
    fun `a core watch gets the silk packs, its own locale first`() {
        val packs = LanguagePackCatalog.load().forWatch(WatchHardwarePlatform.CORE_ASTERIX, "de_DE")
        assertTrue(packs.isNotEmpty())
        assertTrue(packs.all { it.hardware == null || it.hardware == "silk" }, packs.toString())
        assertEquals("de_DE", packs.first().isoLocal)
    }

    @Test
    fun `a manifest's malformed entries are left out, the rest kept`() {
        val packs = PublishedLanguagePacks.parseManifest(SAMPLE_MANIFEST)!!
        assertEquals(listOf("de_DE", "uk_UA", "ca_ES"), packs.map { it.isoLocal })
        val de = packs.first()
        assertEquals("pebbleos:de_DE", de.id)
        assertTrue(de.published)
        assertEquals(2, de.version)
        assertEquals(SHA, de.sha256)
        assertEquals(3L, de.size)
        assertNull(de.hardware, "a published pack is universal")
        assertEquals("Deutsch (German) v2", de.displayName())
    }

    @Test
    fun `a manifest of another schema or release is not read`() {
        assertNull(PublishedLanguagePacks.parseManifest(SAMPLE_MANIFEST.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2")))
        assertNull(PublishedLanguagePacks.parseManifest(SAMPLE_MANIFEST.replace("\"release\": \"$RELEASE\"", "\"release\": \"../x\"")))
        assertNull(PublishedLanguagePacks.parseManifest("<html>rate limited</html>"))
    }

    @Test
    fun `on a core watch a published pack replaces the bundled locale and adds new ones`() {
        val bundled = LanguagePackCatalog.load()
        val packs = bundled.withPublished(PublishedLanguagePacks.parseManifest(SAMPLE_MANIFEST)!!)
            .forWatch(WatchHardwarePlatform.CORE_ASTERIX, "de_DE")
        // The published de_DE is v2 against the bundled v34, and still wins: versions aren't comparable.
        assertEquals(listOf("pebbleos:de_DE"), packs.filter { it.isoLocal == "de_DE" }.map { it.id })
        assertEquals("pebbleos:de_DE", packs.first().id)
        assertTrue(packs.any { it.id == "pebbleos:uk_UA" }, "a locale the bundle lacks is added")
        // Catalan: the bundled `ca` and the published `ca_ES` are one locale.
        assertEquals(listOf("ca_ES"), packs.filter { canonicalLocale(it.isoLocal) == "ca_es" }.map { it.isoLocal })
        val fr = packs.single { it.isoLocal == "fr_FR" }
        assertFalse(fr.published, "a locale the manifest doesn't carry stays bundled")
        assertTrue(fr.id.isNotEmpty() && !fr.id.startsWith(PUBLISHED_ID_PREFIX), fr.id)
        // Off (nothing published): the bundled catalog alone, as before.
        assertEquals(
            bundled.forWatch(WatchHardwarePlatform.CORE_ASTERIX, "de_DE"),
            bundled.withPublished(emptyList()).forWatch(WatchHardwarePlatform.CORE_ASTERIX, "de_DE"),
        )
    }

    @Test
    fun `on a classic watch the bundled pack wins and a published one only adds a locale`() {
        val packs = LanguagePackCatalog.load().withPublished(PublishedLanguagePacks.parseManifest(SAMPLE_MANIFEST)!!)
            .forWatch(WatchHardwarePlatform.PEBBLE_SNOWY_DVT, "de_DE")
        val de = packs.single { it.isoLocal == "de_DE" }
        assertEquals("snowy_dvt", de.hardware)
        assertFalse(de.published)
        assertTrue(packs.any { it.id == "pebbleos:uk_UA" })
    }

    companion object {
        const val RELEASE = "packs-2026.11.20"
        const val SHA = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"  // sha256("abc")
        private const val DL = "https://github.com/coredevices/pebbleos-translations/releases/download/$RELEASE"

        private fun entry(locale: String, name: String, native: String, version: Int = 2, url: String = "$DL/$locale.pbl", sha: String = SHA) =
            """{"locale": "$locale", "name": "$name", "nativeName": "$native", "version": $version,
               "updatedAt": "2026-11-20T10:00:00Z", "url": "$url", "sha256": "$sha", "size": 3,
               "translatedStrings": 700, "totalStrings": 777, "translationUrl": "https://translate.repebble.com/x/"}"""

        /** Three good entries and four malformed ones (another host, a bad checksum, no version, a second de_DE). */
        val SAMPLE_MANIFEST = """{"schemaVersion": 1, "release": "$RELEASE", "languages": [
            ${entry("de_DE", "German", "Deutsch")},
            ${entry("fr_FR", "French", "Français", url = "https://example.com/fr_FR.pbl")},
            ${entry("uk_UA", "Ukrainian", "Українська", version = 1)},
            ${entry("it_IT", "Italian", "Italiano", sha = "abc")},
            {"locale": "es_ES", "name": "Spanish", "nativeName": "Español"},
            ${entry("de-DE", "German", "Deutsch", url = "$DL/de-DE.pbl")},
            ${entry("ca_ES", "Catalan", "Català")}
        ], "legacyLanguages": []}"""
    }
}
