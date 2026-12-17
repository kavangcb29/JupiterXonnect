# Roadmap

## Implemented (`v0.1.0` -> `v0.3.7`)
- **`v0.1.0 – v0.2.2` Core BLE HUD & ECU Stack:** Unfiltered `JUPITER_U566` scanner, `MTU 515` serialized GATT pipeline (`0x5B 0x4A` layout fix), `0x10`/`0x11`/`0x18`/`0x19` decoding + `0x11[17]` Capture Snapshot PNG export, universal music controls (`0x6B`), and 1 Hz telemetry gate for `SilenceGapDetector`.
- **`v0.3.0 – v0.3.1` Analytics, Calls, Fuelio & Recovery:** Persistent SQLite ride history (`jupiter_xonnect.db`), Full-to-Full Fuel Calculator & Refuel Jump Detector, Fuelio CSV/photo + `.zip` backup sync (`SAF`), `TelecomManager` handlebar Call Accept/Reject + Quick Auto-SMS, ICU/bidi `NavNotificationParser` fixes (`RemoteViews` extraction), and `Connect Now` backoff override.
- **`v0.3.2 – v0.3.3` Music `0x62`/`0x63`/`0x60`, SMS Filtering, Single-Session Rides & Lockscreen Gemini:** Truecaller SMS-as-call filtering (`NON_CALL_CATEGORIES` / channel checks), single ride & single CSV per phone session across scooter key-off stops, `7.0V` decay filtering, `0x62`/`0x63`/`0x60` music rendering, and `VoiceAssistTrampolineActivity` (Android 14–17 BAL & lockscreen wake).
- **`v0.3.4 – v0.3.5` BLE Stability, Richer Nav Cues & VoIP/Voice Assist Call Routing:** Reset `reconnectAttempt` + `[2,4,8,15,20,30]s` backoff, `15s` connect/discovery watchdog, `10s/16s` RX silence watchdog, `START_STICKY` auto-resume, richer nav cues (`shortActionTag`, `"twd"`, `"nx"`), split Maps `RemoteViews` ETA/distance merge, and `CallStyle` `PendingIntent` + Voice Assist button Pick/Cut routing (`CallPhase.RINGING -> accept`, `ACTIVE -> cut`).
- **`v0.3.6 – v0.3.7` Live Trip-IFE Mileage & Automatic CSV Backfill:** Switched trip fuel & cost calculation from cumulative cluster `AFE` (`0x19[8]`) to live ECU trip `IFE` average (`avgIfeKmpl`, `0x19[9]`), upgraded DB to v3 (`avg_ife_kmpl`), and added automatic startup CSV recalculation for existing rides.
- **`v0.4.0 – v0.4.2` UI/UX Overhaul, Calibration & Ride History Polish:**
  - Added Ride History Engine Min/Avg/Max + Intake Min/Avg/Max temps, ECU idle-stop-and-restart iSS detection (`DB_VERSION = 4` backfill), and removed `Odo Start->End` clutter.
  - Added Home Quick Actions strip, Ride History Search & Filter chips, delete confirmations, Multi-File Drive/SAF picker (`OpenMultipleDocuments`), Shareable Ride Summary PNG cards, Service & Maintenance countdown tracker, Overspeed Alert slider (`0x4A[3]`), and manual-only **Cluster Calibration Panel (`0x5B 0x73` / `0x5A 0x37`)** for Follow-Me headlamp (`18`), iSS wait (`9`), and turn-signal auto-cancel (`23`).

## Next Planned (Saved for Later)
- **Handlebar-Mount Landscape Cockpit Mode (Feature #6 — Saved for Next Time):** Full-screen high-contrast daylight/OLED riding cockpit for landscape phone mounts featuring oversized speed, 10-segment RPM shift bar, turn arrow cue, iSS pill, and thermal caution badge.
- **Two-Stage Low-Power Park Reconnect:** Release `PARTIAL_WAKE_LOCK` after short post-drop retry burst and hand off to hardware-filtered low-power `ScanFilter` `PendingIntent` / `CompanionDeviceManager` for near-zero standby battery drain while still waking immediately on key-on.
- **Parked GPS Pin & Helmet Audio Earcons:** Last-known park coordinates on disconnect and optional non-intrusive helmet audio tones for turns, low battery, and high engine temp.

## Hardware Verification Notes (`U566`)
- Verify live `TVSNT0FHB1790` `0x5A 0x37` responses from the Cluster Calibration panel (`id=18` Follow-Me headlamp, `id=9` iSS wait timer, `id=23` turn-signal auto-cancel) and `0x10[12]` switch codes across all call/idle states.
