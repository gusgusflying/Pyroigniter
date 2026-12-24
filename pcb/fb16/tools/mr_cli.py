# Runs one minirouter job in its own process (pcbnew can't load a second board reliably in one script).
import sys, json, pcbnew
sys.path.insert(0, '/home/claude/fb16')
import minirouter as mr
j = json.loads(sys.argv[1])
b = pcbnew.LoadBoard(j['board'])
res = mr.route(b, j['net'], tuple(j['a']), tuple(j['z']), j['w'], clearance=j['clr'], via_d=j['via_d'],
               layers_start=tuple(j['ls']), layers_end=tuple(j['le']), box=tuple(j['box']), board_path=j['board'])
print('RESULT' + json.dumps(res))
