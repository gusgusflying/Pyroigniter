# Reads a Freerouting .ses session file and adds its tracks and vias to a KiCad board
# (KiCad 7's standalone Python API can't call the built-in SES importer).
import re, pcbnew
def tokens(s):
    return re.findall(r'"[^"]*"|\(|\)|[^\s()]+', s)
def parse(s):
    st = [[]]
    for t in tokens(s):
        if t == '(': st.append([])
        elif t == ')': x = st.pop(); st[-1].append(x)
        else: st[-1].append(t.strip('"'))
    return st[0][0]
def find(node, key):
    return [c for c in node if isinstance(c, list) and c and c[0] == key]
def import_ses(board, path):
    ses = parse(open(path).read())
    routes = find(ses, 'routes')[0]
    res = find(routes, 'resolution')[0]
    scale = {'um': 1000, 'mm': 1e6, 'mil': 25400}[res[1]] / float(res[2])   # -> nm
    def V(x, y): return pcbnew.VECTOR2I(int(float(x) * scale), int(-float(y) * scale))
    lib = find(routes, 'library_out')
    via_size = {}
    for ps in (find(lib[0], 'padstack') if lib else []):
        m = re.search(r'_(\d+):(\d+)_um', ps[1])
        if m: via_size[ps[1]] = (int(m.group(1)) * 1000, int(m.group(2)) * 1000)
    nt = nv = 0
    have = set()
    for t in board.GetTracks():
        if t.GetClass() == 'PCB_VIA': have.add(('v', t.GetPosition().x // 5000, t.GetPosition().y // 5000))
        else:
            a, c = t.GetStart(), t.GetEnd()
            have.add(('t', t.GetLayer(), *sorted([(a.x // 5000, a.y // 5000), (c.x // 5000, c.y // 5000)])))
    layers = {board.GetLayerName(l): l for l in range(pcbnew.PCB_LAYER_ID_COUNT)}
    for net in find(find(routes, 'network_out')[0], 'net'):
        ni = board.FindNet(net[1])
        for w in find(net, 'wire'):
            for pth in find(w, 'path'):
                lay = layers[pth[1]]; width = int(float(pth[2]) * scale)
                pts = pth[3:]
                xy = [V(pts[i], pts[i + 1]) for i in range(0, len(pts) - 1, 2)]
                for a, b in zip(xy, xy[1:]):
                    if a == b: continue
                    if ('t', lay, *sorted([(a.x // 5000, a.y // 5000), (b.x // 5000, b.y // 5000)])) in have: continue
                    t = pcbnew.PCB_TRACK(board); t.SetStart(a); t.SetEnd(b); t.SetWidth(width)
                    t.SetLayer(lay); t.SetNet(ni); board.Add(t); nt += 1
        for v in find(net, 'via'):
            d, dr = via_size.get(v[1], (600000, 300000))
            if ('v', V(v[2], v[3]).x // 5000, V(v[2], v[3]).y // 5000) in have: continue
            via = pcbnew.PCB_VIA(board); via.SetPosition(V(v[2], v[3])); via.SetWidth(d); via.SetDrill(dr)
            via.SetViaType(pcbnew.VIATYPE_THROUGH); via.SetLayerPair(pcbnew.F_Cu, pcbnew.B_Cu)
            via.SetNet(ni); board.Add(via); nv += 1
    return nt, nv
