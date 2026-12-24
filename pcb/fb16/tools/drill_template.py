# Draws a true-scale (1:1) PDF drill template: board outline, the six M3 holes with coordinates, and every
# board-edge connector, so the enclosure can be laid out or the page taped down as a drilling guide.
import sys, cairocffi as cairo, pcbnew
pcb, out = sys.argv[1], sys.argv[2]
b = pcbnew.LoadBoard(pcb)
OX, OY = 50.0, 50.0
PT = 72 / 25.4                      # points per mm
PW, PH = 297, 210                   # A4 landscape, mm
M = 20                              # board origin on the page, mm
s = cairo.PDFSurface(out, PW * PT, PH * PT)
c = cairo.Context(s); c.scale(PT, PT)
c.select_font_face('DejaVu Sans');
def txt(x, y, t, size=3.0, bold=False):
    c.new_path()
    c.select_font_face('DejaVu Sans', cairo.FONT_SLANT_NORMAL, cairo.FONT_WEIGHT_BOLD if bold else cairo.FONT_WEIGHT_NORMAL)
    c.set_font_size(size); c.move_to(x, y); c.show_text(t)
txt(M, 10, 'PyroIgniter FB-16 drill template  (print at 100 % / actual size, no scaling)', 4.5, True)
txt(M, 15, 'Board 160 x 100 mm, 3 mm corner radius. Holes 3.2 mm for M3; keep 7 mm diameter clear around each. Origin = top-left board corner.', 2.6)
# outline
c.set_source_rgb(0, 0, 0); c.set_line_width(0.3)
r = 3.0
c.new_sub_path()
import math
c.arc(M + 160 - r, M + r, r, -math.pi / 2, 0); c.arc(M + 160 - r, M + 100 - r, r, 0, math.pi / 2)
c.arc(M + r, M + 100 - r, r, math.pi / 2, math.pi); c.arc(M + r, M + r, r, math.pi, 3 * math.pi / 2); c.close_path(); c.stroke()
# 50 mm scale bar to check the print
c.set_line_width(0.4); c.move_to(M, M + 108); c.line_to(M + 50, M + 108); c.stroke()
for x in (0, 50): c.move_to(M + x, M + 106.5); c.line_to(M + x, M + 109.5); c.stroke()
txt(M + 52, M + 109, '50 mm: measure this to check the print scale', 2.6)
# holes
for fp in b.GetFootprints():
    ref = fp.GetReference()
    if ref.startswith('H') and 'MountingHole' in str(fp.GetFPID().GetLibItemName()):
        x = pcbnew.ToMM(fp.GetPosition().x) - OX; y = pcbnew.ToMM(fp.GetPosition().y) - OY
        c.new_path(); c.set_line_width(0.25); c.arc(M + x, M + y, 1.6, 0, 2 * math.pi); c.stroke()
        c.new_path(); c.set_dash([0.8, 0.6]); c.arc(M + x, M + y, 3.5, 0, 2 * math.pi); c.stroke(); c.set_dash([])
        c.move_to(M + x - 4.5, M + y); c.line_to(M + x + 4.5, M + y); c.move_to(M + x, M + y - 4.5); c.line_to(M + x, M + y + 4.5); c.stroke()
        tx = M + x + 4.5 if x < 120 else M + x - 26
        txt(tx, M + y + (5.5 if y < 50 else -5.0), f'{ref}  ({x:.1f}, {y:.1f})', 2.4, True)
# edge connectors and tall parts as outlines with names
show = {'XT60 battery': 'XT60', 'USB-C CHARGE': 'USB-C charge', 'USB-A CAMERA': 'USB-A camera', 'microSD': 'microSD',
        'USB-C CAM PROG': 'USB-C cam', 'FIRE 1-8': 'FIRE 1-8 plug', 'FIRE 9-16': 'FIRE 9-16 plug',
        'KEY in/out': 'KEY terminal', '20A ATO holder': 'fuse', '3S balance': 'BAL',
        'ESP32-S3-WROOM-1-N16R8': 'ESP32-S3 (antenna)'}
c.set_line_width(0.2)
for fp in b.GetFootprints():
    v = fp.GetValue()
    lab = show.get(v)
    if v.startswith('Heltec V3'): lab = 'Heltec V3 (USB-C at the left edge)'
    if not lab: continue
    bb = fp.GetBoundingBox(False, False)
    x0 = pcbnew.ToMM(bb.GetLeft()) - OX; y0 = pcbnew.ToMM(bb.GetTop()) - OY
    x1 = pcbnew.ToMM(bb.GetRight()) - OX; y1 = pcbnew.ToMM(bb.GetBottom()) - OY
    c.set_source_rgb(0.25, 0.25, 0.7); c.rectangle(M + x0, M + y0, x1 - x0, y1 - y0); c.stroke()
    c.set_source_rgb(0.1, 0.1, 0.5); txt(M + x0 + 0.8, M + y0 + 3.2, lab, 2.2)
c.set_source_rgb(0, 0, 0)
txt(M, M + 116, 'Blue boxes: part outlines (overhang at the edges shows where the connector opening is). Heights: Heltec on sockets ~19 mm, XT60 ~8 mm, fuse with fuse ~20 mm.', 2.4)
s.finish()
print('wrote', out)
