package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.StoandlConfig
import io.rebble.libpebblecommon.NotificationConfig
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** stoandl.conf → libpebble3's config: the fixed transport fields survive any config, the rest follow it. */
class LibPebbleConfigProjectionTest {
    private val base = StoandlConfig.load(java.io.File("/nonexistent/stoandl.conf"), logResult = false)

    @Test
    fun `forward PPoG and the LAN developer connection are fixed`() {
        val lp = libPebbleConfigOf(base.copy(calendarReminders = false, notificationCatchUpMinutes = 5))
        assertFalse(lp.bleConfig.legacyReversedPPoG)
        assertFalse(lp.bleConfig.useReversedPpogV2)
        assertTrue(lp.watchConfig.lanDevConnection)
        assertEquals(5 * 60_000L, lp.notificationConfig.missedNotificationCatchUpMs)
    }

    @Test
    fun `no app-update prefetch, and the other new libpebble3 defaults stay as stoandl had them`() {
        val lp = libPebbleConfigOf(base)
        assertFalse(lp.watchConfig.proactivelyDownloadAppUpdates, "a web call stoandl never made")
        assertFalse(lp.watchConfig.notificationWindowState, "notification.window_state is off by default")
        assertFalse(lp.notificationConfig.respectDoNotDisturb)
        assertFalse(lp.notificationConfig.answerCallsFromWatchOnSpeaker)
    }

    @Test
    fun `respect_dnd is libpebble3's respectDoNotDisturb, answer_on_speaker stays stoandl's`() {
        assertTrue(libPebbleConfigOf(base.copy(notificationRespectDnd = true)).notificationConfig.respectDoNotDisturb)
        assertFalse(libPebbleConfigOf(base.copy(callAnswerOnSpeaker = true)).notificationConfig.answerCallsFromWatchOnSpeaker)
    }

    @Test
    fun `window_state is libpebble3's notificationWindowState`() {
        assertTrue(libPebbleConfigOf(base.copy(notificationWindowState = true)).watchConfig.notificationWindowState)
        assertFalse(libPebbleConfigOf(base.copy(notificationWindowState = false)).watchConfig.notificationWindowState)
    }

    @Test
    fun `the window-state capability is claimed, so the projected key alone decides the handshake`() {
        // libpebble3 only removes SupportsNotificationWindowState while the key is off (fork
        // SystemServiceCapabilitiesTest); a bit stoandl never claims would never be sent at all.
        assertTrue(ProtocolCapsFlag.SupportsNotificationWindowState in WatchClaims.phoneCapabilities)
    }

    @Test
    fun `chat replies are libpebble3's chatCannedResponses, its default when unset`() {
        assertEquals(NotificationConfig().chatCannedResponses, libPebbleConfigOf(base).notificationConfig.chatCannedResponses)
        val replies = listOf("Home soon", "Call me")
        assertEquals(replies, libPebbleConfigOf(base.copy(chatReplies = replies)).notificationConfig.chatCannedResponses)
    }

    @Test
    fun `Send Text is claimed only while chat is enabled`() {
        assertFalse(ProtocolCapsFlag.SupportsSendTextApp in WatchClaims.phoneCapabilities(chatEnabled = false))
        assertTrue(ProtocolCapsFlag.SupportsSendTextApp in WatchClaims.phoneCapabilities(chatEnabled = true))
        assertEquals(WatchClaims.phoneCapabilities, WatchClaims.phoneCapabilities(chatEnabled = false))
    }

    @Test
    fun `the plugin switch follows the config`() {
        assertFalse(libPebbleConfigOf(base.copy(pluginsEnabled = false)).watchConfig.enablePlugins)
        assertTrue(libPebbleConfigOf(base.copy(pluginsEnabled = true)).watchConfig.enablePlugins)
    }

    @Test
    fun `the pbw download gate is closed unless the store is on with a store chosen`() {
        val core = de.yoxcu.stoandl.store.StoreSourceId.CORE
        val rebble = de.yoxcu.stoandl.store.StoreSourceId.REBBLE
        fun hosts(c: StoandlConfig) = libPebbleConfigOf(c).watchConfig.pbwDownloadHosts
        assertEquals(emptyList(), hosts(base), "closed by default, not libpebble3's null (any host)")
        assertEquals(emptyList(), hosts(base.copy(storeEnabled = false, storeSources = listOf(core, rebble))))
        assertEquals(emptyList(), hosts(base.copy(storeEnabled = true, storeSources = emptyList())))
        assertEquals(listOf("storage.googleapis.com"), hosts(base.copy(storeEnabled = true, storeSources = listOf(rebble))))
        assertEquals(
            listOf(
                "appstore-api.repebble.com",
                "pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com",
                "storage.googleapis.com",
            ),
            hosts(base.copy(storeEnabled = true, storeSources = listOf(core, rebble))),
        )
    }

    @Test
    fun `calendar knobs follow the config`() {
        val lp = libPebbleConfigOf(base.copy(calendarReminders = false, calendarShowDeclined = true, calendarReminderVibe = "pulses"))
        assertFalse(lp.watchConfig.calendarReminders)
        assertTrue(lp.watchConfig.calendarShowDeclinedEvents)
        assertEquals("Pulses", lp.watchConfig.overrideCalendarVibePattern)
        assertNull(libPebbleConfigOf(base).watchConfig.overrideCalendarVibePattern)
    }

    @Test
    fun `calendar pin colours are on by default, as upstream has them, and follow the config`() {
        assertTrue(libPebbleConfigOf(base).watchConfig.calendarPinColors)
        assertFalse(libPebbleConfigOf(base.copy(calendarPinColors = false)).watchConfig.calendarPinColors)
    }

    @Test
    fun `face order (off by default) and podcast seek (on by default) follow the config`() {
        assertFalse(libPebbleConfigOf(base).watchConfig.orderWatchfacesByLastUsed)
        assertTrue(libPebbleConfigOf(base).watchConfig.musicSeekWhenAvailable)
        val flipped = libPebbleConfigOf(base.copy(appsOrderFacesByLastUsed = true, musicSeekWhenAvailable = false))
        assertTrue(flipped.watchConfig.orderWatchfacesByLastUsed)
        assertFalse(flipped.watchConfig.musicSeekWhenAvailable)
    }

    @Test
    fun `vibe names take libpebble3's spelling, custom names pass through`() {
        assertEquals("Olé", vibePatternName("olé"))
        assertEquals("Ohhh, Oh", vibePatternName(" ohhh, oh "))
        assertEquals("Ohhh, Oh", vibePatternName("OhhhOh"))
        assertEquals("my buzz", vibePatternName("my buzz"))
    }
}
