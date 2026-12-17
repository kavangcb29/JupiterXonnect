# JupiterXonnect Usage Guide & FAQ (Handlebar Switch, Gemini, Calls & Now Playing)

This guide explains how **JupiterXonnect** handles the 2025 TVS Jupiter 125 (`JUPITER_U566` / `TVSNT0FHB1790`) handlebar switch, Calling, Google Gemini, Navigation, and Music mirroring — including hardware limits and exact measured delays.

---

## 1. Quick Setup for Riders

Open **JupiterXonnect -> Settings** and enable:
1. **Notification Access:** Lets `RideNotificationListener` read turn-by-turn icons/text from Maps/Waze/OsmAnd, VoIP call actions (WhatsApp/Meet), and active music apps (`Apple Music`, `Spotify`, `YouTube Music`).
2. **Phone, Contacts, Call Log & Answer Calls:** Displays caller name + contact profile photo in the app and `0x5B 0x43` Caller ID on the scooter cluster, and allows answering/ending calls from the handlebar.
3. **Appear on Top (`SYSTEM_ALERT_WINDOW`):** Required on Android 14–17 so holding the handlebar button can launch **Gemini** directly over Google Maps, Spotify, or the lockscreen.
4. **Unrestricted Battery Usage:** Keeps the foreground BLE service alive across long rides and key-off traffic stops.
5. *(Optional for locked-phone voice commands)* Enable **Gemini -> Settings -> Gemini on lock screen** in the Google/Gemini app.

---

## 2. How the Handlebar Switch Works (`Songs Primary` Default)

On `JUPITER_U566`, handlebar switch events arrive inside primary telemetry packet `0x5A 0x10` byte `12` (`byte12 & 0x0F`):
- `1` = Call Accept
- `2` = Call Reject / End
- `3` = Call Reject + Auto-SMS
- `4` = Voice Assist / Start switch (while engine running)

### Priority 1: Calling Is Always Isolated
Whenever an incoming (`RINGING`) or ongoing (`ACTIVE`) call is present, `HandlebarSwitchRouter` bypasses and resets the multi-tap music detector:
- Ringing + `1` or `4` -> **Accept Call**
- Ringing + `2` -> **Decline Call**
- Ringing + `3` -> **Decline + Send Auto-SMS**
- Active + `2` or `4` -> **End Call** (protected by a `2,200 ms` post-accept bounce guard so holding/latching `4` when picking up a call cannot accidentally hang up right away).

### Priority 2: Idle Handlebar Switch Modes
Select your mode in **Home -> Section 3** or **Settings -> Voice Assistant & Handlebar Switch**:

| Mode | 1x Press | 2x Press | 3x Press | Press & Hold (`>= 2.4 s`) |
| --- | --- | --- | --- | --- |
| **Songs Primary *(Default)*** | **Play / Pause** | **Next Song** | **Previous Song** | **Gemini / Assistant** |
| **Voice + Songs** | Gemini / Assistant | Next Song | Play / Pause | Previous Song |
| **Voice Only** | Instant Gemini (`0 ms` wait) | — | — | — |

---

## 3. Common Questions & Honest Hardware Answers

### Q1: If I press and hold in Songs Primary mode, will it really open Gemini?
**Yes.** When `swCode == 4` stays active across at least **2 confirmed `0x10` frames** and crosses `2,400 ms`, `ClusterSwitchGestureTracker` emits `LONG_HOLD` immediately without waiting for you to release the button.
- `VoiceAssistantLauncher` prefers `Intent.ACTION_VOICE_COMMAND` / `Intent.ACTION_ASSIST` when unlocked (opening Gemini's voice listening overlay directly), `ACTION_VOICE_SEARCH_HANDS_FREE` (`EXTRA_SECURE = true`) + `VoiceAssistTrampolineActivity` on the lockscreen, and falls back to `KeyEvent.KEYCODE_VOICE_ASSIST` + a high-priority wake notification if **Appear on Top** is missing.

### Q2: How long does it take, what is the delay, and how reliable is multi-tap on the handlebar?
Total response time is the sum of **scooter cluster hardware delay** + **app gesture window**:
1. **Scooter cluster delay (~1.5–2.0 s typical, ~0.25–1.0 s `0x10` BLE cadence):** TVS Jupiter 125 shares the Voice Assist trigger on the Electric Start/Voice Assist switch while the engine is running, so the cluster firmware itself waits before setting `0x10[12] = 4` and often latches `4` for `~1 s`.
2. **Phone detector windows:**
   - **Press & Hold (`Gemini`):** `2,400 ms` sustained hold after `swCode == 4` appears -> typically **~3.5–4.5 s total** on the physical handlebar switch.
   - **1x Click (`Play / Pause`):** waits **`1,200 ms` after release (`swCode == 0`)** to verify you aren't clicking a second time.
   - **2x Click (`Next Song`):** waits **`1,200 ms` after the 2nd release** to verify you aren't clicking a third time.
   - **3x Click (`Previous Song`):** triggers **immediately (`0 ms` wait)** as soon as the 3rd press arrives.

> **Honest riding note:** **Press & Hold (Gemini)** and **1x Click (Play/Pause)** are comfortable while riding. Rapid **2x/3x** tapping through the cluster switch depends on how fast your specific scooter firmware returns `0x10[12]` back to `0` between clicks; if rapid 2x/3x feels cramped with gloves on, the upgraded **Section 4 Now Playing pill buttons**, Bluetooth helmet headset AVRCP buttons, or speaking `"Next song"` / `"Previous song"` to Gemini trigger instantly.

### Q3: Why did "Previous" only restart the current song before, and how is it fixed now?
Most Android players (`Spotify`, `Apple Music`, `YouTube Music`) rewind to `0:00` on the first `skipToPrevious()` once more than ~3–4 seconds have elapsed. `MediaSessionTracker` now reads live playback position: if you are `> 3.5 s` into the track, it triggers `skipToPrevious()`, waits `220 ms`, checks if the song title actually changed, and only sends a second `skipToPrevious()` if the player stayed on the same song — jumping cleanly to the previous track without double-skipping two songs back when near `0:00`.

### Q4: Will Album Art, Track/App Source, and the Animated `mm:ss` Progress Bar show on the Scooter Cluster?
- **In Section 4 of the JupiterXonnect Phone UI:** **Yes — all of it displays live:**
  - `60.dp` Album Cover Art (`MediaMetadata` thumbnail with placeholder fallback)
  - Track Name, Artist, Album / Track Source, and resolved App Source badge (`Apple Music`, `Spotify`, `YouTube Music`, `Amazon Music`, `JioSaavn`, etc.)
  - Live 1-second animated **`mm:ss / mm:ss` progress bar** and elapsed/duration timer.
- **On the 2025 Jupiter 125 Cluster (`TVSNT0FHB1790` BLE):**
  - **Album Cover Art:** **Not possible on the cluster.** TVS SmartXonnect BLE has no album-artwork image opcode for `JUPITER_U566` (music frames are 20-byte text/state frames only).
  - **Track Name & Artist (`0x5B 0x62` / `0x5B 0x63`):** Shown as 16-byte scrolling marquee text rows when idle.
  - **Album Name (`0x5B 0x61`) & App Source:** Optional toggles in **Settings -> Cluster & Bridge Controls** (`Send Album Metadata (0x61)` and `Include App Source in Cluster Artist (0x63)`).
  - **Elapsed / Total Time (`mm:ss`) Progress Bar (`0x5B 0x60`):** TVS Connect's standard Jupiter method only sends Play/Pause state (`0x00`/`0x01`/`0x04`) and volume `%`. However, TVS's U577 TFT protocol (`returnPlayPauseStateU577`) carries `b[4]=0x01`, `b[5]=curMin`, `b[6]=curSec`, `b[12]=totMin`, `b[13]=totSec` inside `0x5B 0x60`. Enable **Send Track mm:ss in 0x60 (Exp. U577 Time)** in **Settings** to test if your Jupiter 125 cluster firmware displays elapsed/total track progress.

### Q5: Does Now Playing interrupt Google Maps Turn-by-Turn Navigation or Calls?
**No.** Whenever Navigation (`0x5B 0x4F` + `0x5A 0x4E`) or a Call (`RINGING`/`ACTIVE`) is active, `RideForegroundService` pauses all cluster music writes (`HELD (NAV ACTIVE)` / `HELD (CALL ACTIVE)`) so navigation cues stay cleanly within the cluster's `~3.5–4 s` watchdog window and `0x63` / lock contention never occurs. Cluster music mirroring resumes automatically as soon as Navigation or the Call ends.
