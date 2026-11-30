package de.yoxcu.stoandl

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** `stoandl status`'s "Muted apps" line, read from `NotifList` rows. */
class MutedAppsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 11, 30)

    private fun row(name: String, mute: String) = listOf(name, mute, "", "", "", "0", "", "").joinToString("\t")

    @Test
    fun `muted apps are listed by name with when or how long`() {
        val rows = listOf(
            row("Spacebar", "never"),
            row("NeoChat", "muted-until 2026-11-30T11:01:30.349Z"),
            row("KDE Portal Integration", "always"),
            row("Calindori", "weekdays"),
            row("Claude", "exempt"),
            row("Phone", "muted-until 2026-12-02T08:00:00Z"),
        )
        assertEquals(
            listOf("Calindori on weekdays", "KDE Portal Integration", "NeoChat until 12:01", "Phone until 2 Dec 09:00"),
            mutedApps(rows, zone, today),
        )
    }

    @Test
    fun `nothing muted is an empty list`() {
        assertEquals(emptyList(), mutedApps(listOf(row("Spacebar", "never")), zone, today))
        assertEquals(emptyList(), mutedApps(emptyList(), zone, today))
    }

    @Test
    fun `an end today shows only the time`() {
        assertEquals("23:30", untilText(Instant.parse("2026-11-30T22:30:00Z"), zone, today))
        assertEquals("1 Dec 00:30", untilText(Instant.parse("2026-11-30T23:30:00Z"), zone, today))
    }
}
