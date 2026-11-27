@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.config.StoandlConfig.WeatherLocation
import io.rebble.libpebblecommon.connection.FakeLibPebble
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.weather.WeatherLocationData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * [WeatherSync.syncNow] with a chosen weather plugin: it is read once per sync, only after that sync's places are
 * published (the plugin learns them from `preferences/weather_location`, so a read against the last sync's places
 * sends a moved or new place another's weather, or none), and a failed read leaves every place to Open-Meteo.
 */
class WeatherSyncProviderTest {
    private val scope = CoroutineScope(SupervisorJob())
    private val metWeather = PluginMetadata(
        pluginUuid = Uuid.parse("d8e4c1a2-5b3f-4e7a-9c10-2f6b8a4d3e91"), name = "Met Weather", description = "",
        sources = emptyList(), actions = emptyList(),
    )
    private val home = WeatherLocation("Home", 52.5, 13.4)
    private val berlin = WeatherLocation("Berlin", 52.52, 13.405)
    private val de = mutableListOf<WeatherLocation>()

    /** The places published when each read started, by name. */
    private val reads = mutableListOf<List<String>>()
    /** The places Open-Meteo was asked for, by name (the places' tasks run at once). */
    private val meteo: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** What each push sent the watch. */
    private val pushed = mutableListOf<List<WeatherLocationData>>()
    private val syncs = mutableListOf<WeatherSync>()

    @AfterTest
    fun tearDown() {
        syncs.forEach { it.stop() }
        scope.cancel()
    }

    /** A sync of [home] and the DE's [de] whose plugin answers the places [read] picks from those published. */
    private fun weatherSync(
        chosen: PluginMetadata? = metWeather,
        locations: List<WeatherLocation> = listOf(home),
        read: (List<WeatherPlace>) -> ProviderWeather?,
    ): WeatherSync {
        lateinit var sync: WeatherSync
        sync = WeatherSync(
            recordingLibPebble(), scope, locations, 30,
            extraLocations = { de.toList() },
            weatherPins = false,
            provider = { chosen },
            readProvider = {
                reads += sync.places.value.map { it.name }
                read(sync.places.value)
            },
            fetchForecast = { place, _ ->
                meteo += place.name
                LocationForecast(WeatherLocationData.WeatherLocationDataFailed(place.key), place.name, place.current, emptyList())
            },
        )
        return sync.also { syncs += it }
    }

    /** The plugin's answer: an instance, current from the phone's today, for each of [places] named in [names]. */
    private fun answering(vararg names: String): (List<WeatherPlace>) -> ProviderWeather = { places ->
        // Local midnight at the instance's UTC+1; three days stay complete across one midnight during the test.
        val midnight = (Clock.System.now().epochSeconds + 3600) / 86_400 * 86_400 - 3600
        val instance = pluginInstance(dailyFrom = midnight, hourlyFrom = midnight)
        ProviderWeather("Met Weather", places.filter { it.name in names }.associate { it.key to instance })
    }

    @Test
    fun `each sync reads the plugin once, after it published that sync's places`() = runBlocking<Unit> {
        val sync = weatherSync(read = answering("Home"))
        sync.syncNow()
        assertEquals(listOf(listOf("Home")), reads, "the first sync's places are there before the read")
        assertEquals(emptyList(), meteo, "Open-Meteo isn't asked for the place the plugin has")
        assertIs<WeatherLocationData.WeatherLocationDataPopulated>(pushed.single().single())

        // A place the DE added since: the plugin learns it before the read, Open-Meteo answers what it lacks.
        de += berlin
        sync.syncNow()
        assertEquals(listOf(listOf("Home"), listOf("Home", "Berlin")), reads, "one read per sync, of this sync's places")
        assertEquals(listOf("Berlin"), meteo)
        val (homeData, berlinData) = pushed.last()
        assertIs<WeatherLocationData.WeatherLocationDataPopulated>(homeData)
        assertIs<WeatherLocationData.WeatherLocationDataFailed>(berlinData)
    }

    @Test
    fun `a failed or empty read leaves every place to Open-Meteo`() = runBlocking<Unit> {
        de += berlin
        weatherSync(read = { throw IllegalStateException("the plugin's fetch failed") }).syncNow()
        assertEquals(setOf("Home", "Berlin"), meteo.toSet(), "a throwing read doesn't fail the sync")
        meteo.clear()
        weatherSync(read = { null }).syncNow()
        assertEquals(setOf("Home", "Berlin"), meteo.toSet())
        assertEquals(2, reads.size)
    }

    @Test
    fun `no plugin chosen, or no place, reads nothing`() = runBlocking<Unit> {
        weatherSync(chosen = null, read = answering("Home")).syncNow()
        assertEquals(listOf("Home"), meteo)
        weatherSync(locations = emptyList(), read = answering("Home")).syncNow()
        assertEquals(emptyList(), reads)
    }

    /** libpebble3's fake, recording the weather pushes. */
    private fun recordingLibPebble(): LibPebble {
        val fake = FakeLibPebble()
        return Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { _, method, args ->
            @Suppress("UNCHECKED_CAST")
            if (method.name == "updateWeatherData") pushed += args[0] as List<WeatherLocationData>
            try {
                method.invoke(fake, *(args ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as LibPebble
    }
}
