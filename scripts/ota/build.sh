#!/bin/sh
# Runs the real over-the-air update code from both sketches on this computer: the box's
# OTA receiver and the PyroLink's relay, joined by a fake radio that drops frames.
#   scripts/ota/build.sh <a firmware .bin>
set -e
HERE=$(cd "$(dirname "$0")" && pwd); ROOT=$(cd "$HERE/../.." && pwd)
OUT=${OUT:-/tmp/ota-harness}; mkdir -p "$OUT"
sed -n '/^\/\/ ---- Firmware update over the air/,/^static const uint8_t PN_BROADCAST/p' "$ROOT/firmware-v4/PyroIgniter/PyroNet.h" | sed '$d' > "$OUT/net.inc"
sed -n '/^\/\/ ============================== OVER-THE-AIR UPDATE/,/^\/\/ ============================== RADIO/p' "$ROOT/firmware-v4/PyroIgniter/PyroIgniter.ino" | sed '$d' > "$OUT/box.inc"
sed -n '/^\/\/ ============================== FIRMWARE RELAY (OTA)/,/^static void onClk/p' "$ROOT/firmware-link/PyroLink/PyroLink.ino" | sed '$d' > "$OUT/link.inc"
g++ -std=gnu++17 -O1 -Wall -Wno-unused-function -Wno-deprecated-declarations -I"$OUT" -I"$HERE" "$HERE/main.cpp" -lmbedcrypto -o "$OUT/ota-test"
"$OUT/ota-test" "$@"
