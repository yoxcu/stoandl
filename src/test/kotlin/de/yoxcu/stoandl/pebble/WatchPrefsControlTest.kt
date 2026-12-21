package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BacklightDynamicMode
import io.rebble.libpebblecommon.database.entity.BacklightIntensityLevel
import io.rebble.libpebblecommon.database.entity.BacklightPresetMode
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.ColorWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.QuickLaunchSetting
import io.rebble.libpebblecommon.database.entity.NumberWatchPref
import io.rebble.libpebblecommon.database.entity.QuicklaunchWatchPref
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.database.entity.QuietTimeSlot
import io.rebble.libpebblecommon.database.entity.QuietTimeSlotWatchPref
import io.rebble.libpebblecommon.database.entity.ScheduleWatchPref
import io.rebble.libpebblecommon.database.entity.UnknownWatchPrefEnum
import io.rebble.libpebblecommon.database.entity.WatchPrefEnum
import io.rebble.libpebblecommon.database.entity.WindUnits
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.timeline.TimelineColor
import kotlinx.coroutines.flow.flowOf
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * A notification timeout under 15 s makes a notification vanish at once and cancels its vibration on
 * every released firmware (the fw's own clamp is only on PebbleOS `main`). The floor is libpebble3's
 * (`NotificationTimeoutMs.min`, upstream 912fde2c), and [WatchPrefsControl] range-checks every number
 * pref against its own bounds, so there is no second copy of the 15 s here. These tests pin that the
 * floor reaches both the CLI/GUI path and the `watch.*` config pins.
 */
@OptIn(ExperimentalUuidApi::class)
class WatchPrefsControlTest {
    private val written = mutableListOf<WatchPreference<*>>()
    private var listed: List<WatchPreference<*>> = listOf(WatchPreference(EnumWatchPref.SystemTextSize, null))
    private val musicUuid = Uuid.parse("1f03293d-47af-4f28-b960-f2b02a6dd757")
    private var firmware: FirmwareVersion? = null
    private var watchType: WatchType? = null
    private var capabilities: Set<ProtocolCapsFlag>? = null
    private val pinned = mutableListOf<Pair<String, String>>()
    private var sunFromWeather = false
    private var followDesktop = false
    private val control = WatchPrefsControl(
        fakeLibPebble(),
        resolveAppUuid = { if (it.equals("Music", true)) musicUuid else null },
        appName = { if (it == musicUuid) "Music" else null },
        syncPinnedPref = { id, raw -> pinned += id to raw },
        connectedFirmware = { firmware },
        connectedWatchType = { watchType },
        connectedCapabilities = { capabilities },
        hostOwned = { prefs ->
            buildMap {
                if (sunFromWeather && prefs == listed) WatchPrefText.SUN_TIMES.forEach { put(it, "fromweather") }
                if (followDesktop) put("darkMode", "fromdesktop")
            }
        },
    )

    @Test
    fun `a notification timeout under 15 s is refused`() {
        val r = control.setOne("notifWindowTimeout", "5000")
        assertTrue(r.startsWith("error:"), r)
        assertContains(r, "15000..")
        assertTrue(written.isEmpty(), "nothing may reach the watch")

        assertTrue(control.setOne("notifWindowTimeout", "15000").startsWith("ok:"))
        assertEquals(15_000L, written.single().value)
    }

    @Test
    fun `a pinned timeout under 15 s is skipped on connect`() {
        control.applyConfigured(mapOf("notifWindowTimeout" to "3000", "clock24h" to "true"))
        assertEquals(listOf("clock24h"), written.map { it.pref.id }, "the bad pin is skipped, the rest applied")
    }

    /** Only fw 4.39+ syncs the split text sizes; libpebble3's description doesn't say so. */
    @Test
    fun `the text size pref says which firmware it needs`() {
        val row = control.list().single().split('\t')
        assertEquals("systemTextSize", row[0])
        assertContains(row[7], "Text size for system menus")
        assertContains(row[7], "4.39")
    }

    /**
     * Firmware older than 4.41 rejects `dndNotificationBacklight` (not in its settings_blob_db whitelist).
     * A pin must not be re-applied on every connect to such a watch; it applies once the watch is updated.
     */
    @Test
    fun `a pin the watch's firmware is too old for is skipped on connect`() {
        val pins = mapOf("dndNotificationBacklight" to "false", "clock24h" to "true")
        firmware = fw("v4.40.0")
        control.applyConfigured(pins)
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h", "clock24h"), written.map { it.pref.id })

        written.clear()
        firmware = fw("v4.41.1")
        control.applyConfigured(pins)
        assertEquals(listOf("dndNotificationBacklight", "clock24h"), written.map { it.pref.id })
        assertEquals(false, written.first().value)
    }

    @Test
    fun `setting a pref the watch is too old for keeps it for later and says so`() {
        firmware = fw("v4.40.0")
        assertEquals(
            "ok:Set dndNotificationBacklight = false (needs PebbleOS 4.41 or later, the watch runs v4.40.0; " +
                "it syncs once the watch is updated)",
            control.setOne("dndNotificationBacklight", "off"),
        )
        assertEquals(listOf<Any?>(false), written.map { it.value })

        firmware = null
        assertEquals(
            "ok:Set dndNotificationBacklight = true (syncs to the watch on next connect)",
            control.setOne("dndNotificationBacklight", "on"),
        )
    }

    /** The firmware note comes once, whether or not the description names the firmware itself. */
    @Test
    fun `the quiet time notification backlight says 4_41 once`() {
        listed = listOf(WatchPreference(BoolWatchPref.QuietTimeNotificationBacklight, null))
        val row = control.list().single().split('\t')
        assertEquals(listOf("dndNotificationBacklight", "bool", "true", "true"), row.take(4))
        assertEquals(1, Regex("4\\.41").findAll(row[7]).count(), row[7])
    }

    /** The accent colour is a pick from a short list: the watch crashes on a colour outside it. */
    @Test
    fun `the accent colour takes only the colours the watch offers`() {
        listed = listOf(WatchPreference(ColorWatchPref.ThemeHighlightColor, null))
        val row = control.list().single().split('\t')
        assertEquals(listOf("themeHighlightColor", "enum", "Vivid Cerulean", "Vivid Cerulean"), row.take(4))
        assertContains(row[4], "|Cyan|")
        assertTrue("Melon" !in row[4].split('|'), row[4])
        assertEquals(
            "ok:Set themeHighlightColor = Cyan (syncs to the watch on next connect)",
            control.setOne("themeHighlightColor", "cyan"),
        )
        assertTrue(control.setOne("themeHighlightColor", "Vivid Cerulean").startsWith("ok:"))
        assertEquals(listOf<Any?>(TimelineColor.Cyan, TimelineColor.VividCerulean), written.map { it.value })
        val r = control.setOne("themeHighlightColor", "Melon")
        assertTrue(r.startsWith("error:"), r)
        assertEquals(2, written.size, "nothing more may reach the watch")
    }

    @Test
    fun `quick launch takes the firmware system actions by name`() {
        assertEquals("ok:Set qlUp = Backlight (syncs to the watch on next connect)", control.setOne("qlUp", "Backlight"))
        listOf("quiet time", "Motion-Backlight", "AirplaneMode", "timeline_past", "Timeline Future").forEach {
            assertTrue(control.setOne("qlDown", it).startsWith("ok:"), it)
        }
        assertEquals(
            listOf(
                SystemAppIDs.BACKLIGHT_UUID, SystemAppIDs.QUIET_TIME_TOGGLE_UUID, SystemAppIDs.MOTION_BACKLIGHT_UUID,
                SystemAppIDs.AIRPLANE_MODE_UUID, SystemAppIDs.TIMELINE_PAST_UUID, SystemAppIDs.TIMELINE_FUTURE_UUID,
            ).map { QuickLaunchSetting(true, it) },
            written.map { it.value },
        )
    }

    /** No locker entry backs a system action, so its UUID (e.g. pinned in stoandl.conf) must parse on its own. */
    @Test
    fun `a system action's uuid is accepted and shown by name`() {
        assertEquals(
            "ok:Set qlSelect = Quiet Time (syncs to the watch on next connect)",
            control.setOne("qlSelect", SystemAppIDs.QUIET_TIME_TOGGLE_UUID.toString()),
        )
    }

    @Test
    fun `apps, off and unknown names still behave as before`() {
        assertEquals("ok:Set qlUp = Music (syncs to the watch on next connect)", control.setOne("qlUp", "Music"))
        assertEquals("ok:Set qlUp = off (syncs to the watch on next connect)", control.setOne("qlUp", "off"))
        assertEquals(listOf(QuickLaunchSetting(true, musicUuid), QuickLaunchSetting(false, null)), written.map { it.value })
        val r = control.setOne("qlUp", "Timeline")
        assertTrue(r.startsWith("error:"), r)
        assertContains(r, "Quiet Time")
    }

    @Test
    fun `quick launch defaults list by name and the actions are offered`() {
        listed = listOf(
            WatchPreference(QuicklaunchWatchPref.QlBack, null),
            WatchPreference(QuicklaunchWatchPref.QlSingleClickDown, null),
            WatchPreference(QuicklaunchWatchPref.QlUp, QuickLaunchSetting(true, SystemAppIDs.AIRPLANE_MODE_UUID)),
        )
        val rows = control.list().map { it.split('\t') }
        assertEquals(listOf("qlUp", "qlBack", "qlSingleClickDown"), rows.map { it[0] }, "WatchPrefText's order")
        assertEquals(listOf("Airplane Mode", "Quiet Time", "Timeline Future"), rows.map { it[2] })
        assertEquals(listOf("off", "Quiet Time", "Timeline Future"), rows.map { it[3] })
        assertEquals(
            "off|Quiet Time|Backlight|Motion Backlight|Airplane Mode|Toggle Touch|Timeline Past|Timeline Future|" +
                "Clear Notifications|Nothing|<app name or uuid>",
            rows[0][4],
        )
    }

    private val touchUuid = SystemAppIDs.TOUCH_TOGGLE_UUID

    private fun connect(type: WatchType, tag: String) {
        watchType = type
        firmware = fw(tag)
    }

    private fun qlRow(): List<String> {
        listed = listOf(WatchPreference(QuicklaunchWatchPref.QlUp, QuickLaunchSetting(true, touchUuid)))
        return control.list().single().split('\t')
    }

    /** fw 4.39.0 `fw/apps/system/toggle/touch.h`; registered only under CONFIG_TOUCH (obelix, getafix). */
    @Test
    fun `toggle touch is offered with a note while no watch is connected`() {
        assertEquals(
            "ok:Set qlUp = Toggle Touch (syncs to the watch on next connect; touch watches only)",
            control.setOne("qlUp", "toggle-touch"),
        )
        assertEquals(listOf(QuickLaunchSetting(true, touchUuid)), written.map { it.value })
        val row = qlRow()
        assertEquals("Toggle Touch", row[2])
        assertContains(row[4], "|Toggle Touch|")
        assertEquals("Toggle Touch: touch watches only. Clear Notifications: PebbleOS 4.38 or later. " +
            "Nothing: PebbleOS 4.38 or later.", row[7])
    }

    @Test
    fun `a touch watch on 4_39 gets toggle touch without a note`() {
        connect(WatchType.EMERY, "v4.39.0")
        assertEquals("ok:Set qlSingleClickUp = Toggle Touch (syncs to the watch on next connect)",
            control.setOne("qlSingleClickUp", "Toggle Touch"))
        connect(WatchType.GABBRO, "v4.41.2")
        assertTrue(control.setOne("qlDown", touchUuid.toString()).startsWith("ok:"))
        assertEquals(listOf(touchUuid, touchUuid), written.map { (it.value as QuickLaunchSetting).uuid })
        val row = qlRow()
        assertContains(row[4], "|Toggle Touch|")
        assertEquals("", row[7])
    }

    /** libpebble3's shortcut list (SystemAppIDs.SYSTEM_SHORTCUTS) is the one table (plus Nothing, last): Clear Notifications comes
     *  from it, and before PebbleOS 4.38 (no such system app; before 4.40 a tap reboots) it is kept off. */
    @Test
    fun `clear notifications comes from libpebble3's list and needs 4_38`() {
        assertEquals(SystemAppIDs.SYSTEM_SHORTCUTS.keys.toList() + SystemAppIDs.QUICK_LAUNCH_NOTHING_UUID, QuickLaunchActions.all.map { it.uuid })
        assertEquals("Nothing", QuickLaunchActions.names.last())
        connect(WatchType.BASALT, "v4.37.0")
        assertEquals(
            "error:Clear Notifications needs PebbleOS 4.38 or later, the watch runs v4.37.0",
            control.setOne("qlUp", "clear-notifications"),
        )
        assertTrue(written.isEmpty(), "nothing may reach the watch")
        connect(WatchType.BASALT, "v4.38.0")
        assertEquals("ok:Set qlUp = Clear Notifications (syncs to the watch on next connect)",
            control.setOne("qlUp", "Clear Notifications"))
        assertEquals(listOf(QuickLaunchSetting(true, SystemAppIDs.CLEAR_NOTIFICATIONS_UUID)), written.map { it.value })
    }

    @Test
    fun `nothing is an action from 4_38 on and unassigned is off`() {
        connect(WatchType.BASALT, "v4.37.0")
        assertEquals("error:Nothing needs PebbleOS 4.38 or later, the watch runs v4.37.0", control.setOne("qlUp", "nothing"))
        assertTrue("Nothing" !in qlRow()[4].split('|'))
        control.applyConfigured(mapOf("qlUp" to "Nothing"))
        assertTrue(written.isEmpty(), "nothing may reach the watch")

        connect(WatchType.BASALT, "v4.38.0")
        assertEquals("ok:Set qlUp = Nothing (syncs to the watch on next connect)", control.setOne("qlUp", "nothing"))
        assertTrue(control.setOne("qlUp", "Unassigned").startsWith("ok:Set qlUp = off"))
        assertEquals(
            listOf(QuickLaunchSetting(true, SystemAppIDs.QUICK_LAUNCH_NOTHING_UUID), QuickLaunchSetting(false, null)),
            written.map { it.value },
        )
        listed = listOf(WatchPreference(QuicklaunchWatchPref.QlUp, QuickLaunchSetting(true, SystemAppIDs.QUICK_LAUNCH_NOTHING_UUID)))
        assertEquals("Nothing", control.list().single().split('\t')[2])
    }

    @Test
    fun `a watch without touch is neither offered nor given toggle touch`() {
        connect(WatchType.FLINT, "v4.41.2")
        val r = control.setOne("qlUp", "Toggle Touch")
        assertEquals("error:Toggle Touch is for touch watches only; the connected watch (flint) doesn't have it", r)
        assertTrue(written.isEmpty(), "nothing may reach the watch")
        val row = qlRow()
        assertEquals("Toggle Touch", row[2], "a value set for another watch still lists by name")
        assertEquals(
            "off|Quiet Time|Backlight|Motion Backlight|Airplane Mode|Timeline Past|Timeline Future|Clear Notifications|" +
                "Nothing|<app name or uuid>",
            row[4],
        )
        assertEquals("", row[7])
        assertTrue(control.setOne("qlUp", "off").startsWith("ok:"), "the button can still be cleared")
    }

    @Test
    fun `a touch watch older than 4_39 lacks toggle touch`() {
        connect(WatchType.EMERY, "v4.38.2")
        assertEquals(
            "error:Toggle Touch needs PebbleOS 4.39 or later, the watch runs v4.38.2",
            control.setOne("qlUp", "Toggle Touch"),
        )
        assertTrue(written.isEmpty())
        assertTrue("Toggle Touch" !in qlRow()[4].split('|'))
    }

    @Test
    fun `a toggle touch pin is skipped on a watch without it and applied on one with it`() {
        val pins = mapOf("qlUp" to "Toggle Touch", "qlDown" to "Backlight")
        connect(WatchType.FLINT, "v4.41.2")
        control.applyConfigured(pins)
        assertEquals(listOf("qlDown"), written.map { it.pref.id })

        written.clear()
        connect(WatchType.EMERY, "v4.41.2")
        control.applyConfigured(pins)
        assertEquals(listOf("qlUp", "qlDown"), written.map { it.pref.id })
        assertEquals(QuickLaunchSetting(true, touchUuid), written.first().value)
    }

    // ---- `language`: one-pack firmware only (the fork's gate; upstream b117d9a4 dropped the pref) -------------

    private val multiPack = setOf(ProtocolCapsFlag.SupportsMultipleLanguagePacks)

    private fun languageRows(): List<List<String>> {
        listed = listOf(WatchPreference(EnumWatchPref.Language, null), WatchPreference(BoolWatchPref.Clock24h, null))
        return control.list().map { it.split('\t') }
    }

    @Test
    fun `a one-pack watch is offered the language pref and switched to English`() {
        firmware = fw("v4.41.1")
        capabilities = emptySet()
        val row = languageRows().first { it[0] == "language" }
        assertEquals(listOf("language", "enum", "Custom (Language Pack)", "Custom (Language Pack)", "Custom (Language Pack)|English"), row.take(5))
        assertEquals("Choose Custom to use the installed language pack. Needs PebbleOS 4.28 or later.", row[7])
        assertEquals("Time, units & language", row[8])
        assertEquals(
            "ok:Set language = English (syncs to the watch on next connect)",
            control.setOne("language", "english"),
        )
        assertEquals(listOf<Any?>(EnumWatchPref.Language.options.last()), written.map { it.value })
        assertTrue(control.setOne("language", "Custom (Language Pack)").startsWith("ok:"), "and back")
    }

    @Test
    fun `a multi-pack watch is neither offered nor set the language pref`() {
        firmware = fw("v4.42.0")
        capabilities = multiPack
        assertEquals(listOf("clock24h"), languageRows().map { it[0] })
        assertEquals(
            "error:Not setting language: the watch keeps several language packs; switch with " +
                "'stoandl language use english' (or a pack)",
            control.setOne("language", "English"),
        )
        assertTrue(written.isEmpty(), "nothing may reach the watch")
    }

    @Test
    fun `with no watch known the language pref stays listed`() {
        assertEquals(listOf("clock24h", "language"), languageRows().map { it[0] })
    }

    @Test
    fun `a language pin applies on one-pack firmware from 4_28 only`() {
        val pins = mapOf("language" to "English", "clock24h" to "true")
        firmware = fw("v4.27.4")
        capabilities = emptySet()
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h"), written.map { it.pref.id }, "too old: the key isn't whitelisted yet")

        written.clear()
        firmware = fw("v4.28.0")
        control.applyConfigured(pins)
        assertEquals(listOf("language", "clock24h"), written.map { it.pref.id })

        written.clear()
        firmware = fw("v4.42.0")
        capabilities = multiPack
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h"), written.map { it.pref.id }, "multi-pack: the key holds a pack slot")
    }

    // ---- enum options newer than the firmware, codes newer than libpebble3 -----------------------------------

    private fun windRow(value: WindUnits? = null): List<String> {
        listed = listOf(WatchPreference(EnumWatchPref.WindSpeed, value))
        return control.list().single().split('\t')
    }

    /** v4.41 `prv_set_s_units_wind` resets the watch to Automatic for a code >= 3; UnitsWind has 5 from v4.42.0. */
    @Test
    fun `wind in m per s and knots is offered from 4_42`() {
        firmware = fw("v4.41.2")
        assertEquals("Automatic|km/h|mph", windRow()[4])
        assertEquals(
            "ok:Set unitsWind = knots (knots needs PebbleOS 4.42 or later, the watch runs v4.41.2; " +
                "it syncs once the watch is updated)",
            control.setOne("unitsWind", "knots"),
        )
        assertEquals(listOf<Any?>(WindUnits.Knots), written.map { it.value }, "kept for later, as a key too new")
        firmware = fw("v4.42.0")
        assertEquals("Automatic|km/h|mph|m/s|knots", windRow()[4])
        assertEquals("ok:Set unitsWind = m/s (syncs to the watch on next connect)", control.setOne("unitsWind", "m/s"))
        firmware = null
        assertEquals("Automatic|km/h|mph|m/s|knots", windRow()[4], "no watch known: every option")
    }

    /** Away, the reply judges the watch that `allowed` and `needsfw` do: the one last seen. */
    @Test
    fun `setting knots while the watch is away names the firmware it last ran`() {
        val away = WatchPrefsControl(
            fakeLibPebble(),
            resolveAppUuid = { null },
            appName = { null },
            lastKnownFirmware = { fw("v4.41.2") },
        )
        assertEquals(
            "ok:Set unitsWind = knots (knots needs PebbleOS 4.42 or later, the watch runs v4.41.2; " +
                "it syncs once the watch is updated)",
            away.setOne("unitsWind", "knots"),
        )
        assertEquals(
            "ok:Set speakerMuted = true (needs PebbleOS 4.48 or later, the watch runs v4.41.2; " +
                "it syncs once the watch is updated)",
            away.setOne("speakerMuted", "on"),
        )
    }

    @Test
    fun `a pinned knots waits for 4_42`() {
        val pins = mapOf("unitsWind" to "Knots", "clock24h" to "true")
        firmware = fw("v4.41.2")
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h"), written.map { it.pref.id })
        written.clear()
        firmware = fw("v4.42.0")
        control.applyConfigured(pins)
        assertEquals(listOf<Any?>(WindUnits.Knots, true), written.map { it.value })
    }

    /** The vibe scores 15 to 20 are VIBE_DEFs of v4.38.0. */
    @Test
    fun `the new vibe scores are offered from 4_38`() {
        listed = listOf(WatchPreference(EnumWatchPref.VibeScoreNotifications, null))
        firmware = fw("v4.37.0")
        val old = control.list().single().split('\t')[4].split('|')
        assertTrue("Heartbeat" !in old && "Mario" in old, old.toString())
        firmware = fw("v4.38.0")
        assertContains(control.list().single().split('\t')[4].split('|'), "Heartbeat")
    }

    /** A code the watch holds that libpebble3 has no option for reads as itself, not as the default. */
    @Test
    fun `an unknown code lists as itself and resets to the default`() {
        val unknown = UnknownWatchPrefEnum(7u)
        listed = listOf(WatchPreference(EnumWatchPref.WindSpeed, unknown))
        val row = control.list().single().split('\t')
        assertEquals(listOf("unitsWind", "enum", "Unknown (7)", "Automatic"), row.take(4))
        assertTrue("Unknown (7)" !in row[4].split('|'), row[4])

        assertEquals("ok:Set unitsWind = Unknown (7) (syncs to the watch on next connect)", control.setOne("unitsWind", "7"))
        assertEquals(listOf<Any?>(unknown), written.map { it.value }, "the code it holds round-trips")
        assertTrue(control.setOne("unitsWind", "8").startsWith("error:"), "any other code is refused")

        written.clear()
        pinned.clear()
        assertEquals("ok:Reset 1 watch settings to their defaults (syncs to the watch on next connect)", control.resetAll())
        assertEquals(listOf<Any?>(WindUnits.FromDistance), written.map { it.value })
        assertEquals(listOf("unitsWind" to "FromDistance"), pinned)
    }

    @Test
    fun `a pin of an unknown code is its number`() {
        listed = listOf(WatchPreference(EnumWatchPref.VibeScoreNotifications, UnknownWatchPrefEnum(21u)))
        assertEquals("ok:Set vibeScoreNotifications = Unknown (21) (syncs to the watch on next connect)",
            control.setOne("vibeScoreNotifications", " 21 "))
        assertEquals(listOf("vibeScoreNotifications" to "21"), pinned, "setOne pins the raw text it was given")
    }

    // ---- the `needsfw` flag: the same table as the description's "Needs PebbleOS" note ---------------------

    private fun flagsOn(tag: String): Map<String, String> {
        listed = listOf(
            WatchPreference(EnumWatchPref.DarkMode, null),
            WatchPreference(NumberWatchPref.SpeakerVolume, null),
            WatchPreference(BoolWatchPref.QuietTimeTouchBacklight, null),
            WatchPreference(NumberWatchPref.AmbientLightThreshold, null),
        )
        firmware = fw(tag)
        return control.list().map { it.split('\t') }.associate { it[0] to it[5] }
    }

    @Test
    fun `a pref the watch's firmware is too old for is flagged needsfw`() {
        assertEquals(
            mapOf("darkMode" to "needsfw", "speakerVolume" to "needsfw", "dndTouchBacklight" to "", "lightAmbientThreshold" to "debug"),
            flagsOn("v4.47.3"),
        )
        assertTrue(flagsOn("v4.48.0").filterKeys { it != "lightAmbientThreshold" }.values.all { it.isEmpty() })
    }

    // ---- the night-backlight times (type time; weather.backlight_sun_times owns them) ---------------------------

    @Test
    fun `the night-backlight times list as a time and take HH_MM or minutes`() {
        listed = listOf(WatchPreference(NumberWatchPref.BacklightColorSunriseMinute, null))
        val row = control.list().single().split('\t')
        assertEquals(listOf("lightColorSunriseMinute", "time", "06:00", "06:00", "HH:MM"), row.take(5))
        assertEquals("ok:Set lightColorSunriseMinute = 07:30 (syncs to the watch on next connect)",
            control.setOne("lightColorSunriseMinute", "7:30"))
        assertEquals("ok:Set lightColorSunriseMinute = 07:30 (syncs to the watch on next connect)",
            control.setOne("lightColorSunriseMinute", "450"))
        assertEquals(listOf<Any?>(450L, 450L), written.map { it.value })
        assertContains(control.setOne("lightColorSunriseMinute", "24:00"), "is not a time")
        assertContains(control.setOne("lightColorSunriseMinute", "1440"), "0..1439")
        assertEquals(2, written.size, "nothing invalid reaches the watch")
    }

    @Test
    fun `while weather sets the night-backlight times their pins are skipped`() {
        val pins = mapOf("lightColorSunsetMinute" to "20:15", "clock24h" to "true")
        sunFromWeather = true
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h"), written.map { it.pref.id })
        written.clear()
        sunFromWeather = false
        control.applyConfigured(pins)
        assertEquals(listOf<Any?>(1215L, true), written.map { it.value })
    }

    @Test
    fun `the night-backlight times weather sets list as fromweather, the rest of the list as before`() {
        listed = listOf(
            WatchPreference(BoolWatchPref.BacklightColorDayNightEnabled, true),
            WatchPreference(NumberWatchPref.BacklightColorSunriseMinute, null),
            WatchPreference(NumberWatchPref.BacklightColorSunsetMinute, null),
        )
        fun flags() = control.list().associate { it.split('\t').let { r -> r[0] to r[5] } }
        sunFromWeather = true
        assertEquals(mapOf("lightColorDayNightEnabled" to "", "lightColorSunriseMinute" to "fromweather",
            "lightColorSunsetMinute" to "fromweather"), flags(), "judged by the watch's prefs, as the pins are")
        sunFromWeather = false
        assertEquals(setOf(""), flags().values.toSet(), "the user's while weather doesn't set them")
    }

    /** Dark Mode follows the desktop (appearance.follow_desktop): one owner, so its pin is skipped and the row
     *  flagged; the schedule keeps no flag of its own (its `requires` on Dark Mode locks it). */
    @Test
    fun `while Dark Mode follows the desktop its pin is skipped and the row lists as fromdesktop`() {
        firmware = fw("v4.48.3")
        val pins = mapOf("darkMode" to "Scheduled", "darkModeSchedule" to "21:00-06:30")
        followDesktop = true
        control.applyConfigured(pins)
        assertEquals(listOf("darkModeSchedule"), written.map { it.pref.id })
        listed = listOf(
            WatchPreference(EnumWatchPref.DarkMode, null),
            WatchPreference(ScheduleWatchPref.DarkModeSchedule, null),
        )
        fun flags() = control.list().associate { it.split('\t').let { r -> r[0] to r[5] } }
        assertEquals(mapOf("darkMode" to "fromdesktop", "darkModeSchedule" to ""), flags())

        written.clear()
        followDesktop = false
        control.applyConfigured(pins)
        assertEquals(listOf("darkMode", "darkModeSchedule"), written.map { it.pref.id })
        assertEquals(setOf(""), flags().values.toSet())
    }

    // ---- PebbleOS 4.48: the daily activity summary time (type time, never weather's) and the bigger status bars ----

    @Test
    fun `the activity summary time lists as a time and is never weather's`() {
        firmware = fw("v4.48.0")
        listed = listOf(
            WatchPreference(BoolWatchPref.BacklightColorDayNightEnabled, true),
            WatchPreference(NumberWatchPref.ActivitySummaryMinute, null),
        )
        val row = control.list().single { it.startsWith("activitySummaryMinute\t") }.split('\t')
        assertEquals(listOf("activitySummaryMinute", "time", "20:30", "20:30", "HH:MM", ""), row.take(6))
        assertContains(row[9], "activity insights", message = "its own help, not the sun times' weather one")
        assertEquals("ok:Set activitySummaryMinute = 21:15 (syncs to the watch on next connect)",
            control.setOne("activitySummaryMinute", "21:15"))
        assertEquals(listOf<Any?>(1275L), written.map { it.value })

        written.clear()
        sunFromWeather = true
        assertEquals("", control.list().single { it.startsWith("activitySummaryMinute\t") }.split('\t')[5])
        control.applyConfigured(mapOf("activitySummaryMinute" to "21:15", "lightColorSunsetMinute" to "20:15"))
        assertEquals(listOf("activitySummaryMinute"), written.map { it.pref.id }, "only the sun times wait for weather")
        assertEquals(listOf<Any?>(1275L), written.map { it.value })
    }

    @Test
    fun `the activity summary time needs 4_48`() {
        firmware = fw("v4.47.3")
        listed = listOf(WatchPreference(NumberWatchPref.ActivitySummaryMinute, null))
        assertEquals("needsfw", control.list().single().split('\t')[5])
    }

    @Test
    fun `the bigger status bars of 4_48 are offered and set`() {
        firmware = fw("v4.48.0")
        listed = listOf(WatchPreference(EnumWatchPref.NotificationStatusBar, null))
        val row = control.list().single().split('\t')
        assertEquals("Default|Bold|Big & Bold|Bigger & Bolder|Huge", row[4])
        assertEquals("Size of the clock at the top of a notification. Needs PebbleOS 4.48 or later.", row[7])
        assertTrue(control.setOne("notifStatusBarStyle", "Huge").startsWith("ok:"))
        assertEquals(listOf<Any?>(4u.toUByte()), written.map { (it.value as WatchPrefEnum).code })
    }

    // ---- Quiet Time schedule slots (PebbleOS 4.42; the fork's QuietTimeSlotWatchPref and retiredFrom) -------------

    private fun quietTimeRows(): List<List<String>> {
        listed = listOf(
            WatchPreference(BoolWatchPref.QuietTimeWeekdayScheduleEnabled, null),
            WatchPreference(ScheduleWatchPref.QuietTimeWeekdaySchedule, null),
            WatchPreference(QuietTimeSlotWatchPref.QuietTimeSlot0, QuietTimeSlot.parse("weekdays 22:00-07:00", null)),
            WatchPreference(QuietTimeSlotWatchPref.QuietTimeSlot1, null),
        )
        return control.list().map { it.split('\t') }
    }

    @Test
    fun `a schedule slot reads, sets and pins in its text form`() {
        firmware = fw("v4.42.0")
        val rows = quietTimeRows()
        assertEquals(listOf("qtSchedule0", "qtSchedule1"), rows.map { it[0] }, "the legacy rows are gone on slot firmware")
        assertEquals(
            listOf("qtSchedule0", "quietslot", "weekdays 22:00-07:00", "none",
                "none|[off ]<every day|weekdays|weekends|Mon,Tue,…> HH:MM-HH:MM", "", "Schedule 1"),
            rows[0].take(7),
        )
        assertEquals("none", rows[1][2])
        assertEquals(
            "ok:Set qtSchedule1 = Mon,Wed 22:00-07:00 (syncs to the watch on next connect)",
            control.setOne("qtSchedule1", "Mon,Wed 22:00-07:00"),
        )
        val set = written.single().value as QuietTimeSlot
        assertEquals(QuietTimeSlot.KIND_CUSTOM, set.kind)
        assertEquals(0x0A, set.days, "Sunday is bit 0")
        assertEquals("ok:Set qtSchedule1 = none (syncs to the watch on next connect)", control.setOne("qtSchedule1", "none"))
        assertEquals(QuietTimeSlot.UNUSED, written.last().value)
        assertEquals(listOf("qtSchedule1" to "Mon,Wed 22:00-07:00", "qtSchedule1" to "none"), pinned)
        assertEquals(
            "ok:Set qtSchedule1 = off weekends 09:00-10:00 (syncs to the watch on next connect)",
            control.setOne("qtSchedule1", "OFF weekends 9:00-10:00"),
        )
    }

    @Test
    fun `a schedule the watch wouldn't take is refused with the grammar`() {
        listed = listOf(WatchPreference(QuietTimeSlotWatchPref.QuietTimeSlot2, null))
        val r = control.setOne("qtSchedule2", "Funday 22:00-07:00")
        assertTrue(r.startsWith("error:'Funday 22:00-07:00' is not a Quiet Time schedule for qtSchedule2; use none or"), r)
        assertTrue(control.setOne("qtSchedule2", "weekdays 22:00").startsWith("error:"))
        assertTrue(written.isEmpty(), "nothing may reach the watch")
    }

    @Test
    fun `a migrated slot keeps its rule while its days stay`() {
        val migrated = QuietTimeSlot(true, true, QuietTimeSlot.KIND_WEEKDAYS, 0, QuietTimeSchedule(0, 0, 6, 0), legacy = true)
        listed = listOf(WatchPreference(QuietTimeSlotWatchPref.QuietTimeSlot0, migrated))
        control.setOne("qtSchedule0", "weekdays 23:00-06:00")
        assertEquals(true, (written.last().value as QuietTimeSlot).legacy)
        control.setOne("qtSchedule0", "Mon,Tue 23:00-06:00")
        assertEquals(false, (written.last().value as QuietTimeSlot).legacy)
    }

    @Test
    fun `on slot firmware the legacy schedule keys are neither listed, set nor applied`() {
        firmware = fw("v4.42.0")
        assertEquals(
            "error:Not setting dndWeekdaySchedule: this watch has Quiet Time schedules (PebbleOS 4.42 or later); " +
                "use qtSchedule0 to qtSchedule4",
            control.setOne("dndWeekdaySchedule", "22:00-07:00"),
        )
        val pins = mapOf("dndWeekdayScheduleEnabled" to "true", "clock24h" to "true")
        control.applyConfigured(pins)
        assertEquals(listOf("clock24h"), written.map { it.pref.id })

        written.clear()
        firmware = fw("v4.41.2")
        control.applyConfigured(pins)
        assertEquals(listOf("dndWeekdayScheduleEnabled", "clock24h"), written.map { it.pref.id })
        assertEquals(
            listOf("dndWeekdayScheduleEnabled", "dndWeekdaySchedule", "qtSchedule0", "qtSchedule1"),
            quietTimeRows().map { it[0] },
            "older firmware keeps the legacy rows; the slots wait for 4.42",
        )
        assertEquals("needsfw", quietTimeRows().first { it[0] == "qtSchedule0" }[5])
    }

    // ---- the backlight preset of PebbleOS 4.48 (3af373d83) sets the keys it bundles --------------------------

    private val presetPins = mapOf("lightPreset" to "Standard", "lightIntensity" to "High")

    @Test
    fun `on 4_48 a preset other than Advanced leaves its keys' pins alone`() {
        firmware = fw("v4.48.0")
        control.applyConfigured(presetPins)
        control.applyConfigured(presetPins)
        assertEquals(listOf("lightPreset", "lightPreset"), written.map { it.pref.id })
    }

    @Test
    fun `before 4_48 the preset is only stored, so both pins apply`() {
        firmware = fw("v4.47.3")
        control.applyConfigured(presetPins)
        assertEquals(listOf("lightPreset", "lightIntensity"), written.map { it.pref.id })
    }

    @Test
    fun `under Advanced the bundled pins apply`() {
        firmware = fw("v4.48.0")
        control.applyConfigured(presetPins + ("lightPreset" to "Advanced"))
        assertEquals(listOf("lightPreset", "lightIntensity"), written.map { it.pref.id })
    }

    @Test
    fun `without a preset pin the preset the watch shows decides`() {
        connect(WatchType.EMERY, "v4.48.3")
        listed = listOf(WatchPreference(EnumWatchPref.BacklightPreset, BacklightPresetMode.Standard))
        control.applyConfigured(mapOf("lightMotion" to "false", "clock24h" to "true"))
        assertEquals(listOf("clock24h"), written.map { it.pref.id }, "a watch on its defaults shows Standard")

        written.clear()
        listed = listOf(WatchPreference(EnumWatchPref.BacklightPreset, BacklightPresetMode.Advanced))
        control.applyConfigured(mapOf("lightMotion" to "false"))
        assertEquals(listOf("lightMotion"), written.map { it.pref.id })
    }

    @Test
    fun `a watch whose keys left its stored preset shows Advanced, and the bundled pins apply`() {
        // Carried over from 4.47: the stored preset is still Standard, the brightness is not Standard's.
        connect(WatchType.EMERY, "v4.48.3")
        listed = listOf(
            WatchPreference(EnumWatchPref.BacklightPreset, BacklightPresetMode.Standard),
            WatchPreference(EnumWatchPref.BacklightIntensity, BacklightIntensityLevel.Blinding),
        )
        control.applyConfigured(mapOf("lightIntensity" to "Blinding", "lightEnabled" to "false"))
        assertEquals(listOf("lightIntensity", "lightEnabled"), written.map { it.pref.id })
        assertEquals("Advanced", control.list().first { it.startsWith("lightPreset\t") }.split('\t')[2])
    }

    @Test
    fun `the preset the watch shows follows the firmware's table`() {
        fun shown(type: WatchType?, vararg values: WatchPreference<*>) = WatchPrefsControl.shownPreset(
            { pref -> values.firstOrNull { it.pref == pref }?.value }, type,
        )
        val standard = WatchPreference(EnumWatchPref.BacklightPreset, BacklightPresetMode.Standard)
        assertEquals(BacklightPresetMode.Standard, shown(WatchType.EMERY))
        assertEquals(BacklightPresetMode.Standard, shown(WatchType.EMERY, standard))
        // Standard's brightness is the board's: 25 % (Medium) on the Round 2, 50 % (High) elsewhere.
        val medium = WatchPreference(EnumWatchPref.BacklightIntensity, BacklightIntensityLevel.Medium)
        assertEquals(BacklightPresetMode.Standard, shown(WatchType.GABBRO, standard, medium))
        assertEquals(BacklightPresetMode.Advanced, shown(WatchType.EMERY, standard, medium))
        // A backlight turned off is Advanced under any preset.
        assertEquals(BacklightPresetMode.Advanced, shown(WatchType.EMERY, standard, WatchPreference(BoolWatchPref.Backlight, false)))
        // Max Brightness with its own settings; the Pebble 2 Duo has no Dynamic Backlight to compare.
        val max = listOf(
            WatchPreference(EnumWatchPref.BacklightPreset, BacklightPresetMode.MaxBrightness),
            WatchPreference(EnumWatchPref.BacklightIntensity, BacklightIntensityLevel.Blinding),
            WatchPreference(NumberWatchPref.BacklightTimeoutMs, 5000L),
        ).toTypedArray()
        assertEquals(BacklightPresetMode.Advanced, shown(WatchType.EMERY, *max), "its Dynamic Backlight is still Standard")
        assertEquals(BacklightPresetMode.MaxBrightness, shown(WatchType.FLINT, *max))
        assertEquals(
            BacklightPresetMode.MaxBrightness,
            shown(WatchType.EMERY, *max, WatchPreference(EnumWatchPref.DynamicBacklightMode, BacklightDynamicMode.Off)),
        )
    }

    @Test
    fun `a backlight-off pin belongs to a preset on 4_48, a backlight-on one doesn't`() {
        firmware = fw("v4.48.0")
        control.applyConfigured(mapOf("lightPreset" to "Standard", "lightEnabled" to "false"))
        assertEquals(listOf("lightPreset"), written.map { it.pref.id })

        written.clear()
        control.applyConfigured(mapOf("lightPreset" to "Standard", "lightEnabled" to "true"))
        assertEquals(listOf("lightPreset", "lightEnabled"), written.map { it.pref.id })
    }

    @Test
    fun `the motion and tap backlight require Advanced`() {
        assertEquals("lightPreset=Advanced", WatchPrefText.requires(BoolWatchPref.BacklightMotion))
        assertEquals("lightPreset=Advanced", WatchPrefText.requires(EnumWatchPref.BacklightTouch))
    }

    // ---- the boards a pref is read on (the fork's `boards`) ------------------------------------------------

    private val boardGated = listOf(
        WatchPreference(EnumWatchPref.LegacyAppDisplay, null),
        WatchPreference(BoolWatchPref.TouchEnabled, null),
        WatchPreference(BoolWatchPref.TouchNavigationMenu, null),
        WatchPreference(EnumWatchPref.BacklightTouch, null),
        WatchPreference(BoolWatchPref.QuietTimeTouchBacklight, null),
        WatchPreference(ColorWatchPref.ThemeHighlightColor, null),
        WatchPreference(EnumWatchPref.TimelineQuickViewUnsupportedFaces, null),
        WatchPreference(BoolWatchPref.Clock24h, null),
    )

    @Test
    fun `a Pebble 2 Duo lists no app scaling, touch, accent or watchface-fit rows`() {
        listed = boardGated
        connect(WatchType.FLINT, "v4.48.0")
        assertEquals(listOf("clock24h"), control.list().map { it.substringBefore('\t') })

        // The Round 2 scales apps but has no Timeline Quick View fit (TIMELINE_PEEK_WATCHFACE_FIT_SUPPORTED).
        connect(WatchType.GABBRO, "v4.48.0")
        assertEquals(boardGated.size - 1, control.list().size)
        assertTrue(control.list().none { it.startsWith("timelineQuickViewWatchfaceFit\t") })

        connect(WatchType.EMERY, "v4.48.0")
        assertEquals(boardGated.size, control.list().size)
        watchType = null
        firmware = null
        assertEquals(boardGated.size, control.list().size, "every row while no watch is known")
    }

    @Test
    fun `a pref the board has no use for is refused and its pin skipped`() {
        connect(WatchType.FLINT, "v4.48.0")
        assertEquals("error:Not setting touchEnabled: a flint watch has no such setting", control.setOne("touchEnabled", "off"))
        assertTrue(control.setOne("themeHighlightColor", "Cyan").startsWith("error:"))
        assertTrue(control.setOne("timelineQuickViewWatchfaceFit", "Shift Up").startsWith("error:"))
        control.applyConfigured(mapOf("legacyAppRenderMode" to "Centered", "lightDynamicMode" to "Off", "clock24h" to "true"))
        assertEquals(listOf("clock24h"), written.map { it.pref.id })

        connect(WatchType.EMERY, "v4.48.0")
        control.applyConfigured(mapOf("legacyAppRenderMode" to "Centered"))
        assertEquals(listOf("clock24h", "legacyAppRenderMode"), written.map { it.pref.id })
    }

    private fun fw(tag: String) = FirmwareVersion.from(
        tag = tag,
        isRecovery = false,
        gitHash = "",
        timestamp = Instant.DISTANT_PAST,
        isDualSlot = false,
        isSlot0 = false,
    )!!

    private fun fakeLibPebble(): LibPebble =
        Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
            when (method.name) {
                "setWatchPref" -> written.add(args!![0] as WatchPreference<*>).let { null }
                "getWatchPrefs" -> flowOf(listed)
                "toString" -> "fake LibPebble"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("LibPebble.${method.name}")
            }
        } as LibPebble
}
