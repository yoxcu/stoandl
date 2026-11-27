package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.pebble.WatchPrefsControl
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.TemperatureUnits
import io.rebble.libpebblecommon.database.entity.WindUnits
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether weather goes to the watch in °F: the one temperature-unit rule every weather consumer follows (weather
 * sync, the Weather plugin's labels). The watch's `unitsTemperature` pref (PebbleOS 4.45) when its firmware takes
 * it, else the distance units ([imperial], `unitsDistance`), which is also what its Automatic means. Upstream's
 * `fahrenheitFor` plus the fork's firmware gate: a watch before 4.45 never received the pref and scales its
 * weather warnings ("Below freezing") by the distance units, so a °C pref there would only mislabel the numbers.
 *
 * [firmware] is the connected watch's, else the last connected one's; with none known the pref is followed.
 */
fun weatherFahrenheit(prefs: List<WatchPreference<*>>, imperial: Boolean, firmware: FirmwareVersion?): Boolean {
    val pref = EnumWatchPref.Temperature
    val chosen = if (WatchPrefsControl.tooOldFor(pref, firmware) != null) {
        TemperatureUnits.FromDistance
    } else {
        prefs.firstOrNull { it.pref == pref }?.valueOrDefault() as? TemperatureUnits ?: TemperatureUnits.FromDistance
    }
    return chosen.isFahrenheit(imperial)
}

/** The unit the watch shows wind in: its `unitsWind` pref, whose Automatic follows the distance units ([imperial]).
 *  What the Weather plugin labels wind speeds by and the Preferences plugin reports (weather always goes in mph). */
fun windUnits(prefs: List<WatchPreference<*>>, imperial: Boolean): WindUnits =
    (prefs.firstOrNull { it.pref == EnumWatchPref.WindSpeed }?.valueOrDefault() as? WindUnits ?: WindUnits.FromDistance)
        .resolved(imperial)

/** [weatherFahrenheit] as it changes: on a units change on the host, on the watch, or of the temperature pref. */
fun LibPebble.weatherInFahrenheit(firmware: () -> FirmwareVersion?): Flow<Boolean> =
    combine(healthSettings, watchPrefs) { health, prefs -> weatherFahrenheit(prefs, health.imperialUnits, firmware()) }
        .distinctUntilChanged()
