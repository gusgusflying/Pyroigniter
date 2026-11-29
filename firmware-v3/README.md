# PyroIgniter firmware v3.0: 8-channel BLE firing system

> This is the older Bluetooth-only firmware for a single phone. It doesn't speak the ESP-NOW/LoRa
> protocol, so it can't be used with the PyroLink or the desktop app. New boxes should use
> `firmware-v4` (the wiring is the same).

An ESP32 firing module with:
- **8 channels** (set `NUM_CHANNELS = 16` and add a second 595 for 16), each with its own continuity check
- **Manual firing** of individual channels from the app
- **An on-board show runner.** The app uploads a cue list and the board verifies it, then runs the timing itself. Bluetooth lag can't shift a cue, and losing the link stops the show.

> **v3.0 adds:** multi-box shows, the fuse guard (no more than 4 channels pulse at once) and a countdown whose length the app sets.

## Multi-box setup
Every box runs this same firmware. Before flashing each one, change two lines:
```cpp
const char* DEVICE_NAME = "PyroIgniter-2";   // number at the end = box number in the app
#define BLE_PASSKEY 482913                    // CHANGE THIS — the default is public in this repo
```
The app reads the box number from the end of the name (you can renumber in the app too). Each box runs its own clock. The app starts them together and aborts all of them if any one drops out. Every box needs its own battery, fuse and arm key.

## Fuse guard
With MJG matches (1 Ω) on 12 V and a 2 Ω current-limiting resistor, each channel draws about 3.5 A for its 500 ms pulse. To keep the 10 A battery fuse safe, **no more than 4 channels pulse at the same time**. A 5th channel that comes due waits for the first free slot (≤ 0.5 s) and fires then. Waiting channels go earliest-due first. The app's planner simulates this exactly and shows which cues will be late. Change `MAX_CONCURRENT_FIRE` only if you change the fuse or the resistors.

## Supported boards
The sketch picks its pin map from the board selected in the Arduino IDE:

| Board (Arduino IDE) | Screen | Pin map |
|---|---|---|
| **Heltec WiFi LoRa 32(V3)** | Built-in 0.96" OLED shows live status | *Heltec V3 wiring* below |
| **ESP32 Dev Module** (DevKit V1) | None | *Wiring* below |

### Heltec V3 screen
- **Status page** shows SAFE or ARMED (blinking, with the seconds left), whether the phone is connected, key IN/OUT with the battery voltage, and one box per channel: filled = continuity, X = fired. The bottom line shows the loaded show, or for 8 s after it happens, why the board refused or disarmed (e.g. `Disarmed: heartbeat`).
- **Channel page:** CH1–CH8 as OK / open / FIRED.
- **During a show:** a large T−/T+ clock, cue count and next channel.
- The **PRG button** flips between the status and channel pages. It has no other function and can't arm or fire anything.
- The LoRa radio is not used: its chip-select is held inactive and it never transmits.

### Heltec V3 wiring (replaces the DevKit pin table)
| Heltec V3 pin | Connects to |
|---|---|
| GPIO38 | 74HC595 **SER** (pin 14) |
| GPIO39 | 74HC595 **SRCLK** (pin 11) |
| GPIO40 | 74HC595 **RCLK** (pin 12) |
| GPIO41 | 74HC595 **/OE** (pin 13) **+ 10k pull-UP to 3.3 V** |
| GPIO42 / 47 / 48 | 74HC4067 **S0 / S1 / S2** |
| GND | 74HC4067 **S3** and **EN** |
| GPIO4 | 74HC4067 **SIG** |
| GPIO5 | Key-sense divider midpoint |
| GPIO6 | 1 k → 2N3904 base (buzzer) |
| 3V3 | 74HC595 VCC + /MR, 74HC4067 VCC |
| 5V | From the MP1584 buck (5.0 V) |
| GND | Common ground (single point to the firing ground bus) |

Don't use GPIO 0, 1, 3, 17–21, 26, 35–37, 43–46 for anything else: they're the button, battery sense, OLED, USB, LED, OLED power and boot pins.

## Build & flash
1. Arduino IDE → Boards Manager → **esp32 by Espressif, version 3.3.x**. Don't use 4.0: it replaced the BLE API.
2. Board: **Heltec WiFi LoRa 32(V3)** or **ESP32 Dev Module**. For the Heltec, also install the **U8g2** library (Library Manager).
3. **Change `BLE_PASSKEY`**. `NUM_CHANNELS` defaults to 8; set it to 16 only if you fit the second 595.
4. Upload. Serial Monitor at 115200 shows the same JSON the phone receives.

## Wiring

### Firing side (repeat for every channel *n*)
```
BATTERY + ─[FUSE 5 A]─[ARM KEY]─┬─────────────────────────► every channel's e-match lead A  ("+ rail")
                                │
                       100k ┌───┘ key-sense divider
                            ├────► GPIO35
                        20k │
                            ⏚

E-match n lead B ──┬────────► MOSFET n DRAIN        MOSFET n SOURCE ──► ⏚ (battery −)
                   │
          100k ┌───┘  continuity divider n
               ├────► 74HC4067 input C(n−1)
           20k │
               ⏚

74HC595 output Q ──[100Ω]──┬── MOSFET n GATE
                           └─[10k]── ⏚    (gate pull-down: OFF whenever the 595 is high-Z)
```
Use one fuse per channel too (1–2 A polyfuse or blade fuse) if you can. That way a shorted lead can't brown out the rest of the show.

### Logic side
| ESP32 | Connects to |
|---|---|
| GPIO23 | 74HC595 #1 **SER** (DS) |
| GPIO18 | both 595 **SRCLK** (SH_CP) |
| GPIO19 | both 595 **RCLK** (ST_CP / latch) |
| GPIO21 | both 595 **/OE**, plus a **10k pull-UP to 3.3 V** ← important |
| 3.3 V | both 595 **/MR** and VCC |
| 595 #1 **Q7'** | 595 #2 **SER** (daisy chain; 16-ch only) |
| GPIO25/26/27/32 | 74HC4067 **S0/S1/S2/S3** |
| GPIO34 | 74HC4067 **SIG** (common) |
| GND | 74HC4067 **EN**, and its VCC to 3.3 V |
| GPIO35 | key-sense divider |
| GPIO33 | buzzer (through a transistor if it draws > 20 mA) |
| GPIO2 | status LED (on-board) |

Channel mapping: 595 #1 QA–QH = channels 1–8 (595 #2 QA–QH = channels 9–16 on a 16-channel build). 4067 input C0 = channel 1 … C7 = channel 8; leave C8–C15 unconnected on the 8-channel build.

**Why the /OE pull-up matters:** while the ESP32 boots, resets or crashes, its pins float. The pull-up keeps the 595 outputs high-impedance, and the gate pull-downs hold every MOSFET off. Firmware only drives /OE low during an actual fire pulse. Even then the arm key is still the final interlock.

**Parts:** logic-level MOSFETs that are fully on at 3.3 V (IRLB8721, IRLZ44N, or AO3400 for small loads). 74HC595 ×1 (×2 for 16 channels), 74HC4067 ×1. Power the ESP32 from its own supply or regulator, with a common ground.

**Divider scaling:** 100k / 20k, so 12 V reads as 2.0 V and a full 4S LiPo (16.8 V) as 2.8 V, both within the ADC range. If you use 22k bottoms instead, set `DIVIDER_RATIO = 122.0f / 22.0f`.

**Continuity current:** about 0.1 mA per channel (12 V across 120k), far below any e-match's no-fire current. Check your match datasheet.

## Safety layers
| Layer | Behaviour |
|---|---|
| Arm key | Breaks the + rail. **Insert last, remove first.** |
| /OE pull-up + gate pull-downs | Outputs dead from power-on; enabled only during a pulse. |
| Boot hold-off | ARM refused for 3 s after power-up. |
| BLE pairing | Encrypted, bonded and passkey-authenticated. Unpaired writes are rejected. |
| Session token | ARM returns a random token, and every FIRE and SHOW START must quote it. A wrong token disarms. |
| Pre-arm checks | Phone connected, key in, at least one channel with continuity. |
| Pre-show checks | Show loaded and verified (count + duration), **every** show channel has continuity. |
| Auto-disarm / abort | Triggered by DISARM, SHOW ABORT, disconnect, key out, no PING for 3 s, or 60 s idle in manual mode. A lost link mid-show stops the remaining cues. |
| Pulse limit | 500 ms per channel, then off. |
| Watchdog | A hung loop resets the board; outputs go dead. |
| Fuse guard | At most 4 channels pulse at once; extras queue for a free slot. |
| Indicators | Fast beep while armed. During a countdown: a short beep every 10 s, then every second for the last 10 s. |

## BLE protocol
Nordic UART-style: service `6e400001-…`, RX `6e400002-…` (write), TX `6e400003-…` (notify JSON). MTU 247.

**Commands**
```
ARM | DISARM | PING | STATUS
FIRE <token> <ch>              manual fire (ARMED)
SHOW CLEAR                     (SAFE)
SHOW ADD <ch> <ms>             one cue; each channel once; ms ≤ 3 600 000
SHOW END <count>               verify → show_loaded
SHOW START <token> [cdMs]      (ARMED) countdown (default 5000, 3000–600000 ms) → runs
CD <token> <cdMs> <chMask>     (ARMED) countdown fire: all channels in chMask at T=0
SHOW ABORT
```

**Status (every 500 ms)**
```json
{"t":"status","state":"SAFE|ARMED|COUNTDOWN|SHOW","key":1,"vbat":12.4,"ch":8,"cont":255,
 "loaded":1,"showN":12,"showDur":95000,"showMs":-2300,"next":0,"armLeftMs":0,"q":0,"fw":3}
```
`cont` is a bitmask (bit 0 = channel 1). `showMs` is negative during the countdown. `q` = channels waiting on the fuse guard.

**Events:** `armed{token}`, `fired{ch,q,waitMs}`, `show_loaded{n,durMs,chMask}`, `countdown{cdMs}`, `show_started`, `cue{i,ch,ms,at,q}`, `show_complete`, `show_aborted{reason}`, `disarmed{reason}`, `rejected{reason | missing}`.

## Bench test before live use
Put 2 Ω 10 W resistors (or 12 V bulbs) on a few channels:
1. Key out → ARM rejected `key_off`. Key in → continuity shows only on loaded channels.
2. Power-cycle and reset the board repeatedly with loads attached. **No bulb may ever flicker.**
3. Manual: arm → hold a channel → that bulb only lights for 0.5 s.
4. Upload a short test show → start → confirm each bulb lights at its time (the app shows the drift in ms).
5. During a test show, close the app, pull the key, and walk out of range, one at a time. Each must stop the show.
6. **Fuse guard:** put loads on 6 channels and countdown-fire all 6. Four light together and two light 0.5 s later. The fuse must not blow.
7. **Two boxes:** run a short show across both, then switch one box off mid-countdown. The other must abort too.
