package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.database.entity.WatchPref

/**
 * stoandl's text on top of libpebble3's watch prefs, for `ListWatchPrefs` (columns 7–10): the one-sentence
 * description, the section each pref is shown under, a longer help text, and when a pref only matters while
 * another has some value.
 *
 * libpebble3's names stay as they are: they match the watch's own Settings menu. Only two are overridden,
 * where two prefs would read the same in one list, and the fork's Quiet Time schedules read "Schedule 1" to
 * "Schedule 5" in their section. The descriptions are stoandl's since libpebble3 dropped
 * `WatchPref.description` (upstream 76fc8f4a moved them into its app's string resources): upstream's
 * English `watch_pref_*_desc` texts, upstream's former `language` text, plus the fork's own for prefs upstream
 * never described and one for the schedules. A pref this table doesn't know yet (a newer libpebble3) lands in [OTHER]; a diagnostic
 * one in [ADVANCED], which the GUI collapses.
 */
internal object WatchPrefText {
    const val ADVANCED = "Advanced"
    const val OTHER = "Other"

    /** Section titles in display order. */
    val SECTIONS = listOf(
        "Quick launch", "Backlight & display", "Theme", "Notifications & timeline", "Quiet Time", "Vibration",
        "Speaker", "Music", "Time, units & language", "Health", "Motion & menus", ADVANCED, OTHER,
    )

    /** PebbleOS 4.42's five Quiet Time schedules (libpebble3's `QuietTimeSlotWatchPref`), before the
     *  tables that name them. */
    private val QUIET_TIME_SLOTS = Array(5) { "qtSchedule$it" }

    private val sectionOf: Map<String, String> = buildMap {
        fun section(title: String, vararg ids: String) = ids.forEach { put(it, title) }
        section("Quick launch", "qlUp", "qlDown", "qlSelect", "qlBack", "qlComboBackUp", "qlComboUpDown",
            "qlSingleClickUp", "qlSingleClickDown")
        section("Backlight & display", "lightEnabled", "lightPreset", "lightIntensity", "lightDynamicMode",
            "lightAmbientSensorEnabled", "lightTimeoutMs", "lightMotion", "lightTouch", "lightColor",
            "lightColorDayNightEnabled", "lightColorNight", "lightColorSunriseMinute", "lightColorSunsetMinute",
            "systemTextSize", "displayOrientationLeftHanded", "touchEnabled", "touchNavMenuEnabled",
            "legacyAppRenderMode")
        section("Theme", "darkMode", "darkModeSchedule", "themeHighlightColor")
        section("Notifications & timeline", "mask", "notifWindowTimeout", "notifVibeDelay", "notifBacklight",
            "notifDesignStyle", "notifTextSize", "notifRespectPhoneSilence", "notifDismissalSync",
            "notifGroupingRange", "notifStatusBarStyle", "timelineQuickViewEnabled",
            "timelineQuickViewBeforeTimeMin", "timelineQuickViewWatchfaceFit")
        section("Quiet Time", "dndManuallyEnabled", "dndSmartEnabled", "dndWeekdayScheduleEnabled",
            "dndWeekdaySchedule", "dndWeekendScheduleEnabled", "dndWeekendSchedule", *QUIET_TIME_SLOTS, "dndInterruptionsMask",
            "dndShowNotifications", "dndMotionBacklight", "dndTouchBacklight", "dndNotificationBacklight",
            "dndAutoDismiss", "dndMuteSpeaker")
        section("Vibration", "vibeIntensity", "vibeScoreNotifications", "vibeScoreIncomingCalls", "vibeScoreAlarms",
            "vibeScoreHourly", "vibeScoreOnDisconnect")
        section("Speaker", "speakerMuted", "speakerVolume")
        section("Music", "musicShowVolumeControls", "musicShowProgressBar", "musicShowAlbumArt")
        section("Time, units & language", "clock24h", "timezoneSource", "unitsWind", "unitsTemperature", "language")
        section("Health", "activityInsightsStyle", "activitySummaryMinute")
        section("Motion & menus", "stationaryMode", "menuScrollWrapAround", "menuScrollVibeBehavior")
    }

    private const val TEXT_SIZE_HELP = "On older firmware change it on the watch; Extra Large can only be set there."
    private val QUICK_LAUNCH_HOLDS = setOf("qlUp", "qlDown", "qlSelect", "qlBack")
    private val QUICK_LAUNCH_CHOICE = "Choose an app, a system action (${QuickLaunchActions.names.joinToString(", ")}) "
    private const val QUICK_LAUNCH_LEFT_OUT = "Actions the connected watch can't run are left out."
    private val QUICK_LAUNCH_HOLD_HELP = QUICK_LAUNCH_CHOICE + "or Off. Off leaves the button unassigned: holding it " +
        "opens the watch's Quick Launch setup. Choose Nothing (PebbleOS 4.38 or later) for a button that does nothing. " +
        QUICK_LAUNCH_LEFT_OUT
    private val QUICK_LAUNCH_TAP_HELP = QUICK_LAUNCH_CHOICE + "or Off, which does nothing. " + QUICK_LAUNCH_LEFT_OUT
    private const val DIAGNOSTIC_HELP = "Diagnostic setting."
    /** The night-backlight times, which weather sync can set from the forecast (`weather.backlight_sun_times`). */
    val SUN_TIMES = setOf("lightColorSunriseMinute", "lightColorSunsetMinute")
    /** The number prefs that are a minute of the day, listed as type `time` (`HH:MM`): [SUN_TIMES] and PebbleOS
     *  4.48's daily activity summary time. */
    val TIME_OF_DAY = SUN_TIMES + "activitySummaryMinute"
    private const val SUN_TIMES_HELP =
        "With Weather → Night backlight follows the sun on, stoandl sets this from the forecast."
    private const val QUIET_TIME_SLOT_HELP = "A period past midnight belongs to the day it starts: a Wednesday " +
        "22:00-07:00 schedule covers Thursday 02:00. Schedules carried over from older firmware keep the old rule " +
        "until their days change."

    private val helpOf: Map<String, String> = buildMap {
        sectionOf.filterValues { it == "Quick launch" }.keys.forEach {
            put(it, if (it in QUICK_LAUNCH_HOLDS) QUICK_LAUNCH_HOLD_HELP else QUICK_LAUNCH_TAP_HELP)
        }
        put("lightTouch", "Double Tap avoids lighting up by accident.")
        put("lightPreset", "Before PebbleOS 4.48 a preset picked here is only stored: the watch keeps its own " +
            "backlight settings (and shows Advanced unless they already match). From 4.48 it applies at once, and a " +
            "pinned preset resets wrist backlight changes on every connect.")
        put("systemTextSize", TEXT_SIZE_HELP)
        put("notifTextSize", TEXT_SIZE_HELP)
        put("mask", "Which alerts the watch shows and vibrates for. stoandl still sends everything; the watch filters.")
        put("notifVibeDelay", "Off vibrates immediately, during the animation.")
        put("dndManuallyEnabled", "Mirror Do Not Disturb (Notifications) can switch this with your desktop.")
        put("dndWeekdaySchedule", "An end before the start runs overnight (22:00-07:00).")
        put("dndWeekendSchedule", "An end before the start runs overnight (22:00-07:00).")
        QUIET_TIME_SLOTS.forEach { put(it, QUIET_TIME_SLOT_HELP) }
        put("dndInterruptionsMask", "Disconnect during Quiet Time (Connection & power) only works when nothing " +
            "is let through.")
        put("vibeScoreNotifications", "Single apps can have their own pattern on the Alerts tab.")
        put("musicShowAlbumArt", "Uses the cover stoandl sends from your player.")
        put("stationaryMode", "Before PebbleOS 4.43, turning this off from stoandl doesn't reach the watch until it is " +
            "toggled on the watch, the charger is plugged or the watch restarts.")
        put("timezoneSource", "stoandl updates the watch when this device's time zone changes.")
        put("language", "Install packs under Firmware & language or on the Watch tab.")
        put("notifRespectPhoneSilence", "While this device is in Do Not Disturb, notifications go to the watch's " +
            "history without popup, vibration or backlight; urgent ones still alert. Calls ring only for Ring " +
            "during Do Not Disturb (Notifications).")
        put("notifDismissalSync", "With Clear dismissed notifications (Notifications > On the watch) on, what you " +
            "close on this device leaves the watch's history too. Also hides what you dismissed or replied to on " +
            "the wrist. A notification re-sent after you dismissed it isn't shown again.")
        put("notifGroupingRange", "Never, the watch's default, groups nothing. An extension can name the " +
            "conversation to group by (the Matrix extension: a group room); otherwise the title groups.")
        SUN_TIMES.forEach { put(it, SUN_TIMES_HELP) }
        put("darkMode", "With Follow desktop appearance on, stoandl sets this from this device's light/dark style.")
        // The description (upstream's) says what Automatic means.
        put("unitsTemperature", "stoandl fetches weather in this unit.")
        put("activitySummaryMinute", "The watch adds it only while activity insights are on " +
            "(stoandl health profile set activity_insights on).")
        put("motionSensitivity", DIAGNOSTIC_HELP)
        put("lightAmbientThreshold", DIAGNOSTIC_HELP)
    }

    /** id → (the pref it depends on, the values that make it matter, in `ListWatchPrefs`' `current` spelling). */
    private val requiresOf: Map<String, Pair<String, List<String>>> = buildMap {
        // The backlight preset sets these together; they are the user's only under Advanced.
        listOf("lightIntensity", "lightDynamicMode", "lightAmbientSensorEnabled", "lightTimeoutMs", "lightMotion", "lightTouch")
            .forEach { put(it, "lightPreset" to listOf("Advanced")) }
        put("timelineQuickViewBeforeTimeMin", "timelineQuickViewEnabled" to listOf("true"))
        put("dndWeekdaySchedule", "dndWeekdayScheduleEnabled" to listOf("true"))
        put("dndWeekendSchedule", "dndWeekendScheduleEnabled" to listOf("true"))
        listOf("lightColorNight", "lightColorSunriseMinute", "lightColorSunsetMinute")
            .forEach { put(it, "lightColorDayNightEnabled" to listOf("true")) }
        put("darkModeSchedule", "darkMode" to listOf("Schedule"))
        put("touchNavMenuEnabled", "touchEnabled" to listOf("true"))
    }

    /**
     * id → the one-sentence description `ListWatchPrefs` shows (column 8, before the firmware note). Upstream's
     * `watch_pref_*_desc` English strings (pebble/composeResources/values/strings.xml at de47e36f), except
     * where noted; prefs upstream describes nowhere have none.
     */
    private val descriptionOf: Map<String, String> = mapOf(
        "timezoneSource" to "Manually configure a time zone on the watch (instead of automatically using the time zone of the phone)",
        "stationaryMode" to "Watch will disable bluetooth when not in use (i.e. no movement is detected), to save power",
        "displayOrientationLeftHanded" to "Button functions are reversed",
        "lightAmbientSensorEnabled" to "Only enable backlight when in a dark environment (using light sensor)",
        "lightMotion" to "Turn on backlight by flicking wrist",
        "lightColorDayNightEnabled" to "Use a different backlight color between sunset and sunrise (color-backlight watches only)",
        "timelineQuickViewEnabled" to "Show upcoming events below watchface",
        "timelineQuickViewWatchfaceFit" to "How the Quick View peek is drawn on watchfaces that don't support it (supported watch models only)",
        "dndManuallyEnabled" to "Notifications are muted (and will stay on-screen without a timeout) when in quiet time",
        "dndSmartEnabled" to "Automatically enable Quiet Time during calendar events",
        "dndWeekdayScheduleEnabled" to "Automatically enable Quiet Time during the scheduled hours, Monday to Friday",
        "dndWeekendScheduleEnabled" to "Automatically enable Quiet Time during the scheduled hours, Saturday and Sunday",
        // stoandl's own: upstream has no schedule slots.
        *QUIET_TIME_SLOTS.map { it to "Quiet Time on these days and hours" }.toTypedArray(),
        "notifVibeDelay" to "Delay notification vibration until the notification is visible (after animations)",
        "notifBacklight" to "Turn on the backlight when a notification arrives",
        // Upstream's, for this device; its second sentence (Android's call filter) is call.dnd_allow, in the help.
        "notifRespectPhoneSilence" to "Notifications silenced by this device's Do Not Disturb / Focus are delivered quietly (no popup, vibration or backlight)",
        "notifDismissalSync" to "Notifications dismissed or acted on are removed from the watch's notification history completely (otherwise they are just removed if visible in the notification popup)",
        "notifWindowTimeout" to "Notifications time out (disappear) after this period (unless Quiet Time is enabled)",
        "notifGroupingRange" to "Group notifications from the same sender received within this time",
        "menuScrollWrapAround" to "Up button will go to the bottom of menus",
        "dndMotionBacklight" to "Enable motion backlight during Quiet Time",
        "dndTouchBacklight" to "Enable touch backlight during Quiet Time",
        "dndNotificationBacklight" to "Turn on the backlight for notifications during Quiet Time",
        "dndAutoDismiss" to "When notifications are shown in Quiet Time, automatically dismiss them instead of leaving them on-screen",
        "dndMuteSpeaker" to "Mute the speaker during Quiet Time",
        "lightPreset" to "Bundles the ambient sensor, dynamic backlight, brightness and timeout into one mode. Choose Advanced to configure them individually.",
        "lightIntensity" to "Maximum backlight brightness when on",
        "lightDynamicMode" to "Automatically adjust backlight brightness to match your environment (using light sensor). Dimmer modes stay dimmer in bright light.",
        "lightTouch" to "Turn on backlight when tapping the screen",
        "touchEnabled" to "Enable the touchscreen",
        "touchNavMenuEnabled" to "Navigate system menus by touch",
        "unitsWind" to "Automatic follows the Imperial Units setting.",
        "unitsTemperature" to "Automatic follows the Imperial Units setting.",
        "lightColor" to "LED color used when the backlight is on, unless over-ridden by an app (color-backlight watches only)",
        "lightColorNight" to "LED color used at night when \"Change Backlight Color at Night\" is on",
        "activityInsightsStyle" to "Wording of sleep insights for nights outside 7 to 9 hours",
        // The fork's own (8181523b, e16e1327): upstream has no description for these.
        "systemTextSize" to "Text size for system menus and the launcher",
        "notifTextSize" to "Text size for notifications",
        "lightAmbientThreshold" to "Controls how low ambient light needs to be to enable backlight (if using Ambient Light Sensor)",
        // The fork's own: upstream (5a9faee6) has no description for them.
        "activitySummaryMinute" to "When the watch adds the day's activity summary to the timeline",
        "notifStatusBarStyle" to "Size of the clock at the top of a notification",
        // Upstream's own text (b8b9341b) from before b117d9a4 dropped the pref; the fork keeps it for one-pack firmware.
        "language" to "Choose Custom to use the installed language pack.",
    )

    /** Names that would otherwise read the same in one list ("Text Size" twice). */
    private val nameOf = mapOf(
        "systemTextSize" to "Menu Text Size",
        "notifTextSize" to "Notification Text Size",
    ) + QUIET_TIME_SLOTS.mapIndexed { i, id -> id to "Schedule ${i + 1}" } // in the Quiet Time section

    fun name(pref: WatchPref<*>): String = nameOf[pref.id] ?: pref.displayName

    /** [pref]'s one-sentence description, or null when it has none. */
    fun description(pref: WatchPref<*>): String? = descriptionOf[pref.id]

    fun section(pref: WatchPref<*>): String =
        if (pref.isDebugSetting) ADVANCED else sectionOf[pref.id] ?: OTHER

    fun help(pref: WatchPref<*>): String = helpOf[pref.id].orEmpty()

    /** The pref [pref] depends on (null when none), so a caller can drop the clause where that pref has no
     *  effect on the connected watch. */
    fun requiredPref(pref: WatchPref<*>): String? = requiresOf[pref.id]?.first

    /** `id=value` alternatives joined by `|`, or empty when [pref] always matters. */
    fun requires(pref: WatchPref<*>): String =
        requiresOf[pref.id]?.let { (id, values) -> values.joinToString("|") { "$id=$it" } }.orEmpty()

    /** Where [sectionOf] lists each pref: its place within its section. */
    private val tableIndex: Map<String, Int> = sectionOf.keys.withIndex().associate { (i, id) -> id to i }

    /**
     * Display order: by [SECTIONS], then as this table lists a section's prefs (a schedule right after the switch
     * it waits for: `darkModeSchedule` after `darkMode`, also where the firmware leaves no `requires` to pair them
     * by); a pref the table doesn't list follows, in libpebble3's order. The GUI keeps it as it comes.
     */
    val displayOrder: Comparator<WatchPref<*>> = compareBy(
        { SECTIONS.indexOf(section(it)).let { i -> if (i < 0) SECTIONS.size else i } },
        { tableIndex[it.id] ?: Int.MAX_VALUE },
    )

    /** The ids this table mentions, for the test that keeps it in step with libpebble3. */
    internal val knownIds: Set<String> get() = sectionOf.keys + helpOf.keys + requiresOf.keys + nameOf.keys +
        requiresOf.values.map { it.first } + descriptionOf.keys
}
