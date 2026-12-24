# Finishes the connections Freerouting left open, using the small grid router, then stitches the BATF copper.
import sys, pcbnew
sys.path.insert(0, '/home/claude/fb16')
import minirouter as mr
src, dst = sys.argv[1], sys.argv[2]
b = pcbnew.LoadBoard(src)
def pad(ref, num):
    p = [q for q in b.FindFootprintByReference(ref).Pads() if q.GetNumber() == num][0]
    return pcbnew.ToMM(p.GetPosition().x) - 50, pcbnew.ToMM(p.GetPosition().y) - 50
jobs = [
    # net, from, to, width, clearance, start layers, end layers, search box
    ('BATP', pad('R132', '2'), pad('J1', '3'), 1.2, 0.38, ('F.Cu',), ('F.Cu', 'B.Cu'), (124, 22, 160, 68)),
]
import json, subprocess
for net, a, z, w, clr, ls, le, box in jobs:
    vd = 0.8 if w > 0.5 else 0.6
    job = dict(board=src, net=net, a=a, z=z, w=w, clr=clr, via_d=vd, ls=ls, le=le, box=box)
    out = subprocess.run([sys.executable, '/home/claude/fb16/mr_cli.py', json.dumps(job)], capture_output=True, text=True).stdout
    line = [l for l in out.splitlines() if l.startswith('RESULT')]
    res = json.loads(line[0][6:]) if line else None
    if not res:
        print('NO ROUTE', net); continue
    res = ([(l, [tuple(p) for p in pts]) for l, pts in res[0]], [tuple(v) for v in res[1]])
    mr.apply(b, net, res, w, via_d=vd, via_dr=0.4 if w > 0.5 else 0.3, a=a, z=z)
    print(net, 'routed with', len(res[1]), 'vias', [(l, len(p)) for l, p in res[0]])
# the wired camera link has no route: remove R142 and both link nets (camera recording is started from the app)
drop = {'LINK_C2H', 'LINK_C2H_C'}
for t in [t for t in b.GetTracks() if t.GetNetname() in drop]: b.Remove(t)
for fp in list(b.GetFootprints()):
    for pd in fp.Pads():
        if pd.GetNetname() in drop: pd.SetNetCode(0)
    if fp.GetReference() == 'R142': b.Remove(fp)
# the VBUS stub via under the charge connector ended up unused: take it out
for t in list(b.GetTracks()):
    if t.GetClass() == 'PCB_VIA' and t.GetNetname() == 'VBUS_C':
        x = pcbnew.ToMM(t.GetPosition().x) - 50; y = pcbnew.ToMM(t.GetPosition().y) - 50
        if abs(x - 151.58) < 0.05 and abs(y - 91.3) < 0.05: b.Remove(t)
# stitch BATF halves (fuse side / key side) where both outer islands overlap
filler = pcbnew.ZONE_FILLER(b); filler.Fill(b.Zones())
polys = {}
for zn in b.Zones():
    if zn.GetNetname() == 'BATF': polys.setdefault(b.GetLayerName(zn.GetLayer()), zn.GetFilledPolysList(zn.GetLayer()))
n = 0
for x in [137.5 + 0.5 * i for i in range(20)]:
    for y in [11.5 + 0.5 * j for j in range(12)]:
        v = pcbnew.VECTOR2I(pcbnew.FromMM(50 + x), pcbnew.FromMM(50 + y))
        if all(polys[l].Contains(v) for l in ('F.Cu', 'B.Cu')) and n < 6:
            # keep stitching vias at least 1.2 mm apart
            ok = all(abs(t.GetPosition().x - v.x) > pcbnew.FromMM(1.2) or abs(t.GetPosition().y - v.y) > pcbnew.FromMM(1.2)
                     for t in b.GetTracks() if t.GetClass() == 'PCB_VIA')
            if ok:
                vi = pcbnew.PCB_VIA(b); vi.SetPosition(v); vi.SetWidth(pcbnew.FromMM(0.8)); vi.SetDrill(pcbnew.FromMM(0.4))
                vi.SetViaType(pcbnew.VIATYPE_THROUGH); vi.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu); vi.SetNet(b.FindNet('BATF'))
                vi.SetLocked(True); b.Add(vi); n += 1
print('BATF stitch vias', n)
filler.Fill(b.Zones())
b.Save(dst)
