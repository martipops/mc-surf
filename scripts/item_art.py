# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow"]
# ///
"""The mod's item and block art, drawn from code: uv run scripts/item_art.py [contact-sheet.png].

Original 16x16 pixel art in a vanilla-like style, one colour language: the ramp nodes are teal badges with the path
they make drawn on them, the zones are badges in their role's colour (start green, checkpoint yellow, finish red,
reset purple) with a glyph, the scaffold is a bamboo frame, the Ramp Tool a handle with a ramp wedge. Writes
textures/item/<name>.png (the hotbar and inventory icon) and textures/block/<name>_top.png and <name>_side.png (the
placed block) under src/main/resources/assets/mcsurf; with an argument, also a contact sheet of every icon at
inventory scales and in a hotbar.
"""
import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw

SIZE = 16
SUPER = 8  # supersampling for the glyphs' strokes
STROKE = 1.7  # glyph stroke width, pixels
THRESHOLD = 0.45  # coverage that makes a glyph pixel
ROOT = Path(__file__).resolve().parent.parent / "src/main/resources/assets/mcsurf/textures"

WHITE = (250, 250, 245)
BLACK = (28, 28, 30)
# The nodes' points on their path: amber, as the builder's points read against a ramp.
AMBER = (246, 182, 58)
# Each role: (outline, shade, fill, light), darkest to lightest.
TEAL = ((16, 52, 60), (30, 96, 108), (46, 140, 154), (110, 205, 214))
GREEN = ((22, 62, 22), (44, 112, 38), (72, 162, 58), (140, 214, 112))
YELLOW = ((84, 62, 10), (170, 128, 22), (226, 182, 40), (252, 228, 120))
RED = ((70, 14, 14), (138, 30, 30), (196, 52, 46), (238, 124, 110))
PURPLE = ((44, 20, 66), (88, 44, 130), (130, 72, 186), (196, 150, 236))
BAMBOO = ((78, 64, 22), (136, 116, 44), (190, 170, 80), (226, 212, 130))
STONE = ((70, 72, 74), (112, 115, 117), (140, 143, 145), (170, 173, 175))
WOOD = ((54, 34, 16), (96, 64, 30), (132, 92, 48), (170, 126, 72))


def blank():
    return Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))


def mask(draw_fn):
    """A glyph's pixels: draw_fn(draw, s) strokes on a SUPER-times canvas (s scales a pixel coordinate)."""
    big = Image.new("L", (SIZE * SUPER, SIZE * SUPER), 0)
    d = ImageDraw.Draw(big)
    draw_fn(d, lambda v: v * SUPER)
    small = big.resize((SIZE, SIZE), Image.BOX)
    return {(x, y) for y in range(SIZE) for x in range(SIZE) if small.getpixel((x, y)) >= THRESHOLD * 255}


def stroke(d, s, pts, width=STROKE):
    d.line([(s(x), s(y)) for x, y in pts], fill=255, width=int(width * SUPER), joint="curve")
    r = width * SUPER / 2
    for x, y in (pts[0], pts[-1]):
        d.ellipse([s(x) - r, s(y) - r, s(x) + r, s(y) + r], fill=255)


def dots(*corners):
    """Nodes: 2x2 squares with their top-left corners at these (x, y)."""
    return {(x + dx, y + dy) for x, y in corners for dx in (0, 1) for dy in (0, 1)}


def arc_pts(cx, cy, r, a0, a1, n=40):
    return [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n)))
            for i in range(n + 1)]


def bezier(p0, p1, p2, p3, n=40):
    out = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        out.append(tuple(u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * e for a, b, c, e in zip(p0, p1, p2, p3)))
    return out


# --- glyphs: sets of (x, y) pixels ---

# Each node glyph: (the path's pixels, the nodes' pixels on it).

def glyph_line():
    return mask(lambda d, s: stroke(d, s, [(4.5, 11.5), (11.5, 4.5)])), dots((3, 11), (11, 3))


def glyph_arc():
    return mask(lambda d, s: stroke(d, s, arc_pts(12.5, 12.5, 8.5, 180, 270))), dots((3, 11), (11, 3))


def glyph_spline():
    return mask(lambda d, s: stroke(d, s, bezier((3.5, 11.5), (13.5, 11.5), (2.5, 4.5), (12.5, 4.5)), 1.5)), dots((2, 11), (12, 3))


def glyph_arc3():
    return mask(lambda d, s: stroke(d, s, arc_pts(8, 11, 5.5, 180, 360))), dots((2, 10), (7, 5), (13, 10))


def glyph_start():
    g = mask(lambda d, s: d.polygon([(s(5), s(3.5)), (s(12.5), s(8)), (s(5), s(12.5))], fill=255))
    return g


def glyph_pennant():
    """The checkpoint: a pole with a triangular pennant."""
    pole = {(4, y) for y in range(3, 13)} | {(5, y) for y in range(3, 13)}
    return pole | mask(lambda d, s: d.polygon([(s(6), s(3)), (s(12.8), s(5.6)), (s(6), s(8.6))], fill=255))


def glyph_flag():
    """The finish: a pole with a square flag (checked by finish_checks)."""
    pole = {(4, y) for y in range(3, 13)}
    flag = {(x, y) for x in range(5, 12) for y in range(3, 8)}
    return pole | flag


def finish_checks():
    """The finish flag's black squares (2x2 checks on the flag)."""
    return {(x, y) for x in range(5, 12) for y in range(3, 8) if ((x - 5) // 2 + (y - 3) // 2) % 2 == 1}


# The reset ring (pixel centres between the radii), its gap (degrees, clockwise on screen from +x) and arrowhead.
RESET_CENTRE, RESET_INNER, RESET_OUTER = (7.5, 8.5), 2.4, 4.4
RESET_GAP_FROM, RESET_GAP_TO = -80, 10
RESET_HEAD, RESET_HALF_WIDTH = 3.8, 3.1


def glyph_reset():
    """A ring with a gap at the top right, and an arrowhead at the ring's top end pointing clockwise into the gap."""
    cx, cy = RESET_CENTRE
    g = set()
    for y in range(SIZE):
        for x in range(SIZE):
            dx, dy = x + 0.5 - cx, y + 0.5 - cy
            r, a = math.hypot(dx, dy), math.degrees(math.atan2(dy, dx))
            if RESET_INNER <= r <= RESET_OUTER and not RESET_GAP_FROM < a < RESET_GAP_TO:
                g.add((x, y))
    a = math.radians(RESET_GAP_FROM)
    mid = (RESET_INNER + RESET_OUTER) / 2
    p = (cx + mid * math.cos(a), cy + mid * math.sin(a))
    t = (-math.sin(a), math.cos(a))  # clockwise on screen
    n = (math.cos(a), math.sin(a))
    tri = [(p[0] + RESET_HEAD * t[0], p[1] + RESET_HEAD * t[1]),
           (p[0] + RESET_HALF_WIDTH * n[0], p[1] + RESET_HALF_WIDTH * n[1]),
           (p[0] - RESET_HALF_WIDTH * n[0], p[1] - RESET_HALF_WIDTH * n[1])]
    for y in range(SIZE):
        for x in range(SIZE):
            if inside(tri, x + 0.5, y + 0.5):
                g.add((x, y))
    return g


def inside(tri, x, y):
    """The point is in the triangle (either winding)."""
    def side(a, b):
        return (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0])
    s = [side(tri[i], tri[(i + 1) % 3]) for i in range(3)]
    return all(v >= 0 for v in s) or all(v <= 0 for v in s)


# --- whole icons ---

def badge(role):
    """A rounded plate: outline, a light top-left edge, a shaded bottom-right edge."""
    out, shade, fill, light = role
    img = blank()
    px = img.load()
    for y in range(1, 15):
        for x in range(1, 15):
            corner = (x in (1, 14)) and (y in (1, 14))
            if corner:
                continue
            edge = x in (1, 14) or y in (1, 14) or (x in (2, 13) and y in (2, 13))
            if edge:
                px[x, y] = out + (255,)
            elif x == 2 or y == 2:
                px[x, y] = light + (255,)
            elif x == 13 or y == 13:
                px[x, y] = shade + (255,)
            else:
                px[x, y] = fill + (255,)
    return img


def paint(img, pixels, colour, shadow=None):
    px = img.load()
    if shadow:
        for x, y in pixels:
            if (x + 1, y + 1) not in pixels and 0 <= x + 1 < SIZE and 0 <= y + 1 < SIZE and px[x + 1, y + 1][3]:
                px[x + 1, y + 1] = shadow + (255,)
    for x, y in pixels:
        px[x, y] = colour + (255,)


def badge_icon(role, glyph, colour=WHITE, extra=None, extra_colour=BLACK):
    img = badge(role)
    paint(img, glyph, colour, shadow=role[0])
    if extra:
        paint(img, extra, extra_colour)
    return img


def node_icon(glyph):
    path, nodes = glyph
    return badge_icon(TEAL, path | nodes, extra=nodes, extra_colour=AMBER)


def outlined_icon(role, glyph):
    """A glyph with a dark outline round it (white on a light badge needs one to read)."""
    img = badge(role)
    px = img.load()
    for x in range(SIZE):
        for y in range(SIZE):
            if (x, y) not in glyph and px[x, y][3] and any((x + dx, y + dy) in glyph for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = role[0] + (255,)
    paint(img, glyph, WHITE)
    return img


def scaffold_icon():
    out, shade, fill, light = BAMBOO
    img = blank()
    px = img.load()
    frame = {(x, y) for x in range(1, 15) for y in range(1, 15) if x in (1, 2, 13, 14) or y in (1, 2, 13, 14)}
    brace = mask(lambda d, s: (stroke(d, s, [(3, 3), (13, 13)], 1.6), stroke(d, s, [(13, 3), (3, 13)], 1.6)))
    for x, y in frame | brace:
        px[x, y] = fill + (255,)
    for x, y in frame:
        if x == 1 or y == 1:
            px[x, y] = light + (255,)
        if x == 14 or y == 14:
            px[x, y] = shade + (255,)
    # Outline round everything, and the bamboo's nodes as dark bands on the frame.
    pts = frame | brace
    for x in range(SIZE):
        for y in range(SIZE):
            if (x, y) not in pts and any((x + dx, y + dy) in pts for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = out + (255,)
    for x, y in ((7, 1), (8, 1), (7, 2), (8, 2), (7, 13), (8, 13), (7, 14), (8, 14),
                 (1, 7), (2, 7), (1, 8), (2, 8), (13, 7), (14, 7), (13, 8), (14, 8)):
        px[x, y] = shade + (255,)
    return img


def ramp_tool_icon():
    img = blank()
    px = img.load()
    # The head: a ramp wedge, a right triangle with its slope up to the right, the slope's face (two pixels deep) in
    # the nodes' teal and the body stone, shaded at the back and base.
    wedge = {(x, y) for x in range(WEDGE_X0, WEDGE_X1 + 1) for y in range(WEDGE_Y0, WEDGE_Y1 + 1)
             if y - WEDGE_Y0 >= (WEDGE_X1 - x) * (WEDGE_Y1 - WEDGE_Y0) / (WEDGE_X1 - WEDGE_X0) - 0.5}
    for x, y in wedge:
        depth = sum(1 for k in range(1, 3) if (x, y - k) not in wedge)
        if (x, y - 1) not in wedge:
            px[x, y] = TEAL[3] + (255,)
        elif depth:
            px[x, y] = TEAL[2] + (255,)
        elif x == WEDGE_X1 or y == WEDGE_Y1:
            px[x, y] = STONE[1] + (255,)
        else:
            px[x, y] = STONE[2] + (255,)
    # The handle: a stick from the bottom left into the wedge's base, lit on its top edge.
    stick = []
    for i in range(HANDLE_LENGTH):
        x, y = 1 + i, 14 - i
        if (x, y) in wedge:
            break
        stick.append((x, y))
        px[x, y] = WOOD[2] + (255,)
        if (x + 1, y) not in wedge:
            px[x + 1, y] = WOOD[1] + (255,)
    shape = wedge | set(stick) | {(x + 1, y) for x, y in stick}
    for x in range(SIZE):
        for y in range(SIZE):
            if (x, y) not in shape and any((x + dx, y + dy) in shape for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = (WOOD[0] if any((x + dx, y + dy) in stick for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1), (-1, 0)))
                            and not any((x + dx, y + dy) in wedge for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))) else STONE[0]) + (255,)
    return img


# The Ramp Tool's wedge (its corners, pixels) and handle.
WEDGE_X0, WEDGE_X1, WEDGE_Y0, WEDGE_Y1 = 5, 14, 1, 9
HANDLE_LENGTH = 9


ITEMS = {
    "line_node": lambda: node_icon(glyph_line()),
    "arc_node": lambda: node_icon(glyph_arc()),
    "arc3_node": lambda: node_icon(glyph_arc3()),
    "spline_node": lambda: node_icon(glyph_spline()),
    "start_zone": lambda: badge_icon(GREEN, glyph_start()),
    "checkpoint_zone": lambda: outlined_icon(YELLOW, glyph_pennant()),
    "finish_zone": lambda: badge_icon(RED, glyph_flag(), extra=finish_checks()),
    "reset_zone": lambda: badge_icon(PURPLE, glyph_reset()),
    "surf_scaffold": scaffold_icon,
    "ramp_tool": ramp_tool_icon,
}
ROLES = {"line_node": TEAL, "arc_node": TEAL, "arc3_node": TEAL, "spline_node": TEAL, "start_zone": GREEN,
         "checkpoint_zone": YELLOW, "finish_zone": RED, "reset_zone": PURPLE}


def block_top(name):
    """The placed block's top: the icon's badge on a full tile of its role's shade, opaque."""
    role = ROLES[name]
    tile = Image.new("RGBA", (SIZE, SIZE), role[1] + (255,))
    icon = ITEMS[name]()
    tile.alpha_composite(icon)
    px = tile.load()
    for i in range(SIZE):
        for p in ((i, 0), (0, i)):
            px[p] = role[2] + (255,)
        for p in ((i, SIZE - 1), (SIZE - 1, i)):
            px[p] = role[0] + (255,)
    return tile


def block_side(name):
    """The placed block's sides: stone with a band of its role's colour."""
    role = ROLES[name]
    tile = Image.new("RGBA", (SIZE, SIZE), STONE[2] + (255,))
    px = tile.load()
    for x in range(SIZE):
        for y in range(SIZE):
            if y in (0,) or x == 0:
                px[x, y] = STONE[3] + (255,)
            if y == SIZE - 1 or x == SIZE - 1:
                px[x, y] = STONE[1] + (255,)
            if 5 <= y <= 9:
                px[x, y] = (role[3] if y == 5 else role[1] if y == 9 else role[2]) + (255,)
    return tile


def scaffold_block():
    """The scaffold's faces: its frame on a dark gap, opaque."""
    tile = Image.new("RGBA", (SIZE, SIZE), BAMBOO[0] + (255,))
    tile.alpha_composite(scaffold_icon())
    return tile


def write():
    (ROOT / "item").mkdir(parents=True, exist_ok=True)
    (ROOT / "block").mkdir(parents=True, exist_ok=True)
    for name, make in ITEMS.items():
        make().save(ROOT / "item" / f"{name}.png")
    for name in ROLES:
        block_top(name).save(ROOT / "block" / f"{name}_top.png")
        block_side(name).save(ROOT / "block" / f"{name}_side.png")
    scaffold_block().save(ROOT / "block" / "surf_scaffold.png")


def contact_sheet(path):
    """Every icon at 1x, 2x (the hotbar at GUI scale 2) and 4x on a slot's grey, then a hotbar of them, then the
    placed blocks' faces."""
    names = list(ITEMS)
    slot_bg = (139, 139, 139, 255)
    cell = 16 * 4 + 16
    rows = []
    for scale in (1, 2, 4):
        row = Image.new("RGBA", (cell * len(names), 16 * scale + 16), (198, 198, 198, 255))
        for i, n in enumerate(names):
            bg = Image.new("RGBA", (16 * scale + 4, 16 * scale + 4), slot_bg)
            bg.alpha_composite(ITEMS[n]().resize((16 * scale, 16 * scale), Image.NEAREST), (2, 2))
            row.alpha_composite(bg, (i * cell + 4, 6))
        rows.append(row)
    # A hotbar at GUI scale 3: dark slots with the icons.
    scale = 3
    hb = Image.new("RGBA", (cell * len(names), 16 * scale + 16), (40, 40, 40, 255))
    for i, n in enumerate(names[:9] + names[9:]):
        x = i * (16 * scale + 10) + 8
        ImageDraw.Draw(hb).rectangle([x - 3, 5, x + 16 * scale + 2, 16 * scale + 10], outline=(110, 110, 110, 255), fill=(55, 55, 55, 255))
        hb.alpha_composite(ITEMS[n]().resize((16 * scale, 16 * scale), Image.NEAREST), (x, 8))
    rows.append(hb)
    faces = Image.new("RGBA", (cell * len(names), 16 * 4 * 2 + 24), (198, 198, 198, 255))
    for i, n in enumerate(list(ROLES) + ["surf_scaffold"]):
        top = block_top(n) if n in ROLES else scaffold_block()
        side = block_side(n) if n in ROLES else scaffold_block()
        faces.alpha_composite(top.resize((64, 64), Image.NEAREST), (i * cell + 8, 6))
        faces.alpha_composite(side.resize((64, 64), Image.NEAREST), (i * cell + 8, 6 + 64 + 8))
    rows.append(faces)
    sheet = Image.new("RGBA", (max(r.width for r in rows), sum(r.height for r in rows)), (198, 198, 198, 255))
    y = 0
    for r in rows:
        sheet.alpha_composite(r, (0, y))
        y += r.height
    sheet = sheet.resize((sheet.width * 2, sheet.height * 2), Image.NEAREST)
    sheet.save(path)


if __name__ == "__main__":
    write()
    if len(sys.argv) > 1:
        contact_sheet(sys.argv[1])
