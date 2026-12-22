# Analytics heartbeat — full metric map

Every hour PebbleOS logs one `native_heartbeat_record` over the DataLogging Service (system tag 87,
all-zero UUID). `HeartbeatStore` persists the **entire blob** as base64 in
`<config>/battery/heartbeat/<serial>.ndjson`, so **all** of the metrics below are already captured on
disk, and all of them are decoded for the debug dump (`stoandl watch battery heartbeat --all`, the
GUI's Debug → Heartbeat page). Using more of them in a view is pure read-side work (no fork change, no
new capture) and applies **retroactively to existing history**.

[battery-insights.md](battery-insights.md) covers the 7 battery fields and the power model; this file
is the complete map.

## Provenance

Derived from `include/pbl/analytics/analytics.def` in
[`coredevices/PebbleOS`](https://github.com/coredevices/PebbleOS) — the X-macro list that
`subsys/analytics/analytics.c` (before v4.48.0 `native.c`, earlier under `fw/services/analytics/`)
expands into `struct PBL_PACKED native_heartbeat_record` — at every release tag from v4.10.0. Offsets are computed, not guessed: header is
`version:u8 @0 | timestamp:u64 @1 | build_id:u8[20] @9` (29 B), then metrics in declaration order
with `UNSIGNED`/`SIGNED`/`TIMER` = 4 B, `SCALED_*` = value 4 B + `u16` scale, `STRING(len)` = `len + 1`.

`tools/hb_layouts_from_source.py <PebbleOS checkout>` does that walk for every `vX.Y.Z` tag whose record
is really packed (it skips and lists the others; it finds the struct by content, and a tag whose
`analytics.def` has no struct next to it stops it with `UNREADABLE <tag>`) and prints the layouts, each metric's first release, and (`--kotlin`) the lines for `HeartbeatLayout.kt`;
`--offsets <tag>` prints one release's full offset map. It also reports any `(size, version)` two
releases fill differently (none so far). Run it after a firmware release that touches
`analytics.def`, and with `--ref origin/main` to see an untagged change coming: it prints
`UNRELEASED <size> B / v<ver> at origin/main` and its lines, which get a row only from the first tag
that has them. When the source isn't available, `tools/hb_relayout_probe.py` recovers the
battery-block shift empirically from stored raw blobs — the record's `build_id` is a GNU build-id,
**not** a git SHA, so it cannot be looked up directly.

## Layout versioning — read this before adding offsets

The record is **not** fixed. Adding a metric to `analytics.def` shifts every field after it, and for
five layouts the version byte did not change. Every decoded layout, as `HeartbeatLayout.kt` has them:

| size | version | first release | metrics | change |
| ---- | ------- | ------------- | ------: | ------ |
| _336–560 B_ | 1 | 4.9.158 … 4.9.184 | 50 → 87 | **not packed, not decoded** (see below); kept raw |
| 507 B | 1 | 4.10.0 | 87 | first packed record (PebbleOS `fac6968e`), the metrics of 4.9.184 |
| 515 B | 1 | 4.13.0 | 89 | + `stack_free_app_syscall_bytes`, `stack_free_worker_syscall_bytes` |
| 523 B | 1 | 4.20.0 | 91 | + `touch_driver_wake_cnt`, `settings_touch_enabled` |
| 527 B | 1 | 4.26.0 (`31e3ea8e1`, 2026-07-14) | 92 | **+ `ppog_reversed` @467, same version byte** |
| 523 B | 2 | 4.32.0 (`5ef38b9e9`, 2026-07-22) | 91 | **− `settings_power_mode`** (was @487), version bumped to 2 |
| 567 B | 3 | 4.33.0 (`df6d08bd`…`68415258`) | 101 | ten metrics appended, version bumped to 3; unchanged through 4.38.4 |
| 579 B | 3 | 4.39.0 (`e971173e8`, `99a8ec309`) | 104 | three metrics appended, same version byte; unchanged through 4.44.4 |
| 575 B | 3 | 4.45.0 | 103 | **− `sifli_ipc_not_idle_count`** (was @222), a mid-record u32, same version byte |
| 569 B | 3 | 4.46.0 | 102 | **− `task_cpu_pulse_pct`** (was @270), a mid-record scaled metric, same version byte; unchanged through 4.47.3 |
| **573 B** | **3** | **4.48.0** | **103** | **+ `ram_used_ms` @413**, inserted mid-record behind `flash_spi_erase_bytes`, same version byte; unchanged through 4.48.3 |

A row covers every later release up to the next row, backports included (v4.27.2/3 and v4.30.2/3 send
527 B / v1). Untagged development builds between releases can send layouts that are not in the table
(the v3 metrics landed in five commits, 531 → 567 B); they are rejected, not decoded. One collides
with a release: the builds between `e971173e8` and `99a8ec309` (two of the three 4.39 metrics, and
still `sifli_ipc_not_idle_count`) send 575 B / v3 as well, so that row is taken only when the record's
own `fw_version` names 4.45.0 or later (`fwChecked`).

Consequences that have already bitten us:

1. **523 B/v1 and 523 B/v2 are the same size with different tail layouts.** Size alone is not a safe
   discriminator — `HeartbeatLayouts` is keyed on `(size, version)`.
2. The 2026-07-14 growth silently stranded every record for days: the decoder required `size == 523`,
   so insights kept replaying the last good decode (reporting 59 % while the watch was at 15 %).
3. The 567 B / v3 record went unnoticed from fw 4.33.0 (2026-08-06) until the review of 2026-09-28:
   it had no row, so the power pie, drain bars and notification overlay were empty while the battery
   block kept decoding through the structural fallback. The 579 B record of fw 4.39.0 then did the
   same again until the review of 2026-10-17, and the 575 B and 569 B records of fw 4.45.0 and 4.46.0
   until the review of 2026-11-27. Both of those *removed* a metric from the middle of the record, so
   everything behind it moved while the version byte stayed 3. The 573 B record of fw 4.48.0 *inserted*
   one there and waited for the review of 2026-12-15; the layout tool had gone blind to it, since
   4.48.0 moved the struct out of `native.c` and the tool skipped the tag without a word (it now finds
   the struct by content and stops on a tag it can't read).
4. Before 4.13 even the battery block sat elsewhere (`battery_soc_pct` @94 in 4.10.0, @102 from
   4.13.0). No offset is stable across all releases, which is why stoandl reads every field
   **by name** through the layout and hardcodes none.
5. **The 4.9.x records were never packed.** Through v4.9.184 `native.c` declared
   `__attribute__((packed)) struct native_heartbeat_record`, and GCC ignores the attribute in front of
   `struct`. Those records have natural ARM alignment: timestamp @8 and build_id @16, 2 B of padding
   after every `u16` scale, the tail padded to 8 B (336, 472, 480, 504, 512, 520, 544, 552 and 560 B,
   `battery_soc_pct` @56 to @104). PebbleOS `fac6968e` (first in v4.10.0) moved the attribute and added
   a `_Static_assert`. An earlier table carried nine 4.9.x rows computed as if packed, sizes no watch
   ever sent; the tool now skips a tag whose struct isn't packed. Such records match no row and fail
   the structural fallback's scale checks, so they are kept raw and not decoded (their stored `build_id`
   and `watch_ts` are read at the packed offsets and are wrong too).

## The metrics

106 metrics across all releases; 103 in the current 573 B / v3 layout. Offsets are given for the
layouts since 4.20 (567 B and 579 B share one column: 579 B only appends #104–106; 575 B lacks #38,
569 B #38 and #47, `until` in `HeartbeatLayout.kt`, and only 573 B has #67); `—` means the metric does not exist in that layout. For older releases run
`tools/hb_layouts_from_source.py <PebbleOS> --offsets v4.10.0` (or the release in question). `since` is
the first release whose `analytics.def` has the metric; records are decoded only from 4.10.0 on.
✅ marks the 30 the battery views read; `stoandl watch battery heartbeat --all` and the
`HeartbeatMetrics` D-Bus method decode all of them.

| # | metric | type | since | 523/v1 | 527/v1 | 523/v2 | 567·579/v3 | 575/v3 | 569/v3 | **573/v3** | used |
|---|--------|------|-------|-------:|-------:|-------:|-------:|-------:|-------:|-------:|:----:|
| 1 | `memory_pct_max` | u32 | 4.9.158 | 29 | 29 | 29 | 29 | 29 | 29 | **29** |  |
| 2 | `memory_largest_free_pct` | u32 | 4.9.177 | 33 | 33 | 33 | 33 | 33 | 33 | **33** |  |
| 3 | `stack_free_kernel_main_bytes` | u32 | 4.9.158 | 37 | 37 | 37 | 37 | 37 | 37 | **37** |  |
| 4 | `stack_free_kernel_background_bytes` | u32 | 4.9.158 | 41 | 41 | 41 | 41 | 41 | 41 | **41** |  |
| 5 | `stack_free_newtimers_bytes` | u32 | 4.9.158 | 45 | 45 | 45 | 45 | 45 | 45 | **45** |  |
| 6 | `stack_free_app_syscall_bytes` | u32 | 4.13.0 | 49 | 49 | 49 | 49 | 49 | 49 | **49** |  |
| 7 | `stack_free_worker_syscall_bytes` | u32 | 4.13.0 | 53 | 53 | 53 | 53 | 53 | 53 | **53** |  |
| 8 | `utc_offset_s` | i32 | 4.9.158 | 57 | 57 | 57 | 57 | 57 | 57 | **57** |  |
| 9 | `fw_version` | char[33] | 4.9.160 | 61 | 61 | 61 | 61 | 61 | 61 | **61** |  |
| 10 | `last_reboot_reason` | u32 | 4.9.160 | 94 | 94 | 94 | 94 | 94 | 94 | **94** |  |
| 11 | `uptime_s` | u32 | 4.9.179 | 98 | 98 | 98 | 98 | 98 | 98 | **98** |  |
| 12 | `battery_soc_pct` | u32+scale | 4.9.158 | 102 | 102 | 102 | 102 | 102 | 102 | **102** | ✅ |
| 13 | `battery_soc_pct_drop` | u32+scale | 4.9.158 | 108 | 108 | 108 | 108 | 108 | 108 | **108** | ✅ |
| 14 | `battery_voltage` | u32+scale | 4.9.158 | 114 | 114 | 114 | 114 | 114 | 114 | **114** | ✅ |
| 15 | `battery_voltage_delta` | i32+scale | 4.9.158 | 120 | 120 | 120 | 120 | 120 | 120 | **120** | ✅ |
| 16 | `battery_tte_s` | u32 | 4.9.170 | 126 | 126 | 126 | 126 | 126 | 126 | **126** | ✅ |
| 17 | `battery_charge_time_ms` | u32 ms | 4.9.158 | 130 | 130 | 130 | 130 | 130 | 130 | **130** | ✅ |
| 18 | `battery_discharge_duration_ms` | u32 ms | 4.9.158 | 134 | 134 | 134 | 134 | 134 | 134 | **134** | ✅ |
| 19 | `backlight_on_time_ms` | u32 ms | 4.9.158 | 138 | 138 | 138 | 138 | 138 | 138 | **138** | ✅ |
| 20 | `backlight_avg_intensity_pct` | u32 | 4.9.158 | 142 | 142 | 142 | 142 | 142 | 142 | **142** | ✅ |
| 21 | `vibrator_on_time_ms` | u32 ms | 4.9.158 | 146 | 146 | 146 | 146 | 146 | 146 | **146** | ✅ |
| 22 | `vibrator_avg_strength_pct` | u32 | 4.9.158 | 150 | 150 | 150 | 150 | 150 | 150 | **150** | ✅ |
| 23 | `speaker_on_time_ms` | u32 ms | 4.9.168 | 154 | 154 | 154 | 154 | 154 | 154 | **154** | ✅ |
| 24 | `speaker_play_count` | u32 | 4.9.168 | 158 | 158 | 158 | 158 | 158 | 158 | **158** |  |
| 25 | `speaker_avg_volume_pct` | u32 | 4.9.168 | 162 | 162 | 162 | 162 | 162 | 162 | **162** | ✅ |
| 26 | `speaker_preempted_count` | u32 | 4.9.168 | 166 | 166 | 166 | 166 | 166 | 166 | **166** |  |
| 27 | `speaker_stream_underrun_count` | u32 | 4.9.168 | 170 | 170 | 170 | 170 | 170 | 170 | **170** |  |
| 28 | `hrm_on_time_ms` | u32 ms | 4.9.158 | 174 | 174 | 174 | 174 | 174 | 174 | **174** | ✅ |
| 29 | `button_pressed_count` | u32 | 4.9.158 | 178 | 178 | 178 | 178 | 178 | 178 | **178** |  |
| 30 | `touch_event_count` | u32 | 4.9.160 | 182 | 182 | 182 | 182 | 182 | 182 | **182** |  |
| 31 | `gesture_tap_count` | u32 | 4.9.166 | 186 | 186 | 186 | 186 | 186 | 186 | **186** |  |
| 32 | `gesture_double_tap_count` | u32 | 4.9.166 | 190 | 190 | 190 | 190 | 190 | 190 | **190** |  |
| 33 | `touch_driver_wake_cnt` | u32 | 4.20.0 | 194 | 194 | 194 | 194 | 194 | 194 | **194** |  |
| 34 | `cpu_running_pct` | u32+scale | 4.9.158 | 198 | 198 | 198 | 198 | 198 | 198 | **198** | ✅ |
| 35 | `cpu_sleep0_pct` | u32+scale | 4.9.158 | 204 | 204 | 204 | 204 | 204 | 204 | **204** |  |
| 36 | `cpu_sleep1_pct` | u32+scale | 4.9.158 | 210 | 210 | 210 | 210 | 210 | 210 | **210** |  |
| 37 | `cpu_sleep2_pct` | u32+scale | 4.9.158 | 216 | 216 | 216 | 216 | 216 | 216 | **216** |  |
| 38 | `sifli_ipc_not_idle_count` | u32 | 4.9.170 (gone in 4.45.0) | 222 | 222 | 222 | 222 | — | — | — |  |
| 39 | `task_cpu_kernel_main_pct` | u32+scale | 4.9.160 | 226 | 226 | 226 | 226 | 222 | 222 | **222** | ✅ |
| 40 | `task_cpu_kernel_background_pct` | u32+scale | 4.9.160 | 232 | 232 | 232 | 232 | 228 | 228 | **228** | ✅ |
| 41 | `task_cpu_worker_pct` | u32+scale | 4.9.160 | 238 | 238 | 238 | 238 | 234 | 234 | **234** | ✅ |
| 42 | `task_cpu_app_pct` | u32+scale | 4.9.160 | 244 | 244 | 244 | 244 | 240 | 240 | **240** | ✅ |
| 43 | `task_cpu_bt_host_pct` | u32+scale | 4.9.160 | 250 | 250 | 250 | 250 | 246 | 246 | **246** | ✅ |
| 44 | `task_cpu_bt_controller_pct` | u32+scale | 4.9.160 | 256 | 256 | 256 | 256 | 252 | 252 | **252** | ✅ |
| 45 | `task_cpu_bt_hci_pct` | u32+scale | 4.9.160 | 262 | 262 | 262 | 262 | 258 | 258 | **258** | ✅ |
| 46 | `task_cpu_new_timers_pct` | u32+scale | 4.9.160 | 268 | 268 | 268 | 268 | 264 | 264 | **264** |  |
| 47 | `task_cpu_pulse_pct` | u32+scale | 4.9.160 (gone in 4.46.0) | 274 | 274 | 274 | 274 | 270 | — | — |  |
| 48 | `task_cpu_idle_pct` | u32+scale | 4.9.160 | 280 | 280 | 280 | 280 | 276 | 270 | **270** |  |
| 49 | `accel_sample_count` | u32 | 4.9.158 | 286 | 286 | 286 | 286 | 282 | 276 | **276** |  |
| 50 | `accel_shake_count` | u32 | 4.9.158 | 290 | 290 | 290 | 290 | 286 | 280 | **280** |  |
| 51 | `accel_double_tap_count` | u32 | 4.9.158 | 294 | 294 | 294 | 294 | 290 | 284 | **284** |  |
| 52 | `accel_peek_count` | u32 | 4.9.158 | 298 | 298 | 298 | 298 | 294 | 288 | **288** |  |
| 53 | `notification_received_count` | u32 | 4.9.158 | 302 | 302 | 302 | 302 | 298 | 292 | **292** | ✅ |
| 54 | `notification_received_dnd_count` | u32 | 4.9.158 | 306 | 306 | 306 | 306 | 302 | 296 | **296** | ✅ |
| 55 | `phone_call_incoming_count` | u32 | 4.9.158 | 310 | 310 | 310 | 310 | 306 | 300 | **300** | ✅ |
| 56 | `phone_call_time_ms` | u32 ms | 4.9.158 | 314 | 314 | 314 | 314 | 310 | 304 | **304** | ✅ |
| 57 | `low_power_time_ms` | u32 ms | 4.9.158 | 318 | 318 | 318 | 318 | 314 | 308 | **308** |  |
| 58 | `stationary_time_ms` | u32 ms | 4.9.158 | 322 | 322 | 322 | 322 | 318 | 312 | **312** |  |
| 59 | `watchface_time_ms` | u32 ms | 4.9.158 | 326 | 326 | 326 | 326 | 322 | 316 | **316** | ✅ |
| 60 | `watchface_name` | char[33] | 4.9.158 | 330 | 330 | 330 | 330 | 326 | 320 | **320** | ✅ |
| 61 | `watchface_uuid` | char[40] | 4.9.158 | 363 | 363 | 363 | 363 | 359 | 353 | **353** | ✅ |
| 62 | `watchface_crash_count` | u32 | 4.9.172 | 403 | 403 | 403 | 403 | 399 | 393 | **393** |  |
| 63 | `watchface_crash_revert_count` | u32 | 4.9.172 | 407 | 407 | 407 | 407 | 403 | 397 | **397** |  |
| 64 | `pfs_space_free_kb` | u32 | 4.9.158 | 411 | 411 | 411 | 411 | 407 | 401 | **401** |  |
| 65 | `flash_spi_write_bytes` | u32 | 4.9.158 | 415 | 415 | 415 | 415 | 411 | 405 | **405** |  |
| 66 | `flash_spi_erase_bytes` | u32 | 4.9.158 | 419 | 419 | 419 | 419 | 415 | 409 | **409** |  |
| 67 | `ram_used_ms` | u32 ms | 4.48.0 | — | — | — | — | — | — | **413** |  |
| 68 | `ble_adv_short_intvl_time_ms` | u32 ms | 4.9.158 | 423 | 423 | 423 | 423 | 419 | 413 | **417** |  |
| 69 | `ble_adv_long_intvl_time_ms` | u32 ms | 4.9.158 | 427 | 427 | 427 | 427 | 423 | 417 | **421** |  |
| 70 | `ble_conn_itvl_min_time_ms` | u32 ms | 4.9.158 | 431 | 431 | 431 | 431 | 427 | 421 | **425** |  |
| 71 | `ble_conn_itvl_mid_time_ms` | u32 ms | 4.9.158 | 435 | 435 | 435 | 435 | 431 | 425 | **429** |  |
| 72 | `ble_conn_itvl_max_time_ms` | u32 ms | 4.9.158 | 439 | 439 | 439 | 439 | 435 | 429 | **433** |  |
| 73 | `ble_disconnect_conn_spvn_tmo_count` | u32 | 4.9.177 | 443 | 443 | 443 | 443 | 439 | 433 | **437** |  |
| 74 | `ble_disconnect_rem_user_term_count` | u32 | 4.9.177 | 447 | 447 | 447 | 447 | 443 | 437 | **441** |  |
| 75 | `ble_disconnect_conn_term_local_count` | u32 | 4.9.177 | 451 | 451 | 451 | 451 | 447 | 441 | **445** |  |
| 76 | `ble_disconnect_lmp_ll_rsp_tmo_count` | u32 | 4.9.177 | 455 | 455 | 455 | 455 | 451 | 445 | **449** |  |
| 77 | `ble_disconnect_conn_establishment_count` | u32 | 4.9.177 | 459 | 459 | 459 | 459 | 455 | 449 | **453** |  |
| 78 | `ble_disconnect_other_count` | u32 | 4.9.177 | 463 | 463 | 463 | 463 | 459 | 453 | **457** |  |
| 79 | `ppog_reversed` | u32 | 4.26.0 | — | 467 | 467 | 467 | 463 | 457 | **461** |  |
| 80 | `settings_health_tracking_enabled` | u32 | 4.9.158 | 467 | 471 | 471 | 471 | 467 | 461 | **465** |  |
| 81 | `settings_health_hrm_enabled` | u32 | 4.9.158 | 471 | 475 | 475 | 475 | 471 | 465 | **469** |  |
| 82 | `settings_health_hrm_measurement_interval` | u32 | 4.9.158 | 475 | 479 | 479 | 479 | 475 | 469 | **473** |  |
| 83 | `settings_health_hrm_activity_tracking_enabled` | u32 | 4.9.158 | 479 | 483 | 483 | 483 | 479 | 473 | **477** |  |
| 84 | `settings_power_mode` | u32 | 4.9.160 (gone in 4.32.0) | 483 | 487 | — | — | — | — | — |  |
| 85 | `settings_motion_sensitivity` | u32 | 4.9.160 | 487 | 491 | 487 | 487 | 483 | 477 | **481** |  |
| 86 | `settings_backlight_intensity_pct` | u32 | 4.9.184 | 491 | 495 | 491 | 491 | 487 | 481 | **485** |  |
| 87 | `settings_backlight_timeout_s` | u32 | 4.9.184 | 495 | 499 | 495 | 495 | 491 | 485 | **489** |  |
| 88 | `settings_touch_enabled` | u32 | 4.20.0 | 499 | 503 | 499 | 499 | 495 | 489 | **493** |  |
| 89 | `app_message_sent_count` | u32 | 4.9.158 | 503 | 507 | 503 | 503 | 499 | 493 | **497** |  |
| 90 | `app_message_received_count` | u32 | 4.9.158 | 507 | 511 | 507 | 507 | 503 | 497 | **501** |  |
| 91 | `app_tick_timer_second_subscribed` | u32 | 4.9.167 | 511 | 515 | 511 | 511 | 507 | 501 | **505** |  |
| 92 | `connectivity_connected_time_ms` | u32 ms | 4.9.158 | 515 | 519 | 515 | 515 | 511 | 505 | **509** | ✅ |
| 93 | `connectivity_expected_time_ms` | u32 ms | 4.9.158 | 519 | 523 | 519 | 519 | 515 | 509 | **513** |  |
| 94 | `ble_conn_slave_lat0_time_ms` | u32 ms | 4.33.0 | — | — | — | 523 | 519 | 513 | **517** |  |
| 95 | `ble_conn_param_update_count` | u32 | 4.33.0 | — | — | — | 527 | 523 | 517 | **521** |  |
| 96 | `accel_stream_recovery_count` | u32 | 4.33.0 | — | — | — | 531 | 527 | 521 | **525** |  |
| 97 | `unexpected_reboot_count` | u32 | 4.33.0 | — | — | — | 535 | 531 | 525 | **529** |  |
| 98 | `battery_temp_c` | i32+scale | 4.33.0 | — | — | — | 539 | 535 | 529 | **533** |  |
| 99 | `i2c_transfer_error_count` | u32 | 4.33.0 | — | — | — | 545 | 541 | 535 | **539** |  |
| 100 | `ble_conn_itvl_other_time_ms` | u32 ms | 4.33.0 | — | — | — | 549 | 545 | 539 | **543** |  |
| 101 | `drv_init_fail_flags` | u32 | 4.33.0 | — | — | — | 553 | 549 | 543 | **547** |  |
| 102 | `battery_soc_pct_min` | u32+scale | 4.33.0 | — | — | — | 557 | 553 | 547 | **551** |  |
| 103 | `touch_gated_touchdown_count` | u32 | 4.33.0 | — | — | — | 563 | 559 | 553 | **557** |  |
| 104 | `display_update_count` | u32 | 4.39.0 | — | — | — | 567 (579 B) | 563 | 557 | **561** |  |
| 105 | `display_flush_time_ms` | u32 ms | 4.39.0 | — | — | — | 571 (579 B) | 567 | 561 | **565** |  |
| 106 | `touch_driver_awake_time_ms` | u32 ms | 4.39.0 | — | — | — | 575 (579 B) | 571 | 565 | **569** |  |

## What's worth decoding next

Grouped by the stoandl problem it would actually help with.

### Connection debugging (highest value)

| metric | why |
| ------ | --- |
| `ble_disconnect_conn_spvn_tmo_count` | Supervision timeout — the watch-side counter for link loss / out-of-range. This is the same event behind the overnight-flapping investigation. |
| `ble_disconnect_rem_user_term_count` | The remote side hung up deliberately (≠ went out of range). |
| `ble_disconnect_conn_term_local_count` | The watch terminated the link locally. |
| `ble_disconnect_lmp_ll_rsp_tmo_count` / `..._conn_establishment_count` / `..._other_count` | The rest of the HCI reason split. |
| `connectivity_connected_time_ms` ÷ `connectivity_expected_time_ms` | A true **connection-uptime %** per hour. We already decode the numerator and discard the denominator. |
| `ppog_reversed` | The watch's own view of the PPoG role — cross-checks the `reversedPPoG=false` pin. |
| `ble_conn_itvl_{min,mid,max}_time_ms`, `ble_adv_{short,long}_intvl_time_ms` | Time spent at each connection/advertising interval — latency vs. battery tradeoff. From fw 4.48.0 (NimBLE's `link.c`) `_max_` is never set: `_min_` is the fast-response interval, `_mid_` the whole slow-response range, everything else `_other_`. |

Together these give a **watch-side disconnect-reason discriminator** that does not depend on BlueZ
≥ 5.83's `Device1.Disconnected` reason (see the disconnect-reason note), which is otherwise the only
way to tell "out of range" from "broken bond".

### Settings cross-check (also closes the HRM offset question)

`settings_health_hrm_enabled` + `settings_health_hrm_measurement_interval` +
`settings_health_hrm_activity_tracking_enabled` make the open `hrm_on_time_ms @174` verification
self-contained: **if `settings_health_hrm_enabled == 0`, `hrm_on_time_ms` must be ≈ 0 in that same
record.** No second watch and no serial console required.

The remaining `settings_*` (`motion_sensitivity`, `backlight_intensity_pct`, `backlight_timeout_s`,
`touch_enabled`, `health_tracking_enabled`) are the watch's own view of prefs stoandl also manages via
`WatchPrefs` — a cheap desync check.

### Power-model calibration

`cpu_sleep0_pct` / `cpu_sleep1_pct` / `cpu_sleep2_pct` (we decode only `cpu_running_pct`),
`task_cpu_idle_pct`, `task_cpu_new_timers_pct`, `task_cpu_pulse_pct` (before 4.46.0 only), plus
`low_power_time_ms` and `stationary_time_ms`. The power pie's "System" floor is an estimate; these say how
long the watch slept, not what it drew. `touch_driver_wake_cnt` counts wake-causing touch IRQs — a real
phantom-drain source.
Calibrate per board and per fuel-gauge backend: the Round 2 (getafix) moved to the open fuel gauge in
4.47.0, so don't pool its records from before and after 4.47. From 4.48.0 (fw `35251233b`) the nRF
fuel gauge of the Time 2 (obelix) and the Pebble 2 Duo (asterix) is told the board's measured idle
current (130 µA and 84 µA) whenever the measured current is below 10 mA, so its low-load state of
charge, the number the pie is anchored to, is modelled from that value: don't pool obelix or asterix
records across 4.47 and 4.48 either. That idle current is not the pie's `System` floor, which is 1 mA on
every board (`HeartbeatStore.MA_SYSTEM`): used as the floor it fitted a Time 2's hourly drops worse on every
generation from 4.38 to 4.48 (numbers in [battery-insights.md](battery-insights.md)).

### Device health / diagnostics

`last_reboot_reason` + `uptime_s` (unexpected resets, crash-after-flash), `memory_pct_max` +
`memory_largest_free_pct` (heap pressure / OOM), the five `stack_free_*` headroom gauges,
`pfs_space_free_kb` (free watch storage — useful on the Apps page), `flash_spi_write_bytes` /
`flash_spi_erase_bytes` (flash wear).

### App / UX telemetry

`watchface_name` + `watchface_uuid` (since fw 4.39 the face on the wrist, before it the face launched in that hour — see below; strings), `watchface_crash_count` +
`watchface_crash_revert_count` (sideloaded-face crashes), `app_message_sent_count` /
`app_message_received_count` (PebbleKit + extension throughput), `app_tick_timer_second_subscribed`
(per-second tick subscribers — a classic drain culprit), `button_pressed_count`, `touch_event_count`,
`gesture_tap_count`, `accel_shake_count`, and `speaker_play_count` / `speaker_preempted_count` /
`speaker_stream_underrun_count`.

`fw_version` is a watch-authoritative firmware string carried in the record itself.

**Every metric covers one heartbeat interval.** After each record the firmware zeroes every integer and
empties every string (`prv_record_metrics(reset)` in `analytics.c`, before 4.48.0 `native.c`); a metric is non-zero only if something set
or counted it during that hour. The heartbeat re-collects some each time (`fw_version`,
`last_reboot_reason`, `uptime_s` and the battery, CPU, memory, stack, storage and settings groups), but
not these event-set ones:
`utc_offset_s` is written only when the phone sets the time (`clock/service.c`), i.e. in the record
covering a connect or a time sync. In any other hour it reads 0, so it can't tell the watch's current
offset on its own. `watchface_name`/`watchface_uuid` were event-set too up to fw 4.38 (written only
when a watchface launched); since fw 4.39 (PebbleOS 8f40b2ab5, `app_manager.c`
`pbl_analytics_external_collect_watchface`) the heartbeat re-collects them, so every record names the
last launched face (the one the user returns to while an app is in front) as `{uuid}` in lowercase
hex. The Battery page's per-watchface drain rests on that, so it reads only records of fw ≥ 4.39 (see
[battery-insights.md](battery-insights.md)).

### New in 567 B / v3 (fw ≥ 4.33)

| metric | why |
| ------ | --- |
| `battery_temp_c` | Battery temperature, °C (the wire is milli-°C with scale 1000; 0 on platforms without a sensor). Explains cold-weather drain and voltage sag. |
| `battery_soc_pct_min` | Lowest state of charge within the hour. The hourly `battery_soc_pct` snapshot misses brief deep dips (brownout depth). |
| `ble_conn_slave_lat0_time_ms` | Time connected at slave latency 0. The interval buckets cannot tell latency 0 from latency 3, which is ~4× the radio duty; at a phone that never relaxes the link it equals the connected time (see [deep-sleep.md](deep-sleep.md#connection-parameters-the-watch-chooses-them)). |
| `ble_conn_param_update_count` | Connection-parameter update churn — the host renegotiating the link. |
| `ble_conn_itvl_other_time_ms` | Time at an interval outside the watch's table (e.g. a central-imposed 7.5 ms). Before 4.33 it was counted in `ble_conn_itvl_max_time_ms`, so that bucket overstates on older firmware; from 4.48.0 `_max_` is never set and slow intervals count in `_mid_`. |
| `unexpected_reboot_count` | 1 on the first heartbeat after a reboot whose reason is in the error family (watchdog and above). A direct crash counter. |
| `accel_stream_recovery_count`, `i2c_transfer_error_count`, `drv_init_fail_flags` | Driver health: accelerometer stream recoveries, I²C errors, and a bitmask of drivers that failed to initialise this boot. |
| `touch_gated_touchdown_count` | Touches on the idle watchface that the interaction gate treated as accidental. |

### New in 579 B / v3 (fw ≥ 4.39)

| metric | why |
| ------ | --- |
| `display_update_count`, `display_flush_time_ms` | Frames flushed to the display and the time spent flushing them (update kickoff to completion) this hour. Tried as a power-model input 2026-12-22: not identifiable (it mostly follows the CPU, and its fitted current ranged from 0 to 62 mA between firmware generations), so the display's own share stays in `System`. |
| `touch_driver_awake_time_ms` | Time the touch controller spent in active scan, estimated from the wake window after each interrupt. Tried as a power-model input 2026-12-22: not identifiable (almost no correlation with the drain). |

### New in 573 B / v3 (fw ≥ 4.48)

| metric | why |
| ------ | --- |
| `ram_used_ms` | Time some driver held the external RAM powered this hour (`drivers/ram/ram.c`: the timer runs while the RAM device has a user). On the Time 2 it counts only the kernel scratch heap's PSRAM, since obelix has no framebuffer memory region. It was 0 in every one of a Time 2's 147 records on 4.48.3, so there is nothing to attribute; only in the debug dump. |

### Gotchas when adding any of these

- **Read by name, never by offset.** `HeartbeatLayouts.of(record)` gives the record's layout, and
  `layout.u32(record, "hrm_on_time_ms")` (or `i32`/`scale`/`scaled`) reads a field. It returns null
  when that release does not emit the metric, and throws for a name that is in no release (a typo).
- **String fields** (`fw_version`, `watchface_name`, `watchface_uuid`) are fixed-width
  `char[len + 1]` and must be null-trimmed — not the `u32` path. An empty one usually means "not set
  this hour", not a decode error.
- **Scaled fields** carry their divisor inline as a `u16` immediately after the value; divide by the
  wire scale rather than a hardcoded constant (and treat scale 0 as "absent").
- **A new firmware layout** is one `M(...)` line per added metric (with its `since`, or an `until`
  on a removed one) plus one `Layout(...)` row; `tools/hb_layouts_from_source.py --kotlin` prints both. The unit tests
  (`HeartbeatLayoutTest`) then need that layout's landmark offsets. The self-validating fallback in
  `decode()` covers only the battery block of an unknown layout; it cannot vouch for anything else.
