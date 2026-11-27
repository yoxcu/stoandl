// Ported from the official Pebble app (coredevices/libpebble3 pebble/…/plugin/PreferencesPlugin.kt, GPLv3, at
// de47e36f): the complication slots are stoandl.conf's `plugins.complications`, not the app's own settings store,
// the weather locations are the places weather sync forecasts for (stoandl has no saved-locations table), and the
// temperature unit is the one rule weather follows (weatherFahrenheit, with the fork's firmware gate).
package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.weather.WeatherPlace
import de.yoxcu.stoandl.weather.weatherFahrenheit
import de.yoxcu.stoandl.weather.windUnits
import io.rebble.libpebblecommon.connection.ConnectedWatchInfo
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.WindUnits
import io.rebble.libpebblecommon.plugin.BooleanShape
import io.rebble.libpebblecommon.plugin.IconPixelSize
import io.rebble.libpebblecommon.plugin.NativePlugin
import io.rebble.libpebblecommon.plugin.NumericValueShape
import io.rebble.libpebblecommon.plugin.PluginPermission
import io.rebble.libpebblecommon.plugin.PluginPermissions
import io.rebble.libpebblecommon.plugin.ShortTextShape
import io.rebble.libpebblecommon.plugin.SourceDeclaration
import io.rebble.libpebblecommon.plugin.SourceEnvelope
import io.rebble.libpebblecommon.plugin.SourceInstance
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.util.Locale
import kotlin.uuid.Uuid

/**
 * A reading the user wants in a complication slot: property [property] of instance [index] of `category/item`.
 * Written in `plugins.complications` as `category/item[index].property` ([toString], [parse]).
 */
data class ComplicationSlot(
    val category: String,
    val item: String,
    val index: Int,
    val property: String,
) {
    override fun toString() = "$category/$item[$index].$property"

    companion object {
        /** How many slots a face can read; upstream's `SLOT_COUNT`. */
        const val SLOT_COUNT = 5

        /** A `plugins.complications` entry that keeps its slot empty, so the slots after it keep their place. */
        const val EMPTY = "-"

        /** Until the user sets their own: upstream's `DEFAULT_COMPLICATIONS`. */
        val DEFAULTS = listOf(
            ComplicationSlot("weather", "location", 0, "temperature"),
            ComplicationSlot("phone", "phone_state", 0, "battery_level"),
            ComplicationSlot("calendar", "event", 0, "starts_at"),
            ComplicationSlot("weather", "location", 0, "condition"),
        )

        private val FORM = Regex("""([A-Za-z0-9_]+)/([A-Za-z0-9_]+)\[(\d{1,3})]\.([A-Za-z0-9_]+)""")

        /** `category/item[index].property`, or null for anything else ([EMPTY] included). */
        fun parse(text: String): ComplicationSlot? = FORM.matchEntire(text.trim())?.destructured
            ?.let { (category, item, index, property) -> ComplicationSlot(category, item, index.toInt(), property) }

        /** The `plugins.complications` entries as [SLOT_COUNT] slots in order, null for an empty one; an entry
         *  that isn't a slot ([malformed] is told which) leaves its slot empty, and entries past the last slot
         *  are dropped. */
        fun slots(entries: List<String>, malformed: (String) -> Unit = {}): List<ComplicationSlot?> =
            List(SLOT_COUNT) { i ->
                entries.getOrNull(i)?.takeIf { it.trim() != EMPTY }?.let { entry ->
                    parse(entry).also { if (it == null) malformed(entry) }
                }
            }.also { if (entries.size > SLOT_COUNT) malformed(entries.drop(SLOT_COUNT).joinToString(",")) }

        /** [slots] written back: [EMPTY] for an empty slot, the trailing empty ones left off. */
        fun entries(slots: List<ComplicationSlot?>): List<String> =
            slots.dropLastWhile { it == null }.map { it?.toString() ?: EMPTY }

        /** Why `plugins.complications` = [entries] isn't valid, or null when it is. */
        fun invalid(entries: List<String>): String? = when {
            entries.size > SLOT_COUNT -> "at most $SLOT_COUNT slots"
            entries.any { it.trim() != EMPTY && parse(it) == null } ->
                "expected category/item[index].property entries (e.g. weather/location[0].temperature), or $EMPTY for an empty slot"
            else -> null
        }
    }
}

/**
 * Built-in plugin for how the user wants things shown (`preferences/units`), the readings they want in
 * complication slots (`preferences/complications`) and their weather locations (`preferences/weather_location`).
 * New-SDK faces read their units, locale, clock and complications from it; a weather plugin keys its instances
 * to the weather locations.
 *
 * Units: distance, pressure and precipitation follow the distance units ([imperialUnits]); temperature
 * [weatherFahrenheit], the rule weather is fetched by; wind the watch's `unitsWind` ([windUnits]); the clock the
 * watch's 24h pref; the locale the connected watch's language ([watchLanguage]), else this machine's
 * ([defaultLocale]). The complications are `plugins.complications` ([complications], always [SLOT_COUNT] long,
 * null = empty; an empty slot is no instance, the others keep their position as instance id). The weather
 * locations are the places weather sync last forecast for ([places], in its order: the current location first),
 * keyed as the watch's Weather app and the Weather plugin key them; none while weather sync is off.
 */
class PreferencesPlugin internal constructor(
    private val imperialUnits: Flow<Boolean>,
    private val watchPrefs: Flow<List<WatchPreference<*>>>,
    private val watchLanguage: Flow<String?>,
    private val complications: Flow<List<ComplicationSlot?>>,
    private val places: Flow<List<WeatherPlace>>,
    private val firmware: () -> FirmwareVersion? = { null },
    private val defaultLocale: () -> String = { Locale.getDefault().toLanguageTag() },
) : NativePlugin {

    constructor(
        libPebble: LibPebble,
        firmware: () -> FirmwareVersion?,
        complications: Flow<List<ComplicationSlot?>>,
        places: Flow<List<WeatherPlace>>,
    ) : this(
        libPebble.healthSettings.map { it.imperialUnits },
        libPebble.watchPrefs,
        libPebble.watches.map { watches -> watches.filterIsInstance<ConnectedWatchInfo>().firstOrNull()?.watchInfo?.language }
            .distinctUntilChanged(),
        complications,
        places,
        firmware,
    )

    override val pluginUuid: Uuid = BUILT_IN_PREFERENCES_UUID
    override val name: String = "Preferences"
    override val description: String =
        "The user's units and locale, the readings they want in complication slots, and their weather locations."

    override val sources: List<SourceDeclaration> = listOf(
        SourceDeclaration(
            category = CATEGORY,
            items = listOf(ITEM_UNITS),
            properties = UNIT_PROPERTIES.associateWith { listOf(SourceShapeNames.SHORT_TEXT) },
        ),
        SourceDeclaration(
            category = CATEGORY,
            items = listOf(ITEM_COMPLICATIONS),
            properties = mapOf(
                PROPERTY_CATEGORY to listOf(SourceShapeNames.SHORT_TEXT),
                PROPERTY_ITEM to listOf(SourceShapeNames.SHORT_TEXT),
                PROPERTY_INDEX to listOf(SourceShapeNames.NUMERIC_VALUE),
                PROPERTY_PROPERTY to listOf(SourceShapeNames.SHORT_TEXT),
            ),
            supportsMultiple = true,
        ),
        SourceDeclaration(
            category = CATEGORY,
            items = listOf(ITEM_WEATHER_LOCATION),
            properties = mapOf(
                SourceInstance.PROPERTY_NAME to listOf(SourceShapeNames.SHORT_TEXT),
                PROPERTY_LATITUDE to listOf(SourceShapeNames.NUMERIC_VALUE),
                PROPERTY_LONGITUDE to listOf(SourceShapeNames.NUMERIC_VALUE),
                PROPERTY_CURRENT to listOf(SourceShapeNames.BOOLEAN),
            ),
            supportsMultiple = true,
            callerPermissions = listOf(PluginPermission(PluginPermissions.LOCATION)),
        ),
    )

    override fun observe(
        category: String,
        item: String,
        properties: List<String>?,
        iconPixelSize: IconPixelSize?,
        limit: Int?,
    ): Flow<SourceEnvelope> {
        if (!serves(category, item)) return emptyFlow()
        return when (item) {
            ITEM_UNITS -> combine(imperialUnits, watchPrefs, watchLanguage) { imperial, prefs, language ->
                val units = units(
                    imperial = imperial,
                    fahrenheit = weatherFahrenheit(prefs, imperial, firmware()),
                    wind = windUnits(prefs, imperial, firmware()),
                    clock24h = prefs.firstOrNull { it.pref == BoolWatchPref.Clock24h }?.valueOrDefault() as? Boolean
                        ?: BoolWatchPref.Clock24h.defaultValue,
                    locale = language?.takeIf { it.isNotBlank() }?.replace('_', '-') ?: defaultLocale(),
                )
                envelope(listOf(SourceInstance(INSTANCE_UNITS, units.mapValues { text(it.value) })))
            }
            ITEM_COMPLICATIONS -> complications.distinctUntilChanged().map { slots ->
                envelope(slots.mapIndexedNotNull { position, slot -> slot?.let { SourceInstance(position.toString(), it.properties()) } })
            }
            else -> places.distinctUntilChanged().map { known ->
                envelope(known.map { SourceInstance(it.key.toString(), it.properties()) })
            }
        }
    }

    private fun ComplicationSlot.properties() = mapOf(
        PROPERTY_CATEGORY to text(category),
        PROPERTY_ITEM to text(item),
        PROPERTY_INDEX to mapOf(SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(index.toDouble()))),
        PROPERTY_PROPERTY to text(property),
    )

    private fun WeatherPlace.properties() = buildMap {
        put(SourceInstance.PROPERTY_NAME, text(name))
        latitude?.let { put(PROPERTY_LATITUDE, mapOf(SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(it)))) }
        longitude?.let { put(PROPERTY_LONGITUDE, mapOf(SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(it)))) }
        put(PROPERTY_CURRENT, mapOf(SourceShapeNames.BOOLEAN to encode(BooleanShape(current))))
    }

    private fun envelope(instances: List<SourceInstance>) =
        SourceEnvelope(pluginUuid = pluginUuid.toString(), validUntilMs = null, instances = instances)

    private fun text(value: String) = mapOf(SourceShapeNames.SHORT_TEXT to encode(ShortTextShape(value)))

    private inline fun <reified T> encode(value: T): JsonElement = Json.encodeToJsonElement(value)

    companion object {
        const val CATEGORY = "preferences"
        const val ITEM_UNITS = "units"
        const val ITEM_COMPLICATIONS = "complications"
        const val ITEM_WEATHER_LOCATION = "weather_location"

        const val PROPERTY_LOCALE = "locale"
        const val PROPERTY_TEMPERATURE = "temperature"
        const val PROPERTY_DISTANCE = "distance"
        const val PROPERTY_WIND_SPEED = "wind_speed"
        const val PROPERTY_PRESSURE = "pressure"
        const val PROPERTY_PRECIPITATION = "precipitation"
        const val PROPERTY_CLOCK = "clock"
        private val UNIT_PROPERTIES = listOf(
            PROPERTY_LOCALE, PROPERTY_TEMPERATURE, PROPERTY_DISTANCE, PROPERTY_WIND_SPEED,
            PROPERTY_PRESSURE, PROPERTY_PRECIPITATION, PROPERTY_CLOCK,
        )

        const val PROPERTY_CATEGORY = "category"
        const val PROPERTY_ITEM = "item"
        const val PROPERTY_INDEX = "index"
        const val PROPERTY_PROPERTY = "property"

        const val PROPERTY_LATITUDE = "latitude"
        const val PROPERTY_LONGITUDE = "longitude"
        const val PROPERTY_CURRENT = "current"

        private const val INSTANCE_UNITS = "units"

        const val SLOT_COUNT = ComplicationSlot.SLOT_COUNT

        // Reserved built-in UUID namespace (libpebble3 BuiltInPlugins: 0009 is taken by this app-side plugin).
        val BUILT_IN_PREFERENCES_UUID: Uuid = Uuid.parse("00000000-0000-0000-0001-000000000009")
    }
}

/** The units table `preferences/units` serves, as upstream's. */
internal fun units(
    imperial: Boolean,
    fahrenheit: Boolean,
    wind: WindUnits,
    clock24h: Boolean,
    locale: String,
): Map<String, String> = mapOf(
    PreferencesPlugin.PROPERTY_LOCALE to locale,
    PreferencesPlugin.PROPERTY_TEMPERATURE to if (fahrenheit) "°F" else "°C",
    PreferencesPlugin.PROPERTY_DISTANCE to if (imperial) "mi" else "km",
    PreferencesPlugin.PROPERTY_WIND_SPEED to wind.displayName,
    PreferencesPlugin.PROPERTY_PRESSURE to if (imperial) "inHg" else "hPa",
    PreferencesPlugin.PROPERTY_PRECIPITATION to if (imperial) "in" else "mm",
    PreferencesPlugin.PROPERTY_CLOCK to if (clock24h) "24h" else "12h",
)
