# PyroIgniter FB-8 — custom firing board (v2)

An 8-channel e-match firing board that replaces the DevKit + perfboard build. Everything is on one
158 × 64 mm, 2-layer board that drops straight into the v2 enclosure. The ESP32 GPIO map is identical
to the DevKit build, so **firmware v3.0 runs unchanged** (Arduino IDE board: *ESP32 Dev Module*).

> **Repo note:** only the placement script (`build_board.py`) is in this repo. The routing,
> finishing and fab-export scripts mentioned under *Regenerating* weren't saved with the project,
> so route the board in KiCad (or freerouting) yourself after running `build_board.py`.

## What's on the board

| Block | Parts | Notes |
|---|---|---|
| Battery in | J1 screw terminal, Q1 AO4407A P-FET | Reverse-polarity protection for *everything*, firing path included. A reversed battery would otherwise fire every channel through the MOSFET body diodes once the key is turned. 6–17 V input (the buck's limit), meant for the 12 V SLA. |
| Arm key | J2 screw terminal | VBAT goes out to the panel key and comes back as FIRE_BUS. Key off means no firing voltage reaches the board, whatever the ESP32 does. Key position is read back on GPIO35 through a 100k/20k divider. |
| Logic power | TPS563201 buck (12 V → 5.07 V, 3 A), SS34 OR-ing with USB VBUS, AMS1117-3.3 | Runs from the battery or from USB-C alone (flashing and bench testing with no battery). |
| MCU | ESP32-WROOM-32E-N4 | The antenna overhangs the left edge, with no copper under it on either layer. |
| USB | USB-C (HRO TYPE-C-31-M-12), CH340C, 2× S8050 auto-reset | Plug in and flash. No buttons to hold. |
| Outputs | 74HC595 → 8× AO3400A low-side switches (100 Ω gate, 10k pull-down) | /OE has a 10k pull-**up**, so all outputs stay dead until the firmware drives GPIO21 low. |
| Current limit | 8× 2 Ω 10 W SQP10, mounted upright | About 3–4 A per MJG match from 12 V; the firmware's 4-at-once fuse guard still applies. |
| Continuity | 100k/20k divider per channel → 74HC4051 → GPIO34 | Same scheme and thresholds as the firmware expects. |
| Panel | J4 JST-XH-4: +5V, BUZZER−, LED+, GND | Lid buzzer (S8050 low-side on GPIO33) and lid LED (GPIO2 through 330 Ω). |
| Indicators | Green PWR LED, red STATUS LED (GPIO2) | |

### GPIO map (unchanged from the firmware)

| Function | GPIO | | Function | GPIO |
|---|---|---|---|---|
| SR_DATA | 23 | | MUX S0/S1/S2 | 25 / 26 / 27 |
| SR_CLK | 18 | | MUX_SIG (continuity) | 34 |
| SR_LATCH | 19 | | KEY sense | 35 |
| SR_OE (active low) | 21 | | BUZZER | 33 |
| LED | 2 | | UART0 (USB) | 1 / 3 |

The firmware's `MUX S3 = 32` is not used. The 4051 only needs 3 select lines for 8 channels.

## Layout (top view, back edge = terminals)

```
 ┌───────────────────────────────────────────────────────────────────────────┐  ← back wall of the box
 │ BAT  KEY  CH1   CH2   CH3   CH4   CH5   CH6   CH7   CH8                  │  screw terminals, wires exit the back edge
 │ Q1   R2/3 [FET+divider network under each channel]                       │
 │ ┌ESP32┐   ▮▮    ▮▮    ▮▮    ▮▮    ▮▮    ▮▮    ▮▮    ▮▮   ← 2Ω 10W upright │
 │ ant.  │  ════════════ FIRE BUS (3 mm, bottom layer) ════════════          │
 │ └─────┘  buck  LDO   595   4051   LEDs  auto-reset  CH340      USB-C ▶   │
 │ PANEL                                                                     │
 └───────────────────────────────────────────────────────────────────────────┘  ← faces the battery
```

## Ordering from JLCPCB

Suggested options:

- 2 layers, 1.6 mm, any colour, HASL lead-free.
- **2 oz copper** is recommended. The fire bus and ground return carry up to ~15 A for 500 ms when 4 channels fire together. 1 oz works, but 2 oz gives real margin.
- Assembly: *Economic*, **top side**, 2 or 5 boards.
- Check the **placement preview** before paying. Make sure the pin-1 dots on U1, U2, U3, U4, U5, U6, Q1 and the diode stripes on D1–D3 line up. Fix any part with the rotate button there.
- Extended parts (setup fee each): ESP32-WROOM-32E, TPS563201, AO4407A, 74HC4051, CH340C, USB-C, 4.7 µH inductor. Everything else is a JLC basic part.

## Hand assembly after the boards arrive

1. Solder J1, J2 and J11–J18 (Phoenix MKDS 5.08 mm). Wire entries face the board edge.
2. Solder J4 (JST-XH 4-pin).
3. Stand the eight 2 Ω 10 W resistors upright. The body sits on the round pad marked with the outline, and the top lead bends back down into the second hole (the FIRE BUS side). Then slide the printed **resistor comb** over them.
4. Before connecting the battery:
   - Plug in USB-C and flash the firmware (*ESP32 Dev Module*).
   - Confirm the app connects and shows all channels as open.
5. Battery on, key off:
   - Check FIRE_BUS reads 0 V.
   - Turn the key: FIRE_BUS should equal the battery voltage, and the app should show the key as armed.
6. Test each channel with a 12 V bulb or a 2 Ω test load before any real matches.

## Regenerating

```
python3 build_board.py          # placement, nets, hand-routed power paths → pyroigniter_fb8.kicad_pcb + _parts.json
```

Needs KiCad 7+ (its `pcbnew` Python module). The `_parts.json` it writes is also read by
`../enclosure/pyro_enclosure.py`.

## FB-16 (custom 16-channel board, rev A)

See [fb16/README.md](fb16/README.md): JLCPCB order files, KiCad project and how to order.
