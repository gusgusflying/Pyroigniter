# Prebuilt firmware

Ready-to-flash images for boxes and the PyroLink, so you can try the system without installing
Arduino. They are published on the [Releases page](https://github.com/gusgusflying/Pyroigniter/releases)
as `PyroIgniter-firmware-<version>.zip`.

## ⚠️ These images use the public default keys

Every image in the zip is built with:

- the **default network key** from `PyroNet.h`, which is public;
- the **default Bluetooth passkey 482913**, which is also public.

Anyone who has this repo and a radio in range can talk to a board running these images. Use them for
bench tests with bulbs or 2 Ω test loads only.

**Before connecting real e-matches**, re-flash every box and the PyroLink with your own key:

1. In the desktop app, open Settings → Firmware updates → Network settings.
2. Set your own key.
3. Re-flash every board from Settings → Firmware updates.

The desktop app warns while the default key is in use.

## Files

| File | Board | What |
|---|---|---|
| `PyroIgniter-box<N>-heltec_v3-v4.7.0.bin` | Heltec WiFi LoRa 32 V3 | Box number N (1–4) |
| `PyroIgniter-box<N>-devkit-v4.7.0.bin` | ESP32 DevKit (ESP32-WROOM-32, 4 MB) | Box number N (1–4) |
| `PyroLink-heltec_v3-v1.5.0.bin` | Heltec WiFi LoRa 32 V3 | PyroLink USB master |
| `PyroLink-devkit-v1.5.0.bin` | ESP32 DevKit | PyroLink USB master (no LoRa) |

- All boxes are 8 channels.
- Box numbers above 4, other channel counts or a different passkey: build from the desktop app (Settings → Firmware updates).
- Each image is a full flash image (bootloader, partitions, app), written at `0x0`.

## Flashing

You need Python 3 and esptool:

```
python3 -m pip install --user esptool
```

**Linux / macOS**

```
./flash.sh PyroIgniter-box1-heltec_v3-v4.7.0.bin            # first USB serial port
./flash.sh PyroIgniter-box1-heltec_v3-v4.7.0.bin /dev/ttyUSB0
```

On Linux, your user must be in the `dialout` group (`sudo usermod -aG dialout $USER`, then log out and in).

**Windows**

```
powershell -ExecutionPolicy Bypass -File flash.ps1 PyroIgniter-box1-heltec_v3-v4.7.0.bin COM3
```

The script erases the board, writes the image and restarts it. The board is picked from the file name
(`heltec_v3` = ESP32-S3, `devkit` = ESP32). If the upload doesn't start, hold BOOT/PRG while pressing RST,
then run it again.

Erasing also clears the box's saved show and Bluetooth pairings. Forget the box in the phone's Bluetooth
settings, then pair again with the passkey.

## After the first flash

Boxes on 4.7+ update over the radio through the PyroLink, from the desktop app (Settings → Firmware updates).

## Checking a download

`SHA256SUMS` in the zip lists each image's SHA-256:

```
sha256sum -c SHA256SUMS
```
