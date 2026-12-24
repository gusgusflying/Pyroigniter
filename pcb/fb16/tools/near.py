# Lists pads, tracks and vias of the given nets near a point (board coords), to fix leftover connections by hand.
import sys, pcbnew
b = pcbnew.LoadBoard(sys.argv[1]); x0, y0, r = float(sys.argv[2]), float(sys.argv[3]), float(sys.argv[4]); nets = sys.argv[5].split(',')
def c(v): return round(pcbnew.ToMM(v.x) - 50, 2), round(pcbnew.ToMM(v.y) - 50, 2)
def near(p): return abs(p[0] - x0) < r and abs(p[1] - y0) < r
for fp in b.GetFootprints():
    for p in fp.Pads():
        if (p.GetNetname() in nets or nets == ['*']) and near(c(p.GetPosition())):
            print('PAD', fp.GetReference(), p.GetNumber(), p.GetNetname(), c(p.GetPosition()), round(pcbnew.ToMM(p.GetSize().x), 2), round(pcbnew.ToMM(p.GetSize().y), 2), int(p.GetOrientationDegrees()))
for t in b.GetTracks():
    if t.GetNetname() in nets or nets == ['*']:
        if t.GetClass() == 'PCB_VIA':
            if near(c(t.GetPosition())): print('VIA', t.GetNetname(), c(t.GetPosition()))
        elif near(c(t.GetStart())) or near(c(t.GetEnd())):
            print('TRK', t.GetNetname(), b.GetLayerName(t.GetLayer()), c(t.GetStart()), c(t.GetEnd()), round(pcbnew.ToMM(t.GetWidth()), 2))
