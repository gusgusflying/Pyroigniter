# FB-16 netlist: every part, its JLC number, footprint, and which net each pin lands on.
# Pins are given by NAME (from the EasyEDA symbol of that exact LCSC part) or by number,
# so pinouts come from the part data, not from memory.
import sys
sys.path.insert(0, '/home/claude/fb16/lib'); sys.path.insert(0, '/home/claude/fb16/jlcdb')
from pins import load
import resolve

SYM = load()
LIB = '/home/claude/fb16/lib/fb16.pretty'
STD = '/usr/share/kicad/footprints'

# lcsc -> (symbol name, footprint name in fb16.pretty)
SPECIAL = {}
for line in open('/home/claude/fb16/lib/map.txt'):
    i, s, f = line.strip().split('|')
    SPECIAL[i] = (s, f)
SPECIAL['C49164910'] = ('JER2512F3R060', 'R2512')
SPECIAL['C53728'] = ('25121WF330JT4E', 'R2512')
SPECIAL['C557969'] = ('XY636-7.62-2P', 'CONN-TH_XY636-7.62-2P')
SPECIAL['C20526'] = ('MMBT3904-C20526', 'SOT-23-3_L2.9-W1.3-P1.90-LS2.4-BR')

PASSIVE_FP = {
    ('R', '0603'): ('Resistor_SMD', 'R_0603_1608Metric'),
    ('R', '1206'): ('Resistor_SMD', 'R_1206_3216Metric'),
    ('C', '0603'): ('Capacitor_SMD', 'C_0603_1608Metric'),
    ('C', '0805'): ('Capacitor_SMD', 'C_0805_2012Metric'),
    ('C', '1206'): ('Capacitor_SMD', 'C_1206_3216Metric'),
}

parts = []          # list of dicts
_count = {}

def ref(prefix):
    _count[prefix] = _count.get(prefix, 0) + 1
    return f'{prefix}{_count[prefix]}'

def part(prefix, lcsc, value, conn, block, fp=None):
    """conn: {pin name or number: net}. Names are mapped to pad numbers via the symbol."""
    if fp is None:
        sym, fpn = SPECIAL[lcsc]
        fp = ('fb16', fpn)
        pinmap = SYM[sym]['pins']
    else:
        pinmap = {'1': '1', '2': '2'}
    pads = {}
    by_name = {}
    for num, name in pinmap.items():
        by_name.setdefault(name, []).append(num)
    for k, net in conn.items():
        k = str(k)
        if k in pinmap:                       # given by number
            nums = [k]
        elif k in by_name:
            nums = by_name[k]
        else:
            raise KeyError(f'{prefix} {lcsc}: no pin {k!r} in {sorted(by_name)}')
        for n in nums:
            for padname in n.split(',') if ',' in n else [n]:
                pads[padname] = net
    p = dict(ref=ref(prefix), lcsc=lcsc, value=value, fp=fp, pads=pads, block=block)
    parts.append(p)
    return p

def R(val, a, b, block, pkg='0603'):
    r = resolve.find('R', val, pkg)
    return part('R', f'C{r[0]}', val.replace('Ω', ''), {'1': a, '2': b}, block, fp=PASSIVE_FP[('R', pkg)])

def C(val, a, b, block, pkg='0603'):
    extra = {'10uF': '35V' if pkg == '1206' else '25V'}.get(val, '')
    r = resolve.find('C', val, pkg, extra)
    return part('C', f'C{r[0]}', val, {'1': a, '2': b}, block, fp=PASSIVE_FP[('C', pkg)])

# ---------------------------------------------------------------- power entry
B = 'power'
part('J', 'C428722', 'XT60 battery', {'+': 'BATP', '-': 'GND_F'}, B)
part('J', 'C144395', '3S balance', {'1': 'GND_F', '2': 'CELL1', '3': 'CELL2', '4': 'BATP'}, B)
part('F', 'C352820', '20A ATO holder', {'1': 'BATP', '2': 'BATP', '3': 'BATF', '4': 'BATF'}, B)
part('D', 'C113988', 'SMBJ15A', {'K': 'BATF', 'A': 'GND_F'}, B)
part('J', 'C557969', 'KEY in/out', {'1': 'BATF', '2': 'RAIL'}, B)
part('D', 'C113988', 'SMBJ15A', {'K': 'RAIL', 'A': 'GND_F'}, B)
C('100nF', 'RAIL', 'GND_F', B)
R('2.2kΩ', 'RAIL', 'RAIL_LED', B, '1206')
part('J', 'C158012', 'RAIL LED', {'1': 'RAIL_LED', '2': 'GND_F'}, B)
part('F', 'C960026', '2A polyfuse', {'1': 'BATP', '2': 'VLOG'}, B)
part('J', 'C158012', 'POWER SW', {'1': 'VLOG', '2': 'VSW'}, B)

# 5 V buck (TPS54302), UVLO on EN ~9.3 V so a flat pack shuts the logic off
B = 'buck'
part('U', 'C311983', 'TPS54302', {'VIN': 'VSW', 'GND': 'GND', 'EN': 'BUCK_EN', 'BOOT': 'BUCK_BT', 'SW': 'BUCK_SW', 'FB': 'BUCK_FB'}, B)
C('10uF', 'VSW', 'GND', B, '1206')
C('100nF', 'VSW', 'GND', B)
R('100kΩ', 'VSW', 'BUCK_EN', B)
R('15kΩ', 'BUCK_EN', 'GND', B)
C('100nF', 'BUCK_BT', 'BUCK_SW', B)
part('L', 'C167223', '10uH 4.5A', {'1': 'BUCK_SW', '2': '+5V'}, B)
R('75kΩ', '+5V', 'BUCK_FB', B)
R('10kΩ', 'BUCK_FB', 'GND', B)
C('22uF', '+5V', 'GND', B, '0805')
C('22uF', '+5V', 'GND', B, '0805')
part('D', 'C8678', 'SS34', {'A': '+5V', 'K': 'H5V'}, B)
C('10uF', 'H5V', 'GND', B, '0805')

B = 'ldo'
part('U', 'C6186', 'AMS1117-3.3', {'VIN': '+5V', 'VOUT': '+3V3', 'GND': 'GND'}, B)
C('10uF', '+5V', 'GND', B, '0805')
C('22uF', '+3V3', 'GND', B, '0805')
R('1kΩ', '+3V3', 'PWRLED_A', B)
part('D', 'C2286', 'PWR LED', {'A': 'PWRLED_A', 'K': 'GND'}, B)

# ---------------------------------------------------------------- Heltec V3 socket
B = 'heltec'
HELTEC = {
    # J3 (left), pin 1 at the USB end
    'L1': 'GND', 'L2': None, 'L3': None, 'L4': None, 'L5': None, 'L6': None,
    'L7': 'MUX_S0', 'L8': 'SR_OE', 'L9': 'SR_LATCH', 'L10': 'SR_CLK', 'L11': 'SR_DATA',
    'L12': None, 'L13': 'I2C_SDA', 'L14': 'I2C_SCL', 'L15': 'CONT_SIG', 'L16': 'KEY_SENSE',
    'L17': 'BUZZ', 'L18': 'BAT_SENSE',
    # J2 (right)
    'R1': 'GND', 'R2': 'H5V', 'R3': None, 'R4': None, 'R5': None, 'R6': None, 'R7': None,
    'R8': None, 'R9': None, 'R10': None, 'R11': None, 'R12': 'MUX_S3', 'R13': 'MUX_S1',
    'R14': 'MUX_S2', 'R15': 'TCA_INT', 'R16': None, 'R17': None, 'R18': None,
}

J3N = ['GND', '3V3', '3V3', 'IO37', 'IO46', 'IO45', 'IO42', 'IO41', 'IO40', 'IO39', 'IO38', 'IO1', 'IO2', 'IO3', 'IO4', 'IO5', 'IO6', 'IO7']
J2N = ['GND', '5V', 'Ve', 'Ve', 'IO44/RX', 'IO43/TX', 'RST', 'IO0/PRG', 'IO36', 'IO35/LED', 'IO34', 'IO33', 'IO47', 'IO48', 'IO26', 'IO21', 'IO20', 'IO19']
HELTEC_PIN_NAMES = {f'L{i+1}': n for i, n in enumerate(J3N)}
HELTEC_PIN_NAMES.update({f'R{i+1}': n for i, n in enumerate(J2N)})
parts.append(dict(ref='U' + str(_count.get('U', 0) + 1), lcsc='C2897381x2', value='Heltec V3 (2x PM254-1-18-Z-8.5)',
                  fp=('custom', 'HELTEC_V3'), pads={k: v for k, v in HELTEC.items() if v}, block=B))
_count['U'] = _count.get('U', 0) + 1
HELTEC_REF = parts[-1]['ref']

# ---------------------------------------------------------------- firing stage
B = 'fire'
for n in range(1, 17):
    part('R', 'C49298', '2Ω 1W', {'1': f'OUTB{n}', '2': f'DRN{n}'}, B)
    part('Q', 'C20917', 'AO3400A', {'G': f'GATE{n}', 'S': 'GND_F', 'D': f'DRN{n}'}, B)
    R('100Ω', f'SRQ{n}', f'GATE{n}', B)
    R('10kΩ', f'GATE{n}', 'GND_F', B)
    R('100kΩ', f'OUTB{n}', f'SNS{n}', B)
    R('20kΩ', f'SNS{n}', 'GND_F', B)        # same ground as the MOSFET source; star point ties it to logic GND
for j in range(2):
    conn = {}
    for k in range(8):
        ch = j * 8 + k + 1
        conn[str(2 * k + 1)] = 'RAIL'
        conn[str(2 * k + 2)] = f'OUTB{ch}'
    part('J', 'C430570', f'FIRE {j*8+1}-{j*8+8}', conn, B)

# shift registers and mux
B = 'logic'
for j in range(2):
    q = {f'Q{i}': f'SRQ{j*8+i+1}' for i in range(8)}
    q.update({'DS': 'SR_DATA' if j == 0 else 'SR_CHAIN', 'Q7S': 'SR_CHAIN' if j == 0 else None,
              'SHCP': 'SR_CLK', 'STCP': 'SR_LATCH', '~{OE}': 'SR_OE', '~{MR}': '+3V3', 'VCC': '+3V3', 'GND': 'GND'})
    part('U', 'C5947', '74HC595', {k: v for k, v in q.items() if v}, B)
    C('100nF', '+3V3', 'GND', B)
R('10kΩ', '+3V3', 'SR_OE', B)                       # outputs off until firmware drives OE low
m = {f'I{i}': f'SNS{i+1}' for i in range(16)}
m.update({'COMMONINPUT/OUTPUT': 'MUX_COM', 'S0': 'MUX_S0', 'S1': 'MUX_S1', 'S2': 'MUX_S2', 'S3': 'MUX_S3',
          '~{E}': 'GND', 'VCC': '+3V3', 'GND': 'GND'})
part('U', 'C496123', 'CD74HC4067', m, B)
C('100nF', '+3V3', 'GND', B)
R('1kΩ', 'MUX_COM', 'CONT_SIG', B)
C('10nF', 'CONT_SIG', 'GND', B)

# key sense and battery sense, each with a 10k guard resistor in front of the GPIO
R('100kΩ', 'RAIL', 'KEY_DIV', 'keysense'); R('20kΩ', 'KEY_DIV', 'GND_F', 'keysense'); R('10kΩ', 'KEY_DIV', 'KEY_SENSE', 'keysense')
C('10nF', 'KEY_DIV', 'GND_F', 'keysense')
R('100kΩ', 'VSW', 'BAT_DIV', B); R('20kΩ', 'BAT_DIV', 'GND', B); R('10kΩ', 'BAT_DIV', 'BAT_SENSE', B)
C('10nF', 'BAT_DIV', 'GND', B)

# buzzer
part('Q', 'C20917', 'AO3400A', {'G': 'BZ_G', 'S': 'GND', 'D': 'BZ_N'}, B)
R('100Ω', 'BUZZ', 'BZ_G', B); R('10kΩ', 'BZ_G', 'GND', B)
part('D', 'C81598', '1N4148W', {'K': '+5V', 'A': 'BZ_N'}, B)
part('J', 'C158012', 'BUZZER', {'1': '+5V', '2': 'BZ_N'}, B)

# ---------------------------------------------------------------- I2C: LED expanders, ADC, LCD
B = 'i2c'
R('4.7kΩ', '+3V3', 'I2C_SDA', B); R('4.7kΩ', '+3V3', 'I2C_SCL', B)
part('J', 'C144395', 'LCD (GND VCC SCL SDA)', {'1': 'GND', '2': '+3V3', '3': 'I2C_SCL', '4': 'I2C_SDA'}, B)
# U_IO1 0x20: channel LEDs. LEDs are switched open-drain style (pin = input -> off), anodes on 5 V.
io = {f'P0{i}': f'LEDR{i+1}' for i in range(8)}
io.update({f'P1{i}': f'LEDR{i+9}' for i in range(8)})
io.update({'A0': 'GND', 'A1': 'GND', 'A2': 'GND', 'SCL': 'I2C_SCL', 'SDA': 'I2C_SDA', 'VCC': '+3V3', 'GND': 'GND'})
part('U', 'C465732', 'TCA9555 0x20', io, B)
C('100nF', '+3V3', 'GND', B)
for n in range(1, 17):
    R('330Ω', f'LEDR{n}', f'LEDK{n}', B)
for j in range(2):
    conn = {'1': '+5V'}
    conn.update({str(k + 2): f'LEDK{j*8+k+1}' for k in range(8)})
    part('J', 'C157966', f'LEDS {j*8+1}-{j*8+8}', conn, B)
# U_IO2 0x21: board + armed LEDs, charger status in, balance-tap enable, aux
io2 = {'P00': 'LEDR_BRD', 'P01': 'LEDR_ARM', 'P02': 'TAP_EN', 'P03': 'CHG_CHRG', 'P04': 'CHG_DONE',
       'P05': 'PD_PG', 'P06': 'AUX1', 'P07': 'AUX2', 'P10': 'AUX3', 'P11': 'AUX4',
       'A0': '+3V3', 'A1': 'GND', 'A2': 'GND', '~{INT}': 'TCA_INT',
       'SCL': 'I2C_SCL', 'SDA': 'I2C_SDA', 'VCC': '+3V3', 'GND': 'GND'}
part('U', 'C465732', 'TCA9555 0x21', io2, B)
C('100nF', '+3V3', 'GND', B)
R('10kΩ', '+3V3', 'TCA_INT', B)
R('330Ω', 'LEDR_BRD', 'LEDK_BRD', B); R('330Ω', 'LEDR_ARM', 'LEDK_ARM', B)
part('J', 'C144394', 'STATUS (5V BOARD ARMED)', {'1': '+5V', '2': 'LEDK_BRD', '3': 'LEDK_ARM'}, B)
part('J', 'C144397', 'AUX', {'1': '+3V3', '2': 'GND', '3': 'AUX1', '4': 'AUX2', '5': 'AUX3', '6': 'AUX4'}, B)
R('10kΩ', '+3V3', 'CHG_CHRG', B); R('10kΩ', '+3V3', 'CHG_DONE', B); R('10kΩ', '+3V3', 'PD_PG', B)
R('100kΩ', 'TAP_EN', 'GND', B)

# ADS1115 0x48: cell taps (switched off when the box is off), and USB charge input voltage
part('U', 'C37593', 'ADS1115 0x48', {'ADDR': 'GND', 'VDD': '+3V3', 'GND': 'GND', 'SDA': 'I2C_SDA', 'SCL': 'I2C_SCL',
                                    'AIN0': 'ADC_C1', 'AIN1': 'ADC_C2', 'AIN2': 'ADC_C3', 'AIN3': 'ADC_VB'}, B)
C('100nF', '+3V3', 'GND', B)
R('100kΩ', 'CELL1', 'ADC_C1', B); R('100kΩ', 'ADC_C1', 'TAP_GND', B)
R('300kΩ', 'CELL2', 'ADC_C2', B); R('100kΩ', 'ADC_C2', 'TAP_GND', B)
R('470kΩ', 'BATP', 'ADC_C3', B); R('100kΩ', 'ADC_C3', 'TAP_GND', B)
R('1MΩ', 'VBUS_C', 'ADC_VB', B); R('100kΩ', 'ADC_VB', 'GND', B)
for n in ('ADC_C1', 'ADC_C2', 'ADC_C3', 'ADC_VB'):
    C('100nF', n, 'GND', B)
part('Q', 'C20917', 'AO3400A', {'G': 'TAP_EN', 'S': 'GND', 'D': 'TAP_GND'}, B)

# ---------------------------------------------------------------- charger: USB-C PD 20 V -> CN3763 2 A
B = 'charge'
part('J', 'C165948', 'USB-C CHARGE', {'VBUS': 'VBUS_C', 'GND': 'GND_F', 'EH': 'GND_F', 'CC1': 'PD_CC1', 'CC2': 'PD_CC2',
                                     'DP1': 'PD_DP', 'DP2': 'PD_DP', 'DN1': 'PD_DM', 'DN2': 'PD_DM'}, B)
part('U', 'C42459160', 'CH224A (20V)', {'VHV': 'VBUS_C', 'VBUS': 'VBUS_C', 'GND': 'GND_F', 'CC1': 'PD_CC1', 'CC2': 'PD_CC2',
                                        'DP': 'PD_DP', 'DM': 'PD_DM', 'CFG1': 'PD_CFG', 'PG': 'PD_PG'}, B)
C('1uF', 'VBUS_C', 'GND_F', B, '0805')
R('120kΩ', 'PD_CFG', 'GND_F', B)
part('D', 'C22452', 'SS54', {'A': 'VBUS_C', 'K': 'VCHG'}, B)
C('10uF', 'VCHG', 'GND_F', B, '1206'); C('10uF', 'VCHG', 'GND_F', B, '1206'); C('100nF', 'VCHG', 'GND_F', B)
part('U', 'C84108', 'CN3763', {'VCC': 'VCHG', 'VG': 'CHG_VG', 'GND': 'GND_F', '~{CHRG}': 'CHG_CHRG', '~{DONE}': 'CHG_DONE',
                               'COM': 'CHG_COM', 'FB': 'BATP', 'BAT': 'BATP', 'CSP': 'CHG_CS', 'DRV': 'CHG_DRV'}, B)
C('100nF', 'CHG_VG', 'VCHG', B)
R('120Ω', 'CHG_COM', 'CHG_COMC', B); C('220nF', 'CHG_COMC', 'GND_F', B)
part('Q', 'C2944310', 'AO4435', {'S': 'VCHG', 'G': 'CHG_DRV', 'D': 'CHG_SW'}, B)
part('D', 'C22452', 'SS54', {'A': 'GND_F', 'K': 'CHG_SW'}, B)
part('L', 'C9400', '33uH 3A', {'1': 'CHG_SW', '2': 'CHG_CS'}, B)
part('R', 'C49164910', '60mΩ (2A)', {'1': 'CHG_CS', '2': 'BATP'}, B)
C('10uF', 'BATP', 'GND_F', B, '0805'); C('10uF', 'BATP', 'GND_F', B, '0805')

# cell balancers: HY2213 bleeds ~125 mA through 33 Ω once a cell passes 4.2 V
B = 'balance'
cells = [('GND_F', 'CELL1'), ('CELL1', 'CELL2'), ('CELL2', 'BATP')]
for k, (neg, pos) in enumerate(cells, 1):
    part('U', 'C113632', 'HY2213-BB3A', {'VDD': f'BAL_V{k}', 'VSS': neg, 'OUT': f'BAL_G{k}'}, B)
    R('100Ω', pos, f'BAL_V{k}', B)
    C('100nF', f'BAL_V{k}', neg, B)
    part('Q', 'C20917', 'AO3400A', {'G': f'BAL_G{k}', 'S': neg, 'D': f'BAL_D{k}'}, B)
    part('R', 'C53728', '33Ω 1W', {'1': pos, '2': f'BAL_D{k}'}, B)

# ---------------------------------------------------------------- camera: ESP32-S3 + UVC USB-A + microSD
B = 'cam'
part('U', 'C6186', 'AMS1117-3.3 (cam)', {'VIN': '+5V', 'VOUT': '3V3C', 'GND': 'GND'}, B)
C('10uF', '+5V', 'GND', B, '0805'); C('22uF', '3V3C', 'GND', B, '0805')
cam = {'GND': 'GND', '3V3': '3V3C', 'EN': 'CAM_EN', 'IO0': 'CAM_IO0', 'RXD0': 'CAM_RXD', 'TXD0': 'CAM_TXD',
       'IO19': 'UVC_DM', 'IO20': 'UVC_DP', 'IO12': 'SD_CLK', 'IO11': 'SD_CMD', 'IO13': 'SD_D0', 'IO14': 'SD_D1',
       'IO9': 'SD_D2', 'IO10': 'SD_D3', 'IO6': 'SD_CD', 'IO2': 'CAMLED_R'}
part('U', 'C2913202', 'ESP32-S3-WROOM-1-N16R8', cam, B)
C('22uF', '3V3C', 'GND', B, '0805'); C('100nF', '3V3C', 'GND', B)
R('10kΩ', '3V3C', 'CAM_EN', B); C('1uF', 'CAM_EN', 'GND', B)
R('10kΩ', '3V3C', 'CAM_IO0', B)
part('SW', 'C318884', 'CAM RESET', {'1': 'CAM_EN', '4': 'GND'}, B)
part('SW', 'C318884', 'CAM BOOT', {'1': 'CAM_IO0', '4': 'GND'}, B)
R('1kΩ', 'CAMLED_R', 'CAMLED_A', B); part('D', 'C2286', 'CAM LED', {'A': 'CAMLED_A', 'K': 'GND'}, B)
parts.remove(R('1kΩ', 'LINK_C2H_C', 'LINK_C2H', B))   # wired camera link dropped (no route); app starts recording over Wi-Fi. Ref R142 stays unused.
# microSD, 4-bit SDMMC
part('J', 'C91145', 'microSD', {'DAT2(RSV)': 'SD_D2', 'CDDAT3(CS)': 'SD_D3', 'CMD(DI)': 'SD_CMD', 'VDD': '3V3C',
                                'CLK(SCLK)': 'SD_CLK', 'VSS': 'GND', 'DAT0(D0)': 'SD_D0', 'DAT1(RSV)': 'SD_D1',
                                'CD': 'SD_CD', 'GND': 'GND'}, B)
for n in ('SD_CMD', 'SD_D0', 'SD_D1', 'SD_D2', 'SD_D3', 'SD_CD'):
    R('10kΩ', '3V3C', n, B)
C('100nF', '3V3C', 'GND', B)
# USB-A host port for the UVC camera
part('F', 'C70077', '0.5A polyfuse', {'1': '+5V', '2': 'UVC_VBUS'}, B)
part('J', 'C456018', 'USB-A CAMERA', {'VCC': 'UVC_VBUS', 'D-': 'UVC_DM', 'D+': 'UVC_DP', 'GND': 'GND', 'SHLD': 'GND'}, B)
C('22uF', 'UVC_VBUS', 'GND', B, '0805'); C('22uF', 'UVC_VBUS', 'GND', B, '0805')
# USB-C programming port: CH340C + auto-reset
part('J', 'C2765186', 'USB-C CAM PROG', {'GND': 'GND', 'EH': 'GND', 'CC1': 'CP_CC1', 'CC2': 'CP_CC2',
                                       'Dp1': 'CP_DP', 'Dp2': 'CP_DP', 'Dn1': 'CP_DM', 'Dn2': 'CP_DM'}, B)
R('5.1kΩ', 'CP_CC1', 'GND', B); R('5.1kΩ', 'CP_CC2', 'GND', B)
part('U', 'C84681', 'CH340C', {'GND': 'GND', 'VCC': '3V3C', 'V3': '3V3C', 'TXD': 'CAM_RXD', 'RXD': 'CAM_TXD',
                               'D+': 'CP_DP', 'D-': 'CP_DM', '~{DTR}': 'CP_DTR', '~{RTS}': 'CP_RTS'}, B)
C('100nF', '3V3C', 'GND', B)
part('Q', 'C20526', 'MMBT3904', {'B': 'AR_B1', 'E': 'CP_RTS', 'C': 'CAM_EN'}, B)
R('10kΩ', 'CP_DTR', 'AR_B1', B)
part('Q', 'C20526', 'MMBT3904', {'B': 'AR_B2', 'E': 'CP_DTR', 'C': 'CAM_IO0'}, B)
R('10kΩ', 'CP_RTS', 'AR_B2', B)

# star ground: logic GND meets the battery/firing ground at one net tie, next to the XT60
parts.append(dict(ref='NT1', lcsc=None, value='STAR GND', fp=('custom', 'NETTIE'), pads={'1': 'GND_F', '2': 'GND'}, block='power'))

if __name__ == '__main__':
    nets = {}
    for p in parts:
        for pad, n in p['pads'].items():
            nets.setdefault(n, []).append(f"{p['ref']}.{pad}")
    print(len(parts), 'parts', len(nets), 'nets')
    for n, l in sorted(nets.items()):
        if len(l) < 2:
            print('SINGLE-PIN NET', n, l)
