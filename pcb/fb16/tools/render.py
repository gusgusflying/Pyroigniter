# Makes a top-view picture of the assembled board: green solder mask, gold pads, white silkscreen and
# simple part bodies (from each footprint's courtyard), so Gus can see what will arrive.
import os, subprocess, sys
import numpy as np, cairosvg, pcbnew
from PIL import Image, ImageDraw, ImageFont
pcb, out = sys.argv[1], sys.argv[2]
tmp = '/tmp/rend'; os.makedirs(tmp, exist_ok=True)
PX = 16  # pixels per mm
W_MM, H_MM = 160.0, 100.0
OX, OY = 50.0, 50.0

def layer_png(layers, name):
    svg = f'{tmp}/{name}.svg'
    subprocess.run(['kicad-cli', 'pcb', 'export', 'svg', '--layers', layers + ',Edge.Cuts', '--black-and-white',
                    '--exclude-drawing-sheet', '--page-size-mode', '2', '-o', svg, pcb], check=True, capture_output=True)
    png = f'{tmp}/{name}.png'
    cairosvg.svg2png(url=svg, write_to=png, output_width=int(W_MM * PX), output_height=int(H_MM * PX), background_color='white')
    a = np.asarray(Image.open(png).convert('L')).astype(np.float32) / 255.0
    return 1.0 - a          # 1 where something is drawn

cu = layer_png('F.Cu', 'cu')
mask = layer_png('F.Mask', 'mask')
silk = layer_png('F.SilkS', 'silk')
edge = layer_png('Edge.Cuts', 'edge')
h, w = cu.shape
img = np.zeros((h, w, 3), np.float32)
base = np.array([0.10, 0.36, 0.20]); cu_under = np.array([0.16, 0.48, 0.27]); gold = np.array([0.85, 0.68, 0.30])
img[:] = base
img = img * (1 - cu[..., None]) + cu_under * cu[..., None]
pad = np.clip(mask, 0, 1)
img = img * (1 - pad[..., None]) + gold * pad[..., None]
img = img * (1 - silk[..., None] * 0.95) + np.array([0.95, 0.95, 0.92]) * silk[..., None] * 0.95
im = Image.fromarray((np.clip(img, 0, 1) * 255).astype(np.uint8))

# part bodies
b = pcbnew.LoadBoard(pcb)
d = ImageDraw.Draw(im, 'RGBA')
def col(fp):
    v = fp.GetValue(); lib = str(fp.GetFPID().GetLibItemName())
    if 'FIRE' in v: return (40, 140, 60, 235)
    if 'XH' in lib or v.startswith(('LEDS', 'STATUS', 'AUX', 'LCD', 'BUZZER', 'RAIL LED', 'POWER SW', '3S balance')): return (238, 236, 225, 235)
    if 'XT60' in v: return (235, 200, 30, 240)
    if 'KEY' in v: return (40, 140, 60, 240)
    if 'ATO' in v: return (30, 30, 30, 220)
    if 'USB' in v or 'microSD' in v: return (190, 190, 195, 240)
    if 'ESP32' in v: return (170, 170, 175, 245)
    if 'Heltec' in v and 'socket' not in v: return None
    if 'socket' in v: return (25, 25, 25, 255)
    if lib.startswith(('R_', 'R2512')) or 'Ω' in v: return (25, 25, 25, 255)
    if lib.startswith('C_') or v.endswith(('F', 'uF', 'nF')): return (175, 140, 95, 255)
    if lib.startswith('LED'): return (230, 50, 40, 255)
    return (35, 35, 38, 245)
for fp in b.GetFootprints():
    c = col(fp)
    if c is None or fp.GetReference().startswith(('H', 'NT')):
        continue
    pads = list(fp.Pads())
    if not pads: continue
    try:
        cy = fp.GetCourtyard(pcbnew.F_CrtYd)
        bb = cy.BBox() if cy.OutlineCount() else None
    except Exception:
        bb = None
    if bb is None or bb.GetWidth() == 0:
        bb = fp.GetBoundingBox(False, False)
    x0 = (pcbnew.ToMM(bb.GetLeft()) - OX) * PX; y0 = (pcbnew.ToMM(bb.GetTop()) - OY) * PX
    x1 = (pcbnew.ToMM(bb.GetRight()) - OX) * PX; y1 = (pcbnew.ToMM(bb.GetBottom()) - OY) * PX
    small = (x1 - x0) < 6 * PX and (y1 - y0) < 6 * PX
    sh = 0.22 if small else 0.08
    dx, dy = (x1 - x0) * sh, (y1 - y0) * sh
    d.rectangle([x0 + dx, y0 + dy, x1 - dx, y1 - dy], fill=c)
# Heltec drawn translucent so the socket pins stay visible
for fp in b.GetFootprints():
    if fp.GetValue().startswith('Heltec V3'):
        bb = fp.GetBoundingBox(False, False)
        x0 = (pcbnew.ToMM(bb.GetLeft()) - OX) * PX; y0 = (pcbnew.ToMM(bb.GetTop()) - OY) * PX
        x1 = (pcbnew.ToMM(bb.GetRight()) - OX) * PX; y1 = (pcbnew.ToMM(bb.GetBottom()) - OY) * PX
        d.rectangle([x0, y0, x1, y1], fill=(20, 60, 160, 70), outline=(80, 140, 255, 255), width=4)
        try: f = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf', 40)
        except Exception: f = None
        d.text(((x0 + x1) / 2, (y0 + y1) / 2), 'Heltec V3 plugs in here', fill=(220, 230, 255, 255), font=f, anchor='mm')
# board outline / cut-out
outside = edge > 0.5
im.save(out)
print('wrote', out, im.size)
