package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;
import org.junit.jupiter.api.Test;

/**
 * Faces that would flicker against each other (z-fighting) aren't drawn twice: coplanar overlaps once, faces inside or
 * pressed against another brush not at all; nothing else is lost.
 */
class FaceCullTest {
    private static final double EPS = 1e-6;
    /**
     * An overlap that would show as flicker: over 0.01 square blocks (0.1 x 0.1 block, 4 x 4 units) and over 0.01
     * block wide. Smaller or thinner ones are slivers along shared edges from rounding, far thinner than a pixel.
     */
    private static final double VISIBLE_OVERLAP = 0.01, VISIBLE_WIDTH = 0.01;
    /**
     * Same-facing faces this close (blocks, 2 units) are told apart by depth only to a few dozen blocks away (24-bit
     * depth, near plane 0.05: about z² / 840000 blocks of resolution at distance z): none may overlap.
     */
    private static final double DEPTH_GAP = 0.05;
    /** Within this angle (degrees) faces count as parallel for DEPTH_GAP. */
    private static final double PARALLEL_DEGREES = 0.06;
    /** Faces count as facing the same way for the coplanar check (FaceCull's own normal tolerance). */
    private static final double SAME_FACING_DEGREES = 2.5;
    private static final V3 UP = new V3(0, 1, 0);
    private static final List<String> MAPS = List.of("surf_utopia_v3.bsp", "momentum/surf_utopia.bsp", "surf_kitsune.bsp");

    /** A hand-built box (group 0). */
    private static Brush box(long id, double x0, double y0, double z0, double x1, double y1, double z1) {
        double[] p = {1, 0, 0, x1, -1, 0, 0, -x0, 0, 1, 0, y1, 0, -1, 0, -y0, 0, 0, 1, z1, 0, 0, -1, -z0};
        return Brush.fromPlanes(id, 0, 0x808080, p).withId(id, 0);
    }

    /** A box whose sides in this order (+x, -x, +y, -y, +z, -z) are drawn (true) or nodraw (false). */
    private static Brush boxDrawn(long id, double x0, double y0, double z0, double x1, double y1, double z1, boolean... drawn) {
        double[] p = {1, 0, 0, x1, -1, 0, 0, -x0, 0, 1, 0, y1, 0, -1, 0, -y0, 0, 0, 1, z1, 0, 0, -1, -z0};
        int[] colors = new int[6];
        for (int i = 0; i < 6; i++) colors[i] = drawn[i] ? 0xFF808080 : 0;
        return Brush.fromPlanes(id, 0, 0x808080, p, colors).withId(id, 0);
    }

    /**
     * A brush hides only what no one can see through its nodraw faces. utopia_v3 has a block with a nodraw top in its
     * spawn room's floor: cutting the floor inside it left a hole to the sky (seen in the z-fighting screenshots).
     * A strip whose nodraw face is its bottom, pressed on the ramp, still cuts the ramp's top under it.
     */
    @Test
    void nothingIsCutWhereANodrawFaceShowsIt() {
        List<FaceCull.Piece> v = FaceCull.visible(List.of(box(1, 0, -1, 0, 8, 0, 8), boxDrawn(2, 2, -0.5, 2, 4, 2, 4, true, true, false, true, true, true)));
        double floor = 0;
        for (FaceCull.Piece p : v) if (p.brush().id == 1 && p.face().normal().y > 1 - EPS) floor += FaceCull.area(p.points(), UP);
        assertEquals(64, floor, 1e-9, "the floor stays whole under a block with a nodraw top");
        // A volume you can walk into (not solid, drawn all round): the floor inside it shows.
        List<FaceCull.Piece> walkIn = FaceCull.visible(List.of(box(1, 0, -1, 0, 8, 0, 8), box(2, 2, 0, 2, 4, 9, 4).withSolid(false)));
        double inside = 0;
        for (FaceCull.Piece p : walkIn) if (p.brush().id == 1 && p.face().normal().y > 1 - EPS) inside += FaceCull.area(p.points(), UP);
        assertEquals(64, inside, 1e-9, "the floor stays whole inside a volume a player can walk into");
        double unit = 1.0 / 40;
        List<FaceCull.Piece> strip = FaceCull.visible(List.of(box(1, 0, 0, 0, 4, 1, 4), boxDrawn(2, 0, 1, 0, 4, 1 + unit, 4, true, true, true, false, true, true)));
        for (FaceCull.Piece p : strip) {
            if (p.face().normal().y > 1 - EPS) assertEquals(2, p.brush().id, "only the strip's top, its nodraw bottom pressed on the ramp");
        }
    }

    /** A map's stand-in (group 1, drawn whole in colour, no texture: a clip or nodraw ramp). */
    private static Brush standIn(long id, double x0, double y0, double z0, double x1, double y1, double z1) {
        return box(id, x0, y0, z0, x1, y1, z1).withId(id, 1);
    }

    /** A clip hull a unit around a ramp you see isn't drawn over it; a lone stand-in, or one holding a light, is. */
    @Test
    void aStandInAroundALookIsLeftOut() {
        double unit = 1.0 / 40;
        List<FaceCull.Piece> v = FaceCull.visible(List.of(standIn(1, 0, 0, 0, 4, 1 + unit, 4), box(2, unit, 0, unit, 4 - unit, 1, 4 - unit)));
        assertTrue(v.stream().noneMatch(p -> p.brush().id == 1), "the hull isn't drawn");
        assertEquals(6, v.size(), "the ramp's six faces");
        assertEquals(6, FaceCull.visible(List.of(standIn(1, 0, 0, 0, 4, 1, 4))).size(), "a lone stand-in is drawn");
        List<FaceCull.Piece> light = FaceCull.visible(List.of(standIn(1, 0, 0, 0, 4, 1, 4), box(2, 1, 0.5, 1, 1.5, 0.6, 1.5)));
        assertTrue(light.stream().anyMatch(p -> p.brush().id == 1 && p.face().normal().y > 1 - EPS), "a small thing inside doesn't hide the ramp");
    }

    private static double topArea(List<FaceCull.Piece> pieces) {
        double a = 0;
        for (FaceCull.Piece p : pieces) if (p.face().normal().y > 1 - EPS) a += FaceCull.area(p.points(), UP);
        return a;
    }

    @Test
    void overlappingTopsAreDrawnOnce() {
        // Two 2x1x2 boxes with the same top, overlapping by 1x2 in x: the tops cover 3x2 together.
        List<FaceCull.Piece> v = FaceCull.visible(List.of(box(1, 0, 0, 0, 2, 1, 2), box(2, 1, 0, 0, 3, 1, 2)));
        assertEquals(6, topArea(v), 1e-9, "the union of the tops, not 8");
        // The second box keeps its uncovered strip.
        double second = 0;
        for (FaceCull.Piece p : v) if (p.brush().id == 2 && p.face().normal().y > 1 - EPS) second += FaceCull.area(p.points(), UP);
        assertEquals(2, second, 1e-9);
    }

    @Test
    void aDuplicateBrushDrawsNothingAndApartFacesStay() {
        List<FaceCull.Piece> dup = FaceCull.visible(List.of(box(1, 0, 0, 0, 1, 1, 1), box(2, 0, 0, 0, 1, 1, 1)));
        assertEquals(6, dup.size(), "one cube's six faces");
        assertTrue(dup.stream().allMatch(p -> p.brush().id == 1));
        List<FaceCull.Piece> apart = FaceCull.visible(List.of(box(1, 0, 0, 0, 1, 1, 1), box(2, 5, 0, 0, 6, 1, 1)));
        assertEquals(12, apart.size());
        // Side by side (touching): the faces back to back are pressed together (never seen), the tops don't overlap.
        List<FaceCull.Piece> touching = FaceCull.visible(List.of(box(1, 0, 0, 0, 1, 1, 1), box(2, 1, 0, 0, 2, 1, 1)));
        assertEquals(2, topArea(touching), 1e-9);
        assertEquals(10, touching.size(), "twelve faces less the two pressed together");
    }

    @Test
    void aSkinThatIsNotSolidWins() {
        Brush solid = box(1, 0, 0, 0, 2, 1, 2);
        Brush skin = box(2, 0, 0.5, 0, 2, 1, 2).withSolid(false);
        List<FaceCull.Piece> v = FaceCull.visible(List.of(solid, skin));
        for (FaceCull.Piece p : v) {
            if (p.face().normal().y > 1 - EPS) assertEquals(2, p.brush().id, "the top is the skin's");
        }
        assertEquals(4, topArea(v), 1e-9);
    }

    /** A strip one unit thick laid on a base (kitsune's grids and neons): the base's top under it is never drawn. */
    @Test
    void aFaceUnderAThinOverlayIsNotDrawn() {
        double unit = 1.0 / 40;
        List<FaceCull.Piece> v = FaceCull.visible(List.of(box(1, 0, 0, 0, 4, 1, 4), box(2, 0, 1, 0, 4, 1 + unit, 4)));
        for (FaceCull.Piece p : v) {
            if (p.face().normal().y > 1 - EPS) assertEquals(2, p.brush().id, "only the overlay's top");
            if (p.face().normal().y < -1 + EPS) assertEquals(1, p.brush().id, "only the base's bottom");
        }
        assertEquals(16, topArea(v), 1e-9);
        // A part-covering strip: the base keeps its top where the strip isn't.
        List<FaceCull.Piece> half = FaceCull.visible(List.of(box(1, 0, 0, 0, 4, 1, 4), box(2, 0, 1, 0, 2, 1 + unit, 4)));
        double base = 0;
        for (FaceCull.Piece p : half) if (p.brush().id == 1 && p.face().normal().y > 1 - EPS) base += FaceCull.area(p.points(), UP);
        assertEquals(8, base, 1e-9);
    }

    /** The same with the strip a thousandth tilted, far from the origin (where plane distances drift apart). */
    @Test
    void aTiltedOverlayFarAwayStillHides() {
        double unit = 1.0 / 40, far = 400, tilt = 1e-3;
        Brush base = box(1, far, 0, far, far + 4, 1, far + 4);
        // The overlay's top tilts a thousandth along x about the base's middle; its bottom lies on the base.
        V3 n = new V3(-tilt, 1, 0).normalized();
        double[] planes = {1, 0, 0, far + 4, -1, 0, 0, -far, n.x, n.y, n.z, n.dot(new V3(far + 2, 1 + unit, far)), 0, -1, 0, -1,
            0, 0, 1, far + 4, 0, 0, -1, -far};
        Brush overlay = Brush.fromPlanes(2, 0, 0x808080, planes).withId(2, 0);
        List<FaceCull.Piece> v = FaceCull.visible(List.of(base, overlay));
        for (FaceCull.Piece p : v) if (p.face().normal().y > 1 - 1e-3) assertEquals(2, p.brush().id, "only the overlay's top");
    }

    /** Overlapping brushes (built ramps crossing at a joint): the part of each face inside the other is gone. */
    @Test
    void facesInsideAnotherBrushAreCut() {
        List<FaceCull.Piece> v = FaceCull.visible(List.of(box(1, 0, 0, 0, 2, 2, 2), box(2, 1, 0, 0, 3, 1.5, 2)));
        double inside = 0;
        for (FaceCull.Piece p : v) {
            if (p.brush().id == 1 && p.face().normal().x > 1 - EPS) inside += FaceCull.area(p.points(), new V3(1, 0, 0));
            // Brush 2's top doesn't reach into brush 1 past x = 2.
            if (p.brush().id == 2 && p.face().normal().y > 1 - EPS) for (V3 c : p.points()) assertTrue(c.x >= 2 - 1e-6, "top inside brush 1");
        }
        assertEquals(1, inside, 1e-9, "brush 1's +x side above brush 2 only (2 x 0.5)");
    }

    /** Glass (not opaque) hides nothing behind it. */
    @Test
    void seeThroughBrushesHideNothing() {
        double unit = 1.0 / 40;
        int glassColour = 0x40A0FF;
        double[] planes = {1, 0, 0, 4, -1, 0, 0, 0, 0, 1, 0, 1 + unit, 0, -1, 0, -1, 0, 0, 1, 4, 0, 0, -1, 0};
        Brush glass = Brush.fromPlanes(2, 0, glassColour, planes).withId(2, 0);
        List<FaceCull.Piece> v = FaceCull.visible(List.of(box(1, 0, 0, 0, 4, 1, 4), glass), FaceCull.PLANE_EPS,
            f -> (f.argb() & 0xFFFFFF) != glassColour);
        double base = 0;
        for (FaceCull.Piece p : v) if (p.brush().id == 1 && p.face().normal().y > 1 - EPS) base += FaceCull.area(p.points(), UP);
        assertEquals(16, base, 1e-9);
    }

    /**
     * On the real maps (skipped without them): after culling, no two drawn pieces overlap visibly in one plane, and
     * none lie parallel within DEPTH_GAP of each other (a skin or strip over a face, which flickers from afar).
     */
    @Test
    void realMapsHaveNothingLeftToFlicker() throws Exception {
        for (String name : MAPS) {
            Path f = Path.of("..", "maps", name);
            if (!Files.exists(f)) continue;
            BspReader.BspMap map = BspReader.read(Files.readAllBytes(f));
            List<Brush> brushes = new ArrayList<>();
            long id = 1;
            for (Brush b : BspImport.convert(map, 1.0 / 40, BspImport.originAnchor(map, 1.0 / 40), BspImport.Filter.ALL, 1).brushes()) {
                brushes.add(b.withId(id++, 1));
            }
            List<FaceCull.Piece> raw = raw(brushes);
            long started = System.nanoTime();
            List<FaceCull.Piece> v = FaceCull.visible(brushes);
            long ms = (System.nanoTime() - started) / 1_000_000;
            int coplanarBefore = pairs(raw, FaceCull.PLANE_EPS, SAME_FACING_DEGREES, false);
            int nearBefore = pairs(raw, DEPTH_GAP, PARALLEL_DEGREES, false);
            int coplanar = pairs(v, FaceCull.PLANE_EPS, SAME_FACING_DEGREES, true);
            int near = pairs(v, DEPTH_GAP, PARALLEL_DEGREES, true);
            System.out.printf(Locale.ROOT, "%s: %d drawn faces, %d coplanar and %d near pairs; after culling (%d ms) %d pieces, %d and %d%n",
                name, raw.size(), coplanarBefore, nearBefore, ms, v.size(), coplanar, near);
            assertEquals(0, coplanar, name + ": coplanar overlaps");
            assertEquals(0, near, name + ": parallel faces within " + DEPTH_GAP);
        }
    }

    /**
     * Built courses: a winding chain of each kind (joints, end caps), with sharp and smooth joints, and a branch (two
     * ramps from one point at a shallow angle, overlapping where they leave it). Nothing left to flicker either.
     */
    @Test
    void builtRampsHaveNothingLeftToFlicker() {
        for (net.martipops.surf.core.gen.Node.Kind kind : net.martipops.surf.core.gen.Node.Kind.values()) {
            net.martipops.surf.core.gen.Node.Joint corner = net.martipops.surf.core.gen.Node.Joint.CORNER;
            for (net.martipops.surf.core.gen.Node.Joint joint : List.of(corner, net.martipops.surf.core.gen.Node.Joint.SMOOTH,
                    corner.withCap(net.martipops.surf.core.gen.Node.Joint.Cap.POINTED))) {
                net.martipops.surf.core.gen.Graph g = new net.martipops.surf.core.gen.Graph();
                int points = 8;
                for (int i = 0; i < points; i++) {
                    V3 at = new V3(i * 12, 40 - i * 2, 10 * Math.sin(i * 0.9));
                    g.put(net.martipops.surf.core.gen.Node.at(i + 1, at, kind).withJoint(joint));
                    if (i > 0) g.link(i, i + 1);
                }
                // The branch: from point 3, a second ramp 8 degrees off the first.
                V3 from = g.node(3).at(), next = g.node(4).at();
                V3 dir = next.sub(from);
                double a = Math.toRadians(8);
                V3 off = new V3(dir.x * Math.cos(a) - dir.z * Math.sin(a), dir.y, dir.x * Math.sin(a) + dir.z * Math.cos(a));
                g.put(net.martipops.surf.core.gen.Node.at(100, from.add(off), kind).withJoint(joint));
                g.link(3, 100);
                List<Brush> brushes = g.generate().values().stream().flatMap(List::stream).toList();
                List<FaceCull.Piece> raw = raw(brushes), v = FaceCull.visible(brushes);
                int coplanarBefore = pairs(raw, FaceCull.PLANE_EPS, SAME_FACING_DEGREES, false);
                int nearBefore = pairs(raw, DEPTH_GAP, PARALLEL_DEGREES, false);
                int crossBefore = crossings(raw), cross = crossings(v);
                String what = kind + "/" + joint;
                System.out.printf(Locale.ROOT, "%s: %d brushes, %d faces, %d coplanar, %d near, %d crossing; after %d pieces, %d, %d, %d%n", what,
                    brushes.size(), raw.size(), coplanarBefore, nearBefore, crossBefore, v.size(),
                    pairs(v, FaceCull.PLANE_EPS, SAME_FACING_DEGREES, true), pairs(v, DEPTH_GAP, PARALLEL_DEGREES, true), cross);
                assertEquals(0, pairs(v, FaceCull.PLANE_EPS, SAME_FACING_DEGREES, false), what + ": coplanar overlaps");
                assertEquals(0, pairs(v, DEPTH_GAP, PARALLEL_DEGREES, false), what + ": parallel faces within " + DEPTH_GAP);
                assertEquals(0, cross, what + ": faces of one ramp inside another");
            }
        }
    }

    /** Drawn pieces with a corner well inside another brush (whose faces are all drawn): seen only through it, so wrong. */
    private static int crossings(List<FaceCull.Piece> pieces) {
        java.util.Set<Brush> brushes = new java.util.LinkedHashSet<>();
        for (FaceCull.Piece p : pieces) brushes.add(p.brush());
        int n = 0;
        for (FaceCull.Piece p : pieces) {
            V3 c = V3.ZERO;
            for (V3 q : p.points()) c = c.add(q);
            c = c.mul(1.0 / p.points().size());
            for (Brush b : brushes) if (b != p.brush() && b.contains(c, -INSIDE)) { n++; break; }
        }
        return n;
    }

    /** How far inside (blocks) a piece's centre must be to count as inside another brush. */
    private static final double INSIDE = 0.01;

    private static List<FaceCull.Piece> raw(List<Brush> brushes) {
        List<FaceCull.Piece> out = new ArrayList<>();
        for (Brush b : brushes) {
            for (Brush.Face f : b.faces()) {
                List<V3> outline = FaceCull.clean(f.points(), f.normal());
                if (f.drawn() && outline.size() >= 3) out.add(new FaceCull.Piece(b, f, outline));
            }
        }
        return out;
    }

    private static final int REPORTED = 3;

    /**
     * Pairs of pieces from different brushes facing the same way (within maxDegrees) that overlap visibly seen along
     * the first's normal and lie within gap of each other there.
     */
    private static int pairs(List<FaceCull.Piece> pieces, double gap, double maxDegrees, boolean report) {
        double cos = Math.cos(Math.toRadians(maxDegrees));
        double[][] boxes = new double[pieces.size()][];
        for (int i = 0; i < pieces.size(); i++) boxes[i] = bounds(pieces.get(i).points());
        // Sorted by min x, so each piece is compared only with those starting before it ends.
        Integer[] order = new Integer[pieces.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, java.util.Comparator.comparingDouble(i -> boxes[i][0]));
        int n = 0;
        for (int oi = 0; oi < order.length; oi++) {
            int i = order[oi];
            FaceCull.Piece a = pieces.get(i);
            V3 na = a.face().normal();
            double da = na.dot(a.points().get(0));
            for (int oj = oi + 1; oj < order.length && boxes[order[oj]][0] <= boxes[i][3] + gap; oj++) {
                int j = order[oj];
                FaceCull.Piece b = pieces.get(j);
                if (a.brush() == b.brush() || !touch(boxes[i], boxes[j], gap)) continue;
                V3 nb = b.face().normal();
                if (na.dot(nb) < cos) continue;
                // Where b lies over a: b's corners all within gap of a's plane, or a's of b's.
                double db = nb.dot(b.points().get(0));
                double offB = 0, offA = 0;
                for (V3 p : b.points()) offB = Math.max(offB, Math.abs(na.dot(p) - da));
                for (V3 p : a.points()) offA = Math.max(offA, Math.abs(nb.dot(p) - db));
                if (Math.min(offA, offB) > gap) continue;
                List<V3> proj = new ArrayList<>();
                for (V3 p : b.points()) proj.add(p.sub(na.mul(na.dot(p) - da)));
                List<V3> bp = FaceCull.clean(proj, na);
                if (bp.size() < 3) continue;
                List<V3> overlap = intersect(a.points(), bp, na);
                double area = overlap.size() < 3 ? 0 : FaceCull.area(overlap, na);
                if (area <= VISIBLE_OVERLAP || area / diameter(overlap) <= VISIBLE_WIDTH) continue;
                if (report && n < REPORTED) System.out.printf(Locale.ROOT, "  left: overlap %.4f, off %.4f, brushes %d / %d, %s / %s%n",
                    area, Math.min(offA, offB), a.brush().id, b.brush().id, material(a), material(b));
                n++;
            }
        }
        return n;
    }

    private static String material(FaceCull.Piece p) {
        return p.face().texture() == null ? "-" : p.face().texture().material();
    }

    /** Convex polygon a clipped to convex polygon c (both counter-clockwise seen along n, in one plane). */
    private static List<V3> intersect(List<V3> a, List<V3> c, V3 n) {
        List<V3> out = a;
        for (int i = 0; i < c.size() && out.size() >= 3; i++) {
            V3 p = c.get(i), q = c.get((i + 1) % c.size());
            V3 e = q.sub(p).cross(n); // out of c
            if (e.lengthSq() < 1e-18) continue;
            List<V3> next = new ArrayList<>();
            for (int k = 0; k < out.size(); k++) {
                V3 s = out.get(k), t = out.get((k + 1) % out.size());
                double ds = e.dot(s.sub(p)), dt = e.dot(t.sub(p));
                if (ds <= 0) next.add(s);
                if (ds < 0 && dt > 0 || ds > 0 && dt < 0) next.add(s.add(t.sub(s).mul(ds / (ds - dt))));
            }
            out = next;
        }
        return out;
    }

    private static double diameter(List<V3> pts) {
        double d = 0;
        for (V3 p : pts) for (V3 q : pts) d = Math.max(d, p.sub(q).length());
        return Math.max(d, EPS);
    }

    private static double[] bounds(List<V3> pts) {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (V3 p : pts) {
            b[0] = Math.min(b[0], p.x); b[1] = Math.min(b[1], p.y); b[2] = Math.min(b[2], p.z);
            b[3] = Math.max(b[3], p.x); b[4] = Math.max(b[4], p.y); b[5] = Math.max(b[5], p.z);
        }
        return b;
    }

    private static boolean touch(double[] a, double[] b, double eps) {
        return a[0] <= b[3] + eps && b[0] <= a[3] + eps && a[1] <= b[4] + eps && b[1] <= a[4] + eps && a[2] <= b[5] + eps && b[2] <= a[5] + eps;
    }
}
