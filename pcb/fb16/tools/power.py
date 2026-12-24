# Adds the high-current copper (battery, fuse, key, rail) and the plane zones before autorouting.
# Planes: In1 = ground split (GND_F firing/battery side, GND logic side, joined only at NT1),
#         In2 = RAIL strip under the firing headers + 5 V for the rest.
import sys, pcbnew
sys.path.insert(0, '/home/claude/fb16')
mm = pcbnew.FromMM
OX, OY = 50.0, 50.0
src, dst = sys.argv[1], sys.argv[2]
b = pcbnew.LoadBoard(src)
L = {n: b.GetLayerID(n) for n in ('F.Cu', 'In1.Cu', 'In2.Cu', 'B.Cu')}

def P(x, y): return pcbnew.VECTOR2I(mm(OX + x), mm(OY + y))
def padxy(ref, num):
    fp = b.FindFootprintByReference(ref)
    for p in fp.Pads():
        if p.GetNumber() == num:
            return pcbnew.ToMM(p.GetPosition().x) - OX, pcbnew.ToMM(p.GetPosition().y) - OY, p.GetNet()
    raise KeyError((ref, num))
def ref_of(value):
    for fp in b.GetFootprints():
        if fp.GetValue() == value:
            return fp.GetReference()
def track(pts, netc, width, layer):
    for a, c in zip(pts, pts[1:]):
        t = pcbnew.PCB_TRACK(b); t.SetStart(P(*a)); t.SetEnd(P(*c)); t.SetWidth(mm(width))
        t.SetLayer(L[layer]); t.SetNet(netc); t.SetLocked(True); b.Add(t)
def zone(pts, netname, layer, prio=0, clearance=0.3, minw=0.25, thermal=True, name=''):
    z = pcbnew.ZONE(b)
    z.SetLayer(L[layer]); z.SetNet(b.FindNet(netname)); z.SetAssignedPriority(prio)
    z.SetLocalClearance(mm(clearance)); z.SetMinThickness(mm(minw))
    z.SetPadConnection(pcbnew.ZONE_CONNECTION_THERMAL if thermal else pcbnew.ZONE_CONNECTION_FULL)
    z.SetThermalReliefGap(mm(0.3)); z.SetThermalReliefSpokeWidth(mm(0.6))
    z.SetZoneName(name or netname)
    ol = z.Outline(); ol.NewOutline()
    for x, y in pts: ol.Append(mm(OX + x), mm(OY + y))
    b.Add(z)
    return z

bat = ref_of('XT60 battery'); fuse = ref_of('20A ATO holder'); key = ref_of('KEY in/out')
xp = padxy(bat, '3'); xn = padxy(bat, '4')
f1 = padxy(fuse, '1'); f2 = padxy(fuse, '2'); f3 = padxy(fuse, '3'); f4 = padxy(fuse, '4')
k1 = padxy(key, '1'); k2 = padxy(key, '2')
print('XT60 +', xp[:2], '-', xn[:2], 'fuse', f1[:2], f3[:2], 'key', k1[:2], k2[:2])

# fat copper islands on both outer layers (2 oz): an L from the fuse left clip down and over to
# XT60 +, and a block from the fuse right clip up to KEY pin 1
for lay in ('F.Cu', 'B.Cu'):
    zone([(f1[0] - 2.6, f1[1] - 2.6), (f1[0] + 2.6, f1[1] - 2.6), (f1[0] + 2.6, xp[1] - 2.6),
          (xp[0] + 2.6, xp[1] - 2.6), (xp[0] + 2.6, xp[1] + 2.6), (f1[0] - 2.6, xp[1] + 2.6)],
         'BATP', lay, prio=5, thermal=False, name='BATP_ISLAND')
    zone([(k1[0] - 2.6, k1[1] - 2.6), (f3[0] + 2.6, k1[1] - 2.6), (f3[0] + 2.6, f4[1] + 2.6),
          (f3[0] - 2.6, f4[1] + 2.6), (f3[0] - 2.6, k1[1] + 2.6), (k1[0] - 2.6, k1[1] + 2.6)],
         'BATF', lay, prio=5, thermal=False, name='BATF_ISLAND')


# ---------------------------------------------------------------- firing channels, routed by hand (same for all 16)
def via(x, y, netn, d=0.6, drill=0.3):
    v = pcbnew.PCB_VIA(b); v.SetPosition(P(x, y)); v.SetWidth(mm(d)); v.SetDrill(mm(drill))
    v.SetViaType(pcbnew.VIATYPE_THROUGH); v.SetLayerPair(L['F.Cu'], L['B.Cu']); v.SetNet(b.FindNet(netn))
    v.SetLocked(True); b.Add(v)
def pads_of(ref):
    fp = b.FindFootprintByReference(ref)
    return {p.GetNumber(): (pcbnew.ToMM(p.GetPosition().x) - OX, pcbnew.ToMM(p.GetPosition().y) - OY, p.GetNet()) for p in fp.Pads()}
fire = [fp.GetReference() for fp in b.GetFootprints()]
order = {}
import design
fire_refs = [p['ref'] for p in design.parts if p['block'] == 'fire' and not p['value'].startswith('FIRE')]
hdr = {0: pads_of(ref_of('FIRE 1-8')), 1: pads_of(ref_of('FIRE 9-16'))}
for n in range(16):
    rl, q, rg, rpd, rs1, rs2 = [pads_of(r) for r in fire_refs[n * 6:(n + 1) * 6]]
    j, k = divmod(n, 8)
    bpin = hdr[j][str(2 * k + 2)]
    # OUTB: header B pin straight down into the 2512, then a short hop to the sense resistor
    track([bpin[:2], (bpin[0], rl['1'][1])], bpin[2], 1.5, 'F.Cu')
    track([(rl['1'][0] + 1.2, rl['1'][1]), (rs1['1'][0] - 0.3, rs1['1'][1]), rs1['1'][:2]], bpin[2], 0.5, 'F.Cu')
    # drain: 2512 -> MOSFET drain
    track([rl['2'][:2], q['3'][:2]], rl['2'][2], 1.2, 'F.Cu')
    # gate node: MOSFET gate, pull-down, series resistor
    g = q['1']
    track([g[:2], (rpd['1'][0], g[1] + 0.8), rpd['1'][:2]], g[2], 0.3, 'F.Cu')
    track([rpd['1'][:2], rg['2'][:2]], g[2], 0.3, 'F.Cu')
    # sense divider middle
    track([rs1['2'][:2], rs2['1'][:2]], rs1['2'][2], 0.3, 'F.Cu')
    # GND_F vias next to the source, the pull-down and the divider bottom
    sx, sy = q['2'][:2]
    track([(sx, sy), (sx + 1.15, sy)], q['2'][2], 0.6, 'F.Cu'); via(sx + 1.15, sy, 'GND_F'); via(sx + 1.15, sy + 1.0, 'GND_F')
    track([(sx, sy), (sx + 1.15, sy + 1.0)], q['2'][2], 0.6, 'F.Cu')
    x, y = rpd['2'][:2]; track([(x, y), (x, y + 1.05)], rpd['2'][2], 0.4, 'F.Cu'); via(x, y + 1.05, 'GND_F')
    x, y = rs2['2'][:2]; track([(x, y), (x, y + 1.05)], rs2['2'][2], 0.4, 'F.Cu'); via(x, y + 1.05, 'GND_F')

# rail TVS at the left end of the rail strip
tv = [fp.GetReference() for fp in b.GetFootprints() if fp.GetValue() == 'SMBJ15A' and any(pp.GetNetname() == 'RAIL' for pp in fp.Pads())][0]
tp = pads_of(tv)
k = tp['1']; a_ = tp['2']
track([k[:2], (k[0], 9.6)], k[2], 1.5, 'F.Cu'); via(k[0], 9.6, 'RAIL', 0.8, 0.4); via(k[0] - 1.2, 9.6, 'RAIL', 0.8, 0.4)
track([(k[0], 9.6), (k[0] - 1.2, 9.6)], k[2], 1.0, 'F.Cu')
track([a_[:2], (a_[0], a_[1] + 2.4)], a_[2], 1.5, 'F.Cu'); via(a_[0], a_[1] + 2.4, 'GND_F', 0.8, 0.4)

# star point: NT1 pad 2 (logic GND) gets a fat stub west into the logic-ground plane
nt = pads_of('NT1')
track([(nt['2'][0] - 0.55, nt['2'][1]), (125.3, nt['2'][1])], nt['2'][2], 1.0, 'F.Cu')
via(125.3, nt['2'][1] - 0.6, 'GND'); via(125.3, nt['2'][1] + 0.6, 'GND')
track([(125.3, nt['2'][1] - 0.6), (125.3, nt['2'][1] + 0.6)], nt['2'][2], 1.0, 'F.Cu')
track([(nt['1'][0] + 0.55, nt['1'][1]), (nt['1'][0] + 1.6, nt['1'][1])], nt['1'][2], 1.0, 'F.Cu')
via(nt['1'][0] + 1.6, nt['1'][1] - 0.6, 'GND_F'); via(nt['1'][0] + 1.6, nt['1'][1] + 0.6, 'GND_F')
track([(nt['1'][0] + 1.6, nt['1'][1] - 0.6), (nt['1'][0] + 1.6, nt['1'][1] + 0.6)], nt['1'][2], 1.0, 'F.Cu')

# key-sense divider (left edge): RAIL feed to the strip via, GND_F vias, divider node
kref = [pp['ref'] for pp in design.parts if pp['block'] == 'keysense']
r1, r2, rg_, c_ = [pads_of(r) for r in kref]
track([r1['1'][:2], (r1['1'][0], 9.6), (k[0] - 1.2, 9.6)], r1['1'][2], 0.3, 'F.Cu')
track([r1['2'][:2], r2['1'][:2]], r1['2'][2], 0.25, 'F.Cu')
track([r2['1'][:2], c_['1'][:2], rg_['1'][:2]], r1['2'][2], 0.25, 'F.Cu')
for pp in (r2['2'], c_['2']):
    track([pp[:2], (pp[0], pp[1] + 1.05)], pp[2], 0.4, 'F.Cu'); via(pp[0], pp[1] + 1.05, 'GND_F')
# rail capacitor next to the TVS
cr = [fp.GetReference() for fp in b.GetFootprints() if fp.GetValue() == '100nF' and {pd.GetNetname() for pd in fp.Pads()} == {'RAIL', 'GND_F'}][0]
cp_ = pads_of(cr)
track([cp_['1'][:2], (cp_['1'][0], 9.6)], cp_['1'][2], 0.4, 'F.Cu'); via(cp_['1'][0], 9.6, 'RAIL')
track([cp_['2'][:2], (cp_['2'][0], cp_['2'][1] + 1.05)], cp_['2'][2], 0.4, 'F.Cu'); via(cp_['2'][0], cp_['2'][1] + 1.05, 'GND_F')

# charge USB-C: EasyEDA's VBUS pads are custom shapes the autorouter can't see, so wire them here
usb = pads_of(ref_of('USB-C CHARGE'))
va, vb = usb['A4B9'], usb['B4A9']
xs = va[0] + 2.15
track([(va[0], va[1] - 0.15), (xs, va[1] - 0.15)], va[2], 0.3, 'F.Cu')
track([(vb[0], vb[1] + 0.1), (xs, vb[1] + 0.1)], vb[2], 0.25, 'F.Cu')
track([(xs, vb[1] + 0.1), (xs, va[1] - 0.15)], va[2], 0.3, 'F.Cu')
track([(xs, va[1] - 0.15), (xs, va[1] + 3.9), (xs - 3.3, va[1] + 3.9)], va[2], 0.4, 'F.Cu'); via(xs - 3.3, va[1] + 3.9, 'VBUS_C', 0.8, 0.4)
# CC2 escapes toward the connector front, then runs on B.Cu to the CH224A
cc2 = usb['B5']; ch = pads_of(ref_of('CH224A (20V)'))['6']
vx_ = cc2[0] + 1.5
track([cc2[:2], (vx_, cc2[1] + 0.12)], cc2[2], 0.2, 'F.Cu'); via(vx_, cc2[1] + 0.12, 'PD_CC2')
track([(vx_, cc2[1] + 0.12), (vx_ + 1.6, cc2[1] + 0.12), (vx_ + 1.6, ch[1] - 1.2), (ch[0] + 1.8, ch[1] - 1.2)], cc2[2], 0.2, 'B.Cu')
via(ch[0] + 1.8, ch[1] - 1.2, 'PD_CC2'); track([(ch[0] + 1.8, ch[1] - 1.2), (ch[0] + 0.6, ch[1] - 0.2), ch[:2]], cc2[2], 0.2, 'F.Cu')
# DP: tie the A6 and B6 contacts together under the connector on B.Cu
a6, b6 = usb['A6'], usb['B6']
for pp in (a6, b6):
    track([pp[:2], (pp[0] + 1.4, pp[1])], pp[2], 0.2, 'F.Cu'); via(pp[0] + 1.4, pp[1], 'PD_DP')
track([(a6[0] + 1.4, a6[1]), (b6[0] + 1.4, b6[1])], a6[2], 0.2, 'B.Cu')

# RAIL: KEY pin 2 -> strip under the firing headers (both outer layers + In2)
rail_strip = [(2.0, 0.8), (k2[0] + 2.6, 0.8), (k2[0] + 2.6, k2[1] + 2.6), (124.0, k2[1] + 2.6),
              (124.0, 10.6), (2.0, 10.6)]
for lay in ('B.Cu', 'In2.Cu'):
    zone(rail_strip, 'RAIL', lay, prio=4, thermal=False, name='RAIL_STRIP')
# F.Cu: only a short fat link from KEY pin 2 toward the strip (OUTB traces use F.Cu in the strip)
zone([(k2[0] - 2.6, k2[1] - 2.6), (k2[0] + 2.6, k2[1] - 2.6), (k2[0] + 2.6, k2[1] + 2.6), (k2[0] - 2.6, k2[1] + 2.6)],
     'RAIL', 'F.Cu', prio=5, thermal=False, name='RAIL_KEY')

# In1 ground split
GNDF_POLY = [(0.5, 0.5), (159.5, 0.5), (159.5, 99.5), (127.0, 99.5), (127.0, 49.0), (106.0, 49.0),
             (106.0, 38.0), (0.5, 38.0)]
GND_POLY = [(0.5, 38.6), (105.4, 38.6), (105.4, 49.6), (126.4, 49.6), (126.4, 99.5), (0.5, 99.5)]
zone(GNDF_POLY, 'GND_F', 'In1.Cu', prio=1, name='GND_F_PLANE')
zone(GND_POLY, 'GND', 'In1.Cu', prio=1, name='GND_PLANE')
# In2: 5 V everywhere below the rail strip
zone([(0.5, 11.4), (159.5, 11.4), (159.5, 99.5), (0.5, 99.5)], '+5V', 'In2.Cu', prio=0, name='5V_PLANE')
b.Save(dst)
