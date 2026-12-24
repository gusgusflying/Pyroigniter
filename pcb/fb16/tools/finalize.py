# Takes the autorouted board, pours the ground copper, adds silkscreen labels for every plug, and saves the
# final board. Ground pours follow the star-ground split: GND_F (battery/firing/charger side) and GND
# (logic side) never touch except through the NT1 net tie next to the XT60.
import sys, pcbnew
mm = pcbnew.FromMM
OX, OY = 50.0, 50.0
src, ses, dst = sys.argv[1], sys.argv[2], sys.argv[3]
b = pcbnew.LoadBoard(src)
if ses != '-':
    from ses_import import import_ses; print('imported', import_ses(b, ses))
L = {n: b.GetLayerID(n) for n in ('F.Cu', 'In1.Cu', 'In2.Cu', 'B.Cu', 'F.SilkS', 'B.SilkS')}
def P(x, y): return pcbnew.VECTOR2I(mm(OX + x), mm(OY + y))

def zone(pts, netname, layer, prio=0, name=''):
    z = pcbnew.ZONE(b)
    z.SetLayer(L[layer]); z.SetNet(b.FindNet(netname)); z.SetAssignedPriority(prio)
    z.SetLocalClearance(mm(0.3)); z.SetMinThickness(mm(0.25))
    z.SetPadConnection(pcbnew.ZONE_CONNECTION_THERMAL)
    z.SetThermalReliefGap(mm(0.3)); z.SetThermalReliefSpokeWidth(mm(0.5))
    z.SetIslandRemovalMode(pcbnew.ISLAND_REMOVAL_MODE_ALWAYS)
    z.SetZoneName(name or netname)
    ol = z.Outline(); ol.NewOutline()
    for x, y in pts: ol.Append(mm(OX + x), mm(OY + y))
    b.Add(z)


# ---------------------------------------------------------------- Heltec: swap the routing footprint for two
# real JLC sockets (PM254-1-18-Z-8.5, C2897381) on exactly the same holes, plus a silkscreen-only outline
import math
hel = [fp for fp in b.GetFootprints() if fp.GetValue().startswith('Heltec')][0]
padpos = {p.GetNumber(): (p.GetPosition(), p.GetNet()) for p in hel.Pads()}
for side, ref in (('L', 'J30'), ('R', 'J31')):
    s = pcbnew.FootprintLoad('/home/claude/fb16/lib/fb16.pretty', 'HDR-TH_18P-P2.54-V-F')
    p1, p18 = padpos[f'{side}1'][0], padpos[f'{side}18'][0]
    ang = math.degrees(math.atan2(-(p18.y - p1.y), p18.x - p1.x))     # KiCad angles are CCW, y down
    s.SetOrientationDegrees(ang)
    s.SetPosition(pcbnew.VECTOR2I((p1.x + p18.x) // 2, (p1.y + p18.y) // 2))
    s.SetReference(ref); s.SetValue('Heltec socket ' + ('J3 (left)' if side == 'L' else 'J2 (right)'))
    s.SetProperty('LCSC', 'C2897381'); s.Reference().SetVisible(False)
    for pad in s.Pads():
        pos, n = padpos[f'{side}{pad.GetNumber()}']
        assert abs(pad.GetPosition().x - pos.x) < 20000 and abs(pad.GetPosition().y - pos.y) < 20000, (side, pad.GetNumber())
        pad.SetNet(n)
    b.Add(s)
for pad in list(hel.Pads()):
    hel.Remove(pad)
hel.SetAttributes(pcbnew.FP_EXCLUDE_FROM_BOM | pcbnew.FP_EXCLUDE_FROM_POS_FILES | pcbnew.FP_BOARD_ONLY)
hel.SetProperty('LCSC', '')

# 3D models for the standard KiCad passives (so the STEP export for the enclosure is complete)
MOD = '/home/claude/fb16/lib/fb16.3dshapes/'
PM = {'R_0603_1608Metric': 'R0603.step', 'C_0603_1608Metric': 'C0603_L1.6-W0.8-H0.8.step',
      'R_1206_3216Metric': 'R1206_L3.2-W1.6-H0.6.step', 'C_1206_3216Metric': 'C1206_L3.2-W1.6-H1.3.step',
      'C_0805_2012Metric': 'C0805_L2.0-W1.3-H1.3.step', 'HDR-TH_18P-P2.54-V-F': 'HDR-TH_18P-P2.54-V-F.step'}
for fp in b.GetFootprints():
    n = str(fp.GetFPID().GetLibItemName())
    if n in PM:
        fp.Models().clear()
        m = pcbnew.FP_3DMODEL(); m.m_Filename = MOD + PM[n]; fp.Models().push_back(m)
    else:
        for m in fp.Models():
            if m.m_Filename.endswith('.wrl'): m.m_Filename = m.m_Filename[:-4] + '.step'

# same split as the In1 planes; outer layers get lower priority than the power islands/rail strip
GNDF_POLY = [(0.5, 0.5), (159.5, 0.5), (159.5, 99.5), (127.0, 99.5), (127.0, 49.0), (106.0, 49.0),
             (106.0, 38.0), (0.5, 38.0)]
GND_POLY = [(0.5, 38.6), (105.4, 38.6), (105.4, 49.6), (126.4, 49.6), (126.4, 99.5), (0.5, 99.5)]
for lay in ('F.Cu', 'B.Cu'):
    zone(GNDF_POLY, 'GND_F', lay, prio=1, name='GND_F_' + lay)
    zone(GND_POLY, 'GND', lay, prio=1, name='GND_' + lay)

# ---------------------------------------------------------------- silkscreen
def text(s, x, y, size=1.2, rot=0, layer='F.SilkS', bold=False):
    t = pcbnew.PCB_TEXT(b); t.SetText(s); t.SetLayer(L[layer]); t.SetPosition(P(x, y))
    t.SetTextSize(pcbnew.VECTOR2I(mm(size), mm(size))); t.SetTextThickness(mm(size * (0.2 if bold else 0.15)))
    t.SetTextAngleDegrees(rot)
    if layer == 'B.SilkS': t.SetMirrored(True)
    b.Add(t)
def fpxy(value):
    for fp in b.GetFootprints():
        if fp.GetValue() == value:
            p = fp.GetPosition(); return pcbnew.ToMM(p.x) - OX, pcbnew.ToMM(p.y) - OY
    raise KeyError(value)

# channel numbers above each pin pair, A/B legend
for j, x0 in ((0, 10.0), (1, 68.0)):
    for k in range(8):
        ch = j * 8 + k + 1
        text(str(ch), x0 + 7 * k + 1.75, 9.6, 1.1, bold=True)
text('each channel: left pin = RAIL (+), right pin = MATCH (-)', 64.0, 11.4, 0.9)

labels = [
    ('KEY in/out', 'KEY SWITCH  (2) RAIL   (1) BAT', 0, -5.2, 1.0),
    ('20A ATO holder', 'FUSE 20 A ATO', 0, -5.0, 1.0),
    ('XT60 battery', 'BATTERY 3S (XT60)', -11.0, 0, 1.0),
    ('3S balance', 'BAL', -4.5, -7.0, 1.0),
    ('RAIL LED', 'RAIL LED  + -', 0, 3.6, 0.8),
    ('POWER SW', 'POWER SW', 0, 3.6, 0.8),
    ('LCD (GND VCC SCL SDA)', 'LCD', 4.2, -6.0, 1.0),
    ('BUZZER', 'BUZZ +5V -', 4.0, -4.0, 0.8),
    ('LEDS 1-8', 'CH LEDS 1-8   pin1 = +5V', 0, 4.2, 0.9),
    ('LEDS 9-16', 'CH LEDS 9-16   pin1 = +5V', 0, 4.2, 0.9),
    ('STATUS (5V BOARD ARMED)', '+5V BRD ARM', 0, 4.2, 0.8),
    ('AUX', '3V3 GND A1 A2 A3 A4', 0, 4.2, 0.8),
    ('USB-C CHARGE', 'CHARGE (USB-C PD)', -7.5, 0, 0.9),
    ('USB-C CAM PROG', 'CAM USB', 0, -5.0, 0.8),
    ('USB-A CAMERA', 'CAMERA (UVC)', 0, -3.5, 0.9),
    ('microSD', 'microSD', 0, -7.5, 0.9),
    ('CAM RESET', 'RST', 0, 3.8, 0.8),
    ('CAM BOOT', 'BOOT', 0, 3.8, 0.8),
]
for val, s, dx, dy, size in labels:
    x, y = fpxy(val)
    text(s, x + dx, y + dy, size, rot=90 if val in ('XT60 battery', 'USB-C CHARGE', 'LCD (GND VCC SCL SDA)', 'BUZZER') else 0)

# polarity marks next to the battery connectors
def padabs(value, num):
    for fp in b.GetFootprints():
        if fp.GetValue() == value:
            for p in fp.Pads():
                if p.GetNumber() == num:
                    return pcbnew.ToMM(p.GetPosition().x) - OX, pcbnew.ToMM(p.GetPosition().y) - OY
for num, sign in (('3', '+'), ('4', '-')):
    x, y = padabs('XT60 battery', num); text(sign, x - 4.2, y, 2.2, bold=True)
x, y = padabs('3S balance', '1'); text('1 = BAT-', x - 3.6, y, 0.8, rot=90)
x, y = padabs('3S balance', '4'); text('4 = BAT+', x - 3.6, y, 0.8, rot=90)
for i, line in enumerate(['PyroIgniter FB-16  rev A  (2026-12)', 'RAIL IS LIVE WHENEVER THE KEY IS IN',
                          'Star ground: GND_F and logic GND meet only at NT1', 'Battery 3S LiPo, 20 A ATO fuse',
                          'Charge: USB-C PD 20 V, about 2 A']):
    text(line, 80.0, 50.0 + i * 3.0, 2.0 if i == 0 else 1.4, layer='B.SilkS', bold=(i < 2))
text('Heltec V3 sits OLED up, USB-C toward the left edge', 25.6, 70.8, 0.9)
b.Save(dst)

filler = pcbnew.ZONE_FILLER(b)
filler.Fill(b.Zones())
b.Save(dst)
print('saved', dst)
