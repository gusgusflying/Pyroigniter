#!/bin/sh
# Renders the box screen (display code cut from PyroIgniter.ino) to PNGs on a PC.
set -e
D=$(cd "$(dirname "$0")" && pwd)
INO=${1:-$D/../../firmware-v4/PyroIgniter/PyroIgniter.ino}
OUT=${2:-/tmp/oled}
U=${U8G2_CLIB:-$HOME/Arduino/libraries/U8g2/src/clib}
mkdir -p "$OUT" /tmp/u8g2obj
sed -n '/^static char     lcdMsg\[26\]/,/^#else$/p' "$INO" | sed '$d' | grep -v '^#if HAS_OLED' | grep -v '#include <Wire.h>' | grep -v '#include <U8g2lib.h>' > "$D/box_display.inc"
[ -f /tmp/u8g2obj/libu8g2.a ] || (cd /tmp/u8g2obj && gcc -O1 -c -I$U $U/*.c && ar rcs libu8g2.a *.o)
g++ -O1 -w -I$U -I"$D" -o /tmp/oled-box "$D/box_main.cpp" /tmp/u8g2obj/libu8g2.a
LINK=${3:-$D/../../firmware-link/PyroLink/PyroLink.ino}
sed -n '/^#if HAS_OLED$/,/^#else$/p' "$LINK" | sed '1d;$d' | grep -v '#include <Wire.h>' | grep -v '#include <U8g2lib.h>' > "$D/link_display.inc"
g++ -O1 -w -I$U -I"$D" -o /tmp/oled-link "$D/link_main.cpp" /tmp/u8g2obj/libu8g2.a
cd "$OUT" && rm -f *.pbm && /tmp/oled-box && /tmp/oled-link
python3 - "$OUT" <<'PY'
import sys, glob, os
from PIL import Image
out = sys.argv[1]
files = sorted(glob.glob(out + "/*.pbm"))
for f in files:
    im = Image.open(f).convert("L").point(lambda v: 255 - v)       # 1 = lit
    big = Image.new("RGB", (128 * 3 + 8, 64 * 3 + 8), (25, 25, 25))
    lit = im.resize((384, 192), Image.NEAREST)
    col = Image.new("RGB", (384, 192), (140, 220, 255)); blk = Image.new("RGB", (384, 192), (5, 8, 12))
    big.paste(Image.composite(col, blk, lit), (4, 4))
    big.save(f[:-4] + ".png")
# contact sheet
ims = [Image.open(f[:-4] + ".png") for f in files]
w, h = ims[0].size; cols = 3; rows = (len(ims) + cols - 1) // cols
sheet = Image.new("RGB", (cols * (w + 10), rows * (h + 26)), (0, 0, 0))
from PIL import ImageDraw
d = ImageDraw.Draw(sheet)
for i, (f, im) in enumerate(zip(files, ims)):
    x, y = (i % cols) * (w + 10), (i // cols) * (h + 26)
    sheet.paste(im, (x, y + 20)); d.text((x + 4, y + 4), os.path.basename(f)[:-4], fill=(200, 200, 200))
sheet.save(out + "/sheet.png")
print("rendered", len(files))
PY
