package de.yoxcu.stoandl.health

import io.rebble.libpebblecommon.database.entity.OverlayDataEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A workout's heart rate, and the one session shape the export and the `activities` series share. */
class ActivityHrTest {
    private val run = OverlayDataEntity(
        startTime = 1_790_000_000, duration = 1920, type = 6, steps = 4800, restingKiloCalories = 20,
        activeKiloCalories = 310, distanceCm = 4100, offsetUTC = 3600,
    )

    @Test
    fun `minutes without a reading don't count`() {
        val hr = foldSessionHr(142.4, listOf(0, 120, 171, 0, 150), mapOf(0 to 1L, 1 to 4L, 2 to 20L, 3 to 6L))
        assertEquals(142, hr.avg)
        assertEquals(171, hr.max)
        // Zone 0 (below Fat Burn) is left out.
        assertEquals(mapOf(1 to 4L, 2 to 20L, 3 to 6L), hr.zoneMin)
    }

    @Test
    fun `no reading means no heart rate`() {
        assertEquals(SessionHr.NONE, foldSessionHr(null, listOf(0, 0, 0), emptyMap()))
        assertEquals(SessionHr.NONE, foldSessionHr(null, emptyList(), emptyMap()))
        // A zone libpebble3 has no minutes for is 0, not missing.
        assertEquals(mapOf(1 to 0L, 2 to 3L, 3 to 0L), foldSessionHr(130.0, listOf(130), mapOf(2 to 3L)).zoneMin)
    }

    @Test
    fun `the overlay's distance is metres`() {
        val s = run.toSession(SessionHr.NONE)
        assertEquals(4100, s.distanceM)
        assertEquals("Run", s.type)
        assertEquals(32, s.durationMin)
        assertEquals(1_790_001_920, s.end)
        assertEquals("99", run.copy(type = 99).toSession(SessionHr.NONE).type)
    }

    @Test
    fun `series row layout`() {
        val hr = SessionHr(142, 171, mapOf(1 to 4L, 2 to 20L, 3 to 6L))
        assertEquals("1790000000\t32\tRun\t4800\t4100\t310\t142\t171\t4\t20\t6", run.toSession(hr).seriesRow())
        assertEquals("1790000000\t32\tRun\t4800\t4100\t310\t\t\t\t\t", run.toSession(SessionHr.NONE).seriesRow())
        assertEquals(11, run.toSession(SessionHr.NONE).seriesRow().split('\t').size)
    }

    @Test
    fun `export row carries the heart rate only when there is one`() {
        val with = activityJson(run.toSession(SessionHr(142, 171, mapOf(1 to 4L, 2 to 20L, 3 to 6L))))
        assertEquals("142", with.str("avg_hr"))
        assertEquals("171", with.str("max_hr"))
        assertEquals("20", (with["hr_zone_min"] as JsonObject).str("2"))
        assertEquals("4100", with.str("distance_m"))
        val without = activityJson(run.toSession(SessionHr.NONE))
        listOf("avg_hr", "max_hr", "hr_zone_min").forEach { assertFalse(it in without, it) }
        assertEquals(
            listOf("start", "end", "type", "duration_min", "steps", "distance_m", "active_kcal"),
            without.keys.toList(),
        )
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
}
