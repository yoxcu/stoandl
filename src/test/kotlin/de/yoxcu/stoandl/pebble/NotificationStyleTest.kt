package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.notification.DefaultVibePattern
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The per-app style vocabulary. A name the send path can't resolve used to be stored anyway and buzz
 * the default vibe or show the app's icon, while the GUI reported success, so every name a picker
 * offers must survive the store-and-send round trip.
 */
class NotificationStyleTest {

    @Test
    fun builtInVibesResolveByDisplayOrEnumName() {
        assertEquals(listOf(200u, 75u, 200u), perAppVibe("Double"))
        assertEquals(listOf(200u, 75u, 200u), perAppVibe("double"))
        assertEquals(DefaultVibePattern.OhhhOh.pattern.map { it.toUInt() }, perAppVibe("Ohhh, Oh"))
        assertEquals(DefaultVibePattern.Ole.pattern.map { it.toUInt() }, perAppVibe("ole"))
        assertEquals(listOf(100u, 50u, 100u), perAppVibe("100, 50,100"))
    }

    @Test
    fun unknownVibesAreRefusedNotStored() {
        // The GUI's old list offered these; none is a watch vibration.
        for (name in listOf("Subtle", "Heartbeat", "pulse", "100,x")) {
            assertNull(normalizeVibe(name), name)
            assertNull(perAppVibe(name), name)
        }
        assertEquals("Ohhh, Oh", normalizeVibe("ohhhoh"))
        assertEquals("100,50", normalizeVibe(" 100 , 50 "))
    }

    @Test
    fun iconsAndColoursNormalizeToEnumNames() {
        assertEquals("TimelineCalendar", normalizeIcon("timelinecalendar"))
        assertEquals(TimelineIcon.TimelineCalendar.name, normalizeIcon(TimelineIcon.TimelineCalendar.code))
        assertNull(normalizeIcon("Bell"))
        assertEquals("ChromeYellow", normalizeColor("chromeyellow"))
        assertNull(normalizeColor("Mauve"))
    }

    @Test
    fun iconsWithoutASmallVersionAreRefusedAndFallBack() {
        // ThumbsUp has no 25x25 variant (upstream d38da9ef): as a tiny icon the watch would show another one.
        assertNull(normalizeIcon("ThumbsUp"))
        assertNull(normalizeIcon(TimelineIcon.ThumbsUp.code))
        assertNull(timelineIconOf("thumbsup"))
        assertEquals(TimelineIcon.ThumbsUp, iconWithoutTinyVariant("thumbsup"))
        assertNull(iconWithoutTinyVariant("NotificationGeneric"))
        assertNull(iconWithoutTinyVariant("Bell"))
        // A stored style or an extension's iconCode naming one falls back to the app's own icon.
        assertEquals(TimelineIcon.GenericEmail, perAppIcon("ThumbsUp", "Evolution"))
        assertEquals(TimelineIcon.NotificationGeneric, perAppIcon("NotificationGeneric", "Evolution"))
        // `notif list` reports what the watch shows: nothing for such a stored icon, as for none.
        assertEquals("", listedIcon("ThumbsUp"))
        assertEquals("", listedIcon(null))
        assertEquals("NotificationGeneric", listedIcon("NotificationGeneric"))
        assertEquals("NotificationGeneric", normalizeIcon("notificationgeneric"))
        assertEquals(13, TimelineIcon.entries.count { !it.hasTinyVariant })
        assertTrue(ICON_CHOICES.all { (_, icon) -> icon.hasTinyVariant })
    }

    @Test
    fun everyAdvertisedChoiceRoundTrips() {
        val records = notifStyleChoices().map { it.split('\t') }
        val vibes = records.filter { it[0] == "vibe" }
        val icons = records.filter { it[0] == "icon" }
        assertEquals(DefaultVibePattern.entries.size, vibes.size)
        assertEquals(ICON_CHOICES.size, icons.size)
        for ((kind, value, _) in records) {
            when (kind) {
                "vibe" -> {
                    assertEquals(value, normalizeVibe(value))
                    assertEquals(defaultVibeOf(value)!!.pattern.map { it.toUInt() }, perAppVibe(value))
                }
                "icon" -> assertEquals(value, perAppIcon(normalizeIcon(value), "Some App").name)
            }
        }
    }
}
