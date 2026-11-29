"""
PyroIgniter 8-channel (v2: 158 x 64 mm, fits the enclosure electronics bay) firing board — generated with the KiCad 7 Python API.

Stage 1 (this file, `place`): footprints, nets, board outline, mounting holes, silkscreen.
Routing (freerouting) and copper pours are done by route_board.py.

Electrical design (all GPIOs match the "ESP32 Dev Module" firmware build, so
firmware v3 runs unchanged):

  BATTERY  J1 (+ / −)  → Q1 AO4407A P-MOSFET reverse-polarity protection → VBAT
  VBAT     → J2 pin "KEY OUT" → panel ARM KEY → J2 "KEY IN" = FIRE_BUS
  FIRE_BUS → Rn 2 Ω 10 W (SQP10) → OUTn+ ; OUTn− → Qn AO3400A drain, source GND
           gate ← 100 Ω ← 74HC595 Qx (/OE pulled HIGH by 10k = all outputs off),
           10k gate pull-down.  Continuity: OUTn− → 100k/20k → 74HC4051 → GPIO34
           Key sense: FIRE_BUS → 100k/20k → GPIO35
  LOGIC    VBAT → SS34 → TPS563201 buck (5.07 V) → SS34 ─┐
           USB-C VBUS → SS34 ─────────────────────────────┴→ +5V → AMS1117 → +3V3
           ESP32-WROOM-32E, CH340C USB-UART + 2×S8050 auto-reset (flash over USB-C)
  PANEL    J4 JST-XH-4: +5V, BUZZER− (S8050 low-side, GPIO33), LED (GPIO2), GND
"""
import json
import os
import sys

import pcbnew

FP = "/usr/share/kicad/footprints/"
OX, OY = 50.0, 50.0          # board origin in KiCad coordinates (mm)
W, H = 158.0, 64.0          # board size (mm)

board = pcbnew.BOARD()
board.SetCopperLayerCount(2)
nets = {}


def net(name):
    if name not in nets:
        n = pcbnew.NETINFO_ITEM(board, name)
        board.Add(n)
        nets[name] = n
    return nets[name]


def V(x, y):
    return pcbnew.VECTOR2I(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))


PARTS = []   # for BOM/CPL


def place(ref, lib, name, x, y, rot=0, value="", lcsc="", pads=None, side="F", assembly="smt", note=""):
    fp = pcbnew.FootprintLoad(FP + lib + ".pretty", name)
    if fp is None:
        raise SystemExit(f"footprint not found: {lib}:{name}")
    fp.SetReference(ref)
    fp.SetValue(value or name)
    board.Add(fp)
    fp.SetPosition(V(x, y))
    fp.SetOrientationDegrees(rot)
    for p in fp.Pads():
        n = (pads or {}).get(p.GetNumber())
        if n:
            p.SetNet(net(n))
    fp.Reference().SetTextSize(pcbnew.VECTOR2I(pcbnew.FromMM(0.8), pcbnew.FromMM(0.8)))
    fp.Reference().SetTextThickness(pcbnew.FromMM(0.12))
    fp.Value().SetVisible(False)
    PARTS.append(dict(ref=ref, value=value or name, footprint=f"{lib}:{name}", lcsc=lcsc,
                      assembly=assembly, note=note, x=x, y=y, rot=rot))
    return fp


# Footprint shorthands
R0603 = ("Resistor_SMD", "R_0603_1608Metric")
C0603 = ("Capacitor_SMD", "C_0603_1608Metric")
C0805 = ("Capacitor_SMD", "C_0805_2012Metric")
LED0603 = ("LED_SMD", "LED_0603_1608Metric")
SOT23 = ("Package_TO_SOT_SMD", "SOT-23")
SOIC16 = ("Package_SO", "SOIC-16_3.9x9.9mm_P1.27mm")
SMA = ("Diode_SMD", "D_SMA")
TERM = ("TerminalBlock_Phoenix", "TerminalBlock_Phoenix_MKDS-1,5-2-5.08_1x02_P5.08mm_Horizontal")
RPWR = ("Resistor_THT", "R_Axial_Power_L48.0mm_W12.5mm_P55.88mm")

# LCSC numbers (verified on JLCPCB/LCSC where marked ✓; others are JLC "basic" passives)
L = dict(
    R100="C22775", R1k="C21190", R10k="C25804", R20k="C4184", R100k="C25803", R56k="C23206 ✓",
    R5k1="C23186", R330="C23138",
    C100n="C14663", C1u="C15849", C10u25="C15850", C22u="C45783",
    LEDG="C72043", LEDR="C2286",
    SS34="C8678", AO3400A="C20917", S8050="C2146", AMS1117="C6186",
    AO4407A="C16072 ✓", TPS563201="C116592 ✓", L4u7="C341032 ✓", HC595="C5947 ✓", HC4051="C9386 ✓",
    CH340C="C84681 ✓", USBC="C165948 ✓", WROOM="C701341 ✓",
)

def r(ref, x, y, val, a, b, rot=0, lcsc=""):
    return place(ref, *R0603, x, y, rot, val, lcsc, {"1": a, "2": b})

def c(ref, x, y, val, a, b, rot=0, lcsc="", fp=C0603):
    return place(ref, *fp, x, y, rot, val, lcsc, {"1": a, "2": b})


# ============================================================== layout v2 — 158 x 64 mm, fits the electronics bay
# Back edge (y=0) faces the connector wall: all screw terminals' wire entries point at it.
# Row A y≈6  : terminals  BAT, KEY, CH1..CH8
# Row B y≈13-24: per-channel MOSFET + gate + continuity network
# Row C y≈25-40: 2R 10W resistors standing upright (one leg bent down), FIRE_BUS along y≈40
# Row D y≈44-63: logic (buck, LDO, 595, 4051, CH340, indicators); ESP32 at the left edge, antenna overhanging
RV = ("Resistor_THT", "R_Axial_Power_L48.0mm_W12.5mm_P7.62mm_Vertical")

place("J1", *TERM, 15.0, 6.0, 180, "BATTERY 12V", "", {"1": "BAT_IN", "2": "GND"}, assembly="hand",
      note="Phoenix MKDS 1,5/2-5,08 (you have these)")
place("J2", *TERM, 27.9, 6.0, 180, "ARM KEY", "", {"1": "FIRE_BUS", "2": "VBAT"}, assembly="hand",
      note="Phoenix MKDS 1,5/2-5,08 — to the panel arm key switch")
place("Q1", "Package_SO", "SOIC-8_3.9x4.9mm_P1.27mm", 9.5, 16.0, 0, "AO4407A", L["AO4407A"],
      {"1": "VBAT", "2": "VBAT", "3": "VBAT", "4": "Q1_G", "5": "BAT_IN", "6": "BAT_IN", "7": "BAT_IN", "8": "BAT_IN"})
r("R1", 9.5, 21.0, "10k", "Q1_G", "GND", 0, L["R10k"])
place("D1", *SMA, 18.0, 16.0, 0, "SS34", L["SS34"], {"1": "VIN_B", "2": "VBAT"})
r("R2", 26.0, 16.0, "100k", "FIRE_BUS", "KEY_SENSE", 90, L["R100k"])
r("R3", 26.0, 21.0, "20k", "KEY_SENSE", "GND", 90, L["R20k"])

DRV_PIN = {1: "15", 2: "1", 3: "2", 4: "3", 5: "4", 6: "5", 7: "6", 8: "7"}   # 595 QA..QH
MUX_PIN = {1: "13", 2: "14", 3: "15", 4: "12", 5: "1", 6: "5", 7: "2", 8: "4"}  # 4051 Y0..Y7
for i in range(8):
    n = i + 1
    cx = 36.6 + i * 14.5
    p1 = cx + 2.54
    place(f"J{10 + n}", *TERM, p1, 6.0, 180, f"CH{n}", "", {"1": f"OUT{n}_P", "2": f"OUT{n}_N"},
          assembly="hand", note="Phoenix MKDS 1,5/2-5,08")
    # upright 10 W resistor: body sits on pad 1 (OUTn+), bent lead = pad 2 (FIRE_BUS) toward the logic side
    place(f"R{60 + n}", *RV, cx + 1.5, 31.0, 270, "2R 10W", "", {"1": f"OUT{n}_P", "2": "FIRE_BUS"},
          assembly="hand", note="YAGEO SQP10AJB-2R mounted upright (you have these)")
    place(f"Q{10 + n}", *SOT23, cx - 3.2, 16.0, 0, "AO3400A", L["AO3400A"],
          {"1": f"GATE{n}", "2": "GND", "3": f"OUT{n}_N"})
    r(f"R{20 + n}", cx - 6.2, 19.5, "100", f"DRV{n}", f"GATE{n}", 90, L["R100"])
    r(f"R{30 + n}", cx - 3.4, 21.6, "10k", f"GATE{n}", "GND", 0, L["R10k"])
    r(f"R{40 + n}", cx + 0.6, 14.8, "100k", f"OUT{n}_N", f"CONT{n}", 90, L["R100k"])
    r(f"R{50 + n}", cx + 0.6, 19.8, "20k", f"CONT{n}", "GND", 90, L["R20k"])

# ---- buck 12 V -> 5 V
c("C1", 31.0, 50.0, "10u 25V", "VIN_B", "GND", 90, L["C10u25"], C0805)
c("C2", 34.0, 50.0, "10u 25V", "VIN_B", "GND", 90, L["C10u25"], C0805)
place("U2", "Package_TO_SOT_SMD", "SOT-23-6", 39.0, 52.0, 0, "TPS563201", L["TPS563201"],
      {"1": "GND", "2": "SW", "3": "VIN_B", "4": "FB", "5": "BUCK_EN", "6": "BST"})
c("C3", 39.0, 48.0, "100n", "BST", "SW", 0, L["C100n"])
r("R4", 39.0, 56.0, "100k", "VIN_B", "BUCK_EN", 0, L["R100k"])
r("R5", 43.0, 59.0, "56k", "V5B", "FB", 0, L["R56k"])
r("R6", 39.0, 59.0, "10k", "FB", "GND", 0, L["R10k"])
place("L1", "Inductor_SMD", "L_Taiyo-Yuden_NR-50xx", 46.0, 51.5, 90, "4.7uH 3A", L["L4u7"], {"1": "SW", "2": "V5B"})
c("C4", 51.5, 49.0, "22u", "V5B", "GND", 90, L["C22u"], C0805)
c("C5", 54.5, 49.0, "22u", "V5B", "GND", 90, L["C22u"], C0805)
place("D2", *SMA, 50.0, 57.5, 0, "SS34", L["SS34"], {"1": "+5V", "2": "V5B"})
# ---- 3.3 V LDO
place("U3", "Package_TO_SOT_SMD", "SOT-223-3_TabPin2", 62.0, 52.0, 90, "AMS1117-3.3", L["AMS1117"],
      {"1": "GND", "2": "+3V3", "3": "+5V"})
c("C6", 57.5, 60.0, "22u", "+5V", "GND", 90, L["C22u"], C0805)
c("C7", 66.5, 60.0, "22u", "+3V3", "GND", 90, L["C22u"], C0805)
c("C8", 69.0, 60.0, "100n", "+3V3", "GND", 90, L["C100n"])
# ---- 74HC595 + 74HC4051
p595 = {"8": "GND", "16": "+3V3", "10": "+3V3", "13": "SR_OE", "14": "SR_DATA", "11": "SR_CLK", "12": "SR_LATCH"}
p595.update({DRV_PIN[n]: f"DRV{n}" for n in range(1, 9)})
place("U5", *SOIC16, 77.0, 51.5, 0, "74HC595D", L["HC595"], p595)
c("C9", 77.0, 59.5, "100n", "+3V3", "GND", 0, L["C100n"])
r("R7", 72.5, 59.5, "10k", "SR_OE", "+3V3", 90, L["R10k"])
p4051 = {"3": "CONT_SIG", "6": "GND", "7": "GND", "8": "GND", "16": "+3V3", "11": "MUX_S0", "10": "MUX_S1", "9": "MUX_S2"}
p4051.update({MUX_PIN[n]: f"CONT{n}" for n in range(1, 9)})
u6 = place("U6", *SOIC16, 90.0, 51.5, 0, "74HC4051D", L["HC4051"], p4051)
_u6p = {p.GetNumber(): p.GetPosition() for p in u6.Pads()}
c("C10", 90.0, 59.5, "100n", "+3V3", "GND", 0, L["C100n"])
# ---- indicators + buzzer driver
r("R14", 99.0, 49.0, "1k", "+3V3", "LEDP_A", 90, L["R1k"])
place("D4", *LED0603, 99.0, 53.5, 90, "PWR green", L["LEDG"], {"1": "GND", "2": "LEDP_A"})
r("R15", 102.0, 49.0, "1k", "LED", "LEDS_A", 90, L["R1k"])
place("D5", *LED0603, 102.0, 53.5, 90, "STATUS red", L["LEDR"], {"1": "GND", "2": "LEDS_A"})
r("R16", 105.0, 49.0, "330", "LED", "LED_PANEL", 90, L["R330"])
place("Q4", *SOT23, 106.0, 57.0, 0, "S8050", L["S8050"], {"1": "Q4_B", "2": "GND", "3": "BUZZ_N"})
r("R17", 101.0, 58.5, "1k", "BUZZ", "Q4_B", 0, L["R1k"])
# ---- USB-C + CH340C + auto-reset (USB opening on the right edge)
place("U4", *SOIC16, 130.0, 51.5, 0, "CH340C", L["CH340C"],
      {"1": "GND", "2": "U0RX", "3": "U0TX", "4": "+3V3", "5": "USB_DP", "6": "USB_DN", "13": "DTR", "14": "RTS", "16": "+3V3"})
c("C11", 130.0, 59.5, "100n", "+3V3", "GND", 0, L["C100n"])
usb = {k: "GND" for k in ("A1", "B1", "A12", "B12", "S1")}
usb.update({k: "VBUS" for k in ("A4", "B4", "A9", "B9")})
usb.update({"A5": "CC1", "B5": "CC2", "A6": "USB_DP", "B6": "USB_DP", "A7": "USB_DN", "B7": "USB_DN"})
place("J3", "Connector_USB", "USB_C_Receptacle_HRO_TYPE-C-31-M-12", 154.6, 51.0, 90, "USB-C", L["USBC"], usb)
r("R8", 146.0, 45.5, "5.1k", "CC1", "GND", 0, L["R5k1"])
r("R9", 146.0, 58.5, "5.1k", "CC2", "GND", 0, L["R5k1"])
place("D3", *SMA, 140.0, 45.5, 0, "SS34", L["SS34"], {"1": "+5V", "2": "VBUS"})
place("Q2", *SOT23, 118.0, 48.0, 0, "S8050", L["S8050"], {"1": "Q2_B", "2": "RTS", "3": "EN"})
place("Q3", *SOT23, 118.0, 55.0, 0, "S8050", L["S8050"], {"1": "Q3_B", "2": "DTR", "3": "IO0"})
r("R10", 113.0, 48.0, "10k", "DTR", "Q2_B", 0, L["R10k"])
r("R11", 113.0, 55.0, "10k", "RTS", "Q3_B", 0, L["R10k"])
# ---- ESP32-WROOM-32E, antenna overhanging the left edge (no copper under it)
esp = {"1": "GND", "15": "GND", "38": "GND", "39": "GND", "2": "+3V3", "3": "EN",
       "6": "CONT_SIG", "7": "KEY_SENSE", "9": "BUZZ", "10": "MUX_S0", "11": "MUX_S1", "12": "MUX_S2",
       "24": "LED", "25": "IO0", "30": "SR_CLK", "31": "SR_LATCH", "33": "SR_OE",
       "34": "U0RX", "35": "U0TX", "37": "SR_DATA"}
u1 = place("U1", "RF_Module", "ESP32-WROOM-32", 15.2, 41.0, 90, "ESP32-WROOM-32E-N4", L["WROOM"], esp)
for p in list(u1.Pads()):
    if p.GetAttribute() == pcbnew.PAD_ATTRIB_PTH and p.GetDrillSize().x < pcbnew.FromMM(0.3):
        u1.Remove(p)
c("C12", 30.5, 31.5, "22u", "+3V3", "GND", 90, L["C22u"], C0805)
c("C13", 30.5, 35.5, "100n", "+3V3", "GND", 90, L["C100n"])
r("R12", 27.5, 42.0, "10k", "+3V3", "EN", 90, L["R10k"])
c("C14", 30.0, 42.0, "1u", "EN", "GND", 90, L["C1u"])
r("R13", 27.5, 46.5, "10k", "+3V3", "IO0", 90, L["R10k"])
# ---- panel connector (lid buzzer + LED)
place("J4", "Connector_JST", "JST_XH_B4B-XH-A_1x04_P2.50mm_Vertical", 9.0, 58.0, 0, "PANEL", "",
      {"1": "+5V", "2": "BUZZ_N", "3": "LED_PANEL", "4": "GND"}, assembly="hand",
      note="JST XH 4-pin: +5V, buzzer −, LED +, GND (lid buzzer + LED)")

for k, (hx, hy) in enumerate([(3.2, 4.5), (154.5, 5.0), (25.0, 60.5), (154.5, 61.0)]):
    place(f"H{k + 1}", "MountingHole", "MountingHole_3.2mm_M3", hx, hy, 0, "M3", "", {}, assembly="none")

# ============================================================== high-current copper (zones, pre-routing)
def cu_zone(netname, layer, pts, prio=2, vias=()):
    z = pcbnew.ZONE(board)
    z.SetLayer(layer); z.SetNet(net(netname)); z.SetAssignedPriority(prio)
    o = z.Outline(); o.NewOutline()
    for x, y in pts:
        o.Append(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))
    z.SetLocalClearance(pcbnew.FromMM(0.3)); z.SetMinThickness(pcbnew.FromMM(0.25))
    z.SetPadConnection(pcbnew.ZONE_CONNECTION_FULL)
    board.Add(z)
    for vx, vy in vias:
        v = pcbnew.PCB_VIA(board)
        v.SetPosition(V(vx, vy)); v.SetWidth(pcbnew.FromMM(0.8)); v.SetDrill(pcbnew.FromMM(0.4))
        v.SetNet(net(netname)); v.SetLocked(True)
        board.Add(v)

F, B = pcbnew.F_Cu, pcbnew.B_Cu

def trk(netname, layer, pts, w):
    for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
        t = pcbnew.PCB_TRACK(board)
        t.SetStart(V(x0, y0)); t.SetEnd(V(x1, y1)); t.SetWidth(pcbnew.FromMM(w))
        t.SetLayer(layer); t.SetNet(net(netname)); t.SetLocked(True)
        board.Add(t)

def via(netname, x, y, d=0.8, drill=0.4):
    v = pcbnew.PCB_VIA(board)
    v.SetPosition(V(x, y)); v.SetWidth(pcbnew.FromMM(d)); v.SetDrill(pcbnew.FromMM(drill))
    v.SetNet(net(netname)); v.SetLocked(True)
    board.Add(v)

# Hand-routed high-current paths (locked, so the autorouter works around them).
# Battery + (J1-1) -> AO4407A drain pins 5-8
cu_zone("BAT_IN", F, [(10.6, 18.4), (10.6, 12.0), (12.5, 9.6), (12.5, 2.8), (17.6, 2.8), (17.6, 9.6), (14.6, 12.0), (14.6, 18.4)])
# AO4407A source pins 1-3 -> VBAT: F.Cu stub, via cluster, B.Cu run to ARM KEY (J2-2) and the logic diode D1
trk("VBAT", F, [(7.025, 14.1), (7.025, 16.6)], 1.2)
trk("VBAT", F, [(7.025, 14.1), (5.0, 12.4)], 1.5)
for vx, vy in ((4.4, 11.8), (5.6, 11.8), (4.4, 13.0), (5.6, 13.0)):
    via("VBAT", vx, vy)
trk("VBAT", F, [(4.4, 11.8), (5.6, 13.0)], 1.2); trk("VBAT", F, [(5.6, 11.8), (4.4, 13.0)], 1.2)
trk("VBAT", B, [(4.4, 12.4), (22.82, 12.4), (22.82, 6.0)], 2.5)
via("VBAT", 20.6, 12.4); trk("VBAT", F, [(20.6, 12.4), (20.0, 16.0)], 1.0)
# ARM KEY return (J2-1) = FIRE_BUS: F.Cu riser, via cluster, 3 mm B.Cu bus under every resistor's FIRE lead
trk("FIRE_BUS", F, [(27.9, 6.0), (27.9, 38.6)], 2.0)
for vx, vy in ((27.4, 37.9), (28.4, 37.9), (27.4, 39.3), (28.4, 39.3)):
    via("FIRE_BUS", vx, vy)
trk("FIRE_BUS", B, [(27.4, 38.6), (36.6 + 7 * 14.5 + 1.5, 38.6)], 3.0)

def keepout(pts):
    k = pcbnew.ZONE(board)
    k.SetIsRuleArea(True); k.SetDoNotAllowTracks(True); k.SetDoNotAllowVias(True); k.SetDoNotAllowCopperPour(False)
    k.SetLayerSet(pcbnew.LSET(pcbnew.F_Cu).AddLayer(pcbnew.B_Cu))
    o = k.Outline(); o.NewOutline()
    for x, y in pts:
        o.Append(pcbnew.FromMM(OX + x), pcbnew.FromMM(OY + y))
    board.Add(k)
E_K = 0.6
keepout([(0, 0), (W, 0), (W, E_K), (0, E_K)]); keepout([(0, H - E_K), (W, H - E_K), (W, H), (0, H)])
keepout([(0, 0), (E_K, 0), (E_K, H), (0, H)]); keepout([(W - E_K, 0), (W, 0), (W, H), (W - E_K, H)])

# U6 /E, VEE and GND (pins 6-7-8) tied together on the pads so nothing routes between them
for a_, b_ in (("6", "7"), ("7", "8")):
    t = pcbnew.PCB_TRACK(board); t.SetStart(_u6p[a_]); t.SetEnd(_u6p[b_]); t.SetWidth(pcbnew.FromMM(0.4))
    t.SetLayer(pcbnew.F_Cu); t.SetNet(net("GND")); t.SetLocked(True); board.Add(t)

# ============================================================== outline + silkscreen
def seg(layer, a, b, w=0.1):
    s = pcbnew.PCB_SHAPE(board)
    s.SetShape(pcbnew.SHAPE_T_SEGMENT)
    s.SetStart(V(*a)); s.SetEnd(V(*b))
    s.SetLayer(layer); s.SetWidth(pcbnew.FromMM(w))
    board.Add(s)

def arc(layer, center, start, angle):
    s = pcbnew.PCB_SHAPE(board)
    s.SetShape(pcbnew.SHAPE_T_ARC)
    s.SetCenter(V(*center)); s.SetStart(V(*start))
    s.SetArcAngleAndEnd(pcbnew.EDA_ANGLE(angle, pcbnew.DEGREES_T))
    s.SetLayer(layer); s.SetWidth(pcbnew.FromMM(0.1))
    board.Add(s)

R_C = 3.0
E = pcbnew.Edge_Cuts
seg(E, (R_C, 0), (W - R_C, 0)); seg(E, (W, R_C), (W, H - R_C))
seg(E, (W - R_C, H), (R_C, H)); seg(E, (0, H - R_C), (0, R_C))
arc(E, (W - R_C, R_C), (W - R_C, 0), 90); arc(E, (W - R_C, H - R_C), (W, H - R_C), 90)
arc(E, (R_C, H - R_C), (R_C, H), 90); arc(E, (R_C, R_C), (0, R_C), 90)

def text(t, x, y, size=1.2, layer=pcbnew.F_SilkS, bold=False):
    tx = pcbnew.PCB_TEXT(board)
    tx.SetText(t); tx.SetPosition(V(x, y)); tx.SetLayer(layer)
    tx.SetTextSize(pcbnew.VECTOR2I(pcbnew.FromMM(size), pcbnew.FromMM(size)))
    tx.SetTextThickness(pcbnew.FromMM(size * (0.2 if bold else 0.15)))
    board.Add(tx)

text("BAT+ BAT−", 12.0, 12.6, 0.9)
text("KEY  KEY", 25.0, 12.6, 0.9)
for i in range(8):
    text(f"CH{i + 1}  −   +", 36.6 + i * 14.5, 12.4, 0.9)
text("FIRE BUS", 145.0, 41.5, 0.9)
text("PyroIgniter FB-8 v2", 80.0, 62.3, 1.2, bold=True)
text("Arm key: in LAST, out FIRST", 118.0, 62.3, 0.9)
text("PANEL +5V BZ- LED GND", 9.0, 53.5, 0.8)
text("USB", 150.0, 52.0, 0.8)

out = sys.argv[1] if len(sys.argv) > 1 else "pyroigniter_fb8.kicad_pcb"
board.Save(out)
json.dump(dict(parts=PARTS, nets=sorted(nets)), open(os.path.splitext(out)[0] + "_parts.json", "w"), indent=1)
print("saved", out, "parts:", len(PARTS), "nets:", len(nets))
