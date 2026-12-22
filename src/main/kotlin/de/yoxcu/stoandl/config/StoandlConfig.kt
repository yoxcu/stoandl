@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.config

import de.yoxcu.stoandl.notification.AppNamePlacement
import de.yoxcu.stoandl.plugin.ComplicationSlot
import de.yoxcu.stoandl.plugin.PreferredSources
import de.yoxcu.stoandl.store.StoreSourceId
import de.yoxcu.stoandl.util.ConfFile
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.NotificationConfig
import java.io.File
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/**
 * Daemon configuration, loaded once at startup from a simple `key = value` file (`#` starts a
 * comment; list values are comma-separated, `\,` for a comma inside an item — see [ConfList]). Lives at `$XDG_CONFIG_HOME/stoandl/stoandl.conf`
 * (default `~/.config/stoandl/stoandl.conf`). A missing/unreadable file yields defaults.
 *
 * The daemon holds the loaded config in a live [ConfigStore]: the `SetConfig`/`SetSyncEnabled` D-Bus
 * methods (and `stoandl daemon set`/`stoandl sync`) persist a change here, reload the store, then re-reconcile the
 * affected subsystem — so GUI-exposed keys take effect without a restart. A hand-edit of this file
 * still needs a restart (nothing watches it), as do a few startup-only structural keys.
 */
/** The firmware's own canned-reply list: `notification.canned_replies` when that is empty. */
val DEFAULT_CANNED_REPLIES = listOf("Ok", "Yes", "No", "Call me", "Call you later")

/** The Send Text app's replies libpebble3 offers by default: `chat.replies` when that is empty. */
val DEFAULT_CHAT_REPLIES: List<String> = NotificationConfig().chatCannedResponses

data class StoandlConfig(
    /** Track every observed desktop app in a per-app store and enforce per-app mute state host-side
     *  (drop before send) before a notification reaches the watch. Apps are lazy-added the first time
     *  they notify, with [notificationDefaultMute]. On by default; control per app via `stoandl notif`
     *  (or the "Mute" action on a notification on the watch). Local-only. */
    val notificationPerApp: Boolean,
    /** Mute state applied to a newly observed app: `never` (deliver), `always` (mute), or the
     *  day-of-week schedules `weekdays`/`weekends`. */
    val notificationDefaultMute: String,
    /** Where a notification's app name goes on the watch: [AppNamePlacement.SMALL] a small line under the
     *  title (default), [AppNamePlacement.SUBTITLE] the large bold subtitle (only when the source has no
     *  subtitle of its own), [AppNamePlacement.HEADER] the AppName header line above the title (the banner on
     *  a Pebble Time 2 from PebbleOS 4.48), or [AppNamePlacement.OFF]. An app's own override (`stoandl notif
     *  style <app> --app-name`) wins while [notificationPerApp] is on. Read per notification. */
    val notificationAppName: AppNamePlacement,
    /** Sync the per-app list + mute states to the watch (libpebble3's `NotificationAppItem` →
     *  BlobDB). **Off by default**: current Core/PebbleOS firmware exposes no per-app notification
     *  UI on the watch (Settings→Notifications is global-only, and notifications carry no per-app
     *  "Mute" action), so the synced records surface nowhere — mute is enforced host-side regardless.
     *  Kept as an opt-in for firmware that does surface it (the official Core phone app pushes the
     *  same records). BLE-only, no web egress. */
    val notificationSyncToWatch: Boolean,
    /** Master switch for forwarding desktop/extension notifications to the watch. On by default;
     *  flipped live like any other key (`SetConfig`, or its `SetSyncEnabled("notifications", …)` alias).
     *  When off, every notification is dropped host-side at the send choke point (per-app mute, filters
     *  and styling are moot) — calls and firmware prompts use their own paths and are unaffected. */
    val notificationForward: Boolean,
    /** Forward only while nobody is using the host: its display is off or the graphical session is locked
     *  (logind `LockedHint`). Mirrors the official app's "Always send notifications" switched off. Off by
     *  default (always forward). Critical-urgency notifications and allow-filter matches still go through;
     *  calls use their own path. Read per notification. */
    val notificationOnlyWhenLocked: Boolean,
    /** Clear a notification from the watch when it's dismissed on the desktop or phone (closed by the user
     *  or the app, withdrawn through the portal/GTK, or closed by an extension). Local only; read live. */
    val notificationSyncDismissals: Boolean,
    /** Respect this device's Do Not Disturb on a watch that takes no watch prefs (Pebble Time, Time Steel…):
     *  libpebble3 drops a notification marked silent and keeps a call off the watch unless `call.dnd_allow`
     *  lists it (projected as `NotificationConfig.respectDoNotDisturb`). Newer watches use their Respect
     *  Phone Do Not Disturb pref instead. Off by default; local only. */
    val notificationRespectDnd: Boolean,
    /** Ask the watch (PebbleOS 4.40+) to report which notification its window shows (projected as
     *  `WatchConfig.notificationWindowState`, offered at the next connect): the owner of the one on screen is
     *  told (an extension's `onDisplayed`), and `replyToDisplayed` replies to it. Off by default; local only. */
    val notificationWindowState: Boolean,
    /** Offer "Open" on the wrist for a desktop notification with a click action (`default`), invoked
     *  through Plasma's `org.kde.NotificationManager.InvokeAction`. Read per notification. */
    val notificationOpenAction: Boolean,
    /** Show pictures attached to notifications (an extension's photo, a screenshot a notification links to)
     *  on watches that can (Pebble Time 2 / Round 2, firmware 4.35+). Never sender avatars. Read live;
     *  switching it off deletes the stored pictures. */
    val notificationImages: Boolean,
    /** How far back, in minutes, a (re)connecting watch catches up on notifications it hasn't received —
     *  those posted while it was disconnected (a phone that drops the link on suspend and wakes for a
     *  push, a watch out of range). Never older than the daemon's start or the watch's pairing; `0` =
     *  libpebble3's upstream behaviour (only notifications posted after the connection came up are sent).
     *  Capped at 1440 (the notification DB never syncs anything older than a day). Read at each connection. */
    val notificationCatchUpMinutes: Long,
    /** The watch's Reply list for desktop notifications with an inline reply (Plasma) and for extensions
     *  that don't bring their own. Empty = the firmware's own list. Items are kept whole and cut off once
     *  they no longer fit the firmware's 512-byte limit. Read per notification. */
    val notificationCannedReplies: List<String>,
    /** Master switch for the desktop alerts stoandl raises **about itself** — pairing/bond trouble, a
     *  Bluetooth scan blocking reconnects, an extension that needs setup. These are the daemon's own
     *  events, not forwarded app notifications (those follow [notificationForward] / per-app mute), and
     *  they're posted on the host desktop, not the watch. On by default; the per-event switches below
     *  refine it. The firmware-update alert has its own, older key ([firmwareNotify]) because it also
     *  drives a *watch* notification with an Update button — it is NOT gated by this. */
    val alertsEnabled: Boolean,
    /** Alert when a watch keeps connecting-then-dropping (unpaired on the watch) or its pairing was
     *  removed on this host. Each carries the action that fixes it (Re-pair / Pair). On by default —
     *  without it a watch can silently stop reconnecting forever. */
    val alertsPairing: Boolean,
    /** Alert when another process' Bluetooth discovery is monopolising the adapter's scanner, which
     *  blocks the watch from reconnecting. On by default. */
    val alertsBluetooth: Boolean,
    /** Alert when an installed extension requires configuration before it can start. On by default. */
    val alertsExtensions: Boolean,
    /** An app asks for a permission (plugins on): a prompt with Allow/Deny on the watch and the desktop. */
    val alertsPermissions: Boolean,
    /** A connected watch reached 100 % (re-armed at 97 % or below): on the watch and the desktop. On by
     *  default, as in the official app. Classic watches report their level hourly, so it can be late. */
    val alertsBatteryFull: Boolean,
    /** An open pairing window's scan keeps failing (discovery won't start): a desktop alert, once per window.
     *  On by default, as in the official app, which shows the error. Logged at WARN and in PairStatus either way. */
    val alertsScanFailed: Boolean,
    /** Dialer apps, by app name or desktop-entry id (exact, case-insensitive). Their notifications are
     *  suppressed from the watch while a call is up (the native call screen replaces them) and their
     *  title is used as a fallback caller name. */
    val dialerApps: List<String>,
    /** Callers that still ring the watch while this device is in Do Not Disturb and the watch respects it:
     *  numbers (matched on their last digits) or contact names (case-insensitive). Empty by default. Read
     *  per call ([de.yoxcu.stoandl.calls.DndCallFilter]). */
    val callDndAllow: List<String>,
    /** Move a call answered on the watch to the loudspeaker through callaudiod, unless a headset or Bluetooth
     *  audio is in use. Off by default. Read per call ([de.yoxcu.stoandl.dbus.CallSpeaker]). */
    val callAnswerOnSpeaker: Boolean,
    /** KClock's ringing alarms and timers alert the watch ([de.yoxcu.stoandl.dbus.KClockMonitor]). On by default. */
    val alarmsAlerts: Boolean,
    /** KClock's next alarm as a timeline pin. Off by default. */
    val alarmsPin: Boolean,
    /** The watch's Send Text app sends SMS through ModemManager ([de.yoxcu.stoandl.calls.ModemChatPlatform]): the
     *  SupportsSendTextApp capability and libpebble3's chat support. Off by default; restart-scoped. */
    val chatEnabled: Boolean,
    /** The replies the Send Text app offers besides dictation (libpebble3's chatCannedResponses). */
    val chatReplies: List<String>,
    /** vCard files or directories (walked recursively) scanned for caller-ID resolution. */
    val vcardPaths: List<String>,
    /** Master switch for weather sync. On by default; a settings row like any
     *  other key (`SetSyncEnabled("weather", …)` is an alias for it). Weather only actually runs when this is on **and** a source is
     *  configured ([weatherLocations]/[weatherGps]/[weatherLocationSource]) — turning it off stops the
     *  sync while leaving the configured locations in place. */
    val weatherEnabled: Boolean,
    /** Manually-configured locations to fetch weather for. Merged with any [weatherLocationSource]
     *  results. Empty (with no GPS and no source) disables weather sync. */
    val weatherLocations: List<WeatherLocation>,
    /** Where additional fixed locations come from besides [weatherLocations]: the DE's own weather
     *  config ([WeatherLocationSource.GNOME]) or a user command ([WeatherLocationSource.COMMAND]). */
    val weatherLocationSource: WeatherLocationSource,
    /** Command run for [WeatherLocationSource.COMMAND]; must print `Name:lat:lon` lines. */
    val weatherLocationCommand: String,
    /** How often weather is re-fetched, in minutes. */
    val weatherIntervalMinutes: Long,
    /** When true, add a GeoClue2-tracked "current location" weather entry alongside the fixed ones. */
    val weatherGps: Boolean,
    /** GeoClue `DesktopId` — must match the allow-list entry in `/etc/geoclue/geoclue.conf`. */
    val weatherGpsDesktopId: String,
    /** Label for the current-location entry when reverse geocoding is off or yields no place name. */
    val weatherGpsName: String,
    /** When true, reverse-geocode the GPS coordinates to a place name via OSM Nominatim. Off by
     *  default: this sends your coordinates to a third-party web service, so it's opt-in. */
    val weatherReverseGeocode: Boolean,
    /** When true (the default, whenever weather is enabled), also emit weather timeline pins —
     *  a sunrise and a sunset pin per day for the primary location — alongside the Weather app data. */
    val weatherPins: Boolean,
    /** When true (the default, like upstream's), each weather sync writes today's sunrise and sunset at the main
     *  place into the watch's night-backlight times (`lightColorSunriseMinute`/`lightColorSunsetMinute`), the
     *  one owner of those two while weather is on: their `watch.*` pins are skipped then. */
    val weatherBacklightSunTimes: Boolean,
    /** Answer the dead weather APIs classic watchfaces call from PKJS (Yahoo YQL; OpenWeatherMap 2.5 when
     *  the app's own key is rejected) from Open-Meteo. Off by default: it fetches weather (and, for a typed
     *  place name, a geocoding lookup) for whatever coordinates or place a watchapp sends. */
    val weatherInterceptPkjs: Boolean,
    /** Let `stoandl weather search` / the GUI look a place name up with Open-Meteo's geocoder to add it to
     *  [weatherLocations]. Off by default (it sends the typed name to a web service), and refused while
     *  [weatherEnabled] is off. */
    val weatherPlaceSearch: Boolean,
    /** Expose the device's GeoClue2 position to watchapps via libpebble3's `SystemGeolocation` hook,
     *  so PKJS apps' `navigator.geolocation` and location-aware sports/GPS watchapps get a fix. Uses
     *  the same GeoClue identity as weather ([weatherGpsDesktopId] / `weather.gps_desktop_id`). Off by
     *  default: it shares the device's location with whatever watchapp asks, so it's opt-in. */
    val geolocation: Boolean,
    /** The app store (`store/`): search, app pages, pictures and installs from the stores in [storeSources], all
     *  through the daemon and only when asked. Off by default (egress); with no store chosen nothing is contacted. */
    val storeEnabled: Boolean,
    /** `store.sources`: the stores to use, first preferred (an app in both is offered from the first with a build
     *  for the watch). Empty by default: turning the store on asks which. Unknown tokens and repeats are dropped. */
    val storeSources: List<StoreSourceId>,
    /** `store.check_updates`: once a day, ask the chosen stores for newer versions of the apps installed from them
     *  and say so (never installs). Off by default; does nothing without [storeEnabled] and a store. */
    val storeCheckUpdates: Boolean,
    /** Watch "advanced settings" to push: `watch.<prefId>` config keys, mapped prefId → raw value.
     *  Applied (authoritatively) on each watch connect. See `stoandl settings` for the available ids. */
    val watchPrefs: Map<String, String>,
    /** Bridge desktop media players (MPRIS over D-Bus) to the watch's Music app: now-playing display
     *  plus play/pause, next/previous and volume control. Local-only (no egress), on by default. */
    val musicControl: Boolean,
    /** What the watch's volume buttons control: [MusicVolumeMode.SYSTEM] master/output volume (default)
     *  or [MusicVolumeMode.PLAYER] the active player's own MPRIS volume. */
    val musicVolume: MusicVolumeMode,
    /** Optional explicit commands for system volume up/down (override the auto-detected backend).
     *  Both must be set to take effect; only used when [musicVolume] is [MusicVolumeMode.SYSTEM]. */
    val musicVolumeUpCommand: String,
    val musicVolumeDownCommand: String,
    /** Next/previous seek within the track (15 s) for a player that can seek but can't change track
     *  (podcasts, audiobooks), and the watch shows fast-forward/rewind for it. Off = always skip. */
    val musicSeekWhenAvailable: Boolean,
    /** Move a watchface to the top of the locker order whenever it becomes the active face (libpebble3
     *  `orderWatchfacesByLastUsed`). On by default, as the official app sets it at first run. */
    val appsOrderFacesByLastUsed: Boolean,
    /** Master switch for calendar sync. On by default; a settings row like any
     *  other key (`SetSyncEnabled("calendar", …)` is an alias for it). Calendar only actually syncs when this is on **and** a source
     *  is configured ([calendarIcsPaths]/[calendarDiscover]/[calendarIcalUrls]/[calendarCalDav]) —
     *  turning it off stops syncing and removes the watch's calendar pins until re-enabled. */
    val calendarEnabled: Boolean,
    /** Local .ics files or directories to sync to the watch timeline (no egress). Any of these (or
     *  [calendarDiscover]/[calendarIcalUrls]/[calendarCalDav]) being non-empty enables calendar sync. */
    val calendarIcsPaths: List<String>,
    /** Auto-discover calendars the DE keeps as local .ics (e.g. Calindori on Plasma Mobile). No egress. */
    val calendarDiscover: Boolean,
    /** Published iCal feed URLs fetched over HTTP(S) (opt-in egress). */
    val calendarIcalUrls: List<String>,
    /** CalDAV calendar collections to read (opt-in egress). */
    val calendarCalDav: List<CalDavAccount>,
    /** How often calendars are re-read, in minutes (also rolls the timeline window forward). */
    val calendarSyncIntervalMinutes: Long,
    /** Calendar pins carry their reminders (the watch buzzes before an event). Read live. */
    val calendarReminders: Boolean,
    /** Events you declined still become pins. Read live. */
    val calendarShowDeclined: Boolean,
    /** Each calendar's pins take the calendar's colour (from its CalDAV server or its file), libpebble3's
     *  `calendarPinColors`. Read live. */
    val calendarPinColors: Boolean,
    /** Vibration for every calendar reminder: a name from libpebble3's vibe-pattern table (`Standard`,
     *  `Pulses`, …); null = the watch's own default. Read live. */
    val calendarReminderVibe: String?,
    /** Where a to-do from the assistant (an extension's `addTodo`) or `stoandl calendar todo` goes: a CalDAV
     *  collection URL of a `calendar.caldav` account, a local `.ics` file, or a vdir directory; empty = off.
     *  Read live. */
    val calendarTodos: String,
    /** Speech-to-text for the watch's dictation, NeoChat's voice messages and extensions' voice notes: off, a local command, or an
     *  OpenAI-compatible HTTP endpoint (egress, opt-in). Read on every use. */
    val voiceBackend: VoiceBackend,
    /** `voice.fallback_backend`: tried when [voiceBackend] isn't ready, fails, hears nothing or runs out of its
     *  share of the time; uses the same per-backend settings. OFF (or the same as [voiceBackend]) = none. */
    val voiceFallbackBackend: VoiceBackend,
    /** `voice.backend = local`: the id of an installed speech model (VoiceModels). */
    val voiceLocalModel: String,
    /** `voice.backend = command`: a shell command line with `{wav}` and `{lang}`, printing the transcript. */
    val voiceCommand: String,
    /** `voice.backend = http`: the transcription endpoint (`…/v1/audio/transcriptions`). */
    val voiceUrl: String,
    /** `voice.backend = http`: the `model` form field, if the service wants one. */
    val voiceHttpModel: String,
    /** Language of the speech: an ISO-639 code, or `auto`. */
    val voiceLanguage: String,
    /** Keep each dictation's audio as a WAV under `~/.cache/stoandl/voice` (debugging; privacy). */
    val voiceSaveAudio: Boolean,
    /** Text to speech for assistant answers (the watch speaker) and `Speak` (host playback): off, a local
     *  engine (Piper, espeak-ng), a custom command, or an OpenAI-compatible HTTP endpoint (egress, opt-in).
     *  Read on every use. */
    val ttsBackend: VoiceBackend,
    /** `tts.backend = local`: the voice to speak with, an installed catalog voice's id or `espeak-ng`; also
     *  the fallback when no installed voice matches a request's language. */
    val ttsLocalVoice: String,
    /** Speaking rate in percent of normal (50–200). */
    val ttsSpeed: Int,
    /** `tts.backend = command`: a shell command line (`{lang}` replaced) reading text on stdin, writing a WAV
     *  to stdout. */
    val ttsCommand: String,
    /** `tts.backend = http`: the speech endpoint (`…/v1/audio/speech`). */
    val ttsUrl: String,
    /** `tts.backend = http`: the `model` field, if the server wants one. */
    val ttsHttpModel: String,
    /** `tts.backend = http`: the `voice` field; empty = the server's default. */
    val ttsHttpVoice: String,
    /** Plugins (phone-side data sources and actions watchapps use, upstream's v1.15 plugin system): the
     *  built-in ones, those shipped in .pbw files and extensions that serve sources. Also turns on app
     *  permissions for every watchapp's PKJS. Off by default: no plugin code runs, nothing is fetched. */
    val pluginsEnabled: Boolean,
    /** When an app has to ask before it may use a permission (libpebble3 `PermissionPolicy`). */
    val pluginsPermissionPolicy: PermissionPolicyMode,
    /** Apps built before permissions (no manifest v2) are asked too, instead of keeping their old rights. */
    val pluginsAskLegacyApps: Boolean,
    /** The readings the user wants in complication slots (the Preferences plugin's `preferences/complications`):
     *  always [ComplicationSlot.SLOT_COUNT] long, null = an empty slot. Upstream's four until set. */
    val pluginsComplications: List<ComplicationSlot?>,
    /** The plugin chosen for a source several serve, by `category/item` ([PreferredSources]): which plugin answers
     *  apps that name none, and for `weather/location` which feeds the Weather app and pins. Empty = libpebble3's
     *  order (built-ins first). stoandl.conf's copy is written over libpebble3's own. */
    val pluginsPreferred: Map<String, Uuid>,
    /** Capture datalog frames from custom watchapps (PebbleKit DataLogging) to NDJSON files under
     *  `~/.config/stoandl/datalog/<uuid>/<tag>.ndjson`. Local-only (no egress), but it writes
     *  app-supplied data to disk, so it's off by default — enable it to see which apps log data. */
    val datalog: Boolean,
    /** Allow `stoandl firmware check`/`update` to query a public GitHub repo for firmware images and
     *  download+flash the bundle matching the connected watch's board. Opt-in egress, so off by
     *  default. (Local `stoandl firmware <file.pbz>` sideload never touches the network and is always
     *  available.) */
    val firmwareGithub: Boolean,
    /** `owner/repo` whose GitHub releases publish per-board `normal_<board>_<version>.pbz` firmware
     *  bundles. Defaults to the PebbleOS source for Core devices. */
    val firmwareGithubRepo: String,
    /** When true, consider GitHub pre-releases too (otherwise only stable releases). */
    val firmwareGithubPrereleases: Boolean,
    /** Allow `stoandl firmware check`/`update` to query Rebble's cohorts service for firmware images
     *  for classic / Rebble-generation Pebbles (original Pebble, Pebble Time / Time Steel, Time Round,
     *  Pebble 2) — whose firmware was never published to GitHub. The Core-vs-classic source split is by
     *  board generation, so this is the classic counterpart of [firmwareGithub]. Opt-in egress, off by
     *  default. (Local `.pbz` sideload never touches the network and is always available.) */
    val firmwareCohorts: Boolean,
    /** Base URL of the cohorts service (no trailing slash). Defaults to Rebble's; overridable for a
     *  self-hosted/mirror cohorts instance. */
    val firmwareCohortsUrl: String,
    /** When true (and the matching source — [firmwareGithub] or [firmwareCohorts] — is on), proactively
     *  notify the watch when newer firmware is available — checked on connect and at most once a day —
     *  with an "Update" action button that flashes it. On by default once a source is enabled; set
     *  false for check-on-demand only. */
    val firmwareNotify: Boolean,
    /** Install a newer firmware release on its own, without the Update button ([firmwareAutoUpdateWindow]
     *  limits when): only a release over a release that boots directly, never in recovery, once per version
     *  and watch. Uses the same sources as [firmwareNotify], so it adds no egress of its own. Off by default. */
    val firmwareAutoUpdate: Boolean,
    /** `HH:MM-HH:MM` (local time, past midnight allowed) during which [firmwareAutoUpdate] may install, or
     *  empty for any time. A value that doesn't parse installs nothing. */
    val firmwareAutoUpdateWindow: String,
    /** Allow `stoandl language install` to download a `.pbl` language pack from the catalog's source
     *  (Rebble's CDN or a community GitHub repo) and install it. Opt-in egress, so off by default.
     *  (Local `stoandl language sideload <file.pbl>` and `stoandl language list` never touch the
     *  network and are always available.) */
    val languageDownload: Boolean,
    /** Keep the watch's language packs on the newest published PebbleOS translations ([de.yoxcu.stoandl.language.LanguageAutoUpdate]):
     *  checked 3 minutes after a connect and then daily, each update once per watch. Uses [languageDownload]'s
     *  sources, so it adds no egress of its own and does nothing without it. Off by default. */
    val languageAutoUpdate: Boolean,
    /** Auto-start the developer connection (the LAN WebSocket server on port 9000 that lets the Pebble
     *  SDK / CloudPebble install and live-debug apps through stoandl over BLE) on every watch connect.
     *  The server binds all interfaces with no auth, so it's off by default; `stoandl developer
     *  start`/`stop` toggle it on demand regardless of this setting. */
    val developerAutostart: Boolean,
    /** Ask the watch for its health/activity data (steps, sleep, heart rate, workouts) on every fresh
     *  connect — incremental after the first full pull. Mirrors the official app. Local-only (no
     *  egress), so on by default; it costs a little watch BLE/battery. The data lands in the shared
     *  `libpebble3.db`; [healthExport] projects it to readable files. */
    val healthSync: Boolean,
    /** Continuously export the synced health data to NDJSON under `<configDir>/health/`
     *  (`daily.ndjson`, `activities.ndjson`) so other tools can consume it. Re-projected from the DB
     *  whenever new data arrives. Local-only; on by default. */
    val healthExport: Boolean,
    /** Also export minute-level samples (steps + heart rate per minute) to `health/samples/<date>.ndjson`.
     *  Much higher volume than the daily summary, so off by default. */
    val healthExportSamples: Boolean,
    /** How many days back the export re-projects on each update (the daily summary, activities and
     *  samples window). Older days already written stay in place. */
    val healthExportDays: Int,
    /** Record the watch's battery over time so `stoandl battery insights` and the GUI can show trends
     *  (discharge rate, time-to-empty, charge cycles, voltage). The **primary** source is the watch's
     *  hourly analytics heartbeat ([batteryHeartbeat]); this switch additionally enables a lean
     *  **fallback** that logs the BLE GATT battery level whenever it changes, used only when the
     *  heartbeat has no decoded data for a watch. Local-only (no egress), on by default. */
    val batteryHistory: Boolean,
    /** Capture + decode the watch's analytics native-heartbeat — state-of-charge, real voltage, the
     *  firmware's own time-to-empty, and a measured charge signal. This is the richer battery source
     *  (and the only one over Bluetooth Classic / across disconnects). It writes the raw heartbeat blob
     *  to `<configDir>/battery/heartbeat/` (local-only, never uploaded — the official app forwards the
     *  same blob to its cloud). On by default; the blob is decoded only behind a strict firmware-layout
     *  guard, else captured raw. */
    val batteryHeartbeat: Boolean,
    /** How many days of battery history (both sources) to retain before pruning. */
    val batteryRetentionDays: Int,
    /** EXPERIMENTAL Bluetooth Classic (BR/EDR) transport for classic-era Pebbles (Time / Time Steel),
     *  whose native, reliable transport is RFCOMM/SPP — not BLE. When set, stoandl discovers these
     *  watches via a BR/EDR inquiry (during a pairing window) and auto-pairs + connects them over a
     *  secure RFCOMM socket. On by default — it's idle when no classic watch is paired (the inquiry only
     *  runs while a pairing window is open, and a bonded watch reconnects by paging its fixed address).
     *  The BLE path is unaffected — BLE-native watches use BLE. */
    val classicDiscover: Boolean,
    /** `stoandl watch disconnect` (or the GUI's Disconnect) lasts across a daemon restart until
     *  `stoandl watch connect`, like the official app's Disconnect. Off: a restart reconnects. */
    val connectionDisconnectPersists: Boolean,
    /** Hold a logind *delay* inhibitor so a suspend waits (up to [powerSleepGuardMaxMs]) until watch
     *  traffic in flight — typically the notification a push wake just produced — has reached the watch.
     *  Switches only the lock: the suspend-aware (wall-clock) scheduling of weather/calendar/firmware
     *  checks and the before-suspend discovery stop work the same without it. On by default; harmless on
     *  desktops (released within milliseconds when nothing is pending). */
    val powerSleepGuard: Boolean,
    /** Longest a suspend is held for pending watch traffic, in ms (logind's own cap is
     *  `InhibitDelayMaxSec`, 5 s by default). */
    val powerSleepGuardMaxMs: Long,
    /** Pause the watch's datalog sends (health data, the battery heartbeat, app datalog) while the display
     *  is off, resume when it comes on (DataLogging SetSendEnabled). Saves the ~4 watch-initiated wakes per
     *  hour of the 15-minute datalog flush on a phone that keeps the link across suspend. The cost: that
     *  data (steps, heart rate, battery history) arrives only when the screen is next on — once data has been
     *  held 15 min (short dark periods add up) stoandl then asks the watch to send it at once — and a health
     *  sync asked for with the
     *  screen off (`stoandl health sync` over ssh) gets nothing new while paused. Off by default. */
    val powerPauseDatalogScreenOff: Boolean,
    /** Keep the watch disconnected during the watch's own *scheduled* Quiet Time (its weekday/weekend
     *  windows, read from the synced watch prefs) once the display has been off for a while; reconnect
     *  when the window ends or the display comes on. Saves the idle link's cost at night. Never while
     *  calls may interrupt Quiet Time. Notifications posted meanwhile are sent when the link is back. Off
     *  by default. See power/QuietTimeLink. */
    val powerQuietTimeLinkOff: Boolean,
    /** Mirror the desktop's Do Not Disturb state to/from the watch's manual Quiet Time. [DndSyncMode.OFF]
     *  by default — it actively changes state on both the host and the watch, so it's opt-in (it never
     *  touches the network). GNOME (`show-banners` GSettings) and KDE/Plasma (the `Inhibited` property)
     *  are auto-detected. */
    val dndSync: DndSyncMode,
    /** Follow the desktop's light/dark style (the Settings portal's `color-scheme`) on the watch's Dark Mode
     *  (PebbleOS 4.48 and later): dark → On, light or no preference (GNOME's light) → Off. Off by default; local only.
     *  See appearance/AppearanceSync. */
    val appearanceFollowDesktop: Boolean,
    /** Enabled extensions ("companion apps"): the names from `extensions.enabled`. Each resolves to a
     *  child process under `<configDir>/ext/<name>/` (default entry `<name>.py`, overridable). The
     *  `stoandl ext` CLI edits this list live. See docs/extensions.md. */
    val extensionsEnabled: List<String>,
    /** Optional per-extension settings (`extension.<name>.<key>` → value), passed to the child in its
     *  `initialize` handshake; `cmd` overrides the default entry command. Most extensions need none. */
    val extensionConfig: Map<String, Map<String, String>>,
) {
    /** A weather location: a display [name] shown on the watch and its [latitude]/[longitude]. */
    data class WeatherLocation(val name: String, val latitude: Double, val longitude: Double)

    /** A configured CalDAV account: an opaque [id] (the stable source key, also the key its password
     *  is stored under in the secret store), its account/collection [url] and Basic-auth [username].
     *  The password is NOT in config — it lives in the system keyring (or the 0600 secrets file). */
    data class CalDavAccount(val id: String, val url: String, val username: String)

    /** What the watch volume buttons drive: the system/master output, or the active player's own volume. */
    enum class MusicVolumeMode { SYSTEM, PLAYER }

    /** When apps must ask for a permission: only when they could send the data off this machine, always, or
     *  never (everything granted, the user's explicit denials stand). */
    enum class PermissionPolicyMode { ASK_IF_EXFILTRATING, ALWAYS_ASK, NEVER_ASK }

    /** Where a speech engine runs, for speech to text (`voice.*`) and text to speech (`tts.*`) alike:
     *  nowhere, locally (an installed model or voice), a custom command, or an HTTP endpoint. */
    enum class VoiceBackend { OFF, LOCAL, COMMAND, HTTP }

    /** Which way desktop DND ↔ watch Quiet Time is mirrored: not at all, host→watch only, watch→host
     *  only, or both. */
    enum class DndSyncMode { OFF, TO_WATCH, TO_HOST, BOTH }

    /** Source for DE-imported locations: none (manual only), the GNOME/Phosh weather GSettings,
     *  or a user-provided command that prints `Name:lat:lon` lines (DE-agnostic escape hatch). */
    enum class WeatherLocationSource { MANUAL, GNOME, COMMAND }

    companion object {
        // GNOME Calls. Not Plasma Mobile's "Phone": it shows calls full-screen and posts only "Missed call",
        // after the call. Not Spacebar: that is Plasma Mobile's SMS app.
        private val DEFAULT_DIALER_APPS = listOf("calls")
        // Where Plasma Mobile's phonebook (KPeopleVCard) keeps its vCards; a missing folder is just empty.
        private val DEFAULT_VCARD_PATHS = listOf("~/.local/share/kpeoplevcard")
        private const val DEFAULT_WEATHER_INTERVAL_MINUTES = 30L
        private const val DEFAULT_GPS_DESKTOP_ID = "stoandl"
        private const val DEFAULT_GPS_NAME = "Current location"
        private const val DEFAULT_CALENDAR_INTERVAL_MINUTES = 30L
        private const val DEFAULT_FIRMWARE_GITHUB_REPO = "coredevices/PebbleOS"
        private const val DEFAULT_FIRMWARE_COHORTS_URL = "https://cohorts.rebble.io"
        private const val DEFAULT_HEALTH_EXPORT_DAYS = 30
        private const val DEFAULT_BATTERY_RETENTION_DAYS = 90
        private const val DEFAULT_SLEEP_GUARD_MAX_MS = 3000L
        private const val DEFAULT_NOTIFICATION_CATCH_UP_MINUTES = 60L
        private const val DEFAULT_TTS_SPEED = 100
        private val DEFAULT_APP_NAME_PLACEMENT = AppNamePlacement.SMALL

        private val MUTE_STATES = setOf("never", "always", "weekdays", "weekends")

        /** The configuration of an empty `stoandl.conf`: the `?:` fallbacks in [parse] are the one place a
         *  default is written down, so there is no second copy to drift from it. */
        fun defaults(): StoandlConfig = parse(emptyMap())

        /** The stoandl base directory, honouring `XDG_CONFIG_HOME` (falling back to `~/.config`).
         *  Holds `stoandl.conf`, the libpebble3 store (`libpebble3.db`), datalog, backups, etc. —
         *  the single source of truth for where everything lives. The libpebble3 fork resolves the
         *  same path independently (`stoandlConfigDir()`), so an `XDG_CONFIG_HOME` override moves
         *  the config and the daemon's stores together. */
        fun configDir(): File {
            val xdg = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
            val base = xdg ?: (System.getProperty("user.home") + "/.config")
            return File(base, "stoandl")
        }

        fun configFile(): File = File(configDir(), "stoandl.conf")

        fun load(file: File = configFile(), logResult: Boolean = true): StoandlConfig {
            if (!file.isFile) {
                if (logResult) log.info { "No config file at ${file.path}; using defaults" }
                return defaults()
            }
            val map = try {
                ConfFile.read(file)
            } catch (e: Exception) {
                log.warn(e) { "Failed to read config ${file.path}; using defaults" }
                return defaults()
            }
            val cfg = parse(map)
            if (logResult) logLoaded(file, cfg)
            // Dropped keys are ignored like any unknown one; this only says what replaced them.
            if (logResult && "weather.units" in map) log.warn {
                "weather.units is no longer read: weather follows the watch's units " +
                    "(stoandl health profile set units metric|imperial). Remove the line from ${file.path}."
            }
            if (logResult && "power.screen_gate" in map) log.warn {
                "power.screen_gate is no longer read: a pairing window always discovers, display on or off. " +
                    "Remove the line from ${file.path}."
            }
            if (logResult && "connection.autoswitch" in map) log.warn {
                "connection.autoswitch is no longer read: stoandl reconnects the watch you last connected; " +
                    "`stoandl watch connect <name>` switches watches. Remove the line from ${file.path}."
            }
            if (logResult && ("ble.conn_params" in map || "ble.conn_params_fast" in map)) log.warn {
                "ble.conn_params and ble.conn_params_fast are no longer read: the watch chooses its own link " +
                    "parameters. Remove the lines from ${file.path}."
            }
            return cfg
        }

        /** The config a `stoandl.conf` holding [map] describes; an absent key takes its default. */
        private fun parse(map: Map<String, String>): StoandlConfig {
            fun list(key: String, default: List<String> = emptyList()): List<String> =
                map[key]?.let(ConfList::decode) ?: default

            return StoandlConfig(
                notificationPerApp = map["notification.per_app"]?.let { parseBool(it) } ?: true,
                notificationDefaultMute = parseDefaultMute(map["notification.default_mute"]),
                notificationAppName = parseAppNamePlacement(map["notification.app_name"]),
                notificationSyncToWatch = parseBool(map["notification.sync_to_watch"]),
                notificationForward = map["notification.forward"]?.let { parseBool(it) } ?: true,
                notificationOnlyWhenLocked = parseBool(map["notification.only_when_locked"]),
                notificationSyncDismissals = map["notification.sync_dismissals"]?.let { parseBool(it) } ?: true,
                notificationRespectDnd = parseBool(map["notification.respect_dnd"]),
                notificationWindowState = parseBool(map["notification.window_state"]),
                notificationOpenAction = map["notification.open_action"]?.let { parseBool(it) } ?: true,
                notificationImages = map["notification.images"]?.let { parseBool(it) } ?: true,
                notificationCatchUpMinutes = map["notification.catch_up_minutes"]?.trim()?.toLongOrNull()
                    ?.coerceIn(0L, 1440L) ?: DEFAULT_NOTIFICATION_CATCH_UP_MINUTES,
                notificationCannedReplies = list("notification.canned_replies", DEFAULT_CANNED_REPLIES)
                    .ifEmpty { DEFAULT_CANNED_REPLIES },
                alertsEnabled = map["alerts.enabled"]?.let { parseBool(it) } ?: true,
                alertsPairing = map["alerts.pairing"]?.let { parseBool(it) } ?: true,
                alertsBluetooth = map["alerts.bluetooth"]?.let { parseBool(it) } ?: true,
                alertsExtensions = map["alerts.extensions"]?.let { parseBool(it) } ?: true,
                alertsPermissions = map["alerts.permissions"]?.let { parseBool(it) } ?: true,
                alertsBatteryFull = map["alerts.battery_full"]?.let { parseBool(it) } ?: true,
                alertsScanFailed = map["alerts.scan_failed"]?.let { parseBool(it) } ?: true,
                dialerApps = list("call.dialer_apps", DEFAULT_DIALER_APPS),
                callDndAllow = list("call.dnd_allow"),
                callAnswerOnSpeaker = parseBool(map["call.answer_on_speaker"]),
                alarmsAlerts = map["alarms.alerts"]?.let { parseBool(it) } ?: true,
                alarmsPin = parseBool(map["alarms.pin"]),
                chatEnabled = parseBool(map["chat.enabled"]),
                chatReplies = list("chat.replies", DEFAULT_CHAT_REPLIES).ifEmpty { DEFAULT_CHAT_REPLIES },
                vcardPaths = list("contacts.vcard_paths", DEFAULT_VCARD_PATHS).map(::expandTilde),
                weatherEnabled = map["weather.enabled"]?.let { parseBool(it) } ?: true,
                weatherLocations = parseWeatherLocations(list("weather.locations")),
                weatherLocationSource = parseLocationSource(map["weather.location_source"]),
                weatherLocationCommand = map["weather.location_command"]?.trim().orEmpty(),
                weatherIntervalMinutes = map["weather.interval"]?.trim()?.toLongOrNull()
                    ?.takeIf { it > 0 } ?: DEFAULT_WEATHER_INTERVAL_MINUTES,
                weatherGps = parseBool(map["weather.gps"]),
                weatherGpsDesktopId = map["weather.gps_desktop_id"]?.trim()?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_GPS_DESKTOP_ID,
                weatherGpsName = map["weather.gps_name"]?.trim()?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_GPS_NAME,
                weatherReverseGeocode = parseBool(map["weather.reverse_geocode"]),
                weatherPins = map["weather.pins"]?.let { parseBool(it) } ?: true,
                weatherBacklightSunTimes = map["weather.backlight_sun_times"]?.let { parseBool(it) } ?: true,
                weatherInterceptPkjs = parseBool(map["weather.intercept_pkjs"]),
                weatherPlaceSearch = parseBool(map["weather.place_search"]),
                geolocation = parseBool(map["geolocation.enabled"]),
                storeEnabled = parseBool(map["store.enabled"]),
                storeSources = StoreSourceId.parseList(list("store.sources")) { entry ->
                    log.warn { "Ignoring store.sources entry '$entry' (expected core or rebble, each once)" }
                },
                storeCheckUpdates = parseBool(map["store.check_updates"]),
                // `watch.<prefId> = value` keys are applied to the watch's settings BlobDB.
                watchPrefs = map.entries
                    .filter { it.key.startsWith("watch.") && it.key.length > "watch.".length }
                    .associate { it.key.removePrefix("watch.") to it.value }
                    .filterValues { it.isNotEmpty() },
                // On by default; only an explicit falsey value disables it.
                musicControl = map["music.enabled"]?.let { parseBool(it) } ?: true,
                musicVolume = parseMusicVolume(map["music.volume"]),
                musicVolumeUpCommand = map["music.volume_up_command"]?.trim().orEmpty(),
                musicVolumeDownCommand = map["music.volume_down_command"]?.trim().orEmpty(),
                musicSeekWhenAvailable = map["music.seek_when_available"]?.let { parseBool(it) } ?: true,
                appsOrderFacesByLastUsed = map["apps.order_faces_by_last_used"]?.let { parseBool(it) } ?: false,
                calendarEnabled = map["calendar.enabled"]?.let { parseBool(it) } ?: true,
                calendarIcsPaths = list("calendar.ics_paths").map(::expandTilde),
                calendarDiscover = parseBool(map["calendar.discover"]),
                calendarIcalUrls = list("calendar.ical_urls"),
                calendarCalDav = parseCalDav(list("calendar.caldav")),
                calendarSyncIntervalMinutes = map["calendar.sync_interval"]?.trim()?.toLongOrNull()
                    ?.takeIf { it > 0 } ?: DEFAULT_CALENDAR_INTERVAL_MINUTES,
                calendarReminders = map["calendar.reminders"]?.let { parseBool(it) } ?: true,
                calendarShowDeclined = parseBool(map["calendar.show_declined"]),
                calendarPinColors = map["calendar.pin_colors"]?.let { parseBool(it) } ?: true,
                calendarReminderVibe = map["calendar.reminder_vibe"]?.trim()?.takeIf { it.isNotEmpty() },
                calendarTodos = map["calendar.todos"]?.trim()?.let(::expandTilde).orEmpty(),
                voiceBackend = parseVoiceBackend(map["voice.backend"]),
                voiceFallbackBackend = parseVoiceBackend(map["voice.fallback_backend"]),
                voiceLocalModel = map["voice.local_model"]?.trim().orEmpty(),
                voiceCommand = map["voice.command"]?.trim().orEmpty(),
                voiceUrl = map["voice.url"]?.trim().orEmpty(),
                voiceHttpModel = map["voice.http_model"]?.trim().orEmpty(),
                voiceLanguage = map["voice.language"]?.trim()?.takeIf { it.isNotEmpty() } ?: "auto",
                voiceSaveAudio = parseBool(map["voice.save_audio"]),
                ttsBackend = parseVoiceBackend(map["tts.backend"]),
                ttsLocalVoice = map["tts.local_voice"]?.trim().orEmpty(),
                ttsSpeed = map["tts.speed"]?.trim()?.toIntOrNull()?.coerceIn(50, 200) ?: DEFAULT_TTS_SPEED,
                ttsCommand = map["tts.command"]?.trim().orEmpty(),
                ttsUrl = map["tts.url"]?.trim().orEmpty(),
                ttsHttpModel = map["tts.http_model"]?.trim().orEmpty(),
                ttsHttpVoice = map["tts.http_voice"]?.trim().orEmpty(),
                pluginsEnabled = parseBool(map["plugins.enabled"]),
                pluginsPermissionPolicy = when (map["plugins.permission_policy"]?.trim()?.lowercase()) {
                    "always_ask" -> PermissionPolicyMode.ALWAYS_ASK
                    "never_ask" -> PermissionPolicyMode.NEVER_ASK
                    else -> PermissionPolicyMode.ASK_IF_EXFILTRATING
                },
                pluginsAskLegacyApps = parseBool(map["plugins.ask_legacy_apps"]),
                pluginsComplications = parseComplications(list("plugins.complications", ComplicationSlot.entries(ComplicationSlot.DEFAULTS))),
                pluginsPreferred = PreferredSources.choices(list("plugins.preferred")) { entry ->
                    log.warn { "Ignoring plugins.preferred entry '$entry' (expected category/item=<plugin uuid>)" }
                },
                datalog = parseBool(map["datalog.enabled"]),
                firmwareGithub = parseBool(map["firmware.github"]),
                firmwareGithubRepo = map["firmware.github_repo"]?.trim()?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_FIRMWARE_GITHUB_REPO,
                firmwareGithubPrereleases = parseBool(map["firmware.github_prereleases"]),
                firmwareCohorts = parseBool(map["firmware.cohorts"]),
                firmwareCohortsUrl = map["firmware.cohorts_url"]?.trim()?.trimEnd('/')
                    ?.takeIf { it.isNotEmpty() } ?: DEFAULT_FIRMWARE_COHORTS_URL,
                firmwareNotify = map["firmware.notify"]?.let { parseBool(it) } ?: true,
                firmwareAutoUpdate = parseBool(map["firmware.auto_update"]),
                firmwareAutoUpdateWindow = map["firmware.auto_update_window"]?.trim().orEmpty(),
                languageDownload = parseBool(map["language.download"]),
                languageAutoUpdate = parseBool(map["language.auto_update"]),
                developerAutostart = parseBool(map["developer.autostart"]),
                healthSync = map["health.sync"]?.let { parseBool(it) } ?: true,
                healthExport = map["health.export"]?.let { parseBool(it) } ?: true,
                healthExportSamples = parseBool(map["health.export_samples"]),
                // Default TRUE, so only an explicit falsey value disables it — a bare parseBool() would
                // read an absent key as false and contradict defaults(), conf.example and the docs.
                classicDiscover = map["classic.discover"]?.let { parseBool(it) } ?: true,
                connectionDisconnectPersists = map["connection.disconnect_persists"]?.let { parseBool(it) } ?: true,
                powerSleepGuard = map["power.sleep_guard"]?.let { parseBool(it) } ?: true,
                powerSleepGuardMaxMs = map["power.sleep_guard_max_ms"]?.trim()?.toLongOrNull()
                    ?.coerceIn(0L, 4500L) ?: DEFAULT_SLEEP_GUARD_MAX_MS,
                powerPauseDatalogScreenOff = parseBool(map["power.pause_datalog_screen_off"]),
                powerQuietTimeLinkOff = parseBool(map["power.quiet_time_link_off"]),
                healthExportDays = map["health.export_days"]?.trim()?.toIntOrNull()
                    ?.takeIf { it > 0 } ?: DEFAULT_HEALTH_EXPORT_DAYS,
                batteryHistory = map["battery.history"]?.let { parseBool(it) } ?: true,
                batteryHeartbeat = map["battery.heartbeat"]?.let { parseBool(it) } ?: true,
                batteryRetentionDays = map["battery.retention_days"]?.trim()?.toIntOrNull()
                    ?.takeIf { it > 0 } ?: DEFAULT_BATTERY_RETENTION_DAYS,
                dndSync = parseDndSync(map["dnd.sync"]),
                appearanceFollowDesktop = parseBool(map["appearance.follow_desktop"]),
                extensionsEnabled = parseList(map["extensions.enabled"]),
                extensionConfig = parseExtensionConfig(map),
            )
        }

        private fun logLoaded(file: File, cfg: StoandlConfig) {
            log.info {
                "Config loaded from ${file.path}: " +
                    "perApp=${cfg.notificationPerApp}, defaultMute=${cfg.notificationDefaultMute}, " +
                    "appName=${cfg.notificationAppName.token}, " +
                    "syncToWatch=${cfg.notificationSyncToWatch}, catchUp=${cfg.notificationCatchUpMinutes}min, " +
                    "cannedReplies=${cfg.notificationCannedReplies}, " +
                    "dialerApps=${cfg.dialerApps}, vcardPaths=${cfg.vcardPaths}, " +
                    "weatherLocations=${cfg.weatherLocations.map { it.name }}, " +
                    "weatherIntervalMinutes=${cfg.weatherIntervalMinutes}, " +
                    "weatherGps=${cfg.weatherGps}, weatherPins=${cfg.weatherPins}, weatherBacklightSunTimes=${cfg.weatherBacklightSunTimes}, weatherLocationSource=${cfg.weatherLocationSource}, " +
                    "geolocation=${cfg.geolocation}, " +
                    (if (cfg.storeEnabled) "store=${cfg.storeSources.joinToString("+") { it.token }.ifEmpty { "none chosen" }}" +
                        (if (cfg.storeCheckUpdates) " (update check)" else "") + ", " else "") +
                    "watchPrefs=${cfg.watchPrefs.keys}, musicControl=${cfg.musicControl}, " +
                    "musicVolume=${cfg.musicVolume}, calendarIcsPaths=${cfg.calendarIcsPaths}, " +
                    "calendarDiscover=${cfg.calendarDiscover}, calendarIcalUrls=${cfg.calendarIcalUrls.size}, " +
                    "calendarCalDav=${cfg.calendarCalDav.size}, calendarSyncIntervalMinutes=${cfg.calendarSyncIntervalMinutes}, " +
                    "datalog=${cfg.datalog}, firmwareGithub=${cfg.firmwareGithub}" +
                    (if (cfg.firmwareGithub) " (repo=${cfg.firmwareGithubRepo}, prereleases=${cfg.firmwareGithubPrereleases})" else "") +
                    ", firmwareCohorts=${cfg.firmwareCohorts}" +
                    (if (cfg.firmwareCohorts) " (url=${cfg.firmwareCohortsUrl})" else "") +
                    (if (cfg.firmwareGithub || cfg.firmwareCohorts) ", firmwareNotify=${cfg.firmwareNotify}, firmwareAutoUpdate=${cfg.firmwareAutoUpdate}" +
                        (if (cfg.firmwareAutoUpdate && cfg.firmwareAutoUpdateWindow.isNotEmpty()) " (${cfg.firmwareAutoUpdateWindow})" else "") else "") +
                    ", languageDownload=${cfg.languageDownload}" +
                    (if (cfg.languageDownload) ", languageAutoUpdate=${cfg.languageAutoUpdate}" else "") +
                    ", healthSync=${cfg.healthSync}, healthExport=${cfg.healthExport}" +
                    (if (cfg.healthExport) " (samples=${cfg.healthExportSamples}, days=${cfg.healthExportDays})" else "") +
                    ", battery=history:${cfg.batteryHistory}/heartbeat:${cfg.batteryHeartbeat}" +
                    (if (cfg.batteryHistory || cfg.batteryHeartbeat) " (retention=${cfg.batteryRetentionDays}d)" else "") +
                    (if (cfg.classicDiscover) ", classicDiscover=true" else "") +
                    (if (!cfg.powerSleepGuard) ", sleepGuard=off" else if (cfg.powerSleepGuardMaxMs != DEFAULT_SLEEP_GUARD_MAX_MS) ", sleepGuardMaxMs=${cfg.powerSleepGuardMaxMs}" else "") +
                    (if (cfg.powerPauseDatalogScreenOff) ", pauseDatalogScreenOff=true" else "") +
                    (if (cfg.powerQuietTimeLinkOff) ", quietTimeLinkOff=true" else "") +
                    (if (cfg.dndSync != DndSyncMode.OFF) ", dndSync=${cfg.dndSync.name.lowercase()}" else "") +
                    (if (cfg.appearanceFollowDesktop) ", followDesktopAppearance=true" else "") +
                    (if (cfg.notificationRespectDnd) ", respectDnd=true" else "") +
                    (if (cfg.notificationWindowState) ", windowState=true" else "") +
                    (if (cfg.callDndAllow.isNotEmpty()) ", callDndAllow=${cfg.callDndAllow.size}" else "") +
                    (if (cfg.callAnswerOnSpeaker) ", answerOnSpeaker=true" else "") +
                    (if (!cfg.alarmsAlerts) ", alarmAlerts=off" else "") +
                    (if (cfg.alarmsPin) ", alarmPin=true" else "") +
                    (if (cfg.chatEnabled) ", chat=true" else "") +
                    (if (!cfg.alertsEnabled) ", alerts=off"
                     else listOfNotNull(
                         if (!cfg.alertsPairing) "pairing" else null,
                         if (!cfg.alertsBluetooth) "bluetooth" else null,
                         if (!cfg.alertsExtensions) "extensions" else null,
                         if (!cfg.alertsPermissions) "permissions" else null,
                         if (!cfg.alertsBatteryFull) "battery_full" else null,
                         if (!cfg.alertsScanFailed) "scan_failed" else null,
                     ).takeIf { it.isNotEmpty() }?.let { ", alerts muted: ${it.joinToString("/")}" }.orEmpty()) +
                    (if (cfg.ttsBackend != VoiceBackend.OFF) ", tts=${cfg.ttsBackend.name.lowercase()}" else "") +
                    (if (cfg.extensionsEnabled.isNotEmpty()) ", extensions=${cfg.extensionsEnabled}" else "")
            }
        }

        /** Parse `Name:lat:lon` entries (e.g. `Berlin:52.52:13.405`). Malformed entries are dropped
         *  with a warning rather than failing the whole config load. Shared with the DE/command
         *  location source, which emits the same `Name:lat:lon` spec. */
        internal fun parseWeatherLocations(entries: List<String>): List<WeatherLocation> =
            entries.mapNotNull { entry ->
                // rsplit so a place name may itself contain ':'; the last two fields are lat/lon.
                val lastColon = entry.lastIndexOf(':')
                val prevColon = if (lastColon > 0) entry.lastIndexOf(':', lastColon - 1) else -1
                val name = if (prevColon > 0) entry.substring(0, prevColon).trim() else ""
                val lat = if (prevColon > 0) entry.substring(prevColon + 1, lastColon).trim().toDoubleOrNull() else null
                val lon = if (lastColon > 0) entry.substring(lastColon + 1).trim().toDoubleOrNull() else null
                if (name.isEmpty() || lat == null || lon == null) {
                    log.warn { "Ignoring malformed weather.locations entry '$entry' (expected Name:lat:lon)" }
                    null
                } else {
                    WeatherLocation(name, lat, lon)
                }
            }

        /** Parse `plugins.complications` (`category/item[index].property`, `-` for an empty slot) into the
         *  slots. A malformed entry leaves its slot empty with a warning, so the slots after it keep their place. */
        internal fun parseComplications(entries: List<String>): List<ComplicationSlot?> =
            ComplicationSlot.slots(entries) { entry ->
                log.warn { "Ignoring plugins.complications entry '$entry' (expected category/item[index].property, " +
                    "at most ${ComplicationSlot.SLOT_COUNT})" }
            }

        /** Parse `id|url|username` CalDAV entries. The password is no longer in config — it lives in the
         *  secret store keyed by the id (managed via the GUI / `stoandl calendar` CLI). Both id and url
         *  are required; a legacy `url|user|password` entry (id missing) is dropped with a warning so it
         *  can be re-added securely. */
        private fun parseCalDav(entries: List<String>): List<CalDavAccount> = entries.mapNotNull { entry ->
            val parts = entry.split('|')
            val id = parts.getOrNull(0)?.trim().orEmpty()
            val url = parts.getOrNull(1)?.trim().orEmpty()
            if (id.isEmpty() || url.isEmpty()) {
                log.warn { "Ignoring malformed calendar.caldav entry (expected id|url|username) — re-add it from the GUI" }
                null
            } else {
                CalDavAccount(id, url, parts.getOrElse(2) { "" }.trim())
            }
        }

        private fun parseBool(raw: String?): Boolean =
            raw?.trim()?.lowercase() in setOf("true", "yes", "1", "on")

        private fun parseVoiceBackend(raw: String?): VoiceBackend = when (raw?.trim()?.lowercase()) {
            "local" -> VoiceBackend.LOCAL
            "command" -> VoiceBackend.COMMAND
            "http" -> VoiceBackend.HTTP
            else -> VoiceBackend.OFF
        }

        private fun parseDefaultMute(raw: String?): String = when (val v = raw?.trim()?.lowercase()) {
            null, "" -> "never"
            in MUTE_STATES -> v
            else -> {
                log.warn { "Unknown notification.default_mute '$raw'; defaulting to never" }
                "never"
            }
        }

        private fun parseAppNamePlacement(raw: String?): AppNamePlacement =
            if (raw.isNullOrBlank()) DEFAULT_APP_NAME_PLACEMENT
            else AppNamePlacement.parse(raw) ?: DEFAULT_APP_NAME_PLACEMENT.also {
                log.warn { "Unknown notification.app_name '$raw'; defaulting to ${it.token}" }
            }

        private fun parseMusicVolume(raw: String?): MusicVolumeMode = when (raw?.trim()?.lowercase()) {
            null, "", "system", "master" -> MusicVolumeMode.SYSTEM
            "player", "mpris", "app" -> MusicVolumeMode.PLAYER
            else -> {
                log.warn { "Unknown music.volume '$raw'; defaulting to system" }
                MusicVolumeMode.SYSTEM
            }
        }

        private fun parseList(raw: String?): List<String> =
            ConfList.decode(raw).distinct()

        /** Gather the `extension.<name>.<key> = value` settings into name → {key → value}. `%h`/`~` in
         *  values expand to home. The keys (incl. `cmd`) are resolved against the ext dir at spawn time. */
        private fun parseExtensionConfig(map: Map<String, String>): Map<String, Map<String, String>> {
            val out = HashMap<String, MutableMap<String, String>>()
            map.entries.forEach { (k, v) ->
                if (!k.startsWith("extension.")) return@forEach
                val rest = k.removePrefix("extension.")
                val dot = rest.indexOf('.')
                if (dot <= 0) return@forEach
                val name = rest.substring(0, dot)
                val key = rest.substring(dot + 1)
                out.getOrPut(name) { LinkedHashMap() }[key] = expandHome(v)
            }
            return out
        }

        private fun parseDndSync(raw: String?): DndSyncMode = when (raw?.trim()?.lowercase()) {
            null, "", "off", "false", "no", "none" -> DndSyncMode.OFF
            "to_watch", "watch", "host_to_watch" -> DndSyncMode.TO_WATCH
            "to_host", "host", "watch_to_host" -> DndSyncMode.TO_HOST
            "both", "true", "yes", "on" -> DndSyncMode.BOTH
            else -> {
                log.warn { "Unknown dnd.sync '$raw'; defaulting to off" }
                DndSyncMode.OFF
            }
        }

        private fun parseLocationSource(raw: String?): WeatherLocationSource =
            when (raw?.trim()?.lowercase()) {
                null, "", "manual", "none" -> WeatherLocationSource.MANUAL
                "gnome", "phosh", "gsettings" -> WeatherLocationSource.GNOME
                "command", "cmd" -> WeatherLocationSource.COMMAND
                else -> {
                    log.warn { "Unknown weather.location_source '$raw'; defaulting to manual" }
                    WeatherLocationSource.MANUAL
                }
            }

        private fun expandTilde(p: String): String =
            if (p == "~" || p.startsWith("~/")) System.getProperty("user.home") + p.substring(1) else p

        /** Expand `~`/`~/…` and the systemd-style `%h` specifier to the home directory (used in
         *  extension command tokens and config values). */
        private fun expandHome(p: String): String {
            val home = System.getProperty("user.home")
            return expandTilde(p).replace("%h", home)
        }
    }
}
