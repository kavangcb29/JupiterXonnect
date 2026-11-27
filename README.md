# JupiterXonnect

Custom Android BLE companion app built for the **2025 TVS Jupiter 125 SmartXonnect** (`JUPITER_U566`, `vehicleId=22`, `vehicleModel=163`, advertising name `TVSHD0FHB1790` / `TVSNT0FHB1790`).

No TVS account, no TVS cloud telemetry dependency, and no firmware modification required.

---

## Key Capabilities (`v0.2.1`)

1. **Drop-Proof BLE GATT Bridge (`ScooterBleTransport`, `RideForegroundService`)**
   - Unfiltered BLE scan ranking `TVSNT*`, `JUPITER*`, and SmartXonnect service UUID (`5456534d-5647-5341-5342-454e544f5251`).
   - Serialized single-mutex GATT writes (`WRITE_TYPE_NO_RESPONSE`), `MTU 515` negotiation before `discoverServices()`, `connectedDevice` foreground service (`PARTIAL_WAKE_LOCK`), and exponential reconnect backoff (`2s..60s`).
2. **Turn-by-Turn Navigation HUD (`NavNotificationParser`, `RideNotificationListener`)**
   - Mirrors active turn arrows, distances, ETA, and compressed street lines (`0x5A 0x4E` + `0x5B 0x4F`) from **Google Maps**, **Waze**, **Organic Maps**, **OsmAnd**, and **Mappls** with `12s` anti-flicker debounce.
3. **Universal Music Display (`MediaSessionTracker`)**
   - Reads active `MediaSession` metadata plus AndroidX `Media3` / `MediaStyle` transport notifications (verified live with **Apple Music v7.0.3**, **Spotify**, **YouTube Music**) and sends sanitized 17-character text rows (`0x5B 0x4C` / `0x5B 0x63`), plus optional experimental native frames (`0x60` / `0x61` / `0x65`).
   - Routes inbound `0x6B` cluster media controls (`Play/Pause/Next/Prev/Vol+/Vol-`) to Android `AudioManager`.
4. **Gemini Power-Button Voice Overlay (`AssistantAndMediaDispatcher`)**
   - Triggers Google's floating Gemini hands-free overlay (`ACTION_VOICE_SEARCH_HANDS_FREE` -> `FloatyActivity`, identical to holding the phone's power button) with lockscreen wake (`EXTRA_SECURE` + screen-wake lock) when you press Voice Assist (`0x10` switch=`4` or silence-gap double-tap/hold).
5. **Full ECU Engine Diagnostics & `Capture Snapshot` (`JupiterTelemetryDecoder`, `RideSnapshotExporter`)**
   - Decodes `0x10`, `0x11`, `0x18`, `0x19` telemetry frames including Throttle (`0.5%` steps), Engine Load, Injection Time (`us`/`ms`), Accumulated Injection Time, Injection Volume, Engine & Intake Air Temps, MAP/Baro, Battery Voltage, Instant/Avg Fuel Economy, DTE, Idle Start-Stop (`iSS`) count & duration, MIL/ISG blink codes, Software/Model/Theme IDs, and **`0x11[17]` Capture Screenshot** snapshots saved as shareable PNGs + ride CSV logs.

---

## Phone Setup Checklist

Inside **JupiterXonnect -> Connect**, grant all 4 readiness checks for reliable rides and lockscreen Gemini control:

1. **Bluetooth & Notifications** — `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `POST_NOTIFICATIONS`
2. **Notification Access** — allows [RideNotificationListener](app/src/main/java/dev/jupiter/xonnect/bridges/RideNotificationListener.kt) to mirror Google Maps turns and Apple Music / Spotify `MediaSession`s
3. **Unrestricted Battery** — prevents Samsung One UI / Android Doze from killing the BLE service mid-ride
4. **Appear on Top** (`SYSTEM_ALERT_WINDOW`) — exempts the foreground service from Android 14+ Background Activity Launch limits so the handlebar switch can pop Gemini's floating mic over Google Maps or the lockscreen

> **Lockscreen voice actions note:** To let Gemini complete hands-free actions without unlocking first, also enable **Gemini -> Settings -> Gemini on lock screen** on your phone.

---

## Tabs

- **Ride:** Primary speed/RPM/fuel/battery/odometer/Trip F/DTE/AFE tiles, Now Playing bridge, Navigation HUD bridge, and Gemini trigger test.
- **ECU:** Full `0x10`/`0x11`/`0x18`/`0x19` engine, fuel injection, iSS, fault/blink code, and `0x11[17]` Capture Screenshot PNG export (`Load Sample ECU` & `Capture & Share`).
- **Connect:** Anti-disconnect permission readiness & unfiltered nearby BLE scanner.
- **Controls:** Auto-reconnect, navigation mirroring, music frame mode, Gemini voice switch routing, Find My Scooter (`0x4A[17]`), cluster brightness (`0x5A 0xF1`), custom rider greeting (`0x5B 0x52`), and real-time TX/RX `Live BLE Frame Log`.

---

## Build & Test

Requires Android SDK Platform 35, JDK 17+, and Gradle (wrapper included):

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

More documentation:
- [docs/PROTOCOL.md](docs/PROTOCOL.md) — SmartXonnect `JUPITER_U566` byte maps, scaling formulas, and `captureScreenshot` details
- [docs/ROADMAP.md](docs/ROADMAP.md) — Upcoming versions (`v0.3.0+`)
- [CHANGELOG.md](CHANGELOG.md) — Version history from `v0.1.0` onward

## Safety Boundaries
- Never modifies or flashes OEM instrument cluster firmware.
- Keyless challenge frames (`0x9A 0xF2`) are strictly detect-only; no lock/unlock, immobilizer, or ECU tuning commands are ever sent.
