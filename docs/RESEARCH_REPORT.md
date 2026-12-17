# JupiterXonnect Deep-Dive Research & Evolution Report

> **Research Date:** December 17, 2026  
> **Codebase Audited:** `JupiterXonnect` (`v0.4.1`, `versionCode = 19`, working tree as of 2026-12-17 — `61/61` JVM unit tests passing across 10 test suites)  
> **Target Hardware:** 2025 TVS Jupiter 125 SmartXonnect (`JUPITER_U566`, `vehicleModel = 163`, `theme = 2`)  
> **Scope:** Cross-repository engineering & protocol benchmark against `sameeramperera/Disha` (`v1.6.0`), direct Jupiter 125 peer projects (`maddyride`, `jupiter-iq`, `Scoot-releases`), 16 additional TVS SmartXonnect repositories, and Android 14–16 platform best practices.

---

## Executive Summary

`JupiterXonnect` already leads the open-source TVS SmartXonnect ecosystem in **Jupiter 125 `U566` ECU depth**: it decodes `0x10`/`0x11`/`0x18`/`0x19` telemetry, calculates trip fuel & cost from live ECU trip IFE (`avgIfeKmpl`), captures `0x11[17]` cluster snapshots, bridges `0x62`/`0x63`/`0x60` music playback + `0x6B` handlebar controls, handles Cellular & VoIP `CallStyle` calls via handlebar switches (`0x10[12]`) plus lockscreen Gemini voice launch, syncs bidirectional Fuelio CSVs/photos/ZIPs, and charts 9 interactive 1 Hz ride telemetry series.

However, a line-by-line audit of `JupiterXonnect` alongside **19 active community repositories** (many updated through **December 16–17, 2026**) reveals **14 concrete bugs/fragilities** inside `JupiterXonnect` today, **6 protocol discoveries** not yet wired on `U566`, and **10 high-impact feature & reliability upgrades** proven across peer apps.

### Top 5 Takeaways
1. **Fix silent data-loss & hardware frame bugs first:** `RideDatabaseHelper.listRides()` caps queries at `LIMIT 200` (truncating analytics/ZIP backups and triggering duplicate startup CSV imports above 200 rides), `file_paths.xml` omits `synced_photos/` (breaking photo sharing), and `calibrationUpdate0x73()` reverses AND right-aligns bytes into corrupted hybrid payloads.
2. **Eliminate overnight battery drain (`PARTIAL_WAKE_LOCK` leak):** `RideForegroundService` acquires an un-timed `PARTIAL_WAKE_LOCK` on connect and never releases it during indefinite 30-second reconnect loops when parked. Adopting `CompanionDeviceManager` presence wake-up (as in `twistgrip` and `maddyride`) + an Android Quick Settings `TileService` (`Disha`, `RideLink`) eliminates idle battery drain while complying with Android 15 background FGS rules.
3. **Make backups truly phone-loss proof:** Enabling `android:allowBackup="true"` with scoped rules, adding a daily SAF scheduler with empty-app overwrite protection (`Disha`), adding `BridgeSettings` + lossless JSON inside `.zip`, or adding optional background Google Drive / Firebase cloud sync (`RideLink`, `maddyride`) closes the manual-backup vulnerability.
4. **Upgrade Navigation & Cluster Status Fidelity (`0x5A 0x4E` & `0x5B 0x4A`):** Wire unread missed calls (`0x4A[10]`, hardware-verified in `TVSRideCompanion v4.1.8`), real network/signal buckets, nav byte `14` turn-stage status (`Disha` + `TVSRideCompanion`), `rows = 1` cluster alignment, and optional `0x5C`/`0x5D` weather & city frames (`maddyride`, `ntorq-console`).
5. **Turn passive telemetry into active rider utility:** Proactive safety alerts (`Watch` engine: key-left-on walk-away, alternator `< 13V` above 2000 RPM, left-indicator warning), odometer + date service reminders (`Disha`), parked GPS pin & "used while away" tamper checks (`ntorq-companion`), GPX route maps, and a landscape daylight cockpit mode.

---

## 1. Benchmark Landscape: Disha & 18 Community Repositories

All repositories below were cloned and inspected directly (`2026-11` through `2026-12-17` commits).

### 1.1 Deep-Dive on `sameeramperera/Disha` (`v1.0.0` -> `v1.6.0`, Updated `2026-12-14`)

Because `Disha` was highlighted as a primary reference, its recent evolution (`v1.1.0` through `v1.6.0`) was audited commit by commit:

| Release | Notable `Disha` Changes | Key Files / Pattern | Value for `JupiterXonnect` |
|---|---|---|---|
| **v1.6.0** *(Dec 14)* | Stone & cobalt dark/light redesign, floating pill bottom bar, 270° Home speed arc beside next turn, Tabler vector icons (`tb_*.xml`), custom bike photo (`BikePhoto.java`), detail sheet + pencil edit for fill/service records | `MainActivity.java`, `BikePhoto.java`, `LineIcon.java` | Clean dark/light polarity, rider bike photo in garage/home header, record detail sheet before edit |
| **v1.5.0** *(Dec 10)* | Dual **odometer-based** (`500 km` ahead + overdue) and **date-based** (day-before `AlarmManager`) service reminders with high-priority notifications | `ServiceReminder.java` | Currently `JupiterXonnect`'s `ServiceCountdownCard` is UI-only and never notifies |
| **v1.4.0** *(Nov 29)* | In-app About section showing version code/name + latest release link | `MainActivity.java` | Helpful for sideloaded APK tracking |
| **v1.3.0** *(Nov 29)* | **Quick Settings Tile (`BikeTile`)** in Android shade (`TileService`) to 1-tap connect/disconnect (even prompting Bluetooth enable if off) | `BikeTile.java` | Major commuter QoL: connect/disconnect before riding without opening the app |
| **v1.2.0** *(Nov 28)* | Bounded 600-point adaptive-step **`SpeedTrace`** (`5s -> 10s -> 20s...` downsampling) + manual **"End Ride"** button | `SpeedTrace.java` | Prevents 1 Hz CSV/memory bloat for long tours + lets user split segments manually |
| **v1.1.0** *(Nov 25)* | Daily/on-demand file **`AutoBackup`** (`AlarmManager` + `BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`), CSV export, delete-all, interactive chart scrub bar, ride pagination (`10`/page) + date filter | `AutoBackup.java`, `Backup.java`, `CsvExport.java` | Empty-app guard (`if (Backup.counts(c).none()) return`) prevents a fresh install from overwriting a good cloud/SAF backup |
| **Core Protocol & Reliability** | `MapsListener.rebind(Context)` (`NotificationListenerService.requestRebind()`), `TvsProtocol.status()` byte `14` on `0x5A 0x4E` (`0/1/3/4/5/8`), `roundaboutCode()` 45° clockwise exit mapping, `LogRedactor` privacy scrubber | `MapsListener.java`, `TvsProtocol.java`, `LogRedactor.java` | Fixes Android silently dropping `NotificationListenerService` after APK installs + gives `0x5A 0x4E[14]` turn-urgency encoding |

### 1.2 Full Ecosystem Comparison Matrix

| Repository | Target Vehicle(s) | Latest Pushed | Stack | Standout Strengths & Verified Findings |
|---|---|---|---|---|
| **[`sameeramperera/Disha`](https://github.com/sameeramperera/Disha)** | TVS Raider 125 | `2026-12-14` (`v1.6.0`) | Java (no-Gradle) | `BikeTile` QS tile, `AutoBackup`, `ServiceReminder`, `SpeedTrace`, `LogRedactor`, `requestRebind()`, `0x5A 0x4E[14]` turn-stage encoding, stone/cobalt UI |
| **[`athulkrishna2015/TVSRideCompanion`](https://github.com/athulkrishna2015/TVSRideCompanion)** | Ntorq, Jupiter, Raider, iQube | `2026-12-17` (`v4.1.9`) | Kotlin / Compose | **Dec 16–17 official captures:** `0x4A[10]` missed-call counter (`"N MISSED CALLS"`), `rows=1` stopping page-flip fights, `0x4E[14]` quantity check, `ArrowGridClassifier` thirds-centroid `atan2` angle math, `180s` screen-off Maps watchdog, redacted SAF bundles, 175 JVM tests + exact manifest permission assertions |
| **[`athulkrishna2015/ntorq-console`](https://github.com/athulkrishna2015/ntorq-console)** | Ntorq cluster emulator | `2026-12-17` | Python + `dbus-fast` | Digital BLE peripheral + SVG dash clone for hardware-free testing; Dec 16–17 captures decoded **`0x5C`** (last-parked place), **`0x5D`** (weather text w/ `°`), **`0x5A F1`** (date at `9..11`), mobile-data byte `5 = 2`, write-with-response characteristic requirement |
| **[`Maady012/maddyride`](https://github.com/Maady012/maddyride)** | **TVS Jupiter 125 DT** | `2026-12-16` (`v1.0`) | Kotlin / Compose | **Direct Jupiter 125 peer:** `ClusterWeatherBridge` (`0x5C` location + `0x5D` Open-Meteo weather), `SupabaseCloudSync` auto-sync, `TvsCloudApi` (OTP login -> VIN & TVS service history), `CompanionDeviceManager`, OSRM in-app routing + `VoiceGuide` TTS, GPS speed-colored route trace, `0°C` scooter-off engine temp filter, EcoScore analytics |
| **[`ashishsing112/jupiter-iq`](https://github.com/ashishsing112/jupiter-iq)** | **TVS Jupiter 125** | `2026-12-11` (`v0.31.2`) | Java + Room/SQLite | **Direct Jupiter 125 peer:** Documented `10.9s` silent-link drop (`status=19`), pre-write spurious 18-byte `5A 10` frame, `30ms` TVS Connect first-write timing, `"Not a ride"` walk filter + Undo, `"Lend to TVS Connect"`, engine warm-up chart, fuel economy by speed curve, local Python MCP data server |
| **[`ArunPrakashG/twistgrip`](https://github.com/ArunPrakashG/twistgrip)** | Apache RTR 310 + TVS | `2026-12-16` | Kotlin + Swift + Rust | **`CompanionDeviceManager`** zero-wakelock auto-start, **`Watch.kt`** safety rulebook (walked-away key-on, indicator left on, `<13V @ 2k RPM`, side stand), **`InsightMath`** (rev bands, upshift RPM, engine braking vs brake), **`RecordBook`** streaks, GPX export, Tasker/Routines intents, Wear OS watchface, Sunlight cockpit colors, optional group-ride Rust backend |
| **[`aiyu-ayaan/RideLink`](https://github.com/aiyu-ayaan/RideLink)** | Ntorq 125, Raider, SmartXonnect | `2026-12-08` (`v1.3.0`) | Kotlin / Hilt / M3 | Firebase Firestore + `WorkManager` backup with **conflict resolver (`BACKUP`/`MERGE`/`USE_CLOUD`/`USE_PHONE`)**, `MapsRoute` + `MapsTurnIcons`, live cell signal (`requestCellInfoUpdate`), `0x5B 0x9C` social counts w/ checksum, `DisplayTemplate` dynamic custom lines, `CareNotifier` (`geo:0,0?q=petrol`), `ConnectionTileService`, `DemoSeedReceiver`, 22 locales |
| **[`mohammed-Araf/TVS-Ronin-App`](https://github.com/mohammed-Araf/TVS-Ronin-App)** | TVS Ronin | `2026-12-01` (`v0.6.15`) | Kotlin | Official connect sequence (`0x52 x3 -> 0x4A -> 0x5C -> blank 0x4C`) unlocking cluster status icons, `MapsIcon` hole/chevron topology, 3-tick indicator audio burst |
| **[`hashir-one/apache-rtr-200-companion`](https://github.com/hashir-one/apache-rtr-200-companion)** | Apache RTR 200 (`N112` + `U797`) | `2026-12-07` (`v1.0.0`) | Kotlin + Python WinRT | Windows Direct-BLE Workbench (`apache_ble_lab` over `bleak` + Starlette), ADB loopback relay (`tester-app`), pass-flash gesture webhooks, XOR `0xEA` safety probes |
| **[`ChrisSpawned/myTVS`](https://github.com/ChrisSpawned/myTVS)** | Ntorq 150 TFT | `2026-12-09` (`v0.24.3`) | Kotlin | BLE bonding handling, `0x29` Wi-Fi password frame + TVS Wi-Fi map-mirroring recipe (TCP `:2000` / `:4444`, UDP RTP `:5000` H.264), fused GPS + scooter speed dead-reckoning |
| **[`lagzenthakuri/ntorq-companion`](https://github.com/lagzenthakuri/ntorq-companion)** | Ntorq Race XP (iOS) | `2026-12-13` (`v1.0`) | Swift / SwiftUI | **`UsageWatcher`** ("Scooter used while you were away" comparing disconnected vs reconnected odo/fuel/GPS >150m), smart junction cues (`2ND LEFT`, `EXIT 2 NOW`), Nepali/non-ASCII transliteration |
| **[`Adi9123/BikeCompanion`](https://github.com/Adi9123/BikeCompanion)** | RTR 160 4V, Raider, scooters | `2026-11-24` (`v0.9.0`) | Kotlin | Multi-model picker & capability gating, user **per-arrow override UI** (`Settings -> Navigation arrows`), flexible zip/re-zipped CSV restore |
| **[`FayasMohammedM/apache-nav-bridge`](https://github.com/FayasMohammedM/apache-nav-bridge)** | Apache RTR 160 2V | `2026-12-06` | Java | Service history ledger with cost tracking + interval auto-logging + offline BM25 owner's-manual search |
| **[`Heshan01/TVS-Raider-Navigation`](https://github.com/Heshan01/TVS-Raider-Navigation)** | TVS Raider 125 | `2026-12-06` (`v1.2.0`) | Kotlin | `700 ms` nav keepalive + `USAGE_ALARM` vibration speed warning (buzzes even in silent mode) |
| **[`Mkumar0802/iqube-ble-app`](https://github.com/Mkumar0802/iqube-ble-app)** | TVS iQube EV | `2026-11-12` | Flutter / Dart | Built-in live GATT Explorer screen (auto-subscribes & diffs changed bytes) + charging time predictor + range ring |
| **[`ShresthaOzen/RideAtlas`](https://github.com/ShresthaOzen/RideAtlas)** | Ntorq 125 | `2026-11-08` (`v1.0`) | Kotlin | Odometer-anchored trip continuity across BLE drops + parked map + quick saved places + Valhalla routing |
| `mr-stark-gbpp/tvs-dash` | Apache RTR | `2026-12-02` | Kotlin | GPX slow-traffic analysis + 3D cinematic ride replay |
| `TVSRaider-XConnect` / `RoninNav` | Raider / Ronin | `2026-11–12` | Kotlin / Java | Early UI & nav-relay experiments |

---

## 2. What Should Be Fixed in `JupiterXonnect` (Current Codebase Audit)

Every item below was verified directly in the `2026-12-17` source tree of `d:\Coding\antigravity\scooter`.

### P0 — Data Integrity, Crashes & Wire-Protocol Bugs

1. **`RideDatabaseHelper.listRides()` Silently Truncates at `LIMIT 200` & Causes Duplicate Imports**
   - **Location:** [`RideDatabaseHelper.kt` (`L224-233`)](../app/src/main/java/dev/jupiter/xonnect/data/RideDatabaseHelper.kt#L224-L233) and [`FuelioSyncManager.kt` (`L478-502`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L478-L502)
   - **Root Cause:** `listRides()` executes `SELECT * FROM rides ORDER BY start_time_ms DESC LIMIT 200`. Every caller—UI history, `AnalyticsTab` monthly/yearly stats, `writeCombinedZip()` backup, and `importLegacyRideCsvLogs()`—only sees the newest 200 rides.
   - **Impact:** Once you pass 200 rides, lifetime odometer/spend stats undercount, `.zip` backups silently drop older rides, and `importLegacyRideCsvLogs()` fails to find older `csv_log_path` records in `listRides()`, re-inserting CSV logs on startup as new duplicates that push recent rides out further.
   - **Fix:** Remove `LIMIT 200` from full queries (`listAllRides()` / `listRides(limit: Int? = null)`), check duplicates against a `SELECT csv_log_path, start_time_ms FROM rides` SQL index before importing, and optionally paginate UI display (`10–50`/page as in `Disha`) while keeping analytics & exports unbounded.

2. **Sharing Fuel Receipt or Ride Photos Fails (`FileProvider` Missing `synced_photos/`)**
   - **Location:** [`app/src/main/res/xml/file_paths.xml` (`L1-5`)](../app/src/main/res/xml/file_paths.xml#L1-L5) vs [`FuelioSyncManager.kt` (`L48-49`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L48-L49) and [`MainActivity.kt` (`L2430-2445`)](../app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt#L2430-L2445)
   - **Root Cause:** `file_paths.xml` only declares `<cache-path name="snapshots" path="snapshots/" />` and `<external-files-path name="logs" path="logs/" />`, while `photoStorageDir()` writes receipts/ride photos to `context.filesDir/synced_photos/`. Calling `FileProvider.getUriForFile(...)` throws `IllegalArgumentException` (swallowed by `runCatching`).
   - **Fix:** Add `<files-path name="synced_photos" path="synced_photos/" />` to `file_paths.xml` and surface toast feedback if sharing fails.

3. **`calibrationUpdate0x73()` Corrupted Hybrid Byte-Order Encoding**
   - **Location:** [`JupiterFrameBuilder.kt` (`L251-275`)](../app/src/main/java/dev/jupiter/xonnect/protocol/JupiterFrameBuilder.kt#L251-L275) vs [`followMeHeadlamp0x73` (`L217-243`)](../app/src/main/java/dev/jupiter/xonnect/protocol/JupiterFrameBuilder.kt#L217-L243)
   - **Root Cause:** `BigInteger.valueOf(value.toLong()).toByteArray().reversedArray()` reverses big-endian bytes into little-endian, then copies them **right-aligned** (`offset = 4 - len`) into `b[5..8]`. For `value = 5000` (`0x1388`), it produces `[00, 00, 88, 13]`—neither little-endian 32-bit (`88 13 00 00`) nor big-endian (`00 00 13 88`, which `followMeHeadlamp0x73` correctly sends). Values `128..255` also gain a `0x00` sign byte in `BigInteger.toByteArray()`, corrupting length.
   - **Fix:** Match the verified BE layout used in `followMeHeadlamp0x73` (or explicit fixed-width unsigned `ByteArray` helpers without `BigInteger` sign bytes) after reading a real `0x5A 0x37` calibration response (`ACTION_READ_CALIBRATION`) from `TVSNT0FHB1790`.

4. **`0.0 km` & `< 9V` Key-Off Odometer / Fuel Artifacts Corrupt Ride Distance & Trigger False Refuel Banners**
   - **Location:** [`RideAnalyticsModels.kt` (`L271-296`, `L419-430`)](../app/src/main/java/dev/jupiter/xonnect/data/RideAnalyticsModels.kt#L271-L296)
   - **Root Cause:** Inside `ActiveRideAccumulator.onTelemetry()`, `odometerKm`, `tripFKm`, and `fuelBars` are recorded **before** checking `!isKeyOffDecay` or `odo > 0.0` (unlike `LastScooterSnapshot`, which guards `odo > 0.0`). Similarly, `RefuelJumpDetector.observe()` does not ignore transient `0`-bar / key-off frames.
   - **Fix:** Ignore `odometerKm <= 0.0` and key-off (`batt < 9.0V` with `rpm == 0, speed == 0`) or `<= 10°C` scooter-off sensor rows (`maddyride` commit `78130cc`) in `ActiveRideAccumulator` and `RefuelJumpDetector`, and validate `startOdoKm` plausibility (`endOdo - startOdo` vs integrated speed distance) before trusting odometer delta (`jupiter-iq` 60s start/end rule).

5. **CSV Logging & Replay Frame-Rate Bias + Key-Off Contamination**
   - **Location:** [`RideForegroundService.kt` (`L912-935`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L912-L935), [`FuelioSyncManager.kt` (`L629-637`)](../app/src/main/java/dev/jupiter/xonnect/data/FuelioSyncManager.kt#L629-L637), [`RideChartAnalyzer.kt` (`L151-195`)](../app/src/main/java/dev/jupiter/xonnect/data/RideChartAnalyzer.kt#L151-L195)
   - **Root Cause:**
     1. Live `appendRideCsv()` writes a combined row on every `0x10`/`0x11`/`0x18`/`0x19` packet (`7–15 Hz`), then `parseRawTelemetryCsv()` replays `onTelemetry()` for `0x10`, `0x18`, AND `0x19` on *every* CSV row—multiplying `ecoFrames`/`powerFrames` and weighting averages by BLE burst density rather than time. Also, `ride_*.csv` omits `iss_active`, `iss_dur_raw`, and `ignition_on`, so CSV backfill loses `0x11` & `0x19` iSS durations.
     2. In `RideChartAnalyzer.parseCsvLines()`, `rawBat in 9.0f..16.5f` filters out `< 9V` capacitor-decay voltage, **but still adds that row's `0` speed/RPM into `points` and `standingPct`**.
   - **Fix:** Skip key-off rows (`batt < 9.0V && speed == 0 && rpm == 0`) upfront in `RideChartAnalyzer`, downsample CSV writes to `1 Hz` (or record explicit `data_id` + `ignition_on` + `iss_active` + `iss_dur` columns), and guard `importCombinedBackupZip()` against double-importing `tripsCsvText` + `ecu_raw_logs/`.

---

### P1 — Battery Drain, BLE Stability, Navigation & Concurrency Bugs

6. **Infinite `PARTIAL_WAKE_LOCK` Drain When Scooter Is Parked**
   - **Location:** [`RideForegroundService.kt` (`L389`, `L730-759`, `L762-769`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L730-L769)
   - **Root Cause:** `connectToScooter()` acquires a non-expiring `PARTIAL_WAKE_LOCK` (`JupiterXonnect:BleLink`). When the scooter ignition turns off (`onUnexpectedDisconnect`) and `autoReconnect == true`, `reconnectJob` loops `[2, 4, 8, 15, 20, 30]s` forever, firing 15-second `connectGatt` timeouts back-to-back all night **while holding the wake-lock continuously**—and `BootReceiver` on Android 15 (`targetSdk = 35`) can throw `ForegroundServiceStartNotAllowedException` without `CompanionDeviceManager`.
   - **Fix:** Release `wakeLock` as soon as GATT drops or when entering long standby backoff; cap rapid active retries to `~60–90s` then hand off to **hardware `CompanionDeviceManager.startObservingDevicePresence()`** (zero wakelock, zero polling, wakes the FGS legally on Android 12–16 when `TVSNT*` advertises!).

7. **`ClusterSwitchGestureTracker` Double-Tap Window (`1,350 ms`) Races 1 Hz Telemetry**
   - **Location:** [`ClusterSwitchGestureTracker.kt` (`L144`)](../app/src/main/java/dev/jupiter/xonnect/ble/ClusterSwitchGestureTracker.kt#L144)
   - **Root Cause:** Live `JUPITER_U566` `0x10` switch samples arrive at `~1 Hz` (`1000 ms`). A human double-tap requires press `t = 0 ms`, release sample `t = 1000 ms`, second press `t = 2000 ms` (`2,000 ms` apart). Because `DEFAULT_MULTI_TAP_WINDOW_MS = 1_350L`, `HandlebarSwitchRouter`'s `pollJob` prematurely fires `SINGLE_PRESS` before the second press sample ever arrives (notice the unit test had to override `multiTapWindowMs = 2_200L` to pass!).
   - **Fix:** Dynamically adapt `multiTapWindowMs` based on observed inter-`0x10`-frame interval (e.g. `2_400L` at `~1 Hz`, `850L` if `<= 250 ms`), and either adapt `SilenceGapDetector` or remove dead code cleanly.

8. **`CallControlManager` Thread Races, `3.6 s` Blocking `Thread.sleep()`, & Executor Leak**
   - **Location:** [`CallControlManager.kt` (`L136-146`, `L451-521`, `L689-696`)](../app/src/main/java/dev/jupiter/xonnect/calls/CallControlManager.kt#L451-L521)
   - **Root Cause:** `acceptCall()`, `rejectCall()`, `clearCallState()`, and `triggerSimulatedCall()` mutate `@Volatile` fields and `RideStateStore` on caller threads (UI/IO) concurrently with `executor` callbacks; `retryReadCallLogNumber()` blocks the single-thread `executor` with `Thread.sleep(900L)` x 4 (`3.6 s`), stalling queued telephony state transitions; and `stop()` never shuts down `executor`. Also `TelecomManager` + `CallNotificationExtractor` strip hardcoded `+91` instead of flexible country/trunk normalization.
   - **Fix:** Replace `Thread.sleep()` with non-blocking coroutine/scheduled retries, serialize all `CallControlManager` state mutations on one actor/executor, and cleanly unregister/shutdown without breaking service restarts.

9. **GATT & Mutex Edge Cases in `ScooterBleTransport` & `RideForegroundService`**
   - **Location:** [`ScooterBleTransport.kt` (`L208-229`, `L281-285`, `L342-350`, `L378`, `L450`, `L470-486`)](../app/src/main/java/dev/jupiter/xonnect/ble/ScooterBleTransport.kt#L266-L357) and [`RideForegroundService.kt` (`L207-247`, `L498-509`, `L980-990`)](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L484-L510)
   - **Root Causes:**
     - `reEnableNotifications()` calls `writeDescriptor()` **without `writeMutex`**, risking `ERROR_GATT_WRITE_REQUEST_BUSY (201)`.
     - `closeGatt()` and `completeGattReady()` call `mainHandler.removeCallbacksAndMessages(null)`, wiping unrelated queued runnables.
     - `ACTION_APPLY_GREETING`, `ACTION_APPLY_BRIGHTNESS`, `ACTION_READ_CALIBRATION`, `ACTION_SEND_CALIBRATION` call `transport.write()` **without `clusterFrameLock`**, so they can interleave mid-pair inside `0x5B 0x4F -> 180 ms -> 0x5A 0x4E` or `0x62/0x63/0x60`.
     - If `keepalive 0x4A` write fails (`pingOk == false`), the `else` block skips the RX silence watchdog—meaning consecutive GATT write failures never trigger reconnect recovery!
     - `performSingleWrite()` tries `WRITE_TYPE_NO_RESPONSE` first; if Android omits `onCharacteristicWrite`, every write waits the full `750 ms` timeout inside `writeMutex`! Meanwhile **`TVSRideCompanion`, `ntorq-console`, `twistgrip`, `RideLink`** all documented `WRITE_TYPE_DEFAULT` on some SmartXonnect firmwares (while `jupiter-iq` observed `NO_RESPONSE` on `U566` Dec 6).
     - `STATE_CONNECTED` with `status != GATT_SUCCESS` is ignored in `onConnectionStateChange`, wasting 15s waiting for the connect watchdog.
     - `MainActivity.onStop()` unconditionally clears `manualDisconnectSuppress = false`, so screen rotation or backgrounding after hitting **Disconnect** immediately triggers auto-reconnect! And `RideForegroundService.onDestroy()` omits synchronous `transport.disconnect()` close.

10. **Navigation Listener Rebind, Screen-Off Watchdog, `rowCount = 2` Mismatch & Open-Ring Roundabouts**
    - **Location:** [`RideNotificationListener.kt` (`L54-114`)](../app/src/main/java/dev/jupiter/xonnect/bridges/RideNotificationListener.kt#L54-L114), [`NavClusterSender.kt` (`L47`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavClusterSender.kt#L47), [`NavIconClassifier.kt` (`L220-255`, `L539`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavIconClassifier.kt#L220-L255), [`NavRouteTracker.kt` (`L30-42`)](../app/src/main/java/dev/jupiter/xonnect/nav/NavRouteTracker.kt#L30-L42)
    - **Root Causes:**
      - Missing `NotificationListenerService.requestRebind(ComponentName)` on app launch/update (implemented in both `Disha` and `TVSRideCompanion`): after ADB/APK upgrades, Android frequently leaves the listener unbound until reboot.
      - **`NavClusterSender` sets `rowCount = 2` whenever text > 17 chars**, yet never sends a row-2 text frame (and on `Jupiter`, `0x50` is **`PICTOGRAM_NAME`**, not row 2 text!). `TVSRideCompanion v4.1.7` (Dec 16) captured 249 official frames and proved `rows = 1` + alternating text stopped cluster page-flip fighting!
      - **`TVSRideCompanion v4.1.8` (Dec 17)** measured real screen-off Google Maps notification repost pauses lasting > 60s and raised its nav stale timeout from `60s -> 180s` (and noted Android 16 `Notification.ProgressStyle` / Samsung One UI Now Bar repost pacing). `JupiterXonnect` relies purely on `12s` `onNotificationRemoved` debounce and only detects `isRerouting` when `progressMax > 0` (`NavRouteTracker`).
      - `NavIconClassifier` outside flood-fill treats any open-exit roundabout SVG ring as having zero enclosed `holeCells`, misclassifying it as a normal turn, and `MapsTurnIconReader` permanently locks `templateLoadAttempted = true` on the first run even if Maps was updating or templates returned empty, while running ~60 drawable decodes synchronously on the listener thread.

---

### P2 — Behavioral Polish, Completeness & Documentation Drift

11. **`Find My Scooter` Sticky Flag (`0x4A[17] = 1` Loops Forever):** Setting `findMyScooter = true` continuously transmits `1` every 2s until manually toggled off (only cleared on process restart). Matching `Scoot-releases` (`1` for ~10 packets / 20s then auto-reset `false`) prevents draining the scooter battery or nagging the buzzer indefinitely.
12. **ZIP Backup Omissions & Edge Cases (`FuelioSyncManager`):** `writeCombinedZip()` omits `BridgeSettings` (`PrefsStore` — saved scooter, service odo, insurance/PUC dates, fuel price, SMS template, button mode, calibration settings, `LastScooterSnapshot`), omits `starred`, `avg_*`, `avg_ife_kmpl`, and `iss_duration` in `jupiter_trips_full_ecu.csv`, drops identically-named photos via `.distinctBy { it.name }`, exports at most 1 receipt photo per fill in `writeFuelioCsv()`, and can double-import a ride if `StartOdo`/`StartTime` shifts >10s between CSV logs and exported summary CSV.
13. **Main-Thread Disk/Bitmap I/O in Compose UI & Slider `apply()` Spam:** `Export CSV` ([`MainActivity.kt#L1896`](../app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt#L1896)), `Save/Share Ride Card` (`#L1973`), `Snapshot Export` (`#L858`, `#L2118`), `PhotoThumbnailStrip` (`#L2387`), `PhotoViewerDialog` (`#L2417`), and every slider drag tick in [`SettingsTab.kt` (`L396, L416`)](../app/src/main/java/dev/jupiter/xonnect/ui/SettingsTab.kt#L396-L416) run blocking I/O or bitmap decodes on the UI thread, and `RideStateStore` copies a 250-item log list on every TX/RX frame. Also `MultiRideTrendsCard` in `RideTelemetryCharts.kt` and `SilenceGapDetector.kt` are orphaned dead code, and `Load Sample ECU` (`#L346`) unexpectedly saves a real snapshot PNG to cache!
14. **Documentation Drift:** `README.md` and `CHANGELOG.md` stop at `v0.3.7`, while `app/build.gradle.kts` is `v0.4.1` (`19`) and `docs/ROADMAP.md` already lists `v0.4.0–v0.4.2` features (search, filter, quick actions, service card, calibration panel). Notice `SettingsTab.kt` still retains `"Test Nav Frames"` even though `"Send Test Turn"` was removed from Home.

---

## 3. Protocol Frontier: Verified Findings from Peer Repos (`2026-12` Captures)

Cross-referencing official-app captures and DEX audits from `TVSRideCompanion v4.1.7–v4.1.9`, `ntorq-console`, `maddyride`, `jupiter-iq`, `Disha 1.6.0`, `RideLink v1.3.0`, and `TVS-Ronin-App v0.6.15` surfaces high-value wire improvements to test and wire on `JUPITER_U566`:

| Frame / Byte | What Peers Confirmed (`2026-12`) | Current State in `JupiterXonnect` | Action for `JupiterXonnect` |
|---|---|---|---|
| **`0x5B 0x4A` byte `10` (Missed Calls)** | `TVSRideCompanion v4.1.8` (`2026-12-17`) confirmed live on Ntorq: populating unread missed calls makes cluster firmware show `"N MISSED CALLS"`; `RideLink` also wires it for Jupiter | [`RideForegroundService.kt#L669`](../app/src/main/java/dev/jupiter/xonnect/service/RideForegroundService.kt#L668-L674) omits `missedCalls` -> sends `0` | Count missed calls from `NotificationListener` / `CallLog` (cleared when trip ends or viewed) and populate `b[10]` |
| **`0x5B 0x4A` bytes `2`, `4`, `11` (Signal, Temp, Net)** | `jupiter-iq` 6 Dec capture + `RideLink`: real `SignalStrength` `0..4` (`requestCellInfoUpdate` when screen off!), `NETWORK_TYPE` (`0` Wi-Fi/none, `3` 3G, `4` LTE, `5` 5G), weather `tempC + 40` in byte `4` | Hardcodes `networkType = 4`, fakes `signalLevel` (`0/2/4` from `NET_CAPABILITY_INTERNET`), sends `40` (`0°C`) in `b[4]` | Wire real `TelephonyManager` `signalLevel` + `dataNetworkType` + cached Open-Meteo temp when available |
| **`0x5B 0x5C` (City) & `0x5B 0x5D` (Weather)** | Decoded in `ntorq-console` (`2026-12-16`, `1714` frames, zero unknown) & wired on Jupiter 125 in `maddyride` (`ClusterWeatherBridge.kt`: sends city + `"24C Cloudy"`, note check `0x5A` vs `0x5B` start byte!) | **Absent** (`RideLink`/`TVS-Ronin` use `0x5B`, `maddyride` `ClusterWeatherBridge` writes `0x5A` — test both against official U566 capture!) | Add opt-in city/weather cluster push on connect & 15-min interval (respecting offline privacy toggle) |
| **`0x5A 0x4E` byte `10` (`rows`) & byte `14` (Nav Status)** | `Disha/TvsProtocol.status()` decodes `b[14]`: `8` arrive, `3` left `<65m`, `4` right `<65m`, `1` turn `65..1000m`, `5` straight `>1000m`/`<65m`; `TVSRideCompanion` round-2 captures confirmed `5` @ `50m` and `1` @ `500m`, plus `rows=1` | Always writes `b[14] = 0` and sometimes writes `rowCount = 2` without sending a row-2 frame | Lock `rowCount = 1` (preventing `0x50` pictogram confusion / page-flip) and test `b[14]` stage values on `TVSNT0FHB1790` |
| **Connect Timing & Silent-Drop Guard (`10.9s`)** | `jupiter-iq` discovered scooter emits 1 spurious 18-byte `5A 10 ...` frame pre-write and **drops the link after `10.9s` (`status=19`)** if no `5B 4A` arrives; TVS Connect sends `5B 4A` within `30 ms` of CCCD | `ScooterBleTransport` delays `900 ms` MTU + `1500 ms` CCCD fallback + `keepaliveJob` polls `120 ms`; works when MTU succeeds fast | Trigger immediate initial `0x5B 0x4A` + `0x5B 0x52` handshake callback on `completeGattReady()` (matching `maddyride` `onSubscribed`) & ignore non-20B `5A 10` pre-handshake packet cleanly |
| **Official Handshake & Cluster Status Icons** | `TVS-Ronin-App v0.6.15` & `maddyride`: `greeting (0x52) -> status (0x4A) -> location (0x5C) -> climate (0x5D)` (plus `0x5B 0x63 "REACHED"` on arrival in `jupiter-iq`) | Sends single `0x4A -> 150ms -> 0x52` | Capture official TVS Connect v8.14+ on `TVSNT0FHB1790` to confirm exact `0x5C/0x5D`, `0x5A 0x53` settings, and `"REACHED"` behavior |
| **`0x5B 0x9C` Social / Messaging Badges & `0x11[12]` Turn Indicators** | `RideLink` confirmed byte-18 checksum is required for `0x5B 0x9C` (WhatsApp/IG/FB unread counts) to render on TFTs; `0x11[12]` reports turn-indicator status | `turnIndicatorStatus` decoded at `0x11[12]` but unused; `0x9C` & `0x53` SMS not built | Expose unread WhatsApp/SMS badge opt-in & use `0x11[12]` for left-turn-indicator-left-on rider warning |
| **GATT `WRITE_TYPE_DEFAULT` vs `NO_RESPONSE`** | Official Ntorq (`ntorq-console`/`RideLink`/`twistgrip`) captures use `WRITE_TYPE_DEFAULT`, whereas `jupiter-iq` Dec 6 Jupiter U566 capture observed `NO_RESPONSE` on handle `0x0022` | Tries `NO_RESPONSE` first; blocks `750ms` if callback omitted | Add per-device / Settings toggle or fast non-blocking `NO_RESPONSE` path while keeping `WRITE_TYPE_DEFAULT` fallback |

> [!NOTE]
> **`JUPITER_U566` vs Ntorq Divergence Guard:** Remember `JupiterXonnect` has hardware-verified `JUPITER_U566` behaviors (big-endian `0x10`, `0x10[6]` fuel low nibble, `0x10[10] * 0.5%` throttle, `0x5A 0xF1` theme-2 `0x60..0xA0`, `0x5B 0x62`/`0x63`/`0x60` music). Any newly imported protocol byte (`0x4E[14]`, `0x5C`/`0x5D`, `0x4A[10]`, `0x5B 0x9C`) should be verified via an HCI snoop or live capture on `TVSNT0FHB1790` (or gated under an experimental toggle) before becoming default.

---

## 4. What Can Be Added: Prioritized Features & Tangible Rider Benefits

### 4.1 Phone-Loss-Proof Backup & Migration Suite *(Addresses User Request Directly)*

`JupiterXonnect` currently sets `android:allowBackup="false"` and relies on manual **Trips -> `Backup .zip`**. Combining the best designs from **`Disha`**, **`RideLink`**, and **`maddyride`** gives complete protection when upgrading phones or recovering from a lost phone:

1. **Layer 1 — Instant Fix: Enable Android OS Google One Auto Backup (`allowBackup="true"`)**
   - Change `android:allowBackup="false"` in `AndroidManifest.xml` with scoped `<data-extraction-rules>` / `<full-backup-content>` covering `databases/jupiter_xonnect.db` and `shared_prefs/` (excluding `files/logs/*.csv` so the app stays safely under Android Auto Backup's 25 MB quota).
   - *Benefit:* Zero setup; SQLite rides, fuel logs, and settings auto-restore onto a new phone during Android setup.
2. **Layer 2 — Lossless Scheduled SAF Auto-Backup (`Disha` Pattern, Zero Accounts)**
   - Add `settings.json` + complete ride SQLite columns (`starred`, `avg_*`, `avg_ife_kmpl`, `iss_duration`) into `writeCombinedZip()`, fix photo basename collisions, and add **`AutoBackupWorker` (`WorkManager` / `AlarmManager`)** that writes a rolling backup daily (or after every finished ride) to a user-picked Google Drive / `Documents/JupiterXonnect/` SAF URI—complete with `Disha`'s empty-app guard (`if (counts == 0) skip`) so a fresh install never overwrites cloud data.
   - *Benefit:* Works with Google Drive, FolderSync, or **Syncthing** straight to your Windows/Mac PC without needing any Google OAuth or backend server.
3. **Layer 3 — Real-Time Cloud Sync (Google Drive AppData / `RideLink`-Style Firebase OR `maddyride` Supabase)**
   - Optional Google Sign-In syncing rides, fuel stops, and settings immediately after each ride ends (using `WorkManager` offline-retry + **`RideLink`-style Conflict Resolver**: `Merge`, `Use Cloud`, `Use Phone`, `Delete Cloud`).
   - *Benefit:* Even if a phone is lost or smashed **minutes after finishing a ride**, every ride and fuel receipt is already off-device and merges cleanly onto the replacement phone.

---

### 4.2 High-Impact Feature Additions (By Tier & User Benefit)

| Priority | Feature / Change | Benchmark Source(s) | Concrete Benefit to the Rider |
|---|---|---|---|
| **Tier 1** | **Quick Settings Shade Tile (`ScooterTileService`)** | `Disha` (`BikeTile`), `RideLink` (`ConnectionTileService`) | Pull down Android Quick Settings and tap once to connect/disconnect—prompts to turn Bluetooth on if disabled, zero need to unlock & hunt for the app. |
| **Tier 1** | **Hardware `CompanionDeviceManager` Presence Auto-Start** | `Twistgrip`, `maddyride`, Android 14–16 API | Eliminates the `PARTIAL_WAKE_LOCK` battery drain completely, fixes Android 15 `BootReceiver` background start blocks, and wakes the bridge within ~1–2s whenever the Jupiter ignition switches on. |
| **Tier 1** | **Proactive Service, Insurance & PUC Notifications + Petrol Finder** | `Disha` (`ServiceReminder`), `RideLink` (`CareNotifier`), `maddyride` (`predictService`) | `ServiceCountdownCard` gains real alerts: `AlarmManager` warning 1 day before service/insurance/PUC expiry AND 300–500 km ahead of next service odometer; low-fuel notification includes a 1-tap **"Find Petrol"** (`geo:0,0?q=petrol`) button. |
| **Tier 1** | **Nav HUD Upgrade: Dynamic Phrases, Street Abbreviations & Rebind Self-Heal** | `TVSRideCompanion v4.1.6–v4.1.9`, `ntorq-companion`, `Disha` | Alternating `"IN 200M LFT"` / `"LFT NOW"` / `"EXIT 2 NOW"` countdown phrases + non-ASCII transliteration + `180s` screen-off watchdog + `NotificationListenerService.requestRebind()` so Google Maps mirroring never silently dies after APK updates or lockscreen pauses. |
| **Tier 2** | **Safety Rules Engine (`RideSafetyWatch`) & Helmet Audio Earcons** | `twistgrip` (`Watch.kt`), `TVS-Ronin-App`, `ntorq-companion`, `Disha` & `TVS-Raider-Navigation` (`USAGE_ALARM`) | Detects **walked-away with ignition on** (link drops within 3s of live stationary frames), **battery not charging** (`< 13.0V` at `>= 2000 RPM` for 30s), **weak battery** (`<= 11.0V` for 15s), **engine overheating** (`>= 115°C`), **turn indicator left on** (`0x11[12]` moving `> 15 km/h` for `> 25s`), and **overspeed**—with optional subtle helmet TTS/earcon tones (music ducking) & silent-bypass vibration. |
| **Tier 2** | **Parked GPS Pin, Route Map Trace, GPX Export & "Used While Away" Check** | `ntorq-companion` (`UsageWatcher`), `RideAtlas`, `maddyride` (`RouteTraceCanvas`), `Twistgrip` (`Recorder`) | Saves GPS fix on BLE disconnect for 1-tap **Walk to Scooter** directions; flags unauthorized movement/fuel drop (`deltaOdo >= 0.3 km`, `>= 2 fuel bars`, or `> 150 m` move); plots speed-colored route maps & exports standard `.gpx` tracks (e.g. for Relive/Strava/Google Earth). |
| **Tier 2** | **Landscape Handlebar-Mount Cockpit + Daylight High-Contrast Mode** | `Twistgrip` (`Sunlight`), `Disha` (`v1.6.0`), `JupiterXonnect ROADMAP.md` | Full-screen auto-rotating (or locked) high-contrast daylight & OLED cockpit for phone-mounted rides with oversized speed, 10-segment RPM shift bar, big turn arrow, iSS status, thermal badge, and foreground `FLAG_KEEP_SCREEN_ON`. |
| **Tier 2** | **Rider Intelligence & Fuel Efficiency Sweet-Spot Analytics** | `Twistgrip` (`InsightMath`, `RecordBook`), `jupiter-iq`, `maddyride` | Adds **Fuel Economy by Speed Band (`km/L` sweet spot)**, **Engine Warm-Up Curve**, **RPM Time Bands**, **Harsh Brake / Smooth Throttle Eco Score**, **"Not a Ride" / Walk Exclusion + Undo**, and **Personal Records & Riding Streaks** (max speed, longest ride, best economy, consecutive riding days). |
| **Tier 3** | **Automation Intents, "Lend to TVS Connect" & Redacted Debug Export** | `Twistgrip` (`Automations`), `jupiter-iq`, `Disha` (`LogRedactor`), `TVSRideCompanion` | Broadcast `ride_started` / `ride_ended` / `alert` intents for **Tasker / MacroDroid / Samsung Modes & Routines** (auto-DND, auto-Spotify, gate triggers); 1-tap **"Lend 60s to TVS Connect"** pause; and privacy-scrubbed diagnostic `.zip` (stripping MAC, road names, caller names) for safe GitHub bug reports. |
| **Tier 3** | **Custom Rider Bike Photo, Speedo Face Emulator & Hardware-Free Simulators** | `Disha` (`BikePhoto`), `ntorq-console`, `maddyride` (`jupiter-bench.py` + `scoot-sim`), `apache_ble_lab` | Upload your own scooter photo in Settings/Garage; test `JupiterXonnect` end-to-end against `ntorq-console` / `scoot-sim` + ADB mock GPS injector + CI unit tests for `ScooterBleTransport` & `RideDatabaseHelper` without needing to run outside to the scooter on every code edit. |

---

## 5. Recommended Implementation Roadmap

### Phase 1 — Correctness, Power & Reliability Hardening *(Target: `v0.4.2`)*
- [ ] Fix `RideDatabaseHelper.listRides()` `LIMIT 200` truncation & deduplicate CSV imports by SQL index.
- [ ] Add `files-path name="synced_photos"` to [`file_paths.xml`](../app/src/main/res/xml/file_paths.xml) and move UI bitmap/CSV exports off the main thread.
- [ ] Guard `0.0 km` / `< 9.0V` / `<= 10°C` key-off artifacts in `ActiveRideAccumulator`, `RefuelJumpDetector`, and `RideChartAnalyzer`; fix `appendRideCsv()` 1 Hz sampling + iSS state columns.
- [ ] Fix `calibrationUpdate0x73()` byte-order encoding and align `MainActivity.onStop()` / `RideForegroundService.onDestroy()` disconnect lifecycle.
- [ ] Increase `ClusterSwitchGestureTracker.DEFAULT_MULTI_TAP_WINDOW_MS` to match `~1 Hz` telemetry (`2,400 ms`), lock `NavClusterSender` `rowCount = 1`, wire `NotificationListenerService.requestRebind()`, and make `Find My Scooter` a timed `20s` pulse.
- [ ] Flip `android:allowBackup="true"` with `<data-extraction-rules>` (DB + prefs) and add `settings.json` + lossless JSON ride metadata to `writeCombinedZip()`.

### Phase 2 — Zero-Drain Connectivity, Safety & Automated Backups *(Target: `v0.5.0`)*
- [ ] Replace overnight `PARTIAL_WAKE_LOCK` reconnect polling with `CompanionDeviceManager` presence monitoring (`ObservingDevicePresenceRequest` + bounded active retries).
- [ ] Add Android **Quick Settings Tile** (`ScooterTileService`).
- [ ] Add scheduled **Daily Auto-Backup** (`WorkManager` + SAF URI + empty-app overwrite guard) and optional **Google Drive / Firebase Conflict-Aware Cloud Sync**.
- [ ] Add **`ServiceReminder` + Insurance/PUC Notifications** and **`RideSafetyWatch`** (`walked-away key-on`, `not charging`, `weak battery`, `indicator left on`, `low-fuel petrol finder`, `engine hot`).
- [ ] Populate dynamic `0x5B 0x4A` fields (`missedCalls` byte `10`, real cellular `signalLevel` & `networkType`), dynamic countdown nav cues (`"IN 200M LFT"`), `180s` screen-off nav watchdog, and redacted bug-bundle export.

### Phase 3 — Cockpit Modes, Location & Advanced Insights *(Target: `v0.6.0`)*
- [ ] Optional **Parked GPS Pin + "Used While Away" Audit + Speed-Colored Route Maps & `.gpx` Export**.
- [ ] **Landscape Handlebar-Mount Cockpit + Daylight High-Contrast / Stone-Cobalt Light Theme**.
- [ ] **Helmet Audio Earcons / TTS** + **Tasker / Samsung Routines Automation Broadcasts** + **"Lend to TVS Connect"**.
- [ ] **Speed-Band Mileage Sweet Spot**, **Warm-Up Curve**, **Smoothness EcoScore**, **Records/Streaks**, and **`0x5C`/`0x5D` Weather & City Cluster Bridge** (verified live against `TVSNT0FHB1790`).

---

## 6. Verification & Hardware Testing Checklist (`TVSNT0FHB1790`)

Before finalizing protocol enhancements in Phase 1–2, verify these specific hardware items on your 2025 Jupiter 125 (`TVSNT0FHB1790`) or against `ntorq-console`:
1. Confirm `0x5A 0x37` calibration replies for IDs `9` (iSS wait), `18` (Follow-Me headlamp), and `23` (TSL auto-cancel) using Settings -> Cluster Calibration -> `Read`.
2. Confirm whether `TVSNT0FHB1790` renders `"N MISSED CALLS"` when `0x5B 0x4A[10] > 0`, and check `0x5B 0x5C`/`0x5D` (`0x5A` vs `0x5B` lead byte) and `0x5A 0x4E[14]` behavior against an Android HCI snoop of TVS Connect `v8.14.3+`.
3. Confirm GATT characteristic write latency on `00005352`: compare `WRITE_TYPE_NO_RESPONSE` vs `WRITE_TYPE_DEFAULT` callback timing in Live BLE Frame Logs (`RX`/`TX`/`SYS`).
4. Validate `CompanionDeviceManager` wakeup latency from cold standby when turning the Jupiter ignition ON.
