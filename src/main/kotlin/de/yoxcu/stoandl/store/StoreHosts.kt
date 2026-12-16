package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import java.net.URI

/**
 * The one check every store request passes before it is dialled ([StoreHttp] runs it, nothing else builds a
 * store URL): https, no user info, the default port, no `..`, and a host and path the store's [StoreSource]
 * row names for that [Kind] of request. Also the schema's egress text and the fork gate's host list, both
 * built from the same table, so they can't name different hosts.
 */
object StoreHosts {
    enum class Kind { REST, SEARCH, IMAGE, PBW }

    /**
     * Whether stoandl may request [url] from [source] as [kind]. A download's redirect [hop] may also go to the
     * source's `pbwRedirectHosts`, any path. [loopbackHttp] is for tests only: `http://127.0.0.1:<any port>`
     * passes the scheme and port rules (the host and path rules still apply).
     */
    fun allowed(source: StoreSource, kind: Kind, url: String, hop: Boolean = false, loopbackHttp: Boolean = false): Boolean {
        val u = parse(url, loopbackHttp) ?: return false
        fun same(other: String): Parsed? = parse(other, loopbackHttp)?.takeIf { it.host == u.host && it.port == u.port }
        return when (kind) {
            Kind.REST -> same(source.restBase)?.let { u.path.startsWith(it.path.trimEnd('/') + "/") } ?: false
            Kind.SEARCH -> same(source.searchUrl)?.let { u.path == it.path && u.query == null } ?: false
            Kind.IMAGE -> u.host in source.imageHosts
            Kind.PBW -> source.pbwPrefixes.any { url.startsWith(it) && same(it) != null } ||
                (hop && u.host in source.pbwRedirectHosts)
        }
    }

    /** Every host [source] may contact: REST, search, pictures, downloads and their redirect hosts, in that order. */
    fun hostsOf(source: StoreSource): List<String> = buildList {
        add(host(source.restBase))
        add(host(source.searchUrl))
        addAll(source.imageHosts)
        source.pbwPrefixes.forEach { add(host(it)) }
        addAll(source.pbwRedirectHosts)
    }.distinct()

    /** The fork gate's projection (`WatchConfig.pbwDownloadHosts`): the chosen stores' download hosts while the
     *  store is on, else none (libpebble3 then never downloads a pbw on its own). */
    fun pbwDownloadHosts(cfg: StoandlConfig): List<String> =
        StoreSources.chosen(cfg).flatMap { s -> s.pbwPrefixes.map(::host) + s.pbwRedirectHosts }.distinct()

    /** `store.enabled`'s egress column: every host of every store, by store. */
    fun egressText(): String =
        StoreSources.all.joinToString("; ") { "${andList(hostsOf(it))} (${it.shortTitle})" } + "; only those of the stores chosen"

    /** `store.check_updates`' egress column: the REST hosts only (the check sends store ids, nothing else). */
    fun updateCheckEgressText(): String =
        StoreSources.all.joinToString(", ") { "${host(it.restBase)} (${it.shortTitle})" } + "; only those of the stores chosen"

    private const val HTTPS_PORT = 443

    private class Parsed(val host: String, val port: Int, val path: String, val query: String?)

    private fun parse(url: String, loopbackHttp: Boolean): Parsed? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        if (!u.isAbsolute || u.isOpaque) return null
        val host = u.host?.lowercase() ?: return null
        val scheme = u.scheme?.lowercase()
        val loopback = loopbackHttp && scheme == "http" && host == "127.0.0.1"
        if (scheme != "https" && !loopback) return null
        if (u.rawUserInfo != null) return null
        if (!loopback && u.port != -1 && u.port != HTTPS_PORT) return null
        val rawPath = u.rawPath.orEmpty()
        if (rawPath.split('/').any { it == ".." || it.equals("%2e%2e", true) || it.equals(".%2e", true) || it.equals("%2e.", true) }) return null
        val port = if (u.port == -1) (if (scheme == "http") 80 else HTTPS_PORT) else u.port
        return Parsed(host, port, u.path.orEmpty(), u.rawQuery)
    }

    private fun host(url: String): String = URI(url).host.lowercase()

    /** `a, b, c and d`. */
    private fun andList(items: List<String>): String =
        if (items.size <= 1) items.joinToString() else items.dropLast(1).joinToString(", ") + " and " + items.last()
}
