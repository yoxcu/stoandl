package de.yoxcu.stoandl.dnd

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plasma's own Do Not Disturb (the applet and the quick settings toggle) lives only in plasmanotifyrc: its
 *  server's Inhibited property stays false while it is on, so a misread here means a buzzing watch in DND. */
class PlasmaDndTest {
    private val now = LocalDateTime.of(2026, 11, 28, 21, 30)

    // As Plasma Mobile 6.7 writes it for "until turned off" (op6, 2026-11-28).
    private val untilOff = """
        [DoNotDisturb]
        NotificationSoundsMuted=true
        Until=2027,11,28,21,28,31.721
    """.trimIndent()

    @Test
    fun onUntilTurnedOff() {
        assertTrue(plasmaDndOn(untilOff, now))
        assertEquals(LocalDateTime.of(2027, 11, 28, 21, 28, 31, 721_000_000), plasmaDndUntil(untilOff))
    }

    @Test
    fun offOncePassed() {
        assertTrue(plasmaDndOn("[DoNotDisturb]\nUntil=2026,11,28,22,30,0", now))
        assertFalse(plasmaDndOn("[DoNotDisturb]\nUntil=2026,11,28,21,29,59", now))
    }

    @Test
    fun offWithoutTheKey() {
        assertFalse(plasmaDndOn(null, now))
        assertFalse(plasmaDndOn("", now))
        assertFalse(plasmaDndOn("[DoNotDisturb]\nNotificationSoundsMuted=true", now))
    }

    @Test
    fun onlyItsOwnGroup() {
        assertFalse(plasmaDndOn("[Other]\nUntil=2027,1,1,0,0,0\n[DoNotDisturb]\nWhenScreensMirrored=false", now))
        assertTrue(plasmaDndOn("[Notifications]\nPopupTimeout=5000\n\n[DoNotDisturb]\nUntil=2027,1,1,0,0,0\n[Jobs]\nUntil=x", now))
    }

    @Test
    fun aDateAloneAndGarbage() {
        assertEquals(LocalDateTime.of(2027, 1, 2, 0, 0), plasmaDndUntil("[DoNotDisturb]\nUntil=2027,1,2"))
        assertNull(plasmaDndUntil("[DoNotDisturb]\nUntil=tomorrow"))
        assertNull(plasmaDndUntil("[DoNotDisturb]\nUntil=2027,13,40,0,0,0"))
        assertFalse(plasmaDndOn("[DoNotDisturb]\nUntil=", now))
    }
}
