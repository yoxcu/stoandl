@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.util.LenientJson
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.weather.WeatherDailyForecast
import io.rebble.libpebblecommon.weather.WeatherHourlyForecast
import io.rebble.libpebblecommon.weather.WeatherLocationData
import io.rebble.libpebblecommon.weather.WeatherType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * One Open-Meteo request fills the v3 record every watch reads and the v4 extras of the Time 2 and Round 2
 * ([populatedFrom]). A misaligned hour or day is silent on the watch (the curve and the list just show the wrong
 * thing), and so is a v3 watch losing a field, hence these pins.
 */
class WeatherSyncForecastTest {
    private val key = Uuid.parse("00000000-0000-0000-0004-000000000001")

    private fun populated(json: String, now: Long = OpenMeteoReply.MIDNIGHT + 10 * 3600) =
        populatedFrom(LenientJson.decodeFromString<OpenMeteoForecast>(json), key, "Here", isCurrentLocation = false, nowSec = now)

    @Test
    fun `a full reply fills seven days and today's and tomorrow's hours`() {
        val m = OpenMeteoReply.MIDNIGHT
        val p = assertNotNull(populated(OpenMeteoReply.full()))
        // v3, as before.
        assertEquals(21, p.currentTemp.toInt())
        assertEquals(WeatherType.PartlyCloudy, p.currentWeatherType)
        assertEquals(20 to 10, p.todayHighTemp.toInt() to p.todayLowTemp.toInt())
        assertEquals(WeatherType.LightRain, p.tomorrowWeatherType)
        assertEquals(21 to 11, p.tomorrowHighTemp.toInt() to p.tomorrowLowTemp.toInt())
        assertEquals("Partly cloudy", p.forecastShort)
        // Seven days, each with its own sun.
        assertEquals(7, p.dailyForecast.size)
        assertEquals((0 until 7).map { m + it * 86_400L + 5 * 3600 + 1800 }, p.dailyForecast.map { it.sunriseUtcSecs })
        assertEquals((0 until 7).map { m + it * 86_400L + 21 * 3600 }, p.dailyForecast.map { it.sunsetUtcSecs })
        // Today's wind and feels-like are the current reading, later days the day's own; humidity is each day's mean.
        val (today, tomorrow) = p.dailyForecast
        assertEquals(WeatherDailyForecast(
            highTemp = 20, lowTemp = 10, weatherType = WeatherType.Sun, precipProbability = 0, windSpeedMph = 10,
            uvIndexX10 = 55, feelsLikeTemp = 23, windDirectionDeg = 250, wmoCode = 0, humidityPct = 62, precipSumMm = 0,
            sunriseUtcSecs = m + 5 * 3600 + 1800, sunsetUtcSecs = m + 21 * 3600,
        ), today)
        assertEquals(13, tomorrow.windSpeedMph, "mph as fetched")
        assertEquals(65.toShort(), tomorrow.uvIndexX10, "UV ×10")
        assertEquals(20.toShort(), tomorrow.feelsLikeTemp)
        assertEquals(181, tomorrow.windDirectionDeg)
        assertEquals(65, tomorrow.humidityPct, "the day's mean, rounded")
        // Today's scalars.
        assertEquals(23.toShort(), p.todayFeelsLikeTemp)
        assertEquals(55.toShort(), p.todayUvIndexX10, "the day's peak, not the current UV (the hours carry that)")
        assertEquals(0.toShort(), p.todayPrecipProbability)
        assertEquals(10, p.todayWindSpeed)
        assertEquals(250, p.todayWindDirection)
        assertEquals(60, p.locationUtcOffsetMin)
        assertEquals(52.52 to 13.4, p.latitude to p.longitude)
        // Hours: index 0 is local midnight, tomorrow starts at hour 24.
        assertEquals(24, p.todayHourly.size)
        assertEquals(24, p.tomorrowHourly.size)
        assertEquals((0 until 24).map { it.toByte() }, p.todayHourly.map { it.temp })
        assertEquals(WeatherHourlyForecast(WeatherType.Sun, temp = 3, uvIndexX10 = 15, precipProbability = 3, precipMm = 0.3), p.todayHourly[3])
        assertEquals(0.toByte(), p.tomorrowHourly[0].temp)
        assertEquals(Byte.MIN_VALUE, p.tomorrowHourly[23].temp, "clamped to the record's byte")
        assertEquals(m + 10 * 3600, p.lastUpdateTimeUtcSecs)
    }

    @Test
    fun `a short or gappy hourly series is shorter, never shifted`() {
        val short = assertNotNull(populated(OpenMeteoReply.full(hours = 30)))
        assertEquals(24 to 6, short.todayHourly.size to short.tomorrowHourly.size)
        val gap = assertNotNull(populated(OpenMeteoReply.full(nullHour = 10)))
        assertEquals((0 until 10).map { it.toByte() }, gap.todayHourly.map { it.temp })
        assertEquals(emptyList(), gap.tomorrowHourly)
        val days = assertNotNull(populated(OpenMeteoReply.full(days = 4)))
        assertEquals(4, days.dailyForecast.size)
    }

    @Test
    fun `a reply with only the old fields fills exactly the old fields`() {
        val m = OpenMeteoReply.MIDNIGHT
        val p = assertNotNull(populated(OpenMeteoReply.v3Only()))
        val v3 = WeatherLocationData.WeatherLocationDataPopulated(
            key = key, currentTemp = 21, currentWeatherType = WeatherType.PartlyCloudy, todayHighTemp = 20, todayLowTemp = 10,
            tomorrowWeatherType = WeatherType.LightRain, tomorrowHighTemp = 21, tomorrowLowTemp = 11,
            lastUpdateTimeUtcSecs = m + 10 * 3600, isCurrentLocation = false, locationName = "Here", forecastShort = "Partly cloudy",
        )
        assertEquals(v3, p.copy(dailyForecast = emptyList(), todayHourly = emptyList(), tomorrowHourly = emptyList()),
            "no v4 scalar (feels-like, UV, wind, precipitation, offset, position) without its field")
        // The old daily and hourly data, and nothing else.
        assertEquals(
            listOf(WeatherType.Sun, WeatherType.LightRain, WeatherType.CloudyDay, WeatherType.CloudyDay)
                .mapIndexed { i, type -> WeatherDailyForecast((20 + i).toShort(), (10 + i).toShort(), type) },
            p.dailyForecast.map { it.copy(wmoCode = null, sunriseUtcSecs = null, sunsetUtcSecs = null) },
        )
        assertEquals((0 until 24).map { WeatherHourlyForecast(WeatherType.Sun, it.toByte()) }, p.todayHourly)
    }

    @Test
    fun `without today and tomorrow there is no record`() {
        assertNull(populated(OpenMeteoReply.full(days = 1)))
        assertNull(populated("""{"daily":{"weather_code":[0,1],"temperature_2m_max":[1,2],"temperature_2m_min":[0,1]}}"""))
    }

    // ---- the night-backlight times (weather.backlight_sun_times) ------------------------------------------------

    private fun day(sunrise: String, sunset: String) = DayForecast(
        Instant.parse(sunrise), Instant.parse(sunset),
        DayPart(0, WeatherType.Sun, ""), DayPart(0, WeatherType.Sun, ""),
    )

    private val berlin = ZoneId.of("Europe/Berlin")

    @Test
    fun `sun times are minutes of the day in the zone`() {
        assertEquals(495 to 1000, sunTimesFor(listOf(day("2026-01-15T07:15:00Z", "2026-01-15T15:40:00Z")), berlin),
            "08:15 and 16:40 CET")
        assertEquals(0 to 1, sunTimesFor(listOf(day("2026-01-15T07:15:00Z", "2026-01-15T07:16:00Z")), ZoneOffset.ofHoursMinutes(-7, -15)))
    }

    @Test
    fun `on the day the clocks change the times are the day's own wall clock`() {
        // 2026-03-29: Berlin goes to CEST at 02:00, before sunrise.
        assertEquals(418 to 1180, sunTimesFor(listOf(day("2026-03-29T04:58:00Z", "2026-03-29T17:40:00Z"), day("2026-03-30T04:56:00Z", "2026-03-30T17:42:00Z")), berlin),
            "06:58 and 19:40 CEST, from today's row")
    }

    @Test
    fun `weather owns the night-backlight times only where it sets them`() {
        val scope = CoroutineScope(SupervisorJob())
        val on = WeatherSync(noLibPebble, scope, emptyList(), 30, backlightSunTimes = true)
        val off = WeatherSync(noLibPebble, scope, emptyList(), 30, backlightSunTimes = false)
        try {
            val night = WatchPreference(BoolWatchPref.BacklightColorDayNightEnabled, true)
            val manualZone = WatchPreference(BoolWatchPref.TimezoneSourceIsManual, true)
            assertTrue(on.setsBacklightTimes(listOf(night)))
            assertFalse(off.setsBacklightTimes(listOf(night)), "weather.backlight_sun_times off")
            assertFalse(on.setsBacklightTimes(emptyList()), "the night colour is off by default")
            assertFalse(on.setsBacklightTimes(listOf(night, manualZone)), "a time zone set by hand is left alone")
        } finally {
            on.stop()
            off.stop()
            scope.cancel()
        }
    }

    @Test
    fun `a polar day or night or no day gives nothing`() {
        assertNull(sunTimesFor(listOf(day("2026-06-21T00:00:00Z", "2026-06-21T00:00:00Z")), berlin))
        assertNull(sunTimesFor(emptyList(), berlin))
    }
}

/** A LibPebble nothing may call. */
private val noLibPebble: LibPebble =
    Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
        when (method.name) {
            "toString" -> "no LibPebble"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            else -> throw UnsupportedOperationException("LibPebble.${method.name}")
        }
    } as LibPebble

/** Canned Open-Meteo forecast replies (`timeformat=unixtime`, `timezone=auto`, UTC+1), for the weather tests. */
internal object OpenMeteoReply {
    /** Today's local midnight (2026-06-01 00:00 at UTC+1). */
    val MIDNIGHT: Long = LocalDate.of(2026, 6, 1).atStartOfDay(ZoneOffset.ofHours(1)).toEpochSecond()

    private val dayCodes = listOf(0, 61, 3, 3, 3, 3, 3)

    private fun arr(values: List<Any?>) = values.joinToString(",", "[", "]") { it?.toString() ?: "null" }

    /**
     * Every field WeatherSync asks for, plus the current humidity and UV it leaves to the day's mean and peak:
     * [days] days (high 20.4+i, low 10+i, sunrise 05:30, sunset 21:00) and [hours] hours from local midnight
     * (temperature = the hour of the day, the last of the second day −200; [nullHour] has none).
     */
    fun full(days: Int = 7, hours: Int = 168, nullHour: Int? = null): String {
        val d = 0 until days
        val h = 0 until hours
        return """
            {"latitude":52.52,"longitude":13.4,"utc_offset_seconds":3600,
             "current":{"time":${MIDNIGHT + 10 * 3600},"temperature_2m":21.4,"weather_code":2,"apparent_temperature":22.6,
               "relative_humidity_2m":55,"wind_speed_10m":9.6,"wind_direction_10m":250,"uv_index":4.3},
             "daily":{"time":${arr(d.map { MIDNIGHT + it * 86_400L })},
               "weather_code":${arr(d.map { dayCodes[it] })},
               "temperature_2m_max":${arr(d.map { 20.4 + it })},
               "temperature_2m_min":${arr(d.map { 10.0 + it })},
               "sunrise":${arr(d.map { MIDNIGHT + it * 86_400L + 5 * 3600 + 1800 })},
               "sunset":${arr(d.map { MIDNIGHT + it * 86_400L + 21 * 3600 })},
               "apparent_temperature_max":${arr(d.map { 19.0 + it })},
               "precipitation_probability_max":${arr(d.map { 10 * it })},
               "precipitation_sum":${arr(d.map { 0.4 * it })},
               "uv_index_max":${arr(d.map { 5.5 + it })},
               "wind_speed_10m_max":${arr(d.map { 12.0 + it })},
               "wind_direction_10m_dominant":${arr(d.map { 180 + it })},
               "relative_humidity_2m_mean":${arr(d.map { 61.6 + 3 * it })}},
             "hourly":{"time":${arr(h.map { MIDNIGHT + it * 3600L })},
               "temperature_2m":${arr(h.map { if (it == nullHour) null else if (it == 47) -200.0 else (it % 24).toDouble() })},
               "weather_code":${arr(h.map { 0 })},
               "precipitation_probability":${arr(h.map { it % 100 })},
               "precipitation":${arr(h.map { it / 10.0 })},
               "uv_index":${arr(h.map { (it % 24) / 2.0 })}}}
        """.trimIndent()
    }

    /** What the request before the v4 extras returned: four days, the hours' temperature and code, no offset. */
    fun v3Only(): String {
        val d = 0 until 4
        val h = 0 until 96
        return """
            {"current":{"temperature_2m":21.4,"weather_code":2},
             "daily":{"weather_code":${arr(d.map { dayCodes[it] })},
               "temperature_2m_max":${arr(d.map { 20.4 + it })},
               "temperature_2m_min":${arr(d.map { 10.0 + it })},
               "sunrise":${arr(d.map { MIDNIGHT + it * 86_400L + 5 * 3600 + 1800 })},
               "sunset":${arr(d.map { MIDNIGHT + it * 86_400L + 21 * 3600 })}},
             "hourly":{"time":${arr(h.map { MIDNIGHT + it * 3600L })},
               "temperature_2m":${arr(h.map { (it % 24).toDouble() })},
               "weather_code":${arr(h.map { 0 })}}}
        """.trimIndent()
    }
}
