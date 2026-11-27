@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.DATA_USAGE_KEPT_DAYS
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.LockerAppPermissionDao
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.database.entity.PluginActionLogEntity
import io.rebble.libpebblecommon.permissions.AppDataUsageSummary
import io.rebble.libpebblecommon.permissions.AppPermissionStatus
import io.rebble.libpebblecommon.permissions.byApp
import io.rebble.libpebblecommon.permissions.PermissionKind
import io.rebble.libpebblecommon.permissions.PluginDefinedPermission
import io.rebble.libpebblecommon.permissions.permissionKind
import io.rebble.libpebblecommon.permissions.PermissionStatus
import io.rebble.libpebblecommon.permissions.domainOf
import io.rebble.libpebblecommon.permissions.fileScopeOf
import io.rebble.libpebblecommon.permissions.packageOf
import io.rebble.libpebblecommon.permissions.permissionOf
import io.rebble.libpebblecommon.plugin.ActionResult
import io.rebble.libpebblecommon.plugin.JsPlugin
import io.rebble.libpebblecommon.plugin.NativePlugin
import io.rebble.libpebblecommon.plugin.Plugin
import io.rebble.libpebblecommon.plugin.PluginCaller
import io.rebble.libpebblecommon.plugin.PluginErrors
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.plugin.PluginPermissions
import io.rebble.libpebblecommon.plugin.SourceEnvelope
import io.rebble.libpebblecommon.plugin.SourceUpdate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/** How long a one-shot source read (D-Bus `PluginRead`) waits for the plugin's first envelope. */
private const val READ_TIMEOUT_MS = 15_000L

/** A plugin as stoandl lists it: built into the daemon, shipped in a .pbw, or served by an extension. */
enum class PluginKind { BUILTIN, PBW, EXTENSION }

/**
 * What an extension reaches of the plugins (`listPlugins`, `readPlugin`, `invokePlugin`), as the host: an
 * installed extension is trusted like the CLI, so a watchapp's permission checks don't apply, and asking the
 * user before an action is the extension's job. Each answer is `ok:<payload>` or `off:` / `notfound:` /
 * `notready:` / `error:` (and `failed:` for an action), as for the D-Bus methods. Each call blocks.
 */
interface HostPluginAccess {
    /** The plugins, their sources and their actions as a JSON array: `ok:[…]`. */
    fun catalog(): String
    fun read(category: String, item: String, preferredPlugin: String?, properties: List<String>? = null,
             forWhom: String = "the CLI/GUI"): String
    /** [timeout] null leaves it to the plugin (a .pbw plugin's request gives up after 20 s on its own). */
    fun invoke(pluginUuid: String, action: String, argsJson: String, forWhom: String = "the CLI/GUI",
               timeout: Duration? = null): String
}

/** Implemented by the plugins extensions serve, so the list can tell them apart. */
interface ExtensionBackedPlugin {
    val extensionName: String
}

fun kindOf(p: Plugin): PluginKind = when (p) {
    is ExtensionBackedPlugin -> PluginKind.EXTENSION
    is JsPlugin -> PluginKind.PBW
    is NativePlugin -> PluginKind.BUILTIN
    else -> PluginKind.PBW
}

/**
 * The D-Bus face of plugins and app permissions (`Plugin*`, `Perm*`), over libpebble3's `Plugins` and
 * AppPermissions. The CLI and GUI act for the user, so reading a source or invoking an action here goes as
 * the host ([PluginCaller.Host]), which skips the callers' permission checks a watchapp would face; every
 * such call is logged.
 *
 * [plugins] is the registry's instances (`JvmLibPebble.plugins()`): libpebble3's public listing only has
 * [PluginMetadata], which can't tell a pbw's plugin from a built-in or an extension's. [appNames] is every locker
 * entry's title by uuid, one locker read per call: a reply that names many apps reads it once.
 */
internal class PluginControl(
    private val libPebble: () -> LibPebble?,
    private val plugins: () -> List<Plugin>,
    private val permissionDao: () -> LockerAppPermissionDao?,
    private val appNames: () -> Map<Uuid, String>,
    private val enabled: () -> Boolean,
) : HostPluginAccess {
    private val json = Json { encodeDefaults = false; explicitNulls = false }

    private fun appName(app: Uuid): String? = appNames()[app]

    /** `uuid\tkind\tname\tdescription\tsources\tactions\tpreferredFor` per plugin (sources as `category/item`
     *  and actions as names, comma-separated; preferredFor the sources it is the user's choice for,
     *  `plugins.preferred`). Empty while plugins are off. */
    fun list(): List<String> {
        val lp = libPebble() ?: return emptyList()
        if (!enabled()) return emptyList()
        val preferred = lp.preferredSourcePlugins.value
        return plugins().sortedWith(compareBy({ kindOf(it).ordinal }, { it.name.lowercase() })).map { p ->
            val served = p.sources.flatMap { s -> s.items.map { "${s.category}/$it" } }
            val actions = p.actions.joinToString(",") { it.name }
            val preferredFor = served.filter { preferred[it] == p.pluginUuid }.joinToString(",")
            listOf(p.pluginUuid.toString(), kindOf(p).name.lowercase(), p.name.clean(), p.description.clean(),
                served.joinToString(","), actions, preferredFor).joinToString("\t")
        }
    }

    /** Every plugin as `{uuid, kind, name, description, sources: [{category, item, properties, multiple}],
     *  actions: [{name, description?, parameters?, targets?, destructive?}]}`, in [list]'s order. */
    override fun catalog(): String {
        if (libPebble() == null) return "notready:no watch daemon state yet"
        if (!enabled()) return "off:plugins are off (plugins.enabled)"
        val all = plugins().sortedWith(compareBy({ kindOf(it).ordinal }, { it.name.lowercase() }))
        return "ok:" + buildJsonArray {
            all.forEach { p ->
                addJsonObject {
                    put("uuid", p.pluginUuid.toString())
                    put("kind", kindOf(p).name.lowercase())
                    put("name", p.name)
                    put("description", p.description)
                    putJsonArray("sources") {
                        p.sources.forEach { s ->
                            s.items.forEach { item ->
                                addJsonObject {
                                    put("category", s.category); put("item", item)
                                    putJsonArray("properties") { s.properties.keys.forEach { add(it) } }
                                    put("multiple", s.supportsMultiple)
                                }
                            }
                        }
                    }
                    putJsonArray("actions") {
                        p.actions.forEach { a ->
                            addJsonObject {
                                put("name", a.name)
                                if (a.description.isNotBlank()) put("description", a.description)
                                a.parameters?.let { put("parameters", it) }
                                if (a.targets.isNotEmpty()) putJsonArray("targets") { a.targets.forEach { add(it) } }
                                if (a.destructive) put("destructive", true)
                            }
                        }
                    }
                }
            }
        }.toString()
    }

    /** One envelope of `category/item` as JSON: `ok:<json>`, `off:`, `notfound:` or `error:`. Blocks. Only
     *  [properties] when given (those the source declares). */
    override fun read(category: String, item: String, preferredPlugin: String?, properties: List<String>?, forWhom: String): String = runBlocking {
        val lp = libPebble() ?: return@runBlocking "notready:no watch daemon state yet"
        if (!enabled()) return@runBlocking "off:plugins are off (plugins.enabled)"
        val plugin = sourcePlugin(lp, category, item, preferredPlugin?.takeIf { it.isNotBlank() })
            ?: return@runBlocking "notfound:no plugin serves $category/$item"
        log.info { "PluginRead $category/$item from ${plugin.name} (for $forWhom)" }
        when (val update = lp.read(PluginCaller.Host(), plugin, category, item, properties, READ_TIMEOUT_MS.milliseconds)) {
            is SourceUpdate.Data -> "ok:" + json.encodeToString(SourceEnvelope.serializer(), update.envelope)
            is SourceUpdate.Error -> readError(plugin, update)
        }
    }

    /** Invoke [action] of [pluginUuid] with [argsJson]: `ok:<text>`, `failed:<code> <message>` (`failed:TIMEOUT …`
     *  past [timeout]), `off:`, `notfound:` or `error:`. Blocks. */
    override fun invoke(pluginUuid: String, action: String, argsJson: String, forWhom: String, timeout: Duration?): String = runBlocking {
        val lp = libPebble() ?: return@runBlocking "notready:no watch daemon state yet"
        if (!enabled()) return@runBlocking "off:plugins are off (plugins.enabled)"
        val all = lp.getAllPlugins()
        // Exact: an action never falls back to another plugin (a name is the CLI's convenience).
        val plugin = all.firstOrNull { it.pluginUuid.toString() == pluginUuid } ?: all.firstOrNull { it.name.equals(pluginUuid, true) }
            ?: return@runBlocking "notfound:no plugin '$pluginUuid'"
        if (plugin.action(action) == null) return@runBlocking "notfound:${plugin.name} has no action '$action'"
        val args = try {
            if (argsJson.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(argsJson).jsonObject
        } catch (e: Exception) {
            return@runBlocking "error:arguments are not a JSON object: ${e.message}"
        }
        log.info { "PluginInvoke ${plugin.name}.$action (for $forWhom)" }
        val r: ActionResult = lp.invoke(PluginCaller.Host(), plugin, action, args, timeout)
        if (r.ok) "ok:${r.text.orEmpty().clean()}" else "failed:${r.code.orEmpty()} ${r.message.orEmpty()}".clean()
    }

    /** `key\tstatus\tkind\tlabel\tlastUsedMs\treason\trequired` for each permission [app] asked for or was
     *  decided, with the effective status (see [effectiveStatus]) and the app's own words (see [declarationColumns]). */
    fun permissions(app: Uuid): List<String> = runBlocking {
        val rows = permissionDao()?.getByAppUuid(app) ?: return@runBlocking emptyList()
        // Null until the app's pbw has been read: then libpebble3 can't say yet, and every row reads as blocked.
        val statuses = libPebble()?.appPermissionStatuses(app)?.first().orEmpty()
        val defined = pluginDefinitions()
        val labels = defined.mapValues { (_, d) -> d.label }
        permissionRecords(rows, statuses).map { (r, status) ->
            (listOf(r.permission, status, kindLabel(r.permission, defined), labelOf(r.permission, labels).clean(),
                (r.lastUsedAtMs ?: 0L).toString()) + declarationColumns(r)).joinToString("\t")
        }
    }

    /** Requests waiting for an answer from every installed app, running or not:
     *  `appUuid\tappName\tkey\tlabel\trequestedAtMs\trunning\tseen\treason\trequired`. */
    fun pending(): List<String> = runBlocking {
        val lp = libPebble() ?: return@runBlocking emptyList()
        val rows = permissionDao()?.allFlow()?.first() ?: return@runBlocking emptyList()
        val running = lp.activePermissionRequests().first().map { it.appUuid }.toSet()
        val statuses = rows.filter { it.granted == null }.map { it.appUuid }.distinct()
            .associateWith { lp.appPermissionStatuses(it).first().orEmpty() }
        val defined = pluginDefinitions().mapValues { (_, d) -> d.label }
        val names = appNames()
        pendingRequests(rows, statuses, running).map { r ->
            (listOf(r.row.appUuid.toString(), (names[r.row.appUuid] ?: r.row.appUuid.toString()).clean(), r.row.permission,
                labelOf(r.row.permission, defined).clean(), r.row.requestedAtMs.toString(), r.running.toString(),
                (r.row.seenAtMs != null).toString()) + declarationColumns(r.row)).joinToString("\t")
        }
    }

    /** Decide [key] for [app]: `allow`, `deny`, `reset` (back to undecided) or `later` (stop asking about a
     *  waiting request without deciding it; a blank [key] means all of the app's). `ok:` / `notfound:` / `error:`. */
    fun set(app: Uuid, key: String, decision: String): String = runBlocking {
        val lp = libPebble() ?: return@runBlocking "notready:no watch daemon state yet"
        val d = decision.lowercase()
        if (key.isBlank() && d != "later") return@runBlocking "error:name the permission to $d"
        when (d) {
            "allow", "deny" -> {
                lp.setPermissionDecisions(app, mapOf(key to (d == "allow")))
                log.info { "Permission $key for ${appName(app) ?: app}: $d" }
                "ok:$key ${d}ed"
            }
            "reset" -> {
                val dao = permissionDao() ?: return@runBlocking "error:no permission store"
                val row = dao.getByAppUuid(app).firstOrNull { it.permission == key }
                    ?: return@runBlocking "notfound:${appName(app) ?: app} has no permission $key"
                dao.insertOrReplace(row.copy(granted = null, decidedAtMs = null, seenAtMs = null))
                "ok:$key reset"
            }
            "later" -> {
                val waiting = lp.appPermissionStatuses(app).first().orEmpty()
                    .filter { it.status == PermissionStatus.Waiting }.map { it.permission }
                val keys = if (key.isBlank()) waiting else waiting.filter { it == key }
                if (keys.isEmpty()) return@runBlocking "notfound:${appName(app) ?: app} has nothing waiting${if (key.isBlank()) "" else " for $key"}"
                lp.markPermissionRequestsSeen(app, keys)
                log.info { "Permission request${if (keys.size > 1) "s" else ""} from ${appName(app) ?: app} put off: ${keys.joinToString()}" }
                "ok:${keys.joinToString()} put off"
            }
            else -> "error:decision must be allow, deny, reset or later"
        }
    }

    /** What each app sent and received over the last [days] days (today included; clamped to the 30 libpebble3
     *  keeps), one record per app and permission, the heaviest app first:
     *  `appUuid\tappName\tpermission\tdeclared\trequests\tsentBytes\treceivedBytes\tmobileBytes`. Recorded
     *  whether plugins are on or off. */
    fun dataUsage(days: Int): List<String> = runBlocking {
        val lp = libPebble() ?: return@runBlocking emptyList()
        usageRecords(lp.appDataUsage(usageDays(days)).first().byApp(), appNames()::get)
    }

    /** What apps had plugins do, newest first, only [app]'s if set:
     *  `atMs\tappUuid\tappName\tpluginUuid\tpluginName\taction\targs\terror`. Kept while plugins are off, and
     *  so are the plugins' names (see [pluginNames]). */
    fun actionLog(app: Uuid?): List<String> = runBlocking {
        val lp = libPebble() ?: return@runBlocking emptyList()
        val apps = appNames()
        val names = pluginNames(plugins().map { it.metadata }, lp.nativePlugins().first(), apps)
        actionLogRecords(lp.pluginActionLog(callerUuid = app).first(), apps::get, names::get)
    }

    /** What answers a read of [category]/[item]: [preferred] (a uuid) if it serves it, else libpebble3's
     *  choice (the user's preferred plugin for the source, else built-ins first, then by name). */
    private fun sourcePlugin(lp: LibPebble, category: String, item: String, preferred: String?): PluginMetadata? =
        preferred?.let { uuid -> lp.getAllPlugins().firstOrNull { it.pluginUuid.toString() == uuid && it.serves(category, item) } }
            ?: lp.sourcePlugin(category, item)

    private fun readError(plugin: PluginMetadata, e: SourceUpdate.Error): String =
        if (e.code == PluginErrors.TIMEOUT) "error:${plugin.name} gave no data within ${READ_TIMEOUT_MS / 1000} s"
        else "error:${plugin.name}: ${e.code} ${e.message}".clean()

    private suspend fun pluginDefinitions(): Map<String, PluginDefinedPermission> =
        libPebble()?.pluginPermissions()?.first() ?: emptyMap()
}

/** One line of a tab-separated record: app-supplied text (names, reasons) may hold tabs and line breaks. */
private fun String.clean() = replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')

/** The days a data-usage read covers: at least today, at most what libpebble3 keeps. */
internal fun usageDays(days: Int): Int = days.coerceIn(1, DATA_USAGE_KEPT_DAYS)

/**
 * [apps] (libpebble3's `byApp()`, heaviest first) as `DataUsage` records. The permission is the key the traffic
 * fell under, with the real domain: upstream hashes an undeclared one (`reportableKey`) only for its analytics.
 * mobileBytes is what went over a cellular connection (`Connections.CELLULAR`); nothing else counts as mobile.
 */
internal fun usageRecords(apps: List<AppDataUsageSummary>, appName: (Uuid) -> String?): List<String> =
    apps.flatMap { app ->
        val name = (appName(app.appUuid) ?: app.appUuid.toString()).clean()
        app.byPermission.map { p ->
            listOf(app.appUuid.toString(), name, p.permission.clean(), p.declared.toString(), p.requests.toString(),
                p.sentBytes.toString(), p.receivedBytes.toString(), p.mobileBytes.toString()).joinToString("\t")
        }
    }

/**
 * Each plugin's name for the action log, which outlives the plugin being on: the registry's [live] plugins
 * (empty while plugins are off), else the [natives] (every built-in and extension plugin, disabled ones too), else
 * the [locker] title (a pbw's plugin, on or off). A pbw since removed has none and shows its uuid.
 */
internal fun pluginNames(live: List<PluginMetadata>, natives: List<PluginMetadata>, locker: Map<Uuid, String>): Map<Uuid, String> =
    locker + natives.associate { it.pluginUuid to it.name } + live.associate { it.pluginUuid to it.name }

/** [rows] (newest first) as `PluginActionLog` records; an app or plugin with no name shows its uuid. */
internal fun actionLogRecords(
    rows: List<PluginActionLogEntity>,
    appName: (Uuid) -> String?,
    pluginName: (Uuid) -> String?,
): List<String> = rows.map { r ->
    listOf(r.atMs.toString(), r.appUuid.toString(), appName(r.appUuid) ?: r.appUuid.toString(), r.pluginUuid.toString(),
        pluginName(r.pluginUuid) ?: r.pluginUuid.toString(), r.action, r.args, r.error.orEmpty())
        .joinToString("\t") { it.clean() }
}

/**
 * The `reason\trequired` columns both permission records end in, from the app's manifest as libpebble3 recorded
 * it on the row (and hands on in `AppPermissionStatus`): why it wants it, and `required` / `optional`, or ``
 * where the app doesn't say (which is not the same as optional). A row still blocked keeps its words too.
 */
internal fun declarationColumns(row: LockerAppPermission): List<String> =
    listOf(row.reason.orEmpty().clean().trim(), requiredWord(row.required))

/** [LockerAppPermission.required] in a record: `required`, `optional`, or `` when the app doesn't say. */
internal fun requiredWord(required: Boolean?): String = when (required) {
    true -> "required"
    false -> "optional"
    null -> ""
}

/**
 * What a permission row means now: `granted` / `denied` (the user decided), `auto` (undecided, and the policy
 * allows it), `waiting` (undecided, and the app must ask) or `blocked` (refused whatever the row says: Legacy
 * PebbleKit switched off, global internet for an app that declares its domains, or the app isn't installed).
 */
internal fun effectiveStatus(status: PermissionStatus?): String = when (status) {
    PermissionStatus.Granted -> "granted"
    PermissionStatus.Denied -> "denied"
    PermissionStatus.AllowedAutomatically -> "auto"
    PermissionStatus.Waiting -> "waiting"
    null -> "blocked"
}

/** Each row, sorted by key, with its effective status from libpebble3's [statuses] (which omits the blocked). */
internal fun permissionRecords(
    rows: List<LockerAppPermission>,
    statuses: List<AppPermissionStatus>,
): List<Pair<LockerAppPermission, String>> {
    val byKey = statuses.associate { it.permission to it.status }
    return rows.sortedBy { it.permission }.map { it to effectiveStatus(byKey[it.permission]) }
}

internal data class PendingRequest(val row: LockerAppPermission, val running: Boolean)

/**
 * The rows still [PermissionStatus.Waiting] per app's [statuses] that the app has asked for, oldest request first.
 * An optional permission is waiting from install on, but asks only once the app uses it
 * ([LockerAppPermission.askedAtMs]), as libpebble3's active requests do.
 */
internal fun pendingRequests(
    rows: List<LockerAppPermission>,
    statuses: Map<Uuid, List<AppPermissionStatus>>,
    running: Set<Uuid>,
): List<PendingRequest> = rows
    .filter { r ->
        r.granted == null && r.askedAtMs != null &&
            statuses[r.appUuid].orEmpty().any { it.permission == r.permission && it.status == PermissionStatus.Waiting }
    }
    .sortedBy { it.requestedAtMs }
    .map { PendingRequest(it, it.appUuid in running) }

/** `read`, `write`, `exfiltrating` or `dangerous` (asked even under the Never policy); a plugin's own permission
 *  has the kind it declares. */
internal fun kindLabel(key: String, pluginDefined: Map<String, PluginDefinedPermission> = emptyMap()): String =
    (permissionKind(key, pluginDefined) ?: PermissionKind.Write).name.lowercase()

/** A permission key in words: `Internet/api.example.com` → "Send data to api.example.com". */
internal fun labelOf(key: String, pluginDefined: Map<String, String> = emptyMap()): String {
    pluginDefined[key]?.let { return it }
    domainOf(key)?.let { return "Send data to $it" }
    val file = fileScopeOf(key)
    return when (permissionOf(key)) {
        PluginPermissions.INTERNET -> "Send data over the internet"
        PluginPermissions.GLOBAL_INTERNET -> "Send data anywhere on the internet"
        PluginPermissions.LOCAL_NETWORK -> "Reach devices on the local network"
        PluginPermissions.LOCATION -> "Your location"
        PluginPermissions.WATCH_MICROPHONE -> "Use the watch's microphone"
        PluginPermissions.HEALTH -> "Your health data"
        PluginPermissions.NOTIFICATIONS -> packageOf(key)?.let { "Your notifications from $it" } ?: "Your notifications"
        PluginPermissions.CALENDAR -> "Your calendar"
        PluginPermissions.CONTACTS -> "Your contacts"
        PluginPermissions.TIMELINE -> "Add timeline pins"
        PluginPermissions.SHOW_NOTIFICATIONS -> "Show notifications on the watch"
        PluginPermissions.READ_WATCH_SETTINGS -> "Read watch settings"
        PluginPermissions.WRITE_WATCH_SETTINGS -> "Change watch settings"
        PluginPermissions.READ_MUSIC -> "See what's playing"
        PluginPermissions.CONTROL_MUSIC -> "Control music"
        PluginPermissions.READ_APPS -> "See the apps on the watch"
        PluginPermissions.LAUNCH_APPS -> "Open apps on the watch"
        PluginPermissions.FIND_MY_PHONE -> "Ring this device to find it"
        PluginPermissions.SET_INDEX_ALARMS -> "Set alarms in Index"
        PluginPermissions.SEND_MESSAGES_BEEPER -> "Send messages through Beeper"
        PluginPermissions.WRITE_INDEX_NOTES -> "Write notes in Index"
        PluginPermissions.WRITE_INDEX_REMINDERS -> "Write reminders in Index"
        PluginPermissions.READ_FILES -> file?.let { "Read $it" } ?: "Read your files"
        PluginPermissions.WRITE_FILES -> file?.let { "Change $it" } ?: "Change your files"
        PluginPermissions.LEGACY_PEBBLEKIT -> "Talk to a companion app (PebbleKit)"
        PluginPermissions.PEBBLEKIT_2 -> "Talk to companion app ${key.substringAfter('/', "")}".trim()
        else -> key
    }
}
