package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** Drawn sections, graph format 5 (surf-editor docs/drawn-sections.md): the rules, the JSON, the generator. */
class SectionTest {
    static Section of(boolean closed, double... xy) {
        List<Section.Corner> pts = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) pts.add(new Section.Corner(xy[i], xy[i + 1]));
        return new Section(pts, closed);
    }

    /** The drop surf-graph's tests use: open at the top. */
    static final Section DROP = of(false, -0.25, 0.5, -0.5, 0, 0, -0.5, 0.5, 0, 0.25, 0.5);

    private static String refusal(Runnable r) {
        return assertThrows(IllegalArgumentException.class, r::run).getMessage();
    }

    @Test
    void sectionsGoOnceRoundCounterClockwiseInWhatSurfGraphSays() {
        assertTrue(refusal(() -> of(false, 0.5, 0.5, 0, -0.5, -0.5, 0.5)).contains("counter-clockwise"));
        assertTrue(refusal(() -> of(false, 0, -0.5, 0.6, 0, 0, 0.5)).contains("-0.5 to 0.5"));
        assertEquals("section: 2 to 32 points, not 1", refusal(() -> of(false, 0, -0.5)));
        assertEquals("section: 3 to 32 points, not 2", refusal(() -> of(true, 0, -0.5, 0.5, 0)));
        Section five = Section.circle(5);
        List<Section.Corner> twice = new ArrayList<>();
        for (int i = 0; i < 5; i++) twice.add(five.points().get(i * 2 % 5));
        assertTrue(refusal(() -> new Section(twice, true)).contains("more than once"), "a star drawn twice round");
        assertEquals("section: only a drawn profile has one", refusal(() -> new Profile(Profile.Type.TUBE, 1, 24, 0, DROP)));
        assertEquals("section: 2 to 32 points, not 0", refusal(() -> new Profile(Profile.Type.DRAWN, 1, 24, 0, null)));
        assertEquals(3, Section.circle(3).edges());
        assertEquals(4, DROP.edges());
    }

    @Test
    void anEdgeNeedsRoomToTurn() {
        // Corners 2 degrees apart round the centre: a sliver.
        double a = Math.toRadians(2);
        assertEquals("section edge 0: spans under 3 degrees round the centre",
            refusal(() -> of(true, 0, -0.5, 0.5 * Math.sin(a), -0.5 * Math.cos(a), 0, 0.5)));
        // Nearly along a radius: from 0.05 out to 0.5, 4 degrees apart round the centre (2 degrees at the inner corner).
        double b = Math.toRadians(4);
        assertEquals("section edge 0: lies within 3 degrees of a line from the centre",
            refusal(() -> of(true, 0, -0.05, 0.5 * Math.sin(b), -0.5 * Math.cos(b), 0, 0.5)));
        // The rule's own examples hold: a 32-corner circle, the review's star.
        assertEquals(32, Section.circle(Section.MAX_POINTS).edges());
        assertEquals(16, star16().edges());
    }

    @Test
    void aDrawnPipeThatFoldsOrIsSquashedIsRefused() {
        // A notched star over a corner joint doubling back (a hairpin, about 150 degrees): the inside folds over.
        Profile p = Profile.RAMP.withWall(2).withSection(star16());
        Graph sharp = new Graph();
        sharp.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(12, 12).withProfile(p));
        sharp.put(Node.at(2, new V3(0, 0, -24), Node.Kind.LINE).withSize(12, 12).withProfile(p));
        sharp.put(Node.at(3, new V3(12, 0, -3), Node.Kind.LINE).withSize(12, 12).withProfile(p));
        sharp.link(1, 2);
        sharp.link(2, 3);
        assertEquals(Generator.FOLD_REFUSAL, Budget.refusal(sharp, new java.util.HashMap<>(), new java.util.HashSet<>(sharp.links())));
        // The same star straight, 12 wide and 1 high: its edges squashed past the rule.
        Graph flat = new Graph();
        flat.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(12, 1).withProfile(p));
        flat.put(Node.at(2, new V3(0, 0, -24), Node.Kind.LINE).withSize(12, 1).withProfile(p));
        flat.link(1, 2);
        assertEquals(Generator.SQUASH_REFUSAL, Budget.refusal(flat, new java.util.HashMap<>(), new java.util.HashSet<>(flat.links())));
    }

    @Test
    void aDrawnSectionSavesAsFormat5TextForTextWithSurfGraph() {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withProfile(Profile.RAMP.withSection(DROP)));
        String text = g.encode();
        assertTrue(text.startsWith("{\"format\": " + Graph.FORMAT_SECTIONS), text);
        // The same text surf-graph's tests/drawn_sections.rs expects.
        assertTrue(text.contains("\"profile\": {\"type\": \"drawn\", \"wall\": 1, \"panels\": 24, \"slot\": 0, \"section\": {\"points\": "
            + "[[-0.25, 0.5], [-0.5, 0], [0, -0.5], [0.5, 0], [0.25, 0.5]], \"closed\": false}}"), text);
        Graph back = Graph.decode(text);
        assertEquals(g.encode(), back.encode());
        assertEquals(DROP, back.node(1).profile().section());

        Graph tube = new Graph();
        tube.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withProfile(Profile.RAMP.withType(Profile.Type.TUBE)));
        assertTrue(tube.encode().startsWith("{\"format\": " + Graph.FORMAT_PROFILES), "nothing drawn: the format older builds read");
        assertFalse(tube.encode().contains("section"));
    }

    @Test
    void aBadSectionSaysWhere() {
        String bad = "{\"format\": 5, \"nodes\": [{\"id\": 1, \"at\": [0, 0, 0], \"profile\": {\"type\": \"drawn\", \"section\": {\"points\": [[0, -0.5], [0.5]]}}}], \"links\": []}";
        String e = refusal(() -> Graph.decode(bad));
        assertTrue(e.startsWith("nodes[0]: profile.section.points[1]"), e);
        String none = "{\"format\": 5, \"nodes\": [{\"id\": 1, \"at\": [0, 0, 0], \"profile\": {\"type\": \"drawn\"}}], \"links\": []}";
        e = refusal(() -> Graph.decode(none));
        assertTrue(e.startsWith("nodes[0]: section"), e);
    }

    @Test
    void aSectionOnAMadeProfileIsRefused() {
        String tube = "{\"format\": 5, \"nodes\": [{\"id\": 1, \"at\": [0, 0, 0], \"profile\": {\"type\": \"tube\", \"section\": 123}}], \"links\": []}";
        assertTrue(refusal(() -> Graph.decode(tube)).startsWith("nodes[0]: profile.section: expected an object"));
        String good = "{\"points\": [[0, -0.5], [0.5, 0.5], [-0.5, 0.5]], \"closed\": true}";
        String ramp = "{\"format\": 5, \"nodes\": [{\"id\": 1, \"at\": [0, 0, 0], \"profile\": {\"type\": \"ramp\", \"section\": " + good + "}}], \"links\": []}";
        assertEquals("nodes[0]: section: only a drawn profile has one", refusal(() -> Graph.decode(ramp)));
    }

    @Test
    void tooManyPointsAreRefusedBeforeAnyIsRead() {
        // 33 points that aren't even pairs: the count is what's refused.
        StringBuilder pts = new StringBuilder();
        for (int i = 0; i <= Section.MAX_POINTS; i++) pts.append(i == 0 ? "" : ", ").append("\"x\"");
        String many = "{\"format\": 5, \"nodes\": [{\"id\": 1, \"at\": [0, 0, 0], \"profile\": {\"type\": \"drawn\", \"section\": {\"points\": [" + pts
            + "], \"closed\": true}}}], \"links\": []}";
        assertEquals("nodes[0]: section: 3 to 32 points, not 33", refusal(() -> Graph.decode(many)));
    }

    private static Graph twoPoints(Profile p) {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withProfile(p));
        g.put(Node.at(2, new V3(0, -8, -40), Node.Kind.LINE).withProfile(p));
        g.link(1, 2);
        return g;
    }

    @Test
    void aDrawnCircleBuildsTheTubeItDraws() {
        Profile tube = Profile.RAMP.withType(Profile.Type.TUBE);
        Graph gt = twoPoints(tube), gd = twoPoints(tube.withSection(Section.circle(Profile.DEFAULT_PANELS)));
        Graph.Link l = gt.links().get(0);
        List<Brush> bt = Generator.ramp(gt, l), bd = Generator.ramp(gd, l);
        assertEquals(bt.size(), bd.size());
        // The same solids (a drawn ring's are made through their planes: the same corners, maybe in another order).
        for (int i = 0; i < bt.size(); i++) {
            List<V3> vt = bt.get(i).vertices(), vd = bd.get(i).vertices();
            assertEquals(vt.size(), vd.size());
            for (V3 t : vt) assertTrue(vd.stream().anyMatch(d -> t.sub(d).length() < 1e-9), t + " not in " + vd);
        }
        assertEquals(Generator.brushBound(gt, l), Generator.brushBound(gd, l));
        assertEquals(Section.circle(Profile.DEFAULT_PANELS).points().size(), Generator.ringOutline(gd.node(1)).length);
    }

    /** A box with a notch pushed into its top: one inward corner, (0, 0.2). */
    static final Section NOTCHED = of(true, -0.5, -0.5, 0.5, -0.5, 0.5, 0.5, 0, 0.2, -0.5, 0.5);

    /** How far (blocks) a brush corner may sit inside the bore and still count as on its wall (rounding). */
    private static final double ON_THE_WALL = 1e-6;

    /**
     * Nothing of a link's brushes inside the bore, at a joint too: there each edge's fill runs on past its corners to
     * overlap the next edge's, and at an inward corner that run-on would point into the bore. A level link heading
     * -z, so each brush corner seen along the link lands in the section's own (x * width, y * height) frame, and the
     * joint's mitred ring lands on the same outline.
     */
    @Test
    void nothingStandsInTheBoreAtAnInwardCorner() {
        assertNothingInTheBore(NOTCHED);
    }

    /**
     * A star of 16 corners, every other one pulled in: notches sharper than square (about 73 degrees outside), where
     * each panel's prism pushed out along its own normal would reach past its neighbour's into the bore: cut there.
     */
    @Test
    void nothingStandsInTheBoreAtASharpNotch() {
        double[] xy = new double[32];
        for (int k = 0; k < 16; k++) {
            double a = Math.PI * 2 * k / 16, r = k % 2 == 0 ? 0.5 : 0.2;
            xy[2 * k] = r * Math.sin(a);
            xy[2 * k + 1] = -r * Math.cos(a);
        }
        assertNothingInTheBore(of(true, xy));
    }

    private static void assertNothingInTheBore(Section section) {
        double size = 12, turn = Math.toRadians(30);
        Profile p = Profile.RAMP.withWall(2).withSection(section);
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(size, size).withProfile(p));
        g.put(Node.at(2, new V3(0, 0, -40), Node.Kind.LINE).withSize(size, size).withJoint(Node.Joint.CORNER).withProfile(p));
        g.put(Node.at(3, new V3(40 * Math.sin(turn), 0, -40 - 40 * Math.cos(turn)), Node.Kind.LINE).withSize(size, size).withProfile(p));
        g.link(1, 2);
        g.link(2, 3);
        Graph.Link first = g.links().get(0);
        double[][] ring = new double[section.points().size()][];
        for (int k = 0; k < ring.length; k++) ring[k] = new double[] {section.points().get(k).x() * size, section.points().get(k).y() * size};
        int corners = 0;
        for (Brush b : Generator.ramp(g, first)) {
            for (V3 v : b.vertices()) {
                corners++;
                double depth = depthInside(ring, v.x, v.y);
                assertTrue(depth <= ON_THE_WALL, "brush corner " + v + " stands " + depth + " blocks into the bore");
            }
        }
        assertTrue(corners > 0);
    }

    /** How far (x, y) is inside the closed outline (its distance to the nearest edge), or 0 if it's outside. */
    private static double depthInside(double[][] ring, double x, double y) {
        boolean inside = false;
        double nearest = Double.POSITIVE_INFINITY;
        for (int k = 0; k < ring.length; k++) {
            double[] p = ring[k], q = ring[(k + 1) % ring.length];
            if ((p[1] > y) != (q[1] > y) && x < p[0] + (y - p[1]) * (q[0] - p[0]) / (q[1] - p[1])) inside = !inside;
            double ex = q[0] - p[0], ey = q[1] - p[1];
            double t = Math.max(0, Math.min(1, ((x - p[0]) * ex + (y - p[1]) * ey) / (ex * ex + ey * ey)));
            nearest = Math.min(nearest, Math.hypot(x - p[0] - t * ex, y - p[1] - t * ey));
        }
        return inside ? nearest : 0;
    }

    // ---- the bore clear of solids, probed (a review's check) ----

    /** Probes on a ring: this share of the way from the axis to its outline; between rings, a little less. */
    private static final double RING_PROBE = 0.95, BETWEEN_PROBE = 0.9;
    /** Where along each ring edge to probe, and where between two rings. */
    private static final double[] EDGE_FRACTIONS = {0.1, 0.2, 0.5, 0.8, 0.9};
    /** A probe this far (blocks) inside every plane of a brush is inside it. */
    private static final double INSIDE = 1e-6;

    /** The review's 16-corner star (every other corner pulled in to 0.2), 4 x 12, wall 8, turning 0 to 90 over 32. */
    static Section star16() {
        double[] xy = new double[32];
        for (int k = 0; k < 16; k++) {
            double a = Math.PI * 2 * k / 16, r = k % 2 == 0 ? 0.5 : 0.2;
            xy[2 * k] = r * Math.sin(a);
            xy[2 * k + 1] = -r * Math.cos(a);
        }
        return of(true, xy);
    }

    /** Every probe in the bore of every link, at each ring and between rings, inside no brush; how many probes. */
    static int assertBoreClear(Graph g, String what) {
        List<Brush> all = new ArrayList<>();
        java.util.Map<Brush, String> from = new java.util.IdentityHashMap<>();
        for (Graph.Link l : g.links()) {
            List<Brush> part = Generator.ramp(g, l);
            for (int i = 0; i < part.size(); i++) from.put(part.get(i), l + " #" + i + " of " + part.size());
            all.addAll(part);
        }
        made = from;
        java.util.Map<Long, List<Brush>> grid = grid(all);
        // Each probe is on the way from the axis to a point on the wall. Where a pipe is pinched (at a joint, the
        // inside of the bend) its wall folds, and that way can pass behind another part of the wall: such a probe
        // isn't in the bore, and is skipped.
        List<V3[]> wall = new ArrayList<>();
        for (Graph.Link l : g.links()) {
            if (!g.node(l.from()).profile().pipe()) continue;
            for (Generator.BoreTriangle tri : Generator.boreTriangles(g, l)) wall.add(tri.corners());
        }
        int probes = 0, tried = 0, hidden = 0;
        for (Graph.Link l : g.links()) {
            Node a = g.node(l.from());
            if (!a.profile().pipe()) continue;
            // On each ring, toward points along each edge.
            V3[][] rings = Generator.pipeRings(g, l);
            int m = rings[0].length - 1, edges = Generator.closedRing(Generator.ringNode(g, l).profile()) ? m : m - 1;
            for (int i = 0; i < rings.length; i++) {
                for (int k = 0; k < edges; k++) {
                    for (double f : EDGE_FRACTIONS) {
                        V3 q = lerp(rings[i][1 + k], rings[i][1 + (k + 1) % m], f), p = lerp(rings[i][0], q, RING_PROBE);
                        tried++;
                        if (crossesWall(wall, rings[i][0], p)) hidden++;
                        else probes += probe(grid, p, what + " " + l + " ring " + i + " edge " + k + " at " + f);
                    }
                }
            }
        }
        // Between rings: toward points on the inside triangles themselves, from the axis as far along.
        for (Graph.Link l : g.links()) {
            if (!g.node(l.from()).profile().pipe()) continue;
            int t = 0;
            for (Generator.BoreTriangle tri : Generator.boreTriangles(g, l)) {
                for (double[] w : WEIGHTS) {
                    V3 q = V3.ZERO;
                    double along = 0;
                    for (int c = 0; c < 3; c++) {
                        q = q.add(tri.corners()[c].mul(w[c]));
                        along += tri.along()[c] * w[c];
                    }
                    V3 o = lerp(tri.axis0(), tri.axis1(), along), p = lerp(o, q, BETWEEN_PROBE);
                    tried++;
                    if (crossesWall(wall, o, p)) hidden++;
                    else probes += probe(grid, p, what + " " + l + " inside triangle " + t);
                }
                t++;
            }
        }
        assertTrue(hidden <= tried * MAX_HIDDEN, what + ": " + hidden + " of " + tried + " probes behind a fold: the check would prove little");
        return probes;
    }

    /** At most this share of the probes may be skipped as behind a fold of the wall. */
    private static final double MAX_HIDDEN = 0.05;

    /** Whether the segment from o to p passes through any of the wall's triangles. */
    private static boolean crossesWall(List<V3[]> wall, V3 o, V3 p) {
        V3 d = p.sub(o);
        double minX = Math.min(o.x, p.x), maxX = Math.max(o.x, p.x), minY = Math.min(o.y, p.y), maxY = Math.max(o.y, p.y);
        double minZ = Math.min(o.z, p.z), maxZ = Math.max(o.z, p.z);
        for (V3[] t : wall) {
            V3 a = t[0], b = t[1], c = t[2];
            if (Math.max(a.x, Math.max(b.x, c.x)) < minX || Math.min(a.x, Math.min(b.x, c.x)) > maxX) continue;
            if (Math.max(a.y, Math.max(b.y, c.y)) < minY || Math.min(a.y, Math.min(b.y, c.y)) > maxY) continue;
            if (Math.max(a.z, Math.max(b.z, c.z)) < minZ || Math.min(a.z, Math.min(b.z, c.z)) > maxZ) continue;
            // Moller-Trumbore: o + s d meets the triangle for s in [0, 1].
            V3 e1 = b.sub(a), e2 = c.sub(a), h = d.cross(e2);
            double det = e1.dot(h);
            if (Math.abs(det) < 1e-12) continue;
            V3 s = o.sub(a);
            double u = s.dot(h) / det;
            if (u < 0 || u > 1) continue;
            V3 qv = s.cross(e1);
            double v = d.dot(qv) / det;
            if (v < 0 || u + v > 1) continue;
            double at = e2.dot(qv) / det;
            if (at >= 0 && at <= 1) return true;
        }
        return false;
    }

    /** Barycentric points on each inside triangle to probe toward. */
    private static final double[][] WEIGHTS = {{1 / 3.0, 1 / 3.0, 1 / 3.0}, {0.6, 0.2, 0.2}, {0.2, 0.6, 0.2}, {0.2, 0.2, 0.6}};
    /** The probe grid's cell (blocks). */
    private static final double CELL = 2;

    /** Brushes by the grid cells their boxes cover, so a probe looks at a few. */
    private static java.util.Map<Long, List<Brush>> grid(List<Brush> all) {
        java.util.Map<Long, List<Brush>> out = new java.util.HashMap<>();
        for (Brush b : all) {
            for (long x = cell(b.minX); x <= cell(b.maxX); x++) {
                for (long y = cell(b.minY); y <= cell(b.maxY); y++) {
                    for (long z = cell(b.minZ); z <= cell(b.maxZ); z++) out.computeIfAbsent(key(x, y, z), kk -> new ArrayList<>()).add(b);
                }
            }
        }
        return out;
    }

    private static long cell(double v) {
        return (long) Math.floor(v / CELL);
    }

    private static long key(long x, long y, long z) {
        return (x & 0x1FFFFF) << 42 | (y & 0x1FFFFF) << 21 | z & 0x1FFFFF;
    }

    /** Which link made each brush, and where in its list (for a failure's message). */
    private static java.util.Map<Brush, String> made = java.util.Map.of();

    private static int probe(java.util.Map<Long, List<Brush>> grid, V3 p, String where) {
        for (Brush b : grid.getOrDefault(key(cell(p.x), cell(p.y), cell(p.z)), List.of())) {
            if (p.x < b.minX || p.x > b.maxX || p.y < b.minY || p.y > b.maxY || p.z < b.minZ || p.z > b.maxZ) continue;
            boolean inside = true;
            for (int i = 0; inside && i < b.sides.length; i += 4) {
                inside = b.sides[i] * p.x + b.sides[i + 1] * p.y + b.sides[i + 2] * p.z < b.sides[i + 3] - INSIDE;
            }
            assertFalse(inside, where + ": " + p + " is inside brush " + made.get(b) + " with corners " + b.vertices());
        }
        return 1;
    }

    private static V3 lerp(V3 a, V3 b, double t) {
        return a.add(b.sub(a).mul(t));
    }

    @Test
    void aBankedStarKeepsItsBoreClear() {
        Profile p = Profile.RAMP.withWall(Profile.MAX_WALL).withSection(star16());
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(4, 12).withProfile(p));
        g.put(Node.at(2, new V3(0, 0, -32), Node.Kind.LINE).withSize(4, 12).withProfile(p).withBank(90));
        g.link(1, 2);
        assertTrue(assertBoreClear(g, "the review's star") > 0);
    }

    /** The generator vectors' drawn cases (testdata/gen/cases/drawn*.graph.json, the review's star among them): bores clear. */
    @Test
    void theDrawnVectorCasesKeepTheirBoresClear() throws Exception {
        java.nio.file.Path cases = java.nio.file.Path.of("..", "testdata", "gen", "cases");
        List<java.nio.file.Path> drawn;
        try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.list(cases)) {
            drawn = s.filter(p -> p.getFileName().toString().startsWith("drawn") && p.toString().endsWith(".graph.json")).sorted().toList();
        }
        assertTrue(drawn.size() >= 2, "drawn cases in " + cases.toAbsolutePath());
        for (java.nio.file.Path c : drawn) {
            Graph g = Graph.decode(java.nio.file.Files.readString(c));
            assertNull(Budget.refusal(g, new java.util.HashMap<>(), new java.util.HashSet<>(g.links())), c.getFileName() + " can be made");
            assertTrue(assertBoreClear(g, c.getFileName().toString()) > 0);
        }
    }

    /**
     * Random banked star sections (closed and open), thin and thick walls, straight and over a corner joint. A soak:
     * -Dbore.stars=300 -Dbore.seed=N on the Gradle command line.
     */
    private static final int RANDOM_STARS = Integer.getInteger("bore.stars", 60);
    private static final long STAR_SEED = Long.getLong("bore.seed", 20261214L);

    @Test
    void randomBankedStarsKeepTheirBoreClear() {
        java.util.Random r = new java.util.Random(STAR_SEED);
        int refused = 0;
        for (int c = 0; c < RANDOM_STARS; c++) {
            Section s = randomStar(r, r.nextBoolean());
            double w = 4 + r.nextDouble() * 12, h = 4 + r.nextDouble() * 12;
            double wall = Profile.MIN_WALL + r.nextDouble() * (Profile.MAX_WALL - Profile.MIN_WALL);
            // An open section stays upright-ish; a closed one turns anywhere.
            double spin = s.closed() ? 180 : 30;
            Profile p = Profile.RAMP.withWall(wall).withSection(s);
            Graph g = new Graph();
            int nodes = 2 + r.nextInt(2);
            V3 at = new V3(0, 0, 0);
            double heading = 0;
            for (int i = 0; i < nodes; i++) {
                g.put(Node.at(i + 1, at, Node.Kind.LINE).withSize(w, h).withProfile(p).withBank((r.nextDouble() - 0.5) * 2 * spin));
                if (i > 0) g.link(i, i + 1);
                heading += (r.nextDouble() - 0.5) * Math.toRadians(60);
                double step = 16 + r.nextDouble() * 24;
                at = at.add(new V3(Math.sin(heading) * step, -r.nextDouble() * 6, -Math.cos(heading) * step));
            }
            // One the budget refuses can't be made (and a saved one is cut down): only those a user can build.
            if (Budget.refusal(g, new java.util.HashMap<>(), new java.util.HashSet<>(g.links())) != null) {
                refused++;
                continue;
            }
            assertBoreClear(g, "star " + c + " " + s + " " + w + "x" + h + " wall " + wall + " twist room " + Generator.twistRoom(p, w, h));
        }
        assertTrue(refused < RANDOM_STARS / 4, refused + " of " + RANDOM_STARS + " refused as too fine: the check would prove little");
    }

    /** A random star-shaped section: corners at sorted angles at least a little apart, each at its own reach. */
    static Section randomStar(java.util.Random r, boolean closed) {
        while (true) {
            int n = 3 + r.nextInt(14);
            double from = closed ? 0 : Math.PI + Math.toRadians(20 + r.nextDouble() * 60), to = closed ? 2 * Math.PI : 3 * Math.PI - (from - Math.PI);
            double[] a = new double[n];
            for (int i = 0; i < n; i++) a[i] = from + r.nextDouble() * (to - from);
            java.util.Arrays.sort(a);
            double[] xy = new double[2 * n];
            for (int i = 0; i < n; i++) {
                double reach = 0.15 + r.nextDouble() * (Section.REACH - 0.15);
                xy[2 * i] = reach * Math.sin(a[i]);
                xy[2 * i + 1] = -reach * Math.cos(a[i]);
            }
            try {
                return of(closed, xy);
            } catch (IllegalArgumentException notStarShaped) {
                // Again.
            }
        }
    }

    @Test
    void anOpenVBuildsSurfableInsideFaces() {
        Graph g = twoPoints(Profile.RAMP.withSection(of(false, -0.5, 0.5, 0, -0.5, 0.5, 0.5)));
        List<Brush> brushes = Generator.ramp(g, g.links().get(0));
        assertFalse(brushes.isEmpty());
        long surfable = brushes.stream().flatMap(b -> b.faces().stream()).filter(f -> f.normal().y > 0.3 && f.normal().y < 0.7).count();
        assertTrue(surfable >= 2, "surfable faces: " + surfable);
    }
}
