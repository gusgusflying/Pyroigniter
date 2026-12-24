# Generates readable KiCad schematic pages from design.py (one page per circuit block) and exports a PDF.
# Every pin gets a net label instead of wires, so each page reads as "this pin goes to net X";
# the net names match the PCB, so the board, the schematic and the parts list all line up.
import re, subprocess, os, uuid, sys
sys.path.insert(0, '/home/claude/fb16')
import design

# ---------------------------------------------------------------- tiny s-expression reader
def tokenize(s):
    for m in re.finditer(r'"((?:[^"\\]|\\.)*)"|([()])|([^\s()"]+)', s):
        if m.group(1) is not None: yield ('s', m.group(1))
        elif m.group(2): yield (m.group(2), None)
        else: yield ('a', m.group(3))
def parse(s):
    stack = [[]]
    for t, v in tokenize(s):
        if t == '(': stack.append([])
        elif t == ')':
            x = stack.pop(); stack[-1].append(x)
        else: stack[-1].append(('S', v) if t == 's' else v)
    return stack[0]
def dump(x):
    if isinstance(x, list): return '(' + ' '.join(dump(i) for i in x) + ')'
    if isinstance(x, tuple): return '"' + x[1].replace('"', '\\"') + '"'
    return x
def sval(x): return x[1] if isinstance(x, tuple) else x

def symbols(path):
    lib = parse(open(path).read())[0]
    return {sval(s[1]): s for s in lib[1:] if isinstance(s, list) and s and s[0] == 'symbol'}
FB = symbols('/home/claude/fb16/lib/fb16.kicad_sym')
DEV = symbols('/usr/share/kicad/symbols/Device.kicad_sym')

def pins_of(sym):
    out = []
    def walk(n):
        for c in n:
            if isinstance(c, list) and c:
                if c[0] == 'pin':
                    at = next(a for a in c if isinstance(a, list) and a[0] == 'at')
                    num = next(sval(a[1]) for a in c if isinstance(a, list) and a[0] == 'number')
                    out.append((num, float(at[1]), float(at[2]), float(at[3]) if len(at) > 3 else 0.0))
                elif c[0] == 'symbol':
                    walk(c)
    walk(sym)
    return out

def heltec_symbol():
    lines = []
    for side, x, ang in (('L', -15.24, 0), ('R', 15.24, 180)):
        for k in range(1, 19):
            y = 21.59 - (k - 1) * 2.54
            nm = design.HELTEC_PIN_NAMES.get(f'{side}{k}', f'{side}{k}')
            lines.append(f'(pin passive line (at {x} {y:.2f} {ang}) (length 2.54) (name "{nm}" (effects (font (size 1.0 1.0)))) (number "{side}{k}" (effects (font (size 1.0 1.0)))))')
    body = '(rectangle (start -12.7 24.13) (end 12.7 -24.13) (stroke (width 0.254) (type default)) (fill (type background)))'
    return parse(f'(symbol "HELTEC_V3" (in_bom yes) (on_board yes) (property "Reference" "U" (at 0 26 0) (effects (font (size 1.27 1.27)))) (property "Value" "Heltec WiFi LoRa 32 V3" (at 0 -26 0) (effects (font (size 1.27 1.27)))) (symbol "HELTEC_V3_0_1" {body}) (symbol "HELTEC_V3_1_1" {" ".join(lines)}))')[0]

def sym_for(p):
    if p['fp'][0] == 'custom':
        return ('fb16x', 'HELTEC_V3', heltec_symbol()) if 'Heltec' in p['value'] else ('Device', 'NetTie_2', DEV['NetTie_2'])
    if p['fp'][0] in ('Resistor_SMD',): return ('Device', 'R', DEV['R'])
    if p['fp'][0] in ('Capacitor_SMD',): return ('Device', 'C', DEV['C'])
    s = design.SPECIAL[p['lcsc']][0]
    return ('fb16', s, FB[s])

def embed(lib, name, sym):
    s = [x for x in sym]
    s[1] = ('S', f'{lib}:{name}')
    return dump(s)

BLOCK_TITLES = {
    'power': 'Battery, fuse, key switch, rail',
    'buck': '5 V buck converter',
    'ldo': '3.3 V logic regulator',
    'heltec': 'Heltec V3 socket and pin map',
    'fire': 'Firing channels 1-16',
    'logic': 'Shift registers, continuity mux, key and battery sense, buzzer',
    'i2c': 'I2C: LED drivers, ADC, LCD, status and aux plugs',
    'charge': 'USB-C PD charger (CH224A + CN3763, 2 A)',
    'balance': '3S cell balancers',
    'cam': 'Camera: ESP32-S3, UVC USB-A, microSD, USB-C programming',
}

def sheet(block, parts, path):
    for paper, maxw, maxh in (('A4', 280.0, 175.0), ('A3', 400.0, 260.0), ('A2', 570.0, 380.0), ('A1', 820.0, 560.0)):
        r = _sheet(block, parts, path, paper, maxw)
        if r <= maxh:
            return

def _sheet(block, parts, path, paper, maxw):
    used = {}
    items = []
    x0, y0 = 15.0, 15.0
    x, y, rowh = x0, y0, 0.0
    for p in parts:
        lib, name, sym = sym_for(p)
        used[(lib, name)] = sym
        pins = pins_of(sym)
        xs = [a for _, a, _, _ in pins] or [0]; ys = [b for _, _, b, _ in pins] or [0]
        w = (max(xs) - min(xs)) + 40.0; h = (max(ys) - min(ys)) + 14.0
        if x + w > maxw:
            x = x0; y += rowh; rowh = 0.0
        cx = x - min(xs) + 20.0; cy = y + max(ys) + 7.0
        cx = round(cx / 1.27) * 1.27; cy = round(cy / 1.27) * 1.27
        u = str(uuid.uuid4())
        val = p['value'] + (f"  {p['lcsc']}" if p['lcsc'] and not p['lcsc'].endswith('x2') else '')
        items.append(f'(symbol (lib_id "{lib}:{name}") (at {cx:.2f} {cy:.2f} 0) (unit 1) (in_bom yes) (on_board yes) (uuid {u})'
                     f' (property "Reference" "{p["ref"]}" (at {cx:.2f} {cy - (max(ys) + 3.5):.2f} 0) (effects (font (size 1.27 1.27))))'
                     f' (property "Value" "{val}" (at {cx:.2f} {cy + (-min(ys) + 3.5):.2f} 0) (effects (font (size 1.0 1.0))))'
                     f' (property "Footprint" "" (at {cx:.2f} {cy:.2f} 0) (effects (font (size 1.27 1.27)) hide)))')
        for num, px, py, ang in pins:
            ax, ay = cx + px, cy - py
            netn = p['pads'].get(num)
            if netn is None and num in ('A4B9', 'B4A9', 'A1B12', 'B1A12'):
                netn = p['pads'].get(num)
            if netn:
                la = {0: 180, 180: 0, 90: 270, 270: 90}[int(ang) % 360]
                items.append(f'(label "{netn}" (at {ax:.2f} {ay:.2f} {la}) (fields_autoplaced) (effects (font (size 1.0 1.0)) (justify {"right" if la in (180, 270) else "left"})) (uuid {uuid.uuid4()}))')
            else:
                items.append(f'(no_connect (at {ax:.2f} {ay:.2f}) (uuid {uuid.uuid4()}))')
        x += w; rowh = max(rowh, h)
    libs = ' '.join(embed(l, n, s) for (l, n), s in used.items())
    title = BLOCK_TITLES.get(block, block)
    txt = (f'(kicad_sch (version 20230121) (generator eeschema) (uuid {uuid.uuid4()}) (paper "{paper}")'
           f' (title_block (title "PyroIgniter FB-16 - {title}") (rev "A") (company "PyroIgniter") (comment 1 "Net labels with the same name are connected, on every page"))'
           f' (lib_symbols {libs}) {" ".join(items)}'
           f' (sheet_instances (path "/" (page "1"))))')
    open(path, 'w').write(txt)
    return y + rowh

if __name__ == '__main__':
    out = '/home/claude/fb16/sch'; os.makedirs(out, exist_ok=True)
    order = ['power', 'buck', 'ldo', 'heltec', 'fire', 'logic', 'i2c', 'charge', 'balance', 'cam']
    pdfs = []
    for i, blk in enumerate(order, 1):
        ps = [p for p in design.parts if p['block'] == blk]
        f = f'{out}/{i:02d}_{blk}.kicad_sch'
        sheet(blk, ps, f)
        pdf = f[:-10] + '.pdf'
        r = subprocess.run(['kicad-cli', 'sch', 'export', 'pdf', '-o', pdf, f], capture_output=True, text=True)
        if r.returncode: print(blk, r.stdout[-300:], r.stderr[-300:])
        pdfs.append(pdf)
    subprocess.run(['pdfunite'] + pdfs + [f'{out}/FB16-schematic.pdf'], check=True)
    print('ok')
