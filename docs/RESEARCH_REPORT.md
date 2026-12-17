# JupiterXonnect Deep-Dive Research & Evolution Report

> **Research Date:** December 17, 2026  
> **Codebase Audited:** `JupiterXonnect` (`v0.4.1`, `versionCode = 19`, commit `98976fc` — `63/63` JVM unit tests passing across 10 test suites)  
> **Target Hardware:** 2025 TVS Jupiter 125 SmartXonnect (`JUPITER_U566`, `vehicleModel = 163`, `theme = 2`)  
> **Scope:** Full re-audit of the `98976fc` v0.4.1 release against `sameeramperera/Disha` (`v1.6.0`), `TVSRideCompanion` (`v4.1.9` + Dec 17 commits through `a063076`), `ntorq-console` (`fd0bac6`), direct Jupiter peers (`maddyride`, `jupiter-iq`, `itvs-connect` / `JupiterRideCompanion`), 15 additional TVS community repositories, and Android 14–16 platform documentation.

---

## Executive Summary

Commit **`98976fc`** (`v0.4.1` *"Nav, Calling, Voice Assistant & Songs Primary Architecture Overhaul"*) substantially strengthened `JupiterXonnect`:
- Separated core subsystems into clean packages (`dev.jupiter.xonnect.nav`, `dev.jupiter.xonnect.calls`, `dev.jupiter.xonnect.voice`, `MediaSessionTracker`).
- Switched the default handlebar mode to **`Songs Primary`** with release-anchored `1.2 s` multi-tap detection (`ClusterSwitchGestureTracker`), `2.4 s` sustained hold across `>= 2` frames for Gemini, call priority isolation + `2.2 s` post-accept bounce guard (`HandlebarSwitchRouter`), and BAL-aware assistant targets (`VoiceAssistantLauncher`).
- Upgraded **Section 4 (`Now Playing & Audio`)** with `60.dp` album art, clean app-name badges, live `mm:ss / mm:ss` animation, smart `>3.5 s` `Previous` rewind handling, `0x5B 0x61` album metadata, optional app-source suffix in `0x63`, experimental `U577` `mm:ss` bytes in `0x5B 0x60`, and automatic Nav/Call suppression (`HELD`).
- Split out dedicated **Analytics** (`AnalyticsTab.kt` daily/weekly/monthly views) and **Settings** (`SettingsTab.kt` with Bluetooth scan, readiness checklist, and an inner BLE frame log screen) tabs, and brought `README.md`, `CHANGELOG.md`, `docs/PROTOCOL.md`, and `docs/HANDLEBAR_AND_MEDIA_FAQ.md` up to `v0.4.1`.

However, re-auditing **`98976fc`** line-by-line alongside **21 TVS community repositories** (including Dec 17 17:09–17:35 fixes in `TVSRideCompanion` and `ntorq-console`) exposes **16 concrete bugs and edge cases** inside `JupiterXonnect` (several **newly introduced in `98976fc`** alongside unfixed P0/P1 items), **8 protocol & platform discoveries**, and **10 high-impact upgrades**.

### Top 5 Takeaways
1. **Fix silent data-loss & hardware frame bugs (`P0` still open in `98976fc`):** `RideDatabaseHelper.listRides()` still caps at `LIMIT 200` (truncating analytics/ZIP backups and causing duplicate startup CSV imports above 200 rides), `file_paths.xml` still omits `synced_photos/` (breaking photo share), and `calibrationUpdate0x73()` still reverses and right-aligns bytes into corrupted hybrid payloads.
2. **Patch new `98976fc` gesture/media edge cases & stale test buttons:** Releasing `1.2 s` quiet gap leaves only `~200 ms` slack on `1 Hz` frames; `pollTimeout()` stalls forever if a single `swCode == 4` packet arrives and goes silent; `HandlebarSwitchRouter` can fire a false rising edge when a call ends while `4` is still latched; `sendTrackTimeIn0x60` + `>16`-char titles turns Section 4 into a 4-frame GATT burst every `1.0 s`; and home/settings still carry manual "Send Turn" / "Test Incoming Call" / "Test Gemini" test buttons.
3. **Eliminate overnight battery drain (`PARTIAL_WAKE_LOCK`) & Android 15 CDM traps (`P1`):** `RideForegroundService` still holds an un-timed `PARTIAL_WAKE_LOCK` across infinite `30s` parked reconnect loops. Adopting hardware `CompanionDeviceManager` presence wake-up (noting **`TVSRideCompanion`'s Dec 17 discovery that Android 15 requires `<uses-feature android:name="android.software.companion_device_setup" />` without `android:required="false"`**) + an Android Quick Settings `TileService` (`Disha`, `RideLink`) eliminates standby drain cleanly.
4. **Upgrade Navigation resilience & Cluster Status (`0x5A 0x4E` & `0x5B 0x4A`):** Add **`RideNotificationListener.requestRebind()`**, **`MapsNotificationListener`-style 60s reconnect replay**, `180s` screen-off Maps watchdog (`TVSRideCompanion v4.1.8`), **`rows = 1`** in `NavClusterSender`, unread missed calls (`0x4A[10]`), dynamic cell signal/network/temp bytes (`0x4A[2,4,11]`), `< 1000 m` arrow countdowns (`LFT<- 500M`), and optional `0x5C`/`0x5D` weather & city pushes.
5. **Make logs phone-loss proof:** Enable `android:allowBackup="true"` with scoped rules, upgrade `writeCombinedZip()` + add a scheduled SAF writer with `Disha`'s empty-app guard, or add background Google Drive / Firebase / Supabase cloud sync (`RideLink`, `maddyride`).

---

## 1. Benchmark Landscape: `Disha` & 20 Community Repositories

All repositories below were cloned or queried via GitHub CLI (`2026-11` through `2026-12-17`).

### 1.1 Deep-Dive on `sameeramperera/Disha` (`v1.0.0` -> `v1.6.0`, Updated `2026-12-14`)

| Release | Notable `Disha` Changes | Key Files / Pattern | Value for `JupiterXonnect` |
|---|---|---|---|
| **v1.6.0** *(Dec 14)* | Stone & cobalt dark/light redesign, floating pill bottom bar, 270° Home speed arc beside next turn, Tabler vector icons (`tb_*.xml`), custom bike photo (`BikePhoto.java`), record detail sheet + pencil edit | `MainActivity.java`, `BikePhoto.java`, `LineIcon.java` | Clean dark/light contrast, rider bike photo on Home/Garage, clean record detail drawer |
| **v1.5.0** *(Dec 10)* | Dual **odometer-based** (`500 km` ahead + overdue) and **date-based** (day-before `AlarmManager`) service reminders with high-priority notifications | `ServiceReminder.java` | `JupiterXonnect`'s `ServiceCountdownCard` is UI-only today and never triggers alerts |
| **v1.4.0** *(Nov 29)* | In-app About card showing version code/name + GitHub release link | `MainActivity.java` | Useful for sideloaded APK tracking |
| **v1.3.0** *(Nov 29)* | **Quick Settings Tile (`BikeTile`)** (`TileService`) to 1-tap connect/disconnect (prompts Bluetooth enable if off) | `BikeTile.java` | Instant connect/disconnect from notification shade before putting on gloves |
| **v1.2.0** *(Nov 28)* | Bounded 600-point adaptive-step **`SpeedTrace`** (`5s -> 10s -> 20s...` downsampling) + manual **"End Ride"** button | `SpeedTrace.java` | Prevents CSV/memory bloat on long rides + lets rider split segments cleanly |
| **v1.1.0** *(Nov 25)* | Daily/on-demand file **`AutoBackup`** (`AlarmManager` + `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`), CSV export, delete-all, chart scrub bar, ride pagination (`10`/page) + date filter | `AutoBackup.java`, `Backup.java`, `CsvExport.java` | Empty-app guard (`if (Backup.counts(c).none()) return`) stops a fresh install from overwriting cloud/SAF backups |
| **Core Protocol & Reliability** | `MapsListener.rebind(Context)` (`NotificationListenerService.requestRebind()`), `TvsProtocol.status()` byte `14` on `0x5A 0x4E` (`0/1/3/4/5/8`), `roundaboutCode()` 45° clockwise exit mapping, `LogRedactor` privacy scrubber | `MapsListener.java`, `TvsProtocol.java`, `LogRedactor.java` | Self-heals `NotificationListenerService` after APK installs + documents `0x5A 0x4E[14]` |

### 1.2 Full Ecosystem Comparison Matrix

| Repository | Target Vehicle(s) | Latest Pushed | Stack | Standout Strengths & Verified Findings |
|---|---|---|---|---|
| **[`sameeramperera/Disha`](https://github.com/sameeramperera/Disha)** | TVS Raider 125 | `2026-12-14` (`v1.6.0`) | Java (no-Gradle) | `BikeTile` QS tile, `AutoBackup`, `ServiceReminder`, `SpeedTrace`, `LogRedactor`, `requestRebind()`, `0x5A 0x4E[14]`, stone/cobalt UI |
| **[`athulkrishna2015/TVSRideCompanion`](https://github.com/athulkrishna2015/TVSRideCompanion)** | Ntorq, Jupiter, Raider, iQube | `2026-12-17` (`a063076`) | Kotlin / Compose | **Dec 16–17 captures & fixes:** `<uses-feature android.software.companion_device_setup>` must keep `required="true"` on Android 15; non-re-arming `CONNECTING` reconnect + infinite mid-route retry; persistent `60s` (`2s x 30`) reconnect notification replay; `< 1000 m` arrow countdowns (`LFT<- 500M` / `RGT-> NOW`) & `1.5s` scrolling street `>= 1000 m`; `0x4A[10]` missed-call counter (`"N MISSED CALLS"`); `rows=1`; `180s` screen-off Maps watchdog |
| **[`athulkrishna2015/ntorq-console`](https://github.com/athulkrishna2015/ntorq-console)** | Ntorq cluster emulator | `2026-12-17` (`fd0bac6`) | Python + `dbus-fast` | Digital BLE peripheral + SVG dash clone; Dec 16–17 verified `0x5C` (place), `0x5D` (weather w/ `°`), `0x5A F1` date `9..11`, TI `C+40` temp on `0x18`, blank `0x5A 0x4E` (`active=0`) liveness clear, and `0x5A 0x4E[14] = 5` across 2485 live frames |
| **[`Maady012/maddyride`](https://github.com/Maady012/maddyride)** | **TVS Jupiter 125 DT** | `2026-12-16` (`v1.0`) | Kotlin / Compose | **Direct Jupiter 125 peer:** `ClusterWeatherBridge` (`0x5C`/`0x5D`), `SupabaseCloudSync`, `TvsCloudApi` (VIN + TVS service history), `CompanionDeviceManager`, OSRM routing + TTS, speed-colored GPS trace, `0°C` scooter-off filter, `jupiter-bench.py` + `scoot-sim` |
| **[`ashishsing112/jupiter-iq`](https://github.com/ashishsing112/jupiter-iq)** | **TVS Jupiter 125** | `2026-12-11` (`v0.31.2`) | Java + Room/SQLite | **Direct Jupiter 125 peer:** Documented `10.9s` silent-link drop (`status=19`), pre-write 18-byte `5A 10` frame, `30ms` TVS Connect first-write timing, `"Not a ride"` walk filter + Undo, `"Lend to TVS Connect"`, warm-up & speed-band mileage curves |
| **[`udayabharathi-t/itvs-connect`](https://github.com/udayabharathi-t/itvs-connect)** *(built on [`overclock98/JupiterRideCompanion`](https://github.com/overclock98/JupiterRideCompanion))* | **TVS Jupiter 110** | `2026-08-19` (`v1`) | Kotlin + Room | **Jupiter 110 baseline comparison:** Documents AES-CTR `0x9A 0xF2 -> 0x9A 0xF1 0x50` auth (mandatory on Jupiter 110, unused on 2025 `U566`), `0x54` inbound media cmd vs `0x6B`, `0x19[7]` IFE (vs `[9]` on `U566`), and `>= 3` packet button-hold framing |
| **[`ArunPrakashG/twistgrip`](https://github.com/ArunPrakashG/twistgrip)** | Apache RTR 310 + TVS | `2026-12-16` | Kotlin + Swift + Rust | `CompanionDeviceManager` auto-start, `Watch.kt` safety rulebook, `InsightMath` (rev bands, upshift RPM, engine braking), `RecordBook` streaks, `.gpx` export, Tasker/Routines intents, Wear OS watchface, Sunlight UI, group-ride backend |
| **[`aiyu-ayaan/RideLink`](https://github.com/aiyu-ayaan/RideLink)** | Ntorq 125, Raider, SmartXonnect | `2026-12-08` (`v1.3.0`) | Kotlin / Hilt / M3 | Firebase Firestore + `WorkManager` conflict resolver (`Merge`/`Use Cloud`/`Use Phone`), live cell signal (`requestCellInfoUpdate`), `0x5B 0x9C` social checksum, `CareNotifier` (`geo:0,0?q=petrol`), `ConnectionTileService`, 22 locales |
| **[`mohammed-Araf/TVS-Ronin-App`](https://github.com/mohammed-Araf/TVS-Ronin-App)** | TVS Ronin | `2026-12-01` (`v0.6.15`) | Kotlin | Connect sequence (`0x52 x3 -> 0x4A -> 0x5C -> blank 0x4C`), `MapsIcon` hole/chevron topology, 3-tick indicator audio burst |
| **[`hashir-one/apache-rtr-200-companion`](https://github.com/hashir-one/apache-rtr-200-companion)** | Apache RTR 200 (`N112`/`U797`) | `2026-12-07` (`v1.0.0`) | Kotlin + Python WinRT | Windows Direct-BLE Workbench (`apache_ble_lab`), ADB loopback relay, pass-flash gesture webhooks, XOR `0xEA` safety probes |
| **[`ChrisSpawned/myTVS`](https://github.com/ChrisSpawned/myTVS)** | Ntorq 150 TFT | `2026-12-09` (`v0.24.3`) | Kotlin | BLE bonding, `0x29` Wi-Fi map-mirroring recipe (TCP `:2000`/`:4444`, UDP RTP `:5000` H.264), fused GPS + scooter speed dead-reckoning |
| **[`lagzenthakuri/ntorq-companion`](https://github.com/lagzenthakuri/ntorq-companion)** | Ntorq Race XP (iOS) | `2026-12-13` (`v1.0`) | Swift / SwiftUI | **`UsageWatcher`** ("Used while away" delta odo/fuel/GPS `>150m`), junction cues (`2ND LEFT`, `EXIT 2 NOW`), non-ASCII transliteration |
| **[`Adi9123/BikeCompanion`](https://github.com/Adi9123/BikeCompanion)** | RTR 160 4V, Raider, scooters | `2026-11-24` (`v0.9.0`) | Kotlin | Model capability gating, per-arrow override UI, flexible re-zipped CSV restore |
| **[`FayasMohammedM/apache-nav-bridge`](https://github.com/FayasMohammedM/apache-nav-bridge)** | Apache RTR 160 2V | `2026-12-06` | Java | Service history ledger with cost tracking + auto-logging + offline BM25 owner's-manual search |
| **[`Heshan01/TVS-Raider-Navigation`](https://github.com/Heshan01/TVS-Raider-Navigation)** | TVS Raider 125 | `2026-12-06` (`v1.2.0`) | Kotlin | `700 ms` nav keepalive + `USAGE_ALARM` vibration speed warning (buzzes in silent mode) |
| **[`Mkumar0802/iqube-ble-app`](https://github.com/Mkumar0802/iqube-ble-app)** | TVS iQube EV | `2026-11-12` | Flutter / Dart | Built-in live GATT Explorer screen (auto-subscribes & byte-diffs) + charging predictor + range ring |
| **[`ShresthaOzen/RideAtlas`](https://github.com/ShresthaOzen/RideAtlas)** | Ntorq 125 | `2026-11-08` (`v1.0`) | Kotlin | Odometer-anchored trip continuity across drops + parked map + Valhalla routing |
| [`mr-stark-gbpp/tvs-dash`](https://github.com/mr-stark-gbpp/tvs-dash) | Apache RTR | `2026-12-02` | Kotlin | GPX slow-traffic analysis + 3D cinematic ride replay |
| `TVSRaider-XConnect` / `RoninNav` | Raider / Ronin | `2026-11–12` | Kotlin / Java | Early UI & nav-relay experiments |
| [`keiner5212/k-tvs-connect`](https://github.com/keiner5212/k-tvs-connect) | Offline Route Companion | `2026-11-24` | React Native / Expo | Offline Valhalla routing, SQLCipher storage, camera avoidance, ETA learning *(no BLE protocol layer)* |

---

## 2. What Should Be Fixed in `JupiterXonnect` (Verified Against `98976fc`)

### P0 — Data Integrity, Crashes & Wire-Protocol Bugs

1. **`RideDatabaseHelper.listRides()` Silently Truncates at `LIMIT 200` & Causes Duplicate Imports**
   - **Location:** [`RideDatabaseHelper.kt` (`L224-233`)](../app/src/main/java/dev/jupiter/xonnect/data/RideDatabaseHelper.kt#L224-L233) and [`FuelioSyncManager.kt` (`L478-502`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L478-L502)
   - **Root Cause:** `listRides()` executes `SELECT * FROM rides ORDER BY start_time_ms DESC LIMIT 200`. UI history, `AnalyticsTab` daily/weekly/monthly stats, `writeCombinedZip()`, and `importLegacyRideCsvLogs()` all read through this capped list.
   - **Impact:** Above 200 rides, lifetime stats undercount, `.zip` backups silently drop older rides, and `importLegacyRideCsvLogs()` re-inserts older CSV logs on every startup as duplicate rides.
   - **Fix:** Expose an unbounded `listAllRides()` (and `listRides(limit: Int? = null)`), deduplicate startup CSV imports via a `SELECT csv_log_path, start_time_ms FROM rides` SQL index, and paginate UI display only.

2. **Sharing Fuel Receipt or Ride Photos Fails (`FileProvider` Missing `synced_photos/`)**
   - **Location:** [`file_paths.xml` (`L1-5`)](../app/src/main/res/xml/file_paths.xml#L1-L5) vs [`FuelioSyncManager.kt` (`L48-49`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L48-L49)
   - **Root Cause:** `file_paths.xml` only declares `cache-path "snapshots/"` and `external-files-path "logs/"`, whereas receipt and ride photos are saved under `context.filesDir/synced_photos/`. `FileProvider.getUriForFile(...)` throws `IllegalArgumentException`.
   - **Fix:** Add `<files-path name="synced_photos" path="synced_photos/" />` to `file_paths.xml`.

3. **`calibrationUpdate0x73()` Corrupted Hybrid Byte-Order Encoding**
   - **Location:** [`JupiterFrameBuilder.kt` (`L265-289`)](../app/src/main/java/dev/jupiter/xonnect/protocol/JupiterFrameBuilder.kt#L265-L289) vs [`followMeHeadlamp0x73()` (`L231-257`)](../app/src/main/java/dev/jupiter/xonnect/protocol/JupiterFrameBuilder.kt#L231-L257)
   - **Root Cause:** `BigInteger.valueOf(value.toLong()).toByteArray().reversedArray()` reverses BE bytes into LE, then copies them **right-aligned** (`offset = 4 - len`) into `b[5..8]`. For `5000` (`0x1388`), it sends `[00, 00, 88, 13]`—neither standard BE (`00 00 13 88`) nor standard LE (`88 13 00 00`), and `BigInteger` adds a `0x00` sign byte for `128..255`.
   - **Fix:** Replace with an explicit fixed-width unsigned `ByteArray` helper matching real `0x5A 0x37` `READ_CALIBRATION` captures on `TVSNT0FHB1790`.

4. **`0.0 km` & `< 9V` Key-Off Odometer / Fuel Artifacts Corrupt Ride Distance & Trigger False Refuels**
   - **Location:** [`RideAnalyticsModels.kt` (`L271-296`, `L410-430`)](../app/src/main/java/dev/jupiter/xonnect/data/RideAnalyticsModels.kt#L271-L296)
   - **Root Cause:** `ActiveRideAccumulator.onTelemetry()` records `odometerKm`, `tripFKm`, and `fuelBars` before checking `!isKeyOffDecay` or `odo > 0.0`, and `RefuelJumpDetector.observe()` does not suppress `0`-bar / key-off transitions.
   - **Fix:** Ignore `odometerKm <= 0.0`, `< 9.0V` (`speed == 0, rpm == 0`) key-off decay, and `<= 10°C` scooter-off rows (`maddyride` `78130cc`), and sanity-check `endOdo - startOdo` against integrated speed distance (`jupiter-iq` 60s rule).

5. **CSV Logging & Replay Frame-Rate Bias + Key-Off Contamination**
   - **Location:** [`RideForegroundService.kt` (`L954-978`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L954-L978), [`FuelioSyncManager.kt` (`L567-640`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L567-L640), [`RideChartAnalyzer.kt` (`L140-195`)](../app/src/main/java/dev/jupiter/xonnect/data/RideChartAnalyzer.kt#L140-L195)
   - **Root Cause:** Live `appendRideCsv()` writes every incoming `0x10`/`0x11`/`0x18`/`0x19` packet (`~7–15 Hz`), while `parseRawTelemetryCsv()` replays `0x10`, `0x18`, AND `0x19` on every row (multiplying `ecoFrames`/`powerFrames` and biasing averages by packet burstiness) and omits `iss_active`, `iss_dur_raw`, and `ignition_on`. Meanwhile `RideChartAnalyzer` skips out-of-range voltage (`9.0f..16.5f`) yet still pushes that key-off row's `0` speed/RPM into `points` and `standingPct`.
   - **Fix:** Filter `< 9.0V && speed == 0 && rpm == 0` rows upfront in `RideChartAnalyzer`, downsample CSV logging to `1 Hz` (or include explicit `data_id`, `iss_active`, `iss_dur_raw`, `ignition_on`), and prevent duplicate ZIP import between `tripsCsvText` and `ecu_raw_logs/`.

---

### P1 — Battery Drain, `98976fc` Gesture/Media Edge Cases, BLE & Nav Bugs

6. **Infinite `PARTIAL_WAKE_LOCK` Drain When Scooter Is Parked**
   - **Location:** [`RideForegroundService.kt` (`L398`, `L782-801`, `L804-816`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L782-L816)
   - **Root Cause:** `connectToScooter()` acquires an un-timed `PARTIAL_WAKE_LOCK` (`JupiterXonnect:BleLink`) and never releases it during infinite `[2, 4, 8, 15, 20, 30]s` reconnect polling while `autoReconnect == true`, draining phone battery overnight. Also `BootReceiver` (`L1128-1135`) on `targetSdk = 35` risks `ForegroundServiceStartNotAllowedException` from background without CDM.
   - **Fix:** Release `wakeLock` on GATT drop / long standby backoff, bound rapid retries to `~60–90s` unless a nav route is active (`TVSRideCompanion` `472130b6`), and hand off parked standby to hardware **`CompanionDeviceManager.startObservingDevicePresence()`** (remembering `<uses-feature android:name="android.software.companion_device_setup" />` MUST keep `required="true"` for Android 15!).

7. **Handlebar Gesture Tracker & Router Edge Cases (`98976fc`)**
   - **Location:** [`ClusterSwitchGestureTracker.kt` (`L111-144`, `L161`)](../app/src/main/java/dev/jupiter/xonnect/ble/ClusterSwitchGestureTracker.kt#L111-L162) and [`HandlebarSwitchRouter.kt` (`L61-106`, `L127-139`)](../app/src/main/java/dev/jupiter/xonnect/voice/HandlebarSwitchRouter.kt#L61-L106)
   - **What Improved in `98976fc`:** Anchoring the multi-tap quiet gap (`DEFAULT_MULTI_TAP_WINDOW_MS = 1_200L`) on release and lowering `DEFAULT_HOLD_THRESHOLD_MS` to `2_400L` across `>= 2` frames fixed the earlier press-anchored failure where `0x10` hold consumed the double-tap window before release.
   - **Remaining Subtle Bugs in `98976fc`:**
     - **Tight `1 Hz` release slack (`200 ms`):** On `~1 Hz` telemetry, if press #1 arrives at `t = 0`, release `0` at `t = 1000 ms`, and press #2 takes `1250 ms` to reach `t = 2250 ms` (any rider cadence `> 200 ms` or slight BLE jitter), `pollTimeout()` fires `1x` prematurely.
     - **Stuck `pollTimeout()` if `lastSwCode == 4` goes silent:** In `ClusterSwitchGestureTracker.kt:127-134`, while `lastSwCode == 4` and `sustainedHoldSamples < 2` (only 1 frame arrived before BLE drop or silent link), `pollTimeout()` always returns `null`, leaving `hasPendingTaps() == true` and spinning `pollJob` every `120 ms` indefinitely.
     - **False rising edge after Call ends (`CallPhase.ACTIVE -> IDLE`):** In `HandlebarSwitchRouter.kt:64`, receiving button `4` while in `ACTIVE` resets `gestureTracker` (`gestureTracker.lastSwCode = 0`) while `HandlebarSwitchRouter.lastSwCode = 4`. If the call hangs up before `0` arrives, the next idle `swCode == 4` frame is seen as a fresh `0 -> 4` press inside `gestureTracker`.
   - **Fix:** Scale `multiTapWindowMs` (`1_200L..1_800L` adaptive to frame interval), enforce `pendingDeadlineMs` expiry even if `lastSwCode == 4` without follow-up frames after `holdThresholdMs + multiTapWindowMs`, and keep `gestureTracker` synced or suppressed until `swCode == 0` is observed after `CallPhase != IDLE`.

8. **Android 15 Voice Launch Silent Drop & Unnecessary GATT Music Write Burst (`98976fc`)**
   - **Location:** [`VoiceAssistantLauncher.kt` (`L86-94`, `L123-146`)](../app/src/main/java/dev/jupiter/xonnect/voice/VoiceAssistantLauncher.kt#L123-L146), [`MediaSessionTracker.kt` (`L133-147`)](../app/src/main/java/dev/jupiter/xonnect/bridges/MediaSessionTracker.kt#L133-L147), and [`RideForegroundService.kt` (`L589-661`, `L723-743`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L589-L661)
   - **Root Causes:**
     - If `sendTrackTimeIn0x60 == true` and a song title or artist is `> 16` chars, `musicTickIndex++` (`L646`) changes `row1`/`row2` every `ticksCount = 10` (`1.0 s`), making `signature != lastMusicSentSignature` trigger a **full 3–4 frame write burst (`0x62 + 120ms + 0x63 + 120ms + 0x61 + 100ms + 0x60`) every single second** while holding `clusterFrameLock` for `340+ ms` (vs scrolling `0x62`/`0x63` every `2.2s` and sending standalone `0x60` for `mm:ss`). Also `lastMusicEventKey` (`L532, L614, L628`) is dead state.
     - `MediaSessionTracker.dispatchTransportCommand(PREVIOUS)` (`L136`) also re-triggers a second `skipToPrevious()` after only `220 ms` whenever `effectivePosMs == null` or if a slow player takes `> 220 ms` to push updated `MediaMetadata`, risking a two-song jump backwards.
     - `VoiceAssistantLauncher` computes `canFullScreen` (`L86`) but never acts on `false`, and when `bypassCooldown == true` or background BAL silently blocks `startActivity(candidate)` without throwing on Android 15, `startActivityDirect` returns `true` and skips the `KEYCODE_VOICE_ASSIST` fallback.

9. **`CallControlManager` Thread Races, `3.6 s` Blocking `Thread.sleep()`, & Executor Leak**
   - **Location:** [`CallControlManager.kt` (`L136-146`, `L451-521`, `L693`)](../app/src/main/java/dev/jupiter/xonnect/calls/CallControlManager.kt#L680-L710)
   - **Root Cause:** Call actions and `triggerSimulatedCall()` mutate state concurrently from UI/IO threads alongside `executor` callbacks; `retryReadCallLogNumber()` blocks the single-thread `executor` with `Thread.sleep(900L)` x 4 (`3.6 s`); `stop()` never shuts down `executor`; and `+91` stripping is hardcoded.
   - **Fix:** Serialize state transitions onto one coroutine actor/dispatcher with non-blocking `delay(900L)`, shut down resources cleanly, and normalize international numbers flexibly.

10. **GATT & Mutex Edge Cases in `ScooterBleTransport` & `RideForegroundService`**
    - **Location:** [`ScooterBleTransport.kt` (`L204-229`, `L310-357`, `L374`, `L446`, `L466-486`)](../app/src/main/java/dev/jupiter/xonnect/ble/ScooterBleTransport.kt#L204-L357) and [`RideForegroundService.kt` (`L203-247`, `L507-519`, `L1022-1032`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L507-L519) and [`MainActivity.kt` (`L207-210`)](../app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt#L207-L210)
    - **Root Causes:**
      - `reEnableNotifications()` calls `writeDescriptor()` **without `writeMutex`** (`BUSY 201` race).
      - `closeGatt()` and `completeGattReady()` call `mainHandler.removeCallbacksAndMessages(null)`.
      - `ACTION_APPLY_GREETING`, `ACTION_APPLY_BRIGHTNESS`, `ACTION_READ_CALIBRATION`, `ACTION_SEND_CALIBRATION` (`L203-247`) write without `clusterFrameLock`, so they can split `0x5B 0x4F -> 180 ms -> 0x5A 0x4E` or `0x62/0x63/0x60`.
      - When `pingOk == false` (`L507-519`), the RX silence watchdog is skipped—so silent GATT write failures never trigger reconnect recovery.
      - `performSingleWrite()` tries `WRITE_TYPE_NO_RESPONSE` first; if Android omits `onCharacteristicWrite`, every write waits `750 ms` inside `writeMutex`.
      - `MainActivity.onStop()` (`L209`) unconditionally resets `manualDisconnectSuppress = false`, so rotating or backgrounding after **Disconnect** restarts auto-connect; and `RideForegroundService.onDestroy()` (`L1022`) omits synchronous `transport.disconnect()`.

11. **Navigation Listener Rebind, Screen-Off Watchdog, `rowCount = 2` Mismatch & Open-Ring Roundabouts**
    - **Location:** [`RideNotificationListener.kt` (`L54-114`)](../app/src/main/java/dev/jupiter/xonnect/bridges/RideNotificationListener.kt#L54-L114), [`NavClusterSender.kt` (`L47`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavClusterSender.kt#L47), [`NavIconClassifier.kt` (`L220-255`, `L539`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavIconClassifier.kt#L220-L255), [`NavRouteTracker.kt` (`L30-42`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavRouteTracker.kt#L30-L42)
    - **Root Causes:**
      - Missing `NotificationListenerService.requestRebind()` on app launch/upgrade AND missing persistent **reconnect notification replay** (`TVSRideCompanion` `472130b6` retries `activeNotifications` every `2s` up to `60s` so mid-repost Maps routes recover immediately when scooter turns back ON).
      - **`NavClusterSender.kt:47` still sets `rowCount = 2` when text `> 17` chars** without sending row 2 (and `0x50` on Jupiter is `PICTOGRAM_NAME`). Official captures (`TVSRideCompanion v4.1.7` / `ntorq-console`) proved `rows = 1` prevents cluster page-flip fighting.
      - **`TVSRideCompanion v4.1.8` (Dec 17)** measured screen-off Maps repost gaps > 60s and raised nav stale timeout to **`180s`**, while `JupiterXonnect` only debounces `onNotificationRemoved` by `12s` and detects `isRerouting` only via `progressMax > 0`.
      - `NavIconClassifier` open-ring roundabout SVGs still leak outside flood-fill (`holeCells == 0`), and `MapsTurnIconReader` permanently locks `templateLoadAttempted = true` on the first run while synchronously decoding ~60 drawables on the listener thread.

---

### P2 — Behavioral Polish, UI Cleanup, Backups & Minor Doc Drift

12. **`Find My Scooter` Sticky Flag (`0x4A[17] = 1` Loops Indefinitely):** Loops every `2s` until manually toggled off instead of auto-clearing after ~10 packets (`20s`).
13. **ZIP Backup Omissions & Duplicate Risk (`FuelioSyncManager`):** `writeCombinedZip()` omits `PrefsStore` (`BridgeSettings` + `LastScooterSnapshot`), omits `starred`, `avg_*`, `avg_ife_kmpl`, and `iss_duration` in `jupiter_trips_full_ecu.csv`, drops filename collisions via `.distinctBy { it.name }`, exports max 1 photo per fill in `writeFuelioCsv()`, and can double-import a ride if `StartOdo`/`StartTime` shifts `>10s`.
14. **Main-Thread UI I/O & Slider Spam:** Export/Share/Photo actions in [`MainActivity.kt` (`L860`, `L1881`, `L2069`, `L2130`, `L2276`, `L2545`, `L2575`)](../app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt#L2130-L2280) and slider `onValueChange` ticks in [`SettingsTab.kt` (`L399-426`)](../app/src/main/java/dev/jupiter/xonnect/ui/SettingsTab.kt#L399-L426) perform synchronous file/bitmap/`PrefsStore` I/O on the UI thread; `Load Sample ECU` (`MainActivity.kt#L2270`) saves a real PNG snapshot into cache; `MultiRideTrendsCard` (`RideTelemetryCharts.kt#L97`) and `SilenceGapDetector.kt` remain dead code.
15. **Residual Test/Simulation Buttons on Home & Settings:** Despite earlier UI cleanup feedback, `MainActivity.kt` still renders `"Send Turn"` / `"Test Nav HUD"` (`L1127`, `L1142`), `"Test Incoming Call"` (`L1226`), and `"Test Gemini / Voice"` (`L1348`), and `SettingsTab.kt` retains `"Test Nav Frames"` (`L470`) and `"Test Gemini / Assistant Now"` (`L558`) outside a developer/diagnostics section.
16. **`docs/ROADMAP.md` Version Heading Drift (`98976fc`):** `README.md`, `CHANGELOG.md`, `docs/PROTOCOL.md`, and `docs/HANDLEBAR_AND_MEDIA_FAQ.md` are now accurately synced to **`v0.4.1`**, but [`ROADMAP.md` (`L3-19`)](../docs/ROADMAP.md#L3-L19) still heads its section `Implemented (v0.1.0 -> v0.3.7)` and does not yet reflect the `v0.4.1` 4-section architecture overhaul or Analytics/Settings split.

---

## 3. Protocol & Platform Frontier (`2026-12` Captures + Ecosystem Findings)

| Frame / Mechanism | What Peers Confirmed (`2026-12`) | Current State in `JupiterXonnect` (`98976fc`) | Action for `JupiterXonnect` |
|---|---|---|---|
| **`0x5B 0x4A` byte `10` (Missed Calls)** | `TVSRideCompanion v4.1.8` (`2026-12-17`) confirmed live on hardware: populating unread missed calls makes cluster show `"N MISSED CALLS"` (`ntorq-console` shows two-digit count on dash) | [`RideForegroundService.kt#L704-710`](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L704-L710) omits `missedCalls` -> sends `0` | Count unread missed calls via `NotificationListener` / `CallLog` and populate `b[10]` |
| **`0x5B 0x4A` bytes `2, 4, 11` (Signal, Temp, Net)** | `jupiter-iq` & `RideLink`: real `SignalStrength` `0..4` (`requestCellInfoUpdate` for screen-off accuracy), real `NETWORK_TYPE` (`0` Wi-Fi, `3` 3G, `4` LTE, `5` 5G), Open-Meteo `tempC + 40` in `b[4]` | Hardcodes `networkType = 4`, infers `signalLevel` from `NET_CAPABILITY_INTERNET`, sends `40` (`0°C`) in `b[4]` | Wire real `TelephonyManager` signal + network type + cached weather temperature |
| **`0x5B 0x5C` (City) & `0x5B 0x5D` (Weather)** | Decoded in `ntorq-console` (`2026-12-16`) & wired on Jupiter 125 in `maddyride` (`ClusterWeatherBridge`: note `maddyride` sends `0x5A` vs `RideLink`/`ntorq-console` `0x5B`) | **Absent** | Capture TVS Connect `v8.14.3+` on `TVSNT0FHB1790` to verify `0x5A` vs `0x5B`, then add opt-in 15-min weather push |
| **`0x5A 0x4E[10]` (`rows=1`) & `b[14]` (`Nav Status`)** | `TVSRideCompanion` & `ntorq-console` (`d8f9a00` Dec 17) confirmed `rows = 1`, blank `0x5A 0x4E` (`active=0`) clears HUD, and `b[14]` (`0`/`1`/`5`/`3`/`4`/`8`) renders identically on official stream; **`< 1000 m` arrow countdowns (`LFT<- 500M` / `RGT-> NOW`)** maximize clarity | `rowCount = 2` when `> 17` chars (`NavClusterSender.kt:47`), `b[14] = 0` | Lock `rowCount = 1`, test arrow+distance `< 1000 m` vs street scroll `>= 1000 m`, and verify `b[14]` on `TVSNT0FHB1790` |
| **Connect Timing & `10.9s` Silent-Drop Guard** | `jupiter-iq` showed TVS Connect sends `5B 4A` within `30 ms` of CCCD and scooter drops after `10.9s` (`status=19`) without `5B 4A`, preceded by 1 spurious 18-byte `5A 10` frame | `ScooterBleTransport` delays `900 ms` MTU + `1500 ms` fallback + `120 ms` keepalive poll | Emit initial `0x5B 0x4A` + `0x5B 0x52` immediately on `completeGattReady()` and drop pre-handshake `<20B` `5A 10` frames cleanly |
| **Android 15 `CompanionDeviceManager` Flag (`Dec 17`)** | **`TVSRideCompanion` (`472130b6` Dec 17 17:09)** caught on Android 15 hardware: `hasSystemFeature()` rejects `android.software.companion_device_setup` if `android:required="false"` is set | CDM not yet implemented | When adding `CompanionDeviceManager`, declare `<uses-feature android:name="android.software.companion_device_setup" />` (`required="true"`) |
| **`0x5B 0x60` U577 Track Time & `0x5B 0x9C` Social Counts** | `98976fc` already wired `0x5B 0x60` `mm:ss` (`b[4]=0x01, [5..6], [12..13]`) behind toggle; `RideLink` confirmed byte-18 checksum enables `0x5B 0x9C` unread counts | `0x60` time implemented cleanly (`JupiterFrameBuilder.kt#L184-192`); `0x9C` absent | Hardware-test `Send Track mm:ss in 0x60` on `TVSNT0FHB1790` and optionally add `0x5B 0x9C` unread badges |
| **Model Differences (`U566` vs `Jupiter 110` / `Ntorq`)** | `itvs-connect` / `JupiterRideCompanion` shows Jupiter 110 requires `0x9A 0xF1 0x50` AES-CTR auth, uses `0x54` inbound media vs `0x6B`, and puts IFE at `0x19[7]` vs `[9]`; `ntorq` uses 6 fuel bars (`U566` uses 5) | `JupiterXonnect` targets verified `JUPITER_U566` (`model=163`) | Keep strict `U566` constants isolated so multi-model profiles can be added cleanly later without breaking `TVSNT0FHB1790` |

---

## 4. What Can Be Added: Backup Suite & Prioritized Rider Benefits

### 4.1 Phone-Loss-Proof Backup & Migration Suite *(Addresses Phone Upgrades & Loss)*

`JupiterXonnect` currently sets `android:allowBackup="false"` in [`AndroidManifest.xml#L69`](../app/src/main/AndroidManifest.xml#L69) and relies on manual **Trips -> `Backup .zip`**. Combining **`Disha`**, **`RideLink`**, and **`maddyride`** gives three progressive protection layers:

1. **Layer 1 — Instant Fix: Scoped Android / Google One Auto Backup (`allowBackup="true"`)**
   - Set `android:allowBackup="true"` with `<data-extraction-rules>` / `<full-backup-content>` backing up `databases/jupiter_xonnect.db` and `shared_prefs/jupiter_xonnect_prefs.xml` (excluding `files/logs/*.csv` so backups stay well under Android's 25 MB limit).
   - *Rider Benefit:* Zero setup—rides, fuel logs, calibration prefs, and odometer snapshot automatically restore on a replacement Android phone.
2. **Layer 2 — Lossless Scheduled SAF Auto-Backup (`Disha` Pattern, Zero Accounts)**
   - Expand `writeCombinedZip()` to include `settings.json` (`BridgeSettings` + `LastScooterSnapshot`) + all DB columns (`starred`, `avg_*`, `avg_ife_kmpl`, `iss_duration`) + deduplicated photo filenames, and schedule **`AutoBackupWorker` (`WorkManager` / `AlarmManager`)** writing rolling backups daily or after each ride to a user-selected Google Drive / `Documents/JupiterXonnect/` SAF folder—guarded by `Disha`'s empty-app check (`if (counts == 0) skip`) so a fresh install never overwrites existing cloud backups.
   - *Rider Benefit:* Works offline with Google Drive App sync, FolderSync, or Syncthing straight to your PC with zero Google OAuth or backend dependency.
3. **Layer 3 — Real-Time Conflict-Aware Cloud Sync (Google Drive AppData / `RideLink`-Style Firebase OR `maddyride` Supabase)**
   - Optional Google Sign-In syncing rides, fuel entries, and settings immediately upon ride completion via `WorkManager` + **`RideLink`-style Conflict Resolver (`Merge`, `Use Cloud`, `Use Phone`, `Delete Cloud`)**.
   - *Rider Benefit:* Even if a phone is lost or broken **minutes after a ride**, data is already off-device and merges safely when signing into a new phone.

---

### 4.2 High-Impact Feature Additions (By Tier & User Benefit)

| Priority | Feature / Change | Benchmark Source(s) | Concrete Benefit to the Rider |
|---|---|---|---|
| **Tier 1** | **Quick Settings Shade Tile (`ScooterTileService`)** | `Disha` (`BikeTile`), `RideLink` (`ConnectionTileService`) | Swipe down Quick Settings and tap once to connect/disconnect (prompts Bluetooth enable if off)—zero unlocking or hunting for the app. |
| **Tier 1** | **Hardware `CompanionDeviceManager` Presence Auto-Start (`required=true`)** | `twistgrip`, `maddyride`, `TVSRideCompanion` (`472130b6`) | Eliminates overnight `PARTIAL_WAKE_LOCK` battery drain, avoids Android 15 `BootReceiver` FGS restrictions, and wakes the bridge automatically ~1–2s after turning ignition ON. |
| **Tier 1** | **Persistent `60s` Reconnect Notification Replay + `requestRebind()` + `180s` Nav Watchdog** | `TVSRideCompanion` (`472130b6`, `v4.1.8`), `Disha` | Prevents navigation from vanishing after APK updates, fuel stops (`activeNav != null` keeps reconnecting past retry caps), or long screen-off Maps notification pauses. |
| **Tier 1** | **Proactive Service, Insurance & PUC Notifications + Petrol Finder** | `Disha` (`ServiceReminder`), `RideLink` (`CareNotifier`), `maddyride` | `ServiceCountdownCard` gains real `AlarmManager` alerts (day before expiry + `300–500 km` ahead of service odo) and low-fuel alerts gain a 1-tap **"Find Petrol"** (`geo:0,0?q=petrol`) button. |
| **Tier 2** | **Safety Rules Engine (`RideSafetyWatch`) & Helmet Audio Earcons** | `twistgrip` (`Watch.kt`), `TVS-Ronin-App`, `ntorq-companion`, `Disha` & `TVS-Raider-Navigation` (`USAGE_ALARM`) | Alerts on **walked-away with key ON**, **battery not charging** (`<13.0V @ >=2000 RPM` for 30s), **weak battery** (`<=11.0V`), **engine overheating** (`>=115°C`), **turn indicator left ON** (`0x11[12]` moving `>15 km/h` for `>25s`), and **overspeed**—with subtle ducked helmet TTS/tones & silent-bypass vibration. |
| **Tier 2** | **Parked GPS Pin, Route Map Trace, `.gpx` Export & "Used While Away" Audit** | `ntorq-companion` (`UsageWatcher`), `RideAtlas`, `maddyride`, `twistgrip` | Saves GPS fix on disconnect for 1-tap **Walk to Scooter**, flags unexpected odo/fuel/location changes (`deltaOdo >= 0.3 km`, `>= 2` bars, `> 150 m`), plots speed-colored route maps, and exports `.gpx`. |
| **Tier 2** | **Landscape Handlebar-Mount Cockpit + Daylight High-Contrast Mode** | `twistgrip` (`Sunlight`), `Disha` (`v1.6.0`), `JupiterXonnect ROADMAP.md` | Oversized speed, 10-segment RPM shift bar, large turn arrow, iSS status, thermal badge, and `FLAG_KEEP_SCREEN_ON` for mounted rides. |
| **Tier 2** | **Speed-Band Mileage Sweet Spot, Warm-Up Curve, EcoScore & "Not a Ride" Undo** | `twistgrip` (`InsightMath`, `RecordBook`), `jupiter-iq`, `maddyride` | Shows exact `km/L` by speed bracket, cold warm-up curves, smooth-throttle / braking EcoScore, walk/ignition-blip dismissal with Undo, and personal riding streaks. |
| **Tier 3** | **Automation Intents, "Lend to TVS Connect" & Redacted Debug Bundle** | `twistgrip`, `jupiter-iq`, `Disha` (`LogRedactor`), `TVSRideCompanion` | Broadcast `ride_started`/`ride_ended` intents for **Tasker / MacroDroid / Samsung Routines**; 1-tap **Lend 60s to TVS Connect** pause; and privacy-scrubbed diagnostic `.zip` (stripping MAC, streets, names) for GitHub bug reports. |
| **Tier 3** | **Custom Rider Bike Photo & Simulator-Backed CI Testing** | `Disha` (`BikePhoto`), `ntorq-console`, `maddyride` (`jupiter-bench.py` + `scoot-sim`), `apache_ble_lab` | Rider scooter photo in Settings/Home; automated instrumented/JVM harness testing against `ntorq-console` / `scoot-sim` without running to the scooter on every edit. |

---

## 5. Recommended Implementation Roadmap

### Phase 1 — Correctness, `98976fc` Edge Cases & Battery Hardening *(Target: `v0.4.2`)*
- [ ] Fix `RideDatabaseHelper.listRides()` `LIMIT 200` truncation & deduplicate CSV imports by SQL index.
- [ ] Add `files-path name="synced_photos"` to [`file_paths.xml`](../app/src/main/res/xml/file_paths.xml) and offload bitmap/CSV/PNG exports + slider `PrefsStore.save()` off the main thread.
- [ ] Guard `0.0 km` / `< 9.0V` / `<= 10°C` key-off artifacts in `ActiveRideAccumulator`, `RefuelJumpDetector`, and `RideChartAnalyzer`; downsample `appendRideCsv()` to `1 Hz` + add `iss_active`/`iss_dur`/`ignition_on`.
- [ ] Fix `calibrationUpdate0x73()` byte-order encoding and harden `ScooterBleTransport` (`writeMutex` on `reEnableNotifications()`, `clusterFrameLock` on brightness/greeting/calibration, RX silence watchdog even when keepalive fails, `MainActivity.onStop()` & `RideForegroundService.onDestroy()`).
- [ ] Patch `ClusterSwitchGestureTracker` (`1 Hz` quiet-gap margin + silent `lastSwCode == 4` `pollTimeout()` expiry), `HandlebarSwitchRouter` (`CallPhase -> IDLE` latched `4` guard), `MediaSessionTracker` (`PREVIOUS` `>350 ms` check), and separate standalone `0x60` updates from `0x62/0x63` scrolling when `sendTrackTimeIn0x60` is enabled.
- [ ] Lock `NavClusterSender` `rowCount = 1`, wire `NotificationListenerService.requestRebind()`, add `60s` (`2s x 30`) reconnect notification replay, make `Find My Scooter` a `20s` pulse, clean up residual Home/Settings test buttons, and sync `docs/ROADMAP.md`.
- [ ] Flip `android:allowBackup="true"` with `<data-extraction-rules>` and include `settings.json` + complete SQLite columns in `writeCombinedZip()`.

### Phase 2 — Zero-Drain Connectivity, Safety & Automated Backups *(Target: `v0.5.0`)*
- [ ] Replace overnight `PARTIAL_WAKE_LOCK` reconnect polling with `CompanionDeviceManager` presence monitoring (`required=true` manifest feature + infinite mid-route reconnect when nav is active).
- [ ] Add Android **Quick Settings Tile** (`ScooterTileService`).
- [ ] Add scheduled **Daily / Post-Ride SAF Auto-Backup** (with empty-app guard) and optional **Google Drive / Firebase Conflict-Aware Cloud Sync**.
- [ ] Add **`ServiceReminder` + Insurance/PUC Notifications** and **`RideSafetyWatch`** (`walked-away key-on`, `not charging`, `weak battery`, `indicator left on`, `low-fuel petrol finder`, `engine hot`).
- [ ] Populate dynamic `0x5B 0x4A` fields (`missedCalls` byte `10`, real `signalLevel` & `networkType`, cached ambient temp), `< 1000 m` arrow countdowns, `180s` screen-off nav watchdog, and redacted bug-bundle export.

### Phase 3 — Cockpit Modes, Location & Advanced Insights *(Target: `v0.6.0`)*
- [ ] Optional **Parked GPS Pin + "Used While Away" Audit + Speed-Colored Route Maps & `.gpx` Export**.
- [ ] **Landscape Handlebar-Mount Cockpit + Daylight High-Contrast / Stone-Cobalt Light Theme**.
- [ ] **Helmet Audio Earcons / TTS** + **Tasker / Samsung Routines Automation Broadcasts** + **"Lend to TVS Connect"**.
- [ ] **Speed-Band Mileage Sweet Spot**, **Warm-Up Curve**, **EcoScore**, **Records/Streaks**, and **`0x5C`/`0x5D` Weather & City Cluster Bridge** (verified live against `TVSNT0FHB1790`).

---

## 6. Verification & Hardware Testing Checklist (`TVSNT0FHB1790`)

Before locking Phase 1–2 protocol additions, test these items live on your 2025 Jupiter 125 (`TVSNT0FHB1790`):
1. Capture `0x5A 0x37` replies for calibration IDs `9`, `18`, and `23` using **Settings -> Cluster Calibration -> `Read`**, and verify updated `calibrationUpdate0x73()` byte order.
2. Verify `Songs Primary` `1x Play/Pause`, `2x Next`, `3x Prev`, and `~2.4s Hold Gemini` plus Section 4's `Send Track mm:ss in 0x60` (`U577`), `0x61` Album, and `0x63` App Source toggles in **Settings -> Live BLE Frame Logs**.
3. Check whether `TVSNT0FHB1790` displays `"N MISSED CALLS"` when `0x5B 0x4A[10] > 0`, and confirm `0x5B 0x5C`/`0x5D` (`0x5A` vs `0x5B` lead byte) + `0x5A 0x4E[14]` via an Android HCI snoop of TVS Connect `v8.14.3+`.
4. Measure GATT write callback latency on `00005352` (`WRITE_TYPE_NO_RESPONSE` vs `WRITE_TYPE_DEFAULT`) and verify `CompanionDeviceManager` wake latency from cold standby on ignition ON.
