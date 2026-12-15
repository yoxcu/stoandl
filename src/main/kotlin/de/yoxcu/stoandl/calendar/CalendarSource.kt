package de.yoxcu.stoandl.calendar

import de.yoxcu.stoandl.secret.SecretStore
import de.yoxcu.stoandl.util.RepeatedLines
import de.yoxcu.stoandl.util.infoWhenChanged
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.rebble.libpebblecommon.calendar.CalendarEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.zip.CRC32
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import kotlin.time.Instant

private val log = KotlinLogging.logger {}

/** Sources are rebuilt for every refresh, so what each last found lives here: INFO only on a change. */
private val summaries = RepeatedLines()

/**
 * One calendar the daemon can read, abstracted over where it lives (local .ics file, published iCal
 * URL, CalDAV collection). [platformId] is the stable unique key libpebble3 stores on its
 * CalendarEntity and bakes into each pin's backingId, so it must be deterministic (we use the file
 * path / URL). [accountId] is the id of the editable *source* that produced this calendar (a CalDAV
 * account fans out to many; an iCal feed / .ics file is its own one) so the GUI can group calendars
 * under their account — see [SourceId]. [fetchEvents] returns the events in a window, already expanded
 * via [ICalParser]; it must never throw (callers run it inside libpebble3's sync, which has no
 * per-calendar guard).
 */
internal class RawCalendar(
    val platformId: String,
    val name: String,
    val accountId: String,
    val fetchEvents: suspend (start: Instant, end: Instant) -> List<CalendarEvent>,
    /** Whether a to-do can be written here (`calendar.todos`): a local .ics file, or a CalDAV collection
     *  that takes VTODO. */
    val acceptsTodos: Boolean = false,
    /** What the calendar's content is now, cheaply (a local file's length and checksum), so
     *  [LinuxSystemCalendar] reuses its last [fetchEvents] while the content is unchanged instead of
     *  re-parsing on every change signal. Never throws; null when it can't be read (the next fetch says
     *  why). No fingerprint (CalDAV, iCal URL): the last fetch holds until the next change signal. */
    val fingerprint: (suspend () -> Any?)? = null,
    /** The calendar's colour (ARGB, [CalendarColor]; 0: it has none), or null while it isn't known: a file or
     *  feed not parsed since the daemon started ([ParsedColors]), a CalDAV URL that wasn't discovered. */
    val color: () -> Int? = { null },
)

/**
 * Stable, self-describing ids for the editable calendar *sources* (as opposed to the discovered
 * calendars). The GUI/CLI/D-Bus address a source by this id and each discovered calendar carries its
 * owning source id as its [RawCalendar.accountId]. The `<type>:<value>` shape is parsed back by
 * [CalendarSources.parseId]. A CalDAV account uses an opaque generated token (so its URL/username stay
 * editable while the stored password keeps its key); iCal/.ics sources use their own URL/path.
 */
object SourceId {
    /** All auto-discovered local .ics calendars share this synthetic source (toggled via
     *  `calendar.discover`, not individually editable). */
    const val DISCOVER = "discover"
    fun caldav(token: String) = "caldav:$token"
    fun ical(url: String) = "ical:$url"
    fun ics(path: String) = "ics:$path"
}

/** A configured place to discover calendars. [calendars] enumerates them (cheap; the actual event
 *  read is deferred to each [RawCalendar.fetchEvents]). */
internal interface CalendarSource {
    suspend fun calendars(): List<RawCalendar>
}

/** Build a [RawCalendar] backed by a local .ics file, read fresh on each sync, attributed to [accountId].
 *  Each read is reported to [health] (null: the discovery bucket, which isn't a listed source). */
private fun icsFileCalendar(
    file: File,
    accountId: String,
    health: SourceHealth?,
    name: String = file.nameWithoutExtension,
): RawCalendar {
    val path = file.absoluteFile.normalize().path
    return RawCalendar(
        platformId = path,
        name = name,
        accountId = accountId,
        acceptsTodos = true,
        fetchEvents = { start, end ->
            try {
                val text = withContext(Dispatchers.IO) { file.readText() }
                parsedEvents(text, path, start, end).also { health?.ok(accountId, path) }
            } catch (e: Exception) {
                log.warn { "Failed to read calendar file ${file.path}: ${e.message}" }
                health?.failed(accountId, path, "Can't read ${file.name}: ${e.message ?: e::class.simpleName}")
                emptyList()
            }
        },
        // By content, not mtime: vdirsyncer rewrites every file on each run, mostly unchanged. A read
        // and a checksum cost a few ms where the parse of a large file costs most of a second.
        fingerprint = {
            try {
                withContext(Dispatchers.IO) { fileFingerprint(file.readBytes()) }
                    .also { health?.ok(accountId, path) }
            } catch (_: Exception) {
                null
            }
        },
        color = { ParsedColors.of(path) },
    )
}

/** [ICalParser.parse] for a calendar that is one iCalendar text (a file, a feed), keeping its colour for
 *  [RawCalendar.color]. */
private fun parsedEvents(text: String, platformId: String, start: Instant, end: Instant): List<CalendarEvent> =
    ICalParser.read(text, calendarId = platformId, start = start, end = end)
        ?.also { ParsedColors.put(platformId, it.color) }?.events.orEmpty()

/** A local calendar file's content, for [RawCalendar.fingerprint]. */
internal data class FileFingerprint(val length: Int, val crc32: Long)

internal fun fileFingerprint(bytes: ByteArray) = FileFingerprint(bytes.size, CRC32().apply { update(bytes) }.value)

/** Expand one configured path (a file, or a directory scanned for `*.ics`) into calendars, all
 *  attributed to [accountId] — so every .ics under a configured dir groups under that dir's source. */
private fun icsPathToCalendars(path: File, accountId: String, health: SourceHealth?): List<RawCalendar> {
    val cals = when {
        path.isDirectory -> path.listFiles { file -> file.isFile && file.extension.equals("ics", true) }
            ?.sortedBy { it.name }?.map { icsFileCalendar(it, accountId, health) } ?: emptyList()
        path.isFile -> listOf(icsFileCalendar(path, accountId, health))
        else -> {
            log.warn { "Calendar path does not exist: ${path.path}" }
            health?.retain(accountId, emptySet())
            health?.failed(accountId, path.path, "No such file or folder")
            return emptyList()
        }
    }
    health?.retain(accountId, cals.map { it.platformId }.toSet())
    return cals
}

/** Local .ics files or directories explicitly listed in config (`calendar.ics_paths`). No egress.
 *  Each configured path is its own source (`ics:<path>`); a directory fans out to one calendar per file. */
internal class IcsPathSource(private val paths: List<String>, private val health: SourceHealth) : CalendarSource {
    override suspend fun calendars(): List<RawCalendar> =
        paths.flatMap { p -> icsPathToCalendars(File(p), SourceId.ics(p), health) }
}

/**
 * Best-effort auto-discovery of calendars the desktop environment already keeps as local .ics files
 * — primarily Calindori (the Plasma Mobile calendar app, which stores plain .ics and is the realistic
 * "reuse the DE's calendars" path on the phone). Gated by `calendar.discover`. No egress.
 *
 * Calindori's own list ([calindoriCalendars]) comes first, under the names it shows: its "external"
 * calendars are files anywhere (a vdirsyncer `singlefile` copy, say) and are found nowhere else. The
 * directory scan adds what that list doesn't name.
 */
internal class DiscoverySource : CalendarSource {
    override suspend fun calendars(): List<RawCalendar> {
        val listed = calindoriCalendars().filter { it.file.isFile }
            .map { icsFileCalendar(it.file, SourceId.DISCOVER, health = null, name = it.name) }
        val candidates = calendarDiscoveryDirs().filter { it.isDirectory }
        val known = listed.map { it.platformId }.toSet()
        val scanned = candidates.flatMap { icsPathToCalendars(it, SourceId.DISCOVER, health = null) }
            .filter { it.platformId !in known }
        log.infoWhenChanged(summaries, "discover",
            "Calendar discovery: ${listed.size} from Calindori's list, ${scanned.size} more in ${candidates.size} known dir(s)")
        return listed + scanned
    }
}

/** One calendar in Calindori's list: the name it shows, its .ics file, and the [lockFile] a sync tool holds
 *  (flock) while it rewrites that file, if its group names one. */
data class NamedIcs(val name: String, val file: File, val lockFile: File? = null)

/** The calendars Calindori shows, read from its `calindorirc` (KConfig): `[general] calendars=` are its
 *  own (`<data>/calindori/calindori_<name>.ics` unless the group names a `file`), `externalCalendars=`
 *  are files kept elsewhere (each group's `file`). Empty when Calindori isn't set up. */
fun calindoriCalendars(): List<NamedIcs> {
    val home = System.getProperty("user.home") ?: return emptyList()
    val configHome = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.config"
    val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share"
    val runtimeDir = System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    val rc = File(configHome, "calindorirc")
    if (!rc.isFile) return emptyList()
    return runCatching { parseCalindoriRc(rc.readText(), File(dataHome, "calindori"), runtimeDir) }
        .onFailure { log.warn { "Can't read ${rc.path}: ${it.message}" } }
        .getOrDefault(emptyList())
}

/** The lock a sync tool holds while it rewrites [file], when Calindori's list names one for it. */
fun calindoriLockFile(file: File): File? = calindoriSyncLocks()[file.absoluteFile.normalize()]

/** The sync locks of Calindori's list: see [syncLocksOf]. */
fun calindoriSyncLocks(): Map<File, File> = syncLocksOf(calindoriCalendars())

/** The [NamedIcs.lockFile] of each of the [calendars] that has one, by its file (absolute, normalized). */
internal fun syncLocksOf(calendars: List<NamedIcs>): Map<File, File> =
    calendars.mapNotNull { c -> c.lockFile?.let { c.file.absoluteFile.normalize() to it } }.toMap()

/**
 * [ownDir]: Calindori's own calendars. [runtimeDir]: `$XDG_RUNTIME_DIR`, which a relative `lockFile` is
 * under, as Calindori resolves it (patch "Save only while no synchronization runs", r103); without it a
 * relative one is ignored.
 */
internal fun parseCalindoriRc(text: String, ownDir: File, runtimeDir: File? = null): List<NamedIcs> {
    val groups = mutableMapOf<String, MutableMap<String, String>>()
    var group: MutableMap<String, String>? = null
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        when {
            line.isEmpty() || line.startsWith("#") -> {}
            line.startsWith("[") && line.endsWith("]") -> group = groups.getOrPut(line.substring(1, line.length - 1)) { mutableMapOf() }
            "=" in line -> group?.put(line.substringBefore('=').trim(), line.substringAfter('=').trim())
        }
    }
    fun names(key: String) = groups["general"]?.get(key).orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }
    fun lockFile(n: String) = groups[n]?.get("lockFile")?.takeIf { it.isNotEmpty() }?.let { lock ->
        if (File(lock).isAbsolute) File(lock) else runtimeDir?.let { File(it, lock) }
    }
    val own = names("calendars").map { n ->
        NamedIcs(n, groups[n]?.get("file")?.let(::File) ?: File(ownDir, "calindori_$n.ics"), lockFile(n))
    }
    val external = names("externalCalendars").mapNotNull { n -> groups[n]?.get("file")?.let { NamedIcs(n, File(it), lockFile(n)) } }
    return (own + external).distinctBy { it.file.absoluteFile.normalize().path }
}

/** Well-known directories where desktop environments keep calendars as plain local .ics files.
 *  Best-effort: only Calindori (Plasma Mobile) is a reliable plain-.ics store; GNOME EDS and KDE
 *  Akonadi keep online calendars in caches we don't read (see README). Shared with the file-watcher. */
fun calendarDiscoveryDirs(): List<File> {
    val home = System.getProperty("user.home") ?: return emptyList()
    val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.local/share"
    return listOf(
        File(dataHome, "calindori"),   // Plasma Mobile (Calindori)
        File(home, ".calendars"),
        File(home, "calendars"),
    )
}

/** A published iCalendar feed fetched over HTTP(S) (e.g. Google/Nextcloud/Outlook "iCal URL").
 *  Opt-in egress (`calendar.ical_urls`). */
internal class IcalUrlSource(
    private val urls: List<String>,
    private val client: HttpClient,
    private val health: SourceHealth,
) : CalendarSource {
    override suspend fun calendars(): List<RawCalendar> = urls.map { url ->
        RawCalendar(
            platformId = url,
            name = urlLabel(url),
            accountId = SourceId.ical(url),
            fetchEvents = { start, end ->
                try {
                    val resp = client.request(url) { header(HttpHeaders.Accept, "text/calendar") }
                    if (!resp.status.isSuccess()) {
                        log.warn { "iCal feed $url returned HTTP ${resp.status}" }
                        health.failed(SourceId.ical(url), url, httpProblem(resp.status.value))
                        emptyList()
                    } else {
                        parsedEvents(resp.bodyAsText(), url, start, end).also { health.ok(SourceId.ical(url), url) }
                    }
                } catch (e: Exception) {
                    log.warn { "Failed to fetch iCal feed $url: ${e.message}" }
                    health.failed(SourceId.ical(url), url, unreachable(e))
                    emptyList()
                }
            },
            color = { ParsedColors.of(url) },
        )
    }
}

/**
 * CalDAV calendars. Point [Entry.url] at the account/principal/home URL and stoandl auto-discovers
 * every calendar collection (RFC 6764/4791: current-user-principal → calendar-home-set → PROPFIND
 * Depth:1); point it at a single calendar collection and only that one is used. Each collection is
 * read with a `calendar-query` REPORT (VEVENT time-range) + Basic auth. Opt-in egress
 * (`calendar.caldav`). No Digest/OAuth. Use `stoandl calendar disable` to drop discovered calendars
 * you don't want.
 */
internal class CalDavSource(
    private val entries: List<Entry>,
    private val client: HttpClient,
    private val secretStore: SecretStore,
    private val health: SourceHealth,
) : CalendarSource {
    /** A configured account: an opaque [id] (the source/secret key), its [url] and [username]. The
     *  password is NOT held here — it's resolved per sync from [secretStore] under `caldav:<id>`. */
    data class Entry(val id: String, val url: String, val username: String)
    /** [todos]: the collection takes VTODO (its supported-calendar-component-set lists it, or it has none).
     *  [color]: its `calendar-color` ([CalendarColor]; 0: none), null for a URL that wasn't discovered. */
    private data class Collection(val url: String, val name: String, val todos: Boolean = true, val color: Int? = null)

    override suspend fun calendars(): List<RawCalendar> = entries.flatMap { e ->
        val accountId = SourceId.caldav(e.id)
        val password = withContext(Dispatchers.IO) { secretStore.get(accountId) } ?: ""
        val auth = e.username.takeIf { it.isNotBlank() }
            ?.let { "Basic " + Base64.getEncoder().encodeToString("${e.username}:$password".toByteArray()) }
        val collections = discover(e.url, auth).ifEmpty {
            // Not discoverable (or already a leaf collection) — use the URL as a single calendar.
            listOf(Collection(e.url, urlLabel(e.url)))
        }
        log.infoWhenChanged(summaries, "caldav ${e.url}",
            "CalDAV ${e.url}: ${collections.size} calendar(s) [${collections.joinToString { it.name }}]")
        health.retain(accountId, collections.map { it.url }.toSet())
        collections.map { col -> calendarFor(col, auth, accountId) }
    }

    private fun calendarFor(col: Collection, auth: String?, accountId: String): RawCalendar = RawCalendar(
        platformId = col.url,
        name = col.name,
        accountId = accountId,
        acceptsTodos = col.todos,
        color = { col.color },
        fetchEvents = { start, end ->
            try {
                val resp = client.request(col.url) {
                    method = HttpMethod("REPORT")
                    header("Depth", "1")
                    auth?.let { header(HttpHeaders.Authorization, it) }
                    header(HttpHeaders.ContentType, "application/xml; charset=utf-8")
                    setBody(calendarQuery(start, end))
                }
                if (!resp.status.isSuccess()) {
                    log.warn { "CalDAV ${col.url} returned HTTP ${resp.status}" }
                    health.failed(accountId, col.url, httpProblem(resp.status.value))
                    emptyList()
                } else {
                    extractCalendarData(resp.bodyAsText()).flatMap { ical ->
                        ICalParser.parse(ical, calendarId = col.url, start = start, end = end)
                    }.also { health.ok(accountId, col.url) }
                }
            } catch (ex: Exception) {
                log.warn { "Failed CalDAV query ${col.url}: ${ex.message}" }
                health.failed(accountId, col.url, unreachable(ex))
                emptyList()
            }
        },
    )

    /**
     * RFC 6764/4791 discovery from [baseUrl]: one PROPFIND for resourcetype + displayname +
     * current-user-principal + calendar-home-set, then branch — the URL is itself a calendar (use it
     * alone); it advertises a calendar-home-set (it's the principal → list that home); or it gives a
     * current-user-principal (PROPFIND that for the home, then list). Best-effort: returns empty on any
     * failure so the caller falls back to the raw URL, whose event read then reports the problem (a
     * sign-in failure fails both alike).
     */
    private suspend fun discover(baseUrl: String, auth: String?): List<Collection> {
        return try {
            val xml = propfind(baseUrl, auth, "0", PROPFIND_DISCOVER)
            val info = withContext(Dispatchers.IO) { parseDiscover(xml) }
            when {
                info.selfIsCalendar -> listOf(Collection(baseUrl, info.selfName ?: urlLabel(baseUrl), info.selfTodos, info.selfColor))
                info.homeHref != null -> listCalendars(resolveHref(baseUrl, info.homeHref), auth)
                info.principalHref != null -> {
                    val principalUrl = resolveHref(baseUrl, info.principalHref)
                    val homeXml = propfind(principalUrl, auth, "0", PROPFIND_HOME_SET)
                    val home = withContext(Dispatchers.IO) { firstHomeHref(parseXml(homeXml)) } ?: return emptyList()
                    listCalendars(resolveHref(principalUrl, home), auth)
                }
                else -> emptyList()
            }
        } catch (ex: Exception) {
            log.warn { "CalDAV discovery failed for $baseUrl: ${ex.message}" }
            emptyList()
        }
    }

    /** PROPFIND Depth:1 on the calendar-home-set → every child that is a calendar collection. */
    private suspend fun listCalendars(homeUrl: String, auth: String?): List<Collection> {
        val xml = propfind(homeUrl, auth, "1", PROPFIND_LIST)
        return withContext(Dispatchers.IO) {
            val responses = parseXml(xml).getElementsByTagNameNS(DAV_NS, "response")
            (0 until responses.length).mapNotNull { i ->
                val resp = responses.item(i) as? Element ?: return@mapNotNull null
                if (!resp.isCalendarCollection()) return@mapNotNull null
                val href = resp.firstTextNS(DAV_NS, "href") ?: return@mapNotNull null
                Collection(
                    resolveHref(homeUrl, href), resp.firstTextNS(DAV_NS, "displayname") ?: urlLabel(href),
                    resp.takesTodos(), resp.calendarColor(),
                )
            }
        }
    }

    /** A PROPFIND's multistatus body; a failed status throws [DavStatus]. */
    private suspend fun propfind(url: String, auth: String?, depth: String, body: String): String {
        val resp = client.request(url) {
            method = HttpMethod("PROPFIND")
            header("Depth", depth)
            auth?.let { header(HttpHeaders.Authorization, it) }
            header(HttpHeaders.ContentType, "application/xml; charset=utf-8")
            setBody(body)
        }
        if (!resp.status.isSuccess()) throw DavStatus(resp.status.value)
        return resp.bodyAsText()
    }

    private class DavStatus(val status: Int) : Exception("PROPFIND returned HTTP $status")

    private fun calendarQuery(start: Instant, end: Instant): String {
        val s = caldavStamp(start)
        val en = caldavStamp(end)
        return """<?xml version="1.0" encoding="utf-8" ?>
<C:calendar-query xmlns:D="DAV:" xmlns:C="urn:ietf:params:xml:ns:caldav">
  <D:prop><C:calendar-data/></D:prop>
  <C:filter>
    <C:comp-filter name="VCALENDAR">
      <C:comp-filter name="VEVENT">
        <C:time-range start="$s" end="$en"/>
      </C:comp-filter>
    </C:comp-filter>
  </C:filter>
</C:calendar-query>"""
    }

    /** Pull every <C:calendar-data> payload (one VCALENDAR each) out of a 207 multistatus body. */
    private suspend fun extractCalendarData(xml: String): List<String> = try {
        withContext(Dispatchers.IO) {
            val nodes = parseXml(xml).getElementsByTagNameNS(CALDAV_NS, "calendar-data")
            (0 until nodes.length).mapNotNull { nodes.item(it).textContent?.takeIf { t -> t.isNotBlank() } }
        }
    } catch (e: Exception) {
        log.warn { "Failed to parse CalDAV multistatus: ${e.message}" }
        emptyList()
    }

    private data class DiscoverInfo(
        val selfIsCalendar: Boolean, val selfName: String?, val selfTodos: Boolean, val selfColor: Int,
        val principalHref: String?, val homeHref: String?,
    )

    /** Parse the Depth:0 discovery PROPFIND: is the URL itself a calendar, and what principal/home does
     *  it advertise? */
    private fun parseDiscover(xml: String): DiscoverInfo {
        val doc = parseXml(xml)
        val self = doc.getElementsByTagNameNS(DAV_NS, "response").item(0) as? Element
        return DiscoverInfo(
            selfIsCalendar = self?.isCalendarCollection() == true,
            selfName = self?.firstTextNS(DAV_NS, "displayname"),
            selfTodos = self?.takesTodos() ?: true,
            selfColor = self?.calendarColor() ?: 0,
            principalHref = (doc.getElementsByTagNameNS(DAV_NS, "current-user-principal").item(0) as? Element)
                ?.firstTextNS(DAV_NS, "href"),
            homeHref = firstHomeHref(doc),
        )
    }

    private fun firstHomeHref(doc: Document): String? =
        (doc.getElementsByTagNameNS(CALDAV_NS, "calendar-home-set").item(0) as? Element)
            ?.firstTextNS(DAV_NS, "href")

    companion object {
        private const val DAV_NS = "DAV:"
        private const val CALDAV_NS = "urn:ietf:params:xml:ns:caldav"
        private val PROPFIND_DISCOVER = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop>
<d:resourcetype/><d:displayname/><d:current-user-principal/><c:calendar-home-set/><c:supported-calendar-component-set/>
<x1:calendar-color xmlns:x1="$APPLE_ICAL_NS"/>
</d:prop></d:propfind>"""
        private val PROPFIND_HOME_SET = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><c:calendar-home-set/></d:prop></d:propfind>"""
        private val PROPFIND_LIST = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop><d:resourcetype/><d:displayname/><c:supported-calendar-component-set/>
<x1:calendar-color xmlns:x1="$APPLE_ICAL_NS"/></d:prop></d:propfind>"""
    }
}

/** CalDAV time-range stamps are UTC basic-format: yyyyMMdd'T'HHmmss'Z'. */
private fun caldavStamp(instant: Instant): String {
    val z = java.time.Instant.ofEpochSecond(instant.epochSeconds).atZone(java.time.ZoneOffset.UTC)
    return java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").format(z)
}

/** A short human label for a URL: last non-empty path segment, else the host. */
private fun urlLabel(url: String): String = try {
    val uri = java.net.URI(url)
    uri.path?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: uri.host ?: url
} catch (e: Exception) {
    url
}

/** Resolve a (possibly absolute-path or relative) DAV href against a base URL. */
private fun resolveHref(base: String, href: String): String = try {
    java.net.URI(base).resolve(href.trim()).toString()
} catch (e: Exception) {
    href
}

private fun parseXml(xml: String): Document =
    DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))

/** First non-blank text of the first descendant [local] element in namespace [ns], or null. */
private fun Element.firstTextNS(ns: String, local: String): String? =
    getElementsByTagNameNS(ns, local).item(0)?.textContent?.trim()?.takeIf { it.isNotBlank() }

/** True if any <D:resourcetype> under this element declares the CalDAV `<C:calendar/>` type. */
private fun Element.isCalendarCollection(): Boolean {
    val rts = getElementsByTagNameNS("DAV:", "resourcetype")
    for (i in 0 until rts.length) {
        val rt = rts.item(i) as? Element ?: continue
        if (rt.getElementsByTagNameNS("urn:ietf:params:xml:ns:caldav", "calendar").length > 0) return true
    }
    return false
}

/** Apple's CalDAV extensions, whose `calendar-color` (`#RRGGBB` or `#RRGGBBAA`) most servers keep. */
private const val APPLE_ICAL_NS = "http://apple.com/ns/ical/"

/** This response's `calendar-color` ([CalendarColor.parseHex]; 0: none). Read only from a propstat whose
 *  status is 200: a server that doesn't keep the property lists it, empty, under a 404 one. */
private fun Element.calendarColor(): Int {
    val propstats = getElementsByTagNameNS("DAV:", "propstat")
    for (i in 0 until propstats.length) {
        val ps = propstats.item(i) as? Element ?: continue
        val status = ps.getElementsByTagNameNS("DAV:", "status").item(0)?.textContent?.trim().orEmpty()
        if (status.split(' ').getOrNull(1) != "200") continue
        ps.firstTextNS(APPLE_ICAL_NS, "calendar-color")?.let { return CalendarColor.parseHex(it) }
    }
    return 0
}

/** Whether this collection takes VTODO: RFC 4791 §5.2.3, a collection without a
 *  supported-calendar-component-set takes every component type. */
internal fun Element.takesTodos(): Boolean {
    val set = getElementsByTagNameNS("urn:ietf:params:xml:ns:caldav", "supported-calendar-component-set").item(0) as? Element
        ?: return true
    val comps = set.getElementsByTagNameNS("urn:ietf:params:xml:ns:caldav", "comp")
    if (comps.length == 0) return true
    return (0 until comps.length).any { (comps.item(it) as Element).getAttribute("name").equals("VTODO", ignoreCase = true) }
}
