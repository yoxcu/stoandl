@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.ext

import de.yoxcu.stoandl.plugin.ExtensionBackedPlugin
import de.yoxcu.stoandl.plugin.HostPluginAccess
import de.yoxcu.stoandl.plugin.PluginControl
import io.rebble.libpebblecommon.connection.FakeLibPebble
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.plugin.ActionDeclaration
import io.rebble.libpebblecommon.plugin.ActionResult
import io.rebble.libpebblecommon.plugin.IconPixelSize
import io.rebble.libpebblecommon.plugin.NativePlugin
import io.rebble.libpebblecommon.plugin.SourceDeclaration
import io.rebble.libpebblecommon.plugin.SourceEnvelope
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration
import kotlin.uuid.Uuid

/** An extension's `listPlugins` / `readPlugin` / `invokePlugin`, against a fake of PluginControl. */
class ExtPluginCallsTest {
    private class FakeAccess(var on: Boolean = true) : HostPluginAccess {
        val calls = mutableListOf<String>()
        override fun catalog() = if (!on) "off:plugins are off (plugins.enabled)"
            else """ok:[{"uuid":"u1","kind":"builtin","name":"Music","sources":[{"category":"music","item":"track"}],"actions":[{"name":"set_playing"}]}]"""
        override fun read(category: String, item: String, preferredPlugin: String?, properties: List<String>?, forWhom: String): String {
            calls += "read $category/$item plugin=$preferredPlugin properties=$properties for $forWhom"
            return when {
                !on -> "off:plugins are off (plugins.enabled)"
                category != "weather" -> "notfound:no plugin serves $category/$item"
                else -> """ok:{"pluginUuid":"w","instances":[{"instanceId":"home","properties":{"name":{"shortText":{"text":"Home"}}}}]}"""
            }
        }
        override fun invoke(pluginUuid: String, action: String, argsJson: String, forWhom: String, timeout: Duration?): String {
            calls += "invoke $pluginUuid.$action $argsJson for $forWhom within $timeout"
            return when {
                !on -> "off:plugins are off (plugins.enabled)"
                action == "set_playing" -> "ok:Paused"
                else -> "failed:PLUGIN_UNAVAILABLE Music has no action $action"
            }
        }
    }

    private fun params(json: String) = Json.parseToJsonElement(json).jsonObject

    private fun result(a: ExtAnswer): JsonObject = assertIs<ExtAnswer.Result>(a).value

    @Test
    fun `a read answers the envelope, as the host`() {
        val access = FakeAccess()
        val r = result(pluginCallAnswer("readPlugin", params("""{"category":"weather","item":"location","properties":["name"]}"""), access, "assistant"))
        assertEquals("Home", r["envelope"]!!.jsonObject["instances"]!!.jsonArray[0].jsonObject["properties"]!!
            .jsonObject["name"]!!.jsonObject["shortText"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("read weather/location plugin=null properties=[name] for extension assistant", access.calls.single())
        assertEquals(ExtAnswer.Error("notfound: no plugin serves music/x"),
            pluginCallAnswer("readPlugin", params("""{"category":"music","item":"x"}"""), access, "assistant"))
        assertEquals(ExtAnswer.Error("readPlugin: missing category or item"),
            pluginCallAnswer("readPlugin", params("""{"category":"weather"}"""), access, "assistant"))
    }

    @Test
    fun `an action answers ok with its text, or the plugin's failure`() {
        val access = FakeAccess()
        val ok = result(pluginCallAnswer("invokePlugin", params("""{"plugin":"u1","action":"set_playing","args":{"on":false}}"""), access, "assistant"))
        assertEquals(true, ok["ok"]!!.jsonPrimitive.boolean)
        assertEquals("Paused", ok["text"]!!.jsonPrimitive.content)
        assertEquals("""invoke u1.set_playing {"on":false} for extension assistant within 20s""", access.calls.single())
        val failed = result(pluginCallAnswer("invokePlugin", params("""{"plugin":"u1","action":"skip"}"""), access, "assistant"))
        assertEquals(false, failed["ok"]!!.jsonPrimitive.boolean)
        assertEquals("PLUGIN_UNAVAILABLE", failed["code"]!!.jsonPrimitive.content)
        assertEquals("Music has no action skip", failed["message"]!!.jsonPrimitive.content)
        assertEquals(ExtAnswer.Error("invokePlugin: args must be an object"),
            pluginCallAnswer("invokePlugin", params("""{"plugin":"u1","action":"x","args":[1]}"""), access, "assistant"))
    }

    @Test
    fun `the list carries every plugin's sources and actions`() {
        val r = result(pluginCallAnswer("listPlugins", null, FakeAccess(), "assistant"))
        val music = r["plugins"]!!.jsonArray.single().jsonObject
        assertEquals("Music", music["name"]!!.jsonPrimitive.content)
        assertEquals("set_playing", music["actions"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `with plugins off every call is the error off`() {
        val access = FakeAccess(on = false)
        assertEquals(ExtAnswer.Error("off"), pluginCallAnswer("listPlugins", null, access, "assistant"))
        assertEquals(ExtAnswer.Error("off"),
            pluginCallAnswer("readPlugin", params("""{"category":"weather","item":"location"}"""), access, "assistant"))
        assertEquals(ExtAnswer.Error("off"),
            pluginCallAnswer("invokePlugin", params("""{"plugin":"u1","action":"set_playing"}"""), access, "assistant"))
        // A daemon built without plugin access (no PluginControl) answers the same.
        assertEquals(ExtAnswer.Error("off"), pluginCallAnswer("listPlugins", null, null, "assistant"))
    }

    /** A built-in-like plugin with one source and one action, and one an extension serves. */
    private class FakePlugin(
        override val name: String,
        override val pluginUuid: Uuid,
        override val sources: List<SourceDeclaration>,
        override val actions: List<ActionDeclaration> = emptyList(),
    ) : NativePlugin {
        override val description = "$name things"
        override fun observe(category: String, item: String, properties: List<String>?, iconPixelSize: IconPixelSize?, limit: Int?) =
            emptyFlow<SourceEnvelope>()
    }

    private val music = FakePlugin("Music", Uuid.parse("00000000-0000-0000-0000-00000000aaaa"),
        listOf(SourceDeclaration("music", listOf("track"), properties = mapOf("title" to listOf("shortText"), "playing" to listOf("boolean")))),
        listOf(ActionDeclaration("set_playing", "Resume or pause playback.",
            parameters = Json.parseToJsonElement("""{"type":"object","properties":{"on":{"type":"boolean"}}}""").jsonObject,
            targets = listOf("music/track/playing"), destructive = true)))

    private class FakeExtPlugin(base: FakePlugin) : NativePlugin by base, ExtensionBackedPlugin {
        override val extensionName = "matrix"
    }

    private val chat = FakeExtPlugin(FakePlugin("Matrix", Uuid.parse("00000000-0000-0000-0000-00000000bbbb"),
        listOf(SourceDeclaration("messages", listOf("unread", "rooms"), supportsMultiple = true))))

    /** libpebble3's fake, listing [plugins] and recording each action's timeout. */
    private fun libPebble(plugins: List<NativePlugin>, timeouts: MutableList<Duration?>): LibPebble {
        val fake = FakeLibPebble()
        return Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { _, method, args ->
            when {
                method.name == "getAllPlugins" -> plugins.map { it.metadata }
                // invoke-<hash> (a Duration parameter mangles the name), a suspend fun: the last argument is the
                // continuation, and the result is returned as is.
                method.name.startsWith("invoke-") -> { timeouts += args[4] as Duration?; ActionResult(ok = true, text = "Paused") }
                else -> try {
                    method.invoke(fake, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
        } as LibPebble
    }

    private fun control(on: Boolean = true, timeouts: MutableList<Duration?> = mutableListOf()): PluginControl {
        val lp = libPebble(listOf(music, chat), timeouts)
        return PluginControl({ lp }, { listOf(chat, music) }, { null }, { emptyMap() }, { on })
    }

    // The keys the extensions decode (the assistant's PluginInfo, PluginSource and PluginAction), from the real list.
    @Test
    fun `the real plugin list carries the keys the extensions decode`() {
        val plugins = result(pluginCallAnswer("listPlugins", null, control(), "assistant"))["plugins"]!!.jsonArray
        assertEquals(listOf("Music", "Matrix"), plugins.map { it.jsonObject["name"]!!.jsonPrimitive.content })
        val m = plugins[0].jsonObject
        assertEquals(setOf("uuid", "kind", "name", "description", "sources", "actions"), m.keys)
        assertEquals("00000000-0000-0000-0000-00000000aaaa", m["uuid"]!!.jsonPrimitive.content)
        assertEquals("builtin", m["kind"]!!.jsonPrimitive.content)
        assertEquals("Music things", m["description"]!!.jsonPrimitive.content)
        val source = m["sources"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("category", "item", "properties", "multiple"), source.keys)
        assertEquals("music", source["category"]!!.jsonPrimitive.content)
        assertEquals("track", source["item"]!!.jsonPrimitive.content)
        assertEquals(listOf("title", "playing"), source["properties"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(false, source["multiple"]!!.jsonPrimitive.boolean)
        val action = m["actions"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("name", "description", "parameters", "targets", "destructive"), action.keys)
        assertEquals("set_playing", action["name"]!!.jsonPrimitive.content)
        assertEquals("object", action["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(listOf("music/track/playing"), action["targets"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(true, action["destructive"]!!.jsonPrimitive.boolean)
        // An extension's plugin: one source row per item, the flag set, no action.
        val x = plugins[1].jsonObject
        assertEquals("extension", x["kind"]!!.jsonPrimitive.content)
        assertEquals(listOf("unread", "rooms"), x["sources"]!!.jsonArray.map { it.jsonObject["item"]!!.jsonPrimitive.content })
        assertEquals(true, x["sources"]!!.jsonArray[0].jsonObject["multiple"]!!.jsonPrimitive.boolean)
        assertEquals(0, x["actions"]!!.jsonArray.size)
        assertEquals(ExtAnswer.Error("off"), pluginCallAnswer("listPlugins", null, control(on = false), "assistant"))
    }

    @Test
    fun `an extension's action runs within the time the extension waits for`() {
        val timeouts = mutableListOf<Duration?>()
        val ok = result(pluginCallAnswer("invokePlugin", params("""{"plugin":"00000000-0000-0000-0000-00000000aaaa","action":"set_playing","args":{"on":false}}"""),
            control(timeouts = timeouts), "assistant"))
        assertEquals("Paused", ok["text"]!!.jsonPrimitive.content)
        assertEquals(listOf<Duration?>(EXT_INVOKE_TIMEOUT), timeouts)
        // The CLI and GUI leave it to the plugin.
        control(timeouts = timeouts).invoke("Music", "set_playing", "{}")
        assertEquals(null, timeouts.last())
    }
}
