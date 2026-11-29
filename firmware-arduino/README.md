# PyroIgniter firmware v3.0-avr: Arduino Uno / Nano + HM-10

The Arduino fork of the 8-channel firmware. It uses the **same firing board** as the ESP32 build (74HC595, 74HC4067, MOSFETs, 100k/20k dividers) and the **same phone app**. Only the logic board changes. The app detects the board type when it connects, and you can mix ESP32 and Arduino boxes in one Bluetooth show.

> This is the older Bluetooth-only line. It doesn't speak the ESP-NOW/LoRa protocol, so it can't be used with the PyroLink or the desktop app. New boxes should use `firmware-v4`.

v3.0 adds the fuse guard (max 4 channels pulsing at once), a countdown length set from the app, and countdown fire. For more than one box, end each name in its number: `PyroIgniter1`, `PyroIgniter2` …

## What's different from the ESP32 version
| | ESP32 | Arduino + HM-10 |
|---|---|---|
| Bluetooth | Built in | HM-10 module on D0/D1 |
| Logic level | 3.3 V | 5 V (stronger MOSFET gate drive) |
| Pairing | ESP32 passkey | HM-10 PIN (`AT+TYPE3`), set by the firmware |
| Status updates | Every 0.5 s | Every 1 s (slower link) |
| Name in the app | `PyroIgniter-1` | `PyroIgniter1` (HM-10 names are max 12 characters) |

The safety rules are the same: arm key, /OE pull-up, gate pull-downs, session token, continuity checks, heartbeat, auto-disarm, 500 ms pulses, the 4-channel fuse guard and a watchdog.

## Parts (in addition to the firing board)
- Arduino **Uno** or **Nano** (ATmega328P). Nano: one with the new (Optiboot) bootloader, see below.
- **HM-10** BLE module, a genuine HM-10 or another CC2541 with HM firmware. Many cheap "HM-10" clones (BT05, MLT-BT05, JDY-08) **don't support PIN pairing**; don't use those for a firing system. A genuine module answers `AT+VERR?` with `HMSoft V7xx`.
- 1 kΩ + 2 kΩ resistors (level divider for the HM-10's RX pin). The 2 kΩ can be two 1 kΩ in series.
- A 2-pin jumper or switch to disconnect the HM-10 from D0/D1 while uploading.

## Wiring
| Arduino | Connects to |
|---|---|
| D11 | 74HC595 **SER** (pin 14) |
| D12 | 74HC595 **SRCLK** (pin 11) |
| D10 | 74HC595 **RCLK** (pin 12) |
| D9 | 74HC595 **/OE** (pin 13) **+ 10k pull-UP to 5 V** |
| 5 V | 74HC595 VCC (16) and /MR (10); 74HC4067 VCC; HM-10 VCC (check that your breakout takes 5 V; most do) |
| D5 / D6 / D7 / D8 | 74HC4067 **S0 / S1 / S2 / S3** (S3 held low on 8 channels) |
| A0 | 74HC4067 **SIG** |
| A1 | Key-sense divider midpoint (100k / 20k from the + rail after the key) |
| A2 | 1 k → 2N3904 base (buzzer driver) |
| A5 | **Leave unconnected** (random-number seed) |
| D4 | HM-10 **STATE**, plus a **10k pull-down** to GND (so a loose wire reads as disconnected) |
| D0 (RX) | HM-10 **TXD** |
| D1 (TX) | **1 kΩ** → HM-10 **RXD**, with **2 kΩ** from HM-10 RXD to GND (5 V → 3.3 V) |
| GND | Common ground with the firing board's ground bus (single point) |

The 4067 inputs C0–C7, the gate lines from the 595 (QA–QH = channels 1–8) and everything on the firing board are wired exactly as in the ESP32 README (`firmware-v3/README.md`).

**Power:** feed the Arduino's **5V pin** from the MP1584 buck set to 5.0 V. Or feed **VIN** with 7–12 V from the battery before the key, but a 12 V SLA is near the top of the onboard regulator's comfort range. Measure the 5 V pin and put the value in `VREF_MV` (e.g. `4960.0f`); the battery and continuity readings are scaled from it.

## Flashing
1. Arduino IDE → board **Arduino Uno** or **Arduino Nano** (processor ATmega328P).
2. Set `BLE_PASSKEY` (exactly 6 digits). **Don't keep the default `482913`; it's public in this repo.**
3. **Disconnect the HM-10's TX/RX** (the jumper), upload, then reconnect.
4. Power-cycle with the phone *not* connected. On boot, the firmware sets the module's name, PIN, pairing mode and STATE-pin behaviour, then resets it. This happens on every boot while nothing is connected, so it's safe to repeat.

**Nano bootloader:** the firmware uses the hardware watchdog. Nanos with the old bootloader can get stuck rebooting after a watchdog reset. If yours does, burn the bootloader for "ATmega328P" (Optiboot) using an Uno as ISP, or use an Uno.

## First connection
1. In the app: **Boxes** tab → **Scan**.
2. Tap `PyroIgniter1` (or `HMSoft` if the module hasn't been configured yet; power-cycle the board and rescan).
3. Android asks for a PIN: enter `BLE_PASSKEY`.
4. The status card should show SAFE, key OUT, 0/8 continuity, and update about once a second.

## Bench test
Same as the ESP32 build: 2 Ω 10 W resistors in place of matches, the glitch test (power-cycle and reset with loads attached, nothing may flicker), then a test show. Also check:
- Turn off the phone's Bluetooth while armed → the board disarms within about 1 s (STATE pin) and at most 3 s (heartbeat).
- Close the app while armed → it disarms within 3 s.
