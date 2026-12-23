# Testing

Manual hardware test plan for stoandl, driven from the CLI, the watch, and
`/tmp/stoandl.log`. The pure logic is covered offline by the unit tests
(`./gradlew test`, the fork's `jvmTest`); this file is for what needs a watch,
a phone or a desktop session.

## Status (2026-12-16)

Sections marked ✅ are verified on hardware or signed off by daily use. The
2026-12-16 sign-off covers daily use on the OnePlus 6 (postmarketOS, Plasma
Mobile) with the Pebble Time 2 on PebbleOS 4.48.3; rows inside those sections
that need other hardware (the Time Steel or another Classic watch, a second
watch, older firmware, a second phone) were not part of it and are open with
the sections below. Rows are kept as the regression plan.

Still open:

| Section | What | Needs |
|---|---|---|
| 1.2a | Launch the watch doesn't confirm | an aplite, or a relaunch the watch doesn't ack |
| 3h | Reconnect, full pass on the phone | the OnePlus 6 |
| 4.4–4.4d | Weather units follow the watch, a units change on the wrist | switching units |
| 4c | Weather city search | `weather.place_search` on |
| 5.9a | libpebble3's hourly time check | a watch |
| 5.11e–l | Firmware: downgrade through recovery, backports, check cache, failures | a Core watch, `firmware.github` on |
| 5.12, 5.41 | Geolocation to watchapps; GeoClue stop at the answer | a location-using watchapp |
| 5.14 | Disconnect logging | a watch |
| 5.17 | Factory reset / reset to recovery | a watch you can wipe |
| 5.18a–d | Vibration test, custom vibrations | a watch (5.18b a classic one below 4.9.97) |
| 5.19 (5.198, 5.19b–d) | Developer connection: reconnects, firmware over the SDK, errors | a Core watch, the SDK |
| 5.25 | Desktop DND ↔ Quiet Time sync | GNOME or KDE |
| 5.29, 5.87 | Battery insights; drain per watchface | heartbeat dumps over days |
| 5.227a, 5.30, 5.74, 6 | Switching away from a paging Classic watch, switching watches, pairing a second watch, concurrent watches | the Time 2 and the Time Steel |
| 5.45 | Pictures in notifications, album art | the Time 2 |
| 5.47 | Weather for classic watchfaces | a Yahoo / OWM 2.5 watchface |
| 5.51 | Forward only while the screen is off or locked | a watch |
| 5.53 | Watch fully charged alert | the charger |
| 5.54 | HR during activities, podcast seek, face order | an HRM watch |
| 5.57 | Scan failures while pairing | root for `btmgmt` |
| 5.58 | Calendar from an iCal URL | a published `.ics` |
| 5.77h, n–o, s, x–z | Firmware downgrade, language packs, find my phone, one-pack `language` pref | see the rows |
| 5.78 | Firmware re-measurements | the Time 2 across firmware |
| 5.79 | Dictation service retry, voice session types | a watch below 4.47 or the Time Steel |
| 5.89 | Automatic firmware install | a Core watch one release behind |
| 5.90 | App data usage, plugin action log | Wi-Fi and mobile data |
| 5.92, 5.93 | Preferences plugin; weather from a plugin | `plugins.enabled`, a complication face, met-weather |
| 5.101 | Hide a watchapp from the launcher | the Time 2 and the Time Steel |
| 5.103 | Font packs, catalog packs, language auto-update | `language.download` on |
| 5.104 | Send Text over ModemManager | a SIM, a second phone |
| 5.105 | PebbleOS 4.48 update | a Time 2 on 4.47.3 |
| 5.106 | App store (Pebble App Store, Rebble App Store) | the Time 2 and the Time Steel, both stores |
| 5.107 | NeoChat calls on the call screen | a NeoChat with `org.kde.neochat.Call`, a second Matrix account |
| 5.108, 5.46k | NeoChat's voice messages as text; the Matrix extension's sent once | a NeoChat with the `x-neochat-voice-message` hint, a local speech model, somebody to send voice messages |
| 5.109, 5.118 | Interrupted firmware install goes on | a Core watch, a `.pbz` of its version, room to walk away |
| 5.110 | libpebble3 `7c25578be` merge, Kotlin 2.5.0 | the OnePlus 6, the Time 2 and the Time Steel |
| 5.111 | Alarms and timers of KDE's Clock | KClock on a Plasma Mobile phone |
| 5.112 | Mute one chat from the watch | NeoChat with two rooms and a DM, the Matrix extension |
| 5.113 | Reply to an SMS | the OnePlus 6 with a SIM, the patched Plasma and Spacebar, a second phone |
| 5.114 | Open a .pbw from the file manager or browser | the OnePlus 6, a desktop; 5.114h the Flatpak |
| 5.115 | App pages in the GUI | the OnePlus 6, a desktop, a third-party app with settings |
| 5.116 | Quick settings tiles on Plasma Mobile | the OnePlus 6 with stoandl-gui installed as a package |
| 5.120 | The GUI after the speed work | the OnePlus 6 with stoandl-gui installed as a package, a desktop |
| 5.5s, 5.5s2 | Quick Launch Nothing and Unassigned | a watch on fw ≥ 4.38, one below |

## 0. Setup & conventions

```sh
# Tail logs in a second terminal throughout:
tail -f /tmp/stoandl.log

# Handy grep while testing reconnect:
tail -f /tmp/stoandl.log | grep -E "connect\(\) starting|connected and services resolved|link dropped|StartNotify|Broken-bond|Host bond lost|Starting BLE scan|Discovering|Re-pairing|Pebble blocked"

# Service control:
systemctl --user restart stoandl
systemctl --user status stoandl      # watch the "since" time + restart behaviour
```

**Baseline:** watch paired and connected — confirm with `stoandl apps`
listing real entries. Note your watch's address (from the log,
`dev_XX_XX_...`) and pick one **sideloaded** watchapp + one **system** app
as test targets.

---

## 1. Locker management (`apps` / `launch` / `remove`)

| # | Test | Command | Expected |
|---|------|---------|----------|
| 1.1 | List | `stoandl apps` | Aligned table: NAME / TYPE / DEVELOPER / FLAGS / UUID. Your current watchface row has `active`; sideloaded apps show `sideloaded`; PKJS apps show `config`; built-ins show `system`. |
| 1.2 | Launch by name | `stoandl apps launch "<app name>"` | Prints `Launched <title>`; the app/watchface opens **on the watch**. Log: `LaunchApp: <title>`. |
| 1.2a | Launch the watch doesn't confirm ⚠️ UNVERIFIED | On an aplite (Pebble Classic/Steel), `stoandl apps launch "<the system face it already shows>"`, or any launch the watch doesn't ack | Returns after about 10 s, exit 0, printing `Launched <title> (no confirmation from the watch)`; the daemon still answers other calls. Log: `No AppRunStateStart for <uuid>` (AppRunStateService) and `LaunchApp: the watch didn't confirm <title>`. A launch the watch acks still prints plain `Launched <title>` at once. The GUI's Launch shows the same text in its toast. |
| 1.3 | Launch by UUID | `stoandl apps launch <uuid>` | Same as 1.2. |
| 1.4 | Launch sets active watchface | launch a *watchface*, then `stoandl apps` | That watchface now carries the `active` flag. |
| 1.5 | Ambiguous name | `stoandl apps launch e` (a substring matching several) | Non-zero exit; stderr lists candidates with their UUIDs; nothing launches. |
| 1.6 | Not found | `stoandl apps launch zzzzz` | Non-zero exit; `No app matching 'zzzzz'`. |
| 1.7 | Remove sideloaded | `stoandl apps remove "<sideloaded app>"` | `Removed <title>`; it disappears from `stoandl apps` **and** from the watch's app menu. Log: `RemoveApp: <title>`. |
| 1.8 | Remove refuses system app | `stoandl apps remove "<system app>"` | Non-zero exit; `Refusing to remove system app <title>`; app still present. |
| 1.9 | Re-add after remove | `stoandl apps install <that>.pbw` then `stoandl apps` | App is back (confirms remove was clean, not corrupting). |
| 1.10 | Daemon down | `systemctl --user stop stoandl; stoandl apps` | Clear error (can't reach D-Bus), non-zero exit — not a stack trace. Restart after. |
| 1.11 | Sideload relative path | `cd` to a dir holding `x.pbw`, then `stoandl apps install x.pbw` | Installs — the CLI resolves the path absolutely before handing it to the daemon (whose cwd is `$HOME`). Prints `Sideloaded x.pbw`. |
| 1.12 | Sideload missing file | `stoandl apps install /nope/x.pbw` | Non-zero exit; `No such file: /nope/x.pbw` (not a misleading "Pbw does not contain manifest"). |

**Watch-side check for 1.7:** the removed app should be gone from the watch
menu, not just the list — confirms `removeApp` synced the deletion.

---

## 2. Backup & restore

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 2.1 | Basic backup | `stoandl backup` | Creates `stoandl-backup-<ts>.tar.gz`; prints `Backed up … (N KiB)`. Warns it's running. Inspect: `tar tzf stoandl-backup-*.tar.gz` → every entry under `stoandl/` (db, `pbw-cache/`, `pkjs/`). |
| 2.2 | Named output | `stoandl backup /tmp/snap.tar.gz` | Archive written to that exact path. |
| 2.3 | Restore refused while running | `stoandl restore /tmp/snap.tar.gz` | Non-zero exit; tells you to `systemctl --user stop stoandl`; **nothing changed** in `~/.config/stoandl`. |
| 2.4 | Reject foreign archive | `tar czf /tmp/bad.tar.gz -C /etc hostname; stoandl restore /tmp/bad.tar.gz --force` | `Not a stoandl backup …`; non-zero; nothing extracted. |
| 2.5 | Missing file | `stoandl restore /tmp/nope.tar.gz` | `Backup not found …`. |
| 2.6 | **Round-trip integrity** | (a) `stoandl backup /tmp/snap.tar.gz` → (b) `stoandl apps remove "<an app>"` → (c) `systemctl --user stop stoandl` → (d) `stoandl restore /tmp/snap.tar.gz` → (e) start service | Restore prints the `stoandl.old-<ts>` location + "Start the daemon…". After restart, `stoandl apps` shows the removed app **back**. Confirms DB+cache restored. |
| 2.7 | Non-destructive | after 2.6 | `~/.config/stoandl.old-<ts>/` exists (your pre-restore state, recoverable). |
| 2.8 | PKJS settings survive | configure a Clay app (`stoandl config <app>`, save) → backup → change a setting → restore → reopen config | The backed-up values are back (verifies `pkjs/<uuid>.properties` round-trips). |

**Real-world scenario** (unpair → other phone → re-pair): you don't need
restore for that — `~/.config/stoandl` persists and re-pair re-syncs. To
simulate "move to a new machine": `stoandl backup`, copy the tarball to
another box, stop its daemon, `restore`, start — your whole locker +
settings appear.

---

## 3. Reconnect resilience (BlueZ-native auto-connect)

Reconnection is delegated to BlueZ's own background auto-connect: the watch is
marked `Trusted` and a single standing `Device1.Connect()` intent is left in
place, so BlueZ reconnects it the instant it's reachable — no reconnect poll, no
`Disconnect()`-on-failure, and **no process-restart watchdog**. The pieces below
are **VERIFIED on GNOME**; the one outstanding item is a full pass on the real
target — see **3f (phone)**.

```sh
tail -f /tmp/stoandl.log | grep -E "connect\(\) starting|connected and services resolved|link dropped|StartNotify|Broken-bond|Host bond lost|Starting BLE scan|Discovering|Re-pairing|Pebble blocked"
```

### 3a. Normal reconnect — VERIFIED (GNOME)

Drop the link and bring the watch back: power-cycle it, walk out of range, toggle
its airplane mode, or `bluetoothctl disconnect <MAC>`.

- **Expected:** it reconnects on its own within a second or two of the watch
  being reachable — `connect() starting` → `connected and services resolved` →
  `StartNotify on PPoG`; a test notification reaches the watch.
- Repeat 5–10× (airplane toggles are easiest). Must NOT see
  `Already connecting (this is a bug)`.
- Note: for an in-range `bluetoothctl disconnect`, builds before 2026-09-29 only
  logged `connected and services resolved` ≥5 s after `connect() starting`
  (the connector noticed the link at the end of its retry wait). The line now
  carries the time (`(N ms after connect())`); see 5.32h1.

### 3b. No competing discovery (the real "won't reconnect" cause) — VERIFIED (GNOME)

A second process running Bluetooth discovery monopolizes the controller's one LE
scanner and blocks the watch's reconnect — the cause of the long ConnectTimeout
saga.

```sh
bluetoothctl show | grep Discovering    # 'yes' while a BT settings panel is open
```

- Open a desktop Bluetooth settings/pairing panel → `Discovering: yes` → the
  watch can't reconnect. Within ~1 min stoandl warns and sends a **"Pebble blocked
  by a Bluetooth scan"** notification.
- Close it → `Discovering: no` → the watch reconnects within a second.

### 3c. Service restart — VERIFIED (GNOME)

`systemctl --user restart stoandl` with the watch in range.

- **Expected:** reconnects in ~5–10 s (`connect() starting` → `connected and
  services resolved`), no churn. (Not ~60 s — that was the 0x3e-flap re-arm bug,
  fixed.)

### 3d. No process restart while away — VERIFIED (GNOME)

Leave the watch away for **20+ min** with host Bluetooth **on**.

- **Expected:** the daemon stays up (there is no `exitProcess` watchdog), BlueZ
  holds the standing intent at ~zero cost, and it reconnects when the watch
  returns.

  ```sh
  systemctl --user status stoandl    # "Active: … since" unchanged; never restarted
  grep -iE "wedged|exiting for systemd" /tmp/stoandl.log   # none
  ```

### 3e. Unpaired-on-watch recovery — VERIFIED (GNOME, except the action button)

Forget the host in the **watch's** Bluetooth settings (a one-sided bond: the host
still holds it, the watch doesn't).

- **Expected:** within ~25 s stoandl detects the churn (BlueZ re-establishing a
  dead link every few seconds — `Broken-bond detector …`) and sends a **"Pebble
  won't stay connected"** notification with a **Re-pair** button.
- Tap **Re-pair** (with the watch in pairing mode) → it re-pairs. Or run
  `stoandl watch repair <name>` (substring, e.g. `stoandl watch repair B349`).
- `stoandl watch list` shows known watches + state. `stoandl watch pair` must NOT disturb a
  second watch that's merely out of range (multi-watch safety).
- ⚠️ **Still to verify:** the **Re-pair action button** depends on the
  notification server supporting actions — confirmed on GNOME, **unverified on
  Plasma Mobile**.

### 3f. Pairing removed on the host — VERIFIED (GNOME, except the action button)

The inverse of 3e: remove the pairing **on the host** while the watch still holds
its side — BlueZ then has no bond, so the watch can never reconnect without a
fresh pair.

```sh
bluetoothctl remove <MAC>     # external bond loss; the watch is NOT touched
```

> The *clean* way to forget a watch is `stoandl watch unpair` (removes it from both
> BlueZ and stoandl's DB). This test is the messy case where an *external*
> removal leaves stoandl's DB and the watch out of sync.

- **Expected:** the connect loop fails (`failed to connect … FailedToConnect`,
  `isBonded check failed …`); within ~15 s stoandl logs `Host bond lost for
  <name> …`, sends a **"Pebble pairing removed"** notification (with a **Pair**
  button), and **forgets** the watch — which stops the retry loop. The radio then
  goes quiet (no scan storm — see 3g).
- **Recover:** unpair the host on the **watch** too, then tap **Pair** (or run
  `stoandl watch pair`) → it re-pairs and reconnects; data flows.
- Must **not** fire for a healthy watch merely out of range (its bond is intact →
  `isBonded` stays true), nor transiently during `systemctl restart bluetooth`
  (BlueZ reloads bonds within the grace).
- ⚠️ **Changed since this was verified:** d4aae65 made the host-bond-lost path fire
  only when BlueZ has a device object for the watch *with* `Paired: no`.
  `bluetoothctl remove` deletes the object, so there is no alert until BlueZ sees
  the watch again. Run 5.32c6 instead, which covers that.

### 3g. Idle radio is quiet (scan-gate) — VERIFIED (GNOME)

The discovery scan runs **only while a pairing window is open** — a bonded watch
reconnects via BlueZ auto-connect with no app scan, so scanning is needed only to
discover an *unbonded* watch during pairing.

- With **no watch connected and no pairing window** (idle, just-unpaired, or a
  just-forgotten watch from 3f), the log shows **no** repeating `Starting BLE
  scan` and a `btmon` capture stays quiet — not a flood of advertising reports.
- `stoandl watch pair` / the **Pair** button still kicks discovery within ~1 s of
  opening the window (`Starting BLE scan` → `pebble match count 0 -> 1`).
- Sanity: this must not break 3a — a healthy watch still reconnects after
  out-of-range/airplane **without** any `Starting BLE scan` (BlueZ does it).

### 3h. Full pass on the phone (Plasma Mobile)  ⚠️ STILL TO TEST

The whole of section 3 has only been exercised on a GNOME desktop. The real
deployment target is the phone, so re-run **3a–3g there**:

- Reconnect after airplane/out-of-range (3a) and after `restart` (3c).
- Confirm there's **no competing discovery** on the phone in normal use
  (`bluetoothctl show | grep Discovering` → `no`); if Plasma Mobile keeps a
  scanner running, that's the same collision (3b) and needs handling there.
- Confirm the **action buttons** render and `ActionInvoked` fires — both the
  Re-pair (3e) and the Pair (3f) buttons.
- Confirm the idle radio stays quiet (3g) and `stoandl watch pair` still discovers.
- Notifications, weather, and PKJS still flow after a phone-side reconnect.

---

## 4. Weather sync

Set at least one location in `~/.config/stoandl/stoandl.conf`, e.g.
`weather.locations = Berlin:52.52:13.405`, and restart the daemon.

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 4.1 | Startup | restart with a location set | Log: `Weather sync started: 1 manual location(s) …`. With nothing set: `Weather sync disabled (no weather.locations, no source, weather.gps off)`. |
| 4.2 | On-connect sync | connect the watch | Log: `Watch connected — refreshing weather` then `Weather updated: 1/1 location(s) populated`. The Weather app on the watch shows the current temp / today's high-low. |
| 4.3 | Force sync | `stoandl weather` | Prints `Weather synced (1 location(s) updated)`; watch Weather app refreshes. |
| 4.4 | Units follow the watch ⚠️ UNVERIFIED | `stoandl health profile set units imperial`, then (no restart) watch the log | Log: `Watch units changed — refreshing weather`, then `Weather updated: … (°F)`. The watch shows °F, and on fw ≥ 4.37 its weather warnings match the reading (no "Below freezing" on a warm day). `units metric` switches back to °C. |
| 4.4b | Fresh watch agrees ⚠️ UNVERIFIED | a watch never given a health profile, weather on, `health profile set units` never run | Weather comes in °C, and the watch's Health app shows km (stoandl wrote its metric default to the watch when weather started). |
| 4.4c | Leftover key ⚠️ UNVERIFIED | leave `weather.units = imperial` in stoandl.conf, restart | The daemon starts normally and logs `weather.units is no longer read …`; the unit still follows `health profile`. |
| 4.4d | A units change on the watch sticks ⚠️ UNVERIFIED | weather on, host units metric. Watch disconnected: on the watch, Settings → Health → Units → Miles. Then restart the daemon (or `stoandl daemon set weather.interval 45`), then reconnect the watch | The watch keeps Miles; after the reconnect `stoandl health profile` shows `units imperial` and weather refreshes in °F. The log shows no `Watch units: none stored yet …` line (it appears only on a host that never stored units). |
| 4.5 | Not enabled | unset all weather config, restart, `stoandl weather` | Non-zero exit; stderr `Weather sync not enabled (set weather.locations in stoandl.conf)`. |
| 4.6 | Transient failure | disconnect network, `stoandl weather` | Log warns the fetch failed; the watch keeps its last-known weather (not blanked). |
| 4.7 | Multiple locations | `weather.locations = Berlin:52.52:13.405, London:51.5074:-0.1278` | `Weather updated: 2/2 …`; both locations available in the watch Weather app. |

### 4b. Weather timeline pins

Pins are on by default whenever weather is enabled (`weather.pins = true`).

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 4.20 | Pins appear | one location set, `stoandl weather`, open the watch timeline (future) | Log: `Weather pins updated: 6 pin(s) across 3 day(s)`. Timeline shows a **Sunrise** and a **Sunset** pin for today/tomorrow/+2 (firmware may only surface the next ~2–3 days). Each pin shows high/low + a weather icon. |
| 4.21 | Day/night split | open a Sunrise vs Sunset pin | Sunrise pin uses the daytime condition/icon; Sunset pin the overnight one (they can differ, e.g. sunny day → clear night). |
| 4.22 | Primary priority | `weather.locations = Munich:48.137:11.575, Mühldorf:48.25:12.52`, `stoandl weather` | Only **one** set of 6 pins, for Munich (first entry). Opening a pin lists Mühldorf's temps in the detail view. No duplicate Mühldorf pins. |
| 4.23 | GPS wins | `weather.gps = true` + a fixed location, get a fix, `stoandl weather` | Pins follow the GPS current location (primary); the fixed location appears in the detail view. |
| 4.24 | Toggle off | `weather.pins = false`, restart, `stoandl weather` | Log: `Weather pins cleared`; the weather pins disappear from the timeline. The Weather app still updates. |
| 4.25 | Stale clear | remove a location so its day has no data | That day's pins are deleted (not left stale); `delete` is issued for the empty slot. |

### 4a. DE / command location import

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 4.8 | Command source | `weather.location_source = command`, `weather.location_command = echo "Munich:48.137:11.575"`, restart, `stoandl weather` | Log: `weather.location_command produced 1 location(s)`; Munich appears in the watch Weather app. |
| 4.9 | Merge with manual | also set `weather.locations = Berlin:52.52:13.405` | Both Berlin and Munich sync; duplicates by name are dropped. |
| 4.10 | GNOME source | (GNOME/Phosh only) set a city in GNOME Weather, `weather.location_source = gnome`, restart | Log: `Imported N location(s) from org.gnome.…`; that city syncs. If parsing fails, the raw value is worth capturing — paste `gsettings get org.gnome.Weather locations`. |
| 4.11 | Bad command | `weather.location_command = false` | Log warns the command exited non-zero; manual locations still sync; no crash. |

### 4b. GPS current location (GeoClue2)

Needs a device with a working GeoClue fix (modem GPS / Wi-Fi). Set `weather.gps = true` and add the
allow-list entry to `/etc/geoclue/geoclue.conf` (see configuration.md). Confirm GeoClue works first
with `/usr/libexec/geoclue-2.0/demos/where-am-i` (or `where-am-i` from the `geoclue-demo-agent` pkg).

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 4.12 | GPS enabled | restart with `weather.gps = true` | Log: `GeoClue client started …` and `Weather sync started: … + GPS current location`. |
| 4.13 | Fix + sync | wait for a fix, then `stoandl weather` | Watch Weather app lists the current location **first** (current-location marker), labelled `weather.gps_name` (default "Current location"). No Nominatim call in the log. |
| 4.14 | Reverse geocode | set `weather.reverse_geocode = true`, restart, `stoandl weather` | The current-location entry is now labelled with the nearest place name (e.g. "Munich"); a Nominatim request appears. |
| 4.15 | No fix yet | `stoandl weather` before a fix | Log: `GPS enabled but no fix yet — keeping last-known current location`; fixed locations still update; the watch isn't blanked. |
| 4.16 | Not allow-listed | remove the `[stoandl]` block, restart | Log warns GeoClue init failed with the geoclue.conf hint; fixed `weather.locations` still sync. |
| 4.17 | GPS only | `weather.gps = true`, no `weather.locations` | Weather sync still starts; once a fix lands the watch shows the current location alone. |
| 4.17a | Sticky position | `weather.gps = true`, phone at rest for a day | After the first sync of a run, `Weather pins: 6 pin(s) across 3 day(s), 0 changed` except when the forecast itself changes or the day rolls over (was 6 changed on nearly every sync: the CITY fix jitters); with `weather.reverse_geocode` one Nominatim request per run. A `GeoClue: no neighborhood fix within 10s, using the best one: ±25000 m` changes neither the pins nor the name. Moving more than 5 km changes the pins on the next sync. Offline: `WeatherPositionTest`. |
| 4.17b | Retry keeps the position | `weather.gps = true`, a position from an earlier sync, then mobile data and Wi-Fi off across a sync (its own GeoClue lookup may fail) | `Weather incomplete — retrying in 30s`, then 1m, 5m, 15m, then the interval; the retries log no `GeoClue client started` / `no neighborhood fix within 10s`. With `weather.reverse_geocode`, a failed Nominatim lookup logs `— keeping "<town>"` and the pins keep the name. |

### 4c. City search (`stoandl weather search`)  ⚠️ UNVERIFIED (needs network; 4.18f a watch)

Offline: `WeatherPlacesTest`, `WeatherSearchArgsTest`. Start with `weather.place_search` at its default (off).

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 4.18a | Off by default | `stoandl weather search Berlin` | `Place search is off: it sends the name to Open-Meteo's geocoder. Turn on weather.place_search`, exit 1. No `geocoding-api.open-meteo.com` connection (`ss -tnp` / the log). |
| 4.18b | Weather off | `stoandl daemon set weather.place_search true`, `stoandl sync disable weather`, search again | `Weather sync is off (weather.enabled)`; no request. `stoandl sync enable weather` afterwards. |
| 4.18c | Search | `stoandl weather search Frankfurt` | A numbered list, most populous first: `1  Frankfurt am Main, Hesse, Germany  (50.1155, 8.6842)`, then Frankfurt (Oder) …, and the `--add <n>` hint. |
| 4.18d | Add | `stoandl weather search Frankfurt --add 2` | `Added Frankfurt (Oder) (…)`; `stoandl daemon get weather.locations` ends with that entry; the log shows weather re-applied (no restart). |
| 4.18e | Replace, label | `stoandl weather search Berlin --add --as Home`, then `stoandl weather search Paris --add --as home` | First `Added Home …`, then `Updated home …`: one entry named `home` at Paris's coordinates, the others unchanged and in order. |
| 4.18f | On the watch | after 4.18d, `stoandl weather` | The watch's Weather app lists the new place. |
| 4.18g | No match / offline | `stoandl weather search Xqzzyv`; then with the network down, `stoandl weather search Berlin` | `No place called "…" found (or Open-Meteo couldn't be reached)`, exit 1, within ~8 s. |
| 4.18h | GUI | Settings → Daemon configuration → Weather: with *Find locations by name* off, the *Find a location* card says search is off; turn it on, type `Lyon`, press Enter, **Add** on the first result | A toast `Added Lyon (…)`; the *Locations* row shows the entry. Leaving the field without Enter sends nothing. |

---

## 5. Phone calls & telephony  ✅ Signed off by daily use (2026-12-16)

> The telephony path is written but **not yet tested against a real modem**. Only the watch-side
> `fakecall` path is confirmed. Expect rough edges; capture `/tmp/stoandl.log` for anything that
> misbehaves. The whole stack hangs off **ModemManager on the system bus** — confirm it's there first:
>
> ```sh
> mmcli -L                              # lists modem(s); none → 5b–5d can't run, only 5a applies
> tail -f /tmp/stoandl.log | grep -iE "ModemManager|call|fakecall|missed"
> ```
>
> At startup expect `ModemManager call monitor started` then `ModemManager call monitor: connected to
> system bus`. With **no modem** you still get those lines — calls just never surface. With **no system
> bus** the monitor loop logs `ModemManager monitor error … reconnecting` every ~5 s but the daemon keeps
> running. The `Failed to start ModemManager call monitor (telephony notifications disabled)` warning is
> the hard-failure path (the monitor couldn't even launch). See 5.13.

### 5a. fakecall path (no phone or SIM needed)

Drives the watch call screen via a synthetic call, so the watch-side UI and Answer/Decline round-trip
can be exercised without telephony.

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 5.1 | Ring | `stoandl fakecall ring "Jane Doe" "+15551234567"` | Prints `Ringing watch: Jane Doe <+15551234567>`. Watch shows the **native call screen** with the name/number. Log: `[fakecall] ringing: …`. |
| 5.2 | Answer on watch | press the watch's **Answer** button | Call screen switches to an **active** call (timer runs). Log: `[fakecall] watch answered … → active call`. |
| 5.3 | Decline on watch | ring again, press **Decline** | Call screen dismisses. Log: `[fakecall] watch declined/ended ringing call`. |
| 5.4 | Remote hangup | `stoandl fakecall ring …`, then `stoandl fakecall end` | Prints `Call ended`; the watch call screen clears. Log: `[fakecall] remote ended call`. |
| 5.5 | Ring with defaults | `stoandl fakecall ring` | Uses `Test Caller` / `+15551234567`; watch rings. |
| 5.6 | No watch connected | disconnect watch, `stoandl fakecall ring` | Non-zero exit; `Not ringing: no watch connected, or it has a call`. |

### 5b. Real incoming/outgoing calls (needs a modem + SIM)

Place a real call **to** the phone, and one **from** it. Watch what the watch shows and whether its
buttons drive the modem. Log lines: `ModemManager: CallAdded …`, `StateChanged … old→new`,
`Call <id>: state=… name=… number=…`.

| # | Test | Step | Expected |
|---|------|------|----------|
| 5.7 | Incoming ring | call the phone from another number | Watch shows the native call screen with the caller's number (or name — see 5c). Log: `StateChanged … →3` (RINGING_IN). |
| 5.8 | Answer from watch | press **Answer** | The **phone call actually connects**. Log: `[call] watch answered → ModemManager Accept(…)`, then `StateChanged … →4` (ACTIVE). |
| 5.9 | Hang up from watch | during an active call, press the watch's end/Decline | The **phone call ends**. Log: `[call] hangup → ModemManager Hangup(…)`. |
| 5.10 | Decline from watch | incoming call, press **Decline** | The call is rejected on the phone. |
| 5.11 | Outgoing call | dial out from the phone's dialer | The log follows the call (`StateChanged …→1/2` then `→4`), but the watch shows nothing: PebbleOS drops an outgoing call's packet and ignores the start of a call that never rang on it (4.48.3 source; an earlier version of this row expected a call screen). |
| 5.12 | Restart mid-call | during an active call, `systemctl --user restart stoandl` | After restart the in-progress call is picked up (log: `ModemManager: existing call …`) and shown on the watch — confirms `scanExisting`. |
| 5.13 | No modem | a device with no modem (`mmcli -L` → none), restart stoandl | Monitor still starts (`connected to system bus`); no calls ever surface; notifications/weather unaffected. Stopping the **system bus** instead yields repeated `ModemManager monitor error … reconnecting`, daemon still up. |

### 5c. Caller-ID & notification filtering

Caller-ID resolves from vCard files (`contacts.vcard_paths`), falling back to the dialer's own
notification title. Configure at least one `.vcf` with a known number first (see configuration.md).

| # | Test | Step | Expected |
|---|------|------|----------|
| 5.14 | vCard name | call from a number stored in a configured `.vcf` | Watch call screen shows the **contact name**, not the bare number. Number matching is digits-only by suffix (so `+49…` matches a stored `0…`). |
| 5.15 | Dialer-title fallback | call from a number **not** in any vCard, while the DE dialer raises its own incoming-call notification | Watch shows the dialer's title as the name (best-effort). |
| 5.16 | Dialer notification suppressed | with `call.dialer_apps = spacebar, calls`, observe the watch during a call | The dialer's **redundant** call notification does **not** reach the watch (the native call screen replaces it). Log: `Suppressed dialer notification from …`. |
| 5.17 | Per-app mute (drop) | `stoandl notif mute <app>`, trigger that app's notification | It's dropped host-side. Log: `Muted notification from … (always)`. (See §5.18 for the full per-app suite.) |

### 5d. Missed calls

Unanswered **incoming** calls become timeline pins (via libpebble3's `MissedCallSyncer`, fed by the
call monitor's in-memory log).

| # | Test | Step | Expected |
|---|------|------|----------|
| 5.18 | Missed incoming | call the phone and **don't** answer; let it ring out (or decline it) | A **missed-call timeline pin** appears on the watch with the caller number/name. |
| 5.19 | Answered ≠ missed | call and **answer**, then hang up | **No** missed-call pin (answered calls aren't missed). |
| 5.20 | Outgoing ≠ missed | dial out, then end | **No** missed-call pin (only unanswered *incoming* count). |

---

## 5.5 Watch settings (advanced prefs)  ✅ Signed off by daily use (2026-12-16)

Drives the watch's settings BlobDB (quick-launch, ambient-light threshold, backlight, etc.).

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 5.21 | List | `stoandl settings` | Aligned table of settings (SETTING/NAME/CURRENT/ALLOWED); `*` marks debug ones. Works even with no watch connected (shows defaults). |
| 5.22 | Filter | `stoandl settings light` | Only rows whose id/name contains "light". |
| 5.23 | Set number | `stoandl settings set lightAmbientThreshold 200` | `Set lightAmbientThreshold = 200 …`; `stoandl settings light` shows current=200; watch behaviour changes. |
| 5.24 | Range check | `stoandl settings set lightAmbientThreshold 99999` | Non-zero exit; `lightAmbientThreshold must be 1..4096 …`. |
| 5.25 | Set bool | `stoandl settings set clock24h true` | Clock switches to 24h on the watch. |
| 5.26 | Quick launch by name | `stoandl settings set qlUp "Music"` | Holding Up on the watch launches Music. `off` clears it. Bad name → `no single app matching …`. |
| 5.5q | Quick launch system actions | `stoandl settings ql`; `settings set qlUp "Backlight"`, then `quiet-time`, `Airplane Mode`, `Timeline Past`; the GUI's Watch settings → Quick launch | `qlBack` lists `Quiet Time` and `qlSingleClickDown` `Timeline Future` (current and default), not UUIDs. Holding Up toggles the backlight, then Quiet Time, airplane mode, and opens past timeline. The GUI dropdown offers Off, the six actions, then the apps, and selects the current one. **Record:** whether `Motion Backlight` toggles motion backlight on a fw 4.39+ watch. |
| 5.5r | Quick launch Toggle Touch | Time 2 or Round 2 on fw ≥ 4.39: `stoandl settings ql`; `settings set qlUp "Toggle Touch"`; hold Up. Then with a watch without touch (Time Steel, Pebble 2 Duo) connected: `settings ql`, `settings set qlUp "Toggle Touch"`; pin `watch.qlSingleClickUp = Toggle Touch`, reconnect; hold Up (still set to Toggle Touch from the touch watch). With no watch connected: `settings set qlUp toggle-touch` | Touch watch: `Toggle Touch` is in ALLOWED; holding Up asks "Turn Off Touch?" and toggles the touchscreen. Watch without touch: ALLOWED leaves it out; `set` fails with `Toggle Touch is for touch watches only; the connected watch (…) doesn't have it`; log `Not applying watch pref qlSingleClickUp: …` once; with `STOANDL_LOG=DEBUG` `Not sending watch pref qlUp: … lacks the action …`; holding Up runs the button's previous action, no reboot. No watch: `ok:… (syncs to the watch on next connect; touch watches only)`, and the GUI's Quick launch rows say "Toggle Touch: touch watches only." |
| 5.5s | Quick launch Nothing and Unassigned ⚠️ UNVERIFIED | fw ≥ 4.38: `stoandl settings set qlUp Nothing`, hold Up; `settings set qlUp off`, hold Up; `settings set qlSingleClickUp off`, tap Up; look at the wrist's Settings → Quick Launch and the GUI's Watch settings each time | Nothing: holding Up does nothing, the wrist and the GUI say Nothing. `off`: holding Up opens the watch's Quick Launch setup, the wrist and the GUI say Unassigned. Tap Up: nothing happens. |
| 5.5s2 | Quick launch Nothing on old firmware ⚠️ UNVERIFIED | a watch on fw ≤ 4.37 (Time Steel): `stoandl settings ql`; `settings set qlUp Nothing`; pin `watch.qlUp = Nothing`, reconnect; hold Up | Nothing isn't offered, `set` answers `Nothing needs PebbleOS 4.38 or later, …`, the pin is skipped and the button keeps what it had. |
| 5.27 | Enum by name | `stoandl settings set systemTextSize Larger` (fw ≥ 4.39; on older fw use `menuScrollVibeBehavior`) | Text size changes; a bad value lists the allowed names. |
| 5.28 | Config applied on connect | put `watch.clock24h = true` in stoandl.conf, restart, reconnect | Log: `Applied watch pref clock24h = true`; watch shows 24h. |
| 5.29 | Config is authoritative | with `watch.clock24h = true` set, change it on the watch, reconnect | Reverts to 24h (config wins). |
| 5.30 | Unknown id | `stoandl settings set nope 1` | `Unknown watch pref 'nope' …`, non-zero. |
| 5.30b | Split text size | on a fw ≥ 4.39 watch: `stoandl settings set systemTextSize Larger`, then `settings set notifTextSize Smaller`; then the GUI's watch settings | Menus get larger and notifications smaller, independently; `notifTextSize SameAsSystem` makes notifications follow the menu size. Both rows say they need PebbleOS 4.39 (Display & backlight, Notifications). A size picked on the watch reads back here (Extra Large shows as Larger). |

---

## 5.6 Music / now-playing control  ✅ Verified on hardware (now-playing display + play/pause/next/prev/volume from the watch)

Bridges desktop media players (MPRIS over the session bus) to the watch's native **Music** app:
now-playing display plus play/pause, next/previous and volume from the watch. On by default; set
`music.enabled = false` to disable.

> **Why this needs `OSType.Android`:** the Pebble firmware gates its music handling on the phone's OS
> type (iOS → AMS; Android → the legacy `MUSIC_CONTROL` endpoint libpebble3 drives). The JVM default
> `OSType.Unknown` makes the firmware never engage music — the Music app launches but stays blank, never
> sends `GetCurrentTrack`, and ignores its buttons (the watch PPoG-acks our packets but discards them).
> `PebbleIntegration` overrides `PlatformFlags` to `OSType.Android` to fix this. Root-caused 2026-06-12
> by diffing a btmon snoop of stoandl against a working Android `btsnoop_hci.log` — the only wire
> difference was `platformFlags` (`0x00000002` Android vs `0x00000000` Unknown). If music ever goes
> blank/dead again, that handshake byte is the first thing to check.

**Test driver:** any MPRIS player works — `mpv some.mp3`, VLC, Spotify, a browser playing audio, or
drive one with `playerctl play-pause` / `metadata`. Open the **Music** app on the watch to see it.

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 5.31 | Now-playing shows | start playback in a desktop player, then open the **Music** app on the watch | Watch shows the track title / artist (and album). Log: `MPRIS music monitor: connected to session bus` then `MPRIS player added: <name>`. |
| 5.32 | Live track change | skip to the next track in the desktop player | The watch updates to the new title/artist within ~1–2 s (no watch button press needed). |
| 5.33 | Play / pause from watch | press the watch's play/pause | Desktop playback toggles. Log: `MPRIS playPause → org.mpris.MediaPlayer2.<player>`. |
| 5.34 | Next / previous from watch | press next / previous on the watch | Desktop player skips track. Log: `MPRIS next → …` / `MPRIS previous → …`. |
| 5.35 | Volume from watch (default = system) | press volume up / down on the watch | The **master/output** volume changes (default `music.volume = system`). Startup log names the backend: `Music volume: system via wpctl` (or `pactl`/`amixer`). Per press: `system volume up (wpctl)`. Works regardless of which player is active. |
| 5.36 | Target follows the active player | play in player A, then start playing in player B | The watch follows whichever is actively **Playing** (B). Pause B while A still plays → the watch switches back to A. |
| 5.37 | Player quits | close the desktop player | Watch now-playing clears. Log: `MPRIS player removed: …`. |
| 5.38 | Reconnect survives | stop, then restart the desktop player | Watch picks the player back up (the monitor re-enumerates / catches `NameOwnerChanged`). |
| 5.39 | `playerctld` not duplicated | run `playerctld` alongside a real player | Only the real player drives the watch; `playerctld` (a proxy) is skipped — no duplicate now-playing. |
| 5.40 | Disabled | set `music.enabled = false`, restart | Log: `Music control disabled (music.enabled=false)`. The watch Music app shows nothing from the desktop; no `MPRIS …` log lines. |
| 5.41 | Player volume mode | set `music.volume = player`, restart, press volume | The **active player's** volume changes if it implements MPRIS `Volume` (mpv/VLC/Spotify); log `MPRIS volume up → NN% (…)`. A player without it → debug `… exposes no Volume property`, no crash. |
| 5.42 | Custom volume command | set `music.volume_up_command` / `music.volume_down_command` (e.g. `pactl set-sink-volume @DEFAULT_SINK@ +5%`), restart, press volume | Log: `Music volume: system (custom command)` then `system volume up (custom command)`; the command runs. |
| 5.43 | No backend found | `music.volume = system` on a host with no `wpctl`/`pactl`/`amixer` (and no override) | Log warns `music.volume=system but none of wpctl / pactl / amixer found on PATH — falling back to per-player volume`; volume buttons then act on the player. |

---

## 5.7 Calendar sync  ✅ Verified on hardware (local .ics + CalDAV incl. auto-discovery, pins, reminders, enable/disable, deletion) — ⚠️ iCal-URL feeds (5.58) and local DE-discovery (5.60) still to test

Syncs desktop calendar **events** to the watch **timeline** as native calendar pins (title, time,
location, recurring marker). libpebble3's `PhoneCalendarSyncer` does the pin work; stoandl supplies
events via the Linux `SystemCalendar` reader (local `.ics`, discovery, iCal feed URLs, CalDAV). Off
until a `calendar.*` source is set. **5.7a needs no watch or daemon** — do it first.

```sh
tail -f /tmp/stoandl.log | grep -iE "Calendar sync|PhoneCalendarSyncer|Got .* calendars from device|REPORT|iCal feed"
```

### Setup — a test calendar

Generate one with dates relative to *today* (GNU `date`), so every event lands in the sync window:

```sh
cat > /tmp/stoandl-test.ics <<EOF
BEGIN:VCALENDAR
VERSION:2.0
PRODID:-//stoandl//test//EN
X-WR-CALNAME:stoandl test
BEGIN:VEVENT
UID:t-timed
DTSTAMP:20200101T000000Z
DTSTART:$(date -u -d '+35 minutes' +%Y%m%dT%H%M%SZ)
DTEND:$(date -u -d '+65 minutes' +%Y%m%dT%H%M%SZ)
SUMMARY:Dentist
LOCATION:123 Main St
BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT30M
DESCRIPTION:Reminder
END:VALARM
END:VEVENT
BEGIN:VEVENT
UID:t-allday
DTSTAMP:20200101T000000Z
DTSTART;VALUE=DATE:$(date -u -d 'today' +%Y%m%d)
DTEND;VALUE=DATE:$(date -u -d 'tomorrow' +%Y%m%d)
SUMMARY:Public holiday
END:VEVENT
BEGIN:VEVENT
UID:t-weekly
DTSTAMP:20200101T000000Z
DTSTART:$(date -u -d 'today 09:00' +%Y%m%dT%H%M%SZ)
DTEND:$(date -u -d 'today 09:30' +%Y%m%dT%H%M%SZ)
RRULE:FREQ=WEEKLY
EXDATE:$(date -u -d 'today +7 days 09:00' +%Y%m%dT%H%M%SZ)
SUMMARY:Weekly standup
END:VEVENT
BEGIN:VEVENT
UID:t-daily
DTSTAMP:20200101T000000Z
DTSTART:$(date -u -d 'tomorrow 20:00' +%Y%m%dT%H%M%SZ)
DTEND:$(date -u -d 'tomorrow 20:15' +%Y%m%dT%H%M%SZ)
RRULE:FREQ=DAILY;COUNT=3
SUMMARY:Medication
END:VEVENT
END:VCALENDAR
EOF
```

(busybox `date` on the phone doesn't do relative strings — generate this on the dev box, or dump one
of your real `.ics` files instead.)

This fixture is tuned for two on-watch checks: **Dentist** starts **+35 min** from generation with a
−30 min alarm, so its **reminder fires ~5 min after you create the file**; and **Public holiday** is an
**all-day event for today**, so it should appear right away (well inside the watch's ~2–3-day timeline view).

### 5.7a Offline parser (no watch/daemon — verifies recurrence, EXDATE, all-day, timezone, reminders)

`stoandl calendar dump <file|url>` expands events into the window (yesterday → +30 d) and prints them.
(Before install, use `java -jar build/libs/stoandl-*-all.jar calendar dump <file>`.)

```sh
stoandl calendar dump /tmp/stoandl-test.ics
```

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 5.44 | Generated fixture | `stoandl calendar dump /tmp/stoandl-test.ics` | **9 occurrence(s)**: Dentist ×1 (today, ~now+35 min, `@123 Main St  reminders: 30m`), Public holiday ×1 (today, `(all-day)`), Weekly standup ×4 (`recurring`), Medication ×3 (`recurring`). One line each, sorted by start. |
| 5.44r | Reminders parsed | (same output) | The Dentist line shows `reminders: 30m` (its `-PT30M` VALARM). Multiple VALARMs list each (e.g. `1440m,10m`); a `RELATED=END` alarm on a 1 h event shows `-45m`; an absolute trigger shows the minutes before start. |
| 5.45 | EXDATE honoured | (same output) | "Weekly standup" appears at today, +14 d, +21 d, +28 d — **the +7-day one is absent** (5 instances would be in-window; EXDATE drops it to 4). |
| 5.46 | Timezone / DST | dump a real `.ics` containing a `DTSTART;TZID=…` event (feeds ship a `VTIMEZONE`) | Time is converted to the host's local zone (e.g. `09:00 America/New_York` → `13:00` on a UTC host); **no `Unsupported unit` warning** in the log. |
| 5.47 | Malformed input | `stoandl calendar dump /etc/hostname` | Logs `Failed to parse iCalendar …`, prints `Parsed OK but 0 occurrences …` — no stack trace, no crash. |
| 5.48 | URL source | `stoandl calendar dump <a published .ics URL>` | Same as a file, fetched over HTTP(S). A bad URL/host warns and yields 0 occurrences. |

### 5.7b On hardware (needs a watch)

Point a source at the fixture and restart:

```ini
calendar.ics_paths = /tmp/stoandl-test.ics
calendar.sync_interval = 30
```

For DEBUG sync logs: `STOANDL_LOG=DEBUG` (see [README](README.md#logging--reporting-bugs)). On the watch, open the
**timeline** by pressing **up** (past) / **down** or select (future) from the watchface.

| # | Test | Command / Step | Expected |
|---|------|----------------|----------|
| 5.49 | Startup gate | restart with a source set, then with none | Log: `Calendar sync enabled (timeline pins; refresh every 30m …)`; with nothing set: `Calendar sync disabled (set calendar.ics_paths / discover / ical_urls / caldav …)`. |
| 5.50 | Pins appear | connect the watch | The watch's **future timeline** shows the fixture events as calendar pins (title, time, location). DEBUG log: `Got N calendars from device … New Pin: <uuid> … Synced … calendars to DB`. |
| 5.51 | List | `stoandl calendar list` | One row per calendar: `id  name  enabled`. (`stoandl-test` for the fixture.) |
| 5.52 | Disable / enable | `stoandl calendar disable <id\|name>` then `stoandl calendar enable <id\|name>` | Disabling drops that calendar's pins on the next sync (DEBUG: `Deleting pin …`); enabling brings them back. Persists across restarts. |
| 5.53 | Force sync | `stoandl calendar sync` | Prints `Calendar re-sync requested`; pins refresh within ~5 s. |
| 5.54 | Live `.ics` change | add/edit an event in `/tmp/stoandl-test.ics` (e.g. re-run the generator) | A re-sync fires within seconds with no restart (filesystem watch); the new/changed pin appears. |
| 5.55 | Event removed | delete an event from the source, wait for a sync | Its pin is removed from the watch (DEBUG: `Deleting pin … no longer exists in calendar`). |
| 5.56 | All-day & recurring | (from the fixture) | The all-day "Public holiday" (today) shows right away — confirms all-day pins render; each "Medication"/"Weekly standup" instance is its own pin at the right time. |
| 5.56a | All-day on its own date | host and watch in a zone east of UTC (e.g. Europe/Berlin); add an all-day event for tomorrow with two VALARMs, `TRIGGER:-PT15H` and `TRIGGER;VALUE=DATE-TIME:<tomorrow>T070000Z`; `stoandl calendar sync` | The pin sits on tomorrow's date in the timeline, not today's. The first reminder fires at 09:00 today, the second tomorrow at 07:00Z in local time (09:00 CEST, 08:00 CET). Repeat in a zone west of UTC if you can: same dates. |
| 5.57 | Re-sync ≠ duplicate | `stoandl calendar sync` twice | No duplicate pins (backingId is stable); the watch timeline is unchanged. |
| 5.58 | iCal URL ⚠️ _untested_ | set `calendar.ical_urls = <published .ics URL>`, restart | That calendar's events sync; log shows the fetch. Opt-in egress only. |
| 5.59 | CalDAV (single collection) | set `calendar.caldav = <collection-url>\|<user>\|<pass>`, restart | That collection's in-window events sync; log shows a `REPORT`. Opt-in egress. Bad URL/creds warns, syncs nothing (no crash). |
| 5.59d | CalDAV (auto-discover) | set `calendar.caldav = <account/principal-url>\|<user>\|<pass>` (e.g. SOGo `https://host/SOGo/dav/<user>/`), restart | Log: `CalDAV <url>: N calendar(s) [names…]` — the PROPFIND walk found **all** the account's calendars; each shows in `stoandl calendar list` and syncs. Disable any you don't want. |
| 5.60 | Discovery (Plasma Mobile) | on the phone, `calendar.discover = yes` with Calindori in use | Calindori's local `.ics` (`~/.local/share/calindori`) are found and synced with no explicit paths. |
| 5.61 | Reminder fires | (from the fixture — Dentist is +35 min out with a −30 min alarm; `calendarReminders` is on by default) | **~5 min after you generate the fixture**, the watch shows/vibrates a reminder for "Dentist". DEBUG: a `TimelineReminder` is inserted for the pin. |
| 5.61a | Unchanged files aren't parsed again | `STOANDL_LOG=DEBUG`. On the phone first check that a no-op `dav-sync --force` keeps the bytes (`sha256sum ~/.local/share/op6-dav/calendars/*/*.ics` before and after). Then wait for a sync tick, or run `dav-sync --force` with nothing changed on the server; then edit one event in Calindori; then `sudo timedatectl set-timezone <another zone>` and `stoandl calendar sync` (set it back after) | Tick / no-op sync: the sync runs (`syncDeviceCalendarsToDb`) but logs no `Calendar '<name>': N event(s) in window` line; GUI/`stoandl sync` still show a fresh last sync. After the edit: that one calendar logs its line, its pin updates, the others stay silent. After the zone change: every calendar logs its line again (floating times follow the new zone). |
| 5.61b | Date-only UNTIL | add to the fixture a VEVENT with `DTSTART;TZID=Europe/Berlin:<today>T120000`, `DURATION:PT1H`, `RRULE:FREQ=DAILY;UNTIL=<today+2, date only>`; `stoandl calendar dump /tmp/stoandl-test.ics` | Three instances, the last on <today+2> at 12:00 Berlin time; no `Recurrence expansion failed` WARN. |
| 5.61c | Calendar settings sync once | GUI Settings → Calendar: change the To-do list, then toggle Event reminders | To-do list: no calendar sync at all (no `syncDeviceCalendarsToDb` in the DEBUG log). Event reminders: exactly one sync, and the pins' reminders follow. |
| 5.61d | One re-read per dav-sync | OnePlus 6, `calendar.discover = yes`, Calindori's groups with `lockFile=dav-sync.lock`, `STOANDL_LOG=DEBUG`; change one event on the server, then `dav-sync --force` (or unlock the screen after 10 min) | While `~/wakeup/logs/dav-sync.log` shows the sync running: one DEBUG `Calendar files changed while /run/user/<uid>/dav-sync.lock is held` and no `syncDeviceCalendarsToDb`. Within ~6 s of its `sync ok`: exactly one calendar sync (one `Calindori's list` line per run, before: 2–6), and the changed event's pin follows. A Calindori save outside a sync still re-reads within seconds, and so does one to a calendar without a `lockFile` (an `ics_paths` file, a local-only calendar) during a sync. |

### Not covered / known limitations (don't file these as bugs)

- **No RSVP write-back** — accept/decline from the watch isn't wired up.
- **GNOME (EDS) / KDE (Akonadi) online calendars aren't read natively** — reach Google/Nextcloud/MS via `calendar.ical_urls` or `calendar.caldav`.
- **A singly-edited occurrence of a recurring event shows at its original time** (detached `RECURRENCE-ID` overrides are skipped to avoid duplicates).
- CalDAV is **Basic-auth only** (no Digest/OAuth); credentials are plaintext in the config. (Account-URL auto-discovery of all calendars *is* supported.)

---

## 5.8 Datalog capture (PebbleKit DataLogging)  ✅ Verified on hardware

The watch→phone DataLogging protocol (ACK/NACK, session tracking) was already implemented in
libpebble3; the only gap was that frames from **custom** apps (any non-system UUID, any tag) had
nowhere to go. libpebble3 now emits them on `Datalogging.thirdPartyEvents` (the fork adds each
batch's `itemType`) and stoandl's `DatalogStore` appends them as NDJSON:
`~/.config/stoandl/datalog/<uuid>/<tag>.ndjson` (one item per line). Off by default — set
`datalog.enabled = true` and restart. Needs a watchapp that calls `data_logging_create()` /
`data_logging_log()` (e.g. a fitness/sensor logger) — a minimal one for this purpose is in
`testing/datalogtest/` (logs an incrementing uint to tag 42; SELECT forces a flush).

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.70 | Disabled by default | fresh config, `stoandl datalog list` | `No datalog captured yet…`; log shows `Datalog capture disabled (datalog.enabled=false)`. |
| 5.71 | Enable | `datalog.enabled = true`, restart | Log: `Datalog capture enabled → …/datalog`. |
| 5.72 | Capture a session | run a watchapp that logs data; trigger a flush (or reconnect) | A file appears at `~/.config/stoandl/datalog/<app-uuid>/<tag>.ndjson`; log (DEBUG) shows `datalog <uuid> tag=<n> +<N>B type=…`. |
| 5.73 | `list` | `stoandl datalog list` | Aligned table: APP UUID / TAG / LINES / SIZE / UPDATED, one row per captured `(uuid, tag)`. |
| 5.74 | `dump` | `stoandl datalog dump <uuid-substring> [tag]` | Prints the NDJSON. UUID arg is a case-insensitive substring; ambiguous match lists candidates and exits non-zero. |
| 5.75 | `tail` | `stoandl datalog tail <uuid-substring> [tag] -n 5` | Last 5 lines only. |
| 5.76 | Item decode | inspect a dumped line | `type:"UInt"`/`"Int"` lines carry a numeric `value` (little-endian); `"ByteArray"` lines carry base64 `bytes`. Each line also has `session_ts` (watch session-open time) and `rx` (receive time). |
| 5.77 | No daemon needed | stop the daemon, `stoandl datalog list/dump` | Still works — the CLI reads the files directly (like `calendar dump`). |
| 5.78 | Background sync | log data while the app is **not** running, then reconnect | Data still captured — the daemon-level sink doesn't depend on the app's PKJS runtime being alive (the reason option 2/PKJS was rejected). |

**Known limitation:** files are append-only and never rotated — a chatty sensor app can grow them
without bound. Prune manually if needed.

---

## 5.9 Time / timezone sync  ✅ Verified on hardware (5.9a ⚠️ UNVERIFIED: libpebble3's hourly check)

The watch clock is set at connect by libpebble3's negotiator (`SetUTC` = unix time + UTC offset +
timezone name) and on a watch-initiated `GetTimeUtcRequest`. While connected, libpebble3 also checks it
once per awake hour (`SystemService`, since `1feecdf0`; a monotonic timer, so it never wakes a suspended
phone): a `GetTime` with a 10 s timeout, then a `SetUTC` only on ≥ 2 s drift or a changed zone id or
offset (`1117046d`). stoandl adds an immediate re-sync when the **host** timezone changes
mid-connection, via a `org.freedesktop.timedate1` `PropertiesChanged` watcher on the system bus
(`TimedateTimeChanged`, overriding libpebble3's no-op JVM `TimeChanged`), which also invalidates the
JVM's cached default zone that the hourly check reads. No config — always on. Changing the timezone
needs privilege (`timedatectl` uses polkit).

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.80 | Monitor starts | start the daemon | Log (INFO): `Time-change monitor started (org.freedesktop.timedate1 → watch clock re-sync)`. (Absent only if there's no system bus / no timedated — then connect-time sync still works.) |
| 5.81 | Clock correct at connect | connect a watch, check its time | Matches the host wall clock and local offset (this is the negotiator path, always worked). |
| 5.82 | Timezone change re-syncs | with the watch connected, `sudo timedatectl set-timezone America/New_York` (then set it back) | Log (INFO): `timedate1 changed (tz now America/New_York) — re-syncing watch clock` then libpebble's `updateTime`; the watch's displayed time updates to the new offset — **without** disconnecting/reconnecting. (The daemon invalidates the JVM's cached default zone on the change; before that fix the resend carried the stale offset and only a restart picked up the new zone.) On a watchface that shows no seconds the visible change lands at the next minute boundary — the `SetUTC` is sent immediately, the face just redraws per minute. |
| 5.83 | NTP toggle | `sudo timedatectl set-ntp true` (or false) | Same `timedate1 changed` re-sync fires (harmless extra `SetUTC`). |
| 5.84 | No system bus | n/a in normal use | If the system bus is unavailable the monitor logs a DEBUG `unavailable` line and is skipped; connect-time sync is unaffected. |
| 5.9a | Hourly drift check | `STOANDL_LOG=DEBUG`, the watch connected for a few hours with the phone awake; then `sudo timedatectl set-ntp false`, `sudo timedatectl set-time "+5s"` style step (`date -s "$(date -d '+5 seconds')"`), wait for the next hourly check, `set-ntp true` | Once an hour a `SystemService` line `Watch time drift=…, not updating` (drift under 2 s), and no `updateTime`. After the manual step of more than 2 s: `Watch time drift=… zoneUnchanged=true`, then `updateTime` and the watch shows the stepped time; no `SetUTC` from the check otherwise. |

**Known limitation:** timedated does **not** signal a plain DST rollover (the `Timezone` property is
unchanged — only the offset moves) nor a bare `timedatectl set-time` wall-clock step. Those reach the
watch through libpebble3's hourly check (5.9a), so within an awake hour rather than at once, or at the
next reconnect or a watch-initiated time request.

---

## 5.10 Find my watch  ✅ Verified on hardware

`stoandl watch find` rings a misplaced watch by injecting a synthetic incoming call named "Find My
Watch" into the same `currentCall` path the telephony integration uses (`FindWatch` in
`PebbleIntegration`). The watch rings continuously like a real call until a button on the call screen
is pressed (it just clears the call — there is nothing to hold). Host→watch only,
no `.pbw`, no egress, no config — always available while a watch is connected.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.90 | Ring | with a watch connected, run `stoandl watch find` | CLI prints `Ringing watch — press a button on the watch to silence it`. The watch shows a call screen titled **Find My Watch** and vibrates/rings continuously. Log (INFO): `[findwatch] ringing watch (cookie=…)`. |
| 5.91 | Silence | on the watch's call screen, press the button to dismiss it | The ring stops; the call screen dismisses. Log: `[findwatch] watch declined — ring silenced (cookie=…)`. (The Find-My-Watch screen has a single dismiss/Decline button — no Answer — which is expected; pressing it clears the call.) |
| 5.93 | No watch connected | run `stoandl watch find` with no watch | CLI prints `Not ringing: no watch connected, or it has a call` and exits non-zero. Log (WARN): `FindWatch: libPebble not ready`. |

---

## 5.11 Firmware updates  ✅ Verified on hardware — flashed flawlessly (2026-07-01; still the highest-risk op)

Flashes watch firmware over BLE. **(a)** Local sideload of a `.pbz` (`stoandl firmware <file>`); **(b)**
GitHub check/update (`firmware check` / `update`) which downloads the bundle matching the watch's board
from `coredevices/PebbleOS` releases (gated by `firmware.github`, opt-in egress). Both go through
libpebble3's `FirmwareUpdater`, which runs pre-flash safety checks (board/CRC/slot) and **refuses a
mismatched bundle before sending anything**. Pebbles also keep a recovery (PRF) firmware, so a failed
flash drops to recovery rather than bricking — but treat this as the highest-risk feature and test on a
non-critical watch first, on charger, kept in range.

`FirmwareControl` (stoandl) orchestrates; `GithubFirmwareSource` resolves/downloads. The flash itself is
async — the CLI polls `FirmwareStatus` and renders a progress bar.

**Get a bundle for (a):** download `normal_<board>_<version>.pbz` for your watch's board from
<https://github.com/coredevices/PebbleOS/releases> (e.g. `normal_obelix_pvt_…` for a Pebble Time 2).
A bundle for the *wrong* board is the safe way to exercise the safety-check path.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.110 | Wrong-board safety check | `stoandl firmware <a-.pbz-for-another-board>` | Flash is refused; CLI ends with `Firmware update failed: Firmware board does not match watch board: …`. Watch is untouched (no transfer started). |
| 5.111 | Local sideload (same version) | `stoandl firmware <correct .pbz, same version as running>` | Progress bar runs to 100%, then `Done — watch rebooting to apply the firmware.` Watch reboots and comes back on the same version. Log: `FWUpdate-… Firmware update completed, waiting for reboot`. |
| 5.112 | Local sideload (newer/older) | `stoandl firmware <correct .pbz, different version>` | Same as above; watch boots the flashed version (check `stoandl firmware check` or the watch's About screen). An **older** `.pbz` on a dual-slot watch (Core devices) goes through recovery instead: 5.11e. |
| 5.113 | No watch connected | `stoandl firmware <file.pbz>` with no watch | CLI prints `No watch connected` and exits non-zero. |
| 5.114 | GitHub check (disabled) | `stoandl firmware check` with `firmware.github` unset/false | CLI prints the `disabled:` hint about setting `firmware.github = true`. No network call made. |
| 5.115 | GitHub check (enabled) | set `firmware.github = true`, restart daemon, `stoandl firmware check` | Prints `Watch board / Running / Latest on repo` and either `→ Update available (…)` or `→ Up to date.` Classic Pebbles instead print the "no firmware published for board" note. |
| 5.116 | GitHub update | `stoandl firmware update` when an update is available | CLI prints `Updating <board>: <cur> → <latest> (…)`, then `Downloading …`, then the progress bar to `Done — watch rebooting…`. Watch boots the new version. |
| 5.117 | GitHub update (up to date) | `stoandl firmware update` when already current | CLI prints `… is current (latest …)`; nothing is flashed. |
| 5.118 | Interrupted transfer ⚠️ UNVERIFIED since 2026-12-22 | start a flash, then walk the watch out of range mid-transfer | The CLI ends with `The watch disconnected before <version> was installed. …` and exit code 1, not a success; the watch keeps its prior firmware or recovery rather than bricking. Back in range the install goes on by itself: §5.109. |
| 5.119 | Update notification on connect | with `firmware.github = true` and an update available, connect the watch | Within a few seconds the **watch** shows **Firmware update** (Update / Dismiss buttons) **and** a **desktop** notification **Firmware update available** (with an Update button) appears on the phone/laptop — **exactly one on each surface** (the desktop one is tagged `stoandl-desktop` so the passive monitor doesn't bridge it → no double on the watch). Log: `Sent firmware-update notification to watch: <cur> → <new>`. |
| 5.11a | Update button flashes (either surface) | press **Update** on the watch notification **or** on the desktop one | The daemon downloads + flashes (same progress as 5.116). Log: `Watch-triggered firmware update: ok:…` (watch) or `Desktop-triggered firmware update: ok:…` (desktop). |
| 5.11d | No double on the watch | observe the watch when 5.119 fires | The firmware alert appears **once** on the watch (the desktop copy is not bridged), not twice. |
| 5.11b | No re-nag | disconnect/reconnect within a day (same available version) | The notification is **not** re-sent (throttled to once/day; only a *newer* version re-notifies). |
| 5.11e | Downgrade through recovery (dual-slot) ⚠️ UNVERIFIED | on a Core watch (e.g. Time 2), `stoandl firmware <correct .pbz, OLDER than running>` | No transfer from normal firmware: the CLI prints `Downgrade to <version>: rebooting the watch into recovery; it is installed from there once the watch reconnects…` and keeps polling. The watch reboots into PRF, reconnects, and libpebble3 installs the same `.pbz` there once, without another command (since the `de47e36f` bump libpebble3 owns this step; stoandl only reports it). The CLI shows the progress bar and ends with `Done — watch rebooting…`; the watch boots the older version. While it is pending, `stoandl firmware update` and `firmware sideload` answer `busy:A downgrade to <version> is pending: the watch installs it from recovery` (the latest release must not be offered in PRF). If the watch instead comes back on its normal firmware, the CLI (and the GUI's banner) ends at once with `The watch didn't reboot into recovery to install the update` instead of waiting out its timeout. |
| 5.11f | Latest skips backports ⚠️ UNVERIFIED | `firmware.github = true`, `stoandl firmware check` on a Core watch | `Latest available` is the highest PebbleOS release (v4.38.2 or newer), never a backport such as v4.27.3 or v4.30.3, even when GitHub marks the backport latest. |
| 5.11g | Recovery is offered the highest release ⚠️ UNVERIFIED | `stoandl reset recovery`, let it reconnect in PRF, `stoandl firmware check` | `→ Update available` names the same highest release as 5.11f (not a backport); `stoandl firmware update` brings the watch back to normal firmware on that version. |
| 5.11h | Built-in languages note ⚠️ UNVERIFIED | a Core watch on fw < 4.38.0 (< 4.37.0 on a Pebble 2 Duo), `stoandl firmware check`, then the update notification | `check` ends with `Note: this firmware no longer has the built-in German, French, …`, as does `firmware update` before its progress bar; the watch and desktop notifications add "It removes the built-in translations …". The GUI's Update now dialog has the sentence too. On 4.38.x → 4.38.y: no note. After a German watch updates, it shows English until a pack from pebbleos-translations is sideloaded. |
| 5.11i | Download failure surfaces ⚠️ UNVERIFIED | with `firmware.github` on, point `firmware.github_repo` at a repo whose latest release asset 404s (or go offline after `check`), then `stoandl firmware update` | The CLI prints `Firmware update failed: Couldn't download normal_….pbz: HTTP 404` (or the network error) within seconds, not after a 600 s wait; the GUI's watch page shows the failure. A good download logs `Downloaded …` and flashes as before (the SHA-256 check passes silently). |
| 5.11i | A watch in recovery is listed as `recovery` ⚠️ UNVERIFIED | `stoandl reset recovery`, let it reconnect in PRF; `stoandl watch list`; then the GUI's Watch tab and Settings → Debug | `watch list` shows the watch as `recovery` (not `disconnected`). The GUI lists it as "In recovery"; in Settings → Debug, Core dump, Pull watch logs and Flash firmware from file… stay enabled (flashing a `.pbz` from there works), while Analytics heartbeat, Reboot to recovery, Write notification and Factory reset are disabled with a note that the watch is in recovery. |
| 5.11c | Notify off | set `firmware.notify = false`, restart, connect with an update available | No watch notification; `firmware check`/`update` on the CLI still work. Log at startup: `Firmware update notifications off …`. |
| 5.11j | Check cache ⚠️ UNVERIFIED | `firmware.github = true`, Core watch connected: `time stoandl firmware check` twice, then `time stoandl firmware check --refresh` | The first run takes seconds (the GitHub lookup); the second answers the same lines at once (`STOANDL_LOG=DEBUG`: `Firmware check for <board> answered from the cache`); `--refresh` looks again (seconds, or quicker when GitHub answers 304; either way one of the 60/h). On the phone, the first lookup is well under the old 8–9 s (gzip, 10 releases). After a flash to a new version, the next plain `check` looks again. |
| 5.11k | Simultaneous checks share one lookup ⚠️ UNVERIFIED | `stoandl firmware check --refresh & stoandl firmware check --refresh & wait` (or open the GUI twice) | Both print the same result after about one lookup's time, not two (`nethogs` or `ss -tn` show one transfer to api.github.com). |
| 5.11l | Rate limit and offline ⚠️ UNVERIFIED | run `stoandl firmware check --refresh` a few times in a row (DEBUG log `Not modified: …`: revalidated with the ETag, but each still counts against GitHub's unauthenticated 60/h); keep going past about 60 in an hour; then go offline and run `stoandl firmware check --refresh`, then plain `stoandl firmware check` twice | Past the budget GitHub answers 403 (`GitHub API HTTP 403` in the log), but while a good answer under 3 h old is cached the refresh keeps printing it (WARN `Firmware lookup for <board> failed (…); keeping the answer from <n> min ago`) instead of `error:`. Plain `check` answers from the cache throughout. Offline with no good answer cached (restart the daemon first): `error:Couldn't reach GitHub …`; a plain `check` within a minute repeats that error without trying, after a minute it tries again. |

---

## 5.12 Geolocation to watchapps  ⚠️ UNVERIFIED (needs a watch + a location-using watchapp)

Exposes the device's GeoClue2 position to watchapps via libpebble3's `SystemGeolocation` hook: PKJS
companion scripts call the standard `navigator.geolocation` API and location-aware sports/GPS apps use
the same fix. Gated by `geolocation.enabled` (off by default). On JVM this needed a small libpebble3
fork addition — the GraalJS PKJS runtime now routes `_PebbleGeo` through the shared
`GeolocationInterface` (previously a no-op `GraalGeolocationStub`) — plus a stoandl `SystemGeolocation`
override backed by `GeoClueLocationProvider` (the same provider weather uses).

**Prerequisites:**
- `geolocation.enabled = true` in `~/.config/stoandl/stoandl.conf`, daemon restarted.
- GeoClue allow-list entry for `stoandl` in `/etc/geoclue/geoclue.conf` (same one as `weather.gps`; see
  [configuration.md](docs/configuration.md#geolocation)). Confirm GeoClue can get a fix on the host first
  (e.g. `weather.gps = true` shows a current-location weather entry, or use a GeoClue demo agent).
- A watchapp that requests location. Easiest is a tiny PKJS test app — a `pkjs/index.js` that on
  `ready` calls `navigator.geolocation.getCurrentPosition(p => console.log('geo', JSON.stringify(p.coords)), e => console.log('geo err', e.message))`
  — sideloaded with `stoandl apps install <app.pbw>`. A real sports/GPS watchapp also exercises it.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.120 | Disabled (default) | `geolocation.enabled` unset, launch a location-using watchapp | The PKJS callback gets an **error** "Geolocation is disabled — set geolocation.enabled=true in stoandl.conf …" (the `DisabledGeolocation` binding, not libpebble3's "Not supported on Linux" no-op). No GeoClue client is created. |
| 5.121 | getCurrentPosition | with `geolocation.enabled = true`, launch the test app | Log: `GeoClue client started (… desktopId=stoandl)` on first request, then the app's `geo {…}` console line with real `latitude`/`longitude` (and `accuracy`/`altitude` when GeoClue provides them). `GeolocationInterface` debug line `getCurrentPosition(...)`. |
| 5.122 | No fix yet | enable geolocation but with GeoClue unable to fix (e.g. no GPS/Wi-Fi) | Callback gets an **error** "No location fix available"; log notes `GeoClue: no location fix yet`. Does not hang. |
| 5.123 | Not allow-listed | `geolocation.enabled = true` but no `geoclue.conf` entry | Error returned to the app; log warns GeoClue init failed / location unavailable with the allow-list hint. |
| 5.124 | watchPosition / clearWatch | app calls `navigator.geolocation.watchPosition(...)`, later `clearWatch(id)` | Repeated success callbacks at roughly the requested interval; after `clearWatch` they stop. |
| 5.125 | Real GPS watchapp | install a sports/GPS-style watchapp, start an activity | The watchapp shows/uses live coordinates from the watch (no phone-app GUI needed). |

---

## 5.13 Language packs  ✅ Verified on hardware

Installs a firmware language pack (`.pbl`) onto the watch, changing its notification/UI language and
loading the fonts a script needs. **(a)** `stoandl language list` shows the catalog packs for the
connected watch's board; **(b)** `stoandl language sideload <file.pbl>` installs a local pack (offline);
**(c)** `stoandl language install <locale|name|id>` auto-picks from the catalog and downloads+installs
(gated by `language.download`, opt-in egress). All three go through libpebble3's
`ConnectedPebbleDevice.installLanguagePack(...)` — PutBytes-transfers the file as `lang`, same machinery
as firmware/app sideload. The catalog is the official Core app's manifest bundled as the resource
`language-packs.json`. `LanguageControl` (stoandl) orchestrates; the install is async — the CLI polls
`LanguageStatus` and renders a progress bar.

Boards are matched as the official app does: **Core devices (Pebble 2 Duo / Time 2) use the Diorite
`silk` packs**, classic Pebbles use their own board revision (e.g. a Time Steel → `snowy_s3`). To revert
to English, install the watch's `en_US` pack (or the matching board's English entry).

**Get a pack for (b):** any `.pbl` from the catalog's URLs — e.g. download one from
`https://binaries.rebble.io/lp/…` (run `stoandl language list` to see which apply to your watch).

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.130 | List (watch connected) | `stoandl language list` | A table of packs for the watch's board, system locale first, `[community]` marking GitHub-sourced ones. ~15 rows for a Core device. The currently-installed pack (if any) is marked `*`. |
| 5.131 | List falls back to catalog (no watch / no daemon) | `stoandl language list` with no watch connected (and again with the daemon stopped) | Instead of erroring, prints "No watch connected — showing the full catalog (every board)" then the whole catalog (17 languages, `LOCALE / BOARDS / LANGUAGE`, board counts, `[community]` tags). Works even with the daemon down (offline). |
| 5.132 | Sideload a local pack | `stoandl language sideload <file.pbl>` | Progress bar runs to 100%, then `Done — installed …`. The watch's notifications/menus switch to that language. Log: `installLanguagePack done`. |
| 5.133 | Wrong file type | `stoandl language sideload <something.pbw>` | CLI rejects with "Not a language pack (expected a .pbl)"; nothing sent. |
| 5.134 | No such file | `stoandl language sideload /tmp/nope.pbl` | CLI prints `No such file: …` and exits non-zero. |
| 5.135 | Install (disabled) | `stoandl language install de_DE` with `language.download` unset/false | CLI prints the `disabled:` hint about setting `language.download = true`. No network call. |
| 5.136 | Install by locale | set `language.download = true`, restart, `stoandl language install de_DE` | CLI prints `Installing Deutsch (German) v…`, then `Downloading …`, then the bar to `Done`. Watch UI is German. |
| 5.137 | Install by name | `stoandl language install French` | Resolves to the French pack and installs it (same flow as 5.136). |
| 5.138 | Install — no match | `stoandl language install xx_XX` | CLI prints `No language pack matching 'xx_XX' …` and exits non-zero. Nothing sent. |
| 5.139 | Install — system locale default | `stoandl language install` (no arg) with `LANG=de_DE.UTF-8` | Picks the pack matching the daemon's locale (German here). |
| 5.13a | Installed flag round-trips | after a successful install, `stoandl language list` | The just-installed locale shows `*` **immediately** — stoandl records the installed locale on success (matched by locale, not version). The watch's own `WatchInfo` is a connect-time snapshot that only refreshes on reconnect, so the override bridges the gap. After reconnecting the watch, `list` still shows the right locale (now from the refreshed snapshot). |
| 5.13b | Status while idle | `stoandl language status` after things settle | Prints `Idle (no language-pack install in progress)`. |
| 5.13c | Community pack | `stoandl language install ja_JP` (or `he_IL`) | Downloads from the GitHub URL (not Rebble) and installs; the watch renders the CJK/Hebrew font. |

---

## 5.14 Disconnect logging: reason + no duplicates  ⚠️ UNVERIFIED (needs a watch)

Diagnostics-only change in the libpebble3 fork (`BluezBle.jvm.kt`, `BluezGattConnector`). Two fixes:

1. **Disconnect reason in the log.** The `device reported Connected=false (link dropped)` line now
   carries the BlueZ disconnect reason — `Timeout — out of range` vs `Authentication — auth failure /
   broken bond` (and a few others) — captured from the `org.bluez.Device1.Disconnected(reason, message)`
   signal (BlueZ ≥ 5.83; same signal the broken-bond churn detector keys off). This is the discriminator
   that turns an overnight-log triage from a btmon snoop dig into a single `grep`. On BlueZ < 5.83 the
   suffix is simply absent (no signal).
2. **No more doubled drop lines.** Each `link dropped` used to log twice (≈830 lines for ≈415 real
   drops in the 2026-06-14 overnight log): the per-connection scope was cancelled by the reconnect
   `cleanup()` before the teardown coroutine could close the signal handler, so handlers (and their
   `DBusConnection`s) leaked and all fired on the next drop. Teardown now runs via
   `_disconnected.invokeOnCompletion` on an independent `cleanupScope`, closing both handlers and the
   connection exactly once — also fixing the per-session connection leak.

**How to observe:** tail `/tmp/stoandl.log` (or `stoandl.log`) while forcing disconnects. No watch GUI
needed — just a connected, bonded watch.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.140 | Reason on out-of-range | connect a watch, then walk it out of range until it drops | A **single** `device reported Connected=false (link dropped, reason: Timeout — out of range)` per drop. (Older BlueZ < 5.83: `(link dropped)` with no reason — still single.) |
| 5.141 | Reason on broken bond | with a connected watch, unpair it **on the watch** | Drop line reads `… reason: Authentication — auth failure / broken bond`; the existing "Pebble won't stay connected" churn-detector notification still fires (5.83+). |
| 5.142 | No duplicate lines | over a flappy session (marginal range), `grep -c 'link dropped' stoandl.log` vs distinct timestamps | Each drop logs **once**; no two `link dropped` lines share the same millisecond. |
| 5.143 | No connection leak | run the daemon through many connect/drop cycles, then check open D-Bus connections / fds for the process (`ls /proc/<pid>/fd | wc -l`) | fd count stays roughly flat across cycles (no steady growth from leaked `DBusConnection`s). |

---

## 5.15 Watch screenshots  ✅ Verified on hardware (captures the watch screen to a PNG)

`stoandl screenshot [path]` captures the connected watch's screen to a PNG on the host. libpebble3's
`ScreenshotService` does the protocol work over the SCREENSHOT endpoint — request, reassemble the chunked
transfer, decode the 1-bit (classic) or 8-bit (colour) framebuffer. The fork adds a raw-pixel accessor
(`ConnectedPebble.Screenshot.takeScreenshotPixels()` → ARGB `IntArray`) because the existing
`takeScreenshot()` returns a Compose `ImageBitmap` that is a null stub on the JVM/desktop build. stoandl's
`ScreenshotControl` encodes those pixels to PNG with a tiny `Deflater`-based `PngEncoder` (no `java.awt`/
`ImageIO`, so it works on musl/postmarketOS) and writes the file. Purely local — no network, no egress
opt-in. The capture is a one-shot (~couple of seconds, 5 s watch-side timeout); the D-Bus call blocks on it.

The CLI resolves the target against its own cwd and sends an absolute path (the daemon writes the file and
its cwd is `$HOME`). Default name is `pebble-screenshot-<timestamp>.png` in the caller's cwd; an explicit
file or directory is honoured, and `.png` is appended if missing.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.150 | Default capture | connect a watch, `stoandl screenshot` | Prints `Capturing watch screen…` then `Saved <cwd>/pebble-screenshot-<time>.png (<w>×<h>)`. The PNG opens in an image viewer and shows the watch's current screen, right colours and orientation. Log: `Saved <w>×<h> screenshot → …`. |
| 5.151 | Explicit path | `stoandl screenshot /tmp/watch.png` | Writes exactly `/tmp/watch.png`. |
| 5.152 | Path without extension | `stoandl screenshot /tmp/watch` | Writes `/tmp/watch.png` (`.png` appended). |
| 5.153 | Directory target | `stoandl screenshot /tmp/` | Writes `/tmp/pebble-screenshot-<time>.png`. |
| 5.154 | No watch connected | `stoandl screenshot` with no watch | CLI prints `No watch connected` and exits non-zero; no file written. |
| 5.155 | Colour vs B&W board | run on a colour watch (Basalt/Chalk/Emery) and, if available, a classic 1-bit Pebble | Colour board → full-colour PNG; 1-bit board → crisp black-and-white PNG. Dimensions match the watch (e.g. 144×168, 200×228). |
| 5.156 | Back-to-back captures | run `stoandl screenshot` twice in a row | Both succeed (the `Busy` guard releases between captures); two distinct files. |

---

## 5.16 Watch logs / support bundle  ✅ Verified on hardware

> Evidence: a `stoandl support` run on hardware (no watch connected) produced a valid bundle whose
> `bundle-notes.txt` recorded `watch info/logs unavailable: No watch connected`, included the daemon
> log + version + `stoandl.conf` with the CalDAV password redacted to `***`. So tests 5.164 (resilient,
> watch pieces omitted) and 5.166 (redaction) are confirmed; 5.160–5.163, 5.165 (watch-connected
> paths) remain to run.

`stoandl logs [path]` dumps the watch's firmware logs to a text file; `stoandl support [out.tar.gz]`
packages a full support bundle for sharing with a maintainer. libpebble3 already implements both over the
wire — `CommonConnectedDevice` is `ConnectedPebble.Logs` (`gatherLogs()` streams the firmware log
generations over the LOG_DUMP endpoint) and `ConnectedPebble.CoreDump` (`getCoreDump()` over GET_BYTES),
backed by real common services with **no JVM stub** (unlike the screenshot path), and exposes `WatchInfo`
directly. So this is pure stoandl wiring (`LogsControl` + three D-Bus methods + CLI), no fork change.

The support bundle is **resilient**: it always gathers the host-side pieces it can read directly — the
daemon log (`/tmp/stoandl*.log`) and the **secret-redacted** `stoandl.conf` — even with no daemon or watch,
and folds in the watch's firmware logs + `watch-info.txt` (and, with `--coredump`, a coredump) when a watch
is reachable. Anything missing is recorded in `bundle-notes.txt` inside the archive instead of aborting.
Config secrets (CalDAV passwords, credentials/tokens in URLs) are redacted by `sanitizeConfig`. Purely
local — no network, no egress opt-in.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.160 | Default log dump | connect a watch, `stoandl logs` | Prints `Gathering watch logs…` then `Saved <cwd>/pebble-logs-<time>.txt`. File begins `# Device logs:` with `=== Generation: N ===` blocks and `LEVEL TIMESTAMP file:line> message` lines. |
| 5.161 | Explicit path / ext | `stoandl logs /tmp/w.txt` and `stoandl logs /tmp/w` | First writes exactly `/tmp/w.txt`; second appends `.txt`. A directory target writes `pebble-logs-<time>.txt` inside it. |
| 5.167 | Directory target that doesn't exist yet | `stoandl support /tmp/new_a/` (where `/tmp/new_a` does not exist) | Creates `/tmp/new_a/` and writes `stoandl-support-<time>.tar.gz` **inside** it — not an empty-named `/tmp/new_a/.tar.gz`. Same trailing-`/` handling for `stoandl logs new_a/` and `stoandl screenshot new_a/`. |
| 5.162 | No watch | `stoandl logs` with no watch connected | CLI prints `No watch connected` and exits non-zero; no file written. |
| 5.163 | Support bundle (full) | with a watch connected, `stoandl support` | Prints a checklist (`watch logs: included`, `watch info`/via file, `daemon log: N file(s)`, `config: included …`), then `Wrote <cwd>/stoandl-support-<time>.tar.gz (<size>)`. Extract: contains `watch-logs.txt`, `watch-info.txt`, `daemon-logs/`, `stoandl.conf`, `version.txt`, `bundle-notes.txt`. |
| 5.164 | Support bundle (no daemon) | stop the daemon, `stoandl support` | Still succeeds. `bundle-notes.txt` notes the watch pieces were omitted; the archive still has `daemon-logs/` (if any) + redacted `stoandl.conf` + `version.txt`. |
| 5.165 | Coredump opt-in | `stoandl support --coredump` | If the watch has a coredump, `coredump.bin` is included and notes say `coredump: included`; otherwise `coredump: none on the watch`. Without the flag, no coredump is fetched. |
| 5.166 | Config redaction | put a URL with a secret param (e.g. `calendar.ical_urls = https://example.com/cal.ics?token=abc`) in `stoandl.conf`, `stoandl support`, inspect the bundled `stoandl.conf` | URL userinfo and `?token=`/`?key=` params are `***`; a header comment warns secrets were redacted. Non-secret keys are unchanged. (CalDAV passwords are no longer in config — they're in the keyring/secrets file, never in the bundle; see 5.28j.) |
| 5.167 | Output path forms | `stoandl support /tmp/`, `stoandl support /tmp/b` , `stoandl support /tmp/b.tgz` | Directory → `stoandl-support-<time>.tar.gz` inside it; bare name → `b.tar.gz`; `.tgz`/`.tar.gz` honoured as-is. |

---

## 5.17 Factory reset / reset to recovery  ⚠️ UNVERIFIED (needs a watch — DESTRUCTIVE)

`stoandl reset recovery` reboots the watch into its recovery (PRF) firmware; `stoandl reset factory`
wipes the watch back to out-of-box state. Both ride libpebble3's `ConnectedPebble.Debug`
(`resetIntoPrf()` / `factoryReset()`), which send a single RESET-endpoint packet — no JVM stub, no fork
change, pure stoandl wiring (`DebugControl` + two D-Bus methods + CLI). Fire-and-forget: the call returns
as soon as the packet is queued and the watch drops the BLE link as it reboots/wipes, so there's no
completion ack — confirm the outcome on the watch itself. The factory reset is irreversible, so the CLI
requires a typed `yes` confirmation (skippable with `--yes`/`-y`); the daemon just executes.

> ⚠️ These genuinely reset the watch. `reset factory` erases all apps, settings and the host pairing
> (re-pair afterwards). Run them last in a test session. `reset recovery` is recoverable — reflash a
> normal firmware from PRF with `stoandl firmware …`.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.170 | Reset to recovery | connect a watch, `stoandl reset recovery` | Prints `Recovery reboot sent to <name> — the watch will reboot into PRF`. The watch reboots and comes up in PRF (the recovery firmware screen / red Pebble logo). Reconnect and `stoandl firmware <normal.pbz>` restores it. Log: `Sent reset-into-recovery (PRF) to <name>`. |
| 5.171 | `prf` alias | `stoandl reset prf` | Same as `reset recovery`. |
| 5.172 | Factory reset confirm prompt | `stoandl reset factory`, then type `yes` | Prompts `Factory-reset the watch? … Type 'yes' to confirm:`; on `yes` prints `Factory reset sent to <name> …` and the watch wipes + reboots to out-of-box (needs re-pairing). |
| 5.173 | Factory reset abort | `stoandl reset factory`, then type `no` (or empty/Enter) | Prints `Aborted.`; no packet sent, watch untouched. |
| 5.174 | Factory reset `--yes` | `stoandl reset factory --yes` | No prompt; wipes immediately. (Use with care.) |
| 5.175 | No watch connected | `stoandl reset recovery` / `reset factory --yes` with no watch | CLI prints `No watch connected` and exits non-zero; nothing sent. |
| 5.176 | Bad subcommand | `stoandl reset`, `stoandl reset foo` | Prints `Usage: stoandl reset <factory|recovery> [--yes]` and exits non-zero. |

---

## 5.18 Per-app notification settings  ✅ Verified on hardware

Wires libpebble3's per-app `NotificationAppItem` store (dormant on JVM). Every desktop app that
notifies is lazily tracked, and its mute state is enforced **host-side** in the notification listener
(`DbusNotificationListenerConnection` + `isMutedNow()`) before `sendNotification` — the same enforcement
point Android uses. `stoandl notif` manages the store via `NotificationAppsControl` over the control bus.
With `notification.sync_to_watch` on, the list also syncs to the watch (`JvmHost.syncNotificationApps` →
`PlatformConfig(syncNotificationApps = true)`) and wrist toggles write back via libpebble3's `handleWrite`.

The **host-side** half (tests 5.180–5.187) needs only the daemon — no watch. The **wrist "Mute" action**
and **per-app styling** (5.189–5.191) need a watch but no sync. The opt-in BlobDB push
(`notification.sync_to_watch`, off by default) only feeds a per-app *settings menu* that current
Core/PebbleOS firmware does not have — see 5.192.

**Prerequisite:** daemon running; `notification.per_app = true` (default). Emit desktop notifications
with `notify-send -a "<App>" "<summary>" "<msg>"` — the **`-a`/`--app-name`** flag is what sets the app
name, which is the identity stoandl tracks; the summary/body are unrelated. (Without `-a`, `notify-send`
sends an empty app name, so the app would be tracked as blank, not `<App>`.) Verify drops in the log
(`Muted notification from <app>`) and on the watch.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.180 | Lazy-load | `notify-send -a Element "Element" "hi"`, then `stoandl notif list` | `Element` appears with mute `never` and a recent "last notified"; watch shows the notification. Log: `Tracking new notification app 'Element'`. |
| 5.181 | Mute always | `stoandl notif mute Element`, then `notify-send -a Element "Element" "hi"` | No notification on the watch; `notif list` shows `Element … always`. Log: `Muted notification from Element (always)`. |
| 5.182 | Unmute | `stoandl notif unmute Element`, then `notify-send -a Element "Element" "hi"` | Notification reaches the watch again; `notif list` shows `never`. |
| 5.183 | Weekday/weekend schedule | `stoandl notif mute Slack weekdays`, then `notify-send -a Slack "Slack" "hi"` | On a Mon–Fri the `Slack` notification is dropped; on Sat/Sun it's delivered (and vice-versa for `weekends`). `notif list` shows `weekdays`. |
| 5.184 | Temporary mute | `stoandl notif mute Discord 1h`; `notify-send -a Discord "Discord" "hi"` → dropped; wait past expiry (or use `5s`) → notify again | Dropped while active (`notif list` shows `muted-until …`); delivered again after expiry, with no manual unmute. |
| 5.185 | Mute all / unmute all | `stoandl notif mute-all`, then `unmute-all` | All tracked apps flip to `always`, then back to `never`; `notif list` reflects both. |
| 5.186 | Substring match errors | `stoandl notif mute zzz` (no match); a substring matching ≥2 apps | `notfound:`/`ambiguous:` status; nothing changed. |
| 5.187 | Persistence | mute an app, `systemctl --user restart stoandl`, `stoandl notif list` | Mute state survives the restart (Room store). |
| 5.188 | Style discovery (offline) | `stoandl notif styles` (no daemon needed) | Prints the built-in vibrations (Standard, Double, Pulses, …, the same names the GUI offers), all 64 colours, and the icon list (Notification* set + other timeline icons), without the 13 icons the watch has no small version of (ThumbsUp, ArrowUp, RewardGood, ResultMute, …; §5.100). Names match what `notif style` accepts; values used in 5.191 appear here. |
| 5.189 | Wrist "Mute" action | connect a watch, trigger an app notification, open its action menu on the watch | A **"Mute *app* 1h"** action appears (alongside Dismiss). Selecting it shows "Muted for 1h" on the watch; `stoandl notif list` now shows that app `muted-until <an hour from now>`; the next notification from it is dropped host-side. Log: `Muted '<app>' for 1h from watch action`. No `sync_to_watch` needed. (Was a permanent `always` mute before 2026-11-30, §5.95.) |
| 5.190 | Unmute after wrist-mute | `stoandl notif unmute <app>` (muting from the wrist gives no notification to unmute from) | App delivers again; `notif list` shows `never`. |
| 5.191 | Per-app styling | `stoandl notif style <app> --color Red --icon NotificationElement --vibe double`, then trigger a notification | The notification renders with the red background, the chosen icon, and the double-buzz vibration on the watch. `--color default` etc. resets each; an unknown name (`--vibe pulse`) is refused with `error:` and changes nothing, and so is `--icon ThumbsUp` (`error:Icon 'ThumbsUp' has no small version on the watch …`, §5.100). In the GUI, every Vibration row and Custom icon entry changes the watch card (Bloom, SOS, Calendar…) and stays ticked when the dialog reopens. |
| 5.192 | Settings menu (firmware-absent) | `notification.sync_to_watch = true`, restart, connect a watch | Records DO sync (log `BlobDB - insert: CannedResponses [<app>]`), but **no per-app settings menu exists on this firmware** (Settings → Notifications is global only). The toggle therefore defaults **off**; muting is via the action menu (5.189), which needs no sync. Re-test only against firmware that adds a per-app menu. |
| 5.18a | Vibration test ⚠️ UNVERIFIED | connect a watch; `stoandl notif vibe-test double`, `… vibe-test "ohhh, oh"`, `… vibe-test 100,100,100,100,600`, `… vibe-test default`; then `stoandl notif mute-all` and `notification.forward false` and `vibe-test sos` | Each prints `ok:Buzzing <name> on <watch> …` and the watch shows a "Vibration test" card (body = the name) buzzing that pattern; `default` buzzes the watch's own Settings → Notifications vibration. Mute and `forward false` don't stop it (it skips the pipeline); Quiet Time on the watch silences the buzz. `vibe-test pulse` → `error:Unknown vibration 'pulse' …`. With the watch disconnected → `notready:No watch connected`. Undo the mute and `forward`. |
| 5.18b | Vibration test, old firmware ⚠️ UNVERIFIED | a classic watch on firmware < 4.9.97 (or skip) | `vibe-test double` → `error:<watch> runs firmware 4.x, which buzzes only its own default …`; `vibe-test default` still buzzes. |
| 5.18c | Custom vibrations ⚠️ UNVERIFIED | `stoandl notif vibe-add Work 100,50,100,50,400`; `stoandl notif vibes`; `stoandl notif vibe-test work`; `stoandl notif style <app> --vibe work`, trigger that app; `stoandl notif vibe-add WORK 600`; `stoandl daemon set calendar.reminder_vibe WORK` and a reminder; `stoandl notif vibe-remove work`, trigger the app again | `ok:Added vibration 'Work' (100,50,100,50,400 ms)`; `vibes` lists it under Custom; the test and the app's notification buzz it. Re-adding as `WORK` → `ok:Updated …` (one entry, new spelling); the calendar reminder buzzes it. After remove: `ok:Removed …`, the app buzzes the watch default and `notif list` still shows the name it was set to. Refused with `error:`: `vibe-add Double 100`, `vibe-add 100,50 100`, `vibe-add default 100`, `vibe-add X 0,0`, `vibe-add X` + 65 segments or > 10 s. Survives a daemon restart (libpebble3 database). |
| 5.18d | GUI Test buttons ⚠️ UNVERIFIED | Kirigami: Alerts → an app → its dialog; press **Test** on Default, Double and a custom vibration; then pick a row | Each Test buzzes the watch with that pattern and toasts `Buzzing …` without changing the app's vibration (the tick stays); with no watch the toast says `No watch connected`. A custom vibration added with `vibe-add` appears at the end of the list after reopening the dialog, and picking it sticks. |

---

## 5.19 Developer connection  ✅ Verified on hardware (5.198, 5.19b–5.19d ⚠️ UNVERIFIED: libpebble3 `de47e36f`'s firmware install and resumer, the bind error)

Brings up libpebble3's developer connection (`ConnectedPebble.DevConnection` → `DevConnectionManager`),
which starts a LAN WebSocket server on **port 9000** (`DevConnectionServer`) that relays raw
Pebble-protocol frames to/from the connected watch, installs `.pbw` bundles, and streams PKJS logs —
the bridge the Pebble SDK (`pebble install --phone <ip>`) / CloudPebble's "phone" mode talk to. stoandl
pins `WatchConfig.lanDevConnection=true` so the transport picks the LAN server (not the token-gated
CloudPebble proxy), exposes `DeveloperControl` over three control-bus methods, and the CLI prints the
host LAN address + a security warning.

**Security:** the server binds `0.0.0.0:9000` with **no authentication** — while running, anyone on the
network can install apps and relay protocol traffic to the watch. Off by default; started explicitly
(or via opt-in `developer.autostart`).

**Prerequisite:** daemon running, a connected watch, and the Pebble SDK (`pebble` CLI) on the same LAN.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.193 | Start | connect a watch, `stoandl developer start` | Prints `Developer connection started (port 9000).`, a `pebble install --phone <ip>` hint for each detected LAN address, and the 0.0.0.0/no-auth warning. Daemon log: `Developer connection started (LAN WebSocket server on 0.0.0.0:9000)` and `Starting server for … on port 9000`. |
| 5.194 | Status (active) | `stoandl developer status` | `Developer connection is active (port 9000).` |
| 5.195 | SDK install | from another machine: `pebble install --phone <host-ip>` in a watchapp project | The app installs onto the watch and launches; PKJS `console.log` output streams back to the SDK. (This is the core acceptance test.) |
| 5.196 | Live debug / logs | `pebble logs --phone <host-ip>` while the app runs | App + PKJS logs stream to the terminal. |
| 5.197 | Stop | `stoandl developer stop`, then `stoandl developer status` | `Developer connection stopped.` then `… inactive.`; port 9000 no longer accepts connections. Daemon log: `Developer connection stopped`. |
| 5.198 | Survives reconnect ⚠️ UNVERIFIED | with `developer.autostart=false`: `developer start`, then move the watch out of range and back (or `stoandl watch disconnect` / `connect`) | After the reconnect `developer status` shows `active` with no new start (libpebble3 re-arms it), and `pebble install --phone <host-ip>` works again. After a daemon restart it is `inactive` until `developer start`; with `developer.autostart=true` it is up after the first connect (log: `Developer connection autostart on …`), and a later reconnect logs no second `Developer connection started` (one server, nothing restarted under a connected SDK). |
| 5.199 | No watch | `stoandl developer start` / `status` with no watch connected | Prints `No watch connected` and exits non-zero; no server started. |
| 5.19a | Bad subcommand | `stoandl developer`, `stoandl developer foo` | Prints `Usage: stoandl developer <start | stop | status>` and exits non-zero. |
| 5.19b | Firmware over the SDK ⚠️ UNVERIFIED | a Core watch, `developer start`; from another machine `pebble install --phone <host-ip> normal_emery_v4.x.pbz` (a firmware the watch can take) | The SDK prints its install progress up to the end; the watch reboots into the new version; meanwhile the Watch tab's firmware banner shows the flash and `stoandl firmware sideload` answers busy. |
| 5.19c | Start while running ⚠️ UNVERIFIED | `developer start` twice, a connected `pebble logs --phone <host-ip>` in between | The second start prints the same text; the `pebble logs` session stays connected; the log has one `Starting server for … on port 9000`. |
| 5.19d | Port taken ⚠️ UNVERIFIED | `developer stop`; `nc -l 9000` in another terminal; `developer start`; then `developer status`; GUI: Watch details → Developer connection on. Then stop `nc`, `stoandl watch disconnect` / `watch connect` (or a suspend), and `ss -ltn sport = :9000` | `start` prints `Developer connection failed: <reason, e.g. Address already in use>` and exits 1 (on a cold daemon too: the reply waits for the bind, so the first start after a daemon start can take a second); `status` prints the same and exits 1; the GUI's switch goes back off with "Developer connection failed: …" under it. After the reconnect port 9000 stays closed and `status` reads `inactive` (a failed start is not re-armed). Start again: `active`, the message gone. |

---

## 5.20 Battery level read-out  ✅ Verified on hardware

Surfaces the connected watch's battery level (`ConnectedPebble.Battery.batteryLevel` — the standard BLE
Battery Service `0x180F` / level characteristic `0x2A19` libpebble3 subscribes to). Read-only,
local-only, no config, no egress. Surfaced three ways: the dedicated `stoandl watch battery` command, a trailing
`NN%` on each connected watch's `stoandl watch list` line, and a `Battery:` line in the watch-info block of the
`stoandl support` bundle.

**Prerequisite:** daemon running, a connected watch.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.200 | Dedicated command | connect a watch, `stoandl watch battery` | Prints `<watch name>: NN%`. With no watch connected: `No watch connected` (non-zero exit). |
| 5.201 | List shows level | connect a watch, `stoandl watch list` | The connected watch's line ends with its battery percentage, e.g. `  Pebble Time 2          connected     87%`. |
| 5.202 | Disconnected shows none | `stoandl watch list` with a known-but-disconnected watch | That watch's line shows the state but **no** percentage (battery is only read on a live connection). |
| 5.203 | Reflects a change | let the watch charge/drain (or toggle on the watch), then `stoandl watch list` again | The reported percentage tracks the watch (libpebble3 also pushes level-change notifications, so it updates without a reconnect). |
| 5.204 | Support bundle | `stoandl support`, then inspect the watch-info file in the bundle | Contains a `Battery:  NN%` line (or `—` if unavailable). |

---

## 5.21 Health / activity sync  ✅ Verified on hardware

Pulls the watch's health data (steps/distance/calories/active-minutes, sleep, heart rate incl. resting
HR + HR-zone minutes, and Walk/Run/OpenWorkout sessions) into the host. libpebble3 already ingests the
watch's health datalog frames into the shared `libpebble3.db` (`HealthDataProcessor`, real on the JVM —
no fork change); the gaps were that nothing **requested** the data and nothing **exposed** it. stoandl
now (a) fires `requestHealthData` on each connect (`health.sync`, default on — incremental, so the
first run with an empty DB is a full pull), and (b) `HealthExporter` projects the DB to
`~/.config/stoandl/health/` whenever new data arrives (`health.export`, default on): `daily.ndjson`,
`activities.ndjson`, and opt-in `samples/<date>.ndjson` (`health.export_samples`, default off). The CLI
reads the exported files offline (like `datalog`); `stoandl health sync` pulls fresh data on demand via
the daemon. Units are normalised (metres, kcal, minutes); queries reuse libpebble3's aggregation +
sleep-grouping. Local-only, no egress.

**Prerequisite:** a watch with health/activity tracking (and HR, for heart-rate rows) enabled, worn long
enough to have data; daemon running.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.210 | Sync on connect | start the daemon with a watch in range, watch the log | `Health sync on …`; on connect, libpebble3 logs a health sync request and `healthDataUpdated` fires; `Health export enabled → …/health`. |
| 5.211 | Daily summary | after a sync, `stoandl health` | A table of the last 7 days: `DATE STEPS DIST SLEEP ACTIVE RHR AVGHR`, with plausible values (steps non-zero for an active day; sleep like `7h12m`; HR in a human range). Missing metrics show `-`. |
| 5.212 | Day count arg | `stoandl health 30` | Up to 30 days listed (as available). |
| 5.213 | Daily file | inspect `~/.config/stoandl/health/daily.ndjson` | One JSON object per day, keyed by `date`, sorted ascending; distance in metres, calories in kcal, durations in minutes; re-running a sync upserts (no duplicate dates). |
| 5.214 | Activities | do a tracked walk/run, sync, `stoandl health activities` | The session appears: `WHEN TYPE DUR STEPS DIST KCAL`; also a row in `activities.ndjson` keyed by `start`. |
| 5.215 | On-demand sync | `stoandl health sync` with a watch connected | `Requested health sync from <name>`; the export refreshes (`stoandl health` shows newer data). With no watch: `No watch connected` (non-zero exit). |
| 5.216 | Samples opt-in | set `health.export_samples = true`, restart, sync | `samples/<date>.ndjson` files appear with minute-level `{ts,steps,hr,hr_zone}` rows (steps>0 or hr>0). Off by default → no such files. |
| 5.217 | Toggles off | set `health.sync = false` / `health.export = false`, restart | Log notes each disabled; no health requests on connect / no files written, respectively. |
| 5.218 | Dump | `stoandl health dump daily` / `dump activities` | Prints the raw NDJSON. |
| 5.219d | Session distance in metres | do a tracked walk of known length (e.g. 1 km), sync, `stoandl health activities` | `DIST` shows about the real distance (≈1.0 km), not 1/100 of it; the `activities.ndjson` row has `distance_m` ≈ 1000. Older sessions inside `health.export_days` are corrected by the same export. |
| 5.219 | After the libpebble3 bump (e6b5138e) | do a tracked walk/run after upgrading, sync, compare `stoandl health activities` against the watch's own activity summary | The new session's `KCAL` matches the watch's **active** calories (upstream `90b9caa3` swapped the overlay's active/resting order). Sessions ingested *before* the upgrade keep the swapped value until they leave the `health.export_days` window. On fw 4.38.0/4.38.1, `stoandl health sync` now also parses v14 minute records (earlier syncs dropped them after the ACK). |

---

## 5.22 Bluetooth Classic transport  ✅ Verified on hardware (Pebble Time Steel) — experimental

Connects classic-era Pebbles (Pebble Time / Time Steel) over **Bluetooth Classic** (BR/EDR,
RFCOMM/SPP) — their reliable native transport. The host is the RFCOMM client; reconnect pages the
watch's fixed address (no advertising), so it survives airplane mode. Discovery (BR/EDR inquiry) runs
only while a pairing window is open; a bonded watch reconnects with no scan. Off by default
(`classic.discover`); the BLE path is untouched. See
[docs/devices.md → Bluetooth Classic](docs/devices.md#bluetooth-classic) and
[docs/configuration.md](docs/configuration.md#bluetooth-classic).

```sh
tail -f /tmp/stoandl.log | grep -E "BT Classic|Starting BLE scan|connected and services resolved|link dropped"
```

**Prerequisite:** a classic-era watch (Time / Time Steel); the adapter in dual-mode with **BR/EDR
enabled** (NOT LE-only mode); `classic.discover = true` in `stoandl.conf`; daemon running.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.220 | BR/EDR is enabled | `btmgmt info` (or `bluetoothctl show`) | Current settings include **`br/edr`** (alongside `le`) — the adapter is not LE-only. If it is, Classic can't work: `sudo btmgmt bredr on` (and don't set `ControllerMode = le`). |
| 5.221 | Discover → pair → connect | `classic.discover = true`, restart, `stoandl watch pair`, then confirm the 6-digit code **on the watch** | Log: `BT Classic: discovering (BR/EDR inquiry — pairing window open)` → `Found <name> — pairing...` → `BT Classic: connecting <mac>` → `connected and services resolved`. The CLI shows the same code and asks y/N when stdin is a terminal (it accepts by itself with `--yes` or with nothing to read an answer from); the code matches the watch. `stoandl watch list` shows the watch `connected`. |
| 5.222 | Full protocol over Classic | with it connected: trigger a desktop notification; `stoandl apps`; `stoandl watch battery` | The notification reaches the watch; `apps` lists the locker; `battery` prints a level. Every feature rides the same transport-agnostic protocol — it behaves like a BLE watch. |
| 5.223 | Reconnect after out-of-range | walk out of range / toggle the watch's airplane mode, then bring it back | Reconnects on its own — stoandl pages the fixed MAC, no advertising needed. Log: one out-of-range INFO, then `BT Classic: connecting <mac>` → `connected and services resolved` on return. A test notification arrives. Repeat 3–5×. |
| 5.224 | Standing loop stays quiet | leave it out of range several minutes, then `grep -c "BT Classic" /tmp/stoandl.log` and skim the log | The retry loop is quiet — roughly one "out" + one "back" line per cycle, **not** a per-attempt ERROR storm. No `RealPebbleConnector` ERROR spam, no WatchManager re-spawn churn. |
| 5.225 | Inquiry only while pairing | with **no** pairing window open: `bluetoothctl show \| grep Discovering` (or watch `btmon`) | `Discovering: no` — there is no always-on BR/EDR inquiry. A bonded watch reconnects with no scan; inquiry appears only during the ~2 min after `stoandl watch pair`. |
| 5.226 | BLE-native watch unaffected | have a Pebble Time 2 / Pebble 2 around too; `stoandl watch list` + log | The Time 2 connects over **BLE** as before and is **not** misclassified as Classic (the classic scanner requires a Class-of-Device, which BLE-only devices lack). No regression to the BLE path. |
| 5.227 | `connect <name>` switches the active watch | with two known watches, `stoandl watch connect <other>` | The named watch becomes the connected one (single-watch mode hands over the slot). Exact-then-substring match. Works for BLE and classic watches alike. |
| 5.227a | Switching away from a paging Classic watch is quiet ⚠️ UNVERIFIED | the Classic watch holds the goal but is out of range (airplane mode), so it pages; `stoandl watch connect <BLE watch>`, a few times, some while `STOANDL_LOG=DEBUG` shows `rfcomm connect retry` | The BLE watch connects. No ERROR `failed to connect: Failed(reason=ClassicConnectionFailed)` and no `Already connecting … (this is a bug)`: an attempt cancelled during its page now ends as a cancellation, one ended by `disconnect()` as `NotAnError_DisconnectRequested` at DEBUG (fork `BluezBtClassicConnectorTest`). A BLE watch moved away while arming logs `failed to connect: Failed(reason=NotAnError_DisconnectRequested)` at DEBUG, not ERROR. |
| 5.228 | `unpair <name>` forgets one watch | `stoandl watch unpair <name>` for a classic watch (even while connected) | Only that watch is forgotten — its BlueZ bond removed by MAC; other watches untouched. `stoandl watch unpair` with no name still forgets **all**. `stoandl watch list` reflects the change. |
| 5.229 | Pairing fallback to manual | a dual-mode watch that pairs but won't connect (got an LE bond, not a BR/EDR link key) | Log: `BT Classic: pairing <mac> failed — try btmgmt pair -t bredr <mac> by hand`. Running that, then restarting the daemon, yields a working link. |

**Known limitation:** one watch is connected at a time (`connect` switches the active one); simultaneous
Classic + BLE is not supported. The original Pebble / Steel (APLITE) and Time Round (CHALK) are the same
Classic-only class and expected to work, but are untested.

---

## 5.23 libpebble3 rebase onto coredevices/master + review cleanup  ✅ Signed off by daily use (2026-12-16)

Superseded: the fork has since moved to upstream `ec2156cc`, `de47e36f` and `1117046d` (§5.44, §5.77, §5.97), and the PKJS shims are covered offline by `GraalJsRunnerTest`. Its rows were dropped; `git log -p -- TESTING.md` has them.

## 5.24 Code-review cleanup (dedupe / dead code / stale comments)  ✅ Signed off by daily use (2026-12-16)

Superseded: the code it reviewed has been reworked since and is covered by the later sections. Its rows were dropped; `git log -p -- TESTING.md` has them.

## 5.25 Do Not Disturb ↔ Quiet Time sync  ⚠️ UNVERIFIED (needs a watch + a GNOME or KDE session)

Mirrors the desktop's Do Not Disturb toggle and the watch's **manual** Quiet Time
(`BoolWatchPref.QuietTimeManuallyEnabled` / `dndManuallyEnabled`), which libpebble3 already syncs over the
WatchPrefs BlobDB in both directions (no fork change — `LibPebble.setWatchPref` / `watchPrefs` Flow;
`enableWatchSettingsSync` defaults on and is pinned via the `WatchConfigFlow` override). The host backend
is auto-detected (`detectHostDnd`): **GNOME/Phosh** via the inverted `org.gnome.desktop.notifications
show-banners` GSettings key (read/written with `gsettings`, watched live with `gsettings monitor`), or
**KDE/Plasma** via the freedesktop `Inhibited` property on `org.freedesktop.Notifications`
(`Inhibit()`/`UnInhibit()` to set; gnome-shell lacks the property, which is how the two are told apart).
`DndSync` reconciles both ends through a single shared boolean so pushing one direction doesn't echo back
and ping-pong (the `mode=both` stability check). Off by default (`dnd.sync=off`) — it changes state on the
host **and** the watch. Local-only, no egress.

**Prerequisite:** a connected watch; a GNOME (or Phosh) **or** KDE/Plasma (incl. Plasma Mobile) session;
`dnd.sync` set and the daemon restarted. The watch→host tests assume the on-watch manual Quiet Time toggle
(e.g. the default hold-Back quick-launch `QUIET_TIME_TOGGLE`) propagates back to the phone's WatchPrefs
BlobDB — **the main unknown to confirm on hardware.**

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.250 | Backend detected | set `dnd.sync = both`, restart, watch the log | `DND ↔ Quiet Time sync on (mode=both, host=GNOME)` (or `host=KDE/Plasma`). On a session with neither: `…no host DND backend detected… — disabled`. |
| 5.251 | Host → watch (GNOME) | `mode=to_watch` or `both`; toggle GNOME "Do Not Disturb" on | Log `Host DND → true; updating watch Quiet Time`; the watch's Quiet Time turns on (moon icon; notifications muted/stay on-screen). Toggle off → Quiet Time off. |
| 5.252 | Host → watch (KDE) | same on Plasma (toggle "Do Not Disturb" in the notification applet) | Same as 5.251 via the `Inhibited` property. |
| 5.253 | Startup seed | with host DND **on**, restart the daemon, connect the watch | The watch comes up in Quiet Time without any toggle (host is seeded as source-of-truth and pushed once). |
| 5.254 | Applied while disconnected | `mode=to_watch`, watch **off**; toggle host DND on; then connect the watch | `setWatchPref` persisted the change → Quiet Time is already on when the watch connects (BlobDB sync on connect). |
| 5.255 | Watch → host | `mode=to_host` or `both`; toggle Quiet Time **on the watch** (hold Back, or the QT toggle) | Log `Watch Quiet Time → true; updating host DND`; the host's DND turns on (GNOME banners hidden / KDE applet shows DND). Toggle off on the watch → host DND off. |
| 5.256 | No ping-pong (`both`) | `mode=both`; toggle DND on the host a few times, then on the watch | Each toggle propagates **once** to the other side and settles; the log shows no repeating back-and-forth `Host DND →`/`Watch Quiet Time →` storm. |
| 5.257 | Off by default | unset `dnd.sync` (or `off`), restart | `DND ↔ Quiet Time sync disabled (dnd.sync=off)`; toggling host DND does nothing to the watch and vice-versa. |
| 5.258 | Config conflict warning | set both `dnd.sync = both` **and** `watch.dndManuallyEnabled = true`, restart | A warning that the pinned `watch.*` value will fight DND sync (it's re-applied on every connect). |

**Known limitation:** KDE's `Inhibited` is true whenever *anything* inhibits notifications (e.g. a
screen-recording app), not only the manual DND toggle — so on Plasma a third-party inhibition will also
turn the watch's Quiet Time on while it lasts. The GNOME backend keys on the user-facing DND toggle only.

---

## 5.26 Extensions (companion apps) — Phase 0/1 MVP  ✅ Signed off by daily use (2026-12-16)

The extension system (design: [docs/extensions.md](docs/extensions.md)). **Phase 0** is a
behavior-preserving refactor: the desktop-notification listener and the watch-action handler were
replaced by a single `WatchNotifier` (the push choke point: per-app mute/style + build + send + route)
and a single `WatchActionRouter` (dispatches Dismiss / the "Mute" action / Reply / named actions via a
shared `itemId → NotifRoute` table). The two ad-hoc maps (`itemIdToDbusId`/`itemIdToMutePkg`) collapsed
into that table + a `DesktopNotifOwner`. **Phase 1** adds `ExtensionManager`: user extensions are child
processes spawned from `extensions.enabled` + `extension.<name>.cmd`, speaking newline-delimited
JSON-RPC over stdio (`initialize`, `notify`, `onAction`/`onReply`/`onDismiss`, `onWatchConnected`,
`closeNotification`). No libpebble3 fork change. Bundled example: **find-my-phone** (a watch action that
rings the host). AppMessage/watchapp companions and a `stoandl ext` CLI are NOT in this phase.

**The Phase-0 regression risk is the priority** — the desktop notification path was rewritten, so
verify it still behaves exactly as before.

**Prerequisite:** daemon running, a connected watch; for the extension tests, Python 3 and
`examples/extensions/{stoandl_ext,findphone}.py` copied to `~/.config/stoandl/ext/`.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.260 | Desktop notif still works (Phase 0) | trigger a desktop notification (e.g. `notify-send hi there`) | It appears on the watch with title `hi`, body `there` and the app name `notify-send` as a small line under the title (`notification.app_name = small`, §5.39; it used to be the subtitle); `Notification queued for watch: …` in the log. |
| 5.261 | Dismiss round-trip (Phase 0) | open that notification on the watch → Dismiss | Cleared on the watch AND the desktop notification closes (`Closed D-Bus notification …`); no "unmapped item" warning. |
| 5.262 | Per-app mute still works (Phase 0) | `stoandl notif mute <app>`, trigger again; then the wrist "Mute <app>" action on a fresh one | Muted app is dropped host-side (`Muted notification from …`); the wrist Mute action mutes the app for an hour (`Muted '<app>' for 1h from watch action`). |
| 5.263 | Per-app style still works (Phase 0) | `stoandl notif style <app> icon=… color=… vibe=…`, trigger | The notification shows the configured icon/color/vibe (unchanged from before the refactor). |
| 5.264 | Firmware Update button still works (Phase 0) | with `firmware.notify` on, force an update notification (or recall §5.11) | Its per-item Update handler still fires (per-item overrides take precedence over the router). |
| 5.265 | Extension spawns | configure findphone, restart, watch the log | `Starting 1 extension(s): [findphone]`, `[findphone] spawning: …`, `[findphone] initialized (granted: [notify]; …)`. |
| 5.266 | find-my-phone notification | with the watch connected | A "Find My Phone" notification appears (on connect via `onWatchConnected`, or immediately if already connected). |
| 5.267 | Ring / Stop | choose **Ring phone** on the wrist → then **Stop** | The host starts playing the sound on Ring (`[findphone] ringing with …`) and stops on Stop. The watch shows "Done". |
| 5.268 | Reply round-trip | write a tiny extension that sends `canned_replies=["OK","Later"]`; choose a reply on the watch | `on_reply` fires in the extension with the chosen text; the log shows `Reply attributes: […]` (note which attribute id carried the text — **confirm it's Title (1)**; adjust `responseText` if not). |
| 5.269 | Crash isolation | make the extension exit/throw | The daemon keeps running and the BLE link is unaffected; the supervisor restarts it with backoff (`[findphone] exited …; restarting in …ms`); after 5 rapid failures it quarantines (`quarantined after …`). |
| 5.26a | Capability gate | set `extension.findphone.allow = appmessage:x` (a non-`notify` cap; an *unset* or empty `allow` defaults to `notify`), restart | `notify` is rejected with `not permitted: grant 'notify' …` and nothing reaches the watch. |
| 5.26b | Off by default | remove `extensions.enabled`, restart | `No extensions configured`; no child processes spawned. |

**Hardware unknown to confirm:** which attribute the watch returns the chosen canned/dictated reply
text in (assumed **Title**, 0x01). 5.268 logs the raw attribute ids at debug — verify and adjust
`WatchActionRouter.responseText` if the firmware uses a different attribute.

### 5.26 (Phase 2) — dismiss hygiene + in-memory routes

**Firmware reality (confirmed on v4.x):** PebbleOS presents a notification's action menu **only while
it is the live/incoming notification** — from the notification *history/list* pressing Select does
nothing and the watch emits no `InvokeAction` (verified: 0 action packets from the list view). So
notification actions are inherently a "while it's on screen" affair, and an always-available trigger
(find-my-phone) must be a **watchapp** (Phase 3), not a notification.

Given that, routes are **in-memory** (the route only needs to live as long as the notification is
actionable, which is never across a restart). Dismiss now `markForDeletion`s the notification (instead
of `markNotificationRead`, which re-inserted it with a changed hash → re-sync), so a dismissal sticks.
(Superseded at the `1117046d` merge: a wrist Dismiss marks the item read again, since upstream `02e8cab9` made
`markForDeletion` send real deletions, which would drop it from the watch's history whatever `notifDismissalSync`
says; see 5.97c.)
An extension can pass a stable `replace_id` (find-my-phone's watchapp doesn't need it, but messaging
extensions can) so re-sends replace the same item instead of piling up.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.26c | Live-notification actions | trigger a desktop notification; **while it's on screen** open it → Mute | Mute works (`owner=desktop`). (From the history list, Select does nothing — that's the firmware, not stoandl.) |
| 5.26d | Dismiss sticks (no resync) | dismiss notifications on the watch — "clear all" and hold-select | "Clear all" sticks (no `BlobDB - insert: Notification …` re-insert of a just-dismissed item). _Hold-select may be a watch-local clear that doesn't round-trip (no `InvokeAction`); if so it can still resync — use clear-all._ |

### 5.26 (Phase 3) — watchapp AppMessage companion  ✅ Verified on hardware (find-my-phone: Ring + Stop)

Extensions can now be PebbleKit-style companions to a watchapp UUID: `registerApp` (arms an inbound
`onAppMessage` stream, ACKing each to the watch), `sendAppMessage` (typed-tagged dict → watch),
`launchApp`/`stopApp`, `installPbw`. Bundled example: the **find-my-phone watchapp + companion**, the
[yoxcu/findphone](https://github.com/yoxcu/findphone) boilerplate vendored as the
`examples/extensions/findphone` submodule.

**Prerequisite:** `git submodule update --init`; then `examples/extensions/findphone/package.sh` (needs
the Pebble SDK) → `findphone.tar.gz`; install it (5.26m). No capability config — `extensions.enabled`
is the only knob.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.26h | Watchapp build | `cd examples/extensions/findphone && pebble build` | Builds with the Core SDK (same harness as datalogtest); produces `build/findphone.pbw`. ✅ |
| 5.26i | Register + inbound | start daemon with findphone configured; open the watchapp | `[findphone] registered for AppMessages from de72f1d0-…`. ✅ |
| 5.26j | Ring from watchapp | open **Find My Phone**, press **UP** | Watch shows "Ringing…"; host plays the looping sound (`[findphone] ringing with …`); the watchapp's send is ACKed (no "Send failed"). Press **DOWN** → sound stops. ✅ **Verified.** |
| 5.26k | Capability gate | set `extension.findphone.allow = notify` (no appmessage), restart | `registerApp`/`onAppMessage` rejected (`not permitted: grant 'appmessage:…'`); nothing rings. |
| 5.26l | Typed dict | (a richer app) send mixed `u8`/`i32`/`cstr` from the watch | The companion's `on_app_message` receives the right values; a C `dict_read_uint8` on a value sent as `u8` reads it correctly (no width mismatch). |

### 5.26 (Phase 4) — install & hotplug + config simplification

Extensions now live in `~/.config/stoandl/ext/<name>/` (default entry `<name>.py`, cwd = that dir).
The `stoandl ext` verbs manage them **without a daemon restart**: `install <archive>` (extract →
sideload a bundled `.pbw` → enable → start), `list`, `enable`/`disable`, `restart`, `uninstall`.
`extensions.enabled` is the run-list (the verbs edit only that line in stoandl.conf). The `allow`
capability gate and `confine` sandbox knob were **removed** (no sandbox → they bought nothing); an
explicit `extension.<name>.cmd` still works (and no longer requires the dir, for back-compat).

**Prerequisite:** `python3`, `tar`/`unzip` on PATH; a connected watch for the `.pbw` auto-install. Build
the archive with `examples/extensions/findphone/package.sh`.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.26m | Install archive | `stoandl ext install findphone.tar.gz` (watch connected) | `ok:Installed 'findphone'; installed findphone.pbw on the watch`; `~/.config/stoandl/ext/findphone/` has the files; `extensions.enabled` now contains `findphone`. |
| 5.26n | Hotplug start (no restart) | immediately after install, without restarting the daemon | `[findphone] registered for AppMessages …` in the log; open the watchapp → UP rings. No daemon restart was needed. |
| 5.26o | List | `stoandl ext list` | A row `findphone   installed   enabled   running`. |
| 5.26p | Disable / enable | `stoandl ext disable findphone`; then `stoandl ext enable findphone` | Disable stops the process (`[findphone] stopped`) + drops it from `extensions.enabled`; enable re-adds + restarts it — both live. |
| 5.26q | Restart | `stoandl ext restart findphone` | Process is stopped and respawned (`[findphone] spawning …`). |
| 5.26r | Uninstall | `stoandl ext uninstall findphone` (watch connected) | Stops it, removes from `extensions.enabled`, deletes `ext/findphone/`, **and removes its watchapp from the watch** (reads the bundled .pbw's UUID → `removeApp`): `ok:Uninstalled 'findphone'; removed its watchapp from the watch`. `stoandl ext list` no longer shows it (and not `__pycache__`). |
| 5.26v | `apps` grouping | `stoandl apps`, `stoandl apps launch <q>`, `stoandl apps install <a.pbw>`, `stoandl apps remove <q>` | Same behaviour as the old top-level `apps`/`launch`/`sideload`/`remove` (which still work as aliases). |
| 5.26s | Survives restart | after install, restart the daemon | `findphone` auto-starts (it's in `extensions.enabled`); no re-install needed. |
| 5.26t | Default entry / no config | install an extension whose dir has only `<name>.py` + `stoandl_ext.py` (no `allow`, no `cmd`) | It runs via the default `python3 <name>.py`. The only config is its presence in `extensions.enabled`. |
| 5.26u | Custom cmd / manifest | an extension with `manifest.json` `{"cmd":"node index.js"}` (or `extension.<name>.cmd`) | Spawns with that command instead of the python default. |

### 5.27 — Matrix extension (reply + E2EE)

The `examples/extensions/matrix/` extension (Go, `mautrix-go` + pure-Go `goolm`) surfaces Matrix
messages on the watch and sends canned replies through the user's own account. It logs in as a **second
device**, decrypts E2EE rooms via a **recovery-key bootstrap** (4S open → self-sign device → restore
megolm key backup), filters with the account's **push rules**, and receives via a long-poll `/sync`
behind a pluggable `WakeSource` (UnifiedPush deferred). No fork/protocol change — it rides the existing
`notify`/`onReply`/`onDismiss`/`closeNotification` + `replace_id` + `appName`-mute plumbing.

**Already verified in the sandbox (not hardware):** `CGO_ENABLED=0 -tags goolm` builds a fully **static**
amd64 **and** arm64 binary (`readelf -d` → *no dynamic section*; `ldd` → *not a dynamic executable*);
`go vet` clean; the JSON-RPC handshake emits exactly the manifest on stdout (no frame corruption) and a
clear config error on stderr; and pure-Go `modernc.org/sqlite` runs both mautrix schema migrations
(`go test -tags goolm`).

**Prerequisite:** Go ≥ 1.25 to run `package.sh`; a Matrix account + homeserver; **Secure Backup enabled
in NeoChat** + its recovery key (for E2EE); a connected watch. Config lives in the extension's own
`~/.config/stoandl/ext/matrix/config` file (copy `config.example`); `stoandl.conf` only needs
`extensions.enabled = matrix`.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.27a | Build + install | `cd examples/extensions/matrix && ./package.sh`; `stoandl ext install matrix-<arch>.tar.gz` (no config yet) | `ok:Installed 'matrix' (not started — needs configuration); settings: cp …/ext/matrix/config.example …/ext/matrix/config, edit it, then: stoandl ext restart matrix` (manifest `requiresConfig:true` → daemon doesn't spawn it). `~/.config/stoandl/ext/matrix/` has `stoandl-matrix` + `manifest.json` + `config.example`; `stoandl.conf` gained only `extensions.enabled = matrix`. **A "matrix needs setup" desktop notification is posted** (and bridged to the watch by the passive monitor — not pushed directly). Log: `[matrix] requires configuration but none found — not starting`. The installed `stoandl-matrix` is **executable** (`ls -l …/ext/matrix/stoandl-matrix` → `-rwx…`) — so after configuring (5.27b) it spawns with no `Exec failed, error: 13 (Permission denied)`. |
| 5.27b | Login (2nd device) | `cd ~/.config/stoandl/ext/matrix && cp config.example config`; set `homeserver`/`user_id`/`password_file` (recommended) in `config`; `stoandl ext restart matrix` | Log: `[matrix] logged in` then `Matrix extension ready (notify=pushrules)`. A new device named **stoandl (Pebble)** appears in NeoChat's device list. |
| 5.27c | E2EE bootstrap | with `recovery_key_file` set | Log: `cross-signing bootstrap complete — device is self-signed` and (first run) `restored megolm key backup (history decryptable)`. In NeoChat the new device shows **verified**. |
| 5.27d | Incoming encrypted DM | have someone DM you (or DM yourself from another device) | Watch shows a notification: title = sender, body = decrypted text (image/file → `📷`/`📎`). No "failed to decrypt" in the log once keys settle. |
| 5.27e | Push-rule filter | post a normal line in a large/muted room, then **@-mention** you there | The plain line does **not** buzz the watch; the @-mention **does** (`notify=pushrules` matches what NeoChat would notify on). `notify=all` buzzes for everything; `mentions` for DMs + mentions only. |
| 5.27f | Canned reply round-trip | open the live notification on the watch → **Select → Reply** → pick a canned line | The watch shows **"Sent"** immediately; the message appears in the room **from your account** as an `m.in_reply_to` reply; log: `reply sent`. |
| 5.27g | Reply failure surfaced | (force by killing network mid-reply, if feasible) | A follow-up **"⚠ Reply failed"** notification arrives (the optimistic "Sent" can't be retracted). |
| 5.27h | Dismiss → read | dismiss the notification on the watch | The room is marked read on your account (it clears in NeoChat too); `mark_read_on_dismiss=true`. |
| 5.27i | Read-elsewhere clears wrist | open/read the message in NeoChat | The notification clears off the watch (extension sends `closeNotification` on seeing your own read receipt). |
| 5.27j | Dedup with NeoChat | `stoandl notif mute neochat` (exact app name from `stoandl notif styles`) | Only the `Matrix` (reply-capable) notification buzzes; NeoChat's bridged copy is muted on the watch (its desktop notification is untouched). |
| 5.27k | Restart persistence | restart the daemon | No **new** device appears in NeoChat (the `device_id` + crypto store under `~/.config/stoandl/matrix-ext/` persist); encrypted rooms still decrypt without re-bootstrapping. |
| 5.27l | musl / phone | run the **arm64** binary on the postmarketOS/Plasma-Mobile phone | Starts and operates with no libc/libolm (static); pure-Go SQLite store created under `matrix-ext/`. (The one piece only confirmable on the actual musl target.) |
| 5.27m | Config survives reinstall | with `ext/matrix/config` set, rebuild + `stoandl ext install matrix-<arch>.tar.gz` again | The `config` file is **preserved** (not wiped by the reinstall); the extension comes back up with the same settings. (`config.example` is refreshed from the archive.) |
| 5.27o | Required-config gate is graceful | install matrix with no config, then `stoandl ext list` and check the log | `matrix` shows `installed enabled stopped` — **no crash loop, no quarantine** (the daemon never spawned it); the only log line is the "requires configuration" warning. After 5.27b (config + restart) it shows `running`. |
| 5.27n | Uninstall keeps config (prompt) | `stoandl ext uninstall matrix` → answer **Y** (or just Enter) at "Keep matrix's config? [Y/n]" | Status `…; kept its config (…/ext/matrix/config)`; the dir keeps only `config` (binary/manifest gone); reinstalling restores settings. Answering **n** (or `--delete-config`) removes the whole dir; `--keep-config` keeps it without prompting. (An extension with no `config`, e.g. findphone, isn't prompted — see 5.26r.) |

**Known caveats to expect (not bugs):** replies are **canned-only** (no watch keyboard; `allow_voice` is
a no-op until stoandl wires a real `TranscriptionProvider`). On startup the **first `/sync` is skipped**
(it's pre-existing history); live messages and messages that arrived while the daemon was down both come
through on subsequent syncs. goolm is officially *experimental* — watch the log for decrypt failures; the
recovery key lets you re-bootstrap (delete `matrix-ext/` and restart) if the crypto store ever corrupts.

---

## 5.28 Calendar source management + secure CalDAV credential store  ✅ Signed off by daily use (2026-12-16)

CalDAV passwords no longer live in `stoandl.conf` (plaintext). Sources (CalDAV accounts / iCal feeds /
local `.ics`) are now added/edited/removed at **runtime** (no restart) from the GUI **Settings →
Calendars** or the `stoandl calendar` CLI; a CalDAV account's discovered calendars group under it. The
password goes to the system keyring (`org.freedesktop.secrets`) when one is unlocked, else a 0600
`secrets` file beside the config (excluded from backups). `calendar.caldav` is now `id|url|username`
(password elsewhere) — **old `url|user|password` entries are dropped** (re-add them).

**Prerequisites:** a CalDAV account (e.g. Nextcloud/Radicale) for the live test; a desktop session with
an **unlocked** keyring (gnome-keyring or KWallet's `org.freedesktop.secrets`) to exercise the keyring
path; the GUI built for the GUI rows. The daemon/CLI rows work headless (file fallback).

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.28a | Add CalDAV (keyring) | on a desktop with an unlocked keyring: `stoandl calendar add caldav https://dav.example.com/alice/ alice` → type the password at the no-echo prompt | `Added caldav source (caldav:<token>) — password saved to the system keyring.` `stoandl.conf` gains `calendar.caldav = <token>|https://dav.example.com/alice/|alice` with **no password**. `secret-tool lookup service stoandl ref caldav:<token>` returns the password. No `secrets` file is created (or it doesn't contain this ref). |
| 5.28b | Add CalDAV (file fallback) | on the phone / a session with **no** keyring: same `calendar calendar add caldav …` | `… — keyring unavailable; password saved to the local 0600 secrets file.` `<configDir>/secrets` exists, mode `600` (`stat -c %a`), JSON `{ "caldav:<token>": "<base64>" }`. Log: `System keyring unavailable (…); storing secret caldav:<token> in the local 0600 file`. |
| 5.28c | Live sync, no restart | after 5.28a/b (daemon already running) | Within ~30 s (or `stoandl calendar sync`) `stoandl calendar list` shows the account's calendars, each `id\tname\tenabled\taccountId` with `accountId = caldav:<token>`; pins appear on the watch timeline. **No daemon restart needed** (first source added live). |
| 5.28d | Grouping in the GUI | open **Settings → Calendars** | The CalDAV account is a card header (label + `user · url`) with its discovered calendars as toggles **nested underneath**. iCal/.ics sources show as their own single-calendar cards. Per-calendar toggles enable/disable (and the watch pins follow). |
| 5.28e | Edit keeps password | GUI: tap the account's ✎, change the username, leave **Password blank**, Save (or `stoandl calendar passwd <id>` then re-`list`) | `ok` (CLI/GUI toast shows `kept` when password blank). The URL/username change persists; calendars still sync (the stored password was **not** clobbered). A non-blank password replaces it (toast/CLI says keyring/file). |
| 5.28f | Add iCal feed / .ics | `stoandl calendar add ical https://example.com/cal.ics` and `… add ics ~/cal.ics` (or via the GUI Add dialog) | Each appears as its own source (`ical:<url>` / `ics:<path>`); a single calendar nested under it; `calendar.ical_urls` / `calendar.ics_paths` updated. No credentials prompted. |
| 5.28g | Remove drops secret + pins | `stoandl calendar remove caldav:<token>` (or GUI 🗑 → confirm) | `ok:removed`. The `calendar.caldav` entry is gone; the keyring item / file ref is deleted (`secret-tool lookup …` → not found); the account's calendars and their watch pins disappear within ~5 s. |
| 5.28h | Auto-discover toggle | GUI Calendars page or General settings: flip **Auto-discover local calendars** | Discovered `.ics` calendars appear under a **Discovered & other** group; flipping it off removes them. (`calendar.discover` is the curated config key.) |
| 5.28i | Backup excludes secrets | `stoandl backup /tmp/b.tar.gz`; `tar tzf /tmp/b.tar.gz \| grep secrets` | No `stoandl/secrets` entry in the tarball. After `stoandl restore`, CalDAV passwords are **gone** (re-add) — the keyring is never in a backup either, by design. |
| 5.28j | Support bundle clean | with a CalDAV account configured: `stoandl support`, inspect bundled `stoandl.conf` | `calendar.caldav` shows `id|url|username` (no password to redact); URL `?token=`/userinfo still `***`. No `secrets` file in the bundle. |
| 5.28k | Keyring-locked is graceful | lock the keyring (or stop gnome-keyring) while the daemon runs, then `stoandl calendar sync` | Calendar sync logs a keyring-lookup failure at DEBUG and the account simply fails auth (no crash, no hang); unlocking + re-sync resolves it. The daemon never blocks on an interactive unlock prompt. |
| 5.28l | GUI updates without leaving the page | add a CalDAV account in the GUI and **stay on the Calendars page** | Within a few seconds (CalDAV discovery time) the account's calendars appear nested under it — **no need to navigate away and back**. Driven by the daemon `CalendarsChanged` signal (fires when the sync adds the calendars) with the page's settle-timer as fallback. Removing an account likewise drops its calendars (and clears any stale "Discovered" count) within a few seconds without leaving the page. *(Was the reported bug: the first reload raced the async sync, so it stuck at "no calendars yet" / a stale count until you re-entered the page.)* |

> **Sandbox note:** the daemon compiles clean (`compileKotlin` green). The **GUI** (Qt6/Kirigami) and the
> **live keyring** path can't be exercised in the build sandbox (no Qt runtime / no `org.freedesktop.secrets`),
> so the keyring marshaling (raw dbus-java client) and the QML page are verified on hardware/desktop.

---

## 5.29 Battery insights  ⚠️ UNVERIFIED (needs a watch; Strategy B needs a live heartbeat dump)

Local reimplementation of the official app's cloud "Battery" screen. **Two sources feeding one surface:**
`battery.heartbeat` (**primary**) decodes the watch's hourly analytics `native_heartbeat_record` — state
of charge, real voltage, the firmware's own time-to-empty, and a *measured* charge signal; it also works
over Bluetooth Classic and backfills across disconnects. `battery.history` (**fallback**) logs the BLE
GATT level on change, used only when the heartbeat has no decoded data for a watch. Both local-only
(the official app forwards the same heartbeat blob to its cloud). Zero fork change — the heartbeat is
captured in the `WebServices.uploadAnalyticsHeartbeat` override that used to drop it. See
[docs/battery-insights.md](docs/battery-insights.md).

**The load-bearing unknown is B on real hardware:** the record layouts + offsets are derived from
PebbleOS `analytics.def` at every release tag (6 layouts, 4.10.0 through the current **567 B /
version 3** of fw ≥ 4.33; 4.9.x records were never packed and are not decoded) and unit-tested against that source, but *not* against a live watch. The
decoder is strictly gated (`(size, version)` must be a released layout, + scale/range checks) and
**captures raw on any mismatch**, so a layout mismatch degrades to the GATT fallback rather than
emitting garbage — but confirm it actually decodes.

**Prerequisites:** a connected Pebble on shipping (non-PRF) firmware; leave it connected **≥ ~1 hour** to
receive at least one heartbeat (they're emitted hourly). For the charge tests, a charger.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.29a | Heartbeat arrives + decodes (**B**) | leave the watch connected ~1 h, then `stoandl watch battery heartbeat` | ≥1 record, each a `decoded` line: `<time>  <soc>%  <voltage>V [charging] [tte=…h]`. **No** `UNDECODED` lines. If UNDECODED: grab `stoandl watch battery heartbeat --raw`, note `size`/`version`/`build_id` and the watch's firmware, and add that release's layout with `tools/hb_layouts_from_source.py` (§5.29M). |
| 5.29b | Decoded values are sane | inspect the 5.29a output vs the watch's own battery UI | `soc` ≈ the watch's displayed % (within a few %); `voltage` in ~3.6–4.3 V; the timestamps advance ~hourly. |
| 5.29c | Insights (heartbeat source) | `stoandl watch battery insights` | `<name> — <soc>%`, a `Voltage: … V` line, `Time remaining: ~…h` (from the firmware's `tte`), 24h range, last-charged, charge cycles, and `(source: heartbeat, N samples)`. |
| 5.29d | Charging is *measured* (**B**) | put the watch on the charger, wait for the next heartbeat (~1 h) or trigger one, then `battery insights` | `(charging)` shown; `charge_ms>0` on the heartbeat record (`battery heartbeat`). Unlike the GATT fallback this is measured, not inferred. |
| 5.29e | History / sparkline feed | `stoandl watch battery history --since 48h` | Oldest-first `<time>  <level>%  <source>  <voltage>` rows; heartbeat rows carry a voltage, gatt rows don't. Powers the GUI Battery card via `BatteryHistory`. |
| 5.29f | GATT fallback works (**A**) | with `battery.heartbeat = false` set (`stoandl daemon set battery.heartbeat false`) and a fresh level change, `battery insights` then `history` | Insights/history still work from the GATT level series (`source: gatt`), no voltage, `hoursRemaining` computed (not the firmware estimate). Confirms the feature is never empty even without B. |
| 5.29g | Fallback charging not stuck | on the GATT fallback: charge to 100 %, unplug, wait > 45 min, `battery insights` | `charging` reads **false** after the plateau window (not stuck true) — the review fix: a stale last-rise past `CHARGING_STALE_S` is treated as a plateau, so `hoursRemaining` can estimate again. |
| 5.29h | Live config toggle | `stoandl daemon set battery.heartbeat false` then `true` (and same for `battery.history`); watch the log | Applies **without a restart** (`applyBattery` via reconcile). Log shows the capture enabling/disabling. GUI **Settings** shows both toggles (`GetConfigSchema`). |
| 5.29i | Classic-transport battery (**B only**) | with a classic-era watch (Time / Time Steel) over Bluetooth Classic: `battery insights` after a heartbeat | Works from the **heartbeat** (datalog rides RFCOMM) even though `stoandl watch battery` (GATT 0x180F) is null over Classic — the one case where B is the *only* battery source. |
| 5.29j | Retention prune | leave running past `battery.retention_days` (or set it low, e.g. `1`, and re-run) | Rows older than the window are pruned from both `<configDir>/battery/*.ndjson` and `battery/heartbeat/*.ndjson`; recent rows stay. No torn files under concurrent GUI polling (per-file locks). |
| 5.29k | GUI Battery page | in the GUI, Watch tab → **Battery insights** row | Opens the Battery sub-page: big current %, charging/voltage/time-left hero + gauge, a battery-%-over-time chart with a **24 h / 7 days / 30 days** switcher, and trend tiles (discharge rate, charges·7d, last charged, 24h range). Live-refreshes on `WatchesChanged`. Empty/placeholder state when no data or no watch. |

> **Sandbox note:** the daemon compiles clean (`compileKotlin` green). There is **no BLE/DLS radio in the
> sandbox**, so the whole capture path — and especially whether tag-87 heartbeat frames actually traverse
> stoandl's DLS receive path and decode at the source-derived offsets — is a hardware item. The parser
> offsets, decode gate, insights math, and D-Bus/CLI contract were adversarially code-reviewed (4
> dimensions + per-finding verification); the two low findings (fallback charging staleness, file-write
> races) are fixed. The **GUI** Battery page builds clean (`cmake --build`, qmlcachegen + qmllint) and was
> smoke-tested headless (offscreen) against the mock — it instantiates and renders the chart/tiles with no
> runtime QML errors; only a real display + watch data remains for visual confirmation.

### 5.29L Power pie: mA-weighting + drain-anchoring + HRM-offset check (no soldering)  ⚠️ UNVERIFIED

The "what drew power" pie was reworked (2026-07-16): it no longer shows unweighted subsystem *on-time*
(which read **~86 % Heart rate**, because the always-on HRM is "on" most of the hour). It now weights each
subsystem's on-time by an estimated average current (`MA_*` in `HeartbeatStore.kt`) + a `System` always-on
floor, and **anchors** the result to the firmware's own measured `soc_pct_drop`, so `estDrainPct` is a real
percent of battery (slices sum to the window's measured drop) and `sharePct` is the pie slice. Two things
to confirm on hardware, both **without a serial cable**:
1. **the `hrm@174` decode offset really is the HRM on-time** — a wrong offset would be *masked* by the
   reweight, so this must be checked directly; and
2. **the pie now looks right.**

**Helper (offline, no daemon):** `tools/hb_offset_check.py` re-reads the raw blobs stoandl already
stored (the 523, 527, 567, 579, 575, 569 and 573 B layouts of fw ≥ 4.20 — `hrm@174` in all of them) (`<config>/battery/heartbeat/<serial>.ndjson`, stdlib only) and prints `hrm@174` in ms and as a % of
the hour. Run it on the host where the daemon captures, or copy the `.ndjson` over and point
`STOANDL_HB_DIR` at it. `--scan` adds a u32 neighbour dump to hunt the real offset if @174 is wrong.

**Prerequisites:** offset checks (a–c) work with **any** build that has captured heartbeats (they read the
stored raw blobs) — the daemon must have been connected ≥ ~1 h. Pie checks (d–f) need the **reworked build
installed** (`./install.sh`, or `./install.sh --remote user@host`). Which watch matters: **Pebble Time Steel
(basalt) has NO heart-rate sensor; Pebble Time 2 (emery) has one.**

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.29L-a | HRM offset — no-HRM watch (**strongest**) | with the **Time Steel** (basalt) connected ≥1 h: `python3 tools/hb_offset_check.py` | Every record shows `hrm@174=0ms (0% of hour)`. A **large** hrm@174 on a watch with no HRM ⇒ offset @174 is **WRONG** — the reweight is masking a decode bug; re-derive it (`--scan` shows which offset holds a plausible ms on-time). |
| 5.29L-b | HRM offset — on/off behavioural (emery) | on the **Time 2** (emery): (1) disable continuous/automatic HR (watch Settings → Health, or the app), leave connected ≥1–2 h (or overnight); (2) enable continuous HR, wait ≥1–2 h; (3) `python3 tools/hb_offset_check.py` | `hrm@174` ≈ 0 for the HR-off hours and clearly larger for the HR-on hours. If it **tracks** the setting → @174 is correct and a large Heart-rate slice is *real* draw. If it does **not** move → offset is wrong. |
| 5.29L-c | HRM offset — plausibility / neighbour hunt | `python3 tools/hb_offset_check.py --scan` | `0 ≤ hrm@174 ≤ interval` (~3.6e6 ms). If @174 is implausible, the neighbour scan lists u32-LE values @130–330; the real offset is one holding a sane ms on-time that tracks HR usage (a–b). |
| 5.29L-d | Pie distribution (needs new build) | `stoandl watch battery power --since 24h` | Header `Estimated battery-drain attribution (…, split over ~X% measured drain):`, then per line `<category>  <share>%  ~<abs>%  <bar>`. Categories incl. **System** (usually largest), Display, Bluetooth, CPU, Heart rate, Vibration, Speaker. Heart rate is a plausible slice — **not ~86 %** (unless 5.29L-b proved real continuous HR on the emery). |
| 5.29L-e | Anchoring math holds | inspect the 5.29L-d output | The per-line `~<abs>%` values sum to the header's total measured drain; the `share%` values sum to ~100. GUI Battery page shows the donut + legend + a `≈ N% battery over this window` line. |
| 5.29L-f | Pie tracks real usage | use the backlight heavily (or trigger vibrations) for an hour with the watch connected, wait for the next heartbeat, re-run `stoandl watch battery power --since 2h` | The **Display** (or **Vibration**) share rises for that window vs a quiet hour — confirms the model responds to real activity, not just HRM on-time. |
| 5.29L-g | The `System` floor (calibration, not pass/fail) | With the Time 2 on one firmware release for about four weeks (and its link relaxing, 5.78f): fit floor, backlight and HRM on the discharging hours of its stored records; and `stoandl watch battery power --since 24h` against the official app's breakdown for the same window | On an ordinary worn day `System` is the largest slice (about half or more), on the Time 2 as on any board: the floor is 1 mA everywhere (`MA_SYSTEM`) and includes the idle link. **Record** the fitted floor and backlight: stored records of 4.38 to 4.48 gave 0.56–0.95 mA and hinted at about twice `MA_BACKLIGHT`; change either only if the new fit agrees. Don't pool obelix/asterix records across 4.47 and 4.48 (the low-load SoC is modelled from the gauge's idle current from 4.48.0). |

> **Cable-free vs ground truth:** the `hrm@174` offset (and the whole layout) is firmware-source-derived,
> not hardware-confirmed. Checks **a–c** are the cable-free discriminator and are usually decisive (a
> no-HRM watch reading non-zero HRM = wrong offset, full stop). The firmware console
> (`analytics native metrics_dump` over serial/PULSE — needs a cable) is only needed if a–c are
> inconclusive. `analytics heartbeat` on that same console force-emits a heartbeat immediately (skips the
> ~1 h wait) — it lands on the datalog stoandl already ingests.

### 5.29M Full heartbeat record: the fw ≥ 4.33 layouts (567 to 573 B / v3) and every metric  ⚠️ UNVERIFIED

Firmware 4.33.0 through 4.38.2 sends the heartbeat as **567 B / version 3** (ten metrics appended),
which stoandl had no layout for: the battery block still decoded through the structural fallback, but
the drain bars, the power pie and the notification overlay stayed **empty on every current firmware**.
`HeartbeatLayout.kt` now carries every released packed layout (fw ≥ 4.10.0), derived from PebbleOS `analytics.def` by
`tools/hb_layouts_from_source.py` and checked by `HeartbeatLayoutTest`/`HeartbeatStoreTest` (a
synthetic 567 B record decodes every metric at its source offset; unknown layouts are rejected).
Records captured before the update are kept raw, so they **backfill** on the first read.

The same happened again on fw 4.45.0 (575 B / v3, `sifli_ipc_not_idle_count` removed) and 4.46.0 through
4.47.3 (569 B / v3, `task_cpu_pulse_pct` removed too): both removed a metric from the middle of the record under
version 3, so every activity field behind it moved. They have rows now (`HeartbeatLayoutTest` landmark rows and
a synthetic 569 B record). On a watch on fw ≥ 4.45, re-run M-a, M-c, M-d and M-g with the new build: before it,
the activity views were empty there again, and the history from those weeks should backfill.

And once more on fw 4.48.0 through 4.48.3 (573 B / v3): `ram_used_ms` inserted @413, behind
`flash_spi_erase_bytes`, still version 3, so every field from `ble_adv_short_intvl_time_ms` on moved 4 B
(`connectivity_connected_time_ms` 505 → 509). `tools/hb_layouts_from_source.py` had skipped the 4.48 tags
(the struct moved out of `native.c`); it now finds the struct by content. Re-run M-a, M-c, M-d and M-g, and
M-h, on the Time 2 on 4.48.3 (updated from 4.47.3 straight to 4.48.3, skipping 4.48.0–4.48.2).

**Prerequisites:** a watch on fw ≥ 4.33 (the Time 2 on 4.38.x, or on ≥ 4.45 for the 575/569 B rows, on 4.48.3 for 573 B), connected
≥ ~1 h with `battery.heartbeat` on; the new build installed. For M-f, a watch still on an older release, or old
records on disk.

| # | Test | Command / Steps | Expected |
|---|------|-----------------|----------|
| 5.29M-a | Layout is recognised | `stoandl watch battery heartbeat --all` | Header `(N records, newest decoded in full)`, then **101** `name value` lines on fw 4.33–4.38 (to `touch_gated_touchdown_count`), **104** on fw 4.39–4.44, **103** on fw 4.45, **102** on fw 4.46–4.47 and **103** on fw ≥ 4.48 (each to `touch_driver_awake_time_ms`; no `sifli_ipc_not_idle_count` from 4.45, no `task_cpu_pulse_pct` from 4.46, `ram_used_ms` right after `flash_spi_erase_bytes` from 4.48). **Not** "Layout 567B/v3 (or 579B, 575B, 569B, 573B/v3) is not in the verified table", and no `analytics heartbeat layout … is not in the verified table` INFO line in the daemon log after the restart. fw 4.48.3 ✅ op6 2026-12-15 (Time 2: 573 B/v3 decoded, 103 lines, `ram_used_ms` after `flash_spi_erase_bytes`, no table line). |
| 5.29M-b | Values are sane | inspect 5.29M-a | `fw_version` = the watch's firmware (e.g. `v4.38.2`); `battery_soc_pct` ≈ the watch's own %, `battery_voltage` 3.6–4.3; `battery_soc_pct_min` ≤ `battery_soc_pct`; `battery_temp_c` a plausible wrist temperature (~20–35) or 0; `uptime_s` grows between records; `connectivity_connected_time_ms` ≤ `connectivity_expected_time_ms` ≤ ~3 600 000. Every metric covers one hour and is zeroed after each record: `utc_offset_s` = your UTC offset in seconds only in the record covering a connect or time sync, else 0; `watchface_name`/`watchface_uuid` = the face only in an hour in which a face was (re)launched, else empty. A 0 or empty there is not a layout shift. |
| 5.29M-c | Activity views light up | after ≥ 2 heartbeats, with a few notifications forwarded in between: `stoandl watch battery activity --since 24h` and `stoandl watch battery power --since 24h` | `activity` rows carry non-zero `notif` counts for the hours that had notifications (they used to be all 0 on this firmware); `power` prints a breakdown instead of nothing. GUI Battery page: drain bars, the "What drew power" donut and the notification bands all present. |
| 5.29M-d | History backfills | compare `stoandl watch battery activity --since 7d` right after installing the new build | Hours captured **before** the update (while the layout was unknown) appear too — no gap at the update. |
| 5.29M-e | HRM cross-check in one record | in 5.29M-a, read `settings_health_hrm_enabled` and `hrm_on_time_ms` | HR off (`settings_health_hrm_enabled 0`) ⇒ `hrm_on_time_ms` ≈ 0 in that same record. The cable-free HRM-offset check of §5.29L, without a second watch. |
| 5.29M-f | Older releases still decode | with records from a pre-4.33 firmware on disk (or a watch on one): `stoandl watch battery heartbeat --all --watch <serial>` | The metric count matches that release (e.g. 92 for 527 B / v1 on 4.26–4.31, 91 for 523 B / v2 on 4.32); `battery_soc_pct` is sane — the battery block is read at that layout's own offsets. |
| 5.29M-g | GUI Debug → Heartbeat page | GUI: Settings → Debug → Heartbeat | Header shows size 567 (fw 4.39–4.44: 579, fw 4.45: 575, fw 4.46–4.47: 569, fw ≥ 4.48: 573), version 3, the build-id and firmware, "known"; every metric listed, grouped by name prefix. New v3 prefixes (`unexpected`, `i2c`, `drv`, and `ram` from fw 4.48) show as their own small groups, `ram` headed "RAM". |
| 5.29M-h | fw 4.48: `ram_used_ms` and the Battery page fill | the Time 2 on 4.48.3, connected ≥ 2 h after the update: `stoandl watch battery heartbeat --all`; then the GUI's Battery page over 24 h | The dump lists `ram_used_ms` (≤ ~3 600 000; 0 is right on a Time 2) between `flash_spi_erase_bytes` and `ble_adv_short_intvl_time_ms`, and `connectivity_connected_time_ms` reads close to `connectivity_expected_time_ms` (a 4 B slip shows a ~0 or huge value there). On the Battery page the "What drew power" pie, the drain bars and the Watchfaces card fill for the 4.48 hours, with no gap at the update. |

> **Sandbox note:** `compileKotlin` + `test` green (the two heartbeat test classes: 12 tests; 22 with the
> 573 B row and the power floor). The layouts
> were derived from `/home/vscode/.cache/pebbleos-src` (every release tag's `analytics.def`, no
> `(size, version)` filled differently by two releases). No watch was available, so every row above is
> a hardware item.

---

## 5.30 Switching watches by hand  ⚠️ UNVERIFIED (needs 2 bonded Pebbles)

The wrist follower (`startWristFollower`, `connection.autoswitch`, rows 5.300–5.307 before 2026-10-21) is
**removed**: rotating the connect goal between away watches kept the phone awake (71 rotations a day on the
op6) and rotated off a watch that was still linking. stoandl links one watch at a time, the one holding
libpebble3's persisted `connectGoal`, and only `stoandl watch connect <name>` (GUI: *Connect* on a watch row)
or a pairing moves it. `requestConnection` sets the goal on that watch and clears it on every other one, in
the database too. Off-device: fork `WatchManagerJvmTest` (`requestConnectionMovesThePersistedGoal`,
`goalMovedOffAnArmingWatchConnectsTheOther`), `ManualDisconnectTest` (the bare `watch connect` goal rule, and
no switch during an update or a pairing window).

**Prerequisite:** two bonded Pebbles A and B, A connected. Log at INFO.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.300 | Switch | both in range: `stoandl watch connect <B>` | `Connecting <B>`; log `Connect: handing the connection slot to <B>`; A's link ends within seconds, B connects. `stoandl watch list` shows B connected, A disconnected. |
| 5.301 | Only B reconnects after a restart | after 5.300, `systemctl --user restart stoandl` with both in range | B reconnects; A gets no connect attempt (no `connecting`/`RFCOMM` lines for A). |
| 5.302 | … and after a resume | after 5.300, suspend and resume the phone (or take B out of range and back) | Only B re-links; A stays disconnected, also while B is away. |
| 5.303 | Switch to an away watch | A connected, B powered off: `stoandl watch connect <B>`; then power B on | A disconnects at once and nothing connects until B is on; then B connects. No rotation back to A, no `Auto-switch` lines. |
| 5.304 | Old key | add `connection.autoswitch = true` to stoandl.conf, restart | One WARN `connection.autoswitch is no longer read …`; behaviour as above. |
| 5.305 | Not during an update | flash firmware to A, and while it runs (or within 2 min of its reboot) `stoandl watch connect <B>` | `error:A firmware or language update is running — switch watches when it's done`; A reconnects and confirms the update. |
| 5.306 | Lost goal | unpair the goal-holding watch A (`stoandl watch unpair <A>`) with B known; then `stoandl watch connect` with no name | Nothing connects after the unpair; the bare connect answers `Connecting <B>` and B connects. With Bluetooth off and both known it changes nothing. |
| 5.307 | GUI | Watch page with A connected: *Connect* on B's row; then *Disconnect* (paused) and *Connect* on A's row | As 5.300; the page shows B connected within a second (WatchesChanged). From the pause, the row's Connect resumes with A (as 5.55f). No setting or text mentions following the wrist. |
| 5.308 | Not during a pairing window | A connected: `stoandl watch pair`, and while it searches `stoandl watch connect <B>`; then a bare `stoandl watch connect` | The named one: `error:A pairing window is open — switch watches when it's closed`, A stays. The bare one changes nothing (no `handing it to` line), also while a new watch is connecting. After the window: `watch connect <B>` switches as in 5.300. |
| 5.309 | A declined pairing leaves no stale scan | A connected, B in range and not connected: `stoandl watch pair`, let it time out (or decline); then `stoandl watch connect <B>`, wait a minute | After the window, DEBUG `clearScanResults`. B connects and keeps the link: no `Requesting connection to <A>` line, A gets no connect attempt (before, A's leftover scan result made the auto-connect take the goal back for it). |

**Open question for hardware:** a switch while A is still negotiating (`connecting` with the link up): does
A's half-built session end cleanly, or does it linger as a zombie connection (seen once after the follower
moved the goal mid-negotiation, 2026-10-21 05:27–08:13)?

---

## 6. Multiple concurrent watches  ⚠️ UNVERIFIED (needs 2 Pebbles)

The daemon's connection layer is multi-watch by design (`watches` is a list; scan and auto-connect
iterate all discovered devices; notifications fan out to all connected watches). Whether BlueZ actually
allows two Pebbles as simultaneous GATT clients to the same application is unknown.

**Prerequisite:** two bonded Pebbles and a host with a Bluetooth adapter that accepts two BLE
peripheral connections at once.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 6.1 | Both connect | restart daemon with two bonded Pebbles in range | Log shows two `Watch connected` entries with distinct identifiers. `stoandl apps` (against whichever watch happens to answer first) lists that watch's locker. |
| 6.2 | Notifications fan out | trigger a desktop notification | Log: `Notification queued for watch` once per connected watch; **both** watches show the notification. |
| 6.3 | One disconnects | power off one watch | That watch's disconnect appears in the log; the other stays connected; notifications still reach the remaining watch. |
| 6.4 | Reconnect | power the disconnected watch back on | It reconnects cleanly; both are connected again. |
| 6.5 | `stoandl watch pair` — bonded watch absent (**known limitation**) | one watch bonded but out of range (still armed), run `stoandl watch pair` for a new (unbonded) BLE watch | The absent watch holds libpebble3's connection goal, so it is `ConnectingKnownPebbleDevice`, not merely Known. The BLE pairing scan therefore stays paused, and the CLI prints `BLE scan paused — <absent watch> is connecting (a scan would disturb it).` instead of timing out silently. A classic watch still pairs via the BR/EDR inquiry (`classic.discover`). Workaround for a second BLE watch: `stoandl watch unpair <absent watch>` first. |
| 6.6 | `stoandl watch pair` — watch already connected | one watch actively connected, run `stoandl watch pair` for a second (unbonded) watch | **Known broken**: the early-return guard in `Pair()` exits immediately with `"Watch already connected"`. Fix requires removing that guard and scoping the connected-detector to newly connected devices only. |

## 5.31 Settings parity: the full config schema, alerts.* and live-apply  ✅ Signed off by daily use (2026-12-16)

The GUI Settings page is schema-driven: the daemon advertises `key type label options desc group apply
min max unit placeholder` and the GUI renders whatever it says. This milestone grew the schema
from 23 keys / 2 widget kinds / 5 columns to 45 keys / 5 kinds (`toggle`, `combo`, `text`, `int`,
`list`) / 11 columns, added the `alerts.*` family, added `stoandl daemon` as the CLI half, and fixed
six keys that persisted but did nothing until a restart.

Verified in the sandbox at the milestone (no watch needed): both front-ends report `general loaded 45
keys in 14 groups` under their headless smoke harness against `tools/mock_stoandl.py`; `gradle test`
19/19 and `cargo test` 22/22 pass. The deep-sleep keys (§5.32) joined the schema afterwards and
`weather.units` left it (4.4c), and `notification.app_name` joined it (§5.39): 51 keys in 15 groups, six
of them restart-only. Everything below needs the real daemon.

| # | What | How | Expect |
|---|------|-----|--------|
| 5.31a | Schema renders | GUI → Settings → Daemon configuration | 15 section headers (Deep sleep included); drop-downs for the 5 `combo` keys; spin boxes with units for the 6 `int` keys; text fields with placeholders for the 7 `text` keys; comma lists for the 4 `list` keys. Nothing renders as a bare unlabelled text box. |
| 5.31b | Restart marking | look at `notification.sync_to_watch`, `notification.catch_up_minutes`, `classic.discover`, `datalog.enabled`, `power.sleep_guard`, `power.sleep_guard_max_ms` | Each row says "takes effect after restarting stoandl". No other row does (`power.pause_datalog_screen_off` applies live, see 5.328b). |
| 5.31c | Validation surfaces | set `weather.interval` below its minimum via `stoandl daemon set weather.interval 1`; set `weather.locations` to `Nowhere` | `error:weather.interval must be at least 5`; `error:weather.locations: expected comma-separated Name:lat:lon entries`. `stoandl.conf` unchanged in both cases. |
| 5.31d | Conf-breaking input | `stoandl daemon set weather.gps_name 'Home # 2'` | `error:… cannot contain '#'`. Then confirm `stoandl.conf` still parses (`stoandl daemon get weather.gps_name` returns the old value). |
| 5.31e | CLI ↔ GUI round-trip | `stoandl daemon set music.volume Player`, then open the GUI page | Combo shows Player. Reverse: change it in the GUI, `stoandl daemon get music.volume` agrees. |
| 5.31f | **firmware.\* is now live** | with a watch connected: `stoandl daemon set firmware.github true`, then `stoandl firmware check` **without restarting** | Check runs against GitHub. Before this milestone it returned `disabled:` until a restart — this is the regression to watch. Same shape for `language.download` + `stoandl language install`. |
| 5.31g | **notification.default_mute is now live** | `stoandl daemon set notification.default_mute always`, then trigger a notification from an app that has never notified before | The new app is tracked with mute=always and the notification is dropped. Previously needed a restart. |
| 5.31h | **developer.autostart is now live both ways** | toggle it off while on, then reconnect the watch; toggle it on while off, then reconnect | Off → the LAN server does **not** start on connect (previously it still did). On → it starts on the next connect (previously needed a restart). |
| 5.31i | **calendar.sync_interval is now live** | `stoandl daemon set calendar.sync_interval 5`, wait through one old interval | The next re-sync lands on the new cadence. Up to one old interval of lag is expected and correct. |
| 5.31j | **contacts.vcard_paths / call.dialer_apps are now live** | add a vCard dir, then place a call; add a dialer app name, then have it notify | Caller name resolves / the dialer notification is suppressed, with no restart. |
| 5.31k | `alerts.*` gating | `stoandl daemon set alerts.bluetooth false`, then run `bluetoothctl scan on` from another terminal and leave a watch out of range | **No** "blocked by a Bluetooth scan" desktop popup, but the WARN line is still in `/tmp/stoandl.log`. Re-enable → popup returns. |
| 5.31l | `alerts.enabled` master | set it false, then provoke any pairing alert (e.g. unpair on the watch) | No desktop popup for any `alerts.*` event. Firmware-update alerts are **unaffected** (they follow `firmware.notify`) — confirm that separately if a firmware update is pending. |
| 5.31m | Send test from Alerts | GUI → Alerts → **Send test** | Notification arrives on the watch. Then mute all / pause forwarding and repeat: it must **not** arrive (the test deliberately goes through the same policy path), and the toast reports it. With no watch: "No watch connected". |
| 5.31n | `stoandl daemon list` | run it | Every key grouped by section with its current value; `(restart)` next to exactly the six keys from 5.31b. |
| 5.31p | **Extension config precedence flipped** | with an extension that has both `extension.<name>.<key>` in stoandl.conf and the same key in `<configDir>/ext/<name>/config`, restart the daemon | The **config file** value wins (previously stoandl.conf did), and the log carries `Extension '<name>': extension.<name>.<key> in stoandl.conf is now overridden by …/config`. Then set the key from the GUI and confirm it sticks. `cmd` must still be taken from stoandl.conf when set there. |
| 5.31q | **Pinned watch pref no longer reverts** | put `watch.<id> = <value>` in stoandl.conf, then change that pref from the GUI, then disconnect + reconnect the watch | The GUI value survives the reconnect, and the `watch.<id>` line in stoandl.conf now reads the new value. A pref that is **not** pinned in stoandl.conf must **not** gain a line when changed from the GUI. |
| 5.31r | Calendar interval restarts the countdown | with `calendar.sync_interval = 60`, `stoandl daemon set calendar.sync_interval 5` | The next re-sync comes ~5 min later, not up to 60. Then set an unrelated calendar key and confirm the countdown is **not** reset (StateFlow conflates the unchanged interval). |
| 5.31t | The Sync switch keeps the DND direction | Settings → Daemon configuration: `dnd.sync` = **To watch**. Sync screen: turn DND sync off, then on again. Then restart the daemon with it off and turn it on once more. | After the off/on cycle Settings shows **To watch** again (`stoandl daemon list` → `dnd.sync = To watch`), not Both. After the restart, "on" gives **Both** (the direction is remembered only while the daemon runs). |
| 5.31o | Old-client compatibility | run an **older** GUI build against this daemon | Settings page still renders (it reads the first 5 columns and ignores the rest). This is the version-gating claim — worth one check before shipping. |

---

## 5.32 Phones that deep-sleep (sleep guard, wall-clock sync, discovery warning, on-device fixes)  ✅ Signed off by daily use (2026-12-16)

See [docs/deep-sleep.md](docs/deep-sleep.md). The sleep guard holds a logind **delay** lock
(`systemd-inhibit --who=stoandl --mode=delay … cat` child) and, on `PrepareForSleep(true)`, waits up to
`power.sleep_guard_max_ms` while libpebble3's `WatchLinkActivity` (PPoG backlog, unattempted notification
records, the one other BlobDB transfer in flight) or a notification being built/just queued is pending (not a reconnect handshake — see
`pendingWatchWork()`). Weather/calendar/firmware
checks use the wall clock and re-check on every resume. A pairing window scans whether or not the
display is on (it is an explicit, 2-minute request), but only while the phone is awake: the scan is
stopped at every PrepareForSleep and not restarted until the resume, so keep the phone awake while
pairing with the display off (5.32e). Optional: `power.pause_datalog_screen_off`.

The first on-device test (OnePlus 6, 2026-09-29) found nine problems ("handoff #1–#9" below); their
fixes are tested in 5.32a–5.32h below the main table, one subsection per item.

Off-device already done: a scratch harness (embedded dbus-java bus + fake `systemd-inhibit`) passes lock
at start / instant release when idle / hold until pending clears / retry after refusals / cap + stuck
breaker / re-acquire after external kill / release on stop and on `kill -9` of the JVM; libpebble3
`WatchLinkActivityTest` green.

**Prerequisite:** the daemon on the phone, watch connected; `tail -f /tmp/stoandl.log`; for the suspend
tests a way to suspend with the screen off (`systemctl suspend`, or the phone's own autosuspend). With
`STOANDL_LOG=DEBUG` every suspend/resume is logged. (Builds before 2026-09-29 pinned the
`de.yoxcu.stoandl.power` logger to INFO, so the DEBUG lines 5.321/5.323 expect never appeared; they
now follow `STOANDL_LOG`.)

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.320 | Lock taken | start the daemon; `systemd-inhibit --list` | Log `Sleep guard on: logind delay lock …`; the list shows `stoandl … sleep … delay`. |
| 5.321 | Idle suspend not delayed | nothing pending; `systemctl suspend`, wake it | Suspend proceeds at once; DEBUG `PrepareForSleep: nothing pending (awake N ms)` (the resume before it is that line's time minus N; `resumed` itself is TRACE); after resume the lock is back in `systemd-inhibit --list` within ~2 s (logind refuses it for a moment — DEBUG `delay lock refused` then taken). |
| 5.322 | Delivery before sleep | send a notification (e.g. `notify-send test`) and suspend within 1 s | Log `PrepareForSleep: held the suspend N ms until the watch traffic was done (…)` with N ≲ 1500; the notification is on the watch **before** the phone sleeps (with Mode B: no extra wake for it). |
| 5.322b | Pins and weather don't hold the suspend | `weather.interval = 30`, `STOANDL_LOG=DEBUG`, watch connected, phone mostly suspended for a day | A weather sync that lands right after a resume no longer holds the next suspend for its pins: no `still pending after … (blobdb-bulk:…)` cap, and a `held the suspend` line naming `blobdb-bulk:<watch>=1` lasts at most one round trip (≲ 1 s). No `insert: Pin …` / `insert: Weather …` line between a `PrepareForSleep: …` line and the next resume (the kernel's `PM: suspend exit`; `resumed` is TRACE); the remaining pins go out after it, each once: a weather pin the resume's refresh replaced is inserted only in its new version (no `insert: Pin` for the same key twice within a few seconds). Notifications still hold the suspend as in 5.322 (`blobdb:<watch>=…`). Count forced re-wakes: a cap or hold followed within 3 s by a resume whose first line is `insert: result = …` should be ~0 for pins/weather (13 of 33 caps before, 2026-10-21). |
| 5.322c | Stale hint doesn't halt syncing | Hard to provoke (needs a missed `PrepareForSleep(false)`); watch for it in a day's log | `Host-suspending hint still set after 60s awake` WARN at most once per suspend, followed by `insert: Pin …`/`insert: Weather …` lines while awake. Never pins and weather silently unsent for minutes while the phone is awake. |
| 5.323 | Cap | watch out of range but "connected" state stale, or pull the watch's battery mid-delivery | `still pending after 3000 ms (…) — letting the system sleep`; the 4th identical one is ignored (DEBUG `ignoring`). |
| 5.324 | Lock dies with the daemon | `kill -9` the stoandl JVM; `systemd-inhibit --list` | No `stoandl` entry left (cat got EOF). Restart: lock back. |
| 5.325 | Weather on the wall clock | `weather.interval = 30`, phone mostly suspended for 2 h | `Weather updated` roughly every 30 min of **real** time (right after a wake), not every 30 min awake. A reconnect within 30 min logs `weather is N min old, not refetching`. |
| 5.326 | Discovery warning: another app's discovery | Open the Plasma Bluetooth page, then turn the display off | One WARN `Bluetooth discovery is running while the display is off` (per display-off period). It has no key (`power.screen_gate` was removed; a leftover line in stoandl.conf is ignored) and never affects stoandl's own pairing-window scan: see 5.32e1–e3. |
| 5.328 | Datalog pause (needs `power.pause_datalog_screen_off = true`) | display off for > 20 min (`stoandl health sync` over ssh meanwhile), then on | `Watch datalog sends paused (display state\|before suspend)`, then `resumed (display state); asking for the backlog (held N min)`; no datalog wakes while paused; the health sync in the dark brings nothing new (expected while paused). Within ~30 s of the display coming on the health data arrives (STOANDL_LOG=DEBUG: `handleSendDataItems`, `Datalog backlog request to … acknowledged`; `stoandl health` / `health/daily.ndjson` show the dark period's steps and heart rate). A pause shorter than 15 min resumes without the backlog request; dark periods of ~10 min with short screen-ons between add up: the resume once 15 min have passed since the first of them asks for the backlog. A screen-off within a few seconds of that resume (cutting the burst short) means the next screen-on asks again, however short the dark period. |
| 5.328b | Datalog pause applies live | key off, watch connected: `stoandl daemon set power.pause_datalog_screen_off true` (no restart), display off for > 10 s; then, display still off, `stoandl daemon set power.pause_datalog_screen_off false` | Within ~5 s of the display going off: `Watch datalog sends paused (display state)`. Within ~5 s of the second `set`: `Watch datalog sends resumed (display state)`, although the display is still off: turning the option off never leaves the watch paused. Repeated with > 15 min between the two `set`s, the line ends `; asking for the backlog (held N min)` and the data arrives at once. |
| 5.329 | Desktop regression | on a desktop without suspend | Only `Sleep guard on` at startup; nothing else changes. Without systemd-inhibit: `neither systemd-inhibit nor elogind-inhibit found` WARN, daemon otherwise normal. |

**Open questions for hardware:** (a) how long a push-wake delivery really takes (the 3 s cap vs. the
phone's own fast-resuspend delay); (b) whether the WCN3990 keeps the LE link through s2idle with the
Mode B kernel patches.

### 5.32a musl: bundled SQLite `__isnan` shim + one cached JNI library (handoff #1, #9)  ✅ a4, a5, a6, a8 passed on the OnePlus 6 (2026-09-30 – 10-01); a0–a3 off-device (musl harness)

androidx's bundled `libsqliteJni.so` is built for glibc and imports `__isnan`, which musl lacks. Before
this fix the JVM crashed (SIGSEGV in `avgFinalize`) at the first floating-point SQL value, which was
the health sync right after pairing.

At startup on musl the daemon now loads a built-in `__isnan` shim with `RTLD_GLOBAL` before the
database opens: from `~/.cache/stoandl/native/`, or, if that cache can't map libraries, from a
throwaway copy in the temp dir. It also keeps one copy of the SQLite library in
`~/.cache/stoandl/native/` instead of a new `/tmp/androidx_sqliteJni*.tmp` on every start.

Off-device (2026-09-29): verified on a real musl JVM (Alpine 3.24 `openjdk25-jre-headless` 25.0.4,
x86_64 natively and aarch64 under qemu-user) with the fat JAR. Without the fix a probe reproduces the
phone's crash exactly (`avgFinalize+0xc4` on aarch64; `sqlite3AtoF` for a float literal). With it,
`SELECT AVG(1.5)`, libpebble3's `HealthDao` `AVG(heartRate)` and the probe below work, the log lines and
hashes below match, the fallbacks of a2–a3 behave as described, and the real daemon (bare `java -jar`)
starts on musl through `libpebble3 initialized` with no restricted-method warning. That harness lives in
the build sandbox, not in this repo.

**Prerequisites:**
- Alpine or postmarketOS phone with the new JAR installed.
- **Remove the manual workaround**, or the built-in path is silently skipped: delete the
  `Environment=LD_PRELOAD=…libisnan-shim.so` line (or its drop-in), run `systemctl --user daemon-reload`,
  and check that `systemctl --user show stoandl -p Environment` shows no `LD_PRELOAD`.
- Note the leftovers: `ls -l /tmp/androidx_sqliteJni*.tmp`.
- **Probe** (rows a0–a3; these never open `libpebble3.db`). `tools/isnan-shim/MuslProbe.java` runs float
  SQL through the same driver. The phone's JRE has no `javac`, so build the probe on the build host:
  `javac --release 21 -cp build/libs/stoandl-*-all.jar -d probe tools/isnan-shim/MuslProbe.java`.
  Then copy `probe/MuslProbe.class` to `~/probe/` on the phone.
- Shell setup on the phone for the manual rows. Take `JAVA` and `JAR` from the unit's `ExecStart`
  (`systemctl --user cat stoandl`). Alpine has no `java` on `PATH`.

```sh
JAVA=/usr/bin/java; JAR=/usr/lib/stoandl/stoandl.jar    # install.sh layout
# APKBUILD package: JAVA=/usr/lib/jvm/java-25-openjdk/bin/java; JAR=/usr/share/java/stoandl/stoandl.jar
systemctl --user stop stoandl        # the probe also writes /tmp/stoandl.log
ulimit -c 0                          # a1 crashes on purpose: no core dump
T=$(mktemp -d); C=$(mktemp -d)       # scratch temp dir + cache: nothing touches the real ones
O="-XX:ErrorFile=$T/hs_err_pid%p.log -Djava.io.tmpdir=$T -cp $JAR:$HOME/probe"
```

The hashes below are for androidx `sqlite-bundled` 2.7.0 on aarch64. A libpebble3 bump that moves
androidx changes the `sqliteJni-…` one. The probe prints its log lines to stdout.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32a0 | Float SQL through the driver (the handoff's `SELECT AVG(1.5)` criterion) | `XDG_CACHE_HOME=$C $JAVA --enable-native-access=ALL-UNNAMED $O MuslProbe` | In order: `SQLite: extracted de/yoxcu/stoandl/natives/linux-aarch64/libisnan-shim.so to $C/stoandl/native/isnan-shim-fd610617dfb2a0d1/libisnan-shim.so`; `SQLite: C library without __isnan (musl) — loaded the built-in shim $C/stoandl/native/isnan-shim-fd610617dfb2a0d1/libisnan-shim.so` (no `(a temp copy: …)` suffix); `SQLite: extracted natives/linux_arm64/libsqliteJni.so to $C/stoandl/native/sqliteJni-a7a0edd05547f3b6/libsqliteJni.so`; `SQLite: JNI library …`; then `MUSLPROBE OK avg=2.0 mul=3.0 round=2.6`. No ERROR. `ls $T` shows no `androidx_sqliteJni*.tmp`. |
| 5.32a1 | Negative control: the crash is real | `$JAVA --enable-native-access=ALL-UNNAMED $O MuslProbe --no-prepare` | No `MUSLPROBE OK`: the JVM dies with SIGSEGV, and `$T/hs_err_pid*.log` shows a SQLite frame (`avgFinalize`, `sqlite3AtoF`, …). If it prints `MUSLPROBE OK` instead, something else already supplies `__isnan` (check `echo $LD_PRELOAD`), and a0 proved nothing. |
| 5.32a2 | Cache that can't map libraries: temp-copy fallback, and the stale-copy sweep on that path | `touch -d '2020-01-01 00:00:00' $T/androidx_sqliteJni1.tmp`, then `XDG_CACHE_HOME=/proc/stoandl-test $JAVA --enable-native-access=ALL-UNNAMED $O MuslProbe` | INFO `SQLite: C library without __isnan (musl) — loaded the built-in shim $T/stoandl-isnan…/libisnan-shim.so (a temp copy: /proc/stoandl-test/stoandl/native is on a noexec mount)`. WARN `SQLite: /proc/stoandl-test/stoandl/native is on a noexec mount; the driver extracts its library to a temp file instead`. INFO `SQLite: removed 1 stale androidx_sqliteJni*.tmp copies from $T` (2 if a1's leftover is already over 10 min old). Then `MUSLPROBE OK …`. **No** ERROR. Afterwards `ls -d $T/stoandl-isnan*` finds nothing. |
| 5.32a2b | Cache on a writable noexec mount (optional) | Pick a writable noexec mount (`findmnt -no OPTIONS /dev/shm` shows `noexec`; else another one). `XDG_CACHE_HOME=/dev/shm/stoandl-test $JAVA --enable-native-access=ALL-UNNAMED $O MuslProbe`; afterwards `rm -rf /dev/shm/stoandl-test` | INFO `… loaded the built-in shim $T/stoandl-isnan…/libisnan-shim.so (a temp copy: /dev/shm/stoandl-test/stoandl/native is on a noexec mount)`, then the noexec WARN and `MUSLPROBE OK …`. No ERROR, no SIGSEGV (an earlier build of the fix had no shim fallback and crashed here at `sqlite3AtoF`). |
| 5.32a2c | No place for the shim at all: the guard ERROR | `XDG_CACHE_HOME=/proc/stoandl-test $JAVA --enable-native-access=ALL-UNNAMED $O -Djava.io.tmpdir=/proc/stoandl-test MuslProbe` | One ERROR `SQLite: could not provide __isnan (/proc/stoandl-test/stoandl/native is on a noexec mount; temp copy: java.nio.file.…Exception: /proc/stoandl-test…)`: the cause names the exception class. It goes on `… will crash (SIGSEGV in the SQLite JNI library, e.g. at avgFinalize or sqlite3AtoF) …` and gives the fix `… (unzip -p <jar> de/yoxcu/stoandl/natives/linux-aarch64/libisnan-shim.so > /path/to/libisnan-shim.so) and start stoandl with LD_PRELOAD=/path/to/libisnan-shim.so …`. The probe then fails with the driver's own Java exception (it can't extract SQLite to that tmpdir either), **not** with a SIGSEGV. |
| 5.32a3 | FFM unusable: the ERROR names a ready fix, and following it downgrades to a WARN | (1) `XDG_CACHE_HOME=$C $JAVA --illegal-native-access=deny $O MuslProbe`<br>(2) `LD_PRELOAD=$C/stoandl/native/isnan-shim-fd610617dfb2a0d1/libisnan-shim.so XDG_CACHE_HOME=$C $JAVA --illegal-native-access=deny $O MuslProbe` | (1) ERROR `SQLite: could not provide __isnan (cannot check for or load it: java.lang.IllegalCallerException: Illegal native access …)`. Its fix is `LD_PRELOAD=$C/stoandl/native/isnan-shim-fd610617dfb2a0d1/libisnan-shim.so` plus a systemd drop-in line: no compiler, no `unzip`. Also WARN `SQLite: cannot load …libsqliteJni.so (java.lang.IllegalCallerException …)`. The probe then ends in a Java exception, because the driver's own library load is denied too. It must **not** end in a SIGSEGV. (2) No ERROR. WARN `SQLite: cannot check for __isnan (…); assuming LD_PRELOAD=… provides it`. Afterwards run `systemctl --user start stoandl`. |
| 5.32a4 | The daemon loads the shim with no env | `rm -rf ~/.cache/stoandl/native; systemctl --user restart stoandl` | In order, before any libpebble3 lines: `SQLite: extracted …/libisnan-shim.so to ~/.cache/stoandl/native/isnan-shim-fd610617dfb2a0d1/libisnan-shim.so`, then `SQLite: C library without __isnan (musl) — loaded the built-in shim …`, then `SQLite: extracted natives/linux_arm64/libsqliteJni.so to …/sqliteJni-a7a0edd05547f3b6/libsqliteJni.so`, then `SQLite: JNI library …`. **No** `SQLite: could not provide __isnan` ERROR. |
| 5.32a5 | The first real `AVG()` survives (handoff acceptance) | Use the Pebble Time 2 with HRM on and heart-rate samples from the last day. A watch without HR samples makes `AVG(heartRate)` (filtered on `heartRate > 0`) return NULL without ever reaching `__isnan`, so this row would pass without the fix. Needs `health.sync` and `health.export` on (the defaults). Let the watch connect; the health sync runs `HealthDao.getAverageHeartRate` on connect. Wait 2 min, then run `stoandl health`. | `systemctl --user show stoandl -p NRestarts` stays `0`. No new `$XDG_RUNTIME_DIR/stoandl-hs_err_pid*.log`. `stoandl health` shows a **number** in AVGHR for today, not `-`. |
| 5.32a6 | Soak | Leave it running for 1 h with notifications, a reconnect and a suspend/resume | Still `NRestarts=0`; no `hs_err` file. |
| 5.32a7 | Extract once; interrupted-write leftovers are removed | `touch ~/.cache/stoandl/native/sqliteJni-a7a0edd05547f3b6/.libsqliteJni.so1.part`, then restart the daemon twice | No `SQLite: extracted` lines on either start, only the shim INFO line and `SQLite: JNI library …`. The `.part` file is gone. `ls ~/.cache/stoandl/native` shows exactly `isnan-shim-fd610617dfb2a0d1` and `sqliteJni-a7a0edd05547f3b6`. |
| 5.32a8 | No temp copies (#9) | Restart once the old leftovers are over 10 min old. Then restart 3× more, including once after `kill -9` of the JVM. | The first start logs `SQLite: removed N stale androidx_sqliteJni*.tmp copies from /tmp`. After that, `ls /tmp/androidx_sqliteJni*.tmp` stays empty. |
| 5.32a9 | A preloaded compat library still wins (optional) | Temporarily put the old `LD_PRELOAD=…libisnan-shim.so` back, run `daemon-reload` and restart | No `loaded the built-in shim` line (the preloaded `__isnan` is found first); the daemon is normal. Remove the preload again afterwards. |
| 5.32a10 | Bare `java -jar` | `systemctl --user stop stoandl`; then `$JAVA -XX:ErrorFile=$XDG_RUNTIME_DIR/stoandl-hs_err_pid%p.log -jar $JAR` (no `--enable-native-access`); Ctrl-C after startup; then `systemctl --user start stoandl` | No `WARNING: A restricted method …` lines on stderr: the fat JAR manifest carries `Enable-Native-Access: ALL-UNNAMED`. |
| 5.32a11 | glibc desktop regression | Restart the daemon on a glibc desktop | No `__isnan` line at all, and no `isnan-shim-*` directory in `~/.cache/stoandl/native`. `SQLite: JNI library ~/.cache/stoandl/native/sqliteJni-3e196f4347987741/libsqliteJni.so` (x86_64, 2.7.0). Watch list, health and notifications work normally. No new `/tmp/androidx_sqliteJni*.tmp`. |

### 5.32b Notification catch-up (handoff #2)

After a reconnect, the watch also gets the notifications it hasn't received from the last
`notification.catch_up_minutes` (default 60). Two limits apply: nothing from before the daemon started,
and nothing from before the watch's pairing or unfaithful reset. The pairing/reset limit is recorded as
soon as that connection begins, so it still applies if that connection drops during its handshake. This
is implemented in libpebble3 `NotificationCatchUp`, which sets the notification DB's `onlyInsertAfter`
threshold for each connection. Tested off-device: the fork jvmTest `NotificationCatchUpTest` (7 tests,
green) covers the threshold rule, including a fresh-start connection that drops before syncing.
stoandl's own alerts about a watch that can't connect are desktop-only, so they are never caught up.

**Prerequisite:** watch paired and connected, and `tail -f /tmp/stoandl.log` running.
- The window in effect: with a `stoandl.conf`, the startup line `Config loaded … catchUp=60min` shows it.
  Without one, the log says `No config file at …; using defaults` and the default of 60 applies.
- Proof of delivery is the watch itself. With `STOANDL_LOG=DEBUG`, a BlobDB `insert: Notification …` line
  after the reconnect also proves it.
- The INFO line `Notification catch-up: sending N unsent notification(s) created after <UTC>` appears only
  on a reconnect that has something to catch up on. The DEBUG line `Notification catch-up: threshold …`
  appears on every connection.
- To disconnect the watch, use a Mode A suspend, airplane mode on the watch, or walk out of range.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32b1 | Mode A push wake (the original failure) | Mode A (`qca_keep_links_on_suspend = 0`), watch connected, screen off. Let the phone suspend, then send yourself a Matrix message (or any push). | `Notification queued for watch: <app> – <title>` is logged while the link is still down. After the reconnect: `Notification catch-up: sending 1 unsent notification(s) created after <UTC>` (at most 10 min back). The notification shows on the watch with its **original** time (DEBUG: `insert: Notification …`). If the phone starts to suspend while it is being sent: `PrepareForSleep: held the suspend N ms until the watch traffic was done (… blobdb:<watch>=…)`. If the phone suspends again before the reconnect completes, the notification arrives at the next wake (within 10 min) instead of being lost. |
| 5.32b2 | Short disconnect | Airplane mode on the watch; `notify-send -a Test "missed" "while away"`; turn airplane mode off within 10 min. | `Notification catch-up: sending 1 unsent notification(s) …` on reconnect, then "missed" on the watch, timestamped when it was sent. |
| 5.32b3 | No duplicates | After b2, toggle airplane mode on and off again. | Nothing is sent again: no second buzz and no `Notification catch-up: sending …` line on this reconnect. With DEBUG, no new `insert: Notification …` line for it; only the `threshold` DEBUG line appears. |
| 5.32b4 | Window bound | Set `notification.catch_up_minutes = 2` and restart. Airplane on; notify **A**; wait 3 min; notify **B**; airplane off. | Only **B** arrives (`sending 1 unsent notification(s)`). **A** is older than the window and is not replayed. |
| 5.32b5 | No replay of a previous run | Airplane on; notify **A**; `systemctl --user restart stoandl`. After `Notification monitor: BecomeMonitor active`, notify **B**; airplane off. | Only **B** arrives, because **A** predates the daemon start. (Don't go by `Config loaded`: it is logged before the monitor and the catch-up floor exist.) |
| 5.32b6 | Fresh pairing starts clean | `stoandl watch unpair` (also unpair on the watch); notify **A**; `stoandl watch pair`. | **A** is not sent to the newly paired watch. On a later airplane toggle with a new notify **C**, **C** arrives, and the time in the catch-up line is not earlier than the pairing. |
| 5.32b7 | Off = upstream | Set `notification.catch_up_minutes = 0` and restart; repeat b2. | "missed" never arrives and no `Notification catch-up: sending …` line is logged. |
| 5.32b8 | Connectivity alerts stay on the desktop | Airplane on for the watch; open the phone's Bluetooth settings page (it starts discovery) and leave it open for more than 5 min until the desktop shows "Pebble blocked by a Bluetooth scan"; close the page; airplane off. | The alert is shown on the desktop only. After the reconnect the watch does not show it, and no catch-up line counts it. |

If the catch-up line never appears on ordinary reconnects that should have something to send, check
DEBUG for `unfaithful: wiping DBs on watch` on **every** connect. A watch that reports itself unfaithful
each time is treated as a fresh start each time, which leaves only what was posted during that
connection's own handshake to catch up.

Handoff #9 also reported one notification the watch acknowledged but neither showed nor vibrated for
(test 1b). It was not investigated (likely watch-side). If it recurs during these tests, note the time
and run `stoandl support` right away.

### 5.32c Bond safety: an adapter reload or bluetoothd restart never deletes a bond (handoff #3)

The failure-count stale-bond reaper is gone. It deleted the Time 2's bond 0.1 s after the watch had
reconnected from an `hci_uart` reload, because it still counted failures from while the adapter was
absent. Bonds are now changed only on BlueZ's own evidence:
- repeated `Reason.Authentication` disconnects: a notification with **Re-pair**; nothing is deleted until
  you tap it;
- a device object that is present with `Paired: no`: the host bond is already gone, so stoandl forgets
  the watch and notifies. `bluetoothctl remove` deletes the object itself, so this waits until BlueZ sees
  the watch again (see c6).

**Prerequisite:** the daemon on the phone, watch connected; `tail -f /tmp/stoandl.log`. After every test
below except c5/c6, run:

```sh
grep -E "Stale-bond reaper|Removed stale BlueZ bond|Host bond lost|Broken-bond detector" /tmp/stoandl.log   # no NEW lines
bluetoothctl info <MAC> | grep -E "Paired|Bonded|Trusted"                                            # all "yes"
```

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32c1 | hci_uart reload (the op6 failure) | daemon running, watch connected: `sudo rmmod hci_uart`, wait ~60 s, `sudo modprobe hci_uart` (with the Mode A/B parameter), then `sudo systemctl restart bootmac@bluetooth` if the controller stays unconfigured | While the adapter is gone: repeated `failed to connect: Failed(reason=FailedToConnect)`, which is expected and harmless. After `BlueZ adapter powered on — re-registering GATT application` / `Bluetooth re-enabled — resuming`: `connect() starting` → `connected and services resolved` → watch connected. No new bond lines; `bluetoothctl info` still `Paired: yes`; `stoandl watch list` shows it connected; a `notify-send` test reaches the watch. It is still connected 10 min later, with no "Pebble pairing removed" / "Pebble won't stay connected" notification. |
| 5.32c2 | bluetoothd restart | `sudo systemctl restart bluetooth` three times, ~1 min apart | Reconnects each time within ~10 s; bond untouched; no new bond lines. |
| 5.32c3 | Long absence, watch away when the adapter returns | put the watch in airplane mode; `sudo rmmod hci_uart`, wait 5 min, bring the adapter back; 2 min later take the watch out of airplane mode | No bond lines at any point (not at the adapter's return, not in the 2 min without the watch); the watch reconnects when airplane mode is off; bond untouched. |
| 5.32c4 | rfkill | `rfkill block bluetooth`, wait 2 min, `rfkill unblock bluetooth` | Same as c2. |
| 5.32c5 | Regression: unpaired on the watch still detected | forget the phone in the watch's Bluetooth settings (as in 3e) | Within ~25 s: `Broken-bond detector: …` and a "Pebble won't stay connected" notification with **Re-pair**. **Before** tapping it, `bluetoothctl info <MAC>` still shows `Paired: yes` (stoandl deleted nothing on its own). Tap **Re-pair** with the watch in pairing mode (or run `stoandl watch repair "<name>"`) → it re-pairs and data flows. Needs BlueZ ≥ 5.83 (pmOS: 5.87). |
| 5.32c6 | Regression: host-side removal still handled | watch nearby and still holding its bond: `bluetoothctl remove <MAC>` (as in 3f) | **First, no alert.** `remove` deletes BlueZ's device object, and stoandl treats a missing object as "away" (it scans only in a pairing window). Expect only `failed to connect … FailedToConnect` retries; the watch is still in `stoandl watch list`; no bond lines. **Then make BlueZ see the watch again:** `bluetoothctl scan le` for ~15 s, then `scan off`. Once `bluetoothctl info <MAC>` lists the device again with `Paired: no`, within ~30 s: `Host bond lost for <name> …`, a "Pebble pairing removed" notification with **Pair**, and the watch is forgotten (`stoandl watch list`). If the object never comes back (e.g. the watch isn't advertising), no notification follows. That is a known gap from the present-object gate (d4aae65), not a regression of #3; recover with `stoandl watch unpair "<name>"`, unpair on the watch, then `stoandl watch pair`. |
| 5.32c7 | Two watches (if available) | two bonded watches; repeat c1 | Only the watch holding the goal reconnects; both bonds stay intact (`bluetoothctl info` for each); no new bond lines. |

### 5.32d `classic.discover` defaults on with a config file (handoff #4)

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32d1 | `classic.discover` defaults on with a config file | `~/.config/stoandl/stoandl.conf` exists but has **no** `classic.discover` line (`grep classic.discover ~/.config/stoandl/stoandl.conf` prints nothing); `systemctl --user restart stoandl` | The `Config loaded from …` line contains `classicDiscover=true`; a few seconds later: `BT Classic: discovering classic Pebbles (BR/EDR inquiry)`. |
| 5.32d2 | Explicit off still works | add `classic.discover = false`, restart | No `classicDiscover=true` in `Config loaded`, no `BT Classic:` lines; `stoandl watch pair` logs only BLE scan lines. Remove the line again. |
| 5.32d3 | Time Steel pairs over Classic | Time 2 stays bonded (not in pairing mode); on the Time Steel, forget the phone and open its pairing screen; run `stoandl watch pair` in an interactive terminal (`ssh -t` when remote) | `BT Classic: discovering (BR/EDR inquiry — pairing window open)` appears and the Time Steel's BR/EDR address `B0:B4:48:B6:1E:81` shows up. When the CLI prints `Pairing code: … Accept? [y/N]`, check that it matches the code on the watch, answer `y`, then confirm on the watch. With `--yes`, or over ssh without `-t`, the CLI accepts on its own and says so. Then `BT Classic: connecting B0:B4:48:B6:1E:81`; `stoandl watch list` lists it; `notify-send test` reaches it. |

### 5.32e Pairing with the display off, and the CLI's code confirmation (handoff #5, #6)

A pairing window discovers whether or not the display is on, but only while the phone is awake. If it
can't discover, PairStatus (and so `watch pair` and the GUI) says why. The CLI asks y/N only when stdin
is a terminal (or holds a piped answer). A declined or timed-out pairing ends the window and isn't
retried.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32e1 | Pairing with the display off (the display doesn't gate a pairing window) | Keep the phone awake with the display off: on the phone run `systemd-inhibit --what=sleep --mode=block sleep 180 &` (or disable its autosuspend). Put the watch in pairing mode, turn the display **off**, and from another machine run `ssh phone 'stoandl watch pair'` (no `-t`). | The log shows once `Pairing window open with the display off — discovering anyway: it's an explicit, time-limited pairing request`, then `Starting BLE scan` (and, with `classic.discover`, `BT Classic: discovering …`). `bluetoothctl show` → `Discovering: yes`. The CLI prints `Found <watch> — pairing...`, then `Pairing code: NNNNNN — accepted on this side (stdin is not a terminal; use ssh -t to be asked). Confirm the same code on the watch.` Confirm on the watch → `Paired` / `Paired and connected`, exit 0. **No** `Pairing declined`. |
| 5.32e2 | The scan ends with the window | (a) after a successful e1; (b) `stoandl watch pair` with no watch in pairing mode, left to expire (~2 min) | Within ~2 s of `Pairing result: …` (or the 2-min expiry), `bluetoothctl show` → `Discovering: no`. Afterwards, with no window open, no `Starting BLE scan` / `BT Classic: discovering` lines appear, including across a watch reconnect after suspend/resume or an out-of-range return. |
| 5.32e3 | No scan across a suspend; PairStatus says the phone slept | `stoandl watch pair` (over `ssh`, no watch in pairing mode). Then suspend inside the window: `systemctl suspend`, or turn the display off and let the phone's own autosuspend do it. Wake the phone while the window is still open (e.g. press a key in the ssh session, or turn the screen on). | The scan stops at PrepareForSleep (btmon: LE scan disabled before the suspend). No `Starting BLE scan` between PrepareForSleep and the resume. After the resume, `Starting BLE scan` appears again within ~2 s, and the CLI prints once `Searching again — the phone slept, which pauses discovery. Keep it awake (e.g. the screen on) until the watch is found.` Put the watch in pairing mode with the phone kept awake → it pairs normally. |
| 5.32e4 | PairStatus says why: Bluetooth off | Turn Bluetooth off (quick setting or `rfkill block bluetooth`), run `stoandl watch pair`, turn Bluetooth back on after ~10 s | The CLI prints `Discovery paused — Bluetooth is off. Turn it on to pair.` right away (the GUI pair dialog shows the same text). Once Bluetooth is back, `Starting BLE scan` appears and pairing proceeds normally. |
| 5.32e5 | PairStatus says why: another watch connecting | A second, already bonded watch is off or out of range (its connection attempt stays armed); run `stoandl watch pair` for a new BLE watch | The CLI prints `BLE scan paused — <other watch> is connecting (a scan would disturb it).` instead of timing out silently. With `classic.discover`, a classic watch still pairs through the BR/EDR inquiry. |
| 5.32e6 | CLI asks on a terminal | `ssh -t phone stoandl watch pair` (or a local terminal); answer `y` | Prompt `Pairing code: NNNNNN — does it match the code on the watch? Accept? [y/N]`. `y` plus confirming on the watch → paired. |
| 5.32e7 | A decline ends the pairing and isn't retried | As e6, but answer `n` (or press Decline in the GUI). Repeat once leaving the prompt unanswered for 60 s. | The CLI prints `Pairing declined` (or `Pairing confirmation timed out`) and exits 1. The log shows `Pairing with <watch> declined — not retrying it (run 'stoandl watch pair' to pair it after all)`. For the next ≥2 min: no further `RequestConfirmation(…)` or connect attempts for that watch in the log, and **no new pairing popups on the watch**. `bluetoothctl info <mac>` → `Paired: no`. (At most one `Refusing pairing (code NNNNNN) with /org/bluez/hci0/dev_… — no pairing window is open …`, if a retry was already under way.) A new `stoandl watch pair` then pairs the watch normally. |
| 5.32e8 | `--yes` | `stoandl watch pair --yes` in a terminal; also `stoandl watch repair <name> --yes` | No prompt. The CLI prints `Pairing code: NNNNNN — accepted on this side (--yes). Confirm the same code on the watch.`; confirm on the watch → paired. |
| 5.32e9 | Nothing to read / Ctrl-D at the prompt | `stoandl watch pair < /dev/null`; and at a terminal prompt press Ctrl-D | `< /dev/null`: `Pairing code: NNNNNN — accepted on this side (stdin is not a terminal; use ssh -t to be asked). Confirm the same code on the watch.` Ctrl-D: an empty line, then `Pairing declined`, exit 1, and no retry as in e7. `< /dev/null` pairs after the watch-side confirmation. |
| 5.32e10 | Piped answer / piped output | (a) `echo n \| stoandl watch pair`; (b) `echo y \| stoandl watch pair`; (c) in a terminal, `stoandl watch pair \| tee /tmp/pair.log` | (a) The prompt is followed by `n`, then `Pairing declined`, exit 1, and no retry as in e7. (b) The prompt is followed by `y`; confirm on the watch → paired. (c) The CLI still asks y/N (stdin is the terminal) and `/tmp/pair.log` has the transcript. |
| 5.32e11 | A window that slept doesn't end the next one | Display off, no watch in pairing mode: `ssh phone stoandl watch pair`; let the phone suspend for > 2 min. When the CLI has exited `Pairing timed out`, turn the screen on and run `stoandl watch pair` again; put the watch in pairing mode ~100 s later. | The first window's `Pairing result: timeout:Pairing timed out` is logged within ~1 s of the wake (its timeout is wall-clock time, not awake time). The second window runs its full 2 min from the rerun: it pairs the watch normally, with no `Pairing declined` and no early `Pairing result:`; the log has exactly one `Pairing result:` per window. |
| 5.32e12 | The pairing agent refuses everything but a Pebble in a window | No pairing window open. From a second phone or laptop, pair with this host (`bluetoothctl` there: `scan on`, then `pair <this host's address>`; on a desktop, also try with GNOME Settings/Bluedevil closed). Then run `stoandl watch pair` and repeat from the second device while the window is open. | Both attempts fail on the second device. The log shows `Refusing pairing … with /org/bluez/hci0/dev_… — no pairing window is open …` for the first and `… — not a Pebble stoandl knows` for the second (or `RequestAuthorization(…) — refused` for a Just Works pairing). `bluetoothctl devices Paired` on this host doesn't list the second device. A Pebble in pairing mode still pairs in the same window. |

### 5.32f Service hardening: crash-loop limit, no core dumps, crash report in /tmp (handoff #7)

For f3–f6, keep the phone awake (screen on, or run the steps under `systemd-inhibit --what=sleep sh`).
systemd's start-limit window and `RestartSec` count awake time only, so a suspend between steps stretches
the test.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32f1 | Unit hardening is installed | `./install.sh --remote user@phone` (or local); `systemctl --user show stoandl -p StartLimitBurst -p StartLimitIntervalUSec -p LimitCORE`; `tr '\0' ' ' < /proc/$(systemctl --user show -p MainPID --value stoandl)/cmdline` | `StartLimitBurst=5`, `StartLimitIntervalUSec=5min`, `LimitCORE=0`; the command line contains `-XX:ErrorFile=/run/user/<uid>/stoandl-hs_err_pid%p.log` (`%t` expanded, one `%`). |
| 5.32f2 | install.sh restarts a running daemon | daemon running; note `systemctl --user show -p ExecMainPID stoandl`; run `./install.sh --remote user@phone` again | The MainPID changes and the log shows a fresh startup with the new version. Previously `enable --now` left the old JVM running. |
| 5.32f3 | JVM crash → private report, no core | `du -sh /var/lib/systemd/coredump`; `kill -SEGV $(systemctl --user show -p MainPID --value stoandl)` | Journal: `An error report file … /run/user/<uid>/stoandl-hs_err_pid<pid>.log`; that file exists (header `SIGSEGV … (sent by kill)`) and `ls -l` shows it readable by you only (the directory is 0700); no new `~/hs_err_pid*.log`; `/var/lib/systemd/coredump` did not grow (`coredumpctl list` shows the crash without a stored core); daemon back after ~5 s. |
| 5.32f4 | Support bundle carries the crash report | right after f3: `stoandl support`; `tar tzf stoandl-support-*.tar.gz` | The listing contains `crash-reports/stoandl-hs_err_pid<pid>.log` (the newest 5 at most); `bundle-notes.txt` contains `JVM crash reports: 1 file(s)` (or the number present); the closing line says that watch logs and crash reports may contain personal data. With no report, the note reads `JVM crash reports: none at /run/user/<uid>/stoandl-hs_err_pid*.log or /run/stoandl/stoandl-hs_err_pid*.log`. A `stoandl-hs_err_pid1.log` another user put in /tmp is not picked up. |
| 5.32f5 | Crash loop gives up | phone awake; `systemctl --user reset-failed stoandl && systemctl --user restart stoandl`; then repeat f3's `kill -SEGV` each time the daemon is back, 5 times within 5 min | Kills 1–4 are each followed by a restart. After the 5th, the journal shows `Start request repeated too quickly` and `systemctl --user status stoandl` is `failed (Result: start-limit-hit)`. `systemctl --user reset-failed stoandl && systemctl --user start stoandl` brings it back. Afterwards, `rm $XDG_RUNTIME_DIR/stoandl-hs_err_pid*.log`. |
| 5.32f6 | Manual restarts vs. the limit | phone awake; `systemctl --user reset-failed stoandl`; `systemctl --user restart stoandl` 5 times quickly, then a 6th | The 6th restart stops the running daemon and then refuses to start it. It fails with `start … attempted too often` / start-limit-hit, and `systemctl --user status stoandl` shows `failed (Result: start-limit-hit)` with no java process left. `./install.sh`, or `reset-failed` + `start`, works immediately. Until then the GUI's "Start daemon" button can't start it. |
| 5.32f8 | A normal stop is a success (2026-10-01 handoff O7) | `systemctl --user stop stoandl`; `systemctl --user show stoandl -p Result -p ExecMainStatus`; `journalctl --user -u stoandl -n 30`; then start it again | `Result=success` (`ExecMainStatus=143` is fine: `SuccessExitStatus=143`). No `logind delay lock lost (inhibitor exited …) — re-acquiring` line during the stop (`KillMode=mixed` leaves the inhibitor to the shutdown hook). |
| 5.32f7 | OpenRC (only on an OpenRC host) | install the `-openrc` subpackage, set `/etc/conf.d/stoandl`, `rc-service stoandl start`; `grep core /proc/<java pid>/limits`; `ls -l /var/log/stoandl.log`; then `kill -SEGV <java pid>` about 5 times within 5 min | `supervise-daemon stoandl` is the java process's parent, and java runs as `STOANDL_USER`. The core limit is `0`. `/var/log/stoandl.log` is owned by that user and filling. `/run/stoandl` exists, owned by that user, mode 0700. Each crash writes `/run/stoandl/stoandl-hs_err_pid<pid>.log` and is respawned after ~5 s, until syslog shows `respawned "…java" too many times, exiting`. `rc-service stoandl restart` recovers. |

### 5.32g Switching between Mode A and Mode B keeps the bond (handoff #8)

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32g1 | Mode A ↔ B switch, with stoandl stopped **and** running | (a) Follow docs/deep-sleep.md "Switching between Mode A and Mode B" exactly, including the optional stop and start of stoandl: `rmmod`/`modprobe hci_uart qca_keep_links_on_suspend=1` → `systemctl restart bootmac@bluetooth` → wait for `bluetoothctl show` address + `Powered: yes`. (b) Switch back to `=0` the same way, but leave stoandl **running** throughout. | In both runs: `cat /sys/module/hci_uart/parameters/qca_keep_links_on_suspend` shows the new value. Note whether it prints `Y`/`N` or `1`/`0` and correct the doc's legend if needed. The watch reconnects on its own within ~1 min of `Powered: yes`, and `bluetoothctl info ED:86:0A:D4:B3:49` still shows `Paired: yes`/`Bonded: yes`. The log has no `Host bond lost for …` and no `Broken-bond detector:` line, and no desktop notification "Pebble pairing removed" or "Pebble won't stay connected" appears. In (b), while the adapter is gone, the log shows only repeated `failed to connect: …` lines. Also confirm the doc's claim once: skip the `bootmac@bluetooth` restart, and the controller has no public address and stays unusable until you run it. |

### 5.32h Reconnect latency after a drop / resume (handoff #9)

Until now a reconnect was usually noticed only when the BlueZ connector's 5 s retry wait
(`RETRY_BACKOFF`) ended. The first `Device1.Connect()` of a reconnect ends quickly while GATT is still
resolving. The link then came up during the wait, but the daemon only saw it when the wait ran out.
- Phone after a resume (2026-09-29): 5.05 s (`connect() starting` 15:26:36.98 → `connected and services
  resolved` 42.03).
- Desktop (2026-07-23 log): none of 230 reconnects came in under 5 s. Most took 5.1–5.7 s, some ~10.5 s.
- op6 bond-loss timeline: the watch had already subscribed to PPoG (`StartNotify on PPoG
  characteristic`, 15:32:24.99) 2.03 s before the daemon logged the link (15:32:27.019).

The connector now wakes as soon as the link resolves. The INFO line shows the time:
`connected and services resolved (N ms after connect())`.

**Not changed:** the ≈2.9 s from resume to `connect() starting`. That is ~0.3 s for bluetoothd to
deliver the suspend-time drop after thaw, plus libpebble3's 2.5 s `WatchManager` settle
(`delayBleDisconnections`). Whether to skip that settle after a `Suspend` drop is decided by h2.

**Prerequisite:** `STOANDL_LOG=DEBUG`. It now also shows the `BluezGattConnector` arming lines.
SleepGuard's `resumed` is TRACE (`STOANDL_LOG=TRACE`, which also logs every packet); at DEBUG take the
resume from the kernel's `PM: suspend exit` in the journal. Then run:
`tail -f /tmp/stoandl.log | grep -E "resumed|link dropped|connect\(\) starting|connected and services resolved|Connect\(\) (returned|pending)|re-arming|Bluetooth (disabled|re-enabled)|forcing reconnect"`

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.32h1 | In-range reconnect (any host, desktop is fine) | Watch connected and in range. Run `bluetoothctl disconnect <watch MAC>` and leave the watch where it is. Wait for the reconnect. Repeat 5×. | Each time: `link dropped` → ~2.5 s → `connect() starting` → `connected and services resolved (N ms after connect())`. **Pass:** N < 5000 every time, and not clustered at 5.0–5.7 s / ~10.5 s. Record each N; well under 5 s is expected. Link time was never measured before, so N < 2000 is something to note, not a requirement. There will be one or two `Connect()` DEBUG lines between the two INFO lines. Record the **first** one after `connect() starting`: `Connect() returned`, or `Connect() pending/failed, tolerating: <msg>` (also record `<msg>`). A second `Connect() returned` right next to the success line is the harmless re-issue after the early wake. A test notification still reaches the watch afterwards. No `TimeoutInitializingPpog` / negotiation timeout right after the reconnect. |
| 5.32h1b | Watch-side drop (optional) | Turn the watch's airplane mode on for ~10 s, then off. Note the moment you switch it off. | Don't judge N here: the connector starts ~2.5 s after the drop while the watch is still away, so N includes the rest of the airplane time. Instead time it from switching airplane mode off to `connected and services resolved`. Expected: well under 5 s. Record it. |
| 5.32h2 | Mode A resume (phone) | Watch connected. Screen off; let the phone suspend ≥ 1 min. Wake it with a push (send a Matrix message) or the power button. | Record these timestamps: the journal's resume time (e.g. the kernel's `PM: suspend exit`; use it as the reference, like the baseline did), `resumed` (only under `STOANDL_LOG=TRACE`), `link dropped, reason: Suspend`, `connect() starting`, and `connected and services resolved (N ms …)`. `resumed` may come **after** the drop: logind sends PrepareForSleep(false) only once the sleep job and its hooks finish, but bluetoothd delivers the drop right after thaw. Expected: resume → `connect() starting` still ≈ 2.9 s (unchanged). N well under 5000 (before: 5.05 s). Resume → resolved ≈ 2.9 s + N, well under the 2026-09-29 baseline of 7.9 s (34.1 → 42.03). **Also record** whether `Bluetooth disabled — pausing` / `Bluetooth re-enabled — resuming` appear between the resume and `connect() starting`. This decides the follow-up that would also skip the 2.5 s settle after a Suspend drop. |
| 5.32h3 | No faster retry loop while away | Walk out of range (or turn on watch airplane mode) for ≥ 3 min, then return. | While away: a single `connect() starting` at INFO. DEBUG `waiting up to 5s for it to resolve before re-arming` never more often than every 5 s (no tight loop). On return: `connected and services resolved (N ms …)` within seconds of the watch advertising. No `forcing reconnect to re-resolve GATT` unless the link really stalled. |
| 5.32h4 | Stuck-resolve pacing unchanged (opportunistic) | Only if a log shows `connected but services unresolved for 4 cycles — forcing reconnect to re-resolve GATT`. | It comes ≈ 15–18 s after `connect() starting`, as before this change (2026-07-23 log: 16.0–17.5 s). The stuck check runs before each 5 s wait, so the 4th sighting is 3 waits after the first, plus the Connect() attempts. A stuck link never resolves, so each wait still lasts the full 5 s. It comes later only if the watch was away first (Connect() pending). |

---

## 5.33 libpebble3 on upstream `e6b5138e` (fork branch `stoandl-bump`)  ✅ Signed off by daily use (2026-10-15)

The fork moved from its old base `e4180ffc` onto upstream `coredevices/libpebble3` `e6b5138e`
(518 upstream commits; [FIRMWARE-GAPS.md §3](FIRMWARE-GAPS.md)). The submodule follows fork branch
`stoandl-bump`; it becomes `stoandl` once this pass is green.

**Sign-off (2026-10-15).** The user ran `stoandl-bump` daily on the desktop and the phone with no regression
(upgrade in place, restarts, suspend/resume and range, PKJS, firmware, weather, health and the wired
features). That counts as this pass; individual rows were not ticked one by one. The old tip is tagged
`stoandl-bump-e6b5138e` in the fork, as the bisect baseline for the re-bump onto upstream HEAD. Offline everything passes: the fork's
jvmTest (PPoG, the whole Koin graph, PKJS on GraalJS, notification catch-up), the daemon tests, and a
no-watch boot smoke that also migrated a v38 database to v47. These rows need hardware.

**Before upgrading:** `stoandl backup`. Room goes from schema 38 to 47 on the first start, one way: an
older jar wipes `libpebble3.db` (destructive downgrade). **Rollback:** stop the daemon, install the
older jar, `stoandl restore` that backup.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.33a | Upgrade in place | install over an existing setup, restart, let the watch connect | No Room, SQLite or Koin errors in the log; the watch connects without a re-pair. `stoandl apps list` shows the same locker (the 39→40 migration re-syncs the whole locker once); `stoandl notif list` keeps its mutes. |
| 5.33b | Restart with the watch still linked | watch connected, `systemctl --user restart stoandl`; repeat 3× | GATT registration is lazy now (upstream's): `BlueZ GATT application registered` comes at the first connect, possibly while bluetoothd has already re-linked the watch, which then gets a Service Changed. Pass: `StartNotify on PPoG characteristic` and a delivered test notification within 20 s of `connect() starting`; no `negotiation timed out`. On PebbleOS 4.48.0–4.48.2 an occasional `negotiation failed: disconnecting` (reason `NegotiationFailed`) and a reconnect when the start races bluetoothd's auto-reconnect is the firmware's (PebbleOS `22900ba56`, fixed in 4.48.3), not stoandl's. Optional race step: stop stoandl, `bluetoothctl disconnect <MAC>`, and start it again as the link comes back. |
| 5.33c | First pair | `stoandl watch unpair <name>`, forget the phone on the watch, `stoandl watch pair` | Pairs and connects as in 5.32e; a test notification arrives. |
| 5.33d | Suspend, resume, out of range | desktop suspend/resume; phone Mode A (5.32h2); walk out of range and back | The link comes back each time without a daemon restart, and notifications follow. |
| 5.33e | Classic watch | a bonded Time Steel: restart the daemon; then open a pairing window (`stoandl watch pair`) | Reconnects over RFCOMM as in §5.22. During the window the bonded classic watch stays in `stoandl watch list`: the fork's extra Classic branch in the device factory was dropped as redundant (it had hidden known classic watches during an inquiry). |
| 5.33f | PKJS | the §5.23a rows, plus an app that reuses one `XMLHttpRequest`, and a timeline-pin app (its XHR to the timeline API is intercepted) | `Pebble JS Bridge initialized.`; the reused XHR's second request completes; the intercepted XHR's `onload` fires and the pin appears. No `TypeError` from a call into the host (`Pebble`, XHR, `localStorage`): watchapp JS now reaches only an allow-list of host methods (before, any Java method, `Runtime.exec` included). |
| 5.33g | Datalog | §5.8 with the test watchapp | Records arrive as before. Batches come from upstream's `thirdPartyEvents` now: malformed ones are dropped, and health tags are consumed only for the system app. |
| 5.33h | Firmware | §5.11, including 5.11e–5.11h | As there. |
| 5.33i | Weather, non-ASCII name | `weather.locations = München:48.137:11.575`, `stoandl weather`, on fw ≥ 4.34 | The Weather app shows München with fresh data. The record's string length now counts UTF-8 bytes (upstream `cf8f33e4`); before, the watch rejected such a record and kept the old data. |
| 5.33j | New watch prefs | `stoandl settings dnd`, `stoandl settings light`, `stoandl settings language` | Listed: `dndWeekdaySchedule`/`dndWeekendSchedule` (type `schedule`, `00:00-06:00`) and their `…Enabled` bools, `dndAutoDismiss` (fw ≥ 4.37), `lightPreset`, `lightDynamicMode`, `language`. Gone: `langEnglish`, `lightDynamicIntensity`, `dynBacklightMinThreshold`. `settings set dndWeekdaySchedule 22:30-07:00` plus `settings set dndWeekdayScheduleEnabled true` puts the watch in Quiet Time at 22:30 on a weekday. A `watch.langEnglish` line left in stoandl.conf logs `Unknown watch pref 'langEnglish' in config — ignoring`. **Record:** does a `lightPreset` written from the host apply its backlight bundle, or only store the value? *Answered from the firmware source (review 7):* before PebbleOS 4.48 it is only stored; from 4.48.0 (3af373d83) it applies its bundle at once (5.98c). |
| 5.33k | Health | 5.219 and 5.219d; after a synced night, the watch's sleep card | The sleep card shows plausible typical bedtime and wake times (upstream `7de45f8a`/`42cbc5a4`; before, epoch seconds and zero typicals). |
| 5.33l | Quick wired-feature pass | 5.239 (battery, screenshot, language list, music from the watch), plus a calendar reminder | Each still works. A calendar reminder now offers Dismiss/Snooze on the watch (upstream `d1cffc9e`). |

## 5.34 Desktop notification reply, portal/GTK notifications, server restarts  ✅ Signed off by daily use (2026-12-16)

Plasma packages with the patch (phone): `plasma-workspace` + **`plasma-workspace-libs`** 99996.7.5-r100
(install every installed `plasma-workspace*` subpackage together — the code is in `-libs`) and
`plasma-mobile` 6.7.5-r101, from `builder:~/alpine-build/out/` (signed with the builder key
`op6@localhost-6abb912a`). Restart the session afterwards. Check:
`gdbus introspect --session --dest org.freedesktop.Notifications --object-path /org/freedesktop/Notifications | grep -A3 InvokeReply`.

OnePlus 6, 2026-09-30 22:45: **a** passed (patched Plasma), and **b** passed with a synthetic sender
(`reply-test.py`, a notification with an `inline-reply` action) instead of NeoChat: `NotificationReplied('Ok')`
8.6 s after posting. NeoChat's own row needs its patched build (r100).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.34a | Capability probe | start the daemon on the patched Plasma; then on stock Plasma; then on GNOME | Log once per server: `Notification server :1.N: InvokeAction=true, InvokeReply=true` (patched) / `InvokeReply=false` (stock) / no line or both false (GNOME). |
| 5.34b | Reply from the wrist | NeoChat (native package) message arrives; on the watch open it → **Reply** → pick a canned reply | Watch shows *Sent*; the room gets the message from your account; log `Replied to D-Bus notification N`. The desktop/phone popup goes away (reason 3). |
| 5.34c | Reply while locked | as b with the phone locked and the display off (Mode A or B, §5.32) | Same result: replies are sent while locked. With plasma-mobile r101 the notification keeps its reply action after the popup timed out / with the display off (before: gone after ~0–5 s). |
| 5.34d | No Reply without the patch | stock plasma-workspace, or GNOME | The NeoChat notification on the watch has no Reply action (only Mute/Dismiss and, on stock Plasma, the app's other actions). |
| 5.34e | App actions | Telegram Desktop message on Plasma | The watch lists *Mark as read* (and at most three app actions); choosing it marks the chat read; log `Invoked action 'mail-mark-read' …`. No action named after the reply ever appears as a plain action. |
| 5.34f | Canned list | `stoandl daemon set notification.canned_replies "On my way, Later"` (or the GUI), new message | The Reply list shows exactly *On my way*, *Later* (live, no restart). Empty value → the firmware's five. A very long list is cut after the last whole item that fits 512 bytes. |
| 5.34g | Late reply | receive a message, dismiss it on the phone/desktop, then Reply on the watch | Watch shows *Already closed* (since §5.36e; before: *Failed*); nothing is sent; one INFO `Reply on … refused: notification N was closed`, no stack trace. |
| 5.34h | Server restart | `systemctl --user restart plasma-plasmashell` (desktop) or `kquitapp6 plasmashell; plasmashell &` | Log `Notification server gone: :1.A`, then `Notification server appeared: :1.B` (a restart passes through "no owner"), and `Notification server changed (:1.A → none): dropped N desktop route(s)`; a new notification afterwards reaches the watch (before: silence until stoandl restarted). A wrist Dismiss/Reply on a notification from before the restart does nothing to new notifications. |
| 5.34i | Flatpak app on Plasma ≥ 6.7 | Flathub NeoChat (or any Flatpak messenger) posts a notification | It reaches the watch once, with the app's name from its `.desktop` file; wrist Dismiss removes it from plasmashell (log `Removed portal notification …`). |
| 5.34j | GApplication app on GNOME | Fractal / Chatty / `gapplication` test app posts a notification | Reaches the watch once (a portal notification forwarded to `org.gtk.Notifications` too — not twice); wrist Dismiss removes it (log `Removed GTK notification …`). |
| 5.34k | GNOME dismiss of a live notification | NeoChat or Telegram on GNOME (not `notify-send`), dismiss on the wrist | The desktop notification disappears; log `Closed D-Bus notification N via GNOME Shell` (the relay refused the direct close). |
| 5.34l | Extension reply list | Matrix extension message → Reply | The extension's own canned list if it sends one; otherwise `notification.canned_replies`. |

## 5.35 OnePlus 6 handoff 2026-10-01: dialer, Bluetooth off, transient, contacts, monitor at login  ✅ Signed off by daily use (2026-12-16)

Off-device: daemon tests `DialerAppTest`, `ContactResolverTest`, `NotificationParsingTest` (transient
hint). Rows marked *desktop* need a Bluetooth power cycle: not on the OnePlus 6 before kernel r10.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.35a | SMS reach the watch on Plasma Mobile (N1) | No `call.dialer_apps` line in `stoandl.conf` (or `stoandl daemon get call.dialer_apps` → `calls`); receive an SMS | `Notification queued for watch: Spacebar – …`, and the SMS shows on the watch. No `Suppressed dialer notification` line. |
| 5.35b | Missed call still alerts (N1) | GNOME Calls (or Plasma's Phone) as the dialer; call the phone and hang up unanswered | While it rings: the native call screen, and `Suppressed dialer notification from Calls during a call` (GNOME Calls only). After the call: `Notification queued for watch: … – Missed call`, the watch buzzes, plus the missed-call pin. |
| 5.35c | Adapter off is detected (N2, N3) — *desktop* | Watch connected; `bluetoothctl power off`; wait 5 min with the host awake; `stoandl watch list`; then `bluetoothctl power on`. Repeat with `rfkill block bluetooth` / `unblock`. | One INFO `Bluetooth adapters: hci0 off` (`off-blocked` for rfkill). For the 5 min: no `Connect() pending/failed` lines and no bluetoothd `Host is unreachable`. `watch list` ends with `Bluetooth is off — …`; the GUI shows Bluetooth off. After power on: `Bluetooth adapters: hci0 on` and the watch reconnects within ~10 s. The bond is untouched (`bluetoothctl info <mac>` → `Paired: yes`). |
| 5.35d | Adapter off at start (N3) — *desktop* | `bluetoothctl power off`; `systemctl --user restart stoandl`; wait 1 min; `bluetoothctl power on` | `Bluetooth adapters: hci0 off` at start, no `Connect()` loop; the watch connects after power on. |
| 5.35e | Adapter removed and re-added — *desktop* (or the phone after r10) | Watch connected; reload the driver (`btusb` / `hci_uart`, see deep-sleep.md) | `Bluetooth adapters: no adapter`, then `… hci0 on`; `BlueZ GATT application re-registered … after adapter power-cycle`; the watch reconnects and notifications arrive (PPoG works). |
| 5.35f | Transient notifications stay on the desktop (N5) | `notify-send --transient a b`; `notify-send a b`; then `stoandl notif filter add '^a$' allow` and the transient one again; remove the filter | First: `Transient notification from notify-send not forwarded`, nothing on the watch. Second: on the watch. With the allow filter: the transient one reaches the watch. |
| 5.35g | Contacts from Plasma's phonebook (N7) | No `contacts.vcard_paths` line; a contact in `~/.local/share/kpeoplevcard/own/*.vcard`; call from its number | `Contact index loaded: N number(s) from M file(s)` with M ≥ 1; the watch's call screen shows the contact's name. |
| 5.35h | Notification monitor at login (N8.1) | Reboot (or log out and in) with the daemon enabled; look at the first minute of `journalctl --user -u stoandl` | If the shell isn't up yet: `No owner of org.freedesktop.Notifications yet … waiting for a notification server`, then `Notification server appeared: :1.N` (no rebuild since §5.36a). **No** `FatalException … EOFException` ERROR and no `BecomeMonitor connection lost`. A notification right after login reaches the watch. |
| 5.35j | Quieter suspend races (N6 S5, N8.4/5) | A day in Mode A on the phone | No WARN/ERROR for `StartNotify failed: Disconnecting`/`Not Connected`, `service discovery failed … Disconnecting`, `already done cleanup`, `couldn't send PPoG reset on close … not configured`, `MTU property unavailable` or `PhoneContactsSyncer - No permission` (all DEBUG now). |
| 5.35k | Small log fixes (N8.6–8) | Restart with `power.screen_gate = true` still in the config; `stoandl daemon set call.dialer_apps calls` | Start: `BT Classic transport on (BR/EDR inquiry only while a pairing window is open)` and a WARN `power.screen_gate is no longer read …`. The `daemon set` logs INFO `Config call.dialer_apps: '…' → 'calls'`. |

## 5.36 OnePlus 6 handoff 2026-10-01b: the monitor follows the notification server  ✅ Signed off by daily use (2026-12-16)

The monitor's server rules name `org.freedesktop.Notifications` (the bus follows its owner) and its
`NameOwnerChanged` rule has no `sender=` key: dbus-broker never passes a sender-narrowed `arg0` rule to a
monitor, so before this fix stoandl, started before plasmashell, never saw the server (B1). Check the bus
with `pgrep -a dbus-broker`. Off-device: `NotificationMonitorStateTest` (two callers with the same serial,
owner transitions, the call that activates the server); tests 1, 1b and 2 below passed on a private
dbus-daemon bus with an activatable mock server (2026-10-01).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.36a | Server after stoandl, phone (B1) | Reboot; do **not** restart stoandl; send a NeoChat message or an SMS | `No owner of org.freedesktop.Notifications yet …`, then `Notification server appeared: :1.N` within ~1 s of `Started dbus-:1.1-org.freedesktop.Notifications@0.service`; the first message gives `Notification queued for watch` and shows on the watch. |
| 5.36b | Server after stoandl, desktop (B1) | `systemctl --user stop plasma-plasmashell`; restart stoandl; wait for `No owner … yet`; `notify-send T0 B &` (it waits on the activation); `systemctl --user start plasma-plasmashell` | `Notification server appeared: :1.N`, and **T0 itself** gives `Notification queued for watch: notify-send – T0`; a later `notify-send T B` too. |
| 5.36c | Server restart (B1) | as §5.34h, on dbus-broker | `Notification server gone: :1.A`, `Notification server appeared: :1.B`; the next notification reaches the watch; a wrist Reply on a fresh one still works. No `BecomeMonitor connection lost`. |
| 5.36d | dbus-daemon regression | 5.36b and c on a dbus-daemon session (Debian/Ubuntu) | Same lines and results. |
| 5.36e | Refused wrist reply (B5) | as §5.34g: answer a message on the phone, then Reply to it on the watch | The watch shows *Already closed* with the failed icon (note what the Time 2 shows, and whether it shows the text at all); the journal has one INFO `Reply on … refused: …` and no WARN with a stack trace. |
| 5.36f | DEBUG without the packet firehose (B3) | One hour on the phone in Mode B with `STOANDL_LOG=DEBUG`; then 10 min with `STOANDL_LOG=TRACE` | DEBUG: no `sendData: emitting PropertiesChanged`, `WriteValue: N bytes`, `inbound pebble protocol packet`, `sending …`, `sendPacketImmediately`, `dynamicQuery: refreshing` or `Found N sleep entries` lines; `SleepGuard`, connect/drop and catch-up lines still there; stoandl well under the 66 % of the user journal it had (target < 20 %). TRACE: the packet lines are back. |

## 5.37 OnePlus 6 handoff 2026-10-02: Quiet Time pause, connection-parameter log  ✅ Signed off by daily use (2026-12-16)

`power.quiet_time_link_off` keeps the watch disconnected during the watch's scheduled Quiet Time
([deep-sleep.md → Quiet Time pause](docs/deep-sleep.md#quiet-time-pause)); libpebble3's
`WatchConnector.holdDisconnected` holds the link off in memory, and paused time doesn't count towards the
notification catch-up window. Off-device: `QuietTimeScheduleTest` (the watch's schedule rule, the
interruptions mask), libpebble3 `WatchManagerJvmTest` (a hold before init and during retries),
`NotificationCatchUpTest` (windows across pauses) and `ConnectionParamsTest` (no `{0x00,0x01}` write,
with or without the characteristic). Watch address in the examples: `ED:86:0A:D4:B3:49`.
For the btmon rows, `sudo btmon -w …` runs alongside (C5.2 of the handoff).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.37a | Pause starts | `stoandl daemon set power.quiet_time_link_off true`; set a weekday window that is active now (e.g. `stoandl settings set dndWeekdaySchedule 10:00-10:30`, `dndWeekdayScheduleEnabled true`; weekend window on a weekend), interruptions *All off*; display off for 10 min, then wake the phone over ssh only | Journal: `Quiet Time: watch connection paused until 10:30` once, and libpebble3 `holding every watch disconnected (Quiet Time)`; `bluetoothctl info ED:86:0A:D4:B3:49` shows `Connected: no`. btmon: no `LE Set Scan Enable: Enabled`, `LE Create Connection` or `LE Extended Create Connection` until the window ends. |
| 5.37b | Catch-up after the pause | During the window (ask the user first) send two bench-room messages a few minutes apart; then let the window end | At the first wake after the end: `Quiet Time: watch connection back on (Quiet Time over)`; the watch reconnects and `Notification catch-up: sending 2 unsent notification(s) created after …` (a time before the pause began); both show on the watch with their original times. |
| 5.37c | Display on ends it | In a paused window, turn the display on | Within ~5 s `… back on (display on)`; the watch reconnects within ~10 s. Display off again for 10 min: paused again. |
| 5.37d | Restart inside the window | Paused, display off: `systemctl --user restart stoandl` | The new run logs `paused until …` before libpebble3's first connect; no `Requesting connection` / `connected and services resolved` until the window ends. |
| 5.37e | Restart outside | Window not active: restart | Connects as usual; no `Quiet Time` line. |
| 5.37f | Calls may interrupt | Set *Quiet Time interruptions* to *Phone calls* (`dndInterruptionsMask`) | One INFO `Quiet Time: watch connection stays on — calls may interrupt Quiet Time` per window; no pause. |
| 5.37g | Switch off while paused | `stoandl daemon set power.quiet_time_link_off false` | Within ~5 s `… back on (switched off)`; the watch reconnects. GUI: the switch appears under Deep sleep as *Pause watch connection during Quiet Time*, and applies live. |
| 5.37h | A night with the switch on | Weekday window e.g. 23:00–07:00, phone on the bench all night | BT UART wakes ≈ 0/h inside the window (journal times from the `paused`/`back on` lines); average current inside the window ≈ night5 (handoff C5.3). Watch alarms still ring. |
| 5.37i | Connection-parameter log (C1) | Any connect of a Time 2, `STOANDL_LOG=DEBUG` | Once per run: `watch has no PPS Connection Parameters characteristic (Core firmware) — the watch manages the link parameters itself`; no `connection params not set up` line any more. (Builds before 2026-10-05 had no `ConnectionParams` logger in logback, so the line never showed.) |
| 5.37j | Leftover connection-parameter keys | Restart with `ble.conn_params = off` (as the old conf.example shipped it) and `ble.conn_params_fast = 15,15,0,6000` still in the config; `stoandl daemon get ble.conn_params`; GUI → Settings → Deep sleep | Start: one WARN `ble.conn_params and ble.conn_params_fast are no longer read …`; the daemon starts normally. `get`: `No config key 'ble.conn_params'`. Deep sleep shows four rows, no connection parameters. |
| 5.37l | Quiet Time schedules (fw ≥ 4.42) | Time 2 on fw ≥ 4.42: the 5.37a set-up with a schedule instead of the weekday window, e.g. `stoandl settings set qtSchedule2 Wed 22:00-07:00` on a Wednesday (see 5.81d) | As 5.37a: `paused until 07:00` from Wednesday 22:00 (display off 10 min), still paused at Thursday 02:00, `back on (Quiet Time over)` at Thursday 07:00. |
| 5.37k | Pause waits for a sync | As 5.37a, then a moment before the display has been off 10 min, trigger a sync with `stoandl weather sync` (or a calendar change) | DEBUG `Quiet Time: pausing the watch connection once this is delivered: … to sync: blobdb:<watch>=N` while pins go out; `paused until …` only after the last `insert: Pin …`/`insert: Weather …`. |

## 5.38 OnePlus 6 handoff 2026-10-02c: a withdrawn call stops ringing on the watch  ✅ Signed off by daily use (2026-12-16)

`ModemManagerCallMonitor` handles ModemManager's call signals one at a time, in bus order
(`ModemCallState`). Before this, each signal was handled in its own coroutine, and a slow `CallAdded`
(the first contact-index load) could finish after the call's `StateChanged →7` and `CallDeleted`. The
watch then rang for a call that no longer existed. Off-device: `ModemCallStateTest` (the
handoff's signal order with a 300 ms lookup). Log: `tail -f /tmp/stoandl.log | grep -iE "ModemManager|Call |hangup|missed"`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.38a | Call withdrawn at once | With MultiSIM, answer an incoming call on the other phone within a second (or have the caller hang up while the phone starts ringing) | The watch stops ringing within 1 s of ModemManager's `call state changed: … -> terminated` (journal), or never starts. The log order is `CallAdded`, `StateChanged …3→7`, `CallDeleted`, and any `Call 0: state=3` line comes before the `3→7` line. No `Hangup(…) failed` WARN. A missed-call pin on the watch (kde-telephony-daemon's own `Missed call` notification may show as well, as for any missed call). |
| 5.38b | Contact index at start | Restart stoandl, wait for startup, then call the phone | `Contact index loaded: …` is logged at startup, not at the first `CallAdded`; the caller's name shows. |
| 5.38c | Regression: 5.7–5.12 | Ring, answer from the watch, hang up from the watch, decline, dial out, restart mid-call | As in 5b. |

## 5.39 Notification layout: app name placement, markup  ✅ Signed off by daily use (2026-12-16)

The watch draws a card as Title (bold) → Subtitle (the largest bold font) → LocationName (small) → Body
→ time, and the host only picks which text goes where. stoandl used to send the app name as the
subtitle; `notification.app_name` (`small` default, `subtitle`, `off`) and a per-app override
(`NotifSetAppName`, stored in `<configDir>/notification-app-name`) now decide. `Notify` bodies, and
portal ones xdg-desktop-portal-kde shows (Plasma ≤ 6.6), are converted from markup to plain text.
Off-device: `NotificationLayoutTest`, `AppNamePlacementsTest`, `NotificationMarkupTest` and the
`notification.app_name` case in `ConfigSchemaTest`; the GUI's mock smoke run logs each watch-card
preview (`stoandl-smoke: preview <placement>: title=… | small=… | …`). Use a Time 2 (Large text, where
the subtitle font is biggest) and NeoChat in a group room; `Notification queued for watch: NeoChat –
<title>` tells NeoChat's live format (title = room, body = `Sender: text`) from its push format (title =
`Sender (Room)`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.39a | Default: small line | No `notification.app_name` line; a NeoChat group message | Card: room (bold), a small regular "NeoChat", then `Sender: text`. No large bold "NeoChat". |
| 5.39b | Subtitle (old look) | `stoandl daemon set notification.app_name subtitle` (no restart); another message | "NeoChat" is back as the large bold line under the room. `stoandl daemon get notification.app_name` → `Subtitle`. |
| 5.39c | Off | `stoandl daemon set notification.app_name off`; another message | Room, then the message; no app name anywhere; icon and colour unchanged. Set it back to `small`. |
| 5.39d | Never twice | `notify-send -a Demo Demo "body"` | Title "Demo", body, no "Demo" line below it, in all three settings. |
| 5.39e | Per-app override (CLI) | `stoandl notif style neochat --app-name off`; `stoandl notif list`; a NeoChat message; then `--app-name default` | `ok:App name for NeoChat: off`; the list shows `off` in APP NAME (— for every other app); the card has no app name while other apps still show the small line. After `default`: `ok:App name for NeoChat follows notification.app_name`, the list shows —, the small line is back. `stoandl notif style neochat --app-name huge` → `error:Unknown app-name placement 'huge' (use small\|subtitle\|header\|off\|default)`. |
| 5.39f | Override survives a restart; per_app gate | Set NeoChat to `subtitle`, `systemctl --user restart stoandl`; then `stoandl daemon set notification.per_app false` | After the restart NeoChat still shows the large bold app name (`App-name overrides: 1 loaded from …/notification-app-name`). With per_app off it follows the global setting again. Set per_app back on. |
| 5.39g | Combined flags | `stoandl notif style neochat --color Red --app-name small` | Two `ok:` lines (style, then app name); both apply. `--app-name` alone does not touch colour/icon/vibe. |
| 5.39h | Extension with its own subtitle | Matrix extension, a group message (title = sender, subtitle = room) | Sender (bold), room (large bold), small "Matrix", text. With `subtitle`: no "Matrix" (the room keeps the slot). In a DM (no subtitle) with `subtitle`: "Matrix" as the subtitle. |
| 5.39i | Entities from NeoChat | Send `Tom & Jerry <3 "quotes" it's` in a NeoChat room (a native NeoChat; a Flatpak one is 5.39k/5.39n) | The watch shows exactly that text; no `&amp;`, `&lt;` or `&quot;`. |
| 5.39j | Markup from other apps | `notify-send -a Demo T 'a <b>bold</b> <a href="https://example.org">link</a><br>line 2 &amp; a < b'` | Body: `a bold link`, then on the next line `line 2 & a < b`. Plasma's popup shows the same text (GNOME Shell renders only `<b>`/`<i>`/`<u>` and shows the rest raw). |
| 5.39k | Portal / GTK bodies untouched | A Flatpak app on Plasma ≥ 6.7, or a GApplication app on GNOME, whose body contains `&amp;` literally (e.g. `Tom & Jerry` from a Flatpak NeoChat, which escapes every message) | The watch shows `&amp;` as the desktop does (those bodies are plain text). |
| 5.39l | Notification list preview | On the watch: Notifications app, after 5.39a | The NeoChat row's second line is the start of the message (it was "NeoChat" while the app name was the subtitle). |
| 5.39m | Firmware-update card | With a firmware update pending (§5.11): for each `notification.app_name` (`small`, `subtitle`, `off`), `stoandl daemon set notification.app_name <value>`, then `systemctl --user restart stoandl` and let the watch reconnect (the alert is sent once per version per daemon run, §5.11b). Set it back to `small` afterwards | "Firmware update" (bold), "stoandl" as a small line / the subtitle / not at all, then the text and the Update action. |
| 5.39n | Portal bodies on Plasma ≤ 6.6 | A Flatpak NeoChat on Plasma ≤ 6.6 (xdg-desktop-portal-kde shows portal notifications): send `Tom & Jerry <3` | The watch shows `Tom & Jerry <3` as the desktop popup does; no `&amp;`. |
| 5.39o | Global choice on the Alerts page (GUIs) | Kirigami: Alerts → Forwarding → "App name on the watch"; pick Subtitle, Off, then Small line, each followed by `stoandl daemon get notification.app_name` and a NeoChat message. Then set it on Settings → Daemon configuration and go back to Alerts | The row opens on the stored value. Each pick toasts `App name · <choice>`; `get` agrees and the next message follows it. After the change on Settings, Alerts shows the new value. |
| 5.39p | Alerts preview, light and dark | Same row, in the light and then the dark theme | The card under the row follows each pick at once. It shows a #FF0055 banner with a bell, "Family" in bold, then "NeoChat" as a small line (Small line), a large bold line (Subtitle) or nowhere (Off), then "Alice: are we still on for tonight?" and "now". In both themes the card is white with black text and nothing is cut off. A screen reader reads "Watch preview: Family, NeoChat, …" and where the app name is. |
| 5.39q | Per-app choices and preview (GUIs) | Kirigami: Alerts → NeoChat → its dialog: pick Notification color Blue, then Yellow; pick App name Subtitle, Off, Default, then Subtitle again, each followed by a NeoChat message and `stoandl notif list`; close and reopen the dialog. Then `stoandl notif style neochat --color Yellow` and reopen it | The card under App name shows "NeoChat". The banner turns blue with a white bell, then yellow with a black bell. The name moves as in 5.39p, and Default shows the Alerts choice, which the row's text names ("Default follows the Alerts page, now Small line."). Each App name pick applies to the next message and the list agrees (— after Default). On reopening, the colour combo shows Yellow and App name shows Subtitle, with "NeoChat" as the large bold line in the preview (the open-time preselection; Kirigami's colour combo used to show Default). After the CLI `Yellow` (pure yellow, not the dialog's Yellow = `ChromeYellow`) the GUI shows the colour as Default with a #FF0055 banner. Kirigami: the dialog opens without jumping and stderr has no `Binding loop detected for property "y"`. Set both back to Default. |
| 5.39r | Preview matches the watch | After 5.39p, with each choice in turn, send a NeoChat message | The watch shows the lines in the preview's order, and the app name is on the same line as in the preview. Fonts and line breaks are only approximate. |

## 5.40 Watchapp settings pages served by the daemon  ✅ Signed off by daily use (2026-12-16)

`OpenConfig` used to return the app's raw config URL. A Clay page is a `data:` URL (WarnWeather's is
1.4 MB), which the GUIs showed as a percent-encoded error toast, and the GUIs never handed Save back to
the app. The daemon now serves the page on `127.0.0.1` under a random token, with
`pebblejs://close` rewritten to its own `/close?` endpoint, and passes Save to the app itself
(`ConfigPageServer`). An injected script sends Save with `fetch` instead of navigating (Navigation
API), so the tab keeps one history entry and may close itself. Headless Chromium 152 on the phone
closed the tab and delivered the settings; the can't-close fallback (5.40b2) is untested. `WebviewClose` is gone; the CLI and the GUI only open the URL. Off-device:
`ConfigPageServerTest`. Log: `tail -f /tmp/stoandl.log | grep -E "OpenConfig|Config page"`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.40a | Clay page from the GUI (the op6 report) | Kirigami on the phone: Apps & Faces → WarnWeather (or any Clay face) → Settings | The browser opens `http://127.0.0.1:<port>/<token>/?return_to=…` and shows the settings page, not a toast full of `%3C!DOCTYPE`. Log: `OpenConfig: got data:text/html;charset=utf-8 page (1442 KiB)`; no megabyte-long log line. |
| 5.40b | Save reaches the watch and the tab closes | In 5.40a change a value, press Save | The page's own "saved" toast, then the tab closes by itself (Chromium; the browser window too if it was the only tab). Log: `Config page for <uuid> closed (settings saved)`; the face picks up the value (AppMessage). |
| 5.40b2 | Tab that can't close itself | Open the URL from 5.40a by pasting it into a tab that already shows another page, then Save. Then Firefox and GNOME Web (they auto-close only if they have the Navigation API) | The tab stays and shows "Settings saved — you can close this tab."; the settings still arrive once. A browser without the Navigation API navigates to the same text. |
| 5.40c | Token is single-use | Reload the saved tab, or open its `…/close?` URL again | "This settings page has already closed." The app gets nothing a second time. |
| 5.40d | Reopen replaces | Open the settings twice without saving, Save in the first tab | First tab: "This settings page has expired. Open it again." The second tab still works. |
| 5.40e | Loopback only | While a page is open: `ss -ltnp \| grep java` on the phone; from another machine, `curl http://<phone-ip>:<port>/` | Listens on `127.0.0.1:<port>` only; the remote curl is refused. About a second after the last page closes the port is gone. |
| 5.40f | http(s) config page | An app whose config URL is a website (not Clay); change a value, Save | Images/scripts load (`<base>` = the site), the page reads its current settings from the URL's query/hash, and Save arrives as in 5.40b. |
| 5.40g | CLI | `stoandl config "<app>"` | Prints `Config URL: http://127.0.0.1:…` and opens it, then exits; Save still reaches the watch (the daemon, not the CLI, receives it). |
| 5.40h | IPv4 loopback under the system address order | Since main() sets `java.net.preferIPv6Addresses=system`: open a page as in 5.40a, then `ss -ltnp \| grep java` | The page loads and Save arrives as in 5.40b; the server listens on `127.0.0.1:<port>`, not `[::1]` (that would refuse the `127.0.0.1` URL). Same for a plugin's OAuth redirect (5.48l): `127.0.0.1:47811` while the sign-in waits. |

## 5.41 GeoClue only while a fix is wanted  ⚠️ PARTLY VERIFIED (old 1-min idle: 5.41a, 5.41e on the op6, 2026-10-08/09; the stop at the answer is unverified)

The GeoClue client used to start at EXACT accuracy on first use and stay started for the life of the
daemon, which kept the phone's modem GPS on (`gps-nmea` in `mmcli -m any --location-status`).
`GeoClueLocationProvider` now starts a client per request at the accuracy asked for (weather:
neighborhood; watchapps: street, or exact with `enableHighAccuracy`), waits within the timeout (awake and
wall-clock time) for a fix inside that level's radius (exact 100 m, street 1 km, neighborhood 5 km, city
15 km; the best one so far when time runs out), reuses an accurate-enough fix within `maximumAge` while
stopped, and stops the client right after the answer. Only `watchPosition` ticks at most 60 s apart keep it
(interval + 5 s), only at their own level (a new client starts with no linger, and a street tick answered by
a GPS client doesn't extend it), and a request without that linger, or a cancelled one, never cuts a kept
client short. A cached fix gives way to a less accurate later one only after an hour. The 1-minute idle
before kept the op6's GPS on ~64 s per WarnWeather fix that took ~4 s (19 sessions on 2026-10-22, 1085 s
awake), and each running client re-queried BeaconDB on every resume. GeoClue's first location is often a
±25 km guess even at exact: the op6 handed that to WarnWeather three times on 2026-10-09 while the GPS fix
came seconds later. Weather and watchapps share one provider (`GeoClueProviders`, keyed by
`weather.gps_desktop_id`, its only owner) and so one fix cache; each client has its own private system-bus
connection. Off-device: `GeoClueLocationProviderTest`, `GeoClueProvidersTest`. Log (`STOANDL_LOG=DEBUG`):
`grep GeoClue /tmp/stoandl.log` (`GeoClue client stopped (<level>, ran N s)`, `GeoClue: cached <level> fix
answers (age …)`). On the phone: `/home/vscode/.cache/power-measure/gps-exact.sh` and `gps-city.sh`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.41a | Weather: neighborhood level, then off | `weather.gps = true`; restart; wait 15 s; `busctl --system tree --list org.freedesktop.GeoClue2`; `mmcli -m any --location-status` | `GeoClue client started at neighborhood`, `Weather updated: 1/1`, `GeoClue client stopped (neighborhood, ran N s)` with N ≤ 10 right after the fix; no `/Client/N` left; `gps-nmea` not enabled. (Old 1-min idle at city level ✅ op6 2026-10-08.) |
| 5.41b | Watchapp, normal accuracy | `geolocation.enabled = true`; a PKJS app calling `navigator.geolocation.getCurrentPosition` without options or with `enableHighAccuracy: false` (the 5.12 test app; WarnWeather's "Using GPS" asks exact, see 5.41c) | `started at street`, the app gets a position (no `gps_1` error), `stopped (street, ran N s)` right after the fix; `gps-nmea` stays off. |
| 5.41c | Watchapp, high accuracy | An app with `enableHighAccuracy: true` (WarnWeather's "Using GPS", `maximumAge: 0`) outdoors | `started at exact`; `gps-nmea` enabled while it runs; `stopped (exact, ran N s)` with N ≈ the fix time (was ~64 s), and off again at once. `gps-exact.sh` over an idle day: gps_on per session ≈ fix time + < 0.5 s. |
| 5.41d | First fix waits | Cold start (no recent fix), app requests location | The app gets a position on its first request (up to its `timeout`, 30 s when unset) instead of an immediate `No location fix available`. |
| 5.41e | Watch linger, suspend while held | A sports app (or test app) calling `watchPosition` at ≤ 60 s; then `clearWatch`, or suspend the phone with the watch open and wake it after 5 min | One `started` for the whole watch (no start/stop per tick); after `clearWatch` it stops interval + 5 s after the last tick, also when the `clearWatch` lands while a tick waits for a fix (no `GeoClue didn't answer or refused` WARN). Across a suspend the linger counts wall-clock time: on resume the client stops at once (`stopped` right after the kernel's `PM: suspend exit`, or SleepGuard's `resumed` under `STOANDL_LOG=TRACE`) if the linger has passed. (Old 1-min idle ✅ op6 overnight 2026-10-08/09.) |
| 5.41f | Accuracy, not the first fix | WarnWeather ("Using GPS", exact) outdoors with no recent fix | `GeoClue exact fix: ±N m` with N ≤ 100 (not `±25000 m`), or `no exact fix within …, using the best one` indoors after the timeout; weather's `neighborhood fix` ≤ ±5000 m. |
| 5.41g | One cache for weather and watchapps | `weather.gps = true`, `geolocation.enabled = true`, WarnWeather active; watch the log over two hours | A weather refresh within 45 min of a WarnWeather exact fix logs `GeoClue: cached neighborhood fix answers (age N min, ±… m)` and starts no client, also after a WarnWeather request that timed out indoors with `using the best one: ±25000 m` in between; never two GeoClue clients at once (`busctl --system tree --list org.freedesktop.GeoClue2` shows at most one `/Client/N`). Toggling `weather.enabled` off and on doesn't break the next watchapp request. |
| 5.41h | Neighborhood on LTE | Wi-Fi off, at work, an LTE day; then `/home/vscode/.cache/power-measure/gps-city.sh "<day> 07:00" "<day> 17:45"` | Weather's lookups end with a fix (the cell, often from GeoClue's local map) instead of `no … fix within …, ±25000 m`; each client lives ≤ ~10 s of wall time. Targets against 2026-10-22 (20 city sessions, client_life_s 2907, net_wakes_while_alive 165, 17 × ±25000 m): ≤ 11 sessions, client_life_s < 200, net_wakes_while_alive ≤ 20, cache_hits > 0. |
| 5.41i | GPS only for the request that asked | A test app with `watchPosition` (`enableHighAccuracy: false`, 30 s), then `getCurrentPosition({enableHighAccuracy: true})` from it or another app while the watch runs | `stopped (street, …)`, `started at exact`, then `stopped (exact, ran N s)` right after the one-shot's answer (not at `clearWatch`); the next tick logs `started at street`. `gps-nmea` is on only for the one-shot. Offline: `GeoClueLocationProviderTest`. |

## 5.42 Notification parity: history actions, desktop → watch dismissal  ✅ Signed off by daily use (2026-12-16)

stoandl now advertises capability bit 3 (`SupportsTwoWayDismissal`; the firmware's ExtendedNotificationService),
without which the firmware hides every action on a notification opened from its Notifications app
(`WatchClaims`). Routes are kept 7 days / 2000 items instead of only until the popup closes. A notification
dismissed on the desktop or phone is retracted on the watch (`notification.sync_dismissals`, default on):
libpebble3's STATE_READ flag, which is the firmware's dismissed status bit. Off-device: `DismissalSyncTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.42a | Actions from history | `notify-send -A ok=OK hi there` on Plasma (or a NeoChat message); let the popup time out; open it from the watch's Notifications app, press Select | The action menu lists the app's actions, Mute and Dismiss. Dismiss closes the desktop notification. |
| 5.42b | Reply from history | 5.42a with a NeoChat message on Plasma with InvokeReply (the phone) | Reply shows the canned list; the text reaches NeoChat. |
| 5.42c | After a daemon restart | send a notification, `systemctl --user restart stoandl`, act on it from the history | Dismiss works; Reply or an app action shows "Not supported", no crash. |
| 5.42d | Classic watch | 5.42a on the Time Steel | As 5.42a. |
| 5.42e | Dismissed on the desktop | send a notification, dismiss it in the GNOME message list or Plasma's history | The watch copy leaves its notification list within a few seconds. Log: `Notification <id> dismissed elsewhere; cleared on the watch`. |
| 5.42f | Popup timeout only | send a notification, let the popup expire, don't touch it | The watch keeps it. |
| 5.42g | Read in the app | a NeoChat message, then read it in NeoChat on the phone (NeoChat withdraws the notification); or a Matrix extension message read elsewhere (re-runs 5.27i) | The watch copy clears. |
| 5.42h | No echo | dismiss on the wrist | The desktop notification closes; the log shows no `dismissed elsewhere` line for that item. |
| 5.42i | Switch off | `stoandl daemon set notification.sync_dismissals false` (or the GUI toggle), repeat 5.42e | The watch keeps the notification. |

## 5.43 Calendar knobs and music seek  ✅ Signed off by daily use (2026-12-16)

libpebble3's calendar options are now stoandl keys (`calendar.reminders`, `calendar.show_declined`,
`calendar.reminder_vibe`), projected live into its config (`libPebbleConfigOf`). MPRIS players that can
seek but not skip get seeks from the watch's next/previous, and `Seeked` refreshes the progress.
Off-device: `LibPebbleConfigProjectionTest`, `MprisSkipTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.43a | Reminders off | an event with a reminder in 10 min; `stoandl daemon set calendar.reminders false` | The pin stays, the reminder doesn't buzz. Back to `true`: the reminder returns at the next calendar sync. |
| 5.43b | Declined events and vibe | decline an event in the calendar; set `calendar.show_declined true` and `calendar.reminder_vibe Pulses` | The declined event appears as a pin; the next reminder buzzes in the Pulses pattern. |
| 5.43c | Seek-only player | a podcast in Kasts or GNOME Podcasts (or `mpv` on a single file), open the watch's Music app | The watch shows fast-forward/rewind; next/previous seek ±15 s (log `MPRIS seek +15s → …`). A music player with a queue still skips tracks. |
| 5.43d | Desktop seek | seek in the desktop player | The watch's progress bar jumps with it within a second or two. |

## 5.44 libpebble3 re-bump to upstream `ec2156cc`  ✅ Signed off by daily use (2026-12-16)

Superseded: the fork has since moved to upstream `de47e36f` and `1117046d` (§5.77, §5.97); this pass was covered by the daily use that promoted it to `stoandl` on 2026-10-20. Its rows were dropped; `git log -p -- TESTING.md` has them.

## 5.45 Pictures in notifications, album art  ⚠️ UNVERIFIED (needs a Pebble Time 2 or Round 2; 5.45k–l the Time 2 on fw ≥ 4.48.0, updated from 4.47.3 straight to 4.48.3)

stoandl advertises SupportsImageFetch and serves the imaging endpoint: notification pictures from
`NotificationImageStore` (attachments only; `notification.images`) and album art from the player's local
`mpris:artUrl` (`imaging/AlbumArt`). Decoding is ImageIO; the apk depends on `openjdk25-jre` for JPEG.
Off-device: `ImagingTest`, `NotificationImageRefTest`. Log (`STOANDL_LOG=DEBUG`): `grep -i image /tmp/stoandl.log`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.45a | Decoders on the phone | install the new apk (pulls in `openjdk25-jre`), start the daemon | Log `Images: png gif bmp jpeg`. On a JRE without libjavajpeg: `Images: png gif bmp (no JPEG: …)`, no crash. |
| 5.45b | Matrix photo | Matrix extension running; send an image to a room from another account | The watch notification shows the photo below the text; `onWatchConnected` logged `notificationImages=true`. On the Time Steel the notification has the Preview action instead. |
| 5.45c | Screenshot notification | Plasma (the phone): take a screenshot with Spectacle | The "Screenshot saved" notification shows the screenshot on the watch. |
| 5.45d | Web notification image | Chromium on Plasma: a page posting `new Notification(t, {image: …})` | The image shows on the watch; the body text has no `<img>` markup. |
| 5.45e | Switch off | `stoandl daemon set notification.images false`, repeat 5.45b | No picture; `~/.cache/stoandl/images/notifications` is empty. |
| 5.45f | Dismiss deletes | dismiss a picture notification on the wrist, and another on the desktop | Its `<itemId>.png` is gone from the cache directory. |
| 5.45g | Album art | watch Settings → Music → album art on; play a track in Elisa (embedded cover), then Firefox (a page with media art) | The Music app shows the cover within a few seconds; skipping tracks updates it. Spotify (web URL only): no cover, no error. |
| 5.45h | Late art | start a stream whose player publishes the cover a moment after the title (Firefox, Chromium) | The cover appears without reopening the Music app. |
| 5.45i | Daemon restart | send a picture notification, restart the daemon, open the notification from the watch's history | The picture still loads (served from the cache). |
| 5.45j | Per-app images off | `notification.per_app = true`; `stoandl notif images Spectacle off`; `stoandl notif list`; take a screenshot; then `stoandl notif images Spectacle default` and another (or the **Send images** switch in Alerts → Spectacle) | `ok:Images for Spectacle: off`; IMAGES shows `off` (— for every other app); the notification arrives without the picture while a Matrix photo (5.45b) still shows one. After `default`: `ok:Images for Spectacle follow notification.images`, the list shows —, the picture is back. `stoandl notif images Spectacle huge` → `error:Unknown images setting 'huge' (use on\|off\|default)`. The setting survives a daemon restart. |
| 5.45k | Picture and album art together (fw ≥ 4.48.0) | Time 2 on 4.48.3: play a track with a cover (5.45g) and, while the Music app loads it, send a picture notification (5.45b) | Both still show: the cover in the Music app and the picture in the notification (a regression check). 4.48 reassembles each image type on its own (PebbleOS `89263b6ef`), which matters only when a second type's first chunk arrives mid-transfer; libpebble3's `ImagingService` sends one response at a time, so stoandl can't show the difference and 4.47.3 passes too. |
| 5.45l | A transfer that stalls (fw ≥ 4.48.0) | Time 2 on 4.48.3: `stoandl daemon set power.sleep_guard_max_ms 0` and restart stoandl (restart-scoped; otherwise the sleep guard holds the suspend until the picture's chunks are sent, and a 4-bpp picture is usually through within its 3 s); send a large picture notification, open it and run `systemctl suspend` at once, so the transfer is still running when the phone sleeps; stay suspended over 5 s; resume; then `stoandl logs`; put `power.sleep_guard_max_ms` back to 3000 and restart | The watch's log has `Drop stalled type=…` (or `Drop no matching transfer …` for a chunk after it; a transfer silent for 5 s after its last chunk is dropped, `0446764bb`); the card shows no picture until it is scrolled away and back or reopened, then it loads. Nothing in stoandl re-requests it. |

## 5.46 Voice dictation  ✅ Signed off by daily use (2026-12-16)

`StoandlTranscriptionProvider` decodes the watch's Speex frames (FFM libspeex) and runs `voice.backend`:
`command` (a local engine, `{wav}`/`{lang}`) or `http` (OpenAI-compatible, key in the secret store).
Off-device: `VoiceTest` (firmware-identical Speex frames → decoder → a command backend → the watch result).
Log: `grep -i voice /tmp/stoandl.log`; transcripts at DEBUG only. Firmware before 4.39 shows "Error
occurred" instead of "Missed that" for an empty result.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.46a | Off | default config; on the watch: a notification → Reply → Voice | The watch says "Enable voice in the settings page of the Pebble app"; log `Voice session refused` is absent (canServeSession false without a backend). |
| 5.46b | Status | `apk add whisper.cpp`, `stoandl voice download parakeet-v3`; `stoandl voice` | ✅ op6 2026-10-15: the download (7 min) switched voice from off to `Voice: ready — local Parakeet v3`. Without whisper.cpp: `unavailable: parakeet-cli not found`. Custom command: `voice.backend command` + `voice.command` → `ready — command parakeet-cli`. |
| 5.46b2 | GUI models | Settings → Daemon configuration → Voice with no model; press Download Parakeet v3; then Remove | The banner offers Parakeet v3; the row shows a percentage and Cancel; when done the Model dropdown shows Parakeet v3 and the status reads Ready. Remove empties the dropdown ("No model installed"). Without whisper.cpp a warning names the package. |
| 5.46c | File test | `stoandl voice test sample.wav` (16 kHz or 48 kHz, German) | The transcript and the time; the same on the phone. **Record** the time for a 10 s clip on the op6 and the desktop. op6 2026-10-15, English flite clip (4 s): correct, 4.5 s with `-ng`; without `-ng` Vulkan aborts on the Adreno 630 (no 16-bit storage). |
| 5.46d | Reply by voice | NeoChat message on the phone (Plasma InvokeReply) or a Matrix extension message; Reply → Voice → speak → confirm | Log `Voice: Speex 1.2.1, 16000 Hz…`, then `Voice: N s audio, backend=command, M ms, K words`; the text reaches the chat. **Record** the encoder line (Time Steel too). |
| 5.46e | Nothing said | Voice, say nothing, let it stop | "Missed that. Try again." (fw ≥ 4.39) |
| 5.46f | Cancel early | Voice, press Back at once | No hang: `no audio within 3 s` in the log; the next dictation works. |
| 5.46g | Slow engine | a command that sleeps 20 s | The watch shows "Error occurred" after about 14 s; log `took longer than 14 s`. |
| 5.46h | HTTP | `whisper-server --inference-path /v1/audio/transcriptions` on the desktop; `voice.backend http`, `voice.url`; 5.46d from the phone | Works as 5.46d. With the server stopped: "No internet connection" on the watch. |
| 5.46i | API key | `stoandl daemon set voice.api_key sk-…` (or the GUI's Voice section) against a hosted service | `stoandl daemon list` shows the key as `set`; `stoandl.conf` doesn't contain it; dictation works. Remove: the GUI's Remove button / `daemon set voice.api_key ""`. |
| 5.46j | Watchapp dictation | a watchapp using `dictation_session_create` | It gets the transcript. |
| 5.46l | Fallback (`voice.fallback_backend`) | `voice.backend local` with a model, `voice.fallback_backend http` + a `whisper-server`; `stoandl voice`; then 5.46d; then make the local engine fail (`voice.local_model` of a model you removed, or `voice.backend command` with `voice.command = false`) and dictate again | `stoandl voice` reads `ready — local Parakeet v3 then http http://…`. The first dictation logs `backend=local+http` and no fallback line. With the primary broken: `Voice: local …; trying http with N ms left` (or `local not ready (…), using http`) and the text still arrives. A primary that takes more than 7 s (a `sleep 9` command) is cut off at 7 s and the fallback answers inside the watch's 15 s. Off-device: `FallbackSttTest`. |
| 5.46k | Matrix voice note ⚠️ UNVERIFIED since 2026-12-22 | send a voice message to a room the extension watches | One notification, once its text is known (25 s at most): "🎤 <text>". With voice off: "🎤 Voice message" at once, nothing downloaded. Read in Element or NeoChat while it is held: nothing on the watch. (Until 2026-12-22 the extension sent "🎤 Voice message" and then the text under the same id, which PebbleOS doesn't apply: by its source it keeps the old text and closes the popup.) |
| 5.46m | Canary: install and status | build `packaging/transcribe-cpp/APKBUILD` on the builder, `apk add --allow-untrusted` it on the op6; `stoandl voice download canary-180m` with `voice.language` = auto; `stoandl voice`; then `stoandl daemon set voice.language en`; `stoandl voice`; `stoandl voice models` without the package | With auto: `unavailable: Canary 180M flash needs voice.language (en, de, es or fr)` (or the fallback named, with that reason); with en: `ready — local Canary 180M flash (en)`. `voice.language it` reads `…(en, de, es or fr), not it`. Without the package: `transcribe-cli not found (install transcribe-cpp, see docs/voice.md)` and the models list says `needs transcribe-cli (install transcribe-cpp, see docs/voice.md)`. GUI: the Canary row in Speech models, the dropdown lists it once downloaded, Ready shows `(en)`. |
| 5.46n | Canary: dictation | `voice.language en`, then `de`; reply by voice (5.46d) with a short English question, then a German sentence; `stoandl voice test` on a saved dictation (`voice.save_audio`) | Log `backend=local`, about 1 s for a 3 s dictation (field test: 0.8 s; Parakeet v3 4 s). The text has no space before `,` `.` `?` and no `? ?`. A German sentence with `en` comes back translated into English (expected: the language must be right). **Record** times and transcripts next to Parakeet v3 on the same saved dictations. |
| 5.46o | Canary + fallback | `voice.backend local` (Canary), `voice.fallback_backend` another engine, `voice.language auto`; dictate | The fallback answers (`local not ready (Canary 180M flash needs voice.language …), using …`); with `en` Canary answers and no fallback line. |
| 5.46p | Retry on a sleeping phone | `STOANDL_LOG=DEBUG`, phone screen off (it resuspends after each wake); dictate and say nothing; at "Missed that. Try again." retry after about 5 s and speak | The retry's text arrives. Log: one `sleep block taken: Voice dictation from the watch` for both sessions, no `sleep block refused` or `still pending … (dictation)` between them, `sleep block released` about 15 s after the retry's empty transcript (5 s after one that has words). The op6 on 2026-10-20 slept through the retry: the block was released 118 ms before the retry's session started. Off-device: `VoiceTest`. |

## 5.47 Weather for classic watchfaces (PKJS interceptors)  ⚠️ UNVERIFIED (needs a watch and a Yahoo / OWM 2.5 watchface)

`YahooWeatherInterceptor` and `OpenWeather25Interceptor` (`weather/PkjsWeatherInterceptors.kt`) answer
`query.yahooapis.com/v1/public/yql` and `api.openweathermap.org/data/2.5/weather?lat&lon` from Open-Meteo
(`OpenMeteoNow`). Off-device: `PkjsWeatherInterceptorsTest` (URL parsing, both JSON shapes, units, the
off switch, OWM pass-through). Find a watchface's API: unzip the .pbw, `grep -E 'yahooapis|openweathermap'
pebble-js-app.js`. Log (`STOANDL_LOG=DEBUG`): `grep -E 'Yahoo weather|OWM 2.5|Open-Meteo' /tmp/stoandl.log`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.47a | Off | default config; install Weather Land (`1f0b0701-cc8f-47ec-86e7-7181397f9a25`) with `geolocation.enabled = true` | Unchanged: the watchface shows no weather; no `Yahoo weather` line; nothing to open-meteo.com. |
| 5.47b | Yahoo, standard response | `stoandl daemon set weather.intercept_pkjs true`; relaunch Weather Land | Temperature and condition appear; `Yahoo weather for 1f0b0701-… answered from Open-Meteo (<name>)`. The temperature matches the Weather app's current location within a degree or two. |
| 5.47c | Yahoo, °F | switch the watchface's setting to Fahrenheit (or a `u="f"` app) | The temperature is in °F. |
| 5.47d | Yahoo, per-day response | a Yahoo watchface not in the 3-UUID list whose query has no `limit 1` | Today's condition plus forecast days, no error, no "--". |
| 5.47e | Yahoo, typed place | a watchface whose settings take a city name (e.g. "Springfield, Illinois") | That city's weather; a `weather.locations` name answers with no request to geocoding-api.open-meteo.com. |
| 5.47f | Place name | 5.47b with `weather.reverse_geocode = true`, then false | On: the city from Nominatim. Off: the `weather.locations` entry within 10 km, else "Unknown". |
| 5.47g | OWM 2.5, dead key | an OWM 2.5 watchface with its embedded key | `OWM 2.5 key of … rejected (401) — answering from Open-Meteo`; temperature shown in the app's unit (Kelvin apps convert themselves). |
| 5.47h | OWM 2.5, working key | same watchface with a valid personal key in its settings | OWM's own reply (no `rejected` line; DEBUG `answered by OpenWeatherMap (HTTP 200)`). |
| 5.47i | Live toggle | `daemon set weather.intercept_pkjs false` while running; relaunch 5.47b | Back to 5.47a with no restart. |

## 5.48 Plugins and app permissions  ✅ Signed off by daily use (2026-12-16)

`plugins.enabled` turns on libpebble3's PluginRegistry and AppPermissions; stoandl adds the GraalJS
JsEngine (fork), the built-ins (Weather port, Music, Phone state, cached Calendar), extension-served
plugins, plugin secure storage on the SecretStore, permission prompts and the V2 settings-page bridge.
Off-device: `PluginsTest`, `ConfigPageBridgeTest`, the fork's `JsEngineTest` (stocks plugin on GraalJS);
a boot smoke lists the six built-ins. Pack the examples: `scripts/pack-plugin-pbw.py test-apps/<name>`
in an upstream checkout.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.48a | Off | default config: `stoandl plugins` | "No plugins"; an existing PKJS app (geolocation, timeline pins) behaves as before, no prompts. |
| 5.48b | Built-ins | `daemon set plugins.enabled true`; `stoandl plugins`; `plugins read weather/location`, `music/track` (something playing), `phone/phone_state` (on the op6) | Six built-ins listed; weather instances match the Weather app; the track is the MPRIS one; battery % and Wi-Fi/Cellular and the cell generation on the phone. |
| 5.48c | Dashboard app | install upstream's plugin-test (Plugin Demo: Dashboard) watchapp; set tiles to weather temperature, phone battery, music title | Tiles show the values and follow changes (music title on skip). |
| 5.48d | Weather face | install weather-face | It shows the built-in weather plugin's temperature and condition image. |
| 5.48e | Third-party plugin | install the plugin-only stocks pbw; `stoandl config Stocks` | The settings page opens in the browser, lists tickers (live messaging); `plugins read finance/stock` returns prices after the Internet permission is allowed. |
| 5.48f | Permission prompt | a manifest-v2 app that needs a new domain or Location | Watch: "<App> asks" with Allow/Deny; desktop notification with the same; GUI banner. Allow on the wrist → the app works, both prompts disappear. Deny → refused (`PERMISSION_DENIED`). |
| 5.48g | Answer elsewhere | 5.48f, answer with `stoandl perms allow …` | The watch and desktop prompts are retracted. |
| 5.48h | Secure storage | hue: pair a bridge from its settings page; restart the daemon | The bridge key survives (keyring or secrets file); removing the app removes it (`secret-tool search` / secrets file). |
| 5.48i | Extension plugin | an extension with a `plugin` block (docs/extensions.md) | Listed as kind `extension`; `plugins read` gets its envelope; `sourceChanged` updates a subscribed watchapp; stopping the extension removes it. |
| 5.48j | Calendar egress | a CalDAV calendar, the dashboard subscribed to calendar/event for 10 min | One CalDAV fetch per `calendar.sync_interval`, not one a minute (log). |
| 5.48k | Suspend | phone suspended for an hour with a subscribed watchface | After resume the values refresh within a minute (no stuck stale data). |
| 5.48l | OAuth (own app) | register a Todoist app (redirect `http://127.0.0.1:47811/oauth`), write `~/.config/stoandl/oauth/todoist.conf`, install the todoist plugin pbw, sign in from its settings page | The browser opens Todoist's consent page; after it, "Signed in"; the plugin lists tasks; after the access token expires it refreshes without a new sign-in. Without the file: the plugin reports it can't sign in. |
| 5.48m | Effective status | plugins on, policy `ask_if_exfiltrating`; an app that read Calendar (no network) and one that asked for a domain; `stoandl perms list <each>` | Calendar `auto` for the first, the domain `waiting` for the second; after `perms allow` it reads `granted`, after `perms deny` `denied`, after `perms reset` back to `waiting`. A manifest-v2 app's global `Internet` row (if it asked for one) reads `blocked`. |
| 5.48n | Closed app's request | 5.48f, close the app on the watch before answering; `stoandl perms` | The request is still listed with `[not running]`; no watch/desktop prompt is (re)posted for it; the GUI shows a banner "(asked earlier, while it was open)" and an *asks permission* chip on the app's row. Allow in the GUI → the app works next launch, the banner and chip go away. |
| 5.48o | Ask later | 5.48f with the app running; `stoandl perms later <app>` (or the banner's Later) | The watch and desktop prompts are retracted and not reposted while the app keeps asking; `perms` shows `[put off]`; the GUI banner goes, the badge stays; the app stays refused. `perms reset <app> <key>` → it asks again. |
| 5.48p | GUI permissions dialog | Apps & Faces → an app with grants → Permissions | Lists each permission with its status ("Allowed automatically", "Waiting for your answer", …) and "used N min ago"; Allow/Deny on undecided rows, the switch on decided ones and Reset all take effect (`perms list` agrees) and the dialog refreshes. With plugins off the row only shows for an app with a waiting request, and the dialog says permissions are off. |
| 5.48q | Signal | GUI open, answer or put off a request from the CLI; start/stop the asking app | The banners update without a refresh (PermissionRequestsChanged). |

## 5.49 Extension secrets and keepAwake  ✅ Signed off by daily use (2026-12-16)

Secret `configSchema` fields live in the SecretStore as `ext:<name>:<key>`; `keepAwake` takes a bounded
logind sleep block per request. Off-device: `ExtensionSecretsTest` (schema flags, migration, masking,
payload rules, required gate, hold expiry/cap/release). Use an extension whose schema has a field with
`"secret": true, "required": true` (the assistant's `api_key`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.49a | Needs setup | install it with no key set | Not started; "needs setup" notification; `stoandl ext list` shows it stopped. |
| 5.49b | Store from the GUI | Apps → the extension → settings: type the key, Save; `stoandl ext restart <name>` | Log `Secret ext:<name>:api_key stored (keyring\|file)`, no key in the log or in `ext/<name>/config`; `secret-tool search` (or the secrets file) has it; the extension starts and works. Reopened form: field blank, "Stored in the keyring", Clear shown. |
| 5.49c | Keep and clear | change another field and Save; then Clear the key and Save | The key survives the first Save; after Clear the log says `removed` and the extension no longer starts (5.49a). |
| 5.49d | Plaintext migration | put `api_key = …` into `ext/<name>/config` by hand; restart the daemon | Log `moved api_key out of …`; the line is gone, comments and other keys kept; the key is in the store. |
| 5.49e | Uninstall | `stoandl ext uninstall <name> --delete-config`, then reinstall with `--keep-config` variants | `--delete-config` removes the stored key; `--keep-config` keeps it; with only a stored secret the CLI still asks. |
| 5.49f | keepAwake | an extension request that takes `keepAwake{maxMs:60000}`; `systemd-inhibit --list` during it; `systemctl suspend` meanwhile | One `block` inhibitor `<name>: <why>` while it runs, gone on `release`, after 60 s, or when the extension is stopped/killed; `systemctl suspend` meanwhile is refused (a block lock), and works again after the release. |

## 5.50 Ask Claude (assistant extension)  ✅ Signed off by daily use (2026-12-16)

The `assistant` extension ([docs/assistant.md](docs/assistant.md)) on top of 5.49. Off-device: `go test
-race ./...` in `examples/extensions/assistant` (text cleanup, paging, chunking, history, the B7 reply
rules, bench statistics; an httptest fake of the streaming Messages endpoint for the request, card and
watchapp paths). Use a throwaway key with a spend limit. Log: `grep -E ' ask conv=|assistant' /tmp/stoandl.log`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.50a | Bench | `ANTHROPIC_API_KEY=… stoandl-assistant bench -n 3` on the desktop and the phone | A table per model: TTFT and total p50/p90, output tokens, cost. **Record** it; it decides the default model. Unset key: exit 2 with a message. |
| 5.50b | Anchor | install `assistant-<arch>.tar.gz`, set the key in the GUI | The extension starts; an "Ask Claude" card on the watch with Reply (presets) and Open app. Restart the daemon: no second buzz (re-send with `vibe: None`, 5.50m). |
| 5.50c | Ask by preset | anchor → Ask → "Tell me a fun fact" | An answer card titled with the question within a few seconds; one `ask conv=… stop=end_turn sink=notif` log line; `systemd-inhibit --list` shows the `assistant: answering a question` block only while it runs. |
| 5.50d | Ask by voice | anchor → Ask → Voice → a question | As 5.50c with the transcript as the title. |
| 5.50e | Follow-up | Reply "Shorter" on the answer | A shorter answer that refers to the first (same conversation: `turn=2`). |
| 5.50f | Branch | Reply on the *first* answer card after 5.50e | A new conversation id in the log; its answer follows the first turn only. |
| 5.50g | Paging | ask something long ("Explain how a refrigerator works in detail") | Page 1 with More (2/N); More posts page 2 silently and doesn't duplicate on a second press. |
| 5.50h | Errors | a wrong key (GUI), then Wi-Fi off | `Claude: key rejected` card, then `Claude: no answer`; Reply → Retry re-asks the same question once fixed. |
| 5.50i | History | ask, restart the daemon, Reply on the old card | The follow-up keeps the context (history.json, mode 0600). With `keep_history=false`: the file is deleted, and the reply starts a new conversation. After 24 h the conversation is gone. |
| 5.50j | Watchapp | launch Assistant from Quick Launch, ask a question | Dictation starts at once; `Thinking…`, then the answer streams in; no notification card. |
| 5.50k | Leave early | ask in the app, press Back before the answer finishes | The answer arrives as a notification card. Reopen the app instead: the running answer restarts in the app. |
| 5.50l | Cancel / new chat | Select while thinking; hold Select on an answer | `Cancelled` and a `stop=cancelled` line; hold Select starts a new conversation id. |
| 5.50m | Silent re-send | 5.50b restart row; an anchor older than 20 h at reconnect | Record whether `vibe: None` re-sends stay silent. |
| 5.50n | Web search | `web_search = true`; "What's the weather in Berlin today?" | The app shows `Searching…`; the answer cites today's data; the log cost includes $0.01. |
| 5.50o | Models | switch `model` to `claude-sonnet-5`, then `claude-opus-5-5` | Both answer; the first question after a switch starts a new conversation. |
| 5.50p | Phone suspend | on the op6, ask and let the screen turn off at once | The answer still arrives (the keepAwake block held the suspend). |

## 5.51 Forward only while the screen is off or locked  ⚠️ UNVERIFIED (needs a watch; 5.51e on the phone)

`notification.only_when_locked` holds notifications back while the display is on and the logind session
unlocked (`LockedHint`). Off-device: `SessionLockTest` (the in-use rule, the logind property parsing, what is
exempt) and `NotificationParsingTest` (urgency hints). Turn it on with
`stoandl daemon set notification.only_when_locked true` (or the GUI's Notifications toggle) before 5.51a–f.
`busctl get-property org.freedesktop.login1 /org/freedesktop/login1/session/auto org.freedesktop.login1.Session LockedHint`
shows what stoandl reads.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.51a | In use | unlocked desktop, display on; `notify-send hi` | Nothing on the watch. Log: `not forwarded: the device is in use (notification.only_when_locked)`. |
| 5.51b | Locked | lock the session (Super+L), `sleep 5; notify-send hi` from a terminal or ssh | The watch buzzes. |
| 5.51c | Urgent | unlocked; `notify-send -u critical alarm`, and a GNOME/Flatpak app notification with urgent priority if you have one | Both reach the watch. |
| 5.51d | Exempt | unlocked; `stoandl notif test`; an allow filter (`stoandl notif filter add 'hi' allow`, then `notify-send hi`) | Both reach the watch. |
| 5.51e | Phone | on the op6 with the screen on and unlocked, a NeoChat message; then the same with the screen off | Held back with the screen on; buzzes with it off (even before the lock screen engages). An incoming call rings either way. |
| 5.51f | No graphical session | headless box or an ssh-only login, display off or none; `notify-send hi` | Forwarded (a text or ssh session never counts as in use). With no logind session at all the log says once `Can't tell whether the session is locked (…); notifications are forwarded`. |
| 5.51g | Off | `stoandl daemon set notification.only_when_locked false`, repeat 5.51a | The watch buzzes (no restart). |

## 5.52 Open a notification's app from the wrist  ✅ Signed off by daily use (2026-12-16)

`notification.open_action` (default on) adds **Open** to a desktop notification that has a click action
(`default`), invoked through `org.kde.NotificationManager.InvokeAction(id, "default")`. Off-device:
`DesktopNotifOwnerTest` (when Open is offered). `notify-send -A default=Open -A b=Other hi` posts one with a
click action (it waits for the action and prints its key).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.52a | Open | Plasma; a NeoChat or Telegram message (or the `notify-send -A` line above); on the watch open it → **Open** | The watch shows *Done*; the app comes to the front (or, on Wayland, at least asks for attention in the task bar); `notify-send` prints `default`. Log `Invoked action 'default' on D-Bus notification N`. |
| 5.52b | Order | the `notify-send -A` notification | The action menu lists *Other*, then *Open* (then Mute, Dismiss). |
| 5.52c | No click action | `notify-send -A b=Other hi` | No *Open* on the watch. |
| 5.52d | Locked phone | on the op6, phone locked, a NeoChat message → **Open** on the watch | *Done*; after unlocking, NeoChat is open on that room. |
| 5.52e | GNOME | the `notify-send -A` notification on GNOME | No *Open* (nor *Other*): GNOME Shell has no `InvokeAction`. |
| 5.52f | Off | `stoandl daemon set notification.open_action false` (or the GUI toggle), new notification | No *Open* (no restart); *Other* still there. |

## 5.53 Watch fully charged alert  ⚠️ UNVERIFIED (needs a watch and its charger)

`alerts.battery_full` (default on, under `alerts.enabled`) alerts on the watch and the desktop when a connected
watch reaches 100 %, once per charge: it re-arms at 97 % or below, and a watch already full when it connects
doesn't alert. BLE watches use the GATT battery level (`stoandl watch battery`); Classic watches the hourly
analytics heartbeat. Off-device: `BatteryFullAlertTest` (the latch, heartbeat rounding and replay).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.53a | BLE | a BLE watch at ≤ 99 % on its charger until `stoandl watch battery` says 100 % | One *Watch fully charged* — "*name* is fully charged" on the desktop and on the watch. Log `… is fully charged`. |
| 5.53b | Top-up | leave it on the charger for an hour; take it off and back on before it falls to 97 % | No second alert. |
| 5.53c | Re-arm | let it run down to ≤ 97 %, charge again to 100 % | A second alert. |
| 5.53d | Connect full | restart the daemon (`systemctl --user restart stoandl`) with the watch at 100 % | No alert. |
| 5.53e | Classic | a Classic-era watch (Time Steel over Bluetooth Classic) charged from ≤ 99 % to full | The alert comes with the next hourly heartbeat after it reaches 100 % (`STOANDL_LOG=DEBUG`: `heartbeat … 100.0%`). |
| 5.53f | Off | `stoandl daemon set alerts.battery_full false` (or the GUI's Alerts toggle), repeat 5.53c | No alert (no restart). Same with `alerts.enabled false`. |
| 5.53g | Muted on the watch | `stoandl notif mute stoandl`, repeat 5.53c | Desktop alert only. |

## 5.54 Watch toggles: HR during activities, podcast seek, face order  ⚠️ UNVERIFIED (needs a watch; 5.54a–b an HRM watch on fw ≥ 4.38)

The health profile gains `hrm_activity` (libpebble3 `hrmActivityTrackingEnabled`, "HR During Activities" in
the official app; CLI `stoandl health profile set hrm_activity on`, GUI Health profile → Heart rate). Two new
live keys: `music.seek_when_available` (on by default; the 5.43c seek can be switched off) and
`apps.order_faces_by_last_used` (off by default; libpebble3 `orderWatchfacesByLastUsed`, which the official
app turns on at first run). Off-device: `HealthProfileTest`, `MprisSkipTest`, `LibPebbleConfigProjectionTest`, `ConfigSchemaTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.54a | HR during activities | `stoandl health profile` | An `hrm_activity` row. `stoandl health profile set hrm_activity on`: `ok:`; the GUI's switch (enabled only while the heart-rate monitor and activity tracking are on) follows. The watch's own Health settings show activity HR on after it syncs. |
| 5.54b | During a walk | `hrm_activity on`, walk 10+ min, `stoandl health sync` | Dense HR samples across the walk (`stoandl health hr`, or the GUI Health tab); with `off`, only the interval samples. |
| 5.54c | Seek off | a seek-only player (5.43c); `stoandl daemon set music.seek_when_available false` | Without a restart, the watch's Music app swaps fast-forward/rewind for skip icons, and next/previous log `MPRIS next`/`previous`, not `seek`. Back to `true`: seeks again. |
| 5.54d | Faces by last used | `stoandl apps` lists faces; activate a face lower in the list from the watch's face menu | By default the order stays. `stoandl daemon set apps.order_faces_by_last_used true`, activate another face lower down: `stoandl apps` (and the GUI's Faces list) now show it first. Back to `false`: the order stays again. |

## 5.55 Manual disconnect (`stoandl watch disconnect` / `connect`)  ✅ Signed off by daily use (2026-12-16)

`stoandl watch disconnect` (GUI: Watch page → *Disconnect*) keeps every watch disconnected until `stoandl watch
connect [name]` (GUI: the banner's *Connect*, or a known watch's *Connect*) or a pairing window. It is a libpebble3
`holdDisconnected` hold, never `requestDisconnection` (no persisted `connectGoal=false`). New key
`connection.disconnect_persists` (default on, like the official app): the pause lasts across a daemon restart via
`<configDir>/watch-disconnected`. D-Bus: `Disconnect`, `LinkPause`, `Connect("")`. Off-device: `ManualDisconnectTest`,
`ConfigSchemaTest`; the GUI smoke walks Disconnect → Connect against the mock.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.55a | Disconnect | watch connected; `stoandl watch disconnect` | `Disconnected <name> — 'stoandl watch connect' resumes it`; the watch shows disconnected within seconds. Log `Watch connection paused by hand` and libpebble3's `holding every watch disconnected`. `stoandl watch list` ends with `Watch connection paused …`. |
| 5.55b | Stays off | wait 5 min with the watch in range; send a desktop notification | The watch stays disconnected (no reconnect attempts in the log). The phone may suspend: the sleep guard doesn't wait for the notification. |
| 5.55c | Connect | `stoandl watch connect` | `Watch connection resumed`; the watch reconnects and gets the notification from 5.55b (catch-up: paused time doesn't count). |
| 5.55d | Restart, persisting | disconnect, `systemctl --user restart stoandl` | Still disconnected after the restart; log `Watch connection stays paused …`. `stoandl watch connect` reconnects. |
| 5.55e | Restart, not persisting | `stoandl daemon set connection.disconnect_persists false`, disconnect, restart the daemon | The watch reconnects after the restart. |
| 5.55f | Two watches | two paired watches; disconnect, wait 2 min; then `stoandl watch connect <other>` | No watch connects while paused; the connect resumes and hands the slot to `<other>`. |
| 5.55g | Quiet Time | `power.quiet_time_link_off` on, inside the scheduled window with the display off 10 min (link paused for Quiet Time); `stoandl watch disconnect`, then `stoandl watch connect` | Connect answers `Resumed — the connection stays paused until Quiet Time ends`; the watch reconnects only when the window ends or the display comes on. Disconnect before the window ends: the watch stays off after it. |
| 5.55h | Pairing resumes | disconnected; `stoandl watch pair` | The pause ends (log `Watch connection resumed`), the window opens as usual. |
| 5.55i | GUI | Watch page with a watch connected | A *Disconnect* action; after it, a *Watch disconnected* banner with *Connect*; a CLI disconnect/connect updates the page within a second (WatchesChanged). Inside a Quiet Time pause an information banner says so. |

## 5.57 Scan failures while pairing  ⚠️ UNVERIFIED (needs root on the host for `btmgmt`; 5.57e needs a classic watch setup)

libpebble3 reports a failed scan as a user-facing error (`FailedToScan`); the official app shows it as a toast.
The fork's BlueZ scanners now fail the scan when `Adapter1.StartDiscovery` is refused (InProgress — discovery
already held by stoandl's own connection — still counts as running), and stoandl logs every user-facing error at
WARN, shows a scan failure in the open pairing window's `PairStatus` (`Scan failed, retrying — …`), names it in
a timed-out window's result, and raises `alerts.scan_failed` (default on, under `alerts.enabled`) once per window
when it repeats. Off-device: `ScanFailuresTest` (log/alert/note rate), fork `ScanningTest` and
`BlueZDiscoveryTest` (message, InProgress).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.57a | Scan refused | `sudo btmgmt le off` (the adapter stays powered; BlueZ refuses LE discovery), `stoandl watch pair` | Within a few seconds the CLI prints `Scan failed, retrying — Failed to scan for watches: Bluetooth discovery didn't start (…)` (the GUI pair dialog shows the same). Log: one WARN `libpebble3: Failed to scan for watches: …`, repeats only at DEBUG (at most one WARN a minute). |
| 5.57b | Alert | as 5.57a | One desktop alert *Pebble pairing can't search* for the window, not one per retry. |
| 5.57c | Timeout | leave 5.57a running for the whole window | The CLI ends with `Pairing timed out — failed to scan for watches: …` instead of a bare timeout. |
| 5.57d | Recovers | as 5.57a, then `sudo btmgmt le on` inside the window, watch in pairing mode | The note goes back to the plain search within ~10 s, `Starting BLE scan`, and the watch pairs normally. |
| 5.57e | Classic | `classic.discover = true`, `sudo btmgmt bredr off`, `stoandl watch pair` | `Scan failed, retrying — Failed to scan for classic watches: …`; the BLE scan is unaffected. Restore with `sudo btmgmt bredr on`. |
| 5.57f | Off | `stoandl daemon set alerts.scan_failed false`, repeat 5.57a | No alert; the CLI note, timeout text and WARN still appear. Same with `alerts.enabled false`. |
| 5.57g | Connect unaffected | a bonded BLE watch that advertises while disconnected (aplite/basalt/chalk/diorite era) out of range, then back in range | It reconnects as before. The pre-connect scan uses the same scanner: a refused one only logs `scanBeforeConnect: scan failed: …` and the connect goes ahead. |

---

## 5.62 List settings with commas, the GUI list editor  ✅ Signed off by daily use (2026-12-16)

List-valued keys (`notification.canned_replies`, `call.dialer_apps`, `contacts.vcard_paths`, `weather.locations`,
`calendar.*`, `extensions.enabled`) keep `,` as the separator; `\,` is a comma inside an item and `\\` a
backslash (`config/ConfList.kt`; any other backslash stays literal, so older files read unchanged). `GetConfig` and
`SetConfig` carry the same encoding. The GUI renders a `list` key as one row per item with move up/down, remove and
an add field. Off-device: `ConfListTest`, `ConfigSchemaTest`; the GUI smoke checks the QML codec (`list codec ok`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.62a | Old file | keep a `stoandl.conf` with `notification.canned_replies = Ok, Yes, Call me` and restart | `stoandl daemon get notification.canned_replies` → `Ok,Yes,Call me`; the GUI shows three rows. |
| 5.62b | Comma in the CLI | `stoandl daemon set notification.canned_replies 'Sure\, see you then,Ok'` | `ok:… = Sure\, see you then,Ok`; the file holds the same; the GUI shows two rows, the first with its comma. |
| 5.62c | GUI editor | Settings → Daemon configuration → Notifications → Canned replies: add `Not now, sorry`, move it to the top, edit a row, remove a row | Each edit applies at once (no toast); `daemon get` follows, with `\,` in the added item; Calls & contacts → Dialer apps and Weather → Locations use the same editor. |
| 5.62d | On the wrist | after 5.62b, reply to a NeoChat notification on the watch | The Reply list shows `Sure, see you then` as one item; choosing it sends that text with its comma. |

## 5.63 5-minute heart-rate interval  ✅ Signed off by daily use (2026-12-16)

PebbleOS 4.39.0 (`2edd1c78c`) added `HRMonitoringInterval_5Min` = 4. The fork's `HRMonitoringInterval`
gains `FiveMin(4)`, its lookup no longer throws on a code it can't name, and such a code is kept and sent back
verbatim. The health profile's `hrm_interval` accepts `5min`, gated on the connected watch's running firmware;
`GetHealthProfile` advertises the accepted intervals and the GUI offers only those.
Off-device: `HealthProfileTest`, fork `HrmPreferencesValueTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.63a | 5 min chosen on the watch | watch connected; on the watch, Settings → Health → Heart Rate interval → 5 Minutes | No `Failed to decode health settings blob for key: hrmPreferences` in the log. `stoandl health profile` shows `hrm_interval 5min`, and so does the GUI's Health profile page. |
| 5.63b | It sticks | after 5.63a, `stoandl health profile set hrm off`, then `set hrm on` | The watch's own setting still reads 5 Minutes after each sync; `stoandl health profile` keeps `5min`. |
| 5.63c | Set from the host | `stoandl health profile set hrm_interval 5min` (or pick 5min in the GUI) while on another interval | `ok:`; the watch's Health settings show 5 Minutes after it syncs, and `stoandl health hr` shows samples about 5 min apart over the next hour. |
| 5.63d | Old firmware refused | a watch on fw < 4.39.0 connected (or none connected): `stoandl health profile set hrm_interval 5min` | `error:<watch> runs firmware v4.38.x; the 5-minute interval needs 4.39.0 or newer …` (or `Connect the watch first …`). `stoandl health profile` lists `hrm_interval` without `5min` in its choices, and the GUI's Measurement interval combo doesn't offer it (it appears once a 4.39+ watch connects, without reopening the page). Nothing reaches the watch. |

## 5.64 Quiet Time notification backlight (`dndNotificationBacklight`)  ✅ Signed off by daily use (2026-12-16)

PebbleOS 4.41.0 (`601bd0836`) added `dndNotificationBacklight` (bool, default true) to its settings whitelist.
The fork lists it as a `BoolWatchPref` with `minFirmware` 4.41, and doesn't send it (nor the 4.39 text
sizes, nor the keys whitelisted in 4.22–4.37) to older firmware, which rejects the key. stoandl skips a pin for it on such a watch. Off-device:
`WatchPrefsControlTest`, fork `WatchPrefMinFirmwareTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.64a | Listed | `stoandl settings dnd`; the GUI's Watch settings | `dndNotificationBacklight` is a `bool`, `true`/`true`, described "Turn on the backlight when a notification arrives during Quiet Time. Needs PebbleOS 4.41 or later." (4.41 once). The GUI shows it in the Quiet Time section. |
| 5.64b | Set from the host | Quiet Time on (`settings set dndManuallyEnabled true`), `settings set dndNotificationBacklight false`, then send a desktop notification in the dark | `ok:… (syncs to the watch on next connect)`. The notification shows without the backlight; the watch's Settings → Quiet Time shows the option off. Set it back to `true`: the next notification lights the screen. |
| 5.64c | Set on the watch | toggle the option in the watch's Quiet Time settings | `stoandl settings dndNotificationBacklight` follows within a few seconds. |
| 5.64d | Older firmware | a watch on fw < 4.41.0: `watch.dndNotificationBacklight = false` in stoandl.conf, restart, reconnect twice; then `settings set dndNotificationBacklight false` | One INFO `Not applying watch pref dndNotificationBacklight: needs PebbleOS 4.41 or later, the watch runs v4.40.x`, later connects at DEBUG; no `Rejecting non-whitelisted setting` in the watch logs (`stoandl logs`), and with `STOANDL_LOG=DEBUG` a `Not sending watch pref dndNotificationBacklight` instead of an insert. `settings set` answers `ok:… needs PebbleOS 4.41 or later, the watch runs v4.40.x; it syncs once the watch is updated`. Other pins still apply. |
| 5.64e | After the update | update that watch to ≥ 4.41.0 and reconnect | The stored value reaches the watch (5.64b's behaviour) without setting it again. |

## 5.65 GUI responsiveness, daemon side  ✅ Signed off by daily use (2026-12-16)

The daemon half of the GUI performance fixes (the firmware check cache is 5.11j–5.11l). Slow
`de.yoxcu.stoandl.Control` methods are logged so a frozen GUI leaves a trace, and `GetAppIcon` stops
re-listing `pbw-cache` for every icon-less row. Unit tests: `SlowCallLogTest` (also over a private
dbus-daemon), `AppIconExtractorCacheTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.65a | Slow call warning | with `firmware.github = true`, `stoandl firmware check --refresh` on a slow link (or `stoandl screenshot`) | The journal has one `WARN … D-Bus StoandlControl.CheckFirmwareForce took <n> ms` (or `TakeScreenshot`), with no arguments. |
| 5.65b | No noise below 500 ms | open every GUI tab and page, toggle some settings | No `D-Bus StoandlControl.… took` lines for the quick methods (ListWatches, GetConfig, ListApps …). |
| 5.65c | App icons after an install | open Apps & Faces, then `stoandl apps install some.pbw`, look again; remove it and look again | Icon-less rows stay generic; the new app shows its icon right after the install (the listing follows the `pbw-cache` directory's mtime, not a signal); after removal its row is gone. |

## 5.66 Settings, daemon side: schema columns, ConfigChanged, live hand edits, Restart, watch-pref reset  ✅ Signed off by daily use (2026-12-16)

The settings contract of the 2026-10 QoL wave ([docs/settings-parity.md](docs/settings-parity.md),
[docs/dbus-interface.md](docs/dbus-interface.md#daemon-config-stoandlconf-over-d-bus)): `GetConfigSchema` has 16
columns, `ConfigChanged(key)` follows every change (hand edits of `stoandl.conf` included, applied ~0.5 s after
the file settles), `SetSyncEnabled` is an alias of `SetConfig`, `notification.catch_up_minutes` is live,
`Restart()` restarts the daemon through systemd, and `ListWatchPrefs` has sections, help and requires, with
`ResetWatchPrefs`. Off-device: `ConfigSchemaTest` (layout, help, requires, egress defaults, conf.example, the
GUI fixture), `ConfigReloadTest`, `UsedWhenTest`, `WatchPrefTextTest`, `WatchPrefsControlTest`. Watch signals
with `dbus-monitor --session "type='signal',interface='de.yoxcu.stoandl.Control'"`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.66a | Restart under systemd | on the OnePlus 6 with the systemd service: `busctl --user call de.yoxcu.stoandl /de/yoxcu/stoandl de.yoxcu.stoandl.Control Restart`; repeat 6 times within 5 min | `ok:restarting stoandl.service`; the log shows `Restarting stoandl.service as requested over D-Bus` and `stoandl status` works again within ~15 s. Every one of the 6 comes back (ResetFailedUnit clears `StartLimitBurst`). Also `stoandl daemon restart`. |
| 5.66b | Restart refused | `Restart` with a pairing window open (`stoandl watch pair`), then during a firmware sideload | `busy:a pairing window is open`, then `busy:a firmware or language update is running`; the daemon keeps running. |
| 5.66c | Restart elsewhere | `Restart` under the OpenRC service; then run the daemon by hand from a terminal that systemd runs as a service (a gnome-terminal or Plasma `app-*.service` shell, so `INVOCATION_ID` is inherited) | OpenRC: `error:restart with rc-service stoandl restart`. Terminal: `error:stoandl isn't running as its own service (it is in <scope/unit>); stop it and start it again`, and the terminal is not restarted. |
| 5.66d | ConfigChanged | `stoandl daemon set weather.pins false`; `stoandl daemon set voice.api_key x`; set `weather.pins false` again | One `ConfigChanged` `"weather.pins"`, one `"voice.api_key"` (stored in the keyring, not stoandl.conf); the repeated write emits none. |
| 5.66e | Hand edit applies live | with the daemon running, set `weather.enabled = false` in stoandl.conf with vim (rename-on-save), then back with `sed -i`; then edit `classic.discover` | Within ~1 s each: `Config weather.enabled: 'true' → 'false'`, `Weather sync off` and a `ConfigChanged`; an open GUI page updates. `classic.discover` logs `Config classic.discover applies after stoandl restarts`. A GUI `SetConfig` still applies exactly once (one log line, one reconcile). |
| 5.66f | Hand edit racing a GUI write | edit `weather.enabled` in stoandl.conf and add a calendar source in the GUI within 0.5 s | The log shows `Config weather.enabled: …` and weather turns on or off; the calendar source is added too. |
| 5.66g | Catch-up is live | `stoandl daemon set notification.catch_up_minutes 0` (no restart hint; log `Catch-up window 0 min`); `stoandl watch disconnect`, `notify-send test`, `stoandl watch connect`; then set 60 and repeat | With 0 the notification does NOT arrive on reconnect; with 60 it does, with no daemon restart in between. |
| 5.66h | SetSyncEnabled alias | `stoandl sync disable weather`; `busctl … SetSyncEnabled sb dnd true`; `stoandl sync list`; `stoandl sync dnd` | `weather.enabled = false` in stoandl.conf, `GetSyncStatus` row `weather\tdisabled\t…\toff\tweather.enabled`. The dnd call returns `error:use dnd.sync (off\|to_watch\|to_host\|both)` and leaves `dnd.sync` unchanged; `sync list` has a KEY column; `sync dnd` prints the `stoandl daemon set dnd.sync <mode>` hint. |
| 5.66i | Watch-pref columns | Time 2 on fw 4.41.x: `busctl … ListWatchPrefs`; `stoandl settings systemTextSize` | 11-column records grouped Quick launch → … → Advanced; `systemTextSize`/`notifTextSize` read "Menu Text Size"/"Notification Text Size"; `lightTimeoutMs` has requires `lightPreset=Advanced`. A classic watch on fw < 4.22 (if available): requires empty. |
| 5.66j | Requires while the watch is away | a classic Time Steel (fw 4.4.x) out of range or paused by Quiet Time, then a Core watch on 4.41 out of range | Steel: Backlight Timeout/Intensity/Dynamic/Ambient stay editable in Watch settings (no `lightPreset=Advanced`). Core watch: greyed out under Standard. |
| 5.66k | Reset watch prefs | `stoandl settings set clock24h true`, `… lightTimeoutMs 5000`, with `watch.clock24h = true` pinned in stoandl.conf; then `stoandl settings reset` (or `busctl … ResetWatchPrefs`) | `ok:Reset 2 watch settings to their defaults …`; after the sync the watch shows a 12 h clock and the default backlight timeout; the conf line reads `watch.clock24h = false`, and a reconnect doesn't re-apply true. |
| 5.66l | tts keys | `stoandl daemon set tts.backend http`, `tts.url http://127.0.0.1:8000/v1/audio/speech`, `tts.speed 150`, `tts.speed 20`, `tts.api_key k` | The first three are accepted live and shown by `stoandl daemon get`; `tts.speed 20` is refused (50–200); `tts.api_key` goes to the keyring, not stoandl.conf. |
| 5.66m | Forwarding at WARN | daemon with `STOANDL_LOG=WARN`: `stoandl daemon set notification.forward false` | Takes effect at once: notifications stop reaching the watch; `GetConfig` and the GUI show false. |
| 5.66n | daemon get / list | `stoandl daemon list`; `stoandl daemon get weather.place_search` | `list` groups by "Page › Section" with `(restart)` markers on the five restart keys. `get` prints the value on stdout and on stderr `# <label> — <desc>`, the help, `# default: false`, `# used when: Weather is on` and `# contacts: geocoding-api.open-meteo.com`. |

## 5.67 Settings, GUI: topic pages, help, search, locked rows, Restart now  ✅ Signed off by daily use (2026-12-16)

The GUI half of 5.66 (gui `e4762ce`…`e6fa2de`). Offscreen smoke against `gui/tools/mock_stoandl.py`
(`STOANDL_SMOKE=1 /home/vscode/.cache/stoandl-gui-check.sh`), which serves the generated
`config-schema.tsv`/`watch-pref-text.tsv`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.67a | Help, long-press (phone) | Settings → Notifications: long-press a switch row; long-press an option row (Mirror Do Not Disturb); long-press the label of a text or number row | The help tooltip opens when the finger lifts; the switch doesn't flip, the picker doesn't open; a tap elsewhere closes it. |
| 5.67b | Help, desktop | right-click a row; focus a row and press F1; hover and click (?) | The same tooltip; hovering (?) shows it after the delay, clicking pins it. |
| 5.67c | Locked rows | Settings → Voice with `tts.backend` Off: tap (?) on Speaking rate and on Voice; long-press a locked switch | The help opens; the switch, picker and spin box stay inert; the subtitle says "· Used when …". |
| 5.67d | Requires, live | Settings → Weather → Advanced: set "Also import places from" to A command | "Place command" unlocks at once; otherwise it is locked with "· Used when “Also import places from” is A command". |
| 5.67e | Search | Settings → type "quiet"; then focus the search before any watch connects, connect one and search "backlight"; search "speed" and open the `tts.speed` hit | Schema hits (Disconnect during Quiet Time …) and, once the watch prefs load (≤ 5 s), watch hits; a hit opens its page scrolled to the row with a brief highlight (an Advanced section opens), and stays on the row while the cards above it fill in; watch-pref hits appear without a daemon restart. |
| 5.67f | Restart now | apk on a systemd host: toggle Bluetooth Classic, press Restart now; same in the Flatpak; on OpenRC; during pairing | "Restart stoandl to apply: Bluetooth Classic"; the daemon restarts (the name drops and returns) and the message clears — also from the Flatpak, without systemctl. OpenRC: toast "restart with rc-service stoandl restart". During a pairing window or a flash the button is disabled with "(after the pairing window)". |
| 5.67g | Forwarding banner | `stoandl daemon set notification.forward false` | Within a second the Alerts and Watch tabs show "Forwarding is off…"; *Turn on* restores it and the banner goes. |
| 5.67h | ConfigChanged | Settings → Weather open; `stoandl daemon set weather.pins false` | The row updates without reopening the page. |
| 5.67i | Masters without a source | fresh config, `weather.enabled` on and no places, no calendar source | The Weather master's subtitle reads "No place yet", the Calendar one "No calendar source yet". |
| 5.67j | Voices card | desktop with espeak-ng or Piper: `tts.backend` Local model, a voice installed, press Test voice; download a voice from the card; with `tts.local_voice = espeak-ng` and no Piper | "This is stoandl speaking." plays on the computer and Stop ends it; a downloaded voice is selected in "Voice"; with espeak-ng ready the card shows no "Piper isn't installed" and no "No voice yet". |
| 5.67k | Extension form | an extension whose manifest has `description`/`help`: change an enum, an int and a text field, Save, reopen | Subtitles and (?) shown; the stored values come back (the enum is not reset to its first option); +/- step the int by 1; `ExtGetConfig` shows booleans and ints saved with their JSON types. |
| 5.67l | About and dialogs | Settings → About → Copy; Backup & restore → Back up now…; Diagnostics & developer → Create support bundle… | Both versions, the installed apk showing the package version (0.3.x, not 0.1.0, not a `-dirty` describe); the clipboard holds "stoandl <ver> · stoandl-gui <ver>". Each dialog proposes `stoandl-backup.tar.gz` / `stoandl-support.tar.gz` in its folder, with no warning in the log. |
| 5.67m | Watch prefs | Watch preferences: set Backlight Preset to Advanced; with it not Advanced tap (?) on a light row; Reset to defaults → OK; set Notification Timeout to 60 s | Intensity/Dynamic/Ambient/Timeout unlock; locked, their (?) still opens; toast "Reset N watch settings…" and the values revert on the watch; the watch shows notifications for 60 s (sent as 60000 ms). |
| 5.67n | Health profile help | Health profile with the HR monitor off: tap "Measurement interval" (?), then the row | The help opens; no picker opens. |
| 5.67o | Phone layout | the OnePlus 6 at 360 px portrait: every settings page and dialog | No horizontal overflow; every dialog fits the width. |

## 5.68 Text to speech  ✅ Signed off by daily use (2026-12-16)

`tts.*` ([docs/voice.md → Text to speech](docs/voice.md#text-to-speech)): Piper or espeak-ng on this device,
a custom command or an OpenAI-compatible server; D-Bus `TtsStatus`/`Speak`/`StopSpeaking`, the voices in
`VoiceModels` (`kind` = tts), and the extension request `synthesize`. Off-device: `TtsTest` (engine argv and
speed, voice by language, Speak/synthesize busy and cancel), `ResidentPiperTest` (the JSON line, one process
per voice, speed change, idle stop, cancel, exit, timeout, the one-shot fallback, a real process's open file
through `/proc`), `WatchSpeakerEncodingTest` (low-pass, ADPCM
blocks, the known vector), `SynthesisResultTest`, `VoiceModelsTest` (the two-file store), `VoiceTest` (WAV
with unfilled sizes). Log: `grep -E 'Text to speech|tts' /tmp/stoandl.log`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.68a | Piper start-up speed | `stoandl voice download piper-de-thorsten-low`, then `stoandl voice say "Guten Tag, wie geht es dir?"` with `piper_exe` (libpiper) and with the Python `piper`; then `stoandl voice use espeak-ng` and again | Record call → first sound and the `→ N ms of audio in M ms` line: about 2–3 s for Piper, under 1 s for espeak-ng. `piper_exe` finds its espeak-ng-data next to its binary (the daemon passes no `--espeak_data`). `stoandl voice` names the voice. |
| 5.68b | Big cores | while Piper runs: `ps -o psr -p <pid>` | Pinned to the big cores (`taskset`). |
| 5.68c | Host playback | `voice say` on Plasma Mobile; on a host without pw-play; a second `voice say` while one plays; `voice stop` | Plays through pw-play, else paplay or aplay; the second cuts off the first; stop ends it; no pw-play or piper process is left (`pgrep`). `voice say` returns at once with "Reading aloud — stoandl voice stop to stop". |
| 5.68d | Suspend while speaking | `systemctl suspend` during a long `voice say` | Refused while it synthesises and plays (logind block "Reading text aloud"), allowed after. |
| 5.68e | Voice download | `stoandl voice download piper-en-kathleen-low` with `tts.backend` off, then with it on `http`; `stoandl voice remove piper-en-kathleen-low` | Sets `tts.local_voice`; turns `tts.backend` to `local` only when it was off; the GUI gets `ConfigChanged` for both keys; remove deletes the `.onnx` and the `.onnx.json`. |
| 5.68f | Command `{lang}` | `tts.backend = command`, `tts.command = espeak-ng -v {lang} --stdout`, on a German-locale system: `stoandl voice say hallo` | Speaks with `-v de`, not `-v auto`. |
| 5.68g | libratbag's piper | a desktop with libratbag's `piper` and no Piper TTS, a Piper voice selected | `stoandl voice` reports text to speech unavailable ("piper not found (install piper-tts)"), and the log has one line "… isn't Piper text to speech". |
| 5.68h | HTTP backend | `tts.backend = http` against speaches or LocalAI `/v1/audio/speech`; a wrong `tts.api_key`; StopSpeaking during a synthesis; an unresponsive server | The streamed WAV (0xFFFFFFFF sizes) plays; the wrong key logs `HTTP 401: …`; the stop leaves no "unreachable: … cancelled" warning; the dead server gives "no answer within 60 s". |
| 5.68i | Busy, not hung | the assistant synthesising for the watch while `voice say` runs (or two extensions) | The second `synthesize` gets `busy` at once; a `voice say` waits its turn; nothing hangs. GUI *Test voice* during a watch reading answers "Speaking…" at once and plays when ready. |
| 5.68j | Watch speaker end to end | Time 2: an assistant answer read with thorsten-low, then kathleen-low; heartbeat `speaker_stream_underrun_count` @170, `speaker_on_time_ms` @154 | The 8 kHz ADPCM with the light compression has no clipping and acceptable volume; `language=German` speaks German, `English` English; the log shows `Text to speech (local): N characters` and never the text; suspend is refused while `synthesize` runs. |
| 5.68k | Unknown method | an extension calling a method the daemon doesn't know (or assistant 1.1.0 on this daemon with `tts.backend` off) | `-32601 method not found: …` at once, no 30 s wait. |
| 5.68l | Replay mid-reading | the assistant reading an answer with Python Piper; Hold Down to read again | The new reading starts, no "Text to speech is busy" card; no warning in the daemon log for the replaced sentence (the extension may log `speak: cancelled`). |
| 5.68m | Resident Piper | OnePlus 6, Alpine `piper_exe` (piper-tts 1.7.0): two assistant readings a few seconds apart | The log shows `Piper keeps <voice> loaded` once; the first sentence costs the model load, later ones `N characters → X ms of audio in Y ms` with Y well under the earlier ~3 s overhead (25 chars took 3975 ms one-shot); `ps` shows one `piper_exe` while reading. |
| 5.68n | Resident idle and changes | then wait 60 s; change `tts.speed`; switch `tts.local_voice`; turn `tts.backend` off | `Piper unloaded <voice> (60 s without a sentence)` and no `piper_exe` left; a speed change starts a new process at the next sentence; a voice no longer picked, or the backend off, unloads it (at the next status or synthesis). |
| 5.68o | Resident cancel | Hold Down twice quickly during a long sentence | The running `piper_exe` is killed (no orphan in `ps`), the next reading starts a new one, no warning beyond the cancel. |
| 5.68p | Not piper_exe | Python `piper` (or `piper-tts`) only | One process per sentence as before; no `keeps … loaded` line. |

## 5.69 Assistant reads answers aloud  ✅ Signed off by daily use (2026-12-16)

[docs/assistant.md → Reading answers aloud](docs/assistant.md#reading-answers-aloud) and
[docs/speaker-stream.md](docs/speaker-stream.md), on top of 5.50 and 5.68. Off-device: `go test -race ./...` in
`examples/extensions/assistant` (speak gating, Ask stopping the pump, pacing, keepAwake renewal, the vendored
receiver copy; packed messages, PLAY timing, the hold and full-ring starts, the report, the shorter first
piece, HELLO's speaker capabilities).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.69a | Speak after DONE | Time 2, `speak=always`: ask in the Assistant app | The answer is spoken after it completes; the header shows "Speaking...". Record DONE → first sound for `piper_exe`, `piper` and espeak-ng. |
| 5.69b | Quality | a multi-sentence answer | No gaps between sentences beyond a breath; no `speaker: ring full` in the watch log; heartbeat `speaker_stream_underrun_count` @170 and `speaker_on_time_ms` @154 plausible. |
| 5.69c | Replay / stop | Hold Down on an answer, then Hold Down again | Replays; the second Hold Down stops it at once. |
| 5.69d | Select during speech | Select while it speaks; Hold Select; a preset | Speech stops before dictation; the transcript has no echo of the answer. |
| 5.69e | Dictation guard | as soon as the answer shows and before any sound, press Select and speak a follow-up | Nothing plays during dictation; the transcript holds none of the previous answer; the extension log shows the reading stopped (STOP_SPEAK) before the ASK. |
| 5.69f | Interruptions | an incoming call or notification during speech; Back during speech | It stops, and the rest of that stream is not resumed; Back exits and stops it. |
| 5.69g | Overlay before the first block | Hold Down, and let a notification cover the app before the first block arrives | After the overlay closes the header shows the question, not "Speaking...", and one Hold Down reads the answer. |
| 5.69h | Quiet Time and mute | in Quiet Time with `always`; Hold Down; the speaker muted in Settings | `always` stays silent, Hold Down plays; muted: Hold Down shows "Speaker muted". |
| 5.69i | TTS off / modes | `tts.backend` off with `always`, then Hold Down; `speak=on_request`; `speak=off` + Hold Down | `always` posts nothing; Hold Down posts "Text to speech is off / Turn it on in stoandl: Settings -> Voice." and "Speaking..." clears; `on_request` speaks only on Hold Down; `off` posts "Reading aloud is off". |
| 5.69j | Languages | `language=German`, then `English` | The installed de voice, then the en voice. |
| 5.69k | Stall | start a long reading, then stop the daemon (or walk out of range) with the app open | Within ~35 s the watch log shows `speaker: stream stalled, dropped`, the header leaves "Speaking...", the speaker goes silent. |
| 5.69l | Old daemon | assistant 1.1.0 on a daemon without `synthesize` | The first answer logs `speak: unavailable: no answer from stoandl` after 30 s with no "reading an answer aloud" hold (`systemd-inhibit --list`); later answers aren't tried; Hold Down shows the "Text to speech unavailable" card after 30 s. |
| 5.69m | Sleep hold (phone) | a long answer on the OnePlus 6 | Suspend refused while speaking (keepAwake "assistant: reading an answer aloud", renewed past 60 s, at most 120 s), allowed afterwards. |
| 5.69n | Throughput | a multi-sentence answer at REDUCED sniff over Linux PPoG | Keeps up with 4 KB/s: no audible underruns. |
| 5.69o | Pebble 2 Duo | 5.69a–d on flint | Same; the app log shows `inbox 6200, heap free ~27000`, and dictation, the presets menu and a reading still work (no out-of-memory). |
| 5.69p | No speaker | basalt, diorite, gabbro | Down still scrolls with repeat; nothing is ever sent as SPK; no regression against the 1.1.0 app. |
| 5.69q | Locker | `stoandl ext install` of the new assistant archive | The locker re-pushes the 1.1.1 `.pbw`. |
| 5.69r | Packed messages | Time 2, app 1.1.1: a 140-character answer read aloud | The app log shows `inbox 8200`; the extension's `speak:` line shows 4 blocks a message (e.g. 5 messages for 18 blocks) and a link rate well above the 2.4–2.6 KB/s of 1.1.0 (18 blocks of 2000 B in 15 s); no `speaker: ring full` or `bad block length`. |
| 5.69s | No pauses | 5.69r, then a multi-sentence answer | No pause inside or between sentences; no `speaker: ring ran dry` in the watch log (`pebble logs`); the `speak:` line's `underrun ~0 ms`, `started after … (play)` or `(full)`. |
| 5.69t | Slow link | 5.69s at the edge of range, or with another BLE load | The first sound comes at most 3 s after the first block (`started after ≤ 3000 ms (hold timeout)`); any pauses come late in the answer, not from the start. |
| 5.69u | First sound | the same 140-character answer as in the field data (DONE → first sound was ~7 s + transfer with 1.1.0 and one-shot Piper) | The first piece is cut at a comma; DONE → first sound clearly shorter with the resident Piper (5.68m). |
| 5.69v | Old app, new extension | keep the 1.1.0 app on the watch (locker not yet updated) with the new extension | Speech still works, one block per message (`speak:` line: messages = blocks), started at 0.4 s (`prebuffer`). |
| 5.69w | New app, old extension | the 1.1.1 app with the 1.1.0 extension | Speech still works: single blocks, the 0.4 s start (the extension ignores keys 11/12). |

## 5.70 CLI: exit codes, `stoandl status`, faster start, logging, packaging  ✅ Signed off by daily use (2026-12-16)

[docs/dbus-interface.md → CLI exit codes](docs/dbus-interface.md#cli-exit-codes). Off-device: `CtlErrorTest`,
`UsedWhenTest`; for the logging rows `LogbackSignalLoggersTest`, `RepeatedLinesTest` and the fork's
`GraalJsRunnerTest.xhrTimesOutAtTheAppsTimeout`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.70a | Daemon down | `systemctl --user stop stoandl; stoandl watch list; echo $?` (also on the phone's dbus-broker) | "stoandl isn't running — systemctl --user start stoandl (OpenRC: rc-service stoandl start)", exit 3 — not "Error: …" with 1. |
| 5.70b | Daemon starting | `systemctl --user restart stoandl; stoandl status; echo $?` | "stoandl is still starting — try again in a moment", exit 1. |
| 5.70c | Usage | `stoandl watch bogus; echo $?` | Exit 2. |
| 5.70d | Slow verbs | `stoandl screenshot`, `stoandl apps install x.pbw`, `stoandl apps launch "<face not on the watch>"` on a slow BLE link | None times out at 15 s; `apps launch` waits for the fetch, prints "Launched …", exit 0. |
| 5.70e | status | `stoandl status` with a watch connected, with it off, with the daemon stopped; after `stoandl firmware check` found an update | Exit 0 with the watch, battery and services; 1 with the watch off; 3 with the daemon stopped. `status` and `firmware status` name the update with no new lookup in the log; a `Watch tasks:` line appears after a screenshot. |
| 5.70f | CDS archive | after an install: `rm -rf ~/.cache/stoandl/cli-*.jsa; time stoandl watch list` twice, then `time java -jar /usr/share/java/stoandl/stoandl.jar ctl watch list`; reinstall the package and run again; `chmod 555 ~/.cache/stoandl` and run (restore afterwards) | The first run writes `cli-<size>-<mtime>.jsa` and is slower; later runs are clearly faster than plain java; no `[cds]` lines; a reinstall replaces the archive; a read-only cache still works (rc 0). |
| 5.70g | CDS impossible | fill the home partition, remove `~/.cache/stoandl/cli-*`, run `stoandl watch list`; free space and reinstall | Output and exit code unchanged, no JVM error, a `cli-*.nocds` file appears; after the reinstall the archive is created again. |
| 5.70h | CLI logs to stderr | run several CLI commands | `/tmp/stoandl.log`'s mtime and owner don't change from CLI calls; warnings go to stderr. |
| 5.70i | DEBUG covers stoandl | `STOANDL_LOG=DEBUG` (`install.sh -d`): a sleep/resume, a GeoClue start, a firmware check, an extension start; a neighbour's unbonded Pebble in range | DEBUG lines from SleepGuard, GeoClue, the firmware check cache and the extension plumbing in `/tmp/stoandl.log`; "Skipping <id>: not bonded, pairing mode inactive" once per watch, not per scan result. |
| 5.70j | Calendar log | a calendar sync at INFO, then DEBUG; add or remove a calendar; an event whose RRULE ical4j can't expand | INFO: `Calendar: N calendar(s) […]` (and `Calendar discovery: …`, `CalDAV <url>: …`) once after the start, then only when it changes, at DEBUG too (an unchanged sync logs it at TRACE: no `Calendar discovery` burst every few seconds in the journal). DEBUG adds `Calendar '<name>': N event(s) in window …`; the event titles are TRACE only. The broken event warns once per run, `Recurrence expansion failed for UID <uid> (RRULE <rule>) in '<calendar>'`, and TRACE after that. |
| 5.70k | One launcher | `apk add` the built package | `/usr/bin/stoandl` is stoandl-ctl with `java=/usr/lib/jvm/java-25-openjdk/bin/java` and the `/usr/share/java/stoandl/stoandl.jar` path; the post-install message shows `systemctl --user enable --now stoandl`; daemon and CLI start without "restricted method" warnings (journal, stderr, OpenRC's `/var/log/stoandl.log`). |
| 5.70l | install.sh --remote | `./install.sh --remote phone` twice with rsync on both ends | The second rsync sends far less than the JAR (`--progress` or wall time); the phone keeps `~/.cache/stoandl/install/stoandl.jar`. |
| 5.70m | Slimmer JAR | the new JAR on the phone | BLE pair/connect/notifications, PKJS (`Pebble JS Bridge initialized.`), the Classic transport and SQLite all work: no NoClassDefFoundError for com.sun.jna, no missing-native error. |
| 5.70n | Calls during a slow one | during `stoandl firmware check --refresh` (egress on) or a screenshot, open the GUI | Its quick reads (ListWatches, GetConfig) answer at once (12 method-call threads). |
| 5.70p | No dbus-java lines under DEBUG | `STOANDL_LOG=DEBUG`; connect and drop the watch, `stoandl daemon set` a key, take a call | `grep -cE "Creating message with serial\|Appending sig" /tmp/stoandl.log` is 0: the `StoandlControl$…`, `ModemVoice$…`, `ModemCall$…` signal loggers are capped at INFO. SleepGuard's `resumed` is gone too (TRACE); `PrepareForSleep: nothing pending (awake N ms)` stays. |
| 5.70q | Offline XHR | a PKJS weather app (WarnWeather) with the phone offline (airplane mode, or an IPv6-only bearer) | One WARN per failed request, `XHR N to <host> failed: ConnectException: …`: no path or query (no coordinates, no API token) in the journal, and no stack trace at INFO; at `STOANDL_LOG=DEBUG` a DEBUG `XHR N failed` with the stack follows it. The app's error handling runs as before. |
| 5.70r | Stalled XHR | a PKJS app whose XHR reaches a host that accepts and never answers (`nc -lk 8080` on the LAN), first without `xhr.timeout`, then with `xhr.timeout = 5000`; then close the app mid-request | WARN `XHR N to <host> timed out after 60000 ms` (then `5000 ms`); the app's `ontimeout` and `onloadend` run, not `onerror`. Closing the app ends the request at once (`nc` sees the connection close), not after the timeout. |
| 5.70s | IPv6-only data link | the OnePlus 6 on mobile data whose bearer has IPv6 only (`mmcli -b <n>`: IPv6 settings, no IPv4; or `nmcli` with `ipv4.method disabled` on the connection), Wi-Fi off; weather with `weather.reverse_geocode`, a PKJS weather app on Bright Sky; then `voice.url = http://localhost:8080/…` against a whisper-server on 127.0.0.1 | Hosts with an AAAA record (api.brightsky.dev, nominatim.openstreetmap.org, api.waqi.info) answer: no `Network is unreachable` for them. IPv4-only hosts (api.open-meteo.com, GitHub) still fail unless the carrier does NAT64. With `localhost` the transcription is refused (`::1` first, no fallback); `127.0.0.1` works, as configuration.md says. |

## 5.71 Extensions: `ext config`, directory install, quarantine alert, last error  ✅ Signed off by daily use (2026-12-16)

[docs/extensions.md](docs/extensions.md). Off-device: `ExtConfigCliTest`, `ExtensionFilesTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.71a | Needs setup | install Matrix (or the assistant), remove its config and secrets, `stoandl ext restart <name>` | Desktop (and bridged watch) alert "<name> needs setup", naming "Apps → Extensions → <name> → Settings" and `stoandl ext config <name>`; the restart reply ends with the same sentence. |
| 5.71a2 | Keyring after the daemon | the assistant's API key in KWallet (`ext config` with the wallet open); reboot the OnePlus 6 | No "needs setup" alert. Log: `Waiting up to 2m for the keyring (org.freedesktop.secrets)`, `Keyring (org.freedesktop.secrets) is up` once ksecretd starts (~10 s), then the assistant starts. With the key removed instead, the alert comes once, after the keyring is up. |
| 5.71b | ext config | `stoandl ext config <name>`; `stoandl ext config <name> <secret key>`; `… <key> <value>` with a bad enum value; `… <key> --unset` | Lists the settings; the secret is prompted without echo, saved to the keyring, and the extension starts; the bad value is refused (exit 2); `--unset` clears it. A secret on argv is refused with a hint. |
| 5.71c | Directory install | `stoandl ext install ./examples/extensions/<dir>`; a checkout with a `loop -> .` symlink; a checkout over 512 MB; `stoandl ext install ~/.config/stoandl/ext/<name>` | Installs from the directory: the entry point stays executable, no `.git` copied, the symlink kept as a link; >512 MB is refused and the previous install is still listed and running; the install location itself is refused with "overlaps the install location". |
| 5.71d | Uninstall with an outside link | `stoandl ext uninstall <name>` on an extension with a symlink pointing outside its dir | The link's target is untouched. |
| 5.71e | Quarantine | an extension whose cmd prints to stderr and exits 1; wait for 5 failures | One "<name> stopped" desktop alert with "Last error: <stderr line>" and a Restart button that restarts it (none with `alerts.extensions` off); `stoandl ext list` shows the last stderr line; the GUI shows it with a Restart button. |

## 5.72 PKJS on a shared GraalJS engine  ✅ Signed off by daily use (2026-12-16)

Fork `b0863aea` ([CLAUDE.md → PKJS](CLAUDE.md#pkjs-pebblekit-js)). Off-device: the fork's `GraalJsRunnerTest`
(sessions sharing the engine).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.72a | Bridge and config | open a watchapp with a PKJS companion (a Clay app) on the phone | `Pebble JS Bridge initialized.`; its config page opens and saves. |
| 5.72b | Two apps | switch to a second PKJS app and back | Each app's JS works; no state carries over between apps. |
| 5.72c | Plugins alongside | a plugin session (weather/plugin source) running while a PKJS app starts | Neither fails with "different host access configuration". |
| 5.72d | No fallback warning | several app launches | The journal no longer shows Truffle's "polyglot engine uses a fallback runtime" warning per launch. |
| 5.72e | Start time (optional) | app launch → `Pebble JS Bridge initialized.` | Record against the previous build (expected 2–3× faster). |

## 5.73 Watch tasks, global mute, startup name, calendar source health, idle wakeups  ✅ Signed off by daily use (2026-12-16)

Off-device: `WatchTasksTest`, `UserDirsTest`, `GlobalMuteTest`, `SourceHealthTest`, `ConfigReloadTest`; the fork's
`GraalJsRunnerTest` (`stopEndsTheXhrClientThread`, `closedXhrManagerFailsFast`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.73a | Startup name | restart the daemon with the GUI open; `busctl --user list \| grep stoandl` during startup; start a second `java -jar stoandl.jar` | The GUI's first calls after the name appears succeed (no UnknownObject, no empty lists); `de.yoxcu.stoandl.Instance` is listed during startup and `de.yoxcu.stoandl` only once "D-Bus bus name acquired" is logged; the second daemon exits at once with a bus-name error and nothing under `~/.cache/stoandl/native` changes. |
| 5.73b | Global mute | mute app A `always` and app B `weekdays`; `stoandl notif mute-all 30m`, a never-seen app notifies, restart the daemon inside the mute, then `stoandl notif unmute-all`; the GUI's Today button | The new app is dropped (`All notifications muted until …`); the mute survives the restart; afterwards A is still `always` and B `weekdays`; Today mutes until midnight. `stoandl notif mute-all always` is refused. |
| 5.73c | Screenshot and logs paths | `stoandl screenshot` and `stoandl logs` with no argument; a second `stoandl screenshot` while one runs; `stoandl support --coredump` | Saved under `~/Pictures/Screenshots` (or the localized XDG dir) and `~/Documents/stoandl`, paths printed; the second says busy; the support bundle still holds the watch logs and the coredump. |
| 5.73d | GUI stays responsive | a GUI sideload of a big `.pbw` | Other GUI calls answer meanwhile; "Installing x.pbw…", then "Sideloaded …". |
| 5.73e | Calendar source health | a CalDAV source with a wrong password; fix it and `stoandl calendar sync` | `stoandl calendar sources` shows `problem: Sign-in failed (401)` (the GUI too); afterwards the problem clears and `last sync: just now` appears. |
| 5.73g | Idle wakeups | OnePlus 6, display off, no pairing window: `strace -f -c -p <pid>` or powertop for a few minutes, with one watch, then two watches with one connected | stoandl's idle wakeups drop from about 5/s to near 0. |
| 5.73h | Listeners still reconnect | kill and restart dbus-broker or the session bus | The notification monitor, ModemManager and MPRIS log "connection lost, reconnecting" and work again. |
| 5.73i | Datalog pause | `power.pause_datalog_screen_off = true`: display off, then on; display off, suspend, wake with the display on | Datalog pauses and resumes with the display; after the resume `Watch datalog sends resumed` within ~5 s. |
| 5.73j | Quiet Time pause | in the scheduled window, display off for 10 min; then during Quiet Time with the display already off, `stoandl daemon set power.quiet_time_link_off true` | Pauses after 10 min; switched on with the display off it pauses at once (not after SCREEN_OFF_MIN). |
| 5.73k | Live .ics | edit a watched `.ics` | Still syncs within seconds. |
| 5.73l | GUI global-mute chip | `stoandl notif mute-all 1h` with the Watch tab open; `mute-all never`; Alerts → Mute all 30 min, then suspend the phone past the end and wake it | The "Muted until" chip appears within 20 s (at once on re-focus) and goes with `never`; after the suspend it is gone within a minute (at once when the app comes to the front). |
| 5.73m | No idle HTTP connections | OnePlus 6 on Wi-Fi, screen on, a PKJS weather face that fetches (WarnWeather); right after its `Fetching from Brightsky` log line run `/home/vscode/.cache/op6.sh 'P=$(pgrep -f stoandl.jar\|head -1); for i in $(seq 40); do echo "$(date +%T) $(ss -tnpH state established \| grep -c "pid=$P,")"; sleep 1; done'` | The count of stoandl's established TCP connections is back to 0 within about 1 s of the round's last answer (before: above 0 for about 30 s). Each sequential request opens its own connection (a chained XHR such as geocode then forecast shows two short-lived ones); only requests running at once on an HTTP/2 host share one. With `JAVA_TOOL_OPTIONS=-Djdk.httpclient.keepalive.timeout=30` in a service drop-in the old 30 s comes back (an explicit setting wins). On an LTE day the capture shows no idle-close/FIN wakes from the weather hosts. |
| 5.73n | XHR client ends with the session | as 5.73m; then switch watchfaces a few times (each PKJS session ends) and after an hour run `/home/vscode/.cache/op6.sh 'cat /proc/$(pgrep -f stoandl.jar\|head -1)/task/*/comm \| grep -c HttpClient'` | At most one `HttpClient-N-SelectorManager` per running PKJS session, plus one for each daemon client used since the start (firmware check, voice-model download, plugin OAuth, config-page proxy: these stay for the daemon's life, see the open item in [deep-sleep.md](docs/deep-sleep.md#what-stoandl-does)); the number doesn't grow with the sessions. |

## 5.74 Pairing a second watch, one owner of the connect goal  ⚠️ UNVERIFIED (needs a Time 2 and a Time Steel)

Field findings of 2026-10-19 (`next-work/qol-2026-10-19/field/CLASSIC-PAIR.md`); fork `2679eb8b`, `3d39201d`.
Off-device: `PairingWindowTest` (the Classic step, the discovery predicate, new-watch resolution, goal
restore), fork `WatchManagerJvmTest` ("A never finishes connecting →
requestConnection(B) still connects B").

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.74a | Pair while connected | Time 2 connected over BLE; `stoandl watch pair`, put the Time Steel in pairing mode, confirm | The window opens, the Classic bond completes, the Steel connects without a BT toggle, the Time 2's link ends cleanly, PairStatus `ok:Paired and connected`. |
| 5.74b | BLE second watch | watch A connected, pair BLE watch B | The scan runs while A is connected; B pairs and takes the link. |
| 5.74c | Pair while away | Time 2 in airplane mode (holds the goal), `stoandl watch pair` for the Steel | `BT Classic: discovering`; the Steel bonds and connects without a BT toggle; PairStatus `ok:`. |
| 5.74d | Known watch returns | Time 2 away, open the window, bring the Time 2 back before the Steel is found | The window stays open (no `ok:Paired and connected` from the Time 2). |
| 5.74e | Give back | Time 2 connected, `stoandl watch pair`, decline the code on the Steel (or let it time out) | `handing the connection back to Pebble B349`; the Time 2 reconnects. |
| 5.74f | One owner | both watches known, the Time 2 holding the goal, Steel in airplane mode | The Time 2 stays connected: no `BT Classic: connecting`, no flip every ~21 s. |
| 5.74g | Off an away BLE watch | Time 2 away (holding the goal), Steel worn: `stoandl watch connect <Steel>` | The Steel connects without a BT toggle; no "re-arming" loop for the Time 2 (5.74g–h were follower rows before 2026-10-21). |
| 5.74h | Re-link after a resume | Time 2 connected, Steel in airplane mode; suspend and resume the phone so the Time 2's link drops (reason Local) | The Time 2 re-links however long it takes; nothing moves the goal to the Steel. |
| 5.74i | Repair | `stoandl watch repair B349` with the Time 2 connected; a connected Classic watch | PairStatus stays pending until the watch re-pairs, not `ok:` at once; the Classic window ends `ok:` once it is back. |
| 5.74j | GUI | Watch tab → Pair new watch with the Time 2 connected; `classic.discover=false` → Pair new watch; no watch in pairing mode; a disconnected or endlessly connecting known watch | The dialog ends "Paired and connected"; it offers "Pebble Time, Time Steel or Round? … Turn on Bluetooth Classic", which restarts stoandl and reopens the dialog searching; after a timeout the "Not found? …" hint and Retry (a new window); *Re-pair* on the row (and Watch details → Re-pair watch…) confirms, then pairs it again. |
| 5.74k | After deploying | on the op6, set `classic.discover` back to `true` (it was off as a workaround) | Classic pairing and 5.74a–i behave as above. |

## 5.75 GUI quality of life  ✅ Signed off by daily use (2026-12-16)

The GUI-only items of the wave (gui `f4f0e79`…`3144dca`, [gui/CLAUDE.md](gui/CLAUDE.md)). Pairing rows are
5.74j, settings rows 5.67.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.75a | Daemon down | `systemctl --user stop stoandl`; crash it past StartLimitBurst; in the Flatpak; while it starts | "isn't running" + Start daemon; within ~10 s of systemd giving up, "stopped after crashing repeatedly" (start limit); Flatpak: the command, no button; starting: "stoandl is starting" (also from the Flatpak), and a call meanwhile says "still starting". |
| 5.75b | Watch tasks | Watch details → Capture screenshot (also on a fresh install without `~/Pictures/Screenshots`, and from the Flatpak); Diagnostics → Pull watch logs / Core dump | A preview of the watch screen saved under `~/Pictures/Screenshots`, with working Open and Open folder (through the portal in the Flatpak); the logs and dump toast a path under `~/Documents/stoandl` with Open folder. |
| 5.75c | No freezes | Weather → Sync now, a city search, launching an app, Update now | The UI stays responsive; a thin progress bar at the top while they run. |
| 5.75d | Per-app mutes | an app "Muted on weekdays": its switch, its dialog; an unmuted app: 30 min, Today; Search, By name / Recent | "Muted on weekdays"; the switch opens the dialog rather than toggling; the dialog offers no 30 min / 1 hr / Today and says to set Mute to Unmuted first; on an unmuted app they work and toast ("Muted until HH:MM", Resume). |
| 5.75e | Mute all | Alerts → 30 min | "Muted until HH:MM" on Alerts and as a Watch-tab chip; Resume unmutes; notifications arrive again; a per-app mute set before is unchanged. |
| 5.75f | Custom vibration | per-app dialog → New vibration… → name + `200,100,200` → Test → Save; Edit → Remove | Test buzzes the watch; it is listed, selectable and in Settings → Calendar → Reminder vibration; Remove deletes it. |
| 5.75g | Ping, speech test | Diagnostics → Testing → Ping; Settings → Voice → Try a recording… with a WAV | A latency toast; "Heard: “…”". |
| 5.75h | Language pack file | Watch details → Language → Install from file… | Progress, then "Language pack installed". |
| 5.75i | Empty states | `plugins.enabled=false` → Apps → Plugins; `health.sync=false` → Health; both battery captures off → Battery | "Turn on Plugins · Contacts only the hosts you allow apps to reach" (works); "Turn on Health data"; "Turn on Battery insights". |
| 5.75j | Confirms and undo | Update now, a voice model's Remove, Restore default order, an API key's Remove; delete a filter | Each asks first; the filter's toast Undo restores it. |
| 5.75k | Pull to refresh | Watch, Health, Apps, Alerts, Accounts and feeds on the OnePlus 6; also with the daemon down | Re-reads with no extra CheckFirmware in the log; with the daemon down the pull ends. |
| 5.75l | Sync now | default install with no weather place and no calendar → Watch tab, Sync now | No "set weather.locations" error toast: it syncs health, or says to add a weather place or a calendar. |
| 5.75m | Desktop start | start the GUI on a desktop | No "Could not create delegate for ToolBarLayout" lines. |
| 5.75n | Calendars | a CalDAV source with a wrong password, a good one; Choose a file… / Choose a folder… | "Sign-in failed (401)"; "Last synced …"; the pickers fill the `.ics` path. |
| 5.75o | Extension crash | a quarantined extension | "Last error: <stderr line>" and a Restart button that brings it back. |
| 5.75p | Idle CPU | OnePlus 6: open the GUI on the Watch tab and leave it 60 s in front, then 60 s in the background (another app in front, then minimised); sample `utime+stime` from `/proc/<pid>/stat` and the voluntary context switches of `/proc/<pid>/task/*/status` over each minute; close it and read `journalctl --user` for `app-de.yoxcu.stoandl.gui@…: Consumed` | About 0 ticks and under 100 voluntary switches a minute in every case (before: 2–9 % of awake time, Breeze's hidden progress bars animating); the thin top bar, the firmware flash bar, a language install's bar and a voice model download's bar still show and move. In the background `dbus-monitor` shows no `ListWatches` every 20 s; coming back reads it at once. |
| 5.75q | Case colours ⚠️ UNVERIFIED (needs both watches) | Watch tab with the Time 2 and the Time Steel known, in a light and a dark theme; `dbus-send --session --print-reply --dest=de.yoxcu.stoandl /de/yoxcu/stoandl de.yoxcu.stoandl.Control.ListWatches` | Each known watch's row leads with its case in the colour of its model (the model line of Watch details names it, e.g. "Pebble Time 2 - Black/Red": a black rectangle with a red ring); a one-colour case has a thin grey outline; the connected watch's swatch sits before its name on the Active watch card. A black case stays visible on the dark theme (its ring or outline). The records end `…\t#000000\t#ff0000\trect\t` for a Black/Red Time 2. A watch that reports no colour (some classic ones) shows an empty swatch with the outline and empty colour fields. A Time Round or Round 2 (a Round 2 EVT/DVT, a polished Time Round that reports a Pebble 2 Duo colour, the emulator) is a circle and its record says `round` once it has connected, whatever its colour field. |

## 5.76 To-dos from the assistant  ✅ Signed off by daily use (2026-12-16)

`calendar.todos`, the extension method `addTodo` and the assistant's `add_todo` tool
([configuration.md → To-dos](docs/configuration.md#to-dos), [assistant.md](docs/assistant.md#to-dos)).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.76a | The list | a CalDAV account with a calendar and a task list (Nextcloud: "Personal" and "Tasks"), plus a local `.ics`; Settings → Calendar → To-do list | Both CalDAV lists that take to-dos and the local calendar are offered, labelled "Name (host)" / "Name (this device)"; a calendar limited to events (Nextcloud: a calendar with tasks turned off) is not. |
| 5.76b | CLI | `stoandl calendar todo Buy milk`; `… --due <tomorrow>T17:00 --note "2 l"`; `--due <tomorrow>` | "Saved."; the to-dos show in Nextcloud Tasks / Thunderbird with the due time and a reminder at 17:00, and at 09:00 for the day-only one. The log reads `To-do: Saved`, `To-do (due <tomorrow>T17:00+02:00): Saved` (your offset) and `To-do (due <tomorrow>, all day): Saved`. |
| 5.76c | Assistant | Assistant app: "don't let me forget to call the garage tomorrow at five"; in German with `language=German`; "remember milk and eggs" | One request; the answer is Claude's confirmation with the saved due ("Noted: call the garage, tomorrow, Thursday 22 October, 17:00." with `language=English`, spoken if `speak=always`); a to-do due tomorrow 17:00; German title and confirmation ("morgen, Donnerstag, 22. Oktober, 17:00"); two to-dos for the last. The log's `[assistant] todo:` line carries `due=<date>T17:00:00+02:00` (your offset), and the daemon saves that instant. A plain question still gets an answer and no to-do. |
| 5.76d | Notification card | Reply on "Ask Claude" with a to-do | The answer card carries the confirmation; the to-do is on the server. |
| 5.76e | Offline | airplane mode on the phone (local `voice.backend`), dictate a to-do… | Claude itself needs the network, so expect "Claude: no answer" here; instead stop the CalDAV server or block its host, then dictate: "… (Saved offline, syncs later.)"; `stoandl calendar todos` lists it; after the server is back, the next calendar sync (or `stoandl calendar sync`) sends it and the list is empty. |
| 5.76f | Wrong password | change the account's password on the server, add a to-do | "(Not synced yet: Sign-in failed (401).)"; `calendar todos` shows the problem; after `stoandl calendar passwd`, the next sync sends it. |
| 5.76g | Local file / vdir | `calendar.todos` = a vdirsyncer `singlefile` `.ics`, then a vdir folder; add a to-do; `vdirsyncer sync` | The `.ics` gains a VTODO before `END:VCALENDAR` (its events untouched); the folder gains `<uid>.ics`; vdirsyncer uploads both. |
| 5.76h | Off | `calendar.todos` empty, ask for a to-do | "No to-do list chosen: pick one in stoandl, Settings -> Calendar -> To-do list." |
| 5.76i | The day said is the day saved | after 22:00: "remind me tomorrow at 8 pm to call Flo"; "… on Saturday at 9"; "… at 12" (no AM/PM); `language` empty | The answer names the weekday and date (tomorrow's date, the coming Saturday) and the to-do app shows exactly that day and time; the 12 o'clock one gets a question back, or a to-do at noon (never one at midnight just past: a due before now answers "Couldn't save the to-do: that time has passed"); with `language` empty the due is said in the language you spoke ("tomorrow, Thursday 22 October, 20:00" / "morgen, Donnerstag, …"), and with `language=French` it reads `2026-10-22 20:00`. Then `sudo timedatectl set-timezone America/New_York` (back afterwards) without restarting stoandl, and ask for one "tomorrow at 5": the log's `todo:` line has `T17:00:00-04:00` and the to-do app shows 17:00 in the new zone. |
| 5.76j | During a sync | OnePlus 6, `calendar.todos` = a calendar whose Calindori group has `lockFile=dav-sync.lock` (`work`); hold the lock: `flock /run/user/$(id -u)/dav-sync.lock sleep 30` in a terminal; within it `stoandl calendar todo Test lock`; then again with `sleep 5` | 30 s hold: after ~10 s "Saved on this device; it is written to the calendar once its sync is over."; `stoandl calendar todos` lists it; the `.ics` is unchanged; within ~1 s of the hold's end, with no `stoandl calendar sync`, it is in the file, the list is empty and the log has `Queued to-do 'Test lock' saved to …`. 5 s hold: "Saved." once the hold ends. During a real `dav-sync --force`, a to-do comes out the same way and survives the sync (vdirsyncer uploads it on the next one). |

## 5.77 libpebble3 on upstream `de47e36f` (fork branch `stoandl-bump-de47e36f`)  ✅ Signed off by daily use (2026-12-16), except 5.77h, 5.77n–o, 5.77s and 5.77x–z

The fork merged upstream `de47e36f` (362 commits past `ec2156cc`, [FIRMWARE-GAPS.md §3](FIRMWARE-GAPS.md)).
The daemon now builds libpebble3 through the fork's `JvmHost`/`createJvmLibPebble` instead of a Koin override
module, and compiles as a friend of the fork module. The previous tip `a17e32d5` is the bisect baseline. Room
goes from schema 49 to 54 on the first start.

Offline everything passes:
- the fork's jvmTest (119 classes, 666 tests), including the whole Koin graph, the plugin switch, PKJS on
  GraalJS with WebSocket, audio streams and per-hop redirect checks, and the recovery firmware install;
- the daemon tests (86 classes, 594 tests, none skipped with libspeex present);
- a no-watch boot smoke that migrated a v49 database with two known watches (both rows intact). Its CLI output
  matched the old jar's apart from the new watch-pref rows, and a 150 s `dbus-monitor` run saw no periodic
  calls.

These rows need hardware. A row marked *new* is behaviour stoandl didn't have before
([features.md](docs/features.md#libpebble3-on-current-upstream)).

**Before upgrading (5.77a first, on every machine):** the migration is one way, and an older jar wipes
`libpebble3.db` (destructive downgrade). **Rollback:** stop the daemon, install the older jar, `stoandl restore`
the backup.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.77a | Back up first | before the new jar's first start: `stoandl backup ~/stoandl-pre-de47.tar.gz`; then, with the daemon stopped, `cp ~/.config/stoandl/libpebble3.db ~/libpebble3-v49.db` | The archive lists `libpebble3.db`; the copy opens with `sqlite3 ~/libpebble3-v49.db 'PRAGMA user_version'` → `49`. |
| 5.77b | Upgrade in place, v49 → v54 | install the new jar over the existing setup, restart, let the watch connect | No Room, SQLite or `Migration didn't properly handle` lines in the log; `PRAGMA user_version` → `54`. The watch connects without a re-pair. `stoandl watch list`, `apps list` and `notif list` (mutes, styles) match what they showed before. |
| 5.77c | A known watch at boot | with a bonded watch, `systemctl --user restart stoandl` 3×; once with the watch off; then `stoandl watch pair` and let the window time out | No `libpebble3 hasn't loaded its known watches` WARN. The watch reconnects through its own connect goal, and the pairing window never treats it as new: no Classic step for it, and `watch list` shows it before and after the window. With the watch off it stays `disconnected` and connects once switched on. |
| 5.77d | Link: restart, suspend, range, Classic | 5.33b (restart while linked), 5.33d (suspend, resume, out of range), 5.33e (a Time Steel) | As there. |
| 5.77e | Notifications | a test notification; dismiss it on the wrist; dismiss one on the desktop; Reply on Plasma (5.34a); `stoandl notif mute <app>`; a disconnect of a few minutes with notifications meanwhile (5.32b) | Each arrives and is dismissed both ways. The reply reaches the app. The muted app's notifications stay off the watch. The missed ones arrive after the reconnect, once. |
| 5.77f | Music, calendar, calls | play music and skip from the watch; a calendar event with a reminder; a real incoming call answered and one missed (5.38 on the phone); `stoandl watch find` | The track and buttons work. The pin and its reminder appear. The call rings on the watch and stops when withdrawn, and the missed call is listed. The watch rings until its button is pressed. |
| 5.77g | Quiet Time pause, manual disconnect | 5.37 (`power.quiet_time_link_off`) and 5.55a–c (`watch disconnect` / `connect`); on a Time 2 with fw ≥ 4.42 also 5.37l and 5.81d | As there. |
| 5.77h | Firmware: flash and downgrade | a newer `.pbz` (`stoandl firmware sideload`); then 5.11e (an older one on a Core watch); while the watch is in recovery, `stoandl firmware update` and another `firmware sideload`; during each reboot `stoandl watch list` and the GUI's Watch tab | The newer flash ends `reboot:` and boots; while the watch reboots `watch list` shows it `connecting  installing PebbleOS <version>` and its GUI row "Installing PebbleOS <version>…", back to connected (no label) once it is up. During the downgrade's reboot into recovery: `rebooting into recovery to install <version>` / "Rebooting into recovery to install <version>"; in recovery the row says "In recovery (PRF)". The downgrade prints `Downgrade to <version>: rebooting the watch into recovery; it is installed from there once the watch reconnects…`. In PRF, libpebble3 installs it once with no further command, and the watch boots the older version. Both commands meanwhile answer `busy:A downgrade to <version> is pending: the watch installs it from recovery`. If the watch comes back on its normal firmware instead: `failed:The watch didn't reboot into recovery to install the update`. |
| 5.77i | PKJS, config page | 5.33f (bridge init, XHR, a reused XHR, a timeline-pin app); `stoandl config <a Clay app>` (5.40); a geolocation app with `geolocation.enabled = true` | `Pebble JS Bridge initialized.`; the requests complete, the pin appears, the settings page opens and saves, the fix arrives. No `PERMISSION_DENIED` with plugins off. |
| 5.77j | *New:* PKJS WebSocket | a PKJS app that opens `new WebSocket("wss://<an echo server>")` and sends a message; `plugins.enabled` off | `onopen`, the echo arrives in `onmessage` (`console.log` lines in the log), and `close()` ends it. Before this bump PKJS had no `WebSocket`. |
| 5.77k | *New:* WebSocket and redirects under the network permission | `plugins.enabled = true`; the 5.77j app as a manifest-v2 app (it declares `usesPermissions`) without a grant for the echo host; then `stoandl perms allow <app> Internet/<host>`. A manifest-v2 app granted one host whose XHR gets a `302` to another host; an `https` URL that redirects to `http` | Without the grant: `onerror`, then `onclose` with code 1006, and the server sees no connection. With it: as 5.77j. The cross-host redirect ends in the XHR's `onerror`, and the second host is never contacted. The https→http redirect isn't followed, so the app gets the 3xx. A WebSocket whose handshake gets a `302` (to any host, even an allowed one) ends in `onerror`, then `onclose` 1006, and the `Location` host sees no connection: a handshake never follows a redirect, as in a browser. With plugins off, the first three go through (the permission layer is off); a redirected WebSocket handshake still fails, plugins on or off. |
| 5.77l | Dictation, app audio | 5.46a–c (wrist dictation and reply, `voice.backend` set); with plugins on, a watchapp that streams its microphone to its PKJS (`audiostreamstart` / `audiostream` / `audiostreamstop` events) | The transcript arrives as before (dictation's path didn't change). The app's JS gets the stream as `ArrayBuffer`s of PCM, decoded by the daemon's libspeex (`LibspeexFrameDecoder`). Before the microphone permission is granted, and always with plugins off, the stream is refused (log `Audio stream from <uuid> refused: …`). With plugins off, a refused app audio stream must not drop the link: the watch stays connected (`stoandl watch list`), and a notification sent right after arrives. |
| 5.77m | Screenshot, datalog, health | `stoandl screenshot`; §5.8 with the test watchapp; `stoandl health sync` | The PNG matches the screen (same colours as before). Datalog records arrive. Health data syncs. |
| 5.77n | Language install | `stoandl language sideload <good.pbl>`; then a broken `.pbl` (`head -c 4000 good.pbl > bad.pbl`); start a sideload and, while it runs, a second `stoandl language sideload`; a `watch.language = English` line in stoandl.conf, then restart | `Done`, and the watch shows that language. The broken pack ends `failed:` (libpebble3's reason, or `… isn't the watch's language after the install`), never `done:`. The second command answers `busy:`. The line never logs `Unknown watch pref`: one-pack firmware (4.28–4.41) is switched to English (`Applied watch pref language = English`), multi-pack firmware logs `Not applying watch pref language: the watch keeps several language packs …` and nothing else happens (5.77x). |
| 5.77o | *New:* several packs (fw ≥ 4.42) | `stoandl language installed`; install packs until 4 slots are in use, then one more; `language install` a locale already on the watch; `language use <slot>`, `use english`, `remove <slot>` (one not active, then the active one); `language list` after `use`; then the GUI: Watch details → Language, tap a pack, *English*, a pack's remove button (once the active one), a catalog language already in a slot, and with 4 slots in use another one; the same dialog on a one-pack watch | `installed` lists built-in English first, `*` = the active one, and `n of 4 slots in use`. The fifth install and the duplicate locale are refused with `error:` naming `language installed` / `remove`. `use` switches the watch's language (English keeps the packs), `remove` frees the slot, and removing the active pack puts the watch on English. `list` marks the language `use` chose. On a watch with one-pack firmware (4.28–4.41), `installed`/`use`/`remove` answer `unavailable:`, and an install still replaces the pack. GUI: *On the watch · n of 4 slots* lists built-in English and each slot (`locale · v<version> · slot <n>`, a fonts-only slot greyed), the active one checked and named on the Language row. A tap switches (a toast with the daemon's answer, the lists re-read); English keeps the packs. Remove asks first, saying that the active pack switches the watch to English, then frees the slot. The catalog marks a locale in a slot *on the watch · slot n* and switches to it; with 4 slots used the others say *remove a pack first* and don't start an install. On one-pack firmware the section is absent and the catalog installs as before. |
| 5.77p | Health profile: birth year, heart rate zones | `stoandl health profile`; `health profile set birth_year 1990`; `set resting_hr 70`, `set age 40`; `set max_hr 200`; `set hr_zones 120,140,160`; `set resting_hr 60`; the GUI's Health profile page: *Born in (year)* to 1990, then an out-of-range year (2026) | `birth_year` is listed after `age`, `hr_zones` after `max_hr`. Setting either one sets the other, and `max_hr` follows (220 − age, at least the elevated heart rate): age 40 at resting 70 gives `max_hr 180` and `hr_zones 125,147,164` (libpebble3's `forAge`, rounded half up). The `max_hr` and `hr_zones` sets are refused with `max_hr follows from the age …` / `hr_zones follow from the age and resting_hr …`. `resting_hr 60` moves the zones to `120,144,162`. GUI: *Born in* changes Age, Max HR and the zones at once; the bad year shows the daemon's `Expected a year from 1906 to 2025` toast. Max HR ("follows from the age (220 − age)") and *Heart rate zones* ("Fat Burn from 125 · Endurance from 147 · Performance from 164 bpm") are read-only. On the wrist, the HR card's zone colours follow the new thresholds. |
| 5.77q | *New:* watch prefs (fw ≥ 4.48) | `stoandl settings`; `settings set themeHighlightColor <a listed colour>`; `settings set darkMode` to its schedule option, then `darkModeSchedule`; a watch on older firmware: `settings set touchEnabled false` | New sections Theme, Speaker and Health, and "Time, units & language" (its `language` row only for a one-pack watch below 4.42, 5.77x). The 22 new prefs are listed with descriptions, and `themeHighlightColor` offers only the watch's colours (an `enum`, not a free colour). The colour and the dark-mode schedule apply on the watch. On older firmware, `set` names the release the pref needs, and nothing is sent. GUI, Settings → Watch preferences: on fw 4.47.x the 15 rows first synced by 4.48.0 (dark mode, touch, speaker, theme colour, grouping, status bar, hourly and disconnect vibes, insights style and summary time, legacy app display) are not in their sections but read-only in the collapsed last group *Needs newer watch firmware (15)*, each with its "Needs PebbleOS 4.48" description; Quiet Time - Touch Backlight and Timeline Quick View - Unsupported Faces stay editable. On fw ≥ 4.48 the group is gone. Dark Mode - Schedule sits right under Dark Mode (not after Accent Color) on both, and with no watch known yet. |
| 5.77r | *New:* Quick Launch Clear Notifications | fw ≥ 4.38: `settings set qlUp "Clear Notifications"`, hold Up; then a watch on ≤ 4.37 connected: `stoandl settings ql`, the same `set` | ≥ 4.38: holding Up clears the notification history. `allowed` reads `off\|Quiet Time\|Backlight\|Motion Backlight\|Airplane Mode\|Toggle Touch\|Timeline Past\|Timeline Future\|Clear Notifications\|<app>`. ≤ 4.37: not offered, `set` is refused with the release it needs, and no reboot. |
| 5.77s | *New:* find my phone | `plugins.enabled = true`; `stoandl plugins` lists Find My Phone; `stoandl plugins invoke "Find My Phone" ring`; press Stop on the desktop notification; ring again, then `plugins invoke "Find My Phone" stop`; ring again and wait; a watchapp that subscribes to `phone/find_my_phone`, opened then closed; once with `pw-play` and `paplay` both off PATH (or no sound theme) | `ring`: the freedesktop `alarm-clock-elapsed` sound loops (else `phone-incoming-call`) through `pw-play` (else `paplay`), and a "Find my phone" desktop notification has Stop. Stop ends it (log `Find my phone: ring stopped on this device`), and the next `ring` rings again. `stop` ends it and withdraws the notification (`Find my phone: ring stopped`). Left alone, it stops after 60 s. The watchapp rings while open and stops when closed. With no player or sound: no ring and no notification; the log says why, and a later `ring` with a player present works. With plugins off, Find My Phone isn't listed. |
| 5.77t | Plugins and extensions | 5.48b–i quick pass; `stoandl plugins read weather/location`; an extension that serves a source, read by a subscriber that passes a `limit`; an extension's `launchApp` of Toggle Touch with a watch without touch connected; a `.pbw` plugin (e.g. one packed with upstream's `scripts/pack-plugin-pbw.py`) whose handler calls `Pebble.showNotification(…)` and `Pebble.insertTimelinePin(…)`, run before and after `perms allow <app> ShowNotifications` and `perms allow <app> Timeline`; then Dismiss its notification on the wrist (`STOANDL_LOG=DEBUG`) | Seven built-ins (Preferences among them, §5.92) plus Find My Phone. The weather instance has `weather/hour` gone; with weather sync on it carries the hourly and daily series (48 hours, 7 days), UV, wind, humidity, sunrise/sunset and the UTC offset as well (5.82e). The extension's `readSource` params carry `limit`. The launch answers `launchApp: <uuid> isn't on the connected watch`, and nothing is sent. Before the grants the plugin's notification and pin don't appear (the permission is asked); after them both reach the watch. The plugin's notification has Dismiss in its action menu (and counts for Dismiss All); the wrist Dismiss clears it on the watch, logs `Watch action: type=Dismiss … owner=?` and nothing else: no `CloseNotification`, no desktop notification closes. |
| 5.77u | Phone state without polling (the phone) | idle for 5 min under `dbus-monitor --system "sender=org.freedesktop.NetworkManager" "destination=org.freedesktop.NetworkManager"`; then switch Wi-Fi off and on; `plugins read phone/phone_state` each time | No method call to NetworkManager while idle, only its signals. The connection in `phone_state` follows the switch at once (cellular, then Wi-Fi), not up to a minute later. After a cold boot where stoandl starts before NetworkManager, it reads the connection as soon as the bus answers. |
| 5.77v | No new egress | default config: a locker sync (`systemctl --user restart stoandl`, watch connected), then 10 min idle with `ss -tnp \| grep java` | No connection to the app store or any other host. libpebble3's new pbw prefetch (`proactivelyDownloadAppUpdates`) is pinned off: `grep -rho 'proactivelyDownloadAppUpdates[^,]*' ~/.java/.userPrefs` ends in `false` (and `enablePlugins` follows `plugins.enabled`). |
| 5.77w | Startup that never finishes (only if seen) | a daemon whose libpebble3 never lists its known watches | `journalctl --user -u stoandl` shows the 10 s WARN, then after 2 min `stoandl couldn't start: libpebble3 didn't load its known watches within 2m …`. The process exits 1 and systemd restarts it, instead of hanging with the bus name held. |
| 5.77x | *New:* `language` pref on one-pack firmware | a watch on 4.28–4.41 (no `SupportsMultipleLanguagePacks`) with a pack installed: `stoandl settings language`; `settings set language English`; then `settings set language "Custom (Language Pack)"`; the GUI's Time, units & language section; then a watch on fw ≥ 4.42 connected: `stoandl settings language`, `settings set language English`, the GUI section | One-pack: the row is listed (`Custom (Language Pack)\|English`, "Choose Custom to use the installed language pack. Needs PebbleOS 4.28 or later."). `English` switches the watch's menus to English with the pack kept; `Custom` puts the pack's language back. ≥ 4.42: no `language` row in the CLI or the GUI; `set` answers `error:Not setting language: the watch keeps several language packs; switch with 'stoandl language use english' (or a pack)`, and the watch's language doesn't change (`STOANDL_LOG=DEBUG`: no `insert: WatchPrefs UByteArray(storage=[108, 97, 110, 103, 117, 97, 103, 101, 0]) …` line, the bytes of `language`). |
| 5.77y | *New:* published translations (`language.download = true`) | `rm ~/.cache/stoandl/language-manifest.json`; `stoandl language list` with a Time 2 connected, again at once, then after `systemctl --user restart stoandl`; `stoandl language install` a locale whose published pack is newer than the frozen one (e.g. `de_DE`); `language.download = false`, `language list`; with the network off and the cache older than 12 h (`touch -d '-13 hours' …`), `language list` | The first list logs `Language manifest: n published packs` and marks those rows `[published]` (the GUI's subtitle says `pebbleos`), replacing the Rebble pack of the same locale; the second list and the one after the restart make no request (`ss -tnp`), the file holds the manifest. The install shows `downloading:`, then installs the published pack (`done:`, the watch shows the new translation); a pack whose checksum doesn't match ends `failed:` and nothing reaches the watch. Off: only the frozen catalog, no request. Offline with a stale cache: a WARN, the last manifest's packs are still listed. A classic watch (Time Steel) keeps its Rebble packs and only gains locales the frozen copy lacks. |
| 5.77z | *New:* renamed locales, a doubled slot, a failed add (fw ≥ 4.42) | `language.download = true`; with the bundled Bulgarian (`bg`) or Catalan (`ca`) pack in a slot: `stoandl language list`, `language install bg_BG`, the GUI catalog's Bulgarian row; sideload a second `de_DE` `.pbl` beside the one in slot 0, then tap the catalog's Deutsch row; an install whose switch fails (or times out); then GitHub unreachable (`nft` drop, or no network) for 30 min with `language list` every minute; `ls ~/.cache/stoandl/language-packs/` after two installs of one published locale | The `bg_BG` row is marked `[on the watch, slot n]` (GUI: *on the watch · slot n*, a tap switches to it), and the install answers `error:… is already on the watch, in slot n`; on one-pack firmware with `ca` installed the `ca_ES` row has the `*`. The Deutsch row switches to the first `de_DE` slot, no `ambiguous:` toast. After a failed install the GUI's slots and catalog marks are re-read (the added pack shows in its slot, *Install from file…* follows the count). Offline: WARNs `asking again in 1 min`, then 2, 4, 8, 16 … (no request in between, `ss -tnp`). One `<locale>.pbl` per locale, no `stoandl-lang-*.pbl` in `/tmp`; the second install of the same pack downloads nothing. |

## 5.78 Firmware re-measurements (fw ≥ 4.42 / 4.44 / 4.46)  ⚠️ UNVERIFIED (needs the Time 2 on fw ≥ 4.42, then ≥ 4.46, and the OnePlus 6)

PebbleOS 4.42 to 4.46 changed the link under stoandl's own workarounds: a full TX window for app traffic (4.42,
`36567a7b1`), a more relaxed idle link (4.44), forward-PPoG stall, timer and OOM fixes (4.42 `626376272` /
`46f5fc435`, 4.43 `0da86456a`, 4.46 `b9b711943`), and ATT MTU 247 with 251-byte LL PDUs (4.46). Nothing in
stoandl changed for them. These rows measure whether the workarounds still earn their place; each stays as it is
for older firmware (the Time Steel, older Core builds) whatever the result, and changes only after a row here
shows it is safe on the newer one. Keep `STOANDL_LOG=DEBUG` and note the watch's firmware with every result.

The 4.47.1 changelog's "faster transfers" and "low memory" bullets are what 5.78c–e measure (they shipped in v4.46.0).
Its PPoGATT reset fix (`53f4a9743`) is for reversed PPoG and doesn't apply to stoandl's forward PPoG.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.78a | Dictation without the faster-link hold (fw ≥ 4.42) | Build the assistant watchapp with its `app_comm_set_sniff_interval(SNIFF_INTERVAL_REDUCED)` for dictation and the answer skipped when `watch_info_get_firmware_version()` is ≥ 4.42 (a test build only). On the Time 2, ten dictations of ~10 s each with the hold, then ten without; compare dropped Speex frames (DEBUG voice lines) and the time from the end of speech to the transcript on the wrist | **Record** both. The hold can go for ≥ 4.42 only if the run without it drops 0 frames and is no slower. The speaker receiver's hold (`watchlib/stoandl_speaker.c`, its vendored copy in the assistant) stays either way: its throughput needs it. |
| 5.78b | Power-model calibration on one ≥ 4.44 generation | The Time 2 on fw ≥ 4.44 for a day: `python3 tools/hb_offset_check.py`, then §5.29L-d to L-g against the day's real use | **Record** the per-subsystem shares and the `MA_*` values that make them match (§5.29L-g). Calibrate on records of one firmware generation only: don't pool ≥ 4.44 records with older ones (the idle link and the gauge changed), nor 4.48 ones with 4.47, and on a Round 2 not across 4.47.0 (open fuel gauge). |
| 5.78c | Forward-PPoG fixes vs the BlueZ workarounds (fw ≥ 4.46) | On the Time 2 on fw ≥ 4.46: 5.33d overnight (suspend, resume, out of range), the reconnect rows (5.77c, 5.55a–c) and 5.46a–c dictation; then `grep -E 'arming: device state unreadable\|services unresolved for\|reconcile: BlueZ reports Connected=false' /tmp/stoandl.log*` | Each row passes as there. **Record** how often each of the three workaround lines (the dead-connection rebuild, the arming re-resolve, the missed-disconnect reconcile) fired per day, against a day on the older firmware. They stay in the fork for older firmware; only a count of 0 over several days on ≥ 4.46 makes relaxing them worth a look. |
| 5.78d | MTU and data length on the OnePlus 6 (fw ≥ 4.46) | `sudo btmon` while the Time 2 connects | The ATT exchange shows MTU 247 and the LE Data Length Change event 251 octets. If the controller (WCN3990) refuses data length extension, note it: the result is just no speed-up, not a failure. |
| 5.78e | Transfer timings against the 4.41 baseline (fw ≥ 4.46) | Time `stoandl screenshot`, `stoandl logs`, a `.pbw` install (`stoandl apps install`) and a firmware flash (`stoandl firmware sideload`); then re-run the catch-up row 5.32b2 and delivery before sleep 5.322 | **Record** each time next to the 4.41 one. Faster or equal; 5.32b2 and 5.322 pass as there (with 5.322's hold shorter if anything). |
| 5.78f | The idle link relaxes (fw ≥ 4.44) | On the phone: `[LE] MaxConnectionInterval=48` in `/etc/bluetooth/main.conf`; without kernel patch K5 also remove the `[ConnectionParameters]` group from the watch's `info` file while bluetoothd is stopped; start bluetoothd, let the watch reconnect, and leave it connected for a few hours. Then `stoandl watch battery heartbeat` (4.48: `ble_conn_slave_lat0_time_ms`, `ble_conn_itvl_mid_time_ms`, `ble_conn_param_update_count`, `connectivity_connected_time_ms`), and `sudo btmon` over a reconnect | `ble_conn_param_update_count` is above 0, `lat0` is a small part of the connected time and `mid` most of it. btmon shows the watch's request for 45–60 ms / latency 4 accepted. **Record** the same values from before the change (seen there on 4.48.3: `lat0` = connected time, 0 updates) and the quiet-night drain before and after. |

## 5.79 Dictation service retry, voice session types, WebSocket redirects  ⚠️ UNVERIFIED (needs a Time 2 on fw ≥ 4.47, and one below 4.47 or a Time Steel)

PebbleOS 4.47 lets the phone say it retries a dictation with another engine (voice message `0x04`, offered by
setup flags bit 1): the watch restarts its result timer and shows its retry text. With `voice.fallback_backend`
set, the first engine then gets 13.5 s and the fallback a fresh 14 s instead of 7 + 7 (fork `ServiceRetryMessage`,
`DictationServiceRetry`; daemon `FallbackStt`). A voice session of a type libpebble3 can't serve (0x03 NLP, sent
by the watch's Reminders app) is refused instead of throwing in the connection scope. Off-device: fork
`VoiceServiceRetryTest`, daemon `FallbackSttTest`; the WebSocket row's off-device twin is fork
`GraalJsRunnerTest.aRedirectedWebSocketHandshakeFails`. Keep `STOANDL_LOG=DEBUG`; note the firmware with each result.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.79a | Retry on fw ≥ 4.47 | Time 2 on fw ≥ 4.47; `voice.backend http` with `voice.url` at an unreachable host (e.g. `http://10.255.255.1:9/v1/audio/transcriptions`), `voice.fallback_backend local` with a model installed; a notification → Reply → Voice, speak ~5 s | The log's `New voice session started` line shows `serviceRetry=true`, then `Voice: http: …; retrying with local (watch timer restarted)`. The watch shows its retry text while the local model runs, and the transcript arrives. **Record** the time from the end of speech to the transcript: with an HTTP host that times out (not refused) it is more than 14 s, which the watch would have given up on before. |
| 5.79b | No retry below 4.47 | The same on a watch below 4.47 (or the Time Steel) | As 5.46: `serviceRetry=false`, the log says `trying local with N ms left` (the 7 s split), and the watch shows no retry text. |
| 5.79c | Online fallback | `voice.backend command` with a `voice.command` that fails (`false`), `voice.fallback_backend http` at a working server; dictate on fw ≥ 4.47 | `retrying with http (watch timer restarted)`; the watch's retry text is its online one (service 0); the transcript arrives. |
| 5.79d | Reminders (NLP) | On the watch, the Reminders app → add a reminder by voice | The log has `Voice session N: session type 0x3 not supported, refused`; the watch reports voice as unavailable instead of waiting out its timeout. The link stays up (`stoandl watch list`), and a dictation and a notification right after both work. |

## 5.80 Watch prefs: newer options, unknown values, Standby Mode  ✅ Signed off by daily use (2026-12-16)

libpebble3 (fork) now gates an enum option by firmware like a whole pref (`optionMinFirmware`: wind in m/s or
knots from 4.42, the vibe scores 15–20 from 4.38) and keeps a code it has no option for as `Unknown (n)`
(`UnknownWatchPrefEnum`). Off-device: fork `WatchPrefOptionGateTest`, `EnumWatchPrefUnknownCodeTest`; daemon
`WatchPrefsControlTest`. GUI: `MOCK_FW=v4.41.2` and `MOCK_PREF_UNKNOWN=1` against the mock. Keep `STOANDL_LOG=DEBUG`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.80a | No m/s or knots on 4.41 | Time 2 on fw 4.41.x: `stoandl settings unitsWind`; the GUI's Wind Speed picker; `stoandl settings set unitsWind knots` | `allowed` and the picker are Automatic, km/h and mph only. `set` answers `knots needs PebbleOS 4.42 or later, the watch runs v4.41.x; it syncs once the watch is updated`; the log has `Not sending watch pref unitsWind = 4: the option needs PebbleOS 4.42`, and the watch's own unit is unchanged (it doesn't fall back to Automatic). |
| 5.80b | Knots on ≥ 4.42 | Time 2 on fw ≥ 4.42 (after 5.80a: the held knots syncs at the first connect on the new firmware). Then on the watch, Settings → change wind to m/s; `stoandl settings unitsWind` | All five units are offered. After 5.80a the watch shows knots once updated. A unit set on the wrist reads back as it is (`m/s`), and a weather screen shows wind in it. |
| 5.80c | No new vibes before 4.38 | Time Steel (fw 4.4): `stoandl settings vibeScoreNotifications`; the GUI's Vibration - Notifications picker | The list ends at Mario: no Double Pulse Medium, Pebble Morse, Heartbeat, Double Tap, Wave or Imperial. `settings set vibeScoreNotifications heartbeat` says it needs 4.38 and the watch keeps its pattern. |
| 5.80d | Standby Mode below 4.43 | Time 2 below 4.43 (or the Time Steel): `stoandl settings set stationaryMode false`, then leave the watch still on a table for an hour | The row's help says turning it off only reaches the watch after a toggle on the watch, the charger or a restart. Standby still triggers (the link drops while the watch lies still, back on movement), as the help says. |
| 5.80e | Standby Mode on ≥ 4.43 | The same on fw ≥ 4.43 | Standby no longer triggers: the link stays up while the watch lies still. |
| 5.80f | _(optional)_ An unknown value survives | Only when a firmware has a vibe score or unit newer than libpebble3: set it on the wrist, then `stoandl settings <id>`; in the GUI change another row | The pref reads `Unknown (N)` (not the default), its picker has nothing checked, and after the other row's save the watch still has its value. `settings reset` sets it back to the default. |

## 5.81 Quiet Time schedules (PebbleOS 4.42)  ✅ Signed off by daily use (2026-12-16)

libpebble3 (fork) reads and writes the five Quiet Time schedule slots of PebbleOS 4.42 (`qtSchedule0` to
`qtSchedule4`, `QuietTimeSlotWatchPref`) and sends no weekday or weekend key to such a watch (`retiredFrom`). The
daemon lists the slots as type `quietslot` and drops the four legacy rows on that firmware, and the Quiet Time pause
follows the slots once one is stored on a 4.42 watch. A watch synced before the fork knew the slots is asked for all
its prefs once (`WatchPrefsSchema`). Off-device: fork `QuietTimeSlotTest`, `WatchSettingsPluginTest`,
`WatchPrefsSchemaTest`; daemon
`QuietTimeScheduleTest`, `WatchPrefsControlTest`, `WatchPrefTextTest`. GUI: the smoke against the mock (default
`MOCK_FW`, and `MOCK_FW=v4.41.2` for the legacy rows). Keep `STOANDL_LOG=DEBUG`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.81a | Migrated schedules show | Time 2 on fw ≥ 4.42 that had a weekday window before its update: `stoandl settings qtSchedule`; the GUI's Watch preferences → Quiet Time | *Schedule 1* reads `weekdays <window>` (and *Schedule 2* `weekends …` or `none`); no `dndWeekday*`/`dndWeekend*` row. The GUI shows the used ones as rows with a switch and the summary (*Weekdays 22:00–07:00*), the rest as one *Add schedule* row. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.81b | A schedule added on the wrist | On the watch, Settings → Quiet Time → add a schedule on custom days (e.g. Mon and Wed, 21:00–06:30); then `stoandl settings qtSchedule` | The next free slot reads `Mon,Wed 21:00-06:30`, in the GUI too (*Mon, Wed 21:00–06:30*). ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.81c | Edit and delete from the GUI | In the GUI open that schedule, switch it to Weekends, Save; turn it off with its switch; then open it and Delete | After each step the watch's Quiet Time list follows within a few seconds (schedule shows Sat, Sun; then off; then gone), and `stoandl settings qtSchedule` reads `weekends …`, `off weekends …`, `none`. No `Rejecting invalid DND schedule slot` in `stoandl logs`. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.81d | The pause follows a schedule | `power.quiet_time_link_off = true`; `stoandl settings set qtSchedule2 Wed 22:00-07:00` (on a Wednesday), interruptions *All off*, the display off | The link pauses at Wednesday 22:00 (after the display has been off 10 min), is still paused at Thursday 02:00 and comes back at Thursday 07:00; it does not pause at Wednesday 02:00 (5.37l). |
| 5.81e | Legacy keys aren't written | Time 2 on fw ≥ 4.42: `stoandl settings set dndWeekdaySchedule 22:00-07:00`; with `watch.dndWeekdayScheduleEnabled = true` pinned in `stoandl.conf`, reconnect | `set` answers `error:Not setting dndWeekdaySchedule: this watch has Quiet Time schedules (PebbleOS 4.42 or later); use qtSchedule0 to qtSchedule4`. The pin logs one WARN `Not applying watch pref dndWeekdayScheduleEnabled: …` (DEBUG on later reconnects); no `insert: … dndWeekday` in the log. |
| 5.81f | A migrated schedule keeps its rule | Slot 0 migrated from a weekday window 22:00–07:00 (5.81a): Monday 02:00 with `power.quiet_time_link_off` on | Paused at Monday 02:00 (the old rule), as the watch is in Quiet Time then. After `settings set qtSchedule0 Mon,Tue 22:00-07:00` (days changed) Monday 02:00 is no longer quiet on the watch nor paused. |
| 5.81g | The Time Steel keeps the old rows | Time Steel (fw 4.4): `stoandl settings`; the GUI | The four weekday and weekend rows as before; *Schedule 1* to *5* sit in *Needs newer watch firmware* (one *Add schedule* row there, read-only). |
| 5.81h | A watch paired before the slots | The Time 2 on fw ≥ 4.42, paired and synced with a stoandl from before this fork version (5.81a showed every schedule as `none`); install this one, reconnect | One DEBUG `BlobDB - Asking for all watch prefs again: last synced with schema 0, now 1`; `stoandl settings qtSchedule` then reads its real schedules, one added on the wrist earlier too, and *Add schedule* sits on the first free one. The next reconnect logs no such line. |
| 5.81i | An older watch keeps its rule | `power.quiet_time_link_off = true`, a schedule stored from 5.81d; connect the Time Steel (fw 4.4) with a weekday window 22:00–07:00 on, the display off | The pause follows the Time Steel's weekday window (paused Monday 23:00, not on Wednesday 22:00 by the stored schedule alone). Switching back to the Time 2 follows its schedules again. |
| 5.81j | The plugin leaves the old keys out | `plugins.enabled = true`, the Time 2 on fw ≥ 4.42: `stoandl plugins read watch/text_setting`; an extension calls `SET_VALUE` on `dndWeekdaySchedule` | No `dndWeekday*`/`dndWeekend*` instance (the `qtSchedule` ones are there); the action answers `INVALID_ARGS` with `… set qtSchedule0 to qtSchedule4 instead`, and nothing is sent. |
| 5.81k | Search finds an unused schedule | Only *Schedule 1* used: in the GUI's Settings search `schedule`, tap *Schedule 4* | Watch preferences opens on the *Add schedule* row and flashes it (on the Time Steel the *Needs newer watch firmware* group opens). |
| 5.81l | The GUI follows the wrist | GUI open on Watch preferences → Quiet Time; on the watch add a schedule, then change Backlight on the wrist | Within a second or two, without reopening the page, the new schedule shows as a row and *Add schedule* moves to the next free one; the backlight row follows too. DEBUG in the GUI (`QT_LOGGING_RULES=stoandl.debug=true`): `signal WatchPrefsChanged → watchPrefsChanged()`, once per change (once for a connect's sync). ✅ op6 2026-11-29. |
| 5.81m | Add and delete don't rebuild the page | Scroll so Quiet Time is mid-screen; add a schedule in the GUI, then delete it | The rows stay where they are: only the schedule's row appears or goes, with no jump or re-fill of the page. ✅ op6 2026-11-29. |

## 5.82 Weather: temperature unit, full forecast, night backlight  ✅ Signed off by daily use (2026-12-16)

Weather follows the watch's Temperature setting by one rule (`weather/WeatherUnits.kt`), one Open-Meteo request
fills the v3 record and the v4 extras, and `weather.backlight_sun_times` (default on) writes the night-backlight
times. Off-device: daemon `WeatherUnitsTest`, `WeatherSyncForecastTest` (with `sunTimesFor`), `WeatherPluginTest`,
`WatchPrefsControlTest`, `ConfigSchemaTest`. GUI: the smoke against the mock (`stoandl-smoke: sun times …`).
Keep `STOANDL_LOG=DEBUG`; weather on with a place.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.82a | °C on miles | Time 2 on fw ≥ 4.45: `stoandl health profile set units imperial`, `stoandl settings set unitsTemperature °C`; wait for a cold night or pick a place below 0 °C | The log has `Watch temperature unit changed to °C — refreshing weather` and `Weather updated: … (°C)`. The Weather app shows Celsius, and *Below freezing* appears only below 0 °C. `stoandl plugins read weather/location` labels `°C`. |
| 5.82b | Either setting refetches | Then `settings set unitsTemperature Automatic`; then `health profile set units metric` | Each change refetches at once (°F, then °C) without waiting for the interval. |
| 5.82c | Older firmware keeps the distance unit | Time Steel (fw 4.4) with imperial units, the °C pref left from 5.82a; connect it, then the Time 2 again | Connecting the Time Steel logs `Watch connected — it wants weather in °F, refreshing weather` and its Weather app shows °F; the Time 2 back logs the same for °C. |
| 5.82d | The full forecast | Time 2: open the Weather app; scroll the place's page | The hourly temperature curve (today, then tomorrow), the 7-day list, UV, wind in the watch's Wind Speed unit, feels-like, humidity and precipitation are filled, not `--`. Nothing changes on the Time Steel (v3). ✅ op6 2026-11-29 (Time 2, fw 4.47.3). |
| 5.82e | The plugin's series | `plugins.enabled = true`; `stoandl plugins read weather/location` | `hourly_temperature` (48 values from local midnight), `hourly_precipitation`, `daily_high` (7), `daily_sunrise`, `uv_index`, `wind_speed`, `humidity`, `utc_offset` are there. |
| 5.82f | Night backlight from the sun | Time 2 on fw ≥ 4.42, *Change Backlight Color at Night* on, a night colour picked: `stoandl weather`; then `stoandl settings lightColorSunriseMinute` and `lightColorSunsetMinute` | The log has `Night backlight: sunrise HH:MM, sunset HH:MM (<place>)`; the two read the main place's sunrise and sunset in local time. After sunset a button press lights the night colour. A second `stoandl weather` writes nothing (no second log line). |
| 5.82g | One owner | With 5.82f on, `watch.lightColorSunsetMinute = 22:00` in `stoandl.conf`; reconnect. In the GUI's Watch preferences look at Backlight & display | One INFO `Not applying watch pref lightColorSunsetMinute: Night backlight follows the sun …` (DEBUG on later connects); the time stays the forecast's. The GUI shows *Night backlight follows the sun* under *Night Backlight Color* and the two times read-only (*Set from the forecast's sunrise and sunset*); switching it off unlocks them and applies the pin at the next connect. |
| 5.82h | A manual time zone | On the watch, set the time zone by hand; `stoandl weather`; reconnect with the pin of 5.82g; open the GUI's Watch preferences | One INFO `Night backlight times not set from the forecast: the watch's time zone is set by hand`; the pin applies (`Applied watch pref lightColorSunsetMinute = 22:00`) and the GUI's two times are editable. |
| 5.82i | Times as HH:MM | `stoandl settings set lightColorSunriseMinute 6:45`, then `… 405`, then `… 25:00` (with the switch off) | `ok:Set lightColorSunriseMinute = 06:45 …` twice; the last answers `is not a time (HH:MM, 24 h, or minutes after midnight)`. |
| 5.82j | No place, no owner | Default config with no `weather.locations` (no source, GPS off), the pin of 5.82g; reconnect; open the GUI | `Weather sync disabled (no weather.locations, …)`; the pin applies and the two times are editable. Adding a place (`stoandl weather search <city> --add`, or in Settings) locks them in the GUI without reopening it. |
| 5.82k | The day's UV and humidity | Time 2 on a sunny day: `stoandl weather` early in the morning or after 18:00; open the Weather app | Today's UV is the day's peak (the 7-day list's figure for today), not ~0, and a *Very high UV*/*High UV* warning shows on a UV ≥ 6 day; *High humidity* only on a humid day, not from a damp dawn. |
| 5.82l | Hourly precipitation (fw ≥ 4.48.0) | Time 2 on 4.48.3 (capability bit 29, `SupportsWeatherDbSizedRecords`), `STOANDL_LOG=TRACE`, a place with rain in the forecast and a second place in another time zone: `stoandl weather`; open the Weather app's hourly dial and tap it until the bubbles fill with water (the second tap from the icon ring: icons, temperatures, rain, icons again; the first if the place has no hourly temperatures); then the second place's page | The weather insert carries minor version 6 (byte 18 = `0x06`, a 348-byte fixed block plus the strings) and is acknowledged with no BlobDB error. The rain ring shows the chance of rain per hour, today and past midnight into tomorrow. The other place shows its series at the watch's own hour. A 4.47.x watch still gets minor 5 (the 5.82d baseline). |

## 5.83 Do Not Disturb: quiet notifications, calls that ring, dismissal sync, answer on speaker  ✅ Signed off by daily use (2026-12-16)

One reader of this device's Do Not Disturb (`dnd/HostDnd.kt` `HostDndReader`) marks notifications SILENT
(`WatchNotifier`) and answers libpebble3's call filter (`calls/DndCallFilter.kt`, `call.dnd_allow`);
`notification.respect_dnd` is projected as libpebble3's `respectDoNotDisturb` for watches without watch prefs;
`call.answer_on_speaker` drives callaudiod (`dbus/CallAudio.kt`). Off-device: daemon `SilentFlagTest`,
`HostDndReaderTest`, `DndCallFilterTest`, `ContactResolverTest`, `CallSpeakerTest`,
`LibPebbleConfigProjectionTest`, `ServiceForConfigKeyTest`, `ConfigSchemaTest`, `WatchPrefTextTest`. GUI: the smoke
against the mock (Settings → Notifications lists the three rows). Keep `STOANDL_LOG=DEBUG`; `dnd.sync = off`
throughout, so Quiet Time doesn't hide what is tested.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.83a | Quiet during DND | Time 2 on fw ≥ 4.44: `stoandl settings set notifRespectPhoneSilence true`. GNOME: Do Not Disturb on in the quick settings (Plasma: the notification applet's Do not disturb). `notify-send Test "during DND"` | DEBUG `Notification from notify-send marked silent: this device is in Do Not Disturb`. No popup, vibration or backlight on the watch; the notification is in the watch's Notifications app. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.83a2 | Plasma's own toggle | Plasma Mobile: DND from the quick settings (it sets `plasmanotifyrc` `[DoNotDisturb] Until`, which Plasma's `Inhibited` property doesn't report); `notify-send Test plasma`; then DND off and again; with `dnd.sync = on` toggle it once more | Silent while on, buzzing once off. With `dnd.sync` the watch's Quiet Time follows each toggle within a second (the file watch), and a DND for one hour ends Quiet Time when the hour is up. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.83b | Urgent and DND off alert | Still in DND: `notify-send -u critical Test urgent`; then DND off and `notify-send Test after` | Both buzz and pop up; neither has the DEBUG line. |
| 5.83c | The pref decides | DND on, `settings set notifRespectPhoneSilence false`, `notify-send Test pref-off` | The DEBUG line is there, but the watch buzzes as usual (the firmware ignores the flag with the pref off). |
| 5.83d | Extensions too | DND on, pref on: a message through the Matrix extension (or `stoandl ext` test extension) | Lands silently like 5.83a. |
| 5.83e | Older watch drops | Time Steel connected, `stoandl daemon set notification.respect_dnd true`; DND on: `notify-send Test steel`, then `notify-send -u critical Test steel-urgent`; DND off: `notify-send Test steel-after` | The first never reaches the watch; the urgent and the last one buzz. With `respect_dnd false` the first arrives too. The GUI row *Respect Do Not Disturb (older watches)* follows the key live. |
| 5.83f | Calls during DND | OnePlus 6 with the Time 2 (pref on) or the Time Steel (`respect_dnd` on); DND on. Call it from an unknown number; then add that number as `+49 …` to *Ring during Do Not Disturb* (`call.dnd_allow`) and call again; then list a contact's name instead and call from that contact | First call: INFO `Call from … doesn't ring the watch: Do Not Disturb, not in call.dnd_allow`, the watch stays still, and after hanging up a missed-call pin is on the timeline. The listed number and the listed name ring the watch. With DND off every call rings; with the pref (or `respect_dnd`) off nothing is asked and every call rings. |
| 5.83g | DND read fails safe | Plasma: `systemctl --user stop plasma-plasmashell` (or GNOME without a session), DND state unknown; send a notification and call | Delivered and ringing as usual (no DEBUG "marked silent"). After plasmashell is back and DND on, the next notification more than a minute later is silent again. |
| 5.83h | Dismissal sync, desktop side | Time 2 on fw ≥ 4.46, `settings set notifDismissalSync true`, `notification.sync_dismissals` on. `notify-send` one, close it in the desktop's notification list | It leaves the watch's popup and the watch's Notifications history. ✅ op6 2026-11-29 (Time 2, fw 4.47.3). |
| 5.83i | Dismissal sync, wrist side | Same watch: a new notification, Dismiss it on the wrist; another, Reply to it (Plasma with the reply patch) | Both are gone from the watch's Notifications history. ✅ op6 2026-11-29 (Time 2, fw 4.47.3). |
| 5.83j | A re-send stays dismissed | An extension notification with a fixed `itemId` (an example extension, or Matrix re-delivering an event after `stoandl ext restart matrix`), dismissed on the wrist, then sent again with the same id | The second send isn't shown. |
| 5.83j2 | The assistant's anchor after a dismiss | Same watch, the assistant extension with a key: Dismiss the *Ask Claude* card on the wrist, then `stoandl ext restart assistant` (it re-sends the anchor) | The anchor shows again; `state.json` under `~/.local/state/stoandl/assistant/` holds `"cardGen":{"assistant:anchor":1}`. The same for *Reading aloud is off* (assistant `speak = off`, Hold Down in the app): dismiss it, Hold Down again, it shows. |
| 5.83k | Pref off keeps history | `settings set notifDismissalSync false`; repeat 5.83h | It leaves the popup but stays in the history (the behaviour before 4.46). The GUI's help on *Sync Notification Dismissals* and on *Clear dismissed notifications* name each other. ✅ op6 2026-11-29 (Time 2, fw 4.47.3: the popup went, the history kept it). |
| 5.83l | Is callaudiod there | OnePlus 6: `busctl --user status org.mobian_project.CallAudio` | Note whether it answers (Plasma Dialer starts it). If not, 5.83m expects INFO `[call] no callaudiod (org.mobian_project.CallAudio) on the session bus; the call stays on the earpiece` instead of the loudspeaker. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.83m | Answer on speaker | `stoandl daemon set call.answer_on_speaker true`; incoming call, answer on the watch | About a second after the call connects: INFO `[call] answered on the watch → loudspeaker (the dialer)` (`(callaudiod)` without Plasma Dialer), and the caller is heard from the loudspeaker. Plasma Dialer's call screen shows the speaker on. ✅ op6 2026-11-29 for the callaudiod route (Time 2, a VoLTE call; first silent on the phone's own call-audio bug, fixed outside stoandl); the dialer route is to be tested. |
| 5.83n | Not over a headset, not from the phone | With Bluetooth earbuds connected, answer on the watch; then without them answer on the phone's screen; then key off and answer on the watch | Earbuds: INFO `a headset is in use, keeping it`, audio stays in the earbuds. Phone-answered and key off: the earpiece, no `[call] … loudspeaker` line. |

## 7. Regression sanity  (run after any of the above)

- Notifications still bridge to the watch (`Notification queued for watch`
  in log).
- Watch→desktop dismissal still works.
- `stoandl fakecall ring` / `config` still function.

### 6.1 `config` launches the app if needed

- With a **configurable** PKJS app **not** open on the watch, run
  `stoandl config "<app>"`. The watch should **launch the app**, and the
  config page should still open. Log: `OpenConfig: <app> not running —
  launching it for its config page`, then `OpenConfig: got URL: …`.
- With the app already open, it should behave as before (no relaunch).
- A non-configurable or unknown app → `No config page available (app not
  found, not configurable, or it didn't start in time)`, non-zero exit.

## 5.84 Heart rate zones and each workout's heart rate  ✅ Signed off by daily use (2026-12-16)

The health profile shows libpebble3's derived zones (`hr_zones`, 5.77p), and each workout gets its heart rate from
the minute records it spans (`health/ActivityHr.kt`): the one source for `activities.ndjson`, the
`GetHealthSeries` metric `activities` (`health/HealthSeries.kt`, where the other series' rows moved) and through
them `stoandl health activities` and the GUI's Workouts card. Off-device: daemon `HealthProfileTest`,
`ActivityHrTest`, `HealthSeriesTest`. GUI: the smoke against the mock (Health profile *Born in* and the zones;
the Health tab's workouts for a day and a week, with and without heart rate).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.84a | A walk with heart rate | `stoandl health profile set hrm_activity on`; walk briskly for 10+ minutes until the watch records the walk; `stoandl health sync`, then `stoandl health activities` and `stoandl health dump activities` | The walk's row has AVG and MAX (bpm). Its `activities.ndjson` object has `avg_hr`, `max_hr` and `hr_zone_min` (`"1"`, `"2"`, `"3"`), the minutes adding up to at most the walk's `duration_min`. |
| 5.84b | Matches the wrist | The watch's own workout summary (or the Health app's HR card) for that walk; the GUI's Health tab, Today | The Workouts card lists the walk with the walk figure, "Walk · N min · D km", the time and "avg … · max … bpm" as on the wrist, and a zone bar whose colours (Fat Burn, Endurance, Performance) follow the legend's minutes. Weekly and Monthly list the period's workouts with their dates. |
| 5.84c | Without heart rate | `health profile set hrm_activity off` and `hrm_interval 1h` (or `hrm off`); a short walk; sync | `health activities` shows `-` under AVG and MAX, the export has no `avg_hr`/`max_hr`/`hr_zone_min`, and the GUI row says "no heart rate (turn on HR during activities)"; tapping it opens the Health profile. Put the settings back afterwards. |
| 5.84d | Older rows keep their place | an `activities.ndjson` with rows older than `health.export_days` | Those rows stay as they were (no HR fields added); the rows inside the window gain them at the next export. |

## 5.85 Permission reasons, required and dangerous; prompt lifetime and length; the microphone grant  ✅ Signed off by daily use (2026-12-16)

`PermList` and `PermPending` end in the manifest's `reason` and `required` (`required` / `optional` / empty when the
app doesn't say); the desktop prompt lists `• label — reason` and marks required ones; Notifications are `dangerous`.
`PermissionPrompter` keeps a stopped app's prompt until 5 min after it was posted while its request waits, re-posts
only for a new request, fits the watch body into 512 bytes (dropping Allow there when it can't list them all) and
answers only what is still undecided. Off-device: daemon `PluginsTest`, `PermissionPrompterTest`; GUI: the smoke
against the mock (`stoandl-smoke: perms …` with kind, tag and reason; `perm banners …` with reasons).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.85a | Reasons and tags | `plugins.enabled` on; install a manifest-v2 `.pbw` whose `usesPermissions` gives a `reason` for each and marks one `required` and one optional; open it; `stoandl perms list <app>` | Each row shows `[required]` or `[optional]` and its reason on the next line; a permission of an app that says nothing about required has no tag. The GUI's Permissions dialog shows the reason under the label and a Required / Optional chip (none for the untagged), and "<app> needs these to work: …" while the required one waits; the Apps page banner names the reason in brackets (a `<b>` or `&` in it shown as typed, as in the dialog's "needs these to work"). The optional one is in neither `stoandl perms` (pending) nor the banner until the app uses it. |
| 5.85b | Desktop prompt | The same app's first request | The desktop notification lists `• label — reason`, the required one marked `(required)`; a reason with `<b>` or `&` shows literally, not as markup. The watch prompt lists the labels only. |
| 5.85c | Dangerous under Never | `stoandl daemon set plugins.permission_policy never_ask`; an app that asks for `Notifications` | It is still prompted; the GUI row shows the warning icon ("Sensitive: asked even when the policy says Never"). Other requests are allowed automatically. |
| 5.85d | A prompt outlives a short-lived app | A watchface whose PKJS asks for a permission and exits within seconds (or `stoandl plugins read` on a plugin needing one); then don't answer | The watch and desktop prompts stay up; about 5 min after they appeared both go (the request still waits: `stoandl perms` lists it `[not running]`). Repeat and press Allow on the watch within the 5 min: `perms list` shows it granted. Repeat and answer in the GUI instead: both prompts go at once; `perms later <app>` likewise. |
| 5.85e | Long list on the watch | An app declaring more than 15 internet domains (`usesPermissions` with long host names) | The watch prompt ends in "and N more — answer in stoandl" and offers Deny and Later, no Allow; the desktop prompt lists every domain with Allow. Answer one domain in the GUI: no new watch alert. |
| 5.85f | Microphone refused with plugins off | Time 2 on fw ≥ 4.43; `plugins.enabled` off; an SDK-111 app calling `mic_capture_start` | The capture is refused by the watch (the app's error path); the GUI's Permissions dialog says everything is allowed except the watch microphone. |
| 5.85g | Microphone allowed with plugins on | Same watch: `plugins.enabled` on and `stoandl daemon set plugins.permission_policy always_ask` (the microphone is a read: under the default `ask_if_exfiltrating` an app without a companion or an internet permission gets it without a prompt); open the app again | The "Use the watch's microphone" prompt appears; after Allow the app captures without a reinstall (the log shows the AppDB entry re-sent, not the app). Put the policy back afterwards. |
| 5.85h | Deny revokes | While it captures: `stoandl perms deny <app> WatchMicrophone` | Capture stops or the next one is refused. Health bits in the same word take effect from v4.48.0 (PebbleOS `f29e0fb56`; 4.47.3 stores and ignores them): 5.85j. |
| 5.85i | Allowed by the policy now | `plugins.permission_policy` `always_ask`; an app asks for a read (`Location`) while it also has an undecided `Notifications`; let the prompt up and close the app; `stoandl daemon set plugins.permission_policy never_ask` | The watch and desktop prompts go at once (not 5 min after they appeared); `perms list <app>` shows `Location` `auto`. Put the policy back afterwards. |
| 5.85j | Health permission enforced (fw ≥ 4.48.0) | Time 2 on 4.48.3, `plugins.enabled` on, `plugins.permission_policy` `always_ask` (or the default, with an app that also has an internet permission not denied): install a watchface built with SDK ≥ 5.113 that declares Health and shows steps or heart rate; leave the prompt unanswered; then Allow; `stoandl perms deny <app> Health`; then `stoandl perms reset <app> Health` under `never_ask`; finally `stoandl daemon set plugins.enabled false` | While Health waits the face shows 0 steps and no heart rate (the AppDB entry carries `HEALTH_ENFORCED` without `HEALTH_GRANTED`, PebbleOS `f29e0fb56`). After Allow the data is back without a reinstall (the log shows the AppDB entry re-sent, not the app). Deny: 0 again. Under `never_ask` it gets its data without a prompt. With plugins off no permission bits are sent and the face reads its data again. Off-device: fork `AppPermissionsTest` (`LocalWatchPermissionsTest`, `ENFORCED`/`GRANTED` at :1132-1133). Put the policy back afterwards. |

## 5.86 Settings pages: granted hosts only, checked redirects, `Pebble.openUrl`  ✅ Signed off by daily use (2026-12-16)

`ConfigPageServer.open` takes the app's `ConfigPagePolicy` from libpebble3 (`configPageDomains`, null while plugins
are off or the app may reach any host, `mayLoadInConfigPage` and `configPagePermission`). The page URL's own host
is checked by libpebble3 before the daemon sees it (PKJS `mayOpen`, `appConfigPageUrl`): refused, `OpenConfig`
returns "". An http(s) page is fetched hop by hop (`Redirect.NEVER`, the fork's `nextRedirectHop`), each hop
checked; a refusal answers 403 with the `perms allow` line naming the permission the check used and records the
request. With domains the page gets a `Content-Security-Policy` (`default-src 'self'` plus https/wss/http/ws on
any port for each domain, `*.domain` and the page's own host, `worker-src`/`object-src 'none'`, `form-action` the
same) and a lockdown script before the page's own (WebRTC removed, navigations, `window.open` and links to other
hosts cancelled, in the page and the same-origin windows it opens or frames). Every pbw page's shim has
`Pebble.openUrl`, scripts running or not. GUI: nothing new (the page runs in the browser). Off-device:
`ConfigPageServerTest` (the lockdown under node), `ConfigPageBridgeTest` (`openUrl` under node), fork
`NetworkGateTest`. Log: `tail -f /tmp/stoandl.log | grep -E "OpenConfig|Config page|config page"`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.86a | Granted host only | `plugins.enabled` on; a v2 app whose `usesPermissions` names only its settings page's host (`Internet/<host>`), allowed; `stoandl config <app>`; in the browser's console run `fetch('https://example.com/')` and `new WebSocket('wss://echo.websocket.org/')` | The page loads and works (its own scripts and images from its host); both calls fail with a Content-Security-Policy error in the console. `typeof RTCPeerConnection` is `"undefined"`. The response headers (Network tab) carry the policy listing the host and `*.host`. |
| 5.86b | Page host not granted | `stoandl perms deny <app> Internet/<host>`, `stoandl config <app>`; then `stoandl perms reset <app> Internet/<host>` with the app running on the watch, `stoandl config <app>` again | Denied: the CLI prints "No config page available" and no tab opens; log `Not opening <app>'s config page` (pbw `configPage`) or `Not opening <app>'s page` (PKJS). After `reset`: the permission prompt appears on the watch and the desktop while the CLI waits; Allow within the wait opens the page, a later Allow needs `stoandl config` again. |
| 5.86c | Redirect to another host | An app whose config URL redirects (302) to a host it isn't granted (a short-link service, or a test server) | 403 naming the redirect's host, not the first one's, and `perms allow <app> Internet/<that host>`; nothing is fetched from it (its server log). Allowing that host too makes the page load. With the app not running on the watch the request shows only in the GUI and `stoandl perms`, as the page says. |
| 5.86d | CDN fonts and scripts | A v2 settings page that loads a script or font from a CDN it doesn't declare | The CDN loads are refused (console); `stoandl perms allow <app> Internet/<cdn host>` and opening the settings again fixes it. |
| 5.86e | Plugins off, legacy apps unchanged | `plugins.enabled` off; a Clay page (5.40a) and an http(s) page (5.40f); then plugins on with a legacy app (no `usesPermissions`) | Both load and save as in 5.40, with no `Content-Security-Policy` header and no `RTCPeerConnection` removal. |
| 5.86f | `Pebble.openUrl` | Plugins on; a page with `configPage` in its pbw that calls `Pebble.openUrl('https://example.com/help')` from a button; then from the console `Pebble.openUrl('javascript:alert(1)')` and, without a click, `Pebble.openUrl('https://example.com/')` | The button: a confirm "Open https://example.com/help?", OK opens a new tab (the promise resolves `true`), Cancel resolves `false` with no tab. `javascript:` rejects with "openUrl needs an http(s) URL" and shows no confirm. Without a click the browser may block the popup: then it resolves `false`. In the new tab `window.opener` is `null`. Again with another app in front on the watch (so the app's PKJS isn't running) and no plugin: `Pebble.openUrl` still works, `Pebble.targets()` resolves `[]`. |
| 5.86g | Navigations and windows | The page of 5.86a; in its console run `location.href = 'https://example.com/?x=1'`, `window.open('https://example.com/')`, then `var f = document.body.appendChild(document.createElement('iframe')); typeof f.contentWindow.RTCPeerConnection`; and click a link the page has to another host | The navigation and the window are refused with "stoandl: this settings page may not open …" in the console (in Firefox without the Navigation API the navigation goes through); the frame's `RTCPeerConnection` is `"undefined"`; the link doesn't open. A link to the page's own host, and Save, still work. |
| 5.86h | Page on another port, legacy refusal | A v2 app whose settings page is `https://<host>:8443/…` with `Internet/<host>` granted; then a legacy app (no `usesPermissions`) with its settings tab open, `stoandl perms deny <app> GlobalInternet`, reload the tab | The 8443 page's scripts, styles and XHRs load (the policy lists `https://<host>:*`). The legacy tab's 403 says `stoandl perms allow <app> GlobalInternet`, and following it makes the reload load. |

## 5.87 Battery drain per watchface  ⚠️ UNVERIFIED (needs the Time 2 on fw ≥ 4.39, and again on fw ≥ 4.45 for the 575/569 B layouts)

`HeartbeatStore.watchfaces` groups the hourly heartbeat's measured `soc_pct_drop` by the face it names
(`watchface_uuid`/`watchface_name`, in every record since fw 4.39). An hour counts for a face only when it
and the hour before name the face, it was off the charger and the face was in front for ≥ 80 % of it
(`watchface_time_ms`). D-Bus `BatteryWatchfaces`, CLI `stoandl watch battery faces`, GUI Battery page →
**Watchfaces** card. Off-device: `HeartbeatStoreTest` (switch, charging and app hours left out; sums and
rates), `HeartbeatLayoutTest` (the strings at each layout's offsets). Raw strings:
`stoandl watch battery heartbeat --all | grep watchface`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.87a | Faces named | Time 2 on fw ≥ 4.39, connected a few hours; `stoandl watch battery heartbeat --all \| grep watchface` | `watchface_name` is the face on the wrist and `watchface_uuid` its `{uuid}`, in the newest record even though no face launched in that hour. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.87b | Two faces | Wear face A for a day off the charger, then face B for a day; `stoandl watch battery faces --since 3d` | Two rows, A and B by name, with plausible hours (about a day each, less the switch hour and charging) and a %/h near `watch battery insights`'s discharge rate; B carries `now`. The hour of the switch counts for neither. |
| 5.87c | App hours left out | While on face B, run a workout or another app in front for most of an hour; re-run 5.87b after the next heartbeat | B's hours don't grow by that hour (its `watchface_time_ms` is well under 80 % of the hour: check with `heartbeat --all`). |
| 5.87d | Few hours | Switch to a face C for 2–3 hours, then `faces --since 1d` | C's row has `few hours`; in the GUI it is dimmed with "few hours". |
| 5.87e | GUI card | GUI → Watch → Battery insights, 7 days | A **Watchfaces** card below "What drew power": each face with its menu icon (a generic glyph for a face without one), its name, "1.4 %/h over 37 h", a bar scaled to the worst face, `now` on the current face, and the footer about other use counting too. Switching to 24 h re-reads it. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.87f | Older firmware | A watch on fw ≤ 4.38 (or its stored records) | `faces` says "No watchface hours yet …"; the card shows its placeholder. With the watch disconnected instead, `faces` says "…: no watch connected …" and the card "No watch connected"; with `battery.heartbeat` off (and `battery.history` on) the card says "Battery capture is off" and offers to turn it on. |
| 5.87g | fw ≥ 4.45 | Repeat 5.87a–b on fw 4.45/4.46 or later (575/569 B records) | Same results: the strings are read behind the two removed metrics. |

## 5.88 Notification history groups, the notification on screen  ✅ Signed off by daily use (2026-12-16)

An extension's `notify` carries an optional `sender` (the Sender attribute, cut to 64 bytes), which the
watch's notification history groups by; the Matrix extension sends a group room's name, nothing for a DM.
`notification.window_state` projects libpebble3's `notificationWindowState`, so the next connection's
handshake offers `SupportsNotificationWindowState`; the watch then reports the notification its window shows
(`WatchActionRouter.onDisplayedItem`, DEBUG `Watch displaying notification <id> (owner <owner>)`), the
item's owner gets `onDisplayed`, and an extension's `replyToDisplayed` replies to the one on screen.
Off-device: `SenderAttributeTest`, `DisplayedItemTest`, `LibPebbleConfigProjectionTest`,
`ServiceForConfigKeyTest`, Matrix `client_test.go`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.88a | Room groups | Time 2 on fw ≥ 4.39, Matrix extension running, the watch's Group by Sender (`notifGroupingRange`) set to 1 Day or more: on the watch under Settings → Notifications (its default, Never, groups nothing), or `stoandl settings set notifGroupingRange "1 Day"`, which takes effect on fw ≥ 4.48.0 (the first release that syncs it). Two people post in one group room, then one of them in a DM; open the watch's Notifications app | The two room messages sit in one group labelled with the room's name (each card still shows its sender as the title, the room as the subtitle); the DM is its own group under the person. |
| 5.88b | Older firmware | The same on a watch below 4.39 (or the Time Steel) | Nothing changes from before: the cards look the same and nothing fails (the attribute is ignored). |
| 5.88c | Window state off | Time 2 on fw ≥ 4.40, `notification.window_state` off (the default), `STOANDL_LOG=DEBUG`; open a notification on the watch | No `Watch displaying notification` line from stoandl, not even at a connect or disconnect (libpebble3's `null` there repeats the last report, which stoandl doesn't log); an extension gets no `onDisplayed`. |
| 5.88d | Window state on | `stoandl daemon set notification.window_state true` (or the GUI row *Tell stoandl what's on screen* under Settings → Notifications → On the watch), then `stoandl watch disconnect` / `connect`. `notify-send A one`, open it on the watch, scroll to an older notification, close the window | DEBUG `Watch displaying notification <id> (owner desktop)` when it opens, a new line with the other id on scrolling, `Watch displaying notification null` on close. Before the reconnect no notification id is reported (the capability is sent in the handshake). ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.88e | onDisplayed | A test extension (Python helper, `ext.on_displayed = lambda i: ext.log("shown " + i)`) sends a notification; open it on the watch, then open a desktop notification | `[<ext>] shown <itemId>` in the log for its own item only, nothing for the desktop one. |
| 5.88f | replyToDisplayed | The test extension calls `reply_to_displayed("On my way", on_result=…)` while the Matrix notification of 5.88a is on screen; then again with the window closed; then while a notification without Reply (a `notify-send` one on GNOME) is open | First: `sent` with the sender's name as title, and the reply appears in the Matrix room as a reply to that message. Window closed: `none`. No Reply action: `not_replyable`. |
| 5.88f2 | canReplyToDisplayed | Window state on as in 5.88d, the assistant with `tools.reply = true`, `STOANDL_LOG=DEBUG`. With the Matrix notification of 5.88a open, Quick Launch the Assistant app and ask "reply on my way"; then open the app with no notification on screen (from the launcher) and ask the same; then over a `notify-send` notification on GNOME (no Reply) | First: the question carries `reply_to_notification` and the reply is sent (5.94f). No notification, or one without Reply: the tool isn't offered (no `replyToDisplayed` request in the log, Claude says it can't reply); each question from the app logs the extension's `reply: canReplyToDisplayed replyable=true|false err=""` first. |
| 5.88g | `at` in the past | Open notification X, close it, wait 10 s, call `reply_to_displayed("x", at=<a time while X was open>)` | `sent`, title X: the history covers the moment asked. |
| 5.88h | Matrix read on view | Matrix extension settings (GUI form or `stoandl ext config matrix mark_read_on_view true`), window state on as in 5.88d. Someone posts in a room; let its popup show, then open an older one from the Notifications app | NeoChat shows each message read by you within a few seconds of it showing, the popup's too (it counts as it appears: the watch can't tell whether anyone looks); the notification stays open and on the watch (the receipt's echo doesn't clear it). Reading another message of that room in NeoChat still clears the room's notifications off the watch. With the option off, showing sends nothing. |
| 5.88i | Matrix settings form | GUI → Apps → Extensions → matrix → Settings | A form with the homeserver, user ID, password/token/recovery key as password fields, Notify on, quick replies, the mark-read options, previews, voice notes as text, key backup and log level, showing the current values; saving one keeps the rest of the `config` file (the `*_file` lines too) and restarts the extension. |

## 5.89 Automatic firmware install in a time window  ⚠️ UNVERIFIED (needs a Core watch one release behind the latest on GitHub, `firmware.github` on)

`firmware.auto_update` makes `FirmwareControl.autoUpdateOrNotify` (each fresh connect, the daily loop, and
once when `firmware.auto_update_window` opens) install a newer release with `FirmwareUpdateTrigger.AutoUpdate`
instead of only notifying: a release (a classic watch's Rebble `-rbl` ones too), not a pre-release, not in
recovery, not over a dev build, on the watch it checked, each (watch, version) once. On the reconnect running
it: **PebbleOS updated** on the watch and the desktop. Log: `Installing firmware <v> automatically on <watch>
(running <old>)`, or `Not installing firmware <v> automatically[ after all]: <reason>`. Off-device:
`FirmwareAutoUpdateTest`, `FirmwareCheckLoopTest` (one run per opening, a re-plan, past midnight),
`ConfigSchemaTest`.
Flash on charger.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.89a | Any time | Watch on the release before the latest, `stoandl daemon set firmware.auto_update true` (or GUI → Settings → Firmware & language → *Install updates automatically*), window empty; `stoandl watch disconnect`, `stoandl watch connect` | Within seconds of the connect the install starts on its own (`Installing firmware … automatically`; the Watch page's firmware banner shows the progress), with no Update notification first. |
| 5.89b | PebbleOS updated | After 5.89a, let the watch reboot and reconnect | One **PebbleOS updated** notification on the watch and one on the desktop, `<watch> was updated to <v>`, without an Update button. Another disconnect/connect shows nothing more. |
| 5.89c | Window closed | Back on an older release (sideload it), window set to a range not holding now (e.g. starting two hours from now, `HH:MM-HH:MM`); reconnect | Nothing installs; the usual **Firmware update** notification with Update appears (if `firmware.notify` is on). |
| 5.89d | Window opens | Leave the watch connected through the start of the window of 5.89c | At the window's start (on a suspended phone: its first wake after it) the install starts on its own; 5.89b follows. A reconnect later in the same window installs nothing more. |
| 5.89e | GUI rows | GUI → Settings → Firmware & language → Updates and downloads, with a source on | *Install updates automatically* below *Tell me about updates*, and *Only between* (placeholder `02:00-05:00`) greyed out until it is on. `2am-5am` is refused with the 24-hour hint; `23:00-02:00` and empty are accepted. |
| 5.89f | Quiet Time pause | `power.quiet_time_link_off` on, the watch's Quiet Time 22:00–07:00, window `02:00-05:00` | Nothing installs overnight (the link is paused, documented); the reconnect after Quiet Time is outside the window and only notifies. |
| 5.89g | Not a release | A dev build on the watch (e.g. a local `-dirty` build) with auto on and no window; reconnect | No install, `Not installing firmware … automatically: the watch runs …, not a release`, the Update notification instead. |
| 5.89h | Pre-release | `firmware.github_prereleases` on while GitHub's newest build for the watch is a `-rc`/`-beta`, auto on, no window; reconnect | No install, `Not installing firmware … automatically: … is a pre-release`, the Update notification for it instead. |
| 5.89i | Classic watch | A classic watch (e.g. Pebble Time) one Rebble release behind, `firmware.cohorts` on, auto on, no window; reconnect | The `-rbl` release installs on its own as in 5.89a; 5.89b follows. |
| 5.89j | Another watch meanwhile | Two watches; with auto on, connect the outdated one and, while `stoandl firmware status` says `downloading`, `stoandl watch connect <the other>` | The other watch isn't flashed: `Not installing firmware … automatically after all: <other> is connected now, not <first>`; `firmware status` goes back to `idle`. Reconnecting the first one installs it. |

## 5.90 App data usage and the plugin action log  ⚠️ UNVERIFIED (needs a watch, a PKJS app that makes XHRs to two hosts, a phone with Wi-Fi and mobile data under NetworkManager)

`PluginControl.dataUsage`/`actionLog` read libpebble3's `AppDataUsage` and `PluginActionLog` (kept 30 days) for
D-Bus `AppDataUsage(i)` and `PluginActionLog(s)`, `stoandl perms usage [days]`, `stoandl plugins log [app]`, the
GUI's Apps & Faces → *Data usage* page and the Permissions dialog's *Network (30 days)* and *Recent plugin
actions*. Off-device: `PluginsTest` (record layout through `byApp`, mobile only from Cellular, days clamped, the
log's layout and cleaning); GUI smoke (`stoandl-smoke: data usage …`, `perms network …`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.90a | Two hosts on Wi-Fi | On Wi-Fi, open a PKJS app that fetches from two hosts (e.g. a weather app with a separate icon or geocoding host), let it load, then `stoandl perms usage` | The app with its total and request count, and under it both domains with their own totals; no "mobile" share. A domain the manifest doesn't list says `(not declared)`. A legacy app (no permissions in its manifest, e.g. WarnWeather) is one line, `any host (legacy app)`: libpebble3 files its traffic under `GlobalInternet`, never by domain; the per-domain check needs an app built with the newer SDK. op6 2026-11-29 with WarnWeather 3.4.1 (20 declared domains): per-domain lines ✅, but every declared one read `(not declared)` once its permission was allowed; fixed in the fork (a decision kept no `declared`), re-check that the domains it now uses show no `(not declared)`. |
| 5.90b | Mobile share | Wi-Fi off, mobile data on (`nmcli` shows the modem connection active); open the app again; `stoandl perms usage` | The same app, now with `N% mobile` on the app line and on the domain(s) it reached over mobile; the Wi-Fi share from 5.90a stays. `stoandl perms usage 1` shows today only. |
| 5.90c | GUI page | GUI → Apps & Faces → *Data usage* | The app with its total, `· N% mobile ·` and requests; tapping it lists both domains. *Period* → *Last 7 days* re-reads; an app without traffic in the period isn't listed, and "No app traffic in the last 7 days" shows only when no app had any. |
| 5.90d | Dialog | The app's *Permissions* button | Below the permissions, *Network (30 days)* lists the same domains and totals as the page; an app that made no request says it hasn't used the network. |
| 5.90e | Plugin action | Plugins on; a watchapp or plugin page that invokes a plugin action (or the watch's Watch Settings plugin changing a setting), then `stoandl plugins log` and `stoandl plugins log <app>` | A line `<time>  <app> → <plugin>.<action>`, the Watch Settings arguments under it; a failed one ends `failed: <code>: <message>`. The app filter shows only that app's; an unknown name prints "No plugin actions logged for …". |
| 5.90f | Dialog actions | The same app's *Permissions* dialog | *Recent plugin actions* with the newest first (at most 10), a failed one's line in red. An app that never ran one has no such section. |
| 5.90g | Plugins off | `plugins.enabled` off, open the PKJS app of 5.90a again | `perms usage` still counts its traffic; the dialog still shows the network section. |
| 5.90h | No NetworkManager | On a machine without NetworkManager (or with it stopped), open the app | Its traffic is counted, none of it as mobile. |

## 5.91 Blood oxygen (SpO2)  ✅ Signed off by daily use (2026-12-16)

The fork reads and writes the watch's 3-byte `spo2Preferences` record (`Spo2PreferencesValue`, held back below
4.42.0), stores the v14 minute record's `spo2_percent`/`spo2_quality` (Room version 58 since the 1117046d merge,
55 before), and the daemon reports
`spo2`/`spo2_interval` in `GetHealthProfile` (fourth field: `needs a Time 2`, `needs PebbleOS 4.42`), the
`spo2` series of `GetHealthSeries` and the `spo2*` export fields. Off-device: `HealthProfileTest`,
`HealthSeriesTest`, fork `Spo2PreferencesValueTest`, `HealthDataParserSpo2Test`, `Room58MigrationTest`;
GUI smoke (`stoandl-smoke: health spo2 …`, `health profile spo2 …`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.91a | Upgrade | `stoandl backup`, then start the new jar on the existing database (`STOANDL_LOG=DEBUG`) | It starts without wiping anything (the watches, locker and health history are there); `stoandl health` shows the same days as before. ✅ op6 2026-11-28 (Time 2, fw 4.44.4). |
| 5.91b | Set on | Time 2 on ≥ 4.42 connected. `stoandl health profile set spo2 on`, then `spo2_interval 30min`; on the watch open Settings → Health | `ok:Set spo2 = on (synced …)`; the watch shows blood oxygen On, every 30 minutes. `stoandl health profile` lists `spo2 on (on\|off)` and `spo2_interval 30min (10min\|30min\|1h\|off)` with no `[…]`. |
| 5.91c | Wrist change | On the watch switch blood oxygen off (on 4.42–4.44 also set its *during activities* toggle on, which needs *HR During Activity*); then `stoandl health profile` | `spo2 off` within seconds (DEBUG `Health settings handleWrite: spo2Preferences -> …`). Then `stoandl health profile set height_cm <same>`: the watch keeps blood oxygen off. On 4.42–4.44 *during activities* stays on too; from 4.45 the watch has no such toggle (PebbleOS `57e61e3f6`) and its byte, unused, is handed back unchanged. |
| 5.91d | 5 minutes refused | `stoandl health profile set spo2_interval 5min` | `error:Expected 10min/30min/1h/off …`; nothing is sent. |
| 5.91e | Readings | Blood oxygen on, every 10 min; keep the watch on and sit still for an hour (or sleep with it); `stoandl health sync`, with `health.export_samples` on | `samples/<today>.ndjson` has minutes with `spo2` (90–100) and `spo2_q`; `daily.ndjson` has `spo2_avg` and `spo2_min` for the day. |
| 5.91f | GUI card | GUI → Health, Daily, then Weekly | A *Blood oxygen* card after Heart rate: dots at the readings' times with Average and Min in %; Weekly shows one average bar per day with readings. A day without readings has no card. |
| 5.91g | GUI profile | GUI → Settings → Health & battery → Health profile | A *Blood oxygen* card after Heart rate: the switch and *Measurement interval* (10 min, 30 min, 1 h, Off) follow 5.91b/c, and changing them reaches the watch. |
| 5.91h | Older firmware | A watch below 4.42 (e.g. 4.41.x) connected; `stoandl health profile`, then `set spo2 on`; GUI profile page | Both rows end in `[needs PebbleOS 4.42]`; the set answers `ok:Set spo2 = on (stored, but SpO2 needs PebbleOS 4.42)` and DEBUG `handleInsert: value is null: HealthParams spo2Preferences`, nothing written to the watch. The GUI's rows are locked with "SpO2 needs PebbleOS 4.42". After updating the watch to ≥ 4.42 the stored value is sent. |
| 5.91i | No sensor | The Time Steel (or a Pebble 2 HR) connected | Both rows end in `[needs a Time 2]`; the GUI's rows are locked; the Health tab shows no Blood oxygen card. |
| 5.91j | Offline wrist change | Time 2 on ≥ 4.42, blood oxygen off and synced. Bluetooth off on this device; on the watch switch blood oxygen on; here `stoandl health profile set weight_kg <same>`; Bluetooth back on | The watch keeps blood oxygen on, and `stoandl health profile` turns to `spo2 on` once it syncs: the weight save left the SpO2 record alone. |
| 5.91k | GUI follows the watch | GUI Health profile page open with the Time Steel connected (rows locked, "SpO2 needs a Time 2"); `stoandl watch connect "<Time 2>"` | Without reopening the page, the lock lifts once the Time 2 connects; switching back locks the rows again. |

## 5.92 Preferences plugin  ⚠️ UNVERIFIED (needs `plugins.enabled = true`, a watch, weather sync with a place, and a watchface built with the newer SDK that reads complications)

The daemon's built-in Preferences plugin (`plugin/PreferencesPlugin.kt`, uuid `…0001-000000000009`, the official
app's): `preferences/units`, `preferences/complications` from the new list key `plugins.complications` (at most
five `category/item[index].property` slots, `-` empty, default the official app's four) and
`preferences/weather_location` from weather sync's places (Location permission). Off-device:
`PreferencesPluginTest`, `ConfigSchemaTest`, `ConfigReloadTest`, `ServiceForConfigKeyTest`; GUI smoke
(`stoandl-smoke: plugins listed …`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.92a | Listed | `stoandl plugins`; GUI → Apps & Faces → Plugins | Preferences is listed (builtin) with `preferences/units, preferences/complications, preferences/weather_location`, no actions. With plugins off it isn't. ✅ op6 2026-11-29 (CLI). |
| 5.92b | Units | `stoandl plugins read preferences/units`; then `stoandl health profile set units imperial`, read again; on a watch on ≥ 4.45 set Temperature to Celsius on the watch, read again; toggle the watch's 24h clock; set Wind Speed to knots on a watch on ≥ 4.42, then connect one on 4.37–4.41 (or the Time Steel) and read again, and `stoandl plugins read weather/location` | One instance `units`: `locale` the watch's language (e.g. `en-US`; with no watch connected this machine's), `°C`, `km`, `km/h`, `hPa`, `mm`, `12h`/`24h` as the watch has it. Imperial gives `°F`, `mi`, `mph`, `inHg`, `in`; the Celsius pref turns only `temperature` back to `°C` (below 4.45 it stays `°F`, as weather does). The clock follows the watch. `wind_speed` is `knots` on the ≥ 4.42 watch; on the older one, which never got knots, `km/h` (`mph` imperial) in both reads, as that watch shows wind. |
| 5.92c | Slots | `stoandl plugins read preferences/complications`; `stoandl daemon set plugins.complications '-, calendar/event[0].title'`, read again; `daemon set plugins.complications 'weather'`; hand-edit `stoandl.conf` to six entries | The default four instances `0`–`3` (temperature, battery_level, starts_at, condition). After the set one instance `1` (`calendar`/`event`/`0`/`title`), at once, without a restart (log shows the key changed, nothing restarts). `weather` is refused (`expected category/item[index].property …`). The six-entry hand edit keeps the first five and logs a warning. ✅ op6 2026-11-29. |
| 5.92d | GUI row | GUI → Settings → Apps & plugins → *Complication slots* with plugins off, then on; edit it | Locked while plugins are off; on, it shows the four entries and saves an edit that 5.92c's read then shows; a malformed entry is refused with the daemon's message. |
| 5.92e | Weather locations | Weather sync on with `weather.locations` and `weather.gps`; `stoandl plugins read preferences/weather_location`; then turn weather sync off and read again | The current location first (`current` true; latitude/longitude once GeoClue has a fix), then each place with its coordinates; the instance ids are the ones `plugins read weather/location` uses. With weather sync off: no instances. |
| 5.92f | Location gate | A plugin or app without the Location permission subscribing to `preferences/weather_location` | It is refused (the permission is asked, `perms` lists it); after `perms allow <app> Location` it gets the places. `preferences/units` and `complications` need no permission. |
| 5.92g | A face | Install a watchface built with the newer SDK that shows complications (e.g. from upstream's `pebble-apps`) | It shows the four default readings in its slots; after 5.92c's set it shows the event title in slot 2 and leaves the others empty. |

## 5.93 Weather from a plugin (preferred plugins)  ⚠️ UNVERIFIED (needs `plugins.enabled = true`, weather sync with a place, a watch, and a second weather plugin: upstream's met-weather from `pebble-apps`)

`plugins.preferred` (`category/item=<plugin uuid>`, `plugin/PreferredSources.kt`) is projected into libpebble3's
preferred source plugins at start and on every config apply, only where it differs; `weather/location`'s choice
makes weather sync read that plugin once per sync (`weather/PluginWeather.kt`, 45 s) and build each place it has
from its instance, Open-Meteo answering the rest. `PluginList` gains `preferredFor`. Off-device:
`PluginWeatherTest`, `WeatherProviderTest`, `PreferredSourcesTest`, `ConfigSchemaTest`, `ServiceForConfigKeyTest`;
GUI smoke (`stoandl-smoke: preferred …`).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.93a | Install | `stoandl apps install met-weather.pbw` (built from upstream's `pebble-apps`); `stoandl plugins` | Met Weather is listed (pbw) with `weather/location` beside the built-in Weather; neither says `preferred for`. |
| 5.93b | GUI pick | GUI → Apps & Faces → Plugins: *Preferred plugins* → `weather/location` → Met Weather | The row shows Automatic (built-in first), then Weather (the built-in one) and Met Weather; after the pick `stoandl.conf` has `plugins.preferred = weather/location=<its uuid>`, the log `Preferred plugin for weather/location: Met Weather`, Met Weather's row says `preferred for weather/location`, and a weather sync starts at once. With only one weather plugin installed the card isn't there. |
| 5.93c | Weather app | After 5.93b's sync, open the watch's Weather app; check the log | The log's `Weather updated: n/n location(s) populated (°C); Met Weather: <places>` names the plugin for every place it serves, and no Open-Meteo request is made for them (`STOANDL_LOG=DEBUG`, or watch the network); the watch shows Met Weather's temperatures and conditions (compare with `stoandl plugins read weather/location <its uuid>`). On a Time 2: the 7-day list and hourly curve are there. |
| 5.93d | Pins and unit | Timeline after 5.93c; then `stoandl health profile set units imperial` | Sunrise and sunset pins from the plugin's daily sun times and highs/lows; the unit switch refetches and shows °F (the plugin's °C converted). |
| 5.93e | Fallback | Add a `weather.locations` place, then make the plugin fail (take the network away from it or `perms deny` its network permission) and sync | A place the plugin has no instance for comes from Open-Meteo (`Open-Meteo: <place>` in the log line); with the read failing, `Weather from Met Weather failed …; using Open-Meteo` and every place from Open-Meteo, the watch still updated. |
| 5.93f | Apps follow | A watchface subscribing to `weather/location` without naming a plugin | It gets Met Weather's instances; `plugins read weather/location` (no plugin named) answers from Met Weather. |
| 5.93g | Survives | `stoandl backup`, set Automatic in the GUI, `stoandl restore` the backup; then restart the daemon | The restore brings back Met Weather (log line, `preferred for` again) without a restart; after the restart it is still chosen (stoandl.conf wins over libpebble3's own copy). Picking the built-in Weather (or Automatic) goes back to Open-Meteo for all places. |
| 5.93h | Off | `stoandl daemon set plugins.enabled false`, sync | Weather comes from Open-Meteo (no plugin is registered while plugins are off); the GUI card and the settings row are locked or gone. |

## 5.94 Assistant tools: watch data, actions, timers and reminders, notes, replies  ✅ Signed off by daily use (2026-12-16)

The assistant offers Claude `read_watch_data`, `run_watch_action`, `set_timer`, `set_reminder`, `add_note` and
`reply_to_notification` per its settings (`tools.watch_data` and `tools.reminders` on, `tools.watch_actions`
and `tools.reply` off, `notes_dir` empty). The daemon answers the new extension methods `listPlugins`,
`readPlugin`, `invokePlugin` (as the host, behind `plugins.enabled`) and `addReminder` (a pin and its
reminder under the Reminders data source, `ext/ExtReminders.kt`). Off-device: `ExtPluginCallsTest` (with the
real `PluginControl` list), `ExtRemindersTest`, the assistant's `tools_test.go` (each tool against a fake daemon;
a declined action never reaches `invokePlugin`; one unanswered past 20 s "may still happen") and `claude_test.go`
(a lookup after a read carries it; each round's first-text limit).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.94a | Weather from the watch's data | Web search off. Ask "what's the weather tomorrow?" (anchor card or app) | The answer gives tomorrow's high/low and conditions for your weather place; the log shows `PluginRead weather/location from Weather (for extension assistant)`, the extension's `tools: read weather/location err=""` and an ask line with about twice the usual input tokens (two requests); no `Searching...`. Ask "will it rain at 3?": the hour quoted matches `stoandl plugins read weather/location` (local time, not UTC). |
| 5.94b | Plugins off | `stoandl daemon set plugins.enabled false`; wait a minute; ask the same | Claude answers without the watch's data (or says it can't know); no `PluginRead` line. Back on: 5.94a again within a minute. |
| 5.94c | Timer | "Set a 10 minute timer for the tea" | The answer says the end time (`… until 14:35.`); a *Tea* pin at that time in the watch's timeline (under *Reminders*); after 10 minutes the watch buzzes with a *Tea* reminder that has Dismiss. Saying it again within the same minute replaces the pin (one pin, buzzing at the later end time). Answer and pin ✅ op6 2026-11-29; the end-of-timer reminder came on time (shown 21:42:23.5, gone 1.2 s later while the user was dictating) but wasn't noticed as one: retest without touching the watch. |
| 5.94d | Reminder | "Remind me tomorrow at 9 to call Alice"; then "remind me yesterday at 9 to call Bob" | First: "… tomorrow, <weekday> <day> <month>, 09:00." and a pin at 09:00 tomorrow that buzzes then. Second: Claude asks back, or "Couldn't set the reminder: that time has passed", and no pin. "Remind me to buy milk" (no time) still becomes a to-do (5.76). First half ✅ op6 2026-11-29 (user; "Remind me tomorrow at nine AM to call back Bob", 17:47); the 09:00 buzz and the past-time case are still to see. |
| 5.94e | Pause the music, confirmed | `tools.watch_actions = true` in the assistant's settings form; music playing (MPRIS); "pause the music" | A card *Pause the music?* with Do it / Cancel; nothing happens until Do it; then the music pauses, the card goes, and the answer reads "Music paused." (log `PluginInvoke Music.set_playing (for extension assistant)`). Again with Cancel, or no press for 45 s: "Not done.", the music keeps playing, no `PluginInvoke` line. |
| 5.94f | Reply to the notification on screen | `tools.reply = true`, `notification.window_state` on (reconnect the watch). A Matrix message (or a desktop notification with Reply) arrives; with it open, Quick Launch the Assistant app, say "reply on my way" | The answer is "Replied to <sender>: on my way" and the reply reaches the room (or the desktop app). With `notification.window_state` off the tool isn't offered (5.88f2): Claude says it can't reply, and nothing is sent. Opening the app from the *Ask Claude* card and saying "reply yes": "The watch showed one of Claude's cards …", and no new question is asked. On an answer card (not the app) the tool isn't offered. |
| 5.94g | Notes | `notes_dir = ~/Notes` in the settings form; "note: the parking spot is C4" | "Noted." and `~/Notes/<today>.md` (0600) ends with `## HH:MM`, a blank line and the note; a second note the same day is appended below it. With `notes_dir` empty it becomes a to-do as before. File, 0600 and `## HH:MM` ✅ op6 2026-11-29; but the note was Claude's paraphrase ("Parking space: see (location noted)" for the dictated "Note, we are in parking space, see."), not the words said. |
| 5.94h | GUI form | GUI → Apps & Faces → Extensions → assistant → Settings | The five new rows (*Answer from your watch's data*, *Let Claude run watch actions*, *Timers and reminders*, *Reply to the notification on screen*, *Notes folder*) with their descriptions and help; changing one restarts the extension, and the next question carries the tools to match. |
| 5.94i | A slow Do it on a sleeping phone | Deep sleep on (op6), screen off, watch actions on as in 5.94e; "pause the music", then wait about 40 s before Do it | The phone stays awake until the answer: `systemd-inhibit --list` shows the assistant's block the whole time (renewed past 60 s), the music pauses and the answer card comes; after it the block is gone. |

## 5.95 Wrist mute for an hour  ✅ Signed off by daily use (2026-12-16)

A stray press on the wrist's "Mute *app*" action (right above Dismiss) muted NeoChat for good on 2026-11-30.
The wrist action now mutes for `WRIST_MUTE` (1 h, `pebble/WatchNotifier.kt`) through the same write as
`notif mute <app> 1h`. Off-device: `WristMuteTest` (the router's write, the end, the title cut).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.95a | Wrist mute is temporary | trigger a notification (`stoandl notif test`, or a chat app); open its action menu on the watch | The entry reads **"Mute *app* 1h"**. Selecting it shows "Muted for 1h". `stoandl notif list` shows `muted-until …` an hour ahead; log `Muted '<app>' for 1h from watch action`. That app's notifications are dropped (`Muted notification from <app> (always)`) until the hour is over, then arrive again with no unmute. |
| 5.95b | A long app name | an app with a name over ~55 bytes, its wrist action menu | The title is cut in the app name and still ends in ` 1h`. |

## 5.96 The watch wakes the phone to reconnect (Mode B)  ✅ Signed off by daily use (2026-12-16)

On 2026-12-05 the watch came back in range at about 08:20 but reconnected at 08:30, 10 s after the power key:
in Mode B the suspended controller scans only for devices flagged for remote wakeup, and the watch had
`WakeAllowed=false`, so it was looked for only during the phone's 1.5 s Wi-Fi wakes. stoandl now sets the flag on
each fresh BLE connect when `hci_uart.qca_keep_links_on_suspend` is on (`power/WakeOnWatch.kt`,
[deep-sleep.md](docs/deep-sleep.md#host-prerequisites-mode-b)); it needs a BlueZ that allows `WakeAllowed` for
bonded LE devices (op6 bluez 5.88-r100). Off-device: `WakeOnWatchTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.96a | Flag set on connect | `busctl --system set-property org.bluez <dev> org.bluez.Device1 WakeAllowed b false`; restart stoandl (or let the watch reconnect) | Log `Watch <dev> may now wake the phone (BlueZ WakeAllowed)`; `busctl --system get-property org.bluez <dev> org.bluez.Device1 WakeAllowed` is `b true`. A second reconnect logs nothing new. |
| 5.96b | Reconnect while the phone sleeps | screen off, carry the watch out of range until `link dropped, reason: Timeout`, leave the phone alone, come back after a few minutes | `connected and services resolved` within seconds of returning, with the phone still dark (journal: a wake from `serial0-0`, not the power key or Wi-Fi); no battery cost visible against a night without it (`stoandl watch battery`, phone `upower`). |
| 5.96c | A re-pair keeps it | `stoandl watch repair <name>` and pair again | 5.96a's log line once the new pairing connects; the flag is `b true`. |
| 5.96d | Mode A leaves it alone | boot with `qca_keep_links_on_suspend=0` (or on a laptop) | No `WakeAllowed` line; with `STOANDL_LOG=DEBUG` one `Not letting the watch wake the phone: the kernel drops Bluetooth links at suspend` line at start; the flag keeps whatever value it had. |
| 5.96e | Stock BlueZ refuses | Mode B with a BlueZ without op6-0003 | One WARN `Can't let the watch wake the phone: BlueZ refused WakeAllowed …` per run; the connection itself is unaffected. |

## 5.97 libpebble3 1117046d merge  ✅ Signed off by daily use (2026-12-16)

The fork merged upstream `1117046d` (45 commits past `de47e36f`). Room goes to **58** = upstream 57 + the fork's
SpO2 columns; the phone's database is the fork's old 55 (upstream 54 + SpO2), which clashed with upstream's 55, so
`MIGRATION_55_58` lifts it in one step. Upstream `aa974e3c` ends the health-settings echo loop (the watch's copy of
`activityPreferences` came back without the birth year, which re-dirtied it), and inserts the health settings on
the watch-prefs database (12) for a watch that takes watch prefs. Upstream `02e8cab9` made notification deletions
explicit, so the wrist Dismiss now marks the item read (`markNotificationRead`) instead of `markForDeletion`, which
would delete it from the watch's history whatever `notifDismissalSync` says. Upstream `a71337fb` drops health
minutes dated more than a day ahead. Off-device: fork `Room58MigrationTest`, `HealthSettingsEchoJvmTest`,
`BlobDbHealthRoutingTest`, `HealthFutureDataJvmTest`, `KoinGraphTest`; daemon `DismissalSyncTest`,
`DisplayedItemTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.97a | Upgrade in place | before the new jar's first start: `stoandl backup ~/stoandl-pre-1117046d.tar.gz`; with the daemon stopped, `cp ~/.config/stoandl/libpebble3.db ~/libpebble3-v55.db` (`sqlite3 ~/libpebble3-v55.db 'PRAGMA user_version'` → `55`, and note `SELECT COUNT(*) FROM health_data WHERE spo2Percent > 0`); install the new jar and start it; then the same two queries on `~/.config/stoandl/libpebble3.db`, `stoandl watch list`, the GUI's SpO2 chart | `58` and at least the noted count; no `Migration didn't properly handle` in the log; the known watches, locker and mutes are all there; the SpO2 minutes from before the upgrade are still charted. Rolling back to the old jar wipes the database (`fallbackToDestructiveMigrationOnDowngrade`): roll back the jar and `~/libpebble3-v55.db` together. ✅ op6 2026-12-15 (58, 76204 → 76493 rows, 692 SpO2 minutes, no migration error; the DB check by Python's sqlite3, the phone has no `sqlite3`). |
| 5.97b | Health settings sync once | `STOANDL_LOG=DEBUG`; pair the watch, or `stoandl health profile set height_cm 181`; watch the log for 2 minutes | One `insert: WatchPrefs UByteArray(storage=[97, 99, 116, 105, 118, 105, 116, 121, 80, …]) () hashcode: …` line (the key's bytes spell `activityPreferences`; the log names no key for this database; `insert: HealthParams` on a watch without BlobDB v1) followed by `insert: result = Success`; no repeating `Health settings handleWrite: activityPreferences` / `insert:` pairs. `stoandl health profile` keeps `birth_year`. ✅ op6 2026-12-15 (Time 2, fw 4.47.3: `height_cm` 173 then 172, one insert per change, `Success`, no loop, `birth_year` kept). |
| 5.97c | Wrist dismiss and the history | `settings set notifDismissalSync false`; `stoandl notif test`; dismiss it on the wrist; open the watch's notification history. Then the same after `settings set notifDismissalSync true` | Off: the item stays in the history. On: it is gone from the history. Either way it isn't shown again after a reconnect (`stoandl watch disconnect`, `watch connect`). ✅ op6 2026-12-15 (Time 2, fw 4.48.3: off kept it in the history, on removed it; neither came back after a reconnect). |
| 5.97d | Dismiss All and a plugin's Dismiss | two notifications, then Dismiss All on the wrist; a plugin notification (5.77t) dismissed on the wrist | Both behave as 5.97c for the setting in force; the plugin's dismiss closes nothing on the desktop. Dismiss All ✅ op6 2026-12-15 (Time 2, fw 4.48.3, sync on: both gone from the history); the plugin's Dismiss not run. |
| 5.97e | No future health rows | after a `stoandl health sync`: `sqlite3 ~/.config/stoandl/libpebble3.db "SELECT COUNT(*) FROM health_data WHERE timestamp > strftime('%s','now') + 86400"` | `0`. ✅ op6 2026-12-15. |

## 5.98 PebbleOS 4.48 prefs  ✅ Signed off by daily use (2026-12-16)

PebbleOS v4.48.0 whitelists 15 watch prefs, which the fork gates at that tag (`FW_4_48`, 5.77q). One of them is
new to stoandl: `activitySummaryMinute`, the minute of the day the watch adds the day's activity summary pin
(default 20:30). The watch has no menu for it, so only a phone sets it. It is a `time` row in Health, like the
night-backlight times but never set by weather. 4.48.0 also adds two clock sizes to `notifStatusBarStyle`:
3 *Bigger & Bolder* and 4 *Huge*. A watch synced before is asked for all its prefs once more
(`WatchPrefsSchema` 2), on this build's first connect whatever firmware the watch runs; the schema is stored with
the first pref the watch sends back. So it is best effort: only a watch already on 4.48 can send a summary time
another phone app set, and one resynced on 4.47 isn't asked again after it updates (5.98e). Off-device: fork `WatchPrefMinFirmwareTest`, `EnumWatchPrefUnknownCodeTest`,
`WatchPrefOptionGateTest`, `WatchPrefsSchemaTest`, `WatchPrefBoardGateTest`; daemon `WatchPrefsControlTest`,
`WatchPrefTextTest`.

From 4.48 (3af373d83) a backlight preset other than Advanced sets the keys it bundles on the watch (ambient sensor,
dynamic mode, intensity, timeout, motion, tap) and turns the backlight on; before, a preset written from a phone was
only stored. So on 4.48 a pin of one of those keys (or `lightEnabled = false`) is skipped while the preset, pinned or
else the one the watch shows, isn't Advanced, and the motion and tap rows also require Advanced. The watch shows
Advanced once those keys no longer match its stored preset (`backlight_get_preset`), and so does `lightPreset`'s row.
Some keys exist only on some boards (the fork's `boards`): app scaling and touch on the Time 2 and Round 2, the
Timeline Quick View fit for unsupported faces only on the Time 2, dynamic backlight not on the Pebble 2 Duo, the
accent colour not on a black-and-white watch. Those rows are left out for another board and never sent to it, and the
Watch Settings plugin neither lists nor writes them there.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.98a | Daily activity summary time | activity insights on (`stoandl health profile set activity_insights on`), a day with some history and steps; `stoandl settings set activitySummaryMinute 21:15`; `stoandl settings` | `ok:Set activitySummaryMinute = 21:15`; the row lists type `time`, `21:15`, in Health, without `fromweather` even while *Night backlight follows the sun* is on. The day's summary pin appears on the timeline from 21:15 (not if it was already removed that day). GUI, Settings → Watch preferences → Health: a time field, not a number. Set and read back ✅ op6 2026-12-15 (Time 2, fw 4.48.3); the summary pin at the new time not watched. |
| 5.98b | Huge status bar | in the GUI, Watch preferences → Notifications & timeline → Notification Status Bar, pick *Huge* (or `stoandl settings set notifStatusBarStyle Huge`); then on the wrist, Settings → Notifications → Status Bar, pick *Bigger & Bolder* | The wrist's menu shows Huge, and a notification's clock is the largest. Back on stoandl, the row reads *Bigger & Bolder* (not `Unknown (3)`), and the list offers all five sizes. ✅ op6 2026-12-15 (Time 2, fw 4.48.3: the wrist's Bigger & Bolder read back by name). |
| 5.98c | Backlight preset applies its bundle | `stoandl settings set lightPreset "Max Brightness"`; wait for the sync-back (a few seconds); `stoandl settings light`. Then pin `watch.lightPreset = Standard` and `watch.lightIntensity = High` in stoandl.conf, reconnect, and change the intensity on the wrist (Settings → Display → Backlight → Advanced) | The wrist's Backlight menu shows Max Brightness, and the rows read back the bundle: `lightIntensity` *Blinding*, `lightMotion` and `lightTouch` the preset's values (not Advanced). The motion and tap rows sit greyed under `lightPreset=Advanced` in the GUI like intensity and timeout. With the pins, the log has one WARN `Not applying watch pref lightIntensity: the backlight preset Standard sets it …` per firmware (DEBUG on later connects), only `lightPreset` is applied, and the wrist reads Standard again after each reconnect. Then remove both pins and, with the wrist on Standard, `stoandl settings set lightIntensity Blinding`: after the sync the wrist and `stoandl settings lightPreset` read Advanced, and the GUI unlocks the motion and tap rows. Pin `watch.lightIntensity = Low` and reconnect: it is applied (no WARN), and the wrist stays on Advanced. First part ✅ op6 2026-12-15 (Time 2, fw 4.48.3: Max Brightness read back Blinding and `lightTimeoutMs` 5000, which stays after the switch to Advanced; an intensity set on a preset read back Advanced); the pins not run. |
| 5.98d | Board-gated rows on a Pebble 2 Duo | a Pebble 2 Duo on fw 4.48 connected; `stoandl settings`; `stoandl settings set touchEnabled false`; `stoandl logs` after a connect | `legacyAppRenderMode`, `touchEnabled`, `touchNavMenuEnabled`, `lightTouch`, `dndTouchBacklight`, `lightDynamicMode`, `themeHighlightColor` and `timelineQuickViewWatchfaceFit` are absent (also in the GUI); `set` answers `error:Not setting touchEnabled: a flint watch has no such setting`. The watch log has no `Rejecting non-whitelisted setting`. On a Round 2, only `timelineQuickViewWatchfaceFit` is absent, and its log has no `Rejecting non-whitelisted setting: timelineQuickViewWatchfaceFit` either. The Time 2 still lists them all. With plugins on, an extension with watch-settings access sees none of the absent rows on the Duo, and its `setOn` of `touchEnabled` fails. |
| 5.98e | Prefs resync once | `STOANDL_LOG=DEBUG`; a watch the previous build synced, already on fw ≥ 4.48 (update it before installing this jar); install this jar and let the watch connect; reconnect (`stoandl watch disconnect`, `watch connect`); `stoandl settings activitySummaryMinute` | The first connect logs one `Asking for all watch prefs again: last synced with schema 1, now 2`; the reconnect doesn't. The row reads the watch's summary time (one another phone app set, else 20:30). A watch that first connects to this jar on 4.47.3 logs the line then, and not again after its update to 4.48: expected, nothing asks it for the new key. The 4.47.3 half ✅ op6 2026-12-15 (one resync line on 4.47.3, none after the update to 4.48.3). |

## 5.99 Dark Mode follows the desktop  ✅ Signed off by daily use (2026-12-16)

`appearance.follow_desktop` (default off) follows the Settings portal's `org.freedesktop.appearance color-scheme`
on the watch's Dark Mode (`appearance/AppearanceSync.kt`, `appearance/DesktopAppearance.kt`): 1 (dark) → On,
2 (light) and 0 (no preference: GNOME's and Phosh's light style) → Off. It writes the pref directly, once when it
turns on or stoandl starts, then only when the mapped value differs from the one it last wrote, so a wrist change
stays until the desktop flips (or stoandl restarts); never Scheduled, nothing on a reconnect. A watch below 4.48 gets
the record too and libpebble3's firmware gate holds it until the update. The portal is read only while it owns its
name (never D-Bus-activated). While on, `darkMode` lists as `fromdesktop` and a `watch.darkMode` pin is skipped.
Off-device: `AppearanceSyncTest`, `DesktopAppearanceTest` (a fake portal on a private dbus-daemon, and an
activatable one that is never started), `WatchPrefsControlTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.99a | On pushes the desktop's style | desktop in dark style (Plasma Mobile: Settings → Colours & Themes → Breeze Dark; GNOME: Settings → Appearance → Dark); watch Dark Mode Off; `stoandl daemon set appearance.follow_desktop true` (or the switch above Dark Mode in Watch preferences) | Log `Desktop appearance → watch Dark Mode on (appearance.follow_desktop)`, then `Desktop appearance → watch Dark Mode On`; the watch turns dark within seconds. `stoandl settings darkMode` lists `current: On` and `flags: fromdesktop`; the GUI's Dark Mode row is locked, "Follows your desktop", and Dark Mode – Schedule is locked by its *Used when* line. ✅ op6 2026-12-15 (Time 2, fw 4.48.3, Plasma Mobile dark: both log lines, `current: On`). |
| 5.99b | A flip follows | switch the desktop to the light style, then back to dark | Each flip logs one `Desktop appearance → watch Dark Mode Off`/`On` and the watch follows within seconds; a flip of another setting (accent colour) writes nothing. |
| 5.99c | GNOME's Default is light | on GNOME (or Phosh), with the desktop dark and the watch dark: Settings → Appearance → Default, or `gsettings set org.gnome.desktop.interface color-scheme default` (portal value 0); then `prefer-light` (2) | The first logs one `Desktop appearance → watch Dark Mode Off` and the watch turns light; the second writes nothing (both are light). The row stays locked while following. |
| 5.99d | A wrist change stays | on the wrist, Settings → Display → Dark Mode → Off (or Schedule) while the desktop is dark | The watch keeps it (`stoandl settings darkMode` reads it back after the sync); only the next flip of the desktop's style (light, then dark) sets it again, or a stoandl restart (`systemctl --user restart stoandl`), which logs `Desktop appearance → watch Dark Mode On` and applies the desktop's style again. |
| 5.99e | A pin while following | `watch.darkMode = On` in stoandl.conf with the switch on; restart stoandl | One WARN `appearance.follow_desktop is on, so the pinned watch.darkMode is not applied; remove one`; on connect one INFO `Not applying watch pref darkMode: Follow desktop appearance (appearance.follow_desktop) sets it …` (DEBUG on later connects). |
| 5.99f | Off leaves the last value | `stoandl daemon set appearance.follow_desktop false`; flip the desktop's style | The watch keeps the last Dark Mode; one DEBUG `Desktop appearance → watch Dark Mode off (appearance.follow_desktop=false)`, then no `Desktop appearance → watch Dark Mode On`/`Off` lines on the flip; the row unlocks and loses `fromdesktop`. ✅ op6 2026-12-15 (the DEBUG line; the watch kept On). |
| 5.99g | Older firmware | the Time 2 still on 4.47.3 (or the Time Steel), the switch on and the desktop dark; then update the Time 2 to 4.48.3 without touching the desktop | `Desktop appearance → watch Dark Mode On (needs PebbleOS 4.48 or later, the watch runs v4.47.3; it syncs once the watch is updated)`; the watch stays as it is; the Dark Mode row stays under *Needs newer watch firmware*. After the update and reconnect the watch turns dark by itself. |

## 5.100 Notification cards on PebbleOS 4.48 and older firmware  ✅ Signed off by daily use (2026-12-16)

From 4.48.0 a Time 2 draws a banner title (fw `365492c3b`, `NOTIFICATION_LAYOUT_BANNER_TITLE`): a reminder's or a
generic app's AppName, a message's Sender (or a messaging icon's Title), an email icon's Title, else the Title.
stoandl now has a `header` placement that sends AppName (attribute 30: a header line above the title on other
watches and firmware), and on a Time 2 with 4.48 or later (`hasBannerTitle`, decided at send time for the watch
the notification goes to: the connected one, else the one catch-up delivers it to, `bannerTitleFor`) drops a
Subtitle equal to the Sender and keeps `subtitle` off a messaging or email item's Subtitle
(the small line instead); the Matrix extension sends the Element icon, a messaging one, so a DM (no Sender) is
laid out as a message too. Also: the 13 icons without a small version are refused as notification icons
(upstream `d38da9ef`), a named action's wrist result follows its key or English label, and styled Latin is folded
to plain letters by the firmware's own table (fw `ec240e08a`) before the byte caps. Off-device:
`NotificationLayoutTest`, `NotificationTextAttributesTest`, `NotificationStyleTest`, `ActionResultTest`,
`TextFoldTest`, `ConfigSchemaTest`; the GUI's mock smoke logs `stoandl-smoke: preview header: header=Gmail | title=Family | …`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.100a | Header on the Time 2 with 4.48 | `stoandl daemon set notification.app_name header`; `notify-send -a Demo "Title here" "body"`; then a NeoChat message (NeoChat's icon is the generic one) | The banner at the top reads "Demo" next to the icon; the card's bold title is "Title here", then the body; no small "Demo" line. The NeoChat card: banner "NeoChat", title the room. The `notify-send` card ✅ op6 2026-12-15 (Time 2, fw 4.48.3); with the banner the firmware draws the title one size down (GOTHIC_18_BOLD under a 24 banner at Medium, the body larger), by design; NeoChat not run. |
| 5.100b | Header on older firmware | the same on the Time Steel (4.4.3), and on the Time 2 still on 4.47.3 if available | A small "Demo" line above the bold title; the banner shows only the icon. |
| 5.100c | History row title | after 5.100a/b, open the watch's Notifications app | The row of the generic-icon app (Demo) is titled "Demo" (the app name), on both watches; with `small` again it is titled "Title here". The Time 2 ✅ op6 2026-12-15 (fw 4.48.3). |
| 5.100d | Matrix group and DM on the Time 2 with 4.48 | Matrix extension, `notification.app_name` back to `small`; a group-room message, then a DM | Both cards show the Element icon (before: the bell). Group: banner = the room, card title = the person, a small "Matrix", then the text (before: banner = the person, title = the room). DM: banner = the person, no repeated title, small "Matrix". On the Time Steel the group card is unchanged but for the icon: the person, the room as the large subtitle, small "Matrix". |
| 5.100e | Subtitle placement for messages | `stoandl daemon set notification.app_name subtitle`; a Signal message (Signal Desktop, or `stoandl notif style signal --icon NotificationSignal` and `notify-send -a Signal Bob hi`), then a Matrix DM | On the Time 2 with 4.48: banner "Bob" (the title), no large bold "Signal"/"Matrix" line; the app name is the small line. A generic app (`notify-send -a Demo T b`) still gets "Demo" as the large subtitle. Set it back to `small`. |
| 5.100f | stoandl's own cards under header | `notification.app_name header`; a pending firmware update (§5.11, restart stoandl to resend) and a plugin permission prompt (§5.85) | On the Time 2 with 4.48 both banners read "stoandl", the titles "Firmware update" / the prompt's title; on the Time Steel "stoandl" is the line above the title. Set it back to `small`. |
| 5.100g | Action results | `notify-send -a Demo -A mark-as-read="Mark as read" -A x=Delete -A default=Open T b` (keep the `notify-send` running), then each action from the wrist in turn (resend for each) | "Marked as read" with the inbox icon, "Deleted" with the trash icon, and Open → "Done" with a check mark (no longer the "sent" icon). A German label (`-A y="Als gelesen markieren"`) → "Done". |
| 5.100h | Styled letters on the Time Steel | `notify-send -a Demo "𝐛𝐨𝐥𝐝 𝓈𝒸𝓇𝒾𝓅𝓉" "Ｆｕｌｌｗｉｄｔｈ ℍ𝟚𝕆 ™ №"` | The Time Steel shows "bold script" and "Fullwidth H2O ™ №" in the normal font (before: boxes); the Time 2 shows the same. |
| 5.100i | Laid out for the watch away | Matrix extension, `notification.app_name` `small`, only the Time 2 (4.48) known or the last one connected: `stoandl watch disconnect` (or a Quiet Time link pause, §5.37), a group-room message, then `stoandl watch connect` | The message reaches the watch by catch-up with the 5.100d group layout: banner = the room, card title = the person (before: banner = the person, title = the room, as for a watch without a banner). |
| 5.100j | NeoChat's person and room | NeoChat on push (its title for a group reads "Person (Room)"), `notification.app_name` `small`; a group message from a bridged contact, a DM from one ("Carlotta (WA)"), then a group message while NeoChat is open | Time 2 on 4.48: the group card's banner is the room, the title the person (with its "(WA)"), small "NeoChat", the text; the DM's banner is the person, "(WA)" included, no repeated title. The watch's Notifications history groups each by its conversation. On older firmware: the person, the room as the large subtitle, small "NeoChat". The open-NeoChat message is titled with the room, as before, with the room in the 4.48 banner. Off-device: `ChatTitleTest`. |

## 5.101 Hide a watchapp from the watch launcher  ⚠️ UNVERIFIED (needs a Core watch (the Time 2) and a Classic one (the Time Steel) with a third-party watchapp; 5.101d a watch on fw ≥ 4.46 and a `.pbw` whose menu icon is over 8 KiB)

`SetAppHidden` (`stoandl apps hide|show`, the GUI's switch on a watchapp's page) calls libpebble3's
`setAppHiddenInLauncher` (upstream `54497071`), which sets the locker entry's launcher-visibility flag (AppDB flag
`0x2`) and re-syncs the entry; no firmware gate. The flag is a column of the Room 58 database that came with the
`1117046d` merge (5.97a: rolling the jar back past it wipes the database). System apps, watchfaces and plugin-only
`.pbw`s are refused; an app not on the watch yet keeps the flag for its sync. `ListApps` flags it `hidden`, and a
change emits `LockerChanged`. `apps install` on fw ≥ 4.46 notes a menu icon over 8192 bytes for the watch's
platform (PebbleOS `71c1aa06a` shows the default icon for it): the resource the build's binary header names, in the
build the install picks by the binaries it ships. Off-device: daemon `LockerAppsTest`,
`OversizedIconNoteTest`, `LauncherIconResourceTest`; fork `LockerEntryLauncherVisibilityTest` (upstream's); the GUI's mock smoke logs
`stoandl-smoke: launcher <title> hidden=true switch=false`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.101a | Hide | on each watch: assign the app to a Quick Launch button first (`stoandl settings set qlUp "<app>"`); then `stoandl apps hide "<app>"`; open the watch's launcher; `stoandl apps launch "<app>"`; hold Up; on the wrist, Settings → Quick Launch → Up (the picker), and Settings → Background App | `ok:<app> is hidden from the watch launcher`; `stoandl apps` flags it `hidden` (the GUI row: a dimmed `hidden` chip, the GUI updating by itself). The launcher no longer lists it, while `apps launch` still opens it and holding Up still launches it; the picker and Background App don't offer it. `apps hide "<a system app>"` and `apps hide "<a watchface>"` answer `error:` and change nothing. |
| 5.101b | It stays hidden | after 5.101a: a locker refresh (restart stoandl, or reconnect the watch), then `stoandl apps install <the same app>.pbw` again | Still `hidden` in `stoandl apps` and still absent from the launcher after both. |
| 5.101c | Show again | `stoandl apps show "<app>"` (or the GUI switch *Show in watch launcher* back on); `apps show` again | `ok:<app> is shown in the watch launcher`; it is back in the launcher, the picker and Background App. The second call: `ok:<app> is already shown in the watch launcher`. In the GUI the switch of an app not on the watch yet is greyed out with "It isn't on the watch yet", unless it is hidden (`apps hide` before it synced): then the switch is off but enabled, with "Hidden: applied once it is on the watch", and turning it on shows the app again. |
| 5.101d | Oversized menu icon | a watch on fw ≥ 4.46: `stoandl apps install <big-icon>.pbw` (`unzip -l` shows the pbpack; any app whose menu icon resource is over 8192 bytes; best one whose `appinfo.json` media has a `png-trans` entry before the `menuIcon` one, which moves the icon's id off its media position); then the same on fw ≤ 4.45 if one is at hand | ≥ 4.46: `Sideloaded <file> (its launcher icon is over 8 KiB: the watch shows the default icon)`, and the launcher shows the default icon. ≤ 4.45: no note. An app with a normal icon: no note on either. |

## 5.102 Calendar pin icon and colour  ✅ Signed off by daily use (2026-12-16)

`SetCalendarIcon` (`stoandl calendar icon <id|name> <icon|default>`, the GUI's *Pin icon* row under an enabled
calendar on Settings → Calendar → Accounts and feeds) stores the icon's `system://` code with the calendar through
libpebble3's `updateCalendarIcon` (upstream `231a0b12`, Room 55), which re-syncs that calendar's pins; only icons
with a small version are taken (`timelineIconOf`); the call answers once the row shows it. `ListCalendars` reports
it as a fifth column. libpebble3 deletes a calendar's row whenever a sync doesn't list it, so stoandl remembers each
calendar's icon, enabled flag and colour by platformId (`calendar-memory.json`) and hands them to its new row when
it is listed again; the fork's sync writes back only the system calendar's columns, so a choice made while a sync
runs stands. Each calendar's colour
(`CalendarEntity.color`, ARGB) comes from CalDAV's `calendar-color` (Apple's namespace, read from a 200 propstat of
the discovery and listing PROPFINDs) or, for a file or iCal feed, its `X-APPLE-CALENDAR-COLOR` or RFC 7986 `COLOR`
from the last parse: a colour new or changed in a file shows one sync later; after a restart the colour stored at
the last sync stands in until the file is read again. libpebble3 (`d65a84e9`) paints a pin's background with it,
and its text black or white as the firmware's `gcolor_legible_over` would, while `calendar.pin_colors` is on (the
default). Reminders keep the default reminder look: libpebble3 gives a reminder neither the calendar's colour nor
its icon. Off-device: `CalendarChoiceTest`, `CalendarColorTest`, `CalendarMemoryTest`, `LibPebbleConfigProjectionTest`,
`ServiceForConfigKeyTest`, `ConfigSchemaTest`; fork `CalendarPinIconTest`, `CalendarPinColorTest` (upstream's),
`CalendarUserColumnsJvmTest`; the
GUI's mock smoke logs `stoandl-smoke: calendar pin icons …` and a pick.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.102a | Pin icon | `stoandl calendar list`; `stoandl calendar icon "<a calendar with an event today>" GenericEmail`; look at its pin in the timeline and the pin's detail; restart stoandl; then remove its source, wait ~10 s (the calendar leaves `calendar list`) and add it again with the same URL or file (`stoandl calendar remove <id>`, `calendar add …`); `stoandl daemon set calendar.enabled false`, wait ~10 s, `true` again; `calendar disable <it>`, the same `calendar.enabled` off and on, `calendar enable <it>`; in the GUI, pick icons for two calendars one right after the other; `calendar icon <it> ThumbsUp`; `calendar icon <it> default` | `ok:<name>: icon GenericEmail`; `calendar list` prints `icon GenericEmail` right after it (the GUI's *Pin icon* row: *Email*); within a few seconds the pin shows the envelope in the list and the detail. Still the envelope after the restart, after the source is back and after `calendar.enabled` was off; the disabled calendar is still disabled after it. Both GUI picks stay (the rows and the pins). ThumbsUp: `error:Icon 'ThumbsUp' has no small version on the watch …`, nothing changes. `default`: the calendar icon again, and `calendar list` prints no icon. |
| 5.102b | Pin colour | a CalDAV calendar with a colour set in its web app or client (Nextcloud: the calendar's colour dot), an event today; `stoandl calendar sync`; the pin on the Time 2 and the Time Steel, in the timeline list and opened; then the same for a `.ics` file whose VCALENDAR carries `X-APPLE-CALENDAR-COLOR:#0088CC` (`calendar sync`, wait ~10 s, `calendar sync` again, wait ~10 s: its colour is read with its events, and two calls within the syncer's 5 s window are one sync) | The pin's background is the calendar's colour, rounded to the watch's 64 colours, with black or white text, whichever reads; the same on both watches. The `.ics` calendar's pin turns Tiffany Blue (`#00AAAA`) after the second sync. A calendar without a colour keeps the uncoloured pin. |
| 5.102c | Orange against the layout | a calendar coloured orange (`#FF5500`): its pin in the list and opened; its reminder when it fires | The title, time, location and icon stay legible on the orange; nothing of the layout's own sunset-orange accent disappears into it, or note what does (Record:). The reminder has the default reminder look (no calendar colour, the calendar's pin icon not used): libpebble3 colours only the pin. |
| 5.102d | Colours off | `stoandl daemon set calendar.pin_colors false` (or the GUI's *Calendar colours* switch); wait ~10 s; then `true` again | Off: every calendar pin is uncoloured within a few seconds, no restart; on: the colours are back. `stoandl daemon get calendar.pin_colors` follows. |
| 5.102e | Rounding to the palette | a `.ics` file with `X-APPLE-CALENDAR-COLOR:#FF8020`, an event today; `calendar sync`, wait ~10 s, `calendar sync` again, wait ~10 s; open the pin | The background is Chrome Yellow (`#FFAA00`, rounded: libpebble3's `toProtocolNumber` now rounds each channel), not Orange (`#FF5500`, which the old truncation gave). The notification colours stoandl offers (`notif styles`) are all on the palette and look as before; a watchapp's own off-palette pin colour may move by one step. |

## 5.103 Font packs, checked catalog packs, language auto-update  ⚠️ UNVERIFIED (needs the Time 2 on fw ≥ 4.42 (multi-pack), `language.download = true`; 5.103d an older published pack, e.g. a `de_DE` from an earlier pebbleos-translations release, sideloaded)

On firmware that keeps several packs an English font pack (`en_TW`, `en_SA`, `en_IL`, any `en_` locale but
`en_US`) installs with `activate = false` and ends `done:<name> added (characters only; the watch's language is
unchanged)`; the watch lists the slot without a locale (`language_pack_protocol.c`), so stoandl records it in
`~/.cache/stoandl/language-font-slots.json`. `language add` (`AddLanguage`) installs a translation the same way.
The frozen catalog's packs carry the SHA-256 and size of the manifest's `legacyLanguages`, so stoandl downloads and
checks them first. `language.auto_update` waits 3 min after a connect, then replaces each translation slot whose
locale has a different published version: into a free slot (activated when the old one was active), then the old
slot removed by index once the watch is idle; with all four slots in use the old one first (a WARN). Each (watch,
locale, version) once (`~/.cache/stoandl/language-autoupdate.json`). The PebbleOS docs say a same-locale pack should
be removed before another is added; 5.103e checks that the brief overlap is harmless. Off-device:
`LanguageControlStatusTest`, `LanguageAutoUpdateTest`, `LanguagePackCatalogTest`, `PublishedLanguagePacksTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.103a | A font pack beside the language | with the watch on German (`stoandl language use de_DE`): `stoandl language install en_TW`; then `stoandl language installed`, `stoandl language list`; send a notification with Chinese text (`notify-send 測試 "繁體中文通知"`); `stoandl language install en_TW` again; `stoandl language remove en_TW` | The install ends `Done — 繁體通知 … added (characters only; the watch's language is unchanged).`; the watch's menus stay German. `installed` lists the new slot `en_TW … [fonts only]`, `list` tags the row `[fonts]` and `[on the watch, slot N]` without the `*`. The notification's Chinese renders (no boxes). The second install: `error:… (en_TW) is already on the watch, in slot N`. The remove frees the slot (`installed` no longer lists it); the log has no `listLanguagePacks` failure. |
| 5.103b | Add a translation | `stoandl language add fr_FR`; then `stoandl language installed`; `stoandl language use fr_FR`; on a one-pack watch (the Time Steel) `stoandl language add fr_FR` | `Done — Français (French) v… added (the watch's language is unchanged).`; the watch stays on its language and `installed` shows French unmarked; `use` switches to it. The one-pack watch: `unavailable:This watch's firmware holds one language pack …`, nothing transferred. |
| 5.103c | A checked catalog pack | remove the slot first if needed; `stoandl language install he_IL` (a bundled community pack the manifest doesn't publish: a Core watch takes a published pack over the bundled one, so `ja_JP` would never reach this path) with `STOANDL_LOG=DEBUG`; then `ls ~/.cache/stoandl/language-packs/` | The CLI prints `Downloading …` (stoandl's own download, before the transfer), then the progress bar and `Done`. The cache holds `he_IL-any-he_IL_v1.pbl`, beside any published `<locale>.pbl`, never overwriting it. (A mismatch, which ends `failed:… doesn't match its checksum; try again` and installs nothing, is covered off-device.) |
| 5.103d | Auto-update | sideload an older published `de_DE` (`stoandl language sideload de_DE-old.pbl`, active); `stoandl daemon set language.auto_update true`; reconnect the watch (`stoandl watch disconnect`, `stoandl watch connect`); wait 3–4 min; `stoandl language installed`; then reconnect once more and wait 4 min | About 3 min after the connect: the log has `Auto-updating the de_DE language pack v… to Deutsch (German) v…`, `installed` briefly shows two `de_DE` slots, then only the new one, active; the watch's menus stay German throughout. A desktop notification *Language pack updated — German language pack updated to v… on <watch>*. After the second reconnect nothing is installed again (`~/.cache/stoandl/language-autoupdate.json` holds the entry). With all four slots in use: a WARN `removing … before installing`, the old slot goes first. |
| 5.103e | Two same-locale packs side by side | during 5.103d, between the install and the removal (`installed` shows both), open the watch's Settings → Language and a notification in German | Both slots are listed on the wrist; the selection and the fonts stay right (umlauts render, the active language doesn't jump to English or the other slot). Record: anything odd during the overlap. |
| 5.103f | Turned on while connected | as 5.103d's setup, with `language.auto_update = false` and the watch connected for more than 3 min; `stoandl daemon set language.auto_update true` | Within seconds (no reconnect, no restart) the log has `Auto-updating the de_DE language pack …` and 5.103d's outcome follows. With it on but a `stoandl language install` still running at a check: the log has `skipped: a language pack is being installed` (DEBUG) and the check runs again about 10 min later, not the next day. |

## 5.104 Send Text from the watch over ModemManager  ⚠️ UNVERIFIED (needs the OnePlus 6 with a SIM that can send SMS, a second phone to receive, and the Time 2)

`chat.enabled = true` (restart) claims `SupportsSendTextApp` and puts libpebble3's Chat system app in the locker;
`ModemChatPlatform` follows ModemManager on the system bus and reports Ready while a modem with the `Messaging`
interface is enabled, which keeps libpebble3's replies record (`chat.replies`) on the watch. The firmware shows
its Send Text app only with both. A message is `Messaging.Create({number, text})` (the number without its separators), `Sms.Send()` (60 s at most),
then `Messaging.Delete`; libpebble3 answers the watch "Sending…" after 4 s and reports the outcome later as a
notification. Favourites: `stoandl chat add <number> [name]` or the GUI's *Send Text favourites* card (Settings →
Notifications › Chat). Run with `STOANDL_LOG=DEBUG`. Off-device: `ModemChatPlatformTest`, `ChatControlTest`,
`ConfigSchemaTest`, `LibPebbleConfigProjectionTest`, the fork's `ChatJvmTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.104a | Send from the wrist | `stoandl daemon set chat.enabled true`, `stoandl daemon restart`; `stoandl chat add "<second phone's number, written with spaces like +49 170 1234567>" Test`; `stoandl chat status`; reconnect the watch; on the wrist open Send Text, pick *Test*, pick *On the way!*; then again with a dictated reply; then once in a weak-signal spot (or with airplane mode turned on right after picking) | `status`: `Send Text: ready`; the log has `Send Text: ready on /org/freedesktop/ModemManager1/Modem/…`. The app lists *Test*; the reply arrives on the second phone as an SMS from the SIM's number, and `mmcli -m any --messaging-list-sms` shows nothing left behind. The wrist shows *Sent*. A send slower than 4 s shows *Sending…*, then a *Message sent* (silent) or *Message not sent* notification. If polkit refuses: `chat status` says `not allowed — polkit refused …` and the app leaves the watch for 10 minutes, then returns (and a send tries again). Record: the time per send. |
| 5.104b | The modem goes off | with 5.104a working: disable the modem (`mmcli -m any -d`, or airplane mode); look at the watch's app list; `stoandl chat status`; enable it again (`mmcli -m any -e`, or airplane mode off). Turning only Mobile Data off leaves Send Text `ready`: SMS doesn't need the data bearer | Within seconds of the modem going off: `chat status` says `unavailable — no enabled modem that can send SMS`, the log `Send Text: no enabled modem that can send`, and the Send Text app disappears from the watch (the replies record withdrawn). Back on: `ready`, the app returns. No polling in the log between the changes. |
| 5.104c | Off by default | `stoandl daemon set chat.enabled false`, `stoandl daemon restart`; `stoandl apps list`; `stoandl chat status`; `stoandl chat send <number> hi` | No *Chat* system app in `apps list`; `chat status`: `off (chat.enabled is off …)`; `chat send`: `Notready: chat.enabled is off`, exit 1; the watch has no Send Text app. `stoandl chat list` still lists the favourites. |

## 5.105 PebbleOS 4.48 update  ⚠️ UNVERIFIED (needs the Time 2 on fw 4.47.3, updated straight to 4.48.3, skipping 4.48.0–4.48.2; 5.105d a day of `STOANDL_LOG=DEBUG` logs from 4.47.3 to compare)

Nothing in stoandl changed for these; PebbleOS 4.48 changed the link under it. On its first boot 4.48.0 moves the
bonds into the NimBLE store and drops the stored CCCD subscriptions (`ac5760587`). 4.48.0 and 4.48.1 also report the
watch unfaithful once after an update from ≤ 4.47.x (`2addfe1ae`, fixed in 4.48.2 by `e89d4912d`), which wipes and
re-sends every BlobDB; the online update and the automatic install take the newest release, so only a manual
sideload of those two lands there. The GATT client was rewritten (a client per PPoGATT instance, rediscovery after
each Service Changed burst, a missing service sought again); on 4.48.0–4.48.2 a PPoGATT service registered just as
the link comes up isn't looked for again (fixed in 4.48.3, `22900ba56`), which stoandl recovers from through
`negotiation failed: disconnecting` (reason `NegotiationFailed`) and a reconnect (~20 s). Translations over 199 bytes are no longer cut mid-character and drawn
blank (`f748419fc`). Keep `STOANDL_LOG=DEBUG` ([FIRMWARE-GAPS.md §4.5](FIRMWARE-GAPS.md)).

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.105a | The update itself | Time 2 on 4.47.3, `firmware.github` on: `stoandl firmware update` (or let the automatic install window of 5.89 run it); after the reboot `bluetoothctl info <MAC>`; `stoandl watch battery` now and again an hour later; `grep -c 'unfaithful: wiping DBs on watch' /tmp/stoandl.log` | The watch boots 4.48.3 and reconnects without a re-pair and without a "Pebble won't stay connected" notification; `bluetoothctl info` shows `Paired: yes` and `Bonded: yes`. The battery level keeps changing without a daemon restart (stoandl's `StartNotify` subscribes again after the dropped CCCDs). The grep counts 0 on the first connect: no BlobDB wipe, the notification catch-up isn't floored. |
| 5.105b | Unpaired on the watch, on the NimBLE store | After 5.105a: forget the phone in the watch's Bluetooth settings | As 5.32c5: within ~25 s `Broken-bond detector: …` and the "Pebble won't stay connected" notification with **Re-pair**; `bluetoothctl info` still shows `Paired: yes`. |
| 5.105c | Re-pair | With the watch in pairing mode: `stoandl watch repair "<name>"` | It re-pairs and data flows (a `stoandl notif test` arrives), as on 4.47.3. |
| 5.105d | GATT-client counts against a 4.47.3 day | A normal day on 4.48.3 (suspends, range, restarts); then `grep -cE 'TimeoutInitializingPpog\|negotiation failed: disconnecting' /tmp/stoandl.log*` and `grep -cE 'arming: device state unreadable\|services unresolved for\|reconcile: BlueZ reports Connected=false' /tmp/stoandl.log*`, and the same on a 4.47.3 day | **Record** both per day. `TimeoutInitializingPpog` and `negotiation failed: disconnecting` are expected lower on 4.48.3 (the watch looks for a missing service again). The three workaround lines are BlueZ-side and shouldn't change; they stay in the fork either way (5.78c). |
| 5.105e | Adapter self-heal on ≥ 4.48.3 | Watch connected and in range: `bluetoothctl power off`, `power on` (or `rfkill block bluetooth`, `unblock`); send a notification | `BlueZ adapter powered on — re-registering GATT application`, then a working PPoG session (the notification arrives) without a daemon restart and without a further link drop. |
| 5.105f | Blank Cyrillic insights | `language.download` on; `stoandl language install uk_UA` (or `ru_RU`); wait for the day's activity summary and an insight (or the sleep card the next morning) | The health summaries and insights show their Ukrainian (Russian) text, not blank cards. Optional control: the same pack on a 4.47 watch shows some blank. |

## 5.106 App store  ⚠️ UNVERIFIED (needs the Time 2 and the Time Steel, network)

The store (`store.enabled`, `store.sources`, `store.check_updates`; [configuration.md → App store](docs/configuration.md#app-store))
searches and installs from Core Devices' Pebble App Store (`core`) and Rebble's App Store (`rebble`) through the daemon
only, and an install becomes a real locker entry through the fork's `installStoreApp`. Keep `STOANDL_LOG=DEBUG`:
each store request logs `Store: GET <host><path>`, `Store: POST …` or `Store: search …` at INFO.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.106a | Off: nothing contacted | Fresh config (store off): the GUI's Apps page → Store; `stoandl store`; `stoandl store search weather`; `ss -tnp \| grep java` and `grep 'Store:' /tmp/stoandl.log` | The GUI shows the turn-on card with both stores and their hosts; `store` says off and how to turn it on; `store search` answers `The app store is off. …` (exit 1); no connection to a store host, no `Store:` request line. |
| 5.106b | Search, merged | Turn it on with `core` only (GUI card, or `stoandl daemon set store.sources core` and `store.enabled true`); on the Time 2: `stoandl store search weather --faces`; then `store.sources core,rebble` and `stoandl store search clipped --faces` | Faces only, no watchapps; faces whose only builds are basalt or aplite are listed as fitting (✓). With both stores Clipped shows once, from Core, with `also rebble`; a store that doesn't answer is named on stderr and the other's rows still print. |
| 5.106c | App page and pictures | Open an app in the GUI (a description with HTML or links, e.g. one with `<b>` in it); `stoandl store info <ref>` | The description is plain text (no markup rendered, nothing loaded from it); the list image and the screenshots load in the Flatpak GUI (through `StoreImage`; the GUI itself contacts no store host). |
| 5.106d | Install over BLE, both stores | `stoandl store install core:<face id>`, then `stoandl store install rebble:<face id>` (or the GUI's Install) | The running text goes `Looking up …`, `Downloading … (n%)`, `Installing …`; the face opens on the wrist. `stoandl apps` shows each flagged `store`, and its 8th column is `core:<id>` / `rebble:<id>`. |
| 5.106e | A Clay/PKJS app from the store | Install a configurable app (Clay) from a store; `stoandl config "<app>"` | Its settings page opens and Save reaches the app, as for a sideload. |
| 5.106f | One install at a time | Start `stoandl apps install <big.pbw>`, at once `stoandl store install <ref>`; and the other way round | The second answers `busy:an app is already being installed` (exit 1); the first finishes. |
| 5.106g | Disconnect mid-download | Start a store install of a large app; `stoandl watch disconnect` (or walk out of range) during `Downloading` | The task ends `error:` (the watch disconnected, or the install not confirmed); after `stoandl watch connect` the next install works. |
| 5.106h | Classic | On the Time Steel over Bluetooth Classic: `stoandl store search --faces` (basalt boards), install one | Search lists basalt and aplite builds; the install works over Classic as over BLE. |
| 5.106i | Store off keeps apps, downloads nothing | With a face installed from a store on the Time 2: `stoandl daemon set store.enabled false`; on the wrist open another store app; `stoandl apps remove` a third. Then delete the face's file (`ls ~/.config/stoandl/pbw-cache/<uuid>_*.pbw`), `stoandl watch connect "<Time Steel>"` (a watch that never had the face) and pick the face there; `grep 'pbw downloads are off' /tmp/stoandl.log`. Turn the store on again and pick it again | With the store off, installed apps still open and `apps remove` works. The face on the Time Steel: no request, the log line `Not downloading the pbw of <uuid>: pbw downloads are off`, the watch shows it can't load it. Store on again: libpebble3 downloads it from the store's host (the log) and it opens. |
| 5.106j | Links as refs | `stoandl store install pebble://appstore/<id>`; an `https://apps.rebble.io/en_US/application/<id>` link; an `https://apps.repebble.com/<id>` link | Each resolves to its store (a bare id or `pebble://` to the first chosen store that has it) and installs. |
| 5.106k | Updates on demand | Install an older version of a store app first (sideload its old `.pbw`, then `stoandl store install <ref>` replaces it with the store's), or use an app updated since it was installed: `stoandl store updates --check`, then `--install` | `--check` lists it (`installed → latest`); `--install` updates it (`Updated <title> <old> → <new>`), and it doesn't open by itself on the watch. `stoandl status` shows `Store: on (…) · updates: n (checked …)`. |
| 5.106l | Daily check and notice | `stoandl daemon set store.check_updates true` with an update pending (5.106k before `--install`); `systemctl --user restart stoandl`; wait ~10 minutes | One notice "App updates" on the watch and on the desktop (`Quartz 1.81 → 1.82, …`), each with Update; Update (either one) installs them all. A second check the next day with nothing new stays quiet. |
| 5.106m | Live toggles | Toggle `store.enabled`, `store.sources` and `store.check_updates` from the GUI and with `stoandl daemon set` while the daemon runs | Each applies without a restart: off answers `disabled:` at once and the libpebble3 gate closes (`stoandl daemon get store.enabled`; 5.106i); a store removed from `store.sources` is no longer contacted; the check starts 10 minutes after `store.check_updates` is turned on. |

## 5.107 NeoChat calls  ⚠️ UNVERIFIED (needs the Time 2 on 4.48.3, the OnePlus 6 with a NeoChat that has the `org.kde.neochat.Call` interface, a second Matrix account; 5.107k and r a SIM and a second phone)

A call in NeoChat goes to the watch's native call screen (`dbus/NeoChatCallMonitor.kt`, `calls/NeoChatCalls.kt`), next
to the modem's; `calls/CallArbiter.kt` picks the one the watch shows. NeoChat and its push process serve the interface in
turn; `busctl --user introspect org.kde.neochat /org/kde/neochat/Call` tells whether this NeoChat has it (it starts
NeoChat if it isn't running). Log lines: `NeoChat call …: incoming/active name=…`, `[call] watch answered → NeoChat …`,
`NeoChat call …: over (…)`, `… its process went away while it was …, waiting for the next one`. Keep
`STOANDL_LOG=DEBUG`. Off-device: `CallArbiterTest`, `NeoChatCallsTest`, `NeoChatCallMonitorTest`, `ModemCallStateTest`,
`DndCallFilterTest`, `CallSpeakerTest`, the fork's `PhoneControlManagerJvmTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.107a | Ring | NeoChat open and the phone unlocked; call it from the second account | The watch rings on its call screen with the caller's name as NeoChat shows it. No NeoChat notification on the watch: INFO `Suppressed NeoChat's incoming-call notification`. |
| 5.107b | Answer, talk, hang up | 5.107a, press Answer; talk; hang up on the wrist | The call connects on the phone and the watch counts its time; the hang-up ends it on both sides. |
| 5.107c | Decline | 5.107a, press Decline | The caller sees it declined; the phone stops ringing; no pin. |
| 5.107d | Caller hangs up | 5.107a, hang up on the other side while it rings | The watch stops with the phone. (With NeoChat not running, its push process doesn't notice and both ring on until the ring expires: a known limit.) |
| 5.107e | Let it ring out | 5.107a, touch nothing | One missed-call pin in the timeline ("Missed call from <name>", no Matrix ID in it) and NeoChat's one missed-call notification. |
| 5.107f | Answered on the phone | 5.107a, answer on the phone; hang up there | The watch leaves the ringing screen for the running call, then ends. No pin. |
| 5.107g | Answered elsewhere | 5.107a, answer on another device of the account | The watch stops; no pin. |
| 5.107h | NeoChat not running | Quit NeoChat, phone unlocked; call; press Answer on the watch | The watch rings once; NeoChat starts and connects. **Record** the time from `its process went away …` to the next `NeoChat call` line (the wait is 20 s at most). |
| 5.107i | Locked and suspended | As h, with the phone locked and suspended | The watch rings before NeoChat's window is up; no second ring and no "ended" flash in between; Answer works without unlocking. **Record** the same time as in h. |
| 5.107j | Decline during the hand-over | As i; press Decline right after it starts to ring | NeoChat declines the call as soon as it is up; the watch doesn't ring again. |
| 5.107k | Two calls | A phone call while a NeoChat call answered on the watch goes on; then the reverse | The first keeps the watch, and its buttons act on it. In the reverse case NeoChat's notification reaches the watch, with its buttons. A second call still ringing when the first ends rings then. |
| 5.107l | Do Not Disturb | Respect Phone Do Not Disturb on, DND on; call; then with the caller's name in `call.dnd_allow`; then with their Matrix ID | First: nothing on the watch (no notification either), INFO `Call from … doesn't ring the watch`. Then it rings, both times. |
| 5.107m | Answer on speaker | `call.answer_on_speaker` on; answer on the watch, without a headset, then with one | Without: INFO `[call] answered on the watch → loudspeaker (NeoChat)`, and NeoChat's speaker button is on. With: `a headset is in use, keeping it`. |
| 5.107n | Outgoing call | Call out from NeoChat | Nothing on the watch, no warning in the log. |
| 5.107o | Restart while it rings | 5.107a, then `systemctl --user restart stoandl` | The watch rings again once stoandl is back and reconnected, and Answer works. |
| 5.107p | NeoChat without the interface | An older NeoChat; call it | INFO `This NeoChat has no call interface; …` once; the call arrives as a notification with its Decline and Accept buttons. |
| 5.107q | Idle | NeoChat not running and no call: `busctl --user monitor org.kde.neochat` for some minutes, and restart stoandl meanwhile | stoandl sends nothing and never starts NeoChat. |
| 5.107r | Call waiting during an outgoing call | Call out from the phone's dialer; have a third phone call in | The second call rings the watch at once. |
| 5.107s | Fake call and find my watch | `stoandl fakecall ring`, answer, hang up; `stoandl watch find`, silence it; `stoandl fakecall ring` and then a real call | As before (5.1–5.4, §5.10); the real call replaces the fake one, which doesn't come back. |
| 5.107t | A press as the call ends | Two phones ringing at once (a NeoChat call and a phone call); the first caller hangs up in the same moment you press Decline | The second call still rings on the watch afterwards and wasn't rejected. INFO `Ignoring the watch's Hangup: …` when the two crossed. |
| 5.107u | A call Do Not Disturb kept off | Respect Phone Do Not Disturb and DND on, `call.dnd_allow` with the phone caller's number only; a NeoChat call, answered on the phone; then that number phones | The watch stays quiet for the NeoChat call and rings for the number. |
| 5.107v | Find my watch during a call | A call answered on the watch; `stoandl watch find`; end the call | `Not ringing: …`, exit 1; nothing rings when the call ends. |
| 5.107w | Answered on both | `call.answer_on_speaker` on; press Answer on the phone and the watch at the same moment, several times | When the phone was first, the call stays on the earpiece. |

## 5.108 NeoChat voice messages as text  ⚠️ UNVERIFIED (needs the Time 2, the OnePlus 6 with a NeoChat that sets `x-neochat-voice-message`, a local speech model, and somebody to send voice messages, best through the WhatsApp bridge)

NeoChat saves a voice message for its notification and names the file in the Notify hint `x-neochat-voice-message`;
stoandl reads it at once, holds the notification while a local engine transcribes the first 30 s (`voice/VoiceNotes.kt`),
and sends it once ([voice.md](docs/voice.md#voice-messages-in-notifications)). Whether this NeoChat has it: with
`busctl --user monitor org.freedesktop.Notifications` running, a voice message's `Notify` carries the hint, and
`~/.cache/neochat/notification-images/` holds an `.ogg` while the notification is there. Log: `Voice message: N s audio,
<engine> (<model>), N ms, N words`; `… not forwarded: closed on the desktop meanwhile`; at DEBUG `Voice message not read:
…`. Unless a row says otherwise: `voice.backend local`, `voice.language en`, `canary-180m` and `parakeet-v3` downloaded,
the phone locked. Off-device: `VoiceNotesTest`, `VoiceNoteForwardTest`, `VoiceTest`, `NotificationParsingTest`; the two
that encode a real Opus note need libopus and are skipped without it.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.108a | Direct chat, NeoChat open | somebody sends a voice message of about 5 s | One buzz, one card: "Voice message" and what was said under it, in the language spoken. **Record** the time from the phone's notification to the buzz and the log line (it names Parakeet v3). |
| 5.108b | Group, encrypted | the same in an encrypted group room | "Anna: Voice message", then the text; Reply and the other actions work. |
| 5.108c | NeoChat not running, phone suspended | quit NeoChat, let the phone suspend; a voice message | As a, through NeoChat's push process. DEBUG: `sleep block taken: Voice message to text` until after the notification is queued; the phone suspends again afterwards. |
| 5.108d | Longer than 30 s | a voice message of a minute | The start of it, ending in "…" where the card has room. **Record** the time in the log for 30 s of audio, with Parakeet v3 and, with it removed, with Canary: they are only extrapolated so far (16 s and 7 s). |
| 5.108e | German with `voice.language en` | a German voice message; then `stoandl voice remove parakeet-v3` and again | German text; without Parakeet v3 Canary answers, in English (it translates: known). |
| 5.108f | Another message meanwhile | a voice message in one chat, a text in another right after | The text arrives at once, the voice message when it is ready. |
| 5.108g | A newer message in the same chat | a voice message, and a text in the same chat within 5 s | Only the newer one reaches the watch (NeoChat closes the older notification); INFO `… not forwarded: closed on the desktop meanwhile`. |
| 5.108h | Dismissed while held; expired | dismiss it on the phone within 3 s; then let one's popup run out | First: nothing on the watch. Then: it arrives with its text. |
| 5.108i | Voice off | `voice.backend off`, `voice.fallback_backend off`; a voice message | "Voice message" on the watch, at most 3 s later than a text would be. The `.ogg` appears and goes away with the notification. |
| 5.108j | stoandl stopped | `systemctl --user stop stoandl`; a voice message | No `.ogg` at all; the phone's notification as ever. |
| 5.108k | HTTP only | `voice.backend http` with a `whisper-server`, no fallback; a voice message | "Voice message" on the watch; the server's log shows no request. |
| 5.108l | Muted | mute NeoChat from the wrist; a voice message | Nothing on the watch and no `Voice message:` line in the log. |
| 5.108m | Dictation at the same time | during a held 30 s message, reply by voice to another notification | The dictation arrives in its usual time (5.46n). |
| 5.108n | Two at once | two voice messages in two chats within a second | Both arrive with text, the second after the first; or the second as "Voice message" when 25 s passed. |
| 5.108o | A plain audio file | somebody sends an MP3 | As before: no transcription. |
| 5.108p | WhatsApp's format | a voice message through the WhatsApp bridge | As a. **Record** the event's `info.mimetype` and size (NeoChat → View source): expected `audio/ogg; codecs=opus`. |
| 5.108q | A long file by hand | `voice.local_model whisper-small`; `stoandl voice test` on a recording of 25 s | The whole of it, not only the first 15 s. |
| 5.108r | Dictation as before | 5.46d | Works; nothing new in `~/.cache/stoandl/voice` (the WAV is in `$XDG_RUNTIME_DIR/stoandl/voice` now, and gone afterwards). |
| 5.108s | A burst in one chat | three voice messages of 20–30 s within some seconds in one chat | Only the last reaches the watch, with its text; `ps` shows one engine at a time, and the first stop as soon as the next message is there. |
| 5.108t | Whisper and another language | `voice.local_model whisper-small`, `voice.language en`, no Parakeet v3; a German voice message | German text. **Record** the time from the log. |

## 5.109 An interrupted firmware install goes on  ⚠️ UNVERIFIED (needs a Core watch on its charger or well charged, a `.pbz` for its board, and enough distance to lose the link)

When the watch disconnects during a flash, `FirmwareStatus` says `interrupted:<version>` (it used to read as the
reboot into the new firmware), and the fork's `resumeSideload` goes on when it reconnects. Off-device: fork
`FirmwareSideloadResumeTest`, `FirmwareInterruptedTest`, `FirmwareAutoUpdateTest`. Log: `Resuming the interrupted
install of <v> (n/5)`, `Resume offsets: firmware=… resources=…`, or `Not resuming the install of <v>: <reason>`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.109a | First half | `stoandl firmware sideload <file.pbz>`; walk away at about 30 %; `stoandl firmware status`; `stoandl status`; come back | The CLI says the watch disconnected before `<v>` was installed and exits 1. `firmware status`: `Install of <v> interrupted: …`. Back in range it goes on without a command, at about the same percent, and the watch boots `<v>`. |
| 5.109b | Resources | The same, leaving at about 75 % | It starts again from 0 % and finishes. |
| 5.109c | GUI | Flash from the GUI (or Update now), leave at about 30 %, come back | A toast says the watch disconnected before PebbleOS `<v>` was installed; never "Firmware flashed" at the drop. The progress banner comes back when the watch does, and ends with "Firmware flashed". |
| 5.109d | In recovery | A downgrade (5.11e); leave while recovery installs it; come back | It goes on in recovery and the watch boots the older version. |
| 5.109e | Daemon restart | 5.109a, but `systemctl --user restart stoandl` before coming back; then the same sideload by hand | Nothing is flashed on the reconnect (`idle:`). The sideload by hand begins at about the percent it had reached. |
| 5.109f | The file is gone | 5.109a with the `.pbz` in `/tmp`, deleted before coming back | `failed:The firmware file is gone or changed; start the install again`; nothing is flashed, the watch keeps running its firmware. |
| 5.109g | Automatic install | 5.89c–d's setup; leave during the automatic install, come back inside the window; again, coming back after it closed | Inside: `Installing firmware … automatically` again, continuing at about the same percent. After it closed: nothing is flashed until the next window, and when the watch leaves again `stoandl firmware status` says no watch is connected, not `interrupted`. |
| 5.109h | Refused with the link up | Start a flash with the watch's battery critically low, or a `.pbz` for another board (5.110); then `stoandl watch disconnect` and `connect` | `Firmware update failed: …` after at most 5 s more; nothing is flashed on the reconnect. |
| 5.109i | An unusable file meanwhile | 5.109g up to "after it closed", then `stoandl firmware sideload` with a truncated `.pbz` | `Firmware update failed: ErrorParsingPbz` at once, no wait. |

## 5.110 libpebble3 7c25578be merge, Kotlin 2.5.0  ⚠️ UNVERIFIED (needs the OnePlus 6, the Time 2 and the Time Steel; 5.110f a SIM)

The fork merged upstream `7c25578be` (29 commits past `1117046d`, [FIRMWARE-GAPS.md §3](FIRMWARE-GAPS.md)): the whole
daemon is now compiled by Kotlin 2.5.0, and libpebble3's Chat send path was reworked. No feature changes and no
database migration (Room stays 58), so these rows only look for regressions, and the old jar can be put back over the
same database. Off-device: both test suites, and a boot without a watch over a seeded database, old jar then new: the
same log lines and CLI output, the watches and SpO2 minutes kept.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.110a | Upgrade in place | `stoandl backup ~/stoandl-pre-7c25578be.tar.gz`; note `stoandl watch list`, `stoandl apps list`, `stoandl notif list`; install the jar, start it, compare | All the same; no migration line and no `Exception` at startup. `PRAGMA user_version` of `~/.config/stoandl/libpebble3.db` is still 58. |
| 5.110b | Time 2 over BLE | Connect; walk out of range and back; `stoandl notif test`; dismiss one notification on the wrist; reply to a message | Reconnects by itself, the notification arrives, the dismiss closes it on the desktop, the reply goes out. |
| 5.110c | Time Steel over Classic | `stoandl watch connect "<Time Steel>"`; `stoandl notif test` | It connects over Classic and the notification arrives. |
| 5.110d | PKJS | Open a watchapp with a settings page; `stoandl config "<app>"`, change a value, Save | `Pebble JS Bridge initialized.` in the log; the page opens and the app takes the value. |
| 5.110e | Dictation and health | Dictate a reply on the wrist; `stoandl health sync`, then `stoandl health` | The text arrives; today's steps and sleep are there. |
| 5.110f | Send Text | Only with `chat.enabled` on: 5.104a's send with a canned reply | The SMS arrives and the wrist shows *Sent*. |
| 5.110g | musl | On the OnePlus 6: start the daemon; `stoandl status`; `grep -c __isnan /tmp/stoandl.log` | It starts and answers; the count is 0. |

## 5.111 Alarms and timers of KDE's Clock  ⚠️ UNVERIFIED (needs the Time 2 and the OnePlus 6 with KClock; not run against an installed KClock yet)

`alarms.alerts` (default on) alerts the watch while an alarm or timer of KClock rings (`dbus/KClockMonitor.kt`,
`alarms/KClockRings.kt`), `alarms.pin` (default off) pins the next alarm. The interface was read from KClock's source and
tried in a container against kclockd 26.08.3's own alarm and timer code (KDE Frameworks stubbed, no watch), so 5.111a
comes first. `busctl --user tree org.kde.kclockd` lists the alarms and
timers (it starts kclockd if it isn't running). Log lines: `KClock: alarm '…' rings`, `KClock: … stopped ringing by
itself`, `KClock: snooze/dismiss from the watch for …`, `Suppressed KClock's notification '…'`, `Alarm pin: …`. Keep
`STOANDL_LOG=DEBUG`. Off-device: `KClockRingsTest`, `KClockMonitorTest`, `KClockForwardTest`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.111a | Alarm, screen locked | An alarm "Work" in two minutes; lock the phone | The watch buzzes long five times and shows "Work" with the alarm's time and the alarm clock icon, actions Snooze, Stop, Mute Clock 1h, Dismiss. The phone shows KClock's full-screen window. |
| 5.111b | Snooze on the wrist | 5.111a, Snooze | The sound stops, the card goes, and it rings again after the snooze time, with a new card. KClock's window on the lock screen stays (known limit). |
| 5.111c | Stop on the wrist | 5.111a, Stop; the same with an alarm that repeats | The sound stops, the card goes. A one-time alarm is off in KClock, a repeating one still on for its next day. |
| 5.111d | Dismiss on the wrist | 5.111a, Dismiss | As Stop. |
| 5.111e | Stopped on the phone | 5.111a, then Dismiss, and once Snooze, in KClock's window | The card disappears from the watch within a second or two. |
| 5.111f | Nobody reacts | An alarm with a ring duration of 1 minute, left alone | When the sound stops the card goes (INFO `… stopped ringing by itself`). A repeating alarm left like this rings on the watch again the next day. |
| 5.111g | Unlocked: one alert | 5.111a with the phone unlocked | One alert on the watch, not two: INFO `Suppressed KClock's notification`. The phone's notification is there as before, and goes with Stop on the wrist. |
| 5.111h | Timer | A timer of 1 minute, locked, then unlocked; once with a name | "Timer" (or its name) with "1m"; Stop ends it. |
| 5.111i | Running timer | Start a timer of 3 minutes and close KClock (its notification counts down) | At most one card for the running timer on the watch, not one per second. |
| 5.111j | Do Not Disturb | Phone in Do Not Disturb, the watch's Respect Phone Do Not Disturb on; 5.111a | It alerts all the same. |
| 5.111k | Phone asleep | An alarm in 15 minutes, screen off, the phone suspended; `STOANDL_LOG=DEBUG` | The watch buzzes within a few seconds of the phone's sound. `sleep block taken: a KClock alarm or timer rings`, released right after the card was queued. |
| 5.111l | Restart during the ring | 5.111a with a long ring duration; `systemctl --user restart stoandl`; then Stop | No second alert; Stop still works. |
| 5.111m | Next-alarm pin | `stoandl daemon set alarms.pin true`; two alarms; change, snooze and turn off the next one | One pin "Alarm" or its name at the next alarm's time, under Alarms in the timeline; it follows each change and goes with the last alarm. With `false` it goes at once. |
| 5.111n | Switch off during a ring | 5.111a, `stoandl daemon set alarms.alerts false` | The card goes, the phone rings on; the next ring reaches the watch only as KClock's notification, when unlocked. |
| 5.111o | Never started | No alarm on, no timer: `pgrep kclockd` empty; restart stoandl | Still empty. |
| 5.111p | Mute | Mute Clock on the wrist, then 5.111a | Nothing on the watch, also not KClock's own notification. |
| 5.111q | The watch away | 5.111a with the watch out of range; stop the alarm; come back | No alert for the alarm that is over. |
| 5.111r | Timer with a command | A timer of 1 minute with the command `sleep 30`, locked | The watch alerts 2-3 s after the sound starts, not after 30 s. *Stop* works once the command has ended, before that it says Failed. |
| 5.111s | The watch's Quiet Time | Quiet Time on on the watch; 5.111a | The card shows without a vibration (the watch's own rule). |

## 5.112 Mute one chat from the watch  ⚠️ UNVERIFIED (needs NeoChat with two group rooms and a direct chat, the Matrix extension, the Time 2)

A message's action menu has *Mute <chat> 1h* before *Mute <app> 1h*. Off-device: `ChatMutesTest`, `ChatMuteActionTest`,
`ChatTitleTest`. Log: `Muted a chat of 'NeoChat' for 1h from watch action`, then per held-back message `Muted
notification from NeoChat (this chat until …)`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.112a | A group room | a message in room A; on the watch open its actions, *Mute A 1h*; then messages in A, in room B and a DM | The menu reads Reply, Mute A 1h, Mute NeoChat 1h (Dismiss first, as ever); the wrist shows "Muted for 1h". Nothing more from A; B and the DM arrive. |
| 5.112b | From a push | NeoChat not running, A still muted; another member writes in A | Nothing on the watch ("Person (A)" is the same chat). |
| 5.112c | A direct chat | *Mute <person> 1h* on a DM; that person writes in the DM and in a group | The DM is silent, the group arrives. |
| 5.112d | See and lift it | `stoandl notif list`; `stoandl notif chats`; the GUI's Alerts tab; Unmute there; then mute again and `stoandl notif unmute-chat "<chat>"` | "1 chat muted", the chat with its end; the *Muted chats* card shows it and goes when lifted; messages arrive again both times. |
| 5.112e | Restart and end | mute A; `systemctl --user restart stoandl`; a message in A; wait out the hour | Still muted after the restart; the first message after the hour arrives and `notif chats` is empty. `ls -l ~/.config/stoandl/notification-chat-mutes.json` shows `-rw-------`. |
| 5.112f | Matrix extension | with the extension: mute a room, then a DM's person | Each mutes only itself; NeoChat's room of the same name isn't touched. |
| 5.112g | Not a chat | a mail, `notify-send Test hi`, a system notice | Only *Mute <app> 1h*. |
| 5.112h | Per-app settings off | `stoandl daemon set notification.per_app false`; a message | *Mute <chat> 1h* is there, *Mute <app> 1h* isn't; it mutes. |
| 5.112i | Voice message | mute a chat, a voice message in it | Nothing on the watch, no `Voice message:` line in the log. |

## 5.113 Reply to an SMS from the watch  ⚠️ UNVERIFIED (needs the OnePlus 6 with a SIM, plasma-workspace with `InvokeReply`, Spacebar with the reply-action patch, a second phone, the Time 2)

Spacebar's notification carries `inline-reply`; stoandl hands the wrist's text to plasmashell's `InvokeReply`, and
Spacebar sends it. Off-device: `SmsReplyTest`, `NotificationMonitorStateTest`. Log: `Notification server :1.x:
InvokeAction=true, InvokeReply=true`, `Replied to D-Bus notification <id> from watch item …`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.113a | Dictated reply | the second phone sends an SMS; on the watch Reply, dictate | The SMS shows with the chat icon and the actions Open, Reply, Mute <name> 1h, Mute Spacebar 1h. The wrist shows *Sent*; the second phone gets exactly the dictated text, once; it is in Spacebar's conversation, which is marked as read; the phone's notification closes. |
| 5.113b | Canned reply, phone locked | the same with the phone locked and its screen off | As a. |
| 5.113c | Late reply | answer from the watch's notification history after the phone's popup is gone; then again after dismissing the notification on the phone | The first is sent while the notification is still in the phone's history with its reply field; otherwise the wrist says *Already closed*, and nothing is sent. |
| 5.113d | A name as the sender | an SMS from an alphanumeric sender (a parcel service) | No *Reply*; *Mute <sender> 1h* is there. |
| 5.113e | It can't be sent | reply with the SIM off (`mmcli -m any -d` after the SMS arrived) | *Sent* on the wrist, then Spacebar's "Message not sent" arrives on the watch, without Reply or a chat to mute. |
| 5.113f | Several at once | airplane mode on; the second phone sends three SMS; airplane mode off | All three reach the watch. |
| 5.113g | Group conversation | somebody writes in an MMS group; reply | The title names the writer; the reply goes to the group. **Record** whether the wrist makes that clear enough. |
| 5.113h | Sender info hidden | Spacebar's settings: don't show the sender; an SMS | "New message" with *Reply* and only *Mute Spacebar 1h*. |
| 5.113i | The phone in another language | switch Plasma's language to one that translates Spacebar's name too (French, Dutch), log in again; an SMS | *Mute <name> 1h* has the name only, not the whole title; the chat icon is there. |
| 5.113j | On the Time 2 (4.48) | look at a's card | **Record** the banner: the title is Spacebar's "Message from <name>". |

## 5.114 Open a .pbw from the file manager or browser  ⚠️ UNVERIFIED (needs the OnePlus 6 with the packaged GUI and a connected watch, a desktop, and for 5.114h the Flatpak)

The GUI package installs the file type `application/x-pebble-app` (`*.pbw`) and opens it (`stoandl-gui %F`): it reads
the app's name from the file, asks, and starts the usual sideload task. Off-device: `tst_pbwfile` (paths, URLs, the
name, refusals), the mock smoke started with a `.pbw`, and by hand against the mock: a second launch handing its file to
the first, a GUI from before this change, the daemon down and coming up, several files.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.114a | File type | After installing the package: `gio info -a standard::content-type app.pbw`, `xdg-mime query default application/x-pebble-app` | `application/x-pebble-app` and `de.yoxcu.stoandl.gui.desktop`. If not, `update-mime-database` / `update-desktop-database` didn't run. |
| 5.114b | From the file manager | GUI closed: tap a `.pbw` in the file manager | stoandl opens and asks "Install <name>?" with version, developer and file name. Cancel: nothing is installed. Again, Install: "Installing <name>…", then the result; the app opens on the watch. |
| 5.114c | From the browser | Download a `.pbw` and open it from the browser's download list, the GUI already open on another tab, then minimised | The open window comes to the front and asks; no second window. |
| 5.114d | Several files | Select three `.pbw` files, open them with stoandl | One question listing all three; Install puts them on the watch one after the other, each with its result. |
| 5.114e | Daemon down | `systemctl --user stop stoandl`, tap a `.pbw`, then Start daemon in the question | The question says stoandl isn't running and Install is off; once it is up, Install works. |
| 5.114f | No watch | `stoandl watch disconnect`, install a `.pbw` this way; `stoandl watch connect` | It is added to the list ("Not yet" on its page) and goes to the watch on the connect. |
| 5.114g | Not an app | `stoandl-gui firmware.pbz`; a `.zip` or web page renamed to `.pbw`; a file that is gone | "Can't install <file>: …", no question. |
| 5.114h | Flatpak | The same as b and c with the Flatpak; then *Install .pbw* on the Apps tab | Both install: the daemon on the host can open the `/run/user/<uid>/doc/…` path. |
| 5.114i | During another install | While a store install or a sideload from the GUI runs, open a `.pbw` and press Install | "Another install is running; this comes next", then it installs. |

## 5.115 App pages in the GUI  ⚠️ UNVERIFIED (needs the OnePlus 6 and a desktop, a connected watch with a third-party app that has settings, plugins on, and for 5.115e an app from the store with an update)

A Faces/Apps row opens the app's page and keeps one button. Off-device: the GUI's mock smoke (`stoandl-smoke: app page
…`) and screenshots at 360×740 and 1100×760.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.115a | Rows on the phone | Apps → Faces, then Apps, held upright | Names are readable, chips sit under them, one button at the right. A tap on the row opens its page; the button shows the face or launches the app and opens no page. |
| 5.115b | The page | Open a third-party app's page | Icon, name, developer and version; type, on the watch, installed from, UUID. Launch, Settings and Remove in the toolbar; Settings opens the app's page in the browser. |
| 5.115c | Launcher and place | Turn *Show in watch launcher* off and on; Move to top, down, up | The watch's launcher follows each; "N of M" counts along; the first and last place disable their buttons. |
| 5.115d | Remove | Remove → Cancel; Remove → Remove | Cancel changes nothing. The app leaves the watch and the page closes by itself. `stoandl apps remove` with the page open closes it too. |
| 5.115e | Store, permissions, data usage | Open each from the page (Store page shows only with the store on) | The store page with Update; the permissions dialog; Data usage with only this app, opened. "Waiting for your answer" while it asks for a permission. |
| 5.115f | Desktop | A wide window: open an app, then another from the list beside it | The second replaces the first; Back returns to the list. |
| 5.115g | Plugin-only app | 5.48e's stocks `.pbw`: its row and page | No launch button; type *Plugin, runs on this device*, no "On the watch" and no place in the watch's list; Settings, Permissions and Remove work. |

## 5.116 Quick settings tiles on Plasma Mobile  ⚠️ UNVERIFIED (needs the OnePlus 6 on Plasma Mobile 6.8 with stoandl-gui from the `.apk` (or `cmake --install`), and a watch)

The tiles are QML inside plasmashell (`gui/plasma-mobile/`). Off-device: `gui/tests/plasma-mobile/run.sh`, on stubs and
(`--plasma`) on Alpine's Plasma Mobile 6.8.4 with its own D-Bus module, quick settings model and tile delegates against
the mock daemon: states, taps, long press, a daemon that stops and comes back. Not seen there: a real action drawer or
lock screen, the app's launch, and what it costs a phone that sleeps. Warnings: `journalctl --user -b | grep -i stoandl.quicksetting`.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.116a | They appear | Install, `systemctl --user restart plasma-plasmashell`, open the drawer; then System Settings → the quick settings page | *Watch* and *Find my watch* at the end of the drawer, each with its icon in the text colour (light and dark). Both can be moved and hidden in System Settings. |
| 5.116b | Status | Compare with `stoandl watch list`; walk out of range and back | *Connected · n%*, lit; then *Disconnected* (the list and the app say connecting), not lit, and *Find my watch* is gone; both come back. |
| 5.116c | Pause | Tap *Watch*; `stoandl notif test`; tap again; `stoandl notif test` | *Paused until HH:MM*, an hour on; nothing on the watch. Then lit again and the notification arrives. The GUI's chip on the Watch tab follows at once, as the tile follows `stoandl notif mute-all 30m`. |
| 5.116d | A pause ends | `stoandl notif mute-all 1m`; look at once, close the drawer, open it after two minutes | *Connected* again. |
| 5.116e | Forwarding off | `stoandl daemon set notification.forward false`; tap *Watch* | *Notifications off*; the tap turns it on (`stoandl daemon get notification.forward`). |
| 5.116f | Find | Tap *Find my watch*; tap again; tap, then press a button on the watch | The watch rings, *Ringing, tap to stop*; it stops; the third time the tile goes back to *Tap to ring* by itself. |
| 5.116g | Find during a call | During a real call on the watch tap *Find my watch* | *Can't ring now*; the call stays on the watch. |
| 5.116h | Open the app | Long press on each tile, with stoandl-gui closed and with it open in the background; tap *Watch* while disconnected | The drawer closes and the app comes to the front. **Record** whether the launch splash stays (up to 8 s) when it was open already. |
| 5.116i | No daemon | `systemctl --user stop stoandl`; open the drawer; tap *Watch*; start it again | *stoandl isn't running*, no *Find my watch*; the tap opens the app and does not start the daemon. After the start both are back without opening the drawer again. |
| 5.116j | Locked | On the lock screen: drawer, tap and long press *Watch* | The tap pauses and resumes. A long press does the same and doesn't open the app. |
| 5.116k | Reordered while out of range | Watch out of range; move a quick setting in System Settings; come back | **Record** whether *Find my watch* shows twice: Plasma Mobile 6.8 keeps a hidden tile's old copy when it reloads them (fixed on its master). A Plasma restart clears it. |
| 5.116l | A night | Drawer closed, the phone asleep, watch connected | No more wakeups than before (`stoandl` and plasmashell in `powertop` or the wakeup sources); no warnings in the journal. |

## 5.120 The GUI after the speed work  ⚠️ UNVERIFIED (needs the OnePlus 6 with stoandl-gui from the `.apk`, a connected watch, and a desktop)

Off-device: the GUI's mock smoke and scripts, and timing runs on a OnePlus 6 in a virtual Plasma session with the mock
daemon (first picture 1.75 → 1.05 s, back to Watch 0.22 → 0.07 s, Watch preferences' visible rows 2.7 → 0.4 s). Open are
the real shell, real touch, the on-screen keyboard and the real daemon.

| # | Test | Steps | Expected |
|---|------|-------|----------|
| 5.120a | Start | After a reboot, then again after closing it: open stoandl | The window opens maximised with its icon in the task switcher; the watch is there with the first picture or right after it, no "No watch connected" in between. |
| 5.120b | Quick taps | As soon as the window shows, tap through all tabs, open Battery, go back, a few times | No crash, no empty page, every Back counts. |
| 5.120c | Tabs keep their place | Scroll Health and Alerts down, switch away and back; mute everything for an hour, tap *Muted until* on Watch | Each tab is where it was left; the chip opens Alerts at its top. |
| 5.120d | Back | Open and leave Watch preferences, Notifications, Battery and an app's page, with the button and by swiping (also a swipe let go halfway) | The slide is smooth, the page behind is complete and where it was. |
| 5.120e | Typing with the on-screen keyboard | Settings → Voice or Weather: type into a text field, Enter, type on at once; Settings → Health profile: change two fields quickly | Nothing typed is lost or scrambled; the values are stored (reopen the page). |
| 5.120f | Refused values | Enter a value the daemon refuses (a bad time or address) | A message, and the field shows the stored value again. |
| 5.120g | Health | Look at the heart-rate chart, leave the tab, come back; Weekly and Monthly, scroll to the workouts | The chart is drawn each time (never black); the list doesn't jump. |
| 5.120h | Memory | The app open for a day: `ps -o rss= -C stoandl-gui` | **Record**; no steady growth (mimalloc is new). |
| 5.120i | Desktop | Wide window: app and settings pages beside their list, resize, keyboard, the (?) help on hover | As before. |
