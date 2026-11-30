# JupiterXonnect

Custom Android BLE companion app built for the **2025 TVS Jupiter 125 SmartXonnect** (`JUPITER_U566`, `vehicleId=22`, `vehicleModel=163`, advertising name `TVSHD0FHB1790` / `TVSNT0FHB1790`).

No TVS account, no TVS cloud telemetry dependency, and no firmware modification required.

---

## Key Capabilities (`v0.3.7`)

1. **Drop-Proof BLE GATT Bridge (`ScooterBleTransport`, `RideForegroundService`)**
   - Unfiltered BLE scan ranking `TVSNT*`, `JUPITER*`, and SmartXonnect service UUID (`5456534d-5647-5341-5342-454e544f5251`).
   - Serialized single-mutex GATT writes, `MTU 515` negotiation, `connectedDevice` foreground service (`PARTIAL_WAKE_LOCK`), `15s` connect/discovery watchdog, `10s/16s` RX silence watchdog, `START_STICKY` auto-resume, and exponential reconnect backoff (`2s..30s`, reset on reconnect).
2. **Turn-by-Turn Navigation HUD (`NavNotificationParser`, `RideNotificationListener`)**
   - Mirrors active turn arrows, short action tags, roundabout exits, landmark (`twd`) & follow-up (`nx`) hints, turn distance, total remaining distance, and ETA (`0x5A 0x4E` + `0x5B 0x4F`) from **Google Maps**, **Waze**, **Organic Maps**, **OsmAnd**, and **Mappls** with `12s` anti-flicker debounce and split `RemoteViews` merging.
3. **Universal Music Display (`MediaSessionTracker`)**
   - Reads active `MediaSession` metadata plus AndroidX `Media3` / `MediaStyle` transport notifications (**Apple Music**, **Spotify**, **YouTube Music**) and sends sanitized 17-character text rows (`0x5B 0x62` / `0x5B 0x63`) + play/pause & volume status (`0x60`), plus optional album frames (`0x61`).
   - Routes inbound `0x6B` cluster media controls (`Play/Pause/Next/Prev/Vol+/Vol-`) to Android `AudioManager`.
4. **Handlebar Call Control, VoIP `CallStyle`, Caller ID & Quick Auto-SMS (`CallAndSmsManager`)**
   - Mirrors ringing caller ID onto the Jupiter 125 cluster (`0x5B 0x43`) while filtering out Truecaller SMS and non-ringing alerts.
   - Handles both cellular (`TelecomManager`) and VoIP calls (**WhatsApp**, **Meet**) via extracted `CallStyle` `Answer`/`Decline`/`Hang-up` `PendingIntent`s: supports dedicated switch codes `0x10[12] = 1/2/3` **and** pressing the **Voice Assist** switch (`4` or silence-gap gesture) to pick up ringing calls or cut active calls, plus Quick Auto-SMS replies (`SmsManager`).
5. **Gemini Power-Button Voice Overlay (`AssistantAndMediaDispatcher`, `VoiceAssistTrampolineActivity`)**
   - Launches Google's floating Gemini hands-free overlay (`ACTION_VOICE_SEARCH_HANDS_FREE` -> `FloatyActivity`) via a `showWhenLocked`/`turnScreenOn` trampoline activity (Android 14–17 BAL-safe) whenever no call is active.
6. **Full ECU Diagnostics, Live Trip-IFE Cost/km & Fuelio Sync (`RideDatabaseHelper`, `RideAnalyticsModels`, `FuelioSyncManager`)**
   - Decodes `0x10`, `0x11`, `0x18`, `0x19` telemetry frames including Throttle (`0.5%` steps), Fuel Injection stats, Engine & Intake Air Temperatures, Battery Voltage (ignoring `<9.0V` key-off decay), Instant/Avg Fuel Economy, DTE, `iSS`, `MIL`/`ISG` blink codes, and `0x11[17]` Capture Screenshot PNG export.
   - Combines key-off/key-on segments into **one trip & one raw CSV per phone session**, records every ride locally in SQLite (`jupiter_xonnect.db` v3) using the **live ECU trip IFE average (`avgIfeKmpl`)** for accurate trip fuel & cost (`Rs` & `Rs/km`), supports Fuelio CSV/photo + `.zip` backup sync (`SAF`), and auto-backfills existing CSV logs on startup.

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

- **Ride:** Primary speed/RPM/fuel/battery/odometer/Trip F/DTE/AFE tiles, live active ride cost/throttle/temperature summary, quick **Connect Now** reconnect button, refuel jump alert banner, incoming call (Cellular & VoIP) & quick auto-SMS card, Now Playing bridge, Navigation HUD bridge (turn/total distance/ETA + cues), and Gemini trigger test.
- **Trips:** Persistent SQLite ride history (`jupiter_xonnect.db` v3 — live ECU trip-IFE mileage & cost `Rs`/`Rs/km`, cumulative cluster AFE, max throttle, engine condition, engine & intake temperatures, expandable ECU details, photo attachments, star/rename/delete, CSV export) + Full-to-Full fuel fill-up tracker and **Fuelio CSV/Folder/Backup `.zip`** sync.
- **ECU:** Full `0x10`/`0x11`/`0x18`/`0x19` engine, fuel injection, iSS, fault/blink code, and `0x11[17]` Capture Screenshot PNG export (`Load Sample ECU` & `Capture & Share`).
- **Connect:** Anti-disconnect, Call Control, and Quick Auto-SMS readiness checks + `Connect Now` + unfiltered nearby BLE scanner.
- **Controls:** Auto-reconnect, navigation mirroring, music frame mode, Gemini voice switch routing, handlebar call accept/reject & quick auto-SMS template, default fuel price, Find My Scooter (`0x4A[17]`), cluster brightness (`0x5A 0xF1`), custom rider greeting (`0x5B 0x52`), and real-time TX/RX `Live BLE Frame Log`.

---

## Version Summary (`v0.1.0` -> `v0.3.7`)

| Version | Highlights |
| --- | --- |
| **`v0.3.7`** | Automatic startup CSV trip-IFE recalculation (`updateRideFuelMetrics`) updating prior saved rides cleanly |
| **`v0.3.6`** | Trip fuel & cost calculated from live ECU **trip IFE** average (`avgIfeKmpl`, DB v3) instead of older cluster `AFE` |
| **`v0.3.5`** | VoIP `CallStyle` notification Pick/Cut (`Answer`/`Decline`/`Hang-up`) + **Voice Assist** switch call Pick/Cut routing |
| **`v0.3.4`** | Fixed ~67s BLE reconnect gaps (`reconnectAttempt` reset), added 15s/10s/16s BLE watchdogs + richer turn cues |
| **`v0.3.3`** | Filtered Truecaller SMS out of call alerts, combined key-off stops into one session/CSV, fixed `0x62`/`0x63`/`0x60` music & lockscreen Gemini bridge |
| **`v0.3.2`** | Expanded maneuver/distance parsing, `0x10[12]` `& 0x0F` switch masking, `0x11[4]` service flag & fuel nibble handling |
| **`v0.3.1`** | Fixed Maps distance/ETA ICU whitespace parsing (`RemoteViews`), added **Connect Now** & Fuelio CSV/photos/`.zip` sync |
| **`v0.3.0`** | Handlebar call control (`TelecomManager`), Quick Auto-SMS, Full-to-Full fuel tracker & local SQLite ride analytics |
| **`v0.2.2`** | Fixed `0x5B 0x4A` keepalive layout (`JUPITER_U566`) and serialized GATT discovery/MTU/CCCD writes |
| **`v0.2.0 – v0.2.1`** | Full ECU diagnostics (`0x18`/`0x19`), `0x11[17]` Capture Snapshot PNG export, Gemini lockscreen wake & `1 Hz` silence-gap gate |
| **`v0.1.0 – v0.1.1`** | Initial BLE HUD, universal turn-by-turn nav, Apple Music/Spotify/YT Music bridge & Media3 fallback |

---

## Credits & Acknowledgements

- **[aiyu-ayaan/RideLink](https://github.com/aiyu-ayaan/RideLink):** Inspired the handlebar Call Accept/Reject switch UX, Quick Auto-SMS reply workflow, full-to-full fuel cost/km calculation, and persistent local ride analytics features. Implemented cleanly from scratch in `JupiterXonnect` using standard Android `TelecomManager` / `SmsManager` / `SQLiteOpenHelper` APIs and expanded for TVS `JUPITER_U566` full ECU telemetry.

---

## Build & Test

Requires Android SDK Platform 35, JDK 17+, and Gradle (wrapper included):

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

More documentation:
- [docs/PROTOCOL.md](docs/PROTOCOL.md) — SmartXonnect `JUPITER_U566` byte maps, scaling formulas, observed `0x18`/`0x11` behavior, and `captureScreenshot` details
- [docs/ROADMAP.md](docs/ROADMAP.md) — Implemented milestones (`v0.1.0 -> v0.3.7`) and upcoming `v0.3.8+` / `v0.4.0` work
- [CHANGELOG.md](CHANGELOG.md) — Complete release history from `v0.1.0` through `v0.3.7`

## Safety Boundaries
- Never modifies or flashes OEM instrument cluster firmware.
- Keyless challenge frames (`0x9A 0xF2`) are strictly detect-only; no lock/unlock, immobilizer, or ECU tuning commands are ever sent.
