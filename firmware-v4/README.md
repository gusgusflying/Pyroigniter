# PyroIgniter box firmware v4.7: Bluetooth + 2.4 GHz (+ LoRa backup)

> **v4.7 adds:** firmware updates over the radio through the PyroLink (see *Updates over the radio* below). Prebuilt images: [Releases](https://github.com/gusgusflying/Pyroigniter/releases).
>
> **v4.6.1:** phone stays connected while a PyroLink is running.
>

> **v4.6 adds:** a new screen (Heltec boxes). There's a start-up animation, then the screen shows:
> - a status-icon bar, with the battery always at the top right;
> - a big state word;
> - channels only while the box is armed or a channel has been picked in an app;
> - a cleaner countdown/show page.
>
> **v4.5 adds:** Bluetooth clock sync for the phone app's **advanced mode** (music-synced shows and timing checks without a PyroLink).
>
> **v4.4 adds:** a **show mailbox**. The desktop app can leave one show in the box over USB, and the phone app picks it up over Bluetooth, so the phone + one box setup can use desktop-planned shows with no PyroLink and no network.
>
> **v4.3 adds:** a firing-battery readout on the OLED and in both apps (volts and charge %, LOW BAT warning), and it reads with the arm key out if you fit the two-resistor sense divider below.

> **v4.2 adds:** a post-fire continuity check on every real pulse, an `info` line (box number, board, release, LoRa support) for the desktop app and its firmware updater, and `PyroConfig.h` support so the desktop app can build and flash boxes itself.

The v3 box with a second radio link. The hardware and wiring are **unchanged from v3**: same pins, same boards, see `firmware-v3/README.md`.

| Link | Who uses it | How |
|---|---|---|
| Bluetooth LE | **Phone app (unchanged)** | Exactly like v3: passkey pairing, the same commands |
| 2.4 GHz ESP-NOW | **Desktop app** | Through a **PyroLink** USB radio (`firmware-link/`) |

Both links carry the **same v3 text protocol**, so the phone and desktop see the same box.

## The screen (v4.6, Heltec boxes)
- **Start-up:** a shell climbs and bursts, then "PyroIgniter" with the box number, firmware and radios. It takes about 2.4 s. The box is safe and refuses to arm the whole time anyway (3 s boot hold-off).
- **Top line:** status icons on the left, each shown only while it's true:
  - phone connected;
  - PyroLink signal bars, or the LoRa antenna when it's on the LoRa backup;
  - arm key in;
  - show loaded;
  - clock in sync (countdown/show);
  - no-match test mode;
  - ⚠ for a low battery or a fired channel that kept continuity.

  The **battery** is always top right: icon, volts and %.
- **Middle:** a big state word:
  - **SAFE**, with "Key OUT" or "Key IN · 7/8 connected" under it;
  - **CHECK CH3** during the key-on check;
  - **ARMED**, blinking, with who armed it and the auto-disarm countdown.
- **Channels** appear only when they matter:
  - **armed:** all channels (filled = continuity, X = fired), with the ones picked in an app bracketed;
  - **safe:** only the channels picked in an app (single-channel or countdown-fire selection, or the desktop's firing overlay);
  - **countdown/show:** a big T-/T+ clock, the show's channels (X = fired, bracket = next), and "Cue 3/12 · sync +2 ms".
- **Bottom:** box number and the loaded show, or the latest message for 8 s.
- **PRG button:** every channel in words (OK / open / FIRED / FIRED?); press again to go back.
- **Forget paired phones:** while SAFE, hold PRG (Heltec) or BOOT (DevKit) for 5 s. The screen says
  "Forget phones: pair again". Also forget the box in the phone's Bluetooth settings, then pair again with the passkey.

### Phone + PyroLink at the same time (4.6.1)

A box shares one 2.4 GHz radio between Bluetooth (phone) and ESP-NOW (PyroLink). Before 4.6.1 the box
forced Wi-Fi power save off, which Espressif's coexistence scheduler doesn't support with Bluetooth on: with a
PyroLink running, the phone kept dropping and asking to pair again. 4.6.1 uses Wi-Fi modem sleep on the boxes
(no added ESP-NOW delay, since the boxes never join an access point), gives Bluetooth first call on the radio
while a phone is connecting or pairing, and no longer deletes a pairing after a failed attempt (a radio timeout
isn't a wrong key). The PyroLink itself has no Bluetooth and keeps power save off.
- **`SEL <mask>`** (new command, any link) tells the box which channels are picked. It's for the screen only and can never fire anything. It clears on disarm, on the phone disconnecting, or after 2 minutes without a refresh.
- **Preview without hardware:** `scripts/oled/build.sh` (repo) renders the real display code to PNGs on a PC.

## Updates over the radio (v4.7)

The desktop app (2.5+) builds a box's firmware and the PyroLink (1.5+) sends it over ESP-NOW: no USB cable.
It takes about 1–3 minutes per box. LoRa can't carry it.

- **When:** only while the box is SAFE, with the arm key OUT, no channel check or test mode running.
  The box refuses ARM, shows, test mode and everything else that could make it live while bytes come in,
  and stops the update if the key goes in, it leaves SAFE, or no data arrives for 20 s.
- **What it checks before switching:**
  - the whole image's SHA-256 (sent by the desktop at the start);
  - the image carries *this* box's identity marker (box number and board), so one box's firmware can't land on another;
  - Espressif's own image check (chip type, layout, checksum).
  If any check fails, it keeps running its old firmware.
- **After switching:** the box restarts on the new firmware, which must link back to the PyroLink (or a paired phone)
  within 2 minutes. Until then it won't arm. If it can't, or it crashes first, the box goes back to its previous
  firmware by itself (bootloader rollback).
- **Frames:** `PN_OTA` (BEGIN size+SHA, DATA offset+200 bytes, END, ABORT) / `PN_OTA_ACK` (status, bytes written),
  on the same HMAC-authenticated session as everything else. The box only takes bytes in order and always reports how
  far it got, so the PyroLink resends exactly what was lost.
- **Info line:** `"ota":1` when the box has a second firmware slot.
- **USB flashing always still works** and is the recovery path.
- `scripts/ota/build.sh <firmware.bin>` runs the box's receiver and the PyroLink's relay on a computer through a fake radio
  that drops frames (clean, 5 % and 20 % loss, wrong box, bad checksum, key in, armed, key in mid-update).

## Phone advanced mode: Bluetooth clock sync (v4.5)
This is what the PyroLink's clock beacons do, done by the phone over Bluetooth:
- **`PROBE <n>`** → `{"t":"pk","n":n,"c":<show clock in µs when the command arrived>,"r":1 if counting/running,"p":<µs inside the box>}`.
  - The arrival time is stamped in the Bluetooth callback, before the command waits in the queue.
  - The phone measures the round trip, keeps only quick ones, and works out the offset from its show clock.
- **`NUDGE <ms>`** (only from the phone that armed the box, only in a countdown or show, at most ±10 s) is applied like a beacon:
  - during the countdown the box snaps to it;
  - during the show it slews a quarter of the error, rounded, at least 1 ms and at most 20 ms per correction.

  The PyroLink beacons now use the same rounding.
- If corrections stop, the box keeps running on its own crystal. Losing the Bluetooth link still stops the show.
- Over Bluetooth, expect a few ms to ±10 ms between boxes. Over the PyroLink it's about 1 ms.

## Show mailbox: desktop → box → phone (v4.4)
For the phone + box setup with no PyroLink. The desktop app writes a show into the box over USB, and the phone downloads it over Bluetooth the next time it connects. No internet, Wi-Fi network or PyroLink is involved.

1. Desktop: open the show → **Send to phone** → plug the box in by USB → **Send**.
2. Phone: connect to that box. The app says "New show from the desktop" → **Import**. The box clears its copy afterwards.

- **What the box stores:** one show (gzip'd JSON, up to 60 KB) in the flash data partition that every partition scheme has. It survives power-off and firmware updates. Sending again replaces it.
- **Safety:**
  - It's plain data. The box only takes a show over USB while it's **SAFE**, and the phone can only read or clear it while the box is SAFE.
  - The USB port accepts **only** the STASH commands below. Nothing on USB can arm or fire.
  - Before keeping a show, the box re-reads it from flash and checks its CRC-32. The phone checks the CRC again and asks before replacing a show with the same name.
- **USB protocol** (115200 baud, one line each way):
  - `STASH INFO`
  - `STASH BEGIN <len> <crc32> <name>`
  - `STASH DATA <offset> <base64>`: up to 192 bytes per line, each one acknowledged.
  - `STASH END`
  - `STASH CLEAR`

  Answers are `{"t":"stash",...}`.
- **Bluetooth protocol (phone):**
  - `STASH INFO` → event `stash {has,len,crc,name}`. The box also sends this when a new show arrives while the phone is connected.
  - `STASH GET <offset>` → event `stash_data {off,d}`, with 96 bytes per chunk, base64.
  - `STASH CLEAR`.
- **Tested:** the mailbox code, cut straight out of this sketch, runs on a PC in `scripts/stash/` (repo). The desktop and phone code are tested against it.

## Key-on channel check
- **Nothing measured with the key out.** No mux switching and no sense readings happen while the arm key is out.
- **Each channel checked in turn.** About 0.4 s after the key goes in, the box checks every channel one at a time, about 0.8 s apart:
  - **Continuity:** a short chirp (80 ms).
  - **Open channel:** a long error tone (500 ms).
- **The OLED shows each result** ("Check CH3 OK" / "CH4 OPEN") and then a summary ("6 of 8 OK"). The app gets the result as `cont_check`.
- **Arming waits.** ARM and test mode are refused with `checking` until the sequence finishes.
- **It repeats every time the key goes back in.**
- **Passive piezo?** With a passive piezo instead of an active buzzer, set `BUZZER_IS_PASSIVE = true`. The chirp and the error tone then also get different pitches (2.7 kHz / 400 Hz).

## No-match test mode
`TESTMODE 1` (desktop only) puts the box into a mode for energizing outputs with **nothing connected**:
- **Refused unless everything reads open.** The box refuses (`match_detected`, with the mask) unless the key is in and **every** channel reads open.
- **Arming is reversed.** ARM needs every channel open instead of at least one with continuity.
- **Re-checked before every pulse.** Every FIRE and every show cue re-scans all channels just before the pulse.
- **Any continuity stops everything.** Continuity on any channel, armed or not, means disarm + `match_detected` + test mode off + a long tone.
- **It ends on its own.** `TESTMODE 0`, key out, reboot, or 15 min unused.
- **Status fields.** `"tm":1` while in test mode, `"ck":1` while the key-on check runs.

## Battery readout (v4.3)
**On the OLED:** the status page shows a battery icon, volts and % next to the key state, e.g. `Key OUT  [|||] 12.6V 92%`. Below 20 % the icon blinks and the header flashes **LOW BAT**.

**In the apps:** the same reading appears on each box card (desktop and phone), the desktop Player's box list, and as a one-time "battery low" warning.

**Where the reading comes from:**
- **With the sense divider (recommended):** the battery is read all the time, key in or out.
  - Wire 100 kΩ from the battery + (*before* the arm key: the BAT_IN/VBAT side, after the fuse) to the sense pin, and 20 kΩ from the sense pin to GND. That's the same values as the key-sense divider.
  - Sense pin: **GPIO7** on the Heltec V3, **GPIO36 (VP)** on the DevKit. On the FB-8 PCB, solder the two resistors from the VBAT side of Q1 to the GPIO36 pad (fly-wire). The next PCB revision should add them.
  - A 15 V max input gives 2.5 V at the pin, which is safe.
- **Without it:** the box falls back to the key-sense voltage, so the battery only reads while the key is in. Otherwise it shows `BAT --`.
- The box tells the apps which way it's reading (`"bs"` in the info line).

**Battery type:** set `BATTERY_TYPE` near the top of the sketch: `SLA_12V` (default), `LIFEPO4_4S` or `LIPO_3S`. The % comes from that chemistry's resting-voltage curve.
- **It's only a guide under load:** readings taken during a pulse are skipped and the value is smoothed.
- **12 V SLA:** 12.7 V ≈ 100 %, 12.1 V ≈ 50 %, 11.7 V ≈ 20 % (LOW). Below about 11.5 V, recharge before a show.

**Protocol:**
- Status: `"bat"` is volts, or -1 when it can't be read.
- Info line: `"bp"` is the %, `"bt"` the battery type, `"bs"` whether the sense divider is fitted.
- LoRa reply: `bat_cV`, `batPct`. PyroLink 1.3 accepts the shorter replies from 4.1 / 4.2 boxes.

## Post-fire continuity check (v4.2)
After every **real** pulse (not in no-match test mode) the box watches that channel:
- **When:** from 0.25 s after the 0.5 s pulse ends, on every 100 ms continuity scan, for up to 1.5 s.
- **`open`:** two open readings in a row. The bridgewire burned through, so the match fired (**confirmed**).
- **`closed`:** still continuity at the end of the window.
- **`unknown`:** the key came out, so there was no sense voltage.
- **Reporting:** the result goes out as `{"evt":"fire_check","ch":n,"res":"open|closed|unknown"}`. It's repeated as masks in the `info` line (`pfo`/`pfs`) and in the LoRa reply, so a lost event is recovered. The OLED channel page shows `FIRED?` for a channel that stayed closed.
- **The box only reports.** MJG matches (and e-matches in general) are designed to be fired in series, and many stay closed after a good ignition. Firing-system users regularly see fired cues still showing continuity. A dud usually stays closed too, so "closed" can't tell a good shot from a bad one. The desktop decides what "closed" means: a warning by default, or a FAIL with the strict rule on.
- **Strict rule:** the desktop sends `SHOW ABORT FIRECHK` to the box that failed. The box disarms with reason `fire_check` and the other boxes keep running.

## Info line, board type and LoRa support (v4.2)
Every 3 s (and at boot) the box sends, on every link and on USB serial:
```json
{"t":"info","dev":"box","box":3,"hw":"heltec_v3","ver":"4.2.0","fw":4,"ch":8,"lora":1,"pfo":0,"pfs":0}
```
- **`lora`** is 1 only on a Heltec V3 whose LoRa radio started. DevKit boxes send 0, and the PyroLink then **never** moves that box to LoRa.
- **`ver`** is what the desktop's firmware updater compares against the firmware it carries. Boxes older than 4.2 send no info line, so the app reports them as "older than 4.2".
- It's a separate line because status must stay inside one 227-byte ESP-NOW frame.

## One controller at a time
Whichever link **ARMs** the box owns it until it's SAFE again:
- The other link can still make it safe: **DISARM** and **SHOW ABORT** always work.
- Anything else from the other link is refused with `other_controller`. The desktop shows "being controlled from the phone".
- Only the owner's PINGs count as the heartbeat, and losing the owner's link disarms the box.

## Music sync (desktop shows)
The PyroLink beacons a master show clock 20× a second, and that clock follows the music on the PC.
- **Countdown:** the box snaps to the master clock.
- **Show:** it slews toward it, at most 20 ms per beacon, so cues never jump.
- **Timing check:** every status carries `"sy"`, the box's last error in ms. The OLED shows it too (`sync +3ms`).
- **If beacons stop:** the box keeps running on its own crystal (`OWN CLOCK` on the OLED).
- **If the whole 2.4 GHz link is silent for 1.5 s:** a desktop-run show stops, just like a lost Bluetooth link in v3.

Phone-run shows behave exactly like v3: the box runs on its own clock and ignores beacons.

## LoRa backup (Heltec boxes)
A Heltec box always listens on 915 MHz LoRa and only transmits to answer the PyroLink. That happens when the desktop's LoRa backup takes over this box because its ESP-NOW dropped or went weak, or as a quick check every 2 s in Auto mode.
- **Same commands and safety rules.** LoRa requests carry the same v3 commands under the same rules. LoRa counts as the same desktop controller, so ownership doesn't change when the radio does.
- **Heartbeat and timing.** Each request is also the heartbeat and a clock beacon, corrected for its time on air.
- **Replay protection.** Every request must be signed with a one-time number the box handed out in its last answer, so old requests can't be replayed.
- **When a desktop-armed box disarms.** It stays armed while **either** radio hears the PyroLink, and disarms when both have been silent (ESP-NOW 1.5 s and LoRa 3.5 s).
- **Antenna first.** Attach the 915 MHz antenna before the backup is turned on.
- **DevKit boxes** have no LoRa and stay on ESP-NOW.

## Before flashing each box
**Easiest:** use the desktop app (Fire panel → Firmware). It writes `PyroConfig.h` with the box number, passkey, channel count, network key and Wi-Fi channel, then compiles and uploads. From the Arduino IDE, edit these instead:
```cpp
constexpr uint8_t  BOX_NUMBER  = 2;        // 1, 2, 3 …: Bluetooth name becomes "PyroIgniter-2"
constexpr uint32_t BLE_PASSKEY = 482913;   // change it
```
In `PyroNet.h`, set `PN_KEY` and `PN_WIFI_CHANNEL`. They must be identical on every box and on the PyroLink.

**Build:** esp32 core **3.3.x** (not 4.x).
- **Heltec WiFi LoRa 32(V3):** needs the U8g2 and RadioLib libraries; fits as-is (36 % of flash).
- **ESP32 Dev Module:** Tools → Partition Scheme → **"Minimal SPIFFS (1.9MB APP with OTA/128KB SPIFFS)"** (4.7+; it fits at 86 %). This two-slot layout is what lets the box take updates over the radio. Boxes flashed with the old "Huge APP" layout still run 4.7, but need one USB update with the new layout before radio updates work (the desktop app uses it from 2.5.0; the show stored in the box is cleared once by the change).

## Status JSON additions (v3 apps ignore them)
`"fw":4`, `"sy"`: last sync error in ms, `"own"`: 0 none / 1 phone / 2 desktop. `show_loaded` adds `"crc"`, a CRC-32 of the sorted `ch@ms;` list, which the desktop checks against its own plan. New events: `fire_check` (above). New line type: `info` (above).

## Bench test (add to the v3 list)
1. Key in: listen for one chirp per connected channel and a long tone per open one; arming is refused until it finishes.
1. Phone arms the box, then the desktop tries to arm it → refused (`other_controller`). Desktop DISARM → the box goes SAFE.
2. Desktop dry show with bulbs on 2 boxes plus music. Watch the Player's timing check: `sync` should sit within a few ms.
3. During a desktop show, unplug the PyroLink's USB → every box stops within 3 s.
4. During a desktop show, power off the PyroLink → every box stops within 1.5 s.
5. Press the PyroLink's PRG/BOOT button mid-countdown → every box aborts.
8. **No-match test:** with nothing connected, put a **100k resistor across the channel's terminals** and clip the meter (DC volts) across that resistor. Start test mode. The box still reads the channel as open: anything above about 30k does. Hold-fire the channel. The meter shows about 5.5 V idle, jumping to battery voltage (~12 V) for 0.5 s. A meter alone without the resistor reads ~battery voltage all the time, because the sense divider holds the B terminal near ground. **Never use ohms or continuity mode on a live channel.** Then clip a 10 Ω–1 kΩ resistor onto any channel: the box must immediately disarm and leave test mode.
9. **Post-fire check:** fire a real match (or a 1 A fast-blow fuse as a stand-in) on one channel. The log shows "continuity lost: confirmed", or "still shows continuity" if it stayed closed. With a plain resistor on a channel the result must be `closed`.
