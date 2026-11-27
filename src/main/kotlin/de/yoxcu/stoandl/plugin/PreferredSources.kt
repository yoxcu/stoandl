@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import kotlin.uuid.Uuid

/**
 * The plugin the user chose for a source several plugins serve: `plugins.preferred`, one `category/item=<plugin
 * uuid>` entry per source, keyed like libpebble3's `preferredSourcePlugins` (`category/item`). It decides which
 * plugin answers an app's read or subscription that names none (upstream's choice), and `weather/location`'s
 * also which plugin feeds the watch's Weather app and timeline pins instead of Open-Meteo. stoandl.conf is the
 * one home: [projectPreferredSources] writes it over libpebble3's own copy, kept in its Java Preferences.
 */
object PreferredSources {
    private val FORM = Regex("([A-Za-z0-9_]+)/([A-Za-z0-9_]+)\\s*=\\s*(\\S+)")

    /** One entry as `category/item` and the plugin's uuid, or null when it isn't one. */
    fun parse(entry: String): Pair<String, Uuid>? = FORM.matchEntire(entry.trim())?.destructured
        ?.let { (category, item, uuid) -> Uuid.parseOrNull(uuid)?.let { "$category/$item" to it } }

    /** The entries as a map; a malformed one is left out ([malformed] is told), and of two for one source the
     *  last wins. */
    fun choices(entries: List<String>, malformed: (String) -> Unit = {}): Map<String, Uuid> = buildMap {
        for (entry in entries) {
            val parsed = parse(entry)
            if (parsed == null) malformed(entry) else put(parsed.first, parsed.second)
        }
    }

    /** The map as `plugins.preferred` entries, sorted by source so a re-write doesn't reorder the file. */
    fun entries(choices: Map<String, Uuid>): List<String> = choices.entries.sortedBy { it.key }.map { "${it.key}=${it.value}" }

    /** Why `plugins.preferred` = [entries] isn't valid, or null when it is. */
    fun invalid(entries: List<String>): String? {
        if (entries.any { parse(it) == null }) return "expected category/item=<plugin uuid> entries " +
            "(e.g. weather/location=00000000-0000-0000-0001-000000000002)"
        val sources = entries.mapNotNull { parse(it)?.first }
        return sources.groupBy { it }.filter { it.value.size > 1 }.keys.firstOrNull()?.let { "$it is named twice" }
    }

    /** The source the Weather app and timeline pins are fed from. */
    const val WEATHER = "${WeatherPlugin.CATEGORY}/${WeatherPlugin.ITEM_LOCATION}"
}

/**
 * Bring libpebble3's choices ([current], `preferredSourcePlugins`) to stoandl.conf's ([wanted]): [set] each source
 * whose choice differs, null for one stoandl.conf no longer names. Only on a difference, since libpebble3 writes
 * its Java Preferences on every set. Returns the sources that changed.
 */
internal fun projectPreferredSources(
    wanted: Map<String, Uuid>,
    current: Map<String, Uuid>,
    set: (category: String, item: String, pluginUuid: Uuid?) -> Unit,
): Set<String> {
    val changed = (wanted.keys + current.keys).filterTo(LinkedHashSet()) { wanted[it] != current[it] }
    for (source in changed) set(source.substringBefore('/'), source.substringAfter('/'), wanted[source])
    return changed
}
