package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.pebble.isCoreDevice
import de.yoxcu.stoandl.util.LenientJson
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val log = KotlinLogging.logger {}

/**
 * The Pebble language-pack catalog: the manifest the official Core app shipped until upstream 7cf80230
 * moved it to a server manifest ([LANGUAGE_MANIFEST_URL]). It's read from the resource
 * `language-packs.json`, a frozen checked-in copy of the last bundled one (its `_origin` key says where
 * from), and only that copy unless `language.download` is on: then the PebbleOS translations Core publishes
 * ([PublishedLanguagePacks]) are merged over it ([withPublished]).
 *
 * Each `.pbl` pack is keyed by (ISO locale, hardware board, source). Most come from Rebble's CDN
 * (`binaries.rebble.io/lp/`); a handful of community packs (Japanese, Hebrew, Bulgarian, …) are
 * raw GitHub URLs, and the published ones are universal packs on `github.com/coredevices/pebbleos-translations`.
 * Picking a pack and installing it is all the connected watch needs — installation itself is libpebble3's
 * `installLanguagePack(url|path, name)` (it downloads, then PutBytes-transfers it).
 */
class LanguagePackCatalog private constructor(
    private val packs: List<LanguagePack>,
    private val published: List<LanguagePack> = emptyList(),
) {

    /** The full deduped bundled catalog (every locale and board), for offline browse/search — no watch or
     *  daemon needed, since the manifest is a bundled resource. */
    fun all(): List<LanguagePack> = packs

    /** This catalog with [published] packs ([PublishedLanguagePacks]) merged over the bundled ones in [forWatch]. */
    fun withPublished(published: List<LanguagePack>): LanguagePackCatalog =
        if (published.isEmpty() && this.published.isEmpty()) this else LanguagePackCatalog(packs, published)

    /**
     * Packs applicable to [watch]'s board, best-first for [locale]: an exact locale match first,
     * then a same-language match (e.g. `de_DE` when the watch wants `de_AT`), then the rest. Boards
     * filter out packs built for other hardware; board-agnostic community packs (`hardware == null`)
     * always apply.
     *
     * Published packs replace bundled ones by locale, not by version (the two number their versions
     * separately: Rebble's `de_DE` is v34, its published successor v2), as upstream's `selectLanguagePacks`
     * does: on a Core device the published pack wins; older firmware may use strings the current packs
     * dropped, so there the bundled pack wins and a published one only adds a locale the bundle lacks.
     */
    fun forWatch(watch: WatchHardwarePlatform, locale: String): List<LanguagePack> {
        val board = watch.languagePackBoard()
        val bundled = packs.filter { it.hardware == null || it.hardware == board }
        val (preferred, fallback) = if (watch.isCoreDevice()) published to bundled else bundled to published
        val taken = preferred.mapTo(HashSet()) { canonicalLocale(it.isoLocal) }
        return (preferred + fallback.filter { canonicalLocale(it.isoLocal) !in taken })
            .sortedWith(
                compareByDescending<LanguagePack> { sameLocale(it.isoLocal, locale) }
                    .thenByDescending { it.isoLocal.take(2).equals(locale.take(2), ignoreCase = true) }
                    .thenBy { it.name },
            )
    }

    companion object {
        /** Load and parse the bundled catalog. Returns an empty catalog (not an error) if it's
         *  missing or malformed, so the daemon still starts — language packs just won't be listed. */
        fun load(): LanguagePackCatalog {
            val stream = LanguagePackCatalog::class.java.getResourceAsStream("/language-packs.json")
            if (stream == null) {
                log.error { "language-packs.json resource not found; language catalog is empty" }
                return LanguagePackCatalog(emptyList())
            }
            return try {
                val file = LenientJson.decodeFromString<LanguagePackFile>(stream.bufferedReader().use { it.readText() })
                LanguagePackCatalog(dedupe(file.languages))
            } catch (e: Exception) {
                log.error(e) { "Failed to parse language-packs.json; language catalog is empty" }
                LanguagePackCatalog(emptyList())
            }
        }

        /** Keep one pack per (locale, board, source): the one built for the newest firmware. Mirrors
         *  the official app, which collapses Rebble's many per-firmware revisions to a single entry. */
        private fun dedupe(all: List<LanguagePack>): List<LanguagePack> =
            all.groupBy { "${it.isoLocal}/${it.hardware}/${it.source()}" }
                .values
                // `values` groups are never empty, so maxBy always returns an element.
                .map { group -> group.maxBy { semver(it.firmwareVersion) } }

        /** Rebble publishes every pack under one host; collapse its URLs to that host so all of a
         *  locale+board's firmware revisions group together (community GitHub URLs stay distinct). */
        private fun LanguagePack.source(): String =
            if (file.startsWith("https://binaries.rebble.io")) "https://binaries.rebble.io" else file

        /** A comparable numeric key for a `major.minor.patch` string (so `3.10.0` > `3.8.0`). */
        private fun semver(s: String): Long {
            val p = s.split('.')
            fun part(i: Int) = p.getOrNull(i)?.takeWhile { it.isDigit() }?.toLongOrNull() ?: 0L
            return part(0) * 1_000_000 + part(1) * 1_000 + part(2)
        }
    }
}

/**
 * Core devices (Pebble 2 Duo, Pebble Time 2, …) run the modern firmware and share the Diorite
 * (`silk`) language packs; classic Pebbles map straight to their own board revision. This mirrors
 * the official app's `languagePackPlatform()` so a Time 2 picks the `silk` pack, not nothing.
 */
fun WatchHardwarePlatform.languagePackBoard(): String =
    if (isCoreDevice()) WatchHardwarePlatform.PEBBLE_SILK.revision else revision

@Serializable
data class LanguagePack(
    @SerialName("ISOLocal") val isoLocal: String,
    val file: String,
    @SerialName("firmware") val firmwareVersion: String = "",
    val hardware: String? = null,
    val localName: String = "",
    val name: String = "",
    val version: Int = 0,
    val id: String = "",
    /** The pack's checksum and size, checked before it is installed: a published pack's from its manifest, a
     *  bundled one's added to the frozen catalog from the manifest's `legacyLanguages`; null for a bundled row
     *  the manifest doesn't carry (libpebble3 then downloads it unchecked). */
    val sha256: String? = null,
    val size: Long = 0,
) {
    /** A PebbleOS translation from the published manifest ([PublishedLanguagePacks]), not a bundled row. */
    val published: Boolean get() = id.startsWith(PUBLISHED_ID_PREFIX)

    /** What the watch shows / what we report, e.g. `Deutsch (German) v34`. */
    fun displayName(): String = "$localName ($name) v$version"
}

@Serializable
private data class LanguagePackFile(val languages: List<LanguagePack>)
