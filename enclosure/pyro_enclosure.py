"""
PyroIgniter enclosure — v2, built around the PyroIgniter FB-8 PCB (158 x 64 mm)

Exports:
  out/enclosure_body.step / .stl
  out/enclosure_lid.step  / .stl
  out/battery_holddown.step / .stl
  out/enclosure_assembly.step   (all parts in place, for Onshape)

Every dimension that depends on a real part is in the PARAMETERS block.
Items marked VERIFY are from datasheets or best guesses — measure your
part before the final print.

Needs pcb/pyroigniter_fb8_parts.json: run `python3 build_board.py` in pcb/ first.
"""
import json
import os
import cadquery as cq

HERE = os.path.dirname(os.path.abspath(__file__))
# Mechanical data straight from the PCB generator (hole, USB and resistor positions)
_parts = json.load(open(os.path.join(HERE, "..", "pcb", "pyroigniter_fb8_parts.json")))["parts"]
PCBPOS = {p["ref"]: (p["x"], p["y"]) for p in _parts}

# ───────────────────────── PARAMETERS (mm) ─────────────────────────
WALL = 3.0          # side walls
FLOOR = 4.0         # floor thickness (battery is 2.2 kg)
LID_T = 3.0         # lid plate thickness
CORNER_R = 4.0      # outer vertical edge fillet

# Battery: Power-Sonic PS-1270 F1  151 x 65 x 94 (98 over terminals)
BATT_L, BATT_W, BATT_H = 151.0, 65.0, 94.0
BATT_CLEAR = 1.5            # per side in the pocket
BATT_RIM_H = 4.0            # locating rim height on floor
TERMINAL_HEADROOM = 27.0    # above battery case for spade connectors + bend

# PCB: PyroIgniter FB-8 v2 — 158 x 64 x 1.6, 4x M3 holes (positions from the PCB file)
PCB_L, PCB_W, PCB_T = 158.0, 64.0, 1.6
PCB_HOLES = [PCBPOS[h] for h in ("H1", "H2", "H3", "H4")]   # board coords, y=0 is the terminal edge
STANDOFF_H = 8.0
STANDOFF_D = 8.0
STANDOFF_PILOT = 4.0        # M3 heat-set insert (use 2.5 for M3 self-tap)
BACK_GAP = 20.0             # terminal edge -> back wall: room for GX12 solder cups + a screwdriver
FRONT_GAP = 2.0
END_GAP = 10.0              # USB-C edge -> +X wall (clears the corner post)
USB_POS = PCBPOS["J3"]
USB_Z_ABOVE_PCB = 1.6       # HRO TYPE-C-31-M-12 receptacle centre above the board
RES_POS = [PCBPOS[f"R{60 + n}"] for n in range(1, 9)]   # upright 10 W resistor bodies
RES_BODY = 12.5

ELEC_BAY_W = PCB_W + BACK_GAP + FRONT_GAP   # width of electronics bay
DIVIDER_T = 3.0
DIVIDER_H = 60.0            # partial wall between battery and board

# Lid screws: M3 into heat-set inserts (or 2.8 mm for self-tap)
CORNER_POST = 9.0
INSERT_HOLE = 4.0           # M3 heat-set insert hole
INSERT_DEPTH = 8.0
LID_SCREW_CLEAR = 3.4
LID_LIP_W, LID_LIP_H, LID_LIP_GAP = 2.0, 4.0, 0.3

# Lid panel parts (hole diameters)
KEY_HOLE_D = 19.0     # Honeywell 84825-01 key switch — VERIFY cutout on datasheet
TOGGLE_HOLE_D = 6.5   # E-Switch 100SP 1/4" bushing
LED_HOLE_D = 5.2      # 5 mm LED (or 8 mm for a snap-in bezel)
BUZZER_HOLE_D = 12.5  # PUI AI-1223 12 mm
ENGRAVE = True        # labels on lid
ENGRAVE_DEPTH = 0.6

# Back connector plate (firing outputs) — separate printed part
LEAD_HOLES = 8          # one per firing channel
CONNECTOR_HOLE_D = 12.2 # 12.2 = GX12 aviation connector (keyed, locking)
                        # 12.5 = PG7 cable gland, 6.5 = plain grommet
LEAD_HOLE_Z = 45.0      # plate centre height above floor top
PLATE_WIN_L, PLATE_WIN_H = 150.0, 28.0   # window in the back wall
PLATE_T = 3.0
PLATE_SCREW_PILOT = 2.5  # M3 self-tap into the wall bosses
PLATE_SCREW_CLEAR = 3.4
USB_W, USB_H = 14.0, 9.0      # big enough for a cable overmold to reach the recessed socket
VENT_SLOTS = 5
VENT_W, VENT_H = 3.0, 18.0

# Battery hold-down bar
BAR_W, BAR_T = 18.0, 6.0
PILLAR = 10.0
HOLDDOWN_SCREW_PILOT = 3.3   # M4 self-tap / or 5.6 for M4 insert
BAR_Y_OFFSET = 0.0           # move bar off centre if it hits the terminals

# ───────────────────────── DERIVED ─────────────────────────
POCKET_L = BATT_L + 2 * BATT_CLEAR
POCKET_W = BATT_W + 2 * BATT_CLEAR
IN_L = max(POCKET_L, PCB_L) + 2 * (PILLAR + 3)      # interior length (X)
BATT_BAY_W = POCKET_W
IN_W = BATT_BAY_W + DIVIDER_T + ELEC_BAY_W           # interior width (Y)
IN_H = BATT_H + TERMINAL_HEADROOM + 6                # interior height (Z)
OUT_L, OUT_W = IN_L + 2 * WALL, IN_W + 2 * WALL
OUT_H = FLOOR + IN_H

batt_cy = BATT_BAY_W / 2                 # interior coords: origin at inner corner
elec_y0 = BATT_BAY_W + DIVIDER_T
elec_cy = elec_y0 + ELEC_BAY_W / 2
cx = IN_L / 2


def at(x, y):
    """interior coords -> world coords (box centred on origin in XY)"""
    return (x - IN_L / 2, y - IN_W / 2)


# ───────────────────────── BODY ─────────────────────────
body = (cq.Workplane("XY")
        .box(OUT_L, OUT_W, OUT_H, centered=(True, True, False))
        .edges("|Z").fillet(CORNER_R))
cavity = (cq.Workplane("XY").workplane(offset=FLOOR)
          .box(IN_L, IN_W, IN_H + 1, centered=(True, True, False)))
body = body.cut(cavity)

# corner posts with insert holes
posts = []
for px in (CORNER_POST / 2, IN_L - CORNER_POST / 2):
    for py in (CORNER_POST / 2, IN_W - CORNER_POST / 2):
        posts.append(at(px, py))
post_solid = (cq.Workplane("XY").workplane(offset=FLOOR)
              .pushPoints(posts).rect(CORNER_POST, CORNER_POST)
              .extrude(IN_H))
body = body.union(post_solid)
body = body.cut(cq.Workplane("XY").workplane(offset=OUT_H)
                .pushPoints(posts).circle(INSERT_HOLE / 2)
                .extrude(-INSERT_DEPTH))

# battery locating rim (a frame, not a solid tub, saves plastic)
rim_outer = (cq.Workplane("XY").workplane(offset=FLOOR)
             .center(*at(cx, batt_cy))
             .rect(POCKET_L + 6, POCKET_W).extrude(BATT_RIM_H))
rim_inner = (cq.Workplane("XY").workplane(offset=FLOOR)
             .center(*at(cx, batt_cy))
             .rect(POCKET_L, POCKET_W).extrude(BATT_RIM_H))
body = body.union(rim_outer.cut(rim_inner))

# hold-down pillars at each end of the battery
pillar_top = FLOOR + BATT_H + 0.5          # bar presses lightly on case
pillar_pts = [at(PILLAR / 2 + 1, batt_cy + BAR_Y_OFFSET),
              at(IN_L - PILLAR / 2 - 1, batt_cy + BAR_Y_OFFSET)]
pillars = (cq.Workplane("XY").workplane(offset=FLOOR)
           .pushPoints(pillar_pts).rect(PILLAR, PILLAR)
           .extrude(pillar_top - FLOOR))
body = body.union(pillars)
body = body.cut(cq.Workplane("XY").workplane(offset=pillar_top)
                .pushPoints(pillar_pts).circle(HOLDDOWN_SCREW_PILOT / 2)
                .extrude(-14))

# divider wall
divider = (cq.Workplane("XY").workplane(offset=FLOOR)
           .center(*at(cx, BATT_BAY_W + DIVIDER_T / 2))
           .rect(IN_L, DIVIDER_T).extrude(DIVIDER_H))
body = body.union(divider)
# PCB placement in interior coords: board x runs along +X, board y=0 (terminals) faces the back wall
pcb_x0 = IN_L - END_GAP - PCB_L
pcb_ytop = IN_W - BACK_GAP
def board(bx, by):
    return pcb_x0 + bx, pcb_ytop - by

# wire pass notch in the divider, right in front of the BATTERY terminal (J1)
body = body.cut(cq.Workplane("XY").workplane(offset=FLOOR + DIVIDER_H - 15)
                .center(*at(board(*PCBPOS["J1"])[0], BATT_BAY_W + DIVIDER_T / 2))
                .rect(20, DIVIDER_T + 2).extrude(16))

# PCB standoffs at the board's four M3 holes
so_pts = [at(*board(hx, hy)) for hx, hy in PCB_HOLES]
body = body.union(cq.Workplane("XY").workplane(offset=FLOOR)
                  .pushPoints(so_pts).circle(STANDOFF_D / 2).extrude(STANDOFF_H))
body = body.cut(cq.Workplane("XY").workplane(offset=FLOOR + STANDOFF_H)
                .pushPoints(so_pts).circle(STANDOFF_PILOT / 2).extrude(-STANDOFF_H))

# BACK wall (+Y, electronics side): window for a bolt-on connector plate
win_z = FLOOR + LEAD_HOLE_Z
body = body.cut(cq.Workplane("XZ", origin=(0, OUT_W / 2 + 1, 0))
                .center(0, win_z).rect(PLATE_WIN_L, PLATE_WIN_H)
                .extrude(WALL + 2))
plate_screw_pts = [(sx * (PLATE_WIN_L / 2 + 5), win_z + sz * (PLATE_WIN_H / 2 - 4))
                   for sx in (-1, 1) for sz in (-1, 1)]
# bosses inside the wall for the plate screws
body = body.union(cq.Workplane("XZ", origin=(0, IN_W / 2, 0))
                  .pushPoints(plate_screw_pts).rect(9, 9).extrude(6))
body = body.cut(cq.Workplane("XZ", origin=(0, OUT_W / 2 + 1, 0))
                .pushPoints(plate_screw_pts).circle(PLATE_SCREW_PILOT / 2)
                .extrude(WALL + 8))

# USB-C access on the +X end wall, lined up with the board's receptacle
usb_y = at(*board(*USB_POS))[1]
usb_z = FLOOR + STANDOFF_H + PCB_T + USB_Z_ABOVE_PCB
body = body.cut(cq.Workplane("YZ", origin=(OUT_L / 2 - WALL - 1, 0, 0))
                .center(usb_y, usb_z).rect(USB_W, USB_H)
                .extrude(WALL + 2))

# vent slots high on the battery-side long wall (-Y)
v_pitch = 8.0
v_pts = [(-(VENT_SLOTS - 1) * v_pitch / 2 + i * v_pitch, OUT_H - 12 - VENT_H / 2)
         for i in range(VENT_SLOTS)]
body = body.cut(cq.Workplane("XZ", origin=(0, -OUT_W / 2 + WALL + 1, 0))
                .pushPoints(v_pts).slot2D(VENT_H, VENT_W, angle=90)
                .extrude(WALL + 2))

# ───────────────────────── LID ─────────────────────────
lid = (cq.Workplane("XY").box(OUT_L, OUT_W, LID_T, centered=(True, True, False))
       .edges("|Z").fillet(CORNER_R))
lip_out = (cq.Workplane("XY").rect(IN_L - 2 * LID_LIP_GAP, IN_W - 2 * LID_LIP_GAP)
           .extrude(-LID_LIP_H))
lip_in = (cq.Workplane("XY").rect(IN_L - 2 * (LID_LIP_GAP + LID_LIP_W),
                                  IN_W - 2 * (LID_LIP_GAP + LID_LIP_W))
          .extrude(-LID_LIP_H))
lid = lid.union(lip_out.cut(lip_in))
# notch the lip around the corner posts
lid = lid.cut(cq.Workplane("XY").pushPoints(posts)
              .rect(CORNER_POST + 1, CORNER_POST + 1).extrude(-LID_LIP_H - 1))
lid = lid.cut(cq.Workplane("XY").pushPoints(posts)
              .circle(LID_SCREW_CLEAR / 2).extrude(LID_T + 1))

# control panel over the electronics bay
panel = [
    ("ARM",   KEY_HOLE_D,    IN_L * 0.22),
    ("PWR",   TOGGLE_HOLE_D, IN_L * 0.47),
    ("LINK",  LED_HOLE_D,    IN_L * 0.65),
    ("",      BUZZER_HOLE_D, IN_L * 0.83),
]
for label, d, px in panel:
    x, y = at(px, elec_cy + 4)
    lid = lid.cut(cq.Workplane("XY").center(x, y).circle(d / 2)
                  .extrude(LID_T + 1, both=True))
    if ENGRAVE and label:
        try:
            txt = (cq.Workplane("XY").workplane(offset=LID_T - ENGRAVE_DEPTH)
                   .center(x, y - d / 2 - 7)
                   .text(label, 6, ENGRAVE_DEPTH + 0.1, kind="bold"))
            lid = lid.cut(txt)
        except Exception as e:      # no font available — skip labels
            print("label skipped:", e)
            ENGRAVE = False

# ───────────────────────── HOLD-DOWN BAR ─────────────────────────
bar_len = IN_L - 2
bar = (cq.Workplane("XY").box(bar_len, BAR_W, BAR_T, centered=(True, True, False))
       .edges("|Z").fillet(3))
bar_holes = [(-(IN_L / 2) + PILLAR / 2 + 1, 0), ((IN_L / 2) - PILLAR / 2 - 1, 0)]
bar = bar.cut(cq.Workplane("XY").pushPoints(bar_holes).circle(4.5 / 2)
              .extrude(BAR_T + 1))
# stiffening rib
bar = bar.union(cq.Workplane("XY").workplane(offset=BAR_T)
                .rect(bar_len - 30, 4).extrude(6))

# ───────────────────────── BACK CONNECTOR PLATE ─────────────────────────
PLATE_L, PLATE_H = PLATE_WIN_L + 22, PLATE_WIN_H + 10
plate = (cq.Workplane("XY").box(PLATE_L, PLATE_H, PLATE_T, centered=(True, True, False))
         .edges("|Z").fillet(3))
c_pitch = (PLATE_WIN_L - CONNECTOR_HOLE_D - 8) / (LEAD_HOLES - 1)
c_pts = [(-(LEAD_HOLES - 1) * c_pitch / 2 + i * c_pitch, 0) for i in range(LEAD_HOLES)]
plate = plate.cut(cq.Workplane("XY").pushPoints(c_pts)
                  .circle(CONNECTOR_HOLE_D / 2).extrude(PLATE_T + 1))
plate = plate.cut(cq.Workplane("XY")
                  .pushPoints([(x, z - win_z) for x, z in plate_screw_pts])
                  .circle(PLATE_SCREW_CLEAR / 2).extrude(PLATE_T + 1))
if ENGRAVE:
    for i, (x, _) in enumerate(c_pts):
        try:
            plate = plate.cut(cq.Workplane("XY").workplane(offset=PLATE_T - ENGRAVE_DEPTH)
                              .center(x, CONNECTOR_HOLE_D / 2 + 3.5)
                              .text(str(i + 1), 4.5, ENGRAVE_DEPTH + 0.1, kind="bold"))
        except Exception:
            break

# ───────────────────────── RESISTOR COMB ─────────────────────────
# Slides down over the eight upright 10 W resistors ~25 mm above the board so they
# can't lean into each other (or the lid) when the box gets carried around.
COMB_T, COMB_Z = 3.0, 30.0
res_xy = [board(x, y) for x, y in RES_POS]
rx0, rx1 = min(p[0] for p in res_xy), max(p[0] for p in res_xy)
comb = (cq.Workplane("XY").center((rx0 + rx1) / 2 - cx, 0)
        .rect(rx1 - rx0 + RES_BODY + 8, RES_BODY + 8).extrude(COMB_T).edges("|Z").fillet(2))
comb = comb.cut(cq.Workplane("XY").pushPoints([(x - cx, 0) for x, _ in res_xy])
                .rect(RES_BODY + 0.6, RES_BODY + 0.6).extrude(COMB_T + 1))

# board stand-in for the assembly (with resistor blocks) so fit can be checked in Onshape
pcb_c = at(*board(PCB_L / 2, PCB_W / 2))
pcb_dummy = (cq.Workplane("XY").workplane(offset=FLOOR + STANDOFF_H)
             .center(*pcb_c).rect(PCB_L, PCB_W).extrude(PCB_T))
pcb_dummy = pcb_dummy.union(cq.Workplane("XY").workplane(offset=FLOOR + STANDOFF_H + PCB_T)
                            .pushPoints([at(x, y) for x, y in res_xy]).rect(RES_BODY, RES_BODY).extrude(50))
term_y = board(0, 6)[1]
pcb_dummy = pcb_dummy.union(cq.Workplane("XY").workplane(offset=FLOOR + STANDOFF_H + PCB_T)
                            .center(*at(pcb_x0 + 77, term_y)).rect(140, 11).extrude(12))

# ───────────────────────── EXPORT ─────────────────────────
out = os.path.join(HERE, "out")
os.makedirs(out, exist_ok=True)
for name, part in [("enclosure_body", body), ("enclosure_lid", lid),
                   ("battery_holddown", bar), ("connector_plate", plate), ("resistor_comb", comb)]:
    cq.exporters.export(part, f"{out}/{name}.step")
    cq.exporters.export(part, f"{out}/{name}.stl", tolerance=0.05, angularTolerance=0.1)

bar_world = bar.translate((0, at(0, batt_cy + BAR_Y_OFFSET)[1], pillar_top))
lid_world = lid.translate((0, 0, OUT_H))
asm = (cq.Assembly()
       .add(body, name="body", color=cq.Color(0.25, 0.25, 0.28))
       .add(bar_world, name="holddown", color=cq.Color(0.8, 0.4, 0.1))
       .add(plate.rotate((0, 0, 0), (1, 0, 0), -90)
            .translate((0, OUT_W / 2 + PLATE_T, win_z)),
            name="connector_plate", color=cq.Color(0.8, 0.1, 0.1))
       .add(pcb_dummy, name="pcb_fb8", color=cq.Color(0.1, 0.45, 0.2))
       .add(comb.translate((0, at(0, res_xy[0][1])[1], FLOOR + STANDOFF_H + PCB_T + COMB_Z)),
            name="resistor_comb", color=cq.Color(0.9, 0.9, 0.9))
       .add(lid_world, name="lid", color=cq.Color(0.6, 0.6, 0.65, 0.6)))
asm.save(f"{out}/enclosure_assembly.step")

print(f"Outside: {OUT_L:.1f} x {OUT_W:.1f} x {OUT_H + LID_T:.1f} mm (L x W x H with lid)")
print(f"Inside : {IN_L:.1f} x {IN_W:.1f} x {IN_H:.1f} mm")
