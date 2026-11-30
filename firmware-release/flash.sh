#!/usr/bin/env bash
# Flash a prebuilt PyroIgniter / PyroLink image over USB.
#   ./flash.sh <image.bin> [port]
# Port defaults to the first /dev/ttyUSB* or /dev/ttyACM* (Linux) or /dev/cu.usb* (macOS).
set -euo pipefail

img="${1:-}"
if [ -z "$img" ] || [ ! -f "$img" ]; then
  echo "Usage: $0 <image.bin> [port]"
  echo "Images in this folder:"; ls -1 "$(dirname "$0")"/*.bin 2>/dev/null | sed 's|.*/|  |'
  exit 1
fi

case "$(basename "$img")" in
  *heltec_v3*) chip=esp32s3 ;;
  *devkit*)    chip=esp32 ;;
  *) echo "Can't tell the board from the file name (expected heltec_v3 or devkit)."; exit 1 ;;
esac

port="${2:-}"
if [ -z "$port" ]; then
  port="$(ls /dev/ttyUSB* /dev/ttyACM* /dev/cu.usbserial* /dev/cu.usbmodem* /dev/cu.SLAB* 2>/dev/null | head -n1 || true)"
fi
[ -n "$port" ] || { echo "No USB serial port found. Plug the board in, or give the port: $0 $img /dev/ttyUSB0"; exit 1; }

if command -v esptool >/dev/null 2>&1; then ET=(esptool)
elif command -v esptool.py >/dev/null 2>&1; then ET=(esptool.py)
elif python3 -c "import esptool" 2>/dev/null; then ET=(python3 -m esptool)
else
  echo "esptool not found. Install it with:  python3 -m pip install --user esptool"
  exit 1
fi

echo "Board: $chip   Port: $port   Image: $(basename "$img")"
echo "Erasing and flashing. Don't unplug the board."
"${ET[@]}" --chip "$chip" --port "$port" --baud 921600 erase_flash
"${ET[@]}" --chip "$chip" --port "$port" --baud 921600 write_flash 0x0 "$img"
echo "Done. The board restarts on its own (press RST if it doesn't)."
