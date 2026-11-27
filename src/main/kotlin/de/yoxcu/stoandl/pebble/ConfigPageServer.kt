package de.yoxcu.stoandl.pebble

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import de.yoxcu.stoandl.util.LOOPBACK_V4
import de.yoxcu.stoandl.util.decodeDataUri
import de.yoxcu.stoandl.util.loopbackOrigin
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.js.XhrHop
import io.rebble.libpebblecommon.js.nextRedirectHop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.SecureRandom
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

/** Largest page→script message read. */
private const val MAX_CALL_BYTES = 1 shl 20

/** Redirects followed on the way to a page, as libpebble3's XHR (and a browser). */
private const val MAX_REDIRECTS = 20

/**
 * What an app's settings page may load and connect to, fixed when it opens (upstream fixes it per WebView):
 * [mayLoad] checks the page's own URL and each redirect on the way to it, like the app's own requests (a
 * refusal asks for the permission); [domains] are the hosts the page may then reach in the browser, each with
 * its subdomains, or null for any (plugins off, or an app allowed every host): no Content-Security-Policy.
 * [appName] names the app in the refusal page, and [permissionFor] the permission [mayLoad] checked a URL
 * against (null when none would allow it).
 */
class ConfigPagePolicy(
    val appName: String,
    val domains: List<String>?,
    val permissionFor: suspend (String) -> String?,
    val mayLoad: suspend (String) -> Boolean,
)

/** [url] is a host the app's settings page may not load; [permission] would allow it. */
private class ConfigPageBlocked(val url: String, val permission: String?) : Exception("not allowed to load $url")

/** A settings page's HTML and the URL it came from in the end (after redirects; a `data:` page's own). */
private class LoadedPage(val html: String, val url: String)

/**
 * Serves PKJS config pages to an ordinary browser and carries Save back to the app.
 *
 * A config page "closes" by navigating to `pebblejs://close#<settings>`, a scheme only the official
 * phone app's webview understands; browsers refuse it, and Clay pages arrive as a `data:` URL that
 * xdg-open won't hand a browser. So the daemon serves each page from loopback under a random token,
 * with that close target rewritten to its own `/close?` endpoint, and returns the local URL from
 * `OpenConfig`. The CLI and both GUIs just open it. Save arrives as a plain GET; [open]'s `onClose`
 * hands the settings to the app and the session ends.
 *
 * The server starts with the first session and stops with the last. Sessions end on close, on a
 * newer [open] for the same app, or after [ttlMs].
 */
class ConfigPageServer(private val scope: CoroutineScope, private val ttlMs: Long = 60 * 60_000L) {
    private class Session(
        val app: String,
        val sourceUrl: String,
        val onClose: (String) -> Unit,
        val expiry: Job,
        /** A settings page with the `Pebble` API (a pbw's own, plugins on), or null; it may reach no script. */
        val bridge: ConfigPageBridge?,
        val policy: ConfigPagePolicy?,
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private var server: HttpServer? = null
    private val random = SecureRandom()
    // Redirects are followed by hand, each checked against the page's policy (fetchPage).
    private val http: HttpClient by lazy {
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(15)).build()
    }

    /** Serve [sourceUrl] (the app's `data:` or `http(s):` config URL) for [app] and return the local URL
     *  to open. [onClose] gets the settings the page returned, or "" if it closed without any. Without a
     *  [policy] the page loads from anywhere and may connect anywhere. */
    @Synchronized
    fun open(
        app: String,
        sourceUrl: String,
        bridge: ConfigPageBridge? = null,
        policy: ConfigPagePolicy? = null,
        onClose: (String) -> Unit,
    ): String {
        sessions.entries.filter { it.value.app == app }.forEach { end(it.key) }
        val port = (server ?: startServer()).address.port
        val token = HexFormat.of().formatHex(ByteArray(16).also(random::nextBytes))
        val expiry = scope.launch {
            delay(ttlMs)
            if (end(token) != null) log.info { "Config page for $app expired unsaved" }
        }
        sessions[token] = Session(app, sourceUrl, onClose, expiry, bridge, policy)
        val base = "${loopbackOrigin(port)}/$token/"
        return localPageUrl(base, sourceUrl, closeUrl(base))
    }

    @Synchronized
    private fun end(token: String): Session? {
        val session = sessions.remove(token) ?: return null
        session.expiry.cancel()
        session.bridge?.close()
        // Stop off this thread and a moment later: a Save's own reply is still on its way out.
        if (sessions.isEmpty()) scope.launch { delay(1_000); stopIfIdle() }
        return session
    }

    @Synchronized
    private fun stopIfIdle() {
        if (sessions.isNotEmpty()) return
        server?.stop(0)
        server = null
    }

    private fun startServer(): HttpServer {
        // Loopback only: the page and its Save carry the user's settings, and the token keeps other
        // local users and websites from guessing a session.
        val s = HttpServer.create(InetSocketAddress(LOOPBACK_V4, 0), 0)
        s.createContext("/") { exchange -> exchange.use { handle(it) } }
        // One thread per request: a page's event stream stays open while it is shown.
        s.executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()
        s.start()
        server = s
        log.debug { "Config page server listening on ${loopbackOrigin(s.address.port)}" }
        return s
    }

    private fun handle(exchange: HttpExchange) {
        // Path is /<token>/ (the page), /<token>/close (Save/Cancel), and for a page that talks to the app's
        // scripts POST /<token>/call and GET /<token>/events.
        val parts = exchange.requestURI.rawPath.trim('/').split('/')
        val token = parts.first()
        val session = sessions[token] ?: return exchange.reply(404, "This settings page has expired. Open it again.")
        val bridge = session.bridge
        if (exchange.requestMethod == "POST" && parts.drop(1) == listOf("call") && bridge != null) {
            val body = exchange.requestBody.readNBytes(MAX_CALL_BYTES).toString(Charsets.UTF_8)
            return exchange.replyJson(bridge.call(body))
        }
        if (exchange.requestMethod != "GET") return exchange.sendResponseHeaders(405, -1)
        if (parts.drop(1) == listOf("events") && bridge != null) return streamEvents(exchange, bridge)
        when (parts.drop(1)) {
            emptyList<String>() -> {
                val policy = session.policy
                val page = try {
                    fetchPage(session.sourceUrl, policy)
                } catch (e: ConfigPageBlocked) {
                    // libpebble3 recorded the request: asked on the watch and the desktop while the app runs.
                    log.info { "Config page for ${session.app}: not allowed to load ${describeConfigUrl(e.url)}" }
                    return exchange.reply(403, configPageBlockedText(policy?.appName ?: session.app, e.url, e.permission))
                } catch (e: Exception) {
                    log.warn { "Config page for ${session.app}: can't load ${describeConfigUrl(session.sourceUrl)}: ${e.message}" }
                    return exchange.reply(502, "Couldn't load the settings page: ${e.message}")
                }
                val base = "${loopbackOrigin(exchange.localAddress.port)}/$token/"
                val domains = policy?.domains
                val pageHost = if (page.url.startsWith("data:")) null else runCatching { URI(page.url).host }.getOrNull()
                // The shim first: its openUrl keeps the window.open the lockdown then wraps.
                val scripts = bridge?.let { configPageShim(base) }.orEmpty() +
                    domains?.let { configPageLockdown(it, pageHost) }.orEmpty()
                exchange.reply(
                    200, rewriteConfigPage(page.html, page.url, closeUrl(base), scripts.ifEmpty { null }),
                    html = true, csp = domains?.let { configPageCsp(it, pageHost) },
                )
            }
            listOf("close") -> {
                val ended = end(token) ?: return exchange.reply(404, "This settings page has already closed.")
                val settings = closeData(exchange.requestURI.rawQuery)
                log.info { "Config page for ${ended.app} closed (${if (settings.isEmpty()) "no settings" else "settings saved"})" }
                exchange.reply(200, if (settings.isEmpty()) "Closed without saving." else "Settings saved — you can close this tab.")
                ended.onClose(settings)
            }
            else -> exchange.reply(404, "Not found")
        }
    }

    /** The page: a `data:` URL decoded, or fetched, each hop on the way checked against [policy]. */
    private fun fetchPage(sourceUrl: String, policy: ConfigPagePolicy?): LoadedPage {
        if (sourceUrl.startsWith("data:")) return LoadedPage(decodeDataUrl(sourceUrl), sourceUrl)
        var hop = XhrHop(URI(sourceUrl.substringBefore('#')), "GET", null)
        repeat(MAX_REDIRECTS + 1) {
            val url = hop.uri.toString()
            if (policy != null && !runBlocking { policy.mayLoad(url) }) throw ConfigPageBlocked(url, runBlocking { policy.permissionFor(url) })
            val response = http.send(
                HttpRequest.newBuilder(hop.uri).timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            hop = nextRedirectHop(hop, response.statusCode(), response.headers().firstValue("Location").orElse(null)) ?: run {
                check(response.statusCode() in 200..299) { "HTTP ${response.statusCode()}" }
                return LoadedPage(response.body(), url)
            }
        }
        error("more than $MAX_REDIRECTS redirects")
    }

    /** Server-sent events for a page's `ready`/`message` until the page goes away or the session ends. */
    private fun streamEvents(exchange: HttpExchange, bridge: ConfigPageBridge) {
        exchange.responseHeaders.add("Content-Type", "text/event-stream")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(200, 0)
        val out = exchange.responseBody
        val lock = Any()
        val gone = java.util.concurrent.CountDownLatch(1)
        fun send(line: String) = synchronized(lock) {
            try { out.write("data: $line\n\n".toByteArray()); out.flush() } catch (e: java.io.IOException) { gone.countDown() }
        }
        val detach = bridge.attach(::send)
        try {
            // A comment line now and then notices a closed tab (the write fails) and keeps proxies quiet.
            while (!gone.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                synchronized(lock) { try { out.write(": \n\n".toByteArray()); out.flush() } catch (e: java.io.IOException) { gone.countDown() } }
            }
        } finally {
            detach()
        }
    }

    private fun HttpExchange.replyJson(json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        responseHeaders.add("Cache-Control", "no-store")
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun HttpExchange.reply(status: Int, body: String, html: Boolean = false, csp: String? = null) {
        val text = if (html) body else "<!doctype html><meta charset=\"utf-8\"><title>stoandl</title>" +
            "<body style=\"font-family:sans-serif;padding:2em\">${body.replace("&", "&amp;").replace("<", "&lt;")}</body>"
        val bytes = text.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        responseHeaders.add("Cache-Control", "no-store")
        csp?.let { responseHeaders.add("Content-Security-Policy", it) }
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }
}

/** The local endpoint a page's Save/Cancel lands on. It ends in `?` so the settings, appended as
 *  `encodeURIComponent(json)`, become the whole query string, which the browser sends (a `#`
 *  fragment it wouldn't). */
internal fun closeUrl(base: String) = "${base}close?"

/** The URL to open: [base], plus the source URL's own query and fragment (pages read their current
 *  settings from `location.search`/`location.hash`), plus `return_to` (the SDK emulator's convention
 *  for pages that build the close URL themselves). */
internal fun localPageUrl(base: String, sourceUrl: String, closeUrl: String): String {
    val returnTo = "return_to=" + URLEncoder.encode(closeUrl, Charsets.UTF_8)
    if (sourceUrl.startsWith("data:")) return "$base?$returnTo"
    val fragment = sourceUrl.substringAfter('#', "")
    val query = sourceUrl.substringBefore('#').substringAfter('?', "")
    return base + "?" + (if (query.isEmpty()) returnTo else "$query&$returnTo") + (if (fragment.isEmpty()) "" else "#$fragment")
}

/** Point the page's close target at [closeUrl]. `pebblejs://close#` carries settings; a bare
 *  `pebblejs://close` is Cancel. The page also gets [scripts] (the Pebble API shim, the lockdown) and
 *  [autoCloseScript] first in its `<head>`, and http(s) pages a `<base>` so relative resources resolve
 *  against their real origin, [sourceUrl] (the last redirect's; `data:` pages inline everything). */
internal fun rewriteConfigPage(page: String, sourceUrl: String, closeUrl: String, scripts: String? = null): String {
    val rewritten = page.replace("pebblejs://close#", closeUrl).replace("pebblejs://close", closeUrl)
    // These must run before any of the page's own scripts.
    var headStart = scripts.orEmpty() + autoCloseScript(closeUrl)
    if (!sourceUrl.startsWith("data:"))
        headStart += "<base href=\"${sourceUrl.substringBefore('#').substringBefore('?').substringBeforeLast('/')}/\">"
    val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(rewritten)
        ?: return headStart + rewritten
    return rewritten.substring(0, head.range.last + 1) + headStart + rewritten.substring(head.range.last + 1)
}

/** Close the tab on Save/Cancel. A browser lets a page close only a tab with one history entry, and
 *  navigating to [closeUrl] would add a second; so the script catches that navigation (Navigation
 *  API), makes the same request with `fetch` instead, and closes the tab. If the tab won't close
 *  (it had history before) it shows the server's reply in place. Without the Navigation API, or if
 *  the fetch fails, the page navigates as it would have, and the user closes the tab. */
internal fun autoCloseScript(closeUrl: String): String = """<script>(function () {
var c = "$closeUrl", sent = false;
if (!window.navigation) return;
navigation.addEventListener("navigate", function (e) {
  var u = e.destination.url;
  if (sent || u.indexOf(c) !== 0 || !e.cancelable) return;
  sent = true;
  e.preventDefault();
  fetch(u).then(function (r) { return r.text(); }).then(function (h) {
    window.close();
    setTimeout(function () { document.open(); document.write(h); document.close(); }, 300);
  }, function () { location.href = u; });
});
})();</script>"""

/**
 * The Content-Security-Policy of a settings page that may reach only [domains] (each with its subdomains) and
 * [pageHost], its own (the last redirect's) host, as upstream's Android WebView sets it: pages keep their
 * inline scripts and `data:`/`blob:` resources, and fetches, `WebSocket`s, frames, form posts and everything
 * else they load go to those hosts only, on any port (the permission is per host). `'self'` is the page
 * server's loopback origin (the Pebble API calls, its event stream, Save). Workers and plugins are refused
 * outright: a worker from a granted host would bring its own policy. No domains and no host: `'self'` only.
 */
internal fun configPageCsp(domains: List<String>, pageHost: String? = null): String {
    val hosts = policyDomains(domains).flatMap { listOf(it, "*.$it") } + listOfNotNull(policyHost(pageHost))
    val sources = (listOf("'self'") + hosts.distinct().flatMap { h ->
        listOf("https", "wss", "http", "ws").map { scheme -> "$scheme://$h:*" }
    }).joinToString(" ")
    return "default-src $sources 'unsafe-inline' 'unsafe-eval' data: blob:; worker-src 'none'; object-src 'none'; " +
        "form-action $sources"
}

/** A granted domain as it may stand in a policy (anything else could add a directive). */
private val HOSTNAME = Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*")

private fun policyDomains(domains: List<String>) = domains.filter { HOSTNAME.matches(it) }.map { it.lowercase() }

private fun policyHost(host: String?) = host?.takeIf { HOSTNAME.matches(it) }?.lowercase()

/**
 * What the Content-Security-Policy can't hold a page to, run before the page's own scripts in the page and in
 * each same-origin window it reaches through `window.open` or a frame's `contentWindow`/`contentDocument`.
 * WebRTC reaches the network past any policy, so it is taken away, as on upstream's iOS. A navigation, a
 * `window.open` or a link (any target) to a host other than [domains] (with subdomains), [pageHost] and the
 * page server is cancelled with a console warning, where upstream's Android refuses the load itself; the
 * navigation part needs the browser's Navigation API. It keeps honest pages honest rather than stopping a
 * hostile one: a frame reached as `window[0]` isn't guarded, nor a navigation the browser won't let a page
 * cancel. A frame's own requests are still bound by the policy.
 */
internal fun configPageLockdown(domains: List<String>, pageHost: String?): String = """<script>(function () {
var D = ${JsonArray(policyDomains(domains).map(::JsonPrimitive))}, H = ${JsonPrimitive(policyHost(pageHost))};
function allowed(url, base) {
  var u;
  try { u = new URL(String(url), base); } catch (e) { return true; }
  if (u.origin === location.origin || (u.protocol !== 'http:' && u.protocol !== 'https:')) return true;
  var h = u.hostname.toLowerCase();
  return h === H || D.some(function (d) { return h === d || h.slice(-d.length - 1) === '.' + d; });
}
function refuse(url) {
  try { console.warn('stoandl: this settings page may not open ' + url + ': not a host the app may reach'); } catch (e) {}
}
function guard(win) {
  try {
    if (!win || win.__stoandlGuard) return;
    Object.defineProperty(win, '__stoandlGuard', { value: true });
  } catch (e) { return; }
  ['RTCPeerConnection', 'webkitRTCPeerConnection'].forEach(function (k) {
    try { Object.defineProperty(win, k, { value: undefined, writable: false, configurable: false }); }
    catch (e) { try { delete win[k]; } catch (e2) {} }
  });
  var open = win.open;
  if (typeof open === 'function') win.open = function (url) {
    if (url !== undefined && String(url) !== '' && !allowed(url, win.document.baseURI)) { refuse(url); return null; }
    var w = open.apply(this, arguments);
    guard(w);
    return w;
  };
  if (win.navigation) win.navigation.addEventListener('navigate', function (e) {
    if (e.cancelable && !allowed(e.destination.url)) { e.preventDefault(); refuse(e.destination.url); }
  });
  ['click', 'auxclick'].forEach(function (type) {
    win.addEventListener(type, function (e) {
      var a = e.target && e.target.closest && e.target.closest('a, area');
      var href = a && (typeof a.href === 'string' ? a.href : a.href && a.href.baseVal);
      if (href && !allowed(href, win.document.baseURI)) { e.preventDefault(); refuse(href); }
    }, true);
  });
  ['HTMLIFrameElement', 'HTMLFrameElement'].forEach(function (name) {
    var proto = win[name] && win[name].prototype;
    ['contentWindow', 'contentDocument'].forEach(function (p) {
      var d = proto && Object.getOwnPropertyDescriptor(proto, p);
      if (!d || !d.get) return;
      Object.defineProperty(proto, p, { configurable: false, enumerable: d.enumerable, get: function () {
        var v = d.get.call(this);
        guard(v && p === 'contentDocument' ? v.defaultView : v);
        return v;
      } });
    });
  });
}
guard(window);
})();</script>"""

/** The refusal page for a settings page that may not load [url]: what to allow ([permission], the one the
 *  check used), and where. The watch and the desktop ask only while the app runs on the watch. */
internal fun configPageBlockedText(appName: String, url: String, permission: String?): String {
    val host = runCatching { URI(url).host }.getOrNull() ?: url
    if (permission == null) return "$appName may not load $host for its settings page, and no permission allows it."
    val app = if (appName.any { it.isWhitespace() || it == '\'' }) "\"$appName\"" else appName
    return "$appName may not load $host for its settings page. Allow $permission when the watch or the desktop " +
        "asks (they do while $appName runs on the watch), in the GUI (Apps & Faces → $appName → Permissions), " +
        "or with: stoandl perms allow $app $permission — then open the settings again."
}

/** The body of a `data:` URL as text (the page's HTML): see [decodeDataUri]. */
internal fun decodeDataUrl(url: String): String = decodeDataUri(url).bytes.toString(Charsets.UTF_8)

/** The settings a page sent to [closeUrl]: the whole query, `encodeURIComponent`-decoded. A query
 *  that isn't valid percent-encoding is passed on as it came. */
internal fun closeData(rawQuery: String?): String {
    if (rawQuery.isNullOrEmpty()) return ""
    return try { percentDecode(rawQuery) } catch (_: IllegalArgumentException) { rawQuery }
}

private fun percentDecode(s: String): String = URLDecoder.decode(s.replace("+", "%2B"), Charsets.UTF_8)

/** A config URL for the log: the address, or just the kind and size of a `data:` page (those run to
 *  megabytes). */
internal fun describeConfigUrl(url: String): String =
    if (url.startsWith("data:")) "${url.substringBefore(',')} page (${url.length / 1024} KiB)" else url.substringBefore('?')
