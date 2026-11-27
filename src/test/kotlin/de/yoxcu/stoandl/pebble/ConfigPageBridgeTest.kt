package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.util.onPath
import io.rebble.libpebblecommon.plugin.ConfigMessageTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A settings page that talks to its app's plugin through the daemon (upstream's v1.15 pages, in a browser). */
class ConfigPageBridgeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient.newHttpClient()

    @AfterTest fun tearDown() { scope.cancel() }

    private class FakePlugin : ConfigMessageTarget {
        val pushes = MutableSharedFlow<String>(extraBufferCapacity = 4)
        @Volatile var opened = 0
        @Volatile var closed = 0
        override val configMessages: SharedFlow<String> = pushes
        override suspend fun openConfigSession() { opened++ }
        override suspend fun closeConfigSession() { closed++ }
        override suspend fun onConfigMessage(json: String): String? =
            if (json.contains("listTickers")) """{"tickers":["AAPL"]}""" else null
    }

    @Test
    fun `the page gets the Pebble shim, its calls reach the plugin, and ready arrives on the event stream`() {
        val plugin = FakePlugin()
        val server = ConfigPageServer(scope)
        val page = "<html><head><title>x</title></head><body>hi</body></html>"
        val url = server.open("app", "data:text/html,${java.net.URLEncoder.encode(page, Charsets.UTF_8).replace("+", "%20")}",
            ConfigPageBridge(mapOf("plugin" to ConfigScript("Stocks", plugin)), scope)) {}
        val base = url.substringBefore('?')

        val html = http.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofString()).body()
        assertContains(html, "EventSource(BASE + 'events')")
        assertTrue(html.indexOf("EventSource") < html.indexOf("<title>"), "the shim comes before the page's own head")

        // The event stream starts the plugin and reports it ready.
        val events = http.sendAsync(HttpRequest.newBuilder(URI(base + "events")).build(), HttpResponse.BodyHandlers.ofLines())
        val lines = events.get(5, TimeUnit.SECONDS).body().iterator()
        var ready = false
        repeat(5) { if (!ready && lines.hasNext()) ready = lines.next().contains("\"ready\"") }
        assertTrue(ready, "no ready event")
        assertEquals(1, plugin.opened)

        val reply = http.send(
            HttpRequest.newBuilder(URI(base + "call"))
                .POST(HttpRequest.BodyPublishers.ofString("""{"id":1,"method":"sendMessage","target":"plugin","message":{"type":"listTickers"}}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        ).body()
        assertEquals("""{"tickers":["AAPL"]}""", reply)
        val unknown = http.send(
            HttpRequest.newBuilder(URI(base + "call"))
                .POST(HttpRequest.BodyPublishers.ofString("""{"id":2,"method":"sendMessage","target":"pkjs","message":{}}""")).build(),
            HttpResponse.BodyHandlers.ofString(),
        ).body()
        assertContains(unknown, "no script called 'pkjs'")
    }

    @Test
    fun `a pbw page with no script to answer still gets the Pebble API`() {
        val server = ConfigPageServer(scope)
        val url = server.open("app", "data:text/html,%3Chead%3E%3C%2Fhead%3E", ConfigPageBridge(emptyMap(), scope)) {}
        val html = http.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofString()).body()
        assertContains(html, "global.Pebble.openUrl = function")
        val targets = http.send(
            HttpRequest.newBuilder(URI(url.substringBefore('?') + "call"))
                .POST(HttpRequest.BodyPublishers.ofString("""{"id":1,"method":"targets"}""")).build(),
            HttpResponse.BodyHandlers.ofString(),
        ).body()
        assertEquals("[]", targets)
    }

    /**
     * `Pebble.openUrl` in the shim, run by node against stand-ins for the browser (skipped without node):
     * only http(s), resolved against the page's real origin, after the user saw the whole URL; false when
     * declined or the popup was blocked, and the new tab can't reach back.
     */
    @Test
    fun `openUrl opens only http(s) URLs the user confirmed`() {
        val shim = configPageShim("http://127.0.0.1:1/t/")
        assertContains(shim, "global.Pebble.openUrl = function")
        val node = onPath("node") ?: return println("node not found: openUrl not run")
        val harness = """
            var out = [], answer = true, blocked = false, tabs = [];
            globalThis.window = globalThis;
            globalThis.document = { baseURI: 'https://example.org/cfg/' };
            globalThis.location = { href: 'http://127.0.0.1:1/t/' };
            globalThis.EventSource = function () {};
            globalThis.fetch = function () { return new Promise(function () {}); };
            globalThis.confirm = function (m) { out.push('confirm ' + m); return answer; };
            globalThis.open = function (u, t) { if (blocked) return null; var w = { opener: window, location: { href: u } }; tabs.push(w); return w; };
        """.trimIndent() + "\n" + shim.removePrefix("<script>").removeSuffix("</script>") + "\n" + """
            function run(label, url) {
              return Pebble.openUrl(url).then(function (v) { out.push(label + ' ' + v); }, function (e) { out.push(label + ' error ' + e.message); });
            }
            run('js', 'javascript:alert(1)')
              .then(function () { return run('bad', 'http://['); })
              .then(function () { return run('rel', 'help.html?a=1'); })
              .then(function () { var w = tabs[0]; out.push('tab ' + w.location.href + ' ' + w.opener); answer = false; return run('no', 'https://x.test/'); })
              .then(function () { answer = true; blocked = true; return run('blocked', 'https://x.test/'); })
              .then(function () { console.log(JSON.stringify(out)); });
        """.trimIndent()
        val file = java.io.File.createTempFile("openurl", ".js").apply { deleteOnExit(); writeText(harness) }
        val process = ProcessBuilder(node.path, file.path).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        assertTrue(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0, output)
        assertEquals(
            listOf(
                "js error openUrl needs an http(s) URL",
                "bad error openUrl needs an http(s) URL",
                "confirm Open https://example.org/cfg/help.html?a=1?",
                "rel true",
                "tab https://example.org/cfg/help.html?a=1 null",
                "confirm Open https://x.test/?",
                "no false",
                "confirm Open https://x.test/?",
                "blocked false",
            ),
            kotlinx.serialization.json.Json.decodeFromString<List<String>>(output.lines().last()),
        )
    }
}
