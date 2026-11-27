package de.yoxcu.stoandl.ext

import de.yoxcu.stoandl.plugin.HostPluginAccess
import de.yoxcu.stoandl.util.LenientJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration.Companion.seconds

/** The answer to an extension's request: its result object, or the error message. */
internal sealed interface ExtAnswer {
    data class Result(val value: JsonObject) : ExtAnswer
    data class Error(val message: String) : ExtAnswer
}

/** How long an extension's action may run before it is answered `TIMEOUT`: a .pbw plugin's own request
 *  limit, so the extension knows how long to wait (the assistant waits 25 s). The action may still finish. */
internal val EXT_INVOKE_TIMEOUT = 20.seconds

/** The plugin requests an extension may make (answered by [pluginCallAnswer]). */
internal val PLUGIN_CALLS = setOf("listPlugins", "readPlugin", "invokePlugin")

/**
 * An extension's plugin request, as the host ([HostPluginAccess]): the same reads and actions the CLI and
 * GUI make, with the same `plugins.enabled` gate (off: the error `off`).
 *
 * - `listPlugins {}` → `{plugins: [{uuid, kind, name, description, sources: [{category, item, properties,
 *   multiple}], actions: [{name, description?, parameters?, targets?, destructive?}]}]}`
 * - `readPlugin {category, item, plugin?, properties?}` → `{envelope}` (a SourceEnvelope: pluginUuid,
 *   validUntilMs?, instances)
 * - `invokePlugin {plugin, action, args?}` → `{ok: true, text}` or `{ok: false, code, message}`
 *
 * Other answers are errors: `off` (also with no [access]: a daemon without plugins), `notfound: …`,
 * `notready: …`, `error: …`. Each call blocks (a read up to its 15 s, an action up to [EXT_INVOKE_TIMEOUT]),
 * so it runs off the extension's reader.
 */
internal fun pluginCallAnswer(method: String, params: JsonObject?, access: HostPluginAccess?, extension: String): ExtAnswer {
    if (access == null) return ExtAnswer.Error("off")
    val forWhom = "extension $extension"
    return when (method) {
        "listPlugins" -> answerOf(access.catalog()) { body ->
            val plugins = runCatching { LenientJson.parseToJsonElement(body) as JsonArray }.getOrNull()
                ?: return@answerOf ExtAnswer.Error("error: bad plugin list")
            ExtAnswer.Result(buildJsonObject { put("plugins", plugins) })
        }
        "readPlugin" -> {
            val category = params?.str("category")?.takeIf { it.isNotBlank() }
            val item = params?.str("item")?.takeIf { it.isNotBlank() }
            if (category == null || item == null) return ExtAnswer.Error("readPlugin: missing category or item")
            val properties = (params["properties"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            answerOf(access.read(category, item, params.str("plugin"), properties, forWhom)) { body ->
                val envelope = runCatching { LenientJson.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: return@answerOf ExtAnswer.Error("error: bad envelope")
                ExtAnswer.Result(buildJsonObject { put("envelope", envelope) })
            }
        }
        "invokePlugin" -> {
            val plugin = params?.str("plugin")?.takeIf { it.isNotBlank() }
            val action = params?.str("action")?.takeIf { it.isNotBlank() }
            if (plugin == null || action == null) return ExtAnswer.Error("invokePlugin: missing plugin or action")
            val args = when (val a = params["args"]) {
                null -> "{}"
                is JsonObject -> a.toString()
                else -> return ExtAnswer.Error("invokePlugin: args must be an object")
            }
            val result = access.invoke(plugin, action, args, forWhom, EXT_INVOKE_TIMEOUT)
            if (result.startsWith("failed:")) {
                val body = result.removePrefix("failed:")
                ExtAnswer.Result(buildJsonObject {
                    put("ok", false); put("code", body.substringBefore(' ')); put("message", body.substringAfter(' ', "").trim())
                })
            } else answerOf(result) { text -> ExtAnswer.Result(buildJsonObject { put("ok", true); put("text", text) }) }
        }
        else -> ExtAnswer.Error("method not found: $method")
    }
}

/** A HostPluginAccess answer: [ok] with the payload after `ok:`, else the error `off` or `<kind>: <why>`. */
private inline fun answerOf(result: String, ok: (String) -> ExtAnswer): ExtAnswer {
    val kind = result.substringBefore(':')
    val body = result.substringAfter(':', "")
    return when (kind) {
        "ok" -> ok(body)
        "off" -> ExtAnswer.Error("off")
        else -> ExtAnswer.Error("$kind: $body")
    }
}
