@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.plugin

import de.yoxcu.stoandl.config.StoandlConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.uuid.Uuid

/**
 * `plugins.preferred` is the one home of the user's plugin choices: libpebble3 keeps its own copy in Java
 * Preferences, which stoandl.conf must win over (backup/restore) without a write on every config apply.
 */
class PreferredSourcesTest {
    private val met = Uuid.parse("d8e4c1a2-5b3f-4e7a-9c10-2f6b8a4d3e91")
    private val builtIn = WeatherPlugin.BUILT_IN_WEATHER_UUID

    private class Recorder {
        val calls = mutableListOf<Triple<String, String, Uuid?>>()
        fun set(category: String, item: String, uuid: Uuid?) { calls += Triple(category, item, uuid) }
    }

    @Test
    fun `entries parse to a map by source, and a malformed one is left out`() {
        val bad = mutableListOf<String>()
        val choices = PreferredSources.choices(
            listOf("weather/location=$met", "music/track = $builtIn", "weather", "calendar/event=not-a-uuid"),
        ) { bad += it }
        assertEquals(mapOf("weather/location" to met, "music/track" to builtIn), choices)
        assertEquals(listOf("weather", "calendar/event=not-a-uuid"), bad)
        assertEquals(listOf("music/track=$builtIn", "weather/location=$met"), PreferredSources.entries(choices), "sorted by source")
    }

    @Test
    fun `stoandl conf reads them`() {
        val dir = Files.createTempDirectory("preferred").toFile()
        try {
            val conf = File(dir, "stoandl.conf").apply { writeText("plugins.preferred = weather/location=$met\n") }
            assertEquals(mapOf("weather/location" to met), StoandlConfig.load(conf, logResult = false).pluginsPreferred)
            assertEquals(emptyMap<String, Uuid>(), StoandlConfig.defaults().pluginsPreferred)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a choice libpebble3 doesn't have yet is set`() {
        val r = Recorder()
        val changed = projectPreferredSources(mapOf("weather/location" to met), emptyMap(), r::set)
        assertEquals(setOf("weather/location"), changed)
        assertEquals(listOf<Triple<String, String, Uuid?>>(Triple("weather", "location", met)), r.calls)
    }

    @Test
    fun `nothing is written when libpebble3 already has stoandl conf's choices`() {
        val r = Recorder()
        val same = mapOf("weather/location" to met, "music/track" to builtIn)
        assertEquals(emptySet<String>(), projectPreferredSources(same, same, r::set))
        assertEquals(emptyList<Triple<String, String, Uuid?>>(), r.calls)
    }

    @Test
    fun `libpebble3's own choices give way, another plugin replaced, a source stoandl conf doesn't name cleared`() {
        val r = Recorder()
        val changed = projectPreferredSources(
            wanted = mapOf("weather/location" to met),
            current = mapOf("weather/location" to builtIn, "music/track" to builtIn),
            set = r::set,
        )
        assertEquals(setOf("weather/location", "music/track"), changed)
        assertEquals(listOf<Triple<String, String, Uuid?>>(Triple("weather", "location", met), Triple("music", "track", null)), r.calls)
    }

    @Test
    fun `an entry that is wrong or names a source twice is refused`() {
        assertNull(PreferredSources.invalid(emptyList()))
        assertNull(PreferredSources.invalid(listOf("weather/location=$met")))
        assertEquals("weather/location is named twice",
            PreferredSources.invalid(listOf("weather/location=$met", "weather/location=$builtIn")))
        assertEquals(true, PreferredSources.invalid(listOf("weather/location"))?.contains("category/item=<plugin uuid>"))
    }
}
