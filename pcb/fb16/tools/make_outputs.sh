#!/bin/bash
# Final pass: autorouted session -> finished board -> DRC -> every order/reference file in out/.
set -e
cd /home/claude/fb16
q() { grep -v -i -E "warn|leak|assert" || true; }
python3 route_import.py kicad/fb16_fan.kicad_pcb kicad/fb16.ses kicad/fb16_routed.kicad_pcb 2>&1 | q
cp kicad/fb16_pre.kicad_pro kicad/fb16_routed.kicad_pro
python3 fix2.py kicad/fb16_routed.kicad_pcb kicad/fb16_fixed.kicad_pcb 2>&1 | q
cp kicad/fb16_pre.kicad_pro kicad/fb16_fixed.kicad_pro
python3 finalize.py kicad/fb16_fixed.kicad_pcb - kicad/fb16.kicad_pcb 2>&1 | q
cp kicad/fb16_pre.kicad_pro kicad/fb16.kicad_pro
python3 drc.py kicad/fb16.kicad_pcb out/drc-report.txt 2>&1 | q
