package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.pebble.WatchPrefsControl
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.TemperatureUnits
import io.rebble.libpebblecommon.database.entity.WindUnits
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The one temperature-unit rule ([weatherFahrenheit]) weather sync and the Weather plugin share: the watch's
 * Temperature pref from PebbleOS 4.45, its distance units otherwise and for Automatic. A wrong unit is silent:
 * the numbers look plausible and the watch's freezing and heat warnings fire at the wrong temperatures. The wind
 * unit ([windUnits]) has the same kind of gate: the pref from 4.37, m/s and knots from 4.42.
 */
class WeatherUnitsTest {
    private fun temperature(unit: TemperatureUnits) = listOf(WatchPreference(EnumWatchPref.Temperature, unit))
    private fun fw(tag: String) = WatchPrefsControl.firmwareOf(tag)

    @Test
    fun `automatic follows the distance units`() {
        assertEquals(true, weatherFahrenheit(temperature(TemperatureUnits.FromDistance), imperial = true, fw("v4.47.3")))
        assertEquals(false, weatherFahrenheit(temperature(TemperatureUnits.FromDistance), imperial = false, fw("v4.47.3")))
    }

    @Test
    fun `celsius with imperial distance is celsius from 4_45`() {
        assertEquals(false, weatherFahrenheit(temperature(TemperatureUnits.Celsius), imperial = true, fw("v4.45.0")))
    }

    @Test
    fun `before 4_45 the pref is ignored and the distance units decide`() {
        assertEquals(true, weatherFahrenheit(temperature(TemperatureUnits.Celsius), imperial = true, fw("v4.44.0")))
        assertEquals(false, weatherFahrenheit(temperature(TemperatureUnits.Fahrenheit), imperial = false, fw("v4.4.0")))
    }

    @Test
    fun `fahrenheit with metric distance is fahrenheit`() {
        assertEquals(true, weatherFahrenheit(temperature(TemperatureUnits.Fahrenheit), imperial = false, fw("v4.47.0")))
    }

    @Test
    fun `without the pref, or with no watch known, the rule still holds`() {
        assertEquals(true, weatherFahrenheit(emptyList(), imperial = true, fw("v4.47.3")), "no prefs: distance")
        assertEquals(false, weatherFahrenheit(emptyList(), imperial = false, null))
        assertEquals(false, weatherFahrenheit(temperature(TemperatureUnits.Celsius), imperial = true, null),
            "no firmware known: the pref is followed")
    }

    private fun wind(unit: WindUnits) = listOf(WatchPreference(EnumWatchPref.WindSpeed, unit))

    @Test
    fun `the wind pref is followed where the watch took it`() {
        assertEquals(WindUnits.Knots, windUnits(wind(WindUnits.Knots), imperial = false, fw("v4.42.0")))
        assertEquals(WindUnits.KmH, windUnits(wind(WindUnits.FromDistance), imperial = false, fw("v4.47.3")))
        assertEquals(WindUnits.Mph, windUnits(wind(WindUnits.Mph), imperial = false, fw("v4.37.0")))
        assertEquals(WindUnits.Knots, windUnits(wind(WindUnits.Knots), imperial = false, null), "no firmware known")
    }

    @Test
    fun `knots before 4_42, or any wind pref before 4_37, falls back to the distance units`() {
        assertEquals(WindUnits.KmH, windUnits(wind(WindUnits.Knots), imperial = false, fw("v4.41.1")))
        assertEquals(WindUnits.Mph, windUnits(wind(WindUnits.MetersPerSecond), imperial = true, fw("v4.41.1")))
        assertEquals(WindUnits.KmH, windUnits(wind(WindUnits.Mph), imperial = false, fw("v4.36.0")))
        assertEquals(WindUnits.Mph, windUnits(emptyList(), imperial = true, fw("v4.47.3")), "no prefs: distance")
    }
}
