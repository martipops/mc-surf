package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The faces worth drawing: where drawn faces of different brushes lie in the same plane, facing the same way, and
 * overlap, the overlap is drawn once. Without this both are drawn at the same depth and flicker as the camera moves
 * (z-fighting): surf maps overlap ramp brushes and lay func_illusionary skins on ramps all the time. Like vbsp's
 * face merging, the later face loses only the covered part: it is cut by the earlier face's edges (exact convex
 * polygon subtraction), so nothing is left with a hole. Faces back to back (touching brushes) need nothing: each is
 * seen from its own side only.
 *
 * <p>Order decides who keeps the overlap: brushes that aren't solid (a map's func_illusionary, drawn over clip
 * collision as the map's look) first, then the given order.
 */
public final class FaceCull {
    /** What to draw of one face: the brush, its face (colour, texture, normal) and the part of it to draw. */
    public record Piece(Brush brush, Brush.Face face, List<V3> points) {}

    /** Faces this close (blocks) count as one plane: 0.4 Hammer units at 40 units per block. */
    public static final double PLANE_EPS = 0.01;
    /** Normals whose dot product is at least 1 - this face the same way. */
    private static final double NORMAL_EPS = 1e-3;
    /** Pieces smaller than this (square blocks, 0.16 square units) are slivers from rounding: dropped. */
    private static final double AREA_EPS = 1e-4;
    /** Points this close to a cutting line are on it. */
    private static final double EDGE_EPS = 1e-6;

    private FaceCull() {}

    private record Kept(V3 normal, double d, List<V3> points, double[] box) {}

    public static List<Piece> visible(Collection<Brush> brushes) {
        return visible(brushes, PLANE_EPS, f -> true);
    }

    public static List<Piece> visible(Collection<Brush> brushes, double planeEps) {
        return visible(brushes, planeEps, f -> true);
    }

    /**
     * As above, and first (as vbsp does) without what no one sees: the parts of faces inside another brush or pressed
     * against it. Such a face, a hair behind the face in front of it, flickers through at a distance where depth
     * precision runs out: a map's skin or strip one unit thick over a ramp (kitsune has hundreds), or two built ramps
     * crossing at a shallow angle at a joint. Only brushes that look solid hide: at least one face drawn and every
     * drawn face opaque (glass and grates hide nothing). opaque says which faces are.
     */
    public static List<Piece> visible(Collection<Brush> brushes, double planeEps, Predicate<Brush.Face> opaque) {
        List<Brush> order = new ArrayList<>(brushes);
        order.sort(Comparator.comparing((Brush b) -> b.solid)); // not solid (false) first; stable otherwise
        java.util.Set<Brush> wrappers = wrappers(order);
        order.removeIf(wrappers::contains);
        Hiders hiders = new Hiders(order, opaque);
        // Kept pieces by grid cell. Not by plane distance: a normal a thousandth off moves n·p by tenths of a block
        // hundreds of blocks from the origin, so planes that meet where the faces are have far apart distances.
        Map<Long, List<Kept>> grid = new HashMap<>();
        List<Piece> out = new ArrayList<>();
        for (Brush b : order) {
            for (Brush.Face f : b.faces()) {
                if (!f.drawn() || f.points().size() < 3) continue;
                V3 n = f.normal();
                List<V3> outline = clean(f.points(), n);
                if (outline.size() < 3) continue;
                double d = n.dot(outline.get(0));
                List<List<V3>> pieces = hiders.outside(b, outline, n, planeEps);
                double[] box = box(outline);
                java.util.Set<Kept> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                for (long c : cells(box, planeEps)) {
                    if (pieces.isEmpty()) break;
                    for (Kept k : grid.getOrDefault(c, List.of())) {
                        if (!seen.add(k) || k.normal.dot(n) < 1 - NORMAL_EPS || !overlaps(box, k.box, planeEps)) continue;
                        if (!coplanar(k.points, n, d, outline, k.normal, k.d, planeEps)) continue;
                        List<List<V3>> next = new ArrayList<>();
                        for (List<V3> p : pieces) next.addAll(subtract(p, k.points, n));
                        pieces = next;
                        if (pieces.isEmpty()) break;
                    }
                }
                for (List<V3> raw : pieces) {
                    List<V3> p = clean(raw, n); // cutting can leave repeated corners and slivers
                    if (p.size() < 3 || area(p, n) <= AREA_EPS) continue;
                    out.add(new Piece(b, f, p));
                    Kept k = new Kept(n, d, p, box(p));
                    for (long c : cells(k.box, planeEps)) grid.computeIfAbsent(c, x -> new ArrayList<>()).add(k);
                }
            }
        }
        return out;
    }

    /**
     * Whether two faces (facing about the same way) lie in one plane where they are: all of one's corners within eps
     * of the other's plane, either way round (the smaller one's corners decide when one is far bigger and a hair
     * tilted).
     */
    static boolean coplanar(List<V3> a, V3 nb, double db, List<V3> b, V3 na, double da, double eps) {
        return within(a, nb, db, eps) || within(b, na, da, eps);
    }

    private static boolean within(List<V3> pts, V3 n, double d, double eps) {
        for (V3 p : pts) if (Math.abs(n.dot(p) - d) > eps) return false;
        return true;
    }

    /** The grid cells (HIDE_CELL blocks) a box, grown by eps, touches. */
    private static List<Long> cells(double[] b, double eps) {
        List<Long> out = new ArrayList<>();
        long ax = cell(b[0] - eps), ay = cell(b[1] - eps), az = cell(b[2] - eps);
        long bx = cell(b[3] + eps), by = cell(b[4] + eps), bz = cell(b[5] + eps);
        for (long x = ax; x <= bx; x++) for (long y = ay; y <= by; y++) for (long z = az; z <= bz; z++) {
            out.add((x & CELL_MASK) << (2 * CELL_BITS) | (y & CELL_MASK) << CELL_BITS | (z & CELL_MASK));
        }
        return out;
    }

    private static long cell(double v) {
        return (long) Math.floor(v / HIDE_CELL);
    }

    /** Bits per axis of a grid cell's key. */
    private static final int CELL_BITS = 21;
    private static final long CELL_MASK = (1L << CELL_BITS) - 1;

    /**
     * A map's stand-in: a ramp with no face to see in the map (player clip, nodraw), drawn whole in its colour so it
     * isn't invisible (BspImport.sideColors). Imported brushes are group 1 up.
     */
    static boolean standIn(Brush b) {
        return b.group >= 1 && b.wholeInColour() && !b.textured();
    }

    /**
     * The stand-ins that wrap something drawn: surf maps put a clip hull a unit or so around a ramp you see. Drawing
     * the hull too would cover the ramp's own look, a hair above it (and flicker against it from afar): it's left out.
     */
    private static java.util.Set<Brush> wrappers(List<Brush> brushes) {
        java.util.Set<Brush> out = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Map<Long, List<Brush>> grid = new HashMap<>();
        List<Brush> standIns = new ArrayList<>();
        for (Brush b : brushes) {
            if (standIn(b)) {
                standIns.add(b);
                continue;
            }
            for (long c : cells(new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ}, 0)) grid.computeIfAbsent(c, k -> new ArrayList<>()).add(b);
        }
        double cos = Math.cos(Math.toRadians(WRAP_DEGREES));
        for (Brush s : standIns) {
            // Its biggest face (a ramp's surface): what a wrapped look would be parallel to.
            Brush.Face big = null;
            double bigArea = 0;
            for (Brush.Face f : s.faces()) {
                double a = area(f.points(), f.normal());
                if (a > bigArea) {
                    bigArea = a;
                    big = f;
                }
            }
            if (big == null) continue;
            double covered = 0;
            java.util.Set<Brush> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (long c : cells(new double[] {s.minX, s.minY, s.minZ, s.maxX, s.maxY, s.maxZ}, 0)) {
                for (Brush b : grid.getOrDefault(c, List.of())) {
                    if (!seen.add(b) || b.maxX < s.minX || b.minX > s.maxX || b.maxY < s.minY || b.minY > s.maxY || b.maxZ < s.minZ || b.minZ > s.maxZ) continue;
                    for (Brush.Face f : b.faces()) {
                        if (!f.drawn() || f.normal().dot(big.normal()) < cos) continue;
                        boolean inside = true;
                        for (V3 p : f.points()) inside &= s.contains(p, WRAP_SLACK);
                        if (inside) covered += area(f.points(), f.normal());
                    }
                }
            }
            if (covered >= WRAP_SHARE * bigArea) out.add(s);
        }
        return out;
    }

    /**
     * A stand-in wraps a look when drawn faces within it (give or take WRAP_SLACK blocks), facing within WRAP_DEGREES
     * of its biggest face, cover at least WRAP_SHARE of that face.
     */
    private static final double WRAP_SLACK = 0.05, WRAP_DEGREES = 10, WRAP_SHARE = 0.5;

    /** The brushes that hide what's inside them or pressed against them, found by grid cell. */
    private static final class Hiders {
        private final Map<Long, List<Brush>> grid = new HashMap<>();
        /** Each hiding brush's sides' outlines, by side index (null where a side has no face). */
        private final Map<Brush, List<List<V3>>> outlines = new java.util.IdentityHashMap<>();

        Hiders(List<Brush> brushes, Predicate<Brush.Face> opaque) {
            for (Brush b : brushes) {
                if (!hides(b, opaque)) continue;
                double[] box = {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ};
                for (long c : cells(box, HIDE_EPS)) grid.computeIfAbsent(c, k -> new ArrayList<>()).add(b);
            }
        }

        /** Brush h's side i's corners (as Brush.faces() finds them), or none. */
        private List<V3> side(Brush h, int i) {
            List<List<V3>> all = outlines.computeIfAbsent(h, x -> {
                List<List<V3>> l = new ArrayList<>();
                double[] s = x.sides;
                for (int k = 0; k < s.length; k += 4) l.add(List.of());
                for (Brush.Face f : x.faces()) {
                    for (int k = 0; k < s.length; k += 4) {
                        if (s[k] == f.normal().x && s[k + 1] == f.normal().y && s[k + 2] == f.normal().z) l.set(k / 4, f.points());
                    }
                }
                return l;
            });
            return all.get(i);
        }

        private static boolean hides(Brush b, Predicate<Brush.Face> opaque) {
            // A stand-in is drawn in place of a look the map doesn't have: what it covers is the better look.
            if (standIn(b)) return false;
            // A player can be inside a brush that isn't solid (func_illusionary): what's in it shows.
            if (!b.solid) return false;
            boolean any = false;
            for (Brush.Face f : b.faces()) {
                if (!f.drawn()) continue;
                if (!opaque.test(f)) return false;
                any = true;
            }
            return any;
        }

        /** The parts of face outline (normal n) of brush own outside every other hiding brush. */
        List<List<V3>> outside(Brush own, List<V3> outline, V3 n, double planeEps) {
            List<List<V3>> pieces = new ArrayList<>();
            pieces.add(outline);
            double[] fb = box(outline);
            java.util.Set<Brush> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (long c : cells(fb, HIDE_EPS)) {
                for (Brush h : grid.getOrDefault(c, List.of())) {
                    if (h == own || !seen.add(h)) continue;
                    if (h.minX > fb[3] + HIDE_EPS || h.maxX < fb[0] - HIDE_EPS || h.minY > fb[4] + HIDE_EPS || h.maxY < fb[1] - HIDE_EPS
                        || h.minZ > fb[5] + HIDE_EPS || h.maxZ < fb[2] - HIDE_EPS) continue;
                    if (sharesPlane(h, outline, n, planeEps)) continue; // one plane, one facing: the overlap merge's business
                    if (seeThrough(h, outline, n, planeEps)) continue;
                    List<List<V3>> next = new ArrayList<>();
                    for (List<V3> p : pieces) next.addAll(outsideOf(p, h, n, planeEps));
                    pieces = next;
                    if (pieces.isEmpty()) return pieces;
                }
            }
            return pieces;
        }

        /**
         * Whether the outline could be seen through a face h doesn't draw (nodraw): any but one pressed flat against
         * the outline, facing it, which no one in front of the outline can look through. A brush whose top is nodraw
         * (the map seals it with other geometry, or not) would otherwise cut a hole in the floor inside it.
         */
        private static boolean seeThrough(Brush h, List<V3> outline, V3 n, double planeEps) {
            double d = n.dot(outline.get(0));
            for (Brush.Face f : h.faces()) {
                if (f.drawn()) continue;
                if (f.normal().dot(n) <= -1 + NORMAL_EPS && within(f.points(), n, d, planeEps)) continue;
                return true;
            }
            return false;
        }

        /** Whether brush h has a side in the outline's plane, facing the same way, where they are. */
        private boolean sharesPlane(Brush h, List<V3> outline, V3 n, double planeEps) {
            double[] s = h.sides;
            double d = n.dot(outline.get(0));
            for (int i = 0; i < s.length; i += 4) {
                V3 e = new V3(s[i], s[i + 1], s[i + 2]);
                if (e.dot(n) < 1 - NORMAL_EPS) continue;
                List<V3> side = side(h, i / 4);
                if (side.isEmpty() ? within(outline, e, s[i + 3], planeEps) : coplanar(side, n, d, outline, e, s[i + 3], planeEps)) return true;
            }
            return false;
        }
    }

    /** Blocks per side of the hiders' grid cells. */
    private static final double HIDE_CELL = 16;
    /** Bounds this close (blocks) count as touching, for finding the brushes a face may be pressed against. */
    private static final double HIDE_EPS = 1e-3;
    /**
     * What sticks out of a brush by no more than this (blocks, 0.2 units) is inside it: a map's touching brushes have
     * corners a few thousandths apart, which would leave slivers along the edge that flicker against their neighbours.
     */
    private static final double SNAP = 5e-3;

    /**
     * The parts of convex polygon a (normal n) outside brush h: a itself if it lies outside h, nothing if h holds it.
     * A side of h that a lies against, facing a (all its corners within planeEps), holds a: a is pressed against h.
     * Every other side cuts exactly, so nothing is shaved off beside h.
     */
    static List<List<V3>> outsideOf(List<V3> a, Brush h, V3 n, double planeEps) {
        List<List<V3>> outside = new ArrayList<>();
        List<V3> rest = a;
        double[] s = h.sides;
        for (int i = 0; i < s.length; i += 4) {
            V3 e = new V3(s[i], s[i + 1], s[i + 2]);
            if (e.dot(n) <= -1 + NORMAL_EPS && within(rest, e, s[i + 3], planeEps)) continue; // pressed against this side
            List<V3> front = new ArrayList<>(), back = new ArrayList<>();
            split(rest, e, s[i + 3], front, back);
            // All of it a hair past this side: neighbouring brushes' corners rounded apart, not a part sticking out.
            double past = 0;
            for (V3 p : front) past = Math.max(past, e.dot(p) - s[i + 3]);
            if (past <= SNAP) continue;
            if (front.size() >= 3 && area(front, n) > AREA_EPS) outside.add(front);
            rest = back;
            if (rest.size() < 3 || area(rest, n) <= AREA_EPS) return List.of(a); // a lies outside h: untouched
        }
        return outside; // rest is inside h
    }

    /**
     * The parts of convex polygon a outside convex polygon c (both counter-clockwise seen along n, in about the same
     * plane): a itself if they don't overlap, nothing if c covers it.
     */
    static List<List<V3>> subtract(List<V3> a, List<V3> c, V3 n) {
        List<List<V3>> outside = new ArrayList<>();
        List<V3> rest = a;
        int cuts = 0;
        for (int i = 0; i < c.size(); i++) {
            V3 p = c.get(i), q = c.get((i + 1) % c.size());
            V3 e = q.sub(p).cross(n);
            double len = e.length();
            // A cutter's edge this short (a corner a few hundredths of a unit wide) points any way: cutting by its
            // neighbours alone trims at most a hair more at that corner.
            if (len < MIN_CUT_EDGE) continue;
            cuts++;
            e = e.mul(1 / len); // points out of c
            double off = e.dot(p);
            List<V3> front = new ArrayList<>(), back = new ArrayList<>();
            split(rest, e, off, front, back);
            if (front.size() >= 3 && area(front, n) > AREA_EPS) outside.add(front);
            rest = back;
            if (rest.size() < 3 || area(rest, n) <= AREA_EPS) return List.of(a); // a lies outside c: untouched
        }
        // Fewer than three usable edges bound nothing (a sliver of a cutter): it covers nothing.
        if (cuts < MIN_CUTS) return List.of(a);
        return outside; // what's left (rest) is under c
    }

    private static final int MIN_CUTS = 3;

    /** Corners closer than this (blocks, 0.04 units at 40 per block) are one corner. */
    private static final double WELD = 1e-3;
    /** Cutting edges shorter than this (blocks, 0.4 units at 40 per block) are left out of a cut. */
    private static final double MIN_CUT_EDGE = 0.01;

    /**
     * The outline without repeated corners or corners on a straight edge. A brush's face lists every point where
     * three of its planes meet, so a corner can appear several times a thousandth of a block apart; edges that short
     * point any way and would cut wrongly.
     */
    public static List<V3> clean(List<V3> poly, V3 n) {
        List<V3> out = new ArrayList<>();
        for (V3 p : hull(poly, n)) if (out.isEmpty() || p.sub(out.get(out.size() - 1)).length() > WELD) out.add(p);
        while (out.size() > 1 && out.get(0).sub(out.get(out.size() - 1)).length() <= WELD) out.remove(out.size() - 1);
        boolean changed = true;
        while (changed && out.size() >= 3) {
            changed = false;
            for (int i = 0; i < out.size(); i++) {
                V3 a = out.get((i + out.size() - 1) % out.size()), b = out.get(i), c = out.get((i + 1) % out.size());
                // b's distance from the line a-c
                double off = Math.abs(b.sub(a).cross(c.sub(a)).dot(n)) / Math.max(c.sub(a).length(), WELD);
                if (off <= WELD) {
                    out.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        return out;
    }

    /**
     * The convex hull of points in a plane, counter-clockwise seen along n (Andrew's monotone chain in the plane's
     * own axes). Sorting a face's corners by angle around their centre goes wrong when corners crowd together.
     */
    static List<V3> hull(List<V3> pts, V3 n) {
        V3 u = (Math.abs(n.y) < 0.9 ? V3.UP : new V3(1, 0, 0)).cross(n).normalized();
        V3 w = n.cross(u);
        List<V3> s = new ArrayList<>(pts);
        s.sort(Comparator.comparingDouble((V3 p) -> p.dot(u)).thenComparingDouble(p -> p.dot(w)));
        if (s.size() < 3) return s;
        List<V3> h = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            int start = h.size();
            for (int i = 0; i < s.size(); i++) {
                V3 p = s.get(pass == 0 ? i : s.size() - 1 - i);
                while (h.size() >= start + 2 && turn(h.get(h.size() - 2), h.get(h.size() - 1), p, u, w) <= 0) h.remove(h.size() - 1);
                h.add(p);
            }
            h.remove(h.size() - 1); // each chain's last point starts the other
        }
        return h;
    }

    /** Positive for a left (counter-clockwise) turn a → b → c in the plane (u, w). */
    private static double turn(V3 a, V3 b, V3 c, V3 u, V3 w) {
        double ax = b.sub(a).dot(u), ay = b.sub(a).dot(w), bx = c.sub(a).dot(u), by = c.sub(a).dot(w);
        return ax * by - ay * bx;
    }

    /** Splits a convex polygon by the line e·p = off into the part in front (e·p > off) and behind. */
    private static void split(List<V3> poly, V3 e, double off, List<V3> front, List<V3> back) {
        for (int i = 0; i < poly.size(); i++) {
            V3 p = poly.get(i), q = poly.get((i + 1) % poly.size());
            double dp = e.dot(p) - off, dq = e.dot(q) - off;
            if (dp >= -EDGE_EPS) front.add(p);
            if (dp <= EDGE_EPS) back.add(p);
            if (dp > EDGE_EPS && dq < -EDGE_EPS || dp < -EDGE_EPS && dq > EDGE_EPS) {
                V3 x = p.add(q.sub(p).mul(dp / (dp - dq)));
                front.add(x);
                back.add(x);
            }
        }
    }

    /** A planar polygon's area, seen along n. */
    public static double area(List<V3> poly, V3 n) {
        V3 sum = V3.ZERO;
        for (int i = 0; i < poly.size(); i++) sum = sum.add(poly.get(i).cross(poly.get((i + 1) % poly.size())));
        return Math.abs(sum.dot(n)) / 2;
    }

    private static double[] box(List<V3> pts) {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (V3 p : pts) {
            b[0] = Math.min(b[0], p.x); b[1] = Math.min(b[1], p.y); b[2] = Math.min(b[2], p.z);
            b[3] = Math.max(b[3], p.x); b[4] = Math.max(b[4], p.y); b[5] = Math.max(b[5], p.z);
        }
        return b;
    }

    private static boolean overlaps(double[] a, double[] b, double eps) {
        return a[0] <= b[3] + eps && b[0] <= a[3] + eps && a[1] <= b[4] + eps && b[1] <= a[4] + eps && a[2] <= b[5] + eps && b[2] <= a[5] + eps;
    }
}
