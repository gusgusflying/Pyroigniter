# PyroIgniter

An e-match firing system: ESP32 / Heltec V3 firing boxes, a USB **PyroLink** master (ESP-NOW + LoRa),
a desktop show designer and firing console, and an Android app.

## Downloads

| What | Where | Updates |
|---|---|---|
| **Android app** | [apk/PyroIgniter-v3.13.apk](apk/PyroIgniter-v3.13.apk) | 3.8+ checks `latest.json` each time it opens, downloads the new APK, verifies the version and signing key, then opens Android's installer. |
| **Desktop app** (Linux) | Installers (.deb / Lubuntu tar.gz) are shared outside the repo; they're over GitHub's size limit. | 2.4.2+ checks [desktop-updates/latest.json](desktop-updates/latest.json) at startup and every 6 h, downloads the `.pyroupdate`, checks its SHA-256 and installs it in place. Older versions: download the `.pyroupdate` from `desktop-updates/` and open it from Settings → App updates. |
| **Box / PyroLink firmware** | Bundled in the desktop app | Plug a box or PyroLink in by USB; the desktop app compiles and flashes it from Settings → Firmware. |

Coming from phone app 3.7 or older (one time only): export your shows in the Shows tab, uninstall the old app, install the APK above, import your shows.

## Two ways to use it

| | Hobby | Pro |
|---|---|---|
| Hardware | Phone + one box (an ESP32 DevKit is enough) | Desktop + PyroLink + LoRa (Heltec V3) boxes |
| Planning | Phone, or the desktop app with **Send to phone** (the show goes through the box over USB, then Bluetooth) | Desktop |
| Firing | Phone over Bluetooth; advanced mode adds music sync and timing checks (±10 ms) | Desktop through the PyroLink (ESP-NOW, LoRa backup, ~1 ms) |

Both use the same box firmware and show files.

## Layout

| Folder | Contents |
|---|---|
| `firmware-v4/` | Current box firmware (v4.6): Bluetooth + ESP-NOW + LoRa, OLED, battery readout, post-fire check, show mailbox, phone clock sync |
| `firmware-link/` | PyroLink USB master firmware (v1.4) |
| `firmware-v3/` | Older Bluetooth-only box firmware (phone only) |
| `firmware-arduino/` | Bluetooth fork for Arduino Uno/Nano + HM-10 |
| `desktop/` | Desktop app source (Kotlin, Compose Desktop) |
| `android/` | Android app source (Kotlin, Jetpack Compose) |
| `pcb/` | FB-8 firing board placement script (KiCad 7 Python) |
| `enclosure/` | Box enclosure (CadQuery) |
| `docs/` | Master case concept and sourcing |
| `apk/`, `latest.json` | Android update feed |
| `desktop-updates/` | Desktop update feed |
| `scripts/oled/` | Renders the box and PyroLink screens to PNGs on a PC (previews in `docs/screens/`) |
| `scripts/stash/` | Runs the box's show-mailbox code on a PC, for testing the desktop and phone against it |

## ⚠️ Change the default keys before using real matches

This code is public, so the defaults in it are public too. Anyone with them and a radio in range could talk to your boxes.

- **Network key** (`PN_KEY` in `PyroNet.h`, used for the ESP-NOW/LoRa HMAC): set your own in the desktop app under
  Settings → Firmware → Network settings before flashing. The app warns while the default is in use. Every box and the PyroLink need the same key.
- **Bluetooth passkey** (`BLE_PASSKEY`, default `482913`): change it in the firmware before flashing.

A `PyroConfig.h` next to the sketch overrides these without editing the source; it's in `.gitignore` so it won't be committed.

## Building

- **Firmware:** Arduino IDE or arduino-cli, esp32 core 3.3.x (not 4.0), U8g2, RadioLib 8. DevKit box builds use `PartitionScheme=min_spiffs` (two slots, for updates over the radio); the DevKit PyroLink uses the default.
- **Desktop:** `cd desktop && ./gradlew packageDeb` (JDK 17+). `./gradlew updatePackage` makes a `.pyroupdate`.
- **Android:** `cd android && ./gradlew assembleGithubRelease -PupdateRepo=gusgusflying/pyroigniter` (sideload APK) or `./gradlew bundlePlayRelease` (Google Play App Bundle: no self-updater, no internet permission). Both need your own `keystore/` (not in this repo); without it the build is signed with the debug key and won't install over the published APK.
- **Google Play:** store listing, Play Console answers and graphics are in `docs/play-store/`, and the privacy policy is `docs/privacy-policy.md`.

Always bench test with bulbs or 2 Ω test loads before connecting real e-matches. Arm key in last, out first.
