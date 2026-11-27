// Ported from the official Pebble app (coredevices/libpebble3 pebble/…/weather/PluginWeather.kt and the provider
// half of WeatherFetcher.kt, GPLv3, at de47e36f): upstream turns an instance into its backend's WeatherResponse;
// stoandl builds what WeatherSync sends from it directly (the Weather record's v3 fields and v4 extras, and the
// pins' days), in the unit weatherFahrenheit picked, with wind in mph.
@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.plugin.PreferredSources
import de.yoxcu.stoandl.plugin.WeatherPlugin
import de.yoxcu.stoandl.plugin.conditionNameOf
import de.yoxcu.stoandl.plugin.weatherTypeOf
import de.yoxcu.stoandl.util.LenientJson
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.plugin.LongTextShape
import io.rebble.libpebblecommon.plugin.NumericValueShape
import io.rebble.libpebblecommon.plugin.PluginCaller
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.plugin.SeriesShape
import io.rebble.libpebblecommon.plugin.ShortTextShape
import io.rebble.libpebblecommon.plugin.SourceInstance
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import io.rebble.libpebblecommon.plugin.SourceUpdate
import io.rebble.libpebblecommon.weather.WeatherDailyForecast
import io.rebble.libpebblecommon.weather.WeatherHourlyForecast
import io.rebble.libpebblecommon.weather.WeatherLocationData
import io.rebble.libpebblecommon.weather.WeatherType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/** Upstream's: a plugin fetching every place from the web may take a while. */
private val PROVIDER_READ_TIMEOUT = 45.seconds

private const val SECONDS_PER_HOUR = 3600L
private const val SECONDS_PER_DAY = 86_400L

/**
 * The weather plugin the user chose for `weather/location` (`plugins.preferred`), or null: none chosen, the
 * built-in Weather plugin (it serves what weather sync wrote, so it can't be where that comes from), or one that
 * isn't registered or doesn't serve it ([plugins] is empty while plugins are off). Upstream's `weatherProvider()`.
 */
internal fun weatherProvider(preferred: Map<String, Uuid>, plugins: List<PluginMetadata>): PluginMetadata? {
    val chosen = preferred[PreferredSources.WEATHER] ?: return null
    if (chosen == WeatherPlugin.BUILT_IN_WEATHER_UUID) return null
    return plugins.firstOrNull { it.pluginUuid == chosen && it.serves(WeatherPlugin.CATEGORY, WeatherPlugin.ITEM_LOCATION) }
}

/** One read of the chosen provider ([name]): its instances by place key, the keys of `preferences/weather_location`. */
class ProviderWeather internal constructor(val name: String, private val instances: Map<Uuid, SourceInstance>) {
    fun instance(key: Uuid): SourceInstance? = instances[key]
}

/** [plugin]'s `weather/location`, read once as the host; null (logged) when it fails or gives nothing in 45 s. */
internal suspend fun LibPebble.readProviderWeather(plugin: PluginMetadata): ProviderWeather? =
    when (val update = read(PluginCaller.Host(), plugin, WeatherPlugin.CATEGORY, WeatherPlugin.ITEM_LOCATION, timeout = PROVIDER_READ_TIMEOUT)) {
        is SourceUpdate.Data -> ProviderWeather(
            plugin.name,
            update.envelope.instances.mapNotNull { i -> Uuid.parseOrNull(i.instanceId)?.let { it to i } }.toMap(),
        )
        is SourceUpdate.Error -> {
            log.warn { "Weather from ${plugin.name} failed (${update.code} ${update.message}); using Open-Meteo" }
            null
        }
    }

/**
 * [place]'s forecast: [provider]'s instance for its key when it has one the watch can use, marked with the
 * provider's name, else [fallback] (Open-Meteo, or the failed marker of a current location without a fix).
 */
internal suspend fun placeForecast(
    provider: ProviderWeather?,
    place: WeatherPlace,
    fahrenheit: Boolean,
    now: Instant,
    phoneUtcOffsetMin: Int,
    fallback: suspend () -> LocationForecast,
): LocationForecast {
    val instance = provider?.instance(place.key) ?: return fallback()
    val forecast = try {
        pluginForecast(instance, place, fahrenheit, now, phoneUtcOffsetMin)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn { "${provider.name}'s weather for ${place.name} can't be read: ${e.message}" }
        null
    }
    if (forecast == null) {
        log.info { "${provider.name} lacks what the watch needs for ${place.name}; using Open-Meteo" }
        return fallback()
    }
    return forecast.copy(source = provider.name)
}

/**
 * A weather plugin's `weather/location` [instance] as what weather sync sends for [place]: the Weather record
 * (v3, and the v4 days, hours, UV, wind in mph, feels-like, humidity and UTC offset where the plugin gives them)
 * and the pins' days, in °F when [fahrenheit]. A temperature the plugin labels `°F` is converted, any other is
 * °C. Null if it lacks what the watch needs: the current temperature and condition, and at least today's and
 * tomorrow's high, low, condition, sunrise and sunset. Its daily series are read from the place's today, its
 * hours from its local midnight (the plugin's `utc_offset`, else [phoneUtcOffsetMin]), a missing hour taking the
 * nearest one there is.
 */
internal fun pluginForecast(
    instance: SourceInstance,
    place: WeatherPlace,
    fahrenheit: Boolean,
    now: Instant,
    phoneUtcOffsetMin: Int,
): LocationForecast? {
    val p = Properties(instance)
    val temperature = p.celsius(WeatherPlugin.PROPERTY_TEMPERATURE) ?: return null
    val code = p.text(WeatherPlugin.PROPERTY_CONDITION_CODE) ?: return null
    val offset = p.number(WeatherPlugin.PROPERTY_UTC_OFFSET)?.roundToInt() ?: phoneUtcOffsetMin
    val midnight = localMidnight(now, offset)

    val highs = p.daily(WeatherPlugin.PROPERTY_DAILY_HIGH, midnight) { it.numericValue?.let { n -> celsius(n.values, n.unit) } }
    val lows = p.daily(WeatherPlugin.PROPERTY_DAILY_LOW, midnight) { it.numericValue?.let { n -> celsius(n.values, n.unit) } }
    val codes = p.daily(WeatherPlugin.PROPERTY_DAILY_CONDITION_CODE, midnight) { it.longText?.values }
    val phrases = p.daily(WeatherPlugin.PROPERTY_DAILY_CONDITION, midnight) { (it.shortText ?: it.longText)?.values }
    val chances = p.daily(WeatherPlugin.PROPERTY_DAILY_PRECIPITATION, midnight) { it.numericValue?.values }
    val sunrises = p.daily(WeatherPlugin.PROPERTY_DAILY_SUNRISE, midnight) { it.timestamp?.values }
    val sunsets = p.daily(WeatherPlugin.PROPERTY_DAILY_SUNSET, midnight) { it.timestamp?.values }
    val days = (0 until minOf(FORECAST_DAYS, listOf(highs.size, lows.size, codes.size, sunrises.size, sunsets.size).min()))
        .takeWhile { highs[it] != null && lows[it] != null && codes[it] != null && sunrises[it] != null && sunsets[it] != null }
    if (days.size < 2) return null

    val windMph = p.windMph()
    val windDirection = p.number(WeatherPlugin.PROPERTY_WIND_DIRECTION)?.roundToInt()
    val humidity = p.number(WeatherPlugin.PROPERTY_HUMIDITY)?.roundToInt()
    val uvX10 = p.number(WeatherPlugin.PROPERTY_UV_INDEX)?.let { (it * 10).roundToInt().toShort() }
    val feelsLike = p.celsius(WeatherPlugin.PROPERTY_FEELS_LIKE)?.inUnits(fahrenheit)
    val daily = days.map { day ->
        val today = day == 0
        WeatherDailyForecast(
            highTemp = highs[day]!!.inUnits(fahrenheit),
            lowTemp = lows[day]!!.inUnits(fahrenheit),
            weatherType = weatherTypeOf(codes[day]!!),
            precipProbability = (chances.getOrNull(day) ?: if (today) p.number(WeatherPlugin.PROPERTY_PRECIPITATION) else null)
                ?.roundToInt()?.toShort(),
            windSpeedMph = if (today) windMph else null,
            uvIndexX10 = if (today) uvX10 else null,
            feelsLikeTemp = if (today) feelsLike else null,
            windDirectionDeg = if (today) windDirection else null,
            humidityPct = if (today) humidity else null,
            sunriseUtcSecs = sunrises[day],
            sunsetUtcSecs = sunsets[day],
        )
    }
    val type = weatherTypeOf(code)
    val shortText = p.text(WeatherPlugin.PROPERTY_CONDITION, SourceShapeNames.SHORT_TEXT) ?: conditionNameOf(type.code)
    val phrase = p.text(WeatherPlugin.PROPERTY_CONDITION, SourceShapeNames.LONG_TEXT) ?: shortText
    val hours = p.hours(midnight, fahrenheit)
    val appData = WeatherLocationData.WeatherLocationDataPopulated(
        key = place.key,
        currentTemp = temperature.inUnits(fahrenheit),
        currentWeatherType = type,
        todayHighTemp = p.celsius(WeatherPlugin.PROPERTY_HIGH)?.inUnits(fahrenheit) ?: daily[0].highTemp,
        todayLowTemp = p.celsius(WeatherPlugin.PROPERTY_LOW)?.inUnits(fahrenheit) ?: daily[0].lowTemp,
        tomorrowWeatherType = daily[1].weatherType,
        tomorrowHighTemp = daily[1].highTemp,
        tomorrowLowTemp = daily[1].lowTemp,
        lastUpdateTimeUtcSecs = now.epochSeconds,
        isCurrentLocation = place.current,
        locationName = place.name,
        forecastShort = phrase.take(32),
        todayFeelsLikeTemp = feelsLike,
        latitude = place.latitude,
        longitude = place.longitude,
        dailyForecast = daily,
        todayUvIndexX10 = uvX10,
        todayPrecipProbability = daily[0].precipProbability,
        todayWindSpeed = windMph,
        todayWindDirection = windDirection,
        todayHourly = hours.take(HOURS_PER_DAY),
        locationUtcOffsetMin = offset,
        tomorrowHourly = hours.drop(HOURS_PER_DAY),
    )
    val pinDays = days.take(PIN_DAYS).map { day ->
        val dayType = weatherTypeOf(codes[day]!!)
        val dayPhrase = phrases.getOrNull(day) ?: conditionNameOf(dayType.code)
        DayForecast(
            sunrise = Instant.fromEpochSeconds(sunrises[day]!!),
            sunset = Instant.fromEpochSeconds(sunsets[day]!!),
            day = DayPart(daily[day].highTemp.toInt(), dayType, dayPhrase),
            night = DayPart(daily[day].lowTemp.toInt(), dayType, dayPhrase),
        )
    }
    return LocationForecast(appData, place.name, place.current, pinDays)
}

/** The instance's shapes, each read leniently: a property in a shape it can't be read as counts as missing. */
private class Properties(private val instance: SourceInstance) {
    private fun shape(property: String, shape: String): JsonElement? = instance.properties[property]?.get(shape)

    private inline fun <reified T> decode(property: String, shape: String): T? =
        shape(property, shape)?.let { runCatching { LenientJson.decodeFromJsonElement<T>(it) }.getOrNull() }

    fun number(property: String): Double? = decode<NumericValueShape>(property, SourceShapeNames.NUMERIC_VALUE)?.value

    fun celsius(property: String): Double? = decode<NumericValueShape>(property, SourceShapeNames.NUMERIC_VALUE)
        ?.let { celsius(listOf(it.value), it.unit).single() }

    fun text(property: String, shape: String = SourceShapeNames.LONG_TEXT): String? = when (shape) {
        SourceShapeNames.SHORT_TEXT -> decode<ShortTextShape>(property, shape)?.text
        else -> decode<LongTextShape>(property, shape)?.text
    }

    fun series(property: String): SeriesShape? = decode<SeriesShape>(property, SourceShapeNames.SERIES)

    /**
     * A daily series' values from today on, wherever it starts: a series of anything but days
     * gives none, and one starting later than today has no today.
     */
    fun <T> daily(property: String, midnight: Long, values: (SeriesShape) -> List<T?>?): List<T?> {
        val series = series(property)?.takeIf { it.stepSec == SECONDS_PER_DAY } ?: return emptyList()
        val all = values(series) ?: return emptyList()
        val today = series.start?.let { ((midnight - it).toDouble() / SECONDS_PER_DAY).roundToInt() } ?: 0
        return if (today < 0) emptyList() else all.drop(today)
    }

    /** In mph, what the watch takes; a speed without a unit is km/h, as upstream reads it. */
    fun windMph(): Int? {
        val wind = decode<NumericValueShape>(WeatherPlugin.PROPERTY_WIND_SPEED, SourceShapeNames.NUMERIC_VALUE) ?: return null
        val mph = when (wind.unit) {
            "mph" -> wind.value
            "m/s" -> wind.value * 3.6 / KM_PER_MILE
            "knots" -> wind.value * 1.852 / KM_PER_MILE
            else -> wind.value / KM_PER_MILE
        }
        return mph.roundToInt()
    }

    /** Today's and tomorrow's hours from the place's local [midnight]; none without an hourly temperature. */
    fun hours(midnight: Long, fahrenheit: Boolean): List<WeatherHourlyForecast> {
        val temps = series(WeatherPlugin.PROPERTY_HOURLY_TEMPERATURE) ?: return emptyList()
        val codes = series(WeatherPlugin.PROPERTY_HOURLY_CONDITION_CODE)
        val chances = series(WeatherPlugin.PROPERTY_HOURLY_PRECIPITATION)
        val amounts = series(WeatherPlugin.PROPERTY_HOURLY_PRECIPITATION_AMOUNT)
        val start = temps.start ?: return emptyList()
        val step = temps.stepSec?.takeIf { it > 0 } ?: return emptyList()
        val values = temps.numericValue?.let { celsius(it.values, it.unit) } ?: return emptyList()
        if (values.none { it != null }) return emptyList()
        return (0 until 2 * HOURS_PER_DAY).map { hour ->
            val at = midnight + hour * SECONDS_PER_HOUR
            val index = ((at - start) / step).toInt()
            val code = codes?.longText?.values?.let { nearestValue(it, index) }
            WeatherHourlyForecast(
                weatherType = code?.let(::weatherTypeOf) ?: WeatherType.Generic,
                temp = nearestValue(values, index)!!.inUnits(fahrenheit).toInt()
                    .coerceIn(Byte.MIN_VALUE.toInt(), Byte.MAX_VALUE.toInt()).toByte(),
                precipProbability = chances?.numberAt(at)?.roundToInt(),
                precipMm = amounts?.numberAt(at),
            )
        }
    }
}

private const val KM_PER_MILE = 1.609344

private fun SeriesShape.numberAt(at: Long): Double? {
    val start = start ?: return null
    val step = stepSec?.takeIf { it > 0 } ?: return null
    if (at < start) return null
    return numericValue?.values?.getOrNull(((at - start) / step).toInt())
}

private fun <T> nearestValue(values: List<T?>, index: Int): T? =
    values.indices.filter { values[it] != null }.minByOrNull { abs(it - index) }?.let { values[it] }

private fun celsius(values: List<Double?>, unit: String?): List<Double?> =
    if (unit == "°F") values.map { it?.let { f -> (f - 32) * 5 / 9 } } else values

private fun Double.inUnits(fahrenheit: Boolean): Short = (if (fahrenheit) this * 9 / 5 + 32 else this).roundToInt().toShort()

private fun localMidnight(now: Instant, offsetMin: Int): Long {
    val local = now.epochSeconds + offsetMin * 60
    return local - local.mod(SECONDS_PER_DAY) - offsetMin * 60
}
