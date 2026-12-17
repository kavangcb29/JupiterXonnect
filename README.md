<div align="center">

# JupiterXonnect

**Independent OLED Cockpit & Telemetry Suite for the 2025 TVS Jupiter 125 (`U566`)**

[![Release](https://img.shields.io/github/v/release/kavangcb29/JupiterXonnect?style=for-the-badge&color=38BDF8)](https://github.com/kavangcb29/JupiterXonnect/releases/latest)
[![Android 12+](https://img.shields.io/badge/Android-12%2B%20(SDK%2035)-34D399?style=for-the-badge&logo=android&logoColor=white)](app/build.gradle.kts)
[![Kotlin + Compose](https://img.shields.io/badge/Kotlin-Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](app/src/main/java/dev/jupiter/xonnect/ui/MainActivity.kt)
[![Tests](https://img.shields.io/badge/Unit%20Tests-85%20Passing-34D399?style=for-the-badge)](app/src/test/java/dev/jupiter/xonnect)

No TVS account. No cloud dependency. No cluster firmware flashing.<br/>
Just your phone, a clean OLED cockpit, and direct Bluetooth access to your scooter.

<br/>

<img src="docs/screenshots/showcase.png" alt="JupiterXonnect v0.5.0 — 5-Tab OLED Cockpit Showcase" width="100%" />

</div>

---

## What Stands Out

### **1. Direct Scooter Link — Zero Standby Drain**
Connects straight to `TVSNT0FHB1790` / `TVSHD0FHB1790` over BLE without logging into any OEM service.<br/>
<sub>Holds wake-locks only while riding; drops to zero-wakelock hardware `ScanFilter` + `CompanionDeviceManager` standby when parked, waking automatically on key-on.</sub>

### **2. Turn-by-Turn HUD That Never Gets Crowded Out**
Streams **Google Maps**, **Waze**, **OsmAnd**, and **Mappls** turns (`LFT<- 500M`, ETA, remaining distance) to the cluster on a `1.5s` cadence.<br/>
<sub>Cluster music frames pause automatically whenever a route or phone call is active so turns and Caller ID always win.</sub>

### **3. Songs-Primary Handlebar Controls + Gemini**
Your physical switch works natively while riding: **1x** Play/Pause, **2x** Next, **3x** Previous, **Press & Hold** for **Gemini**.<br/>
<sub>When a Cellular, WhatsApp, or Meet call rings, switch controls isolate strictly to **Accept / Reject / Auto-SMS** with profile photo Caller ID.</sub>

### **4. True Fuel-Injection Mileage & 1 Hz Ride Charts**
Computes real per-ride economy (`km/L` and `₹/km`) directly from ECU fuel-injection readings (`avgIfeKmpl`) alongside thermal & iSS curves.<br/>
<sub>Includes **Jupiter-only Fuelio CSV sync** (ignores your other vehicles and skips heavy receipt photos) plus proactive Service, Insurance & PUC alerts.</sub>

### **5. 3-Layer Vault Across Phone Upgrades**
Rides and fuel records stay protected across APK updates and lost phones.<br/>
<sub>Combines Android Auto Backup (`allowBackup`), post-ride + 24h **Google Drive (`drive.file`)** cloud sync with 1-tap restore, and local PC backup scripts.</sub>

---

## Inside the 5 Tabs

| Home | Trips | Analytics | ECU | Settings |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" alt="Home Cockpit" width="175" /> | <img src="docs/screenshots/trips.png" alt="Trips & Fuel" width="175" /> | <img src="docs/screenshots/analytics.png" alt="Analytics" width="175" /> | <img src="docs/screenshots/ecu.png" alt="ECU Diagnostics" width="175" /> | <img src="docs/screenshots/settings.png" alt="Settings" width="175" /> |
| <sub>Cluster odo, fuel, temp, quick actions, Maps, Calls & Media</sub> | <sub>Ride history, Service alerts, Fuelio CSV sync & Drive backup</sub> | <sub>Per-day, Weekly & Monthly charts + 1 Hz ride scrubber</sub> | <sub>Live `0x10..0x19` sensors, MIL/ISG faults & snapshot PNG</sub> | <sub>Scooter link, `6/6` readiness, calibration & BLE frame logs</sub> |

---

## How `JupiterXonnect` Evolved

```mermaid
flowchart LR
    A["v0.1 – v0.2<br/>BLE Reverse-Engineering<br/>MTU 515 & 0x4A Fix"] --> B["v0.3<br/>Calls, Maps HUD,<br/>Fuelio & SQLite Rides"]
    B --> C["v0.4.0 – v0.4.1<br/>Trip-IFE Mileage &<br/>Songs-Primary Switch"]
    C --> D["v0.4.2 – v0.4.3<br/>Zero-Wakelock Standby<br/>& 5-Tab OLED UI"]
    D --> E["v0.5.0<br/>Google Drive Auto-Backup<br/>& Jupiter-Only Fuelio"]
```

- **Era 1 (`v0.1 – v0.2`):** Mapped `JUPITER_U566` GATT frames, fixed `0x5B 0x4A` keepalives, serialized writes, and decoded `0x10..0x19` ECU + `0x11[17]` Capture Snapshot PNGs.
- **Era 2 (`v0.3`):** Added persistent SQLite ride logs, `TelecomManager` + WhatsApp/Meet `CallStyle` pick/cut, Auto-SMS, ICU/bidi `NavNotificationParser`, Fuelio sync, and `10s/16s` BLE watchdogs.
- **Era 3 (`v0.4.0 – v0.4.1`):** Switched mileage from cumulative cluster AFE to live ECU Trip-IFE (`avgIfeKmpl`), modularized nav/calls/voice bridges, and rolled out **Songs Primary** + album art & `mm:ss` progress.
- **Era 4 (`v0.4.2 – v0.4.3`):** Audited against 21 TVS community repos ([`docs/RESEARCH_REPORT.md`](docs/RESEARCH_REPORT.md)) — dropped parked wake-locks, fixed `LIMIT 200` / `0x73` calibration / call-latch bugs, added opt-in `0x5C`/`0x5D` weather, split the UI into 5 OLED cockpit tabs, and added proactive Service/Insurance/PUC notifications.
- **Era 5 (`v0.5.0`):** Built the **3-Layer Google Drive Auto-Backup** (`drive.file` + `WorkManager`), PC safety scripts, and content-first `"Jupiter"` Fuelio CSV-only sync.

---

<details>
<summary><b>Handlebar Switch Quick Map &amp; Real-World Timing (<code>0x10[12]</code>)</b></summary>

<br/>

| Action | While Calling (`RINGING` / `ACTIVE`) | While Idle (`Songs Primary`, Default) | Timing Behavior |
| --- | --- | --- | --- |
| **1x Press** | Pick up ringing / End active call | **Play / Pause** | Scooter filter + `1.2 s` quiet gap |
| **2x Press** | Bypassed (Call priority only) | **Next Song** | Scooter delays + `1.2 s` gap after 2nd release |
| **3x Press** | Bypassed (Call priority only) | **Previous Song** | Instant (`0 ms` extra wait) on 3rd press |
| **Hold (`2.4 s`)** | Ignored inside `2.2 s` post-accept guard | **Launch Gemini / Assistant** | ~1.5–2.0 s cluster hold + `2.4 s` app hold |
| **Switch `1 / 2 / 3`** | Accept (`1`) / Reject (`2`) / Reject+SMS (`3`) | Optional headset hook fallback | Immediate on rising edge |

Switch modes anytime (**Songs Primary**, **Voice + Songs**, **Voice Only**) in **Settings**. For Google Drive OAuth (`drive.file`) and Gemini lockscreen setup, see **[docs/HANDLEBAR_AND_MEDIA_FAQ.md](docs/HANDLEBAR_AND_MEDIA_FAQ.md)**.

</details>

<details>
<summary><b>Codebase Structure &amp; Package Layout</b></summary>

<br/>

```text
app/src/main/java/dev/jupiter/xonnect/
├── backup/     GoogleDriveRestClient.kt, GoogleDriveBackupCoordinator.kt
├── ble/        ScooterBleTransport.kt, ScooterCompanionManager.kt, ClusterSwitchGestureTracker.kt, SilenceGapDetector.kt
├── bridges/    RideNotificationListener.kt, MediaSessionTracker.kt, RideSnapshotExporter.kt
├── calls/      CallControlManager.kt, CallClusterSender.kt, CallNotificationExtractor.kt, CallModels.kt
├── data/       FuelioSyncManager.kt, RideDatabaseHelper.kt, RideAnalyticsModels.kt, RideChartAnalyzer.kt, MaintenanceReminderScheduler.kt
├── nav/        NavNotificationParser.kt, NavIconClassifier.kt, NavRouteTracker.kt, NavClusterSender.kt, NavModels.kt
├── protocol/   JupiterFrameBuilder.kt, JupiterTelemetryDecoder.kt, ManeuverResolver.kt, JupiterTextSanitizer.kt, SmartXonnectConstants.kt
├── service/    RideForegroundService.kt, PhoneStatusTelemetryProvider.kt
├── state/      RideStateStore.kt
├── ui/         MainActivity.kt, SettingsTab.kt, AnalyticsTab.kt, RideTelemetryCharts.kt, CockpitComponents.kt
└── voice/      HandlebarSwitchRouter.kt, VoiceAssistantLauncher.kt, VoiceAssistantTarget.kt, VoiceAssistTrampolineActivity.kt

scripts/        backup_phone.ps1, restore_phone.ps1, safe_install.ps1
```

</details>

<details>
<summary><b>Build, Unit Tests &amp; Safe In-Place Install</b></summary>

<br/>

Requires Android SDK Platform 35, JDK 17+, and Gradle (wrapper included):

```bash
./gradlew testDebugUnitTest assembleDebug
```

Never run `connectedDebugAndroidTest` on a phone carrying live ride data (Gradle test teardown uninstalls the package). Deploy updates safely in-place:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\safe_install.ps1
```

</details>

---

## Reference Docs & Credits

- **[Releases & Changelog](CHANGELOG.md)** · **[Protocol Spec (`JUPITER_U566`)](docs/PROTOCOL.md)** · **[Research Audit (21 Repos)](docs/RESEARCH_REPORT.md)** · **[Roadmap](docs/ROADMAP.md)** · **[FAQ & Setup](docs/HANDLEBAR_AND_MEDIA_FAQ.md)**
- Built cleanly from scratch for `JUPITER_U566`, inspired by open-source TVS research including [`aiyu-ayaan/RideLink`](https://github.com/aiyu-ayaan/RideLink), [`sameeramperera/Disha`](https://github.com/sameeramperera/Disha), [`athulkrishna2015/TVSRideCompanion`](https://github.com/athulkrishna2015/TVSRideCompanion), [`Heshan01/TVS-Raider-Navigation`](https://github.com/Heshan01/TVS-Raider-Navigation), and [`mohammed-Araf/TVS-Ronin-App`](https://github.com/mohammed-Araf/TVS-Ronin-App).
- Strictly read/display/control-safe: never flashes OEM cluster firmware and never transmits `0x9A 0xF2` keyless unlock/immobilizer payloads.
