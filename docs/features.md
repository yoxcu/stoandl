# Features

What stoandl supports today, and what it doesn't yet.

stoandl is a **headless daemon for Linux** — that's the whole point. Every other Pebble companion
(the official Core Devices app, microPebble, Gadgetbridge) is an Android/iOS GUI app tied to a phone
OS and usually a cloud account. stoandl runs as a systemd user service on a Linux phone (postmarketOS)
with no UI and no sign-in, talking to the watch over Bluetooth — BLE for modern watches, Bluetooth
Classic for classic-era ones. Many gaps below are deliberate consequences of that (no health
dashboard, no store account); others are genuine TODOs.

Features are grouped by readiness. **[Working today](#working-today)** is implemented and verified on
hardware, by a test run or by daily use (the 2026-12-16 sign-off: a OnePlus 6 on postmarketOS with a
Pebble Time 2 on PebbleOS 4.48.3); each entry's note names the rows still open, mostly those that need a
Time Steel, a second watch or older firmware. **[Implemented — to be tested](#implemented--to-be-tested)**
is written but its core isn't verified on hardware yet (test plan: [TESTING.md](../TESTING.md)).
**[Not yet implemented](#not-yet-implemented)** is the roadmap.

## Working today

### Notification sync

Desktop → watch: D-Bus `org.freedesktop.Notifications` → the Pebble timeline. This is the core of
stoandl and runs automatically once the daemon is up and a watch is connected — no command needed.
It also forwards the notifications that never pass through `Notify` — sandboxed (Flatpak) apps on
Plasma ≥ 6.7, whose portal notifications plasmashell draws itself, and GApplication apps on GNOME
(`org.gtk.Notifications`) — see [below](#notifications-from-sandboxed-and-gtk-apps).

### Notification dismiss

Watch → desktop: `Dismiss` / `AncsDismiss` actions mark the notification read on the watch **and**
close it on the desktop, so dismissing on the wrist clears it there too. Automatic. A `Notify`
notification is closed with `CloseNotification()`; GNOME ≥ 42's relay refuses that for a live
notification another app posted, so stoandl then closes it on GNOME Shell's own object, which uses the
same ids (`notify-send` never showed the problem because its ids aren't live any more). Portal and GTK
notifications are removed with their backend's `RemoveNotification`. _Signed off by daily use (2026-12-16;
[TESTING.md §5.34i–k](../TESTING.md))._

Desktop → watch (`notification.sync_dismissals`, default on; signed off by daily use, [TESTING §5.42](../TESTING.md)):
a notification closed by the user or its app on the desktop or phone (`NotificationClosed` reason 2 or 3),
or withdrawn through the portal or GTK, is dismissed on the watch too. A popup that only times out into
the history stays. Extensions' `closeNotification` (message read elsewhere) takes the same path.

The watch's own history is the other half: on PebbleOS 4.46 or later its setting *Sync Notification
Dismissals* (`notifDismissalSync`, Watch settings) takes a notification dismissed this way, or dismissed or
replied to on the wrist, out of the watch's notification history too, and a notification re-sent under the
same id after a dismiss isn't shown again. Without it the item only leaves the popup and stays in the history.
The two stay separate switches: `notification.sync_dismissals` decides what stoandl tells the watch, the watch
setting what the watch does with it (signed off by daily use, [TESTING §5.83](../TESTING.md)).

Actions from the watch's history: stoandl advertises capability bit 3, so Reply, Mute, app actions and
Dismiss are offered on a notification opened from the watch's Notifications app, not only on the popup
(signed off by daily use, [TESTING §5.42](../TESTING.md); on the Time Steel, 5.42d, still open).

### App / watchface management

Manage the watch locker — list, launch, install (`.pbw`) and remove apps & watchfaces.

```sh
stoandl apps                       # list watchfaces and apps in the locker
stoandl apps launch <name|uuid>    # launch an app or watchface on the watch
stoandl apps remove <name|uuid>    # uninstall an app or watchface from the locker
stoandl apps install app.pbw       # install a .pbw onto the connected watch
stoandl apps hide|show <name|uuid> # take a watchapp out of the watch's launcher, or put it back
stoandl version                    # version of the running daemon (and this CLI)
```

`launch` / `remove` match a watch app by UUID or by (case-insensitive) name — exact name first,
then substring. If the name is ambiguous the command lists the candidates so you can pick the UUID.
`apps` flags each entry as `active` (current watchface), `sideloaded`, `config` (has a settings
page), `system`, `synced` (on the watch) or `hidden` (left out of the watch's launcher). System apps cannot be
removed. Hiding is new and to be tested (below, [TESTING §5.101](../TESTING.md)).

### Backup & restore

stoandl keeps your whole setup — the locker DB, the cached `.pbw` binaries, app order, the active
watchface, and PKJS/Clay settings — under `~/.config/stoandl/`. None of it is tied to a specific
watch, so it survives unpairing: when you re-pair a watch, libpebble3 re-syncs the locker back onto
it automatically.

```sh
stoandl backup [out.tar.gz]   # default: ./stoandl-backup-<timestamp>.tar.gz
stoandl restore <in.tar.gz>   # stop the daemon first; --force to override
```

For a guaranteed-consistent snapshot, stop the daemon before `backup` (it's safe to run live, but
the SQLite DB is captured mid-write). `restore` moves any existing `~/.config/stoandl/` aside to
`stoandl.old-<timestamp>` rather than overwriting it, and refuses to run while the daemon is up.
Note: settings a watchapp writes *directly on the watch* (the C `persist_write` API, as opposed to
Clay/PKJS config) live only on the watch and are not part of this backup.

### PKJS (PebbleKit JS)

Watchapp companion scripts run in GraalJS (XHR, AppMessage, webhooks). The JS bridge initialises when
the watch connects and the app is launched — no command; it's part of running an app that ships a
`pkjs/index.js`.

_Implemented — to be tested ([TESTING.md §5.33f](../TESTING.md)):_ with the libpebble3 bump, watchapp JS
reaches only an allow-list of host methods (before, any Java method), intercepted XHRs (timeline-pin
apps) fire `onload`, and a reused `XMLHttpRequest` sends again.

_Signed off by daily use (2026-12-16; [TESTING.md §5.70q–r](../TESTING.md)):_ an XHR ends instead of hanging on a
dead link: 15 s to connect, then the app's `xhr.timeout` (60 s when it sets none) for the whole request,
with `timeout` and `loadend` events; `abort()`, and closing the app, stop a request in flight and close its
connection. A failed request logs one WARN line with its host only, no stack trace and no query (which often
carries the location or an API key); `STOANDL_LOG=DEBUG` adds its stack.

_Signed off by daily use (2026-12-16; [TESTING.md §5.73m–n](../TESTING.md)):_ a connection closes right after its
last answer instead of idling in a pool until the server closes it (whose FIN woke a sleeping phone; a
half-closed pooled connection also failed the next request with `EOFException`), and an app's HTTP client
ends with its session.

_Signed off by daily use (2026-12-16; [TESTING.md §5.72](../TESTING.md)):_ PKJS sessions start on one shared GraalJS
engine (one per host-access policy, so PKJS and plugins get one each) with the shims parsed once, so an app's
JS starts 2–3× faster (warm JVM on x86: ~45–57 ms → 13–25 ms per session), and Truffle's per-launch
"fallback runtime" warning is gone from the journal.

### App configuration pages (Clay)

Serve a PKJS app's config page via a local proxy, so you can change its settings from a browser.

```sh
stoandl config [app]   # open a PKJS app's Clay config page (launches the app if needed)
```

While plugins are on, the page may reach only the hosts the app is allowed
([below](#settings-pages-only-the-apps-granted-hosts-pebbleopenurl)).

### Watch settings (advanced)

Set the "advanced" watch prefs the official app exposes (quick-launch buttons, ambient-light
threshold, backlight, vibration, etc.), applied authoritatively on connect.

```sh
stoandl settings [filter]      # list the watch's advanced settings (quick-launch, backlight, …)
stoandl settings set <id> <v>  # set one, e.g. settings set lightAmbientThreshold 200
```

Or via `watch.<id>` config keys. See [configuration.md](configuration.md#watch-settings-advanced).
_Hardware-verified._

_Implemented — to be tested ([TESTING.md §5.33j](../TESTING.md), 5.30b):_ the libpebble3 bump brings the
newer prefs: the Quiet Time weekday/weekend hours (`dndWeekdaySchedule`, a `HH:MM-HH:MM` window that
needs its `…Enabled` switch on; before PebbleOS 4.42, see [Quiet Time schedules](#quiet-time-schedules-pebbleos-442)), `dndAutoDismiss`, `lightPreset`, `lightDynamicMode`, `unitsWind` and
`language` (removed again upstream with the `de47e36f` bump); `langEnglish`, `lightDynamicIntensity` and `dynBacklightMinThreshold` are gone. The
notification timeout can't be set below 15 s (shorter ones vanish without a vibe). Text size is
two settings, `systemTextSize` and `notifTextSize` (upstream PR #443, cherry-picked), which the phone can
set from fw 4.39; the old `textStyle` is gone.

_Signed off by daily use (2026-12-16; [TESTING.md §5.64](../TESTING.md)); a watch below 4.41 (5.64d) is still open:_
`dndNotificationBacklight` (PebbleOS 4.41), the Quiet Time switch that stops notifications lighting the
screen, listed under Quiet Time in the GUI.
A setting a firmware release introduced carries that release in libpebble3 (`WatchPref.minFirmware`, a fork
addition: this one, the 4.39 text sizes, and the 4.22–4.37 keys `lightPreset`, `lightDynamicMode`,
`language`, `musicShowAlbumArt`, `dndAutoDismiss` and `unitsWind`): libpebble3 doesn't send it to an older watch, which would
reject the key and have it re-sent on every connect, stoandl skips a `watch.*` pin for it on such a watch
and says so on `settings set`, and `stoandl settings` names the release in its description.

_Signed off by daily use (2026-12-16; [TESTING.md §5.5q](../TESTING.md)):_ quick-launch buttons also take the
firmware system actions the official app offers — Quiet Time, Backlight, Motion Backlight, Airplane Mode,
Toggle Touch, Timeline Past, Timeline Future, Clear Notifications (libpebble3's `SYSTEM_SHORTCUTS`, in its
order) — by name in the CLI and config and from the GUI's dropdown, and list them
by name (the hold-Back and tap-Down defaults showed as raw UUIDs before). _Signed off by daily use (2026-12-16; [TESTING.md
§5.5r](../TESTING.md)):_ the fw 4.39 Toggle Touch action, offered only for a touch watch (Pebble
Time 2, Pebble Round 2) on 4.39 or later and marked "touch watches only" while no watch is connected.
libpebble3 (fork) doesn't send it to a watch without it, which would read it as an uninstalled app (a tap on
such a button reboots firmware older than 4.40). _Signed off by daily use (2026-12-16; [TESTING.md 5.77r](../TESTING.md)):_
Clear Notifications (PebbleOS 4.38+, every watch), gated the same way. _Implemented — to be tested
([TESTING.md 5.5s](../TESTING.md)):_ Nothing (PebbleOS 4.38+), for a button that does nothing: a hold button that is
`off` opens the watch's Quick Launch setup, so the GUI now calls that *Unassigned*, as the watch does.

### Bluetooth Classic transport

Classic-era Pebbles (Pebble Time / Time Steel; by class also the original Pebble / Steel and Time
Round) connect over **Bluetooth Classic** (RFCOMM/SPP), their reliable native transport, rather than
BLE (where they're a firmware-side reconnect race). discover → auto-pair → connect → the full Pebble
protocol → auto-reconnect after going out of range / into airplane mode (it pages the watch's fixed
address, so no advertising is needed). The protocol layer is transport-agnostic, so every feature
here works the same over Classic — the lone exception is the BLE-only battery *level* read-out. The
JVM/BlueZ side (RFCOMM socket via a `java.lang.foreign` (FFM) socket — no native library, so it
carries no glibc-only blob — native SDP channel resolution, the scanner, Classic pairing) spans this
repo and the libpebble3 fork. On by default (experimental) — it's idle when no classic watch is
paired (the BR/EDR inquiry only runs during a pairing window), so disable it with
`classic.discover = false` if you never use a classic-era watch:

```ini
# ~/.config/stoandl/stoandl.conf
classic.discover = false    # turn off classic-era Pebble discovery (on by default)
```

_Hardware-verified on a Pebble Time Steel. The JNA→FFM rewrite removes the Classic transport's own
native blob and is pending re-test on the phone. One glibc-built native library remains: androidx's
SQLite JNI library, which on musl is handled by `SqliteNative` (see
[musl: bundled SQLite](#musl-postmarketos--alpine-bundled-sqlite))._

_Fixed 2026-09-29: when a config file existed but omitted `classic.discover`, Classic discovery was off
(an absent key was read as `false`), so a Time / Time Steel never showed up in `watch pair`. An absent
key now means on. Signed off by daily use (2026-12-16; [TESTING.md §5.32d](../TESTING.md)); pairing a Time
Steel with it (5.32d3) is still open._

See [devices.md](devices.md) for how to enable and use it, and
[configuration.md](configuration.md#bluetooth-classic) for the config keys.

### BLE pairing / bonding

Headless BlueZ agent (Numeric Comparison / MITM / SC). When pairing, the watch shows a **6-digit
code**. Confirm it on the watch, and answer `y` when `stoandl watch pair` shows the same code; a piped
answer (`echo y | stoandl watch pair`) counts too. With `--yes`, or with nothing to read an answer from
(e.g. `ssh host stoandl watch pair` without `-t`), the CLI accepts it by itself and says so. Either way,
the watch-side confirmation is the MITM check. Subsequent reconnects are automatic. stoandl's agent is the
system's default one, so it refuses every other pairing: from anything that isn't a Pebble, and at any time
no pairing window is open. It also authorises services (`AuthorizeService`) for Pebbles only, so a device
you paired elsewhere and didn't mark trusted can't open a profile while stoandl runs (`bluetoothctl trust
<mac>` fixes that).

```sh
stoandl watch pair [--yes]        # pair a new watch (~2 min window; finds BLE and classic watches; --yes: don't ask for the code)
stoandl watch list                # known watches, their connection state and battery level
stoandl watch connect B349        # connect a specific known watch by name/substring (switches the active watch)
stoandl watch disconnect          # keep every watch disconnected until `watch connect` (see Manual disconnect)
stoandl watch connect             # resume after `watch disconnect`
stoandl watch repair B349 [--yes] # re-pair ONE watch by name/substring (forgets just it, then pairs)
stoandl watch unpair [name]       # forget watches on this host — all of them, or just the named one
```

_Signed off by daily use (2026-12-16; [TESTING.md §5.32e](../TESTING.md)):_ a pairing you decline (or leave
unanswered for 60 s) ends the window and isn't retried: no further pairing requests reach the watch
until you open the next pairing window. A pairing window also discovers with the display off
(it's an explicit request), but only while the host is awake, so keep a phone that
suspends with the display off awake while pairing. If the window can't discover, `watch pair` prints
why (Bluetooth off, another watch connecting, the phone slept, the scan failing to start) instead of
timing out silently.

_Implemented — to be tested ([TESTING.md §5.74](../TESTING.md)):_ a **second watch** can be paired while
the first is connected (BLE or Bluetooth Classic), and a Classic one also while the first is away: the window waits for a watch that wasn't known
when it opened, the new watch takes the link over once it bonds, and a declined or timed-out pairing hands
the connection back to the watch that had it. Known watches reconnect only through libpebble3's connect
goal, which only pairing and `stoandl watch connect` move (the Classic pairing step no longer re-requests a
known classic watch). The GUI offers *Re-pair* on a disconnected or endlessly
connecting watch, and the pair dialog offers to turn on Bluetooth Classic for a Pebble Time / Time Steel /
Round.

If you forget the host **on the watch** (one-sided bond), stoandl notices the watch endlessly
re-connecting and dropping, and sends a notification with a one-tap **Re-pair** button — or run
`stoandl watch repair <name>`. `pair` never disturbs other watches, so it's safe with multiple
Pebbles. Conversely, if the pairing is removed **on this computer** (e.g. `bluetoothctl remove`)
while the watch still holds its side, stoandl forgets the now-unusable watch and notifies you: a
half-removed bond can't be restored, so unpair it on the watch too and `stoandl watch pair` again.
(To forget a watch cleanly, use `stoandl watch unpair`, not `bluetoothctl`.)

stoandl never deletes a pairing just because the watch failed to connect, for example while Bluetooth
restarts or the adapter is reloaded; the watch simply reconnects afterwards. It acts only on BlueZ's
own evidence, the two cases above: repeated authentication-failure disconnects (the **Re-pair**
notification deletes nothing until you tap it), or a pairing already gone on this computer.
`bluetoothctl remove` deletes BlueZ's record of the watch too, so that "pairing removed" notice only
comes once BlueZ sees the watch again. These alerts stay on the desktop; they are not sent to a watch.
The failure-count "stale-bond reaper" that deleted a good bond after an adapter reload is gone.
_Signed off by daily use (2026-12-16; [TESTING.md §5.32c](../TESTING.md))._

### Automatic reconnect

Bonded reconnect after a watch disconnect, daemon restart, or coming back into range. Reconnection is
delegated to BlueZ's own background auto-connect: the watch is marked `Trusted` and a single standing
`Device1.Connect()` intent is left in place, so BlueZ links it up the instant it's reachable — no
polling, no Connect/Disconnect churn, no process-restart watchdog. Classic-era watches reconnect by
paging the watch's fixed address, so it survives airplane mode. Either way it links up on its own,
with no restarts.

Reconnection needs the adapter's LE scanner free; another process running Bluetooth discovery blocks
it — stoandl warns (and sends a desktop notification) when it detects that. See
[devices.md](devices.md#wont-reconnect) if a watch won't come back.

**Multiple paired watches — switch by hand.** stoandl links one watch at a time: the one you last
connected or paired, and only that one reconnects, after a drop, a resume or a restart. `stoandl watch
connect <name>` (or *Connect* on a watch in the GUI's Watch page) switches: the chosen watch gets the
connection goal and every other watch loses it, in libpebble3's database too, so the old watch's link or
connect attempt ends at once and a restart reconnects only the new one. A switch is refused while a
firmware or language update runs, since the updating watch has to reconnect to confirm it, and while a
pairing window is open, whose end gives the goal back to the watch that had it. A bare
`stoandl watch connect` gives the goal back to the most recently connected watch when none holds it (a
declined pairing, the watch that held it unpaired); it leaves an open pairing window's goal alone. _The automatic "follow the wrist" switching
(`connection.autoswitch`) was removed on 2026-10-21: rotating the goal between watches that were away kept
the phone awake, and it rotated off a watch that was still linking up. A leftover line in stoandl.conf is
ignored with a warning._ _To be tested ([TESTING.md §5.30](../TESTING.md))._

### Music / now-playing control

Bridges desktop media players (MPRIS over D-Bus, on the session bus) to the watch's native Music app:
now-playing (title/artist/album, play state, position) plus play/pause, next/previous and volume from
the watch. Volume drives the master/output level by default (auto-detected `wpctl`/`pactl`/`amixer`,
configurable) or the active player's own MPRIS volume (`music.volume`). Follows the actively-playing
player; `playerctld` is skipped so it doesn't duplicate. On by default (`music.enabled`); local-only,
no egress, no command — it just tracks whatever's playing. A player that can seek but can't change
track (a podcast or audiobook app, a single video) gets ±15 s seeks from next/previous instead, and the
watch shows fast-forward/rewind for it; a seek on the desktop updates the watch's progress at once
([TESTING §5.43](../TESTING.md)).

_Hardware-verified. Note: stoandl must identify as `OSType.Android` in the PhoneAppVersion handshake
(`PebbleIntegration` overrides the JVM default `OSType.Unknown`) — the firmware gates its music path
on the phone's OS type, so without this the Music app stays blank and its buttons do nothing._ See
[configuration.md](configuration.md#music--now-playing).

### Weather

Fixed locations (and an optional GeoClue2 GPS "current location") from Open-Meteo (free, no account)
pushed to the watch's Weather app **and** as **timeline pins**, replicating the original Core
companion app: a **Sunrise** and a **Sunset** pin per day (today … +2 days) for the primary location,
with the daytime/overnight halves split from Open-Meteo's hourly forecast. The primary follows
GPS-then-first-location priority; other locations show in each pin's detail view. No libpebble3
change — pins use the public `LibPebble` timeline API. Refreshes on an interval and on connect; on by
default, `weather.pins = false` disables just the pins. The GPS entry's forecast position moves only once
a fix is more than 5 km away (and outside its own accuracy radius), so a jittering neighborhood-level fix doesn't rewrite the pins on every refresh. The position is looked up at most every 45 min (cell tower, no GPS), and a watchapp's recent fix answers too: weather and watchapp geolocation share one GeoClue provider, whose client stops at each answer. Its coordinates are rounded to about 2 km before they go to Open-Meteo or Nominatim, so a watchapp's GPS fix discloses no more than weather's own scrambled one. Temperatures are in the watch's own unit
(`stoandl health profile set units metric|imperial`, and from fw 4.45 its Temperature setting), which fw 4.37+
also uses for its weather warnings.

```sh
stoandl weather                          # force a refresh now
stoandl weather search Lyon [--add [n]]  # find a city, add it (weather.place_search; to be tested)
```

_Hardware-verified. (Watch firmware only surfaces the next ~2–3 days of timeline, so the furthest
pins sync but may not display.)_ Following the watch's units instead of the removed `weather.units`, and
non-ASCII location names such as "München" on fw ≥ 4.34, are _to be tested_ ([TESTING.md §4.4–4.4c,
§5.33i](../TESTING.md)). See [configuration.md](configuration.md#weather). A weather plugin you choose can take
Open-Meteo's place ([below](#weather-from-a-plugin-the-preferred-plugin-per-source), to be tested).

### Calendar sync / timeline pins

Desktop calendar events → the watch timeline as native calendar pins, via libpebble3's
`PhoneCalendarSyncer` fed by a Linux `SystemCalendar` reader (so libpebble3 owns all pin
creation/diffing/deletion). DE-agnostic sources: local `.ics` files/dirs, best-effort discovery of the
DE's local calendars (`calendar.discover` — e.g. Calindori on Plasma Mobile), published iCal feed URLs
and CalDAV (auto-discovers all of an account's calendars via RFC 6764/4791, or a single collection
URL). CalDAV passwords go in the system keyring (`org.freedesktop.secrets`), else a 0600 `secrets`
file beside the config — never in `stoandl.conf`.

```sh
stoandl calendar list                 # synced calendars + enabled state
stoandl calendar sources              # editable sources (CalDAV accounts / iCal feeds / .ics) + ids
stoandl calendar add caldav https://dav.example.com/alice/ alice   # prompts (no echo) for the password
stoandl calendar passwd <id>          # change a stored CalDAV password
stoandl calendar remove <id>          # drop a source (and its stored password)
stoandl calendar disable <id|name>    # stop syncing one calendar (enable to undo)
stoandl calendar icon <id|name> GenericEmail   # its pins' icon (default: the calendar icon)
stoandl calendar sync                 # force a re-read now
stoandl calendar dump <file|url>      # parse + print events offline (no daemon/watch needed)
```

Recurrence (RRULE/RDATE, minus EXDATE) is expanded with ical4j; all-day events, per-event timezones
and event reminders (VALARM) are handled. Refreshes on `calendar.sync_interval`, on local `.ics`
change (filesystem watch), and on demand. On only when a `calendar.*` source is configured; local
sources are egress-free. Manage sources from the GUI (**Settings → Calendars**) or the CLI; changes
apply live (no restart). _**Hardware-verified** — local `.ics`, CalDAV (incl. auto-discovery) and
local DE-discovery (`calendar.discover`, signed off by daily use 2026-12-16, §5.60): pins, reminders,
enable/disable, deletion. [TESTING.md §5.7](../TESTING.md). iCal-URL feeds are still to be tested
(§5.58). Known gaps (the rest of libpebble3's calendar surface is
not done):_

- _**RSVP / pin actions** — the watch doesn't show Accept/Maybe/Decline/Cancel on calendar pins
  (`supportsPinActions=false`). Write-back needs CalDAV scheduling/iTIP and so is **CalDAV-only**
  (read-only `.ics`/feed sources can't write back). Tracked under
  [Not yet implemented](#not-yet-implemented) below._
- _**Attendee metadata is partial** — names/emails only; `isCurrentUser`/`isOrganizer`/`role`/
  `attendanceStatus` (PARTSTAT) aren't parsed, so pins show no RSVP "Status" line and the syncer's
  hide-declined-events filter never triggers._
- _**GNOME EDS / KDE Akonadi *online* calendars** (Google/Nextcloud/MS) aren't read from the native
  store — reach them via `calendar.ical_urls` or `calendar.caldav`. A GNOME EDS reader (raw D-Bus, to
  avoid a musl-breaking native `libecal` dep) is a possible future addition._
- _Minor: a singly-**edited recurring occurrence** shows at its original time (detached `RECURRENCE-ID` overrides are skipped to avoid duplicates)._

_Signed off by daily use (2026-12-16; [TESTING.md §5.56a](../TESTING.md)):_ all-day events are sent at UTC midnight of their date,
which the watch expects (east of UTC they landed on the previous day). _Implemented — to be tested
([TESTING.md §5.33l](../TESTING.md)):_ with the libpebble3 bump a reminder offers Dismiss/Snooze on the watch.

_Signed off by daily use (2026-12-16; [TESTING.md §5.61a–c](../TESTING.md)):_ a local `.ics` file is parsed again
only when its content changed, not on every sync tick or vdirsyncer rewrite (a read and a checksum
instead); a weekly series with a date-only `UNTIL` on a timed start (old Outlook/Thunderbird data) and a
recurring event in floating time expand instead of failing; `calendar.todos` no longer starts a calendar
sync, and the reminder settings start one, not two.

See [configuration.md](configuration.md#calendar).

Reminders, declined events and the reminder vibration are configurable (`calendar.reminders`,
`calendar.show_declined`, `calendar.reminder_vibe`), live without a restart
([TESTING §5.43](../TESTING.md)).

_Signed off by daily use (2026-12-16; [TESTING.md §5.73](../TESTING.md)):_ each source says why its last read
failed and when it last read fine (`stoandl calendar sources`: `problem: Sign-in failed (401)`, `last sync:
just now`; the GUI shows the same per source and can browse for a local `.ics` file or folder).

### Watch screenshot

Capture the watch's current screen to a PNG on the host — handy for sharing watchfaces and filing bug
reports (the official app has it).

```sh
stoandl screenshot                 # → ~/Pictures/Screenshots/pebble-screenshot-<time>.png (prints the path)
stoandl screenshot watchface.png   # → a name you choose
stoandl screenshot ~/Pictures/     # → a timestamped PNG in that directory
```

libpebble3's `ScreenshotService` does the protocol work over the SCREENSHOT endpoint and decodes the
1-bit (classic) or 8-bit (colour) framebuffer; a small fork addition exposes the decoded pixels
(`takeScreenshotPixels()` → ARGB `IntArray`) because the existing `takeScreenshot()` returns a Compose
`ImageBitmap` that is a null stub on the JVM/desktop build. stoandl encodes the pixels to PNG with a
tiny `Deflater`-based encoder (no `java.awt`/`ImageIO`, so it stays portable on musl/postmarketOS).
Works on colour (Basalt/Chalk/Emery) and 1-bit classic Pebbles alike. Purely local — no egress.
_Hardware-verified. [TESTING.md §5.15](../TESTING.md)._ _Signed off by daily use (2026-12-16; [TESTING.md
§5.73](../TESTING.md)):_ the capture runs as a daemon watch task (D-Bus `TakeScreenshot` answers
at once, `TaskStatus` follows it), so a slow transfer never freezes the GUI; with no path it lands in the
XDG Pictures/Screenshots folder (localized names included), and the GUI shows a preview with *Open* and
*Open folder*.

### Find my watch

Make a misplaced watch ring continuously so it can be located.

```sh
stoandl watch find   # ring the watch until you press the button on its screen
```

Reuses the incoming-call path (`currentCall`): the watch shows a call screen named "Find My Watch"
and rings like a real call until the button on that screen is pressed, which clears it. Host→watch
only, no `.pbw` and no egress. _Hardware-verified. [TESTING.md §5.10](../TESTING.md)._

### Time / timezone sync

The watch's clock is set on every connect (libpebble3's negotiator sends `SetUTC` with unix time +
UTC offset + timezone name) and on watch request. stoandl additionally re-pushes the clock when the
**host** timezone changes mid-connection, watching `org.freedesktop.timedate1`'s `PropertiesChanged`
on the system bus (a headless analogue of Android's `ACTION_TIMEZONE_CHANGED`, which libpebble3's JVM
target left as a no-op). It re-reads the zone on each change (the JVM caches its default timezone at
startup, so the cache is invalidated first, else the resend would carry the stale offset). Covers
`timedatectl set-timezone` / a DE timezone toggle and NTP enable/sync at once. A plain DST rollover or a
bare `set-time` clock step isn't signalled by timedated; it reaches the watch within an awake hour through
libpebble3's hourly check (since `1feecdf0`: a `GetTime` with a 10 s timeout, then a `SetUTC` only on ≥ 2 s
drift or a changed zone id or offset), which reads the same cached zone the follower invalidates (_to be
tested_, [TESTING §5.9a](../TESTING.md)). Automatic,
no command. _Hardware-verified, the hourly check excepted. [TESTING.md §5.9](../TESTING.md)._

### Health / activity sync

Pull the watch's health data (steps, distance, calories, active minutes, **sleep** sessions, **heart
rate** incl. resting HR + HR-zone minutes, and **workout** sessions: Walk/Run/OpenWorkout) into the
host. The official app syncs to Apple Health / Google Fit; headless stoandl has no dashboard, so its
"target to write to" is a local NDJSON store other tools can consume.

```sh
stoandl health              # last-N-day summary table
stoandl health activities   # one row per workout
stoandl health dump         # raw export
stoandl health sync         # pull fresh data from a connected watch now
```

Two halves, both wiring-only — **no fork change**: libpebble3's `HealthDataProcessor` already ingests
the watch's health datalog frames into the shared `libpebble3.db`, and `Health`/`HealthService` are
real on the JVM (not no-op stubs). The gaps were that nothing requested the data and nothing exposed
it. stoandl now (a) fires `requestHealthData` on every connect (incremental — the first run, with an
empty DB, is a full pull; `health.sync`, on by default), and (b) a `HealthExporter` projects the DB
to `~/.config/stoandl/health/` whenever new data lands (`health.export`, on by default):
`daily.ndjson`, `activities.ndjson`, and opt-in minute-level `samples/<date>.ndjson`
(`health.export_samples`, off — high volume). Units are normalised for consumers (metres, kcal,
minutes), and queries reuse libpebble3's own aggregation + sleep-grouping. Local-only, no egress.
_**Hardware-verified.** [TESTING.md §5.21](../TESTING.md)._ _Implemented — to be tested
([TESTING.md §5.219, 5.219d](../TESTING.md)):_ with the libpebble3 bump the v14 minute records of fw
4.38.0/4.38.1 are no longer dropped and a workout's active and resting kcal are no longer swapped; a
workout's distance is exported in metres (it was 1/100 of that). See
[configuration.md](configuration.md#health--activity).

### Battery level read-out

Surface the connected watch's battery level (the standard BLE Battery Service 0x180F / 0x2A19
characteristic libpebble3 already subscribes to).

```sh
stoandl watch battery   # the connected watch's battery level
stoandl watch list      # each connected watch's line gains a trailing NN%
```

It also shows in the watch-info block that goes into the `stoandl support` bundle (a `Battery:`
line). Purely informational, local-only, no config, no egress. Wiring-only, no fork change (the level
is only read when a watch is connected; a disconnected watch shows none). Over **Bluetooth Classic**
this is unavailable — the level rides a BLE GATT service (see
[Battery level over Bluetooth Classic](#battery-level-over-bluetooth-classic)); the richer
[battery insights](#battery-insights) do work over Classic. _**Hardware-verified.**
[TESTING.md §5.20](../TESTING.md)._

### Battery insights

The local equivalent of the official Core app's "Battery" screen (which is a cloud WebView the
backend computes from uploaded telemetry). stoandl decodes the watch's hourly analytics
*native-heartbeat* — state of charge, real voltage, the firmware's own time-to-empty, and a measured
charge signal — locally, in the `WebServices.uploadAnalyticsHeartbeat` hook libpebble3 already routes
the blob to (zero fork change; it's the very blob the official app forwards to its cloud, decoded
on-device here instead).

```sh
stoandl watch battery insights   # charge trend, discharge rate, time-to-empty, cycles, voltage
stoandl watch battery history    # the battery %-over-time series (--since 24h / 7d / …)
stoandl watch battery activity   # per-hour battery drain + notifications-received counts
stoandl watch battery power      # estimated usage share: what drew power (display, radio, CPU, …)
stoandl watch battery faces      # measured drain per watchface (fw ≥ 4.39)
stoandl watch battery heartbeat  # the raw decoded heartbeat record
```

Decoding is strictly gated on the record's `(size, version)` — every released layout from fw 4.10.0
(the first that really packs the record), derived from PebbleOS `analytics.def`, up to the current
573 B / version 3 of fw ≥ 4.48 — and captures the raw blob
on any mismatch, so a firmware layout change degrades to the BLE battery-level fallback rather than
emitting garbage. The record carries 103 metrics on current firmware (the battery block is 7;
`stoandl watch battery heartbeat --all` prints them all); the rest — per-subsystem on-times
(backlight, vibration, speaker, HRM), CPU run/stop + per-task residency, and event counters
(notifications received) — are decoded on demand from the stored raw blob (so they **backfill across
existing history**) to build three further views the official cloud screen showed: a per-hour
**drain** bar, a **power-attribution** breakdown (an *estimate*: on-time weighted by a modeled
current and anchored to the measured drop, not metered mAh) and a **notification-density** overlay on
the charge graph. Also surfaced in the GUI's **Battery** page and via the `battery.heartbeat` /
`battery.history` / `battery.retention_days` config keys (on by default, local-only, no egress).
Because the heartbeat rides the datalog service rather than GATT, it also works over **Bluetooth
Classic** and backfills across disconnects.

_**Hardware-verified.** [TESTING.md §5.29](../TESTING.md)._ The fw ≥ 4.33 layouts (567 B / v3, and 579, 575,
569 and 573 B / v3 of fw 4.39, 4.45, 4.46 and 4.48), without which the three views were empty on that firmware, are
_implemented — to be tested_ (§5.29M). The power pie's `System` floor is 1 mA on every board again: the idle current
PebbleOS 4.48 gives the Time 2's fuel gauge fitted that watch's own records worse (§5.29L-g). Whether stoandl's link workarounds still pay off on fw 4.42–4.46, and
what MTU 247 brings, is measured in §5.78 (nothing changed for it). See
[battery-insights.md](battery-insights.md).

_Implemented — to be tested ([TESTING.md §5.87](../TESTING.md)):_ the drain **per watchface**. Since fw 4.39
every heartbeat names the face on the wrist, so `stoandl watch battery faces` and the Battery page's
**Watchfaces** card list each face's measured % per hour over the hours it alone was on (off the charger,
the face in front for most of the hour, no switch during it), with its icon, *few hours* under six and
*now* on the current face. It is the whole watch's drain in those hours, so other use counts too.

### Developer connection

Bridge the Pebble SDK / CloudPebble to the watch so `pebble install --phone <this-host>` and live app
debugging work through stoandl (what the official app's developer connection does), instead of only
`stoandl apps install`.

```sh
stoandl developer start    # bring up the LAN WebSocket server (port 9000), print the host address(es)
stoandl developer stop     # stop it
stoandl developer status   # query state
```

`developer start` brings up libpebble3's LAN WebSocket server (port 9000) — which relays raw
Pebble-protocol frames to/from the watch, installs `.pbw` bundles, and streams PKJS logs. Wiring-only:
the whole feature already lives in libpebble3; stoandl just pins `WatchConfig.lanDevConnection=true`
(so the transport picks the LAN server, not the token-gated CloudPebble proxy it can't use), adds the
D-Bus methods + CLI, and an opt-in `developer.autostart` that starts the server on the first connect after a
daemon start (libpebble3 re-arms a started server on every reconnect itself; _to be tested_ with the SDK's
firmware install and the bind error, see [Developer connection: firmware, reconnects,
errors](#developer-connection-firmware-reconnects-errors)). **Security**: the server binds
`0.0.0.0:9000` with no authentication — while running, anyone on the network can install apps and
relay protocol traffic to the watch — so it's off by default, started explicitly, and the CLI prints
the warning. No egress. _**Hardware-verified.** [TESTING.md §5.19](../TESTING.md)._ See
[configuration.md](configuration.md#developer-connection).

> The browser-IDE / cross-NAT counterpart (the **CloudPebble cloud proxy**) is not planned; see
> [Not yet implemented](#not-yet-implemented).

### Per-app notification settings

Wires libpebble3's dormant-on-JVM `NotificationAppItem` store. Every desktop app that notifies is
lazily tracked (the app name is its identity — Linux has no package ids), and its mute state is
enforced **host-side** before sending, the same place Android's `decideNotification` enforces it.

```sh
stoandl notif list                 # tracked apps + mute state
stoandl notif mute <app> [1h|2d]   # mute an app (optionally temporarily, auto-expiring)
stoandl notif unmute <app>
stoandl notif mute-all 1h          # mute every app for a while (30m/1h/2d/today); notif unmute-all ends it
stoandl notif style <app> --color/--icon/--vibe   # per-app colour / icon / vibration
stoandl notif styles               # list every accepted colour / icon / vibe (generated from the enums)
stoandl notif vibe-test <vibe>     # buzz the watch with a vibration (to be tested, below)
```

Modes: `always`, the day-of-week schedules `weekdays`/`weekends`, and temporary mutes. Matching is a
case-insensitive substring, with an exact name winning outright so `whatsapp` can be picked over
`whatsapps`. No fork change: stoandl drives the existing `NotificationAppRealDao` from the notification
listener. **Mute from the wrist works**: every forwarded notification carries a **"Mute *app*"
action** in its on-watch action menu (the same Generic timeline action the official Android app
attaches); selecting it round-trips back and mutes host-side — no BlobDB sync needed. Since 2026-11-30 it
mutes for one hour ("Mute *app* 1h"), not for good: a stray press on it, right above Dismiss, had silenced
NeoChat for the rest of a day without a trace in `stoandl status` ([TESTING.md §5.95](../TESTING.md)). **Per-app
styling** is applied host-side at send time, so it renders on the watch with no sync. There is no
per-app *settings menu* on current Core/PebbleOS firmware (Settings → Notifications is global-only),
so the opt-in `notification.sync_to_watch` defaults off. _**Hardware-verified** — host-side mute,
weekday/weekend schedules, temporary mutes, persistence, the wrist "Mute" action and per-app styling
all confirmed. [TESTING.md §5.18](../TESTING.md)._ See [configuration.md](configuration.md#per-app-notification-settings).

_Signed off by daily use (2026-12-16; [TESTING.md §5.73](../TESTING.md)):_ `notif mute-all` is now one temporary
state apart from the per-app mutes (a duration or `today`, kept across a restart): it no longer overwrites
each app's own mute, so `unmute-all` gives back a `weekdays` app its schedule, and it also holds back apps
not seen before. `stoandl notif list`, `stoandl status` and the GUI's Watch tab show it while it lasts.

### Watch logs / support bundle

Pull the watch's own firmware logs, or package a full diagnostic bundle for a bug report.

```sh
stoandl logs                    # → ~/Documents/stoandl/pebble-logs-<time>.txt  (the watch's firmware log)
stoandl logs /tmp/watch.txt     # a name you choose

stoandl support                 # → ./stoandl-support-<time>.tar.gz
stoandl support --coredump      # also pull a coredump off the watch, if it has one
```

`stoandl logs` dumps the connected watch's firmware log (multi-generation `=== Generation: N ===`
blocks). `stoandl support` builds a resilient `.tar.gz` bug-report bundle: watch logs + watch info +
(opt-in `--coredump`) a coredump, plus the daemon log (`/tmp/stoandl*.log`), the newest 5 JVM crash
reports (`stoandl-hs_err_pid*.log` in `$XDG_RUNTIME_DIR` or, under OpenRC, `/run/stoandl`, where the
shipped services put them, and only files the user owns;
[TESTING.md §5.32f](../TESTING.md)), the stoandl version, and
your `stoandl.conf` **with secrets redacted** (CalDAV passwords and any credentials/tokens in URLs →
`***`). It degrades gracefully — with no watch (or no daemon) it still produces a bundle and notes in
`bundle-notes.txt` which pieces were omitted rather than failing. Wiring-only: libpebble3 already had
`gatherLogs` / `getCoreDump` / `WatchInfo`. No egress — nothing is uploaded (unlike the official app's
Core backend). An output argument may be a filename, an existing directory, or a not-yet-existing
`dir/` (created for you); omit it for a timestamped name (`logs` in Documents/stoandl, `support` in the
cwd; [TESTING.md §5.73](../TESTING.md)). Review the archive before
sharing: the watch logs can still contain personal data. _**Hardware-verified** — watch-log capture,
watch info, coredump and the full bundle. [TESTING.md §5.16](../TESTING.md)._

### Data logging

Capture data logged by custom watchapps via the PebbleKit DataLogging API to append-only NDJSON, one
file per (app UUID, tag) under `~/.config/stoandl/datalog/`.

```sh
stoandl datalog list          # list captured (app UUID, tag) streams
stoandl datalog dump <uuid> <tag>   # print a stream
stoandl datalog tail <uuid> <tag>   # follow a stream live
```

Reads the files directly — no daemon needed. The receive plumbing is libpebble3's, which emits
custom-app frames on `Datalogging.thirdPartyEvents`; a small fork patch adds each batch's item type,
which the decoding needs. Local-only
(no egress) but writes app-supplied data to disk, so off by default (`datalog.enabled`). A throwaway
test watchapp lives in [`testing/datalogtest/`](../testing/datalogtest). _Hardware-verified.
[TESTING.md §5.8](../TESTING.md)._

### Language packs

Install a non-English firmware language pack (`.pbl`) onto the watch, replacing its notification/UI
language (and the fonts a script needs — Cyrillic, CJK, Burmese, Hebrew, …).

```sh
stoandl language list                # packs for the connected watch (installed one marked *); full catalog if none
stoandl language sideload pack.pbl   # install a local .pbl (offline)
stoandl language install de_DE       # pick from the catalog and download+install (needs language.download)
stoandl language status              # current install state
```

`list` shows the packs available for the connected watch's board (system-locale first, installed one
flagged), and falls back to the full catalog — every locale and board, fully offline — when no watch
is connected, so you can browse before pairing. The catalog is the official Core app's last in-tree
manifest, frozen as the resource `language-packs.json` (its `_origin` key names the commit): upstream moved
the list to a server manifest (`7cf80230`), and fetching it would be new egress, so a submodule bump no
longer refreshes it; with `language.download` on, that manifest's packs are merged in
([Published PebbleOS translations](#published-pebbleos-translations)). No fork change: the installer is libpebble3's `installLanguagePack(url/path,
name)` (the same PutBytes machinery as firmware/app sideload); the CLI polls `LanguageStatus` and
shows a progress bar. Boards match the way the official app does — Core devices (Pebble 2 Duo / Time
2) share the Diorite (`silk`) packs, classic Pebbles use their own board revision. Sideload + list are
egress-free; `install` (which downloads from Rebble's CDN / community GitHub) is opt-in egress, off by
default (`language.download`). Revert to English with `stoandl language install en_US` (on PebbleOS 4.42+,
`stoandl language use english`, which keeps the packs: see
[Several language packs on the watch](#several-language-packs-on-the-watch)).
_Hardware-verified. [TESTING.md §5.13](../TESTING.md)._ See [configuration.md](configuration.md#language-packs).

### Firmware updates

Flash watch firmware. All three layers ride libpebble3's full `FirmwareUpdater` (PutBytes transfer +
the `FIRMWARE_UPDATE_START`/`COMPLETE` handshake + safety checks: board/CRC/slot match, so a wrong
bundle is refused before flashing — no fork change).

```sh
stoandl firmware sideload <file.pbz>   # (a) flash a local firmware bundle (shows a progress bar)
stoandl firmware check                 # (b) is newer firmware available for this watch?
stoandl firmware check --refresh       # (b) the same, skipping the 3 h check cache
stoandl firmware update                # (b) download the matching build and flash it
stoandl firmware status                # current firmware-update state
```

**(a) Local sideload** flashes any local bundle; offline, always available. **(b) Online check /
update** resolves the bundle matching the connected watch's board and downloads+flashes it, choosing
the source by the watch's generation: **Core devices** from a public GitHub repo's releases (default
`coredevices/PebbleOS`, where the watch's board revision maps exactly to the asset
`normal_<board>_<version>.pbz` — no lookup table to drift), **classic Pebbles** from Rebble's
`cohorts.rebble.io`. Each source is independent opt-in egress, off by default (`firmware.github` /
`firmware.cohorts`). **(c) Update notification** — with a source enabled, stoandl checks on each
connect (throttled to once/day) and, when newer firmware is available, pushes an **Update**
notification to **both the watch and the host desktop**; pressing Update on either flashes the build
right there (no phone/CLI). Toggle `firmware.notify` (default on when a source is). **(d) Automatic
install** — `firmware.auto_update` installs a release by itself, optionally only in a time window (see
[Automatic firmware install](#automatic-firmware-install-in-a-time-window), to be tested).

> Flashing is the riskiest thing stoandl does. It's guarded by the pre-flash safety checks and
> Pebble's recovery firmware, but flash on charger and keep the watch in range.

_**Hardware-verified** — local `.pbz` sideload, the GitHub check/update flash, and the watch+desktop
Update notification all flashed flawlessly. [TESTING.md §5.11](../TESTING.md)._ See
[configuration.md](configuration.md#firmware-updates).

_Implemented — to be tested ([TESTING.md §5.11e–5.11h](../TESTING.md)):_ "latest" is the highest GitHub
release, so a backport marked latest (v4.27.3, v4.30.3) no longer hides the newest firmware or gets
flashed onto a watch in recovery. Flashing an **older** `.pbz` onto a dual-slot Core watch goes through
recovery: the watch reboots into PRF, and libpebble3 installs the same file there when it reconnects (since
the `de47e36f` bump; before, stoandl did; the CLI and the GUI follow it; `firmware update` and
`firmware sideload` answer `busy:` meanwhile). An update that crosses 4.38.0
(4.37.0 on a Pebble 2 Duo) says that the built-in translations go away and points to
`stoandl language sideload`. A download is checked against the SHA-256 the source publishes (GitHub's
asset digest, the cohorts `sha-256`) before it reaches the watch, and a failed or damaged download shows
as `failed:` with the reason instead of falling back to idle (TESTING §5.11i).

_Implemented — to be tested ([TESTING.md §5.109](../TESTING.md)):_ **an interrupted install goes on.** When the
watch goes out of range during a flash, `firmware status`, the CLI and the GUI say so (they used to report the
disconnect as the reboot into the new firmware), and libpebble3 continues with the same file once the watch is
back: only on the firmware it ran before or in recovery, at most five times, never after a refusal. An
automatic install is started again by stoandl, inside its window and at most three times; one cut off while the
watch is in recovery goes on there at once. Not across a daemon restart. The GUI's update question now also names the built-in translations an update to 4.38 removes.

_Implemented — to be tested ([TESTING.md §5.11j–5.11l](../TESTING.md)):_ **the check is cached.** A
GitHub check downloaded the whole release list (5–7 MB, 8–9 s on a OnePlus 6) every time, and the GUI
asked on every Watch page. Now the daemon keeps the answer for **3 hours** per source, board and running
firmware (a failed check for 1 minute), `firmware check`, the GUI and the connect-time notification
share it, and simultaneous checks wait for one lookup instead of each downloading. The request asks for
gzip and revalidates with the release list's ETag (a 304 saves the transfer, but unauthenticated it
still counts against GitHub's 60/h limit), and reads the newest 10 releases instead of 30, looking
through 30 only when those 10 have nothing for the board (two requests then). `firmware check --refresh`
(D-Bus `CheckFirmwareForce`) skips the cache; `firmware update` and the daily connect-time notification
always ask afresh. A refresh that fails (GitHub answers 403 once the hourly budget is used up) keeps
answering a good result that is still fresh instead of an error. A new flash changes the running version, so the next check after it is fresh too.

### libpebble3 on current upstream

The libpebble3 fork sits on upstream `coredevices/libpebble3` `de47e36f` (fork branch
`stoandl` since 2026-11-30; merged 2026-11-26 on `stoandl-bump-de47e36f` onto `ec2156cc`, which had been in daily
use since 2026-10-20 and is tagged `stoandl-ec2156cc`).
The database moves from schema 49 to 54 on the first start, one way, so take a `stoandl backup` before
upgrading ([TESTING.md 5.77a](../TESTING.md)). Upstream dropped its JVM support and hid most of its API; the
fork keeps the JVM target, and the daemon now builds libpebble3 through one host object instead of
overriding parts of it (nothing a user sets changes). Offline everything passes. _Signed off by daily use (2026-12-16; [TESTING.md §5.77](../TESTING.md)); the
recovery downgrade (5.77h), the language-pack rows (5.77n–o, 5.77x–z) and find my phone (5.77s) are still
open._ What changes for a user:

- **New:** find my phone from the watch, the PKJS `WebSocket`, audio streams and permission queries for
  watchapps, several language packs on one watch (entries below).
- **Health profile:** a `birth_year` key next to `age` (setting one sets the other; GUI: *Born in (year)*).
  `max_hr` is read-only: libpebble3 derives it from the age (220 − age, at least the elevated heart rate) and the
  watch got that value whatever was set, so `health profile set max_hr` now refuses another value and the GUI
  shows it read-only, with the heart rate zones derived from it (below) ([TESTING 5.77p](../TESTING.md)).
- **Watch settings:** 22 new watch prefs from PebbleOS 4.42–4.48 (dark mode and its schedule, the theme
  highlight colour, the speaker, touch, the temperature unit, hourly and disconnect vibes, notification grouping
  and more), in new sections Theme, Speaker and Health. Upstream dropped the `language` pref (English/Custom);
  the fork keeps it for one-pack firmware (4.28 until multi-pack, 4.42), the only way back to English there
  while the pack stays. On 4.42 and later it isn't offered: `language use` switches
  ([TESTING 5.77n, 5.77q, 5.77x](../TESTING.md)).
- **Quick Launch:** the firmware's Clear Notifications action (PebbleOS 4.38+), in the order libpebble3 lists
  the actions ([TESTING 5.77r](../TESTING.md)).
- **Firmware:** a downgrade through recovery is now libpebble3's to finish; stoandl reports it and refuses
  another flash meanwhile ([TESTING 5.11e, 5.77h](../TESTING.md)).
- **Plugins:** the Weather plugin follows the official `weather/location` contract (`weather/hour` is gone; the
  hourly and daily series are filled since the full forecast, below);
  an extension's `launchApp` of a Quick Launch action goes only to a watch that has it
  ([TESTING 5.77t](../TESTING.md)). The Phone plugin follows NetworkManager by signal instead of reading it
  every minute ([TESTING 5.77u](../TESTING.md)).
- **Egress:** upstream's new prefetch of locker app updates is pinned off; nothing new is contacted
  ([TESTING 5.77v](../TESTING.md)).
- **Startup:** if libpebble3 never lists the known watches, the daemon exits after 2 minutes so systemd
  restarts it ([TESTING 5.77w](../TESTING.md)).

_Signed off by daily use (2026-12-16; [TESTING.md §5.97, §5.98](../TESTING.md)):_ the fork then merged upstream `1117046d`
(2026-12-15, branch `stoandl-bump-1117046d`, 45 commits past `de47e36f`). The database moves to schema 58 on the
first start, one way again, so take a `stoandl backup` first ([TESTING 5.97a](../TESTING.md)). What changes:

- **Health settings sync once:** the watch echoed every health-profile write back, the echo dropped the birth year,
  and the re-derived record went out again on every connection; it now goes out once (to the watch-prefs database
  on a watch that takes watch prefs) ([TESTING 5.97b](../TESTING.md)). Minutes dated more than a day ahead are
  dropped ([TESTING 5.97e](../TESTING.md)).
- **Wrist dismiss:** a dismissed notification is marked read, as one dismissed on the desktop; whether it also
  leaves the watch's history is the watch's own *Sync Notification Dismissals* setting (`notifDismissalSync`, Watch
  settings, PebbleOS 4.46+)
  ([TESTING 5.97c–d](../TESTING.md)).
- **Watch settings:** *Daily Activity Summary Time* (`activitySummaryMinute`, PebbleOS 4.48+), a time of day in
  the Health section; the notification status bar's two bigger clocks of 4.48, *Bigger & Bolder* and *Huge*
  ([TESTING 5.98](../TESTING.md)). A watch synced before is asked for all its prefs once more, which brings back
  a summary time another phone app set. Best effort: that resync happens on this build's first connect whatever
  the watch runs, so it only helps a watch already on 4.48; one resynced on 4.47 isn't asked again after it
  updates ([TESTING 5.98e](../TESTING.md)).
- **Backlight preset on 4.48:** from PebbleOS 4.48 a preset picked in stoandl applies its brightness, timeout,
  sensor, motion and tap settings on the watch (before, it was only stored). A `watch.*` pin of one of those is
  skipped while the preset (pinned, else the one the watch shows) isn't Advanced, rather than turn it back into
  Advanced on every connect; the motion and tap rows wait for Advanced like the others. A watch whose backlight keys
  no longer match its preset shows Advanced, on the wrist and in stoandl, and the pins apply ([TESTING 5.98c](../TESTING.md)).
- **Watch settings per board:** rows a watch's board has no use for are left out and never sent: Legacy App
  Display and the touch rows outside the Time 2 and Round 2, the Timeline Quick View fit for unsupported faces
  outside the Time 2, Dynamic Backlight on the Pebble 2 Duo, the accent colour on a black-and-white watch. The
  built-in Watch Settings plugin leaves them out and refuses them too ([TESTING 5.98d](../TESTING.md)).
- Upstream's Chat (the watch's Send Text app) is offered only with `chat.enabled`
  ([Send Text from the watch](#send-text-from-the-watch-sms-through-modemmanager), to be tested).

_Implemented — to be tested ([TESTING.md §5.110](../TESTING.md)):_ the fork then merged upstream `7c25578be`
(2026-12-22, 29 commits past `1117046d`), which moves the build to Kotlin 2.5.0. Nothing changes for a user, and the
database stays at schema 58, so going back to the previous jar keeps it.

### Notification cards on PebbleOS 4.48 and older firmware

_Signed off by daily use (2026-12-16; [TESTING.md §5.100](../TESTING.md)); the Time Steel rows are still open._

- **App name as a header or banner:** `notification.app_name` (and an app's `--app-name`) takes `header`
  (*Header / banner* in the GUIs), which sends the app name as the watch's AppName attribute. Up to PebbleOS 4.47,
  and on every watch but the Time 2, it is a small line above the title; on a Time 2 with 4.48 or later it is the
  banner at the top, for apps that aren't messaging or email ones (those show the person or chat there, and no
  app name). On every firmware the watch's notification history then titles a row from an app without an icon of
  its own with the app name. The GUI previews show it as the line above the title. `small` stays the default.
- **Messages on the Time 2 with 4.48:** the firmware now picks the banner itself (the Sender for a message).
  A Matrix group message came out reversed, the person in the banner and the room as the card's title, because
  the extension also sends the room as the subtitle; on that watch stoandl leaves out a subtitle equal to the
  Sender, and `subtitle` puts a messaging or email app's name on the small line instead of the subtitle. The
  Matrix extension now sends the Element icon, a messaging one, so its DMs (which name no Sender) are laid out as
  messages too. Other watches get the old layout. The choice is made when a notification is sent, for the watch
  connected then, or with none connected for the one it reconnects to (the latest connected), so a message
  delivered by catch-up after a Quiet Time pause is laid out for that watch.
- **Icons:** the 13 timeline icons the watch has no small version of (ThumbsUp, the reward and arrow icons, …)
  are no longer offered or taken as a notification's icon: `notif style --icon ThumbsUp` is refused, `notif
  styles` lists only the others, an extension's `iconCode` naming one falls back to the app's icon, and `notif
  list` shows no icon for an app that stored one earlier, as the watch shows the app's own.
- **Action results:** a wrist action named like *Mark as read*, *Delete*, *Archive* or *Like* (by its key, else
  its English label) shows *Marked as read*, *Deleted*, *Archived* or *Liked* with the firmware's icon for it,
  as the official app does; any other shows *Done* with a check mark (it showed the "sent" icon).
- **Styled letters:** 𝐛𝐨𝐥𝐝, 𝓈𝒸𝓇𝒾𝓅𝓉, ℍ or fullwidth Ｌａｔｉｎ letters and digits in a notification go to the watch as
  plain ones, by PebbleOS 4.44's own table, so a Time Steel or a watch below 4.44 shows text instead of boxes.
  Symbols (™, №, ℃) and fullwidth punctuation stay.

Off-device: `NotificationLayoutTest`, `NotificationTextAttributesTest`, `NotificationStyleTest`,
`ActionResultTest`, `TextFoldTest`; the GUI's mock smoke logs the header preview.

### Calendar pin icon and colour

As in the official app (libpebble3 `231a0b12`, `d65a84e9`). _Signed off by daily use (2026-12-16; [TESTING.md §5.102](../TESTING.md));
the Time Steel rows are still open._

- **Icon:** each calendar's pins can have their own icon instead of the calendar icon: `stoandl calendar icon
  <id|name> <icon|default>`, or the *Pin icon* row under an enabled calendar on Settings → Calendar → Accounts and
  feeds (the per-app notification icons). Any icon the watch has a small version of (`stoandl notif styles`). The
  icon, like a calendar's on/off choice, stays with the calendar while its address does (the CalDAV calendar's or
  feed's URL, the file's path), a rename on its server included, and also while the calendar is away for a while:
  `calendar.enabled` off, a sync that couldn't list it, its source removed and added again, a restart in between
  (stoandl remembers it in `calendar-memory.json` once libpebble3 has dropped the calendar). A file moved under a
  new name starts on the calendar icon again. `calendar list` shows it.
- **Colour:** each calendar's pins take the calendar's colour as their background, with black or white text,
  whichever reads (`calendar.pin_colors`, on by default, as upstream; the GUI's *Calendar colours*). The colour is
  CalDAV's `calendar-color` (what Nextcloud, Radicale, iCloud and most clients set), or a calendar file's or iCal
  feed's `X-APPLE-CALENDAR-COLOR` or `COLOR`. A file's or feed's colour is read with its events, so a new or
  changed one reaches the pins one sync later. The watch shows the nearest of its 64 colours (rounded now, by
  libpebble3's `toProtocolNumber`).

Off-device: `CalendarChoiceTest`, `CalendarColorTest`, `CalendarMemoryTest`, `LibPebbleConfigProjectionTest`;
upstream's `CalendarPinIconTest` and `CalendarPinColorTest` run in the fork's jvmTest, with the fork's
`CalendarUserColumnsJvmTest` (a choice made during a sync stands); the GUI's mock smoke picks a pin icon.

### Heart rate zones and each workout's heart rate

As in the official app, the heart rate zones follow from the age: libpebble3 puts the watch's Fat Burn,
Endurance and Performance zones at 50, 70 and 85 % of the heart rate reserve (220 − age minus the resting heart
rate). `stoandl health profile` lists them read-only as `hr_zones` (GUI: Settings → Health & battery → Health
profile, *Heart rate zones*), and a new age, birth year or resting heart rate moves them. Each workout now
carries its heart rate, from the minute records it spans: its average and highest reading and the minutes in
each zone, in `activities.ndjson` (`avg_hr`, `max_hr`, `hr_zone_min`), as AVG and MAX in `stoandl health
activities`, and on the Health tab's new *Workouts* card (one row per walk, run or workout of the period, with
a zone bar). Without *HR during activities* (`hrm_activity`) the watch measures only every 10 minutes or less
often, so a short workout often shows none, and the row says so. _Signed off by daily use (2026-12-16; [TESTING.md §5.84, 5.77p](../TESTING.md))._

### Blood oxygen (SpO2)

The Time 2 measures blood oxygen in the background while you are still, and from PebbleOS 4.42 its Settings →
Health keeps the on/off switch and the interval in one 3-byte `spo2Preferences` record, synced like the heart
rate one. stoandl reads and writes it: `stoandl health profile set spo2 on|off` and `spo2_interval
10min|30min|1h|off` (no 5 minutes: the firmware measures SpO2 every 10 minutes at most), and a change on the
wrist shows up in `stoandl health profile`. The record also holds the *during activities* byte (a wrist
toggle on 4.42–4.44, unused from 4.45), which stoandl hands back unchanged. Below 4.42 the firmware has another layout, so libpebble3 holds the record
back until the watch runs 4.42; `health profile` and the GUI say why the rows don't apply (`needs a Time 2`,
`needs PebbleOS 4.42`), and a set is still stored. The readings themselves come in every minute record (v14)
on PebbleOS 4.38.0–4.38.1 and from 4.39.0 (4.38.2 went back to v13, without them) and were dropped; libpebble3 now stores them (database version 58 since the 1117046d merge, the fork's own;
earlier minutes keep 0). They reach `samples/<date>.ndjson` (`spo2`, `spo2_q`), `daily.ndjson` (`spo2_avg`,
`spo2_min`), `GetHealthSeries("spo2")`, and the GUI: a *Blood oxygen* card on the Health tab (a day's readings
as dots with the average and lowest, daily average bars for a week or month) and on the Health profile page.
Off-device: `HealthProfileTest`, `HealthSeriesTest`, fork `Spo2PreferencesValueTest`,
`HealthDataParserSpo2Test`, `Room58MigrationTest`; GUI smoke (`stoandl-smoke: health spo2 …`, `health
profile spo2 …`, `MOCK_FW=v4.41.1` for the locked rows). _Signed off by daily use (2026-12-16; [TESTING.md §5.91](../TESTING.md)); the rows for a
watch below 4.42 and the Time Steel are still open._

### Do Not Disturb on the watch: quiet notifications, calls that ring, answer on speaker

This device's Do Not Disturb now reaches the watch the way a phone's does in the official app, through one
reader of the desktop's state (GNOME's `show-banners`, Plasma's `Inhibited`, read per notification and per
call, off when it can't be read within half a second):

- **Quiet notifications:** while Do Not Disturb is on, stoandl marks each notification silent (desktop and
  extensions alike; urgent ones, such as alarms, never). A Time 2 or Round 2 on PebbleOS 4.44 or later with
  *Respect Phone Do Not Disturb* on (`notifRespectPhoneSilence`, Watch settings) puts them into its history
  without popup, vibration or backlight. Watches that take no watch settings (Pebble Time, Time Steel) have
  `notification.respect_dnd` instead, which drops them. A watch that takes watch settings but runs firmware
  below 4.44 has neither switch: libpebble3 picks by whether the watch takes watch settings, not by version. `dnd.sync`, which mirrors Do Not Disturb into the
  watch's manual Quiet Time, is independent of both.
- **Calls that ring:** with the watch's switch on, a call during Do Not Disturb stays off the watch unless
  `call.dnd_allow` (Settings → Notifications → Calls → *Ring during Do Not Disturb*) names its number or
  contact (a number under nine digits only exactly), or a NeoChat caller's name or Matrix ID; a missed call still becomes a timeline pin.
- **Answer on speaker** (`call.answer_on_speaker`): a call answered on the watch moves to the loudspeaker
  through callaudiod (GNOME Calls, Plasma Dialer), or through NeoChat for its own calls, unless a headset or Bluetooth audio is in use.

_Signed off by daily use (2026-12-16; [TESTING.md §5.83](../TESTING.md)); the Time Steel rows (`notification.respect_dnd`)
are still open._

### Dark Mode follows the desktop (PebbleOS 4.48)

With *Follow desktop appearance* on (`appearance.follow_desktop`, Settings → Firmware & language → Watch
appearance, or the switch above Dark Mode in Watch preferences), the watch's Dark Mode follows this device's
light/dark style: the desktop portal's `color-scheme` (GNOME, Phosh and Plasma all serve it), read when it turns on
or stoandl starts and followed from then on through the portal's change signal, with no polling; stoandl never
starts the portal itself, it reads it once the session has. Dark turns Dark Mode on, light turns it off (GNOME's and
Phosh's Default, "no preference" to the portal, is light; this overrides a Scheduled Dark Mode). Besides that first
read, stoandl only writes when the desktop's style really changes, so a change made on the wrist stays until the next
flip or the next stoandl start; turning the switch off leaves the watch as it is. While it is on, Dark Mode is locked
in the GUI (*Follows your desktop*, the `fromdesktop` flag) and a `watch.darkMode` pin is not applied. For a watch
older than 4.48 the value is held back like any newer setting and sent once the watch is updated. Local only.
_Signed off by daily use (2026-12-16; [TESTING.md §5.99](../TESTING.md))._

### Watch settings the watch's firmware can't take yet

What a watch's firmware takes now comes from one table in libpebble3 (fork), and stoandl shows it:

- **Newer prefs:** on firmware too old for a pref (the 14 of PebbleOS main on 4.47.x: dark mode, touch,
  speaker, theme colour, …) `ListWatchPrefs` flags it `needsfw`, and the GUI's Watch preferences put such rows
  read-only in a last collapsed group, *Needs newer watch firmware*. The dark-mode schedule sits under Dark Mode.
- **Newer options:** wind in m/s or knots needs PebbleOS 4.42 (4.41 resets the watch to Automatic), the vibe
  scores Double Pulse Medium to Imperial 4.38. An older watch isn't offered them; one set anyway (a `watch.*`
  pin, `settings set`) waits until the watch is updated, and `settings set` says so.
- **Unknown values:** a code the watch holds that libpebble3 has no option for (a vibe score newer than it)
  reads `Unknown (n)` instead of the default, is written back as it is, and `settings reset` resets it.
- **Standby Mode:** before PebbleOS 4.43 switching it off from stoandl only takes effect once the watch toggles
  it, charges or restarts; the row's help says so.

_Signed off by daily use (2026-12-16; [TESTING.md §5.80](../TESTING.md)); the rows for older firmware (4.41, below 4.43)
and the Time Steel are still open._

### Quiet Time schedules (PebbleOS 4.42)

PebbleOS 4.42 replaced the weekday and weekend Quiet Time hours with up to five schedules, each on every day,
weekdays, weekends or chosen days, and moved the old two into the first two when it updated. libpebble3 (fork)
now reads and writes them (`qtSchedule0` to `qtSchedule4`; upstream doesn't have them yet), and stoandl shows them:

- **Watch settings:** on a watch with 4.42 or later, `stoandl settings` and the GUI's Watch preferences list
  *Schedule 1* to *Schedule 5* under Quiet Time instead of the four weekday and weekend rows, which that firmware
  only mirrors from the first two schedules. `stoandl settings set qtSchedule2 Mon,Wed 22:00-07:00` adds one
  (`weekdays`, `weekends`, `every day` or day names; `off …` keeps it but turns it off; `none` deletes it), and
  stoandl no longer sends the old keys to such a watch. In the GUI a schedule's switch turns it on or off and a
  tap opens it (days, hours, Delete); the unused ones are one *Add schedule* row. Older firmware and the Time
  Steel keep the weekday and weekend rows. A watch paired before the fork knew the schedules is asked for all
  its settings once on its next connect, so the ones it already has show up.
- **The rule:** a period past midnight belongs to the day it starts (a Wednesday 22:00–07:00 schedule covers
  Thursday 02:00), except in a schedule carried over from the old weekday or weekend hours, which keeps the old
  rule until its days change.
- **Quiet Time pause:** `power.quiet_time_link_off` follows the schedules on a 4.42 watch once it has synced one:
  the link pauses while any schedule that is on is active; an older watch keeps the weekday and weekend rule even
  with schedules stored ([deep-sleep.md](deep-sleep.md#quiet-time-pause)).
- **Plugins:** the built-in Watch Settings plugin leaves the weekday and weekend keys out on such a watch and
  refuses a write of them, naming the schedules.

_Signed off by daily use (2026-12-16; [TESTING.md §5.81](../TESTING.md)); the Time Steel rows are still open._

### Weather: the watch's temperature unit, the full forecast, night backlight

Three upstream weather features, from the same Open-Meteo request and the same `weather.enabled` opt-in (nothing
new is contacted):

- **Temperature unit:** weather follows the watch's Temperature setting (`unitsTemperature`, PebbleOS 4.45), so a
  watch on miles and °C gets Celsius and its "Below freezing" warning at 0 °C. Automatic, and firmware before
  4.45, keep the distance units. A change of either refetches at once, and so does a watch that wants another
  unit as it connects (the Time Steel and the Time 2 taking turns). The Weather plugin labels by the same rule.
- **The full forecast:** a Time 2 or Round 2 (the v4 weather record, PebbleOS 4.39+) gets the 7-day list, today's
  and tomorrow's hourly curve, UV, wind (sent in mph; the watch shows its own unit), feels-like, humidity,
  precipitation and the place's UTC offset; firmware that reads hourly precipitation (PebbleOS 4.48) gets that
  too. Older
  watches keep the v3 record. The Weather plugin's `hourly_*` and `daily_*` series are filled from it.
- **Night backlight follows the sun** (`weather.backlight_sun_times`, on by default, as upstream): each refresh
  sets the Time 2's *Change Backlight Color at Night* times to the main place's sunrise and sunset (PebbleOS
  4.42), unless that is off or the watch's time zone is set by hand. The two times now list as `HH:MM`
  (`stoandl settings set lightColorSunriseMinute 6:45`); the GUI puts the switch under the night colour and shows
  the times read-only while weather sync sets them (one daemon rule, which the `watch.*` pins follow too).

_Signed off by daily use (2026-12-16; [TESTING.md §5.82](../TESTING.md)); the Time Steel rows are still open._

### PKJS: WebSocket, audio streams, permission queries

Watchapp companion JS gets three APIs the official app's PKJS has: `WebSocket` (on libpebble3's shared client;
while plugins are on, refused for a host the app's network permission doesn't cover, and counted in its data
usage), the watch microphone's audio as `audiostream` events (while plugins are on and the app holds the microphone
permission; the daemon's libspeex decodes it), and
`Pebble.permissions.query()`, which answers without asking. Every XHR redirect hop is now checked against the
app's network permission before it is followed, and https→http is never followed. A `WebSocket` whose
handshake is redirected fails (`onerror`, then `onclose`), as in a browser, so it never reaches a host the
check didn't see. Off-device: fork `GraalJsRunnerTest`. _Signed off by daily use (2026-12-16; [TESTING.md 5.77j–l](../TESTING.md)); the redirected
`WebSocket` handshake on hardware ([§5.79](../TESTING.md)) is still open._

### Settings pages: only the app's granted hosts, `Pebble.openUrl`

As in the official app, an app's settings page (served by the daemon, opened in your browser) is held to the
app's network permission while plugins are on. The page itself, and each redirect on the way to it, must be
a host the app may reach, and the app's permission request is recorded as for its own requests (asked on the
watch and the desktop while the app runs on the watch; otherwise answer it in the GUI or with `stoandl perms`).
A page URL whose own host isn't allowed opens nothing (`stoandl config` says "No config page available"); a
redirect to such a host, or a reload after the permission was revoked, shows "<app> may not load <host> for its
settings page" with the command that allows it (`stoandl perms allow <app> <permission>`, the permission the
check used: `Internet/<host>`, `LocalNetwork`, or `GlobalInternet` for a legacy app); open the settings again
after allowing it. An app that declares its domains gets a `Content-Security-Policy` naming them (each with its
subdomains) and the page's own host, on any port, next to the page server: whatever the page fetches, opens a
`WebSocket` to, frames or posts goes to those hosts only (the browser console shows the refusal), workers are
refused, and WebRTC is taken away in the page and the same-origin windows it opens or frames. Navigations,
`window.open` and links to other hosts are cancelled with a console warning (navigations need a browser with
the Navigation API). This keeps honest pages honest, not a hostile one out: a frame reached as `window[0]`
keeps WebRTC, and a navigation the browser won't let a page cancel still goes. So a page that loads its scripts
or fonts from a CDN needs that host granted too. An app allowed every host, and every app while plugins are off,
loads as before. A settings page from the pbw (`configPage`) also gets `Pebble.openUrl(url)`, whether or not
its PKJS or plugin is running: the browser asks "Open <url>?" and opens it in a new tab (any host: you saw
it); only http(s), and it resolves false when declined or when the browser blocks the popup (call it from a
click). App store links aren't supported. Off-device: `ConfigPageServerTest`, `ConfigPageBridgeTest`. _Signed off by daily use (2026-12-16; [TESTING.md §5.86](../TESTING.md))._

### Notification history groups, the notification on screen

The watch's notification history (PebbleOS 4.39+) groups notifications by their Sender attribute, else by
the title. An extension's `notify` can now name one (`sender`, cut to 64 bytes): the Matrix extension sends a
group room's name, so a room's messages from several people share one group labelled with the room, and a
direct chat groups under the person. Desktop notifications carry no such hint, so they keep grouping by
title. The watch groups only once its Group by Sender setting (`notifGroupingRange`) is changed from Never,
its default: on the watch under Settings → Notifications, or `stoandl settings set notifGroupingRange "1 Day"`
on PebbleOS 4.48 or later.

`notification.window_state` (off by default; PebbleOS 4.40+, applies from the next connection) asks the
watch to report which notification its window shows. The owner of the one shown is told: an extension gets
`onDisplayed`, and the Matrix extension's `mark_read_on_view` (off by default) then sends a read receipt for
the message, leaving it on the watch. A popup counts as soon as it appears on arrival: the watch can't tell
whether anyone looks at it. An extension's `replyToDisplayed {text, at?}` replies to the
notification on screen at that time, whatever its source, through its owner as a wrist reply would, and
answers with its title; `canReplyToDisplayed {at?}` says beforehand whether one would land (the assistant
offers its reply tool only then). GUI: the toggle *Tell stoandl what's on screen* under Settings → Notifications → On
the watch; the Matrix options are in its extension settings form (now a full form). Off-device:
`SenderAttributeTest`, `DisplayedItemTest`, `LibPebbleConfigProjectionTest`, the Matrix extension's
`client_test.go`. See [extensions.md](extensions.md#ondisplayed-and-replytodisplayed). _Signed off by daily use (2026-12-16; [TESTING.md §5.88](../TESTING.md))._

### Reply to desktop notifications

On Plasma with the `InvokeReply` patch (plasma-workspace, submitted upstream; carried on the phone as
`plasma-workspace` 99996.7.5-r100 + `plasma-mobile` 6.7.5-r101), a notification whose app offers an
inline reply — NeoChat, Kaidan, Telegram, Nheko, Ruqola, KDE Connect mirrors — gets a **Reply** action on
the watch with the canned list from `notification.canned_replies` (the watch also offers emoji, and
voice on watches with a microphone). The chosen text goes to the app exactly as if typed into the
popup: stoandl asks plasmashell to send it (`org.kde.NotificationManager.InvokeReply`), because apps
only accept a reply from the notification server itself. stoandl probes the server for that method at
start and after every restart, so without the patch no Reply action appears. The app's other actions
(e.g. Telegram's *Mark as read*) appear on the wrist too, up to three, through the `InvokeAction`
method every Plasma since 5.19 has. Replies also go out while the phone is locked — answering from the
wrist is the point. The watch shows *Sent* when plasmashell accepted it and *Failed* otherwise
(notification already gone, server restarted). Not on GNOME: GNOME Shell has no inline replies at all,
so reply there per channel (the [Matrix extension](../examples/extensions/matrix)). _Signed off by daily use (2026-12-16; [TESTING.md §5.34](../TESTING.md))._

_Signed off by daily use (2026-12-16; [TESTING.md §5.62](../TESTING.md)):_ a canned reply may contain a comma.
List settings keep `,` as the separator and take `\,` for a comma inside an item (`\\` for a
backslash; older files read unchanged), in `stoandl.conf`, `stoandl daemon set` and over D-Bus. The GUI
edits every list setting (canned replies, dialer apps, contact files, weather locations) as one row per
item, with add, remove and move up/down.

### Open a notification's app from the wrist

A desktop notification that opens its app when clicked (its `default` action — NeoChat, Telegram, a
browser's web notification) gets an **Open** action on the watch. Choosing it opens the app as a click on
the popup would: stoandl asks plasmashell to invoke the action (`org.kde.NotificationManager.InvokeAction(id,
"default")`, the same method the app's other wrist actions use, in every Plasma since 5.19), and the watch
shows *Done*. Toggle: `notification.open_action` (default on; the action only appears when the
notification has a click action and the server supports it). On Wayland the app gets no activation token
this way, so KWin may only flag it as wanting attention instead of raising it, and on a locked phone it opens
behind the lock screen. Not on GNOME: GNOME Shell offers no method for another program to click a
notification, and `ActionInvoked` is only accepted from the notification server, so the action never
appears there; nor for portal/GTK notifications. Off-device: `DesktopNotifOwnerTest`.
_Signed off by daily use (2026-12-16; [TESTING.md §5.52](../TESTING.md))._

### Notifications from sandboxed and GTK apps

Two kinds of notification never reach `org.freedesktop.Notifications.Notify`, so the watch never saw
them: on Plasma ≥ 6.7 a sandboxed (Flatpak) app's portal notification is drawn by plasmashell itself
(`plasmanotify`), and on GNOME every GApplication app — and every portal notification — goes to
`org.gtk.Notifications`. stoandl now also watches those calls (passively, as before). A notification
seen twice on its way (GNOME forwards portal notifications to `org.gtk.Notifications`; Plasma ≤ 6.6
turns them into a `Notify`) is sent once. Their app name comes from the app's `.desktop` file, so they
share a per-app mute entry with the same app's `Notify` notifications. They have no reply or actions on
the wrist; Dismiss works. And when the notification server restarts (plasmashell crash, GNOME Shell
restart), or appears only after stoandl started (every boot on a phone), the monitor follows it without
going silent until stoandl's own restart, and forgets the old ids, so a wrist action can't hit a new
notification that reuses one. _Signed off by daily use (2026-12-16; [TESTING.md §5.34, §5.36](../TESTING.md))._

### Notification layout: app name and markup

The watch draws a notification as the title (bold), the subtitle (the largest bold text on the card), a
small line, then the body; the phone only chooses which text goes where. stoandl used to put the app
name in the subtitle, so every NeoChat message carried a large bold "NeoChat" above the text. Now
`notification.app_name` decides: a small line under the title (`small`, the default), the subtitle
(`subtitle`, the old look), a header line or the Time 2's banner (`header`, PebbleOS 4.48, see
[above](#notification-cards-on-pebbleos-448-and-older-firmware)) or nothing (`off`). A source's own subtitle (the Matrix extension's room)
keeps the subtitle, and the app name is left out when it would repeat the title. Each app can override
it (`stoandl notif style <app> --app-name …`, or the app's notification settings in either GUI), and
stoandl's own firmware-update notification follows the global setting. Without a subtitle the watch's
notification list also shows a preview of the message instead of the app name.

Desktop notification bodies are markup, so `&`, `<` and `>` used to arrive as `&amp;`, `&lt;` and
`&gt;` (NeoChat escapes every message), and other apps' `<b>` or links arrived as raw tags. stoandl now
turns a body the desktop draws as markup into plain text first: every `Notify` body, and a portal one on
Plasma ≤ 6.6 (xdg-desktop-portal-kde re-posts it through `Notify`). Other portal and GTK bodies are plain
text, so a Flatpak NeoChat, which escapes them anyway, still shows `&amp;` on Plasma ≥ 6.7 and GNOME, as
the desktop does. See
[configuration.md](configuration.md#per-app-notification-settings). _Signed off by daily use (2026-12-16; [TESTING.md §5.39](../TESTING.md))._

### Phone call notifications

ModemManager (system bus) → `currentCall` → native Pebble call screen; watch Answer/Hangup drive
`Accept()` / `Hangup()`. Automatic once a modem is present. _Signed off by daily use (2026-12-16; [TESTING.md §5](../TESTING.md))._
Which calls ring during Do Not Disturb and answering on the loudspeaker: see
[above](#do-not-disturb-on-the-watch-quiet-notifications-calls-that-ring-answer-on-speaker).

The watch shows one call at a time: PebbleOS ignores an incoming call while another is in progress. A call that
rang on the watch keeps it until it ends, and a second one (call waiting) rings after that. One the watch never got
(Do Not Disturb, or no watch connected while it rang) keeps nothing off it. The watch has no
screen for an outgoing call, nor for one answered on the phone that never rang on the watch, so a call coming in
during one of those rings at once.

**NeoChat calls.** _Implemented — to be tested ([TESTING.md §5.107](../TESTING.md)):_ a Matrix call in NeoChat
rings the watch as a phone call does, with the caller's name; Answer, Decline and Hang up on the wrist drive
NeoChat, and one NeoChat ends as missed also becomes a timeline pin. It needs a NeoChat that offers its call on the
session bus (`org.kde.neochat.Call`, not in NeoChat's releases yet); with any other, the "incoming call"
notification arrives with its Decline and Accept buttons, as before. While NeoChat isn't running its push process
rings, and stoandl keeps the call on the watch while that hands it over to a starting NeoChat (20 s at most); it
never starts NeoChat itself. The notification is held back while the watch has the call. A NeoChat call during a
phone call that holds the watch arrives as that notification. As for phone calls, app mutes, filters and
`notification.forward` don't apply; during Do Not Disturb `call.dnd_allow` decides. Local only.

### Missed-call sync

Unanswered incoming calls become timeline pins via libpebble3's `MissedCallSyncer` (backed by an
in-memory `SystemCallLog` fed by the call monitors). _Signed off by daily use (2026-12-16)._

### Caller-ID resolution

DE-agnostic vCard lookup (`contacts.vcard_paths`, suffix-matched), with the dialer's own notification
title as fallback. See [configuration.md](configuration.md#caller-id-resolution). _Signed off by daily use (2026-12-16)._

### Notification filtering

Free-text allow/block **filters** (matched live against app name + title + body) mute or gate
individual conversations regardless of app; `call.dialer_apps` holds back the dialer's redundant call
notification while the call is up. Notifications with the `transient` hint aren't forwarded unless an
allow filter matches. (Per-app muting is a separate, hardware-verified feature above.)

```sh
stoandl notif filter add <regex> block|allow   # matched against app name + title + body
```

See [configuration.md](configuration.md#per-app-notification-settings). _Signed off by daily use (2026-12-16)._

### 5-minute heart-rate interval

PebbleOS 4.39.0 added a 5-minute heart-rate measurement interval (code 4 in its `HRMonitoringInterval`).
libpebble3 knew only codes 0–3 and threw on any other, so when the watch synced 5 minutes stoandl answered
"invalid data", kept the old interval and later wrote it back to the watch. The fork now names 5 minutes, and
it keeps any interval code a newer firmware adds as is (it is sent back unchanged until someone picks a
different interval) instead of throwing. `stoandl health profile set hrm_interval 5min` and the GUI's Health
profile page offer it; with no watch connected, or one older than 4.39.0, the daemon refuses it and says why,
and `GetHealthProfile` leaves it out of the intervals it advertises, so the GUI doesn't offer it.
Off-device: `HealthProfileTest`, fork `HrmPreferencesValueTest`.
_Signed off by daily use (2026-12-16; [TESTING.md §5.63](../TESTING.md)); the row for a watch below
4.39.0 (5.63d) is still open._

### Extensions (companion apps)

A plug-in system so you can add your own host-side integrations (Matrix, Signal, Discord, SMS, "find
my phone", …) in any language, the way Android PebbleKit companion apps work but driving
**notifications** so no watchapp is needed (a watchapp companion is *also* supported via AppMessage
when wanted). Each extension is a child process stoandl spawns and supervises, speaking
newline-delimited JSON-RPC over stdio; capabilities are user-granted in `stoandl.conf`.

```sh
stoandl ext install matrix.tar.gz   # extract to ~/.config/stoandl/ext/, sideload any bundled .pbw,
                                     # enable + hotplug-start (no daemon restart)
stoandl ext list                    # installed extensions + enabled/running state
stoandl ext enable <name>           # add to the run-list and start (disable to stop + drop)
stoandl ext restart <name>          # restart one after editing it
stoandl ext uninstall <name>        # stop, remove its dir, and remove any watchapp it installed
```

Fully wired end to end — the D-Bus `Ext*` catalog and the GUI **Plugins** screen too — and it's the
**umbrella mechanism** that delivers the *Send text / reply* item below (each channel becomes a
per-channel extension) and makes *find my phone* trivial (a watch action that runs host code — ~20
lines, no watchapp). No libpebble3 fork change. Extensions run as you, like any script — there's no
sandbox. Two extensions ship in [`examples/extensions/`](../examples/extensions): a full **Matrix**
client — messages on the wrist + canned replies + on-demand image previews, end-to-end-encrypted — and
**find-my-phone**. A ~40-line per-language helper (e.g. `stoandl_ext.py`) is shipped as a template.
_Find-my-phone (Ring + Stop) is hardware-verified, and the notification core and install/hotplug paths
are signed off by daily use with the Matrix extension (2026-12-16; [TESTING.md §5.26](../TESTING.md))._
Design + wire protocol: [extensions.md](extensions.md).

Secret settings: a schema field marked `secret` is kept in the keyring (or the 0600 secrets file), shown
in the GUI form as a password field with *Clear*, and handed only to that extension; a plaintext one in
its `config` file is moved out. A `required` field keeps the extension stopped until it is set. Extensions
can also hold off a suspend for up to a minute (`keepAwake`). _Signed off by daily use (2026-12-16; [TESTING.md §5.49](../TESTING.md))._

_Signed off by daily use (2026-12-16; [TESTING.md §5.71](../TESTING.md)):_ `stoandl ext config <name> [<key>
[<value>|--unset]]` lists and sets an extension's settings from the CLI (a secret is prompted without
echo, never taken from the command line); `stoandl ext install <dir>` installs straight from an unpacked
directory (staged, so a failed install keeps the old version running); the "needs setup" alert says where to
set it up (the GUI's extension settings, or `stoandl ext config`), and an extension quarantined after 5
rapid failures raises a "<name> stopped" alert with its last stderr line and a *Restart* button. `stoandl
ext list` and the GUI show that last error line; a schema field can carry a `description` and `help`.
Extensions get `synthesize` (text to speech, below) and an immediate `-32601` for a method the daemon
doesn't know. A reusable watch speaker receiver ships in
[`examples/extensions/watchlib/`](../examples/extensions/watchlib/) ([speaker-stream.md](speaker-stream.md)).

### Phones that deep-sleep (suspend-aware daemon)

For a phone that suspends whenever the screen is off: a logind delay lock makes a suspend wait until
a notification in flight has reached the watch; weather/calendar/firmware checks count real time and
run right after a resume when overdue; pairing-window scans run with the display off too, but only
while the phone is awake (stopped for every suspend); a reconnecting watch catches up on the
notifications it missed ([below](#missed-notification-catch-up)); an optional datalog pause while the
display is off (health and battery data then arrive when the screen is next on, when stoandl asks the
watch for the backlog). With the host's kernel work the link is kept across suspend ("Mode B"), and
stoandl lets the watch wake the phone to reconnect (BlueZ `WakeAllowed`, set on each fresh BLE connect).
_Signed off by daily use on the OnePlus 6 in Mode B (2026-12-16; [TESTING.md §5.32, §5.96](../TESTING.md));
the Time Steel rows are still open, and whether a Classic link survives a suspend is untested._
Details: [deep-sleep.md](deep-sleep.md).

_Signed off by daily use (2026-12-16; [TESTING.md §5.37](../TESTING.md)):_ the Quiet Time pause
(`power.quiet_time_link_off`, GUI *Pause watch connection during Quiet Time*, off by default). During the
watch's scheduled Quiet Time, with the display off for 10 min, the watch link is paused, so the phone's
radio doesn't serve an idle link all night. It comes back when the window ends or the display comes on,
and the watch then gets the notifications from the pause. It stays on if calls may interrupt Quiet Time.

No idle polling: while the phone is awake and nothing changes, stoandl no longer wakes up every few
seconds. The display state is sampled only while the datalog pause or the Quiet Time link pause follows it,
and the D-Bus listeners (notification monitor, ModemManager, MPRIS) wait for their connection to end
instead of polling it, so an idle daemon on the OnePlus 6 should drop from about 5 wakeups/s to near 0.
_Signed off by daily use (2026-12-16; [TESTING.md §5.73](../TESTING.md))._

Faster BLE reconnect: the BlueZ connector now notices a link that comes up while it waits to retry,
instead of only when its 5 s wait ends. Before, a reconnect was usually noticed only at the end of that
wait: 5.05 s after `connect() starting` after a resume on the phone, and 5.1–5.7 s (sometimes ~10.5 s)
on the desktop. After a Mode A resume the watch should be back about 5 s sooner. The ~2.9 s from resume
to `connect() starting` is unchanged: bluetoothd's drop delivery plus libpebble3's 2.5 s reconnect
settle. The log line `connected and services resolved (N ms after connect())` shows the time. _Signed off by daily use (2026-12-16; [TESTING.md §5.32h](../TESTING.md))._

### Voice dictation

The watch's microphone works as on the official app: Voice in a notification's Reply menu, and the
dictation API watchapps use. stoandl decodes the watch's Speex audio (libspeex) and hands it to a
speech-to-text backend of your choice (`voice.backend`, off by default): a **local engine** run as a
command (whisper.cpp's `whisper-cli`, `parakeet-cli`, or any script printing the text; no audio leaves
the machine), or an **OpenAI-compatible HTTP service** (a `whisper-server` on the LAN, or a hosted one with
an API key kept in the keyring). The text goes back to the watch within its 15 s window and from there to
the reply path, like a canned reply (Plasma with InvokeReply, extensions' `onReply`). `stoandl voice test
<file>` transcribes a file through the same backend. Extensions get `transcribe`: the Matrix extension
puts the text of voice notes into their notification (since 2026-12-22 held and sent once with it, to be tested,
[TESTING.md §5.46k](../TESTING.md)). Engines and models for old hardware:
[voice.md](voice.md). _Signed off by daily use (2026-12-16; [TESTING.md §5.46](../TESTING.md))._

_Signed off by daily use (2026-12-16; [TESTING §5.46l](../TESTING.md)):_ a fallback engine (`voice.fallback_backend`,
none by default) answers when the first one isn't ready, fails, hears nothing or runs out of time. As in the
official app, the first engine then gets 7 of the 14 seconds the watch waits and the fallback the rest; file
transcriptions (`stoandl voice test`, voice notes) fall back too.

_Implemented — to be tested ([TESTING §5.79](../TESTING.md)):_ on PebbleOS 4.47 and later a watch dictation
no longer splits the time: when the first engine gives up, stoandl tells the watch it retries with the second
(a model on this device, or a network service), the watch restarts its wait and shows that it is retrying, and
each engine gets the full time. The Reminders app's voice sessions (a kind stoandl can't serve) are refused
with "unavailable" instead of the watch waiting out its timeout.

_Implemented — to be tested ([TESTING §5.108](../TESTING.md)):_ a voice message in NeoChat reaches the watch as
text ("Anna: Voice message", then what it says), transcribed on this machine only, never through the HTTP service.
The notification waits for the text (at most 25 s, else it goes out as before) and the first 30 s are transcribed.
It needs a NeoChat that names the message's file in its notification (`x-neochat-voice-message`, not in NeoChat's
releases yet). [voice.md](voice.md#voice-messages-in-notifications).

_Signed off by daily use (2026-12-16; [TESTING §5.46m–o](../TESTING.md)):_ NVIDIA Canary 180M flash
(`canary-180m`, run by transcribe.cpp's `transcribe-cli`) as a local model for English, German, Spanish and
French: 3–4x faster than Parakeet on a phone, in the language set in `voice.language`, which it requires
(with `auto` it isn't used: told a wrong language, Canary translates). [voice.md](voice.md#canary-transcribecpp).

### Plugins

The official app's plugin system (phone-side data sources and actions for watchfaces and watchapps, with
app permissions), on the computer: built-in Weather, Music, Calendar, Phone (battery, Wi-Fi/cellular),
Watch Settings, Watch State and Find My Phone ([Find my phone](#find-my-phone)); the plugin a `.pbw` ships, run in GraalJS; and extensions that serve
sources over their pipe. Permission requests are asked on the watch and the desktop (Allow / Deny), and
answered in the GUI or with `stoandl perms`; plugins' secure storage is in the keyring. A `.pbw`'s own
settings page talks to its plugin while open, through the daemon's page server. Off by default
(`plugins.enabled`). OAuth sign-in (store broker) isn't available. [plugins.md](plugins.md). _Signed off by daily use (2026-12-16; [TESTING.md §5.48](../TESTING.md))._

### App permissions: effective status, closed apps, Ask later

`stoandl perms list <app>` and the GUI show what a permission means now, as the official app does
(libpebble3 `appPermissionStatuses`): `granted` / `denied`, **allowed automatically** (undecided, but
`plugins.permission_policy` lets it through), **waiting** (the app must ask) or **blocked** (global
internet for an app that declares its domains). `stoandl perms` and the GUI
banners now include requests from apps that have closed since they asked (they used to be invisible and the
app stayed refused). **Later** (`perms later <app> [permission]`, the banner's and the dialog's Later)
stops the prompts and banners for a request without deciding it (libpebble3 `markPermissionRequestsSeen`);
`reset` makes it ask again. In the GUI each app row has a **Permissions** button (badged while a request
waits) that opens the app's permissions: status, last use, Allow / Deny, a switch for decided ones, Reset.
No new settings: nothing is asked or sent that wasn't before — closed apps are listed, not prompted, and
putting off is always the user's own action. Off-device: `PluginsTest`; GUI smoke (`stoandl-smoke: perms`).
_Signed off by daily use (2026-12-16; [TESTING.md §5.48m–q](../TESTING.md))._

### App permissions: reasons, required, dangerous; prompts that outlive their app

A manifest's reason for each permission and whether the app needs it (**required** / **optional**; nothing
when it doesn't say) reach `perms list`, the desktop prompt (`• label — reason`, required ones marked) and the
GUI's Permissions dialog (the reason under the label, a Required / Optional chip, "<app> needs these to work"
while a required one waits or is denied); the request banners carry the reason too. Notifications are the
**dangerous** kind: asked even under the Never policy, and marked in the dialog. A prompt from an app that stops
while the request still waits (a watchface's PKJS, a plugin read) stays up on the watch and the desktop until 5
minutes after it was posted, as upstream's request notifier does, and goes at once when the request is answered
or put off; answering one of several no longer re-alerts, and an answer sets only what is still undecided. A list
too long for the watch's 512-byte body ends in "and N more — answer in stoandl" with no Allow on the wrist. With
plugins off, the watch microphone stays refused: audio streams, and on PebbleOS 4.43+ the local capture the watch
grants per app from the AppDB permissions word (capability bit 27). The same word's health bits are enforced from PebbleOS v4.48.0 (`f29e0fb56`): an app
that declares Health gets no health data until it is allowed, and with plugins off no bits are sent
([TESTING.md §5.85j](../TESTING.md)). No new settings. Off-device: `PluginsTest`, `PermissionPrompterTest`; GUI smoke
(`stoandl-smoke: perms`). _Signed off by daily use (2026-12-16; [TESTING.md §5.85](../TESTING.md))._

### Ask Claude (assistant extension)

Ask Claude a question from the wrist with your own Anthropic API key: reply to an "Ask Claude"
notification by voice or with a preset, and the answer comes back as a notification card (paged, with
Reply for follow-ups and Retry on errors); or open the bundled **Assistant** watchapp, which dictates at
once and streams the answer in. A Go extension in
[`examples/extensions/assistant/`](../examples/extensions/assistant/) on the official Anthropic Go SDK;
the key lives in the keyring, conversations persist 24 h in a 0600 file (`keep_history`), web search is
a separate opt-in, and `stoandl-assistant bench` compares the three models' latency and cost. No fork
change. Guide: [assistant.md](assistant.md). _Signed off by daily use with the real API (2026-12-16;
[TESTING.md §5.50](../TESTING.md))._

_Signed off by daily use (2026-12-16; [TESTING.md §5.69](../TESTING.md)):_ the Assistant app **reads answers aloud**
on the watch speaker (Pebble Time 2 / 2 Duo) through stoandl's text to speech: `speak = always` by default,
inert until `tts.backend` is set; Hold Down replays or stops an answer; Select, Back, an incoming call or
notification stop it; quiet in Quiet Time (Hold Down still plays). Speech never plays during dictation
(the receiver is held off, so the microphone doesn't hear the speaker), and the watch drops a stream that
stalls for 35 s. The sleep hold ("reading an answer aloud") lasts only while it reads. German and English
answers pick a voice of that language. [assistant.md → Reading answers aloud](assistant.md#reading-answers-aloud).

_Signed off by daily use (2026-12-16; [TESTING.md §5.76](../TESTING.md)):_ **to-dos by voice.** "Don't let me forget
to call the garage tomorrow at five" becomes a to-do in your list, with the due time and a reminder, in the
same single request (Claude's `add_todo` call carries the confirmation it speaks). The daemon writes it to
`calendar.todos` (a CalDAV list of an existing calendar account, or a local `.ics`/vdir) through the new
extension method `addTodo`, and keeps a to-do the server can't take now until a later calendar sync sends
it. Also `stoandl calendar todo`. [assistant.md → To-dos](assistant.md#to-dos).

_Signed off by daily use (2026-12-16; [TESTING.md §5.94](../TESTING.md)):_ **tools like Core's Index agent.** Claude
answers "what's the weather tomorrow" from stoandl's plugin sources (`read_watch_data`: the daemon's new
extension method `readPlugin`, the result rendered with every time series keyed by local time as upstream's
`ModelTimeRendering`, then a second request), runs plugin actions such as "pause the music" only after **Do
it** on a wrist card (`run_watch_action` → `invokePlugin`; off by default), sets timers and reminders as
timeline pins that buzz (`set_timer`, `set_reminder` → the new `addReminder`), appends notes to a Markdown
file per day (`add_note`, with `notes_dir`), and replies to the notification the Assistant app was opened over
(`reply_to_notification` → `replyToDisplayed`; off by default, needs `notification.window_state`). Each is a
setting in the extension's form (`tools.*`, `notes_dir`), so the GUI shows them with no QML change.
`listPlugins`, `readPlugin` and `invokePlugin` act as the host and inherit `plugins.enabled`; the host
trusts the extension, so the wrist confirmation is the extension's. Deferred: sending new messages (needs
extension-to-extension routing) and reminders by place. Off-device: `ExtPluginCallsTest`, `ExtRemindersTest`,
the assistant's `tools_test.go`. [assistant.md → Tools](assistant.md#tools),
[extensions.md](extensions.md#listplugins-readplugin-invokeplugin-the-plugins-as-the-host).

### Missed-notification catch-up

A reconnecting watch also gets the notifications posted while it was disconnected. This covers Mode A
push wakes on a phone that drops the link on suspend, and a watch that was out of range. It is bounded
by `notification.catch_up_minutes` (default 60; 0 = upstream behaviour; a change applies from the next
connection, no restart), and never reaches back past the
daemon's start or the watch's pairing. Nothing the watch already has is re-sent, and stoandl's own
alerts about a watch that can't connect stay on the desktop. Implemented in the libpebble3 fork
(`NotificationCatchUp`, `NotificationConfig.missedNotificationCatchUpMs`, default 0 there); the fork's
jvmTest covers the threshold rule. See
[configuration.md → Missed notifications](configuration.md#missed-notifications-catch-up).
_Signed off by daily use (2026-12-16; [TESTING.md §5.32b](../TESTING.md))._

### musl (postmarketOS / Alpine): bundled SQLite

libpebble3's SQLite driver ships a JNI library built for glibc that calls `__isnan`, which musl lacks.
The JVM crashed at the first floating-point value in the database, which was the health sync right
after pairing. On musl, stoandl now loads a tiny built-in `__isnan` shim
([tools/isnan-shim](../tools/isnan-shim/)) into the global symbol namespace before the database opens,
so no `LD_PRELOAD` is needed. If the cache can't hold it, a temp copy is loaded instead; only if that
fails too is there an `SQLite: could not provide __isnan` ERROR, naming a ready `LD_PRELOAD` fix. The
SQLite library is also extracted once to `~/.cache/stoandl/native/` instead of a new
`/tmp/androidx_sqliteJni*.tmp` on every start. _Built; verified off-device on a real musl JVM (Alpine
openjdk25: x86_64 natively, aarch64 under qemu-user). Without the fix it reproduces the phone's exact
`avgFinalize+0xc4` crash; with it `AVG()` works and the daemon starts cleanly. Signed off by daily use on the
OnePlus 6 (2026-12-16; [TESTING.md §5.32a](../TESTING.md))._

### Manual disconnect

`stoandl watch disconnect` (GUI: Watch page → *Disconnect*) drops the watch link and keeps every watch
disconnected until `stoandl watch connect` (or `stoandl watch connect <name>` to resume on a particular
watch; GUI: the *Watch disconnected* banner's *Connect*). A pairing window (`watch pair`, `watch repair`) also
ends it, and it is refused while a firmware or language update runs. It pauses the link in memory (libpebble3's `holdDisconnected`) rather than clearing the watch's
persisted connection goal, so nothing is left that would keep a later launch from reconnecting on its own.
With `connection.disconnect_persists` (default on, as in the official app) the pause also lasts across a
daemon restart; set it off and a restart reconnects. While paused nothing reaches the watch (calls neither);
notifications posted meanwhile arrive after `connect` (paused time doesn't count towards the catch-up window).

It applies to every watch: stoandl links one watch at a time, and a paused link moves to no other watch.
It stacks with the Quiet Time pause (`power.quiet_time_link_off`): the link is
off while either holds it, so Quiet Time ending doesn't undo a manual disconnect, and `connect` inside the
Quiet Time window takes effect when the window ends (Connect says so). `stoandl watch list` and the GUI's
Watch page show either pause (D-Bus `LinkPause`). _Signed off by daily use (2026-12-16; [TESTING.md §5.55](../TESTING.md)); the two-watch
row (5.55f) is still open._

### Settings: one page per topic, help on every row

The GUI's settings are rebuilt around the daemon's schema: a landing list with *Watch preferences*, ten
topic pages (Notifications, Weather, Calendar, Music, Voice, Health & battery, Apps & plugins, Connection &
power, Firmware & language, Developer), *Backup & restore*, *Diagnostics & developer* and *About* (both
versions and a copyable support line). One control per key: the separate Sync screen, the second calendar
*discover* switch and the Alerts app-name combo are gone; each service master is the first row of its page,
and forwarding off shows as a "Forwarding is off [Turn on]" banner on the Alerts and Watch tabs. Every row
has a help button (?) with what the one-line description leaves out — also on long-press, right-click and
F1 — and says what it contacts when it makes stoandl reach a server. A row that only matters while another
setting has a value is locked (its control, not its help) and says "· Used when …"; `Advanced` sections
are collapsed. A search covers labels, descriptions, help, keys and watch preferences. The daemon side is
`GetConfigSchema`'s columns 12–16 (`page`, `help`, `requires`, `default`, `egress`) and the `ListWatchPrefs`
columns 9–11; the CLI's `stoandl daemon list` groups by page › section and `daemon get <key>` prints the
help, default, "used when" and "contacts" lines. Combo labels were reworded (tokens unchanged, see
[configuration.md](configuration.md)). _Signed off by daily use (2026-12-16; [TESTING.md §5.66, §5.67](../TESTING.md))._

### Settings apply live: hand edits, ConfigChanged, Restart from the GUI

Every setting applies the same way whichever way it is changed: the GUI, `stoandl daemon set`,
`stoandl sync enable|disable` (now an alias of the key), the daemon itself (a finished voice download), or
**a hand edit of `stoandl.conf`**, which the daemon picks up half a second after the file settles (an
editor's save, `sed -i`, a restore). Each changed key is logged and announced with the D-Bus signal
`ConfigChanged`, so an open GUI page updates at once. `notification.catch_up_minutes` is live now too
(from the next connection), which leaves six keys that need a restart (`chat.enabled` joined them); for those the GUI says "(after
restart)" and offers *Restart now*, which restarts stoandl through systemd's user manager (D-Bus `Restart`,
also `stoandl daemon restart`; it works from the Flatpak, and refuses during a pairing window or an
update). _Signed off by daily use (2026-12-16; [TESTING.md §5.66, §5.73](../TESTING.md))._

### Watch preferences: sections, help, reset

Watch preferences come grouped the way the GUI shows them (Quick launch, Backlight & display, Theme,
Notifications & timeline, Quiet Time, Vibration, Speaker, Music, Time, units & language, Health, Motion & menus,
Advanced), with help text
and "only matters when" rules from the daemon (the backlight timeout and intensity rows need the Advanced
backlight preset, except on firmware too old to have the preset). *Reset to defaults* (`stoandl settings
reset`, D-Bus `ResetWatchPrefs`) puts every changed preference back, pinned `watch.*` lines included. The
GUI shows the notification timeout in seconds. _Signed off by daily use (2026-12-16; [TESTING.md §5.66,
§5.67](../TESTING.md))._

### Text to speech

stoandl can read text aloud (`tts.backend`, off by default): **Piper** with a downloaded voice or
**espeak-ng** on this machine, a custom command, or an OpenAI-compatible speech server (opt-in egress, its
own API key). The assistant uses it to read answers on the watch speaker (above); any extension can, through
`synthesize`, which returns the audio already encoded for the watch speaker. `stoandl voice say <text>` and
the GUI's *Test voice* play on this device (`pw-play`, `paplay` or `aplay`); `stoandl voice stop` stops it.
`stoandl voice download piper-de-thorsten-low` (or `piper-en-kathleen-low`) fetches a voice and turns text
to speech on; with one German and one English voice installed, German and English text each get their own
voice. The text is never logged and the system stays awake while it speaks. Setup, voices and licences:
[voice.md → Text to speech](voice.md#text-to-speech). _Signed off by daily use (2026-12-16; [TESTING.md
§5.68](../TESTING.md))._

### CLI: `stoandl status`, exit codes, faster start

`stoandl status` shows the daemon, the watch (state, transport, battery), forwarding and the global mute,
the sync services, a firmware update a recent check found (no new request), running or finished watch
tasks, extensions, waiting permission requests, speech to text and text to speech, at a glance; it exits 0
with a watch connected, 1 without. Every command exits 0 done, 1 failed, 2 usage error, 3 daemon not
running, with one wording for D-Bus errors ("stoandl isn't running — systemctl --user start stoandl",
"stoandl is still starting", "versions differ", "didn't answer in time"); commands that wait on the watch
get 120 s instead of 15. The CLI logs to stderr only (never into the daemon's `/tmp/stoandl.log`), and its
JVM starts from a class-data archive it writes on the first run after an install (about 470 → 270 ms on
x86). `STOANDL_LOG=DEBUG` covers all of stoandl's own code. Packaging: one launcher (the JAR's manifest
grants native access, so no restricted-method warnings), a slimmer reproducible JAR without foreign
natives, an APK post-install message with the `systemctl --user enable --now stoandl` step, and
`install.sh --remote` copies an rsync delta. _Signed off by daily use (2026-12-16; [TESTING.md §5.70](../TESTING.md))._

### Daemon startup and watch tasks

The daemon takes its public D-Bus name only once it is ready (behind a private
`de.yoxcu.stoandl.Instance` guard that keeps a second daemon out), so a GUI that sees it appear can call
at once; the CLI and the GUI say "stoandl is starting" meanwhile. Sideload, screenshot, watch logs and core
dump run as daemon watch tasks (`TaskStatus`/`TaskChanged`), and the daemon serves D-Bus calls on 12 threads
instead of 4, so a slow transfer or firmware check no longer freezes the GUI's other calls. _Signed off by daily use (2026-12-16; [TESTING.md §5.73](../TESTING.md))._

### GUI quality of life

On top of the settings pages: worded errors ("Your stoandl daemon is older than this app", "didn't answer
in time") and a daemon-down screen that tells not running from starting from crash-looping (with *Start
daemon* outside the Flatpak); long actions run without blocking the UI, with a thin progress bar;
pairing a second watch, *Re-pair* on a stuck watch, a Bluetooth Classic offer and a retry hint in the pair
dialog; a screenshot preview with *Open* / *Open folder*, and *Open folder* for watch logs and core dumps
(also from the Flatpak); per-app mute kinds and schedules in Alerts (temporary mutes only for an app that
forwards), the global mute as its own state with a Watch-tab chip; a custom vibration editor with *Test*;
Ping and a speech-to-text recording test; an extension's last error with a *Restart* button; installing a
`.pbl` language pack or an extension folder from a file picker; pull to refresh; *Sync now* (only services
with a source) apart from *Check for updates*; confirmations for what can't be undone and *Undo* for a
deleted filter; empty states that offer the one setting that fills them and say what it contacts; and a
layout that fits a 360 px phone. _Signed off by daily use (2026-12-16; [TESTING.md §5.67,
§5.75](../TESTING.md)); the rows that need the Time Steel or a second watch are still open._

## Implemented — to be tested

Implemented but not yet fully verified on hardware — each entry's note says what's confirmed and
what's still pending. Test plan: [TESTING.md](../TESTING.md).

### App store (Pebble App Store and Rebble App Store)

_Implemented — to be tested ([TESTING.md §5.106](../TESTING.md)):_ search and install watchfaces and watch apps from
Core Devices' **Pebble App Store** and/or **Rebble's App Store**, without an account, from the CLI or the GUI's
Store tab (a segment on the Apps page beside Faces, Apps and Plugins). Off by default and opt-in per store:
`store.enabled` and `store.sources` (`core`, `rebble` or both, first preferred; empty until you choose, and the GUI's
turn-on card asks which and names the hosts). Every request goes through the daemon, only to the chosen stores' hosts
(checked in code, https only, a download's redirects each checked), only when you search, open an app or install.

```sh
stoandl store                              # on or off, the stores and the hosts each contacts
stoandl store search weather --faces       # the connected watch's boards; --all, --board <codename>, --page N
stoandl store info core:543448c932035c992b000019
stoandl store install rebble:52cc44e045ffdd31dd000180 https://apps.repebble.com/<id> pebble://appstore/<id>
stoandl store updates --check [--install]  # newer versions in the store each app came from
```

A search asks every chosen store and shows each app once (merged by uuid), from the first store with a build the
watch runs (by libpebble3's variant table: a Time 2 takes emery, basalt, diorite and aplite builds), and names the
other store. Pictures reach the GUI through the daemon as `data:` URIs, so the GUI never contacts a store. An
install runs as the sideload task with its progress, checks the download (16 MiB at most, the app's uuid, a build
for the watch) and becomes a **real locker entry** with the store's data, as in the official app, through a small
fork door (`installStoreApp`); `stoandl apps list` flags it `store` and its updates come from the store it came
from. A fork gate (`pbwDownloadHosts`) keeps libpebble3 from downloading any app on its own unless the store is on,
and then only from the chosen stores' download hosts (16 MiB at most, and only the app asked for). Updates show on an app's page and search row, with `stoandl
store updates`, and, with `store.check_updates` on, once a day as a notice on the watch and the desktop with an
Update button. Searches, pages and pictures are cached in memory only. Based on MopMonkee47's stoandl PR #4 and gui
PR #1.

Off-device: `StoreSourcesTest` (the source table, the host rules, the egress text equal to the table), the parsers
of both stores on captured answers (`StoreParsingTest`), `StoreCompatTest`, `StoreRefsTest`, `StoreCatalogTest`
(caches, merge by uuid, partial failure, bulk vs one id at a time), `StoreRecordsTest`, `StoreLockerEntryTest`,
`StoreHttpTest` (the size caps, redirect hops, a stalled body), `StoreServiceTest` (nothing contacted while off, the
shared update check, `pending:`), `StoreInstallTest`,
`StoreImagesTest`, `StoreUpdateCheckerTest`, `StoreCliTextTest`, `WatchTasksTest`, `LockerAppsTest`,
`LibPebbleConfigProjectionTest`; the fork's `StoreInstallJvmTest` and `PbwDownloadGateJvmTest`; the GUI's mock
smoke turns the store on, searches, opens an app and installs it.

### Install a .pbw by opening it

_Implemented — to be tested ([TESTING.md §5.114](../TESTING.md)):_ tapping a downloaded `.pbw` in the file manager or
the browser opens stoandl's GUI, which asks "Install <name>?" with the version, the developer and the file name, and
installs it (the same sideload task as *Install .pbw*) only on Install. A GUI already open takes the file over and comes to the
front. Several files are one question; while the daemon is down the question waits for it. Only `.pbw` apps:
firmware and language packs keep their own screens. The packages install the file type (`application/x-pebble-app`); the
app's name is read from the file, so nothing is contacted.

### App pages in the GUI

_Implemented — to be tested ([TESTING.md §5.115](../TESTING.md)):_ a tap on an app or watchface in Apps & Faces opens its
page: what it is, whether it is on the watch, where it came from, and everything that can be done with it (launch,
settings, permissions, data usage, the store page with an update, *Show in watch launcher*, its place in the watch's
list, remove). The row keeps one button, which launches the app or shows the face; its states are chips under the name.

### Quick settings tiles on Plasma Mobile

_Implemented — to be tested ([TESTING.md §5.116](../TESTING.md)):_ stoandl-gui installs two tiles for the action
drawer (not the Flatpak, whose files plasmashell doesn't see). They show up after Plasma restarts, at the end of
the list; System Settings orders and hides them like Plasma's own.

- **Watch** says *Connected · 80%*, *Disconnected* or *stoandl isn't running*, and is lit while notifications reach
  the watch. A tap pauses all of them for an hour (*Paused until 15:00*), another lets them through again; with
  `notification.forward` off (*Notifications off*) a tap turns it on. A long press opens the app, and so does a tap
  when there is nothing to switch.
- **Find my watch** rings the watch and stops it again. It is in the drawer only while a watch is connected, and goes
  back to *Tap to ring* when a button on the watch ends the ring.

They ask the daemon when the drawer opens and when it signals a change (`NotifMuteAllChanged` is new, and
`WatchesChanged` now covers the ring), never on a timer while the drawer is closed.

### Hide a watchapp from the watch launcher

_Implemented — to be tested ([TESTING.md §5.101](../TESTING.md)):_ as in the official app (libpebble3 `54497071`,
the locker's launcher-visibility flag; no firmware gate), a third-party watchapp can be left out of the watch's
launcher: `stoandl apps hide <name|uuid>` and `apps show`, or in the GUI the switch on its page (*Show in watch
launcher*, once the app is on the watch). It stays installed, `stoandl apps launch` and the GUI still open it,
and a Quick Launch slot set to it earlier still works; the watch also leaves it out of the Quick Launch picker and
Settings → Background App. System apps and watchfaces are refused (a hidden face would leave the face list), and
an app not on the watch yet keeps the choice for when it syncs. `stoandl apps` and the GUI flag it `hidden`. The
flag lives in the locker database, whose schema 58 came with the libpebble3 `1117046d` merge (above): rolling the
jar back past it wipes the database ([TESTING 5.97a](../TESTING.md)).

On PebbleOS 4.46 or later the watch shows its default icon for an app whose menu icon is over 8 KiB, so `stoandl
apps install` (and the GUI's install toast) says so after a successful install ([TESTING 5.101d](../TESTING.md)).

Off-device: `LockerAppsTest`, `OversizedIconNoteTest`, `LauncherIconResourceTest`; upstream's `LockerEntryLauncherVisibilityTest` runs in the
fork's jvmTest; the GUI's mock smoke hides an app and shows it again.

### Send Text from the watch (SMS through ModemManager)

_Implemented — to be tested ([TESTING.md §5.104](../TESTING.md)):_ the watch's own Send Text app (PebbleOS, the
official app's "Chat"), as upstream libpebble3 `1117046d` added it for Android and iOS: pick a favourite on the
wrist, dictate or pick a reply, and it goes out as a real SMS through ModemManager's `Messaging` interface (the
message is created on the modem, sent, and deleted from it again). Off by default: `chat.enabled = true` (applies
after a restart) makes the phone claim the Send Text capability and puts the Chat system app in the locker; the
app then shows on the watch while a modem that can send is enabled, followed through ModemManager's signals, and
leaves it when the modem goes or is turned off. The replies are `chat.replies` (libpebble3's list by default).
The favourites, the contacts the app lists, are kept with `stoandl chat add|remove|move|list` or the *Send Text
favourites* card under Settings → Notifications › Chat; `stoandl chat status` and the card say whether it can
send, and `stoandl chat send` sends one by hand. A send the modem hasn't confirmed after 4 s shows "Sending…" on the
wrist and its outcome arrives later as a notification. No internet egress, but the carrier may charge, and the
messages don't appear in Spacebar's or Chatty's history (they never pass through an SMS app). Turning it off again
removes the Chat app from the locker and withdraws the replies record. Linux has no starred contacts, so nothing
seeds the list. Replying to a received SMS is [its own path](#reply-to-an-sms-from-the-watch-spacebar-on-plasma).

Off-device: `ModemChatPlatformTest` (a mock ModemManager on a private bus: the message's properties, Send, Delete,
a slow Send given up, availability as the modem and its Messaging interface come and go), `ChatControlTest`,
`ConfigSchemaTest`, `LibPebbleConfigProjectionTest` (the replies, the capability only while enabled); the fork's
`ChatJvmTest` (the Chat locker row only while the host sends, a Send Text reply reaching the host's platform, no
replies record unless Ready); the GUI's mock smoke adds, moves and removes a favourite.

### Alarms and timers of KDE's Clock

_Implemented — to be tested ([TESTING.md §5.111](../TESTING.md)):_ while an alarm or timer of KClock (Plasma Mobile's
and KDE's clock) rings, the watch shows one alert with its name, the alarm's time or the timer's length, and *Snooze*
and *Stop* (a timer: *Stop*). With the screen locked KClock opens a full-screen window and posts no notification, so
until now such a ring never reached the watch. stoandl follows `org.kde.kclockd` on the session bus by its signals (no
polling) and never starts it. The alert is urgent, so it passes Do Not Disturb and *Only when the screen is off or
locked*; muting the app *Clock*, filters and pausing notifications hold it back as usual. *Dismiss* on the wrist stops
the ring like *Stop* (KClock treats closing its own notification the same way). When the ring ends on the phone (dismissed,
snoozed, its ring duration over, KClock gone), the card is cleared, and a press that comes too late is refused. With
the screen unlocked KClock posts a notification as well; it isn't forwarded while the watch has the ring. Its
notification for a *running* timer is still forwarded, once: KClock re-posts it every second with the time left, which
used to be a new alert each second.

`alarms.pin` (off by default) also puts the next alarm, snoozes included, on the timeline. Both switches are under
Settings → Notifications › Alarms and timers.

Known limits: KClock's full-screen window on the lock screen has no way to notice that the alarm was stopped elsewhere,
so after *Stop* or *Snooze* on the wrist it stays open, silent, until closed there. When
stoandl starts in the middle of a *snoozed* alarm's ring, it can't tell that ring from an alarm left alone hours ago
and doesn't alert. While a finished timer's own command runs, KClock answers nothing, so *Stop* works only once that has
ended. The watch's own Quiet Time keeps the alert silent like any notification's (it still shows), and
`power.quiet_time_link_off` keeps it off the watch until the link is back. KClock's own notifications can carry its
translated name (*Uhr*), which is then an app of its own in the per-app settings.

Off-device: `KClockRingsTest`, `KClockMonitorTest` (a fake kclockd on a private bus), `KClockForwardTest`,
`ConfigSchemaTest`.

### Watch list: case colour and shape, a firmware install's reboot

As on the official app's watches screen, each known watch on the Watch tab leads with its case: a rounded
rectangle, or a circle for a Time Round or Round 2 (by its hardware platform once it has connected), in the case's colour and ringed with its accent (a Time 2
Black/Red: black with a red ring); the active watch's card shows it before the name. The colours come from
libpebble3's model table through `ListWatches` (new `color`, `accent`, `shape` columns), so the GUI keeps no
table of its own. While a watch reboots for a firmware install, its row reads "Installing PebbleOS
<version>…" (a downgrade: "Rebooting into recovery to install <version>") instead of Connecting, and `stoandl
watch list` says the same (the `updating` column) ([TESTING 5.75q, 5.77h](../TESTING.md)).

### Developer connection: firmware, reconnects, errors

With libpebble3 `de47e36f` the developer connection also installs firmware from the SDK (`pebble install
--phone <ip> <firmware>.pbz`, with the SDK's progress), and a started connection survives the watch's
reconnects by itself, until `developer stop` or a daemon restart. stoandl no longer starts it a second time
on a reconnect (`developer.autostart` now matters only for the first connect after a daemon start), and a
server that couldn't start, e.g. with port 9000 taken, is reported: `stoandl developer start` (its answer
waits for the bind) and `status` print `Developer connection failed: …` and exit 1, and Watch details shows the
error under its switch, which goes back off. A failed start is not re-armed on the watch's next link (fork), so
the server never comes up on its own after it was reported failed ([TESTING 5.198, 5.19b–5.19d](../TESTING.md)).

### Find my phone

The watch can ring this device: libpebble3's built-in **Find My Phone** plugin (a watchapp subscribing to
`phone/find_my_phone`, or its `ring`/`stop` actions) plays the freedesktop `alarm-clock-elapsed` sound (else
`phone-incoming-call`) in a loop through `pw-play` or `paplay`, and shows a "Find my phone" desktop
notification with **Stop**. It stops when the watch or the plugin says so, on Stop, or after 60 s. No egress
and no new setting; it is there while `plugins.enabled` is on, like every plugin
([plugins.md](plugins.md)). Try it with `stoandl plugins invoke "Find My Phone" ring`. Off-device:
`FindMyPhoneRingerTest`. _Implemented — to be tested ([TESTING.md 5.77s](../TESTING.md))._

With plugins on, this plugin and the official Find My Phone watchapp (now in upstream's `pebble-apps`
repository: upstream `d3e41414` dropped the bundled test apps) replace the findphone extension
([examples/extensions/README.md](../examples/extensions/README.md)), which stays the way to do it with plugins
off. Don't run both: each rings on its own, with its own sound and notification.

### Preferences plugin: units, complication slots, weather locations

The official app's built-in **Preferences** plugin, where faces built with the newer SDK read the user's
settings: `preferences/units` (locale from the watch's language, else this machine's; temperature by the rule
weather follows; distance, pressure, precipitation; the watch's wind unit and 24h clock),
`preferences/complications` (the readings wanted in up to five complication slots, the new list key
`plugins.complications`, default the official app's four: temperature, phone battery, next event, conditions)
and `preferences/weather_location` (the places weather sync forecasts for, keyed like the Weather plugin's
instances; Location permission only). The GUI edits the slots as a list row under Apps & plugins → Plugins and
permissions, and lists the plugin in Apps & Faces → Plugins. No egress, no new switch: it is there while
`plugins.enabled` is on ([plugins.md](plugins.md#preferences)). Off-device: `PreferencesPluginTest`,
`ConfigSchemaTest`, `ConfigReloadTest`. _Implemented — to be tested ([TESTING.md §5.92](../TESTING.md))._

### Weather from a plugin: the preferred plugin per source

As in the official app, a weather plugin (upstream's met-weather from `pebble-apps`, say) can feed the watch's
**Weather app and timeline pins** in Open-Meteo's place. The choice is the new list key `plugins.preferred`
(`category/item=<plugin uuid>`, default empty), which also decides which plugin answers apps that read or
subscribe to a source several plugins serve; stoandl writes it over libpebble3's own copy at start and on every
change (only where it differs), so it lives in `stoandl.conf` and survives backup and restore. GUI: Apps & Faces →
Plugins → *Preferred plugins*, a picker per source two or more plugins serve (Automatic, or a plugin by name);
`stoandl plugins list` names what each plugin is preferred for (`PluginList`'s new `preferredFor` column). Each
weather sync reads the chosen plugin once (45 s at most, after the GPS fix; it learns the places from
`preferences/weather_location`, published before the read) and builds each place it has from its instance (`weather/PluginWeather.kt`, from
upstream's `PluginWeather.kt`): the v3 record and the v4 days, hours, UV, wind (to mph), feels-like, humidity and
UTC offset, in the watch's unit (°F converted), and the pins' days. A place it lacks, an instance without the
current temperature, condition and two complete days, or a failed read falls back to Open-Meteo; the log's
`Weather updated` line names each place's source. Every place waits for the read (which places the plugin has is
known only once it answers), so a slow plugin delays the push up to 45 s. Choosing the built-in Weather plugin
means Open-Meteo: it serves what weather sync wrote.
No new egress: weather sync stays under `weather.enabled`, the plugin's requests under its network permission, and
the key needs `plugins.enabled`. Off-device: `PluginWeatherTest`, `WeatherProviderTest`, `PreferredSourcesTest`,
`ConfigSchemaTest`, `ServiceForConfigKeyTest`; GUI smoke (`stoandl-smoke: preferred …`). _Implemented — to be
tested ([TESTING.md §5.93](../TESTING.md))._

### Several language packs on the watch

PebbleOS 4.42 keeps up to four packs and switches between them. `stoandl language installed` lists them
(built-in English first, the active one marked), `language use <slot|locale|name|english>` switches, and
`language remove <slot|locale|name>` frees a slot (removing the active pack puts the watch on English). An
install adds a pack to a free slot and is refused when all four are in use (a catalog install also when
the locale is already there).
On older firmware the watch holds one pack, which an install replaces, as before. A second install while one
runs answers `busy:`, and an install ends `done:` only when the watch is on the new pack. D-Bus
`LanguagePacks`/`UseLanguage`/`RemoveLanguage` ([dbus-interface.md](dbus-interface.md)). In the GUI, Watch details →
Language lists the slots under *On the watch · n of 4 slots* (built-in English first, the active one checked):
tapping one switches to it, its remove button asks first (removing the active pack switches to English), and a
catalog language already in a slot is switched to instead of installed again; with every slot in use the catalog
says to remove a pack first. On one-pack firmware the section isn't shown. Off-device:
`LanguageControlStatusTest`, the GUI's mock smoke (`MOCK_LANG=multi|single`). _Implemented — to be tested
([TESTING.md 5.77n–o](../TESTING.md))._

### Published PebbleOS translations

With `language.download` on, the catalog also lists the translations Core publishes in
`coredevices/pebbleos-translations` (its release manifest, as the official app reads it since upstream
`7cf80230`): universal packs, newer than the frozen Rebble copy. The manifest is cached in
`~/.cache/stoandl/language-manifest.json` for 12 h, revalidated with its ETag and asked gzipped; a failed fetch
keeps the last one and is retried after a minute, each further failure waiting twice as long (a manifest that
answers but doesn't parse waits 12 h), and off or without one the frozen copy is the whole catalog. A published
pack replaces the bundled one of its locale on a Core watch (the two number their versions separately); on a
classic watch the bundled pack wins and a published one only adds a locale. Locales compare as upstream compares
them, so the Rebble `bg`, `ca`, `zh_TW` and `ar_SA` are the published `bg_BG`, `ca_ES`, `zh_Hant` and `ar_AA`,
for the merge, the installed mark and the slot a pack is in. Entries the manifest gets wrong are left out.
stoandl downloads a published pack itself, to `~/.cache/stoandl/language-packs/<locale>.pbl` (reused while it
is still that pack), and installs it only when its size and SHA-256 match the manifest.
Off-device: `LanguagePackCatalogTest`, `PublishedLanguagePacksTest`. _Implemented — to be tested
([TESTING.md 5.77y–z](../TESTING.md))._

### Font packs, checked catalog packs, automatic language updates

_Implemented — to be tested ([TESTING.md §5.103](../TESTING.md)):_ from review 7 (PebbleOS 4.42–4.48 and
libpebble3 `6a274a85`).

- **English font packs** (`en_TW`, `en_SA`, `en_IL`, any `en_` locale but `en_US`, upstream's
  `isEnglishFontPack`) add another script's characters to built-in English. On PebbleOS 4.42+ `language
  install` now adds one beside the watch's language instead of switching to it, and ends `done: … added
  (characters only; …)` instead of a false `failed:`. The watch lists a fonts-only slot without its locale, so
  stoandl records the slot it filled (`~/.cache/stoandl/language-font-slots.json`): `language list` shows it
  (`[fonts]`, the slot column), `installed` names it, a second install is refused and `language remove en_TW`
  finds it. On one-pack firmware it replaces the pack and becomes the watch's language, as before, and
  `done:` says so. `language list` and `ListLanguages` gain a `kind` column (`translation|fonts`); the GUI's
  language list marks such a row *characters only*, and picking one already on the watch says so instead of
  asking the watch to switch to it.
- **`language add <locale>`** (D-Bus `AddLanguage`) adds a translation without switching to it (4.42+;
  `unavailable:` on one-pack firmware). The undocumented `add` alias of `language sideload` is gone.
- **Checked catalog packs**: the frozen catalog's 98 packs carry the SHA-256 and size the manifest's
  `legacyLanguages` publish (release `packs-49463004340-1`), so stoandl downloads and checks them as it does
  the published ones (`~/.cache/stoandl/language-packs/<locale>-<board|any>-<id>.pbl`, never the published
  pack's file nor another bundled pack's) and installs nothing that doesn't match.
- **`language.auto_update`** (off; needs `language.download`): 3 minutes after a watch connects, then daily,
  each translation on the watch (on one-pack firmware its one pack, as last installed) whose locale has a
  different published version is replaced by it, once per watch and version; on 4.42+ into a free slot first,
  the old one removed after and the active language kept. A font pack added beside the language is left as it
  is. Turning the key on checks a connected watch then; a check that meets an install is retried 10 minutes
  later. A desktop notification says so. See [configuration.md](configuration.md#automatic-language-pack-updates).
- The egress texts of `language.download`, `firmware.github` and `firmware.cohorts` name the download hosts
  the requests redirect to (`*.githubusercontent.com`, `binaries.rebble.io`).

Off-device: `LanguageControlStatusTest` (the font pack and its slot, `add`, an update's slots),
`LanguageAutoUpdateTest` (the rule, the plan, once per version, the gates), `LanguagePackCatalogTest`,
`PublishedLanguagePacksTest`.

### Automatic firmware install in a time window

As in the official app (upstream `ff2707ac`, `0ca3d644`, `30d0d537`), `firmware.auto_update` (off by default)
installs a newer firmware release by itself, through libpebble3's `AutoUpdate` trigger, from the same opt-in
sources as the update notification (no egress of its own). Only a release (on a classic watch Rebble's
`-rbl` ones), never a pre-release (those stay offered), never on a watch in recovery or over a dev build,
only on the watch it was checked for, and each version once per watch, so a build the watch won't boot isn't
flashed in a loop. `firmware.auto_update_window` (`HH:MM-HH:MM`, may run past
midnight) limits it to a daily window: the check runs once when the window opens and on every connect inside
it; outside, a connect only notifies. When the watch reconnects on the new version, **PebbleOS updated**
shows on the watch and the desktop. With `power.quiet_time_link_off` a window inside Quiet Time never finds
the watch (documented, no extra trigger). In the GUI the two rows are under Settings → Firmware & language →
Updates and downloads; the Watch page's firmware banner shows the install like any other. See
[configuration.md → Automatic install](configuration.md#automatic-install). Off-device:
`FirmwareAutoUpdateTest`, `FirmwareCheckLoopTest`, `ConfigSchemaTest`. _Implemented — to be tested ([TESTING.md §5.89](../TESTING.md))._

### Vibration test and custom vibrations

`stoandl notif vibe-test <name|ms,ms,…|default>` and a **Test** button next to each vibration in the
Kirigami app dialog buzz the connected watch with that pattern, as the official app's test does: a short
"Vibration test" notification sent outside the notification pipeline (no mute, filter or forwarding
switch in the way). `stoandl notif vibe-add <name> <ms,ms,…>` / `vibe-remove` keep named custom
vibrations in libpebble3's pattern table next to the built-ins, so per-app `--vibe`, the GUI picker, an
extension's `vibe` and `calendar.reminder_vibe` all take them; `stoandl notif vibes` lists both kinds.
Firmware before 4.9.97 can't play custom vibrations, and the test says so. An on-demand action with no
new config key. See [configuration.md](configuration.md#per-app-notification-settings). _To be tested_
([TESTING.md §5.18a–5.18d](../TESTING.md)).

### Forward only while the screen is off or locked

`notification.only_when_locked` (default off, so everything is forwarded as before) holds notifications
back while you're using the phone or computer: the display is on (DRM DPMS) **and** your graphical session
is unlocked (logind `LockedHint`, set by KScreenLocker and GNOME Shell). This is the official app's "Always
send notifications" switched off. Critical-urgency notifications (alarms, a dialer's incoming call), allow-filter
matches and `stoandl notif test` still reach the watch, and calls always ring through the native call screen.
If stoandl can't tell, for example with no graphical logind session or logind not answering within 1 s, it
forwards. Toggle it in the GUI's Notifications settings or with
`stoandl daemon set notification.only_when_locked true`. Off-device: `SessionLockTest`.
_Implemented — to be tested ([TESTING.md §5.51](../TESTING.md))._

### Watch fully charged alert

When a connected watch on its charger reaches 100 %, stoandl says so on the desktop and on the watch
(*Watch fully charged — name is fully charged*), as the official app does. Once per charge: it re-arms when
the level falls to 97 % or below, so topping up doesn't repeat it, and a watch that is already full when it
connects doesn't alert. BLE watches report their level over GATT; Classic-era watches have no GATT battery,
so theirs comes from the hourly analytics heartbeat (whether or not `battery.heartbeat` stores it) and can
be up to an hour late. Toggle `alerts.battery_full` (default on, under `alerts.enabled`); the watch copy
is a `stoandl` notification, so muting the `stoandl` app keeps it on the desktop only. Off-device:
`BatteryFullAlertTest`. _Implemented — to be tested ([TESTING.md §5.53](../TESTING.md))._

### Scan failures while pairing

When a pairing window's scan can't start (BlueZ refuses `StartDiscovery`: the adapter isn't ready, LE or
BR/EDR is switched off on the controller), `stoandl watch pair` and the GUI pair dialog say so —
`Scan failed, retrying — Failed to scan for watches: Bluetooth discovery didn't start (…)` — instead of
searching silently until the timeout, and a timed-out window names the failure. As in the official app, which
shows libpebble3's user-facing errors as a toast, the failure also raises a desktop alert, once per window and
only when it repeats: toggle `alerts.scan_failed` (default on, under `alerts.enabled`). Every libpebble3
user-facing error (scan, sideload, locker) is logged at WARN. Off-device: `ScanFailuresTest`, fork
`ScanningTest` / `BlueZDiscoveryTest`. _Implemented — to be tested ([TESTING.md §5.57](../TESTING.md))._

### HR during activities, podcast seek, face order

Three official-app switches. The health profile gains `hrm_activity` ("HR During Activities": continuous heart
rate during detected walks and runs, at some battery cost; firmware 4.38+ on a watch with an HRM), in
`stoandl health profile set hrm_activity on|off` and the GUI's Health profile page. `music.seek_when_available`
(default on, as before) turns off the ±15 s seek for podcast and audiobook players, so next/previous always
skip. `apps.order_faces_by_last_used` (default off, so the order you set stays; the official app turns it on at
first run) moves a watchface to the top of the locker order when it becomes the active face. Both keys are
live. Off-device: `HealthProfileTest`, `MprisSkipTest`, `LibPebbleConfigProjectionTest`.
_Implemented — to be tested ([TESTING.md §5.54](../TESTING.md))._

### Factory reset / reset to recovery

Reset the connected watch — the companion to the firmware tooling, for un-bricking a bad flash or
wiping the watch for handoff.

```sh
stoandl reset recovery        # reboot the watch into recovery (PRF) firmware
stoandl reset factory         # wipe the watch back to out-of-box state (asks to confirm)
stoandl reset factory --yes   # …skip the confirmation prompt
```

`reset recovery` is recoverable — from PRF, reflash a normal firmware with `stoandl firmware sideload
<file.pbz>`. `reset factory` is **irreversible**: it erases all apps, settings and the host pairing
(you'll re-pair afterwards), so the CLI requires a typed `yes` unless you pass `--yes`. Both ride
libpebble3's `ConnectedPebble.Debug` (a single RESET-endpoint packet — no JVM stub, no fork change)
and are fire-and-forget: the call returns once the packet is queued and the watch drops the link as it
reboots/wipes. Local-only, no egress, no config key. _To be tested — needs a watch; destructive, so
test last. [TESTING.md §5.17](../TESTING.md)._ See
[configuration.md](configuration.md#recovery--factory-reset-no-config-no-network).

### Location to watch apps (geolocation)

Expose the device's position to watchapps via libpebble3's `SystemGeolocation` hook, so PKJS apps'
`navigator.geolocation` and location-aware sports/GPS watchapps get a fix. The fix comes from GeoClue2
— the same provider weather's "current location" uses — so it works headlessly on a Linux phone (modem
GPS + Wi-Fi/cell) with no GPS-specific code. The GPS runs only for apps that ask for high accuracy, and
GeoClue stops as soon as a request is answered; only `watchPosition` ticks at most a minute apart keep it
between ticks. A small fork addition makes the GraalJS PKJS runtime
route `_PebbleGeo` through the shared `GeolocationInterface`, and stoandl overrides the no-op
`SystemGeolocation` binding with a GeoClue-backed one. Off by default — it hands the device's location
to whatever watchapp asks — enable with `geolocation.enabled`. _To be tested — needs a watch + a
location-using watchapp. [TESTING.md §5.12](../TESTING.md)._ See
[configuration.md](configuration.md#geolocation).

### Pictures in notifications and album art

On watches that show pictures (Pebble Time 2 / Round 2, emery and gabbro), stoandl serves them over the
watch's imaging endpoint, as the official app does:

- **Notification pictures** (`notification.images`, default on): a photo an extension attaches (the Matrix
  extension sends image messages' thumbnails), the first image file a desktop notification links in
  `x-kde-urls` (Spectacle screenshots), a web notification's image on Plasma. Sender avatars are not sent.
  Firmware 4.35+. Pictures are kept (at most 32, ≤300 px) in `~/.cache/stoandl/images/notifications` and
  deleted with the notification.
- **Per-app pictures** (`stoandl notif images <app> off`, or **Send images** in the app's dialog on the
  GUI's Alerts page): one app's pictures stay off while `notification.images` is on, the official app's
  per-app switch (libpebble3's `sendImages` column). `on`/`default` follows `notification.images` again.
  Needs `notification.per_app`. _To be tested_: [TESTING §5.45j](../TESTING.md).
- **Album art** in the Music app: the cover the player publishes (`mpris:artUrl` as a local file or a
  `data:` URI: Elisa, Firefox, Chromium, mpv-mpris, Lollypop, …), never downloaded, so players that only
  give a web URL (Spotify) show none. Switched on the watch (Settings → Music → album art), firmware 4.36+.

Decoding uses Java's ImageIO: PNG, GIF and BMP everywhere, JPEG with the full JRE (`openjdk25-jre` on
Alpine/postmarketOS, which the package depends on; the daemon logs `Images: png gif bmp jpeg` at start).
_To be tested_: [TESTING §5.45](../TESTING.md).

### Weather for classic watchfaces

Hundreds of 2014–2016 watchfaces fetch weather from their PebbleKit JS: Yahoo's YQL weather API, shut
down in 2019, or OpenWeatherMap 2.5 with an embedded key that has since been revoked. On their own they
show "--". As the official app does, stoandl answers these requests itself (libpebble3's PKJS HTTP
interceptor hook), from Open-Meteo instead of Core's weather service: Yahoo's place and forecast queries
in Yahoo's JSON shape, in °C or °F as asked, with stoandl-issued place ids for the follow-up query; and
OpenWeatherMap's current-weather call, which still goes to OWM first with the app's own key and is
answered from Open-Meteo only when OWM refuses the key (in Kelvin, metric or imperial as asked). Place
names come from `weather.locations` within 10 km, or Nominatim with `weather.reverse_geocode`. Off by
default (`weather.intercept_pkjs`): it sends the coordinates or place a watchface asks about to a web
service; most of these watchfaces also need `geolocation.enabled`. Ported from the official app (GPLv3).
_To be tested — needs a watch and one of these watchfaces. [TESTING §5.47](../TESTING.md)._

### Weather city search

Add a weather location by name instead of looking up its coordinates: `stoandl weather search Lyon` lists
the matches from Open-Meteo's geocoder (most populous first, with region, country and coordinates), and
`--add [n]` stores match *n* (default 1) in `weather.locations`, applied live; `--as <label>` names it on the
watch. A location of the same name is replaced, so re-adding moves it. The GUI has the same search under
Settings → Weather (*Find a location*; Enter or **Search** looks up, **Add** stores).
It is a web request, so it is off by default (`weather.place_search`) and refused while weather sync is
off; only the typed name is sent, and only when you search. D-Bus `SearchWeatherPlace` /
`AddWeatherLocation`. Off-device: `WeatherPlacesTest`, `WeatherSearchArgsTest`.
_Implemented — to be tested ([TESTING.md §4.18](../TESTING.md))._

### App data usage and the plugin action log

What each watchapp sent and received over the network in the last 7 or 30 days (`stoandl perms usage [days]`,
D-Bus `AppDataUsage`): per app its total, how much of it went over mobile data and its requests, and under it
each domain (`Internet/<domain>`, the real one: upstream hashes an undeclared domain only for its analytics), the
local network, or "any host" for a legacy app, a domain the manifest doesn't name marked as such. And what apps
had plugins do (`stoandl plugins log [app]`, `PluginActionLog`): when, which plugin and action, and the error
when it failed (arguments only for Watch Settings, as libpebble3 records them). libpebble3 records both and
keeps 30 days; stoandl only reads them. Counted is app traffic only: PKJS XHRs and WebSockets, plugin XHRs and
the weather stoandl answers for an app's intercepted requests, with plugins on or off. Extensions and stoandl's
own syncs (weather, calendar, firmware, …) aren't. Mobile is what went while NetworkManager named a cellular
connection; without NetworkManager every row is "Unknown" and nothing counts as mobile. In the GUI: Apps &
Faces → **Data usage** (each app opens into its domains, a 7/30-day period), and in an app's Permissions dialog
its **Network (30 days)** and **Recent plugin actions** (the last 10, failures in red). No new settings.
Off-device: `PluginsTest`; GUI smoke (`stoandl-smoke: data usage`, `perms network`). _Implemented — to be
tested ([TESTING.md §5.90](../TESTING.md))._

### Multiple concurrent Pebble watches

`libPebble.watches` is a `List<PebbleDevice>`; scan, auto-connect, notifications, and calls all iterate
the full list, so the core architecture is multi-watch by design — but this is untested and needs two
Pebbles to verify. _To be tested._ Known gaps before multi-watch is fully usable:

- _BlueZ GATT server multi-client: whether BlueZ allows two Pebbles as simultaneous GATT clients to
  the same application is untested._
- _CLI commands (`launch`, `sideload`, `remove`, `settings`) target the single connected watch with no
  disambiguation flag (`--watch <name|address>`). With two watches the behaviour is unspecified._
- _Pairing a second watch while one is connected (or, for a Classic watch, away) is implemented, to be
  tested ([TESTING.md §5.74](../TESTING.md)); see [BLE pairing / bonding](#ble-pairing--bonding)._
- _A second **BLE** watch still can't be paired while the first is armed but away: the armed watch counts
  as connecting, and an LE scan would disturb its connect (they share BlueZ's discovery slot), so the scan
  stays paused and `watch pair` says `BLE scan paused — <watch> is connecting`. Bring the first watch in
  range first; a classic watch pairs via the BR/EDR inquiry, which no
  longer waits for an arming BLE watch._

### Mute one chat from the watch

_Implemented — to be tested ([TESTING.md §5.112](../TESTING.md)):_ a chat message carries **Mute *chat* 1h** on the
watch, right before *Mute app 1h*. It holds back that chat's notifications for an hour, on this device, and
nothing else of the app. The chat is the group room, or the person of a direct chat: NeoChat's by its title
(a pushed "Person (Room)" too), the Matrix extension's rooms and people, an SMS's writer (Spacebar), and for any
other app the title of a notification that takes an inline reply. A mail or a system notice has none, and a
chat named like its app gets the app's only. Chats are told apart by app and exact name, so two rooms of the same
name in one app are one chat. The mute works whatever `notification.per_app` says (the app's own is only offered
while that is on), survives a daemon restart, and an allow filter still gets through. A muted voice message isn't
transcribed. `stoandl notif chats` lists the muted chats, `stoandl notif unmute-chat <key|chat>` lifts one, and the
GUI's Alerts tab shows a *Muted chats* card while there is one. Stored in `notification-chat-mutes.json` in the
config directory, readable by its owner only.

Off-device: `ChatMutesTest`, `ChatMuteActionTest` (also the fullest notification, 8 actions, against the firmware's
2044-byte message limit), `ChatTitleTest`; the GUI's mock smoke lifts one.

### Reply to an SMS from the watch (Spacebar on Plasma)

_Implemented — to be tested ([TESTING.md §5.113](../TESTING.md)):_ an incoming SMS that Spacebar announces is
answered like any other message ([Reply to desktop notifications](#reply-to-desktop-notifications)): *Reply*, then a
canned reply, emoji or dictation, and Spacebar sends it, so it is in its history too. stoandl sends nothing itself
and `chat.enabled` (the watch's own Send Text app) isn't needed. It takes two patches, neither in a KDE release: the
`InvokeReply` one in plasma-workspace, and one in Spacebar that gives its notification a reply action
(`KNotificationReplyAction`). Without either, and on GNOME, there is no *Reply* on an SMS. A sender that is a
name ("DHL") has none, as no SMS reaches it. In a group conversation the title names the writer, but the reply goes
to the group. The lock screen doesn't matter. The wrist says *Sent* once Plasma took the text; when the modem then
refuses it, Spacebar's own "Message not sent" notification follows. Leave Spacebar out of `call.dialer_apps`.

With it, an SMS has the chat icon and is laid out as a message on a Time 2 (PebbleOS 4.48), and several
messages from one person that arrive at once all reach the watch: those within 0.2 s of each other used to be
taken for one, in any app.

Off-device: `SmsReplyTest` (Spacebar's `Notify` through the monitor to the watch, and the wrist's text to a fake
patched Plasma on a private bus), `NotificationMonitorStateTest`.

## Not yet implemented

### Send text / reply

Reply to messages from the watch. On Plasma with the `InvokeReply` patch, replies to ordinary desktop
notifications now work ([above](#reply-to-desktop-notifications)); elsewhere a generic reply off the
notification bus is still impossible ([why](#why-generic-notification-reply-isnt-viable)). The path that
works everywhere, GNOME included, is **per-channel, bypassing the notification bus**: **Matrix** already ships as an extension
([`examples/extensions/matrix`](../examples/extensions/matrix), mautrix-go + pure-Go goolm; long-poll
`/sync` → watch, canned reply → same room, E2EE handled), in daily use and signed off on the watch
([TESTING.md §5.26, §5.49, §5.71](../TESTING.md)). Sending **SMS** from the watch's own Send Text app goes through
ModemManager ([above](#send-text-from-the-watch-sms-through-modemmanager), to be tested); replying to a received one goes through Spacebar on a patched Plasma ([above](#reply-to-an-sms-from-the-watch-spacebar-on-plasma), to be tested). The watch side is shared by every channel (a `Response` action
carrying canned text). _(The reply *mechanism* — the Extensions umbrella — is done, above.)_

### Per-chat notification settings

Mute/style per *conversation*, not just per app. An hour's mute is there
([above](#mute-one-chat-from-the-watch), to be tested), and a lasting one works via the global notification filters
(`stoandl notif filter add "(?i)noisy room" block`); what's still missing is per-conversation **styling** (color/icon/vibe) and a
robust **Matrix**-native path with real room ids (matrix-nio / a direct integration that shares the
listener with the per-channel reply item above), rather than the fragile free-text summary/body match.

### Calendar RSVP / pin actions

Accept/Maybe/Decline/Cancel from the watch, written back to the calendar (libpebble3 has the watch
side via `PlatformCalendarActionHandler`). Needs full attendee/self detection **and** CalDAV
scheduling (iTIP), so it's CalDAV-only — read-only `.ics`/feed sources can't write back. Calendar
display + reminders are done (above).

### Store account and cloud locker

Signing in to a store: cloud locker sync (`fetchLocker()`, Rebble's `/api/v1/locker` with a boot.rebble.io
token), adding to and removing from the account's locker on install and remove, hearts, and a store timeline
token. Browsing, installing and updating without an account is done ([App store](#app-store-pebble-app-store-and-rebble-app-store),
to be tested); local locker management — list/launch/remove/sideload/backup — is done too (above).

### CloudPebble cloud proxy

Let the browser IDE at cloudpebble.repebble.com reach the watch across NAT, via libpebble3's other
dev-connection transport (`DevConnectionCloudpebbleProxy`). **Not planned**: it authenticates with a
**Firebase ID token for Core Devices' Firebase project** (matching is account-based — same account on
the app and in CloudPebble). Supporting it would mean a Firebase auth client, extracting Core's real
Firebase config, and egress to Google + Rebble — a hard dependency on infra not meant for third-party
clients, and a departure from stoandl's account-free design. The LAN **Developer connection**
(implemented above) already provides install + live-debug; the proxy only adds the no-local-SDK /
cross-NAT browser IDE. Revisit only if Core exposes a documented token path. (Mechanically it's small
once a token exists: emit it into `proxyTokenProvider` and flip `lanDevConnection=false`.)

### Battery level over Bluetooth Classic

`stoandl watch battery` works over BLE but not Classic, and this is **structural, not just unwired**.
The Pebble wire protocol has *no* battery endpoint (confirmed against the original `libpebble`,
Gadgetbridge's `PebbleProtocol`, and libpebble3's full `ProtocolEndpoint` set) — battery exists *only*
as the standard BLE GATT Battery Service (`0x180F` / `0x2A19`). The official Core app gets it the same
way: its libpebble3 has no Classic transport at all, so it connects even legacy Pebble Time / Time
Steel over **BLE (PPoGATT)** and reads the GATT service over that link. stoandl deliberately routes
those watches over **RFCOMM** instead (BLE/PPoGATT is an unreliable ~1/5 reconnect race on
Linux/BlueZ), and RFCOMM carries no GATT — so the battery characteristic is simply unreachable. A
protocol-level read-out **cannot** be "added to the fork" because no such protocol message exists. The
only conceivable path is a **side-channel BLE GATT connection** to the same dual-mode watch — feasible
in principle, but unverified. What *does* reach these watches over Classic is battery **insights**:
the analytics native-heartbeat rides the transport-agnostic datalog service, so `stoandl watch battery
insights` is at parity over Classic (see [Battery insights](#battery-insights) above) — only the live
instantaneous GATT *level* stays BLE-only.

---

> **Comparison basis.** The official Core Devices Pebble app
> ([`coredevices/mobileapp`](https://github.com/coredevices/mobileapp)) is built on the same libpebble3
> library stoandl uses, so its feature set ≈ the library's platform hooks (`System*` / `Platform*` /
> `ConnectedPebble.*`). The features above are the hooks the official app wires that stoandl either
> also wires (Working today / to be tested) or leaves as no-op (not yet implemented). Android-only
> hooks (`OtherPebbleApps`, `LegacyPhoneReceiver`) and its cloud bug-report upload are deliberately
> skipped as N/A for a headless Linux daemon. (Bluetooth Classic — Android's `ClassicScanner` etc. —
> is *not* skipped: stoandl has its own BlueZ-based Classic transport, see
> [Working today](#working-today).)

## Why generic notification reply isn't viable

_Investigated 2026-06; parked. Recorded here so it isn't re-litigated._

**Update 2026-09-30:** on Plasma it *is* viable after all — not by owning the name, but by asking the
owner. plasmashell's private `org.kde.NotificationManager` interface already lets any client invoke a
notification's actions (`InvokeAction`); a ~20-line plasma-workspace patch adds `InvokeReply`, and stoandl
uses it ([Reply to desktop notifications](#reply-to-desktop-notifications)). Two statements below were
wrong and are corrected: KDE Connect forwards desktop notifications with `BecomeMonitor` exactly like
stoandl and can reply only to notifications it posted itself; and on GNOME ≥ 42 `CloseNotification()`
is *not* callable on any notification — the relay only lets the posting client close a live one.
GNOME and the portal remain as described (no inline reply in GNOME Shell; no sandboxed app sends a
reply button through the portal yet). Research: the two reports behind this are summarised in memory
`notification-reply-parked`.

Replying to a desktop notification means delivering text **back to the originating app**. On the
freedesktop bus that happens via the daemon→app `ActionInvoked` / `NotificationReplied` *signal*,
which clients only accept from the **owner** of `org.freedesktop.Notifications`. stoandl is a passive
`BecomeMonitor` copy, not the owner, so any reply signal it emits is dropped. (Dismiss is the lone
exception: `CloseNotification()` is a real *method* that any client may call on any notification.)

Becoming the owner — a transparent MITM proxy sitting in front of the real daemon — was evaluated and
rejected:

- **GNOME and KDE/Plasma both refuse name takeover.** Each shell owns `org.freedesktop.Notifications`
  *without* `DBUS_NAME_FLAG_ALLOW_REPLACEMENT`, acquired at login before any user service.
  `RequestName(org.freedesktop.Notifications, REPLACE_EXISTING)` returns `3` (exists) on both. The only
  sanctioned way to run a different server is to *manually disable* the shell's built-in notifications —
  which on Plasma Mobile means losing the phone's own notification UI. Unacceptable as a default.
- **xdg-desktop-portal doesn't help.** Its Notification portal is send-side only (app → portal → the
  *one* configured backend → reply routed back to the app); it is not an interception API, and replacing
  the backend is itself a desktop-config change that only catches portal/flatpak apps.
- **Prior art (KDE Connect) can only reply because it is integrated with Plasma's notification-server
  internals** — not a portable mechanism a third-party daemon can reuse.

So a proxy works *only* where no shell server is entrenched (bare wlroots/sxmo compositors, or a desktop
whose server is manually disabled), making it an opt-in niche rather than a feature. Parked.

**The viable path is per-channel reply that bypasses the notification bus** and talks to the messaging
backend directly, where the reply target (room / phone number) is unambiguous — tracked under [Send
text / reply](#send-text--reply). The watch side is shared by every channel: a `Response` action
carrying the canned replies, with the chosen text arriving back as the action's `Title` attribute.
Built once, reused per channel.
