package de.yoxcu.stoandl.store

import io.rebble.libpebblecommon.web.LockerEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private val lockerJson = Json { ignoreUnknownKeys = true }

/** The optional keys passed through from the store, by locker name; each is left out on its own if it won't decode. */
private val PASSED_THROUGH = listOf("manifest_version", "icon_tintable", "uses_permissions", "pebblekit2_packages")

/**
 * [app] (a store's detail) as libpebble3's web [LockerEntry], the record the fork's `installStoreApp` turns into a
 * real locker entry. A port of Core's `StoreApplication.toLockerEntry` (coredevices/mobileapp): a JSON object in
 * the Rebble locker's shape, decoded with libpebble3's own serializer, so no internal constructor is called.
 *
 * The store is recorded three ways: `pbw.file` (always under that store's download prefixes, since an install
 * refuses anything else: [StoreSources.ofPbwLink] reads it back), `links.remove`/`href` (`<restBase>/v1/locker/<uuid>`,
 * what Rebble's own locker sends, and an account's later DELETE target) and `links.share`. No `user_token`: there
 * is no account. Throws [StoreException] when the detail has no uuid, version or download.
 */
fun storeLockerEntry(app: StoreApp, source: StoreSource): LockerEntry {
    val raw = app.raw
    if (app.uuid.isEmpty()) throw StoreException("${app.title} has no uuid in ${source.title}")
    val version = app.version ?: throw StoreException("${app.title} has no version in ${source.title}")
    val pbwFile = app.pbwUrl ?: throw StoreException("${app.title} has no download in ${source.title}")
    val configPage = raw.str("config_page") ?: (raw["plugin"] as? JsonObject)?.str("config_page")
    val locker = "${source.restBase}/v1/locker/${app.uuid}"
    val core = buildJsonObject {
        put("id", app.id)
        put("uuid", app.uuid)
        put("title", app.title)
        put("type", app.type)
        put("category", app.category)
        put("hearts", app.hearts)
        put("version", version)
        put("is_configurable", "configurable" in app.capabilities || configPage != null)
        put("is_timeline_enabled", "timeline" in app.capabilities)
        put("links", buildJsonObject {
            put("remove", locker)
            put("href", locker)
            put("share", storePageLink(source, app))
        })
        put("developer", buildJsonObject {
            put("id", app.developerId.orEmpty())
            put("name", app.author)
            put("contact_email", "")
        })
        put("hardware_platforms", JsonArray((raw["hardware_platforms"] as? JsonArray).orEmpty().mapNotNull { platform(it, app.description) }))
        put("compatibility", compatibility(raw["compatibility"] as? JsonObject))
        put("companions", buildJsonObject {
            val c = raw["companions"] as? JsonObject
            put("android", companion(c?.get("android")))
            put("ios", companion(c?.get("ios")))
        })
        put("pbw", buildJsonObject {
            put("file", pbwFile)
            put("icon_resource_id", app.iconResourceId ?: 0)
            put("release_id", app.releaseId.orEmpty())
        })
        if (app.capabilities.isNotEmpty()) put("capabilities", buildJsonArray { app.capabilities.forEach { add(JsonPrimitive(it)) } })
        app.sourceCode?.let { put("source", it) }
        configPage?.let { put("config_page", it) }
    }
    fun decode(o: JsonObject) = runCatching { lockerJson.decodeFromJsonElement(LockerEntry.serializer(), o) }
    // Each extra only when it decodes (one the locker's shape can't take doesn't cost the others).
    val extras = PASSED_THROUGH.mapNotNull { k -> raw[k]?.takeIf { it !is JsonNull }?.let { k to it } }
        .filter { (k, v) -> decode(JsonObject(core + (k to v))).isSuccess }.toMap()
    return decode(JsonObject(core + extras))
        .getOrElse { throw StoreException("${app.title}'s record in ${source.title} can't be read: ${it.message}") }
}

/** A `hardware_platforms` item with every key the locker's shape requires (missing ones empty, the description
 *  the app's own when the board has none). */
private fun platform(e: JsonElement, appDescription: String): JsonObject? {
    val p = e as? JsonObject ?: return null
    val name = p.str("name")?.takeIf { it in STORE_HARDWARE } ?: return null
    val images = p["images"] as? JsonObject
    return buildJsonObject {
        put("sdk_version", p.str("sdk_version").orEmpty())
        put("pebble_process_info_flags", (p["pebble_process_info_flags"] as? JsonPrimitive)?.intOrNull ?: 0)
        put("name", name)
        put("description", p.str("description") ?: appDescription)
        put("images", buildJsonObject {
            listOf("icon", "list", "screenshot").forEach { put(it, images?.str(it).orEmpty()) }
        })
    }
}

/** The `compatibility` map with every board and phone the locker's shape requires (a missing board unsupported). */
private fun compatibility(c: JsonObject?): JsonObject = buildJsonObject {
    listOf("ios", "android").forEach { phone ->
        val p = c?.get(phone) as? JsonObject
        put(phone, buildJsonObject {
            put("supported", p?.bool("supported") ?: true)
            (p?.get("min_js_version") as? JsonPrimitive)?.intOrNull?.let { put("min_js_version", it) }
        })
    }
    STORE_HARDWARE.forEach { board ->
        val b = c?.get(board) as? JsonObject
        if (b == null && board in OPTIONAL_BOARDS) return@forEach
        val fw = b?.get("firmware") as? JsonObject
        put(board, buildJsonObject {
            put("supported", b?.bool("supported") ?: false)
            put("firmware", buildJsonObject {
                put("major", (fw?.get("major") as? JsonPrimitive)?.intOrNull ?: 3)
                (fw?.get("minor") as? JsonPrimitive)?.intOrNull?.let { put("minor", it) }
                (fw?.get("patch") as? JsonPrimitive)?.intOrNull?.let { put("patch", it) }
            })
            b?.bool("has_binary")?.let { put("has_binary", it) }
        })
    }
}

/** The boards the locker's shape lets a store leave out. */
private val OPTIONAL_BOARDS = setOf("flint", "gabbro")

/** A companion app with the keys the locker's shape requires, or null. */
private fun companion(e: JsonElement?): JsonElement {
    val c = e as? JsonObject ?: return JsonNull
    return buildJsonObject {
        put("id", (c["id"] as? JsonPrimitive)?.intOrNull ?: 0)
        put("icon", c.str("icon").orEmpty())
        put("name", c.str("name").orEmpty())
        c.str("url")?.let { put("url", it) }
        put("required", c.bool("required") ?: false)
        put("pebblekit_version", c.str("pebblekit_version").orEmpty())
    }
}

private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
