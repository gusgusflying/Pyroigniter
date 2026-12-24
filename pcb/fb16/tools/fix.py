# Hand fixes after autorouting: the few connections Freerouting left open, and the camera link that
# could not be routed (that link is dropped; the camera keeps one link wire, Heltec GPIO20 <-> S3 IO5).
import sys, pcbnew
mm = pcbnew.FromMM; OX, OY = 50.0, 50.0
b = pcbnew.LoadBoard(sys.argv[1])
L = {n: b.GetLayerID(n) for n in ('F.Cu', 'B.Cu')}
def P(x, y): return pcbnew.VECTOR2I(mm(OX + x), mm(OY + y))
def track(pts, net, w, layer):
    for a, c in zip(pts, pts[1:]):
        t = pcbnew.PCB_TRACK(b); t.SetStart(P(*a)); t.SetEnd(P(*c)); t.SetWidth(mm(w))
        t.SetLayer(L[layer]); t.SetNet(b.FindNet(net)); t.SetLocked(True); b.Add(t)
def via(x, y, net, d=0.6, dr=0.3):
    v = pcbnew.PCB_VIA(b); v.SetPosition(P(x, y)); v.SetWidth(mm(d)); v.SetDrill(mm(dr))
    v.SetViaType(pcbnew.VIATYPE_THROUGH); v.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu); v.SetNet(b.FindNet(net))
    v.SetLocked(True); b.Add(v)

# 1. ADS1115 supply: pin 8 up between its neighbours, via, then B.Cu round to the 3.3 V via
track([(120.0, 51.89), (120.0, 50.2)], '+3V3', 0.25, 'F.Cu'); via(120.0, 50.2, '+3V3', 0.5, 0.25)
track([(120.0, 50.2), (108.0, 50.2), (107.2, 51.0), (107.2, 56.0), (110.38, 56.0), (110.38, 55.54)], '+3V3', 0.25, 'B.Cu')

# 2. pack-voltage divider top (R126 pad 1): a small via in the pad onto the BATP track underneath
via(119.56, 49.99, 'BATP', 0.45, 0.2)
track([(119.56, 49.99), (119.56, 47.88)], 'BATP', 0.3, 'B.Cu')

# 3. stitch the two halves of the BATF copper (fuse side and key side) on both layers
for x, y in ((143.0, 12.0), (144.6, 12.0), (143.0, 13.6), (144.6, 13.6)):
    via(x, y, 'BATF', 0.8, 0.4)

# 4. drop the Heltec->camera wire that has no route (R142 and its tracks)
drop = {'LINK_H2C', 'LINK_H2C_C'}
for t in [t for t in b.GetTracks() if t.GetNetname() in drop]:
    b.Remove(t)
for fp in list(b.GetFootprints()):
    if fp.GetReference() == 'R142':
        b.Remove(fp)
    for pd in fp.Pads():
        if pd.GetNetname() in drop:
            pd.SetNetCode(0)
pcbnew.ZONE_FILLER(b).Fill(b.Zones())
b.Save(sys.argv[2])
