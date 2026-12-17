<div align="center">

# JupiterXonnect

**Independent OLED Cockpit & BLE Telemetry Companion for the 2025 TVS Jupiter 125 SmartXonnect (`JUPITER_U566`)**

[![Version](https://img.shields.io/badge/version-v0.5.0-38BDF8?style=for-the-badge)](CHANGELOG.md)
[![Android](https://img.shields.io/badge/Android-12%2B%20(SDK%2035)-34D399?style=for-the-badge&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt)
[![Tests](https://img.shields.io/badge/JVM%20Tests-85%20Passing-34D399?style=for-the-badge)](app/src/test/java/dev/jupiter/xonnect)
[![No OEM Cloud](https://img.shields.io/badge/TVS%20Cloud-Not%20Required-F59E0B?style=for-the-badge)](docs/PROTOCOL.md)

*Direct BLE GATT telemetry, turn-by-turn Maps HUD mirroring, VoIP/cellular Caller ID, Songs-Primary handlebar switch controls, full ECU analytics, proactive maintenance reminders, and 3-layer Google Drive backup — with zero TVS account or OEM cloud dependency.*

</div>

---

## App Showcase (`v0.5.0`)

<p align="center">
  <img src="docs/screenshots/showcase.png" alt="JupiterXonnect v0.5.0 — 5-Tab OLED Cockpit Showcase" width="100%" />
</p>

| Home (Cockpit & HUD) | Trips & Fuel Economy | Analytics & 1 Hz Charts | ECU Diagnostics | Settings & Drive Backup |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" alt="Home Cockpit Screen" width="180" /> | <img src="docs/screenshots/trips.png" alt="Trips & Fuel Screen" width="180" /> | <img src="docs/screenshots/analytics.png" alt="Analytics Charts Screen" width="180" /> | <img src="docs/screenshots/ecu.png" alt="ECU Diagnostics Screen" width="180" /> | <img src="docs/screenshots/settings.png" alt="Settings & Drive Sync Screen" width="180" /> |

---

## Version Evolution (`v0.1.0` → `v0.5.0`)

```mermaid
flowchart LR
    v020["v0.1.0 – v0.2.2<br/>Core BLE GATT, MTU 515,<br/>0x4A Fix & Capture Snapshot"] --> v035["v0.3.0 – v0.3.5<br/>SQLite Rides, Calls/Auto-SMS,<br/>Maps HUD, Watchdogs & VoIP"]
    v035 --> v041["v0.3.6 – v0.4.1<br/>Live Trip-IFE Mileage,<br/>Songs Primary & Nav/Call Isolation"]
    v041 --> v043["v0.4.2 – v0.4.3<br/>Zero-Wakelock CDM Standby,<br/>P0 Fixes & 5-Tab OLED UI"]
    v043 --> v050["v0.5.0<br/>3-Layer Google Drive Auto-Backup<br/>& Jupiter-Only Fuelio CSV Sync"]
```

| Version | Milestone | Key Engineering Upgrades |
| --- | --- | --- |
| **`v0.1.0 – v0.2.2`** | Core BLE HUD & ECU | Unfiltered `JUPITER_U566` scanner, `MTU 515`, `writeMutex`, `0x5B 0x4A` keepalive layout fix, `0x10`/`0x11`/`0x18`/`0x19` decoding, `0x11[17]` Capture Snapshot PNG export |
| **`v0.3.0 – v0.3.5`** | Calls, Nav, Fuel & Resilience | SQLite ride history (`jupiter_xonnect.db`), `TelecomManager` + `CallStyle` VoIP pick/cut, Quick Auto-SMS, ICU/bidi `NavNotificationParser` + `RemoteViews`, `[2..30]s` reconnect + `10s/16s` RX watchdogs, `VoiceAssistTrampolineActivity` |
| **`v0.3.6 – v0.4.1`** | Trip IFE & Modular Bridges | ECU Trip-IFE mileage (`avgIfeKmpl`), modular `nav.*`/`calls.*`/`voice.*` packages, **`Songs Primary`** default handlebar gestures (`1x` Play/Pause, `2x` Next, `3x` Prev, `Hold` Gemini), album art + live `mm:ss` progress |
| **`v0.4.2`** | Deep Research Audit & P0 Fixes | Eliminated parked wake-lock drain via `BluetoothLeScanFilter` + `CompanionDeviceManager`, `30 ms` fast-connect handshake, removed `LIMIT 200` DB cap, fixed `calibrationUpdate0x73()`, added opt-in `0x5C`/`0x5D` weather & `docs/RESEARCH_REPORT.md` |
| **`v0.4.3`** | 5-Tab OLED Cockpit UI Overhaul | Split into **Home**, **Trips**, **Analytics**, **ECU**, and **Settings** tabs; Weekly/Monthly/Per-Day + 1 Hz charts; `6/6` Phone Readiness hub; inner **Live BLE Frame Logs** screen; proactive Service, Insurance & PUC alerts |
| **`v0.5.0`** | Cloud Backup & Clean Fuelio Sync | **3-Layer Backup** (`allowBackup="true"`, Google Drive REST API v3 post-ride + 24h `WorkManager` sync, 1-tap restore, Copy SHA-1, PC `scripts/safe_install.ps1`), content-first `"Jupiter"` Fuelio CSV filtering without photo bloat |

---

## Key Capabilities (`v0.5.0`)

1. **Zero-Wakelock BLE Bridge (`ScooterBleTransport`, `ScooterCompanionManager`, `RideForegroundService`)**
   - Unfiltered BLE scan prioritizing `TVSNT*` / `TVSHD*` / `JUPITER*` (`5456534d-5647-5341-5342-454e544f5251`), auto-connect on app start, `30 ms` post-CCCD fast-connect handshake (`0x5B 0x4A` + `0x5B 0x52`), `15s` discovery watchdog, and `10s/16s` RX silence self-recovery.
   - `PARTIAL_WAKE_LOCK` is held **only** while the GATT link is live (2h safety ceiling); when parked with ignition off, drops into zero-wakelock hardware `BluetoothLeScanFilter` + Android `CompanionDeviceManager` presence wake-up.
2. **Navigation HUD (`dev.jupiter.xonnect.nav.*`)**
   - Combines turn-arrow bitmap recognition (`NavIconClassifier` + `MapsTurnIconReader` for Google Maps 26.x), `ProgressStyle` countdowns (`NavRouteTracker`), and text parsing (`NavNotificationParser`) for **Google Maps**, **Waze**, **Organic Maps**, **OsmAnd**, and **Mappls**.
   - `NavClusterSender` pushes `0x5B 0x4F` + `180 ms` + `0x5A 0x4E` (`rows=1`, `<1000 m` arrow countdowns) every `1.5s` while holding cluster music writes so turn updates never miss the cluster's ~3.5–4s watchdog.
3. **Calling, Caller ID & VoIP Priority (`dev.jupiter.xonnect.calls.*`)**
   - Fuses `ACTION_PHONE_STATE_CHANGED`, `TelephonyCallback`, `CallStyle` notifications (**Cellular, WhatsApp, Meet**), and `ContactsContract` photos (`CallControlManager`, `CallNotificationExtractor`).
   - Broadcasts `0x5B 0x43` every `500 ms` while ringing, isolates switches `1/2/3/4` exclusively to calls while active, and clears on answer/end with a release-edge latch guard (`wasCallPhaseActive`).
4. **Voice Assistant & Handlebar Switch (`dev.jupiter.xonnect.voice.*`, `ClusterSwitchGestureTracker`)**
   - **Songs Primary** default on `0x10[12] == 4`: **1x** Play/Pause, **2x** Next Song, **3x** Previous Song, **Press & Hold (`2.4 s`)** Gemini (`Voice + Songs` and `Voice Only` selectable).
   - Supports `Auto`, `Gemini`, `Google Hands-Free`, and `System` assistant targets with lockscreen/BAL trampoline (`VoiceAssistTrampolineActivity`).
5. **Now Playing, ECU Analytics & Proactive Maintenance (`MediaSessionTracker`, `dev.jupiter.xonnect.data.*`)**
   - Mirrors active tracks (`0x5B 0x62` Title, `0x5B 0x63` Artist, `0x5B 0x60` State + volume) with album art, animated `mm:ss` progress bar, and position-aware `Previous` rewind in **Home**.
   - Full `0x10`/`0x11`/`0x18`/`0x19` telemetry, iSS stop stats, min/avg/max engine & intake temps, **Analytics** weekly/monthly/daily + 1 Hz scrubber charts, manual Calibration (`0x5B 0x73` / `0x5A 0x37`), `0x11[17]` Capture Snapshot PNG export, and scheduled **Service, Insurance & PUC** alerts (`MaintenanceReminderScheduler`).
6. **3-Layer Cloud Backup & Jupiter-Only Fuelio Sync (`dev.jupiter.xonnect.backup.*`, `FuelioSyncManager`)**
   - **Layer 1:** Android Auto Backup (`allowBackup="true"`) scoped to SQLite DB + prefs (`<cloud-backup>` < 25 MB) with raw CSVs & photos preserved in `<device-transfer>`.
   - **Layer 2 & 3:** Google Drive REST v3 (`drive.file`, `JupiterXonnect Backups/`) streaming uploads (`jupiter_xonnect_backup_latest.zip`, `jupiter_trips_full_ecu.csv`, `fuelio_logs.csv`, `jupiter_settings.json`) triggered automatically after rides and every 24h via `WorkManager`, plus 1-tap **Restore Drive**.
   - **Clean Fuelio Sync:** Scans `.csv` files content-first (`## Vehicle` section + filename) and imports **only logs matching `Jupiter`** (even if exported as `car-1-sync.csv`), skipping other vehicles and omitting receipt photo downloads.

---

## 5-Tab Navigation Overview

| Tab | Purpose |
| --- | --- |
| **Home** | Live Digital Cluster (`ODO`, `Speed`, `RPM`, `Fuel`, `Battery`, `Trip F`, `IFE`), Navigation HUD mirror, Now Playing & Audio/Voice controls, Active Call banner |
| **Trips** | Saved Ride History with search/filter chips, Full-to-Full Fuel Economy & `+ Fill-Up`, Service countdown card, Fuelio CSV-only sync & Google Drive backup controls |
| **Analytics** | Weekly, Monthly & Per-Day mileage/speed/distance trends + interactive 1 Hz single-ride telemetry scrubber charts |
| **ECU** | Real-time `0x10`/`0x11`/`0x18`/`0x19` sensor grid, MIL/ISG blink diagnostics, offline Sample ECU preview, `0x11[17]` Capture Snapshot PNG export |
| **Settings** | BLE Scooter scanner & saved link, `6/6` Phone Readiness checks + CDM companion setup, Voice/Nav/Music/Weather (`0x5C`/`0x5D`) preferences, Cluster Calibration (`0x5B 0x73`), Google Drive Auto-Backup, inner **Live BLE Frame Logs** screen |

---

## Project Structure

```text
app/src/main/java/dev/jupiter/xonnect/
├── backup/
│   ├── GoogleDriveBackupCoordinator.kt   # WorkManager post-ride & 24h sync + Drive restore
│   └── GoogleDriveRestClient.kt          # Pure HttpURLConnection Drive v3 streaming client
├── ble/
│   ├── ClusterSwitchGestureTracker.kt    # Songs Primary / Voice+Songs / Voice Only FSM
│   ├── ScooterBleTransport.kt            # Serialized GATT client + hardware ScanFilter wake
│   ├── ScooterCompanionManager.kt        # Android CompanionDeviceManager presence observer
│   └── SilenceGapDetector.kt             # 1 Hz pulse gap helper
├── bridges/
│   ├── MediaSessionTracker.kt            # MediaSession + Media3 metadata & progress bridge
│   ├── RideNotificationListener.kt       # Maps / VoIP CallStyle / Media listener + rebind
│   └── RideSnapshotExporter.kt           # 0x11[17] shareable PNG card renderer
├── calls/
│   ├── CallClusterSender.kt              # 0x5B 0x43 Caller ID broadcaster
│   ├── CallControlManager.kt             # TelecomManager + CallStyle PendingIntent control
│   ├── CallModels.kt                     # Call state models
│   └── CallNotificationExtractor.kt      # Contact name + circular avatar extractor
├── data/
│   ├── FuelioSyncManager.kt              # Jupiter-only Fuelio CSV sync, ZIP backup & ECU CSVs
│   ├── MaintenanceReminderScheduler.kt   # Service (km/date), Insurance & PUC notifications
│   ├── RideAnalyticsModels.kt            # HomeScooterStats, FuelAnalytics, EngineHealthEvaluator
│   ├── RideChartAnalyzer.kt              # Telemetry trace & aggregation math
│   └── RideDatabaseHelper.kt             # SQLite DB v4 (rides + fuel_logs)
├── nav/
│   ├── NavClusterSender.kt               # 0x5B 0x4F + 0x5A 0x4E watchdog-safe sender
│   ├── NavIconClassifier.kt              # Google Maps 26.x bitmap arrow classifier
│   ├── NavModels.kt                      # ParsedNavStep models
│   ├── NavNotificationParser.kt          # ICU/bidi & RemoteViews Maps/Waze/OsmAnd parser
│   └── NavRouteTracker.kt                # ProgressStyle countdown tracker
├── protocol/
│   ├── JupiterFrameBuilder.kt            # Outbound 0x4A/0x4E/0x4F/0x5C/0x5D/0x60..63/0x73/0xF1
│   ├── JupiterTelemetryDecoder.kt        # Inbound 0x10/0x11/0x18/0x19/0x37/0x6B/0x9AF2 decoder
│   ├── JupiterTextSanitizer.kt           # Cluster-safe ASCII/UTF-8 truncation
│   ├── ManeuverResolver.kt               # Turn cue formatter & pictogram IDs
│   └── SmartXonnectConstants.kt          # GATT UUIDs & opcodes
├── service/
│   ├── PhoneStatusTelemetryProvider.kt   # Signal, battery bucket & opt-in Open-Meteo weather
│   └── RideForegroundService.kt          # Connected-device foreground coordinator + 1 Hz CSV log
├── state/
│   └── RideStateStore.kt                 # StateFlow store & SharedPreferences persistence
├── ui/
│   ├── AnalyticsTab.kt                   # Weekly / Monthly / Daily analytics tab
│   ├── CockpitComponents.kt              # OLED cockpit surfaces & palettes
│   ├── MainActivity.kt                   # 5-tab host, Home/Trips/ECU UI, Drive OAuth launcher
│   ├── RideTelemetryCharts.kt            # Interactive Canvas/SVG-style 1 Hz ride charts
│   └── SettingsTab.kt                    # Settings hub, readiness checks, Drive card, BLE logs
└── voice/
    ├── HandlebarSwitchRouter.kt          # Strict Call vs Gesture arbiter
    ├── VoiceAssistantLauncher.kt         # Gemini / Assistant BAL-safe dispatcher
    ├── VoiceAssistantTarget.kt           # Selectable assistant targets
    └── VoiceAssistTrampolineActivity.kt  # Lockscreen wakeup trampoline
scripts/
├── backup_phone.ps1                      # Snapshot SQLite DB, prefs, CSVs & photos to PC
├── restore_phone.ps1                     # Restore a PC backup snapshot safely onto the device
└── safe_install.ps1                      # Backup -> Unit Tests & Build -> adb install -r -d -> Backup
```

---

## Handlebar Switch Controls (`Songs Primary` Default)

| Handlebar Action (`0x10[12]`) | While Calling (`RINGING` / `ACTIVE`) | While Idle (`Songs Primary`, Default) | Typical Timing (Scooter + App) |
| --- | --- | --- | --- |
| **1x Click** (`Voice` switch) | Picks up ringing call / Ends active call (`2.2 s` post-accept guard) | **Play / Pause** (`TOGGLE`) | Cluster switch delay + `1.2 s` quiet gap after release |
| **2x Click** (`Voice` switch) | Bypassed (Call priority only) | **Next Song** (`NEXT`) | Cluster delays + `1.2 s` quiet gap after 2nd release |
| **3x Click** (`Voice` switch) | Bypassed (Call priority only) | **Previous Song** (`PREVIOUS`) | **Instant (`0 ms` extra wait)** on 3rd press edge |
| **Press & Hold** (`Voice` switch) | Ignored inside post-accept grace | **Open Gemini / Assistant** | ~1.5–2.0 s scooter filter + `2.4 s` app hold = **~3.5–4.5 s total** |
| **Switch `1 / 2 / 3`** | Accept (`1`) / Reject (`2`) / Reject + Auto-SMS (`3`) | Headset hook fallback only if call control off | Immediate on rising edge |

For permission setup (Google Drive OAuth `drive.file`, Gemini lockscreen launch, Apple Music/Spotify rewind notes, and cluster media limits), see **[docs/HANDLEBAR_AND_MEDIA_FAQ.md](docs/HANDLEBAR_AND_MEDIA_FAQ.md)**.

---

## Build, Test & Safe Phone Install

Requires Android SDK Platform 35, JDK 17+, and Gradle (wrapper included).

```bash
# Run all 85 JVM unit tests + build debug APK
./gradlew testDebugUnitTest assembleDebug
```

**Important for preserving live ride data:** Never run `connectedDebugAndroidTest` against a phone carrying real ride logs because Android Gradle Plugin's test teardown uninstalls `dev.jupiter.xonnect`. Instead, deploy updates safely in-place via:

```powershell
# Backs up phone DB/prefs/logs to backups/ -> runs tests & builds -> installs with adb install -r -d -> takes post-install backup
powershell -ExecutionPolicy Bypass -File .\scripts\safe_install.ps1
```

### Documentation
- **[CHANGELOG.md](CHANGELOG.md)** — Complete release history (`v0.2.0` → `v0.5.0`)
- **[docs/PROTOCOL.md](docs/PROTOCOL.md)** — SmartXonnect `JUPITER_U566` byte maps (`0x10..0x19`, `0x4A`, `0x4E/4F`, `0x5C/5D`, `0x60..63`, `0x73`)
- **[docs/ROADMAP.md](docs/ROADMAP.md)** — Implemented milestones and upcoming features
- **[docs/RESEARCH_REPORT.md](docs/RESEARCH_REPORT.md)** — Deep-dive audit across 21 TVS community repositories & Android 14–16 platform behavior
- **[docs/HANDLEBAR_AND_MEDIA_FAQ.md](docs/HANDLEBAR_AND_MEDIA_FAQ.md)** — How-To guide, timing breakdown & FAQ

---

## Credits & Safety Boundaries
- Inspired in part by open-source TVS research including **[aiyu-ayaan/RideLink](https://github.com/aiyu-ayaan/RideLink)**, **[sameeramperera/Disha](https://github.com/sameeramperera/Disha)**, **[athulkrishna2015/TVSRideCompanion](https://github.com/athulkrishna2015/TVSRideCompanion)**, **[Heshan01/TVS-Raider-Navigation](https://github.com/Heshan01/TVS-Raider-Navigation)**, and **[mohammed-Araf/TVS-Ronin-App](https://github.com/mohammed-Araf/TVS-Ronin-App)**.
- Never modifies or flashes OEM instrument cluster firmware.
- Keyless challenge frames (`0x9A 0xF2`) are strictly detect-only; no lock/unlock, immobilizer, or ECU tuning commands are ever sent.
