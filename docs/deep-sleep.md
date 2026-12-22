# Phones that deep-sleep (keeping the watch link across suspend)

A Linux phone saves most of its battery by suspending whenever the screen is off (s2idle), waking
only for a push message, a call or an alarm — a few seconds awake, then asleep again. stoandl has a
few features for that kind of host. They are harmless on a desktop, and the ones that change how the
watch keeps its link (datalog pause, Quiet Time pause) are off unless you turn them on. The
reference device is a OnePlus 6 on postmarketOS with Plasma Mobile ("Mode B" below).

**Status:** partially verified on hardware: OnePlus 6, postmarketOS, BlueZ 5.87, Pebble Time 2
(2026-09-29, and a night in Mode A 2026-09-30/10-01).

- **Mode A:** verified that notifications reach the watch while the phone is awake, and that the sleep
  guard holds its delay lock (`systemd-inhibit --list` shows `stoandl`, mode `delay`). A notification
  that arrived *with* a push wake — posted while the link was still down from the suspend — was never
  delivered in that test. This is addressed (**implemented, to be tested**): such a notification now
  goes out once the watch reconnects, if that happens within `notification.catch_up_minutes` (default
  60) — see [Mode A](#without-the-host-work-mode-a) below.
- **Mode B:** not yet tested.

Everything else on this page is unit/harness-tested off-device only. Test plan:
[TESTING.md §5.32](../TESTING.md); the Quiet Time pause (**implemented, to be tested**) in §5.37.

postmarketOS and Alpine use musl. The SQLite driver bundled with stoandl is built for glibc, and
older builds crash-loop right after the first pairing. stoandl works around this automatically on
musl (verified on the OnePlus 6). See [README → Requirements](../README.md#requirements).

## Two ways a watch can live with a sleeping phone

- **Mode A — stock kernel.** Linux disconnects every Bluetooth link on each suspend
  (`hci_suspend_sync()`), and the watch reconnects after each wake. It works, but the watch shows
  "disconnected" most of the time, actions from the watch don't reach a sleeping phone, and every wake
  pays for a full reconnect.
- **Mode B — link kept across suspend.** The Bluetooth controller keeps the LE link while the SoC
  sleeps. The phone wakes only when the watch actually sends something, and notifications to the watch
  go out during the wakes the phone has anyway (the push that carried the message). This needs kernel
  work on the host (see [Host prerequisites](#host-prerequisites-mode-b)); stoandl's part is below.

This page is about the LE link that BLE-native watches (Pebble Time 2, Pebble 2) use. Classic-era
watches (Pebble Time / Time Steel) connect over Bluetooth Classic instead
([configuration.md → Bluetooth Classic](configuration.md#bluetooth-classic)). For them, the wall-clock
scheduling works the same way, and the BR/EDR inquiry follows the same pairing-window rules as the BLE
scan. The sleep guard waits for their pending notification writes but not for the RFCOMM send queue.
Whether a Classic link survives a suspend (Mode B) is untested. All hardware testing so far used a BLE
watch.

## What stoandl does

| Feature | Key(s) | Default | What it does |
|---|---|---|---|
| Sleep guard | `power.sleep_guard`, `power.sleep_guard_max_ms` | on, 3000 ms | Holds a logind **delay** inhibitor. When the system is about to suspend, stoandl waits (at most `sleep_guard_max_ms`) until watch traffic in flight is done — typically the notification the push wake just produced — then lets it sleep. A delay lock never makes a suspend fail. Other watch data (timeline pins, weather, apps, settings) starts no new transfer once the suspend is announced: the guard waits only for the one already in flight, and the rest goes out on the next wake (a record that changed meanwhile goes out once, in its new version). Should a resume signal be missed, this stops after 60 s awake (one WARN `Host-suspending hint still set …`) instead of halting the sync. |
| Wall-clock scheduling | (automatic) | — | Weather, calendar and the daily firmware check count **real** time, not awake time, and run right after a resume when overdue — riding on a wake the phone has anyway. Never an RTC alarm. |
| Location only for the answer | (automatic) | — | A GeoClue client (and with it the GPS, Wi-Fi scans and GeoClue's network re-queries, which keep waking the phone) runs only until a request is answered; only a watchapp's `watchPosition` ticks at most a minute apart keep it between ticks. The wait for a fix counts wall-clock time too, and weather reuses any fix up to 45 min old, a watchapp's included. See [configuration.md → GPS current location](configuration.md#gps-current-location). |
| No reconnect busywork | (automatic) | — | After a reconnect, weather is only refetched if older than `weather.interval`, health data only re-requested after 15 min. |
| Hourly time check | (automatic, libpebble3) | — | While a watch is connected, libpebble3 asks for the watch's clock once an hour (a `GetTime`, then a `SetUTC` only on ≥ 2 s drift or a changed zone): two small messages per awake hour on a monotonic timer, so it never wakes a suspended phone. |
| No idle HTTP connections | (automatic) | — | HTTP keep-alive is off (`jdk.httpclient.keepalive.timeout=0`; an explicit `-D` wins): a connection closes right after its last answer, while the phone is awake. A pooled one would only wait for the server's idle close (12 s to 5 min), whose FIN wakes the sleeping phone; watchapp XHRs did that ~40 times a day on LTE. The cost: every sequential request (a watchapp's geocode then forecast, a firmware check, the config-page proxy's assets) pays its own TCP+TLS handshake, as only requests running at once on an HTTP/2 host share a connection; those handshakes happen while the phone is awake anyway. A watchapp session's HTTP client also closes with the session. Open: the daemon's own clients (firmware, voice-model downloads, plugin OAuth, the config-page proxy) live as long as the daemon once first used, and each keeps a JDK selector thread that wakes every 3 s while the phone is awake (monotonic, so never from suspend); short-lived clients or a longer `jdk.internal.httpclient.selectorTimeout` would end that. libpebble3's shared client (plugin fetches, watchapp WebSockets, firmware and locker downloads) is on Ktor CIO, which keeps no such thread; an open WebSocket is the app's own connection and lasts as long as the app keeps it. |
| Notification catch-up | `notification.catch_up_minutes` | 60 min | A reconnecting watch also gets the notifications it hasn't received from that window — in Mode A the ones a push wake produced while the link was still down. Never older than the daemon's start or the watch's pairing; nothing the watch already has is re-sent. See [configuration.md → Missed notifications](configuration.md#missed-notifications-catch-up). |
| Discovery warning | (automatic) | — | A warning is logged if another app runs Bluetooth discovery while the display is off. stoandl's own discovery (BLE scan / BR/EDR inquiry) only runs in a pairing window; that is an explicit, 2-minute request, so it scans with the display off too (e.g. `stoandl watch pair` over ssh). It is stopped at every PrepareForSleep — before the suspend while the sleep guard holds its delay lock (`power.sleep_guard`) — and not restarted until the resume. So a phone that suspends with the display off only discovers while it is awake: keep it awake while pairing (screen on, or `systemd-inhibit --what=sleep sleep 150`); after a suspend inside the window `watch pair` says `Searching again — the phone slept …`. |
| Datalog pause | `power.pause_datalog_screen_off` | off | While the display is off, the watch holds back its datalog (health data and the battery heartbeat, every 15 min). Saves ~4 wakes/h in Mode B. The tradeoff: steps, heart rate and battery history arrive only when the screen is next on, and a health sync asked for with the screen off (`stoandl health sync` over ssh) gets nothing new while paused. Once data has been held 15 min, stoandl asks the watch for the backlog right after resuming its sends, as it would otherwise wait for its next enabled 5- or 15-minute tick. The 15 min run from the first pause since the watch last sent everything, so several short dark periods add up, and a request cut short by the next screen-off is made again at the following screen-on. Each screen-off costs one short message to the watch. |
| Quiet Time pause | `power.quiet_time_link_off` | off | No watch link during the watch's **scheduled** Quiet Time once the display has been off for 10 min; back on when the window ends or the display comes on. Saves the idle link's cost at night (see [What an idle link costs](#what-an-idle-link-costs) and [Quiet Time pause](#quiet-time-pause)). |

Every key in this table is also in the GUI (Settings → Connection & power: *Phone battery* and, for the
sleep guard, its Advanced section; Settings → Notifications for the catch-up) and in `stoandl daemon set
<key> <value>`, which validates the value first. `power.sleep_guard` and `power.sleep_guard_max_ms` take
effect only after a daemon restart (*Restart now* in the GUI, `stoandl daemon restart`); the others apply at
once (the catch-up window from the next connection).

While the phone is awake and nothing changes, stoandl doesn't poll: the display state (DRM DPMS) is one
shared flow, sampled only while the datalog pause or the Quiet Time pause follows it, and it emits every
sample without replay, so a follower re-syncs on the first sample after a resume. The D-Bus listeners wait
for their connection to end instead of polling it. The phone's network type, which libpebble3 follows for the
whole run (it tags each watchapp and plugin request's data usage), is read from NetworkManager once and again
only on its `PropertiesChanged`, a change of owner or a resume, never on a timer; the battery level and the cell
generation are polled once a minute only while a plugin subscriber reads `phone/phone_state`.

Log lines to look for (`/tmp/stoandl.log`): `Sleep guard on`, `PrepareForSleep: held the suspend …`,
`Notification catch-up: sending N unsent notification(s) created after …` (only when a reconnect has
something to catch up on; the time is UTC), `connected and services resolved (N ms after connect())`
(how long a reconnect took), `Watch datalog sends paused/resumed`, `Quiet Time: watch connection paused
until …` / `… back on (…)`. With `STOANDL_LOG=DEBUG` every suspend/resume is logged.

### What an idle link costs

A BLE connection stays alive only through a short radio exchange at a fixed interval, the *connection
event*, even when nobody has anything to send. The central (the phone) opens every event by
transmitting and waits for a reply. The watch may skip events when it has nothing to send (*peripheral
latency*); the phone may not, because it can't know which events the watch will skip. So latency saves
power on the watch only, and the phone's cost follows the **interval**:

| Link | Phone events per second | Watch events per second |
|---|---|---|
| 15 ms, latency 0 (the watch's fast set) | 67 | 67 |
| 30–45 ms, latency 3 (a Core watch's idle set up to PebbleOS 4.38) | 22–33 | 6–8 |
| 30–45 ms, latency 30 (4.39 to 4.43) | 22–33 | about 1 |
| 45–60 ms, latency 4 (from 4.44) | 17–22 | 3–4 |

Notifications and requests only come on top. On the OnePlus 6 a night in Mode B with the watch connected
and no messages drew up to 8.3 mA more than a night in Mode A. That is an upper bound for the link: other
things changed between the two nights too. The watch chooses the interval (below), so the one handle
stoandl has is no link when nobody needs one ([Quiet Time pause](#quiet-time-pause)).

### Connection parameters: the watch chooses them

The Pebble Pairing Service has a Connection Parameters characteristic (`00000005-328e-…`) through which
a phone can take the link parameters over. Core watches (Pebble Time 2, Pebble 2 Duo, Round 2: PebbleOS
on NimBLE) don't offer it, so the phone can't choose them; a PebbleOS change to add it was not accepted.
The firmware still has the code behind the characteristic; only its GATT entry is missing. stoandl logs
this once per run at DEBUG (`watch has no PPS Connection Parameters characteristic …`).

**Without the characteristic the watch manages its own parameters** (PebbleOS `gap_le_connect_params.c`,
from 4.48 `subsys/bluetooth/responsiveness.c`), and Linux accepts every valid request from it unless its limit
below is in the way:

| Watch state | Interval | Peripheral latency | Supervision |
|---|---|---|---|
| idle, from PebbleOS 4.44 | 45–60 ms | 4 | 6 s |
| idle, 4.39 to 4.43 | 30–45 ms | 30 | 6 s |
| idle, up to 4.38 | 30–45 ms | 3 | 6 s |
| busy: GATT discovery after a connect (up to 30 s, then 10 s), PPoG and app/firmware transfers | 15 ms | 0 | 6 s |

The watch asks for the idle set again 2 s after the last busy phase ends, retries a refused request up to
three times, and re-checks after every update. So the link should run at 15 ms for the first ~10–40 s after
a connect and after each transfer, and at the idle set otherwise. BlueZ's `/etc/bluetooth/main.conf [LE]`
(`MinConnectionInterval`, `MaxConnectionInterval`, `ConnectionLatency`, `ConnectionSupervisionTimeout`)
sets the parameters a connection *starts* with, which the watch replaces within seconds;
`MaxConnectionInterval` can also be the limit for what the watch may ask for (next paragraphs). The section
still gives a better start: `ConnectionSupervisionTimeout=600` (6 s) instead of 420 ms. (These are the
firmware's sets; a btmon capture on the OnePlus 6 hasn't confirmed them on the wire yet.)

On a watch that has the characteristic (older Pebbles over LE), upstream libpebble3 tells it "the phone
manages the parameters" and never changes them, so the link keeps whatever it had at connect — often the
watch's 15 ms bulk-transfer set (about 67 radio events per second, forever). stoandl doesn't: it writes
nothing, and the watch keeps managing with its own sets, as above.

**The interval limit, and the LL trap.** The kernel rejects an LL "remote connection parameter request"
whose maximum interval exceeds the maximum the connection was *created* with. That is the device's last
accepted parameters, which bluetoothd persists (`/var/lib/bluetooth/<adapter>/<watch>/info`,
`[ConnectionParameters]`), else the adapter's `MaxConnectionInterval`, 50 ms unless `main.conf` says
otherwise. The kernel patch "K5" (in the OnePlus 6 kernel since r9, `r9-0018`) takes the larger of the two
instead. A rejected watch asks three times, gives up, and the link stays at 15 ms / latency 0. Two ways to
get there:

- **PebbleOS 4.44 and later, with the default limit.** The watch asks for up to 60 ms (fw `174564059`),
  above the default 50 ms, so the request can fail on every connection, **also with K5**. Set the limit to
  60 ms (the unit is 1.25 ms):

  ```ini
  # /etc/bluetooth/main.conf
  [LE]
  MaxConnectionInterval=48
  ```

  Restart bluetoothd (`systemctl restart bluetooth`) and let the watch reconnect. With K5 that is all.
  Without it the stored `[ConnectionParameters]` group must go too (next item), as it takes precedence.
- **A stored fast connection, without K5.** If a connection ever ends right after the watch's own 15 ms
  request, every later connection starts at 15 ms with 15 ms as its limit, and any idle request is rejected.
  Stop bluetoothd, remove the `[ConnectionParameters]` group from that file, and start it again; or carry K5.

The watch reports it: on 4.48, `ble_conn_slave_lat0_time_ms` about equal to `connectivity_connected_time_ms`
and `ble_conn_param_update_count` at 0 in `stoandl watch battery heartbeat`, hour after hour, mean the link
never relaxed. (On 4.44 to 4.47 the interval times read 0 then, because those releases start counting at the
first update.) A Time 2 on 4.48.3 with an OnePlus 6 (K5, no `MaxConnectionInterval`) showed this in all of its
147 hourly records. That the 50 ms limit is the cause is inferred from both sources, and neither a btmon capture
nor the setting has been tried yet ([TESTING.md §5.78f](../TESTING.md)).

What it costs the watch, estimated: PebbleOS measured 5.77 µC per connection event it listens to on a Round 2,
the same chip as the Time 2's. 67 events a second are then about 0.39 mA against 0.02 mA at 60 ms / latency 4,
or 4–5 % of a Time 2's battery a day. The phone saves about 50 radio events a second.

### Quiet Time pause

`power.quiet_time_link_off = true` (GUI: Connection & power → *Disconnect during Quiet Time*) keeps
the watch disconnected during the watch's own **scheduled** Quiet Time: the schedules you set on the watch or
with `stoandl settings`. stoandl reads them from the synced watch settings and applies the rule of the watch's
firmware (the connected watch's, else the last connected one's). On PebbleOS 4.42 and later (once the watch has
synced one of its five schedules, `qtSchedule0` to `qtSchedule4`; until then the weekday and weekend keys it
mirrors from the first two) any schedule that is on counts, and a period past midnight belongs to the day it starts: a Wednesday
22:00–07:00 schedule pauses the link from Wednesday 22:00 to Thursday 07:00. A schedule the watch carried over
from its old weekday or weekend hours keeps the older rule until its days change. Before 4.42 there are only
the weekday and weekend windows, also with schedules stored (set ahead of an update, or synced from a newer
watch), and the day's own schedule decides (Saturday and Sunday the weekend one); a
window whose end is before its start runs overnight. Manual and calendar Quiet Time don't pause the link.

The link is paused while all of these hold, and comes back as soon as one doesn't:

- the window is active and the display has been off for 10 minutes (a display that is off when stoandl
  starts, or when the option is switched on, counts, so a restart inside the window stays paused);
- calls can't interrupt Quiet Time. With *Quiet Time interruptions* set to phone calls the watch would
  buzz for a call, so the link stays on (logged once per window);
- no pairing window, firmware or language update or call is running.

A watch task (screenshot, logs, core dump) does not hold the pause off. On firmware before 4.43 a
disconnect in the middle of a core dump can leave the watch at 99% CPU until it restarts (PebbleOS
ea37b0f31), so take core dumps while the link is up.

The pause starts once pending watch traffic is delivered, a pin, weather, app or settings sync in progress included
(a suspend doesn't wait for those; the pause does, or it would hold their rest until the window ends). On a phone that sleeps through the window's
start or end, it starts or ends at the first wake after it, or at once when the display comes on. The
sleep guard lets the disconnect, and the reconnect after it, finish before a suspend. While paused there
is no standing `Device1.Connect()`, so the controller shouldn't scan for the watch either (to be
confirmed with btmon, [TESTING.md §5.37](../TESTING.md)).

What you lose while paused: calls and phone-side alarms don't reach the watch (the watch's own alarms
ring as usual); wrist actions (dismiss, reply, music, find phone) wait for the reconnect; health data,
weather and time sync arrive at the reconnect. Notifications posted during the pause reach the watch when
the link is back: paused time doesn't count towards `notification.catch_up_minutes`, so the watch gets
everything since the pause began (and the usual window before it), as if it had stayed connected in Quiet
Time. The watch skips a vibration within 3 s of the previous one, so the morning burst buzzes about
once. Notifications from before a daemon restart are not caught up (the catch-up never reaches back past
the daemon's start).

The pause is held in memory only: the watch's connect goal is untouched, so turning the option off, or a
crash, never leaves a watch that won't reconnect. Log lines: `Quiet Time: watch connection paused until
07:00`, `Quiet Time: watch connection back on (display on)`, and libpebble3's `holding every watch
disconnected` / `connections released`.

A manual `stoandl watch disconnect` is a separate hold on the same mechanism: the link is off while either
holds it. Quiet Time ending doesn't reconnect a watch you disconnected by hand, and `stoandl watch connect`
inside the window takes effect when the pause ends ([features → Manual disconnect](features.md#manual-disconnect)).

## Host prerequisites (Mode B)

stoandl can't keep a link alive across suspend on its own. On the OnePlus 6 (SDM845, WCN3990) that
takes, besides the settings above:

- kernel: the Bluetooth UART's runtime PM in system sleep (upstream `qcom_geni_serial` force suspend),
  a UART RX wake interrupt in the device tree, `hci_qca` keeping links across suspend (opt-in module
  parameter `hci_uart.qca_keep_links_on_suspend`) and reporting IBS wake indications as wakeup events;
- powerdevil: treat a Bluetooth wake as a dark ("Network") wake, so the display stays off;
- BlueZ: `WakeAllowed` on the watch, which bluez allows for a bonded LE device only with the op6 build's
  op6-0003 patch. While suspended the controller scans only for devices flagged for remote wakeup, so without it
  a watch that drops out of range reconnects only during the phone's longer wakes (it took 10 min on
  2026-12-05). stoandl sets it on every fresh BLE connect when `qca_keep_links_on_suspend` is on
  (`power/WakeOnWatch.kt`; a refusal is one WARN per run) and leaves it alone in Mode A, where a flagged watch
  advertising right after the suspend's disconnect would wake the phone every time — **implemented, to be
  tested** ([TESTING.md §5.96](../TESTING.md));
- no Bluetooth settings page or other discovery session left open with the screen off.

### Switching between Mode A and Mode B

`qca_keep_links_on_suspend` is read-only at runtime (mode 0444), so switching modes means reloading
the Bluetooth driver. Some kernels fail to power Bluetooth on again after a reload (OnePlus 6 kernel
"r9": only a reboot brings it back), so prefer setting the parameter at boot (below). stoandl can keep
running across a reload. While no adapter is powered it pauses its connection attempts (INFO
`Bluetooth adapters: no adapter`, `stoandl watch list` says Bluetooth is off), and it reconnects on its
own once the controller is configured again. It doesn't touch the pairing: a failed connect never
deletes a bond. The first hardware test did lose a valid pairing here, through a check that has
since been removed — **implemented, to be tested** ([TESTING.md §5.32c, §5.32g](../TESTING.md)). Stopping
stoandl around the reload is optional; it only keeps those log lines out.

```sh
cat /sys/module/hci_uart/parameters/qca_keep_links_on_suspend   # current mode: Y or 1 = B, N or 0 = A
systemctl --user stop stoandl                                   # optional, see above
sudo rmmod hci_uart
sudo modprobe hci_uart qca_keep_links_on_suspend=1              # 0 for Mode A
sudo systemctl restart bootmac@bluetooth                        # postmarketOS only, see below
bluetoothctl show                                               # wait for its address and "Powered: yes"
systemctl --user start stoandl                                  # optional
```

On postmarketOS, `bootmac` sets the controller's public address only at boot. After a reload the
controller stays unconfigured (no public address) and unusable until you restart
`bootmac@bluetooth`. To pick a mode at boot, set the parameter in `/etc/modprobe.d/` (`options hci_uart
qca_keep_links_on_suspend=1`) or on the kernel command line (`hci_uart.qca_keep_links_on_suspend=1`);
neither has been tried yet.

## Without the host work (Mode A)

Without those, you're in Mode A. The settings here still help:

- Wall-clock scheduling keeps weather, calendar and the firmware check on time across suspends.
- The sleep guard holds a suspend until a notification that is already on its way to a connected watch
  has arrived. It doesn't hold a suspend for a reconnect.
- Expect the link to be up only on the longer wakes. One night on the OnePlus 6 (7 h, no messages):
  261 wakes, median 1.2 s awake (90th percentile 2.0 s); 28 suspend drops, but only 23 full sessions
  (a reconnect that got as far as syncing), 23–75 min apart. The watch costs about 7 mA overnight
  (31.5 mA against about 24.4 mA with Bluetooth off).
- A notification that arrives with a push wake is posted while the link is still down from the
  suspend. stoandl sends it once the watch has reconnected (in the first test, the link was back about
  8 s after the wake; about 5 s of that was the connector noticing the link late, which is fixed —
  **implemented, to be tested**, [TESTING.md §5.32h](../TESTING.md) — the ~2.9 s from the wake to the
  reconnect attempt remain).
  The catch-up is bounded, so a long disconnect doesn't replay old notifications. If the phone suspends
  again before the reconnect completes, the notification goes out at the next connect, as long as that
  falls within the catch-up window (`notification.catch_up_minutes`, default 60, set to cover those
  gaps; 0 = off) — see
  [configuration.md → Missed notifications](configuration.md#missed-notifications-catch-up).
  **Implemented, to be tested** ([TESTING.md §5.32b](../TESTING.md)).
