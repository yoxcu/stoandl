# Firmware gaps: PebbleOS through v4.48.3

This is the implementation view for the `pebbleos-changelog` reviews: what to do, in what order, and how.
The per-item dispositions live in [docs/pebbleos-changelog-review.md](docs/pebbleos-changelog-review.md).
This edition was written for review 5 (2026-09-28, v4.36.2 → v4.38.2), which corrected two calls of the review-4
edition: the heartbeat layout was **not** handled (§1.1), and the weather v3 risk was a false alarm while two
*other* weather regressions were real (§1.3, §1.4). Reviews 6 (2026-10-17, → v4.41.2) and 7 (2026-12-15,
→ v4.48.3) are recorded in the review log; the items that touch a section here are folded into it. Review 8
(2026-12-22) previews PebbleOS' untagged `main`; its "Open items as of review 8" is the current list.

Each item says whether it is implemented and names its TESTING rows. An implemented item is _TBT_ until its row
passes. "Signed off" means its TESTING section was signed off by daily use: on 2026-12-16 (OnePlus 6 and a Time 2
on PebbleOS 4.48.3), or on 2026-10-15 for §5.33.

**Status (2026-12-22).** The fork is on upstream libpebble3 `7c25578be` (Room 58, Kotlin 2.5.0), merged and tested
off-device only (TESTING §5.110), after the bumps to `e6b5138e`, `ec2156cc`, `de47e36f` and `1117046d` (§3); the
hardware pass of each of those is signed off (`de47e36f`'s but a few rows). Every upstream commit §2 lists came
with the first of them, and the VibeScore patterns came from upstream with `de47e36f`. Every item of §1, §2 and §4.1–§4.4 is implemented, and so are the downgrade handling and
the digest check of §4.5 and all of §5 (live HR is dropped). Review 6 added
the 5-minute HR interval, `dndNotificationBacklight` and Toggle Touch (TESTING §5.63, §5.64, 5.5r, all signed off).
Review 7 added the 573 B heartbeat layout (§1.1), the 4.48 prefs, among them `notifGroupingRange`, which 4.48.0
made syncable (TESTING 5.77q, §5.98, signed off), and the language-pack additions (§5.1).

**Still open.**
- Hardware rows: 4.4–4.4d (weather units), 5.29M (heartbeat layouts), 5.11e–5.11i and 5.77h, 5.109 (firmware), 5.45
  (pictures, album art), 5.53 and 5.54a (§5.4), 5.77y and 5.103 (language packs), 5.105 (the 4.48 update),
  5.110 (the `7c25578be` merge).
- Code: the eng-dash source (§4.5); the dev connection, the QEMU transport
  and reverse PPoG v2 (§4.6).
- Firmware not tagged yet: PebbleOS `main` past v4.48.3 is previewed in the review log's review 8. What to change
  once the next version is tagged is its "on tag" rows; hands-free calling waits for a release that has it.
- Elsewhere: the PebbleOS issue about `textStyle` is not filed; the fork tip before `1117046d` (`1082b201`) and the one before `7c25578be` (`92fc355bf`) have no
  bisect-baseline tag yet (§3, step 16).

## Sources and method (review 5)

- **Changelog.** The Notion changelog carries notes only for **v4.38.1** in this window. v4.37.0, v4.38.0,
  v4.38.2 and five backport tags have empty release bodies.
- **Firmware source.** Because the notes no longer describe the wire, review 5 also diffed the firmware source
  (`/home/vscode/.cache/pebbleos-src`, 326 commits).
- **Upstream libpebble3.** It also compared the fork against upstream libpebble3
  (`/home/vscode/.cache/libpebble3-upstream`, `433fef18`, 517 commits past the fork's base `e4180ffc`).
- **Review.** Each theme had a grounded researcher and an adversarial verifier. Nothing was refuted.

---

## 0. Priorities

| # | What | Why first | Effort | Needs bump? | Status |
| --- | --- | --- | --- | --- | --- |
| 1 | Cherry-pick upstream `90b9caa3` (health parser) into the fork | Data loss: fw 4.38.0/4.38.1 minute records drop **all** steps and HR. A future fw will likely send v14 again, and then it loses everything on every watch | trivial | no | Done: in the fork since the `e6b5138e` bump (an ancestor of today's `stoandl`, whose parser reads v14 records, SpO2 bytes included); signed off 5.219 |
| 2 | Heartbeat `(567, 3)` layout row | Battery insights' power pie, drain bars and notification overlay have been **dark since fw 4.33** | trivial | no | Done, through 573 B / v3 (fw 4.48); TBT 5.29M |
| 3 | Weather: UTF-8 string length (`cf8f33e4`) + units from `unitsDistance` | Non-ASCII locations never update; warnings say "Below freezing" on warm days | trivial + small | no | Done; UTF-8 signed off (5.33i); units TBT 4.4–4.4c (the 4.45 temperature unit on top is signed off, 5.82) |
| 4 | Firmware "latest" = max semver | A backport release can hide newer fw, and a PRF watch would flash the backport | small | no | Done; TBT 5.11f, 5.11g |
| 5 | Small correctness fixes: notification timeout ≥15 s, all-day at UTC midnight, session distance ×100, sleep-card cherry-picks, `textStyle` docs | Each is a wrong result in a shipped feature | trivial each | no | Done; signed off: timeout floor and sleep card (5.33, 5.33k), `textStyle` (5.30b, in §5.5), session distance (5.219d), all-day dates (5.56a) |
| 6 | libpebble3 bumps (§3) | Unlocks notification images, album art, weather v4, new prefs, QEMU testing, firmware resume/CRC | 4–6 d + 1–2 d HW | — | Done: on `7c25578be` (Room 58), its hardware rows open (§5.110); every earlier bump's pass signed off (§5.77 except rows h, n–o, s, x–z) |
| 7 | Host features independent of the bump (§5) | `pebbleos-translations` packs (4.38 removed built-in languages), Quick Launch actions, MPRIS seek | small each | no | Done; signed off: 5.5q–r and 5.77r (Quick Launch), 5.43c–d (seek); TBT 5.5s (Quick Launch "Nothing"), 5.77y, 5.103 (packs), 5.54a (`hrm_activity`), 5.53 (fully charged) |
| 8 | Features on top of the bump (§4) | New prefs → weather v4 → album art → notification images, by value for effort | 0.5–3 d each | yes | Done: prefs (§4.1), weather v4 (signed off, 5.82), album art and notification images (TBT 5.45), downgrades (TBT 5.11e, 5.77h), digest check (TBT 5.11i), firmware auto-resume (TBT 5.109), reminder vibe. Open: eng-dash, dev connection, QEMU, reverse PPoG v2 |

---

## 1. Regressions in shipped features: host-only fixes

### 1.1 Heartbeat record 567 B / v3 (fw ≥4.33.0)

Five commits (`df6d08bd` … `68415258`, all first released in v4.33.0) appended 10 metrics and bumped
`NATIVE_HEARTBEAT_RECORD_VERSION` to 3 (native.c: 2 at v4.32.0, 3 at v4.33.0 through v4.38.2).
`HeartbeatLayout.kt` whitelisted only `(523,1)`, `(527,1)` and `(523,2)`, so `HeartbeatLayouts.of()`
returned null and `decodeActivity()` returned null. The battery block survived through the structural
fallback, so insights and history kept working; the power pie, drain bars and notification overlay
did not.

**Done, to be tested (TESTING 5.29M).** The ten metrics are in `METRICS` in `analytics.def` order, and
`Layout(567, 3)` walks to 567 B. Instead of per-row omit sets (every new metric would have to be added to
every older row), each metric now carries the first release that emits it (`since`, plus `until` for
`settings_power_mode`), and each layout row names its first release. `tools/hb_layouts_from_source.py` derives
both from every PebbleOS release tag and prints the Kotlin lines (the newest tag must appear in its size table,
else the tool is blind to it: §3 step 14). Walking every tag also turned up two
older released layouts (507 and 515 B, v1, 4.10.0 and 4.13.0) that had no row. They have rows now, which only
works because `HeartbeatStore` now reads every field by name through the layout (before 4.13 even the battery
block sat elsewhere). The 4.9.x tags get none: their struct was never really packed (PebbleOS `fac6968e`,
first in 4.10.0), so their records are naturally aligned, and the tool skips them. No two releases fill the same `(size, version)` differently. Unit tests
(`HeartbeatLayoutTest`, `HeartbeatStoreTest`) check every layout's size, landmark offsets per layout from the
source, a synthetic 567 B record end to end, and that unknown layouts are rejected. History backfills from the
stored raw blobs. Bonus fields (`battery_temp_c`, `battery_soc_pct_min`, …) are in the full dump (`watch
battery heartbeat --all`, `HeartbeatMetrics`); `docs/heartbeat-metrics.md` lists them.

**Again on fw 4.45.0 and 4.46.0: done, to be tested (TESTING 5.29M).** 4.45.0 removed
`sifli_ipc_not_idle_count` (575 B / v3) and 4.46.0 `task_cpu_pulse_pct` (569 B / v3, unchanged through 4.47.3),
both from the middle of the record and neither with a version bump, so every activity field behind them moved and
the views went dark again. They are two `until`s and two layout rows, with landmark rows and a synthetic 569 B
record in the tests.

**Again on fw 4.48.0: done, to be tested (TESTING 5.29M).** 4.48.0 inserted `ram_used_ms` behind
`flash_spi_erase_bytes` (573 B / v3 @413, unchanged through 4.48.3), again mid-record without a version bump:
one `since`, one layout row, a landmark row and a synthetic 573 B record. The tool had not seen it ship: 4.48.0
moved the struct from `native.c` into `subsys/analytics/analytics.c` (and renamed the version define), and the
tool, looking for `native.c`, skipped every 4.48 tag without a word. It now finds the struct by content and stops
with `UNREADABLE <tag>` on a tag it can't read. PebbleOS `b67b5e837` (4.48.0) and `34a3aed3b` (main) only move
the DLS writer and the source tree: session tag 87, byte-array type, system UUID and item length are unchanged.
`--ref origin/main` is moot for 573: main has the same layout.

### 1.2 Health minute record v14 (fw 4.38.0/4.38.1), plus overlay bugs

- **Minute records.** Fork `HealthDataParser.kt:47-61,248-254` skips any version outside {5,6,7,8,13}. The DLS
  ACK precedes the parse (`DataLoggingService.kt:69`), so the records are gone from the watch.
- **Upstream fix.** `90b9caa3` (commonMain; its pre-image is byte-identical to the fork, so it cherry-picks
  cleanly) accepts `version > 13 && sampleSize >= 16`, skips the extra bytes, and fixes `VERSION_FW_4_1`
  8 → 12.
- **Overlay kcal.** The same commit fixes the swapped active/resting kcal in activity overlays
  (`HealthDataParser.kt:205-208`) and adds the fw's bit-0 compatibility gate. Nothing rewrites the
  `OverlayDataEntity` rows ingested before the bump, and `HealthExporter` re-projects `activities.ndjson`
  from the DB over `health.export_days`: until those days age out, the file mixes old rows (`active_kcal`
  = the resting value) with new ones. `daily.ndjson` is unaffected (minute data). Release-note it (TESTING
  5.219); a one-off swap of the old rows is possible but needs a reliable "done" marker.
- **Done with the `e6b5138e` bump, signed off by daily use (TESTING 5.219).** `90b9caa3` is in the fork's history (an
  ancestor of `stoandl`). The old overlay rows are not rewritten (release note).
- **Not fixed upstream: session distance.** The overlay distance is `distance_meters` on the wire, but it is
  stored as `distanceCm`, and `HealthExporter.kt:120` divides by 100. Change that line to
  `put("distance_m", s.distanceCm)`. Line `:165` is minute-level and really is cm, so it is fine. Past NDJSON
  rows stay wrong: overlays are consume-once.
  - **Done, signed off by daily use (TESTING 5.219d).** Sessions export metres now. The DB rows were always right, so
    the next export rewrites the rows inside `health.export_days`; older rows keep the 1/100 value, and
    `docs/configuration.md` says so.
- **Sleep card.** Cherry-pick `7de45f8a` then `42cbc5a4`. Fork `HealthStatsSync.kt:107-113` writes epoch
  seconds into the watch's bedtime/wake fields, and `:155-158` writes zero typicals.
  - **Done with the `e6b5138e` bump, signed off (TESTING 5.33k).** Both are in the fork's history.
- **HW check (moot).** After moving the watch to 4.38.2, see whether the next sync backfills the 4.38.0/4.38.1 gap
  (`MAX(timestamp)` did not advance). No result is recorded here, and the watch has since moved on to 4.48.3.

### 1.3 Weather: non-ASCII strings rejected (fw ≥4.34.0)

- **The mismatch.** The fw validator `prv_strings_block_is_valid` (`weather_db.c:50-77`) walks the string
  block. Fork `WeatherAppEntity.kt:90` declares its length as `locationName.length + 2 + forecastShort.length
  + 2`, which counts UTF-16 chars, while `SLongString` writes UTF-8 bytes.
- **Effect.** "München", Nominatim names, or stoandl's own "—" fallback phrase (`WeatherSync.kt:443`) make
  the record `E_INVALID_ARGUMENT`. The row stays dirty with no error surfaced.
- **Fix.** Cherry-pick upstream `cf8f33e4` (helper `serializedWeatherStringsLength()`). Independently, make the
  `else` phrase ASCII ("Unknown").
- **Done with the `e6b5138e` bump, signed off (TESTING 5.33i).** `cf8f33e4` is in the fork's history. With the
  length in UTF-8 bytes the "—" phrase is valid, so it stays.

### 1.4 Weather: warning thresholds follow the watch's `unitsDistance` (fw ≥4.37.0)

- **The mismatch.** `weather_app_layout.c:435-518` converts the °C warning thresholds to °F when
  `unitsDistance` is Miles (the fw default), assuming the phone sent temperatures in that unit.
- **stoandl today.** It picks its unit from `weather.units` (`StoandlConfig.kt:73-74`, `WeatherSync.kt:233`).
- **Fix, and a single-source-of-truth cleanup.** Read the unit from
  `libPebble.healthSettings.first().imperialUnits` (the value `stoandl health profile units` already writes),
  and drop `weather.units` from config, schema, GUI and docs. This is what upstream `e501ff12` did.
- **Done, to be tested (TESTING 4.4–4.4c).** `WeatherSync` reads the unit from
  `healthSettings.imperialUnits` on every sync and re-fetches when it changes. It also writes that value to
  the watch when weather starts: libpebble3 syncs the units row only once something has written it, and
  reads an unwritten row as metric while the watch stays on Miles. `weather.units` is gone from config,
  schema and docs; a leftover line is ignored with a warning. The GUIs render the schema, so they drop the
  combo on their own; only stoandl-gui's mock daemon lists it by hand.
- **Refined since, signed off (TESTING §5.82).** From PebbleOS 4.45 weather follows the watch's own Temperature
  pref (`unitsTemperature`); Automatic and older firmware keep the distance units, as above.

### 1.5 Firmware check: backports hijack "latest"

- **Why.** Backport releases (v4.9.142.4, v4.27.2/3, v4.30.2/3, published 2026-09-11…15) use GitHub's default
  `make_latest`. `GithubFirmwareSource.kt:51` trusts `/releases/latest`, and the pre-release path takes list
  order (`:44-49`).
- **Fix.** Fetch `/releases?per_page=30` and pick the max semver among non-draft releases (pre-releases per
  config) that have a `normal_<board>` asset. `SEMVER` also truncates 4-part tags (`FirmwareControl.kt:366`).
- **Tests.** Include the PRF case: `needsUpdate` returns true for `isRecovery` (`FirmwareControl.kt:289-290`),
  so a PRF watch would have flashed the backport.
- **Done, to be tested (TESTING 5.11f, 5.11g).** `GithubFirmwareSource` reads `/releases?per_page=30` and
  takes the highest `FirmwareTag` among non-draft releases (pre-releases per `firmware.github_prereleases`)
  that ship a `normal_<board>` bundle; unversioned tags count only when no versioned release qualifies.
  `FirmwareTag` keeps all four numeric parts, for the tag and for the running version, so a watch on
  v4.9.142.3 is offered .4. `FirmwareLatestTest` covers the order, the backports, drafts, pre-releases,
  the board filter and the PRF case.

### 1.6 Smaller ones

- **Notification timeout.** A `notifWindowTimeout` below 15 s makes the notification vanish and cancels the
  vibe on every released fw; the fw clamp `2782836` is only on `main`. Enforce a 15 000 ms minimum in
  `WatchPrefsControl` (the fork's min is 0 at `WatchPrefEntity.kt:533`). The bump brings upstream `912fde2c`.
  - **Done with the bump.** libpebble3 `e6b5138e` has `NotificationTimeoutMs.min = 15 s` (`912fde2c`), and
    `WatchPrefsControl` range-checks every number pref against the pref's own bounds, so the floor has one
    source. `WatchPrefsControlTest` pins it for `settings set` and for `watch.*` pins. A value below 15 s
    already stored on a watch is not rewritten: `stoandl settings` shows it next to the `15000..600000 ms`
    range, and setting any valid value replaces it.
- **All-day events.** `ICalParser.kt:177` uses `atStartOfDay(ZoneId.systemDefault())`. The fw applies
  `time_local_to_utc` to all-day timestamps (`item.c`), so anchor to **UTC midnight**. Absolute-time VALARMs
  on all-day events (`:203-206`) need the same compensation.
  - **Done, signed off by daily use (TESTING 5.56a).** `ICalParser` anchors dates to UTC midnight and moves an absolute
    alarm on an all-day occurrence into that frame (its host-local wall-clock time, read as UTC); relative
    alarms already were frame-independent. `ICalParserTest` covers both across host zones, and
    `calendar dump` reads all-day dates in UTC.
- **`textStyle` (fw ≥4.38.1).** It now only seeds `notifTextSize` once (never `systemTextSize`); neither of
  those real keys is phone-syncable. Reword `packaging/stoandl.conf.example:93` and the pref description.
  Raising the missing whitelist entries with PebbleOS is worth a short issue.
  - **Done, signed off (TESTING 5.30b, a row of §5.5).** `conf.example` and `docs/configuration.md` say what
    `textStyle` sizes on each firmware (notifications up to 4.36, the whole UI on 4.37, the UI but not notifications on
    4.38.0, a one-shot notification seed from 4.38.1), and `WatchPrefsControl` appends that to the pref's
    description (libpebble3 has none), so `stoandl settings` and the GUI show it. The PebbleOS issue is not filed.
- **Dead backlight prefs.** `lightDynamicIntensity` and `dynBacklightMinThreshold` are rejected by every current
  fw, and each rejected row is resent on every connect (`BlobDB.kt:374-384`). Hide them with a small deny-list
  pre-bump, or just take the bump, which removes them. Drop the GUI section-rule special cases (`qml:75`,
  `settings.rs:53`).
  - **Done with the bump.** `e6b5138e` has neither pref (nor `langEnglish`, now the `language` enum). Both GUIs
    dropped their special cases (stoandl-gui `9f2d2d6`).
- **Built-in languages removed (fw ≥4.38.0).** Add a line to the `firmware update` flow and docs: users of
  built-in de/fr/it/es/pt/nl/ca/pl need a pack afterwards. The real fix is §5.1, now done (published packs
  behind `language.download`).
  - **Done, to be tested (TESTING 5.11h).** When an update crosses 4.38.0 (4.37.0 on asterix),
    `firmware check`/`update` print the note and the watch and desktop update notifications add a sentence;
    `docs/configuration.md` has it under Firmware updates and Language packs. The GUI adds
    a sentence to its update's confirm dialog, from the `dropslanguages` flag in the 8th field of the
    `CheckFirmware` `ok:` record (the rule itself stays in `FirmwareControl`).

---

## 2. Fork cherry-picks: no full bump needed

These are commonMain, self-contained, and a safer interim than the 517-commit bump.

**All done.** Every upstream commit below, and the `WatchPrefEntity.kt` diff, came with the `e6b5138e` bump (§3).
The fork-only patch became unnecessary: VibeScore 15–20 and `dndTouchBacklight` came from upstream with
`de47e36f` (`69ebabf5`, `5644b51c`). The fork adds the patterns' 4.38 option gate (`VIBE_SCORES_4_38`) and keeps
an enum code it doesn't know verbatim (`e1f3a531`), which fixes the display bug in the last row (TESTING §5.80,
signed off).

| Commit(s) | Fixes | Notes |
| --- | --- | --- |
| `90b9caa3` | v14 minute records, overlay kcal swap, bit-0 gate, `VERSION_FW_4_1` | §1.2. Also adds `HealthDataParserTest`. |
| `7de45f8a` → `42cbc5a4` | Watch sleep card (typicals, seconds-of-day) | Order matters. |
| `cf8f33e4` | Weather UTF-8 string length | §1.3. |
| `WatchPrefEntity.kt` diff `e4180ffc..433fef18` (185 lines, one file) | New prefs (QT schedule, `dndAutoDismiss`, `musicShowAlbumArt`, `lightPreset`, `lightDynamicMode`, `unitsWind`, `language`); removes the dead ones; notification-timeout min 15 s | Brings the new `ScheduleWatchPref` type, so `WatchPrefsControl` and both GUIs need the §4.1 work. Trim `WatchLanguage` to Custom/English for fw ≥4.38. |
| fork-only patch | `VibeScore` 15-20 (DoublePulseMedium, PebbleMorse, Heartbeat, DoubleTap, Wave, Imperial) + `dndTouchBacklight` | Upstream since `de47e36f` (above). The patterns exist only on Core boards with fw ≥4.38.0. Also fixes a display bug: a watch-picked id ≥15 decodes to the default, so a pinned `watch.vibeScore*` overwrites it. `dndTouchBacklight` needs no `minFirmware`: every whitelist since v4.9.179 has it. |

---

## 3. Bumping libpebble3: runbook

**Bumps so far.**

| Upstream base | When | Fork history | Hardware pass |
| --- | --- | --- | --- |
| `e6b5138e` (`433fef18` plus the ar_SA pack; 518 commits past `e4180ffc`) | 2026-09-29 | merged once, rebuilt as a linear history on `stoandl-bump`; old tip tagged `stoandl-e4180ffc` | [TESTING §5.33](TESTING.md), signed off by daily use; tip tagged `stoandl-bump-e6b5138e` |
| `ec2156cc` (plugins, app permissions) | 2026-10-15 | rebased; promoted to `stoandl` on 2026-10-20 | [TESTING §5.44](TESTING.md), signed off by daily use; tip `a17e32d5`, tagged `stoandl-ec2156cc` |
| `de47e36f` (362 commits) | 2026-11-26 | merged as `dd37ec6a` on `stoandl-bump-de47e36f`, plus the port's fork commit; a merge, so `stoandl` fast-forwarded to it (2026-11-30, with the feature run; the old tip is tagged `stoandl-ec2156cc`) | [TESTING §5.77](TESTING.md), signed off by daily use (2026-12-16) except rows h, n–o, s and x–z |
| `1117046d` (45 commits: Chat, hidden apps, calendar icons, `LibPebbleStrings`, the health-settings loop fix) | 2026-12-15 | merged on `stoandl-bump-1117046d`, the Room renumbering (58) and the JVM seams (strings, Chat, the router's `canReplyToDisplayedNotification`) in the merge commit; `stoandl` fast-forwarded to it on 2026-12-15; the old tip `1082b201` has no tag yet | [TESTING §5.97](TESTING.md), signed off by daily use (2026-12-16) |
| `7c25578be` (29 commits: Kotlin 2.5.0, iOS Chat; no expect, binding, `create()`, PKJS, plugin or Room change) | 2026-12-22 | one merge commit on top of `92fc355bf`; one conflict (`libs.versions.toml`), two test fakes, one line in the daemon | [TESTING §5.110](TESTING.md), open |

The runbook for `433fef18` (its file-by-file conflict table, the silent breaks, the daemon drift) is this
section in `git show d71897b:FIRMWARE-GAPS.md`.

**What changed with `de47e36f`, and why the runbook below is shorter.** Upstream dropped its jvm target, put
most of the library's API behind `internal` (`explicitApi()`, `d244beae`) and turned `LibPebble.watches` into
a `Flow`. Rather than re-publicise upstream declarations on every bump, stoandl now consumes the fork this way:

- **Friend compilation.** The daemon (main and test) compiles as a Kotlin friend of the fork's jvm module (KGP
  `friendPaths` in `build.gradle.kts`), so it sees `internal` declarations as before `d244beae`. Visibility churn
  costs nothing. The daemon still uses a public API wherever upstream has one. The pins it shares with the fork
  come from the fork's version catalog (`forkLibs`).
- **One host object.** Everything the daemon supplies to libpebble3 is a parameter of the fork's `JvmHost`
  (`jvmMain/.../host/JvmHost.kt`). It rides in `AppContext`, and only the jvm `platformModule` and the jvm
  actuals read it. `createJvmLibPebble(host)` (`host/JvmLibPebble.kt`) mirrors `LibPebble3.create`, but writes
  the host config into `LibPebbleConfigHolder` before the graph is built. There is no Koin override module,
  no pinned config flow, and no Koin in the daemon (`noKoinInDaemon`). The internal services the daemon reads
  are typed doors on the returned `JvmLibPebble`.
- **Tests.** Upstream's `src/androidHostTest` stays byte-identical and is compiled into jvmTest, minus a fenced
  exclude list in `libpebble3/build.gradle.kts`. The two tests the fork diverges from are twinned as
  `WatchManagerJvmTest` and `PPoGJvmTest`. jvmTest runs hermetic, on a throwaway `user.home`. `KoinGraphTest`
  resolves the whole graph through `createJvmLibPebble`. `ForkSurfaceTest` fails on any fork declaration that is
  `public` but not `public actual`.
- **Fork-owned jvm.** `jvmMain` has no upstream counterpart since upstream's `69cd6d81`, so it never conflicts.
  Its files mirror `androidMain` (`X.jvm.kt` at the package path of `X.android.kt`). Speex moved to `nonJvmMain`,
  because its binding has no jvm variant; on the JVM the daemon's libspeex decodes through
  `JvmHost.audioDecoder`.
- **Kept against upstream.** `WatchConfig.enablePlugins` is re-added (default `true`). Upstream's own gates from
  before `bf66a5be` come back as `// stoandl:` hooks in the plugin registry, its locker loader,
  `AppPermissions`, `NetworkGate`, voice and the locker, so `plugins.enabled = false` keeps its meaning. The
  verbatim unknown HRM code, the `minFirmware` gates and the Quick Launch action gates (Toggle Touch, Clear
  Notifications) stay too.
- **Fork-only store hooks.** Two `// stoandl:` hooks in `locker/Locker.kt`, which upstream changes often, carry
  the daemon's app store. The **pbw download gate**: `WatchConfig.pbwDownloadHosts` (`LibPebbleConfig.kt`, after
  `enablePlugins`; `null` = upstream's any host, empty = no download, a list = https to those hosts only, every
  redirect hop checked through `requestCheckingRedirects` on a client that doesn't follow redirects itself) read
  by `StaticLockerPBWCache.handleCacheMiss`, which takes a `WatchConfigFlow` for it; the daemon projects it from
  `store.enabled`/`store.sources` (closed by default). The **install door**: `Locker.installStoreApp` (behind
  `JvmLibPebble.installStoreApp`), a store's web `LockerEntry` through upstream's `asEntity`, its platforms from
  the `.pbw`, the `.pbw` cached under the store's version, local state kept on an update. At a bump, check that
  `handleCacheMiss` is still the only pbw download (`prefetchStaleAppUpdates` and the watch's AppFetch go through
  `getPBWFileForApp`), that `asEntity` and `insertOrReplaceAndOrder` keep their shape, and run
  `PbwDownloadGateJvmTest` and `StoreInstallJvmTest`.
- **Fork-only call hooks.** `// stoandl:` hooks in `PhoneControlManager.kt`, for hosts where one call can follow
  another (the daemon's `CallArbiter`): the watch gets the last call's End before another one's IncomingCall, which
  it ignores otherwise, and a wrist hang-up clears `currentCall` only if it still holds the call it ended. A
  button counts only for the call whose cookie it carries (`CallButton`; the firmware sends the cookie of the call it
  shows), so one pressed for a call that has just ended never answers or rejects the next. `WatchCallScreen` says which
  call the watch was really sent (the arbiter reads it through `JvmLibPebble.callScreen`). At a bump, run
  `PhoneControlManagerJvmTest`.
- **Fork-only protocol.** PebbleOS 4.47's dictation service retry (voice message `0x04`, setup flags bit 1)
  is the fork's alone: upstream had none at `de47e36f`. It lives in `ServiceRetryMessage` (`packets/Voice.kt`),
  `SessionSetupRequest.serviceRetry` and `voice/DictationServiceRetry.kt`, an internal context element
  around `TranscriptionProvider.transcribe`, whose signature stays upstream's. If upstream adds its own, take
  upstream's packet and keep `DictationServiceRetry` as the daemon's door to it. Next to it, `VoiceService`
  refuses a session type it can't serve (0x03 NLP) instead of throwing, and `WebSocketManager` dials on a
  no-redirect copy of the shared client.
- **Fork-only prefs.** PebbleOS 4.42's five Quiet Time schedule slots (`qtSchedule0` to `qtSchedule4`) are the
  fork's alone: `QuietTimeSlot`, `QuietTimeSlotWatchPref` and `WatchPrefType.TypeQuietTimeSlot` in
  `WatchPrefEntity.kt`, with `retiredFrom` keeping the weekday and weekend keys from slot firmware. `WatchPref` is a
  sealed interface, so the internal enum needs a branch in every exhaustive `when` (`WatchSettingsPlugin`, the
  daemon's `WatchPrefsControl`; upstream's app module, which stoandl never builds, would need one too). If upstream
  adds its own slots, take its type and keep the daemon's `quietslot` text on top.
- **Fork-only pins** (`gradle/libs.versions.toml`). `jvm-toolchain` stays 21 (upstream 17; the comment there says
  why). `kable` stays Juul's `com.juul.kable`: upstream moved to its own `io.github.coredevices.kable` in
  `7c25578be`, whose Gradle metadata names a `kable-core-jvm` that `maven.repebble.com` answers 404 for. Take the
  Juul release upstream's fork is cut from (`0.46.1-core.1` → `0.46.1`). `coredevices-speex` follows upstream, and
  since `6b8ce14` it is on `maven.repebble.com` only: the build reads its module and iOS metadata from there
  (nothing of it is in the jar). If that host is ever unreachable, pin `c61d18a` (Maven Central only) **and** take
  `includeGroup("io.github.coredevices.speex")` out of the `exclusiveContent` block in the fork's
  `settings.gradle.kts`; the pin alone gets a 404.
- **Fork-only Room version.** SpO2 (PebbleOS 4.42's 3-byte `spo2Preferences` record and the v14 minute
  record's `spo2_percent`/`spo2_quality`) is the fork's alone: `Spo2PreferencesValue` in `HealthSettings.kt` and
  `HealthDataEntity.spo2Percent`/`spo2Quality`. The rule: **fork Room version = upstream's latest + 1**, an
  `AutoMigration(upstreamLatest, fork) // stoandl` that adds the two columns, plus a manual
  `Migration(oldFork, newFork)` whenever upstream moves. Since the `1117046d` merge that is **58** = upstream 57
  + SpO2 (`AutoMigration(57, 58)`, `schema/…/58.json`) and `MIGRATION_55_58` (`Database.kt`, listed in
  `ROOM_MIGRATIONS`): the fork's old 55 (upstream 54 + SpO2, on phones before the merge) clashed with upstream's
  55 (`CalendarEntity.iconCode`), so the manual step adds upstream 55–57's columns and tables, and the SpO2
  columns only where missing. Room takes the furthest-reaching migration from a version, so it wins over
  upstream's `AutoMigration(55, 56)`. The old fork 55 schema is kept as `src/jvmTest/resources/room/fork-55.json`.
  `Room58MigrationTest` opens a fork-55 database (SpO2 kept), upstream's 54 and 55, and checks that 58.json is
  57.json plus exactly the two columns. At the next upstream version N: take upstream's schemas, set
  `version = N + 1`, move the `// stoandl` auto migration to `(N, N + 1)`, export the schema, add
  `Migration(58, N + 1)` (upstream 58..N's changes plus nothing for SpO2) to `ROOM_MIGRATIONS`, keep 58.json as a
  test fixture and extend the test. If upstream adds SpO2 itself, take its columns and record and keep the
  daemon's `spo2` profile rows on top.
- **No longer refreshed by a bump.** The language-pack catalog. Upstream deleted the in-tree list (`7cf80230`),
  and the daemon's `src/main/resources/language-packs.json` is a frozen copy whose `_origin` key names the
  commit. The published manifest is read on top of it, only behind the `language.download` opt-in (§5.1).

Verified offline for `de47e36f`:
- fork jvmTest: 119 classes, 666 tests;
- daemon: 86 classes, 594 tests, none skipped with libspeex present;
- `shadowJar`: `Multi-Release`, `Enable-Native-Access` and the merged `META-INF/services` are as before;
- a no-watch boot smoke: it migrated a v49 database holding two known watches to v54 with both rows intact,
  and CLI output stayed identical apart from the new watch-pref rows;
- a 150 s `dbus-monitor` run: no periodic calls. It caught a once-a-minute NetworkManager read that the
  port had introduced (upstream's `AppDataUsage` follows the network monitor for the whole process); that
  read is now signal-driven.

### The steps

`OLD` is the previous upstream base (`7c25578be` for the next bump), `NEW` the target.

1. **Back up first.** Run `stoandl backup` on every machine that will run the new jar, before it first starts.
   Room migrates one way: an older jar wipes `libpebble3.db` (`fallbackToDestructiveMigrationOnDowngrade`), and
   only `stoandl restore` brings the watches, locker and mutes back. Work in a scratch clone under
   `/home/vscode/.cache`, never in `/workspace` (bind mount).
2. **Merge.** Branch the fork and `git merge coredevices/master`.
   - jvmMain, nonJvmMain and `src/jvmTest` (the fork-only tests and the `*JvmTest` twins) never conflict
     textually.
   - For `src/androidHostTest` and `src/commonTest`, always take upstream.
   - Resolve commonMain conflicts against the fork's delta, which
     `git diff OLD HEAD -- libpebble3/src/commonMain` lists in full. Not every fork hunk carries a
     `// stoandl:` marker (about 160 of 210 from before `de47e36f` don't); every new hook does.
   - An upstream commonTest file that a fork test replaced is excluded in `libpebble3/build.gradle.kts`
     ("upstream commonTest exclude list"), never edited. Today that is only `HrmPreferencesTest.kt`.
   - Re-derive the Android gate in `settings.gradle.kts` from the catalog's AGP (AGP 9.5.x needs Gradle 9.6).
     New Android-only modules go inside it. Upstream's `:toolschemagen`/`:toolschemaannotations` stay out.
3. **Expects.** Run `git diff OLD NEW -- 'libpebble3/src/commonMain/**' | grep -n "expect "`. Each new or
   changed expect needs a jvm actual, `internal actual` unless its expect is public, and also a nonJvm one if
   it sits in a file the fork split. The jvm compile confirms it. A new commonMain dependency without a jvm
   variant goes to `nonJvmMain` (as speex did); check the Maven `.module` files. For an artefact Core Devices host themselves,
   also request the `-jvm` module and jar over HTTP: the `.module` can name one that was never published (kable).
4. **Platform bindings.** Run `git diff OLD NEW -- '*/androidMain/**/di/*' '*/iosMain/**/di/*'`. Each new
   binding goes into the fork's jvm `platformModule` if it is OS-level. If it needs daemon state or policy, it
   becomes a new `JvmHost` parameter plus the daemon's object in `PebbleIntegration.kt`. Never a JVM no-op for
   something the host owns. `KoinGraphTest` stays red until then, naming the type.
5. **`create()`.** Run `git diff OLD NEW -- '*/connection/LibPebble.kt'`. If `LibPebble3.create` changed,
   mirror it in `createJvmLibPebble`. Keep the holder update before anything resolves `LibPebble`;
   `KoinGraphTest.hostConfigWinsOverPersistedPreferences` fails if it moves. Since `1117046d` `create()` (and
   `initKoin`) also take `strings` (`LibPebbleStrings`, the watch-side text); `createJvmLibPebble` passes
   create()'s English default.
6. **Double bindings.** Run `git grep -n "single\|factory\|scoped" NEW -- '*/commonMain/**/di/LibPebbleModule.kt'`.
   Check that no type bound in `LibPebbleModule.jvm.kt` is now also bound in commonMain: that would be a
   silent Koin override. If one is, delete the jvm binding, or route it through an actual as `createTimeChanged`
   and `platformAudioFrameDecoder` are.
7. **PKJS.** Run `git diff OLD NEW -- '*/androidMain/assets/startup.js' '*/androidMain/**/js/*'`. Port the
   changes to `jvmMain/resources/pkjs/startup.js` (minus WebView-only realm and CSP code) and the host side to
   `GraalJsRunner`/`JvmPrivatePKJSInterface`/`PKJSModule.jvm.kt`. A new host method goes on the `PKJS_HOST_API`
   allow-list, and a member of an internal class keeps no modifier, or its mangled name falls off the list.
   Add a `GraalJsRunnerTest` case. Also diff upstream's commonMain `XMLHTTPRequestManager` and the network
   gate for changes `JvmXMLHTTPRequestManager` must follow (per-hop checks, data usage).
8. **Plugin switch.** Run `git diff OLD NEW -- '*/commonMain/**/plugin/*' '*/commonMain/**/permissions/*'`.
   A new path that runs plugin code, records a permission use or gates the network needs the `enablePlugins`
   hook its siblings have. `PluginSwitchTest` and `JsPluginHostTest` cover the existing ones.
9. **Host tests.** Run `git diff OLD NEW --stat -- '*/androidHostTest/**'`.
   - A new test that needs Android, or whose subject is in androidMain, goes into the exclude list with its
     reason.
   - For a twin, port upstream's delta into its `*JvmTest`.
10. **Defaults.** Diff `LibPebbleConfig.kt` and `WatchConfig`'s defaults. Pin any new egress or behaviour
    default to today's behaviour in `libPebbleConfigOf` (`pebble/LibPebbleConfigProjection.kt`), with a
    `LibPebbleConfigProjectionTest` case. `proactivelyDownloadAppUpdates=false` is the example. Egress stays
    opt-in.
11. **Gate the fork.** `:libpebble3:libpebble3:jvmTest` must be green, including `KoinGraphTest`,
    `ForkSurfaceTest` and `GraalJsRunnerTest`. The report must list the compiled androidHostTest classes and
    none of the excluded ones.
12. **Daemon.** Move the gitlink, then run `./gradlew test` and `shadowJar`.
    - Expect errors only for semantic or public-API changes.
    - If an `internal` declaration became `private` upstream, add a `JvmLibPebble` door or use the public API.
    - A daemon class that now exposes an internal type gets `internal` (EXPOSED errors).
    - Regenerate the GUI goldens with `STOANDL_UPDATE_GOLDEN=1 ./gradlew test --tests '*ConfigSchemaTest*' --tests
      '*WatchPrefTextTest*'` when prefs changed.
    - Re-check `SqliteNative` when androidx `sqlite-bundled` moves (CLAUDE.md).
13. **Smoke without a watch.** Boot the new jar on a private session bus over a copy of a real database, after
    the old jar. Compare the CLI read commands and the WARN/ERROR line sets of both. Check
    `prefs.xml`/`libpebble.settings` for the pinned values. Watch both buses with `dbus-monitor` for a few
    minutes: an idle daemon makes no periodic calls.
14. **Heartbeat layouts.** Not libpebble3's, but due at every bump and every firmware review: run
    `python3 tools/hb_layouts_from_source.py <PebbleOS>`, and again with `--ref origin/main`. The newest tag must
    appear in the size table (as a row's first release, or `--offsets <tag>` printing its map), else the tool is
    blind to it: 4.48.0 moved the struct and was skipped silently until the tool learnt to find it by content and
    to stop with `UNREADABLE <tag>`. A new release
    layout is the `M(...)` and `Layout(...)` lines `--kotlin` prints, plus its landmark row in
    `HeartbeatLayoutTest` (`--offsets <tag>`), the docs/heartbeat-metrics.md columns and its size in
    `SIZES` of `tools/hb_offset_check.py` (when @108–@202 hold there). The tool's collision check
    compares tags only: if an untagged build on the way sent the new `(size, version)` with other
    metrics, the row gets `fwChecked = true` (as 575 B / v3 has). An `UNRELEASED`
    layout at main gets no row: add it only from the first tag that has it, with that tag as `since`/`fw`, and
    keep its size in `unknownLayoutsAreRejectedNotMisdecoded` until then.
15. **Watch-pref whitelist.** Also due at every firmware review: diff the settings whitelist between the last
    reviewed tag and the newest. It is `fw/services/blob_db/settings_blob_db.c` up to v4.45.0 and
    `pebble/services/blob_db/settings_blob_db.c` from v4.46.0. A new key gets its first tag as `minFirmware` in
    `WatchPrefEntity.kt` and an entry in `WatchPrefMinFirmwareTest`. A new code in a pref's enum
    (`pebble/shell/prefs.h`, `alerts_preferences_private.h`) becomes an option, gated by `optionMinFirmware`
    when the key shipped before it. Upstream adds keys without a gate, so check its new prefs too.
16. **Hardware.** Run the bump's TESTING section, the backup row first. Push the fork branch and the gui
    branch **before** the stoandl commit that records them. Promote the fork branch to `stoandl` (a fast-forward
    for a merge) once the rows pass. Tag the old tip as the next bisect baseline.

Recurring cost after this shape: about 0.5–2 days plus the release's feature ports. That covers the commonMain
hook conflicts (the dominant part), one mechanical actual per new expect, one `JvmHost` parameter or
`platformModule` line per new platform binding, and one exclude line per new Android-bound host test.

**Offer upstream** (each would shrink the commonMain delta):
- `holdDisconnected`, `missedNotificationCatchUpMs`, `hostSuspending` and `WatchLinkActivity`;
- the datalog `itemType` default;
- the PPoG resend and resync;
- the dictation service retry, the voice session refusal and the WebSocket handshake that never follows a
  redirect.

---

## 4. Features the bump unlocks

### 4.1 New watch prefs: near-zero code

- **Zero code.** Bool/Enum prefs render generically: `dndAutoDismiss` (fw ≥4.37), QT weekday/weekend schedule
  toggles, `musicShowAlbumArt`, `lightPreset`, `lightDynamicMode`, `unitsWind`, `language`.
- **Needs work: the `schedule` type.** It needs a time-range widget in the Kirigami page (the GTK
  front-end was retired 2026-10-15). Until then it shows a read-only fallback row.
  - **Done, signed off (TESTING 5.33j).** The daemon lists and sets it (type `schedule`, `HH:MM-HH:MM`,
    `settings set` and `watch.*`). The GUI edits it as a validated text row under its `…Enabled` switch
    (stoandl-gui `9f2d2d6`).
- **Optional polish: done.** Each is a `requires` row (`WatchPrefText.requiresOf`) or a section there:
  - Show the schedule hours only while their toggle is on.
  - Hide the preset-managed backlight prefs unless `lightPreset = Advanced` (upstream app `0d3c8a93`).
  - File `units*` and `language` under Display (today they fall into "Other"). They have a section of their own,
    "Time, units & language".
- **HW check: answered.** Before PebbleOS 4.48 a phone-written `lightPreset` is only stored; from 4.48
  (`3af373d83`) it applies its bundle, so stoandl skips pins of the bundled keys while the preset isn't Advanced
  (TESTING §5.98, signed off).

### 4.2 Weather v4: ~1 d

**Done, signed off (TESTING §5.82).** The same Open-Meteo request fills the v4 days and hours for a watch that
takes the record (PebbleOS 4.39+ on the Time 2 and Round 2; wind in mph); older watches keep v3. The notes below
are the original plan.

After the bump the v4 record (minor 5) goes out automatically when the watch advertises bit 24, but with
sentinel extras. To fill it, extend the Open-Meteo request in `WeatherSync`. This is the same endpoint, so
there is no new egress:

- **Daily:** `apparent_temperature_max`, `uv_index_max`, `precipitation_probability_max`,
  `wind_speed_10m_max`, `wind_direction_10m_dominant`, `precipitation_sum`.
- **Hourly:** `uv_index`, `relative_humidity_2m`, `visibility`.
- **Other request parameters:** `forecast_days = 7`, and **always `wind_speed_unit = mph`** (the watch converts).

Map them into the record:

- **Hourly slots:** today's and tomorrow's 24 location-local slots.
- **`utc_offset_seconds`:** divide by 60 into `locationUtcOffsetMin`.
- **Day 0:** put `wmoCode`, humidity, visibility and precip sum on `daily[0]`.
- **Location:** pass lat/lon.

The firmware's `weather_db_v4_example.md` maps every field. This also brings back the storm/hail/fog/UV warning
meaning that today's `WeatherSync.kt:418` (thunderstorm → HeavyRain) loses.

### 4.3 Album art: ~1–1.5 d

**Done, to be tested (TESTING 5.45, 2026-10-15).** Local art only (the player's `file:`/`data:` `mpris:artUrl`;
no download, decided with the user), decoded once by `imaging/AlbumArt`, ImageIO as the decoder, the APKBUILD
on `openjdk25-jre` for JPEG. The firmware asks only from 4.36 on emery/gabbro with `musicShowAlbumArt` on;
the notes below are the original plan.

- **Wire path.** The watch pulls over Imaging endpoint `0x35` (AlbumArt), and only on emery (166×166) and
  gabbro (260×260). It asks only when all three hold: `musicShowAlbumArt` is on, the phone advertises
  SupportsImageFetch (17), and something is playing.
- **commonMain handles the rest.** `MusicControlManager` registers the handler when
  `supportsAlbumArt == true`. `ImageEncoder.encode(argb, w, h)` does the 16-colour median cut + dither against
  a measured Time 2 palette.
- **Host work:**
  - Read `mpris:artUrl` per player (`MprisMusicControl.kt:274-289` doesn't today).
  - Load it: `file://` and `data:` are local; `http(s)://` needs its own opt-in key, default off.
  - Decode, centre-crop and bilinear-scale, then encode.
  - Emit `albumArtUpdated` when the art URL changes mid-track.
  - Advertise SupportsImageFetch via a `PhoneCapabilities` override.
- **The crux is the decoder.** stoandl avoids AWT/ImageIO for the musl headless JRE (`PngEncoder.kt:10-13`).
  Options:
  - ImageIO headless, verified on the phone
  - a pure-JVM decoder dependency
  - shelling out to `magick`/`ffmpeg`, like `SystemVolume` does
- **No `music.album_art` host key.** The watch pref is the switch; a host key would duplicate it.

### 4.4 Notification images: ~2–3 d, shares the decoder with §4.3

**Done, to be tested (TESTING 5.45, 2026-10-15).** `notification.images` (on/off, default on, decided with the
user), attachments only: an extension's `image`, the first image file in `x-kde-urls`, a Chromium body `<img>`
on Plasma; never avatars. `NotificationImageStore` keeps a ≤300 px PNG per item. Firmware minimum is 4.35.0,
not 4.36 (`a0f41c0eb`). The notes below are the original plan.

- **Wire path.**
  1. The notification carries `TimelineAttribute` ImageAspectRatio `0x34` (gated on the watch's
     SupportsNotificationImages, bit 18).
  2. The watch then pulls the image over `0x35` via a `NotificationImageProvider`.
- **Host work:**
  - Capture D-Bus `hints` in `DbusNotificationMonitor` (today discarded at `:153`): `image-path` first, then
    `image-data` (`iiibiiay`), then maybe `app_icon`.
  - Keep a small disk cache keyed by item id, and implement the provider.
  - Set the aspect-ratio attribute in `WatchNotifier`.
  - Add a `notification.images` key, default off: bandwidth, and privacy (photos).

### 4.5 Firmware update improvements, and one hazard

- **Free with the bump:**
  - CRC check against the `.pbz` manifest (`4224d7ba`).
  - Watch-side resume on a manual re-run (`c9894f45`).
- **Auto-resume on reconnect: done, to be tested (TESTING 5.109).** Upstream's resumer (`maybeAutoResume`) covers
  only `updateFirmware(FoundUpdate)`, its own downloads; stoandl sideloads everything. The fork records a sideload as
  `Interrupted` too (`installSideload`) and resumes it on its own rules (`resumeSideload`), since upstream's don't
  fit: its `running >= target` drops a downgrade or a reflash, its resume needs an offset the watch can't report
  once the firmware object is complete, it doesn't count attempts, and it would download a missing file from an
  empty URL. The same bundle, the firmware it began on or recovery, 5 resumes; a failure with the link up clears the
  record after 5 s; `AutoUpdate` is left to `FirmwareControl` (window, 3 starts) as `Postponed`, except in recovery,
  where it resumes like the others. `FirmwareStatus` says
  `interrupted:` from that one record (`JvmLibPebble.pendingFirmwareInstalls`). Tests: fork
  `FirmwareSideloadResumeTest`, `FirmwareInterruptedTest`, `FirmwareAutoUpdateTest`.
- **⚠️ Downgrades (`2461f781`).**
  - **What happens:** sideloading an *older* `.pbz` on a dual-slot watch (obelix/getafix) reboots it into PRF
    without transferring anything, and stoandl maps that to "reboot:" = success.
  - **Then:** stoandl's own `needsUpdate` is true in PRF, so it offers the **latest** release and one tap
    undoes the downgrade.
  - **Fix:** a distinct status, remember the pending `.pbz`, suppress the latest-release offer while it is
    pending, and re-sideload it in PRF.
  - **Implemented with the bump (daemon), to be tested (TESTING 5.11e):** `FirmwareStatus` reports
    `prf:<version>`, `FirmwareControl` re-sideloads the `.pbz` when that watch reconnects in PRF,
    `UpdateFirmware` answers `busy:` and `maybeNotify` stays quiet meanwhile, and the CLI follows the flash
    across the reconnect. The GUI follows the `prf` phase through the reconnect and shows "Rebooting into
    recovery to downgrade…" (stoandl-gui `017a83f`).
  - **Since `de47e36f` libpebble3 owns the recovery step** (upstream `5f24440b`, `PendingFirmwareInstalls`): it
    reboots into PRF, installs the slot-0 build there itself on the reconnect, and ends a watch that came back on
    its normal firmware as an `Idle` failure. stoandl's own re-sideload is deleted (it would have flashed a
    second time). `prf:` now comes from `WaitingForReboot.viaPrf`; `UpdateFirmware` and `SideloadFirmware`
    answer `busy:` for as long as the watch's own update state is active. The back-on-normal `failed:` text is
    libpebble3's. Fork `FirmwareInstallViaPrfTest` covers both paths. To be tested again: TESTING 5.11e, 5.77h.
- **Avoid sideloading v4.44.0.** Its Service Changed indication (PebbleOS `9b582517f`, reverted in 4.44.1)
  can drop the subscriptions to the connectivity and battery characteristics, so notifications or the battery
  level can stop until the next reconnect. The online update never offers it (it takes the newest release);
  only a manual `firmware sideload` of that `.pbz` lands on it.
- **Avoid sideloading v4.48.0 or v4.48.1 over ≤ 4.47.x.** They report the watch unfaithful once (PebbleOS
  `2addfe1ae`, fixed in v4.48.2 by `e89d4912d`), which wipes and re-sends every BlobDB. **Avoid 4.48.0–4.48.2**
  altogether: a PPoGATT service registered just as the link comes up isn't looked for again (fixed in v4.48.3,
  `22900ba56`); stoandl recovers through `NegotiationFailed` and a reconnect (~20 s). The online update takes the
  newest release. Hardware rows: TESTING §5.105.
- **Optional anywhere: digest check.** The GitHub API returns `digest: sha256:…` per asset; verify downloads
  with it. This needs no bump.
  - **Done, to be tested (TESTING 5.11i).** A download is checked against GitHub's asset digest or the cohorts
    `sha-256` (`FirmwareBundle`) before it reaches the watch.
- **eng-dash (`dash.repebble.com/api/ota/latest`).** An optional opt-in source that gives release notes and
  staged rollout, but sends the watch serial. Nightlies are published only there (track `nightly`, by PebbleOS'
  `nightly.yml`), not on GitHub, so the GitHub source never offers one. Not done.

### 4.6 Also in the bump

All of these came with `e6b5138e`. The zero-code ones need nothing from stoandl (TESTING §5.33, signed off, covers
the ones a user sees); of the others only the reminder vibe is done.

- **Zero code:**
  - calendar reminders' Dismiss/Snooze menu (`d1cffc9e`) and re-sync-on-edit (`9672cdd0` + `5ee093d0`)
  - PKJS timeline pins keeping all layout attributes (`e01bfa89`, `7aaea16`; this is what makes 4.38.1's larger
    sports cards show anything)
  - PPoG/protocol-runner no longer wedging on slow consumers (`29ffc7cf`)
  - PutBytes race fix (`1a0e0b54`)
- **Needs a `WatchConfig` knob:** calendar reminder vibe override (`77344fc2`). Done: `calendar.reminder_vibe`,
  projected as `overrideCalendarVibePattern` (TESTING 5.43b, signed off).
- **Dev connection:** `startDevConnection(forceLan)` could replace the `lanDevConnection` pin. Not done.
- **QEMU emulator transport** (`38fd4c68`, `2b038eb1`, commonMain). v4.38.2 releases ship `qemu_*` images, and
  the fw's serial carrier survived the NimBLE-everywhere change. A `stoandl qemu connect host:port` would give
  **hardware-free testing in this BLE-less sandbox**: notifications, prefs, weather, PKJS. Not done.
- **Reverse PPoG v2** (`45894a23`; fw ≥4.24.0, all Core boards on 4.38). The watch hosts PPoGATT, so BlueZ is
  only a GATT client. That could retire the peripheral GATT app and its suspend/re-register wedge class for
  Core watches. Experimental knob, heavy HW testing. Not done: forward PPoG stays pinned
  (`useReversedPpogV2 = false`).

---

## 5. Host features independent of the bump

### 5.1 `pebbleos-translations` language packs

**Done, to be tested (TESTING 5.77y; review 7's additions 5.103).** fw 4.38.0 removed every built-in non-English
language; translations now live in `coredevices/pebbleos-translations`, one universal `.pbl` per locale plus a
`manifest.json` (schemaVersion 1; per locale `version`, `url`, `sha256`, `size`, `translatedStrings`, …). The
official app (upstream libpebble3's `pebble/` module) reads that manifest since `62945596` (#278); `7cf80230`
moved the remaining legacy list to the server.

- **Fetch.** `PublishedLanguagePacks.kt` asks for
  `github.com/coredevices/pebbleos-translations/releases/latest/download/manifest.json` (not the rate-limited
  API) only while `language.download` is on. It is cached under `~/.cache/stoandl` for 12 h, revalidated with the
  `ETag`, and kept across a restart; a failed fetch keeps the last good manifest and backs off. Each entry is
  checked as upstream checks it, and a malformed one is left out. A download is checked against the entry's size
  and SHA-256 before libpebble3 installs it.
- **Merge.** `LanguageControl.catalog()` merges the published packs over the frozen `language-packs.json`
  (`LanguagePackCatalog.withPublished`, `forWatch`) by locale, not by version (Rebble's `de_DE` is v34, its
  published successor v2): on a Core watch the published pack wins; on a classic watch the frozen pack wins and
  a published one only adds a locale the frozen copy lacks (older firmware may use strings the current packs
  dropped).
- **What is published.** Read the list from the manifest at runtime (`stoandl language list`): stoandl keeps no
  frozen list of it. Release `packs-49463004340-1` (2026-12-15) has 21 packs, among them `uk_UA` (v10).
- **Added with review 7.** The manifest's `legacyLanguages` checksums are frozen into
  `language-packs.json`, so every catalog pack is checked on download; `language.auto_update` moves a watch's
  pack to a newer published version (upstream `6a274a85`, reimplemented); English font packs (`en_TW`, `en_SA`,
  `en_IL`) are added without switching the watch's language.
- **Carry-forward.** Arabic UI is still only kaluaim's `ar_SA`: `en_SA` is English UI with Arabic glyphs.

### 5.2 Quick Launch actions

**Done; signed off (TESTING 5.5q, 5.5r, 5.77r), but "Nothing" and the `off` label are to be tested (5.5s).** `QuickLaunchActions` (`WatchPrefsControl.kt`) names
libpebble3's `SystemAppIDs.SYSTEM_SHORTCUTS`: Quiet Time, Backlight, Motion Backlight, Airplane Mode, Timeline
Past/Future, Toggle Touch and, since `de47e36f`, Clear Notifications. The GUI's dropdown offers them. Toggle
Touch is registered only under `CONFIG_TOUCH` (obelix = emery, getafix = gabbro; v4.39.0
`system_app_registry_list.json` id −102). stoandl offers it only for such a watch on ≥4.39.0, and the fork's
`QuickLaunchActionSupport` doesn't send it to any other watch; it also keeps Clear Notifications off firmware
before 4.38.0. "Nothing" is the fork's `QUICK_LAUNCH_NOTHING_UUID`, gated the same way and kept out of
`SYSTEM_SHORTCUTS` (the Watch State plugin launches those); `QuickLaunchActions` appends it. The GUI words `off` as
"Unassigned". Upstream's Watch Settings plugin still says "Nothing" for a cleared button in its result text.

What the watch does (fw `watchface.c`, the same in 4.37.0, 4.38.0 and 4.48.3):

| Gesture | `off` | Nothing (≥ 4.38.0) |
| --- | --- | --- |
| Hold Up/Down/Select/Back | opens the Quick Launch setup | nothing |
| Tap Up/Down, the combos | nothing | nothing |

- **The gap (as found).** stoandl resolves quick-launch values only against the locker, so no *action* is selectable, and
  the defaults render as raw UUIDs.
- **Sketch.** A static name ↔ UUID table: Quiet Time, Backlight, Motion Backlight, Airplane Mode
  (`SystemAppIDs.kt:27-30`), Timeline Past/Future (`:23-24`), Clear notifications
  `d9c0d758-54bd-45b1-99ac-2a3a889350c9`, Nothing `de6da17f-1a10-4725-adbb-1efc22e43f04` (fw ≥4.38.0), and
  Toggle Touch `5cc5a4e8-150d-4ec3-9afc-965e3fdec3c3` (fw ≥4.39.0, touch boards only; review 6).
  Consult it in `resolveAppUuid`/`appName` (`PebbleIntegration.kt:1353-1357`) and list it in `allowed`.
- **GUIs.** Add an "Actions" group, and label `off` honestly: it means "Unassigned", which on a hold button opens the QL menu.
- About 30 lines + the GUIs.

### 5.3 Music

**Done, to be tested (TESTING 5.43c–d, 2026-10-15).**

- **Handle MPRIS `Seeked`.** Position emits no `PropertiesChanged`, so desktop seeks leave the watch's progress
  wrong. The fw re-polls (`GetAllInfo`) only on connect. `MprisMusicControl` re-reads the player on `Seeked`.
- **Seek instead of skip.** When a player can seek but not skip (podcasts, audiobooks), seek ±15 s, and
  `skipSeeksWithinTrack` gives the watch its FF/rewind icons (`skipSeeksWithinTrack()`, `MprisSkipTest`).

### 5.4 Health

- **Health profile toggle.** Expose `hrm_activity` (`hrmActivityTrackingEnabled`) in `Get/SetHealthProfile`;
  it drives 4.38's scene-adaptive activity HR. Done, to be tested (TESTING 5.54a).
- **Live HR: dropped (review 6).** Not possible: NimBLE, which every Core board runs since 4.38, implements no GATT
  Heart Rate Service (fw `e0ef66a3b`), so no `0x180D` is exposed. The original note follows for the record.
  Live HR via the watch's standard GATT Heart Rate service `0x180D`/`0x2A37`: 1 s notify, a per-device
  on-watch permission prompt, HRM watches over BLE only. Implement BlueZ-direct from the daemon, or as a fork
  `HrmWatcher` modelled on `BatteryWatcher`. Default off (battery).
- **"Watch fully charged" desktop alert** (`alerts.battery_full`), from battery level. The GATT level is
  BLE-only; Classic watches need the heartbeat SoC. Done, to be tested (TESTING §5.53).

---

## Already handled: evidence

- **Weather v3 on the new app.** `weather_db.h:18-33,200-202`: fw ≥4.34.0 parses v3 and v4 on purpose. v3 just
  shows fewer fields.
- **`hrmPreferences` migration (fw 4.38.0).** The fork writes the 3-byte record version-gated
  (`HealthSettings.kt:88-92,249-261`).
- **Screenshot colours (4.38.1).** A fw compositor-freeze/DMA fix; the wire is unchanged.
- **GitHub release assets.** Still attached. eng-dash publishing (`b23a71ec`) was added *alongside*;
  `getafix_evt` bundles were dropped (pre-production board).
- **Long-track progress bar.** A fw 32-bit overflow; stoandl's µs → ms conversions are fine.
- **Health on any Quick Launch.** It is a locker system app, so the GUI lists it.
- **`.pbl` install flow.** Unchanged by the fw i18n rework (PutBytes FILE `lang`).
- **Notification send/dismiss contract.** Unchanged upstream: `sendDeletions = false`, `insertOrReplace`,
  action dispatch. An insert for an item the watch still has is a status change, never an update: `notif_db_insert`
  (`notif_db.c`) sets the status, drops the new body and takes the item off the screen, the same from v4.9.9 to
  v4.48.3 (read from source, not seen on a watch). So a notification is sent once, complete.
- **Watch capability flags.** Unchanged v4.36.2 → v4.38.2. Bits 17, 18 and 24, which the fork lacked then, came
  with the bump.

---

## Environment: why the bump wasn't attempted, and the fix

- **The symptom.** During review 5 the container hit `pids.max = 512`: 487 zombie `git` processes, all children
  of PID 1.
- **Why zombies pile up.** In this container **PID 1 is `claude` itself, and it never reaps orphaned
  grandchildren**.
- **Where they came from.** The two `blob:none` partial clones under `.cache` run a lazy `git fetch` on every
  `git show` of an unfetched blob. Each fetch triggers auto-maintenance, which *detaches* by default and is
  orphaned onto PID 1. The research agents ran hundreds of such commands.
- **Effect.** Gradle (hundreds of threads) cannot start, and agents' shells fail with EAGAIN. Only a container
  restart clears it.
- **Fixes applied:**
  - `gc.auto = 0`, `maintenance.auto = false` and `*.autoDetach = false` in both clones' `.git/config`.
  - `git config --system {gc,maintenance}.autoDetach false` in `.container/Dockerfile`, so maintenance runs in
    the foreground and is reaped by its parent.
- **Longer term.** An init that reaps (for example `docker run --init`/tini as PID 1) would fix the whole class,
  but the base image and entrypoint are outside this repo.
