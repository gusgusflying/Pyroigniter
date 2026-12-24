# Builds the FB-16 board in KiCad from design.py: footprints, nets, placement, outline, holes, zones.
# Big parts go at fixed spots chosen for the enclosure (connectors on edges); small passives are
# packed automatically as close as possible to the pins they connect to.
import math, sys
import pcbnew
sys.path.insert(0, '/home/claude/fb16')
import design

W, H = 160.0, 100.0
OX, OY = 50.0, 50.0                    # board corner in KiCad coordinates
mm = pcbnew.FromMM
def P(x, y): return pcbnew.VECTOR2I(mm(OX + x), mm(OY + y))

board = pcbnew.BOARD()
board.SetCopperLayerCount(4)
ds = board.GetDesignSettings()
ds.m_TrackMinWidth = mm(0.15)
ds.m_MinClearance = mm(0.1)
ds.m_ViasMinSize = mm(0.6)
ds.m_MinThroughDrill = mm(0.3)
ds.m_CopperEdgeClearance = mm(0.3)
ds.m_HoleClearance = mm(0.15)
ds.m_HoleToHoleMin = mm(0.3)
ds.m_SolderMaskMinWidth = mm(0)

# ---------------------------------------------------------------- nets and net classes
netobj = {}
def net(name):
    if name not in netobj:
        ni = pcbnew.NETINFO_ITEM(board, name)
        board.Add(ni)
        netobj[name] = ni
    return netobj[name]

HI = {'BATP', 'BATF', 'RAIL', 'GND_F'} | {f'OUTB{n}' for n in range(1, 17)} | {f'DRN{n}' for n in range(1, 17)}
PWR = {'+5V', '+3V3', '3V3C', 'VSW', 'VLOG', 'H5V', 'UVC_VBUS', 'VCHG', 'VBUS_C', 'CHG_SW', 'CHG_CS', 'BUCK_SW',
       'GND', 'BAL_D1', 'BAL_D2', 'BAL_D3', 'CELL1', 'CELL2'}

def add_class(name, width, clearance, members, via=0.6, drill=0.3):
    nc = pcbnew.NETCLASS(name)
    nc.SetTrackWidth(mm(width)); nc.SetClearance(mm(clearance))
    nc.SetViaDiameter(mm(via)); nc.SetViaDrill(mm(drill))
    ds.m_NetSettings.m_NetClasses[name] = nc
    for m in members:
        ds.m_NetSettings.m_NetClassPatternAssignments.push_back(pcbnew.NETCLASS_PATTERN_ASSIGNMENT(m, name)) if False else None
    return nc

dflt = ds.m_NetSettings.m_DefaultNetClass
dflt.SetTrackWidth(mm(0.2)); dflt.SetClearance(mm(0.18)); dflt.SetViaDiameter(mm(0.6)); dflt.SetViaDrill(mm(0.3))

# ---------------------------------------------------------------- custom footprints
def make_heltec():
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID('fb16', 'HELTEC_V3_SOCKETS'))
    for side, x in (('L', -11.43), ('R', 11.43)):
        for k in range(1, 19):
            pad = pcbnew.PAD(fp)
            pad.SetNumber(f'{side}{k}')
            pad.SetAttribute(pcbnew.PAD_ATTRIB_PTH)
            pad.SetShape(pcbnew.PAD_SHAPE_RECT if k == 1 else pcbnew.PAD_SHAPE_CIRCLE)
            pad.SetSize(pcbnew.VECTOR2I(mm(1.7), mm(1.7)))
            pad.SetDrillSize(pcbnew.VECTOR2I(mm(1.0), mm(1.0)))
            pad.SetLayerSet(pad.PTHMask())
            v = pcbnew.VECTOR2I(mm(x), mm(21.59 - (k - 1) * 2.54)); pad.SetPos0(v); pad.SetPosition(v)
            fp.Add(pad)
    # module outline 25.5 x 50.2, USB-C at the +y end
    def line(a, b, layer, w=0.12):
        s = pcbnew.FP_SHAPE(fp); s.SetShape(pcbnew.SHAPE_T_SEGMENT)
        s.SetStart0(pcbnew.VECTOR2I(mm(a[0]), mm(a[1]))); s.SetEnd0(pcbnew.VECTOR2I(mm(b[0]), mm(b[1]))); s.SetDrawCoord()
        s.SetLayer(layer); s.SetWidth(mm(w)); fp.Add(s)
    pts = [(-12.75, -25.1), (12.75, -25.1), (12.75, 25.1), (-12.75, 25.1)]
    for i in range(4):
        line(pts[i], pts[(i + 1) % 4], pcbnew.F_SilkS)
        line(pts[i], pts[(i + 1) % 4], pcbnew.F_CrtYd, 0.05)
    line((-4.5, 25.1), (-4.5, 21.0), pcbnew.F_SilkS); line((4.5, 25.1), (4.5, 21.0), pcbnew.F_SilkS)
    line((-4.5, 21.0), (4.5, 21.0), pcbnew.F_SilkS)
    for txt, pos, size in (('HELTEC V3  (OLED UP)', (0, -2), 1.5), ('USB-C', (0, 23), 1.0),
                           ('J3 pin1', (-8.5, 21.6), 0.8), ('J2 pin1', (8.5, 21.6), 0.8)):
        t = pcbnew.FP_TEXT(fp); t.SetText(txt); t.SetLayer(pcbnew.F_SilkS)
        t.SetPos0(pcbnew.VECTOR2I(mm(pos[0]), mm(pos[1]))); t.SetDrawCoord()
        t.SetTextSize(pcbnew.VECTOR2I(mm(size), mm(size))); t.SetTextThickness(mm(size * 0.15)); fp.Add(t)
    return fp

def make_nettie():
    fp = pcbnew.FOOTPRINT(board)
    fp.SetFPID(pcbnew.LIB_ID('fb16', 'NetTie_STAR'))
    for i, x in ((1, -0.45), (2, 0.45)):
        pad = pcbnew.PAD(fp); pad.SetNumber(str(i)); pad.SetAttribute(pcbnew.PAD_ATTRIB_SMD)
        pad.SetShape(pcbnew.PAD_SHAPE_RECT); pad.SetSize(pcbnew.VECTOR2I(mm(1.2), mm(3.0)))
        pad.SetLayerSet(pcbnew.LSET(pcbnew.F_Cu)); v = pcbnew.VECTOR2I(mm(x), 0); pad.SetPos0(v); pad.SetPosition(v); fp.Add(pad)
    fp.AddNetTiePadGroup('1,2')
    fp.SetAttributes(pcbnew.FP_EXCLUDE_FROM_BOM | pcbnew.FP_EXCLUDE_FROM_POS_FILES)
    return fp

def load_fp(lib, name):
    if lib == 'custom':
        return make_heltec() if name == 'HELTEC_V3' else make_nettie()
    path = '/home/claude/fb16/lib/fb16.pretty' if lib == 'fb16' else f'/usr/share/kicad/footprints/{lib}.pretty'
    fp = pcbnew.FootprintLoad(path, name)
    if fp is None:
        raise RuntimeError(f'missing footprint {lib}:{name}')
    return fp

# ---------------------------------------------------------------- create footprints
FP = {}
for p in design.parts:
    fp = load_fp(*p['fp'])
    fp.SetReference(p['ref']); fp.SetValue(p['value'])
    if p['lcsc']:
        fp.SetProperty('LCSC', p['lcsc'].replace('x2', ''))
    for pad in fp.Pads():
        n = p['pads'].get(pad.GetNumber())
        if n:
            pad.SetNet(net(n))
    fp.Reference().SetTextSize(pcbnew.VECTOR2I(mm(0.8), mm(0.8))); fp.Reference().SetTextThickness(mm(0.12))
    fp.Value().SetVisible(False)
    for pad in fp.Pads():
        # EasyEDA marks plastic locating pegs as plated holes with no ring: make them real NPTH
        if pad.GetAttribute() == pcbnew.PAD_ATTRIB_PTH and pad.GetSize().x <= pad.GetDrillSize().x and not pad.GetNumber():
            pad.SetAttribute(pcbnew.PAD_ATTRIB_NPTH); pad.SetLayerSet(pad.UnplatedHoleMask())
    if 'USB-C' in p['value']:
        fp.SetLocalClearance(mm(0.1))          # 0.5 mm pitch receptacle pads sit 0.1 mm apart
    board.Add(fp)
    FP[p['ref']] = (fp, p)

def by_value(v, nth=0):
    hits = [r for r, (f, p) in FP.items() if p['value'] == v]
    return hits[nth]

# ---------------------------------------------------------------- placement
placed = set()
def put(r, x, y, rot=0, side='F'):
    fp, _ = FP[r]
    fp.SetOrientationDegrees(rot)
    fp.SetPosition(P(x, y))
    if side == 'B':
        fp.Flip(fp.GetPosition(), False)
    placed.add(r)

# firing headers along the top edge: channel n uses pins A (RAIL) and B (OUTBn)
X0 = {0: 10.0, 1: 68.0}
for j in range(2):
    r = by_value(f'FIRE {j*8+1}-{j*8+8}')
    put(r, X0[j] + 26.25, 4.5)
fire = [r for r, (f, p) in FP.items() if p['block'] == 'fire' and not p['value'].startswith('FIRE')]
fire.sort(key=lambda r: list(FP).index(r))
for n in range(16):
    j, k = divmod(n, 8)
    xb = X0[j] + 7 * k + 3.5                     # x of this channel's B pin
    rl, q, rg, rpd, rs1, rs2 = fire[n * 6:(n + 1) * 6]
    put(rl, xb - 1.0, 15.0, 270)                 # 2 ohm 2512, OUTB end up
    put(q, xb - 1.0, 22.8, 270)                  # drain up, gate/source down
    put(rpd, xb - 2.2, 27.2, 270)                # gate end up, GND_F end down
    put(rg, xb + 0.2, 27.2, 90)                  # gate end up, shift-register end down
    put(rs1, xb + 2.4, 13.0, 270)                # sense divider beside the 2512: OUTB top
    put(rs2, xb + 2.4, 16.5, 270)                # SNS top, GND_F bottom

# power entry, top right / right edge
put(by_value('KEY in/out'), 136.0, 7.0, 180)
put(by_value('20A ATO holder'), 137.0, 21.5, 0)
put(by_value('XT60 battery'), 148.5, 37.0, 270)
put(by_value('3S balance'), 155.5, 55.0, 90)
put(by_value('RAIL LED'), 148.5, 4.5, 0)
put(by_value('POWER SW'), 148.5, 13.0, 0)
put(by_value('2A polyfuse'), 152.0, 20.0, 90)
put(by_value('SMBJ15A', 0), 138.0, 28.0, 180)
put(by_value('SMBJ15A', 1), 5.5, 14.5, 270)
put('NT1', 128.6, 51.0, 180)
c_rail = [r for r, (f, p) in FP.items() if p['value'] == '100nF' and set(p['pads'].values()) == {'RAIL', 'GND_F'}][0]
put(c_rail, 8.3, 15.0, 270)
ks = [r for r, (f, p) in FP.items() if p['block'] == 'keysense']     # key-sense divider beside the rail TVS
put(ks[0], 2.5, 22.0, 270); put(ks[1], 2.5, 25.5, 270); put(ks[2], 7.0, 25.5, 270); put(ks[3], 4.7, 25.5, 270)

# Heltec: horizontal along the bottom-left, USB-C out the left edge
put(by_value('Heltec V3 (2x PM254-1-18-Z-8.5)'), 25.6, 85.0, 270)

# logic
put(by_value('74HC595', 0), 36.0, 42.0, 0)
put(by_value('74HC595', 1), 92.0, 42.0, 0)
put(by_value('CD74HC4067'), 64.0, 44.0, 0)
put(by_value('TCA9555 0x20'), 66.0, 60.0, 0)
put(by_value('TCA9555 0x21'), 112.0, 57.0, 0)
put(by_value('ADS1115 0x48'), 31.0, 62.0, 0)
put(by_value('LEDS 1-8'), 60.0, 67.5, 0)
put(by_value('LEDS 9-16'), 86.5, 67.5, 180)
put(by_value('STATUS (5V BOARD ARMED)'), 105.5, 67.5, 0)
put(by_value('AUX'), 121.0, 67.5, 0)
put(by_value('LCD (GND VCC SCL SDA)'), 4.5, 45.0, 270)
put(by_value('BUZZER'), 4.5, 55.5, 270)

# power supplies, centre-left
put(by_value('TPS54302'), 16.0, 43.0, 0)
put(by_value('10uH 4.5A'), 24.0, 52.0, 0)
put(by_value('SS34'), 36.0, 52.0, 0)
put(by_value('AMS1117-3.3'), 46.0, 53.0, 0)
put(by_value('PWR LED'), 13.0, 66.0, 0)

# camera block, bottom middle; module antenna over the bottom edge
put(by_value('ESP32-S3-WROOM-1-N16R8'), 112.0, 82.5, 180)
put(by_value('AMS1117-3.3 (cam)'), 92.0, 76.0, 0)
put(by_value('USB-A CAMERA'), 64.0, 88.8, 0)
put(by_value('microSD'), 82.0, 88.0, 0)
put(by_value('USB-C CAM PROG'), 96.0, 95.2, 0)
put(by_value('CH340C'), 98.0, 87.0, 90)
put(by_value('CAM RESET'), 101.0, 60.0, 0)
put(by_value('CAM BOOT'), 101.0, 53.5, 0)
put(by_value('0.5A polyfuse'), 54.0, 80.0, 90)

# charger, bottom right; USB-C on the right edge
put(by_value('USB-C CHARGE'), 155.2, 85.0, 90)
put(by_value('CH224A (20V)'), 147.0, 79.0, 0)
put(by_value('CN3763'), 146.0, 70.0, 0)
put(by_value('AO4435'), 138.0, 64.0, 0)
put(by_value('33uH 3A'), 136.5, 90.0, 0)
put(by_value('60mΩ (2A)'), 147.0, 60.0, 0)
put(by_value('SS54', 0), 147.5, 95.5, 0)
put(by_value('SS54', 1), 133.0, 68.0, 90)
bal = [r for r, (f, p) in FP.items() if p['block'] == 'balance']
# keep it simple: balancer bleed resistors in a column left of the XT60
for k in range(3):
    u, rr, cc, q, rb = bal[k * 5:(k + 1) * 5]
    yy = 34.0 + k * 5.0
    put(u, 112.0, yy, 0)
    put(q, 117.0, yy, 0)
    put(rb, 126.0, yy, 0)

HOLES = [(4.0, 4.0), (156.0, 4.0), (4.0, 65.0), (156.0, 96.0), (64.5, 36.0), (126.0, 96.0)]

# ---------------------------------------------------------------- auto-pack small parts
BIG = {'GND', 'GND_F', '+3V3', '+5V', '3V3C', 'RAIL', 'BATP', 'VSW'}
occ = []
def rect_of(fp, m=0.25):
    bb = fp.GetBoundingBox(False, False)
    return (pcbnew.ToMM(bb.GetLeft()) - OX - m, pcbnew.ToMM(bb.GetTop()) - OY - m,
            pcbnew.ToMM(bb.GetRight()) - OX + m, pcbnew.ToMM(bb.GetBottom()) - OY + m)
def hits(r):
    for o in occ:
        if r[0] < o[2] and r[2] > o[0] and r[1] < o[3] and r[3] > o[1]:
            return True
    return False
for r in placed:
    occ.append(rect_of(FP[r][0], 0.15))
for (x, y) in HOLES:
    occ.append((x - 3.6, y - 3.6, x + 3.6, y + 3.6))
occ.append((102.5, 93.0, 121.5, 100.0))           # antenna keepout
occ.append((124.4, 49.4, 130.2, 52.6))            # star-ground stub next to NT1
# keep the area under the Heltec clear (it sits on 8.5 mm sockets but leave room for fingers/probes)
padpos = {}
def refresh_padpos(r):
    fp, p = FP[r]
    for pad in fp.Pads():
        n = pad.GetNetname()
        if n and n not in BIG:
            padpos.setdefault(n, []).append((pcbnew.ToMM(pad.GetPosition().x) - OX, pcbnew.ToMM(pad.GetPosition().y) - OY))
for r in placed:
    refresh_padpos(r)
todo = [r for r in FP if r not in placed]
# place parts with the most specific connections first
def target(r):
    fp, p = FP[r]
    pts = []
    for n in set(p['pads'].values()):
        if n not in BIG:
            pts += padpos.get(n, [])
    if not pts:
        for n in set(p['pads'].values()):
            pts += [(pcbnew.ToMM(q.GetPosition().x) - OX, pcbnew.ToMM(q.GetPosition().y) - OY)
                    for rr in placed for q in FP[rr][0].Pads() if q.GetNetname() == n][:6]
    if not pts:
        return None
    return (sum(a for a, b in pts) / len(pts), sum(b for a, b in pts) / len(pts))
changed = True
while todo:
    todo.sort(key=lambda r: target(r) is None)
    r = todo.pop(0)
    t = target(r) or (80, 50)
    fp = FP[r][0]
    done = False
    for rad in [i * 0.5 for i in range(0, 120)]:
        steps = max(1, int(2 * math.pi * rad / 0.6))
        for s_ in range(steps):
            ang = 2 * math.pi * s_ / steps
            x, y = t[0] + rad * math.cos(ang), t[1] + rad * math.sin(ang)
            for rot in (0, 90):
                fp.SetOrientationDegrees(rot); fp.SetPosition(P(x, y))
                rc = rect_of(fp, 0.12)
                if rc[0] < 0.8 or rc[1] < 0.8 or rc[2] > W - 0.8 or rc[3] > H - 0.8:
                    continue
                if rc[1] < 37.5 and rc[0] < 126.0:
                    continue                       # keep logic parts out of the firing area
                nets_ = set(FP[r][1]['pads'].values())
                cx_, cy_ = (rc[0] + rc[2]) / 2, (rc[1] + rc[3]) / 2
                in_f = (cy_ < 38.0) or (cx_ > 106.0 and cy_ < 49.0) or (cx_ > 127.0)
                if 'GND' in nets_ and (in_f or (cx_ > 125.5 and cy_ > 48.5)):
                    continue
                if 'GND_F' in nets_ and 'GND' not in nets_ and not in_f:
                    continue
                if not hits(rc):
                    occ.append(rc); placed.add(r); refresh_padpos(r); done = True
                    break
            if done: break
        if done: break
    if not done:
        print('could not place', r)

# ---------------------------------------------------------------- outline, holes, keepouts
def edge(a, b):
    s = pcbnew.PCB_SHAPE(board); s.SetShape(pcbnew.SHAPE_T_SEGMENT)
    s.SetStart(P(*a)); s.SetEnd(P(*b)); s.SetLayer(pcbnew.Edge_Cuts); s.SetWidth(mm(0.1)); board.Add(s)
R_C = 3.0
corners = [(0, 0), (W, 0), (W, H), (0, H)]
edge((R_C, 0), (W - R_C, 0)); edge((W, R_C), (W, H - R_C)); edge((W - R_C, H), (R_C, H)); edge((0, H - R_C), (0, R_C))
for cx, cy, sa in ((R_C, R_C, 180), (W - R_C, R_C, 270), (W - R_C, H - R_C, 0), (R_C, H - R_C, 90)):
    a = pcbnew.PCB_SHAPE(board); a.SetShape(pcbnew.SHAPE_T_ARC); a.SetLayer(pcbnew.Edge_Cuts); a.SetWidth(mm(0.1))
    a.SetCenter(P(cx, cy))
    st = (cx + R_C * math.cos(math.radians(sa)), cy + R_C * math.sin(math.radians(sa)))
    a.SetStart(P(*st)); a.SetArcAngleAndEnd(pcbnew.EDA_ANGLE(90, pcbnew.DEGREES_T), True)
    board.Add(a)

HOLES = [(4.0, 4.0), (156.0, 4.0), (4.0, 65.0), (156.0, 96.0), (64.5, 36.0), (126.0, 96.0)]
for i, (x, y) in enumerate(HOLES, 1):
    fp = pcbnew.FootprintLoad('/usr/share/kicad/footprints/MountingHole.pretty', 'MountingHole_3.2mm_M3')
    fp.SetReference(f'H{i}'); fp.Value().SetVisible(False); fp.Reference().SetVisible(False)
    fp.SetPosition(P(x, y)); board.Add(fp)

def rule_area(pts, name, tracks=True, vias=True, pour=True):
    z = pcbnew.ZONE(board)
    z.SetIsRuleArea(True); z.SetDoNotAllowTracks(tracks); z.SetDoNotAllowVias(vias)
    z.SetDoNotAllowCopperPour(pour); z.SetDoNotAllowPads(False); z.SetDoNotAllowFootprints(False)
    ls = pcbnew.LSET()
    for l in (pcbnew.F_Cu, pcbnew.In1_Cu, pcbnew.In2_Cu, pcbnew.B_Cu): ls.AddLayer(l)
    z.SetLayerSet(ls); z.SetZoneName(name)
    ol = z.Outline(); ol.NewOutline()
    for x, y in pts: ol.Append(mm(OX + x), mm(OY + y))
    board.Add(z)

# antenna keepout: the module is rotated 180, antenna region is its last ~6.6 mm toward the edge
rule_area([(102.5, 93.0), (121.5, 93.0), (121.5, 100.0), (102.5, 100.0)], 'ANTENNA KEEPOUT')

board.Save('/home/claude/fb16/kicad/fb16_placed.kicad_pcb')
print('unplaced:', [r for r in FP if r not in placed])
