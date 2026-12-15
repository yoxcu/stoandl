package de.yoxcu.stoandl.icons

import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * PebbleOS 4.46.0 (`71c1aa06a`) draws the default icon for a third-party menu icon over 8 KiB
 * (`icon_size > APP_MENU_ICON_MAX_SIZE`), so `apps install` says so; older firmware gets no note.
 */
class OversizedIconNoteTest {
    private val note = " (its launcher icon is over 8 KiB: the watch shows the default icon)"

    @Test
    fun overEightKibOnFourFortySixGetsTheNote() {
        assertEquals("", oversizedIconNote(8192, fw("v4.46.0")))
        assertEquals(note, oversizedIconNote(8193, fw("v4.46.0")))
        assertEquals(note, oversizedIconNote(40_000, fw("v4.48.3")))
    }

    @Test
    fun olderFirmwareOrNoIconGetsNone() {
        assertEquals("", oversizedIconNote(8193, fw("v4.45.2")))
        assertEquals("", oversizedIconNote(null, fw("v4.48.3")))
    }

    private fun fw(tag: String) = FirmwareVersion.from(
        tag, isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = true, isSlot0 = true,
    )!!
}
