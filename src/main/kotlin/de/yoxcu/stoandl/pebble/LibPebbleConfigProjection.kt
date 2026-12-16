package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.store.StoreHosts
import io.rebble.libpebblecommon.BleConfig
import io.rebble.libpebblecommon.LibPebbleConfig
import io.rebble.libpebblecommon.NotificationConfig
import io.rebble.libpebblecommon.WatchConfig
import io.rebble.libpebblecommon.permissions.PermissionPolicy
import kotlin.time.Duration.Companion.minutes

/**
 * The [LibPebbleConfig] stoandl runs libpebble3 with, as a pure function of its own config: the one
 * mapping used at startup and again after every config change, so stoandl.conf stays the single source
 * and nothing persisted by libpebble3 (its Java Preferences) can override a field.
 *
 * Fixed regardless of config:
 * - forward PPoG (`legacyReversedPPoG=false`, `useReversedPpogV2=false`): the phone hosts PPoG as the BLE
 *   peripheral; any reversed PPoG service the watch advertises is ignored;
 * - `lanDevConnection=true`: the developer connection uses the LAN WebSocket server on port 9000, not the
 *   CloudPebble proxy (stoandl has no Rebble token);
 * - `proactivelyDownloadAppUpdates=false` (upstream: on): no prefetch of a locker app's newer pbw after a
 *   locker sync; every web call stoandl makes is opt-in. `appUpdateDownloadWifiOnly` only qualifies that
 *   prefetch, so it stays at its default.
 *
 * Left at libpebble3's defaults on purpose: `pkjsRequestsThroughApp` (read by Android's WebView runner
 * only; stoandl's PKJS requests always go through its own client) and `answerCallsFromWatchOnSpeaker` (read by
 * Android's call service only; `call.answer_on_speaker` is stoandl's own, applied by CallSpeaker, so the key
 * has one owner).
 *
 * From config: `respectDoNotDisturb` (`notification.respect_dnd`): for a watch that takes no watch prefs,
 * libpebble3 drops a notification stoandl marked silent (this device in Do Not Disturb) and asks the call
 * filter (`call.dnd_allow`) before ringing; newer watches follow their Respect Phone Do Not Disturb pref
 * instead, into which libpebble3 copies this key once on a fresh install (RespectDoNotDisturbMigrator).
 * `notificationWindowState` (`notification.window_state`): the SupportsNotificationWindowState capability
 * offered in the next connection's handshake, after which the watch reports the notification on screen
 * (WatchActionRouter). The notification catch-up window (`notification.catch_up_minutes`; libpebble3's
 * NotificationCatchUp), the calendar knobs PhoneCalendarSyncer reads live (`calendar.reminders`,
 * `calendar.show_declined`, `calendar.pin_colors`, `calendar.reminder_vibe`), plugins with their permission policy
 * (`plugins.*`; `enablePlugins` is the master switch PluginRegistry, LockerPluginLoader and AppPermissions
 * follow live), the locker's face order (`apps.order_faces_by_last_used`), `music.seek_when_available`
 * (read by Android's music control only; MprisMusicControl applies the same key itself) and the Send Text app's
 * replies (`chat.replies`, ChatManager's replies record, live). The pbw download gate (`pbwDownloadHosts`,
 * the fork's): the chosen stores' download hosts while `store.enabled` is on with a store in `store.sources`,
 * else none, so by default libpebble3 never downloads a locker app's pbw on its own (the store installs
 * through the daemon, which places the pbw itself).
 */
fun libPebbleConfigOf(cfg: StoandlConfig): LibPebbleConfig = LibPebbleConfig(
    bleConfig = BleConfig(legacyReversedPPoG = false, useReversedPpogV2 = false),
    watchConfig = WatchConfig(
        lanDevConnection = true,
        proactivelyDownloadAppUpdates = false,
        calendarReminders = cfg.calendarReminders,
        calendarShowDeclinedEvents = cfg.calendarShowDeclined,
        calendarPinColors = cfg.calendarPinColors,
        overrideCalendarVibePattern = cfg.calendarReminderVibe?.let(::vibePatternName),
        enablePlugins = cfg.pluginsEnabled,
        permissionPolicy = when (cfg.pluginsPermissionPolicy) {
            StoandlConfig.PermissionPolicyMode.ASK_IF_EXFILTRATING -> PermissionPolicy.AskIfExfiltrating
            StoandlConfig.PermissionPolicyMode.ALWAYS_ASK -> PermissionPolicy.AlwaysAsk
            StoandlConfig.PermissionPolicyMode.NEVER_ASK -> PermissionPolicy.NeverAsk
        },
        askLegacyAppsForPermissions = cfg.pluginsAskLegacyApps,
        orderWatchfacesByLastUsed = cfg.appsOrderFacesByLastUsed,
        musicSeekWhenAvailable = cfg.musicSeekWhenAvailable,
        notificationWindowState = cfg.notificationWindowState,
        pbwDownloadHosts = StoreHosts.pbwDownloadHosts(cfg),
    ),
    notificationConfig = NotificationConfig(
        missedNotificationCatchUpMs = cfg.notificationCatchUpMinutes.minutes.inWholeMilliseconds,
        respectDoNotDisturb = cfg.notificationRespectDnd,
        chatCannedResponses = cfg.chatReplies,
    ),
)

/** A vibe pattern as libpebble3 stores it: a built-in one (by display name or enum name, any case) in
 *  its display spelling, since the lookup is exact; any other name (a custom pattern) as written. */
internal fun vibePatternName(name: String): String = defaultVibeOf(name)?.displayName ?: name.trim()
