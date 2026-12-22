package de.yoxcu.stoandl.dbus

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal

/** The public name clients call. The daemon takes it last in its startup, once Control is exported and
 *  everything it answers about is up, so a client that sees it appear can call at once. */
const val STOANDL_BUS_NAME = "de.yoxcu.stoandl"
/** The single-instance guard, taken first thing at startup and held for the daemon's life: a second
 *  daemon on the same bus can't get it and exits before it touches any shared file. Not for clients. */
const val STOANDL_INSTANCE_NAME = "de.yoxcu.stoandl.Instance"
const val STOANDL_OBJECT_PATH = "/de/yoxcu/stoandl"

@DBusInterfaceName("de.yoxcu.stoandl.Control")
interface StoandlControl : DBusInterface {
    /** The version of the running daemon (from `git describe` at build time). */
    fun Version(): String

    /** Start installing the `.pbw` at the absolute [path] onto the watch, as the `sideload` task (which
     *  [InstallStoreApp] also runs): returns
     *  `ok:started` (follow it with [TaskStatus]/[TaskChanged]), `busy:<msg>` (one is already running) or
     *  `error:No such file: <path>`. The task ends `ok:Sideloaded <file>` or `error:<msg>` (e.g. an invalid
     *  .pbw); on firmware 4.46 or later the `ok:` adds a note when the app's menu icon is over 8 KiB, which
     *  the watch replaces with its default icon. */
    fun SideloadApp(path: String): String

    /** The state of the watch task [kind] ∈ {sideload, screenshot, logs, coredump}: `idle:` (none since the
     *  daemon started), `running:<what>` (its text may change while it runs: a store install's phases and
     *  download percentage), or the last one's result, kept until the next start: `ok:<…>`,
     *  `none:<msg>`, `notready:<msg>` or `error:<msg>` (each starter's KDoc gives its `ok:` shape).
     *  `error:unknown task '<kind>'` for any other kind. [TaskChanged] carries the same string. */
    fun TaskStatus(kind: String): String

    /** List the apps in the watch locker. Each entry is a tab-separated record:
     *  `uuid \t type \t order \t flags \t title \t developer \t version \t store`, where flags is a comma-joined
     *  subset of {active, sideloaded, store, config, system, synced, hidden} (`synced` = present on the watch;
     *  system apps are always synced; `hidden` = a watchapp left out of the watch's launcher, see
     *  [SetAppHidden]; `store` = installed from an app store, see [InstallStoreApp]), version is the locker
     *  version string (empty if unknown) and store is `<source>:<store id>` for a store app (`unknown:<store id>`
     *  for a store stoandl doesn't know, whose bare id is the ref [StoreDetails] takes), else empty.
     *  Returns an empty list if libPebble is not ready. */
    fun ListApps(): List<String>

    /** The menu icon of the installed app/face with [uuid], extracted LOCALLY from its cached `.pbw`
     *  (no network/appstore) and written as a PNG under `<configDir>/icons/<uuid>.png` (cached after
     *  the first call). Returns `ok:<absolute png path>` on success, `none:` (no cached `.pbw`, no
     *  menu icon in its binaries' headers, or an undecodable resource), or `notready:` (libPebble not ready). The GUI
     *  fetches this lazily per row rather than bloating [ListApps]. Icons are tiny (~25×25) and often
     *  monochrome glyphs; a watchFACE's menu icon is a small glyph, not a face preview. */
    fun GetAppIcon(uuid: String): String

    /** Launch the app/watchface matching [query] (UUID or case-insensitive name). Returns a
     *  status-prefixed string: `ok:<msg>`, `notfound:<msg>`, `ambiguous:<msg>`,
     *  `notready:<msg>` or `error:<msg>`. */
    fun LaunchApp(query: String): String

    /** Uninstall the app/watchface matching [query] (UUID or case-insensitive name) from the
     *  locker. Same status-prefixed return convention as [LaunchApp]. System apps are refused. */
    fun RemoveApp(query: String): String

    /** The app/watchface currently on the watch's screen (what's actually running now, which may be a
     *  launched watchapp — distinct from the *active watchface* flagged in [ListApps]). Returns
     *  `ok:<title>\t<uuid>` (title is `(unknown)` if the running UUID isn't in the locker), `none:`
     *  (nothing reported / not yet known), or `notready:<msg>` (no watch connected). */
    fun RunningApp(): String

    /** Move the app/watchface matching [query] to locker position [order] (0-based); the change syncs
     *  to the watch's menu via the locker BlobDB. Same status-prefixed return convention as [LaunchApp]. */
    fun SetAppOrder(query: String, order: Int): String

    /** Hide the watchapp matching [query] from the watch's launcher ([hidden] true) or show it again. It stays
     *  installed and launchable from here ([LaunchApp]); the watch also leaves it out of the Quick Launch
     *  picker and Settings → Background App. Returns `ok:<msg>` (with a note when nothing changed, or when the
     *  app isn't on the watch yet: stored, applied once it syncs), `notfound:`, `ambiguous:`, `notready:`, or
     *  `error:` for a system app, a watchface or anything that isn't a watchapp. A change emits [LockerChanged]. */
    fun SetAppHidden(query: String, hidden: Boolean): String

    /** Reset the system apps to their default locker order. Returns `ok:<msg>` or `notready:<msg>`. */
    fun RestoreSystemAppOrder(): String

    // ---- App store (store.enabled, store.sources). Method names and SearchStore's argument order from
    // MopMonkee47's stoandl PR #4 (1263d2c). Every method but StoreSources answers `disabled:<how to turn it
    // on>` before any request while the store is off or no store is chosen. See docs/dbus-interface.md.

    /** The stores stoandl knows, with no request, also while the store is off (the GUI's turn-on picker):
     *  `id \t title \t chosen(yes|no) \t hosts(comma)`, the stores in `store.sources` first in its order,
     *  then the rest; `hosts` are every host that store's use contacts. */
    fun StoreSources(): List<String>

    /** Search the chosen stores, merged by app uuid. [type] `watchface`, `watchapp` or `""` (both); [query]
     *  `""` lists the stores' popular apps; [platform] `""` (the watch's boards, fits for it), `all` (no board
     *  filter) or a board codename; [limit] 1–50 and [offset] a multiple of it. Returns
     *  `ok:<boards(comma)> \t <more(yes|no)> \t <totals>` (`core=1407,rebble=error`), then a line per row:
     *  `source \t id \t uuid \t type \t title \t author \t hearts \t version \t fits(yes|no|unknown) \t
     *  binaries(comma) \t image \t installed \t update \t also`; or `disabled:`/`error:`. */
    fun SearchStore(type: String, query: String, platform: String, limit: Int, offset: Int): String

    /** One app's page: [ref] is `core:<id>`, `rebble:<id>`, a bare id (the chosen stores in order), a store
     *  link or an installed store app's uuid; [platform] as in [SearchStore]. Returns `ok:<the 14 search columns
     *  \t published \t category \t capabilities \t companions \t website \t sourceCode \t page \t screenshots
     *  \t releaseNotes>` then a newline and the description verbatim; `notfound:`, `disabled:` or `error:`. */
    fun StoreDetails(ref: String, platform: String): String

    /** A store picture (a row's `image`, a screenshot) through the daemon: `ok:data:<mime>;base64,<…>`, or
     *  `none:` (not a chosen store's picture host, a redirect, over 1 MiB, not PNG/JPEG/GIF/WebP, an HTTP
     *  error), or `disabled:`; `pending:` when the fetch (which goes on) takes over 3 s: ask again. Kept in
     *  memory only. */
    fun StoreImage(url: String): String

    /** Install (or update) store apps, each a ref as in [StoreDetails], as the `sideload` task: `ok:started`
     *  (follow [TaskStatus]/[TaskChanged]; the `running:` text changes as it goes), `busy:<msg>` (shared with
     *  [SideloadApp]), `disabled:`, `notready:No watch connected`, or `error:` for a ref that isn't one or not
     *  1–50 refs, all before any request. The task ends `ok:Installed <title> <version> from <store>` (or
     *  `Updated <title> <old> → <new>`, `… is already installed …`), `none:No app <id> in <store>` or `error:`;
     *  for several, `ok:<k> of <n>: …` or `error:<k> of <n> done; …`. A store app is a real locker entry. */
    fun InstallStoreApp(refs: List<String>): String

    /** The apps installed from a chosen store that have a newer version there. [check] asks the stores now
     *  (one check at a time, shared; one that ended in the last 30 s answers again); false answers the last check
     *  with no request. Either way only the updates still pending in the locker are listed. `ok:<checkedAt epoch s>
     *  \t <failed stores(comma)>`, then a line per update: `uuid \t source \t id \t title \t installed \t latest
     *  \t fits(yes|no|unknown)`; `none:Not checked yet` (false only), `disabled:`, `error:` when every store
     *  failed, or `pending:` (true only) when the check takes over 90 s: it goes on, ask again. */
    fun StoreUpdates(check: Boolean): String

    /** Open the settings page of the PKJS app matching [app] (name or UUID; "" = the running one),
     *  launching it first if needed. Returns a loopback `http://127.0.0.1:<port>/<token>/…` URL the
     *  daemon serves the page from, for the caller to open in a browser; Save on the page goes
     *  straight back to the app. Returns empty string if there's no such configurable app or it
     *  didn't answer in time. */
    fun OpenConfig(app: String): String

    /** Debug: inject a synthetic incoming (ringing) call so the watch shows the native call
     *  screen. The watch's Answer button transitions it to an active call; Decline/Hangup ends
     *  it. Lets the call path be exercised end-to-end without a real telephony source.
     *  Returns false if libPebble is not ready, or another call has the watch. */
    fun FakeCallRing(name: String, number: String): Boolean

    /** Clear the current synthetic call (simulates the remote party hanging up); also stops [FindWatch]'s ring. */
    fun FakeCallEnd(): Boolean

    /** "Find my watch": make the connected watch ring continuously (like an incoming call named
     *  "Find My Watch") so a misplaced watch can be located. The ring stops when either button on
     *  the watch's call screen is pressed (Answer or Decline both just silence it — there is no
     *  real call to hold). Returns false if libPebble is not ready, or a call on the watch keeps the ring off it. */
    fun FindWatch(): Boolean

    /** Whether the watch still has [FindWatch]'s ring (or [FakeCallRing]'s call, the same slot). [WatchesChanged]
     *  announces it; [FakeCallEnd] stops it. */
    fun FindWatchRinging(): Boolean

    /** Debug: send a synthetic notification ([title] + [body]) to the watch through the normal send
     *  path (so per-app mute, style and the global filters all apply). The host-side counterpart of
     *  [FakeCallRing] for the notification pipeline. Status-prefixed return (`ok:`/`error:`/`notready:`). */
    fun SendTestNotification(title: String, body: String): String

    /** Force an immediate weather fetch for the configured locations and push it to the watch.
     *  Same status-prefixed return convention as [LaunchApp]. Returns `error:` if weather sync is
     *  not enabled (no `weather.locations` configured). */
    fun SyncWeather(): String

    /** Look a place up by name with Open-Meteo's geocoder: `ok:` + one `name\tlat\tlon\tregion\tcountry`
     *  record per line, most likely first; `none:` (no match or unreachable); `disabled:<why>` unless
     *  `weather.enabled` and `weather.place_search` are both on (it is a web request); `error:`. */
    fun SearchWeatherPlace(query: String): String

    /** Add a `weather.locations` entry [name] at [latitude]/[longitude] (e.g. a [SearchWeatherPlace]
     *  record), replacing one of the same name; persisted and applied live like `SetConfig`. No egress.
     *  `ok:<message>` / `error:`. */
    fun AddWeatherLocation(name: String, latitude: Double, longitude: Double): String

    /** List the watch's advanced settings (WatchPrefs), grouped by section in display order. Each entry is a
     *  tab-separated record: `id \t type \t current \t default \t allowed \t flags \t name \t description \t
     *  section \t help \t requires` (columns 8–10 appended). `name` and `description` are libpebble3's, which
     *  match the watch's own menu, except where two prefs would share a name; `section` is the GUI's section
     *  title (`Other` for a pref stoandl doesn't know yet, `Advanced` for diagnostic ones); `help` is
     *  stoandl's longer text (may be empty); `requires` is `id=value` alternatives joined by `|`, in the
     *  `current` spelling, when the pref only matters while another one has that value (empty: always).
     *  `flags` is a comma list: `debug` (advanced), `needsfw` (the watch's firmware is too old for the pref),
     *  `fromweather` (the night-backlight times while weather sync sets them), `fromdesktop` (`darkMode` while
     *  `appearance.follow_desktop` is on); a pref with either of the last two is stoandl's to set, so a client
     *  shows it read-only.
     *  An enum code libpebble3 has no option for reads `Unknown (<n>)`. Blocks up to 5 s while the prefs load. */
    fun ListWatchPrefs(): List<String>

    /** Set a watch setting [id] to [value] (parsed per the pref's type). Status-prefixed return
     *  (`ok:`/`error:`/`notready:`) as for [LaunchApp]. */
    fun SetWatchPref(id: String, value: String): String

    /** Set every watch setting that differs from its default back to the default (a pinned `watch.<id>`
     *  line in `stoandl.conf` follows, as for [SetWatchPref]); syncs to the watch like [SetWatchPref].
     *  `ok:<message>`, or `notready:` while the settings aren't loaded. */
    fun ResetWatchPrefs(): String

    /** Request an immediate calendar re-sync (re-read sources → update timeline pins). Returns
     *  `ok:` once requested; `error:` if calendar sync is not enabled. */
    fun SyncCalendar(): String

    /** List the synced calendars, one per entry, tab-separated
     *  `id \t name \t enabled|disabled \t accountId \t icon`. `accountId` is the owning source's id (see
     *  [ListCalendarSources]) so the GUI can group calendars under their CalDAV account / iCal feed /
     *  .ics source; it's `discover` for auto-discovered local calendars and empty if unknown. `icon` is the
     *  pin icon set with [SetCalendarIcon] (a TimelineIcon name), empty for the calendar icon. */
    fun ListCalendars(): List<String>

    /** Enable or disable a calendar by numeric id or name substring. Status-prefixed return
     *  (`ok:`/`notfound:`/`ambiguous:`/`notready:`/`error:`). */
    fun SetCalendarEnabled(query: String, enabled: Boolean): String

    /** Set the icon of a calendar's pins (calendar by numeric id or name substring, as for
     *  [SetCalendarEnabled]): a TimelineIcon name or `system://images/…` code the watch has a small version
     *  of (the `icon` rows of [NotifStyleChoices]), or `default`/`none` for the calendar icon. libpebble3
     *  keeps it with the calendar and re-syncs its pins; stoandl remembers it by the calendar's platformId
     *  (URL or file path) for when libpebble3 drops the calendar and lists it again (`CalendarMemory`).
     *  Answers once the calendar shows it (at most 2 s). Status-prefixed return
     *  (`ok:`/`notfound:`/`ambiguous:`/`notready:`/`error:`). */
    fun SetCalendarIcon(query: String, icon: String): String

    /** List the editable calendar *sources* (the things you add/edit/remove, vs the discovered
     *  calendars from [ListCalendars]). Each entry is tab-separated
     *  `id \t type \t url \t username \t label \t lastError \t lastSync`, where `type` ∈ {caldav, ical, ics}
     *  and `id` is self-describing (`caldav:<token>` / `ical:<url>` / `ics:<path>`). lastError is why the
     *  source's last read failed, for the user ("Sign-in failed (401)", "Unreachable: …", "No such file or
     *  folder"), empty while it reads fine; lastSync is the epoch seconds of its last good read, empty if
     *  none since the daemon started. The password is NEVER included
     *  (write-only). A CalDAV account fans out to many calendars (grouped via the `accountId` column of
     *  [ListCalendars]); an iCal feed / .ics path is a single calendar. Auto-discovery
     *  (`calendar.discover`) is a toggle, not listed here. */
    fun ListCalendarSources(): List<String>

    /** Add a calendar source. [type] ∈ {caldav, ical, ics}; [url] is the account/feed URL or local
     *  path; [username]/[password] apply to CalDAV only (password stored in the system keyring, else a
     *  0600 file — never in config). Persisted and synced live (no restart). Returns
     *  `ok:<id>\t<backend>` (backend = `keyring`/`file`/`none`) or `error:<msg>`. */
    fun AddCalendarSource(type: String, url: String, username: String, password: String): String

    /** Edit a calendar source by [id] (from [ListCalendarSources]). [url]/[username] replace the stored
     *  values; an EMPTY [password] keeps the existing CalDAV password (the GUI leaves it blank unless
     *  changing it), a non-empty one replaces it. Returns `ok:<id>\t<backend|kept|none>`, `notfound:`,
     *  or `error:`. */
    fun UpdateCalendarSource(id: String, url: String, username: String, password: String): String

    /** Remove a calendar source by [id] (and its stored CalDAV password). Persisted and synced live.
     *  Returns `ok:removed`, `notfound:`, or `error:`. */
    fun RemoveCalendarSource(id: String): String

    /** Save a to-do in the list `calendar.todos` names (a CalDAV list, a local .ics file or a vdir).
     *  [due] is empty, `YYYY-MM-DD` or `YYYY-MM-DDTHH:MM` (local time; an offset or `Z` is also taken); a due
     *  to-do gets a reminder at that time (09:00 on a due day). [note] may be empty. Returns `ok:saved`,
     *  `ok:queued\t<problem>` (the server couldn't take it now: kept on this device and sent after a later
     *  calendar sync; problem is empty when the server wasn't reachable) or `error:<msg>`. */
    fun AddTodo(title: String, due: String, note: String): String

    /** The to-dos waiting to be sent, oldest first: `title \t target \t lastError`. */
    fun PendingTodos(): List<String>

    /** Open a ~2-minute pairing window and start monitoring for a connection. Returns
     *  `ok:` immediately; poll [PairStatus] for the outcome. The window discovers whether or not the
     *  display is on (it is an explicit request), but only while the host is awake: discovery stops for
     *  every suspend. It opens while a watch is connected too (to pair a second one), and then ends with
     *  `ok:` only once a watch that wasn't connected at the start connects (or a new BLE bond forms);
     *  libpebble3 keeps one watch connected, so the new one takes over the link. */
    fun Pair(): String

    /** Return the current pairing status: `pending:<msg>`, `confirm:<code>`, `ok:<msg>`, `error:<msg>`,
     *  or `timeout:<msg>`. `pending:` messages report progress (`Found <watch> — pairing...`, `Confirm
     *  code <NNNNNN> on the watch` when only the watch has to confirm) or why the window can't discover
     *  right now (`Discovery paused — Bluetooth is off…`, `BLE scan paused — <watch> is connecting…`,
     *  `Searching again — the phone slept…` after a suspend inside the window);
     *  show them as they change. Once BlueZ requests numeric-comparison confirmation on a [Pair]/[Repair]
     *  window it becomes `confirm:<NNNNNN>`: answer with [ConfirmPairing] after checking the code matches
     *  the watch (the user also confirms it on the watch, which is the MITM check).
     *  Returns `error:No pairing in progress` if [Pair] was never called. */
    fun PairStatus(): String

    /** Answer the numeric-comparison confirmation that [PairStatus] is surfacing as `confirm:<code>`:
     *  [accept] true to bond, false to reject. The phone-side confirmation gates client-initiated
     *  pairing ([Pair]/[Repair]); the user verifies the code matches the watch first. A declined (or
     *  timed-out) pairing ends the window and isn't retried: the daemon drops its connection request
     *  for that watch (and refuses a retry already under way) until the next pairing window. The CLI
     *  asks when its stdin is a terminal (or already holds a piped answer) and accepts by itself with
     *  `--yes` or with nothing to read an answer from. Returns `ok:accepted`/`ok:declined`, or
     *  `error:No pairing confirmation pending` (none outstanding, or it already timed out). */
    fun ConfirmPairing(accept: Boolean): String

    /** Forget paired watch(es) on this host: libpebble3 forget() (stops auto-connect) plus a BlueZ
     *  RemoveDevice (clears the bond). [watch] empty = unpair ALL (blanket); otherwise a name substring
     *  selects a SINGLE watch (exact-then-unique-substring, like [Repair]). Use on the host you've moved
     *  the watch away from, to stop it endlessly retrying a watch that's now bonded elsewhere.
     *  Status-prefixed return. */
    fun Unpair(watch: String): String

    /** Re-pair a SPECIFIC known watch by name: forget just that watch (clears its state, Trusted
     *  intent and BlueZ bond) and open the pairing window — leaving any other watches untouched
     *  (multi-watch safe). Use when a watch was unpaired on the watch side and now churns. Returns
     *  `ok:` immediately; poll [PairStatus] for the outcome. */
    fun Repair(watch: String): String

    /** Connect a SPECIFIC known watch by name substring (exact-then-unique-substring, like [Repair]).
     *  In single-watch mode this hands the one connection slot to the chosen watch (disconnecting
     *  whatever else is active), so it's how you switch between paired watches without unpairing.
     *  Empty [watch] resumes the link after [Disconnect] (the watch holding the connection goal connects
     *  again); a named watch resumes it too. Inside a Quiet Time pause the link stays off until the
     *  window ends. Status-prefixed return. */
    fun Connect(watch: String): String

    /** Disconnect the watch and keep every watch disconnected until [Connect] (or a pairing window). In
     *  memory, not libpebble3's persisted connect goal; with `connection.disconnect_persists` on it lasts
     *  across a daemon restart. Returns `ok:<message>`, also when it already was paused. */
    fun Disconnect(): String

    /** Why the watch link is held off right now: `ok:` and a comma-separated list of `manual`
     *  ([Disconnect]) and `quiet_time` (`power.quiet_time_link_off`); `ok:` alone when nothing holds it.
     *  WatchesChanged fires when it changes. */
    fun LinkPause(): String

    /** Whether the host's Bluetooth is on and usable for the watch link. The daemon tracks this from
     *  libpebble3's adapter state AND the presence of `org.bluez.GattManager1` (so it also catches
     *  rfkill / airplane-mode, which leave `Powered=true`). Returns `ok:on` or `ok:off`; the GUI polls it
     *  to show a "Bluetooth is off" state instead of an empty no-watch screen. */
    fun BluetoothStatus(): String

    /** List known watches, one per entry, tab-separated
     *  `name\tstate\tbattery\ttransport\tcolor\taccent\tshape\tupdating` (state: connected / recovery /
     *  connecting / disconnected; battery is the 0–100 level for a connected watch, else empty; transport
     *  is `ble`/`classic` for a connected watch, else empty). `recovery` is a watch connected in its
     *  recovery firmware (PRF): only the firmware, core-dump, logs and watch-info methods work on it.
     *  `color`/`accent` are the case's `#rrggbb` colours from libpebble3's model table (empty when the
     *  watch reports none, accent empty for a one-colour case), `shape` is `round` (Time Round, Round 2)
     *  or `rect`. `updating` is `reboot:<version>` while a watch reconnects after a firmware install
     *  rebooted it, `prf:<version>` while it reboots into recovery to install a downgrade, else empty.
     *  Empty list if none are known. */
    fun ListWatches(): List<String>

    /** The connected watch's battery level. Status-prefixed: `ok:<name>\t<level>` (0–100),
     *  `unknown:<name>` (connected but no reading yet), or `notready:<msg>` (no watch). */
    fun Battery(): String

    /** Battery %-over-time series for the sparkline (see docs/battery-insights.md). [watch] selects a
     *  watch (empty = the connected one); [sinceEpoch] filters to samples at/after that epoch-second
     *  (0 = all). Returns `ok:` followed by newline-joined `ts\tlevel\tsource\tvoltage` records, oldest
     *  first — `source` is `heartbeat` (primary: hourly analytics, fractional %, `voltage` in volts) or
     *  `gatt` (fallback: BLE level, integer %, empty `voltage`). `ok:` with an empty body when the watch
     *  has no samples yet; `notready:<msg>` when battery capture is disabled. */
    fun BatteryHistory(watch: String, sinceEpoch: Long): String

    /** Derived battery insights for the GUI Battery card. [watch] selects a watch (empty = connected).
     *  Returns `ok:` + 12 tab-separated fields:
     *  `name, level, charging(0|1), dischargePerHour, hoursRemaining, chargeSessions7d, lastChargedEpoch,
     *  min24h, max24h, sampleCount, voltage, source`. `hoursRemaining`/`voltage` are empty when unknown
     *  (`voltage` only comes from the `heartbeat` source; `hoursRemaining` prefers the firmware's own
     *  estimate). `unknown:<name>` when there's too little data yet; `notready:<msg>` when disabled. */
    fun BatteryInsights(watch: String): String

    /** Per-interval battery activity for the drop-per-hour bar and the notification overlay. [watch]
     *  selects a watch (empty = connected); [sinceEpoch] filters to records at/after that epoch-second
     *  (0 = all). Returns `ok:` + newline-joined `ts\tdrop\tnotif\tnotifDnd` records, oldest first —
     *  `drop` is the SoC percent consumed over that interval (the firmware's own `soc_pct_drop` for the
     *  `heartbeat` source, else the consecutive-sample delta), `notif`/`notifDnd` are the count of
     *  notifications received that interval (total / while in Quiet Time; always 0 for the `gatt`
     *  fallback, which carries no counters). `ok:` with an empty body when there are no records;
     *  `notready:<msg>` when battery capture is disabled. */
    fun BatteryActivity(watch: String, sinceEpoch: Long): String

    /** Battery-drain attribution for the "what drew power" pie (heartbeat source only). [watch] selects
     *  a watch (empty = connected); [sinceEpoch] filters records (0 = all). Returns `ok:` +
     *  newline-joined `category\testDrainPct\tsharePct` slices, largest share first. Each subsystem's
     *  active time is weighted by an estimated average current and the interval's measured SoC drop is
     *  apportioned by that weight, so `estDrainPct` is a percent of battery (slices sum to the window's
     *  measured drop; 0 when the window has no measured discharge) and `sharePct` is its share — a
     *  modeled **estimate**, not metered energy. Categories: System (always-on floor), Display
     *  (backlight), Vibration, Speaker, Heart rate, Bluetooth, CPU. `ok:` with an empty body when
     *  there's no heartbeat data (e.g. GATT-only watch); `notready:<msg>` when battery capture is
     *  disabled. */
    fun BatteryPower(watch: String, sinceEpoch: Long): String

    /** Measured drain per watchface for the Battery page's Watchfaces card (heartbeat source, fw ≥
     *  4.39). [watch] selects a watch (empty = connected); [sinceEpoch] filters the counted hours (0 =
     *  all). Returns `ok:` + newline-joined `uuid\tname\thours\tdropPerHour\tlastSeen\tfew\tcurrent`
     *  records, most hours first: `hours` counted for the face (an hour counts when it and the one
     *  before name the face, it was off the charger and the face was in front for ≥ 80 % of it),
     *  `dropPerHour` the measured SoC percent per hour over them, `lastSeen` the newest counted hour
     *  (epoch seconds), `few` 1 under six hours, `current` 1 for the face the newest record names.
     *  Everything the watch did in those hours counts too. `ok:` with an empty body when there's no
     *  heartbeat data; `notready:<msg>` when battery capture is disabled. */
    fun BatteryWatchfaces(watch: String, sinceEpoch: Long): String

    /** Header of the most recent captured analytics heartbeat (the GUI's Debug → Heartbeat page).
     *  [watch] selects a watch (empty = connected). Returns
     *  `ok:<watchTs>\t<rx>\t<size>\t<version>\t<buildId>\t<fw>\t<known>\t<metricCount>` — `watchTs`/`rx`
     *  are epoch seconds, `buildId` is the firmware's GNU build-id (hex; identifies the exact build and
     *  is NOT a git SHA), and `known` is 1 when `(size, version)` names a layout stoandl has verified
     *  (0 ⇒ the record was captured raw and no metrics can be decoded — see docs/heartbeat-metrics.md).
     *  `unknown:<label>` when that watch is not connected (its serial keys the store) or has no
     *  captured heartbeat; `notready:<msg>` when battery capture is disabled. */
    fun HeartbeatInfo(watch: String): String

    /** Every metric of the most recent captured analytics heartbeat, for the Debug → Heartbeat page.
     *  [watch] selects a watch (empty = connected). One tab-separated record per metric:
     *  `name\tvalue\ttext\traw` — `value` is already scale-divided (empty for string metrics), `text`
     *  is set only for string metrics, and `raw` is the undivided wire integer (empty for strings).
     *  Empty list when the watch has no heartbeat or its layout is unknown (see [HeartbeatInfo]);
     *  stoandl never emits guessed values for an unrecognized layout. */
    fun HeartbeatMetrics(watch: String): List<String>

    /** Structured details for the connected watch (the GUI's watch-details dialog). Returns
     *  `ok:name\tcode\tmodel\tplatform\ttransport\tfirmware\tserial\tbattery\tlastSync` — transport is
     *  the human label `Bluetooth LE`/`Bluetooth Classic`; code is the BLE-name suffix (empty if none);
     *  battery is the 0–100 level (empty if unknown); lastSync is a relative "x ago" of the last
     *  connection. `notready:` when no watch is connected. */
    fun WatchDetails(): String

    /** Rename a known watch. [query] selects it (exact-then-unique-substring of its display name, like
     *  [Connect]/[Repair]); [nickname] is the new name (must be non-empty) and takes precedence in the
     *  watch's display name immediately. Status-prefixed (`ok:`/`notfound:`/`error:`/`notready:`). */
    fun SetWatchNickname(query: String, nickname: String): String

    /** Request a fresh health/activity sync from the connected watch and re-project the export. Returns
     *  `ok:<msg>` once the request is fired (data streams back asynchronously), or `notready:<msg>`. */
    fun SyncHealth(): String

    /** The latest stored heart-rate reading — the most recent non-zero HR sample in the health DB, which
     *  fills from the watch on connect via `health.sync`. Status-prefixed: `ok:<bpm>\t<epochSec>`
     *  (epochSec = when the reading was taken), `none:` (no HR sample stored yet), or `notready:<msg>`.
     *  Not a live GATT stream — freshness follows the synced samples. */
    fun HeartRate(): String

    /** The watch's health *profile* (its own activity-tracking configuration, written to the watch's
     *  HealthParams BlobDB — distinct from the read-only data sync). Each entry is tab-separated
     *  `key \t value`; keys: `tracking`, `activity_insights`, `sleep_insights`, `hrm`, `hrm_interval`
     *  (`5min`/`10min`/`30min`/`1h`/`off`; setting `5min` needs a connected watch on firmware 4.39.0+, so its
     *  record carries a third field: the intervals [SetHealthProfile] accepts now, `|`-joined), `hrm_activity` (continuous HR during detected walks and runs),
     *  `spo2` (blood oxygen in the background, `on`/`off`) and `spo2_interval` (`10min`/`30min`/`1h`/`off`), each with
     *  the accepted values third and a fourth field: why the watch won't use them (`needs a Time 2`, `needs
     *  PebbleOS 4.42`), empty when it will (an older daemon sends no fourth field; read that as empty). The
     *  value is stored either way and reaches the watch once it can take it. `units` (`metric`/`imperial`; also the unit weather is sent in),
     *  `height_cm`, `weight_kg`, `age`, `birth_year` (setting either one sets both), `gender`
     *  (`female`/`male`/`other`), `resting_hr` (30 up to the elevated heart rate; [SetHealthProfile] refuses
     *  any other), `max_hr` (derived, read-only: 220 − age; [SetHealthProfile] refuses
     *  any other value), `hr_zones` (derived, read-only: `<z1>,<z2>,<z3>`, the bpm where the watch's Fat Burn,
     *  Endurance and Performance zones start, at 50/70/85 % of the heart rate reserve max_hr − resting_hr, so
     *  the age and `resting_hr` move them). Empty if libPebble isn't ready. */
    fun GetHealthProfile(): List<String>

    /** Set one [key] of the watch's health profile (see [GetHealthProfile] for keys) to [value] and
     *  sync it to the watch. Status-prefixed return (`ok:`/`error:`/`notready:`). */
    fun SetHealthProfile(key: String, value: String): String

    /** Health summary for the GUI Health screen over a period, computed from the synced health DB
     *  (works whether or not a watch is currently connected). [periodType] ∈ `day`|`week`|`month`;
     *  [offset] = how many periods back (0 = current; clamped ≥ 0) — `day`: today − offset days;
     *  `week`: the 7 days ending today − offset·7; `month`: the calendar month offset months back
     *  (current month is 1st → today). Returns `ok:` + 20 tab-separated fields:
     *  `stepsTotal, stepsAvgPerDay, stepsTypical, distanceKm, kcal, activeMin, sleepTotalMin,
     *  sleepDeepMin, sleepLightMin, sleepTypicalMin, sleepBedtime, sleepWakeup, hrAvg,
     *  hrResting, hrCurrent, hrMin, hrMax, hrAvailable(yes|no), daysWithData, lastSync`, or `notready:`.
     *  For `day` the step/sleep/HR fields are that day's; for `week`/`month` they are per-day averages
     *  (`stepsAvgPerDay`, `sleepTotalMin`/`Deep`/`Light` = avg per night) with `stepsTotal` the period
     *  sum; `stepsTypical`/`sleepTypicalMin` are the typical *daily* figures; `sleepBedtime`/`Wakeup`
     *  (epoch sec) and `hrCurrent` are populated only for `day` (0 otherwise — the GUI hides them).
     *  Pebble doesn't model REM (light = total − deep). There is no step-goal (dropped). */
    fun GetHealthSummary(periodType: String, offset: Int): String

    /** A health time-series for the GUI Health charts, for the period selected by [periodType]
     *  (`day`|`week`|`month`) + [offset] (periods back, 0 = current; clamped ≥ 0; see [GetHealthSummary]
     *  for the windows). [metric] is one of:
     *  - `steps` → `day`: 24 rows `hour(0–23)\tsteps`, the hourly step buckets for the day; `week`/`month`:
     *    one row per day `label\tsteps\ttypical` (typical = that weekday's typical daily total, empty if none).
     *  - `sleep` → `day`: that night's timeline, one row per interval `startFraction\twidthFraction\tisDeep`
     *    (0|1), fractions of an 18 h window (6 PM → noon); `week`/`month`: one row per night
     *    `label\ttotalMin\tdeepMin`.
     *  - `heart` → `day`: the **minute-level** samples `minuteOfDay\tbpm` (0–1439, only recorded minutes);
     *    `week`/`month`: one row per day `label\tavgBpm` (empty avg = no reading that day).
     *  - `activities` → any period: one row per workout (Walk/Run/OpenWorkout) that starts in it, oldest first,
     *    `start(epochSec)\tdurationMin\ttype\tsteps\tdistanceM\tkcal\tavgHr\tmaxHr\tz1\tz2\tz3` (z1–z3 =
     *    minutes in heart-rate zones 1–3; the five HR fields empty when the watch measured none during it).
     *  - `spo2` → `day`: the minutes with a blood oxygen reading, `minuteOfDay\tpct\tquality` (quality = the
     *    watch's HeartRateQuality code); `week`/`month`: one row per day `label\tavgPct\tminPct` (both empty
     *    = no reading that day). Only a Time 2 measures SpO2 (`spo2` in [GetHealthProfile]), and its minute records carry it on
     *    PebbleOS 4.38.0–4.38.1 and from 4.39.0 (4.38.2 went back to records without it).
     *  Unknown metric → empty list. */
    fun GetHealthSeries(metric: String, periodType: String, offset: Int): List<String>

    /** Start flashing a local firmware bundle (`.pbz` at absolute [path]) onto the connected watch.
     *  The flash runs asynchronously; returns `ok:` once kicked off (poll [FirmwareStatus]), or
     *  `error:`/`notready:`. */
    fun SideloadFirmware(path: String): String

    /** Current firmware-update state of the connected watch: `idle:`, `downloading:<asset>`,
     *  `waiting:`, `inprogress:<percent>`, `reboot:` (success — watch rebooting), `prf:<version>`
     *  (a downgrade on a dual-slot watch: rebooting into recovery, nothing flashed yet — the daemon
     *  flashes it once the watch reconnects there, so keep polling), `failed:<reason>`,
     *  `interrupted:<version>` (the watch disconnected before the install was done; it goes on by itself
     *  when the watch is back: `waiting:` again, `failed:` when it can't, or `idle:` for an automatic one that
     *  waits for its window), or `notready:` (no watch). Poll this after [SideloadFirmware]/[UpdateFirmware]. While idle it is
     *  `idle:available <version>` when the last check (cached, at most a few hours old) found newer
     *  firmware; it never checks online itself. */
    fun FirmwareStatus(): String

    /** Check the source matching the watch's generation (GitHub for Core devices, cohorts.rebble.io
     *  for classic) for firmware matching its board. Returns
     *  `ok:<board>\t<current>\t<latest>\t<asset>\t<yes|no>\t<source>\t<changelogUrl>\t<flags>` (the 7th field
     *  is the PebbleOS changelog page, for a GUI "What's new" link — a constant, present on both `ok:`
     *  branches; the 8th is comma-joined flags about the update, so far only `dropslanguages`: it removes the
     *  watch's built-in translations, so one not in English needs a language pack afterwards),
     *  `noasset:<board>\t<current>\t<source>`, or `disabled:`/`notready:`/`error:`. Requires
     *  the matching source enabled — `firmware.github` or `firmware.cohorts` (opt-in egress).
     *  The answer is cached for 3 h per source, board and running firmware (a failure for 1 min), and
     *  concurrent callers share one lookup; [CheckFirmwareForce] bypasses the cache. */
    fun CheckFirmware(): String

    /** [CheckFirmware], but asks the source afresh instead of answering from the cache (and refreshes
     *  the cache). For an explicit user refresh (`stoandl firmware check --refresh`, a GUI "Check now"),
     *  not for automatic checks. Same replies as [CheckFirmware]. */
    fun CheckFirmwareForce(): String

    /** Check the matching source and, if newer firmware is available for the watch's board, download
     *  and start flashing it. Returns `ok:<board>\t<current>\t<latest>\t<asset>` once started (poll
     *  [FirmwareStatus]), `uptodate:`/`noasset:`/`busy:`, or `disabled:`/`notready:`/`error:`. */
    fun UpdateFirmware(): String

    /** Install a local `.pbl` language pack (absolute [path]) onto the connected watch. The transfer
     *  runs asynchronously; returns `ok:` once kicked off (poll [LanguageStatus]), or
     *  `error:`/`notready:`. */
    fun SideloadLanguage(path: String): String

    /** List the catalog language packs available for the connected watch's board, system-locale
     *  first. Each entry is tab-separated: `id \t isoLocal \t displayName \t installed(yes|no) \t
     *  source(rebble|github|pebbleos) \t slot \t kind(translation|fonts)`; `pebbleos` rows are the published
     *  PebbleOS translations, merged in while `language.download` is on (the manifest is fetched at most every
     *  12 h, a failed fetch again after a minute and then less often, up to 10 s each); `slot` is the slot
     *  holding the row's locale (a translation, or a font pack stoandl added) on firmware that keeps several
     *  packs, else empty; `fonts` is an English font pack (`en_TW`, `en_SA`, …: characters, no translation).
     *  Empty list if no watch is connected or the catalog is empty. */
    fun ListLanguages(): List<String>

    /** Auto-pick a catalog pack for [query] (an ISO locale like `de_DE`/`de`, a language name, or a
     *  catalog id; blank = the daemon's system locale), download it and install it. Returns
     *  `ok:<displayName>` once kicked off (poll [LanguageStatus]), `notfound:`, `disabled:` (needs
     *  `language.download = true`, opt-in egress), `notready:`, `busy:`, or `error:`. On firmware that keeps
     *  several packs a font pack is added without switching the watch's language; on one-pack firmware it
     *  replaces the pack and becomes the language. */
    fun InstallLanguage(query: String): String

    /** [InstallLanguage] without switching: add the pack to a free slot and leave the watch's language as it
     *  is. The same returns, plus `unavailable:` on firmware that holds one pack. */
    fun AddLanguage(query: String): String

    /** Current language-pack install state of the connected watch: `idle:`, `downloading:<name>`,
     *  `installing:<percent>`, `done:<name>` (just finished, and the watch's language is that pack; a pack
     *  added without switching, a font pack or [AddLanguage], is `done:<name> added (…)`),
     *  `failed:<reason>` (also when the watch isn't on the pack afterwards), or `notready:`.
     *  Poll this after [SideloadLanguage]/[InstallLanguage]/[AddLanguage]. */
    fun LanguageStatus(): String

    /** The language packs on the connected watch, for firmware that keeps several (PebbleOS 4.42,
     *  `SupportsMultipleLanguagePacks`; an install adds one to a free slot of 4): `ok:` then one record per
     *  line, `slot \t locale \t name \t version \t active(yes|no) \t kind(translation|fonts|unreadable)`
     *  (none active: built-in English). `unavailable:` on firmware with one pack (an install replaces it),
     *  `busy:` while an install runs, `notready:`, `error:`. */
    fun LanguagePacks(): String

    /** Make [pack] (a pack on the watch by slot, locale or name, or `english` for the built-in language;
     *  the packs stay) the watch's language. `ok:<message>`, `notfound:`, `ambiguous:`, `failed:` (the
     *  watch refused), `unavailable:`, `busy:`, `notready:`, `error:`. */
    fun UseLanguage(pack: String): String

    /** Remove [pack] (slot, locale or name) from the watch, freeing its slot; removing the active pack
     *  switches the watch to English. Same returns as [UseLanguage]. */
    fun RemoveLanguage(pack: String): String

    /** Start capturing the connected watch's screen as a PNG, as the `screenshot` task: to the absolute
     *  [path], or with an empty one to a new `pebble-screenshot-<yyyyMMdd-HHmmss>.png` in the user's
     *  Pictures/Screenshots (XDG_PICTURES_DIR). Returns `ok:started`, `busy:<msg>`, `notready:<msg>` (no
     *  watch) or `error:<msg>` (a relative path). The task ends `ok:<path>\t<width>\t<height>`,
     *  `notready:<msg>` or `error:<msg>` (timeout, watch busy, or write failed). */
    fun TakeScreenshot(path: String): String

    /** Speech to text: `off:`, `ready:<backend>\t<detail>` (backend `command` or `http`) or
     *  `unavailable:<reason>` (no libspeex, the command not found, no URL). */
    fun VoiceStatus(): String

    /** Transcribe the audio file at the absolute [path] (a 16-bit WAV, or Ogg/Opus) with the configured
     *  backend, in `voice.language`. Blocks (up to a minute). Returns `ok:<ms>\t<text>`, `off:`,
     *  `unavailable:<reason>` or `error:<msg>`. With the http backend the audio leaves this machine. */
    fun Transcribe(path: String): String

    /** The speech-to-text models and text-to-speech voices stoandl can download and run, one record each:
     *  `id\tname\tprogram\tsizeMb\tstate\trecommended\tprogramInstalled\tnote\tkind`; state ∈ installed,
     *  available, `downloading:<percent>`, `failed:<message>`; recommended and programInstalled are true/false;
     *  kind ∈ stt, tts. Poll it while a download runs. */
    fun VoiceModels(): List<String>

    /** Download a model or voice from [VoiceModels] (one at a time). When it is in place, an STT model becomes
     *  `voice.local_model` and, unless a custom command or HTTP is set, `voice.backend` turns to `local`; a TTS
     *  voice becomes `tts.local_voice`, and `tts.backend` turns to `local` if it was off. `ok:`, `installed:`,
     *  `busy:` or `notfound:`. Downloads from huggingface.co (the user asked for it). */
    fun VoiceDownloadModel(id: String): String

    /** Stop the running download: `ok:` or `none:`. */
    fun VoiceCancelDownload(): String

    /** Delete a downloaded model: `ok:` or `notfound:`. */
    fun VoiceRemoveModel(id: String): String

    /** Text to speech: `off:`, `ready:<backend>\t<detail>` (backend `local`, `command` or `http`; detail the
     *  voice's name, `espeak-ng`, the command's program or the server URL) or `unavailable:<reason>`. */
    fun TtsStatus(): String

    /** Read [text] aloud on this device (not the watch) with the configured text to speech, through the first
     *  of pw-play, paplay and aplay installed; a new call stops the one before. Answers at once: the audio is
     *  made (seconds) and played in the background, and a synthesis that fails then is only logged. Returns
     *  `ok:speaking <n> characters`, `off:`, `unavailable:<reason>` (engine or player missing) or
     *  `error:no text`. With the http backend the text leaves this machine. */
    fun Speak(text: String): String

    /** Stop what [Speak] is reading: `ok:` or `none:`. */
    fun StopSpeaking(): String

    /** Start dumping the watch's firmware logs as text, as the `logs` task: to the absolute [path], or with
     *  an empty one to a new `pebble-logs-<yyyyMMdd-HHmmss>.txt` in the user's Documents/stoandl
     *  (XDG_DOCUMENTS_DIR). Returns `ok:started`, `busy:<msg>`, `notready:<msg>` or `error:<msg>`. The task
     *  (a handful of seconds) ends `ok:<path>`, `notready:<msg>` or `error:<msg>`. */
    fun GatherLogs(path: String): String

    /** Start fetching an existing coredump off the watch, as the `coredump` task: to the absolute [path], or
     *  with an empty one to a new `pebble-coredump-<yyyyMMdd-HHmmss>.bin` in Documents/stoandl. Returns
     *  `ok:started`, `busy:<msg>`, `notready:<msg>` or `error:<msg>`. The task ends `ok:<path>`, `none:<msg>`
     *  (no coredump on the watch), `notready:<msg>` or `error:<msg>`. */
    fun GetCoreDump(path: String): String

    /** The connected watch's metadata as a human-readable text block (model, firmware, board, serial,
     *  language, capabilities …). Returns `ok:<text>` or `notready:<msg>`. */
    fun WatchInfoText(): String

    /** Factory-reset the connected watch: wipe it back to out-of-box state (bonds, apps, settings) and
     *  reboot. Irreversible — the watch needs re-pairing afterwards. Fire-and-forget (no completion
     *  ack; the BLE link drops as the watch wipes). Returns `ok:<msg>`, `notready:<msg>` (no watch),
     *  or `error:<msg>`. The destructive confirmation is the CLI's job. */
    fun FactoryReset(): String

    /** Reboot the connected watch into its recovery (PRF) firmware — for un-bricking a bad normal
     *  firmware (reflash from PRF with `firmware`). Fire-and-forget (the link drops as the watch
     *  reboots). Returns `ok:<msg>`, `notready:<msg>`, or `error:<msg>`. */
    fun ResetIntoRecovery(): String

    /** Round-trip liveness check: send a PING to the watch and await the echoed cookie, exercising the
     *  full PPoG/protocol path (not just the BLE link state). Returns `ok:<msg with latency>`,
     *  `notready:<msg>` (no watch), or `error:<msg>` (timeout / cookie mismatch). */
    fun Ping(): String

    /** Ask the watch to capture a fresh core dump (a RAM snapshot for crash diagnosis). The watch
     *  reboots to write it to flash (the link drops like a reset); pull it afterwards with
     *  [GetCoreDump]. Fire-and-forget. Returns `ok:<msg>`, `notready:<msg>`, or `error:<msg>`. */
    fun ForceCoreDump(): String

    /** List the per-app notification store (apps lazy-tracked as they notify). Each entry is tab-separated:
     *  `name \t muteLabel \t color \t icon \t vibe \t lastNotifiedEpochSeconds \t appNamePlacement`
     *  (muteLabel is one of `never`/`always`/`weekdays`/`weekends` or `muted-until <instant>`; an unset
     *  style field is empty, as is an icon without a small version, which shows the app's own; appNamePlacement is the app's own `small`/`subtitle`/`header`/`off`, empty when it
     *  follows `notification.app_name`), then `\t images`: `off` when the app's pictures are off ([NotifSetImages]),
     *  empty when it follows `notification.images`. Empty until an app notifies while per-app notifications are on. */
    fun NotifList(): List<String>

    /** Set the mute state for the app matching [query] (substring of name/package). [spec] is
     *  `always`/`never`/`weekdays`/`weekends` or a duration (`30m`/`1h`/`2d`) for a temporary mute.
     *  Status-prefixed return (`ok:`/`notfound:`/`ambiguous:`/`error:`). */
    fun NotifSetMute(query: String, spec: String): String

    /** Mute every app's notifications for a while, apart from (and without touching) the per-app mutes:
     *  [spec] is a duration (`30m`/`1h`/`2d`), `today` (until the next local midnight) or `never` (resume
     *  now). Persisted across restarts; an allow filter still gets through. Returns `ok:<msg>` or `error:<msg>`
     *  (`always`/`weekdays`/`weekends` are per-app states: the indefinite form is `notification.forward`). */
    fun NotifSetMuteAll(spec: String): String

    /** Whether [NotifSetMuteAll] has notifications muted: `muted:<epoch seconds it ends>` or `none:`. */
    fun NotifMuteAllStatus(): String

    /** The chats muted from the wrist ("Mute <chat>", an hour), the one that ends first on top: each
     *  `key \t app \t chat \t until (epoch seconds)`. Kept across restarts; an ended one is gone. */
    fun ListChatMutes(): List<String>

    /** Lift the mute of the chat with [key] (from [ListChatMutes]) or, when only one muted chat has it, that name. `ok:` / `error:`. */
    fun UnmuteChat(key: String): String

    /** Set per-app notification styling for the app matching [query], applied host-side to its
     *  outgoing notifications: [color] (a TimelineColor name), [icon] (a TimelineIcon enum name the watch
     *  has a small version of), and [vibe] (a built-in or custom vibration's name, see [NotifStyleChoices], or
     *  a CSV of on/off ms). For each value: empty = leave unchanged; `default` = reset. An unknown name, or an
     *  icon without a small version, is refused (`error:`) and nothing changes. Status-prefixed return. */
    fun NotifSetStyle(query: String, color: String, icon: String, vibe: String): String

    /** What a per-app style picker offers, one record per choice: `vibe \t value \t label \t ms,ms,… \t
     *  builtin|custom` (every built-in vibration, then the custom ones from [NotifSetVibePattern]) or
     *  `icon \t value \t label` (a curated set; [NotifSetStyle] takes any TimelineIcon with a small
     *  version). `value` is what [NotifSetStyle] takes and [NotifList] reports. */
    fun NotifStyleChoices(): List<String>

    /** Add or replace the custom vibration [name] with [pattern], a CSV of on/off ms (at most 64 segments,
     *  10 s in total); an empty [pattern] removes it. Stored in libpebble3's pattern table, so it is offered
     *  by [NotifStyleChoices], taken by [NotifSetStyle] and by `calendar.reminder_vibe`. A name that is a
     *  built-in, a CSV or `default`/`none`/`clear` is refused. Status-prefixed return
     *  (`ok:`/`notfound:`/`error:`). */
    fun NotifSetVibePattern(name: String, pattern: String): String

    /** Buzz the connected watch with [spec] (a vibration name, a CSV of on/off ms, or `default` for the
     *  watch's own) as a short "Vibration test" notification, outside the notification pipeline, so no
     *  mute, filter or forwarding switch applies. Status-prefixed return: `notready:` with no watch,
     *  `error:` for an unknown name or a firmware without custom vibrations (before 4.9.97). */
    fun NotifVibeTest(spec: String): String

    /** Set where the app matching [query] shows its name on the watch, overriding `notification.app_name`
     *  for it: [placement] `small` (a small line under the title), `subtitle` (the large bold subtitle,
     *  when the source has none), `header` (a small line above the title, the banner on a Pebble Time 2 from
     *  PebbleOS 4.48) or `off`; `default` (or empty) drops the override. Applies while per-app
     *  notifications are on. Status-prefixed return (`ok:`/`notfound:`/`ambiguous:`/`error:`). */
    fun NotifSetAppName(query: String, placement: String): String

    /** Turn pictures off for the app matching [query] while `notification.images` stays on: [mode] `off`, or
     *  `on`/`default` to follow `notification.images` again (libpebble3's per-app `sendImages`). Applies while
     *  per-app notifications are on. Status-prefixed return (`ok:`/`notfound:`/`ambiguous:`/`error:`). */
    fun NotifSetImages(query: String, mode: String): String

    /** List the global notification filters (a host-side allow/block list applied at the send choke
     *  point, independent of per-app mute). Each entry is tab-separated `pattern \t action` where action
     *  is `allow` or `block`. An `allow` filter is a whitelist (bypasses block filters, the master
     *  forwarding switch and per-app mute); a `block` filter drops matching notifications. */
    fun NotifListFilters(): List<String>

    /** Add (or replace, by exact [pattern]) a notification filter. [pattern] is a Java regex (inline
     *  flags like `(?i)` work), matched against the notification's app name, title and body. [action] is
     *  `allow` or `block` (anything else is treated as `block`). Status-prefixed return (`ok:`/`error:`
     *  for an empty/uncompilable pattern). Takes effect immediately (live). */
    fun NotifAddFilter(pattern: String, action: String): String

    /** Remove every filter with this exact [pattern]. Status-prefixed return (`ok:`/`notfound:`). */
    fun NotifRemoveFilter(pattern: String): String

    /** The favourites of the watch's Send Text app (`chat.enabled`), in the watch's order: `id \t name \t number`.
     *  libpebble3 keeps them and syncs them to the watch; they can be edited while chat is off. */
    fun ListChatFavourites(): List<String>

    /** Add a Send Text favourite at the end. An empty [name] uses the [number]; a [number] needs a digit and only
     *  digits, a leading `+` and ` -()./`. Returns once the list shows it: `ok:`, `error:` or `notready:`. */
    fun AddChatFavourite(name: String, number: String): String

    /** Remove the Send Text favourite [id] (from [ListChatFavourites]): `ok:`, `notfound:` or `notready:`. */
    fun RemoveChatFavourite(id: String): String

    /** Move the Send Text favourite [id] to [position] (0 = first, clamped to the list): `ok:`, `notfound:` or
     *  `notready:`. */
    fun MoveChatFavourite(id: String, position: Int): String

    /** Whether the watch's Send Text app can send: `ready:` (a modem with ModemManager's Messaging interface is
     *  enabled), `unsupported:<why>` (none: the app is gone from the watch), `needs-permission:<why>` (polkit refused
     *  a message; until the modem changes), `off:` (`chat.enabled` is off, as the daemon started) or `notready:`. */
    fun ChatStatus(): String

    /** Send [text] to [number] as an SMS now, as the watch's app would (up to 60 s): `ok:Sent`, `error:<msg>`, or
     *  `notready:<why>` unless [ChatStatus] is `ready:`. */
    fun SendChat(number: String, text: String): String

    /** Start the developer connection: a LAN WebSocket server (port 9000) that bridges the Pebble SDK
     *  (`pebble install --phone <ip>`) / CloudPebble to the connected watch over BLE for installing and
     *  live-debugging apps. The server binds all interfaces with no auth, so it's started on demand.
     *  libpebble3 keeps it across the watch's reconnects until [StopDevConnection] (in memory: a daemon
     *  start needs `developer.autostart` or a new start); starting it while it runs changes nothing.
     *  Returns `ok:9000` (server port) once the server listens, `notready:<msg>` (no watch), or
     *  `error:<msg>` (e.g. port 9000 taken; [DevConnectionStatus] keeps saying so until the next start or
     *  stop, and the server doesn't come back on the watch's next link). */
    fun StartDevConnection(): String

    /** Stop the developer connection server. Returns `ok:`, `notready:<msg>`, or `error:<msg>`. */
    fun StopDevConnection(): String

    /** Whether the developer connection server is running. Returns `ok:active`, `ok:inactive`,
     *  `error:<msg>` (not running because its last start failed, e.g. port 9000 taken) or
     *  `notready:<msg>`. */
    fun DevConnectionStatus(): String

    /** Installed/enabled extensions, one tab-separated row each: `name \t installed|missing \t
     *  enabled|disabled \t running|stopped \t config \t description \t author \t version \t lastStderr`,
     *  where config ∈ {none, schema} (`schema` = the manifest declares a `configSchema`), description is
     *  the manifest's one-line summary, author/version are the manifest's `author`/`version` (all empty
     *  if not declared), and lastStderr is the child's last non-blank stderr line since the daemon started
     *  it (kept across its restarts and a quarantine, empty once it is stopped). */
    fun ExtList(): List<String>

    /** Install an extension from an archive (.tar.gz/.tgz/.tar/.zip) into `<configDir>/ext/<name>/`:
     *  extracts it, sideloads a bundled `.pbw` if present, enables it, and hotplug-starts it.
     *  Status-prefixed return. */
    fun ExtInstall(path: String): String

    /** Stop [name], remove it from `extensions.enabled`, and delete its files. If [keepConfig] is true
     *  and the extension has a `config` file, that file is kept (so a later reinstall restores its
     *  settings); everything else is removed. The CLI prompts for this. Status-prefixed. */
    fun ExtUninstall(name: String, keepConfig: Boolean): String

    /** Enable [name] (add to `extensions.enabled`) and hotplug-start it. Status-prefixed. */
    fun ExtEnable(name: String): String

    /** Disable [name] (remove from `extensions.enabled`) and stop it; files are kept. Status-prefixed. */
    fun ExtDisable(name: String): String

    /** Restart [name]'s process. Status-prefixed. */
    fun ExtRestart(name: String): String

    /** The effective settings of extension [name] as a JSON object of string values: manifest defaults
     *  overlaid by its `<configDir>/ext/<name>/config` file, for the GUI's native config form. Secret
     *  fields read `""`; the reserved `_secrets` key lists the stored ones. `ok:<json>` or `notfound:`. */
    fun ExtGetConfig(name: String): String

    /** Merge [payloadJson] (a JSON object of key→value) into extension [name]'s `config` file — an
     *  atomic write that preserves comments and unchanged keys — then restart it if running. Secret
     *  fields go to the secret store: `""` = unchanged, `null` = remove. Status-prefixed
     *  (`ok:`/`notfound:`/`error:`). */
    fun ExtSetConfig(name: String, payloadJson: String): String

    /** The typed config schema of extension [name] (its manifest `configSchema`) as a JSON array, for
     *  the GUI's native config form. `ok:<json-array>` of `{key,type,label,secret?,required?,options?}`, `none:`
     *  (no schema declared), or `notfound:`. */
    fun ExtConfigSchema(name: String): String

    // --- Plugins and app permissions (`stoandl plugins`, `stoandl perms`) ---------------------------

    /** Installed plugins while `plugins.enabled` is on (empty while off), one record each:
     *  `uuid\tkind\tname\tdescription\tsources\tactions\tpreferredFor`. kind ∈ {builtin, pbw, extension}; sources
     *  are `category/item`, comma-separated; actions are names, comma-separated; preferredFor the sources this
     *  plugin is chosen for (`plugins.preferred`), comma-separated. Re-read on [PluginsChanged], which a change of
     *  either fires. */
    fun PluginList(): List<String>

    /** One reading of the source `category/item`, preferably from [plugin] (a uuid; empty = any plugin that
     *  serves it): `ok:<envelope JSON>`, `off:`, `notfound:`, `notready:` or `error:`. Blocks up to 15 s. Acts
     *  for the user, so the callers' permission checks don't apply (logged). */
    fun PluginRead(category: String, item: String, plugin: String): String

    /** Invoke [action] of [plugin] (uuid or name) with [argsJson] (a JSON object, or empty): `ok:<text>`,
     *  `failed:<code> <message>`, `off:`, `notfound:` or `error:`. Blocks. Acts for the user. */
    fun PluginInvoke(plugin: String, action: String, argsJson: String): String

    /** The permissions [app] (name or uuid) asked for or was given:
     *  `key\tstatus\tkind\tlabel\tlastUsedMs\treason\trequired`.
     *  status is the effective one: granted / denied (decided), auto (undecided, allowed by the policy), waiting
     *  (undecided, must ask) or blocked (refused regardless); kind ∈ {read, write, exfiltrating, dangerous}
     *  (dangerous is asked even under the Never policy). reason is the app's own (one line, may be empty);
     *  required ∈ {required, optional, ""}, "" when the app doesn't say (not the same as optional). */
    fun PermList(app: String): List<String>

    /** Requests waiting for an answer, from every installed app:
     *  `appUuid\tappName\tkey\tlabel\trequestedAtMs\trunning\tseen\treason\trequired` (running, seen ∈
     *  {true, false}; only running apps' unseen requests are prompted, and a prompt outlives its app by up to
     *  5 min; seen = put off with `later`; reason and required as in [PermList]). Re-read on
     *  [PermissionRequestsChanged]. */
    fun PermPending(): List<String>

    /** Answer [key] for [app] (name or uuid): [decision] ∈ {allow, deny, reset, later}; `later` stops asking
     *  about a waiting request without deciding it (empty [key] = all of the app's). `ok:`, `notfound:`,
     *  `ambiguous:` or `error:`. */
    fun PermSet(app: String, key: String, decision: String): String

    /** What each app sent and received over the last [days] days (today included; 1..30, clamped), one record per
     *  app and permission, the heaviest app first:
     *  `appUuid\tappName\tpermission\tdeclared\trequests\tsentBytes\treceivedBytes\tmobileBytes`. permission is
     *  the key the traffic fell under (`Internet/<domain>` with the real domain, `LocalNetwork`, or
     *  `GlobalInternet` for a legacy app); declared ∈ {true, false} (the app's manifest names it); mobileBytes is
     *  the part sent or received over a cellular connection. Counts app traffic only (PKJS, plugins, stoandl's PKJS
     *  weather intercepts), recorded with plugins on or off. */
    fun AppDataUsage(days: Int): List<String>

    /** What apps had plugins do, newest first, only [app]'s (name or uuid; empty = every app's):
     *  `atMs\tappUuid\tappName\tpluginUuid\tpluginName\taction\targs\terror`. args is the JSON arguments
     *  (Watch Settings' only, cut at 1000 characters; empty for others); error is empty when it succeeded. An app
     *  that matches nothing or several gives no records. */
    fun PluginActionLog(app: String): List<String>

    /** Per-feature sync/bridge status for the GUI Settings pages: one tab-separated
     *  `service\tenabled\tavailable\tlastSync\tkey` for {notifications, weather, calendar, music, health,
     *  dnd}, reflecting live runtime state. `available` is false for weather/calendar when no source is
     *  configured; `lastSync` is `live`/`off`/`no source` (and the dnd mode); `key` (appended) is the
     *  `stoandl.conf` key that switches the service, a [GetConfigSchema] row. */
    fun GetSyncStatus(): List<String>

    /** Current now-playing state from the desktop MPRIS bridge, for the GUI Sync screen's Music row.
     *  Returns `ok:<playing|paused>\t<player>\t<track>` (track = `Title — Artist`, may be empty),
     *  `none:` (music control on but nothing playing / no player), or `notready:` (music control off). */
    fun MusicStatus(): String

    /** Turn a sync service on/off: an alias for [SetConfig] of the service's `key` from [GetSyncStatus]
     *  ([service] ∈ {notifications, weather, calendar, music, health}), applied live. dnd's key is four-way,
     *  so `SetSyncEnabled("dnd", …)` returns `error:use dnd.sync (off|to_watch|to_host|both)`.
     *  Status-prefixed return (`ok:<service> enabled|disabled`, `notfound:` for an unknown service). */
    fun SetSyncEnabled(service: String, enabled: Boolean): String

    /** Current values of the curated daemon-config keys the GUI Settings screen shows — one
     *  tab-separated `key\tvalue` each (see [GetConfigSchema] for the matching type/label/options),
     *  read off the live (reloaded-on-write) config store. */
    fun GetConfig(): List<String>

    /** Schema for the curated daemon-config keys, one tab-separated row each, in display order:
     *  `key\ttype\tlabel\toptions\tdesc\tgroup\tapply\tmin\tmax\tunit\tplaceholder\tpage\thelp\trequires\t
     *  default\tegress` — type `toggle`|`combo`|`text`|`int`|`list`|`secret`; `options` is a CSV for combos;
     *  `desc` is a one-sentence subtitle and `help` the longer text behind a help button (never repeating
     *  `desc`); `group` is the section title on GUI page `page` (a page's collapsed last section is titled
     *  `Advanced <page>`); `apply` is `live` or `restart`; `min`/`max`/`unit` are set for `int`, `placeholder`
     *  for `text`/`list`; `requires` is `key=value`/`key!=value` alternatives joined by `|` (values as
     *  [GetConfig] shows them) under which the row matters, empty = always; `default` is the value of an
     *  empty `stoandl.conf` (empty for a secret); `egress` names the hosts the key makes stoandl contact.
     *  Columns 6 onward were appended to the original five, so a client that reads columns positionally
     *  still works. Paired with [GetConfig]. */
    fun GetConfigSchema(): List<String>

    /** Set one curated daemon-config [key] to [value] (a toggle's `true`/`false`, a combo's option label,
     *  or the text/number/list value, per [GetConfigSchema]), persisted to `stoandl.conf`. The change is
     *  reloaded and the affected subsystem re-reconciled, so it takes effect live — except for the keys the
     *  schema marks `apply=restart`, which the daemon reads only at startup: their `ok:` ends in
     *  "(restart stoandl to apply)". `notfound:` for an unknown key, `error:` for an invalid value or a
     *  write failure. */
    fun SetConfig(key: String, value: String): String

    /** Restart the daemon through its service manager, e.g. to apply `apply=restart` keys. Under systemd it
     *  resets the unit's start limit and restarts it, a moment after replying `ok:restarting <unit>`; the
     *  name then drops and comes back. `busy:<why>` while a pairing window or a watch update is running;
     *  `error:<msg>` elsewhere (under OpenRC: `error:restart with rc-service stoandl restart`). */
    fun Restart(): String

    // --- Signals -----------------------------------------------------------------------------------
    // The daemon EMITS these (the first place it does — it otherwise only consumes signals). They are a
    // reactive layer ON TOP OF the poll methods, not a replacement: the daemon is not D-Bus-activated, so
    // a late/reconnecting client can miss a signal — clients re-sync via the matching method on connect
    // and keep a slow fallback poll. A signal is a nested DBusSignal subclass (dbus-java derives the
    // member name from the class and the interface from this @DBusInterfaceName); the daemon emits it via
    // `serviceConn.sendMessage(StoandlControl.X(STOANDL_OBJECT_PATH, …))`.

    /** Poke emitted when the set / connection-state / battery / transport of known watches changes, or
     *  [LinkPause] or [FindWatchRinging] does. Carries no payload — the client re-calls [ListWatches] (the source of truth). */
    class WatchesChanged(path: String) : DBusSignal(path)

    /** Firmware-flash progress. [phase] is the status kind (`downloading`/`waiting`/`inprogress`/
     *  `reboot`/`prf`/`failed`/`interrupted`/`idle`/`notready` — same vocabulary as [FirmwareStatus]); [percent] is
     *  0–100 while `inprogress`, else `-1`; [detail] is the asset name / downgrade or interrupted version / failure
     *  reason (empty while inprogress).
     *  Emitted on every phase change and every percentage tick. */
    class FirmwareProgress(path: String, val phase: String, val percent: Int, val detail: String) :
        DBusSignal(path, phase, percent, detail)

    /** Poke emitted when the locker (installed apps/faces), the active watchface or a watchapp's launcher
     *  visibility changes — including changes made on the watch or by another client. Carries no payload — the
     *  client re-calls [ListApps]. */
    class LockerChanged(path: String) : DBusSignal(path)

    /** Poke emitted when a calendar sync adds or drops calendars — after a source is added/removed/edited
     *  (the sync runs ~5 s later, plus CalDAV-discovery network time) or a periodic re-read changes the
     *  set. Carries no payload — the client re-calls [ListCalendars] (and [ListCalendarSources]). Lets the
     *  GUI update exactly when the new calendars are ready instead of racing the async sync. */
    class CalendarsChanged(path: String) : DBusSignal(path)

    /** Poke emitted when the connected watch's prefs change — set here, by another client or on the wrist
     *  (a Quiet Time schedule added on the watch), and once the prefs sync after a connect. Carries no
     *  payload — the client re-calls [ListWatchPrefs]. */
    class WatchPrefsChanged(path: String) : DBusSignal(path)

    /** Language-pack install progress (the [FirmwareProgress] twin for `language install`/`sideload`).
     *  [phase] ∈ {downloading,installing,done,idle,failed,notready} (same vocabulary as [LanguageStatus]);
     *  [percent] is 0–100 while `installing`, else `-1`; [detail] is the language name / failure reason. */
    class LanguageProgress(path: String, val phase: String, val percent: Int, val detail: String) :
        DBusSignal(path, phase, percent, detail)

    /** Poke emitted when an extension's installed/enabled/running state changes — enable/disable/restart/
     *  install/uninstall (or a settings change that stops/starts it), incl. from the CLI or another
     *  client. Re-call [ExtList]. The coarse companion to [ExtensionStateChanged]. */
    class ExtensionsChanged(path: String) : DBusSignal(path)

    /** Poke: the set of plugins changed (plugins switched on/off, a plugin pbw installed or removed, an
     *  extension's plugin came or went), or a source's preferred plugin did (`plugins.preferred`). Re-call
     *  [PluginList]. */
    class PluginsChanged(path: String) : DBusSignal(path)

    /** Poke: the requests waiting for an answer (or whether they're put off or their app runs) changed.
     *  Re-call [PermPending]. */
    class PermissionRequestsChanged(path: String) : DBusSignal(path)

    /** Per-extension runtime state transition — the finer companion to [ExtensionsChanged] that surfaces
     *  UNSOLICITED changes the poll can't catch: [state] is `ready` (handshake done / running), `exited`
     *  (process ended unexpectedly, restarting after backoff), or `quarantined` (gave up after rapid
     *  failures — won't restart until `ExtRestart`). Lets the GUI show a crashed/quarantined extension. */
    // The property is `extensionName`, not `name`: a `val name` getter would clash with DBusSignal's
    // inherited getName(). The wire args are positional (extensionName, state → `ss`), so the property
    // name doesn't affect the signature.
    class ExtensionStateChanged(path: String, val extensionName: String, val state: String) :
        DBusSignal(path, extensionName, state)

    /** A `stoandl.conf` key the schema lists ([GetConfigSchema]) was written by [SetConfig], [SetSyncEnabled]
     *  or the daemon itself (a downloaded speech model). Re-call [GetConfig] (and [GetSyncStatus]). */
    // `configKey`, not `key`, for the same reason as `extensionName` above.
    class ConfigChanged(path: String, val configKey: String) : DBusSignal(path, configKey)

    /** Poke: [NotifSetMuteAll] muted every app or resumed. Not emitted when a mute ends by itself, which
     *  [NotifMuteAllStatus] says when it will. */
    class NotifMuteAllChanged(path: String) : DBusSignal(path)

    /** The watch task [taskKind] started or ended; [status] is what [TaskStatus] now returns for it
     *  (`running:<what>` on start, the result on the end). */
    // `taskKind`, not `kind`, to keep clear of DBusSignal's own members.
    class TaskChanged(path: String, val taskKind: String, val status: String) : DBusSignal(path, taskKind, status)
}
