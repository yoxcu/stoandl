package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.util.LenientJson
import io.rebble.libpebblecommon.metadata.WatchType
import java.net.URI
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

// Based on MopMonkee47's store client (stoandl PR #4: f6036e0, 66877aa): the types, the parsers and their
// helpers, the https-only download rule. The I/O moved to StoreTransport and the store constants to StoreSources.

/** What the store calls a watchface or watchapp: the search tag and the app's `type` field. */
enum class StoreItemType(val wire: String) {
    FACES("watchface"),
    APPS("watchapp"),
    ;

    companion object {
        /** Parse a CLI/API value: `watchface`, `faces`, `face`, `watchapp`, `apps`, `app`. Null otherwise. */
        fun parse(value: String?): StoreItemType? = when (value?.trim()?.lowercase()) {
            "watchface", "watchfaces", "face", "faces" -> FACES
            "watchapp", "watchapps", "app", "apps" -> APPS
            else -> null
        }
    }
}

/** One row of a store search: the search-index fields a list needs. */
data class StoreHit(
    val id: String,
    val uuid: String,
    val title: String,
    val author: String,
    val type: String,
    val hearts: Int,
    /** The store's latest version, when the index sends it. */
    val version: String?,
    /** Boards (`aplite`, `basalt`, …) the app has a build for; empty = the index didn't say. */
    val binaries: List<String>,
    val listImage: String?,
)

/** A page of search results. */
data class StoreSearchPage(
    val hits: List<StoreHit>,
    val total: Int,
    val page: Int,
    val pages: Int,
)

/** One app's detail, from `<restBase>/v1/apps/id/<id>` (or one entry of the bulk answer). */
data class StoreApp(
    val id: String,
    /** A real uuid (lowercase), or empty when the store sent none or something else (never a path to name a file by). */
    val uuid: String,
    val title: String,
    val author: String,
    val type: String,
    val category: String,
    val hearts: Int,
    val description: String,
    /** Boards the app has a build for: `hardware_platforms[].name`, else the `compatibility` map; empty = unknown. */
    val binaries: List<String>,
    /** The latest release's download, https only. */
    val pbwUrl: String?,
    val version: String?,
    val publishedDate: String?,
    val listImage: String?,
    val developerId: String?,
    val releaseId: String?,
    val iconResourceId: Int?,
    val capabilities: List<String>,
    /** The phone platforms (`android`, `ios`) whose companion app this app names. */
    val companions: List<String>,
    val website: String?,
    val sourceCode: String?,
    /** The store's web page for the app, as the store sends it (`links.share`). */
    val shareLink: String?,
    /** Screenshots, for the board the detail was asked for when the store says. */
    val screenshots: List<String>,
    val releaseNotes: String?,
    /** The whole `data[0]` object, for the locker entry ([storeLockerEntry]). */
    val raw: JsonObject,
)

/** A user-facing store failure (network, HTTP status, a refused host, an oversized download): no stack trace needed. */
class StoreException(message: String) : Exception(message)

/** Hardware codenames the stores index, exactly `WatchType`'s. */
val STORE_HARDWARE: List<String> = WatchType.entries.map { it.codename }

private val STORE_ID = Regex("[0-9a-f]{24}")

/** Whether [id] has a store id's shape (24 lowercase hex digits, both stores). */
fun isStoreId(id: String): Boolean = STORE_ID.matches(id)

// ---- Requests ----------------------------------------------------------------------------------------

private val SEARCH_ATTRIBUTES = listOf("id", "uuid", "title", "author", "type", "hearts", "version", "compatibility", "list_image")

/**
 * The search body. `tagFilters` is `[type, [boards…]]`: the type AND any one of the boards (an inner array is
 * an OR; the earlier `[[type, board]]` matched either). Only `[[boards…]]` without a type, only `[type]` without
 * boards, and none when both are empty. Rebble honours `attributesToRetrieve`; Core ignores it.
 */
fun searchBody(query: String, type: StoreItemType?, boards: List<String>, page: Int, hitsPerPage: Int): String =
    buildJsonObject {
        put("query", query)
        val filters = buildJsonArray {
            type?.let { add(JsonPrimitive(it.wire)) }
            if (boards.isNotEmpty()) add(buildJsonArray { boards.forEach { add(JsonPrimitive(it)) } })
        }
        if (filters.isNotEmpty()) put("tagFilters", filters)
        put("page", page)
        put("hitsPerPage", hitsPerPage)
        put("attributesToRetrieve", buildJsonArray { SEARCH_ATTRIBUTES.forEach { add(JsonPrimitive(it)) } })
        put("attributesToHighlight", JsonArray(emptyList()))
    }.toString()

/** The search service's headers: its application id and the published search-only key. */
fun searchHeaders(source: StoreSource): Map<String, String> = mapOf(
    "X-Algolia-Application-Id" to source.searchAppId,
    "X-Algolia-API-Key" to source.searchKey,
    "Content-Type" to "application/json",
)

/** `<restBase>/v1/apps/id/<id>[?hardware=<board>]`. Throws [StoreException] for an id that isn't a store id. */
fun detailUrl(source: StoreSource, id: String, board: String? = null): String {
    if (!isStoreId(id)) throw StoreException("Not a store id: $id")
    if (board != null && board !in STORE_HARDWARE) throw StoreException("Unknown board $board")
    return "${source.restBase}/v1/apps/id/$id" + (board?.let { "?hardware=$it" } ?: "")
}

fun bulkUrl(source: StoreSource): String = "${source.restBase}/v1/apps/bulk"

fun bulkBody(ids: List<String>): String =
    buildJsonObject { put("ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } }) }.toString()

// ---- Parsing -----------------------------------------------------------------------------------------

/** Parse a search answer. Malformed hits are skipped rather than failing the page. */
fun parseSearchResponse(body: String): StoreSearchPage {
    val root = LenientJson.parseToJsonElement(body).jsonObject
    return StoreSearchPage(
        hits = root["hits"].orEmpty().mapNotNull(::parseHit),
        total = root.int("nbHits"),
        page = root.int("page"),
        pages = root.int("nbPages"),
    )
}

private fun parseHit(element: JsonElement): StoreHit? {
    val hit = element as? JsonObject ?: return null
    val id = hit.str("id") ?: hit.str("objectID") ?: return null
    return StoreHit(
        id = id.lowercase(),
        uuid = canonicalUuid(hit.str("uuid")).orEmpty(),
        title = hit.str("title") ?: "(untitled)",
        author = hit.str("author").orEmpty(),
        type = hit.str("type").orEmpty(),
        hearts = hit.int("hearts"),
        version = hit.str("version"),
        binaries = platformList(hit["compatibility"]),
        listImage = imageUrl(hit["list_image"]),
    )
}

/** Parse a detail answer (`{data:[app]}`), or null when `data` is empty (Rebble's not-found). [board] picks the
 *  screenshots when the store gives them per board. */
fun parseDetailResponse(body: String, board: String? = null): StoreApp? {
    val root = LenientJson.parseToJsonElement(body).jsonObject
    val first = root["data"].orEmpty().firstOrNull() as? JsonObject ?: return null
    return parseApp(first, board)
}

/** Parse Core's bulk answer (`{data:[app…], missing:[…]}`) by store id. */
fun parseBulkResponse(body: String): Map<String, StoreApp> {
    val root = LenientJson.parseToJsonElement(body).jsonObject
    return root["data"].orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> parseApp(o, null) } }.associateBy { it.id }
}

private fun parseApp(app: JsonObject, board: String?): StoreApp? {
    val release = app["latest_release"] as? JsonObject
    val platforms = app["hardware_platforms"].orEmpty().filterIsInstance<JsonObject>()
    val platformNames = platforms.mapNotNull { it.str("name") }.filter { it in STORE_HARDWARE }.distinct()
    val companions = app["companions"] as? JsonObject
    return StoreApp(
        id = app.str("id")?.lowercase() ?: return null,
        uuid = canonicalUuid(app.str("uuid")).orEmpty(),
        title = app.str("title") ?: "(untitled)",
        author = app.str("author").orEmpty(),
        type = app.str("type").orEmpty(),
        category = app.str("category").orEmpty(),
        hearts = app.int("hearts"),
        description = app.str("description").orEmpty(),
        binaries = platformNames.ifEmpty { supportedPlatforms(app["compatibility"]) },
        pbwUrl = release?.str("pbw_file")?.takeIf { it.startsWith("https://") },
        version = release?.str("version") ?: app.str("version"),
        publishedDate = release?.str("published_date") ?: app.str("published_date"),
        listImage = imageUrl(app["list_image"]) ?: imageUrl(app["icon_image"]),
        developerId = app.str("developer_id"),
        releaseId = release?.str("id"),
        iconResourceId = (app["icon_resource_id"] as? JsonPrimitive)?.intOrNull,
        capabilities = app["capabilities"].orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        companions = listOf("android", "ios").filter { companions?.get(it) is JsonObject },
        website = webLink(app.str("website")),
        sourceCode = webLink(app.str("source")),
        shareLink = (app["links"] as? JsonObject)?.str("share"),
        screenshots = screenshots(app, platforms, board),
        releaseNotes = release?.str("release_notes"),
        raw = app,
    )
}

/** `screenshot_images` (strings, or size→URL objects), else the platforms' screenshots, [board]'s first. */
private fun screenshots(app: JsonObject, platforms: List<JsonObject>, board: String?): List<String> {
    val listed = app["screenshot_images"].orEmpty().mapNotNull(::imageUrl)
    if (listed.isNotEmpty()) return listed.distinct()
    return platforms.sortedBy { if (it.str("name") == board) 0 else 1 }
        .mapNotNull { ((it["images"] as? JsonObject)?.get("screenshot") as? JsonPrimitive)?.contentOrNull }
        .filter { it.startsWith("https://") }.distinct()
}

/** The index sends `compatibility` as a per-board map (`{"aplite":{"supported":true,"has_binary":true}, …}`); it
 *  used to send a plain array of board names, which is still accepted. */
private fun platformList(element: JsonElement?): List<String> = when (element) {
    is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it in STORE_HARDWARE }.distinct()
    else -> supportedPlatforms(element)
}

/**
 * The boards with a build: `has_binary: true` (Rebble's index and REST, Core's index), or, where `has_binary` is
 * absent (Core's REST), `supported` not false. `supported` alone means "runs there", which for Rebble includes
 * the boards a build of another board runs on, so it never overrides an explicit `has_binary`.
 */
private fun supportedPlatforms(element: JsonElement?): List<String> {
    val map = element as? JsonObject ?: return emptyList()
    return map.entries.mapNotNull { (platform, value) ->
        if (platform !in STORE_HARDWARE) return@mapNotNull null
        val entry = value as? JsonObject ?: return@mapNotNull null
        val hasBinary = (entry["has_binary"] as? JsonPrimitive)?.booleanOrNull
        val supported = (entry["supported"] as? JsonPrimitive)?.booleanOrNull
        platform.takeIf { hasBinary ?: (supported != false) }
    }
}

/** [link] when it is an http(s) link with a host (the GUI opens these with the desktop's URL handler), else null. */
private fun webLink(link: String?): String? {
    val trimmed = link?.trim() ?: return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    return trimmed.takeIf { uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty() }
}

/** `list_image`/`icon_image` are a URL string in the index but a size→URL map in REST. Prefer 144×144. */
private fun imageUrl(element: JsonElement?): String? = when (element) {
    is JsonPrimitive -> element.contentOrNull?.takeIf { it.startsWith("https://") }
    is JsonObject -> listOf("144x144", "80x80", "48x48", "28x28")
        .firstNotNullOfOrNull { key -> element.str(key)?.takeIf { it.startsWith("https://") } }
        ?: element.values.firstNotNullOfOrNull { value ->
            (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://") }
        }
    else -> null
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

private fun JsonElement?.orEmpty(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
