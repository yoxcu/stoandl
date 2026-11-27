@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.plugin.WeatherPlugin
import io.rebble.libpebblecommon.plugin.LongTextShape
import io.rebble.libpebblecommon.plugin.NumericSeries
import io.rebble.libpebblecommon.plugin.NumericValueShape
import io.rebble.libpebblecommon.plugin.SeriesShape
import io.rebble.libpebblecommon.plugin.ShortTextShape
import io.rebble.libpebblecommon.plugin.SourceInstance
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import io.rebble.libpebblecommon.plugin.TextSeries
import io.rebble.libpebblecommon.plugin.TimestampSeries
import io.rebble.libpebblecommon.weather.WeatherLocationData
import io.rebble.libpebblecommon.weather.WeatherType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlin.uuid.Uuid

// Ported from upstream's PluginWeatherTest (coredevices/libpebble3 pebble/…/weather, at de47e36f), against what
// weather sync sends rather than upstream's backend response.

// 2026-10-27 in UTC+1: local midnight is 23:00Z on the 26th.
private val NOW = Instant.parse("2026-10-27T10:30:00Z")
private val MIDNIGHT = Instant.parse("2026-10-26T23:00:00Z").epochSeconds
private const val OFFSET_MIN = 60

internal val PLACE = WeatherPlace(Uuid.parse("00000000-0000-0000-0003-000000000001"), "Home", 52.5, 13.4, current = false)

private inline fun <reified T> shape(name: String, value: T): Map<String, JsonElement> = mapOf(name to Json.encodeToJsonElement(value))

private fun numeric(value: Double, unit: String? = null) = shape(SourceShapeNames.NUMERIC_VALUE, NumericValueShape(value, unit))

private fun series(start: Long, step: Long, series: SeriesShape) = shape(SourceShapeNames.SERIES, series.copy(start = start, stepSec = step))

/** A plugin's instance for [PLACE]; [unit] labels every temperature, given in °C and converted to it. */
internal fun pluginInstance(
    daily: Int = 3,
    withSun: Boolean = true,
    hourlyFrom: Long = MIDNIGHT + 10 * 3600,
    dailyFrom: Long = MIDNIGHT,
    unit: String = "°C",
    withCode: Boolean = true,
): SourceInstance {
    fun t(c: Double) = if (unit == "°F") c * 9 / 5 + 32 else c
    return SourceInstance(
        PLACE.key.toString(),
        buildMap {
            put(WeatherPlugin.PROPERTY_TEMPERATURE, numeric(t(12.4), unit))
            put(WeatherPlugin.PROPERTY_FEELS_LIKE, numeric(t(10.0), unit))
            if (withCode) put(WeatherPlugin.PROPERTY_CONDITION_CODE, shape(SourceShapeNames.LONG_TEXT, LongTextShape("light_rain")))
            put(
                WeatherPlugin.PROPERTY_CONDITION,
                shape(SourceShapeNames.SHORT_TEXT, ShortTextShape("Light rain")) +
                    shape(SourceShapeNames.LONG_TEXT, LongTextShape("Light rain showers and thunder")),
            )
            put(WeatherPlugin.PROPERTY_WIND_SPEED, numeric(5.0, "m/s"))
            put(WeatherPlugin.PROPERTY_WIND_DIRECTION, numeric(270.0))
            put(WeatherPlugin.PROPERTY_HUMIDITY, numeric(81.0, "%"))
            put(WeatherPlugin.PROPERTY_UV_INDEX, numeric(3.4))
            put(WeatherPlugin.PROPERTY_UTC_OFFSET, numeric(OFFSET_MIN.toDouble()))
            val days = (0 until daily)
            put(WeatherPlugin.PROPERTY_DAILY_HIGH, series(dailyFrom, 86400, SeriesShape(numericValue = NumericSeries(days.map { t(14.0 + it) }, unit))))
            put(WeatherPlugin.PROPERTY_DAILY_LOW, series(dailyFrom, 86400, SeriesShape(numericValue = NumericSeries(days.map { t(6.0 + it) }, unit))))
            put(WeatherPlugin.PROPERTY_DAILY_CONDITION_CODE, series(dailyFrom, 86400, SeriesShape(longText = TextSeries(days.map { if (it == 1) "cloudy" else "sun" }))))
            put(WeatherPlugin.PROPERTY_DAILY_PRECIPITATION, series(dailyFrom, 86400, SeriesShape(numericValue = NumericSeries(days.map { 40.0 }, "%"))))
            if (withSun) {
                put(WeatherPlugin.PROPERTY_DAILY_SUNRISE, series(dailyFrom, 86400, SeriesShape(timestamp = TimestampSeries(days.map { dailyFrom + it * 86400 + 7 * 3600 }))))
                put(WeatherPlugin.PROPERTY_DAILY_SUNSET, series(dailyFrom, 86400, SeriesShape(timestamp = TimestampSeries(days.map { dailyFrom + it * 86400 + 17 * 3600 }))))
            }
            // From 10:00 local: the hours before it aren't known.
            put(
                WeatherPlugin.PROPERTY_HOURLY_TEMPERATURE,
                series(hourlyFrom, 3600, SeriesShape(numericValue = NumericSeries((0 until 30).map { t(10.0 + it % 5) }, unit))),
            )
            put(
                WeatherPlugin.PROPERTY_HOURLY_CONDITION_CODE,
                series(hourlyFrom, 3600, SeriesShape(longText = TextSeries((0 until 30).map { "sun" }))),
            )
            put(
                WeatherPlugin.PROPERTY_HOURLY_PRECIPITATION,
                series(hourlyFrom, 3600, SeriesShape(numericValue = NumericSeries(listOf(61.5, null), "%"))),
            )
            put(
                WeatherPlugin.PROPERTY_HOURLY_PRECIPITATION_AMOUNT,
                series(hourlyFrom, 3600, SeriesShape(numericValue = NumericSeries(listOf(0.4, 0.0), "mm"))),
            )
        },
    )
}

/** A plugin's weather for one place becomes what Open-Meteo's would: an unread or misread field is silent on the watch. */
class PluginWeatherTest {
    private fun forecast(fahrenheit: Boolean = false, instance: SourceInstance = pluginInstance()) =
        pluginForecast(instance, PLACE, fahrenheit, NOW, phoneUtcOffsetMin = 0)

    private fun record(fahrenheit: Boolean = false, instance: SourceInstance = pluginInstance()) =
        assertNotNull(forecast(fahrenheit, instance)).appData as WeatherLocationData.WeatherLocationDataPopulated

    @Test
    fun `the v3 record, in the unit weather sync sends`() {
        val c = record()
        assertEquals(PLACE.key, c.key)
        assertEquals("Home", c.locationName, "the place's own name")
        assertEquals(12, c.currentTemp.toInt())
        assertEquals(WeatherType.LightRain, c.currentWeatherType)
        assertEquals(14 to 6, c.todayHighTemp.toInt() to c.todayLowTemp.toInt())
        assertEquals(WeatherType.CloudyDay, c.tomorrowWeatherType)
        assertEquals(15 to 7, c.tomorrowHighTemp.toInt() to c.tomorrowLowTemp.toInt())
        assertEquals("Light rain showers and thunder", c.forecastShort)
        assertEquals(NOW.epochSeconds, c.lastUpdateTimeUtcSecs)

        val f = record(fahrenheit = true)
        assertEquals(54, f.currentTemp.toInt())
        assertEquals(57 to 43, f.todayHighTemp.toInt() to f.todayLowTemp.toInt())
    }

    @Test
    fun `a plugin speaking Fahrenheit is converted`() {
        val c = record(instance = pluginInstance(unit = "°F"))
        assertEquals(12, c.currentTemp.toInt())
        assertEquals(14 to 6, c.todayHighTemp.toInt() to c.todayLowTemp.toInt())
        assertEquals(10, c.todayHourly.first().temp.toInt())
        assertEquals(54, record(fahrenheit = true, instance = pluginInstance(unit = "°F")).currentTemp.toInt())
    }

    @Test
    fun `the v4 extras the plugin gives, wind in mph, UV x10, the place's offset and coordinates`() {
        val c = record()
        assertEquals(11, c.todayWindSpeed, "5 m/s")
        assertEquals(270, c.todayWindDirection)
        assertEquals(34.toShort(), c.todayUvIndexX10)
        assertEquals(10.toShort(), c.todayFeelsLikeTemp)
        assertEquals(40.toShort(), c.todayPrecipProbability)
        assertEquals(OFFSET_MIN, c.locationUtcOffsetMin)
        assertEquals(52.5 to 13.4, c.latitude to c.longitude)
        val (today, tomorrow) = c.dailyForecast
        assertEquals(3, c.dailyForecast.size)
        assertEquals(81, today.humidityPct)
        assertEquals(11, today.windSpeedMph)
        assertNull(tomorrow.humidityPct, "today's readings are today's")
        assertEquals(MIDNIGHT + 7 * 3600, today.sunriseUtcSecs)
        assertEquals(MIDNIGHT + 86400 + 17 * 3600, tomorrow.sunsetUtcSecs)
        assertEquals(WeatherType.Sun, today.weatherType)
    }

    @Test
    fun `hours run from local midnight, taking the nearest known hour`() {
        val c = record()
        val hours = c.todayHourly + c.tomorrowHourly
        assertEquals(24, c.todayHourly.size)
        assertEquals(48, hours.size)
        assertEquals(10, hours[0].temp.toInt())
        assertEquals(10, hours[10].temp.toInt())
        assertEquals(11, hours[11].temp.toInt())
        assertEquals(WeatherType.Sun, hours[0].weatherType)
    }

    @Test
    fun `hourly precipitation is only for the hours it covers`() {
        val hours = record().todayHourly
        assertNull(hours[9].precipProbability)
        assertNull(hours[9].precipMm)
        assertEquals(62, hours[10].precipProbability)
        assertEquals(0.4, hours[10].precipMm)
        assertNull(hours[11].precipProbability)
        assertEquals(0.0, hours[11].precipMm)
        assertNull(hours[12].precipMm)
    }

    @Test
    fun `the pins get the days with their sun times`() {
        val f = assertNotNull(forecast())
        assertEquals(3, f.days.size)
        assertEquals(Instant.parse("2026-10-27T06:00:00Z"), f.days[0].sunrise)
        assertEquals(Instant.parse("2026-10-28T16:00:00Z"), f.days[1].sunset)
        assertEquals(DayPart(15, WeatherType.CloudyDay, "Cloudy"), f.days[1].day)
        assertEquals(7, f.days[1].night.temp)
        assertEquals("Home", f.name)
        assertNull(f.source, "placeForecast marks the provider")
    }

    @Test
    fun `daily series are read from today wherever they start`() {
        val fromYesterday = record(instance = pluginInstance(daily = 4, dailyFrom = MIDNIGHT - 86400))
        assertEquals(3, fromYesterday.dailyForecast.size)
        assertEquals(15, fromYesterday.todayHighTemp.toInt())
        assertEquals(MIDNIGHT + 7 * 3600, fromYesterday.dailyForecast[0].sunriseUtcSecs)

        assertNull(forecast(instance = pluginInstance(dailyFrom = MIDNIGHT + 86400)))
    }

    @Test
    fun `without two full days, sun times or the condition there is nothing to feed the watch`() {
        assertNull(forecast(instance = pluginInstance(daily = 1)))
        assertNull(forecast(instance = pluginInstance(withSun = false)))
        assertNull(forecast(instance = pluginInstance(withCode = false)))
        assertNull(forecast(instance = SourceInstance(PLACE.key.toString(), emptyMap())))
    }

    @Test
    fun `at most the seven days the watch holds`() {
        assertEquals(7, record(instance = pluginInstance(daily = 10)).dailyForecast.size)
    }
}
