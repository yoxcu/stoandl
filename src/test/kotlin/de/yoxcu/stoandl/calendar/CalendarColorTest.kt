package de.yoxcu.stoandl.calendar

import com.sun.net.httpserver.HttpServer
import de.yoxcu.stoandl.secret.FileSecretStore
import de.yoxcu.stoandl.util.stoandlHttpClient
import io.rebble.libpebblecommon.database.entity.CalendarEntity
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * A calendar's colour for its pins (`calendar.pin_colors`): the hex and CSS forms, CalDAV's `calendar-color`
 * (only from a 200 propstat, on the listing and the discover path), a file's colour from its last parse and
 * the stored colour standing in until then.
 */
class CalendarColorTest {
    private val tmp = Files.createTempDirectory("calcolor").toFile()

    // --- the colour forms ----------------------------------------------------------------------------

    @Test
    fun `hex colours are opaque ARGB in any case, with or without alpha and blanks`() {
        assertEquals(0xFFFF2968.toInt(), CalendarColor.parseHex("#FF2968"))
        assertEquals(0xFFFF2968.toInt(), CalendarColor.parseHex(" #ff2968ff "))
        assertEquals(0xFF3366CC.toInt(), CalendarColor.parseHex("#3366CC00"), "RGBA order, alpha always FF")
        assertEquals(0xFF3366CC.toInt(), CalendarColor.parseHex("3366cc"))
    }

    @Test
    fun `a malformed colour is none`() {
        for (bad in listOf(null, "", "#", "#FFF", "#FF29", "#FF2968F", "#GG2968", "red", "#FF2968FF00")) {
            assertEquals(0, CalendarColor.parseHex(bad), "$bad")
        }
        assertEquals(0, CalendarColor.parse("not-a-colour"))
    }

    @Test
    fun `a CSS colour name in any case, or hex`() {
        assertEquals(0xFF663399.toInt(), CalendarColor.parse("RebeccaPurple"))
        assertEquals(0xFFFFA500.toInt(), CalendarColor.parse(" orange "))
        assertEquals(0xFF008080.toInt(), CalendarColor.parse("teal"))
        assertEquals(0xFF102030.toInt(), CalendarColor.parse("#102030"))
    }

    // --- iCalendar files and feeds -------------------------------------------------------------------

    /** A one-event calendar with [header] lines (CRLF-separated) after PRODID; the event has its own COLOR. */
    private fun ics(header: String) = listOf(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//stoandl//test//EN", header,
        "BEGIN:VEVENT", "UID:e1", "DTSTAMP:20261201T000000Z", "DTSTART:20261216T090000Z", "DTEND:20261216T100000Z",
        "SUMMARY:Standup", "COLOR:green", "END:VEVENT", "END:VCALENDAR",
    ).joinToString("\r\n", postfix = "\r\n")

    private fun colorOf(text: String) =
        ICalParser.read(text, "t", Instant.parse("2026-12-15T00:00:00Z"), Instant.parse("2026-12-20T00:00:00Z"))?.color

    @Test
    fun `a file's X-APPLE-CALENDAR-COLOR, else its COLOR, never an event's`() {
        assertEquals(0xFFFF2968.toInt(), colorOf(ics("X-APPLE-CALENDAR-COLOR:#FF2968FF")))
        assertEquals(0xFF663399.toInt(), colorOf(ics("COLOR:rebeccapurple")))
        assertEquals(0xFFFF2968.toInt(), colorOf(ics("X-APPLE-CALENDAR-COLOR:#FF2968\r\nCOLOR:teal")))
        assertEquals(0xFF008080.toInt(), colorOf(ics("X-APPLE-CALENDAR-COLOR:bogus\r\nCOLOR:teal")))
        assertEquals(0, colorOf(ics("X-WR-CALNAME:Work")), "the event's COLOR is not the calendar's")
    }

    @Test
    fun `a file's colour is known once its events were read`() = runBlocking {
        val file = File(tmp, "work.ics").apply { writeText(ics("X-APPLE-CALENDAR-COLOR:#0088CC")) }
        val cal = IcsPathSource(listOf(file.path), SourceHealth()).calendars().single()
        assertNull(cal.color(), "not parsed yet")
        cal.fetchEvents(Instant.parse("2026-12-15T00:00:00Z"), Instant.parse("2026-12-20T00:00:00Z"))
        assertEquals(0xFF0088CC.toInt(), cal.color())
        // A later enumeration rebuilds the calendar; the colour is still the last parse's.
        assertEquals(0xFF0088CC.toInt(), IcsPathSource(listOf(file.path), SourceHealth()).calendars().single().color())
    }

    @Test
    fun `until a calendar's colour is known the stored one stands, a known none does not`() = runBlocking {
        var color: Int? = null
        val source = object : CalendarSource {
            override suspend fun calendars() = listOf(
                RawCalendar("/cal/a.ics", "a", SourceId.DISCOVER, fetchEvents = { _, _ -> emptyList() }, color = { color }),
            )
        }
        val reader = LinuxSystemCalendar(
            sources = { listOf(source) }, intervalMinutes = { 30 }, watchDirs = { emptyList() },
            storedCalendars = {
                listOf(CalendarEntity(platformId = "/cal/a.ics", name = "a", ownerName = "", ownerId = "", color = 0xFF112233.toInt(), enabled = true))
            },
        )
        assertEquals(0xFF112233.toInt(), reader.getCalendars().single().color)
        color = 0
        assertEquals(0, reader.getCalendars().single().color)
        color = 0xFF445566.toInt()
        assertEquals(0xFF445566.toInt(), reader.getCalendars().single().color)
    }

    // --- CalDAV ----------------------------------------------------------------------------------------

    /** Depth and path → the multistatus answered; every PROPFIND body is kept. */
    private val answers = mutableMapOf<String, String>()
    private val bodies = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            bodies += ex.requestBody.readBytes().decodeToString()
            val xml = answers["${ex.requestHeaders.getFirst("Depth")} ${ex.requestURI.path}"]
            if (xml == null) {
                ex.sendResponseHeaders(404, -1)
            } else {
                val bytes = xml.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/xml; charset=utf-8")
                ex.sendResponseHeaders(207, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            ex.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val client = stoandlHttpClient()
    private val secrets = FileSecretStore(File(tmp, "secrets"))

    @AfterTest
    fun tearDown() {
        server.stop(0)
        client.close()
        tmp.deleteRecursively()
    }

    private fun multistatus(vararg responses: String) =
        """<?xml version="1.0" encoding="utf-8"?>
<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:x1="http://apple.com/ns/ical/">
${responses.joinToString("\n")}
</d:multistatus>"""

    private fun calendarResponse(href: String, name: String, ok: String, missing: String = "") = """
<d:response><d:href>$href</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>$name</d:displayname>$ok</d:prop>
    <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  <d:propstat><d:prop>$missing</d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>
</d:response>"""

    private fun calendars(url: String) = runBlocking {
        CalDavSource(listOf(CalDavSource.Entry("a1", url, "")), client, secrets, SourceHealth()).calendars()
            .associate { it.name to it.color() }
    }

    @Test
    fun `an account's calendars take calendar-color from the 200 propstat only`() {
        answers["0 /dav/"] = multistatus("""
<d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype>
  <c:calendar-home-set><d:href>/dav/home/</d:href></c:calendar-home-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
</d:response>""")
        answers["1 /dav/home/"] = multistatus(
            """<d:response><d:href>/dav/home/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
  <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>""",
            calendarResponse("/dav/home/work/", "Work", ok = "<x1:calendar-color>#FF2968FF</x1:calendar-color>"),
            calendarResponse("/dav/home/plain/", "Plain", ok = "", missing = "<x1:calendar-color>#00FF00</x1:calendar-color>"),
            calendarResponse("/dav/home/clear/", "Clear", ok = "<x1:calendar-color>#3366CC00</x1:calendar-color>"),
        )
        assertEquals(
            mapOf("Work" to 0xFFFF2968.toInt(), "Plain" to 0, "Clear" to 0xFF3366CC.toInt()),
            calendars("$base/dav/"),
        )
        assertTrue(bodies.isNotEmpty() && bodies.all { "calendar-color" in it }, "every PROPFIND asks for it")
    }

    @Test
    fun `a calendar's own URL takes its colour from the discover PROPFIND`() {
        answers["0 /dav/home/work/"] = multistatus(
            calendarResponse("/dav/home/work/", "Work", ok = "<x1:calendar-color> #0088cc </x1:calendar-color>"),
        )
        assertEquals(mapOf("Work" to 0xFF0088CC.toInt()), calendars("$base/dav/home/work/"))
    }

    @Test
    fun `a URL that can't be discovered has no colour of its own`() {
        assertEquals(mapOf("nowhere" to null), calendars("$base/dav/nowhere/"))
    }
}
