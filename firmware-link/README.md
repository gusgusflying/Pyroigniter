# PyroLink v1.5: USB radio for the desktop app

> **v1.5 adds:** relays box firmware updates over ESP-NOW (`OTA <box> BEGIN/DATA/END/ABORT`). Prebuilt images: [Releases](https://github.com/gusgusflying/Pyroigniter/releases).
>

> **v1.4 adds:** a new screen (Heltec). There's a start-up animation (burst, then "PyroLink", firmware, Wi-Fi channel and "PRG = ABORT ALL"). Then:
> - **Status line:** icons for PC connected, LoRa (steady = LoRa only, blinking = auto backup) and show clock running, with the box count and Wi-Fi channel on the right.
> - **Middle:** a big READY / NO PC, or the show clock during a run.
> - **Boxes:** each one with signal bars, or the LoRa antenna and RSSI.
>
> **v1.3 adds:** relays the boxes' battery reading over LoRa (box 4.3), and still accepts the shorter LoRa replies from older boxes.

> **v1.2 adds:** per-box LoRa capability (a box that reports no LoRa radio is never moved to LoRa or polled on it), relaying of the boxes' post-fire check over LoRa, its own release/board in the link report for the firmware updater, and `PyroConfig.h` support.

The PyroLink is an ESP32 with **no firing hardware**. It plugs into the PC by USB. The desktop PyroIgniter app talks to it over the serial port, and it talks to every **v4 box** over 2.4 GHz (ESP-NOW). A spare **Heltec WiFi LoRa 32 V3** is ideal because its screen shows the link, the boxes and the show clock. Any ESP32 DevKit works too.

```
 PC (PyroIgniter desktop) ──USB──► PyroLink ESP32 ──2.4 GHz ESP-NOW──► Box 1, Box 2, … (firmware v4)
 Phone (PyroIgniter app)  ──────────────Bluetooth───────────────────► same boxes (unchanged)
```

## What it does
- **Relays cues and commands.** The app's v3 commands (`SHOW ADD`, `ARM`, `SHOW START`, `FIRE`…) go to each box, acknowledged and retried. Box status and events come back to the app.
- **Runs the master show clock.** During a show the app sends the music position as `CLK <ms>` 20× a second. The PyroLink slews its own clock toward it (≤ 20 ms per step, so a glitch can't yank the show) and beacons it to every box 20× a second.
- **Timing check, both ways.** Each box snaps to the beacon during the countdown, slews toward it during the show, and reports its last error (`"sy"`, ms) in every status. The app shows that per box and compares each box's own show clock with the master.
- **Heartbeat.** The app PINGs every 500 ms and the PyroLink forwards a PING to every box each second. If the app closes, hangs or the USB cable comes out, the PyroLink sends `LOST` within 3 s and every box the desktop armed disarms (a running show stops).
- **Hardware ABORT.** The **PRG** button (Heltec) or **BOOT** button (DevKit) sends SHOW ABORT + DISARM to every box, whatever the PC is doing.

## LoRa backup (Heltec V3)
The Heltec's screw-on antenna is for its 915 MHz LoRa radio; ESP-NOW uses the small built-in 2.4 GHz antenna. With the desktop's **LoRa backup** set to **Auto**:
- Every box uses ESP-NOW while it can.
- A box whose ESP-NOW goes quiet (> 0.6 s) or weak (average below −88 dBm) moves to LoRa on its own. The app warns you.
- It moves back after 5 s of strong ESP-NOW (≥ −80 dBm).
- **LoRa only** puts every box on LoRa.

**How it works on LoRa:** the PyroLink polls the LoRa boxes in turn. Each request carries the master clock, the heartbeat and at most one command. Each box answers with a compact status, which the PyroLink turns back into the usual v3 JSON for the app. Commands keep one sequence number across both radios, so nothing runs twice. In Auto mode the PyroLink also checks every ESP-NOW box on LoRa every 2 s, so a switch is instant. It looks for boxes only reachable on LoRa every 3 s.

**Radio settings** (in `PyroNet.h`, the same on every board):
- 915 MHz, 500 kHz bandwidth, SF8, 20 dBm.
- SF9 or SF10 gives more range but is slower.
- Nothing is transmitted on LoRa until the app turns the backup on.
- **Every board needs its 915 MHz antenna attached before you turn it on.**

**Box support:** only Heltec boxes have LoRa. Every v4.2 box says so in its `info` line (`"lora":1|0`), and the PyroLink keeps it per box (`"lc"` in the link report: 1 yes, 0 no, -1 not reported yet). A box with `lc 0` (DevKit, or a Heltec whose LoRa radio didn't start) is never moved to LoRa, never polled on LoRa, and simply drops out if ESP-NOW is lost. The desktop app only shows the LoRa options when the PyroLink itself has a working LoRa radio, and lists which boxes are covered.

## Flash it
**Easiest:** desktop app → Fire panel → **Firmware**: plug the PyroLink in, click Update. The app builds in the network key and Wi-Fi channel from its Network settings. By hand:
1. Arduino IDE → Boards Manager → **esp32 by Espressif 3.3.x** (tested on 3.3.13).
2. Board: **Heltec WiFi LoRa 32(V3)** (also install the **U8g2** and **RadioLib** libraries from the Library Manager) or **ESP32 Dev Module** (ESP-NOW only).
3. In `PyroNet.h` set **`PN_KEY`** (32 random bytes) and **`PN_WIFI_CHANNEL`**. Both must match every box exactly.
4. Upload. Leave it plugged into the PC.

On Linux your user needs serial access, once: `sudo usermod -aG dialout $USER`, then log out and back in.

## Range tips
ESP-NOW reaches roughly 100–200 m line-of-sight with the boards' built-in antennas. Lift the PyroLink up (a window, a pole on a USB extension) and keep the boxes' antennas clear of metal and the ground. Set `PN_LONG_RANGE = true` in `PyroNet.h` on **every** board for Espressif's long-range mode if you need more reach. Pick a Wi-Fi channel that's quiet at your site.

## Serial protocol (460800 baud, lines)
| PC → PyroLink | |
|---|---|
| `PING` | heartbeat, every 500 ms |
| `INFO` | link report right away |
| `@<box>:<id> <command>` | relay one v3 command; answered by `{"t":"ack","id":<id>,"ok":1\|0}` |
| `CLK <ms>` / `CLK STOP` | master clock target (board ms, negative in the countdown) / stop |
| `ABORT` | SHOW ABORT + DISARM to every box |
| `LORA OFF` / `LORA AUTO` / `LORA ON` | LoRa backup mode |
| `OTA <box> BEGIN <size> <sha256 hex>` | start a firmware update over the radio (1.5+, box 4.7+) |
| `OTA <box> DATA <offset> <base64>` | up to 800 bytes; relayed as 200-byte ESP-NOW frames, resent until the box has them |
| `OTA <box> END` / `OTA <box> ABORT` | box checks the image and restarts / cancel |

| PyroLink → PC | |
|---|---|
| `@<box> {json}` | anything a box sent (v3 status/events) |
| `{"t":"link","fw":1,"wch":6,"run":0,"ms":0,"host":1,"lora":"auto","lok":1,"boxes":[{"b":1,"via":"espnow","rssi":-48,"nr":-48,"lr":-92,"ls":7,"age":40,"fw":4,"ch":8,"q":0}]}` | every 250 ms |
| `{"t":"evt","evt":"box_join\|box_lost\|box_conflict\|abort_button\|link_boot\|lora_mode","b":n}` | |
| `{"t":"ota","b":n,"op":"begin\|data\|end\|abort","st":0,"next":bytes}` | answer to each OTA line: `st` 0 ok, 1–9 the box's codes (`PN_OTA_*` in PyroNet.h), 20 box not on ESP-NOW, 21 no answer, 22 another update running, 23 bad request; `next` = bytes the box has written |
| `{"t":"evt","evt":"path","b":n,"via":"lora\|espnow","why":"weak\|lost\|unreachable\|recovered\|mode"}` | a box changed radio |

## Radio security
Frames aren't encrypted, but every one is **authenticated** with HMAC-SHA256 (`PN_KEY`). Each is bound to the receiver's random per-session nonce and carries a counter that must keep increasing. A board without your key can't send commands, and a recording of an old show can't be replayed. Treat `PN_KEY` like a password and change it from the default.
