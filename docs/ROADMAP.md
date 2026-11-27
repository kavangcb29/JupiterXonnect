# Roadmap

## v0.3.0 — Rider Communications & Configurable Alerts
- **Overspeed Slider (`0x4A[3]`):** User-configurable speed warning limit (`40–120 km/h`) in **Controls**.
- **Caller ID (`0x5B 0x43`) & Messaging Ticker (`0x4C` / `0x63`):** Show incoming call name/number and pinned WhatsApp/SMS notifications on idle text rows.
- **Parked GPS Pin & Battery/Fuel TTS Alerts:** Record last known park coordinates on BLE disconnect and warn on `< 12.1V` cranking voltage or fuel reserve.

## v0.4.0 — Owner-Tested `U566` Hardware Verification & Calibration
- Verify on live `TVSNT0FHB1790` HCI snoop captures:
  - `0x4C`/`0x63` vs `0x60`/`0x61`/`0x65` music cluster rendering.
  - `0x5A 0x4E` pictogram table vs. `speedoSWVersion=1` mapping.
  - Owner-initiated testing of `0x5B 0x73` calibration commands (`18` Follow-Me headlamp timer, `9` iSS stop timer, `23` turn-signal auto-cancel timer) and `0x5B 0x52` greeting persistence.
