# Reads the EasyEDA-derived symbol library and returns {symbol: {pin_number: pin_name}}
import re
def load(path='/home/claude/fb16/lib/fb16.kicad_sym'):
    txt=open(path).read(); out={}
    for m in re.finditer(r'\(symbol "([^"]+)"(.*?)\n  \)\n', txt, re.S):
        name, body = m.group(1), m.group(2)
        pins={}
        for p in re.finditer(r'\(pin \w+ \w+.*?\(name "([^"]*)".*?\(number "([^"]*)"', body, re.S):
            pins[p.group(2)]=p.group(1)
        lcsc=re.search(r'"LCSC Part" "([^"]+)"',body)
        fp=re.search(r'"Footprint" "([^"]+)"',body)
        out[name]=dict(pins=pins,lcsc=lcsc.group(1) if lcsc else None, fp=fp.group(1) if fp else None)
    return out
if __name__=='__main__':
    import sys
    L=load()
    for k,v in L.items():
        if not sys.argv[1:] or any(a in k or a==v['lcsc'] for a in sys.argv[1:]):
            print(k, v['lcsc'], v['fp']); print('   ', sorted(v['pins'].items(), key=lambda x:(len(x[0]),x[0])))
