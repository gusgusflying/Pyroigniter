# Assigns net classes (trace widths) and exports the Specctra DSN that Freerouting reads.
import sys, pcbnew
mm = pcbnew.FromMM
b = pcbnew.LoadBoard(sys.argv[1])
ds = b.GetDesignSettings()
def cls(name, w, clr):
    nc = pcbnew.NETCLASS(name); nc.SetTrackWidth(mm(w)); nc.SetClearance(mm(clr))
    nc.SetViaDiameter(mm(0.8 if w >= 0.5 else 0.6)); nc.SetViaDrill(mm(0.4 if w >= 0.5 else 0.3))
    ds.m_NetSettings.m_NetClasses[name] = nc
    return nc
HEAVY = cls('HEAVY', 1.5, 0.3)
FIRE = cls('FIRE', 1.0, 0.25)
PWR = cls('PWR', 0.5, 0.2)
heavy = {'BATP', 'BATF', 'RAIL', 'GND_F'}
fire = {f'OUTB{n}' for n in range(1, 17)} | {f'DRN{n}' for n in range(1, 17)}
pwr = {'+5V', '+3V3', '3V3C', 'VSW', 'VLOG', 'H5V', 'UVC_VBUS', 'VCHG', 'VBUS_C', 'CHG_SW', 'CHG_CS',
       'BUCK_SW', 'GND', 'BAL_D1', 'BAL_D2', 'BAL_D3', 'CELL1', 'CELL2', 'RAIL_LED'}
for name, ni in b.GetNetsByName().items():
    name = str(name)
    if name in heavy: ni.SetNetClass(HEAVY)
    elif name in fire: ni.SetNetClass(FIRE)
    elif name in pwr: ni.SetNetClass(PWR)
print(pcbnew.ExportSpecctraDSN(b, sys.argv[2]))

# KiCad 7's Python API does not carry per-net class assignments into the DSN, so write them in directly.
import re
txt = open(sys.argv[2]).read()
def q(n): return f'"{n}"' if re.search(r'[^A-Za-z0-9_]', n) else n
for cname, members in (('HEAVY', heavy), ('FIRE', fire), ('PWR', pwr)):
    txt = txt.replace(f'(class {cname}\n', f'(class {cname} ' + ' '.join(q(m) for m in sorted(members)) + '\n', 1)
    # and drop them from the default class list
for m in heavy | fire | pwr:
    for form in {m, q(m)}:
        txt = re.sub(r'(\(class kicad_default[^\n]*?)\s' + re.escape(form) + r'(?=[\s\n)])', r'\1', txt)
# inner layers are planes only: no signal routing there
for lay in ('In1.Cu', 'In2.Cu'):
    txt = re.sub(r'(\(layer ' + re.escape(lay) + r'\s*\(type )signal\)', r'\1power)', txt)
open(sys.argv[2], 'w').write(txt)
