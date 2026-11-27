package de.yoxcu.stoandl.ext

import de.yoxcu.stoandl.plugin.HostPluginAccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
        override fun invoke(pluginUuid: String, action: String, argsJson: String, forWhom: String): String {
            calls += "invoke $pluginUuid.$action $argsJson for $forWhom"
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
        assertEquals("""invoke u1.set_playing {"on":false} for extension assistant""", access.calls.single())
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
    }
}
