package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.firmware.FirmwareHttp
import de.yoxcu.stoandl.firmware.TextResponse
import de.yoxcu.stoandl.util.CacheDirs
import de.yoxcu.stoandl.util.LenientJson
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration

private val log = KotlinLogging.logger {}

/** Where the official app reads its catalog since upstream 7cf80230 (`PublishedLanguagePack.kt`). */
internal const val LANGUAGE_MANIFEST_URL =
    "https://github.com/coredevices/pebbleos-translations/releases/latest/download/manifest.json"

/**
 * The PebbleOS translations Core publishes (`coredevices/pebbleos-translations`): one universal `.pbl` per
 * locale, newer than the frozen catalog's Rebble packs. Asked for only while `language.download` is on (the
 * caller decides); off, or with nothing fetched yet, the frozen `language-packs.json` is the whole catalog.
 *
 * Cached like the firmware check: one answer for [TTL_MS], one lookup at a time (a second caller waits for it
 * and reads its answer), revalidated with the `ETag` and asked gzipped ([FirmwareHttp.getText]). A failed fetch
 * is retried after [ERROR_TTL_MS], each further one waits twice as long, up to [TTL_MS]; a manifest that answers
 * but isn't one this daemon reads waits [TTL_MS] (asking again soon wouldn't change it). The last good manifest is kept in [cacheFile] (`~/.cache/stoandl`), so a daemon
 * restart inside the TTL asks nothing, and a failed fetch keeps answering the last good packs.
 *
 * An entry is checked as upstream checks it (locale, names, version, size, SHA-256, a URL under this release
 * of the repository); a malformed one is left out, not the whole manifest. The manifest's `legacyLanguages`
 * (the Rebble archive) are not read: the frozen copy already holds them, with the checksums of the release its
 * `_origin` names.
 */
internal class PublishedLanguagePacks(
    private val url: String = LANGUAGE_MANIFEST_URL,
    private val cacheFile: File = File(CacheDirs.root(), "language-manifest.json"),
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val fetch: (String) -> TextResponse? = { FirmwareHttp.getText(it, "application/json", FETCH_TIMEOUT) },
) {
    private var packs: List<LanguagePack>? = null
    /** When [packs] (or the failure after them) was decided; 0 = not yet. */
    private var decidedAtMs = 0L
    /** How long the answer decided at [decidedAtMs] stands. */
    private var answersForMs = TTL_MS
    /** Fetches in a row that got no answer (or an HTTP error), for the retry's backoff. */
    private var failures = 0
    private var diskRead = false

    /** The published packs, fetched when the cached answer is stale; empty when none was ever fetched. */
    @Synchronized
    fun packs(): List<LanguagePack> {
        if (!diskRead) {
            diskRead = true
            readDisk()
        }
        if (decidedAtMs != 0L && nowMs() - decidedAtMs < answersForMs) return packs.orEmpty()
        val resp = fetch(url)
        val text = resp?.body?.takeIf { resp.status == 200 }
        val fresh = text?.let { parseManifest(it) }
        if (fresh == null) {
            // A manifest that answers but doesn't parse stays so until a new release (or a newer daemon).
            answersForMs = if (text != null) TTL_MS else (ERROR_TTL_MS shl failures++.coerceAtMost(20)).coerceAtMost(TTL_MS)
            log.warn {
                "Language manifest unavailable (${resp?.let { if (it.status == 200) "malformed" else "HTTP ${it.status}" } ?: "no answer"}); " +
                    (if (packs != null) "keeping the last one" else "the bundled catalog only") +
                    ", asking again in ${answersForMs / 60_000} min"
            }
        } else {
            if (!resp.notModified || packs == null) log.info { "Language manifest: ${fresh.size} published packs" }
            packs = fresh
            answersForMs = TTL_MS
            failures = 0
            runCatching { cacheFile.parentFile?.mkdirs(); cacheFile.writeText(text) }
                .onFailure { log.debug(it) { "Couldn't keep the language manifest in $cacheFile" } }
        }
        decidedAtMs = nowMs()
        return packs.orEmpty()
    }

    /** The manifest kept by an earlier run: its packs, fresh until [TTL_MS] after it was written. */
    private fun readDisk() {
        val text = runCatching { cacheFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return
        packs = parseManifest(text) ?: return
        decidedAtMs = cacheFile.lastModified().coerceAtMost(nowMs())
    }

    companion object {
        /** How long a fetched manifest answers; a new release of translations comes every few weeks. */
        const val TTL_MS = 12 * 60 * 60 * 1000L
        /** How long a first failure answers (the last good packs, or none) before the next try. */
        const val ERROR_TTL_MS = 60 * 1000L
        /** Upstream gives the manifest 10 s; a listing waits for it. */
        private val FETCH_TIMEOUT: Duration = Duration.ofSeconds(10)
        private const val RELEASE_DOWNLOADS = "https://github.com/coredevices/pebbleos-translations/releases/download/"
        private val RELEASE = Regex("packs-[A-Za-z0-9._-]+")
        private val LOCALE = Regex("[A-Za-z][A-Za-z0-9_@.-]*")
        private val SHA256 = Regex("[a-f0-9]{64}")
        private const val MAX_SIZE = 16L * 1024 * 1024

        /** The packs of a manifest, or null when it isn't one this daemon reads (schema, release, JSON). */
        fun parseManifest(text: String): List<LanguagePack>? {
            val m = try {
                LenientJson.decodeFromString<Manifest>(text)
            } catch (e: Exception) {
                log.warn { "Language manifest doesn't parse: ${e.message}" }
                return null
            }
            if (m.schemaVersion != 1 || !RELEASE.matches(m.release)) {
                log.warn { "Language manifest of an unknown kind (schema ${m.schemaVersion}, release '${m.release}')" }
                return null
            }
            val seen = HashSet<String>()
            return m.languages.mapNotNull { raw ->
                val p = runCatching { LenientJson.decodeFromJsonElement<Entry>(raw) }.getOrNull()
                val ok = p != null && LOCALE.matches(p.locale) && p.name.isNotBlank() && p.nativeName.isNotBlank() &&
                    p.version in 1..65535 && p.size in 1..MAX_SIZE && SHA256.matches(p.sha256) &&
                    p.url == "$RELEASE_DOWNLOADS${m.release}/${p.locale}.pbl" && seen.add(canonicalLocale(p.locale))
                if (!ok) {
                    log.warn { "Language manifest: left out a malformed entry ${raw["locale"] ?: raw}" }
                    return@mapNotNull null
                }
                LanguagePack(
                    isoLocal = p.locale, file = p.url, localName = p.nativeName, name = p.name, version = p.version,
                    id = "$PUBLISHED_ID_PREFIX${p.locale}", sha256 = p.sha256, size = p.size,
                )
            }
        }

        /**
         * [pack] (one that names its size and SHA-256: a published pack, or a bundled one the manifest's
         * `legacyLanguages` gave a checksum) as a checked file in [dir]: the one kept there when it is still this
         * pack, else downloaded over it. A published pack is `<locale>.pbl`, a bundled one
         * `<locale>-<hardware|any>-<id>.pbl` (two bundled packs can share a locale and board: Kuro's Japanese
         * regular and light), so no two packs share a file. One file per pack, as
         * upstream keeps one download: libpebble3 never deletes a sideload path, and an attempt that was
         * superseded meanwhile can't overwrite the file another pack's install reads. Throws [IOException] when
         * the download fails or the file isn't the one the catalog names (it is then never installed). A
         * community pack's raw `builds/` URL can change under its checksum: that pack then fails until the next
         * re-freeze of the catalog.
         */
        fun downloadVerified(pack: LanguagePack, dir: File = CacheDirs.dir("language-packs")): File {
            val sha = pack.sha256 ?: throw IOException("${pack.displayName()} names no checksum")
            val file = File(dir, cacheName(pack))
            val kept = runCatching { file.takeIf { it.length() == pack.size }?.readBytes() }.getOrNull()
            if (kept != null && sha256Hex(kept) == sha) return file
            val bytes = FirmwareHttp.getBytes(pack.file, pack.size)
            if (bytes.size.toLong() != pack.size || sha256Hex(bytes) != sha) {
                throw IOException("${pack.displayName()} doesn't match its checksum; try again")
            }
            // Written aside and moved in, so a reader never sees half a pack.
            val part = File(dir, "${file.name}.part")
            part.writeBytes(bytes)
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return file
        }

        /** [downloadVerified]'s file name for [pack]. */
        internal fun cacheName(pack: LanguagePack): String =
            if (pack.published) "${pack.isoLocal}.pbl"
            else "${pack.isoLocal}-${pack.hardware ?: "any"}-${pack.id.replace(UNSAFE_NAME, "_")}.pbl"

        /** What a catalog id may not bring into a file name. */
        private val UNSAFE_NAME = Regex("[^A-Za-z0-9._-]")

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Serializable
    private data class Manifest(val schemaVersion: Int, val release: String, val languages: List<JsonObject>)

    @Serializable
    private data class Entry(
        val locale: String,
        val name: String,
        val nativeName: String,
        val version: Int,
        val url: String,
        val sha256: String,
        val size: Long,
    )
}

/** The catalog id of a published pack: `pebbleos:<locale>`. */
internal const val PUBLISHED_ID_PREFIX = "pebbleos:"

/** An English font pack (`en_TW`, `en_SA`, `en_IL`, …: built-in English plus another script's characters), as
 *  upstream's `isEnglishFontPack` tells them: any `en_` locale but `en_US`. Firmware that keeps several packs
 *  adds one beside the watch's language instead of switching to it. */
internal fun isEnglishFontPack(locale: String): Boolean =
    canonicalLocale(locale).let { it.startsWith("en_") && it != "en_us" }

/** A locale as upstream compares them: `-`/`_` and case ignored, plus the renames between the Rebble packs
 *  and the published ones (`bg` is `bg_BG`, `zh_TW` is `zh_Hant`, …). */
internal fun canonicalLocale(locale: String): String = when (val normalized = locale.replace('-', '_').lowercase()) {
    "ca" -> "ca_es"
    "bg" -> "bg_bg"
    "zh_tw" -> "zh_hant"
    "ar_sa" -> "ar_aa"
    else -> normalized
}
