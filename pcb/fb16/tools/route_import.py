# Imports the Freerouting session into the fanned-out board and drops autorouter copies of the
# hand-routed firing nets (the locked hand routes already connect those completely).
import sys, pcbnew
sys.path.insert(0, '/home/claude/fb16')
from ses_import import import_ses
b = pcbnew.LoadBoard(sys.argv[1])
print('imported', import_ses(b, sys.argv[2]))
hand = {f'{p}{n}' for p in ('OUTB', 'DRN', 'GATE') for n in range(1, 17)}
extra = [t for t in b.GetTracks() if not t.IsLocked() and t.GetNetname() in hand]
for t in extra: b.Remove(t)
print('removed duplicate firing tracks', len(extra))
pcbnew.ZONE_FILLER(b).Fill(b.Zones())
b.Save(sys.argv[3])
