# Small two-layer grid router for the last few connections Freerouting left open.
# It rasterises the copper of every other net on F.Cu and B.Cu (pours left out: they refill around the
# new track), grows that copper by clearance + half the track width, and runs A* with a cost for vias.
import heapq, math, os, subprocess, sys
import numpy as np, cv2, pcbnew
OX, OY = 50.0, 50.0
RES = 0.05                    # mm per cell
W_MM, H_MM = 160.0, 100.0

def raster(board_path, layer, tmp):
    svg = f'{tmp}/{layer}.svg'
    subprocess.run(['kicad-cli', 'pcb', 'export', 'svg', '--layers', layer + ',Edge.Cuts', '--black-and-white',
                    '--exclude-drawing-sheet', '--page-size-mode', '2', '-o', svg, board_path], check=True, capture_output=True)
    import cairosvg
    png = svg[:-4] + '.png'
    cairosvg.svg2png(url=svg, write_to=png, output_width=int(W_MM / RES), output_height=int(H_MM / RES), background_color='white')
    img = cv2.imread(png, cv2.IMREAD_GRAYSCALE)
    return (img < 128).astype(np.uint8)

def route(b, net, a, z, width, clearance=0.2, via_d=0.6, via_cost=40, layers_start=('F.Cu',), layers_end=('F.Cu',), box=None,
          board_path=None, tmp='/tmp/mr'):
    """a, z: (x, y) board mm. Returns list of (layer, [(x,y)...]) segments and via points, or None."""
    os.makedirs(tmp, exist_ok=True)
    # board copy without zones and without this net's copper, rasterised per layer
    nb = pcbnew.LoadBoard(board_path)
    mine = [t for t in nb.GetTracks() if t.GetNetname() == net]
    pours = [zn for zn in nb.Zones() if not zn.GetIsRuleArea()]
    for t in mine: nb.Remove(t)
    for zn in pours: nb.Remove(zn)
    for fp in nb.GetFootprints():
        for p in fp.Pads():
            if p.GetNetname() == net:
                p.SetSize(pcbnew.VECTOR2I(1, 1)); p.SetShape(pcbnew.PAD_SHAPE_CIRCLE)
                if p.GetAttribute() == pcbnew.PAD_ATTRIB_PTH: p.SetDrillSize(pcbnew.VECTOR2I(1, 1))
    tmpb = f'{tmp}/b.kicad_pcb'; nb.Save(tmpb)
    grids = {}
    for lay in ('F.Cu', 'B.Cu'):
        g = raster(tmpb, lay, tmp)
        for fp in nb.GetFootprints():          # plated pads of other nets exist on both layers: draw them solid
            for p in fp.Pads():
                if p.GetNetname() != net and p.GetAttribute() == pcbnew.PAD_ATTRIB_PTH:
                    x = pcbnew.ToMM(p.GetPosition().x) - OX; y = pcbnew.ToMM(p.GetPosition().y) - OY
                    rr = max(pcbnew.ToMM(p.GetSize().x), pcbnew.ToMM(p.GetSize().y)) / 2
                    cv2.circle(g, (int(x / RES), int(y / RES)), int(rr / RES) + 1, 1, -1)
        r = int(math.ceil((clearance + width / 2) / RES))
        k = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * r + 1, 2 * r + 1))
        grids[lay] = cv2.dilate(g, k)
    # holes of other nets block vias on all layers; drills block tracks too (hole clearance)
    viablock = np.maximum(grids['F.Cu'], grids['B.Cu'])
    rv = int(math.ceil((via_d / 2 - width / 2) / RES))
    if rv > 0:
        kv = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (2 * rv + 1, 2 * rv + 1))
        viablock = cv2.dilate(viablock, kv)
    # existing holes (any net) need 0.3 mm hole-to-hole
    for t in nb.GetTracks():
        if t.GetClass() == 'PCB_VIA':
            x = pcbnew.ToMM(t.GetPosition().x) - OX; y = pcbnew.ToMM(t.GetPosition().y) - OY
            cv2.circle(viablock, (int(x / RES), int(y / RES)), int((via_d + 0.35) / RES), 1, -1)
    for fp in nb.GetFootprints():
        for p in fp.Pads():
            if p.GetDrillSize().x > 2:
                x = pcbnew.ToMM(p.GetPosition().x) - OX; y = pcbnew.ToMM(p.GetPosition().y) - OY
                cv2.circle(viablock, (int(x / RES), int(y / RES)), int((pcbnew.ToMM(p.GetDrillSize().x) / 2 + via_d / 2 + 0.3) / RES), 1, -1)
    for zn in b.Zones():
        if zn.GetIsRuleArea():
            ol = zn.Outline()
            pts = np.array([[(pcbnew.ToMM(ol.CVertex(i).x) - OX) / RES, (pcbnew.ToMM(ol.CVertex(i).y) - OY) / RES] for i in range(ol.FullPointCount())], np.int32)
            for lay in grids: cv2.fillPoly(grids[lay], [pts], 1)
            cv2.fillPoly(viablock, [pts], 1)
    # free a small disc at both ends so the route can reach its pads
    def free_end(p, lays):
        for lay in lays:
            cv2.circle(grids[lay], (int(p[0] / RES), int(p[1] / RES)), int((width / 2 + 0.25) / RES), 0, -1)
    free_end(a, layers_start); free_end(z, layers_end)
    x0, y0, x1, y1 = box if box else (0, 0, W_MM, H_MM)
    gx0, gy0, gx1, gy1 = int(x0 / RES), int(y0 / RES), int(x1 / RES), int(y1 / RES)
    L = ['F.Cu', 'B.Cu']
    blk = [grids[l][gy0:gy1, gx0:gx1] for l in L]; vb = viablock[gy0:gy1, gx0:gx1]
    H, Wd = blk[0].shape
    def cell(p): return int(p[1] / RES) - gy0, int(p[0] / RES) - gx0
    sa, sz = cell(a), cell(z)
    start = [(0 if l == 'F.Cu' else 1, sa[0], sa[1]) for l in layers_start]
    goals = {(0 if l == 'F.Cu' else 1, sz[0], sz[1]) for l in layers_end}
    dist = {}; prev = {}; pq = []
    for s in start: dist[s] = 0; heapq.heappush(pq, (0, s))
    nbrs = [(-1, 0, 1), (1, 0, 1), (0, -1, 1), (0, 1, 1), (-1, -1, 1.414), (-1, 1, 1.414), (1, -1, 1.414), (1, 1, 1.414)]
    found = None
    while pq:
        d, s = heapq.heappop(pq)
        if d > dist.get(s, 1e18): continue
        if s in goals: found = s; break
        l, r_, c_ = s
        h_ = math.hypot(r_ - sz[0], c_ - sz[1])
        for dr, dc, w in nbrs:
            rr, cc = r_ + dr, c_ + dc
            if 0 <= rr < H and 0 <= cc < Wd and not blk[l][rr, cc]:
                ns = (l, rr, cc); nd = d + w
                if nd < dist.get(ns, 1e18): dist[ns] = nd; prev[ns] = s; heapq.heappush(pq, (nd, ns))
        if not vb[r_, c_]:
            ns = (1 - l, r_, c_); nd = d + via_cost
            if not blk[1 - l][r_, c_] and nd < dist.get(ns, 1e18): dist[ns] = nd; prev[ns] = s; heapq.heappush(pq, (nd, ns))
    if not found: return None
    path = [found]
    while path[-1] in prev: path.append(prev[path[-1]])
    path.reverse()
    # convert to segments (merge straight runs) and vias
    segs, vias = [], []
    cur_l = path[0][0]; pts = [path[0]]
    for p in path[1:]:
        if p[0] != cur_l:
            segs.append((L[cur_l], pts)); vias.append(pts[-1]); cur_l = p[0]; pts = [p]
        else: pts.append(p)
    segs.append((L[cur_l], pts))
    def mm_(p): return ((p[2] + gx0) * RES, (p[1] + gy0) * RES)
    out = []
    for lay, pts in segs:
        simp = [pts[0]]
        for i in range(1, len(pts) - 1):
            d1 = (pts[i][1] - simp[-1][1], pts[i][2] - simp[-1][2]); d2 = (pts[i + 1][1] - pts[i][1], pts[i + 1][2] - pts[i][2])
            if d1[0] * d2[1] - d1[1] * d2[0] != 0 or (d1[0] * d2[0] + d1[1] * d2[1]) < 0: simp.append(pts[i])
        simp.append(pts[-1])
        out.append((lay, [mm_(p) for p in simp]))
    return out, [mm_(v) for v in vias]

def apply(b, net, result, width, via_d=0.6, via_dr=0.3, a=None, z=None):
    segs, vias = result
    ni = b.FindNet(net)
    lid = {'F.Cu': pcbnew.F_Cu, 'B.Cu': pcbnew.B_Cu}
    def P(x, y): return pcbnew.VECTOR2I(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))
    for i, (lay, pts) in enumerate(segs):
        if i == 0 and a: pts = [a] + pts
        if i == len(segs) - 1 and z: pts = pts + [z]
        for p, q in zip(pts, pts[1:]):
            if p == q: continue
            t = pcbnew.PCB_TRACK(b); t.SetStart(P(*p)); t.SetEnd(P(*q)); t.SetWidth(pcbnew.FromMM(width))
            t.SetLayer(lid[lay]); t.SetNet(ni); t.SetLocked(True); b.Add(t)
    for x, y in vias:
        v = pcbnew.PCB_VIA(b); v.SetPosition(P(x, y)); v.SetWidth(pcbnew.FromMM(via_d)); v.SetDrill(pcbnew.FromMM(via_dr))
        v.SetViaType(pcbnew.VIATYPE_THROUGH); v.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu); v.SetNet(ni); v.SetLocked(True); b.Add(v)
