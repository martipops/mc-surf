#!/usr/bin/env python3
"""Read mc-surf .mcsr replays (docs/replays.md, formats 1 to 3) as text, so an agent can debug a run from a file.

  scripts/mcsr.py info <file>                          header, result, flagged steps
  scripts/mcsr.py events <file>                        every flagged step, one line each
  scripts/mcsr.py around <file> --event K [--window N] the ticks around the K-th flagged step (1-based)
  scripts/mcsr.py around <file> --tick T [--window N]  the ticks around tick T (frame index)
  scripts/mcsr.py ticks <file> [--from A] [--to B]     a range of ticks
  scripts/mcsr.py list <folder>                        a history folder (e.g. run/client/mcsurf/history/<course>)
  scripts/mcsr.py selftest                             writes and reads a synthetic file

Run history lives in <game dir>/mcsurf/history/<course>/ (newest 50 kept, kept/ never pruned). Only the Python
standard library is used.
"""
import argparse
import gzip
import math
import os
import struct
import sys
import tempfile

MAGIC = 0x4D435352
SPACE_MAP, SPACE_WORLD = 0, 1
BUTTONS = [(1, "W"), (2, "S"), (4, "A"), (8, "D"), (16, "jump"), (32, "duck")]
ON_GROUND_BUTTON = 64
# core/Marks.java
RAMPBUG_FIX, SPEED_LOSS, DETECTOR = 1, 2, 4
TELEPORT, RESUMED = 1 << 16, 1 << 17
# The detector's causes (core/RampbugDetector.Cause, in order): bit CAUSE_SHIFT + ordinal (Marks.cause). The first
# eight are rampbugs, the rest real geometry.
CAUSE_SHIFT = 3
CAUSES = ["ALL_SOLID", "STUCK", "CORNER", "TOO_MANY_PLANES", "TURNED_BACK", "BEVEL", "END_FACE", "UNEXPLAINED",
          "KINK", "WALL", "CEILING", "FLOOR", "BLOCK"]
FLAGGED = ~(TELEPORT | RESUMED)
DEFAULT_WINDOW = 10


# The same caps as core/RunReplay.java: frames (about 15 hours), splits, contacts per frame, tick rate.
MAX_FRAMES, MAX_SPLITS, MAX_CONTACTS, MAX_TICK_RATE = 4_000_000, 4096, 8, 1000
# core/Zone.MAX_TRACK: the highest bonus track (format 3's track field).
MAX_TRACK = 99
# What's read by default (each frame is kept as a dict): the longest the mod writes, an uploaded hour at up to 100
# steps/s (history files are 90 000 at most). --max-frames reads more.
DEFAULT_MAX_FRAMES = 400_000
max_frames_default = DEFAULT_MAX_FRAMES


class Reader:
    """Reads the inflated stream as it goes (never all at once), so a bad file fails at its first wrong field."""

    def __init__(self, f):
        self.f = f

    def bytes(self, n):
        b = self.f.read(n)
        if len(b) != n:
            raise ValueError("the file ends early")
        return b

    def take(self, fmt):
        v = struct.unpack(">" + fmt, self.bytes(struct.calcsize(">" + fmt)))
        return v if len(v) > 1 else v[0]

    def utf(self):
        return self.bytes(self.take("H")).decode("utf-8", "replace")


def finite(*vs):
    return all(math.isfinite(v) for v in vs)


def read(path, max_frames=None):
    limit = max_frames_default if max_frames is None else max_frames
    try:
        with gzip.open(path, "rb") as f:
            return parse(Reader(f), min(limit, MAX_FRAMES))
    except (OSError, EOFError, struct.error, gzip.BadGzipFile) as e:
        raise ValueError("can't read %s: %s" % (path, e))


def parse(r, max_frames):
    if r.take("i") != MAGIC:
        raise ValueError("not an .mcsr replay")
    version = r.take("H")
    if version not in (1, 2, 3):
        raise ValueError("replay format %d, this reads 1, 2 and 3" % version)
    h = {"version": version, "map": r.utf(), "sha1": r.utf(), "player": r.utf()}
    r.take("qq")
    h["time_ms"] = r.take("q")
    h["mode"], h["style"] = r.utf(), r.utf()
    h["tick_rate"], h["airaccelerate"] = r.take("d"), r.take("d")
    h["ticks"], h["start_frame"] = r.take("q"), r.take("i")
    if not (0 < h["tick_rate"] <= MAX_TICK_RATE):
        raise ValueError("bad tick rate %r" % h["tick_rate"])
    ns = r.take("i")
    if not 0 <= ns <= MAX_SPLITS:
        raise ValueError("bad split count %d" % ns)
    splits = [r.take("iq") for _ in range(ns)]
    nf = r.take("i")
    if not 0 <= nf <= max_frames:
        raise ValueError("bad frame count %d (at most %d)" % (nf, max_frames))
    if h["ticks"] <= 0 or not 0 <= h["start_frame"] <= nf or h["ticks"] > nf - h["start_frame"]:
        raise ValueError("run of %d steps from frame %d doesn't fit in %d frames" % (h["ticks"], h["start_frame"], nf))
    frames = []
    for i in range(nf):
        x, y, z, yaw, pitch, b = r.take("fffffB")
        if not finite(x, y, z, yaw, pitch):
            raise ValueError("frame %d isn't finite" % i)
        frames.append({"pos": (x, y, z), "yaw": yaw, "pitch": pitch, "buttons": b})
    h["space"], h["blocks_per_unit"], h["result"], h["course"] = SPACE_MAP, 1.0, "run", h["map"]
    h["track"], h["clipped"] = None, None  # format 3 only
    if version >= 2:
        h["space"], h["blocks_per_unit"] = r.take("B"), r.take("d")
        if not (finite(h["blocks_per_unit"]) and h["blocks_per_unit"] > 0):
            raise ValueError("bad scale %r" % h["blocks_per_unit"])
        h["result"], h["course"] = r.utf(), r.utf()
        if version == 3:
            h["track"], h["clipped"] = r.take("i"), r.take("q")
            if not 0 <= h["track"] <= MAX_TRACK or h["clipped"] < 0:
                raise ValueError("bad track %d or clip %d" % (h["track"], h["clipped"]))
        for i, fr in enumerate(frames):
            vx, vy, vz, state, marks, n = r.take("fffBiB")
            if n > MAX_CONTACTS:
                raise ValueError("bad contact count %d" % n)
            fr["vel"] = (vx, vy, vz)
            fr["ground"], fr["ducked"] = bool(state & 1), bool(state & 2)
            fr["marks"] = marks
            fr["contacts"] = [r.take("fff") for _ in range(n)]
            if not finite(vx, vy, vz, *[c for n3 in fr["contacts"] for c in n3]):
                raise ValueError("frame %d's velocity or normals aren't finite" % i)
    # To the end: gzip checks its trailer there (a cut file fails), and nothing may follow the records.
    if r.f.read(1):
        raise ValueError("data after the replay's records")
    return h, splits, frames


def horizontal(h, v):
    return math.hypot(v[0], v[1]) if h["space"] == SPACE_MAP else math.hypot(v[0], v[2])


def speed(h, frames, i):
    """Horizontal speed after step i: recorded (v2) or from positions (v1)."""
    if "vel" in frames[i]:
        return horizontal(h, frames[i]["vel"])
    if i == 0:
        return 0.0
    a, b = frames[i - 1]["pos"], frames[i]["pos"]
    return horizontal(h, (b[0] - a[0], b[1] - a[1], b[2] - a[2])) * h["tick_rate"]


def describe_marks(m):
    out = []
    if m & RAMPBUG_FIX: out.append("rampbug fix")
    if m & SPEED_LOSS: out.append("speed loss")
    if m & DETECTOR: out.append("rampbug detector")
    for i, name in enumerate(CAUSES):
        if m & (1 << (CAUSE_SHIFT + i)): out.append(name.lower().replace("_", " "))
    if m & TELEPORT: out.append("teleport")
    if m & RESUMED: out.append("resumed")
    return ", ".join(out)


def keys(b):
    return "+".join(n for bit, n in BUTTONS if b & bit) or "-"


def events(frames):
    return [i for i, f in enumerate(frames) if f.get("marks", 0) & FLAGGED]


def line(h, frames, i, mark=False):
    f = frames[i]
    p = f["pos"]
    s = speed(h, frames, i)
    ds = s - speed(h, frames, i - 1) if i > 0 else 0.0
    ground = f.get("ground", bool(f["buttons"] & ON_GROUND_BUTTON))
    out = "%s%6d  t=%8.3fs  pos=(%9.2f %9.2f %9.2f)  spd=%7.1f (%+7.1f)" % (
        ">" if mark else " ", i, (i - h["start_frame"]) / h["tick_rate"], p[0], p[1], p[2], s, ds)
    if "vel" in f:
        v = f["vel"]
        out += "  vel=(%8.1f %8.1f %8.1f)" % v
    out += "  yaw=%7.2f pitch=%6.2f  keys=%-14s %s" % (f["yaw"], f["pitch"], keys(f["buttons"]), "ground" if ground else "air   ")
    if f.get("ducked"):
        out += " ducked"
    for n in f.get("contacts", []):
        out += "  n=(%.3f %.3f %.3f)" % n
    if f.get("marks"):
        out += "  [%s]" % describe_marks(f["marks"])
    return out


def cmd_info(path):
    h, splits, frames = read(path)
    print("file      %s" % path)
    print("format    %d   result %s   course %s" % (h["version"], h["result"], h["course"]))
    if h["track"] is not None:
        print("track     %s   %d step(s) clipped from the start" % ("main" if h["track"] == 0 else "bonus %d" % h["track"], h["clipped"]))
    print("map       %s %s   player %s" % (h["map"], h["sha1"][:12], h["player"]))
    print("mode      %s   style %s   %.2f ticks/s   airaccelerate %.0f" % (h["mode"], h["style"], h["tick_rate"], h["airaccelerate"]))
    space = "map Source units, z up" if h["space"] == SPACE_MAP else "world units, y up (x %.6g = blocks)" % h["blocks_per_unit"]
    print("space     %s" % space)
    print("frames    %d, attempt from frame %d, %d ticks = %.3f s" % (len(frames), h["start_frame"], h["ticks"], h["ticks"] / h["tick_rate"]))
    if frames:
        print("top speed %.0f u/s" % max(speed(h, frames, i) for i in range(len(frames))))
    for idx, t in splits:
        print("split     checkpoint %d at %d ticks" % (idx, t))
    ev = events(frames)
    print("flagged   %d step(s)%s" % (len(ev), "" if h["version"] >= 2 else " (format 1 has no marks)"))
    for k, i in enumerate(ev, 1):
        print("  #%d  tick %d  %s" % (k, i, describe_marks(frames[i]["marks"])))


def cmd_events(path):
    h, _, frames = read(path)
    for k, i in enumerate(events(frames), 1):
        print("#%d %s" % (k, line(h, frames, i)))


def cmd_range(path, a, b, mark=None):
    h, _, frames = read(path)
    a, b = max(0, a), min(len(frames) - 1, b)
    for i in range(a, b + 1):
        print(line(h, frames, i, i == mark))


def cmd_around(path, event, tick, window):
    h, _, frames = read(path)
    if event is not None:
        ev = events(frames)
        if not 1 <= event <= len(ev):
            sys.exit("no flagged step #%d (the file has %d)" % (event, len(ev)))
        tick = ev[event - 1]
    if tick is None or not 0 <= tick < len(frames):
        sys.exit("give --event K or --tick T within 0..%d" % (len(frames) - 1))
    print("# %s, tick %d%s" % (path, tick, ", " + describe_marks(frames[tick].get("marks", 0)) if frames[tick].get("marks") else ""))
    cmd_range(path, tick - window, tick + window, tick)


def cmd_list(folder):
    rows = []
    for sub in ("", "kept"):
        d = os.path.join(folder, sub)
        if not os.path.isdir(d):
            continue
        for name in sorted(os.listdir(d)):
            if not name.endswith(".mcsr"):
                continue
            p = os.path.join(d, name)
            try:
                h, _, frames = read(p)
            except Exception as e:  # a broken file is listed, not fatal
                rows.append((name, "?", "?", "?", "unreadable: %s" % e))
                continue
            top = max((speed(h, frames, i) for i in range(len(frames))), default=0)
            ev = events(frames)
            rows.append((("kept/" if sub else "") + name, h["result"], "%.3f" % (h["ticks"] / h["tick_rate"]), "%.0f" % top,
                         "%d flagged" % len(ev) if ev else "-"))
    for r in sorted(rows, reverse=True):
        print("%-48s %-10s %10s s %6s u/s  %s" % r)


def write_sample(path):
    """A synthetic format 2 file: 40 frames sliding along +x, a speed loss at frame 25, a contact normal on 20-30."""
    out = bytearray()
    def utf(s):
        b = s.encode()
        out.extend(struct.pack(">H", len(b)) + b)
    out.extend(struct.pack(">iH", MAGIC, 2))
    utf("free-minecraft_overworld"); utf(""); utf("Surfer")
    out.extend(struct.pack(">qqq", 0, 0, 0))
    utf("surf"); utf("normal")
    out.extend(struct.pack(">ddqi", 200 / 3, 150, 35, 5))
    out.extend(struct.pack(">i", 0))
    n = 40
    out.extend(struct.pack(">i", n))
    for i in range(n):
        out.extend(struct.pack(">fffffB", i * 15.0, 100.0, 0.0, -90.0, 0.0, 16))
    out.extend(struct.pack(">Bd", SPACE_WORLD, 1 / 40))
    utf("free"); utf("free-minecraft_overworld")
    for i in range(n):
        vx = 1000.0 if i < 25 else 400.0
        contacts = [(0.0, 0.6, 0.8)] if 20 <= i <= 30 else []
        out.extend(struct.pack(">fffBiB", vx, 0.0, 0.0, 0, SPEED_LOSS if i == 25 else 0, len(contacts)))
        for c in contacts:
            out.extend(struct.pack(">fff", *c))
    with gzip.open(path, "wb") as f:
        f.write(bytes(out))


def cmd_selftest():
    with tempfile.TemporaryDirectory() as d:
        p = os.path.join(d, "sample.mcsr")
        write_sample(p)
        h, _, frames = read(p)
        ev = events(frames)
        assert h["version"] == 2 and h["result"] == "free" and len(frames) == 40, h
        assert ev == [25], ev
        assert abs(speed(h, frames, 25) - 400) < 1e-3
        assert frames[22]["contacts"] == [(0.0, 0.6000000238418579, 0.800000011920929)], frames[22]["contacts"]
        with gzip.open(p, "rb") as f:
            raw = f.read()
        # Refused: a frame budget, a cut file (no gzip trailer), bytes after the records, a bad magic.
        assert refused(lambda: read(p, max_frames=39)), "the frame budget"
        with open(p, "rb") as f:
            packed = f.read()
        cut = os.path.join(d, "cut.mcsr")
        with open(cut, "wb") as f:
            f.write(packed[:-8])
        assert refused(lambda: read(cut)), "a cut file"
        for name, body in (("padded.mcsr", raw + b"\0"), ("magic.mcsr", b"XXXX" + raw[4:])):
            q = os.path.join(d, name)
            with gzip.open(q, "wb") as f:
                f.write(body)
            assert refused(lambda: read(q)), name
    print("mcsr.py selftest PASS")


def refused(fn):
    try:
        fn()
    except ValueError:
        return True
    return False


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--max-frames", type=int, default=DEFAULT_MAX_FRAMES,
                    help="refuse files with more frames (default %d, at most %d)" % (DEFAULT_MAX_FRAMES, MAX_FRAMES))
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("info", "events"):
        sub.add_parser(name).add_argument("file")
    a = sub.add_parser("around")
    a.add_argument("file")
    a.add_argument("--event", type=int)
    a.add_argument("--tick", type=int)
    a.add_argument("--window", type=int, default=DEFAULT_WINDOW)
    t = sub.add_parser("ticks")
    t.add_argument("file")
    t.add_argument("--from", dest="a", type=int, default=0)
    t.add_argument("--to", dest="b", type=int, default=1 << 30)
    sub.add_parser("list").add_argument("folder")
    sub.add_parser("selftest")
    args = ap.parse_args()
    global max_frames_default
    max_frames_default = min(args.max_frames, MAX_FRAMES)
    if args.cmd == "info": cmd_info(args.file)
    elif args.cmd == "events": cmd_events(args.file)
    elif args.cmd == "around": cmd_around(args.file, args.event, args.tick, args.window)
    elif args.cmd == "ticks": cmd_range(args.file, args.a, args.b)
    elif args.cmd == "list": cmd_list(args.folder)
    else: cmd_selftest()


if __name__ == "__main__":
    main()
