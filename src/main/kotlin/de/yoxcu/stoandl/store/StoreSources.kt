package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig

/** A store's token in `store.sources`, in `core:<id>` refs and in the `source` column of every store record. */
enum class StoreSourceId(val token: String) {
    CORE("core"),
    REBBLE("rebble"),
    ;

    companion object {
        fun of(token: String): StoreSourceId? = entries.firstOrNull { it.token == token.trim().lowercase() }

        /** `store.sources`' check: an unknown token or one listed twice; null when [items] are fine (also empty). */
        fun invalid(items: List<String>): String? {
            val seen = HashSet<StoreSourceId>()
            items.forEach { item ->
                val id = of(item) ?: return "expected core, rebble or both (comma-separated)"
                if (!seen.add(id)) return "${id.token} is listed twice"
            }
            return null
        }

        /** `store.sources` as the config reads it: in order, an unknown token or a repeat dropped ([onDropped]). */
        fun parseList(items: List<String>, onDropped: (String) -> Unit = {}): List<StoreSourceId> {
            val out = ArrayList<StoreSourceId>()
            items.forEach { item ->
                val id = of(item)
                if (id == null || id in out) onDropped(item) else out += id
            }
            return out
        }
    }
}

/**
 * One app store, as data: where its REST API and its Algolia-compatible search are, which links its .pbw
 * downloads have, and which hosts serve its pictures. [StoreHosts] checks every request against this, so a
 * store's table row is the whole of what stoandl may contact for it.
 */
class StoreSource(
    val id: StoreSourceId,
    /** The full name, for the GUI and the CLI. */
    val title: String,
    /** The short name the schema's egress text uses. */
    val shortTitle: String,
    /** `<restBase>/v1/apps/id/<id>`, `<restBase>/v1/apps/bulk`; no trailing slash. */
    val restBase: String,
    val searchUrl: String,
    val searchAppId: String,
    val searchKey: String,
    /** A download link must start with one of these (also how an installed entry's store is read back). */
    val pbwPrefixes: List<String>,
    /** Hosts a download may be redirected to (Core's presigned storage links), any path. */
    val pbwRedirectHosts: List<String>,
    val imageHosts: List<String>,
    /** The store's web pages for an app: `https://<host>/…/<id>`. */
    val webPrefixes: List<String>,
    /** Whether `POST <restBase>/v1/apps/bulk` exists (the update check's one request per 100 apps). */
    val bulk: Boolean,
)

/** The only table of stores. Core's values are those of coredevices/mobileapp's `AppstoreSources.kt`. */
object StoreSources {
    val CORE = StoreSource(
        id = StoreSourceId.CORE,
        title = "Pebble App Store (Core Devices)",
        shortTitle = "Pebble App Store",
        restBase = "https://appstore-api.repebble.com/api",
        searchUrl = "https://appsearch.cluster.repebble.com/1/indexes/apps/query",
        searchAppId = "GM3S9TRYO4",
        searchKey = "0b83b4f8e4e8e9793d2f1f93c21894aa",
        pbwPrefixes = listOf("https://appstore-api.repebble.com/api/assets/pbw/"),
        pbwRedirectHosts = listOf("pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com"),
        imageHosts = listOf("assets.repebble.com"),
        webPrefixes = listOf("https://apps.repebble.com/"),
        bulk = true,
    )

    val REBBLE = StoreSource(
        id = StoreSourceId.REBBLE,
        title = "Rebble App Store",
        shortTitle = "Rebble App Store",
        restBase = "https://appstore-api.rebble.io/api",
        searchUrl = "https://7683ow76eq-dsn.algolia.net/1/indexes/rebble-appstore-production/query",
        searchAppId = "7683OW76EQ",
        searchKey = "252f4938082b8693a8a9fc0157d1d24f",
        pbwPrefixes = listOf("https://storage.googleapis.com/rebble-pbws/"),
        pbwRedirectHosts = emptyList(),
        imageHosts = listOf("assets2.rebble.io"),
        webPrefixes = listOf("https://apps.rebble.io/"),
        bulk = false,
    )

    val all: List<StoreSource> = listOf(CORE, REBBLE)

    fun of(id: StoreSourceId): StoreSource = all.first { it.id == id }

    /** `store.sources` in its order; empty while `store.enabled` is off. */
    fun chosen(cfg: StoandlConfig): List<StoreSource> =
        if (!cfg.storeEnabled) emptyList() else cfg.storeSources.map(::of)

    /** The store an installed entry came from, by its pbw link (`AppProperties.pbwUrl`); null for none. Installs
     *  refuse a link outside the store's own prefixes, so the link alone names the store. */
    fun ofPbwLink(url: String?): StoreSource? {
        if (url.isNullOrEmpty()) return null
        return all.firstOrNull { s -> s.pbwPrefixes.any { url.startsWith(it) } }
    }
}
