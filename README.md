# PyroIgniter

[![Latest desktop](https://img.shields.io/github/v/release/gusgusflying/Pyroigniter?filter=desktop-*&label=desktop)](https://github.com/gusgusflying/Pyroigniter/releases?q=desktop)
[![Latest Android](https://img.shields.io/github/v/release/gusgusflying/Pyroigniter?filter=android-*&label=android)](https://github.com/gusgusflying/Pyroigniter/releases?q=android)
[![Latest firmware](https://img.shields.io/github/v/release/gusgusflying/Pyroigniter?filter=firmware-*&label=firmware)](https://github.com/gusgusflying/Pyroigniter/releases?q=firmware)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)

An open-source e-match firing system:

- **Firing boxes:** ESP32 DevKit or Heltec WiFi LoRa 32 V3, 8 channels, with a physical arm key.
- **PyroLink:** a USB radio master that talks to the boxes over ESP-NOW, with LoRa as a backup.
- **Desktop app (Linux):** show designer and firing console.
- **Android app:** fires single cues or whole shows over Bluetooth.

<p align="center">
  <img src="docs/screens/desktop-shows.png" width="49%" alt="Desktop app, Shows tab">
  <img src="docs/screens/desktop-fire.png" width="49%" alt="Desktop app, Fire tab">
</p>
<p align="center">
  <img src="docs/screens/box-screens.png" width="60%" alt="Box screens">
</p>

> **⚠️ Pyrotechnics are dangerous.** Follow your local laws and permits, keep safe distances, and bench test
> with bulbs or 2 Ω test loads before connecting real e-matches. Arm key in last, out first.
> The software comes with no warranty (see [LICENSE](LICENSE)).

## Downloads

Everything is on the **[Releases page](https://github.com/gusgusflying/Pyroigniter/releases)**.

| Part | Download | Updates |
|---|---|---|
| **Desktop app** (Linux x64) | `pyroigniter_<ver>_amd64.deb` (Ubuntu / Debian) or `PyroIgniter-<ver>-lubuntu.tar.gz` (any distro, no root) | Checks for updates at start-up and every 6 h, and installs them in place. |
| **Android app** | `PyroIgniter-v<ver>.apk` | Checks for updates each time it opens. |
| **Box + PyroLink firmware** | `PyroIgniter-firmware-<ver>.zip`: prebuilt images and a flash script | From the desktop app: Settings → Firmware updates. Boxes on 4.8.1+ update over the radio. |

Version history: [CHANGELOG.md](CHANGELOG.md).

## Quick start

**Hobby setup (phone + one box)**
1. Flash a box: download the firmware zip and run `./flash.sh PyroIgniter-box1-devkit-v4.7.0.bin`
   (see [firmware-release/README.md](firmware-release/README.md)).
2. Install the APK on your phone and allow installs from your browser or file manager.
3. Open the app, connect to *PyroIgniter-1* and pair with the passkey.
4. Put the arm key in. Tap ARM, pick a channel and hold FIRE.

**Pro setup (desktop + PyroLink + boxes)**
1. Install the desktop app:
   - `.deb`: `sudo apt install ./pyroigniter_2.6.2_amd64.deb`;
   - tar.gz: extract it and run `Install PyroIgniter.sh`.
2. Set your own network key: Settings → Firmware updates → Network settings.
3. Plug in each board by USB and flash it from Settings → Firmware updates (PyroLink first, then each box).
4. Plan a show in the Shows tab, then run it from the Fire tab.

## ⚠️ Change the default keys before using real matches

This code is public, so its defaults are public too. Anyone with them and a radio in range could talk to your boxes.

| Key | Default | Change it |
|---|---|---|
| Network key (ESP-NOW / LoRa HMAC) | `PN_KEY` in `PyroNet.h` | Desktop app: Settings → Firmware updates → Network settings, then re-flash every board. All boards need the same key. |
| Bluetooth passkey | `482913` | `PYRO_BLE_PASSKEY` in a `PyroConfig.h`, or the desktop app's firmware builder. |

The prebuilt firmware in the Releases uses these defaults. Re-flash every board with your own key before using real e-matches.

A `PyroConfig.h` next to a sketch overrides the defaults without editing the source. It's in `.gitignore`.

## Two ways to use it

| | Hobby | Pro |
|---|---|---|
| Hardware | Phone + one box (an ESP32 DevKit is enough) | Desktop + PyroLink + Heltec V3 (LoRa) boxes |
| Planning | Phone, or the desktop app with **Send to phone** (through a box over USB, then Bluetooth) | Desktop |
| Firing | Phone over Bluetooth. Advanced mode adds music sync (±10 ms). | Desktop through the PyroLink (ESP-NOW, LoRa backup, ~1 ms) |

Both use the same box firmware and show files.

## Safety built in

- Physical arm key: nothing fires with it out.
- 3 s boot hold-off.
- Auto-disarm after 60 s idle, or 3 s without a heartbeat from the app.
- 500 ms firing pulses, at most 4 channels at once.
- Continuity check before arming and after every fire.
- HMAC-signed radio frames and a pairing passkey on Bluetooth.
- PyroLink PRG button = ABORT ALL.

## Repository layout

| Folder | Contents |
|---|---|
| `firmware-v4/` | Box firmware (4.7): Bluetooth + ESP-NOW + LoRa, OLED, battery readout, updates over the radio |
| `firmware-link/` | PyroLink USB master firmware (1.5) |
| `firmware-release/` | Flash scripts and notes for the prebuilt firmware |
| `firmware-v3/` | Older Bluetooth-only box firmware (phone only) |
| `firmware-arduino/` | Bluetooth fork for Arduino Uno/Nano + HM-10 |
| `desktop/` | Desktop app (Kotlin, Compose Desktop) |
| `android/` | Android app (Kotlin, Jetpack Compose) |
| `pcb/` | FB-8 firing board placement script (KiCad 7 Python) |
| `enclosure/` | Box enclosure (CadQuery) |
| `docs/` | Screens, master case concept, Play Store listing, privacy policy |
| `scripts/` | OLED screen renderer, show-mailbox and OTA test harnesses, `publish_firmware.py` |
| `latest.json`, `apk/`, `desktop-updates/`, `firmware-updates/` | Live update feeds for the apps. Don't edit by hand. |

## Building

- **Firmware:**
  - Arduino IDE or arduino-cli, esp32 core 3.3.x (not 4.0), U8g2, RadioLib 8.
  - Heltec: `esp32:esp32:heltec_wifi_lora_32_V3`.
  - DevKit box: `esp32:esp32:esp32:PartitionScheme=min_spiffs` (two slots, for updates over the radio).
  - DevKit PyroLink: `esp32:esp32:esp32`.
- **Desktop** (JDK 17+):
  - `cd desktop && ./gradlew packageDeb` builds the .deb;
  - `./gradlew updatePackage` builds a `.pyroupdate`.
- **Android:**
  - `cd android && ./gradlew assembleGithubRelease -PupdateRepo=gusgusflying/pyroigniter` builds the sideload APK;
  - `./gradlew bundlePlayRelease` builds the Google Play App Bundle (no self-updater, no internet permission).

  Both need your own `keystore/`, which isn't in this repo. Without it the build uses the debug key and won't
  install over the published APK.

## Contributing and security

See [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems privately: [SECURITY.md](SECURITY.md).

## License

[GPL-3.0](LICENSE). © 2026 Gus.
