# Changelog

All notable versions of **JupiterXonnect** starting from the initial phone-verified release.

## [0.5.0] - 2026-12-17 *(3-Layer Google Drive Auto-Backup & Jupiter-Only Fuelio CSV Sync)*
### Added
- **3-Layer Data Protection & Automatic Cloud Backup (`dev.jupiter.xonnect.backup`, `backup_rules.xml`, `data_extraction_rules.xml`):**
  - **Layer 1 (Android Auto Backup + Device Transfer):** Enabled `android:allowBackup="true"` with `<cloud-backup>` scoped to `jupiter_xonnect.db` and `jupiter_xonnect_prefs.xml` (safely under Google's 25 MB limit) while keeping `synced_photos/` and `logs/` in `<device-transfer>` for cable phone migrations.
  - **Layer 2 & 3 (Google Drive REST API v3 + WorkManager):** Added pure `HttpURLConnection` Drive client (`GoogleDriveRestClient`) using `https://www.googleapis.com/auth/drive.file` and `Play Services` `Identity.getAuthorizationClient`, creating a dedicated `JupiterXonnect Backups/` Drive folder with `jupiter_xonnect_backup_latest.zip`, `jupiter_trips_full_ecu.csv`, `fuelio_logs.csv`, and `jupiter_settings.json`. Uses exact fixed-length streaming multipart uploads, temporary `cacheDir` staging, automatic post-ride upload triggers (`finalizeAndPersistActiveRide`), 24h periodic sync (`GoogleDriveBackupWorker`), 1-tap **Restore Drive**, and an in-app **OAuth setup details / Copy SHA-1** helper.
  - **PC Safety Tooling (`scripts/`):** Added `backup_phone.ps1`, `restore_phone.ps1`, and `safe_install.ps1` (pre-install PC snapshot → unit tests + APK build → in-place `adb install -r -d` → post-install snapshot) so `connectedDebugAndroidTest` uninstalls can never wipe live phone data.
- **Content-First `"Jupiter"` Fuelio CSV Sync (`FuelioSyncManager`, `RideDatabaseHelper`):**
  - Inspects each CSV's `## Vehicle` section (`Name`, `Description`, etc.) and filename so only Fuelio logs containing `Jupiter` (including backups stored under generic names like `car-1-sync.csv`) are imported, skipping other vehicles cleanly.
  - Removed Fuelio receipt photo scanning/downloading/matching so syncing pulls fuel & cost logs cleanly without downloading unrelated images, fixed intra-batch `mergeFuelEntries` duplicates across multiple CSV backups, and tightened ZIP photo matching to `externalId.length >= 4`.

## [0.4.3] - 2026-12-17 *(5-Tab OLED Cockpit UI Overhaul & Proactive Maintenance)*
### Changed
- **5-Tab Architecture (`MainActivity`, `AnalyticsTab`, `SettingsTab`, `CockpitComponents`):**
  - Split the app into **Home**, **Trips**, **Analytics**, **ECU**, and **Settings** tabs using the OLED dark cockpit palette (`#050811` / `#0E1628`) and tabular monospace telemetry gauges.
  - **Home:** Consolidated Digital Cluster summary (with persistent `HomeScooterStats` odometer even offline), Navigation HUD mirror, Now Playing & Handlebar Audio/Voice controls, and Call banner.
  - **Trips:** Dedicated ride history, Search/Filter chips, Fuel Economy summary, Service & Maintenance countdown card, and Fuelio / Google Drive sync panel.
  - **Analytics (`AnalyticsTab`):** Dedicated Weekly, Monthly, and Per-Day telemetry trend charts + 1 Hz single-ride interactive scrubber charts (`RideTelemetryCharts`, `RideChartAnalyzer`).
  - **Settings (`SettingsTab`):** Unified hub hosting Bluetooth Scooter scanning/pairing, `6/6` Phone Readiness checks (Bluetooth, Notification Access, Phone/Call, SMS, Appear on Top, Unrestricted Battery + `CompanionDeviceManager` prompt), Voice/Media/Nav preferences, Cluster Calibration, Service + Insurance/PUC expiry dates, Google Drive Auto-Backup, and an inner **Live BLE Frame Logs** subpage.
- **Proactive Maintenance & Insurance/PUC Notifications (`MaintenanceReminderScheduler`):** Schedules threshold-crossed local notifications for upcoming odometer/date service, insurance expiry, and PUC expiry.

## [0.4.2] - 2026-12-17 *(Deep Research Audit, Zero-Wakelock Standby & P0 Protocol Fixes)*
### Fixed & Added
- **Parked Battery Drain & Fast Reconnect (`ScooterBleTransport`, `ScooterCompanionManager`, `RideForegroundService`):**
  - Scoped `PARTIAL_WAKE_LOCK` strictly to active GATT links (2h safety ceiling, immediately released on disconnect), dropping into zero-wakelock standby backed by hardware `BluetoothLeScanFilter` + Android `CompanionDeviceManager` presence observer (`ScooterCompanionDeviceService`) that auto-wakes on key-on.
  - Added immediate `30 ms` post-CCCD fast-connect handshake (`0x5B 0x4A` + `0x5B 0x52` + active Nav/Call/Media replay) and `RideNotificationListener.requestRebind()` self-healing.
- **P0 Correctness & Data Integrity (`RideDatabaseHelper`, `file_paths.xml`, `HandlebarSwitchRouter`, `JupiterFrameBuilder`):**
  - Removed the `LIMIT 200` cap from `RideDatabaseHelper.listRides()` and truncated CSV exports; added `synced_photos/` to `file_paths.xml` to fix photo sharing; fixed `HandlebarSwitchRouter` call-end switch release edge latch (`wasCallPhaseActive`); fixed `calibrationUpdate0x73()` big-endian right-aligned payload encoding; set `rows=1` on `NavClusterSender` with `<1000m` arrow countdowns.
- **Live Phone Telemetry & Opt-In Cluster Weather (`PhoneStatusTelemetryProvider`, `JupiterFrameBuilder`):**
  - Populated live cellular signal level, network type (`2G..5G`), and phone battery buckets in `0x5B 0x4A` alongside opt-in coarse-location city (`0x5B 0x5C`), weather summary (`0x5B 0x5D`), and ambient temp (`0x5B 0x4A[4]`) via Open-Meteo (`docs/RESEARCH_REPORT.md`).

## [0.4.1] - 2026-12-17 *(Nav, Calling, Voice Assistant & Songs Primary Architecture Overhaul)*
### Changed
- **Cleanly Separated 4-Section Architecture & UI (`nav.*`, `calls.*`, `voice.*`, `MediaSessionTracker`):**
  - **1. Navigation (`dev.jupiter.xonnect.nav`):** Ground-up `NavNotificationParser`, `NavIconClassifier` + `MapsTurnIconReader` (Google Maps 26.x bitmap arrows), `NavRouteTracker` (`ProgressStyle` countdown & `Rerouting`), and `NavClusterSender` (`1.5 s` watchdog-safe cadence serialized with `clusterFrameLock`).
  - **2. Calling (`dev.jupiter.xonnect.calls`):** Fused `ACTION_PHONE_STATE_CHANGED`, `TelephonyCallback`, `CallNotificationExtractor` (`EXTRA_CALL_PERSON` + `largeIcon`), and `ContactsContract` lookup so contact name + circular profile photo stay intact mid-ring, with isolated `0x10[12]` call buttons and `0x5B 0x43` cluster banners (`CallClusterSender`).
  - **3. Voice Assistant & Songs Primary (`dev.jupiter.xonnect.voice`, `ClusterSwitchGestureTracker`):** Switched default handlebar button mode to `Songs Primary` (`1x = Play/Pause`, `2x = Next`, `3x = Previous`, `Hold = Gemini`), anchored multi-tap quiet gap (`1.2 s`) on button release, required `>= 2` sustained `4` frames across `2.4 s` for Gemini hold, and prioritized `ACTION_VOICE_COMMAND` / `ACTION_ASSIST` + lockscreen trampoline + `KEYCODE_VOICE_ASSIST`.
  - **4. Now Playing & Audio (`MediaSessionTracker`, `JupiterFrameBuilder`, `MainActivity`):** Added album cover thumbnails, resolved app source names (`Apple Music`, `Spotify`, `YouTube Music`, etc.), album/track source labels, live 1s animated `mm:ss / mm:ss` progress bar, position-aware smart `Previous` double-skip (>3.5 s in track), Nav/Call cluster suppression (`HELD`), optional cluster App Source / `0x60` U577 `mm:ss` toggles, and `README` + `docs/HANDLEBAR_AND_MEDIA_FAQ.md`.

## [0.4.0] - 2026-12-01 *(UI/UX Overhaul, Charts, Calibration & Ride History Polish)*
- Updated Ride History with Engine Min/Avg/Max & Intake Min/Avg/Max temperatures, `issCount` ECU idle-stop detection (`DB_VERSION = 4`), 9 interactive ride charts (`RideTelemetryCharts`, `RideChartAnalyzer`), auto-connect on app launch, Search/Filter chips, Service countdown card, and manual Calibration (`0x5B 0x73`).

## [0.3.7] - 2026-11-30 *(CSV Trip-IFE Backfill)*
### Added
- **Automatic CSV Trip-IFE Recalculation (`RideDatabaseHelper`, `FuelioSyncManager`):**
  - Added `updateRideFuelMetrics()` and automatic backfill inside `importLegacyRideCsvLogs()` so any existing saved rides in `jupiter_xonnect.db` missing `avg_ife_kmpl` recompute their trip mileage, fuel liters, total cost, and `Rs/km` from their saved raw ECU CSV logs while preserving titles, stars, and attached photos.
  - Added unit test assertions for `avgIfeKmpl` and `fuelEfficiencyKmplUsed` raw CSV parsing in `FuelioSyncManagerTest`.

## [0.3.6] - 2026-11-30 *(Live ECU Trip-IFE Mileage & Cost Basis)*
### Changed
- **Trip Mileage & Cost Calculation (`RideAnalyticsModels`, `RideDatabaseHelper` DB v3, `FuelioSyncManager`, `MainActivity`):**
  - Switched trip fuel & cost calculation (`effectiveKmpl`) from the cluster's older cumulative Average Fuel Economy (`0x19` byte 8 `AFE`) to the ride's own live ECU **trip IFE average** (`0x19` byte 9 `instantFuelEconomyKmpl` non-zero readings `1..150`, excluding `< 9.0V` key-off capacitor decay frames -> `avgIfeKmpl`), keeping `avgAfeKmpl` strictly as informational cluster telemetry.
  - Updated DB schema to `DB_VERSION = 3` (`avg_ife_kmpl REAL` column), updated `parseRawTelemetryCsv()` `0x19` extraction, updated **Trips** card details to display **ECU Trip IFE (Avg / Best)** alongside **ECU Cluster AFE (Older Avg)**, and added regression test coverage in `RideAnalyticsModelsTest`.

## [0.3.5] - 2026-11-29 *(VoIP Call Pick/Cut & Voice Assistant Button Call Routing)*
### Fixed
- **Voice Assistant Button Picks Up / Cuts Calls (`AssistantAndMediaDispatcher`, `RideForegroundService`):**
  - Added `resolveCallOrAssistAction()` so pressing the handlebar **Voice Assist** switch (`0x10[12] == 4`) or triggering a silence-gap gesture picks up incoming ringing calls (`CallPhase.RINGING -> acceptCall()`), ends ongoing calls (`CallPhase.ACTIVE -> rejectCall(false)`), and launches Gemini only when `CallPhase.IDLE`.
  - Logged any unmapped non-zero switch nibble on `0x10[12]` (`Cluster switch unmapped byte 0x..`) for cluster diagnostics.
- **VoIP Call Answer / Decline / Hang-Up (`RideNotificationListener`, `CallAndSmsManager`, `RideStateStore`):**
  - Extracted `Notification.EXTRA_ANSWER_INTENT`, `Notification.EXTRA_DECLINE_INTENT`, and `Notification.EXTRA_HANG_UP_INTENT` (plus Answer/Decline/Hang-up action fallbacks) into `CallNotificationActions` so **WhatsApp / Meet / VoIP** calls answer and hang up via `PendingIntent` when cellular `TelephonyManager` is idle, tracked `CallPhase.ACTIVE` on ongoing `CallStyle` notifications, supported cutting simulated active calls, and verified with `AssistantAndMediaDispatcherTest` & `CallAndSmsManagerTest`.

## [0.3.4] - 2026-11-29 *(BLE Reconnect Gap Fix, RX Watchdog & Richer Turn-by-Turn Cues)*
### Fixed
- **Eliminated ~67s Reconnect Gaps & Silent GATT Stalls (`ScooterBleTransport`, `RideForegroundService`):**
  - Reset `reconnectAttempt = 0` upon receiving inbound telemetry / descriptor readiness and shortened backoff steps to `[2, 4, 8, 15, 20, 30]s`.
  - Added a `15s` GATT connect/discovery watchdog (`connectGatt`) in `ScooterBleTransport`, switched post-connect link priority to `CONNECTION_PRIORITY_BALANCED`, configured `inboundFrames` with `BufferOverflow.DROP_OLDEST`, and added a `10s` `reEnableNotifications()` / `16s` `forceReconnectDrop()` RX silence watchdog plus `START_STICKY` null-intent auto-resume, `csvLock` synchronization, and `runCatching` collection protection.
- **Richer Turn-by-Turn Navigation Cues & Split ETA/Distance Merging (`ManeuverResolver`, `NavNotificationParser`, `RideNotificationListener`):**
  - Added short action prefixes (`shortActionTag` e.g. `Turn L`, `Keep R`, `Exit 2`), landmark `"twd ..."` hints, and `"nx ..."` chained turn hints inside `formatClusterCue()`.
  - Fixed `km left` distance parsing and merged split Maps `RemoteViews` ETA + remaining distance fragments cleanly (`NavNotificationParserTest`).

## [0.3.3] - 2026-11-28 *(SMS-as-Call Filter, Single-Session Rides, Music 0x62/0x63 & Lockscreen Gemini)*
### Fixed
- **Prevented Truecaller / Dual-Role SMS Alerts Appearing as Calls (`CallAndSmsManager`, `RideNotificationListener`):**
  - Added `isIncomingCallNotification()` channel/category/text filtering (`NON_CALL_CATEGORIES`, `NON_RINGING_CHANNEL_MARKERS`, `"caller id active"`, `"missed call"`) and cross-checked `TelephonyManager.CALL_STATE_IDLE` against `CATEGORY_CALL` + call actions (`CallAndSmsManagerTest`).
- **One Trip & One CSV Per Riding Session (`RideForegroundService`):**
  - Kept the active ride accumulator and CSV file open (`closeRideCsv(clearPath = false)` + periodic SQLite checkpoints) across scooter key-off / reconnect stops instead of splitting into new rides until manual **Disconnect** or scooter switch; suppressed key-off `7.0V` capacitor-decay noise (`isKeyOffDecay`) in `ActiveRideAccumulator`.
- **Music Track Display Without DND Banner (`JupiterFrameBuilder`, `RideForegroundService`, `JupiterTelemetryDecoder`):**
  - Fixed cluster music frames (`musicTitle0x62`, `musicArtist0x63`, `playPauseState0x60`) so song/artist text and play/pause status render properly without sticking on `"Do Not Disturb turned on"`.
- **Background/Lockscreen Gemini Launch (`VoiceAssistTrampolineActivity`, `AssistantAndMediaDispatcher`, `AndroidManifest`):**
  - Added translucent `VoiceAssistTrampolineActivity` (`showWhenLocked`, `turnScreenOn`) with Android 14+ `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` PendingIntent launch options and `VOICE_ASSIST` lockscreen routing.

## [0.3.2] - 2026-11-28 *(Standalone APK Build, Telemetry Filters & Navigation Distance/Maneuver Fixes)*
### Fixed
- Expanded `NavNotificationParser` / `ManeuverResolver` (`towardText`, `thenHint`, roundabout exits, compressed HUD cues) and `JupiterTelemetryDecoder` (`0x10[12]` `& 0x0F` cluster switch masking with `0x20`/`0x80` ignition flags, `0x11[4]` service reminder check, `0x10[6]` fuel bar low-nibble + reserve handling).

## [0.3.1] - 2026-11-27 *(Navigation Distance/ETA Fix, Fuelio+Photos Sync & Connect Now)*
### Fixed
- **Navigation Next-Turn Distance, Total Remaining Distance & ETA (`NavNotificationParser`, `RideNotificationListener`, `RideForegroundService`):**
  - Fixed Android ICU non-breaking space (`\u00A0` / `\u202F`) and bidi mark normalization so distances (`"550\u00A0m"`, `"4.2\u00A0km"`) and durations (`"12 mins"`, `"1 h 15 mins"`, `"1 hr"`) no longer parse as `0`.
  - Added `RemoteViews` (`contentView` / `bigContentView`) + `EXTRA_TITLE_BIG` / `EXTRA_INFO_TEXT` / `EXTRA_SUMMARY_TEXT` / `EXTRA_TEXT_LINES` extraction for Google Maps Android notifications, transient value fallback, `rowCount` (`1` vs `2`) in `0x5A 0x4E`, and `250 ms` `0x5B 0x4F` -> `0x5A 0x4E` cluster sequencing.
  - Updated the **Ride -> Navigation HUD Bridge** card to display Turn Distance, Total Remaining Distance, and ETA together.
- **Trip Logging Accuracy (`ActiveRideAccumulator`, `RideForegroundService`):**
  - Filtered `0` / `255` invalid raw sensor sentinels on engine & intake temperatures and out-of-range speed spikes during distance integration; finalized active rides cleanly if reconnect backoff exceeds 20s.
- **Default Bangalore Petrol Price (`RideRecord.DEFAULT_FUEL_PRICE_INR`):** Updated to `₹111.68/L`.

### Added
- **Immediate `Connect Now` During Reconnect Backoff (`RideForegroundService`, `MainActivity`):**
  - Added **Connect Now** buttons in the Top App Bar, **Ride** reconnect banner, and **Connect** tab to cancel any `2s..60s` backoff timer and connect immediately.
- **Fuelio CSV & Photos Sync + Combined Backup (`FuelioSyncManager`, `RideDatabaseHelper` DB v2):**
  - Syncs multi-section Fuelio CSVs (`## Vehicle` / `## Log`) and receipt/odometer photos from local storage or **Google Drive** via Android SAF (`Sync Folder`, `Import CSV`, `Scan Local /Fuelio`, `Re-sync Linked`), deduplicates on merge, supports attaching/viewing photos on both Rides and Fuel Fill-Ups, and exports **Fuelio-compatible CSV** or a **Combined Backup `.zip`** (Fuelio CSV + Full ECU Trips CSV + Raw ECU Logs + Photos).

## [0.3.0] - 2026-11-27 *(Handlebar Call Control, Quick Auto-SMS, Full-to-Full Fuel & Persistent Ride Analytics)*
### Added
- **Handlebar Call Accept/Reject & Caller ID (`CallAndSmsManager`, `JupiterFrameBuilder`, `RideNotificationListener`):**
  - Mirrors ringing caller name/number onto the Jupiter 125 cluster via `0x5B 0x43` (`jupiterCaller0x43()` / `clearCaller0x43()`).
  - Routes handlebar switch codes `0x10[12] = 1/2/3` through `TelecomManager` (`acceptRingingCall()` / `endCall()`) with `TelephonyCallback` + dialer notification fallback and in-app Call Simulation controls.
- **Quick Auto-SMS (`CallAndSmsManager`, `Controls`):**
  - Sends configurable `SmsManager` replies when Switch `3` (`Call Reject + SMS`) is pressed or optionally on missed calls, with 15-second recipient deduplication.
- **Full-to-Full Fuel Economy & Refuel Jump Detector (`FuelAnalyticsCalculator`, `RefuelJumpDetector`, `Trips` tab):**
  - Calculates exact leg `km/L` and `Rs/km` across full-tank fill-ups while carrying intermediate partial fill-ups cleanly forward, plus stationary `+2` fuel bar jump detection banners.
- **Persistent SQLite Ride History (`RideDatabaseHelper`, `ActiveRideAccumulator`):**
  - Automatically checkpoints every 15s and saves every ride locally in `jupiter_xonnect.db` with trip cost, fuel used, max/avg throttle %, engine condition severity & MIL/ISG fault codes, start/avg/max engine temp, min/avg/max intake air temp, MAP/Baro, fuel injection metrics, battery min/avg/max, iSS stats, star/rename/delete actions, and CSV export.
- **Credits:** Inspired by the handlebar call control, quick auto-SMS, and full-to-full fuel cost/km workflow in `aiyu-ayaan/RideLink`, built cleanly from scratch for `JUPITER_U566`.

## [0.2.2] - 2026-11-27 *(Cluster Handshake & GATT Serialization Fix)*
### Fixed
- **0x5B 0x4A Keepalive Frame Layout (`JupiterFrameBuilder.kt`):**
  - Removed erroneous byte-18 checksum from `keepalive0x4A()`; TVS Connect's `sendJupiterMobileData()` (`JUPITER_U566`) sets byte `18` to `0x00` and byte `19` to `0xFF` (`addChecksum = false`).
  - Matched TVS `BluetoothUtil.getIceBatteryLevel()` `0..5` thresholds (`<10 -> 0`, `<20 -> 1`, `<40 -> 2`, `<60 -> 3`, `<80 -> 4`, `>=80 -> 5`) in byte `2`.
- **GATT Connect Ordering & Write Synchronization (`ScooterBleTransport.kt`):**
  - Runs `discoverServices()` immediately upon `STATE_CONNECTED`, negotiates MTU `515` *after* discovery, writes CCCD `ENABLE_NOTIFICATION_VALUE`, and publishes `ConnectionState.CONNECTED` + unlocks writes only after `onDescriptorWrite()` finishes (eliminating `ERROR_GATT_WRITE_REQUEST_BUSY (201)` during descriptor setup).
  - Awaits `onCharacteristicWrite()` completion via `CompletableDeferred` inside `writeMutex`, inspects characteristic properties (`PROPERTY_WRITE_NO_RESPONSE` vs `PROPERTY_WRITE`) with automatic `WRITE_TYPE_DEFAULT` fallback, and calls `createBond()` if GATT returns status `5` or `15` (insufficient authentication/encryption).
- **0x5A 0xF1 Cluster Brightness & Connect Timing (`JupiterFrameBuilder.kt`, `RideForegroundService.kt`):**
  - Fixed `brightness0x5AF1()` to emit `JUPITER_U566` theme-2 bytes (`0x60..0xA0`, `b[3]=7`, `b[5]=0`, `b[9..13]=day,month,year,1,1`) and stopped auto-sending `0x5A 0xF1` on initial connect.
  - Stopped active BLE scanning before connecting, polled fast (`120 ms`) until GATT readiness instead of stalling `2 s`, and transmitted `0x5B 0x4A` keepalive first before gating HUD/music writes.

## [0.2.1] - 2026-11-27 *(Live Scooter Test Hotfix)*
### Fixed
- **Crash Immediately After Scooter Connect (`SecurityException: ACCESS_NETWORK_STATE`):** Added `<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />` to `AndroidManifest.xml`, guarded `RideForegroundService.readSignalBucket()` with `runCatching`, and added a `CoroutineExceptionHandler` to the foreground service IO `CoroutineScope` so unexpected worker errors log instead of crashing the process.
- **False Gemini Assistant Auto-Launch on 1 Hz Jupiter Telemetry (`SilenceGapDetector`):** Live scooter ride logs confirmed the 2025 TVS Jupiter 125 (`TVSHD0FHB1790` / `TVSNT0FHB1790`) streams `0x10` telemetry at `~1 Hz` (`~1000 ms`) rather than `50 Hz`, which caused `SilenceGapDetector`'s `551..3500 ms` hold window to fire Gemini (`ACTION_VOICE_SEARCH_HANDS_FREE`) on every normal telemetry tick. Gated `SilenceGapDetector` to arm only after sustained `>= 8.3 Hz` intervals (`>= 10` intervals of `10..120 ms` spanning `>= 300 ms`), eliminating false triggers on 1 Hz Jupiter streams and queued BLE bursts.

## [0.2.0] - 2026-11-27
### Added
- **Full ECU & Engine Diagnostics Tab (`ECU`):** Surfaces decoded `0x10`, `0x11`, `0x18`, and `0x19` telemetry including Throttle (`0.5%` steps), Engine Load, Fuel Injection Time (`us` & `ms`), Accumulated Injection Time, Injection Volume, Engine & Intake Air Temperatures (both SAE `-40 °C` and raw byte), MAP/Baro, Instant/Avg Fuel Economy, DTE, i-Touchstart (`iSS`) active flag/count/duration, `MIL`/`ISG` blink fault codes, SW version, model ID, theme, and OTA status.
- **`0x11` Byte 17 Capture Screenshot Support (`RideSnapshotExporter`):** Automatically detects rising `captureScreenshot` (`0x11[17]`) triggers from the cluster and adds `Load Sample ECU` + `Capture & Share` PNG export via Android `FileProvider` (no storage permission needed).
- **Power-Button Gemini Overlay & Screen-Off Wake (`AssistantAndMediaDispatcher`):** Switched primary voice trigger to `RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE` scoped to `com.google.android.googlequicksearchbox` (`FloatyActivity`), with `EXTRA_SECURE` lockscreen support, short wake-up lock, high-priority full-screen fallback notification, and `"Appear on Top"` (`SYSTEM_ALERT_WINDOW`) readiness check in **Connect**.
- **Expanded Ride CSV Logger:** Logs full ECU diagnostics (`throttle_pct`, `engine_load`, `inj_time_us`, temps, `mil_on`/`mil_blink`/`isg_blink`, `iss_count`, `capture_ss`) under app-external `logs/`.
- **Unit Tests:** Added `AssistantAndMediaDispatcherTest` and expanded `JupiterProtocolTest` (`15` tests total) plus `CHANGELOG.md`, `.gitignore`, `docs/PROTOCOL.md`, and `docs/ROADMAP.md`.

## [0.1.1] - 2026-11-27 *(Device-Testing Hotfixes on Galaxy S24 FE)*
### Fixed
- **Apple Music `v7.0.3` Media3 Notification Fallback:** Added `Notification$MediaStyle` / `CATEGORY_TRANSPORT` inspection in `MediaSessionTracker` & `RideNotificationListener` when paused players drop out of `MediaSessionManager.getActiveSessions()`.
- **Android 11+ Package Visibility (`<queries>`):** Added package visibility queries in `AndroidManifest.xml` for `ACTION_ASSIST`, `ACTION_VOICE_COMMAND`, and `com.google.android.googlequicksearchbox` so Assistant launches no longer get skipped silently or trigger an app chooser.
- **Offline Test Previews:** Updated `ACTION_SEND_TEST_NAV` and `ACTION_SEND_TEST_MUSIC` to log preview TX frames and populate preview cards even when away from the scooter.

## [0.1.0] - 2026-11-27 *(Initial App Release)*
### Added
- Drop-proof BLE GATT client (`ScooterBleTransport`, `RideForegroundService`) targeting `TVSNT0FHB1790` (`JUPITER_U566`, `vehicleId=22`, `vehicleModel=163`, `MTU 515`).
- Universal turn-by-turn navigation HUD parser (`NavNotificationParser`) for Google Maps, Waze, Organic Maps, OsmAnd, and Mappls (`0x5A 0x4E` + `0x5B 0x4F`).
- Now Playing music text-row mirror (`0x5B 0x4C`/`0x63`) + cluster media key router (`0x6B`) + silence-gap gesture detector (`SilenceGapDetector`).
- Find My Scooter (`0x4A` byte `17`), Cluster Brightness (`0x5A 0xF1`), Rider Greeting (`0x5B 0x52`), and Live BLE Frame Log UI.
