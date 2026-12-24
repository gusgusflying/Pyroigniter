# Runs KiCad's DRC from Python and summarises the report by violation type.
import sys, re, collections, pcbnew
b = pcbnew.LoadBoard(sys.argv[1])
ok = pcbnew.WriteDRCReport(b, sys.argv[2], pcbnew.EDA_UNITS_MILLIMETRES, True)
txt = open(sys.argv[2]).read()
print(re.findall(r'\*\* Found .*', txt))
c = collections.Counter(re.findall(r'^\[([a-z_]+)\]', txt, re.M))
for k, v in c.most_common(): print(f'{v:5d} {k}')
