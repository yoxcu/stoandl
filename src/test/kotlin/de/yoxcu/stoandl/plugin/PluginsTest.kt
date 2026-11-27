@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.ext.ExtensionPlugin
import de.yoxcu.stoandl.ext.ExtensionPluginManifest
import de.yoxcu.stoandl.ext.extensionPluginUuid
import de.yoxcu.stoandl.secret.FileSecretStore
import io.rebble.libpebblecommon.database.entity.AppDataUsageEntity
import io.rebble.libpebblecommon.database.entity.LockerAppPermission
import io.rebble.libpebblecommon.database.entity.PluginActionLogEntity
import io.rebble.libpebblecommon.permissions.AppPermissionStatus
import io.rebble.libpebblecommon.permissions.PermissionKind
import io.rebble.libpebblecommon.permissions.PluginDefinedPermission
import io.rebble.libpebblecommon.permissions.PermissionStatus
import io.rebble.libpebblecommon.permissions.byApp
import io.rebble.libpebblecommon.plugin.CellGenerations
import io.rebble.libpebblecommon.plugin.Connections
import io.rebble.libpebblecommon.plugin.IconPixelSize
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.plugin.SourceUpdate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** stoandl's side of plugins: extension-served plugins, secure storage, phone state, permission wording. */
class PluginsTest {
    private val manifestJson = """
        {"description":"Rooms with unread messages","sources":[{"category":"messages","items":["room"],
          "properties":{"name":["shortText"],"unread":["numericValue","shortText"]},"supportsMultiple":true,
          "callerPermissions":[{"name":"Notifications"}],"suggestedRefreshIntervalSec":60}],
         "actions":[{"name":"mark_read","description":"Mark a room read","targets":["messages/room"]}]}
    """.trimIndent()

    @Test
    fun `an extension's plugin block parses like a pbw manifest's`() {
        val m = assertNotNull(ExtensionPluginManifest.parse(Json.parseToJsonElement(manifestJson)))
        assertEquals("messages", m.sources.single().category)
        assertEquals(listOf("mark_read"), m.actions.map { it.name })
        assertNull(ExtensionPluginManifest.parse(Json.parseToJsonElement("{}")), "nothing served: no plugin")
        assertEquals(extensionPluginUuid("matrix"), extensionPluginUuid("matrix"))
        assertNotEquals(extensionPluginUuid("matrix"), extensionPluginUuid("hue"))
    }

    @Test
    fun `reads and actions go over the extension's pipe`() = runBlocking<Unit> {
        val calls = mutableListOf<String>()
        val plugin = ExtensionPlugin("matrix", assertNotNull(ExtensionPluginManifest.parse(Json.parseToJsonElement(manifestJson))), "Matrix",
            request = { method, params ->
                calls += "$method ${params["category"]?.jsonPrimitive?.content ?: params["action"]?.jsonPrimitive?.content}"
                if (method == "readSource") Json.parseToJsonElement("""{"pluginUuid":"x","instances":[{"instanceId":"!a","properties":{"name":{"shortText":{"text":"Family"}}}}]}""")
                else Json.parseToJsonElement("""{"ok":true,"text":"Done"}""")
            },
            changes = MutableSharedFlow(),
        )
        assertTrue(plugin.serves("messages", "room"))
        val env = plugin.observe("messages", "room").first()
        assertEquals(plugin.pluginUuid.toString(), env.pluginUuid)
        assertEquals("!a", env.instances.single().instanceId)
        assertEquals(true, plugin.invoke("mark_read", JsonObject(emptyMap())).ok)
        assertEquals(false, plugin.invoke("nope", JsonObject(emptyMap())).ok)
        assertEquals(listOf("readSource messages", "invokeAction mark_read"), calls)
        assertEquals(PluginKind.EXTENSION, kindOf(plugin))
    }

    @Test
    fun `a subscriber's limit and icon size reach the extension, its answer the subscriber`() = runBlocking<Unit> {
        val seen = mutableListOf<JsonObject>()
        val plugin = ExtensionPlugin("matrix", assertNotNull(ExtensionPluginManifest.parse(Json.parseToJsonElement(manifestJson))), "Matrix",
            request = { method, params ->
                seen += params
                if (method == "readSource") Json.parseToJsonElement("""{"pluginUuid":"x","instances":[]}""")
                else Json.parseToJsonElement("""{"ok":true,"text":"Done"}""")
            },
            changes = MutableSharedFlow(),
        )
        // Through Plugin's own entry, as libpebble3's PluginClient calls it.
        val update = plugin.observe("messages", "room", listOf("name"), IconPixelSize(20, 20), limit = 3, prompt = true).first()
        assertTrue(update is SourceUpdate.Data)
        val p = seen.single()
        assertEquals(3, p["limit"]?.jsonPrimitive?.int)
        assertEquals("name", p["properties"]?.jsonArray?.single()?.jsonPrimitive?.content)
        assertEquals(20, p["iconPixelSize"]?.jsonObject?.get("w")?.jsonPrimitive?.int)
        seen.clear()
        assertEquals(true, plugin.invoke("mark_read", JsonObject(emptyMap()), prompt = false).ok)
        assertEquals("mark_read", seen.single()["action"]?.jsonPrimitive?.content)
        seen.clear()
        plugin.observe("messages", "room").first()
        assertNull(seen.single()["limit"], "no limit asked for: none sent")
    }

    @Test
    fun `plugin secrets are kept per plugin and destroyed together`() = runBlocking<Unit> {
        val store = FileSecretStore(Files.createTempFile("secrets", "").toFile())
        val secrets = PluginSecretStore(store)
        val a = secrets.forPlugin(Uuid.random()); val b = secrets.forPlugin(Uuid.random())
        a.set("token", "t-a"); a.set("refresh", "r-a"); b.set("token", "t-b")
        assertEquals("t-a", a.get("token"))
        a.destroy()
        assertNull(a.get("token")); assertNull(a.get("refresh"))
        assertEquals("t-b", b.get("token"))
    }

    @Test
    fun `phone state maps NetworkManager and ModemManager values`() {
        assertEquals(Connections.WIFI, connectionOf("802-11-wireless", 70))
        assertEquals(Connections.CELLULAR, connectionOf("gsm", 70))
        assertEquals(Connections.NONE, connectionOf("802-11-wireless", 20))
        assertNull(connectionOf("802-3-ethernet", 70))
        assertEquals(CellGenerations.FOUR_G, cellGenerationOf(1L shl 14))
        assertEquals(CellGenerations.FIVE_G, cellGenerationOf((1L shl 14) or (1L shl 15)))
        assertEquals(CellGenerations.THREE_G, cellGenerationOf(1L shl 8))
        assertEquals(CellGenerations.TWO_G, cellGenerationOf(1L shl 4))
        assertEquals(CellGenerations.NONE, cellGenerationOf(0))
    }

    @Test
    fun `permission keys read as words`() {
        assertEquals("Send data to api.example.com", labelOf("Internet/api.example.com"))
        assertEquals("Your location", labelOf("Location"))
        assertEquals("Control your lights (via Hue)", labelOf("abc:HomeControl", mapOf("abc:HomeControl" to "Control your lights (via Hue)")))
        // Permissions this libpebble3 added read as words too, with their scope where they have one.
        assertEquals("Your health data", labelOf("Health"))
        assertEquals("Use the watch's microphone", labelOf("WatchMicrophone"))
        assertEquals("Your notifications", labelOf("Notifications"))
        assertEquals("Your notifications from org.kde.neochat", labelOf("Notifications/org.kde.neochat"))
        assertEquals("Read /home/u/notes", labelOf("ReadFiles//home/u/notes"))
        assertEquals("Change your files", labelOf("WriteFiles"))
        assertEquals("Ring this device to find it", labelOf("FindMyPhone"))
    }

    @Test
    fun `an app libpebble3 hasn't read yet lists every row as blocked`() {
        val rows = listOf(row(appA, "Location"), row(appA, "Calendar", granted = true))
        assertEquals(listOf("Calendar" to "blocked", "Location" to "blocked"),
            permissionRecords(rows, emptyList()).map { (r, s) -> r.permission to s })
    }

    private val appA = Uuid.parse("11111111-1111-1111-1111-111111111111")
    private val appB = Uuid.parse("22222222-2222-2222-2222-222222222222")
    private fun row(app: Uuid, key: String, granted: Boolean? = null, at: Long = 0, seen: Long? = null, asked: Long? = at) =
        LockerAppPermission(app, key, granted, requestedAtMs = at, seenAtMs = seen, askedAtMs = asked)

    @Test
    fun `perms list shows the effective status, blocked where libpebble3 lists none`() {
        val rows = listOf(row(appA, "Location"), row(appA, "Internet/x.org"), row(appA, "Calendar", granted = true),
            row(appA, "Contacts", granted = false), row(appA, "LegacyPebbleKit", granted = true))
        val statuses = listOf(
            AppPermissionStatus(appA, "Location", PermissionStatus.AllowedAutomatically),
            AppPermissionStatus(appA, "Internet/x.org", PermissionStatus.Waiting),
            AppPermissionStatus(appA, "Calendar", PermissionStatus.Granted),
            AppPermissionStatus(appA, "Contacts", PermissionStatus.Denied),
        )
        assertEquals(
            listOf("Calendar" to "granted", "Contacts" to "denied", "Internet/x.org" to "waiting",
                "LegacyPebbleKit" to "blocked", "Location" to "auto"),
            permissionRecords(rows, statuses).map { (r, s) -> r.permission to s },
        )
    }

    @Test
    fun `a record ends in the app's reason and whether it needs it, empty where it doesn't say`() {
        val declared = LockerAppPermission(appA, "Location", null, requestedAtMs = 0, reason = "Local\tweather\nand tides  ", required = true)
        assertEquals(listOf("Local weather and tides", "required"), declarationColumns(declared))
        assertEquals(listOf("", "optional"), declarationColumns(declared.copy(reason = null, required = false)))
        assertEquals(listOf("", ""), declarationColumns(row(appA, "Location")), "no word from the app is not optional")
        assertEquals("dangerous", kindLabel("Notifications"))
        assertEquals("dangerous", kindLabel("Notifications/org.kde.neochat"))
        assertEquals("read", kindLabel("Location"))
        assertEquals("exfiltrating", kindLabel("abc:SendIt", mapOf("abc:SendIt" to PluginDefinedPermission(
            "abc:SendIt", appA, "Sender", "Send it", PermissionKind.Exfiltrating))), "a plugin's own kind")
    }

    // libpebble3 builds these rows itself (internal constructor); a test has to go round it.
    private fun usage(app: Uuid, key: String, connection: String, requests: Long, sent: Long, received: Long,
                      declared: Boolean = true, day: Int = 20_000): AppDataUsageEntity =
        AppDataUsageEntity::class.java.constructors.single { it.parameterCount == 8 }
            .newInstance(app, key, day, connection, declared, requests, sent, received) as AppDataUsageEntity

    @Test
    fun `data usage is one record per app and domain, the real domain, mobile only from cellular`() {
        val rows = listOf(
            usage(appA, "Internet/query1.finance.yahoo.com", Connections.WIFI, 10, 100, 1000),
            usage(appA, "Internet/query1.finance.yahoo.com", Connections.CELLULAR, 2, 20, 200, day = 20_001),
            usage(appA, "Internet/home.example", "Unknown", 1, 5, 5, declared = false),
            usage(appB, "LocalNetwork", Connections.WIFI, 40, 4000, 40000),
        )
        val names = mapOf(appA to "Sto\tcks")
        assertEquals(
            listOf(
                "$appB\t$appB\tLocalNetwork\ttrue\t40\t4000\t40000\t0",
                "$appA\tSto cks\tInternet/query1.finance.yahoo.com\ttrue\t12\t120\t1200\t220",
                // Undeclared: the domain itself, not upstream's hashed analytics key; Unknown isn't mobile.
                "$appA\tSto cks\tInternet/home.example\tfalse\t1\t5\t5\t0",
            ),
            usageRecords(rows.byApp()) { names[it] },
        )
        assertEquals(listOf(1, 7, 30, 30), listOf(0, 7, 30, 365).map(::usageDays), "today at least, at most what is kept")
    }

    @Test
    fun `the plugin action log keeps its order, names what it can and flattens its text`() {
        val weather = Uuid.parse("00000000-0000-0000-0001-000000000002")
        val rows = listOf(
            PluginActionLogEntity(atMs = 2000, appUuid = appA, pluginUuid = weather, action = "refresh", args = "",
                error = "TIMEOUT: no\nanswer"),
            PluginActionLogEntity(atMs = 1000, appUuid = appB, pluginUuid = appA, action = "set", args = "{\"a\":\"x\ty\"}", error = null),
        )
        assertEquals(
            listOf(
                "2000\t$appA\tStocks\t$weather\tWeather\trefresh\t\tTIMEOUT: no answer",
                "1000\t$appB\t$appB\t$appA\t$appA\tset\t{\"a\":\"x y\"}\t",
            ),
            actionLogRecords(rows, { if (it == appA) "Stocks" else null }) { if (it == weather) "Weather" else null },
        )
    }

    @Test
    fun `the action log names plugins with plugins off, a disabled built-in and a pbw's from the locker`() {
        val weather = Uuid.parse("00000000-0000-0000-0001-000000000002")
        val music = Uuid.parse("00000000-0000-0000-0001-000000000003")
        val gone = Uuid.parse("11111111-2222-3333-4444-555555555555")
        fun meta(uuid: Uuid, name: String) = PluginMetadata(uuid, name, "", emptyList(), emptyList())
        val natives = listOf(meta(weather, "Weather"), meta(music, "Music"))
        val locker = mapOf(appA to "Stocks", appB to "Hue")
        // Plugins off: the registry lists nothing, yet every row still has its plugin's name.
        val off = pluginNames(live = emptyList(), natives = natives, locker = locker)
        assertEquals(listOf("Weather", "Music", "Hue", null), listOf(weather, music, appB, gone).map { off[it] })
        // On, the registry's own name wins over the locker title.
        assertEquals("Hue lights", pluginNames(listOf(meta(appB, "Hue lights")), natives, locker)[appB])
        val rows = listOf(PluginActionLogEntity(atMs = 1, appUuid = appA, pluginUuid = weather, action = "refresh", args = "", error = null))
        assertEquals(listOf("1\t$appA\tStocks\t$weather\tWeather\trefresh\t\t"), actionLogRecords(rows, locker::get, off::get))
    }

    @Test
    fun `pending covers apps that aren't running, oldest first, and keeps put-off requests`() {
        val rows = listOf(
            row(appB, "Location", at = 30),
            row(appA, "Internet/x.org", at = 20, seen = 25),
            row(appA, "Location", at = 10),
            row(appA, "Calendar", at = 5),             // allowed automatically: not pending
            row(appB, "Contacts", granted = true, at = 1),
        )
        val statuses = mapOf(
            appA to listOf(AppPermissionStatus(appA, "Internet/x.org", PermissionStatus.Waiting),
                AppPermissionStatus(appA, "Location", PermissionStatus.Waiting),
                AppPermissionStatus(appA, "Calendar", PermissionStatus.AllowedAutomatically)),
            appB to listOf(AppPermissionStatus(appB, "Location", PermissionStatus.Waiting),
                AppPermissionStatus(appB, "Contacts", PermissionStatus.Granted)),
        )
        val pending = pendingRequests(rows, statuses, running = setOf(appB))
        assertEquals(listOf("Location@A", "Internet/x.org@A", "Location@B"),
            pending.map { "${it.row.permission}@${if (it.row.appUuid == appA) "A" else "B"}" })
        assertEquals(listOf(false, false, true), pending.map { it.running })
        assertEquals(listOf(null, 25L, null), pending.map { it.row.seenAtMs })
        assertTrue(pendingRequests(rows, emptyMap(), emptySet()).isEmpty(), "an app libpebble3 doesn't know asks nothing")
    }

    @Test
    fun `an optional permission the app hasn't used yet isn't pending`() {
        val rows = listOf(
            row(appA, "Internet/x.org", at = 10),               // required: asked at install
            row(appA, "Location", at = 10, asked = null),      // optional, never used
        )
        val statuses = mapOf(appA to listOf(AppPermissionStatus(appA, "Internet/x.org", PermissionStatus.Waiting),
            AppPermissionStatus(appA, "Location", PermissionStatus.Waiting)))
        assertEquals(listOf("Internet/x.org"), pendingRequests(rows, statuses, emptySet()).map { it.row.permission })
    }
}

class LocalPluginOAuthTest {
    @Test
    fun `a connector needs a client, both endpoints and a loopback redirect`() {
        val ok = mapOf("client_id" to "abc", "authorize_url" to "https://todoist.com/oauth/authorize",
            "token_url" to "https://todoist.com/oauth/access_token", "redirect_uri" to "http://127.0.0.1:47811/oauth", "scope" to "data:read_write")
        val c = assertNotNull(OAuthConnector.parse("todoist", ok))
        assertEquals("data:read_write", c.scope)
        assertNull(OAuthConnector.parse("todoist", ok - "client_id"))
        assertNull(OAuthConnector.parse("todoist", ok + ("redirect_uri" to "https://example.com/cb")), "only loopback redirects")
    }

    @Test
    fun `refreshing without a stored token asks to sign in again`() = runBlocking<Unit> {
        val dir = Files.createTempDirectory("oauth").toFile()
        java.io.File(dir, "todoist.conf").writeText("""
            client_id = abc
            authorize_url = https://todoist.com/oauth/authorize
            token_url = https://127.0.0.1:1/token
            redirect_uri = http://127.0.0.1:47811/oauth
        """.trimIndent())
        val oauth = LocalPluginOAuth(dir, FileSecretStore(Files.createTempFile("s", "").toFile())) { _, _ -> }
        assertNotNull(oauth.connector("todoist"))
        assertNull(oauth.connector("../etc"))
        val e = runCatching { oauth.refresh("p", "todoist", "nohandle") }.exceptionOrNull()
        assertEquals("AUTH_REQUIRED", (e as io.rebble.libpebblecommon.plugin.PluginNativeException).code)
    }
}
