package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.database.entity.HRMonitoringInterval
import io.rebble.libpebblecommon.database.entity.HealthGender
import io.rebble.libpebblecommon.database.entity.HeartRatePreferencesValue
import io.rebble.libpebblecommon.health.HealthSettings
import io.rebble.libpebblecommon.metadata.WatchColor
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `GetHealthProfile` records and `SetHealthProfile` key parsing. */
class HealthProfileTest {
    private val year = 2026
    private val base = HealthSettings(
        heightMm = 1780, weightDag = 7450, trackingEnabled = true, activityInsightsEnabled = false,
        sleepInsightsEnabled = false, ageYears = 31, birthYear = 1995, gender = HealthGender.Other, imperialUnits = false,
        hrmEnabled = true, hrmMeasurementInterval = HRMonitoringInterval.TenMin, hrmActivityTrackingEnabled = false,
        restingHr = 58, elevatedHr = 100, maxHr = 189, hrZone1Threshold = 130, hrZone2Threshold = 150,
        hrZone3Threshold = 170,
    )

    private val time2 = mapOf("Time 2" to "v4.41.1")

    private fun rows(s: HealthSettings, connected: Map<String, String> = time2) =
        healthProfileRecords(s, connected, year).map { it.split('\t') }

    private fun records(s: HealthSettings) = rows(s).associate { it[0] to it[1] }

    private fun choices(s: HealthSettings, connected: Map<String, String>) =
        rows(s, connected).single { it[0] == "hrm_interval" }[2].split('|')

    @Test
    fun `records carry every key with its wire spelling`() {
        val r = records(base)
        assertEquals("off", r["hrm_activity"])
        assertEquals("10min", r["hrm_interval"])
        assertEquals("178", r["height_cm"])
        assertEquals("74.5", r["weight_kg"])
        assertEquals("other", r["gender"])
        assertEquals(
            listOf("tracking", "activity_insights", "sleep_insights", "hrm", "hrm_interval", "hrm_activity", "spo2",
                "spo2_interval", "units",
                "height_cm", "weight_kg", "age", "birth_year", "gender", "resting_hr", "max_hr", "hr_zones"),
            rows(base).map { it[0] },
        )
    }

    @Test
    fun `hr during activities is set by hrm_activity`() {
        val on = applyHealthProfileKey(base, "hrm_activity", " On ").getOrThrow()
        assertTrue(on.hrmActivityTrackingEnabled)
        assertEquals(base.copy(hrmActivityTrackingEnabled = true), on)
        assertEquals("on", records(on)["hrm_activity"])
        assertEquals(base, applyHealthProfileKey(on, "HRM_ACTIVITY", "off").getOrThrow())
    }

    @Test
    fun `every record round-trips through its own key`() {
        rows(base).forEach { (k, v) ->
            assertEquals(base, applyHealthProfileKey(base, k, v, year).getOrThrow(), k)
        }
    }

    /** libpebble3 re-derives the age from the birth year on every write, so the two move together. */
    @Test
    fun `age and birth year set each other`() {
        val older = applyHealthProfileKey(base, "age", "40", year).getOrThrow()
        assertEquals(40 to 1986, older.ageYears to older.birthYear)
        val born = applyHealthProfileKey(base, "birth_year", "1990", year).getOrThrow()
        assertEquals(36 to 1990, born.ageYears to born.birthYear)
        assertContains(applyHealthProfileKey(base, "birth_year", "2026", year).exceptionOrNull()!!.message!!, "1906 to 2025")
        assertContains(applyHealthProfileKey(base, "age", "0", year).exceptionOrNull()!!.message!!, "1-120")
        // Before libpebble3 has stored a birth year, the record shows the one the age implies.
        assertEquals("1995", records(base.copy(birthYear = null))["birth_year"])
    }

    /** The watch gets 220 - age whatever max_hr says: setting another value must not report success. */
    @Test
    fun `max_hr is derived and refuses a value of its own`() {
        assertEquals(base, applyHealthProfileKey(base, "max_hr", "189", year).getOrThrow())
        val refused = applyHealthProfileKey(base, "max_hr", "200", year).exceptionOrNull()!!.message!!
        assertContains(refused, "220 - age, at least the elevated heart rate of 100 bpm")
        assertContains(refused, "189 bpm")
        assertContains(refused, "birth_year")
        // resting_hr still reaches the watch (the zones are derived from it and the age).
        assertEquals(64, applyHealthProfileKey(base, "resting_hr", "64", year).getOrThrow().restingHr.toInt())
    }

    /** The firmware needs resting <= elevated, and the record carries a byte: 30 up to the elevated heart rate. */
    @Test
    fun `resting_hr is taken from 30 to the elevated heart rate`() {
        assertEquals(30, applyHealthProfileKey(base, "resting_hr", "30", year).getOrThrow().restingHr.toInt())
        assertEquals(100, applyHealthProfileKey(base, "resting_hr", "100", year).getOrThrow().restingHr.toInt())
        for (bad in listOf("29", "101", "300", "-5", "60.5", "fast")) {
            assertEquals(
                "Expected a whole number of bpm from 30 to 100 (the elevated heart rate)",
                applyHealthProfileKey(base, "resting_hr", bad, year).exceptionOrNull()?.message,
                bad,
            )
        }
        // Whatever is taken, libpebble3's derived values stay in order and in a byte.
        for (age in 1..120) for (resting in RESTING_HR_MIN..base.elevatedHr) {
            val hr = HeartRatePreferencesValue.forAge(age, resting.toShort(), base.elevatedHr)
            assertTrue(hr.restingHr <= hr.zone1Threshold && hr.zone1Threshold <= hr.zone2Threshold &&
                hr.zone2Threshold <= hr.zone3Threshold && hr.zone3Threshold <= hr.maxHr, "$age/$resting: $hr")
            assertTrue(hr.elevatedHr <= hr.maxHr && hr.maxHr <= 255, "$age/$resting: $hr")
        }
    }

    /** The zones are libpebble3's stored thresholds (what the watch gets), zone 1 first; they can't be set. */
    @Test
    fun `hr_zones shows the stored thresholds and refuses a value of its own`() {
        assertEquals("130,150,170", records(base)["hr_zones"])
        assertEquals(base, applyHealthProfileKey(base, "hr_zones", "130, 150, 170", year).getOrThrow())
        val refused = applyHealthProfileKey(base, "hr_zones", "120,140,160", year).exceptionOrNull()!!.message!!
        assertEquals(
            "hr_zones follow from the age and resting_hr (50/70/85 % of the heart rate reserve); " +
                "change age, birth_year or resting_hr instead",
            refused,
        )
    }

    /** A new interval upstream adds must get a spelling here, or GetHealthProfile could not name it. */
    @Test
    fun `every interval libpebble3 names has a spelling`() {
        assertEquals(HRMonitoringInterval.entries.toSet(), HRM_INTERVAL_NAMES.map { it.first }.toSet())
        HRM_INTERVAL_NAMES.forEach { (interval, name) ->
            assertEquals(interval, applyHealthProfileKey(base, "hrm_interval", name, year).getOrThrow().hrmMeasurementInterval)
        }
        // Another key leaves the interval alone, so a code libpebble3 keeps verbatim behind it survives.
        assertEquals(base.hrmMeasurementInterval, applyHealthProfileKey(base, "units", "imperial", year).getOrThrow().hrmMeasurementInterval)
    }

    @Test
    fun `bad values and unknown keys explain themselves`() {
        assertContains(applyHealthProfileKey(base, "hrm_activity", "maybe").exceptionOrNull()!!.message!!, "on/off")
        assertContains(applyHealthProfileKey(base, "hrm_interval", "2min").exceptionOrNull()!!.message!!, "5min/10min")
        assertContains(applyHealthProfileKey(base, "shoe_size", "44").exceptionOrNull()!!.message!!, "Unknown health key")
    }

    @Test
    fun `five minutes reads and writes as 5min`() {
        val five = applyHealthProfileKey(base, "hrm_interval", "5min").getOrThrow()
        assertEquals(HRMonitoringInterval.FiveMin, five.hrmMeasurementInterval)
        assertEquals("5min", records(five)["hrm_interval"])
        assertEquals(five, applyHealthProfileKey(base, "hrm_interval", "5m").getOrThrow())
    }

    @Test
    fun `five minutes needs a connected watch on 4_39_0 or newer`() {
        val five = base.copy(hrmMeasurementInterval = HRMonitoringInterval.FiveMin)
        assertNull(healthProfileRefusal(base, five, mapOf("Time 2" to "v4.39.0")))
        assertNull(healthProfileRefusal(base, five, mapOf("Time 2" to "v4.41.1")))
        assertNull(healthProfileRefusal(base, five, mapOf("Time 2" to "v4.39.0-rc1")))
        val old = healthProfileRefusal(base, five, mapOf("Time Steel" to "v4.38.4"))!!
        assertContains(old, "Time Steel runs firmware v4.38.4")
        assertContains(old, "4.39.0")
        assertContains(healthProfileRefusal(base, five, emptyMap())!!, "Connect the watch first")
        assertContains(healthProfileRefusal(base, five, mapOf("Odd" to "garbage"))!!, "Odd")
    }

    @Test
    fun `other changes are never refused`() {
        val five = base.copy(hrmMeasurementInterval = HRMonitoringInterval.FiveMin)
        // The watch chose 5 min itself; toggling another key keeps it, whatever the firmware says.
        assertNull(healthProfileRefusal(five, five.copy(hrmEnabled = false), emptyMap()))
        assertNull(healthProfileRefusal(base, base.copy(hrmMeasurementInterval = HRMonitoringInterval.OneHour), emptyMap()))
    }

    @Test
    fun `hrm_interval advertises the intervals the daemon accepts`() {
        val all = listOf("5min", "10min", "30min", "1h", "off")
        assertEquals(all, choices(base, time2))
        assertEquals(all - "5min", choices(base, mapOf("Time Steel" to "v4.4.2")))
        assertEquals(all - "5min", choices(base, emptyMap()))
        // Every advertised choice is one SetHealthProfile takes.
        for (connected in listOf(time2, emptyMap())) {
            choices(base, connected).forEach { v ->
                val next = applyHealthProfileKey(base, "hrm_interval", v).getOrThrow()
                assertNull(healthProfileRefusal(base, next, connected), v)
            }
        }
        // The watch's own 5 minutes stays selectable whatever is connected.
        assertEquals(all, choices(base.copy(hrmMeasurementInterval = HRMonitoringInterval.FiveMin), emptyMap()))
        // Only hrm_interval and the SpO2 pair carry a third field.
        assertEquals(listOf("hrm_interval", "spo2", "spo2_interval"), rows(base).filter { it.size > 2 }.map { it[0] })
    }

    @Test
    fun `spo2 records carry the accepted values and the gate`() {
        val gated = healthProfileRecords(base, time2, year, spo2Gate = "needs PebbleOS 4.42").map { it.split('\t') }
        assertEquals(listOf("spo2", "off", "on|off", "needs PebbleOS 4.42"), gated.single { it[0] == "spo2" })
        assertEquals(listOf("spo2_interval", "10min", "10min|30min|1h|off", "needs PebbleOS 4.42"),
            gated.single { it[0] == "spo2_interval" })
        // Usable: the fourth field is there and empty.
        assertEquals(listOf("spo2", "off", "on|off", ""), rows(base).single { it[0] == "spo2" })
        // Only the SpO2 pair has a fourth field.
        assertEquals(listOf("spo2", "spo2_interval"), gated.filter { it.size > 3 }.map { it[0] })
    }

    @Test
    fun `spo2 and spo2_interval set the settings libpebble3 sends`() {
        val on = applyHealthProfileKey(base, "spo2", "on").getOrThrow()
        assertEquals(base.copy(spo2Enabled = true), on)
        assertEquals("on", records(on)["spo2"])
        val hourly = applyHealthProfileKey(on, "SPO2_INTERVAL", " 1h ").getOrThrow()
        assertEquals(HRMonitoringInterval.OneHour, hourly.spo2MeasurementInterval)
        assertEquals("1h", records(hourly)["spo2_interval"])
        assertEquals(HRMonitoringInterval.Disabled,
            applyHealthProfileKey(base, "spo2_interval", "off").getOrThrow().spo2MeasurementInterval)
        // The heart rate interval is untouched.
        assertEquals(base.hrmMeasurementInterval, hourly.hrmMeasurementInterval)
        // SpO2 changes are never refused: the gate is only reported.
        assertNull(healthProfileRefusal(base, hourly, emptyMap()))
        assertNull(healthProfileRefusal(base, on, mapOf("Time Steel" to "v4.4.2")))
    }

    @Test
    fun `spo2_interval has no 5 minutes`() {
        // The firmware measures SpO2 at 10 minutes for code 4; the watch's own menu lacks it.
        val five = applyHealthProfileKey(base, "spo2_interval", "5min")
        assertTrue(five.isFailure)
        assertContains(five.exceptionOrNull()!!.message!!, "10min/30min/1h/off")
        assertTrue(applyHealthProfileKey(base, "spo2", "maybe").isFailure)
        assertEquals(listOf("10min", "30min", "1h", "off"), SPO2_INTERVAL_NAMES.map { it.second })
    }

    @Test
    fun `spo2 gate names the watch or firmware`() {
        assertEquals("", spo2Gate(WatchColor.Time2Gunmetal, "v4.42.0"))
        assertEquals("", spo2Gate(WatchColor.PebbleTime2SilverBlue, "v4.47.3"))
        assertEquals("needs PebbleOS 4.42", spo2Gate(WatchColor.Time2Silver, "v4.41.1"))
        // The Pebble 2 HR has a heart rate sensor but no SpO2.
        assertEquals("needs a Time 2", spo2Gate(WatchColor.Pebble2HRBlack, "v4.47.3"))
        assertEquals("needs a Time 2", spo2Gate(WatchColor.TimeSteelGold, "v4.4.2"))
        // Hardware unknown: only the firmware can rule it out.
        assertEquals("", spo2Gate(null, "v4.42.1"))
        assertEquals("", spo2Gate(WatchColor.Unknown, null))
        assertEquals("needs PebbleOS 4.42", spo2Gate(null, "v4.38.2"))
    }
}
