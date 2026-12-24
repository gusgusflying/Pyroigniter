# Plane fan-out: gives every surface-mount pad on a plane net (GND, GND_F, +5V) its own short stub and via
# down to the matching inner plane, before autorouting. Freerouting treats plane nets as already connected,
# so without this those pads would only reach the plane through the outer pours.
import sys, math, pcbnew
mm = pcbnew.FromMM; OX, OY = 50.0, 50.0
src, dst = sys.argv[1], sys.argv[2]
b = pcbnew.LoadBoard(src)
pcbnew.ZONE_FILLER(b).Fill(b.Zones())
PLANES = {}
for z in b.Zones():
    if z.GetIsRuleArea(): continue
    ln = b.GetLayerName(z.GetLayer())
    if ln in ('In1.Cu', 'In2.Cu'):
        PLANES.setdefault(z.GetNetname(), []).append(z.GetFilledPolysList(z.GetLayer()))
keepouts = [z for z in b.Zones() if z.GetIsRuleArea()]
VIA_D, VIA_DR, CLR = 0.6, 0.3, 0.2
obst = []   # (x0,y0,x1,y1,netname) in mm, absolute
holes = [(pcbnew.ToMM(t.GetPosition().x), pcbnew.ToMM(t.GetPosition().y)) for t in b.GetTracks() if t.GetClass() == 'PCB_VIA']
for fp in b.GetFootprints():
    for p in fp.Pads():
        if p.GetDrillSize().x > 0: holes.append((pcbnew.ToMM(p.GetPosition().x), pcbnew.ToMM(p.GetPosition().y)))
for fp in b.GetFootprints():
    for p in fp.Pads():
        bb = p.GetBoundingBox()
        obst.append((pcbnew.ToMM(bb.GetLeft()), pcbnew.ToMM(bb.GetTop()), pcbnew.ToMM(bb.GetRight()), pcbnew.ToMM(bb.GetBottom()), p.GetNetname()))
for t in b.GetTracks():
    bb = t.GetBoundingBox()
    obst.append((pcbnew.ToMM(bb.GetLeft()), pcbnew.ToMM(bb.GetTop()), pcbnew.ToMM(bb.GetRight()), pcbnew.ToMM(bb.GetBottom()), t.GetNetname()))
def free(x0, y0, x1, y1, net):
    clr = 0.31 if net == 'GND_F' else CLR
    for o in obst:
        if o[4] == net: continue
        if x0 < o[2] + clr and x1 > o[0] - clr and y0 < o[3] + clr and y1 > o[1] - clr:
            return False
    return True
def seg_box(ax, ay, bx, by, w):
    return min(ax, bx) - w / 2, min(ay, by) - w / 2, max(ax, bx) + w / 2, max(ay, by) + w / 2
edge = b.GetBoardEdgesBoundingBox()
EX0, EY0, EX1, EY1 = (pcbnew.ToMM(edge.GetLeft()) + 0.8, pcbnew.ToMM(edge.GetTop()) + 0.8,
                      pcbnew.ToMM(edge.GetRight()) - 0.8, pcbnew.ToMM(edge.GetBottom()) - 0.8)
made = miss = 0
misses = []
for fp in b.GetFootprints():
    for p in fp.Pads():
        net = p.GetNetname()
        if net not in ('GND', 'GND_F', '+5V') or p.GetAttribute() != pcbnew.PAD_ATTRIB_SMD or fp.GetReference() == 'NT1':
            continue
        if net == 'GND_F' and any(t.GetNetname() == 'GND_F' and t.IsLocked() and t.GetClass() == 'PCB_TRACK'
                                  and (t.GetStart() == p.GetPosition() or t.GetEnd() == p.GetPosition()) for t in b.GetTracks()):
            continue                                      # firing channels already have their vias
        px, py = pcbnew.ToMM(p.GetPosition().x), pcbnew.ToMM(p.GetPosition().y)
        bb = p.GetBoundingBox()
        hw = (pcbnew.ToMM(bb.GetWidth())) / 2; hh = (pcbnew.ToMM(bb.GetHeight())) / 2
        w = min(0.4 if net != '+5V' else 0.5, 2 * min(hw, hh))
        done = False
        for dist in (0.55, 0.8, 1.1, 1.5, 2.0):
            for ang in range(0, 360, 30):
                a = math.radians(ang)
                vx = px + math.cos(a) * (hw + dist); vy = py + math.sin(a) * (hh + dist)
                if not (EX0 < vx < EX1 and EY0 < vy < EY1): continue
                v = pcbnew.VECTOR2I(mm(vx), mm(vy))
                if not any(poly.Contains(v) for poly in PLANES.get(net, [])): continue
                if any(z.Outline().Contains(v) for z in keepouts): continue
                r = VIA_D / 2
                if any((vx - hx) ** 2 + (vy - hy) ** 2 < 0.95 ** 2 for hx, hy in holes): continue
                if not free(vx - r, vy - r, vx + r, vy + r, net): continue
                # stub leaves the pad from its edge, so only the part outside the pad must be clear
                ex = px + math.cos(a) * hw; ey = py + math.sin(a) * hh
                if not free(*seg_box(ex, ey, vx, vy, w), net): continue
                t = pcbnew.PCB_TRACK(b); t.SetStart(p.GetPosition()); t.SetEnd(v); t.SetWidth(mm(w))
                t.SetLayer(p.GetLayerSet().Seq()[0]); t.SetNet(p.GetNet()); t.SetLocked(True); b.Add(t)
                vi = pcbnew.PCB_VIA(b); vi.SetPosition(v); vi.SetWidth(mm(VIA_D)); vi.SetDrill(mm(VIA_DR))
                vi.SetViaType(pcbnew.VIATYPE_THROUGH); vi.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu); vi.SetNet(p.GetNet())
                vi.SetLocked(True); b.Add(vi)
                holes.append((vx, vy)); obst.append((vx - r, vy - r, vx + r, vy + r, net)); obst.append((*seg_box(ex, ey, vx, vy, w), net))
                done = True; made += 1
                break
            if done: break
        if not done:
            miss += 1; misses.append(f"{fp.GetReference()}.{p.GetNumber()}({net})")
print('fan-out vias', made, 'missed', miss, misses)
pcbnew.ZONE_FILLER(b).Fill(b.Zones())
b.Save(dst)
