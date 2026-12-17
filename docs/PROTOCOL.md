# SmartXonnect `JUPITER_U566` BLE Protocol Reference

Derived from static DEX verification of `com.tvsm.connect` **v8.14.3** (`JupiterSpeedOMeter1..4`, `JupiterClusterDataReceiver`, `JupiterMobileToCluster`, `BlePacketsProvider`) and live scooter captures from a **2025 TVS Jupiter 125 SmartXonnect** (`TVSHD0FHB1790` / `TVSNT0FHB1790`, `vehicleId=22`, `vehicleModel=163`, `speedoSWVersion=1`, `theme=2`, observed `6.6–15.1 Hz` combined interleaved telemetry cadence).

---

## 1. GATT Service & Characteristics

- **Service UUID:** `5456534d-5647-5341-5342-454e544f5251` (`TVSM-VGSA-SBEN-TORQ`)
- **Write Characteristic:** `00005352-0000-1000-8000-00805f9b34fb` (`WRITE_TYPE_NO_RESPONSE`)
- **Notify Characteristic:** `00005354-0000-1000-8000-00805f9b34fb` (CCCD `0x2902`)
- **Preferred MTU:** `515`
- **Frame Size:** `20` bytes (`21` bytes for `0x5B 0x43` caller frames and `0x5B 0x50` pictograms)
- **Byte Order:** Multi-byte telemetry and navigation fields are **big-endian** (except `0x5B 0x73` calibration `valueLE32`).

---

## 2. Inbound Telemetry Frames (Scooter -> Phone)

Validation accepts start bytes `0x5A`, `0x9B`, or `0x5B` with length `20` and `raw[19] == 0xFF`. Inbound byte `18` is payload data (e.g. `0x10` RPM low byte), **not** a checksum.

### `0x10` Primary Ride Telemetry (`JupiterSpeedOMeter1`)
| Offset (0-based) | Length | Field | Scaling / Notes |
| --- | --- | --- | --- |
| `0` | 1 | Start byte | `0x5A` (alt `0x9B`/`0x5B`) |
| `1` | 1 | Data ID | `0x10` |
| `2` | 1 | Speed | km/h |
| `3..5` | 3 | Odometer | `raw / 10.0` km |
| `6` | 1 | Fuel byte (`U566`) | `bars = raw & 0x0F`, `reserve = (raw & 0xF0) != 0` |
| `7` | 1 | Average speed | km/h |
| `8` | 1 | Eco / Power mode | `0` = Eco, `1` = Power |
| `9` | 1 | Top speed | km/h |
| `10` | 1 | Throttle grip % | `raw * 0.5` % (`0..200` -> `0.0..100.0%`) |
| `11` | 1 | Backlight / BT Pair | Hi nibble = illumination, lo nibble = BT pair mode |
| `12` | 1 | Ignition / Call Switch | `128`/`32` IG on, `64` IG off; `1` accept, `2` reject, `3` reject+SMS, `4` voice assist |
| `13` | 1 | 0-60 time raw | Raw 0-60 counter |
| `14..16` | 3 | Trip F meter | `raw / 10.0` km |
| `17..18` | 2 | Engine RPM | UInt16 BE |
| `19` | 1 | End byte | `0xFF` |

### `0x11` Service, Faults & Diagnostics (`JupiterSpeedOMeter2`)
| Offset (0-based) | Length | Field | Scaling / Notes |
| --- | --- | --- | --- |
| `2` | 1 | Fuel sensor failure | Non-zero = fault |
| `3` | 1 | Vehicle state 1 | Bitfield |
| `4` | 1 | Service reminder | `1` = service due (`2` transmitted routinely during healthy rides) |
| `6` | 1 | `vehicleState2` / `iSS` | Bit 7 (`0x80`) reflects Idle Start-Stop active flag (`issHighLow`) |
| `7` | 1 | Speedo SW version | `1` on current `JUPITER_U566` |
| `8` | 1 | MIL blink code | ECU fault flash count (`0` when clean) |
| `9` | 1 | Vehicle model ID | `163` on 2025 Jupiter 125 |
| `10` | 1 | Vehicle diagnostics | Bit 2 (`0x04`, `extractThirdBit`) = Check Engine MIL active |
| `11` | 1 | ISG blink code | Integrated Starter Generator fault code (`0` when clean) |
| `12` | 1 | Turn indicator status | Raw TSL bitfield |
| `13` | 1 | Connector status | Raw connector flag |
| `14` | 1 | Cluster theme | `2` on 2025 Jupiter 125 |
| **`17`** | **1** | **`captureScreenshot`** | **Rising edge (`0` -> non-zero) signals phone app to capture & share a ride snapshot PNG** |

#### What Is `captureScreenshot` (`0x11` byte `17`)?
In TVS Connect v8.14.3 (`N360ClusterDataReceiver.captureScreenshot()` and `N251ClusterDataReceiver`), byte `17` (`@ParsingMeta(start=18)` 1-based) lets the instrument cluster trigger a **"Capture Snapshot"** event on the phone (creating a shareable `screenshot.png` summary card with speed, RPM, temps, fuel, battery, and trip stats). In `JupiterXonnect`, `JupiterTelemetryDecoder` emits `InboundEvent.TelemetryUpdated(..., screenshotRequested = true)` whenever byte `17` transitions non-zero, saving a shareable PNG via `RideSnapshotExporter` — and you can also generate/share it manually anytime from the **ECU** tab.

### `0x18` Engine & Fuel Injection Telemetry (`JupiterSpeedOMeter4`)
| Offset (0-based) | Length | Field | Scaling / Notes |
| --- | --- | --- | --- |
| `2` | 1 | Engine load | Raw ECU load value |
| `3..4` | 2 | Accumulated fuel inj. time | UInt16 BE |
| `5` | 1 | Manifold air pressure (MAP) | Raw pressure |
| `6` | 1 | Barometric pressure (`U714`) | Raw pressure |
| `7` | 1 | Intake air temp | SAE `-40 °C` (`raw - 40`); TVS CSV stores raw byte |
| `8` | 1 | Engine temp | SAE `-40 °C` (`raw - 40`); TVS CSV stores raw byte |
| `9..10` | 2 | Fuel injection time | UInt16 BE in microseconds (`raw * 0.001` ms) |
| `11` | 1 | Battery voltage | `raw * 0.1` V (e.g., `139` -> `13.9 V`) |
| `12..13` | 2 | Engine running time | UInt16 BE (seconds) |
| `14..15` | 2 | ECU distance traveled | UInt16 BE |
| `16..17` | 2 | Fuel injection volume | UInt16 BE |

> **Observed `JUPITER_U566` `0x18` notes:** On live rides (`TVSHD0FHB1790`), `accum_inj` (`0..8640`), `engineTemp`, `intakeTemp`, and `batteryVoltage` update actively (`7.0 V` capacitor-decay rows appear at key-off when `speed=0, rpm=0`), while `engineLoad`, `MAP`, `baro`, `injTimeUs`, and `injVolume` transmit `0`.

### `0x19` Economy & Idle Start-Stop (`JupiterSpeedOMeter3`)
| Offset (0-based) | Length | Field | Scaling / Notes |
| --- | --- | --- | --- |
| `2..4` | 3 | `issDuration` | UInt24 BE |
| `5` | 1 | `otaStatus` | Observed `2` in ride CSV |
| `8` | 1 | Average fuel economy | km/L |
| `9` | 1 | Instant fuel economy | km/L |
| `11..12` | 2 | Distance to Empty (DTE) | UInt16 BE km |
| `15..17` | 3 | `issCount` | UInt24 BE idle stop count |

### `0x6B` Cluster Media Keys
- `raw[2]`: `0` Play, `1` Pause, `2` Play/Pause toggle, `3` Next, `4` Previous, `5` Vol Up, `6` Vol Down.

---

## 3. Outbound Commands (Phone -> Scooter)

| Command | Frame | Payload / Notes |
| --- | --- | --- |
| Keepalive + Time + Overspeed + Find Me | `0x5B 0x4A ... 0xFF` | Byte 2 = `(signal << 4) \| iceBattery(0..5)`, byte 3 = overspeed (`40..200`), byte 4 = ambient temp (`tempC + 40`, opt-in), bytes 6..9 = 12h clock+AM/PM, byte 11 = network type (`0..15`), byte 17 = Find-Me (`1`), byte 18 = `0x00` padding (no checksum on `JUPITER_U566`), byte 19 = `0xFF` |
| Nav Control | `0x5A 0x4E ... 0xFF` | Big-endian turn dist (`2..3`), ETA (`4..5`), remaining (`6..8`), pictogram (`9`), rows (`10`, `1` on `U566`), active (`11`); no checksum; refreshed <= 1.5s to stay under cluster watchdog |
| Nav Text | `0x5B 0x4F <17B> 0xFF` | Sanitized UTF-8, `0x00`-padded, no checksum (`180 ms` before `0x5A 0x4E`; `<1000 m` arrow countdown `LFT<- 500M` / `RGT-> NOW`) |
| Location & Weather *(Opt-in)* | `0x5B 0x5C` / `0x5B 0x5D` | `0x5C` = current city/locality (16B ASCII/UTF-8, no checksum); `0x5D` = Open-Meteo summary e.g. `"26C Clear"` (16B, refreshed every 15 min) |
| Music / Media Text Rows | `0x5B 0x62` / `0x5B 0x63` | 16-byte `0x00`-padded UTF-8 track title (`0x62`) & artist (`0x63`) + byte-18 checksum + `0xFF`; held when Nav/Calling is active |
| Music Play/Pause, Volume & Album | `0x5B 0x60` / `0x5B 0x61` / `0x5B 0x65` | `0x60` (`cksum` at `b[18]`): `b[3]` (`0` play, `1` pause, `4` stop), `b[7]` volume `0..100`, optional U577 progress (`b[4]=0x01, [5..6]=curMin:Sec, [12..13]=totMin:Sec`); `0x61` album (16B + `cksum`) |
| Cluster Greeting | `0x5B 0x52 <17B> 0xFF` | Rider welcome string |
| Caller ID (`JUPITER_U566` + legacy) | `0x5B 0x43 ... 0xFF` | Single 20-byte sanitized display frame (empty clears banner); 21-byte 3-packet (`0x01`/`0x03`/`0x02`) legacy builder also included |
| Cluster Brightness | `0x5A 0xF1 ... 0xFF` | Theme-2 `JUPITER_U566`: levels `1..5` -> `0x60, 0x70, 0x80, 0x90, 0xA0` at byte 2, byte 3 = `7`, date at bytes 9..11, `[12]=1, [13]=1`; only sent on user adjustment |
| Calibration *(Not auto-sent)* | `0x5B 0x73 <cmd> <id> <len> <BE4> <cksum> 00... FF` | Read (`0x05`) / Write (`0x0A`) big-endian right-aligned inside `b[5..8]` with negative-sum checksum at `b[9]`: `9` (iSS wait), `18` (Follow-Me headlamp), `23` (TSL auto-cancel) |
| Keyless Challenge | `0x9A 0xF2 ...` | **Detect-only** — `JupiterXonnect` never transmits challenge responses or lock/immobilizer commands |
