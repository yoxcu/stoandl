# Battery insights

The official Pebble Core app has a "Battery" screen — a cloud WebView (`<host>/m/battery`) gated behind
a Firebase account and the Memfault analytics opt-in, rendering insights the backend computes from
uploaded telemetry. stoandl has no cloud, so it **reimplements the insights locally** from data the
watch already sends.

## Two sources

| | `heartbeat` (primary) | `gatt` (fallback) |
|---|---|---|
| Data | soc (centi-%), voltage (mV), firmware's own time-to-empty, measured charge signal | battery level (integer %) |
| Source | analytics native-heartbeat over DataLogging (hourly) | BLE GATT 0x180F battery level (on change) |
| Transport | BLE **and** Bluetooth Classic | BLE only |
| Disconnects | backfilled (flash-buffered on the watch, drains on reconnect) | gaps (real-time only) |
| Config | `battery.heartbeat` | `battery.history` |
| Store | `~/.config/stoandl/battery/heartbeat/<serial>.ndjson` | `~/.config/stoandl/battery/<watchKey>.ndjson` |

The heartbeat is the source of truth. The read layer (`BatteryHistory`/`BatteryInsights`) uses it
whenever it has decoded data for a watch and falls back to the GATT series otherwise — so there's one
unified surface, no double-counting. The GATT series is the guaranteed-to-work baseline (it uses an API
stoandl already reads and hardware-proved via `stoandl watch battery`) for when the heartbeat hasn't
arrived yet or its layout can't be decoded.

Everything is **local-only** — nothing is uploaded (the official app forwards the same heartbeat blob
to its cloud; stoandl decodes it on-device instead).

## How the heartbeat capture works (zero fork change)

PebbleOS emits one `native_heartbeat_record` per hour over the DataLogging Service (system tag 87,
all-zero UUID), unconditionally on shipping firmware — no account or analytics opt-in required.
libpebble3 already routes those items to `WebServices.uploadAnalyticsHeartbeat`, which stoandl owns
(`StoandlWebServices` in `PebbleIntegration.kt`). It used to be a no-op that dropped the blob; now it
hands it to `HeartbeatStore`.

### Wire format

`struct PBL_PACKED native_heartbeat_record` (little-endian ARM, copied raw to the DLS byte array), from
PebbleOS `subsys/analytics/analytics.c` (before 4.48.0 `native.c`): a 29 B header, then every metric of
`include/pbl/analytics/analytics.def` in declaration order. Which metrics a release emits —
and so every offset — changes between releases; `HeartbeatLayout.kt` holds the metric table and
derives the offsets for each released layout, and stoandl reads every field **by name** through it.
On current firmware (≥ 4.48.0) the record is **573 B / version 3 with 103 metrics**:

```
header (29 B):  version:u8 @0 (=3) | timestamp:u64 @1 | build_id:u8[20] @9
battery block:  soc_pct:u32 @102 (÷ scale:u16 @106 = 100  → percent)
                soc_pct_drop:u32 @108 (÷ scale @112 = 100)
                voltage:u32 @114 (÷ scale @118 = 1000  → volts)
                voltage_delta:i32 @120 (÷ scale @124 = 1000)
                tte_s:u32 @126 | charge_time_ms:u32 @130 | discharge_duration_ms:u32 @134
total sizeof = 573 B  (== one uploadAnalyticsHeartbeat payload)
```

The battery block is 7 of the 103 metrics. The richer views below read a further subset on demand
(`HeartbeatStore.decodeActivity`, re-read from the stored raw blob so it **backfills across existing
history**). Offsets on fw 4.20 through 4.44 (523, 527, 567 and 579 B layouts); from 4.45 (575 B) the
per-task cpu fields sit 4 B earlier and everything after them too, from 4.46 (569 B) everything
after them 10 B earlier (app @240, notification_received @292, bt_connected @505), and from 4.48
(573 B) everything behind `flash_spi_erase_bytes` 4 B later again (bt_connected @509):

```
subsystem on-time (TIMER, u32 ms):  backlight @138 | vibrator @146 | speaker @154 | hrm @174
                                    phone_call @314 | watchface @326
                                    bt_connected @515 (@519 in 527 B / v1)
intensity (u32 %):                  backlight @142 | vibrator_strength @150 | speaker_volume @162
cpu residency (SCALED %, ÷ scale @+4 = 100):  cpu_running @198
per-task cpu (SCALED %):            app @244 | worker @238 | kernel_main @226 | kernel_bg @232
                                    bt_host @250 | bt_controller @256 | bt_hci @262
event counts (u32):                 notification_received @302 | notification_received_dnd @306
                                    phone_call_incoming @310
```

The complete offset map for all metrics — every released layout, with notes on which are worth
decoding next — is in **[heartbeat-metrics.md](heartbeat-metrics.md)**.

### Decode guard (defensive)

The blob layout is firmware-release-specific: any added metric in `analytics.def` shifts every offset
**after it**, and the header version byte does **not** necessarily change. So `HeartbeatStore` decodes
only when the layout is trusted — `(size, version)` names a released layout in `HeartbeatLayouts`,
the on-wire scale fields equal the compile-time constants (100 / 1000), and the values are physically
plausible (soc 0–100 %, voltage 3.0–4.5 V). On any mismatch it **captures the raw blob** (base64) +
header (version, `build_id`, timestamp) instead of emitting a guessed value, and logs a warning. Every
record keeps its raw bytes, so the file is a lossless local capture — a new firmware layout is added
from PebbleOS source with `tools/hb_layouts_from_source.py`, or, without the source, recovered offline
from records already on disk with `tools/hb_relayout_probe.py`.

**Because the raw bytes are always kept, adding a layout is retroactive**: `readDecoded()` re-decodes
any row stored with `decoded=false`, and the activity views re-read every row's raw blob, so records
stranded by an unknown layout recover on the next read — no file rewrite or migration.

Known layouts — every release tag's `analytics.def`, walked to its record size (the full list is in
[heartbeat-metrics.md](heartbeat-metrics.md#layout-versioning--read-this-before-adding-offsets)). Records
are decoded from fw 4.10.0 on: 4.9.x firmware never actually packed the record, so its naturally aligned
records are kept raw only:

| size | version | first release | notes |
| ---- | ------- | ------------- | ----- |
| 507–515 B | 1 | 4.10.0 … 4.13.0 | two early layouts; the battery block sits at @94 and @102, so they decode only because every field is read by name |
| 523 B | 1 | 4.20.0 | 91 metrics |
| 527 B | 1 | 4.26.0 (PebbleOS `31e3ea8e1`, 2026-07-14) | inserted `ppog_reversed` @467 (92 metrics). Of the fields the views read, only `connectivity_connected_time_ms` moves: 515 → 519 |
| 523 B | 2 | 4.32.0 (PebbleOS `5ef38b9e9`, 2026-07-22) | removed `settings_power_mode` and bumped the version byte; back to 523 B with a different tail than 523 B / v1 |
| 567 B | 3 | 4.33.0 (through 4.38.4) | appended ten metrics (101); nothing the views read moved from 523 B / v2 |
| 579 B | 3 | 4.39.0 (through 4.44.4) | appended three metrics (104) without a version bump; nothing the views read moved |
| 575 B | 3 | 4.45.0 | removed `sifli_ipc_not_idle_count` (103) without a version bump; every view field from `task_cpu_kernel_main_pct` on moves 4 B earlier |
| 569 B | 3 | 4.46.0 (through 4.47.3) | also removed `task_cpu_pulse_pct` (102); every view field from `accel_*` on moves a further 6 B |
| **573 B** | **3** | **4.48.0** (through 4.48.3) | inserted `ram_used_ms` @413 (103) without a version bump; of the view fields only `connectivity_connected_time_ms` moves: 505 → 509 |

⚠️ **523 B/v1 and 523 B/v2 are the same size with different tail layouts** — which is exactly why
upstream bumped the version byte, and why `HeartbeatLayouts` is keyed on `(size, version)` rather than
size alone. Never decode one with the other's offsets.

### Unknown layouts still yield battery insights

A record whose `(size, version)` is not in the table is **not** discarded. The battery block sits near
the front of `analytics.def` (since 4.13 every metric has been added behind it) and is
*self-describing*: every scaled metric carries its `u16` scale immediately after the value. So
`decode()` reads an unknown layout at the newest known layout's battery offsets and lets it prove
itself there — both scale pairs must equal their compile-time constants (100/100, 1000/1000), soc and
voltage must be physically plausible, and `charge_ms + discharge_ms` must be ≈ the one-hour reporting
interval. Seven independent structural constraints holding at once is verification rather
than a guess; failing any one still refuses and captures the raw blob. The event is logged once per
unknown `(size, version)` at INFO.

`decodeActivity()` deliberately does **not** do this: its fields extend past the region that moves
(e.g. `connectivity_connected_time_ms`), so they cannot be validated in place. The power/activity view
therefore stays strict and simply goes quiet until the layout is added — run
`tools/hb_layouts_from_source.py` on the PebbleOS source and add the lines it prints (history
backfills itself). This is what kept the views dark on fw 4.33.0 through 4.38.2, again on fw
4.39.0 through 4.41.1, on fw 4.45.0 through 4.47.3, and on fw 4.48.0 through 4.48.3.

## CLI

```sh
stoandl watch battery                       # live level (unchanged)
stoandl watch battery insights [--watch N]  # summary: %, voltage, time-remaining, discharge, cycles
stoandl watch battery history [--since 24h] [--watch N]   # the sparkline series
stoandl watch battery activity [--since 24h] [--watch N]  # per-interval drop + notification counts
stoandl watch battery power [--since 24h] [--watch N]     # estimated battery-drain attribution (the "pie")
stoandl watch battery faces [--since 7d] [--watch N]      # measured drain per watchface (fw ≥ 4.39)
stoandl watch battery heartbeat [--watch serial] [--limit N] [--raw]   # decoded heartbeats (offline)
stoandl watch battery heartbeat --all [--watch serial]  # every metric of the newest record (offline)
```

`history`/`insights`/`activity`/`power`/`faces` are daemon-computed (the same data the GUI's Battery page reads
via `BatteryHistory`/`BatteryInsights`/`BatteryActivity`/`BatteryPower`/`BatteryWatchfaces`). `heartbeat` reads the NDJSON
files directly, so it works with no daemon — use it to confirm B decodes on real hardware. `--all` is
the same full-record view the GUI's **Debug → Heartbeat** page shows (via `HeartbeatInfo` /
`HeartbeatMetrics`).

## Derived charts (GUI Battery page)

Four views, three of them ones the official cloud screen showed, rebuilt locally from the fields above — all read-side, no
new capture, and they backfill from already-stored records:

- **Battery drain (bar).** Per-interval SoC drop — the firmware's own `soc_pct_drop`, or the
  consecutive-sample delta for the GATT fallback. `BatteryActivity`.
- **What drew power (pie).** A battery-drain attribution donut: System (always-on floor), Display
  (backlight), Vibration, Speaker, Heart rate, Bluetooth, CPU. Built in two steps: **(1)** each
  subsystem's active time is weighted by an estimated average current (`MA_*` in `HeartbeatStore`) to
  turn on-time into charge drawn (on-time × intensity for analog loads, CPU-active fraction × interval
  for compute; Bluetooth uses BT-stack CPU time, not idle-connected time); **(2)** each interval's own
  measured `soc_pct_drop` is split across its subsystems by that weight, so the slices sum to the
  window's real measured drain (`estDrainPct`, percent of battery) and `sharePct` is each one's share.
  A window with no measured discharge falls back to the unanchored charge model (`estDrainPct = 0`).
  Still an **estimate**, not metered energy: the record carries no per-subsystem mAh, and the currents
  are representative constants — see the power-model note below. Heartbeat source only. `BatteryPower`.

  > **Power model (tunable estimate).** The record carries only on-time / CPU-residency, never energy,
  > so `power()` weights each subsystem by a representative average current (`MA_BACKLIGHT`,
  > `MA_VIBRATION`, `MA_SPEAKER`, `MA_HRM`, `MA_BLE`, `MA_CPU` and `MA_SYSTEM` in `HeartbeatStore`).
  > Only the *ratios* between them shape the pie — the absolute magnitude is pinned by the measured
  > `soc_pct_drop` — and getting them wrong only re-skews shares. The **`System` floor** (`MA_SYSTEM`,
  > 1 mA × the whole interval, on every board) is load-bearing: without it the drain the record has no
  > metric for (MCU sleep, LCD retention, the idle BLE link, minute ticks, the accelerometer) has nowhere
  > to go and is misattributed to whichever load has the longest on-time (usually the HRM). The idle link
  > belongs here because the BT-stack CPU metrics are about 0 on a Time 2, so its `Bluetooth` slice is
  > absent.
  >
  > **What was measured (2026-12-22, one Time 2, one user, no reference meter).** 1138 discharging hours of
  > fw 4.38 to 4.48, each firmware generation fitted alone (the gauge and the idle link changed between
  > them). R² of the hourly drop with the other `MA_*` fixed, 0 = no better than a constant:
  >
  > | floor | 4.38–4.41 | 4.42–4.44 | 4.47.3 | 4.48.3 |
  > |---|---|---|---|---|
  > | 0.13 mA | -1.38 | -2.12 | 0.02 | -0.06 |
  > | 0.5 mA | -0.28 | -0.48 | 0.23 | 0.31 |
  > | **1 mA** | 0.00 | 0.00 | 0.26 | 0.39 |
  > | 2 mA | 0.08 | 0.16 | 0.22 | 0.35 |
  >
  > So the floor is not the idle current PebbleOS gives its nRF fuel gauge from 4.48.0 (fw `35251233b`:
  > 0.13 mA on the Time 2/obelix, 0.084 mA on the Pebble 2 Duo/asterix), which stoandl used for a week:
  > that is the sleeping device alone, it fitted worse in every generation, and it moved the difference to
  > the heart rate sensor, display and CPU. 1 mA is a round number the other `MA_*` were tuned against, not
  > a measured current: fitted freely the floor came out at 0.56–0.95 mA, and on 4.38–4.44 1 mA explains the
  > hourly drop no better than a constant does. No asterix record was available; it gets 1 mA by the same
  > argument. On that Time 2 the link never left its fast set on 4.48
  > ([deep-sleep.md](deep-sleep.md#connection-parameters-the-watch-chooses-them)) and is part of the floor,
  > so fit it again once the link relaxes.
  >
  > **Not attributed:** display flush time, touch awake time and `ram_used_ms`. On 4.48.3 flush and touch
  > lower the cross-validated R² (0.36 to 0.15), their currents differ between generations and halves of the
  > data, and flush time mostly follows the CPU; `ram_used_ms` was 0 in every record. They stay in the debug
  > dump. The HRM, CPU and vibration currents can't be told apart from this data either, and most of the
  > hour-to-hour variance is explained by no metric. The backlight may draw about twice `MA_BACKLIGHT`, but
  > 4.48 alone doesn't show it yet.
  >
  > Fit on records of one firmware generation only (on obelix and asterix not across 4.47/4.48, whose
  > low-load SoC is modelled from the gauge's idle current); the currents aren't split per model
  > (Basalt/Chalk/Diorite/Emery).
  >
  > **Caveat:** the `hrm` on-time offset (`@174`) is firmware-source-derived
  > and not hardware-verified — if the HRM slice still looks large after weighting, confirm `hrmMs` is
  > genuinely near-hour-scale (continuous HR) and not an offset slip via `analytics native metrics_dump`.
- **Watchfaces (bars).** The measured drain while each watchface was on the wrist, in % per hour,
  with the hours it rests on. Since fw 4.39 (PebbleOS 8f40b2ab5) every heartbeat names the face the
  user is on (`watchface_uuid`/`watchface_name`; while an app is in front, the face they return to);
  older releases named it only in the hour a face launched, so their records count for no face. An
  hour counts for face X only when **(1)** it and the record right before it (an hour earlier, no gap)
  both name X, so the face did not change during it, **(2)** it was off the charger (`charge_time_ms`
  0) with a measured `soc_pct_drop`, and **(3)** the face was in front for at least 80 % of it
  (`watchface_time_ms / interval`), which drops hours a workout or other app took over. Per face the
  counted drops are summed and divided by the counted hours; under six hours the row is marked *few
  hours*. It is measured, not modeled, but it is the whole watch's drain in those hours: backlight,
  notifications and heart-rate hours vary by day and count for whichever face was on, so compare faces
  over days, not single hours. Heartbeat source only. `BatteryWatchfaces`.
- **Notification overlay.** Faint bands on the % chart mark hours that received notifications
  (`notification_received_count`), denser where there were more — the battery/notification correlation
  the official combined graph hinted at. `BatteryActivity`.

## Config

```ini
battery.heartbeat = true      # primary source — decode the hourly analytics heartbeat
battery.history = true        # fallback source — log the BLE level on change
battery.retention_days = 90   # prune both stores past this window
```

Both default on and apply live (via `SetConfig`; the GUI exposes them as toggles). Turn `battery.history`
off to skip the redundant GATT series once you trust the heartbeat; turn `battery.heartbeat` off to
avoid persisting the analytics blob.

## Hardware verification (Strategy B)

The heartbeat layout is verified from firmware source but **not yet on hardware**. Confirm on the watch:

1. **Frames arrive.** After ~an hour connected, `stoandl watch battery heartbeat` should list records.
   (If none: is the watch on shipping firmware, not PRF? Are tag-87 DLS frames traversing the link?)
2. **They decode.** Records should show `decoded` values, not `UNDECODED`. An `UNDECODED (size=… version=…)`
   line means the running firmware's layout differs — grab `--raw`, note `size`/`version`, and add the
   layout from that release's `analytics.def` (`tools/hb_layouts_from_source.py`).
   `stoandl watch battery heartbeat --all` should list every metric (104 on fw 4.39–4.44, 103 on 4.45, 102 on ≥ 4.46), not "not in
   the verified table".
3. **Values match.** The decoded soc / voltage should track what the watch itself reports. Charging
   (`charge_time_ms > 0`) should flip when it's on the charger.
4. **Richer fields sanity-check.** The `activity`/`power` offsets are verified from firmware source but
   not yet on hardware. `stoandl watch battery activity`/`power` should show plausible drops and a
   breakdown that moves with real usage (a heavy-notification hour, backlight-heavy use, etc.). The
   firmware console `analytics native metrics_dump` prints key=value per metric for a direct cross-check;
   if offsets drift for a build, gate on its `build_id`.

Until confirmed, the GATT fallback keeps `insights`/`history` working, so the feature is never empty.
The `activity` drop also works on the GATT fallback (consecutive-sample delta); `power` needs the
heartbeat.
