# Changelog

Each part has its own version number. Downloads for every release are on the
[Releases page](https://github.com/gusgusflying/Pyroigniter/releases).

- [Desktop app](#desktop-app)
- [Android app](#android-app)
- [Box firmware](#box-firmware-firmware-v4)
- [PyroLink firmware](#pyrolink-firmware-firmware-link)

Which versions go together:

| Desktop | Android | Box | PyroLink |
|---|---|---|---|
| 2.6.5 | 3.16 – 3.22 | 4.8.1 or newer | 1.5.1 or newer |
| 2.6.4 | 3.16 – 3.22 | 4.8.1 | 1.5.1 |
| 2.6.3 | 3.16 – 3.22 | 4.8.0 | 1.5.0 |
| 2.6.0 – 2.6.2 | 3.16 – 3.22 | 4.7.0 | 1.5.0 |
| 2.5.x | 3.15 | 4.7.0 | 1.5.0 |
| 2.4.7 | 3.14 | 4.6.1 | 1.4.0 |
| 2.4.6 | 3.13 | 4.6.0 | 1.4.0 |
| 2.4.5 | 3.11 – 3.12 | 4.5.0 | 1.3.0 |
| 2.4.4 | 3.10 | 4.4.0 | 1.3.0 |
| 2.4.2 – 2.4.3 | 3.9 | 4.3.0 | 1.3.0 |

Each desktop release carries the box and PyroLink firmware listed next to it, and flashes it from
Settings → Firmware updates. From 2.6.5 it can also download newer firmware there.

---

## Desktop 2.6.5 (2026-12-25)

- **New firmware without an app update.** The app checks GitHub for box and PyroLink firmware at start, every 6 h, and from Settings → Firmware updates → **Check for firmware**. **Download firmware** makes it the version the app flashes; boards change only when you update them, with the same confirmations as before.
- Downloads are checked (size, SHA-256, file names, version) and kept for offline use. Your network key, box numbers and passkeys stay on the computer. Firmware can't be switched while anything is armed, a show is running or a board is being flashed. **Use built-in** goes back.
- The compiler check now looks at the exact library versions, not only the names.
- Built with the same libraries as 2.6.0 – 2.6.3, so those apps update from GitHub without an installer. The 2.6.4 .deb was built with other libraries and can't take it.
- Not yet run on a real board. Bench test with a bulb or 2 Ω load first.

## Desktop 2.6.4 · box firmware 4.8.1 · PyroLink 1.5.1 (2026-12-24)

- **Box: no more disarm right after arming.** ARM could be followed at once by `disarmed: timeout`, because the 60 s idle timer compared against a clock reading taken before the command was handled. The 60 s limit itself is unchanged.
- **Box:** the same mistake could stop a radio update with "no data". Update boxes on 4.7.0 or 4.8.0 by USB this once; the app asks for it.
- **PyroLink:** the same mistake could make it decide the computer was gone and disarm the boxes.
- `firmware-v3` and `firmware-arduino`: same arm timer and heartbeat fix.

## Desktop 2.6.3 · box firmware 4.8.0 (2026-12-23)

- **FB-16 PCB build.** The firmware update dialog asks which board to build for: Heltec V3 perfboard (8 channels), ESP32 DevKit (8 or 16), or FB-16 PCB (Heltec V3, 16 channels). Radio updates use the build matching the board the box reports (`hw`), so a box never gets the other board's firmware.
- **FB-16 firmware:**
  - 16 channels (mux S3 on GPIO33);
  - panel bus on GPIO2/3: TCA9555 LED drivers for channels and board/armed LEDs, ADS1115 per-cell voltages, SH1106 1.3" LCD;
  - 3S LiPo gauge;
  - refuses to arm while charging, and disarms if charging starts;
  - cuts a channel 3 ms after firing if it reads as a dead short;
  - reports `hw: fb16` plus cells, charging and USB-C power in its info line;
  - won't arm (`wrong_board`) on a board without the FB-16 panel bus.
- **Perfboard and DevKit boxes:** unchanged apart from the version number.

## Desktop app

### 2.6.2 — 2026-11-29
- Sounds: the voice only says when a box is armed. The siren still repeats while armed, and the buzzer plays on fire. The other spoken announcements are gone.

### 2.6.1 — 2026-11-29
- Explanatory text removed from the screens.
- New help page (**?** in the header, or the Help menu).

### 2.6.0 — 2026-11-29
- One main page with **Shows** and **Fire** tabs.
- Shows tab:
  - banner and show cover art;
  - Products and rigging: import supplier product lists (CSV) and search them, or time products yourself;
  - fuse types with burn rates;
  - igniter types with a firing-current check.
- Fire tab:
  - raw numbers for the PyroLink and every box;
  - a detailed log (ms times, command round trips, raw radio lines, per-box filter, copy/save).

### 2.5.1 — 2026-11-29
- Start-up splash (firework burst, then the name). Click to skip.

### 2.5.0 — 2026-11-29
- Firmware updates over the radio: boxes on 4.7+ update through the PyroLink over ESP-NOW, with no USB cable.
- Carries box 4.7.0 and PyroLink 1.5.0.
- First time:
  1. Update the PyroLink by USB.
  2. Update each box by USB once (DevKit boxes also get the two-slot flash layout).

  After that, boxes update over the radio.

### 2.4.7 — 2026-11-29
- End dry run always works, also with a real PyroLink plugged in.
- Carries box 4.6.1.

### 2.4.6 — 2026-11-29
- Carries box 4.6.0 and PyroLink 1.4.0 (new screens).
- Dry run turns off properly and clears the log.

### 2.4.5 — 2026-11-29
- Carries box 4.5.0 (Bluetooth clock sync for the phone's advanced mode).

### 2.4.4 — 2026-11-29
- **Send to phone** without a PyroLink: the show goes into a box over USB, and the phone imports it over Bluetooth.
- Carries box 4.4.0.

### 2.4.3 — 2026-11-29
- Firing overlay for single channels: arm switch, channel picker, type FIRE + Enter.
- Voice and warning sounds.
- No-match test and dry run moved to Settings → Testing / dry run.

### 2.4.2 — 2026-11-28
- Battery readout.
- Online update checks (at start-up and every 6 h).
- Default-key warnings.
- Carries box 4.3.0 and PyroLink 1.3.0.

---

## Android app

The GitHub build checks `latest.json` each time it opens and offers the update.

Coming from 3.7 or older (one time only):
1. Export your shows.
2. Uninstall the old app.
3. Install the new APK.
4. Import your shows.

### 3.22 — 2026-11-29
- Sounds: the voice only says when a box is armed. The siren repeats while armed, and the buzzer plays while FIRE is held.

### 3.21 — 2026-11-29
- The fire overlay fits every screen, and DISARM AND CLOSE is always visible.

### 3.20 — 2026-11-29
- Fire overlay: solid background, no longer cut off at the bottom.

### 3.19 — 2026-11-29
- Fire overlay:
  - ARM on a box opens it;
  - ◀ ▶ pick the channel, then hold FIRE;
  - DISARM AND CLOSE (or back) disarms the box.
- Countdown fire is a switch above the boxes.

### 3.18 — 2026-11-29
- Explanations removed from the screens.
- Help page in the ⋮ menu.

### 3.17 — 2026-11-29
- New look to match the desktop app.
- Fire tab: raw numbers per box, and a log with ms times.
- Shows tab: banner, cover art and mini timeline.

### 3.16 — 2026-11-29
- Shows keep the igniter settings from desktop 2.6.

### 3.15 — 2026-11-29
- Start-up splash. Tap to skip.

### 3.14 — 2026-11-29
- Turning off dry run always works.
- Pairs with box 4.6.1.

### 3.13 — 2026-11-29
- Dry run switch turns it off in one tap.
- The picked channel shows on the box screen (box 4.6).

### 3.12 — 2026-11-29
- Targets Android 16.
- Google Play build (App Bundle) alongside the GitHub build.

### 3.11 — 2026-11-29
- Advanced mode: music-synced shows without a PyroLink, with the box clocks kept in step over Bluetooth (about ±10 ms). Needs box 4.5.

### 3.10 — 2026-11-29
- Import shows from the desktop through a box (no PyroLink, no network). Needs box 4.4.

### 3.9 — 2026-11-28
- Battery readout on every box card (volts, %, low warning). Needs box 4.3 for the %.

---

## Box firmware (`firmware-v4/`)

### 4.7.0 — 2026-11-29
- Firmware updates over ESP-NOW through the PyroLink.
- Every image is checked before it is used:
  - SHA-256;
  - box number and board ID.
- The box rolls back to the old firmware if it doesn't link within 120 s.

### 4.6.1 — 2026-11-29
- The phone stays connected, and stops asking to pair again, while a PyroLink is running.
- Hold PRG / BOOT for 5 s while SAFE to forget paired phones.

### 4.6.0 — 2026-11-29
- New screen (Heltec):
  - start-up animation;
  - status icons;
  - battery at the top right;
  - channels shown only when armed or picked.
- `SEL` command (display only).

### 4.5.0 — 2026-11-29
- Bluetooth clock sync for the phone's advanced mode.

### 4.4.0 — 2026-11-29
- Show mailbox: the desktop leaves a show over USB, and the phone picks it up over Bluetooth.

### 4.3.0 — 2026-11-28
- Firing-battery readout (volts, %, LOW BAT).
- Optional sense divider so the battery reads with the arm key out.

### 4.2
- Post-fire continuity check.
- `info` line.
- `PyroConfig.h` support.

---

## PyroLink firmware (`firmware-link/`)

### 1.5.0 — 2026-11-29
- Relays box firmware updates over ESP-NOW.

### 1.4.0 — 2026-11-29
- New screen (Heltec): start-up animation, link status, PRG = ABORT ALL.

### 1.3.0 — 2026-11-28
- Relays box battery readings over LoRa.

### 1.2
- Per-box LoRa capability.
- Post-fire check relayed over LoRa.
- `PyroConfig.h` support.
