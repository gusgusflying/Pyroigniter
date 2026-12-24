# PyroIgniter FB-16, rev A: order package

A 16-channel LoRa firing board, 160 × 100 mm, 4 layers. It's designed to arrive from JLCPCB fully assembled, apart from the Heltec V3, which plugs into the two sockets.

## Files

Order files are in `order/`, the KiCad 7 board in `kicad/` (`fb16.kicad_pcb`, with the footprint library beside it), and the Python scripts that generated the board in `tools/` (`design.py` is the netlist: every part, its LCSC number and every pin's net). The STEP model is attached to the GitHub release (too big for the repo).

| File | What it is |
|---|---|
| `FB16-gerbers.zip` | Board fabrication files (upload this first) |
| `FB16-BOM.csv` | Parts list with JLC/LCSC part numbers |
| `FB16-CPL.csv` | Pick-and-place positions |
| `FB16-schematic.pdf` | Schematic, one page per block; same-named net labels are connected |
| `FB16-drill-template.pdf` | 1:1 print of the outline, the six M3 holes and every edge connector, for the enclosure |
| `FB16-step.zip` | 3D model (STEP) of the assembled board, for your enclosure CAD |
| `FB16-render.png` | Top view of the assembled board |
| `FB16-kicad.zip` | KiCad 7 project (`fb16.kicad_pcb`) and the scripts that generated it |

## Ordering at JLCPCB

1. Go to jlcpcb.com, click **Order now**, and upload `FB16-gerbers.zip`.
2. Set these options:
   - Layers **4**, thickness **1.6 mm**, quantity **5**.
   - Surface finish **ENIG** (flat pads for the fine-pitch parts).
   - Outer copper **2 oz** if it's offered at a price you're happy with; 1 oz works.
   - Leave **Remove order number** at its default, or pay to have it moved off the top silkscreen.
3. Turn on **PCB Assembly**: **Standard**, assemble **top side**, **5** boards. Tooling holes: let JLC add them.
4. Upload `FB16-BOM.csv` and `FB16-CPL.csv`. F1 (fuse holder) and U17 (CH340C, camera programming chip) aren't in the BOM, because JLC is out of stock; you fit them yourself. Every part should match. If JLC flags a part as short of stock, pick the suggested equivalent with the same value and package.
5. On the placement preview, check these parts. Their pin 1 or their opening should match the silkscreen; rotate any that don't:
   - the two USB-C sockets and the USB-A socket (openings face the board edge);
   - the XT60 (opening faces the right edge);
   - the ESP32-S3 module (antenna over the bottom edge);
   - the CH340C, the two 74HC595s, the CD74HC4067, the TCA9555s, the ADS1115, the CN3763 and the CH224A (pin-1 dots).
6. Pay. Assembled boards usually arrive in 1–3 weeks, depending on the shipping option.

## Before the first battery connection

1. **Measure the Heltec header spacing** on your spare Heltec, centre to centre between the two rows. The board uses 22.86 mm (0.9 in), the spacing that worked on the Perma-Proto. If yours differs, stop and tell me.
2. With no battery connected, meter from the XT60 contact marked **+** on the silkscreen to the left fuse clip. It should read near 0 Ω. The **−** contact should read near 0 Ω to pin 1 (GND) of the LCD plug.
3. Fit a 20 A ATO fuse. Leave the key out, plug in the battery, and turn on the power switch. The red power LED should light. Check that the 5 V and 3.3 V rails read correctly before you plug in the Heltec.

## Bought separately (per box)

| Part | Qty | Notes |
|---|---|---|
| 16-way 3.5 mm pluggable plug, DB2EK-3.5-16P-GN-S (LCSC C430568) | 2 | Mates with the board's two firing headers. Order from LCSC with the board, or buy any 3.5 mm 16-way "2EDGK" plug |
| JST-XH housings + crimped leads (2, 3, 4, 6, 9 pin) | 1 kit | Pre-crimped XH lead kits are easiest |
| Keystone 3557-2 ATO fuse holder (DigiKey/Mouser) | 1 | Not stocked at JLC: F1 is left off the assembly; solder it in yourself |
| CH340C (SOP-16) | 1 | U17, for the camera's USB-C programming port; only needed for flashing the camera chip. Not a CH340G (that one needs a crystal) |
| 20 A ATO blade fuse | 1–2 | |
| 3S LiPo with XT60 male + 4-pin XH balance lead | 1 | |
| Arm key switch, battery-disconnect type | 1 | Wires to the KEY screw terminal |
| Power toggle | 1 | 2-pin XH plug |
| 4 mm panel banana jacks | 32 | 16 red (RAIL), 16 black (channel) |
| 5 mm LEDs + bezels | 19 | No resistors needed; they're on the board |
| 1.3" I2C OLED (SH1106), pins GND VCC SCL SDA | 1 | |
| 5 V active buzzer | 1 | |
| USB-C panel extension | 2 | One for the Heltec, one for charging (100 W / 5 A type for PD) |
| U.FL to SMA pigtail + 915 MHz antenna | 1 | |
| UVC USB webcam with MJPEG | 1 | The ESP32-S3 runs USB at full speed only; see the camera note |
| microSD card | 1 | |
| M3 screws + standoffs | 6 | |

## Plug pinouts (pin 1 is marked on the silkscreen)

- **FIRE 1-8 / FIRE 9-16**: per channel, the left pin is RAIL (+) and the right pin is the match return (−). Channel numbers are printed above each pair.
- **LEDS 1-8 / LEDS 9-16**: pin 1 = +5 V (all LED anodes), pins 2–9 = channel LED cathodes.
- **STATUS**: 1 = +5 V, 2 = board LED cathode, 3 = armed LED cathode.
- **RAIL LED**: 1 = RAIL through 2.2 kΩ (anode), 2 = ground (cathode). Lit whenever the key is in.
- **POWER SW**: the two pins of the toggle.
- **BUZZER**: 1 = +5 V, 2 = buzzer −.
- **LCD**: 1 GND, 2 3.3 V, 3 SCL, 4 SDA.
- **AUX**: 3.3 V, GND, then four spare expander pins.
- **KEY**: terminal 1 = battery after the fuse, terminal 2 = RAIL.
- **BAL**: standard 3S balance plug (pin 1 = battery −).

## Things to know

- **Firmware isn't written yet.** The board needs a 16-channel Heltec build and new camera firmware; until then, don't connect matches. New Heltec pins: mux S3 on GPIO33, I2C on 2/3 (LED expanders 0x20/0x21, ADC 0x48, LCD 0x3C), expander interrupt on GPIO26. The continuity mux output goes to GPIO4 through 1 kΩ. GPIO19, 20 and 34 are free.
- **No wire between the Heltec and the camera chip.** It couldn't be routed through the camera area, so the phone app starts and stops recording over the camera's Wi-Fi. The camera still can't reach the firing circuit at all.
- **Camera**: the ESP32-S3's USB host runs at full speed (12 Mbit/s). Many webcams need high speed and won't stream. Pick one listed as working with Espressif's `usb_stream`, or test one before you rely on it.
- **Charging** needs a USB-C charger that offers 20 V (most 45 W+ laptop chargers). It charges at about 2 A, and each cell bleeds down above 4.2 V. Charge where you can watch it, as with any LiPo.
- **Current limiting**: each channel has a 2 Ω resistor, so a short on one channel draws about 6 A instead of blowing the main fuse. The resistor is rated 1 W, so firmware must cut a channel that still reads as a short a few milliseconds after firing. This is on the firmware list.
- **Star ground**: the firing ground and the logic ground join only at NT1, beside the XT60. Don't add wires between them in the box.
