@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.store

import io.rebble.libpebblecommon.metadata.WatchType
import java.net.URI
import kotlin.uuid.Uuid

/** What a user may name a store app by: its store id (in a given store, or the chosen ones in order) or its uuid. */
sealed interface StoreRef {
    /** [source] null: try the chosen stores in order. */
    data class ById(val source: StoreSourceId?, val id: String) : StoreRef

    data class ByUuid(val uuid: Uuid) : StoreRef
}

private val UUID_SHAPE = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/**
 * Parse a store ref: `core:<id>`, `rebble:<id>`, a bare 24-hex id, `pebble://appstore/<id>`, a store web link
 * (`https://apps.repebble.com/[<locale>/][application/]<id>`, `https://apps.rebble.io/<anything>/application(s)/<id>`)
 * or a uuid. Ids are lowercased. Anything else is null.
 */
fun parseStoreRef(arg: String): StoreRef? {
    val a = arg.trim()
    if (a.isEmpty()) return null
    if (UUID_SHAPE.matches(a)) return runCatching { StoreRef.ByUuid(Uuid.parse(a.lowercase())) }.getOrNull()
    if (isStoreId(a.lowercase())) return StoreRef.ById(null, a.lowercase())
    val colon = a.indexOf(':')
    if (colon > 0 && !a.contains("//")) {
        val source = StoreSourceId.of(a.substring(0, colon)) ?: return null
        val id = a.substring(colon + 1).trim().lowercase()
        return if (isStoreId(id)) StoreRef.ById(source, id) else null
    }
    if (a.lowercase().startsWith("pebble://appstore/")) {
        val id = a.substring("pebble://appstore/".length).substringBefore('?').substringBefore('#').trim('/').lowercase()
        return if (isStoreId(id)) StoreRef.ById(null, id) else null
    }
    return webRef(a)
}

/** A store web page's link: the store whose web prefix it has, the id its path ends in. */
private fun webRef(link: String): StoreRef? {
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() != "https" || uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)) return null
    val host = uri.host?.lowercase() ?: return null
    val source = StoreSources.all.firstOrNull { s -> s.webPrefixes.any { runCatching { URI(it).host }.getOrNull() == host } }
        ?: return null
    val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
    val id = segments.lastOrNull()?.lowercase() ?: return null
    if (!isStoreId(id)) return null
    val before = segments.getOrNull(segments.size - 2)?.lowercase()
    return when (source.id) {
        // apps.rebble.io/<locale>/application/<id>, also /applications/<id> and the share link's /application/<id>.
        StoreSourceId.REBBLE -> if (before == "application" || before == "applications") StoreRef.ById(source.id, id) else null
        // apps.repebble.com/<id>, /<locale>/<id>, /application/<id>.
        StoreSourceId.CORE -> if (segments.size <= 3) StoreRef.ById(source.id, id) else null
    }
}

/** [s] as a lowercase uuid when it is one, else null: a store's uuid field is only trusted in this form. */
fun canonicalUuid(s: String?): String? =
    s?.trim()?.takeIf { UUID_SHAPE.matches(it) }?.let { runCatching { Uuid.parse(it.lowercase()).toString() }.getOrNull() }

/** A ref resolved to its store's fresh detail, or why not. */
internal sealed interface Resolved {
    data class Found(val source: StoreSource, val app: StoreApp) : Resolved

    /** No chosen store has it ([StoreService.details]' `notfound:`, an install's `none:`). */
    data class NotFound(val text: String) : Resolved

    /** Refused or failed (`error:`). */
    data class Refused(val text: String) : Resolved
}

/**
 * The one ref rule, for an app page and an install: a named store must be chosen; a bare id is looked up in the
 * [chosen] stores in order; a uuid is the installed copy's ([have]) store and id. [board] picks the builds and
 * screenshots; [force] skips the cache (an install wants the store's answer now).
 */
internal suspend fun resolveStoreRef(
    catalog: StoreCatalog, ref: StoreRef, chosen: List<StoreSource>, have: Map<String, InstalledApp>,
    board: WatchType?, force: Boolean,
): Resolved {
    val (sources, id) = when (ref) {
        is StoreRef.ById -> {
            val named = ref.source?.let(StoreSources::of)
            if (named != null && named !in chosen) return Resolved.Refused("${named.title} isn't chosen in store.sources")
            (named?.let(::listOf) ?: chosen) to ref.id
        }
        is StoreRef.ByUuid -> {
            val inst = have[ref.uuid.toString()]
            val src = inst?.from?.let(StoreSourceId::of)?.let(StoreSources::of)
            val storeId = inst?.storeId
            if (storeId == null || src == null) return Resolved.Refused("${ref.uuid} wasn't installed from a store; use its store id")
            if (src !in chosen) return Resolved.Refused("${src.title} isn't chosen in store.sources")
            listOf(src) to storeId
        }
    }
    var failure: String? = null
    for (s in sources) {
        when (val d = catalog.details(s, id, board, force)) {
            is DetailResult.Found -> return Resolved.Found(s, d.app)
            DetailResult.NotFound -> {}
            is DetailResult.Failed -> if (failure == null) failure = didntAnswer(s, d.message)
        }
    }
    return failure?.let(Resolved::Refused) ?: Resolved.NotFound("No app $id in ${sources.joinToString(" or ") { it.title }}")
}
