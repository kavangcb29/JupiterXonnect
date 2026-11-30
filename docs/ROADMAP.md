# Roadmap

## Implemented (`v0.1.0` -> `v0.3.7`)
- **`v0.1.0 – v0.2.2` Core BLE HUD & ECU Stack:** Unfiltered `JUPITER_U566` scanner, `MTU 515` serialized GATT pipeline (`0x5B 0x4A` layout fix), `0x10`/`0x11`/`0x18`/`0x19` decoding + `0x11[17]` Capture Snapshot PNG export, universal music controls (`0x6B`), and 1 Hz telemetry gate for `SilenceGapDetector`.
- **`v0.3.0 – v0.3.1` Analytics, Calls, Fuelio & Recovery:** Persistent SQLite ride history (`jupiter_xonnect.db`), Full-to-Full Fuel Calculator & Refuel Jump Detector, Fuelio CSV/photo + `.zip` backup sync (`SAF`), `TelecomManager` handlebar Call Accept/Reject + Quick Auto-SMS, ICU/bidi `NavNotificationParser` fixes (`RemoteViews` extraction), and `Connect Now` backoff override.
- **`v0.3.2 – v0.3.3` Music `0x62`/`0x63`/`0x60`, SMS Filtering, Single-Session Rides & Lockscreen Gemini:** Truecaller SMS-as-call filtering (`NON_CALL_CATEGORIES` / channel checks), single ride & single CSV per phone session across scooter key-off stops, `7.0V` decay filtering, `0x62`/`0x63`/`0x60` music rendering, and `VoiceAssistTrampolineActivity` (Android 14–17 BAL & lockscreen wake).
- **`v0.3.4 – v0.3.5` BLE Stability, Richer Nav Cues & VoIP/Voice Assist Call Routing:** Reset `reconnectAttempt` + `[2,4,8,15,20,30]s` backoff, `15s` connect/discovery watchdog, `10s/16s` RX silence watchdog, `START_STICKY` auto-resume, richer nav cues (`shortActionTag`, `"twd"`, `"nx"`), split Maps `RemoteViews` ETA/distance merge, and `CallStyle` `PendingIntent` + Voice Assist button Pick/Cut routing (`CallPhase.RINGING -> accept`, `ACTIVE -> cut`).
- **`v0.3.6 – v0.3.7` Live Trip-IFE Mileage & Automatic CSV Backfill:** Switched trip fuel & cost calculation from cumulative cluster `AFE` (`0x19[8]`) to live ECU trip `IFE` average (`avgIfeKmpl`, `0x19[9]`), upgraded DB to v3 (`avg_ife_kmpl`), and added automatic startup CSV recalculation for existing rides.

## Next Planned (`v0.3.8+`)
- **Two-Stage Low-Power Park Reconnect:** Release `PARTIAL_WAKE_LOCK` after short post-drop retry burst and hand off to hardware-filtered low-power `ScanFilter` `PendingIntent` / passive `autoConnect` for near-zero standby battery drain while still waking immediately when the scooter powers back on after breaks.
- **Fuelio Multi-File Drive Picker & Auto-Sync:** Add `OpenMultipleDocuments` (bypassing Google Drive's broken `OpenDocumentTree` folder traversal), surface explicit SAF URI errors, and auto-re-sync linked Fuelio sources on startup.
- **Overspeed Slider (`0x4A[3]`) & Parked GPS Pin:** Configurable speed warning threshold and last-known park coordinates on disconnect.

## v0.4.0 — Owner-Tested `U566` Hardware Verification & Calibration
- Verify on live `TVSNT0FHB1790` captures:
  - Full Voice Assist / Call Switch (`0x10[12]`) codes across all cluster call/idle states.
  - `0x5A 0x4E` pictogram table vs. `speedoSWVersion=1` mapping.
  - Owner-initiated testing of `0x5B 0x73` calibration commands (`18` Follow-Me headlamp timer, `9` iSS stop timer, `23` turn-signal auto-cancel timer) and `0x5B 0x52` greeting persistence.
