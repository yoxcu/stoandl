package de.yoxcu.stoandl.store

// Based on MopMonkee47's `searchJson`/`appJson` (stoandl PR #4, 1263d2c), recast as tab-separated records; their
// rule that null means unknown (not false, not "no") stays.

/** Where an installed copy of an app came from: [from] is `core`, `rebble`, `file` or `unknown`. */
data class InstalledApp(val from: String, val version: String?, val storeId: String?)

/** An installed store app with a newer version in the store it came from. */
data class StoreUpdate(
    val uuid: String,
    val source: StoreSourceId,
    val id: String,
    val title: String,
    val installed: String,
    val latest: String,
    val fits: Boolean?,
)

/** An update check's outcome: when, which stores didn't answer, and the updates the others have. */
data class UpdatesResult(val checkedAtMs: Long, val failed: List<StoreSourceId>, val updates: List<StoreUpdate>)

/**
 * The one update rule: [source]'s [latest] version is an update when the app was installed from [source] and the
 * version strings differ. A copy from another store or from a file never shows an update from this one; a
 * rebuild under the same version isn't one.
 */
fun updateFor(source: StoreSourceId, latest: String?, installed: InstalledApp?): String? =
    latest?.takeIf { installed != null && installed.from == source.token && it != installed.version }

/** The store's web page for [app]: its `links.share` when that is on the store's own site, else built. */
fun storePageLink(source: StoreSource, app: StoreApp): String =
    app.shareLink?.takeIf { link -> source.webPrefixes.any { link.startsWith(it) } }
        ?: "${source.webPrefixes.first()}application/${app.id}"

/**
 * A search row, 14 columns:
 * `source \t id \t uuid \t type \t title \t author \t hearts \t version \t fits \t binaries \t image \t installed \t update \t also`.
 * The offer's store gives source, id, version, fits, binaries and image (kept only on that store's picture host);
 * `installed` is `<from>:<version>`, `update` the newer version from the installed copy's store, `also` the other
 * stores' `source:id:version` joined by `;`.
 */
fun searchRecord(row: StoreRow, installed: InstalledApp?, update: String?): String {
    val hit = row.offer.hit
    val source = StoreSources.of(row.offer.source)
    return listOf(
        source.id.token, hit.id, hit.uuid, hit.type, hit.title, hit.author, hit.hearts.toString(), hit.version,
        fitsText(row.offer.fits), hit.binaries.joinToString(","), image(source, hit.listImage),
        installedText(installed), update, alsoText(row.also),
    ).joinToString("\t") { fold(it) }
}

/**
 * A detail: the 14 search columns (for [source]'s [app], [fits] for the watch), then
 * `published \t category \t capabilities \t companions \t website \t sourceCode \t page \t screenshots \t releaseNotes`
 * (23 columns), a newline, and the description verbatim.
 */
fun detailRecord(
    source: StoreSourceId, app: StoreApp, fits: Boolean?, installed: InstalledApp?, update: String?, also: List<Offer>,
): String {
    val s = StoreSources.of(source)
    val columns = listOf(
        s.id.token, app.id, app.uuid, app.type, app.title, app.author, app.hearts.toString(), app.version,
        fitsText(fits), app.binaries.joinToString(","), image(s, app.listImage), installedText(installed), update,
        alsoText(also),
        app.publishedDate, app.category, app.capabilities.joinToString(","), app.companions.joinToString(","),
        app.website, app.sourceCode, storePageLink(s, app),
        app.screenshots.mapNotNull { image(s, it).ifEmpty { null } }.joinToString(",") { it.replace(",", "%2C") },
        app.releaseNotes,
    ).joinToString("\t") { fold(it) }
    return columns + "\n" + app.description
}

/** An update: `uuid \t source \t id \t title \t installed \t latest \t fits`. */
fun updatesRecord(u: StoreUpdate): String =
    listOf(u.uuid, u.source.token, u.id, u.title, u.installed, u.latest, fitsText(u.fits)).joinToString("\t") { fold(it) }

private fun fitsText(fits: Boolean?): String = when (fits) {
    true -> "yes"
    false -> "no"
    null -> "unknown"
}

private fun installedText(installed: InstalledApp?): String = installed?.let { "${it.from}:${it.version.orEmpty()}" }.orEmpty()

private fun alsoText(also: List<Offer>): String =
    also.joinToString(";") { "${it.source.token}:${it.hit.id}:${it.hit.version.orEmpty()}".replace(';', ',') }

/** [url] when it is on [source]'s picture hosts, else empty (the GUI asks the daemon for it, never the host). */
private fun image(source: StoreSource, url: String?): String =
    url?.takeIf { StoreHosts.allowed(source, StoreHosts.Kind.IMAGE, it) }.orEmpty()

/** One field: tabs and line breaks become spaces (a CRLF one space), null empty. */
private fun fold(value: String?): String = value.orEmpty().replace("\r\n", " ").replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')
