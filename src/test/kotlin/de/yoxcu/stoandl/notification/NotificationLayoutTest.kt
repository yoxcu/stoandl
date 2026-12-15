package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.notification.AppNamePlacement.HEADER
import de.yoxcu.stoandl.notification.AppNamePlacement.OFF
import de.yoxcu.stoandl.notification.AppNamePlacement.SMALL
import de.yoxcu.stoandl.notification.AppNamePlacement.SUBTITLE
import de.yoxcu.stoandl.pebble.WatchPrefsControl
import de.yoxcu.stoandl.testutil.fakeConnectedWatch
import de.yoxcu.stoandl.testutil.strictStub
import de.yoxcu.stoandl.testutil.unexpected
import io.rebble.libpebblecommon.connection.ConnectingKnownPebbleDevice
import io.rebble.libpebblecommon.connection.KnownPebbleDevice
import io.rebble.libpebblecommon.metadata.WatchHardwarePlatform
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** Which text goes into which watch attribute: the only layout control the firmware leaves the host, and
 *  a mistake there (the app name twice, a lost subtitle) only shows on the wrist. */
class NotificationLayoutTest {
    @Test
    fun `the app name goes where the placement says`() {
        // NeoChat's live group message: title = room, body = "Sender: text".
        assertEquals(WatchFields("Room", null, "NeoChat", "Alice: hi"), watchFields("NeoChat", "Room", null, "Alice: hi", SMALL))
        assertEquals(WatchFields("Room", "NeoChat", null, "Alice: hi"), watchFields("NeoChat", "Room", null, "Alice: hi", SUBTITLE))
        assertEquals(WatchFields("Room", null, null, "Alice: hi"), watchFields("NeoChat", "Room", null, "Alice: hi", OFF))
    }

    @Test
    fun `a source's own subtitle keeps the subtitle slot`() {
        // The Matrix extension: title = sender, subtitle = room.
        assertEquals(WatchFields("Alice", "#weekend", null, "dinner?"), watchFields("Matrix", "Alice", "#weekend", "dinner?", SUBTITLE))
        assertEquals(WatchFields("Alice", "#weekend", "Matrix", "dinner?"), watchFields("Matrix", "Alice", "#weekend", "dinner?", SMALL))
        assertEquals(WatchFields("Alice", "#weekend", null, "dinner?"), watchFields("Matrix", "Alice", "#weekend", "dinner?", OFF))
    }

    @Test
    fun `an empty or blank source subtitle is no subtitle`() {
        assertEquals("Matrix", watchFields("Matrix", "Alice", "", "x", SUBTITLE).subtitle)
        assertEquals("Matrix", watchFields("Matrix", "Alice", "  ", "x", SUBTITLE).subtitle)
        assertNull(watchFields("Matrix", "Alice", "", "x", SMALL).subtitle)
    }

    @Test
    fun `the app name is not repeated when it is the title`() {
        // NeoChat titles a DM with the peer's name, which can be the app's own name; case and spaces don't count.
        assertEquals(WatchFields("neochat ", null, null, "x"), watchFields("NeoChat", "neochat ", null, "x", SMALL))
        assertEquals(WatchFields("NeoChat", null, null, "x"), watchFields("NeoChat", "NeoChat", null, "x", SUBTITLE))
    }

    @Test
    fun `the app name is not repeated when it is the source subtitle`() {
        assertEquals(WatchFields("Alice", "matrix", null, "x"), watchFields("Matrix", "Alice", "matrix", "x", SMALL))
        assertEquals(WatchFields("Alice", " Matrix", null, "x"), watchFields("Matrix", "Alice", " Matrix", "x", SUBTITLE))
    }

    @Test
    fun `a blank app name is never shown`() {
        AppNamePlacement.entries.forEach { p ->
            assertEquals(WatchFields("T", null, null, "b"), watchFields("", "T", null, "b", p), "$p")
            assertEquals(WatchFields("T", null, null, "b"), watchFields("  ", "T", null, "b", p), "$p")
        }
    }

    @Test
    fun `the app name is trimmed, the title is kept as sent`() {
        assertEquals(WatchFields(" T ", null, "App", null), watchFields(" App ", " T ", null, "", SMALL))
    }

    @Test
    fun `an empty body is not sent and an empty title still is`() {
        assertEquals(WatchFields("", null, "App", null), watchFields("App", "", null, "", SMALL))
        assertEquals(" ", watchFields("App", "T", null, " ", SMALL).body)
    }

    @Test
    fun `header puts the app name only in the header, never twice`() {
        assertEquals(WatchFields("Room", null, null, "Alice: hi", header = "NeoChat"), watchFields("NeoChat", "Room", null, "Alice: hi", HEADER))
        assertEquals(WatchFields("Alice", "#weekend", null, "x", header = "Matrix"), watchFields("Matrix", "Alice", "#weekend", "x", HEADER))
        assertEquals(WatchFields("demo", null, null, "x"), watchFields("Demo", "demo", null, "x", HEADER))
        assertNull(watchFields("Matrix", "Alice", "matrix", "x", HEADER).header)
        // The banner rules don't move it: a messaging item just shows no app name on a banner-title watch.
        assertEquals("Matrix", watchFields("Matrix", "Alice", "Room", "x", HEADER, bannerTitle = true, sender = "Room", messagingOrEmail = true).header)
    }

    @Test
    fun `on a banner-title watch a subtitle equal to the sender is dropped`() {
        // A Matrix group message: title = person, subtitle = sender = room. The firmware then puts the room in the
        // banner and the person as the card's title; with the subtitle kept it would do the reverse.
        val group = watchFields("Matrix", "Alice", "Room", "dinner?", SMALL, bannerTitle = true, sender = "Room", messagingOrEmail = true)
        assertEquals(WatchFields("Alice", null, "Matrix", "dinner?"), group)
        // Case and spaces don't count.
        assertNull(watchFields("Matrix", "Alice", " room", "x", SMALL, bannerTitle = true, sender = "Room ", messagingOrEmail = true).subtitle)
        // A different subtitle stays.
        assertEquals("#weekend", watchFields("Matrix", "Alice", "#weekend", "x", SMALL, bannerTitle = true, sender = "Room", messagingOrEmail = true).subtitle)
    }

    @Test
    fun `on a banner-title watch the subtitle placement never fills a message's subtitle`() {
        val group = watchFields("Matrix", "Alice", "Room", "dinner?", SUBTITLE, bannerTitle = true, sender = "Room", messagingOrEmail = true)
        assertNull(group.subtitle)
        assertEquals("Matrix", group.small)
        assertEquals("Alice", group.title)
        // A Matrix DM as the extension sends it (no subtitle, no sender, the Element icon) or a Signal-icon app
        // without a sender: the small line too.
        val dm = isMessagingOrEmail(TimelineIcon.NotificationElement, null)
        assertEquals(WatchFields("Bob", null, "Matrix", "hi"), watchFields("Matrix", "Bob", null, "hi", SUBTITLE, bannerTitle = true, messagingOrEmail = dm))
        // With the generic icon it would be a generic app, and the firmware would make "Matrix" the card's title.
        val generic = isMessagingOrEmail(TimelineIcon.NotificationGeneric, null)
        assertEquals(WatchFields("Bob", "Matrix", null, "hi"), watchFields("Matrix", "Bob", null, "hi", SUBTITLE, bannerTitle = true, messagingOrEmail = generic))
        assertEquals(WatchFields("Bob", null, "Signal", "hi"), watchFields("Signal", "Bob", null, "hi", SUBTITLE, bannerTitle = true, messagingOrEmail = true))
        // A generic app keeps the subtitle placement.
        assertEquals(WatchFields("Update", "Discover", null, "ready"), watchFields("Discover", "Update", null, "ready", SUBTITLE, bannerTitle = true))
    }

    @Test
    fun `without a banner title nothing changes`() {
        assertEquals(WatchFields("Alice", "Room", "Matrix", "dinner?"), watchFields("Matrix", "Alice", "Room", "dinner?", SMALL, sender = "Room", messagingOrEmail = true))
        assertEquals(WatchFields("Alice", "Room", null, "dinner?"), watchFields("Matrix", "Alice", "Room", "dinner?", SUBTITLE, sender = "Room", messagingOrEmail = true))
        assertEquals(WatchFields("Bob", "Matrix", null, "hi"), watchFields("Matrix", "Bob", null, "hi", SUBTITLE, sender = "Bob", messagingOrEmail = true))
    }

    @Test
    fun `only a Time 2 on 4_48 or later draws the banner title`() {
        fun fw(tag: String) = WatchPrefsControl.firmwareOf(tag)!!
        assertTrue(hasBannerTitle(WatchType.EMERY, fw("v4.48.0")))
        assertTrue(hasBannerTitle(WatchType.EMERY, fw("v4.48.3")))
        assertTrue(hasBannerTitle(WatchType.EMERY, fw("v5.0.0")))
        assertFalse(hasBannerTitle(WatchType.EMERY, fw("v4.47.3")))
        assertFalse(hasBannerTitle(WatchType.BASALT, fw("v4.48.3")))
        assertFalse(hasBannerTitle(WatchType.GABBRO, fw("v4.48.3")))
    }

    @Test
    fun `the watch a notification goes to decides the banner title, connected or not`() {
        val time2On448 = known(WatchHardwarePlatform.CORE_OBELIX_PVT, "v4.48.3", lastConnected = 200)
        val steel = known(WatchHardwarePlatform.PEBBLE_SNOWY_DVT, "v4.48.3", lastConnected = 100)
        assertFalse(bannerTitleFor(null))
        assertFalse(bannerTitleFor(emptyList()))
        // The connected watch, whatever the others are.
        assertTrue(bannerTitleFor(listOf(steel, fakeConnectedWatch(WatchHardwarePlatform.CORE_OBELIX_PVT, "v4.48.3"))))
        assertFalse(bannerTitleFor(listOf(time2On448, fakeConnectedWatch(WatchHardwarePlatform.CORE_OBELIX_PVT, "v4.47.3"))))
        // None connected (a Quiet Time link pause): the one catch-up delivers to, the latest connected, by the
        // firmware it last ran.
        assertTrue(bannerTitleFor(listOf(steel, time2On448)))
        assertFalse(bannerTitleFor(listOf(steel, known(WatchHardwarePlatform.CORE_OBELIX_PVT, "v4.47.3", lastConnected = 200))))
        // A watch connecting holds the goal, even when another connected later.
        val connecting = strictStub<ConnectingKnownPebbleDevice> { method, _ ->
            when (method) {
                "getRunningFwVersion" -> "v4.4.3"
                "getWatchType" -> WatchHardwarePlatform.PEBBLE_SNOWY_DVT
                "getLastConnected" -> Instant.fromEpochSeconds(50)
                else -> unexpected("ConnectingKnownPebbleDevice", method)
            }
        }
        assertFalse(bannerTitleFor(listOf(time2On448, connecting)))
        // A firmware tag that doesn't parse decides nothing.
        assertFalse(bannerTitleFor(listOf(known(WatchHardwarePlatform.CORE_OBELIX_PVT, "", lastConnected = 1))))
    }

    private fun known(platform: WatchHardwarePlatform, firmware: String, lastConnected: Long): KnownPebbleDevice =
        strictStub { method, _ ->
            when (method) {
                "getRunningFwVersion" -> firmware
                "getWatchType" -> platform
                "getLastConnected" -> Instant.fromEpochSeconds(lastConnected)
                else -> unexpected("KnownPebbleDevice", method)
            }
        }

    @Test
    fun `messaging and email items are told by a sender or the firmware's icon sets`() {
        assertTrue(isMessagingOrEmail(TimelineIcon.NotificationGeneric, "Room"))
        assertTrue(isMessagingOrEmail(TimelineIcon.NotificationSignal, null))
        assertTrue(isMessagingOrEmail(TimelineIcon.GenericSms, null))
        assertTrue(isMessagingOrEmail(TimelineIcon.NotificationGmail, null))
        assertFalse(isMessagingOrEmail(TimelineIcon.NotificationGeneric, null))
        assertFalse(isMessagingOrEmail(TimelineIcon.NotificationGeneric, "  "))
        assertFalse(isMessagingOrEmail(TimelineIcon.NotificationReminder, null))
        // The sets are disjoint and every icon in them is one a notification can carry.
        assertTrue(MESSAGING_ICONS.intersect(EMAIL_ICONS).isEmpty())
        assertTrue((MESSAGING_ICONS + EMAIL_ICONS).all { it.hasTinyVariant })
        assertEquals(21, MESSAGING_ICONS.size)
        assertEquals(6, EMAIL_ICONS.size)
    }

    @Test
    fun `placement tokens parse case-insensitively and unknown ones are null`() {
        assertEquals(SMALL, AppNamePlacement.parse("small"))
        assertEquals(SUBTITLE, AppNamePlacement.parse("Subtitle"))
        assertEquals(HEADER, AppNamePlacement.parse(" header"))
        assertEquals("small|subtitle|header|off", AppNamePlacement.TOKENS)
        assertEquals(OFF, AppNamePlacement.parse(" OFF "))
        assertNull(AppNamePlacement.parse("huge"))
        assertNull(AppNamePlacement.parse(""))
        assertNull(AppNamePlacement.parse("default"))
    }
}
