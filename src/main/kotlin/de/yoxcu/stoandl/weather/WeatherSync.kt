@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.config.StoandlConfig.WeatherLocation
import de.yoxcu.stoandl.location.GeoClueLocationProvider
import de.yoxcu.stoandl.dbus.GeoClueAccuracy
import de.yoxcu.stoandl.power.NoWakeups
import de.yoxcu.stoandl.power.delayWallClock
import de.yoxcu.stoandl.util.LenientJson
import de.yoxcu.stoandl.util.stoandlHttpClient
import de.yoxcu.stoandl.util.watchesNow
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.rebble.libpebblecommon.connection.ConnectedPebbleDevice
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.NumberWatchPref
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.weather.WeatherDailyForecast
import io.rebble.libpebblecommon.weather.WeatherHourlyForecast
import io.rebble.libpebblecommon.weather.WeatherLocationData
import io.rebble.libpebblecommon.weather.WeatherType
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/**
 * A place weather sync forecasts for, keyed as its Weather BlobDB record (and so the Weather plugin's instance):
 * what the Preferences plugin serves as `preferences/weather_location`. The current location ([current]) has no
 * coordinates until GeoClue gave a fix.
 */
data class WeatherPlace(
    val key: Uuid,
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val current: Boolean,
)

/**
 * Fetches weather for the configured fixed locations from Open-Meteo (free, no API key, no account —
 * a good fit for a headless daemon) and pushes it to the watch's system Weather app via libpebble3's
 * [LibPebble.updateWeatherData]. That call writes the Weather BlobDB locally and libpebble3 syncs it
 * to the watch on connect, so we can refresh on an interval regardless of connection state and also
 * fire an immediate sync the moment a watch connects.
 *
 * This deliberately bypasses libpebble3's own `WeatherFetcher`, which depends on Core Devices' account-
 * gated weather proxy, GPS and a geocoder — none of which exist in stoandl's headless, account-free model.
 *
 * The temperature unit is not a weather setting: it is the watch's ([weatherFahrenheit]): its Temperature pref
 * (`unitsTemperature`, PebbleOS 4.45), whose Automatic and older firmware mean its distance units
 * (`unitsDistance`, libpebble3's `healthSettings.imperialUnits`, `stoandl health profile set units`). From fw
 * 4.37 the watch scales its weather-warning thresholds by that unit, assuming the phone sent temperatures in it,
 * so a unit of stoandl's own said "Below freezing" on warm days. Upstream libpebble3's weather does the same.
 * Wind always goes in mph: the watch converts it to its own `unitsWind`.
 *
 * One request per place fills both record versions: the v3 fields every watch reads, and the v4 extras
 * (7-day forecast, today's and tomorrow's hours, UV, wind, feels-like, precipitation, the place's UTC offset)
 * that libpebble3 sends only to a watch advertising them (Time 2, Round 2). With [backlightSunTimes] the main
 * place's sunrise and sunset also become the watch's night-backlight times ([sunTimesFor]).
 */
class WeatherSync internal constructor(
    private val libPebble: LibPebble,
    parentScope: CoroutineScope,
    private val locations: List<WeatherLocation>,
    private val intervalMinutes: Long,
    // When non-null, an additional "current location" entry is resolved from GeoClue each sync and
    // marked isCurrentLocation so the watch shows it prominently. [gpsFallbackName] labels it when
    // reverse geocoding yields nothing. The daemon's shared provider ([GeoClueProviders.current]), which
    // this class only asks: its owner, not [stop], releases it.
    private val gps: (() -> GeoClueLocationProvider)? = null,
    private val gpsFallbackName: String = "Current location",
    // Opt-in: reverse-geocode GPS coordinates to a place name via OSM Nominatim. Off by default
    // because it discloses the device's coordinates to a third-party web service.
    private val reverseGeocodeEnabled: Boolean = false,
    // Optional source of additional fixed locations resolved each sync (e.g. imported from the DE).
    private val extraLocations: (suspend () -> List<WeatherLocation>)? = null,
    // When true (the default), also emit weather timeline pins for the primary location, replicating
    // the original Core companion app. When false, any previously-emitted pins are removed.
    private val weatherPins: Boolean = true,
    // Invoked after a sync that populated at least one location — stamps the GetSyncStatus lastSync time.
    private val onSynced: (() -> Unit)? = null,
    // Resume signal (SleepGuard.resumed): the refresh interval is wall-clock time, checked on every
    // resume, so a phone that is suspended most of the time still refreshes on schedule (riding on a
    // wake it has anyway) instead of after `interval` of *awake* time.
    private val wakeups: Flow<Unit> = NoWakeups,
    // The connected watch's firmware, else the last connected one's (for [weatherFahrenheit]'s firmware gate).
    private val firmware: () -> FirmwareVersion? = { null },
    // weather.backlight_sun_times: write the main place's sunrise and sunset into the watch's night-backlight
    // times after each sync.
    private val backlightSunTimes: Boolean = false,
    // Where [places] is published: the daemon passes one flow that outlives each instance (weather turned off and
    // on again builds a new one), so the Preferences plugin follows them all.
    private val publishedPlaces: MutableStateFlow<List<WeatherPlace>> = MutableStateFlow(emptyList()),
    // The weather plugin the user chose for weather/location (plugins.preferred, which stoandl projects into
    // libpebble3's choice), asked at each sync; null = Open-Meteo for every place.
    private val provider: () -> PluginMetadata? = {
        weatherProvider(libPebble.preferredSourcePlugins.value, libPebble.getAllPlugins())
    },
    private val readProvider: suspend (PluginMetadata) -> ProviderWeather? = { libPebble.readProviderWeather(it) },
    // A place's Open-Meteo forecast (unit: °F when true); null = [fetchAt]. Tests pass their own.
    private val fetchForecast: (suspend (WeatherPlace, Boolean) -> LocationForecast)? = null,
) {
    /** The places the last sync forecast for, in the watch's order (the current location first); empty before the
     *  first sync and after [stop]. */
    val places: StateFlow<List<WeatherPlace>> = publishedPlaces.asStateFlow()

    // Own child scope so the whole sync (on-connect trigger, periodic loop, in-flight fetches) can be
    // cancelled as a unit by [stop] when weather is turned off at runtime — without tearing the daemon
    // scope. A child of the parent job, so daemon shutdown still cancels it.
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val pins = WeatherPins(libPebble)
    // Avoid re-issuing pin deletions every sync once they've been cleared while pins are disabled.
    @Volatile private var pinsCleared = false
    private val client = stoandlHttpClient()
    // Serialise syncs: the periodic loop and the on-connect trigger must never overlap.
    private val syncMutex = Mutex()
    // Whether the last sync populated every location; drives the periodic loop's retry backoff.
    @Volatile private var lastSyncOk = false
    // Wall-clock time (ms) of the last sync that populated every location; 0 = none yet this run.
    @Volatile private var lastCompleteSyncMs = 0L
    // The unit ([weatherFahrenheit]) the last sync that populated anything fetched in; null = none yet this run.
    @Volatile private var lastFahrenheit: Boolean? = null
    // The night-backlight skip for a manual time zone is logged at INFO once, not on every sync.
    @Volatile private var manualZoneLogged = false

    // Stable BlobDB key for the GPS-tracked current location (its coordinates change, but it is one entry).
    private val currentLocationKey = keyFor("stoandl::current-location")
    private val nominatim = NominatimReverseGeocoder(client)
    // Neighborhood level is plenty for a forecast and the lowest one that uses the cell tower (GeoClue's
    // CITY level only asks BeaconDB for an IP guess, ±25 km off Wi-Fi). No GPS (EXACT only) and no Wi-Fi
    // scans (STREET and up). The client stops at the answer; any fix of the shared provider's from the last
    // WEATHER_POSITION_MAX_AGE answers without starting one (a watchapp's GPS fix included, hence the
    // rounding: what weather sends stays as coarse as its own fix).
    private val gpsPosition = gps?.let { provider ->
        StickyPosition({
            provider().fix(GeoClueAccuracy.NEIGHBORHOOD, timeout = WEATHER_POSITION_TIMEOUT, maxAge = WEATHER_POSITION_MAX_AGE)
                ?.let(::coarsened)
        })
    }

    fun start() {
        // Immediate sync whenever a watch transitions into the connected state, so a freshly
        // connected watch gets up-to-date weather within seconds rather than waiting for the interval.
        libPebble.watches
            .map { devices -> devices.any { it is ConnectedPebbleDevice } }
            .distinctUntilChanged()
            .onEach { connected ->
                if (connected) {
                    // A reconnect after a short drop (or a link the phone re-establishes after a wake)
                    // needn't refetch: the watch keeps its Weather BlobDB records, and the periodic loop
                    // below is still on schedule. Only fetch when the data is at least one interval old,
                    // or was fetched in another unit than this watch wants (the Classic and the Core watch
                    // taking turns, one before 4.45 and one with a °C pref).
                    val ageMs = System.currentTimeMillis() - lastCompleteSyncMs
                    val last = lastFahrenheit
                    val unitChanged = last != null && fahrenheitNow() != last
                    if (unitChanged) {
                        log.info { "Watch connected — it wants weather in ${unitName(!last)}, refreshing weather" }
                        runCatching { syncNow() }.onFailure { log.warn { "On-connect weather sync failed: ${it.message}" } }
                    } else if (lastCompleteSyncMs != 0L && ageMs < intervalMinutes.minutes.inWholeMilliseconds) {
                        log.info { "Watch connected — weather is ${ageMs / 60_000} min old, not refetching" }
                    } else {
                        log.info { "Watch connected — refreshing weather" }
                        runCatching { syncNow() }.onFailure { log.warn { "On-connect weather sync failed: ${it.message}" } }
                    }
                }
            }
            .launchIn(scope)

        // A unit change (`stoandl health profile set units …`, the watch's Temperature pref) re-fetches in the
        // new unit right away. With no watch connected the next connect does, as it finds the unit changed.
        libPebble.weatherInFahrenheit(firmware)
            .onEach { fahrenheit ->
                val last = lastFahrenheit ?: return@onEach
                if (fahrenheit == last || libPebble.watchesNow().none { w -> w is ConnectedPebbleDevice }) return@onEach
                log.info { "Watch temperature unit changed to ${unitName(fahrenheit)} — refreshing weather" }
                runCatching { syncNow() }.onFailure { e -> log.warn { "Weather sync after a units change failed: ${e.message}" } }
            }
            .launchIn(scope)

        // Periodic refresh so the Weather BlobDB stays current even across long connections. On a
        // failed/partial fetch, retry sooner with backoff instead of waiting the full interval.
        scope.launch {
            var failStreak = 0
            while (true) {
                // Only fetch while a watch is connected — otherwise there's nowhere to deliver the
                // weather and it just hits the weather API for nothing (e.g. out-of-range overnight).
                // The on-connect refresh above re-fetches the moment a watch returns.
                if (libPebble.watchesNow().none { it is ConnectedPebbleDevice }) {
                    failStreak = 0
                    delayWallClock(intervalMinutes.minutes, wakeups)
                    continue
                }
                runCatching { syncNow() }.onFailure { log.warn { "Periodic weather sync failed: ${it.message}" } }
                val wait = if (lastSyncOk) {
                    failStreak = 0
                    intervalMinutes.minutes
                } else {
                    val backoff = weatherRetryDelay(failStreak, intervalMinutes.minutes)
                    failStreak++
                    log.info { "Weather incomplete — retrying in $backoff" }
                    backoff
                }
                delayWallClock(wait, wakeups)
            }
        }
    }

    /** Stop syncing and release everything this instance owns — cancel the scope (on-connect trigger,
     *  periodic loop, in-flight fetches) and close the HTTP client (its CIO engine has its own threads +
     *  connection pool, independent of [scope]). The GeoClue provider isn't this instance's: watchapps
     *  share it, and its client stops after each answer anyway. The watch keeps its last-pushed weather
     *  data; re-enabling builds a fresh [WeatherSync] (with a fresh client) that refreshes it. */
    fun stop() {
        scope.cancel()
        client.close()
        publishedPlaces.value = emptyList()
    }

    /**
     * Fetch all configured locations and push them to the watch. Returns the number of locations that
     * were successfully populated. A location whose fetch fails is sent as [WeatherLocationData.WeatherLocationDataFailed]
     * so its last-known data on the watch is preserved (rather than wiped) on transient network errors.
     *
     * With a weather plugin chosen ([provider]) it is read once, after the GPS fix and the DE's places are
     * resolved and published ([places]: the plugin learns them from `preferences/weather_location`), and its
     * instance answers each place it has ([placeForecast]); a place it lacks, or every place when the read fails,
     * is fetched from Open-Meteo as without one. Which places it has is known only once it answers, so every
     * place then waits for the read (45 s at most) before its Open-Meteo fetch, and the push for every place.
     */
    suspend fun syncNow(): Int = syncMutex.withLock {
        val prefs = watchPrefsNow()
        val fahrenheit = weatherFahrenheit(prefs, libPebble.healthSettings.first().imperialUnits, firmware())
        val now = Clock.System.now()
        val phoneOffsetMin = TimeZone.currentSystemDefault().offsetAt(now).totalSeconds / 60

        // The chosen plugin reads the places from the Preferences plugin, so its read starts only once this sync's
        // are published (below), whichever place's task asks for it first.
        val placesPublished = CompletableDeferred<Unit>()
        val chosen = provider()
        val fromProvider = chosen?.let { plugin ->
            scope.async {
                placesPublished.await()
                try {
                    readProvider(plugin)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Weather from ${plugin.name} failed (${e.message}); using Open-Meteo" }
                    null
                }
            }
        }
        suspend fun forecast(place: WeatherPlace, fallback: suspend () -> LocationForecast) =
            placeForecast(fromProvider?.await(), place, fahrenheit, now, phoneOffsetMin, fallback)
        suspend fun fromOpenMeteo(place: WeatherPlace, latitude: Double, longitude: Double) =
            runCatching { openMeteo(place, latitude, longitude, fahrenheit) }
                .getOrElse {
                    log.warn { "Weather fetch failed for ${if (place.current) "current location" else place.name}: ${it.message}" }
                    failedForecast(place.key, place.name, place.current)
                }

        val results = try {
            val tasks = mutableListOf<Deferred<LocationForecast>>()
            // GPS current location first, so it sorts to the top of the watch's Weather app (and is the
            // primary location for timeline pins).
            val position = gpsPosition
            // Without a fix the current location keeps the name and coordinates it last had.
            val lastCurrent = places.value.firstOrNull { it.current }
                ?: WeatherPlace(currentLocationKey, gpsFallbackName, null, null, current = true)
            // A retry (the last sync failed somewhere) forecasts at the last position without asking GeoClue.
            val retry = !lastSyncOk
            val located = position?.let { p ->
                scope.async {
                    // Sticky, so the forecast and its name only change when the phone has moved.
                    p.resolve(retry)?.let { (lat, lon) ->
                        val name = (if (reverseGeocodeEnabled) nominatim.nameAt(lat, lon) else null) ?: gpsFallbackName
                        WeatherPlace(currentLocationKey, name, lat, lon, current = true)
                    }
                }
            }
            if (located != null) tasks += scope.async {
                val fix = located.await()
                if (fix?.latitude == null || fix.longitude == null) {
                    // No fix yet: send a "failed" marker so the entry's last-known data is preserved
                    // on the watch rather than wiped (unless the chosen plugin still has the place).
                    log.info { "GPS enabled but no fix yet — keeping last-known current location" }
                    forecast(lastCurrent) { failedForecast(currentLocationKey, gpsFallbackName, isCurrentLocation = true) }
                } else {
                    forecast(fix) { fromOpenMeteo(fix, fix.latitude, fix.longitude) }
                }
            }

            // Manual locations plus any imported from the DE/command source, de-duplicated by name.
            val deLocations = runCatching { extraLocations?.invoke() ?: emptyList() }
                .getOrElse { log.warn { "Importing DE locations failed: ${it.message}" }; emptyList() }
            val fixed = (locations + deLocations).distinctBy { it.name.lowercase() }
            val fixedPlaces = fixed.map { WeatherPlace(keyFor(it.name), it.name, it.latitude, it.longitude, current = false) }
            fixed.zip(fixedPlaces).forEach { (location, place) ->
                tasks += scope.async { forecast(place) { fromOpenMeteo(place, location.latitude, location.longitude) } }
            }

            // Every sync publishes its places, the moved current location and a new DE place included.
            val currentPlace = located?.let { it.await() ?: lastCurrent }
            publishedPlaces.value = listOfNotNull(currentPlace) + fixedPlaces
            // No place: nothing to read for.
            if (tasks.isNotEmpty()) placesPublished.complete(Unit)
            tasks.awaitAll()
        } finally {
            // Every task awaits the read, so it is over by now unless there was no place or a task failed.
            fromProvider?.cancel()
        }
        val populated = results.count { it.appData is WeatherLocationData.WeatherLocationDataPopulated }
        // Nothing fetched (a 503, no network): leave the watch's Weather app on the last forecast rather than
        // replacing it with empty entries; the retry below fills it in.
        if (populated > 0) {
            libPebble.updateWeatherData(results.map { it.appData })
            lastFahrenheit = fahrenheit
        }
        lastSyncOk = populated == results.size
        if (lastSyncOk) lastCompleteSyncMs = System.currentTimeMillis()
        log.info {
            "Weather updated: $populated/${results.size} location(s) populated (${unitName(fahrenheit)})" +
                if (chosen != null) "; " + sourcesText(results) else ""
        }

        if (weatherPins) {
            pinsCleared = false
            pins.sync(results)
        } else if (!pinsCleared) {
            pins.clear()
            pinsCleared = true
        }
        if (backlightSunTimes) syncBacklightSunTimes(results, prefs)
        if (populated > 0) onSynced?.invoke()
        populated
    }

    /** The unit weather goes out in now ([weatherFahrenheit]). */
    private suspend fun fahrenheitNow(): Boolean =
        weatherFahrenheit(watchPrefsNow(), libPebble.healthSettings.first().imperialUnits, firmware())

    /** libpebble3's stored watch prefs; none (every default) if they don't load in time. */
    private suspend fun watchPrefsNow(): List<WatchPreference<*>> =
        withTimeoutOrNull(5.seconds) { libPebble.watchPrefs.first() } ?: emptyList()

    /**
     * Whether this sync sets the night-backlight times of a watch with [prefs]: [backlightSunTimes] on, the night
     * colour on and the time zone not set by hand ([syncBacklightSunTimes]'s rule). The one owner rule: while it
     * holds, the `watch.*` pins of the two times are skipped and the GUI shows them read-only; otherwise they are
     * the user's. A sync that has no forecast yet (the place didn't answer) still owns them.
     */
    fun setsBacklightTimes(prefs: List<WatchPreference<*>>): Boolean =
        backlightSunTimes && prefBool(prefs, BoolWatchPref.BacklightColorDayNightEnabled) &&
            !prefBool(prefs, BoolWatchPref.TimezoneSourceIsManual)

    /**
     * Upstream's `updateBacklightColorSchedule`: today's sunrise and sunset at the main place ([primaryForecast],
     * the pins' rule) become the minutes the watch switches its backlight colour at, in this device's time zone,
     * the one the watch is synced to. Nothing is written while the night colour is off, while the watch keeps a
     * manual time zone (its clock wouldn't match), on a polar day or night, or when the times are already set.
     * libpebble3 holds the keys for firmware before 4.42, which doesn't have them.
     */
    private fun syncBacklightSunTimes(results: List<LocationForecast>, prefs: List<WatchPreference<*>>) {
        fun minute(pref: NumberWatchPref) =
            prefs.firstOrNull { it.pref == pref }?.valueOrDefault() as? Long ?: pref.defaultValue
        if (!prefBool(prefs, BoolWatchPref.BacklightColorDayNightEnabled)) return
        if (prefBool(prefs, BoolWatchPref.TimezoneSourceIsManual)) {
            val message = "Night backlight times not set from the forecast: the watch's time zone is set by hand"
            if (!manualZoneLogged) log.info { message } else log.debug { message }
            manualZoneLogged = true
            return
        }
        manualZoneLogged = false
        val primary = primaryForecast(results) ?: return
        val (sunrise, sunset) = sunTimesFor(primary.days, ZoneId.systemDefault()) ?: return
        val rise = NumberWatchPref.BacklightColorSunriseMinute
        val set = NumberWatchPref.BacklightColorSunsetMinute
        if (minute(rise) == sunrise.toLong() && minute(set) == sunset.toLong()) return
        libPebble.setWatchPref(WatchPreference(rise, sunrise.toLong()))
        libPebble.setWatchPref(WatchPreference(set, sunset.toLong()))
        log.info { "Night backlight: sunrise ${clockText(sunrise)}, sunset ${clockText(sunset)} (${primary.name})" }
    }

    /** [place]'s forecast from Open-Meteo, at [latitude], [longitude] ([fetchForecast] in a test). */
    private suspend fun openMeteo(place: WeatherPlace, latitude: Double, longitude: Double, fahrenheit: Boolean) =
        fetchForecast?.invoke(place, fahrenheit)
            ?: fetchAt(place.key, place.name, latitude, longitude, isCurrentLocation = place.current, fahrenheit = fahrenheit)

    private fun failedForecast(key: Uuid, name: String, isCurrentLocation: Boolean) =
        LocationForecast(WeatherLocationData.WeatherLocationDataFailed(key), name, isCurrentLocation, emptyList())

    private suspend fun fetchAt(
        key: Uuid,
        name: String,
        latitude: Double,
        longitude: Double,
        isCurrentLocation: Boolean,
        fahrenheit: Boolean,
    ): LocationForecast {
        val response = client.get("https://api.open-meteo.com/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            parameter("current", CURRENT_FIELDS)
            parameter("daily", DAILY_FIELDS)
            // Hourly gives the pins a genuine day-vs-night split and the watch its hourly curve.
            parameter("hourly", HOURLY_FIELDS)
            parameter("temperature_unit", if (fahrenheit) "fahrenheit" else "celsius")
            // The watch is always sent mph and converts to its own unit.
            parameter("wind_speed_unit", "mph")
            // The place's own days: the daily rows and the hourly series start at its local midnight, and
            // utc_offset_seconds is set.
            parameter("timezone", "auto")
            // Unix timestamps so sunrise/sunset/hourly times are directly comparable epoch seconds.
            parameter("timeformat", "unixtime")
            // The 7 days the watch's forecast list holds (the pins use the first 3, plus the 4th day's sunrise).
            parameter("forecast_days", FORECAST_DAYS)
        }
        // Non-2xx (e.g. Open-Meteo 502 Bad Gateway) returns an HTML error page — surface the real
        // cause instead of letting JSON parsing choke on "<" and look like a parse bug.
        if (!response.status.isSuccess()) {
            log.warn { "Open-Meteo returned HTTP ${response.status} for $name" }
            return failedForecast(key, name, isCurrentLocation)
        }
        val resp = LenientJson.decodeFromString<OpenMeteoForecast>(response.bodyAsText())
        val appData = populatedFrom(resp, key, name, isCurrentLocation, Clock.System.now().epochSeconds)
        val daily = resp.daily
        if (appData == null || daily == null) {
            log.warn { "Incomplete Open-Meteo response for $name" }
            return failedForecast(key, name, isCurrentLocation)
        }
        return LocationForecast(appData, name, isCurrentLocation, buildDays(daily, resp.hourly))
    }

    /** Split each of the first three forecast days into a daytime ([sunrise, sunset)) and overnight
     *  ([sunset, next sunrise)) part, deriving a representative temperature and condition for each
     *  from the hourly series. Falls back to the daily high/low and code if hourly data is missing. */
    private fun buildDays(daily: OpenMeteoForecast.Daily, hourly: OpenMeteoForecast.Hourly?): List<DayForecast> {
        val days = mutableListOf<DayForecast>()
        // The days up to the first one missing a value, so a pin slot never shows another day's forecast.
        for (i in 0 until PIN_DAYS) {
            val sunrise = daily.sunrise.getOrNull(i) ?: break
            val sunset = daily.sunset.getOrNull(i) ?: break
            val high = daily.tempMax.getOrNull(i) ?: break
            val low = daily.tempMin.getOrNull(i) ?: break
            val code = daily.weatherCode.getOrNull(i) ?: break
            // Next day's sunrise bounds tonight; if absent, assume a 12h night.
            val nextSunrise = daily.sunrise.getOrNull(i + 1) ?: (sunset + 12 * 3600)
            days += DayForecast(
                sunrise = Instant.fromEpochSeconds(sunrise),
                sunset = Instant.fromEpochSeconds(sunset),
                day = aggregate(hourly, sunrise, sunset, high, code, daytime = true),
                night = aggregate(hourly, sunset, nextSunrise, low, code, daytime = false),
            )
        }
        return days
    }

    /** Representative weather for the half-open window [startSec, endSec): the max temperature for a
     *  daytime window / min for an overnight one, and the dominant condition code. */
    private fun aggregate(
        hourly: OpenMeteoForecast.Hourly?,
        startSec: Long,
        endSec: Long,
        fallbackTemp: Double,
        fallbackCode: Int,
        daytime: Boolean,
    ): DayPart {
        val idxs = hourly?.time?.indices?.filter { hourly.time[it] in startSec until endSec } ?: emptyList()
        val temps = idxs.mapNotNull { hourly?.temperature?.getOrNull(it) }
        val codes = idxs.mapNotNull { hourly?.weatherCode?.getOrNull(it) }
        val temp = when {
            temps.isEmpty() -> fallbackTemp
            daytime -> temps.max()
            else -> temps.min()
        }.roundToInt()
        val code = dominantCode(codes) ?: fallbackCode
        return DayPart(temp, wmoToWeatherType(code), wmoToPhrase(code))
    }

    /** Most frequent WMO code in the window, breaking ties toward the higher (more severe) code. */
    private fun dominantCode(codes: List<Int>): Int? =
        codes.groupingBy { it }.eachCount().entries
            .maxWithOrNull(compareBy({ it.value }, { it.key }))?.key
}

/** Coordinates → place name via OSM Nominatim (free, no key), cached by coarse coordinates to respect
 *  Nominatim's usage policy (≤1 req/s). Shared by the GPS weather entry and the PKJS weather interceptors;
 *  callers gate it on `weather.reverse_geocode`. [lookup] is the request (Nominatim's JSON body), a seam
 *  for tests. */
class NominatimReverseGeocoder internal constructor(private val lookup: suspend (Double, Double) -> String) {
    constructor(client: HttpClient) : this({ latitude, longitude ->
        client.get("https://nominatim.openstreetmap.org/reverse") {
            parameter("lat", latitude)
            parameter("lon", longitude)
            parameter("format", "json")
            parameter("zoom", 10) // city-level
            parameter("addressdetails", 1)
            // Nominatim's policy requires an identifying User-Agent.
            header("User-Agent", "stoandl/0.1 (Pebble companion daemon; https://github.com/yoxcu/stoandl)")
        }.bodyAsText()
    })

    // The last answered lookup: its key, its point and the name it gave.
    private class Answer(val key: String, val latitude: Double, val longitude: Double, val name: String?)
    @Volatile private var last: Answer? = null

    /** The place at the coordinates; on a failed lookup the last name found within [KEEP_NAME_RADIUS_KM]
     *  (a transient error doesn't relabel the forecast), else null. */
    suspend fun nameAt(latitude: Double, longitude: Double): String? {
        // ~3 decimal places ≈ 100 m: stable enough to dedupe repeated lookups while standing still.
        val cacheKey = String.format(java.util.Locale.ROOT, "%.3f,%.3f", latitude, longitude)
        val previous = last
        if (cacheKey == previous?.key) return previous.name
        return try {
            val address = LenientJson.parseToJsonElement(lookup(latitude, longitude)).jsonObject["address"]?.jsonObject
            val name = listOf("city", "town", "village", "municipality", "county")
                .firstNotNullOfOrNull { address?.get(it)?.jsonPrimitive?.contentOrNull }
            last = Answer(cacheKey, latitude, longitude, name)
            name
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val kept = previous?.takeIf { distanceKm(latitude, longitude, it.latitude, it.longitude) <= KEEP_NAME_RADIUS_KM }?.name
            log.warn { "Reverse geocode failed for $cacheKey: ${e.message}${if (kept != null) " — keeping \"$kept\"" else ""}" }
            kept
        }
    }

    private companion object {
        /** A failed lookup this close to the last answered one keeps its name (zoom 10 names a town). */
        const val KEEP_NAME_RADIUS_KM = 10.0
    }
}

/** Stable BlobDB key for a location, derived from its name so re-syncs replace rather than accumulate. */
private fun keyFor(name: String): Uuid {
    val digest = MessageDigest.getInstance("SHA-256").digest(name.lowercase().encodeToByteArray())
    return Uuid.fromByteArray(digest.copyOf(16))
}

private const val CURRENT_FIELDS =
    "temperature_2m,weather_code,apparent_temperature,wind_speed_10m,wind_direction_10m"
private const val DAILY_FIELDS = "weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset," +
    "precipitation_probability_max,precipitation_sum,uv_index_max,wind_speed_10m_max,wind_direction_10m_dominant," +
    "apparent_temperature_max,relative_humidity_2m_mean"
private const val HOURLY_FIELDS = "temperature_2m,weather_code,precipitation_probability,precipitation,uv_index"

/** The days the watch's v4 forecast list holds (firmware WEATHER_DB_MAX_FORECAST_DAYS). */
internal const val FORECAST_DAYS = 7
/** The days of timeline pins. */
internal const val PIN_DAYS = 3
internal const val HOURS_PER_DAY = 24

private fun unitName(fahrenheit: Boolean) = if (fahrenheit) "°F" else "°C"

/** Where each place's weather came from: `Met Weather: Home, Work; Open-Meteo: Berlin`. */
internal fun sourcesText(results: List<LocationForecast>): String =
    results.groupBy({ it.source ?: "Open-Meteo" }, { it.name }).entries.joinToString("; ") { (source, names) ->
        "$source: ${names.joinToString(", ")}"
    }

/** [pref]'s value in [prefs], its default when they don't hold it. */
private fun prefBool(prefs: List<WatchPreference<*>>, pref: BoolWatchPref): Boolean =
    prefs.firstOrNull { it.pref == pref }?.valueOrDefault() as? Boolean ?: pref.defaultValue

/** A minute of the day as `HH:MM`. */
private fun clockText(minute: Int) = String.format(java.util.Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

/**
 * What the watch's Weather app gets for one place from an Open-Meteo reply ([resp]), fetched at [nowSec]; null
 * without the current temperature and two complete days (today's and tomorrow's forecast are the v3 record).
 *
 * The v4 extras follow upstream's WeatherFetcher: a daily row per complete day (up to [FORECAST_DAYS]; today's
 * wind and feels-like are the current reading, as the watch expects them to match its today fields; humidity is
 * the day's mean and today's UV the day's peak, which the watch's warnings read as the day's figures),
 * today's and tomorrow's hours (the hourly series starts at the place's local midnight, so hours 24–47 are
 * tomorrow; a series stops at its first missing hour rather than shift the rest), UV ×10, wind in mph and the
 * place's UTC offset. Each extra the reply lacks stays null or empty, which the watch reads as unknown.
 */
internal fun populatedFrom(
    resp: OpenMeteoForecast,
    key: Uuid,
    name: String,
    isCurrentLocation: Boolean,
    nowSec: Long,
): WeatherLocationData.WeatherLocationDataPopulated? {
    val cur = resp.current ?: return null
    val currentTemp = cur.temperature ?: return null
    val d = resp.daily ?: return null
    val daily = buildList {
        for (i in 0 until FORECAST_DAYS) {
            val high = d.tempMax.getOrNull(i) ?: break
            val low = d.tempMin.getOrNull(i) ?: break
            val code = d.weatherCode.getOrNull(i) ?: break
            val today = i == 0
            add(
                WeatherDailyForecast(
                    highTemp = high.toTemp(),
                    lowTemp = low.toTemp(),
                    weatherType = wmoToWeatherType(code),
                    precipProbability = d.precipProbabilityMax.getOrNull(i)?.toShort(),
                    windSpeedMph = (if (today) cur.windSpeed else d.windSpeedMax.getOrNull(i))?.roundToInt(),
                    uvIndexX10 = d.uvIndexMax.getOrNull(i)?.toX10(),
                    feelsLikeTemp = (if (today) cur.apparentTemperature else d.apparentMax.getOrNull(i))?.toTemp(),
                    windDirectionDeg = if (today) cur.windDirection else d.windDirectionDominant.getOrNull(i),
                    wmoCode = code,
                    humidityPct = d.humidityMean.getOrNull(i)?.roundToInt(),
                    precipSumMm = d.precipSum.getOrNull(i)?.roundToInt(),
                    sunriseUtcSecs = d.sunrise.getOrNull(i),
                    sunsetUtcSecs = d.sunset.getOrNull(i),
                ),
            )
        }
    }
    if (daily.size < 2) return null
    val hours = resp.hourly?.let(::hourlyFrom).orEmpty()
    val currentCode = cur.weatherCode ?: -1
    return WeatherLocationData.WeatherLocationDataPopulated(
        key = key,
        currentTemp = currentTemp.toTemp(),
        currentWeatherType = wmoToWeatherType(currentCode),
        todayHighTemp = daily[0].highTemp,
        todayLowTemp = daily[0].lowTemp,
        tomorrowWeatherType = daily[1].weatherType,
        tomorrowHighTemp = daily[1].highTemp,
        tomorrowLowTemp = daily[1].lowTemp,
        lastUpdateTimeUtcSecs = nowSec,
        isCurrentLocation = isCurrentLocation,
        locationName = name,
        forecastShort = wmoToPhrase(currentCode),
        todayFeelsLikeTemp = cur.apparentTemperature?.toTemp(),
        latitude = resp.latitude,
        longitude = resp.longitude,
        dailyForecast = daily,
        todayUvIndexX10 = daily[0].uvIndexX10,
        todayPrecipProbability = daily[0].precipProbability,
        todayWindSpeed = cur.windSpeed?.roundToInt(),
        todayWindDirection = cur.windDirection,
        todayHourly = hours.take(HOURS_PER_DAY),
        locationUtcOffsetMin = resp.utcOffsetSeconds?.div(60),
        tomorrowHourly = hours.drop(HOURS_PER_DAY).take(HOURS_PER_DAY),
    )
}

/** The hours from local midnight up to the first one missing its temperature or code (two days' worth). */
private fun hourlyFrom(h: OpenMeteoForecast.Hourly): List<WeatherHourlyForecast> = buildList {
    for (i in 0 until 2 * HOURS_PER_DAY) {
        val temp = h.temperature.getOrNull(i) ?: break
        val code = h.weatherCode.getOrNull(i) ?: break
        add(
            WeatherHourlyForecast(
                weatherType = wmoToWeatherType(code),
                temp = temp.roundToInt().coerceIn(Byte.MIN_VALUE.toInt(), Byte.MAX_VALUE.toInt()).toByte(),
                uvIndexX10 = h.uvIndex.getOrNull(i)?.toX10(),
                precipProbability = h.precipProbability.getOrNull(i),
                precipMm = h.precipitation.getOrNull(i),
            ),
        )
    }
}

private fun Double.toTemp(): Short = roundToInt().toShort()
private fun Double.toX10(): Short = (this * 10).roundToInt().toShort()

/** The place whose forecast leads (the timeline pins, the night backlight): the first one with days, so the
 *  GPS current location when it has a fix, else the first configured place that answered. */
internal fun primaryForecast(forecasts: List<LocationForecast>): LocationForecast? =
    forecasts.firstOrNull { it.days.isNotEmpty() }

/**
 * Today's sunrise and sunset ([days] first) as minutes after midnight in [zone], as the watch's night-backlight
 * times take them; null without a day, on a polar day or night (sunrise and sunset fall on the same minute).
 */
internal fun sunTimesFor(days: List<DayForecast>, zone: ZoneId): Pair<Int, Int>? {
    val today = days.firstOrNull() ?: return null
    fun minuteOf(t: Instant) = java.time.Instant.ofEpochSecond(t.epochSeconds).atZone(zone).toLocalTime()
        .let { it.hour * 60 + it.minute }
    val sunrise = minuteOf(today.sunrise)
    val sunset = minuteOf(today.sunset)
    return if (sunrise == sunset) null else sunrise to sunset
}

/** Map a WMO weather-interpretation code (Open-Meteo) to the Pebble Weather app's icon type. */
internal fun wmoToWeatherType(code: Int): WeatherType = when (code) {
    0, 1 -> WeatherType.Sun                       // clear / mainly clear
    2 -> WeatherType.PartlyCloudy
    3 -> WeatherType.CloudyDay                     // overcast
    45, 48 -> WeatherType.Generic                  // fog
    51, 53 -> WeatherType.LightRain               // drizzle
    55 -> WeatherType.HeavyRain                    // dense drizzle
    56, 57 -> WeatherType.RainAndSnow              // freezing drizzle
    61 -> WeatherType.LightRain
    63, 65 -> WeatherType.HeavyRain
    66, 67 -> WeatherType.RainAndSnow              // freezing rain
    71, 77 -> WeatherType.LightSnow
    73, 75 -> WeatherType.HeavySnow
    80 -> WeatherType.LightRain                    // rain showers
    81, 82 -> WeatherType.HeavyRain
    85 -> WeatherType.LightSnow                    // snow showers
    86 -> WeatherType.HeavySnow
    95, 96, 99 -> WeatherType.HeavyRain            // thunderstorm
    else -> WeatherType.Generic
}

/** A short (<32 char) human label for a WMO code, shown as the Weather app's forecast line. */
internal fun wmoToPhrase(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mainly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45, 48 -> "Fog"
    51, 53, 55 -> "Drizzle"
    56, 57 -> "Freezing drizzle"
    61 -> "Light rain"
    63 -> "Rain"
    65 -> "Heavy rain"
    66, 67 -> "Freezing rain"
    71 -> "Light snow"
    73 -> "Snow"
    75 -> "Heavy snow"
    77 -> "Snow grains"
    80, 81 -> "Rain showers"
    82 -> "Heavy showers"
    85, 86 -> "Snow showers"
    95, 96, 99 -> "Thunderstorm"
    else -> "—"
}
