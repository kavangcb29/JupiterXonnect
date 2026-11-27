# Changelog

All notable versions of **JupiterXonnect** starting from the initial phone-verified release.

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
