package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.pebble.WatchPrefsControl
import de.yoxcu.stoandl.weather.WeatherPlace
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.TemperatureUnits
import io.rebble.libpebblecommon.database.entity.WindUnits
import io.rebble.libpebblecommon.plugin.BooleanShape
import io.rebble.libpebblecommon.plugin.NumericValueShape
import io.rebble.libpebblecommon.plugin.PluginPermissions
import io.rebble.libpebblecommon.plugin.ShortTextShape
import io.rebble.libpebblecommon.plugin.SourceEnvelope
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/** The built-in Preferences plugin (F41): units, locale and clock, the complication slots, the weather locations. */
class PreferencesPluginTest {
    private val home = Uuid.parse("00000000-0000-0000-0003-000000000001")
    private val here = Uuid.parse("00000000-0000-0000-0003-000000000002")

    private fun plugin(
        imperial: Boolean = false,
        prefs: List<WatchPreference<*>> = emptyList(),
        language: String? = null,
        firmware: String? = null,
        slots: List<ComplicationSlot?> = ComplicationSlot.slots(ComplicationSlot.entries(ComplicationSlot.DEFAULTS)),
        places: List<WeatherPlace> = emptyList(),
    ) = PreferencesPlugin(
        flowOf(imperial), flowOf(prefs), flowOf(language), flowOf(slots), flowOf(places),
        firmware = { firmware?.let(WatchPrefsControl::firmwareOf) },
        defaultLocale = { "de-AT" },
    )

    private fun read(p: PreferencesPlugin, item: String): SourceEnvelope =
        runBlocking { p.observe(PreferencesPlugin.CATEGORY, item, null, null).first() }

    private fun SourceEnvelope.text(index: Int, property: String): String? =
        instances[index].properties[property]?.get(SourceShapeNames.SHORT_TEXT)
            ?.let { Json.decodeFromJsonElement<ShortTextShape>(it).text }

    private fun SourceEnvelope.number(index: Int, property: String): Double? =
        instances[index].properties[property]?.get(SourceShapeNames.NUMERIC_VALUE)
            ?.let { Json.decodeFromJsonElement<NumericValueShape>(it).value }

    private fun unitsOf(p: PreferencesPlugin): Map<String, String?> = read(p, PreferencesPlugin.ITEM_UNITS).let { e ->
        assertEquals(listOf("units"), e.instances.map { it.instanceId })
        e.instances[0].properties.keys.associateWith { e.text(0, it) }
    }

    @Test
    fun `metric and imperial unit tables, as upstream's`() {
        assertEquals(
            mapOf(
                "locale" to "de-DE", "temperature" to "°C", "distance" to "km", "wind_speed" to "km/h",
                "pressure" to "hPa", "precipitation" to "mm", "clock" to "24h",
            ),
            units(imperial = false, fahrenheit = false, wind = WindUnits.KmH, clock24h = true, locale = "de-DE"),
        )
        val imperial = units(imperial = true, fahrenheit = true, wind = WindUnits.Knots, clock24h = false, locale = "en-US")
        assertEquals("°F", imperial["temperature"])
        assertEquals("mi", imperial["distance"])
        assertEquals("knots", imperial["wind_speed"])
        assertEquals("inHg", imperial["pressure"])
        assertEquals("in", imperial["precipitation"])
        assertEquals("12h", imperial["clock"])
    }

    @Test
    fun `automatic units follow the distance units`() {
        val metric = unitsOf(plugin())
        assertEquals("°C", metric["temperature"])
        assertEquals("km/h", metric["wind_speed"])
        assertEquals("12h", metric["clock"], "the watch's default clock")
        val imperial = unitsOf(plugin(imperial = true))
        assertEquals("°F", imperial["temperature"])
        assertEquals("mph", imperial["wind_speed"])
        assertEquals("mi", imperial["distance"])
    }

    @Test
    fun `the watch's own wind, clock and temperature prefs win, the temperature only from 4_45`() {
        val uk = listOf(
            WatchPreference(EnumWatchPref.Temperature, TemperatureUnits.Celsius),
            WatchPreference(EnumWatchPref.WindSpeed, WindUnits.MetersPerSecond),
            WatchPreference(BoolWatchPref.Clock24h, true),
        )
        val current = unitsOf(plugin(imperial = true, prefs = uk, firmware = "v4.45.0"))
        assertEquals("°C", current["temperature"])
        assertEquals("mi", current["distance"])
        assertEquals("m/s", current["wind_speed"])
        assertEquals("24h", current["clock"])
        // Before 4.45 the watch never had the pref: the temperature follows its distance units, as weather does.
        assertEquals("°F", unitsOf(plugin(imperial = true, prefs = uk, firmware = "v4.41.1"))["temperature"])
    }

    @Test
    fun `the locale is the watch's language, else this machine's`() {
        assertEquals("fr-FR", unitsOf(plugin(language = "fr_FR"))["locale"])
        assertEquals("de-AT", unitsOf(plugin())["locale"])
        assertEquals("de-AT", unitsOf(plugin(language = ""))["locale"])
    }

    @Test
    fun `the default slots are upstream's four`() {
        val slots = read(plugin(), PreferencesPlugin.ITEM_COMPLICATIONS)
        assertEquals(listOf("0", "1", "2", "3"), slots.instances.map { it.instanceId })
        assertEquals("weather", slots.text(0, PreferencesPlugin.PROPERTY_CATEGORY))
        assertEquals("location", slots.text(0, PreferencesPlugin.PROPERTY_ITEM))
        assertEquals(0.0, slots.number(0, PreferencesPlugin.PROPERTY_INDEX))
        assertEquals("temperature", slots.text(0, PreferencesPlugin.PROPERTY_PROPERTY))
        assertEquals("battery_level", slots.text(1, PreferencesPlugin.PROPERTY_PROPERTY))
        assertEquals(ComplicationSlot.DEFAULTS + null, StoandlConfig.defaults().pluginsComplications)
    }

    @Test
    fun `slots parse to five in place, an empty or malformed entry leaves its slot empty`() {
        val malformed = mutableListOf<String>()
        val slots = ComplicationSlot.slots(
            listOf("-", "phone/phone_state[0].battery_level", "weather", "-", "finance/stock[1].price", "extra/x[0].y"),
            malformed::add,
        )
        assertEquals(ComplicationSlot.SLOT_COUNT, slots.size)
        assertEquals(listOf(null, ComplicationSlot("phone", "phone_state", 0, "battery_level"), null, null,
            ComplicationSlot("finance", "stock", 1, "price")), slots)
        assertEquals(listOf("weather", "extra/x[0].y"), malformed)

        val served = read(plugin(slots = slots), PreferencesPlugin.ITEM_COMPLICATIONS)
        assertEquals(listOf("1", "4"), served.instances.map { it.instanceId }, "an empty slot is no instance")
        assertEquals("stock", served.text(1, PreferencesPlugin.PROPERTY_ITEM))
        assertEquals(1.0, served.number(1, PreferencesPlugin.PROPERTY_INDEX))

        assertEquals(listOf("-", "phone/phone_state[0].battery_level", "-", "-", "finance/stock[1].price"), ComplicationSlot.entries(slots))
        assertEquals(emptyList(), ComplicationSlot.entries(List(ComplicationSlot.SLOT_COUNT) { null }))
        assertEquals(List(ComplicationSlot.SLOT_COUNT) { null }, ComplicationSlot.slots(emptyList()))
    }

    @Test
    fun `slots follow the config as it changes`() = runBlocking {
        val config = MutableStateFlow(ComplicationSlot.slots(listOf("weather/location[0].temperature")))
        val p = PreferencesPlugin(flowOf(false), flowOf(emptyList()), flowOf(null), config, flowOf(emptyList()))
        val seen = mutableListOf<SourceEnvelope>()
        val job = launch { p.observe(PreferencesPlugin.CATEGORY, PreferencesPlugin.ITEM_COMPLICATIONS, null, null).take(2).toList(seen) }
        yield()
        config.value = ComplicationSlot.slots(listOf("-", "calendar/event[0].title"))
        job.join()
        assertEquals(listOf(listOf("0"), listOf("1")), seen.map { e -> e.instances.map { it.instanceId } })
        assertEquals("title", seen[1].text(0, PreferencesPlugin.PROPERTY_PROPERTY))
    }

    @Test
    fun `weather locations are weather sync's places, keyed and ordered like its records, behind Location`() {
        val p = plugin(places = listOf(
            WeatherPlace(here, "Current location", null, null, current = true),
            WeatherPlace(home, "Home", 51.5, -0.12, current = false),
        ))
        val served = read(p, PreferencesPlugin.ITEM_WEATHER_LOCATION)
        assertEquals(listOf(here.toString(), home.toString()), served.instances.map { it.instanceId })
        assertNull(served.number(0, PreferencesPlugin.PROPERTY_LATITUDE))
        assertEquals(51.5, served.number(1, PreferencesPlugin.PROPERTY_LATITUDE))
        assertEquals(-0.12, served.number(1, PreferencesPlugin.PROPERTY_LONGITUDE))
        assertEquals("Home", served.text(1, "name"))
        val current = served.instances[0].properties.getValue(PreferencesPlugin.PROPERTY_CURRENT).getValue(SourceShapeNames.BOOLEAN)
        assertEquals(true, Json.decodeFromJsonElement<BooleanShape>(current).value)

        val declaration = p.sources.single { PreferencesPlugin.ITEM_WEATHER_LOCATION in it.items }
        assertEquals(listOf(PluginPermissions.LOCATION), declaration.callerPermissions.map { it.name })
        assertTrue(p.sources.filter { PreferencesPlugin.ITEM_WEATHER_LOCATION !in it.items }.all { it.callerPermissions.isEmpty() })
        assertEquals(emptyList(), read(plugin(), PreferencesPlugin.ITEM_WEATHER_LOCATION).instances, "weather sync off")
    }

    @Test
    fun `nothing is served outside the three sources`() = runBlocking {
        assertEquals(emptyList(), plugin().observe(PreferencesPlugin.CATEGORY, "nothing", null, null).toList())
        assertEquals(emptyList(), plugin().observe("weather", PreferencesPlugin.ITEM_UNITS, null, null).toList())
    }
}
