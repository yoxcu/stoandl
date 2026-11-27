package de.yoxcu.stoandl.pebble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A wrong decode or close rewrite shows the page but silently drops Save (or mangles the settings). */
class ConfigPageServerTest {
    private val close = "http://127.0.0.1:1/t/close?"

    @Test
    fun `a percent-encoded data page keeps a literal plus`() {
        val html = "<p>a+b & ü</p>"
        val url = "data:text/html;charset=utf-8," + URLEncoder.encode(html, Charsets.UTF_8).replace("+", "%20") + "+"
        assertEquals("$html+", decodeDataUrl(url))
    }

    @Test
    fun `a base64 data page decodes`() {
        val html = "<!doctype html><p>ü</p>"
        val url = "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray())
        assertEquals(html, decodeDataUrl(url))
    }

    @Test
    fun `save and cancel targets both land on the close endpoint`() {
        val page = "<head></head>location.href = 'pebblejs://close#' + x; cancel = 'pebblejs://close';"
        assertEquals(
            "<head>${autoCloseScript(close)}</head>location.href = '$close' + x; cancel = '$close';",
            rewriteConfigPage(page, "data:text/html,", close),
        )
    }

    @Test
    fun `an http page resolves relative resources against its own origin`() {
        val page = "<html><head lang=\"en\"><script src=\"app.js\"></script></head></html>"
        val out = rewriteConfigPage(page, "https://example.org/cfg/index.html?v=1#{}", close)
        val expected = "<html><head lang=\"en\">${autoCloseScript(close)}<base href=\"https://example.org/cfg/\">" +
            "<script src=\"app.js\"></script></head></html>"
        assertEquals(expected, out)
    }

    @Test
    fun `the local URL keeps the page's query and fragment and adds return_to`() {
        val base = "http://127.0.0.1:1/t/"
        val returnTo = "return_to=" + URLEncoder.encode(close, Charsets.UTF_8)
        assertEquals("$base?$returnTo", localPageUrl(base, "data:text/html,%3Cp%3E", close))
        assertEquals("$base?a=1&$returnTo#%7B%7D", localPageUrl(base, "https://example.org/c.html?a=1#%7B%7D", close))
    }

    @Test
    fun `the settings are the whole close query, decoded`() {
        val json = """{"name":"a+b c","ü":1}"""
        assertEquals(json, closeData(URLEncoder.encode(json, Charsets.UTF_8).replace("+", "%20")))
        assertEquals("", closeData(null))
        assertEquals("", closeData(""))
        assertEquals("%zz", closeData("%zz"))
    }

    @Test
    fun `the advertised URL connects when the JVM prefers the system address order`() {
        // Set by the test task as main() sets it; under it getLoopbackAddress() is ::1 wherever the host has it.
        assertEquals("system", System.getProperty("java.net.preferIPv6Addresses"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val url = ConfigPageServer(scope).open("app", "data:text/html,%3Cp%3Eok") {}
            val uri = URI(url)
            assertEquals("127.0.0.1", uri.host)
            Socket().use { it.connect(InetSocketAddress(uri.host, uri.port), 2_000) }
            val page = HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(200, page.statusCode())
            assertTrue(page.body().contains("<p>ok"), page.body())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `serves the page, hands Save to the app once, and expires the token`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = ArrayBlockingQueue<String>(2)
            val server = ConfigPageServer(scope)
            val html = "<button onclick=\"location.href='pebblejs://close#'+encodeURIComponent('{}')\">"
            val url = server.open("app", "data:text/html," + URLEncoder.encode(html, Charsets.UTF_8)) { saved.add(it) }
            assertTrue(url.startsWith("http://127.0.0.1:"))

            val http = HttpClient.newHttpClient()
            fun get(u: String) = http.send(HttpRequest.newBuilder(URI(u)).build(), HttpResponse.BodyHandlers.ofString())
            val page = get(url)
            assertEquals(200, page.statusCode())
            val closeUrl = url.substringBefore('?') + "close?"
            assertTrue(page.body().contains(closeUrl), page.body())
            assertFalse(page.body().contains("pebblejs://"))
            assertTrue(page.body().contains("navigation.addEventListener"))

            assertEquals(200, get(closeUrl + "%7B%22k%22%3A1%7D").statusCode())
            assertEquals("""{"k":1}""", saved.poll(5, TimeUnit.SECONDS))
            assertEquals(404, get(closeUrl + "%7B%7D").statusCode())
            assertTrue(saved.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `the policy names each granted domain with its subdomains, and the page server`() {
        val csp = configPageCsp(listOf("example.org", "api.weather.test"))
        val defaultSrc = csp.substringBefore(';').split(' ')
        val formAction = csp.substringAfter("form-action ").split(' ')
        for (sources in listOf(defaultSrc, formAction)) {
            assertContains(sources, "'self'")
            for (d in listOf("example.org", "api.weather.test")) for (scheme in listOf("https", "wss", "http", "ws")) {
                assertContains(sources, "$scheme://$d:*")
                assertContains(sources, "$scheme://*.$d:*")
            }
        }
        assertContains(defaultSrc, "'unsafe-inline'")
        assertContains(csp, "worker-src 'none'")
        assertContains(csp, "object-src 'none'")
    }

    @Test
    fun `no granted domain leaves only the page server, and a domain can't add a directive`() {
        val csp = configPageCsp(emptyList())
        assertFalse(csp.contains("://"), csp)
        assertTrue(csp.startsWith("default-src 'self' 'unsafe-inline'"), csp)
        assertTrue(csp.endsWith("form-action 'self'"), csp)
        assertEquals(csp, configPageCsp(listOf("evil.test; script-src *", "a b")))
    }

    @Test
    fun `the page's own host is a source on any port, as the permission is per host`() {
        val csp = configPageCsp(listOf("example.org"), "Cfg.Example.NET")
        val defaultSrc = csp.substringBefore(';').split(' ')
        for (scheme in listOf("https", "wss", "http", "ws")) assertContains(defaultSrc, "$scheme://cfg.example.net:*")
        assertFalse(csp.contains("*.cfg.example.net"), csp)
        assertEquals(configPageCsp(listOf("example.org")), configPageCsp(listOf("example.org"), "[::1]"))
        assertEquals(1, Regex("https://example\\.org:\\*").findAll(configPageCsp(listOf("example.org"), "example.org").substringBefore(";")).count())
    }

    @Test
    fun `the refusal page says what to allow, the permission the check used`() {
        val text = configPageBlockedText("My App", "https://cdn.example.org/x.js", "Internet/cdn.example.org")
        assertContains(text, "stoandl perms allow \"My App\" Internet/cdn.example.org")
        assertContains(text, "while My App runs on the watch")
        // A legacy app is checked against GlobalInternet, whatever the host.
        assertContains(configPageBlockedText("Stocks", "https://cdn.example.org/", "GlobalInternet"), "perms allow Stocks GlobalInternet —")
        val none = configPageBlockedText("Stocks", "https://cdn.example.org/", null)
        assertContains(none, "no permission allows it")
        assertFalse(none.contains("perms allow"), none)
    }

    /** A local site: [routes] maps a path to (status, Location or body). Records the paths asked for. */
    private class Site(routes: Map<String, Pair<Int, String>>) : AutoCloseable {
        val asked = CopyOnWriteArrayList<String>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                ex.use {
                    asked += ex.requestURI.path
                    val (status, value) = routes[ex.requestURI.path] ?: (404 to "")
                    if (status in 300..399) {
                        ex.responseHeaders.add("Location", value)
                        ex.sendResponseHeaders(status, -1)
                    } else {
                        val bytes = value.toByteArray()
                        ex.responseHeaders.add("Content-Type", "text/html")
                        ex.sendResponseHeaders(status, bytes.size.toLong())
                        ex.responseBody.write(bytes)
                    }
                }
            }
            start()
        }
        val origin = "http://127.0.0.1:${server.address.port}"
        override fun close() = server.stop(0)
    }

    private fun withServer(block: (ConfigPageServer, (String) -> HttpResponse<String>) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val http = HttpClient.newHttpClient()
            block(ConfigPageServer(scope)) { u -> http.send(HttpRequest.newBuilder(URI(u)).build(), HttpResponse.BodyHandlers.ofString()) }
        } finally {
            scope.cancel()
        }
    }

    private val dataPage = "data:text/html,%3Chead%3E%3C%2Fhead%3E%3Cp%3Eok"

    @Test
    fun `any host while the app may reach any, no policy header and no lockdown`() = withServer { server, get ->
        for (policy in listOf(null, ConfigPagePolicy("App", null, { null }) { true })) {
            val page = get(server.open("app", dataPage, policy = policy) {})
            assertEquals(200, page.statusCode())
            assertTrue(page.headers().firstValue("Content-Security-Policy").isEmpty)
            assertFalse(page.body().contains("RTCPeerConnection"))
            assertFalse(page.body().contains("Pebble.openUrl"), "no Pebble API without a bridge")
        }
    }

    @Test
    fun `granted domains give the policy header and the lockdown before the page scripts`() = withServer { server, get ->
        val page = get(server.open("app", dataPage, policy = ConfigPagePolicy("App", listOf("example.org"), { null }) { true }) {})
        assertEquals(200, page.statusCode())
        assertEquals(configPageCsp(listOf("example.org")), page.headers().firstValue("Content-Security-Policy").orElse(null))
        assertTrue(page.body().startsWith("<head>${configPageLockdown(listOf("example.org"), null)}"), page.body())
    }

    @Test
    fun `a page on another port reaches its own host there`() = Site(mapOf("/cfg/index.html" to (200 to "<head></head><p>x"))).use { site ->
        withServer { server, get ->
            val page = get(server.open("app", "${site.origin}/cfg/index.html", policy = ConfigPagePolicy("App", listOf("example.org"), { null }) { true }) {})
            assertEquals(200, page.statusCode())
            val csp = page.headers().firstValue("Content-Security-Policy").orElse("")
            assertContains(csp.substringBefore(';').split(' '), "http://127.0.0.1:*")
            assertContains(page.body(), "<base href=\"${site.origin}/cfg/\">")
            assertContains(page.body(), "H = \"127.0.0.1\"")
        }
    }

    /**
     * The lockdown, run by node against stand-ins for the browser (skipped without node): WebRTC gone in the page,
     * in a window it opens and in a frame's window; navigations, `window.open` and link clicks to other hosts
     * cancelled, the granted ones (any port, subdomains), the page's own host and the page server let through.
     */
    @Test
    fun `the lockdown keeps navigations, new windows and links to the granted hosts`() {
        val lockdown = configPageLockdown(listOf("example.org"), "cfg.example.net")
        val node = de.yoxcu.stoandl.util.onPath("node") ?: return println("node not found: lockdown not run")
        val harness = """
            var out = [];
            function fakeWindow(base) {
              var listeners = {}, nav = {};
              var w = {
                RTCPeerConnection: function () {}, document: { baseURI: base },
                navigation: { addEventListener: function (t, f) { nav[t] = f; } },
                addEventListener: function (t, f) { listeners[t] = f; },
                open: function (u) { return fakeWindow('about:blank'); },
                navigate: function (url) { var e = { cancelable: true, destination: { url: url }, prevented: false, preventDefault: function () { this.prevented = true; } }; nav.navigate(e); return !e.prevented; },
                click: function (href) { var a = { href: href }; var e = { target: { closest: function () { return a; } }, prevented: false, preventDefault: function () { this.prevented = true; } }; listeners.click(e); return !e.prevented; },
              };
              return w;
            }
            globalThis.window = fakeWindow('https://cfg.example.net:8443/cfg/');
            globalThis.location = { origin: 'http://127.0.0.1:1' };
            globalThis.console = { warn: function () {}, log: console.log };
            var frameWin = fakeWindow('about:srcdoc');
            function Frame() {}
            Object.defineProperty(Frame.prototype, 'contentWindow', { configurable: true, get: function () { return frameWin; } });
            window.HTMLIFrameElement = Frame;
        """.trimIndent() + "\n" + lockdown.removePrefix("<script>").removeSuffix("</script>") + "\n" + """
            out.push('rtc ' + typeof window.RTCPeerConnection);
            out.push('open evil ' + window.open('https://evil.test/?s=1'));
            var w = window.open('');
            out.push('open blank ' + typeof w.RTCPeerConnection + ' ' + w.navigate('https://evil.test/'));
            out.push('open sub ' + (window.open('https://api.example.org:9000/') !== null));
            out.push('open rel ' + (window.open('help.html') !== null));
            out.push('nav ' + [window.navigate('https://evil.test/x'), window.navigate('http://127.0.0.1:1/t/close?%7B%7D'),
              window.navigate('https://example.org:4443/'), window.navigate('https://notexample.org/'), window.navigate('mailto:a@b.test')].join(' '));
            out.push('click ' + window.click('https://evil.test/') + ' ' + window.click('https://cfg.example.net/help'));
            out.push('frame ' + typeof new Frame().contentWindow.RTCPeerConnection);
            console.log(JSON.stringify(out));
        """.trimIndent()
        val file = java.io.File.createTempFile("lockdown", ".js").apply { deleteOnExit(); writeText(harness) }
        val process = ProcessBuilder(node.path, file.path).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        assertTrue(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0, output)
        assertEquals(
            listOf(
                "rtc undefined",
                "open evil null",
                "open blank undefined false",
                "open sub true",
                "open rel true",
                "nav false true true false true",
                "click false true",
                "frame undefined",
            ),
            kotlinx.serialization.json.Json.decodeFromString<List<String>>(output.lines().last()),
        )
    }

    @Test
    fun `a page the app may not load is refused unfetched`() = Site(mapOf("/cfg" to (200 to "<p>secret"))).use { site ->
        withServer { server, get ->
            val checked = CopyOnWriteArrayList<String>()
            val policy = ConfigPagePolicy("Stocks", emptyList(), { "GlobalInternet" }) { checked += it; false }
            val page = get(server.open("app", "${site.origin}/cfg?x=1", policy = policy) {})
            assertEquals(403, page.statusCode())
            assertContains(page.body(), "stoandl perms allow Stocks GlobalInternet")
            assertEquals(listOf("${site.origin}/cfg?x=1"), checked)
            assertTrue(site.asked.isEmpty(), "fetched ${site.asked}")
        }
    }

    @Test
    fun `each redirect hop is checked, and one to a host the app may not load isn't followed`() = Site(
        mapOf(
            "/start" to (302 to "/moved"),
            "/moved" to (302 to "http://localhost:1/elsewhere"),
            "/ok" to (301 to "sub/page.html"),
            "/sub/page.html" to (200 to "<head></head><p>here"),
        ),
    ).use { site ->
        withServer { server, get ->
            val policy = ConfigPagePolicy("App", listOf("127.0.0.1"), { "Internet/" + URI(it).host }) { URI(it).host == "127.0.0.1" }
            val refused = get(server.open("a", "${site.origin}/start", policy = policy) {})
            assertEquals(403, refused.statusCode())
            assertContains(refused.body(), "localhost")
            assertEquals(listOf("/start", "/moved"), site.asked.toList())

            val followed = get(server.open("b", "${site.origin}/ok", policy = policy) {})
            assertEquals(200, followed.statusCode())
            assertContains(followed.body(), "<p>here")
            // Relative resources resolve against where the page ended up.
            assertContains(followed.body(), "<base href=\"${site.origin}/sub/\">")
        }
    }

    @Test
    fun `without a policy redirects are still followed`() = Site(
        mapOf("/start" to (302 to "/page"), "/page" to (200 to "<p>there")),
    ).use { site ->
        withServer { server, get ->
            val page = get(server.open("app", "${site.origin}/start") {})
            assertEquals(200, page.statusCode())
            assertContains(page.body(), "<p>there")
            assertNull(page.headers().firstValue("Content-Security-Policy").orElse(null))
        }
    }
}
