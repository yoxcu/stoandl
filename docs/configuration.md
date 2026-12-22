# Configuration

stoandl reads an optional config file at:

```
$XDG_CONFIG_HOME/stoandl/stoandl.conf      # default: ~/.config/stoandl/stoandl.conf
```

A missing or unreadable file is fine — the daemon falls back to defaults.

**Edits apply live.** The daemon watches the file: about half a second after it changes (an editor's save,
`sed -i`, `stoandl restore`), it re-reads it and applies what changed, as if each key had been set with
`stoandl daemon set`. The log names each change (`Config weather.enabled: 'true' → 'false'`) and the GUI
follows. You rarely need to edit it by hand, though: almost every key below is also settable from the GUI
(Settings, one page per topic) or the CLI:

```sh
stoandl daemon list                    # every key and its current value, grouped by page › section
stoandl daemon get weather.interval    # the value; its description, default, when it matters and what it contacts on stderr
stoandl daemon set weather.interval 15
stoandl daemon restart                 # restart through the service manager (systemd)
```

Those go through the daemon, which validates the value, writes it, reloads, and re-applies the affected
subsystem — no restart. Six keys are the exception because they decide startup wiring
(`notification.sync_to_watch`, `chat.enabled`, `classic.discover`, `datalog.enabled`, `power.sleep_guard`,
`power.sleep_guard_max_ms`); they are marked **Needs a daemon restart** below, the GUI says "(after
restart)" on the row and offers *Restart now*, `stoandl daemon` prints `(restart)` next to them, and a
hand edit of one logs "applies after stoandl restarts". `watch.<id>` pins apply on the next connect.
[docs/settings-parity.md](settings-parity.md) records why, per key.

A combo setting (`notification.default_mute`, `music.volume`, `dnd.sync`, …) takes its `stoandl.conf`
token (`never`, `system`, `to_watch`, …) or the label the GUI shows. The labels were reworded in 2026-10
(`New apps start: Unmuted / Muted / Muted on weekdays / Muted at weekends`, `System volume` / `Player
volume`, `None` / `GNOME Weather` / `A command` for the weather place source, `Desktop → watch` / `Watch →
desktop` / `Both ways` for `dnd.sync`, `When data could leave` for the plugin policy); the tokens are
unchanged, so a script that passes an old label (`To watch`, `System`, `Manual`, `Weekdays`, …) to
`stoandl daemon set` must use the token or the new label.

The service allows 5 starts within 5 minutes, and manual restarts count towards that. A 6th restart
inside the window leaves the daemon stopped. `systemctl --user reset-failed stoandl` clears the limit
(see [README → Logging & reporting bugs](../README.md#logging--reporting-bugs)).

Syntax is `key = value`, `#` starts a comment, and list values are comma-separated; write `\,` for a
comma inside an item (`\\` for a backslash; any other backslash is literal, so older files read
unchanged). A starter file is shipped at [`packaging/stoandl.conf.example`](../packaging/stoandl.conf.example).

## Keys

| Key | Type | Default | Meaning |
|-----|------|---------|---------|
| `notification.per_app` | bool | `true` | Track every observed desktop app in a per-app store and enforce its mute state host-side before sending (dropped before it crosses BLE). Exact-match, stateful, schedulable — managed at runtime with `stoandl notif` (see [Per-app notification settings](#per-app-notification-settings)). It doesn't govern the global mute: `stoandl notif mute-all <30m\|1h\|2d\|today>` is a separate temporary mute over every app that works whatever this says. |
| `notification.default_mute` | string | `never` | Mute state for a newly observed app: `never` (deliver), `always` (mute), or the day-of-week schedules `weekdays` / `weekends`. |
| `notification.app_name` | string | `small` | Where a notification's app name goes on the watch: `small` (a small line under the title), `subtitle` (the large bold line under the title), `header` (the AppName attribute: a small line above the title; on a Pebble Time 2 with PebbleOS 4.48 or later the banner at the top, except for a messaging or email app, or a message naming a sender, which shows the person or chat there and no app name; on every firmware the watch's notification history titles a row from an app without an icon of its own with it) or `off`. A source's own subtitle (an extension's) keeps the subtitle slot, and the app name is left out when it would repeat the title or that subtitle. On a Time 2 with 4.48 or later a message's subtitle equal to its sender is left out (the watch shows the sender in the banner) and `subtitle` puts a messaging or email app's name on the small line instead, so the person stays the card's title. An app can override it (`stoandl notif style <app> --app-name`, see [Per-app notification settings](#per-app-notification-settings)). Also used for stoandl's own firmware-update notification. |
| `notification.sync_to_watch` | bool | `false` | Sync the per-app list + mute states to the watch (libpebble3 `NotificationAppItem` → BlobDB). **Off by default** — current Core/PebbleOS firmware has no per-app notification UI on the watch, so the records surface nowhere; mute is enforced host-side regardless. Opt-in for firmware that does surface it. Watch-link only, no web egress. **Needs a daemon restart.** |
| `notification.forward` | bool | `true` | Master switch for forwarding desktop/extension notifications to the watch: the first row of the GUI's Settings → Notifications (the Alerts and Watch tabs show a "Forwarding is off" banner with *Turn on*); `stoandl sync disable notifications` is an alias. When off, every notification is dropped host-side at the send choke point. Calls and firmware prompts use their own paths and are unaffected. |
| `notification.only_when_locked` | bool | `false` | Forward only while nobody is using the host: its display is off (DRM DPMS, see `power.pause_datalog_screen_off`) **or** the user's graphical session is locked (logind `LockedHint` on the user's display session, set by KScreenLocker / GNOME Shell). The official app's "Always send notifications" switched off. Still forwarded while in use: critical-urgency notifications (FDO `urgency` 2, portal/GTK priority `urgent`: alarms, a dialer's incoming-call notification), allow-filter matches and `stoandl notif test`; calls use the native call screen and are never gated. Unknown state (no graphical logind session, logind unreachable or slower than 1 s) forwards. A locker that doesn't set `LockedHint` (swaylock) is only seen through the display going off. Local only. Read live. |
| `notification.images` | bool | `true` | Show pictures a notification carries on watches that can (Pebble Time 2 / Round 2, firmware 4.35+): a photo an extension attaches (Matrix), the first image file in a desktop notification's `x-kde-urls` (Spectacle screenshots), a web notification's image on Plasma (`<img>` in the body). Sender avatars (`image-data`, portal/GTK icons) are never sent. The pictures are kept, at most 32, in `~/.cache/stoandl/images/notifications`, deleted with their notification, and all deleted when this is switched off. An app can keep its own pictures off (`stoandl notif images <app> off`, see [Per-app notification settings](#per-app-notification-settings)). Local only. Read live. |
| `notification.sync_dismissals` | bool | `true` | Clear a notification from the watch when it's dismissed on the desktop or phone: closed by the user or the app (`NotificationClosed` reason 2 or 3), withdrawn through the portal or `org.gtk.Notifications`, or closed by an extension. A popup that only times out (reason 1) stays. The watch marks the item dismissed. Read live. On PebbleOS 4.46 or later the watch setting Sync Notification Dismissals (`notifDismissalSync`, see [Watch settings](#watch-settings-advanced)) also takes such an item, and what was dismissed or replied to on the wrist, out of the watch's notification history; the firmware then doesn't show a notification re-sent under the same id after it was dismissed. |
| `notification.window_state` | bool | `false` | Ask the watch to report which notification its window shows (PebbleOS 4.40+, the `SupportsNotificationWindowState` capability, libpebble3's `notificationWindowState`): the watch then reports each notification it opens, changes to or closes, and stoandl tells that notification's owner (an extension's [`onDisplayed`](extensions.md#ondisplayed-and-replytodisplayed); nothing for a desktop notification, which has no "seen" to report). An extension can also reply to the notification on screen (`replyToDisplayed`). The capability is offered in the connection handshake, so a change applies from the watch's next connection. Local only. |
| `notification.respect_dnd` | bool | `false` | Respect this device's Do Not Disturb on a watch that takes no watch settings from stoandl (one without BlobDB versioning: Pebble Time, Time Steel and other classic models): while the desktop is in Do Not Disturb (GNOME's `show-banners`, Plasma's `Inhibited`, read per notification and per call), libpebble3 drops the notifications stoandl marks silent and keeps calls off the watch unless `call.dnd_allow` lists them. Urgent notifications (alarms, a dialer's incoming call) are never marked silent. A watch that takes watch settings ignores this key and uses its own Respect Phone Do Not Disturb setting (`notifRespectPhoneSilence`) instead, which delivers such notifications into the history without popup, vibration or backlight; that setting needs PebbleOS 4.44+, so such a watch on older firmware has neither switch until it is updated; on a fresh install libpebble3 copies this key once into that setting. Independent of `dnd.sync`. Local only. Read live. |
| `notification.open_action` | bool | `true` | Offer **Open** on the watch for a desktop notification that has a click action (the FDO `default` action): it opens the app as a click on the popup would, through plasmashell's `org.kde.NotificationManager.InvokeAction(id, "default")` (every Plasma since 5.19, probed at start like the other wrist actions). Not on GNOME (GNOME Shell lets no other client invoke an action) nor for portal/GTK notifications. On Wayland the app gets no activation token, so KWin may only mark it as wanting attention instead of raising it. Local only. Read live. |
| `notification.catch_up_minutes` | number | `60` | How far back (minutes) a reconnecting watch catches up on notifications it hasn't received — those posted while it was disconnected. Never older than the daemon's start or the watch's pairing; `0` = only notifications posted after the connection came up (libpebble3's default). 0–1440. Applies from the next connection (no restart). See [Missed notifications](#missed-notifications-catch-up). |
| `notification.canned_replies` | list | `Ok, Yes, No, Call me, Call you later` | The watch's Reply list for desktop notifications that take a reply (Plasma with the `InvokeReply` patch, see [features.md → Reply to desktop notifications](features.md#reply-to-desktop-notifications)) and for extensions that don't send their own. Whole items are kept while the NUL-joined list fits the firmware's 512 bytes; empty = the firmware's list. A reply with a comma escapes it: `Sure\, see you then`. |
| `alerts.enabled` | bool | `true` | Master switch for the alerts stoandl raises **about itself** (pairing trouble, a Bluetooth scan blocking reconnects, an extension needing setup, permission requests, a fully charged watch, a pairing window that can't search) — as opposed to forwarded app notifications. Most show on the desktop only; permission prompts and the full-battery alert also show on the watch. Muting an alert silences the popup only; the condition is still logged at WARN, so it never hides a diagnosis. The firmware-update alert has its own key (`firmware.notify`) because it also drives a *watch* notification. |
| `alerts.pairing` | bool | `true` | Alert when a watch keeps connecting-then-dropping (unpaired on the watch) or its pairing was removed on this host — each with the action that fixes it (Re-pair / Pair). Without it a watch can silently stop reconnecting forever. |
| `alerts.bluetooth` | bool | `true` | Alert when another process' Bluetooth discovery is monopolising the adapter's scanner, which blocks the watch from reconnecting. |
| `alerts.extensions` | bool | `true` | Alert when an installed extension requires configuration before it can start ("<name> needs setup", saying where to set it up), and when one kept crashing and was stopped ("<name> stopped", with its last error line and a *Restart* button). |
| `alerts.permissions` | bool | `true` | When an app asks for a permission (`plugins.enabled`), prompt with Allow / Deny on the watch and the desktop. Off: answer with `stoandl perms` or in the GUI; until answered, the app is refused. |
| `alerts.battery_full` | bool | `true` | A connected watch reached 100 % on the charger: alert on the watch and the desktop, once per charge (re-armed when it falls to 97 % or below; a watch already full when it connects doesn't alert). BLE watches use their GATT battery level; Classic-era watches have none, so theirs comes from the hourly analytics heartbeat and can be up to an hour late. On by default, as in the official app. |
| `alerts.scan_failed` | bool | `true` | A pairing window's scan keeps failing because Bluetooth discovery won't start (adapter not ready, BlueZ refusing it): a desktop alert, once per window and only when the failure repeats. `stoandl watch pair` and the GUI's pairing status show the error either way (`Scan failed, retrying — …`, and a timed-out window names it), and it is logged at WARN. On by default, as in the official app, which shows the error. |
| `call.dialer_apps` | list | `calls` | Dialer apps, by app name or desktop-entry id (exact, case-insensitive). Their notifications are held back from the watch while a phone call has the watch (its native call screen replaces them); their other notifications, such as Missed call, still arrive. Their title is a fallback caller name. `calls` is GNOME Calls; Plasma Mobile's Phone app shows calls full-screen and needs no entry. Don't list Spacebar: it is Plasma Mobile's SMS app, and an SMS (with its Reply) would be held back during calls. |
| `call.dnd_allow` | list | _(empty)_ | Callers that still ring the watch while this device is in Do Not Disturb: numbers, matched on their last digits like caller ID (`+49 170 1234567` matches `0170 1234567`; a number or caller under nine digits only on all of them), or contact names from `contacts.vcard_paths`, case-insensitive. A NeoChat call has no number: an entry matches the caller's name as NeoChat shows it, or their Matrix ID, case-insensitive (NeoChat's own Do Not Disturb setting doesn't count here). Applies only while the watch respects Do Not Disturb: a watch that takes watch settings through `notifRespectPhoneSilence` (PebbleOS 4.44+; below it, never), one that takes none (Pebble Time, Time Steel) through `notification.respect_dnd`; other calls then stay off the watch, and a missed one still becomes a timeline pin. A check slower than 0.5 s lets the call ring. Local only. Read per call. |
| `call.answer_on_speaker` | bool | `false` | Move a call answered on the watch to the loudspeaker, half a second after it becomes active: through Plasma Dialer's daemon when it runs (`org.kde.telephony.DialerUtils.setSpeakerMode`, which switches callaudiod itself, so the call screen's speaker button shows it), else through callaudiod (`org.mobian_project.CallAudio.EnableSpeaker` on the session bus; GNOME Calls routes call audio through it). Without the dialer, switching on callaudiod directly would leave Plasma Dialer's button off while the speaker is on. Not while a headset or Bluetooth audio is in use (`pactl`: a `bluez_output.*` default sink or an active headphones/headset port), nor when that can't be told (no `pactl`). Without either the call stays on the earpiece and the log says so. A NeoChat call is switched by NeoChat itself (`org.kde.neochat.Call.SetSpeakerphone`), with the same headset check. Calls answered on the phone are left alone. Local only. Read per call. |
| `alarms.alerts` | bool | `true` | KClock's (KDE's clock) alarms and timers on the watch: one alert per ring with its name, the alarm's time or the timer's length, five long buzzes, and *Snooze*/*Stop* (a timer: *Stop*). It reads `org.kde.kclockd` on the session bus and never starts it. The alert goes the way of every notification, under the app name *Clock* (per-app mute, filters, `notification.forward`), but is urgent: it passes this device's Do Not Disturb and `notification.only_when_locked` (the watch's own Quiet Time still silences it). The wrist's *Dismiss* stops the ring too; when it stops on this device, or the alarm's ring duration is over, the card is cleared. KClock's own notification for the same ring isn't forwarded then. Live; local only. |
| `alarms.pin` | bool | `false` | KClock's next alarm (a snooze included) as one pin on the watch's timeline, moved when the next alarm changes and removed when no alarm is on or KClock's daemon isn't running. Independent of `alarms.alerts`. Live; local only. |
| `chat.enabled` | bool | `false` | The watch's Send Text app (PebbleOS) sends real SMS through ModemManager: pick a favourite (`stoandl chat`, the GUI's Chat card), dictate or pick a reply, and stoandl creates the message on the modem's `Messaging` interface, sends it (up to 60 s) and deletes it from the modem again. The phone claims `SupportsSendTextApp` and the app shows on the watch while a modem with `Messaging` is enabled (followed through ModemManager's signals, no polling); a polkit refusal reads `needs-permission` in `stoandl chat status` and keeps the app off the watch for 10 minutes, then the next message tries again. A favourite keeps its number as written; the message goes to it without the separators (`+49 170 123-4567` → `+491701234567`). The watch says "Sending…" after 4 s and reports the outcome later as a notification. No internet egress, but the carrier may charge per message, and the messages don't appear in Spacebar's or Chatty's history. Restart-scoped. |
| `chat.replies` | list | `What's up?, On the way!, Ready?, I'm here., Where are you?` | The replies the Send Text app offers besides dictation (libpebble3's `chatCannedResponses`). Empty uses the default. Live. |
| `contacts.vcard_paths` | list | `~/.local/share/kpeoplevcard` | vCard files (`.vcf`, `.vcard`) or folders, searched recursively, for caller-ID resolution. Hidden files and folders are skipped. `~` expands to `$HOME`. The default is Plasma Mobile's phonebook; a missing folder is simply empty. |
| `music.enabled` | bool | `true` | Bridge desktop media players (MPRIS) to the watch's Music app — now-playing display plus play/pause, next/previous and volume from the watch. Local-only; set `false` to disable. |
| `music.volume` | string | `system` | What the watch's volume buttons control: `system` (master/output volume — auto-detects `wpctl`/`pactl`/`amixer`) or `player` (the active player's own MPRIS volume; pure D-Bus but ignored by players that don't expose it, e.g. most browsers). |
| `music.volume_up_command` | string | _(empty)_ | For `music.volume = system`: an explicit shell command to raise volume, overriding the auto-detected backend. Only used if **both** up and down are set. |
| `music.volume_down_command` | string | _(empty)_ | The matching volume-down command (see above). |
| `music.seek_when_available` | bool | `true` | In a player that can seek but has no next/previous track (podcasts, audiobooks, a single video), the watch's next/previous seek 15 s forward/back and the watch shows fast-forward/rewind icons. `false` = they always skip (official app: "Seek instead of Skip for Podcasts"). Live. |
| `weather.locations` | list | _(empty)_ | Locations to fetch weather for, each as `Name:lat:lon` (e.g. `Berlin:52.52:13.405`). Merged with `weather.location_source`. |
| `weather.location_source` | string | `manual` | Where extra locations come from: `manual` (only the list above), `gnome` (read GNOME/Phosh's weather GSettings), or `command` (run `weather.location_command`). |
| `weather.location_command` | string | _(empty)_ | For `weather.location_source = command`: a shell command that prints `Name:lat:lon` lines. |
| `weather.interval` | number | `30` | Minutes between weather refreshes. A failed refresh is retried after 30 s, 1 min, 5 min and 15 min, then every interval. |
| `weather.gps` | bool | `false` | Add a GeoClue2 **current location** entry (shown first on the watch) alongside the fixed locations. Neighborhood-level accuracy (cell tower, Wi-Fi already seen), so no GPS; a fix up to 45 min old is reused. |
| `weather.gps_desktop_id` | string | `stoandl` | GeoClue `DesktopId` — must match the allow-list entry in `/etc/geoclue/geoclue.conf` (see below). |
| `weather.gps_name` | string | `Current location` | Label for the GPS entry (used as-is unless `weather.reverse_geocode` is on). |
| `weather.reverse_geocode` | bool | `false` | Reverse-geocode GPS coordinates to a place name via OSM Nominatim. Off by default — it discloses your coordinates to a third-party web service. |
| `weather.pins` | bool | `true` | Also emit weather **timeline pins** (a sunrise + sunset pin per day, today … +2 days) for the primary location. On by default whenever weather is enabled; set `false` to keep the Weather app but leave the timeline clear. |
| `weather.backlight_sun_times` | bool | `true` | After each weather refresh, write today's sunrise and sunset at the primary location (the GPS current location if on, else the first location) into the watch's night-backlight times (`lightColorSunriseMinute`/`lightColorSunsetMinute`, in this device's time zone), as the official app does. Only acts while the watch's *Change Backlight Color at Night* is on and its time zone isn't set by hand: Pebble Time 2 (RGB backlight), PebbleOS 4.42+. While weather sync sets them (it runs, with a place, a source or GPS, and the watch's night colour is on and its time zone not set by hand), `watch.lightColorSunriseMinute`/`SunsetMinute` pins are skipped and the GUI shows the two times read-only; otherwise they are yours to set. Contacts nothing of its own. |
| `weather.intercept_pkjs` | bool | `false` | Answer the weather APIs classic watchfaces call from PKJS (Yahoo YQL, dead since 2019; OpenWeatherMap 2.5 when OWM rejects the app's own key) from Open-Meteo, in the shape each API returned. Place names are looked up with Open-Meteo geocoding (a `weather.locations` name answers without a lookup); coordinates are named via `weather.reverse_geocode` if on, else the nearest `weather.locations` entry within 10 km. Off by default — it sends the watchface's coordinates or place name to a web service. Location-based watchfaces also need `geolocation.enabled`. Read live. |
| `weather.place_search` | bool | `false` | Let `stoandl weather search <city>` and the GUI's *Find a location* look a city up by name (Open-Meteo geocoding) to add it to `weather.locations`; the found coordinates are rounded to 4 decimals and a same-named entry is replaced. Off by default — it sends the typed name to a web service, and only when you search. Refused while `weather.enabled` is off. Read live. |
| `weather.enabled` | bool | `true` | Master switch for weather sync, the first row of the GUI's Settings → Weather (`stoandl sync enable\|disable weather` is an alias). Weather runs only when this is on **and** a source is configured — turning it off stops the sync while leaving the locations in place. |
| `geolocation.enabled` | bool | `false` | Expose the device's GeoClue2 position to watchapps (`navigator.geolocation` in PKJS, location-aware sports/GPS apps). Off by default — it shares your location with whatever watchapp asks. Shares weather's GeoClue provider (one client at a time, one fix cache) and its `weather.gps_desktop_id` identity. See [Geolocation](#geolocation). |
| `store.enabled` | bool | `false` | The app store (`stoandl store`, the GUI's Store tab): search, app pages, pictures and installs from the stores in `store.sources`, all through stoandl and only when you use them (plus the daily check, if on). Off by default, it contacts the chosen stores' hosts: `appstore-api.repebble.com`, `appsearch.cluster.repebble.com`, `assets.repebble.com` and `pebble-appstore-backend.497e529f13ec4afbfce4dfe3cfd3634d.r2.cloudflarestorage.com` (Pebble App Store); `appstore-api.rebble.io`, `7683ow76eq-dsn.algolia.net`, `assets2.rebble.io` and `storage.googleapis.com` (Rebble App Store). Apps installed stay when it's off, but the watch can't download one of them again until it is back on. See [App store](#app-store). Live. |
| `store.sources` | list | *(empty)* | The stores to use, first preferred: `core` (Core Devices' Pebble App Store), `rebble` (Rebble's App Store) or both. Empty: no store is contacted, so turning the store on means choosing one. An app in both shows once, from the first store listed with a build for your watch. Requires `store.enabled`. Live. |
| `store.check_updates` | bool | `false` | Once a day (first 10 minutes after stoandl starts or this is turned on), ask each chosen store about the apps installed from it (their store ids only) and say on the watch and the desktop when there are newer versions, with an Update button. Never installs on its own. Contacts `appstore-api.repebble.com` (Pebble App Store) and `appstore-api.rebble.io` (Rebble App Store), only those of the stores chosen. Requires `store.enabled`. Live. |
| `apps.order_faces_by_last_used` | bool | `false` | Move a watchface to the top of the locker order whenever it becomes the active face (libpebble3 `orderWatchfacesByLastUsed`, which the official app turns on at first run). Off by default so the order you set (`stoandl apps order`, the GUI) stays as it was. Live. |
| `plugins.enabled` | bool | `false` | Plugins: phone-side data sources and actions watchfaces and watchapps use (upstream's plugin system): the built-in ones (weather, music, calendar, phone state, watch settings, watch state, find my phone: the watch rings this device), the plugin a `.pbw` ships, and extensions that serve sources. Also turns on app permissions for every watchapp's PKJS. Off by default: no plugin code runs and nothing is fetched. While off, every permission is allowed except the watch microphone (audio streams, local capture on PebbleOS 4.43+). See [plugins.md](plugins.md). |
| `plugins.permission_policy` | string | `ask_if_exfiltrating` | When an app must ask before using a permission: `ask_if_exfiltrating` (only when the data could leave this machine), `always_ask`, or `never_ask` (everything granted; explicit denials stand), which still asks for the dangerous kind (your notifications). |
| `plugins.ask_legacy_apps` | bool | `false` | Apps made before permissions (no manifest v2) are asked too, instead of keeping internet access and what they declared. |
| `plugins.complications` | list | the official app's four | The readings watchfaces show in their complication slots, served by the built-in Preferences plugin as `preferences/complications` (faces built with the newer SDK read them): up to five `category/item[index].property` entries in slot order, `-` for an empty slot (`a,-,b` leaves slot 2 empty). The default is `weather/location[0].temperature, phone/phone_state[0].battery_level, calendar/event[0].starts_at, weather/location[0].condition`. A malformed entry leaves its slot empty (logged); the GUI and `daemon set` refuse one. Live. See [plugins.md](plugins.md#preferences). |
| `plugins.preferred` | list | _(empty)_ | The plugin that answers for a source more than one plugin serves, as `category/item=<plugin uuid>` entries (`stoandl plugins list` shows the uuids and which sources each is preferred for; the GUI's Apps & Faces → Plugins picks by name): apps that read or subscribe to the source without naming a plugin get this one. `weather/location`'s also feeds the watch's Weather app and timeline pins instead of Open-Meteo, for each place the plugin has (the built-in Weather plugin's uuid means Open-Meteo); the rest, and every place when its read fails, still come from Open-Meteo under `weather.enabled`. Empty: built-ins first, then by name. Written over libpebble3's own copy at start and on every change, so it survives `backup`/`restore`. A malformed entry is ignored (logged); the GUI and `daemon set` refuse one. Live. See [plugins.md](plugins.md#preferred-plugins). |
| `voice.backend` | string | `off` | Speech to text for the watch's dictation (voice replies, watchapps' dictation), voice messages in NeoChat's notifications (never through `http`; [voice.md](voice.md#voice-messages-in-notifications)) and extensions' voice notes: `off`, `local` (a downloaded model run by whisper.cpp, no egress), `command` (your own engine, no egress) or `http` (an OpenAI-compatible service; the audio leaves the machine). Downloading a model (`stoandl voice download`, the GUI) switches `off` to `local`. See [voice.md](voice.md). |
| `voice.fallback_backend` | string | `off` | A second engine (`local`, `command` or `http`, with the same settings as below) tried when `voice.backend` isn't ready, fails, hears nothing or doesn't answer in time. A dictation then gives the first engine 7 of the watch's 14 seconds (the official app's split) and the fallback the rest (on PebbleOS 4.47+ the watch waits again for the fallback, so each gets the full time); a file transcription keeps 7 s of its minute for the fallback. `off`, or the same as `voice.backend`, means none. `http` sends the audio off the machine. See [voice.md](voice.md#fallback). |
| `voice.local_model` | string | _(empty)_ | `voice.backend = local`: the id of a downloaded model (`stoandl voice models`: `parakeet-v3`, `parakeet-v3-small`, `whisper-small`, `whisper-base`, `whisper-turbo`). The GUI lists only downloaded ones. |
| `voice.command` | text | _(empty)_ | `voice.backend = command`: a shell command line printing the transcript of `{wav}` (16 kHz mono 16-bit WAV) in language `{lang}`. Recommended engines and command lines: [voice.md](voice.md). |
| `voice.url` | text | _(empty)_ | `voice.backend = http`: the transcription endpoint (`…/v1/audio/transcriptions`): a whisper.cpp `whisper-server`, speaches, LocalAI, or a hosted service. For a server on this device write `127.0.0.1`, not `localhost`: stoandl connects in the system's address order, which tries `::1` first and doesn't fall back, and a server listening only on IPv4 (whisper-server's default) refuses that. |
| `voice.http_model` | text | _(empty)_ | `voice.backend = http`: sent as the `model` form field when set. |
| `voice.api_key` | secret | _(unset)_ | `voice.backend = http`: a Bearer token. Set with `stoandl daemon set voice.api_key <key>` or the GUI; kept in the keyring (else the 0600 `secrets` file), never in `stoandl.conf`, and out of backups. |
| `voice.language` | text | `auto` | The language you speak: an ISO-639 code (`de`, `en`) or `auto`. |
| `voice.save_audio` | bool | `false` | Keep each dictation as a WAV in `~/.cache/stoandl/voice` (debugging). |
| `tts.backend` | string | `off` | Text to speech: reads the assistant's answers aloud on the watch speaker (Pebble Time 2, Pebble 2 Duo) and `stoandl voice say` on this device. `off`, `local` (Piper with a downloaded voice, or espeak-ng; no egress), `command` (your own engine, no egress) or `http` (an OpenAI-compatible `/v1/audio/speech` service; the text leaves the machine). Downloading a voice switches `off` to `local`. See [voice.md → Text to speech](voice.md#text-to-speech). |
| `tts.local_voice` | string | _(empty)_ | `tts.backend = local`: the id of a downloaded voice (`stoandl voice models`: `piper-de-thorsten-low`, `piper-en-kathleen-low`, …) or `espeak-ng` (offered while it is installed). The GUI lists the installed ones. Also the voice for a language no downloaded voice speaks; for German or English text stoandl picks an installed voice of that language. |
| `tts.speed` | int | `100` | Speaking rate in percent of normal, 50–200: Piper's length scale (100/speed), espeak-ng's words per minute (175 × speed/100), the HTTP `speed` field. |
| `tts.command` | text | _(empty)_ | `tts.backend = command`: a shell command line that reads the text on stdin and writes a WAV to stdout. `{lang}` is replaced by the language of the text (`de`, `en`; the system language when the text has none, else `en`). |
| `tts.url` | text | _(empty)_ | `tts.backend = http`: the speech endpoint (`…/v1/audio/speech`): speaches, LocalAI, openedai-speech, or a hosted service. Write a server on this device as `127.0.0.1`, not `localhost` (see `voice.url`). |
| `tts.http_model` | text | _(empty)_ | `tts.backend = http`: sent as `model` when set (e.g. `tts-1`). |
| `tts.http_voice` | text | _(empty)_ | `tts.backend = http`: sent as `voice` when set (e.g. `alloy`); empty = the server's default. |
| `tts.api_key` | secret | _(unset)_ | `tts.backend = http`: a Bearer token. Separate from `voice.api_key` and never inherited from it, so a key only goes to the server it was meant for. Set with `stoandl daemon set tts.api_key <key>` or the GUI; kept in the keyring (else the 0600 `secrets` file), never in `stoandl.conf`, and out of backups. |
| `calendar.ics_paths` | list | _(empty)_ | Local `.ics` files or directories (scanned for `*.ics`) to sync to the watch timeline. `~` expands to `$HOME`. No egress. Setting any `calendar.*` source enables calendar sync. |
| `calendar.discover` | bool | `false` | Auto-discover calendars the desktop keeps as local `.ics` (e.g. Calindori on Plasma Mobile, `~/.calendars`). No egress. |
| `calendar.ical_urls` | list | _(empty)_ | Published iCal feed URLs — an HTTP(S) GET of an `.ics` (e.g. a Google/Nextcloud/Outlook "secret iCal address"). **Opt-in egress.** |
| `calendar.caldav` | list | _(empty)_ | CalDAV accounts, each `id\|url\|username` (the **password is not here** — it's in the keyring/secrets store). **Don't hand-edit** — manage via the GUI (Settings → Calendars) or `stoandl calendar add/passwd/remove`. Point at an **account/principal URL** to auto-discover and sync **all** the user's calendars, or a single **collection URL** for just that one. **Opt-in egress.** |
| `calendar.sync_interval` | number | `30` | Minutes between calendar refreshes (also rolls the timeline window forward). |
| `calendar.reminders` | bool | `true` | The watch buzzes before each event (its reminders). `false` = pins only. Read live. |
| `calendar.show_declined` | bool | `false` | Events you declined still become pins. Read live. |
| `calendar.pin_colors` | bool | `true` | Each calendar's pins take the calendar's colour as their background, with legible text (libpebble3's `calendarPinColors`). The colour is CalDAV's `calendar-color`, or a calendar file's or iCal feed's `X-APPLE-CALENDAR-COLOR` (hex) or RFC 7986 `COLOR` (a CSS colour name). A file's or feed's colour is read with its events, so a new or changed one reaches the pins one sync later. `false` = uncoloured pins. Read live. |
| `calendar.reminder_vibe` | combo | *(empty)* | Vibration for every calendar reminder, a name from libpebble3's pattern list: `Standard`, `Pulses`, `Double`, `Triple`, `Bloom`, `Pips`, `Ole`, `SOS`, `OhhhOh`, `Five`, `Two`, `None` (display names such as `Olé` or `Ohhh, Oh` work too), or a custom one (`stoandl notif vibe-add`, see [Per-app notification settings](#per-app-notification-settings)), which the GUI picker lists after the built-ins and `stoandl daemon set` takes in any case (hand-edited, use its exact spelling). Empty = the watch's default. Read live. |
| `calendar.enabled` | bool | `true` | Master switch for calendar sync, the first row of the GUI's Settings → Calendar (`stoandl sync enable\|disable calendar` is an alias). Turning it off stops syncing and removes the watch's calendar pins until re-enabled. |
| `classic.discover` | bool | `true` | **Experimental.** Discover classic-era Pebbles (Time / Time Steel) over a BR/EDR inquiry and auto-pair + auto-connect them over [Bluetooth Classic](#bluetooth-classic). The RFCOMM channel is resolved via SDP. Inquiry runs only while a pairing window (`stoandl watch pair`) is open, so it's idle when no classic watch is paired. On by default; set `false` to disable. **Needs a daemon restart.** |
| `power.sleep_guard` | bool | `true` | Hold a logind *delay* inhibitor so a suspend waits until watch traffic in flight (e.g. the notification a push wake produced) has reached the watch. Never makes a suspend fail. See [deep-sleep.md](deep-sleep.md). **Needs a daemon restart.** |
| `power.sleep_guard_max_ms` | number | `3000` | Longest a suspend is held for pending watch traffic (0–4500; logind's own cap is `InhibitDelayMaxSec`, 5 s). `0` doesn't wait for watch traffic; stoandl still stops its own discovery before every suspend. **Needs a daemon restart.** |
| `power.pause_datalog_screen_off` | bool | `false` | Pause the watch's datalog sends (health data, the battery heartbeat, app datalog) while the display is off; resumed when it comes on, and once data has been held 15 min (short dark periods add up) stoandl asks the watch for the backlog at once. Fewer wakes in the dark, but steps, heart rate and battery history arrive only when the screen is next on, and a health sync with the screen off (`stoandl health sync`) gets nothing new while paused. See [deep-sleep.md](deep-sleep.md). Read live. |
| `power.quiet_time_link_off` | bool | `false` | Keep the watch disconnected during the watch's own **scheduled** Quiet Time (its schedules `qtSchedule0` to `qtSchedule4` on PebbleOS 4.42 and later, else the weekday/weekend windows) once the display has been off for 10 min; reconnect when the window ends or the display comes on. Notifications posted meanwhile reach the watch afterwards (paused time doesn't count towards `notification.catch_up_minutes`). Stays connected if calls may interrupt Quiet Time. See [deep-sleep.md → Quiet Time pause](deep-sleep.md#quiet-time-pause). |
| `battery.history` | bool | `true` | Log the watch's BLE GATT battery level whenever it changes, as a lean **fallback** for `stoandl watch battery history\|insights` when the analytics heartbeat has no decoded data for a watch. Local-only. |
| `battery.heartbeat` | bool | `true` | Capture and decode the watch's hourly analytics native-heartbeat — state of charge, real voltage, the firmware's own time-to-empty and a measured charge signal. The **primary** battery source (and the only one over Bluetooth Classic / across disconnects). The raw blob is written under `<configDir>/battery/heartbeat/` and never uploaded. Decoded only behind a strict firmware-layout guard, else captured raw. |
| `battery.retention_days` | int | `90` | How many days of battery history (both sources) to keep before pruning. |
| `connection.disconnect_persists` | bool | `true` | A manual disconnect (`stoandl watch disconnect`, the GUI's Disconnect) lasts across a daemon restart until `stoandl watch connect`, like the official app's Disconnect. `false`: a restart reconnects. See [features → Manual disconnect](features.md#manual-disconnect). |
| `datalog.enabled` | bool | `false` | Capture datalog frames from custom watchapps (PebbleKit DataLogging) to NDJSON under `<configDir>/datalog/<uuid>/<tag>.ndjson`. Local-only, but it writes app-supplied data to disk, so it's off by default. **Needs a daemon restart.** |
| `dnd.sync` | string | `off` | Mirror the desktop's Do Not Disturb state to/from the watch's manual Quiet Time: `off`, `to_watch`, `to_host` or `both`. Opt-in — it actively changes state on both sides (it never touches the network). GNOME (`show-banners` GSettings) and KDE/Plasma (the `Inhibited` property) are auto-detected. Set it with `stoandl daemon set dnd.sync <mode>`; `stoandl sync enable\|disable dnd` no longer works (a switch can't say which direction it means). |
| `appearance.follow_desktop` | bool | `false` | Follow this device's light/dark style (the desktop portal's `org.freedesktop.appearance color-scheme`, which GNOME, Phosh and Plasma set) on the watch's Dark Mode, PebbleOS 4.48 and later: dark → On, light or no preference (GNOME's and Phosh's light style) → Off, overriding a Scheduled Dark Mode. Written when the desktop's style changes and once when it turns on or stoandl starts, so a change on the wrist stays until the next flip or restart; turning it off leaves the watch as it is. For an older watch it is held back like any newer setting and sent once the watch is updated. The portal is read only once the session runs it, never D-Bus-activated by stoandl. While on, a `watch.darkMode` pin is not applied and `ListWatchPrefs` flags the row `fromdesktop`. Local only. Read live. See [features → Dark Mode follows the desktop](features.md#dark-mode-follows-the-desktop-pebbleos-448). |
| `extensions.enabled` | list | _(empty)_ | Enabled extensions ("companion apps"). Each resolves to a child process under `<configDir>/ext/<name>/`. Edited live by `stoandl ext` and the GUI's Apps → Extensions — see [extensions.md](extensions.md). |
| `watch.<id>` | varies | _(unset)_ | An advanced watch setting (see [Watch settings](#watch-settings-advanced) below). |
| `extension.<name>.<key>` | string | _(unset)_ | Optional per-extension settings, passed to the child in its `initialize` handshake (`cmd` overrides the default entry command). **Note:** the extension's own `config` file — which is what the GUI and `stoandl ext` edit — now wins over a value here; a shadowed key is logged once at startup so you can remove it. `cmd` is the exception and still takes precedence from here, so it can rescue an extension whose own config is broken. |

## Bluetooth Classic

> **Experimental** — hardware-verified on a Pebble Time Steel; on by default (idle when no classic watch is paired).

Classic-era Pebbles (Pebble Time / Time Steel, and by class the original Pebble / Steel) connect
reliably only over **Bluetooth Classic** (BR/EDR, RFCOMM/SPP), not BLE — see
[docs/devices.md](devices.md) for the diagnosis. BLE-native watches (Time 2 / Pebble 2) are
unaffected and keep using BLE. The adapter must have **BR/EDR enabled** (the default; *not*
LE-only mode).

`classic.discover` is **on by default** — it discovers, auto-pairs and auto-connects classic-era
Pebbles hands-off. It's idle when no classic watch is paired, so leave it on; disable it only if you
never use one:

```ini
classic.discover = false           # turn off classic-era Pebble discovery (on by default)
```

Just `stoandl watch pair` (confirm the 6-digit code on the watch and, on a terminal, answer `y` to the
same code in the CLI; without a terminal or with `--yes` the CLI accepts it by itself). A BR/EDR
inquiry runs only while that pairing window is open — the rest of the time the radio is quiet. A
bonded watch reconnects on its own afterwards: stoandl pages its fixed address (no advertising), so
it survives airplane mode / out-of-range. There's no kernel-side background auto-connect for BR/EDR
(that's BLE-only), so stoandl runs a quiet standing reconnect loop instead.

Pairing a dual-mode watch occasionally yields an LE bond rather than the BR/EDR link key RFCOMM
needs; if it pairs but won't connect, run `btmgmt pair -t bredr <mac>` by hand and restart the daemon.

All other commands (`connect`, `unpair [name]`, `repair`, `list`, `battery`) and every feature work
over Classic just as over BLE — the Pebble protocol layer is transport-agnostic. Only one watch is
connected at a time; `stoandl watch connect <name>` switches the active watch.

No web egress: Bluetooth Classic is local-radio only.

## Per-app notification settings

**`notification.per_app`** (on by default) tracks which apps notify and controls each one. Every
desktop app that notifies is lazily added to a per-app store the first time it's seen (the app name is
its identity — there are no package ids on Linux), and its mute state is enforced **host-side** before
sending, so a muted app's notification is dropped before it crosses BLE. It's exact-match, schedulable,
and adjustable at runtime without editing the config.

Manage the store with `stoandl notif`:

```sh
stoandl notif list                     # tracked apps, their mute state and when each last notified
stoandl notif mute "Element"           # mute always (drops on the host)
stoandl notif mute Slack weekdays      # mute on Mon–Fri only (weekdays / weekends schedules)
stoandl notif mute Discord 1h          # temporary mute (also 30m / 2d …); auto-expires
stoandl notif unmute Slack             # deliver again
stoandl notif mute-all 1h               # mute every app for a while (30m / 1h / 2d / today); per-app mutes untouched
stoandl notif unmute-all               # end it now
stoandl notif style Element --color Red --icon NotificationElement --vibe double   # per-app styling
stoandl notif style NeoChat --app-name off   # where this app's name goes (small / subtitle / header / off / default)
stoandl notif images Spectacle off     # no pictures from this app (on / default follow notification.images)
stoandl notif styles                   # list every available colour, icon, vibe preset and app-name place (offline)
stoandl notif vibe-test double         # buzz the watch with a vibration (a name, ms,ms,… or default)
stoandl notif vibe-add "Work" 100,50,100,50,400   # a named custom vibration (on/off ms)
stoandl notif vibe-remove Work
stoandl notif vibes                    # built-in and custom vibrations with their patterns
```

Quote multi-word app names. The app argument is a case-insensitive **substring** match, but an **exact**
name wins outright — so when one app's name is a substring of another (e.g. `whatsapp` vs `whatsapps`),
typing the full exact name targets just that one; a partial that still hits several reports them as
ambiguous. New apps default to `notification.default_mute` (`never` = deliver).
Muting is enforced **host-side** (the notification is dropped before it crosses BLE), so per-app mute
works fully without any watch-side support.

`mute-all` is a separate, temporary state over every app (seen or not), kept across a daemon restart: it
never changes an app's own mute, so `unmute-all` leaves a `weekdays` app on `weekdays`. It takes a duration
or `today` (until midnight); an indefinite "mute everything" is `notification.forward = false`. It works
whatever `notification.per_app` says, and allow filters still get through. `stoandl notif list` and
`stoandl status` show it while it lasts.

**Muting from the wrist.** Every forwarded notification carries a **"Mute *app*" action** in its
on-watch action menu (the same mechanism the official Android app uses), titled "Mute *app* 1h". Selecting
it mutes that app host-side **for one hour**: it sits right above Dismiss, so a stray press never mutes for
good (`stoandl notif mute <app>` does). It shows up in `stoandl notif list` until it
ends, and `stoandl notif unmute <app>` ends it early.
This needs no config and no BlobDB sync. (Note: there is no per-app *settings menu* on current
Core/PebbleOS firmware — Settings → Notifications is global only — so muting is per-notification, via the
action menu.)

A chat message also carries **"Mute *chat* 1h"**, before the app's: it mutes that room or person only, whatever
`notification.per_app` says. `stoandl notif chats` lists the muted chats and `stoandl notif unmute-chat <key|chat>`
lifts one early; the GUI's Alerts tab lists them too.

**Per-app styling** (`notif style`) sets, for an app's notifications: `--color` (a
[TimelineColor](https://github.com/coredevices/libpebble3) name like `Red`/`MintGreen`/`DukeBlue`),
`--icon` (a TimelineIcon enum name like `NotificationSlack`; defaults to an icon picked from the app
name), and `--vibe` (a built-in vibration such as `Double`, `Pulses` or `Ohhh, Oh`, a custom one you
added, or a CSV of on/off milliseconds like `100,50,100`). These are applied **host-side at send time** to the outgoing notification, so they
render on the watch with no sync. For each flag, `default` resets it; omitting it leaves it unchanged.
Run **`stoandl notif styles`** to print the full list of accepted colours (64), icons (the `Notification*`
app/messaging set plus the generic timeline icons) and vibe presets — it's generated from the enums, so
it always matches what the daemon accepts, and needs no daemon or watch.

**Vibrations.** `stoandl notif vibe-test <vibe>` (or **Test** next to each vibration in the GUI's app
dialog) buzzes the connected watch with it as a short "Vibration test" notification, sent outside the
notification pipeline like the official app's test: mute, filters and `notification.forward` don't
apply, Quiet Time on the watch still silences it. `default` buzzes the watch's own default (Settings →
Notifications → Vibration on the watch). `stoandl notif vibe-add <name> <ms,ms,…>` stores a named custom
vibration — at most 64 on/off segments and 10 s in total — in libpebble3's pattern table next to the
built-ins (the official app's store), so `--vibe`, the GUI's picker, an extension's `vibe` and
`calendar.reminder_vibe` all take the name. Re-adding a name replaces it; `vibe-remove` deletes it, and
apps still set to it buzz the watch's default. Firmware before 4.9.97 can't play custom vibrations at
all: it buzzes its default for every notification.

**Where the app name goes** (`notif style <app> --app-name`) overrides `notification.app_name` for one
app: `small`, `subtitle`, `header` or `off`; `default` drops the override. The watch draws a notification as a
header line (or, on a Time 2 with 4.48 or later, the banner), the title (bold), the subtitle (the largest bold
text), a small line, then the body, and stoandl can only
choose which text goes where. With `small` (the default) a NeoChat message shows the room, a small
"NeoChat", then the message; `off` leaves the icon and colour to tell the app. A NeoChat message names its
conversation as the sender, so a Time 2 on 4.48 or later lays it out as a message, with the room (a DM's
person) in the banner whatever the placement. A pushed group message, titled "Person (Room)" by NeoChat, has
the person as the title and the room as the subtitle; a bridge's tag such as "(WA)" stays part of a name. `stoandl notif list`
shows an app's own setting in the APP NAME column (— = it follows `notification.app_name`). The
overrides live in `<configDir>/notification-app-name`, one `app⇥place` line each, and apply only while
`notification.per_app` is on, like the styles.

**Pictures per app** (`notif images <app> off`) keep one app's pictures off while `notification.images`
stays on (the official app's per-app switch, stored in libpebble3's per-app record); `on` or `default`
follows `notification.images` again, and with `notification.images` off no app sends any. `stoandl notif
list` shows `off` in the IMAGES column (— = it follows the global key). Applies while
`notification.per_app` is on.

**Markup in the message.** Desktop notifications (`Notify`) carry markup: apps escape `&` and `<` as
`&amp;` and `&lt;` (NeoChat does) and may send `<b>` or links. stoandl turns the body into plain text
before it is sent: line breaks stay line breaks, links keep their text, character references are
decoded, and a `<` that opens no HTML tag (`a < b`, `<3`) is kept. Portal and GTK notifications have
plain-text bodies (plasmashell ≥ 6.7 and GNOME Shell show them as text) and are sent as they are, except
a portal one on Plasma ≤ 6.6: xdg-desktop-portal-kde re-posts it through `Notify`, so the desktop draws
it as markup and stoandl converts it too. An app that escapes a plain-text body anyway, such as a Flatpak
NeoChat (KNotifications uses the portal inside a sandbox), still shows `&amp;` on Plasma ≥ 6.7 and GNOME,
on the desktop and the watch alike.

**Transient notifications** are not forwarded: a notification with the `transient` hint
(`notify-send --transient`, many on-screen-display notices) is one the desktop itself doesn't keep, so
stoandl doesn't buzz the wrist for it. An `allow` filter (`stoandl notif filter add <regex> allow`) still
lets one through. Plasma's network notices (app "Network Management") don't set the hint; mute them with
`stoandl notif mute "Network Management"` if they are too chatty, as on a phone whose modem keeps
re-registering.

**`notification.sync_to_watch`** (off by default) additionally pushes the list + mute states to the
watch via libpebble3's `NotificationAppItem` BlobDB. It's off because current firmware has no per-app
*settings menu* to surface them (muting is via the action menu above, which needs no sync). Kept as an
opt-in for firmware that does. Watch-link only, no web egress.

## Missed notifications (catch-up)

libpebble3 sends a watch only the notifications created after its connection came up, so a reconnect
never floods the watch. On its own that silently drops everything posted while the watch was away — and
on a phone that loses the Bluetooth link on every suspend (see [deep-sleep.md](deep-sleep.md)) that is
every notification a push message wakes it for, because it is posted a few seconds *before* the link is
back.

**`notification.catch_up_minutes`** (default `60`) makes a reconnecting watch also get the notifications
it hasn't received that are at most that many minutes old. They keep their original time on the watch.
The window bounds a long absence (out of range for three hours → only the last hour arrives), and it
never reaches back past the daemon's start (no replay of a previous run) or the watch's pairing /
factory reset (it starts clean). What the watch already has is not sent again — sync state is tracked
per notification and watch. One an extension has withdrawn in the meantime (`closeNotification`) is
not sent; stoandl doesn't see a desktop notification being dismissed on the host, so those still
arrive. With two or more watches each one catches up on its own, so a watch you switch to also shows
what the other one already did inside the window. `0` restores the upstream behaviour.

If the phone suspends again before the watch has reconnected, the notification goes out on the next
connection — if that is still inside the window. Raise the value if you prefer late delivery to none.
Once the reconnected watch is syncing, the sleep guard (`power.sleep_guard`) holds a suspend until the
caught-up notifications are sent (at most `power.sleep_guard_max_ms`); it doesn't hold one for the
reconnect handshake itself.

A reconnect that has something to catch up on logs `Notification catch-up: sending N unsent
notification(s) created after …` (the time is UTC); a reconnect with nothing missed logs nothing.
stoandl's own alerts about a watch that can't connect ("Pebble blocked by a Bluetooth scan", "Pebble
won't stay connected", "Pebble pairing removed") stay on the desktop, so they don't turn up on the watch
once it is back.

## Weather

stoandl pushes weather to the watch's built-in **Weather** app. Because it runs headless with no GPS,
locations are fixed in the config rather than tracked — list one or more under `weather.locations`:

```
weather.locations = Berlin:52.52:13.405, London:51.5074:-0.1278
weather.interval = 30
```

**Finding coordinates.** With `weather.place_search = true` (off by default: it is a web request),
`stoandl weather search <city>` lists matching places from Open-Meteo's geocoder and
`stoandl weather search <city> --add [n] [--as <label>]` adds match *n* (default the first) to
`weather.locations`, replacing an entry of the same name and applying it live. The GUI offers the same
search under its Weather settings. The search is refused while weather sync is off, and nothing is sent
until you search.

**Units.** There is no weather unit setting: temperatures are sent in the watch's own unit. On PebbleOS
4.45 and later that is its *Temperature* watch pref (`stoandl settings set unitsTemperature °C`, or
Watch preferences → Time, units & language), whose *Automatic* means the metric/imperial choice that also
sets the Health app's distances (`stoandl health profile set units imperial` or `metric`); older firmware
always uses the distance units. Weather refreshes in the new unit straight away, and a watch that wants
another unit than the last fetch's refetches as it connects. They have to agree: the watch converts its
weather-warning thresholds by its unit (from PebbleOS 4.37 by the distance units, from 4.45 by the
Temperature pref), so °C readings on a °F watch warned "Below freezing" on a warm day. Wind always goes in
mph; the watch shows it in its own *Wind Speed* unit. The first time weather starts, stoandl writes its units to the watch if none were
ever stored, so a watch still on its factory default (miles) follows the host too; a units row that
exists (set from the host or on the watch) is never overwritten. A `weather.units` line left over from an older
stoandl is ignored (the daemon logs a warning).

Data comes from [Open-Meteo](https://open-meteo.com/) — a free, no-API-key, no-account provider, which
fits stoandl's headless, sign-in-free model (unlike the official app's account-gated weather proxy). The
first location's current temperature, today's high/low and tomorrow's forecast appear in the Weather app.
A watch that reads the v4 weather record (Pebble Time 2 and Round 2, PebbleOS 4.39+) also gets the 7-day
forecast, today's and tomorrow's hours, UV, wind, feels-like, humidity and precipitation from the same
request.

stoandl refreshes on the configured interval and again immediately whenever a watch connects, so a
freshly-connected watch shows current weather within seconds. Force a refresh any time with `stoandl
weather`. A transient fetch failure keeps the last-known weather on the watch rather than blanking it.

### Timeline pins

Alongside the Weather app, stoandl also emits weather **timeline pins**, replicating the original Core
companion app: for each of today, tomorrow and the day after it places a **Sunrise** pin (at sunrise)
and a **Sunset** pin (at sunset). Each pin shows the day's high/low and condition; the daytime and
overnight halves get their own temperature and icon, derived from Open-Meteo's hourly forecast.

Pins follow a single **primary** location — the GPS current location if `weather.gps` is on, otherwise
the first `weather.locations` entry — so configuring several nearby places (whose sunrises coincide)
never produces overlapping pin sets. The other configured locations appear inside each pin's detail
view as a temperature comparison. Set `weather.pins = false` to keep the Weather app but leave the
timeline clear. (Note: current watch firmware only surfaces the next ~2–3 days of timeline, so the
furthest pins may not be visible even though they sync.)

### Night backlight

With `weather.backlight_sun_times` (on by default), each refresh also sets the Pebble Time 2's night
backlight to the primary location's sunrise and sunset: the watch's *Change Backlight Color at Night*
(PebbleOS 4.42) switches to the night colour at sunset and back at sunrise. Nothing is written while that
watch setting is off, while the watch's time zone is set by hand (its clock wouldn't match this device's),
on a polar day or night, or when the times are already right. `stoandl settings lightColorSunriseMinute`
shows the time it set. While it sets them, a `watch.lightColorSunriseMinute`/`SunsetMinute` pin is skipped and
the GUI shows the two times read-only; with the night colour off, a manual time zone or no place to forecast they
are yours again.

### Importing the location from your desktop

No desktop environment exposes its weather *data* over a shared API — the widgets fetch from the cloud
with their own libraries and keep the result. But the **place you picked** is readable, so you can avoid
re-entering coordinates:

- `weather.location_source = gnome` reads GNOME/Phosh's weather GSettings (`org.gnome.shell.weather`,
  then `org.gnome.Weather`). Coordinates there are stored in radians; stoandl converts them.
- `weather.location_source = command` runs `weather.location_command` and expects `Name:lat:lon` lines —
  a DE-agnostic escape hatch. For KDE/KWeather or anything else, point it at a small script. Examples:

  ```ini
  # Anything: just hard-code or compute it
  weather.location_command = echo "Munich:48.137:11.575"

  # KDE/Plasma: it has no coordinate store (the widget keeps a provider source string; KWeather keeps
  # the city). Resolve a city name to coordinates with Open-Meteo's free geocoder (needs curl + jq):
  weather.location_command = curl -s "https://geocoding-api.open-meteo.com/v1/search?name=Munich&count=1" | jq -r '.results[0] | "\(.name):\(.latitude):\(.longitude)"'
  # …or splice the name out of KWeather's config first:
  #   name=$(kreadconfig6 --file kweatherrc --group <group> --key <key>); curl -s ".../search?name=$name..." | jq ...
  ```

Imported locations are **merged** with `weather.locations` (de-duplicated by name) and re-read on every
refresh, so changing the location in your DE takes effect without restarting stoandl. The weather itself
is still fetched from Open-Meteo — importing only supplies the coordinates, not the forecast.

### GPS current location

Set `weather.gps = true` to add a **current location** entry tracked via
[GeoClue2](https://gitlab.freedesktop.org/geoclue/geoclue) — the standard Linux geolocation service,
which aggregates modem GPS, Wi-Fi, cell towers and IP. Weather asks it for **neighborhood-level**
accuracy (within 5 km): enough for a forecast, and the lowest level at which GeoClue uses the cell tower
(at city level it only asks for an IP guess, ±25 km off Wi-Fi). No GPS and no Wi-Fi scans of GeoClue's
own. A fix up to 45 minutes old answers without asking GeoClue, so at the default 30-minute interval
every other refresh looks the position up; weather and [watchapps](#geolocation) share one GeoClue
provider and its fixes, so a watchapp's recent fix (accurate enough) also answers. GeoClue runs only for
the lookup: its client stops as soon as the answer is in. A fix wanders by a few hundred metres to a
few km from one lookup to the next, so the forecast stays at the last position until a fix lands more
than 5 km from it (or beyond the fix's own accuracy radius, if wider): the forecast, its name and the
timeline pins change when the phone has moved, not on every refresh. When no neighborhood-level fix comes
within 10 s (of wall-clock time, so a phone that suspends meanwhile doesn't stretch it), GeoClue's best
guess (often ±25 km) stands in only until there is a position; it never moves one. Whatever fix places the
forecast, its coordinates are rounded to 0.02° (about 2 km) first, so a watchapp's GPS fix doesn't send
Open-Meteo (or Nominatim) a more precise position than weather's own lookup would: GeoClue scrambles a
neighborhood fix by up to 3 km. A retry after a failed
refresh (30 s, 1 min, 5 min, 15 min, then `weather.interval`) reuses that position without asking GeoClue
again, also when the failed refresh got no fix at all. The entry is marked as the current location so the watch shows it first. By default
the entry is labelled `weather.gps_name`; set `weather.reverse_geocode = true` to instead look up the
nearest place name from the coordinates (via OSM Nominatim — see the network note below). A lookup that
fails keeps the last name found within 10 km.

GeoClue authorises clients by their `DesktopId`: through the session's location agent if one runs
(GNOME Shell, Phosh, GeoClue's demo agent), otherwise only if the daemon is **allow-listed**. Add this
to `/etc/geoclue/geoclue.conf` or a file in `/etc/geoclue/conf.d/` (the id must match
`weather.gps_desktop_id`, default `stoandl`):

```ini
[stoandl]
allowed=true
system=true
users=
```

Without this entry GeoClue denies the request and the log notes that GPS is unavailable; fixed
`weather.locations` still work. `weather.gps` can be used on its own (no fixed locations) or together
with them.

### Network / external services

stoandl makes **no background web requests unless you enable weather.** Every external call is opt-in
and off by default:

| Service | What is sent | When it's called |
|---------|--------------|------------------|
| [Open-Meteo](https://open-meteo.com/) | location coordinates (the `weather.gps` entry's rounded to about 2 km) | only when `weather.locations` or `weather.gps` is set |
| [OSM Nominatim](https://nominatim.openstreetmap.org/) | GPS coordinates, rounded to about 2 km | only when `weather.reverse_geocode = true` |
| [Open-Meteo geocoding](https://open-meteo.com/en/docs/geocoding-api) | the place name you type | only when you run `stoandl weather search` (or search in the GUI) with `weather.place_search = true` and `weather.enabled` on |

GeoClue (location) is a local system service, not a web call; importing a location from your DE
(`weather.location_source`) is local too (GSettings / your command). PKJS/Clay pages can make their own
HTTP requests, but only for watchapps you install and (for config pages) only when you run `stoandl
settings`.

## Geolocation

Watchapps can ask for the device's position — PKJS companion scripts via the standard
`navigator.geolocation` API (`getCurrentPosition`, `watchPosition`, `clearWatch`), and location-aware
sports/GPS watchapps via the same underlying hook. Off by default — every request fails with
"Geolocation is disabled — set geolocation.enabled=true in stoandl.conf …" until you opt in:

```
geolocation.enabled = true
```

to back it with **GeoClue2** — the same Linux geolocation service stoandl already uses for weather's
current-location entry (modem GPS aggregated with Wi-Fi, cell towers and IP). Coordinates, accuracy,
altitude, heading and speed are passed through to the watchapp when GeoClue reports them.

The request's options are honoured as a phone browser would: `enableHighAccuracy: true` asks GeoClue
for an exact fix (the GPS, within 100 m), otherwise street level (Wi-Fi and cell towers, no GPS,
within 1 km); `timeout` bounds the wait for a fix that accurate (30 s when unset), after which the
best one so far answers (the wait counts wall-clock time too); `maximumAge` lets a recent,
accurate-enough fix answer without waking GeoClue at all, whether a watchapp or weather asked for it.
GeoClue, and the GPS with it, stops as soon as `getCurrentPosition` has its answer. `watchPosition`
keeps the client between ticks that come at most a minute apart (until 5 s after the next tick was due),
so a sports app's GPS stays locked; slower ticks start it for each fix. Only a client at the tick's own
level is kept: a street-level watch answered while the GPS runs for another request doesn't keep the GPS
on, and a one-shot high-accuracy request ends the GPS at its answer even while a street watch runs. A
cached fix gives way to a less accurate later one only after an hour, so an indoor high-accuracy request
that times out with a ±25 km guess still gets that guess but doesn't push a better fix out of the cache.

It's **off by default** because, once on, *any* watchapp you launch can read your location with no
per-app prompt (Linux has no location-permission UI; libpebble3's per-app permission defaults to
allow). Enable it only if you run watchapps you trust with your position.

GeoClue authorises clients by their `DesktopId`, so — exactly as for `weather.gps` — the daemon needs
a location agent or an **allow-list** entry in `/etc/geoclue/geoclue.conf`. Geolocation reuses the **same** identity as weather
(`weather.gps_desktop_id`, default `stoandl`), so a single allow-list entry covers both:

```
[stoandl]
allowed=true
system=true
users=
```

Without it GeoClue denies the request and `getCurrentPosition` returns an error. GeoClue is a local
system-bus service — no web egress — though a watchapp may of course send the fix onward over its own
PKJS `XMLHttpRequest`.

## App store

stoandl can search and install watchfaces and watch apps from two stores, as the official apps do:

- **`core`**: Core Devices' **Pebble App Store** (the one the Core app uses);
- **`rebble`**: **Rebble's App Store** (the one the Rebble-patched Pebble app uses).

Many apps are in both, sometimes with different builds. Both are off until you choose:

```
store.sources = core, rebble     # or one of them; the first is preferred
store.enabled = true
```

or the GUI's Store tab (on the Apps page), whose turn-on card names the hosts and lets you pick the stores. Then:

```sh
stoandl store search weather --faces     # for the connected watch's boards; --all for any, --board <codename>
stoandl store info core:543448c932035c992b000019
stoandl store install rebble:52cc44e045ffdd31dd000180   # also a store link, pebble://appstore/<id>, a bare id
stoandl store updates --check            # newer versions of the apps installed from a store; --install
```

**What is contacted, and when.** Nothing while `store.enabled` is off or `store.sources` is empty (every store
call answers `disabled:` with how to turn it on). Once on, only when you use it:

| Request | Pebble App Store | Rebble App Store | What it sends |
|---|---|---|---|
| Search | `appsearch.cluster.repebble.com` | `7683ow76eq-dsn.algolia.net` | the search text, the type and your watch's boards, with the store's published search-only key |
| App page, update check | `appstore-api.repebble.com` | `appstore-api.rebble.io` | the app's store id (an update check: the ids of the apps installed from that store) and your watch's board |
| Pictures | `assets.repebble.com` | `assets2.rebble.io` | the picture's address; only pictures a page shows, fetched by stoandl, never by the GUI |
| Download (install) | `appstore-api.repebble.com`, which redirects to `pebble-appstore-backend.…r2.cloudflarestorage.com` | `storage.googleapis.com` (`/rebble-pbws/`) | nothing but the request |

Every request is checked against that table before it is made: https only, the default port, no other host,
and a download's redirects (at most 3) each checked. No account is used: no hearts, no cloud locker, no
timeline token from a store. Searches and pages are kept in memory (10 minutes, an hour), pictures too (a
day, 16 MiB in all); none of it is written to disk, and turning the store off forgets it.

**An install** downloads the `.pbw` (16 MiB at most), checks it is the app and has a build for the watch, and
installs it as a real locker entry with the store's data (store id, developer, hearts, links), as the official
app does. It runs as the sideload task, so it can't overlap `stoandl apps install`. Where an app came from is
that entry alone: `stoandl apps list` flags it `store`, and its updates come from that store. A `.pbw`
installed over it later makes it a plain sideload again, and the other way round.

**libpebble3 never downloads on its own.** The watch may ask for an app whose `.pbw` isn't cached (above 50 MB
of cached store apps, the oldest go). libpebble3 then downloads it from the app's store link, but only from
the chosen stores' download hosts while the store is on (the fork's `pbwDownloadHosts`, every redirect hop
checked); off, nothing is downloaded and the watch can't open that app until the store is on again or you
reinstall it.

**Updates.** An app's page, its search row and `stoandl store updates` say when the store it came from has a
newer version (the version text differs). With `store.check_updates` on, stoandl asks once a day (Core in one
request per 100 apps, Rebble one app at a time, half a second apart) and tells you on the watch and the
desktop, once per version per daemon run (a restart may tell you again), with an Update button; an update
without a build for your watch is listed but not offered. An update doesn't open the app on the watch; the watch
takes the new build the next time it opens.

Listings and pictures come from the Pebble App Store (Core Devices) and the Rebble App Store; the apps are
their authors'. Please keep to the stores' terms: no bulk downloading. The store client is based on
MopMonkee47's stoandl PR #4.

## Music / now-playing

stoandl bridges desktop media players to the watch's native **Music** app over
[MPRIS](https://specifications.freedesktop.org/mpris-spec/latest/) — the standard media-player D-Bus
interface that VLC, mpv, Spotify, browsers and most Linux players implement on the session bus. The
watch shows the current track (title / artist / album, play state, position) and its buttons drive the
player: play/pause, next/previous and volume. It follows whichever player is actively playing; if you
run `playerctld`, it's skipped so it doesn't show up twice.

This is **local-only** — it reads and controls media players already running on your machine and makes
no web requests. It's on by default; set `music.enabled = false` to turn it off.

**Volume.** By default (`music.volume = system`) the watch's volume buttons change the **master/output
volume**, just like a phone. There's no portable D-Bus volume API on Linux, so stoandl shells out to
the first of these found on `PATH`: `wpctl` (PipeWire — Plasma Mobile, modern desktops), `pactl`
(PulseAudio / pipewire-pulse) or `amixer` (ALSA). If your setup needs something else, set both
`music.volume_up_command` and `music.volume_down_command` to override the backend, e.g.:

```
music.volume_up_command   = pactl set-sink-volume @DEFAULT_SINK@ +5%
music.volume_down_command = pactl set-sink-volume @DEFAULT_SINK@ -5%
```

Set `music.volume = player` instead to control the **active player's own** MPRIS volume (pure D-Bus, no
external tool). Note many players — most browsers — don't expose a `Volume` property, so player-volume
is silently ignored there; mpv, VLC and Spotify do support it. If `system` is selected but no backend is
found, stoandl logs a warning and falls back to player volume. (In `system` mode the now-playing volume
bar on the watch still reflects the player, not the master level — only the buttons act on master.)

**Podcasts and audiobooks.** A player that can seek but has no next/previous track gets a 15 s seek from
the watch's next/previous buttons instead, and the watch shows fast-forward/rewind icons for it (firmware
that knows the flag). Set `music.seek_when_available = false` to always skip.

## Calendar

stoandl syncs upcoming calendar **events** to the watch's **timeline** as native calendar pins —
title, time, location, a recurring marker, and reminders for events that carry a VALARM. libpebble3
does all the watch-side work (pin creation, diffing and deletion); stoandl just reads your calendars
and hands it the events, so re-syncs update pins in place and deleting an event removes its pin.

It's **disabled until you configure a source.** The design is *DE-agnostic first, reuse what the DE
already imported where that's cheap*:

```ini
# Local .ics files or directories — no egress. The reliable, DE-agnostic path.
calendar.ics_paths = ~/.local/share/calindori, ~/calendars/work.ics

# …or let stoandl find local .ics the desktop already keeps (Calindori, ~/.calendars, …):
calendar.discover  = yes

# Published iCal feed URL — opt-in egress:
calendar.ical_urls = https://example.com/cal.ics

# CalDAV — managed by the GUI / `stoandl calendar add` (the password goes to the keyring, not here).
# Persisted form is `id|url|username` (no password). An account/principal URL auto-discovers ALL the
# user's calendars; a single collection URL syncs just that one. Add one with:
#   stoandl calendar add caldav https://dav.example.com/dav/alice@example.com/ alice   # prompts for password
calendar.caldav    =

calendar.sync_interval = 30
```

Events are synced for a fixed window of **yesterday through 7 days ahead** (set by libpebble3's
timeline). Recurring events (RRULE/RDATE, minus EXDATE) are expanded to individual pins; all-day
events and per-event timezones are handled. All-day events go to the watch at UTC midnight of their
date, the frame the watch expects (it applies its own timezone offset to all-day items), and a
fixed-time alarm on one moves with them. `calendar dump` therefore prints an all-day date read in UTC.
stoandl re-reads on `calendar.sync_interval`, immediately
when a watched local `.ics` changes, and on demand:

```sh
stoandl calendar list                 # synced calendars + enabled state
stoandl calendar disable <id|name>    # stop syncing one calendar (enable to undo)
stoandl calendar sync                 # force a re-read now
stoandl calendar dump <file|url>      # parse + print events offline (no daemon/watch needed)
```

### Reusing your desktop's calendars

There is no cross-desktop calendar API, so "reuse the DE's calendars" means different things per DE:

- **Plasma Mobile (Calindori)** keeps calendars as plain local `.ics` — `calendar.discover = yes`
  picks them up with no reconfiguration, under Calindori's names: its own calendars and the external ones
  it lists in `~/.config/calindorirc` (for example `vdirsyncer` copies kept anywhere). A file that changes
  while a sync holds its calendar's `lockFile` is re-read once the sync has finished, so one vdirsyncer run
  costs one re-read, not one per collection it wrote; a calendar without that lock is re-read at once.
- **Any DE** can point `calendar.ics_paths` at a local `.ics` (one your calendar app writes, or one a
  tool like `vdirsyncer` syncs), or use `calendar.ical_urls` / `calendar.caldav` for online accounts.
- **GNOME (Evolution Data Server)** and **KDE desktop (Akonadi)** keep *online* calendars (Google,
  Nextcloud, Microsoft) in caches with no practical read API for a non-GNOME / non-C++ process, so
  reading those native stores is **not yet supported**. Reach them via `calendar.ical_urls` (most
  providers offer a "secret iCal address") or `calendar.caldav`. A GNOME EDS reader is a possible
  future addition.

Point `calendar.caldav` at an **account/principal URL** and stoandl auto-discovers every calendar
(RFC 6764/4791: `current-user-principal` → `calendar-home-set` → `PROPFIND Depth:1`) and syncs them
all — use `stoandl calendar disable` to drop any you don't want; a single **collection URL** syncs
just that one. Auth is **Basic only** (no Digest/OAuth). The **password is never stored in
`stoandl.conf`** — it goes in the system keyring (`org.freedesktop.secrets`) when one is unlocked,
otherwise a 0600 `secrets` file beside the config (excluded from backups); manage accounts from the GUI
(Settings → Calendars) or `stoandl calendar add/passwd/remove`, which mint the id and store the password
securely. RSVP
(accept/decline from the watch) isn't wired up yet. A single edited occurrence of a recurring event
shows at its original time (detached overrides are skipped to avoid duplicates).

### To-dos

The [assistant](assistant.md) can note things down for you ("don't let me forget to call the garage
tomorrow at 5"), and so can `stoandl calendar todo`. The to-do goes to one list:

```ini
# A CalDAV list of one of your calendar.caldav accounts (its sign-in is used), a local .ics file (the to-do
# is added to it, e.g. a vdirsyncer `singlefile`), or a folder (a vdir: one <uid>.ics per to-do). Empty = off.
calendar.todos = https://dav.example.com/dav/calendars/alice/tasks/
```

The GUI's Calendar page offers the lists the last calendar sync found: the CalDAV lists that take to-dos
(their `supported-calendar-component-set` includes `VTODO`, or they don't say) and the local calendars.
`stoandl daemon set calendar.todos <name>` takes the same names. A folder can only be set in
`stoandl.conf`.

A to-do with a time is due then and gets a reminder alarm at that time; one with only a day gets a
reminder at 09:00 that day. Your to-do app (Nextcloud Tasks, Thunderbird, Calindori, …) shows the
reminder; the watch doesn't. When the CalDAV server can't be reached (or refuses the sign-in), the to-do
waits in `~/.config/stoandl/todo-queue/` and is sent after each calendar sync until it gets through, so a
note dictated in a dead zone isn't lost. A list that no longer exists (404) drops what waits for it, with
a log line.

```sh
stoandl calendar todo Call the garage --due 2026-10-22T17:00 --note "ask about tyres"
stoandl calendar todos                 # what is waiting to be sent
```

A sync tool that rewrites a local `.ics` (vdirsyncer reads the file when a sync starts and puts its copy
back at the end) would drop a to-do added in between. When Calindori's list gives the file a `lockFile`
(`calindorirc`, relative to `$XDG_RUNTIME_DIR` unless absolute: the flock the sync holds, e.g. the op6's
`dav-sync.lock`), stoandl writes the to-do under that lock, as Calindori saves: it waits up to 10 s for a
running sync, and after that keeps the to-do like an offline one (`stoandl calendar todos`) and writes it
as soon as the sync lets the lock go (waiting up to 6 minutes; after that, with the next calendar sync). Without a `lockFile` the file is written at once. A program that keeps the file open and
writes its own copy back without such a lock may still overwrite a to-do added meanwhile. A vdir has no
such writer.

### Network / external services

Local `.ics` files and discovery make **no web requests.** The two network sources are opt-in:

| Service | What is sent | When it's called |
|---------|--------------|------------------|
| iCal feed URL(s) | an HTTP(S) GET to each `calendar.ical_urls` entry | only when `calendar.ical_urls` is set |
| CalDAV server(s) | PROPFIND discovery + a `calendar-query` REPORT (Basic auth) for each `calendar.caldav` account's calendars | only when `calendar.caldav` is set |
| CalDAV server of the to-do list | a PUT of each to-do (Basic auth), and retries of the queued ones after each calendar sync | only when `calendar.todos` names a CalDAV list and a to-do is added |

## Watch settings (advanced)

The official companion app exposes "advanced" watch settings that the watch's own menus don't —
quick-launch button mappings, ambient-light threshold, backlight, vibration patterns, etc. stoandl can
set the same ones (they live in the watch's settings BlobDB).

Discover them with the CLI — it lists every setting, its current value and allowed values:

```sh
stoandl settings                  # all settings (one row each)
stoandl settings light            # filter by id/name substring
stoandl settings set lightAmbientThreshold 200
stoandl settings set qlUp "Music"  # hold-Up quick-launches the Music app (by name or UUID; "off" to clear)
stoandl settings set qlDown "Quiet Time"  # or a system action, see below
stoandl settings set clock24h true
```

To make them stick across restarts, put them in the config as `watch.<id> = <value>`:

```ini
watch.lightAmbientThreshold = 200
watch.clock24h = true
watch.qlUp = Music
watch.qlBack = off
watch.qlSelect = Backlight
watch.systemTextSize = Larger   # fw >= 4.39, see below
watch.notifTextSize = SameAsSystem
watch.dndNotificationBacklight = false   # fw >= 4.41, see below
```

A quick-launch button (`qlUp`, `qlDown`, `qlSelect`, `qlBack`, the `qlCombo…` holds and the
`qlSingleClick…` taps) takes `off` (also `unassigned`), an app name or UUID, or one of the firmware's system actions, as the
official app offers them: `Quiet Time`, `Backlight`, `Motion Backlight`, `Airplane Mode`, `Toggle Touch`,
`Timeline Past`, `Timeline Future`, `Clear Notifications`, `Nothing`. Case, spaces, `-` and `_` don't matter (`quiet-time`). An action name
wins over an app with the same title; give that app's UUID instead. `stoandl settings ql` lists the
defaults by name (hold Back: Quiet Time, tap Down: Timeline Future).

`Toggle Touch` turns the touchscreen on or off. Only touch watches (Pebble Time 2, Pebble Round 2) on
PebbleOS 4.39 or later have it. With such a watch connected it is offered like the others; with another
watch connected it isn't offered, `settings set` refuses it, and a `watch.ql*` pin of it is skipped. With no
watch connected it is accepted and marked "touch watches only". libpebble3 never sends it to a watch that
lacks it: that watch would treat it as an uninstalled app, and before PebbleOS 4.40 a tap on that button
reboots the watch.

`Clear Notifications` clears the watch's notification history. PebbleOS 4.38 and later have it, on every
watch; older firmware is treated the same way as a watch without touch for `Toggle Touch`.

`Nothing` makes a button do nothing, and needs PebbleOS 4.38 too. `off` isn't the same on the four hold buttons
(`qlUp`, `qlDown`, `qlSelect`, `qlBack`): it leaves the button unassigned, and holding an unassigned button opens
the watch's Quick Launch setup. For the taps and combos `off` does nothing either. The GUI shows `off` as
*Unassigned*, the watch's own word since 4.38.

Text size is two settings: `systemTextSize` (menus and the launcher) and `notifTextSize` (notifications;
`SameAsSystem` follows the system size). The phone can set them from PebbleOS 4.39 on; older firmware
ignores both, so set the size on the watch there. Extra Large is set on the watch only (libpebble3 has
no value for it). The old `textStyle` key is gone: a `watch.textStyle` pin is ignored.

`dndNotificationBacklight` (default `true`) decides whether a notification turns the backlight on
during Quiet Time; `false` keeps the screen dark. It needs PebbleOS 4.41 or later. Older firmware
rejects the key, so stoandl doesn't send it there: a `watch.dndNotificationBacklight` pin is skipped on
each connect to such a watch (logged once per firmware version), and `settings set` stores the value and
says it syncs once the watch is updated. Every setting a later release added to the watch's whitelist is
held back the same way on older firmware: `lightPreset` and `lightDynamicMode` (4.22), `language` (4.28),
`musicShowAlbumArt` (4.34), `dndAutoDismiss` and `unitsWind` (4.37), and the split text sizes (4.39).
`stoandl settings` shows the firmware a setting needs in its description.

Quiet Time schedules: PebbleOS 4.42 and later have five, `qtSchedule0` to `qtSchedule4` (*Schedule 1* to *5*),
in place of the weekday and weekend hours, which the watch moves into the first two when it updates. A schedule is
`none` (unused) or `[off ]<days> HH:MM-HH:MM`: the days are `every day`, `weekdays`, `weekends` or day names
(`Mon,Wed`), `off` keeps it but turns it off, and a period past midnight belongs to the day it starts
(`watch.qtSchedule2 = Wed 22:00-07:00` covers Thursday 02:00). On such a watch the four `dndWeekday…`/`dndWeekend…`
settings aren't listed and `settings set` refuses them (the watch would undo the change), and a `watch.` pin of
one is skipped with a warning; older firmware and the Time Steel keep them.

Backlight presets: from PebbleOS 4.48 a `lightPreset` other than Advanced sets `lightAmbientSensorEnabled`,
`lightDynamicMode`, `lightIntensity`, `lightTimeoutMs`, `lightMotion` and `lightTouch`, and turns the backlight on.
A pin of one of these keys, or `lightEnabled = false`, is skipped with a warning while the preset isn't Advanced:
the pinned `lightPreset`, else the one the watch shows. The watch shows Advanced once those keys no longer match
its preset (a watch carrying its own brightness from 4.47 does), and then the pins apply. To pin them on a watch
showing another preset, pin `watch.lightPreset = Advanced` too. `stoandl settings` lists the preset the watch
shows. Before 4.48 a preset is only stored and every pin applies.

Settings a watch's board has no use for aren't listed for it, `settings set` refuses them and their pins are
skipped: Legacy App Display and the touch settings exist only on the Pebble Time 2 and Round 2, the Timeline Quick
View fit for unsupported faces only on the Time 2, Dynamic Backlight not on the Pebble 2 Duo, and the accent colour
not on a black-and-white display.

Values are parsed per the setting's type: booleans (`true`/`false`), numbers (validated against the
setting's range), enums (by name — `stoandl settings` shows the choices), quick-launch (an app name/UUID, or
`off`), colors (hex `RRGGBB` or a preset name), schedules (`HH:MM-HH:MM`) and Quiet Time schedules (above). **Configured settings are authoritative**: stoandl
re-applies them on every connect, so a `watch.*` value wins over a change made on the watch. The exceptions are
the pins skipped above: keys too new for the watch's firmware, the legacy Quiet Time keys on 4.42, the keys a
4.48 backlight preset sets, the keys a board has no use for, and the values stoandl sets itself (the
night-backlight times while weather sets them, Dark Mode while it follows the desktop). Settings you
don't list are left untouched. `*` in `stoandl settings` marks debug/advanced settings (e.g. the ambient-light
threshold) — they work the same, they're just hidden in the official app.

## Caller-ID resolution

There is no contacts D-Bus API shared across GNOME (evolution-data-server) and Plasma/KDE
(Akonadi/KPeople), so stoandl resolves names from **vCard files** — the DE-agnostic common
denominator. Two convenient sources:

- **Plasma Mobile**'s phonebook stores contacts through the `kpeoplevcard` KPeople backend in
  `~/.local/share/kpeoplevcard/` (the phonebook's own as `own/*.vcard`, synced address books in folders
  of their own). That is the default for `contacts.vcard_paths`, so it works without a setting.
- **GNOME Contacts** / any CardDAV setup (`vdirsyncer`, `khard`) can export/sync a `.vcf` directory.

Folders are searched recursively for `*.vcf` and `*.vcard`; hidden files and folders are skipped, and
so are vdirsyncer's temp files (`<name>.vcf<random>`).

Numbers are matched digits-only by suffix, so a stored `0151 2345678` resolves an incoming
`+49151 2345678` and vice versa. Files are re-read automatically when they change.

If a number isn't in the vCard files, stoandl falls back to the title of the dialer's own
incoming-call notification (see `call.dialer_apps`) — best-effort, since that depends on the
notification arriving at or before the call rings.

## Firmware updates

Flash watch firmware. The transfer, the `FIRMWARE_UPDATE_START`/`COMPLETE` handshake and the
pre-flash safety checks (board, CRC, slot — a mismatched bundle is **refused before anything is sent**)
are all libpebble3's; stoandl just drives them and shows progress. It works the same over BLE or
Bluetooth Classic — the flash rides the transport-agnostic Pebble protocol.

### Local sideload (no config, no network)

```sh
stoandl firmware /path/to/normal_<board>_<version>.pbz
```

Flashes a firmware bundle already on disk. Always available — no keys, no egress. The CLI shows a
progress bar and reports when the watch reboots to apply. A firmware `.pbz` for the *wrong* board is
rejected by the safety check, so this can't flash a bundle your watch won't accept.

### Online check / update (opt-in egress)

```sh
stoandl firmware check              # is newer firmware available for this watch?
stoandl firmware check --refresh    # the same, ignoring the daemon's 3 h check cache
stoandl firmware update             # download the matching bundle and flash it
```

The daemon keeps a check's answer for 3 hours per source, board and running firmware, shared by the
CLI, the GUI and the update notification; `--refresh` asks again, and `update` always does.

These fetch firmware over the network and are **off by default**. The source is chosen automatically
by the watch's generation, so the two switches are independent — enable whichever matches your watch
in `stoandl.conf`:

| Key | Default | Meaning |
|-----|---------|---------|
| `firmware.github` | `false` | **Core devices** (Pebble 2 Duo / Pebble Time 2): allow `check`/`update` to query GitHub releases and download firmware. Contacts `api.github.com`, `github.com` and its download hosts (`*.githubusercontent.com`, where release downloads redirect). |
| `firmware.github_repo` | `coredevices/PebbleOS` | `owner/repo` whose releases publish `normal_<board>_<version>.pbz` bundles. |
| `firmware.github_prereleases` | `false` | Consider pre-releases too (otherwise only stable releases). |
| `firmware.cohorts` | `false` | **Classic / Rebble watches** (Pebble Time / Time Steel / Time Round / Pebble 2): allow `check`/`update` to query Rebble's cohorts service. Contacts `cohorts.rebble.io` (or `firmware.cohorts_url`) and the download host it names (`binaries.rebble.io`). |
| `firmware.cohorts_url` | `https://cohorts.rebble.io` | Base URL of the cohorts service — override only for a self-hosted/mirror instance. |
| `firmware.notify` | `true` | When a source is on, notify you when newer firmware appears — on both the watch and your desktop (see below). |
| `firmware.auto_update` | `false` | When a source is on, install a newer release by itself instead of asking (see [Automatic install](#automatic-install)). No egress of its own. |
| `firmware.auto_update_window` | *(empty)* | Only install automatically between these local times, `HH:MM-HH:MM` (may run past midnight, e.g. `23:00-02:00`); empty = any time. |

### Update notifications (watch + desktop)

With a source on, stoandl checks for newer firmware **on each watch connect** (throttled to at most
once a day) and, when it finds some, pushes an **Update** notification to **both the watch and the
host desktop** (your laptop). Pressing Update on either downloads and flashes the matching bundle right
there — no phone, no CLI. The desktop notification reuses the same mechanism as the re-pair prompt
(`org.freedesktop.Notifications`); if no session bus is reachable it falls back to a plain notification
whose text points you at `stoandl firmware update`. It only re-notifies when the available version
actually changes, so reconnecting doesn't nag. Set `firmware.notify = false` to keep
`firmware check`/`update` on the command line but suppress the automatic notifications.

No account or token is needed — both sources are public. **Core devices** (Pebble 2 Duo / Pebble
Time 2) pull from GitHub: the watch's board revision (e.g. `obelix_pvt`) **exactly matches** the
release asset `normal_<board>_<version>.pbz`, so the right bundle is picked with no mapping table.
"Latest" is the highest version among the 30 most recent releases that ship a bundle for the board,
not the release GitHub marks latest: PebbleOS publishes backports (v4.27.3, v4.9.142.4, …) after newer
releases, and GitHub's mark follows the publish date.
**Classic / Rebble watches** pull from Rebble's cohorts service (`GET /cohort?hardware=<board>&select=fw`,
the same contract the classic Pebble app used) — the board is the same `WatchHardwarePlatform.revision`
(e.g. `snowy_dvt`). stoandl routes to the right source via one shared `isCoreDevice()` partition (which
also decides language-pack boards); if the chosen source ships nothing for the board, `firmware check`
reports "no firmware published for board". A watch booted into recovery (PRF) is always offered a
reflash so it can leave recovery.

> **Languages (PebbleOS 4.38).** PebbleOS 4.38.0 (4.37.0 on the Pebble 2 Duo) removed the built-in
> German, French, Italian, Spanish, Portuguese, Dutch, Catalan and Polish translations. A watch using
> one falls back to English after the update and needs a [language pack](#language-packs), e.g. from
> [pebbleos-translations](https://github.com/coredevices/pebbleos-translations/releases) with
> `stoandl language sideload <file.pbl>`. `firmware check`/`update`, the update notification and the GUI's update dialog say so
> when an update crosses that release.

> **Risk note.** Flashing firmware is the highest-risk operation stoandl performs. It's mitigated by
> the pre-flash safety checks and by Pebble's recovery (PRF) firmware — a failed flash drops the watch
> to recovery rather than bricking it — but flash on charger, keep the watch in range, and prefer a
> non-critical watch when trying it the first time.

`stoandl firmware status` prints the current state at any time (`idle`, `downloading`, `inprogress`,
`reboot`, `interrupted`, `failed`).

### When the watch disconnects during an install

An install you started goes on by itself when the watch is back in range, from where the watch stopped (from the
beginning if it had already taken the whole firmware part and was receiving the resources). Until then
`stoandl firmware status` says it was interrupted, and the command that started it ends with exit code 1. It
continues only with the same file, on a watch that still runs what it ran before (or sits in recovery), and at
most five times; otherwise it ends as failed, with the reason, and nothing is flashed. A failure while the watch
is connected (low battery, a wrong file) is final too. stoandl keeps this in memory: after a daemon restart
nothing goes on by itself, but starting the same install again still picks up at the watch's position. There is no
setting for it.

### Automatic install

With `firmware.auto_update` on, the same check installs what it finds instead of asking, through
libpebble3's `AutoUpdate` trigger (the Watch page's firmware banner follows it like any flash). It installs
only a release: on a Core watch a release tag as PebbleOS's boot order ranks them (a newer one over a release
always boots directly), on a classic watch Rebble's (`v4.4.3-rbl`). Never a pre-release: with
`firmware.github_prereleases` on, betas and release candidates are still only offered. It is never started on a watch in
recovery (one that was already installing there goes on after a disconnection) and never over a dev or local build, and each version once per watch: a watch that comes back on
its old build isn't flashed with the same version again (until the daemon restarts) and gets the usual Update
notification instead. Only an install the watch's disconnection cut off is started again when it is back, inside
the window and at most three times in all. The install goes to the watch it was checked for: if another one is connected by the
time the download is done, nothing is flashed. When the watch reconnects running the new version, a **PebbleOS
updated** notification (`<watch> was updated to <version>`) shows on the watch and the desktop, without a
button. Whatever isn't installed is notified as before, if `firmware.notify` is on.

`firmware.auto_update_window` limits it to a daily window, e.g. `02:00-05:00`. Outside it a connect only
notifies; when the window opens, stoandl checks once (on a suspended phone: at its first wake in the
window), and a watch that connects inside it is checked at once rather than at most once a day. The 3-hour
check cache bounds those lookups. With `power.quiet_time_link_off` the watch is offline during its Quiet
Time, so a window inside the Quiet Time never finds it: pick a window outside it, or leave the window
empty. Off by default: an unattended flash restarts the watch on your wrist.

### Recovery & factory reset (no config, no network)

The companion to the firmware tooling — reset the connected watch.

```sh
stoandl reset recovery     # reboot the watch into recovery (PRF) firmware
stoandl reset factory      # wipe the watch back to out-of-box state (asks to confirm)
stoandl reset factory --yes   # …skip the confirmation prompt (for scripts)
```

`reset recovery` reboots the watch into its recovery (PRF) firmware — the way out of a bad normal
firmware. From PRF, reflash a normal bundle with `stoandl firmware <file.pbz>`. It's recoverable, so it
needs no confirmation.

`reset factory` wipes the watch back to out-of-box state — all installed apps, settings **and the host
pairing**. It's **irreversible** and the watch must be re-paired afterwards, so the CLI requires you to
type `yes` at the prompt; pass `--yes`/`-y` to skip it. Both are fire-and-forget: the watch drops the BLE
link as it reboots/wipes, so confirm the result on the watch itself. Always available with a connected
watch — no keys, no egress.

## Language packs

Install a firmware **language pack** (`.pbl`) onto the watch — this changes its notification/UI language
and loads the fonts a script needs (Cyrillic, Simplified/Traditional Chinese, Japanese, Burmese, Hebrew,
…). The transfer is libpebble3's (`installLanguagePack` → PutBytes, the same machinery as firmware/app
sideload); stoandl drives it and shows progress.

The packs come from a built-in **catalog** — the official Core app's last in-tree manifest, frozen in
stoandl. With `language.download` on, the published PebbleOS translations manifest is merged over it (see
below); off, the frozen catalog is all stoandl uses and nothing is fetched.
See what's available with:

```sh
stoandl language list   # packs for your watch's board (installed one marked *), or the full catalog
```

With a watch connected, `list` shows the packs for its board — system locale first, the installed pack
marked `*`, community packs tagged `[community]`. With **no** watch connected (or no daemon running) it
falls back to the full bundled catalog — every locale and board, one row per language with the number of
boards it covers — so you can browse what's available before pairing. This fallback is fully offline.

Boards are matched the way the official app does: **Core devices (Pebble 2 Duo / Pebble Time 2) share the
Diorite (`silk`) packs**, classic Pebbles use their own board revision (a Time Steel → `snowy_s3`, etc.).

From PebbleOS 4.38.0 (4.37.0 on the Pebble 2 Duo) the firmware has no built-in translations left, so a
non-English Core watch needs a pack after updating. The bundled catalog doesn't have the current
PebbleOS packs yet: take them from
[pebbleos-translations](https://github.com/coredevices/pebbleos-translations/releases) and use
`stoandl language sideload`.

### Local sideload (no config, no network)

```sh
stoandl language sideload /path/to/pack.pbl
```

Installs a `.pbl` already on disk. Always available — no keys, no egress. The CLI shows a progress bar
and reports when the install finishes.

### Catalog install (opt-in egress)

```sh
stoandl language install de_DE     # by ISO locale (also: a name like "German", or a catalog id)
stoandl language install           # no arg = the daemon's own system locale
```

Auto-picks the best catalog pack for your watch and **downloads** it (from Rebble's CDN
`binaries.rebble.io`, or a community GitHub repo for packs like Japanese/Hebrew), then installs it. Off by
default because it makes a network call:

| Key | Default | Meaning |
|-----|---------|---------|
| `language.download` | `false` | Allow `language install` to download a `.pbl` from the catalog source and install it. It also merges the published PebbleOS translations into `language list` (their manifest on github.com, `coredevices/pebbleos-translations`, cached 12 h; a failed fetch is retried after a minute, then less often). Contacts `binaries.rebble.io`, `github.com` and its download hosts (`*.githubusercontent.com`, where the translations and the community packs redirect). Off, `language list` and `language sideload` never touch the network. |
| `language.auto_update` | `false` | With `language.download` on, keep the watch's packs on the newest published PebbleOS translations (see [Automatic updates](#automatic-language-pack-updates)). No egress of its own. |

stoandl checks a downloaded pack before the watch gets it: a published pack against its manifest's SHA-256
and size, a bundled one against the checksum the manifest's `legacyLanguages` named for it when the catalog
was last compared (release `packs-49463004340-1`, 2026-12-15; `_origin` in `language-packs.json`). A pack that
doesn't match is never installed (`failed:`). A community pack served from a raw `builds/` URL can change
under its checksum; that pack then fails until the next catalog refresh. A sideloaded `.pbl` is never checked.

**English font packs.** `en_TW`, `en_SA`, `en_IL` (and the older `en_CN`, `en_MY`: any `en_` locale but
`en_US`) are built-in English plus another script's characters, so a notification in Chinese, Arabic or
Hebrew renders. `language list` tags them `[fonts]`. On firmware that keeps several packs (4.42 and later) an
install adds one beside the watch's language without switching to it (`done: … added (characters only; the
watch's language is unchanged)`), and stoandl remembers its slot (`~/.cache/stoandl/language-font-slots.json`,
since the watch lists a fonts-only slot without its locale), so `language list`, `language installed` and
`language remove en_TW` find it. On one-pack firmware it replaces the pack and becomes the watch's language:
English with those characters.

### Automatic language-pack updates

With `language.auto_update` (and `language.download`) on, stoandl checks a watch 3 minutes after it connects
(so a firmware update starts first) and then once a day while it stays connected, never during a firmware
or language install (such a check is tried again 10 minutes later). Turning it on while a watch is connected
checks that watch then, with no restart. Each translation on the watch whose locale the catalog has a
different published version of is replaced by it (a font pack added beside the language is left as it is): a published pack replaces any pack of its language, a Rebble, community or sideloaded one too,
whatever its version number (the two number theirs separately). On a classic watch, whose catalog prefers the
bundled packs, nothing is replaced. On firmware with one pack the update replaces it; that pack is the one
the watch reported when it connected, or the catalog pack installed since. On 4.42 and later it goes
into a free slot (the watch's language when the old pack was) and the old pack is removed once the watch is
idle; with all four slots in use the old pack is removed first, so a failed install leaves the watch on English
(a WARN in the log). Each (watch, language, version) is tried once (`~/.cache/stoandl/language-autoupdate.json`),
and a success shows a desktop notification, e.g. *German language pack updated to v22 on Pebble Time 2*.

To revert to English, install the watch's English pack (`stoandl language install en_US`, or sideload it).

### Several packs (PebbleOS 4.42 and later)

Firmware 4.42 keeps up to four packs on the watch and switches between them; older firmware keeps one, which
an install replaces.

```sh
stoandl language installed                 # the packs on the watch: built-in English first, * = active
stoandl language add fr_FR                 # download and add a pack without switching to it
stoandl language use de_DE                 # switch to a pack on the watch (slot, locale or name)
stoandl language use english               # the built-in English; the packs stay
stoandl language remove 2                  # free a slot (removing the active pack switches to English)
```

On such a watch an install adds the pack to a free slot and switches to it (`add` and a font pack don't
switch); it is refused when all four slots are in use, and a catalog install when that locale is already on
the watch (remove it first). On one-pack firmware `installed`,
`use` and `remove` answer that the watch holds one pack. There the `language` watch pref (English/Custom,
`stoandl settings set language English`, PebbleOS 4.28 and later) switches between English and the pack;
upstream dropped it, the fork keeps it for one-pack firmware only. On 4.42 and later it isn't listed or sent
(the firmware uses the key for the active pack's slot), and `language use english` does what it did.
`stoandl language status` prints the current state at any time (`idle`, `downloading`, `installing`,
`done`, `failed`).

## Developer connection

Bridge the Pebble SDK / CloudPebble to the connected watch, so you can install and live-debug
watchapps through stoandl the way the official phone app's developer connection does — not just
`stoandl apps install`. `stoandl developer start` brings up libpebble3's LAN WebSocket server on **port
9000**; it relays raw Pebble-protocol frames to/from the watch, installs `.pbw` bundles, and streams
PKJS logs. Point the SDK at this host:

```sh
stoandl developer start            # prints the host's LAN address(es) + a security warning
# on your dev machine (in a watchapp project):
pebble install --phone <host-ip>   # install + run on the watch
pebble logs    --phone <host-ip>   # stream app + PKJS logs
stoandl developer status           # active / inactive / failed (exit 1, e.g. port 9000 taken)
stoandl developer stop             # tear the server down
```

> ⚠ **Security.** The server binds `0.0.0.0:9000` (all interfaces) with **no authentication**: while
> it runs, anyone who can reach this host on the network can install apps and relay protocol traffic to
> the watch. It's therefore off by default and started explicitly; stop it when you're done developing.
> It's a plain LAN listener — nothing is uploaded anywhere (no egress).

Once started, the server comes back by itself when the watch reconnects (libpebble3 re-arms it) until
`stoandl developer stop`; that memory doesn't outlive the daemon. Set the key below to start it on the
first watch connect after the daemon starts (handy for a dedicated dev device):

| Key | Default | Meaning |
|-----|---------|---------|
| `developer.autostart` | `false` | Auto-start the developer connection (LAN server, port 9000) on the first watch connect after a daemon start; it then survives reconnects by itself. Leave off unless you accept the unauthenticated-LAN-listener exposure above; `stoandl developer start`/`stop` work on demand regardless. |

## Health / activity

Pull the watch's health data — steps, distance, calories, active minutes, **sleep** sessions,
**heart rate** (incl. resting HR and per-zone minutes), and **workout** sessions (Walk / Run /
OpenWorkout) — into the host. libpebble3 ingests the watch's health frames into its database on its
own; the watch only sends them when **asked**, and headless stoandl has no dashboard to show them in,
so stoandl requests the data and projects it to a local NDJSON store other tools can read.

```sh
stoandl health                 # last 7 days: steps / distance / sleep / active / resting+avg HR
stoandl health 30              # last 30 days
stoandl health activities      # recent Walk/Run/workout sessions, with their average and max heart rate
stoandl health sync            # ask a connected watch to sync now, then re-export (with
                               # power.pause_datalog_screen_off and the screen off: nothing new)
stoandl health dump daily      # raw NDJSON (daily | activities)
```

Files are written under `~/.config/stoandl/health/` (honouring `XDG_CONFIG_HOME`):

- `daily.ndjson` — one object per day (keyed by date), upserted on each sync; with blood oxygen readings
  (a Time 2 with `spo2` on in `stoandl health profile`) also `spo2_avg` and `spo2_min` in %.
- `activities.ndjson` — one object per workout session (keyed by start time); with a heart-rate reading during
  it also `avg_hr`, `max_hr` and `hr_zone_min` (minutes in zones 1–3, as in `daily.ndjson`). Without
  `hrm_activity` the watch measures only every 10 minutes or less often, so a short walk often has none.
- `samples/<date>.ndjson` — minute-level steps + heart rate (only with `health.export_samples`), and `spo2`
  (%) with `spo2_q` (the watch's signal quality code) in a minute with a blood oxygen reading.

Units are normalised for consumers: **distance in metres, energy in kcal, durations in minutes**;
timestamps are unix epoch seconds. Both halves are local-only (no egress), so they're **on by default**.

> **Session distances written by earlier versions are 100× too small.** `activities.ndjson` divided the
> session's `distance_m` by 100 (the watch sends metres, not centimetres). Rows inside the
> `health.export_days` window are rewritten correctly at the next export; older rows keep the wrong
> value (multiply by 100). `daily.ndjson` was always right.

| Key | Default | Meaning |
|-----|---------|---------|
| `health.sync` | `true` | Request a health sync from the watch on every connect (incremental — the first run, with an empty DB, is a full pull). Costs a little watch BLE/battery. |
| `health.export` | `true` | Project the synced data to NDJSON under `~/.config/stoandl/health/` whenever new data arrives. |
| `health.export_samples` | `false` | Also write minute-level samples (steps + heart rate per minute, and blood oxygen in a minute with a reading). Much higher volume than the daily summary, so off by default. |
| `health.export_days` | `30` | How many days back each export re-projects (the daily/activities/samples window). Days already written outside the window stay in place. |

**Health profile.** The watch's own tracking settings are not stoandl keys: they live on the watch and
stoandl edits them with `stoandl health profile set <key> <value>` (GUI: Settings → Health profile).
`age` and `birth_year` set each other. `max_hr` follows from the age (220 − age, at least the elevated heart
rate): libpebble3 sends the watch that value whatever was set, so it is read-only. So is `hr_zones`, where
the watch's Fat Burn, Endurance and Performance zones start: 50, 70 and 85 % of the heart rate reserve
(`max_hr` − `resting_hr`), so a new age or resting heart rate moves them. `resting_hr` takes 30 up to the
elevated heart rate (100 bpm by default): the watch needs it no higher than that.
`hrm_interval` takes `5min`, `10min`, `30min`, `1h` or `off`. `5min` arrived in PebbleOS 4.39.0, so
stoandl refuses it unless every connected watch runs 4.39.0 or newer, and asks you to connect the
watch first when none is; older firmware would treat it as invalid and show and measure 10 minutes. A
5-minute interval picked on the watch itself is kept as is.
`spo2` (blood oxygen, `on`/`off`) and `spo2_interval` (`10min`, `30min`, `1h` or `off`; the firmware measures
SpO2 every 10 minutes at most) take effect on a Time 2 running PebbleOS 4.42 or newer, the first with room for
the switch in its `spo2Preferences` record. On anything else `health profile` marks both rows
`[needs a Time 2]` or `[needs PebbleOS 4.42]`, and a set is stored and sent once the watch can take it.
