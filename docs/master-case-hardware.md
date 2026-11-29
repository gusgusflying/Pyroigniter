# PyroLink master case: hardware list (concept, 2026-11-28)

Check dimensions and pinouts against datasheets before buying or drilling. Sourcing and prices are in
[master-case-sources.md](master-case-sources.md).

## Computer and display
- Raspberry Pi 5 8 GB, active cooler, NVMe or USB SSD
- 13.3" 1080p HDMI touchscreen with USB touch, as bright as budget allows (lid mounted; check lid depth)
- Sealed or wireless keyboard

## Radio
- Heltec WiFi LoRa 32 V3 (PyroLink), short USB cable to Pi
- U.FL (IPEX) to SMA bulkhead pigtail, 915 MHz antenna ~3 dBi (match SMA / RP-SMA), weather cap

## Controls
- 1x two-pole key switch, key removable only in SAFE
- 1x latching E-stop mushroom with NC contact
- 8x 16 mm illuminated momentary buttons (CH 1-8)
- 2x momentary buttons (box select) + 1x two-digit or small display
- 1x red ARMED lamp
- 1x MCP23017 I2C expander (buttons), 1x ULN2803 (button LEDs), resistors
- Sealed main power switch

## Power
- 12 V LiFePO4 ~20 Ah with BMS, matching charger
- Inline fuse at battery, fuse block for branches
- 12 V to 5 V buck for the Pi (true 5 A); screen supply per its datasheet
- Panel voltmeter

## Case and panel
- Pelican 1500 / Apache 4800 size case
- Aluminum or ASA/PETG panel, gasket, standoffs, sun/rain hood
- Capped panel-mount charge, audio, USB, Ethernet connectors; hookup wire, ferrules

## Proposed wiring logic (needs new PyroLink firmware and app support)
- Key, E-stop and buttons connect to the PyroLink, not the Pi.
- Second key pole breaks the button common, so buttons are electrically dead in SAFE.
- E-stop is normally closed: pressed or broken wire = abort. Do not use GPIO0.
- Candidate pins (verify on Heltec V3 pinout): SDA 41, SCL 42, key 47, E-stop 5.
- Hold 0.7 s to fire, one channel at a time; ignore any button already held when armed.
- Firing still requires the box's own arm key, link and continuity.
- Test with e-matches disconnected (LEDs or test loads).
