package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.GUI_CONFIG_FIELDS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A config write re-applies only what it changes: each calendar re-sync costs a re-read of every calendar. */
class ServiceForConfigKeyTest {
    private val refresh = listOf("calendar.enabled", "calendar.discover", "calendar.sync_interval")
    private val projected = listOf("calendar.reminders", "calendar.show_declined", "calendar.pin_colors", "calendar.reminder_vibe")

    @Test
    fun `every calendar key is mapped on purpose`() {
        assertEquals(
            (refresh + projected + "calendar.todos").sorted(),
            GUI_CONFIG_FIELDS.map { it.key }.filter { it.startsWith("calendar.") }.sorted(),
        )
    }

    @Test
    fun `only the keys that change what is read refresh the calendar`() {
        for (key in refresh) {
            assertEquals("calendar", serviceForConfigKey(key), key)
        }
    }

    @Test
    fun `the pin knobs only re-project the libpebble3 config, which re-syncs by itself`() {
        for (key in projected) {
            assertEquals("libpebble", serviceForConfigKey(key), key)
        }
    }

    @Test
    fun `the to-do list is read live by the writer`() {
        assertNull(serviceForConfigKey("calendar.todos"))
    }

    @Test
    fun `respect_dnd re-projects the libpebble3 config, the call keys are read per call`() {
        assertEquals("libpebble", serviceForConfigKey("notification.respect_dnd"))
        assertNull(serviceForConfigKey("call.dnd_allow"))
        assertNull(serviceForConfigKey("call.answer_on_speaker"))
    }

    @Test
    fun `the Send Text replies re-project the libpebble3 config, chat_enabled waits for a restart`() {
        assertEquals("libpebble", serviceForConfigKey("chat.replies"))
        assertNull(serviceForConfigKey("chat.enabled"))
    }

    @Test
    fun `window_state re-projects the libpebble3 config, which offers it at the next connect`() {
        assertEquals("libpebble", serviceForConfigKey("notification.window_state"))
    }

    @Test
    fun `complication slots are read live by the Preferences plugin, the other plugin keys re-log the plugins`() {
        assertNull(serviceForConfigKey("plugins.complications"))
        assertEquals("plugins", serviceForConfigKey("plugins.enabled"))
    }

    @Test
    fun `preferred plugins re-project libpebble3's choice, which a weather sync then asks`() {
        assertEquals("libpebble", serviceForConfigKey("plugins.preferred"))
    }

    @Test
    fun `following the desktop appearance restarts its follower, which pushes the desktop's value once`() {
        assertEquals("appearance", serviceForConfigKey("appearance.follow_desktop"))
    }

    @Test
    fun `the alarm switches restart the KClock follower, which clears what is off`() {
        assertEquals("alarms", serviceForConfigKey("alarms.alerts"))
        assertEquals("alarms", serviceForConfigKey("alarms.pin"))
    }

    @Test
    fun `the store switch and its stores re-project the download gate, the update check follows the config itself`() {
        assertEquals("store", serviceForConfigKey("store.enabled"))
        assertEquals("store", serviceForConfigKey("store.sources"))
        assertNull(serviceForConfigKey("store.check_updates"))
    }
}
