@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.weather

import de.yoxcu.stoandl.plugin.PreferredSources
import de.yoxcu.stoandl.plugin.WeatherPlugin
import io.rebble.libpebblecommon.plugin.PluginMetadata
import io.rebble.libpebblecommon.plugin.SourceDeclaration
import io.rebble.libpebblecommon.plugin.SourceInstance
import io.rebble.libpebblecommon.weather.WeatherLocationData
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * The weather plugin the user chose (`plugins.preferred`) answers each place it has, and Open-Meteo the rest: a
 * place silently stuck on the wrong source, or the built-in plugin feeding weather sync its own output, would only
 * show as odd numbers on the wrist.
 */
class WeatherProviderTest {
    private val now = Instant.parse("2026-10-27T10:30:00Z")
    private val met = Uuid.parse("d8e4c1a2-5b3f-4e7a-9c10-2f6b8a4d3e91")
    private val other = WeatherPlace(Uuid.parse("00000000-0000-0000-0003-000000000002"), "Berlin", 52.52, 13.405, current = false)

    private fun plugin(uuid: Uuid, name: String, vararg sources: Pair<String, String>) = PluginMetadata(
        pluginUuid = uuid, name = name, description = "",
        sources = sources.map { (category, item) -> SourceDeclaration(category, listOf(item)) },
        actions = emptyList(),
    )

    private val builtIn = plugin(WeatherPlugin.BUILT_IN_WEATHER_UUID, "Weather", "weather" to "location")
    private val metWeather = plugin(met, "Met Weather", "weather" to "location")

    /** What Open-Meteo would give: a marker that it was asked. */
    private class OpenMeteo {
        val asked = mutableListOf<String>()
        fun fetch(place: WeatherPlace): suspend () -> LocationForecast = {
            asked += place.name
            LocationForecast(WeatherLocationData.WeatherLocationDataFailed(place.key), place.name, place.current, emptyList())
        }
    }

    private fun forecast(provider: ProviderWeather?, place: WeatherPlace, meteo: OpenMeteo) =
        runBlocking { placeForecast(provider, place, fahrenheit = false, now = now, phoneUtcOffsetMin = 0, fallback = meteo.fetch(place)) }

    @Test
    fun `the chosen plugin answers the places it has, Open-Meteo the others`() {
        val meteo = OpenMeteo()
        val provider = ProviderWeather("Met Weather", mapOf(PLACE.key to pluginInstance()))
        val home = forecast(provider, PLACE, meteo)
        val berlin = forecast(provider, other, meteo)
        assertIs<WeatherLocationData.WeatherLocationDataPopulated>(home.appData)
        assertEquals("Met Weather", home.source)
        assertNull(berlin.source)
        assertEquals(listOf("Berlin"), meteo.asked, "Open-Meteo isn't asked for a place the plugin has")
        assertEquals("Met Weather: Home; Open-Meteo: Berlin", sourcesText(listOf(home, berlin)))
    }

    @Test
    fun `no plugin, a failed read or an instance the watch can't use is Open-Meteo`() {
        val meteo = OpenMeteo()
        assertNull(forecast(null, PLACE, meteo).source)
        val lacking = ProviderWeather("Met Weather", mapOf(PLACE.key to SourceInstance(PLACE.key.toString(), emptyMap())))
        assertNull(forecast(lacking, PLACE, meteo).source)
        assertEquals(listOf("Home", "Home"), meteo.asked)
    }

    @Test
    fun `the provider is the chosen plugin when it is installed and serves weather`() {
        val plugins = listOf(builtIn, metWeather)
        assertSame(metWeather, weatherProvider(mapOf(PreferredSources.WEATHER to met), plugins))
        assertNull(weatherProvider(emptyMap(), plugins), "nothing chosen")
        assertNull(weatherProvider(mapOf("music/track" to met), plugins), "chosen for another source")
        assertNull(weatherProvider(mapOf(PreferredSources.WEATHER to met), listOf(builtIn)), "not installed, or plugins off")
        val notWeather = plugin(met, "Met Weather", "finance" to "stock")
        assertNull(weatherProvider(mapOf(PreferredSources.WEATHER to met), listOf(builtIn, notWeather)))
    }

    @Test
    fun `the built-in Weather plugin is never the provider, it serves what weather sync wrote`() {
        assertNull(weatherProvider(mapOf(PreferredSources.WEATHER to WeatherPlugin.BUILT_IN_WEATHER_UUID), listOf(builtIn, metWeather)))
    }
}
