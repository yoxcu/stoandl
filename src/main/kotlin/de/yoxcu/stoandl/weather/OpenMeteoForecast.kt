package de.yoxcu.stoandl.weather

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * An Open-Meteo `/v1/forecast` reply (`timeformat=unixtime`, so every time is epoch seconds), as both callers
 * read it: [WeatherSync] (the watch's Weather app and pins) and [OpenMeteoNow] (the PKJS weather interceptors).
 * Each asks for its own fields; a field it didn't ask for stays at its default. A model can leave a far day's or
 * hour's value null, hence the nullable list elements.
 */
@Serializable
internal data class OpenMeteoForecast(
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** The point's own UTC offset (DST included); set when the request asked for `timezone=auto`. */
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int? = null,
    val current: Current? = null,
    val daily: Daily? = null,
    val hourly: Hourly? = null,
) {
    @Serializable
    data class Current(
        val time: Long? = null,
        @SerialName("is_day") val isDay: Int = 1,
        @SerialName("temperature_2m") val temperature: Double? = null,
        @SerialName("apparent_temperature") val apparentTemperature: Double? = null,
        @SerialName("weather_code") val weatherCode: Int? = null,
        @SerialName("relative_humidity_2m") val humidity: Int? = null,
        @SerialName("pressure_msl") val pressureMsl: Double? = null,
        @SerialName("surface_pressure") val surfacePressure: Double? = null,
        @SerialName("wind_speed_10m") val windSpeed: Double? = null,
        @SerialName("wind_direction_10m") val windDirection: Int? = null,
        @SerialName("wind_gusts_10m") val windGusts: Double? = null,
        @SerialName("cloud_cover") val cloudCover: Int? = null,
        val visibility: Double? = null,
        @SerialName("uv_index") val uvIndex: Double? = null,
    )

    /** One row per local day (`timezone=auto`), today first. */
    @Serializable
    data class Daily(
        /** Each day's local midnight. */
        val time: List<Long> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("temperature_2m_max") val tempMax: List<Double?> = emptyList(),
        @SerialName("temperature_2m_min") val tempMin: List<Double?> = emptyList(),
        val sunrise: List<Long?> = emptyList(),
        val sunset: List<Long?> = emptyList(),
        @SerialName("apparent_temperature_max") val apparentMax: List<Double?> = emptyList(),
        @SerialName("precipitation_probability_max") val precipProbabilityMax: List<Int?> = emptyList(),
        @SerialName("precipitation_sum") val precipSum: List<Double?> = emptyList(),
        @SerialName("uv_index_max") val uvIndexMax: List<Double?> = emptyList(),
        @SerialName("wind_speed_10m_max") val windSpeedMax: List<Double?> = emptyList(),
        @SerialName("wind_direction_10m_dominant") val windDirectionDominant: List<Int?> = emptyList(),
        @SerialName("relative_humidity_2m_mean") val humidityMean: List<Double?> = emptyList(),
    )

    /** One row per hour from today's local midnight (`timezone=auto`). */
    @Serializable
    data class Hourly(
        val time: List<Long> = emptyList(),
        @SerialName("temperature_2m") val temperature: List<Double?> = emptyList(),
        @SerialName("weather_code") val weatherCode: List<Int?> = emptyList(),
        @SerialName("precipitation_probability") val precipProbability: List<Int?> = emptyList(),
        val precipitation: List<Double?> = emptyList(),
        @SerialName("uv_index") val uvIndex: List<Double?> = emptyList(),
    )
}
