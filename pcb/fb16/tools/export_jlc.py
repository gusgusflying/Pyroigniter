# Writes the JLCPCB order files from the routed board: Gerber zip, BOM csv and CPL (pick-and-place) csv.
# BOM groups parts by LCSC number; CPL uses KiCad's footprint positions (EasyEDA-derived footprints keep
# JLC's own zero rotation, so no rotation table is needed - check the JLC preview anyway).
import csv, os, subprocess, sys, zipfile, collections
import pcbnew
pcb = sys.argv[1]; out = sys.argv[2]
os.makedirs(out, exist_ok=True)
g = os.path.join(out, 'gerber'); os.makedirs(g, exist_ok=True)
for f in os.listdir(g): os.remove(os.path.join(g, f))
layers = 'F.Cu,In1.Cu,In2.Cu,B.Cu,F.Paste,B.Paste,F.SilkS,B.SilkS,F.Mask,B.Mask,Edge.Cuts'
subprocess.run(['kicad-cli', 'pcb', 'export', 'gerbers', '--layers', layers, '--subtract-soldermask',
                '--no-x2', '-o', g + '/', pcb], check=True, capture_output=True)
subprocess.run(['kicad-cli', 'pcb', 'export', 'drill', '--format', 'excellon', '--excellon-separate-th',
                '--generate-map', '--map-format', 'gerberx2', '-o', g + '/', pcb], check=True, capture_output=True)
with zipfile.ZipFile(os.path.join(out, 'FB16-gerbers.zip'), 'w', zipfile.ZIP_DEFLATED) as z:
    for f in sorted(os.listdir(g)):
        z.write(os.path.join(g, f), f)

b = pcbnew.LoadBoard(pcb)
rows = collections.OrderedDict()
cpl = []
for fp in b.GetFootprints():
    lcsc = fp.GetProperty('LCSC') if fp.HasProperty('LCSC') else ''
    ref = fp.GetReference()
    if not lcsc or ref.startswith(('H', 'NT')):
        continue
    key = lcsc
    rows.setdefault(key, []).append(ref)
    pos = fp.GetPosition()
    cpl.append([ref, f'{pcbnew.ToMM(pos.x):.3f}mm', f'{-pcbnew.ToMM(pos.y):.3f}mm',
                'Top' if fp.GetLayer() == pcbnew.F_Cu else 'Bottom', f'{fp.GetOrientationDegrees() % 360:.0f}'])
with open(os.path.join(out, 'FB16-BOM.csv'), 'w', newline='') as f:
    w = csv.writer(f); w.writerow(['Comment', 'Designator', 'Footprint', 'LCSC Part #', 'Qty'])
    for lcsc, refs in rows.items():
        fp = b.FindFootprintByReference(refs[0])
        val = 'Heltec V3 socket 1x18 female' if lcsc == 'C2897381' else fp.GetValue()
        qty = len(refs)
        w.writerow([val, ','.join(sorted(refs, key=lambda r: (r.rstrip('0123456789'), int(''.join(c for c in r if c.isdigit()) or 0)))),
                    str(fp.GetFPID().GetLibItemName()), lcsc, qty])
with open(os.path.join(out, 'FB16-CPL.csv'), 'w', newline='') as f:
    w = csv.writer(f); w.writerow(['Designator', 'Mid X', 'Mid Y', 'Layer', 'Rotation'])
    w.writerows(cpl)
print(len(rows), 'BOM lines,', len(cpl), 'placements')
