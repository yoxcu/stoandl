package de.yoxcu.stoandl.icons

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.screenshot.PngEncoder
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.database.entity.WatchPrefMinFirmware
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.disk.pbw.bestVariantFor
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import java.io.File

private val log = KotlinLogging.logger {}

/**
 * Extracts an installed watchapp/watchface's **menu icon** from its locally-cached `.pbw` and writes
 * it out as a PNG — entirely local, no network, no appstore.
 *
 * libpebble3 caches every installed app's `.pbw` on disk under `<configDir>/pbw-cache/` named
 * `<uuid>_<version>.pbw` (see `LockerPBWCache.pathForApp`). We read that file directly — globbing by
 * UUID prefix so we don't depend on the exact version string — and only ever touch it when it already
 * exists, so we never hit libpebble3's cache-miss download path. (Reaching `LockerPBWCache` through
 * Koin would also work, but it's a `protected`/internal cache; reading the well-defined on-disk layout
 * is simpler and keeps us provably offline.)
 *
 * The menu icon is one resource inside the per-platform `app_resources.pbpack`. Its id is the one the watch
 * loads, the `icon` field of that platform's binary header (see [menuIconResource]). The resource
 * bytes are EITHER a PNG (passed through unchanged) or a Pebble GBitmap (decoded → RGBA → PNG).
 *
 * Results are cached at `<configDir>/icons/<uuid>.png`; a second request for the same app re-uses it.
 * The GUI asks for every locker row on every rebuild and most rows (system apps, apps synced without a
 * local `.pbw`) have no icon, so the `pbw-cache` listing and the `.pbw`s without a menu icon are
 * remembered too (see [findCachedPbw]).
 */
class AppIconExtractor(
    private val configDir: File = StoandlConfig.configDir(),
) {
    private val pbwCacheDir = File(configDir, "pbw-cache")
    private val iconDir = File(configDir, "icons")

    /** One `pbw-cache` listing, `uuid → .pbw`, valid while the directory's mtime is [mtime]. */
    private class Listing(val mtime: Long, val byUuid: Map<String, File>)
    @Volatile private var listing: Listing? = null

    /** `.pbw`s that declare no menu icon, so they aren't reopened: name (it carries the version), mtime
     *  and size, since a sideload of the same version overwrites the file in place. */
    private val noIcon = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        // Bust the icon cache when the extraction format changes (e.g. the upscale below) so stale
        // low-res PNGs from an older build get regenerated instead of served forever.
        val marker = File(iconDir, ".fmt")
        if (!marker.isFile || marker.readText().trim() != CACHE_VERSION) {
            iconDir.deleteRecursively()
            iconDir.mkdirs()
            runCatching { marker.writeText(CACHE_VERSION) }
        }
    }

    // PNG menu icons (colour faces ship these) — search colour platforms first.
    private val colourOrder = listOf(
        WatchType.BASALT, WatchType.CHALK, WatchType.EMERY,
        WatchType.DIORITE, WatchType.APLITE, WatchType.FLINT, WatchType.GABBRO,
    )
    // Monochrome GBitmap icons (e.g. app glyphs like hooky): prefer the 1-bit B&W variants — hard edges
    // that stay crisp when enlarged, vs basalt's anti-aliased palette whose grey edge becomes a soft halo.
    private val monoOrder = listOf(
        WatchType.APLITE, WatchType.DIORITE, WatchType.BASALT,
        WatchType.CHALK, WatchType.EMERY, WatchType.FLINT, WatchType.GABBRO,
    )

    /**
     * Return the absolute path of a PNG menu icon for [uuid], extracting+caching it on first call.
     *
     * - Returns the path string on success.
     * - Returns null when there's no cached `.pbw`, no `menuIcon` declared, or the resource can't be
     *   decoded — the caller maps that to a `none:` D-Bus reply (a generic fallback icon in the GUI).
     */
    fun iconPngPath(uuid: String): String? {
        val cached = File(iconDir, "$uuid.png")
        if (cached.isFile && cached.length() > 0) return cached.absolutePath

        val pbwFile = findCachedPbw(uuid) ?: run {
            log.debug { "No cached .pbw for $uuid under ${pbwCacheDir.path}" }
            return null
        }

        val pbwKey = "${pbwFile.name}:${pbwFile.lastModified()}:${pbwFile.length()}"
        if (pbwKey in noIcon) return null
        return try {
            val png = extractMenuIconPng(pbwFile) ?: run {
                // A clean "no icon" (not a read error, which may be a .pbw still being written).
                noIcon.add(pbwKey)
                return null
            }
            iconDir.mkdirs()
            // Write atomically (tmp + rename) so a partial write never leaves a corrupt cache entry.
            val tmp = File(iconDir, "$uuid.png.tmp")
            tmp.writeBytes(png)
            if (!tmp.renameTo(cached)) {
                cached.writeBytes(png)
                tmp.delete()
            }
            log.info { "Extracted menu icon for $uuid → ${cached.path} (${png.size} bytes)" }
            cached.absolutePath
        } catch (e: Exception) {
            log.warn(e) { "Failed to extract menu icon for $uuid" }
            null
        }
    }

    /**
     * Find `<uuid>_<version>.pbw` in the cache by UUID prefix (version-agnostic). The directory is listed
     * once and re-listed only when its mtime changes, which every locker change that matters here does:
     * libpebble3 adds a `.pbw` on install or update (also when that download finishes after the
     * `LockerChanged` signal, which a signal-driven reset would miss) and deletes it on removal.
     */
    internal fun findCachedPbw(uuid: String): File? {
        val mtime = pbwCacheDir.lastModified()  // 0 when the directory doesn't exist
        if (mtime == 0L) return null
        val current = listing?.takeIf { it.mtime == mtime } ?: Listing(
            mtime,
            pbwCacheDir.listFiles { f -> f.isFile && f.name.endsWith(".pbw") && '_' in f.name }.orEmpty()
                .groupBy { it.name.substringBefore('_') }
                .mapValues { (_, files) -> files.maxBy { it.name } },
        ).also { listing = it }
        return current.byUuid[uuid]
    }

    /** Open the `.pbw`, locate the menuIcon resource, extract+decode it, return PNG bytes (or null). */
    private fun extractMenuIconPng(pbwFile: File): ByteArray? {
        val app = PbwApp(kotlinx.io.files.Path(pbwFile.absolutePath))
        // 1) A PNG menu icon — colour faces ship these; pass it through unchanged (colour-platform order).
        for (watchType in colourOrder) {
            val res = menuIconResource(app, watchType) ?: continue
            if (isPng(res)) {
                log.debug { "${pbwFile.name}: PNG menu icon from ${watchType.codename}" }
                return res
            }
        }
        // 2) Otherwise a GBitmap (typically a monochrome glyph): decode the crispest 1-bit variant. No
        //    upscaling — the GUI renders it at native pixels so the hard edges stay sharp.
        for (watchType in monoOrder) {
            val res = menuIconResource(app, watchType) ?: continue
            val bmp = GBitmap.decode(res) ?: continue
            log.debug { "${pbwFile.name}: GBitmap menu icon from ${watchType.codename} (1-bit pref)" }
            return PngEncoder.encodeRgba(flattenOnWhite(bmp.argb), bmp.width, bmp.height)
        }
        log.debug { "${pbwFile.name}: no menu icon found or decodable on any platform" }
        return null
    }

    private fun isPng(b: ByteArray) =
        b.size >= 8 && (b[0].toInt() and 0xFF) == 0x89 && b[1].toInt() == 0x50 &&
            b[2].toInt() == 0x4E && b[3].toInt() == 0x47

    /** Composite a (possibly transparent) RGBA buffer over opaque white in place, so a black-on-transparent
     *  1-bit glyph reads as black-on-white — the negative space is true white, not the GUI card colour. */
    private fun flattenOnWhite(argb: IntArray): IntArray {
        for (i in argb.indices) {
            val c = argb[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0xFF) continue
            val r = ((c ushr 16 and 0xFF) * a + 0xFF * (0xFF - a)) / 0xFF
            val g = ((c ushr 8 and 0xFF) * a + 0xFF * (0xFF - a)) / 0xFF
            val b = ((c and 0xFF) * a + 0xFF * (0xFF - a)) / 0xFF
            argb[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return argb
    }

    companion object {
        // Bump to invalidate the on-disk icon cache when the output format changes.
        private const val CACHE_VERSION = "5"
    }
}

/**
 * The raw bytes of [app]'s menu icon resource in [watchType]'s `app_resources.pbpack` (a PNG or a GBitmap, as
 * the watch loads it), or null when that build has no menu icon or the `.pbw` doesn't ship it.
 *
 * The id is the `icon` field of that build's binary header (0: none), which libpebble3 puts in AppDB and the
 * watch loads. It is not the position of the `menuIcon` entry in `appinfo.json`'s media: the SDK numbers each
 * platform's resources on their own, leaving out entries limited to other platforms, splitting a `png-trans`
 * in two and giving `TIMELINE_LUT` id 1 when the app has `publishedMedia`.
 */
internal fun menuIconResource(app: PbwApp, watchType: WatchType): ByteArray? {
    val resourceId = runCatching { app.getBinaryHeaderFor(watchType) }.getOrNull()?.icon?.get()?.toInt()
        ?.takeIf { it > 0 } ?: return null
    val pbpack = app.getResourcesFor(watchType)?.buffered()?.use { it.readByteArray() } ?: return null
    return Pbpack.resource(pbpack, resourceId)
}

/** The size in bytes of the menu icon a watch of [watchType] would load from the `.pbw` at [pbw] (the build
 *  an install picks, by the binaries it ships), or null when it has none. */
internal fun launcherIconSize(pbw: java.io.File, watchType: WatchType): Int? {
    val app = PbwApp(kotlinx.io.files.Path(pbw.absolutePath))
    val variant = app.bestVariantFor(watchType) ?: return null
    return menuIconResource(app, variant)?.size
}

/** PebbleOS 4.46.0 (`71c1aa06a`) shows the default icon for a third-party menu icon over
 *  [LAUNCHER_ICON_MAX_BYTES]. Older firmware loads it and crashes only when it doesn't fit the selector's heap,
 *  which the host can't tell, so it gets no note. */
private val DEFAULT_ICON_FOR_OVERSIZED_FROM = WatchPrefMinFirmware(4, 46)

/** `APP_MENU_ICON_MAX_SIZE` in PebbleOS `app_menu_data_source.c`. */
internal const val LAUNCHER_ICON_MAX_BYTES = 8 * 1024

/** The note `apps install` appends to its `ok:` when the watch will show the default icon in place of the
 *  app's [iconBytes]-byte menu icon; empty otherwise. */
internal fun oversizedIconNote(iconBytes: Int?, firmware: FirmwareVersion): String =
    if (iconBytes != null && iconBytes > LAUNCHER_ICON_MAX_BYTES && DEFAULT_ICON_FOR_OVERSIZED_FROM.isMetBy(firmware))
        " (its launcher icon is over 8 KiB: the watch shows the default icon)"
    else ""
