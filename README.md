# JupiterXonnect

Custom Android BLE companion app built for the **2025 TVS Jupiter 125 SmartXonnect** (`JUPITER_U566`, `vehicleId=22`, `vehicleModel=163`, advertising name `TVSHD0FHB1790` / `TVSNT0FHB1790`).

No TVS account, no TVS cloud telemetry dependency, and no cluster firmware modification required.

---

## Key Capabilities (`v0.4.1`)

1. **Drop-Proof BLE GATT Bridge (`ScooterBleTransport`, `RideForegroundService`)**
   - Unfiltered BLE scan ranking `TVSNT*`, `JUPITER*`, and SmartXonnect service UUID (`5456534d-5647-5341-5342-454e544f5251`), plus automatic startup connect when launching the app.
   - Serialized `writeMutex` + shared `clusterFrameLock`, `MTU 515` negotiation, `connectedDevice` foreground service (`PARTIAL_WAKE_LOCK`), `15s` connect/discovery watchdog, `10s/16s` RX silence watchdog, `START_STICKY` auto-resume, and exponential reconnect backoff (`2s..30s`, reset on reconnect).
2. **Section 1 — Navigation HUD (`dev.jupiter.xonnect.nav.*`)**
   - Combines turn-arrow bitmap recognition (`NavIconClassifier` + `MapsTurnIconReader` for Google Maps 26.x icon-only notifications), `ProgressStyle` countdown tracking (`NavRouteTracker`), and text parsing (`NavNotificationParser`) for **Google Maps**, **Waze**, **Organic Maps**, **OsmAnd**, and **Mappls**.
   - `NavClusterSender` keeps `0x5B 0x4F` + `180ms` + `0x5A 0x4E` refreshing every `1.5s` (safely below the cluster's ~3.5–4s navigation watchdog) and isolates cluster music writes while a route is active.
3. **Section 2 — Calling, Caller ID & Profile Photos (`dev.jupiter.xonnect.calls.*`)**
   - Fuses `ACTION_PHONE_STATE_CHANGED`, `TelephonyCallback`, `CallStyle` notifications (**Cellular, WhatsApp, Meet**), and `ContactsContract` lookups (`CallControlManager`, `CallNotificationExtractor`) so real contact names, phone numbers, and circular contact profile photos display reliably in the app while ringing.
   - Mirrors `0x5B 0x43` Caller ID every `500 ms` while `RINGING` and clears immediately on Answer/End (`CallClusterSender`). Handlebar switches `0x10[12] = 1/2/3/4` stay strictly isolated to call control whenever a call is `RINGING` or `ACTIVE`, with a `2.2 s` post-accept bounce guard.
4. **Section 3 — Voice Assistant & Handlebar Switch (`dev.jupiter.xonnect.voice.*`, `ClusterSwitchGestureTracker`)**
   - Defaults to **Songs Primary** mode on `0x10[12] == 4`: **1x** Play/Pause, **2x** Next Song, **3x** Previous Song, and **Press & Hold** for **Gemini** (`Voice + Songs` and `Voice Only` modes are also selectable).
   - Selectable assistant targets (`Auto`, `Gemini`, `Google Hands-Free`, `System`) using BAL-safe `ACTION_VOICE_COMMAND` / `ACTION_ASSIST` / hands-free intents, `VoiceAssistTrampolineActivity` (`showWhenLocked` + `turnScreenOn`), `KEYCODE_VOICE_ASSIST`, and high-priority wake notification fallbacks.
5. **Section 4 — Now Playing & Audio Controls (`MediaSessionTracker`)**
   - Reads active `MediaSession`s + `Media3`/`MediaStyle` notifications (**Apple Music**, **Spotify**, **YouTube Music**, **Amazon Music**, **JioSaavn**, etc.) and shows **album art**, **track name**, **artist**, **album / track source**, clean **app source badge**, animated **`mm:ss / mm:ss` progress bar**, and ergonomic **Prev / Play-Pause / Next** controls (with smart `>3.5 s` position-aware `Previous` skip-back).
   - Mirrors `0x5B 0x62` (Title), `0x5B 0x63` (Artist), optional `0x61` (Album) / App Source suffix, and `0x5B 0x60` (Play/Pause/Stop + volume %, plus optional experimental U577 `mm:ss` track time) while automatically holding cluster music writes during active Navigation or Calls.
6. **Full ECU Diagnostics, Ride Analytics, Calibration & Fuelio Sync (`dev.jupiter.xonnect.data.*`)**
   - Decodes `0x10`, `0x11`, `0x18`, `0x19` telemetry, iSS idle-stop detection, min/avg/max engine & intake temperatures, live trip-IFE fuel/cost mileage (`db v4`), 9 interactive ride charts (`RideTelemetryCharts`), `0x11[17]` Capture Snapshot PNG export, manual Cluster Calibration (`0x5B 0x73` / `0x5A 0x37`), and Fuelio CSV/photo + `.zip` backup sync.

---

## How to Use Handlebar Switch Controls (`Songs Primary` Default)

| Handlebar Action (`0x10[12]`) | While Calling (`RINGING` / `ACTIVE`) | While Idle (`Songs Primary`, Default) | Typical Delay (Scooter + App) |
| --- | --- | --- | --- |
| **1x Click** (`Voice` switch) | Picks up ringing call / Ends active call (`2.2 s` post-accept guard) | **Play / Pause** (`TOGGLE`) | Cluster switch delay + `1.2 s` quiet gap after release |
| **2x Click** (`Voice` switch) | Bypassed (Call priority only) | **Next Song** (`NEXT`) | Cluster delays + `1.2 s` quiet gap after 2nd release |
| **3x Click** (`Voice` switch) | Bypassed (Call priority only) | **Previous Song** (`PREVIOUS`) | **Instant (`0 ms` extra wait)** on 3rd press edge |
| **Press & Hold** (`Voice` switch) | Ignored inside post-accept grace | **Open Gemini / Assistant** | ~1.5–2.0 s scooter filter + `2.4 s` app hold = **~3.5–4.5 s total** |
| **Switch `1 / 2 / 3`** | Accept (`1`) / Reject (`2`) / Reject + Auto-SMS (`3`) | Headset hook fallback only if call control off | Immediate on rising edge |

You can switch anytime between **Songs Primary**, **Voice + Songs** (`1x = Gemini`), or **Voice Only** (`1x = Instant Gemini`, `0 ms` wait) inside **Ride -> Section 3** or **Settings -> Voice Assistant & Handlebar Switch**.

---

## FAQ: Handlebar Controls, Gemini & Scooter Music Display

### Does Press & Hold really launch Gemini from the handlebar button?
**Yes — when idle (`CallPhase.IDLE`), holding `0x10[12] == 4` for `2.4 s` across `>= 2` confirmed frames fires `LONG_HOLD -> Gemini` immediately while held.** For reliable popup launch over Google Maps, Spotify, or the lockscreen on Android 14–17:
1. Set **Gemini** (or Google with Gemini enabled) as your phone's default **Digital Assistant app**.
2. Grant **Appear on Top** (`SYSTEM_ALERT_WINDOW`) to JupiterXonnect in **Settings** (otherwise Android blocks background Activity launches and falls back to `KEYCODE_VOICE_ASSIST` + a high-priority notification).
3. Enable **Gemini on lock screen** in Gemini settings if you want hands-free responses without unlocking.

### What is the real-world delay through the handlebar switch?
There are two stages stacked together:
1. **Scooter firmware (`TVSNT0FHB1790` / `JUPITER_U566`):** TVS cluster firmware filters quick starter blips and takes ~1.5–2.0 s before asserting `0x10[12] == 4`, streaming `0x10` frames every ~250–1,000 ms (`~1–4 Hz`).
2. **Phone gesture detector (`ClusterSwitchGestureTracker`):** waits `2.4 s` across `>= 2` active `4` frames for **Hold (Gemini)** (so ~3.5–4.5 s total physical hold on the scooter), waits `1.2 s` after release for **1x / 2x**, and fires **3x** immediately on the 3rd press.

> **Practical riding tip:** **Press & Hold for Gemini** and **1x Play/Pause** work dependably on the scooter button. Because the physical Jupiter 125 switch is debounced by cluster firmware (~1.5–2 s per press cycle), rapid **2x/3x** tapping on the handlebar requires your cluster to release cleanly back to `0` between presses — whereas the upgraded **Section 4 app buttons**, Bluetooth headset AVRCP buttons, or asking Gemini (`"Next song"`) respond immediately.

### Does the scooter dashboard show Album Art, App Source, or the Animated `mm:ss` Progress Bar?
| Feature | **In Section 4 App UI (Phone)** | **On Jupiter 125 TFT Cluster (`TVSNT0FHB1790`)** |
| --- | --- | --- |
| **Track Name** | Full text (`NowPlayingTrack.title`) | Sent via **`0x5B 0x62`** (16-char scrolling marquee) |
| **Artist Name** | Full text (`NowPlayingTrack.artist`) | Sent via **`0x5B 0x63`** (16-char scrolling marquee) |
| **Album / Track Source** | Shown (`Album: ...`) | Optional via **`0x5B 0x61`** (`Settings -> Send Album Metadata`) |
| **App Source (`Spotify`, `Apple Music`, etc.)** | Clean app badge (not raw package name) | No separate TVS opcode; optional append into **`0x63`** (`Include App Source in Cluster Artist`) |
| **Album Cover Art** | `60.dp` rounded cover thumbnail | **Not supported by cluster BLE protocol** (TVS has no album-art image opcode on Jupiter 125) |
| **Animated `mm:ss / mm:ss` Progress Bar** | Live 1s animated progress bar + timer | **Experimental (`U577` format in `0x5B 0x60`):** toggle `Send Track mm:ss in 0x60` in **Settings** (`b[4]=0x01, [5]=curMin, [6]=curSec, [12]=totMin, [13]=totSec`). Standard Jupiter TVS Connect only sends Play/Pause + Volume; firmware rendering of `U577` time bytes depends on cluster SW version. |

### Will Music or Handlebar Gestures break Calls or Google Maps Navigation?
**No.**
- **Calling is isolated:** Whenever an incoming or ongoing call is active, handlebar gestures are bypassed/reset so only call actions (`Accept` / `Reject` / `End`) run.
- **Navigation is protected:** Whenever turn-by-turn navigation (`0x5B 0x4F` + `0x5A 0x4E`) or a call is active, cluster music frames (`0x60..0x63`) pause cleanly (`HELD (NAV ACTIVE)` / `HELD (CALL ACTIVE)`) so music writes never contend with the cluster's `~3.5–4 s` navigation watchdog.

For full permission checklists, troubleshooting (Apple Music/Spotify `"Previous"` rewind handling, Android 14+ BAL), and hardware notes, see **[docs/HANDLEBAR_AND_MEDIA_FAQ.md](docs/HANDLEBAR_AND_MEDIA_FAQ.md)**.

---

## Phone Setup Checklist

Inside **JupiterXonnect -> Settings**, grant these permissions for all 4 sections:
1. **Bluetooth & Notifications** — `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`, `POST_NOTIFICATIONS`
2. **Notification Access** — keeps [RideNotificationListener](app/src/main/java/dev/jupiter/xonnect/bridges/RideNotificationListener.kt) bound for Google Maps turns, VoIP `CallStyle` controls, and Music sessions
3. **Call Control & Caller ID** — `READ_PHONE_STATE`, `ANSWER_PHONE_CALLS`, `READ_CALL_LOG`, `READ_CONTACTS`, plus optional `SEND_SMS`
4. **Appear on Top (`SYSTEM_ALERT_WINDOW`) + Unrestricted Battery** — allows Gemini pop-over on Maps/Lockscreen and prevents Samsung/Android Doze from stopping the BLE link

---

## Tabs

- **Home (Ride):** Compact live telemetry tiles (Speed, RPM, Fuel, Voltage, Odo, Trip F, DTE, AFE), Active Ride summary, quick Connect/Scan/Reconnect controls, plus **4 clean separated sections**: **1. Navigation HUD**, **2. Calling & Caller ID (with profile photo)**, **3. Voice Assistant & Handlebar Switch**, and **4. Now Playing & Audio**.
- **Analytics (Trips & Fuel):** Persistent SQLite ride history (`jupiter_xonnect.db` v4 — ECU trip-IFE mileage & `Rs/km`, iSS stop counts, Start/Avg/Max Engine & Min/Avg/Max Intake temps, 9 telemetry charts, photo attachments, Fuelio CSV/photo/ZIP sync).
- **ECU:** Full `0x10`/`0x11`/`0x18`/`0x19` engine, injection, iSS, `MIL`/`ISG` blink codes, and `0x11[17]` Capture Snapshot PNG export.
- **Settings:** Permission readiness checks, BLE scanner & cluster calibration (`0x5B 0x73`), Brightness (`0x5A 0xF1`), Overspeed alert (`0x4A[3]`), and separate **Navigation**, **Calling**, **Voice Assistant**, **Music Cluster Options**, and **Live BLE Frame Log** controls.

---

## Build & Test

Requires Android SDK Platform 35, JDK 17+, and Gradle (wrapper included):

```bash
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Documentation:
- **[docs/HANDLEBAR_AND_MEDIA_FAQ.md](docs/HANDLEBAR_AND_MEDIA_FAQ.md)** — Complete How-To guide, timing breakdown & FAQ for Handlebar Switch, Gemini, Calls, and Music display
- **[docs/PROTOCOL.md](docs/PROTOCOL.md)** — SmartXonnect `JUPITER_U566` byte maps, scaling formulas, observed `0x18`/`0x11` behavior, and `0x60..0x63` / `0x5A 0x4E` layouts
- **[docs/ROADMAP.md](docs/ROADMAP.md)** — Implemented milestones and upcoming features
- **[CHANGELOG.md](CHANGELOG.md)** — Complete version history

## Credits & Safety Boundaries
- Inspired in part by open-source TVS research including **[aiyu-ayaan/RideLink](https://github.com/aiyu-ayaan/RideLink)**, **[athulkrishna2015/TVSRideCompanion](https://github.com/athulkrishna2015/TVSRideCompanion)**, **[Heshan01/TVS-Raider-Navigation](https://github.com/Heshan01/TVS-Raider-Navigation)**, and **[mohammed-Araf/TVS-Ronin-App](https://github.com/mohammed-Araf/TVS-Ronin-App)**.
- Never modifies or flashes OEM instrument cluster firmware.
- Keyless challenge frames (`0x9A 0xF2`) are strictly detect-only; no lock/unlock, immobilizer, or ECU tuning commands are ever sent.
