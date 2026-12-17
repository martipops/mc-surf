package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** 3-point arcs (Node.Kind.ARC3), arcs by turn angle, AUTO arcs, and saves from before them. */
class ArcTest {
    private static final double CLOSE = 1e-6;
    /** Finite differences (Curve.velocity) are this close in direction. */
    private static final double SAME_WAY = 1e-3;
    private static final int SAMPLES = 32;

    private static Graph chain(Node.Kind[] kinds, V3... at) {
        Graph g = new Graph();
        for (int i = 0; i < at.length; i++) g.put(Node.at(i + 1, at[i], kinds[i]));
        for (int i = 1; i < at.length; i++) g.link(i, i + 1);
        return g;
    }

    private static Generator.Curve curve(Graph g, long from, long to) {
        return Generator.curve(g, g.node(from), g.node(to));
    }

    private static V3 way(Generator.Curve c, double t) {
        return c.velocity(t).withY(0).normalized();
    }

    private static void assertNear(V3 want, V3 got, String what) {
        assertTrue(want.sub(got).length() < CLOSE, what + ": want " + want + ", got " + got);
    }

    private static void assertSameWay(V3 a, V3 b, String what) {
        assertTrue(a.sub(b).length() < SAME_WAY, what + ": " + a + " vs " + b);
    }

    /** The circle (in plan) through three points: its centre (y 0) and radius. */
    private static double[] circle(V3 a, V3 b, V3 c) {
        double bx = b.x - a.x, bz = b.z - a.z, cx = c.x - a.x, cz = c.z - a.z;
        double d = 2 * (bx * cz - bz * cx), b2 = bx * bx + bz * bz, c2 = cx * cx + cz * cz;
        double ux = (cz * b2 - bz * c2) / d, uz = (bx * c2 - cx * b2) / d;
        return new double[] {a.x + ux, a.z + uz, Math.hypot(ux, uz)};
    }

    @Test
    void turnAndBendAreOneSetting() {
        assertEquals(-Node.MAX_TURN_DEGREES, Node.turnDegrees(Node.MAX_CURVATURE), CLOSE, "a half circle bulging right turns left");
        assertEquals(0, Node.turnDegrees(0), CLOSE);
        for (double b = -0.5; b <= 0.5; b += 0.05) assertEquals(b, Node.bendFor(Node.turnDegrees(b)), CLOSE, "bend " + b);
        assertEquals(Node.MAX_CURVATURE, -Node.bendFor(Node.MAX_TURN_DEGREES * 2), CLOSE, "past a half circle, a half circle");
        // A half circle is exactly the old 0.5, so it saves as it did.
        assertEquals(-0.5, Node.bendFor(Node.MAX_TURN_DEGREES));
        assertEquals(0.5, Node.bendFor(-Node.MAX_TURN_DEGREES));
        // The old default bend 0.25 turns about 106 degrees.
        assertEquals(-106.26, Node.turnDegrees(Node.DEFAULT_CURVATURE), 0.01);
    }

    @Test
    void aThreePointArcRunsOnOneCircleThroughItsNeighbours() {
        V3 a = new V3(0, 60, 0), b = new V3(20, 56, 8), c = new V3(32, 52, 26);
        Graph g = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE}, a, b, c);
        double[] circ = circle(a, b, c);
        for (Generator.Curve k : List.of(curve(g, 1, 2), curve(g, 2, 3))) {
            for (int i = 0; i <= SAMPLES; i++) {
                V3 p = k.at(i / (double) SAMPLES);
                assertEquals(circ[2], Math.hypot(p.x - circ[0], p.z - circ[1]), CLOSE, "on the circle at " + p);
            }
        }
        assertNear(a, curve(g, 1, 2).at(0), "starts at its node");
        assertNear(c, curve(g, 2, 3).at(1), "ends at its node");
        assertEquals(58, curve(g, 1, 2).at(0.5).y, CLOSE, "height still goes evenly along each link");
        assertSameWay(way(curve(g, 1, 2), 1), way(curve(g, 2, 3), 0), "no corner at the 3-point node");
        // Each half is the short way round (it doesn't pass the third point): about as long as the chord.
        assertTrue(curve(g, 1, 2).length() < 1.2 * b.sub(a).length());
        // It's bent, so it's built in pieces, not one straight one.
        assertTrue(g.generate().get(new Graph.Link(1, 2)).size() > 1);
    }

    @Test
    void aThreePointNodeWithoutBothNeighboursOrInALineIsStraight() {
        V3 a = new V3(0, 60, 0), b = new V3(20, 60, 8);
        Graph end = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3}, a, b);
        assertNear(a.add(b).mul(0.5), curve(end, 1, 2).at(0.5), "at a chain's end");
        Graph start = chain(new Node.Kind[] {Node.Kind.ARC3, Node.Kind.LINE}, a, b);
        assertNear(a.add(b).mul(0.5), curve(start, 1, 2).at(0.5), "at a chain's start");
        assertEquals(1, start.generate().get(new Graph.Link(1, 2)).size(), "straight: one piece");
        Graph inLine = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE}, a, new V3(20, 60, 0), new V3(40, 60, 0));
        assertNear(new V3(10, 60, 0), curve(inLine, 1, 2).at(0.5), "in a line");
        // In a line it's straight even where the point before is an arc (its kind would bend the link in).
        Graph afterArc = chain(new Node.Kind[] {Node.Kind.ARC, Node.Kind.ARC3, Node.Kind.LINE}, a, new V3(20, 60, 0), new V3(40, 60, 0));
        assertNear(new V3(10, 60, 0), curve(afterArc, 1, 2).at(0.5), "in a line after an arc");
        assertNull(Generator.circleArc(a, a, b), "two points at one place make no circle");
    }

    @Test
    void aLinkWithItsOwnSegmentKeepsItsOwnCurve() {
        V3 a = new V3(0, 60, 0), b = new V3(20, 56, 8), c = new V3(32, 52, 26);
        Graph g = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE}, a, b, c);
        g.setSegment(new Graph.Link(1, 2), new Graph.Segment(Node.Kind.LINE, 0, 0));
        assertNear(a.add(b).mul(0.5), curve(g, 1, 2).at(0.5), "its own straight segment");
        // A segment of its own that is a 3-point arc bends through a neighbour that joins it on, whatever its kind.
        Graph plain = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.LINE, Node.Kind.LINE}, a, b, c);
        plain.setSegment(new Graph.Link(2, 3), new Graph.Segment(Node.Kind.ARC3, 0, 0));
        double[] circ = circle(a, b, c);
        V3 mid = curve(plain, 2, 3).at(0.5);
        assertEquals(circ[2], Math.hypot(mid.x - circ[0], mid.z - circ[1]), CLOSE);
    }

    @Test
    void anAutoArcCarriesOnTheWayTheRampBeforeArrives() {
        V3 a = new V3(0, 60, 0), b = new V3(20, 60, 0), c = new V3(40, 58, 20), d = new V3(44, 56, 50);
        Graph g = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC, Node.Kind.ARC, Node.Kind.LINE}, a, b, c, d);
        g.put(g.node(2).withCurvature(Node.AUTO));
        g.put(g.node(3).withCurvature(Node.AUTO));
        assertSameWay(way(curve(g, 1, 2), 1), way(curve(g, 2, 3), 0), "leaves the line along it");
        assertSameWay(way(curve(g, 2, 3), 1), way(curve(g, 3, 4), 0), "the next auto arc leaves the first along it");
        // East, then to the south-east: a right turn of 90 degrees, so a bulge to the left (negative).
        assertEquals(90, Node.turnDegrees(Generator.bendLeaving(c.sub(b), new V3(1, 0, 0))), CLOSE);
    }

    @Test
    void anAutoArcAtAChainsStartArrivesAlongTheRampAfter() {
        V3 a = new V3(0, 60, 0), b = new V3(20, 60, 12), c = new V3(40, 60, 12);
        Graph g = chain(new Node.Kind[] {Node.Kind.ARC, Node.Kind.LINE, Node.Kind.LINE}, a, b, c);
        g.put(g.node(1).withCurvature(Node.AUTO));
        assertSameWay(way(curve(g, 1, 2), 1), way(curve(g, 2, 3), 0), "arrives along the line after it");
        // With nothing on either side it turns the default.
        Graph alone = chain(new Node.Kind[] {Node.Kind.ARC, Node.Kind.LINE}, a, b);
        alone.put(alone.node(1).withCurvature(Node.AUTO));
        assertNear(Generator.arc(a, b, Node.DEFAULT_CURVATURE).at(0.5), curve(alone, 1, 2).at(0.5), "the default turn");
    }

    @Test
    void aRunOfAutoArcsAtAChainsStartSettlesOneWay() {
        // Two auto arcs then a line, all in a line: each settles from the line after the run, so both are straight
        // (one looking back to the other and finding nothing would turn the default instead).
        V3[] at = {new V3(0, 60, 0), new V3(20, 60, 0), new V3(40, 60, 0), new V3(60, 60, 0)};
        Graph g = chain(new Node.Kind[] {Node.Kind.ARC, Node.Kind.ARC, Node.Kind.LINE, Node.Kind.LINE}, at);
        g.put(g.node(1).withCurvature(Node.AUTO));
        g.put(g.node(2).withCurvature(Node.AUTO));
        assertNear(new V3(10, 60, 0), curve(g, 1, 2).at(0.5), "the first");
        assertNear(new V3(30, 60, 0), curve(g, 2, 3).at(0.5), "the second");
        // Bent: they still meet without a corner, and the second arrives along the line.
        g.put(g.node(3).moved(new V3(40, 60, 6)));
        g.put(g.node(4).moved(new V3(60, 60, 10)));
        assertSameWay(way(curve(g, 1, 2), 1), way(curve(g, 2, 3), 0), "where the two meet");
        assertSameWay(way(curve(g, 2, 3), 1), way(curve(g, 3, 4), 0), "into the line");
    }

    @Test
    void aPlacedNodeStartsWithAUsableCurve() {
        Node line = Node.at(1, V3.ZERO, Node.Kind.LINE), autoArc = Node.at(2, V3.ZERO, Node.Kind.ARC).withCurvature(Node.AUTO);
        Node fixedArc = autoArc.withCurvature(0.1);
        assertTrue(Node.auto(Node.at(3, V3.ZERO, Node.Kind.ARC).placedAfter(null).curvature()), "a new arc: auto");
        assertTrue(Node.auto(Node.at(3, V3.ZERO, Node.Kind.ARC).styledLike(line).placedAfter(line).curvature()), "after a line: auto");
        assertEquals(0.1, Node.at(3, V3.ZERO, Node.Kind.ARC).styledLike(fixedArc).placedAfter(fixedArc).curvature(), "after an arc: its turn");
        Node lineAfterAuto = Node.at(3, V3.ZERO, Node.Kind.LINE).styledLike(autoArc).placedAfter(autoArc);
        assertEquals(Node.DEFAULT_CURVATURE, lineAfterAuto.curvature(), "no auto left on a line");
        assertEquals(Node.DEFAULT_CURVATURE, autoArc.becoming(Node.Kind.SPLINE).curvature());
        assertTrue(Node.auto(line.becoming(Node.Kind.ARC).curvature()));
    }

    @Test
    void aLongRunOfAutoArcsSettlesAsOne() {
        // The review's case: 34 auto arcs then a fixed line, all in a line 20 apart. Every one is straight.
        int autos = 34;
        Graph g = new Graph();
        for (int i = 0; i <= autos + 1; i++) {
            Node.Kind kind = i < autos ? Node.Kind.ARC : Node.Kind.LINE;
            Node n = Node.at(i + 1, new V3(20 * i, 60, 0), kind);
            g.put(i < autos ? n.withCurvature(Node.AUTO) : n);
        }
        for (int i = 1; i <= autos + 1; i++) g.link(i, i + 1);
        for (int i = 1; i <= autos; i++) {
            V3 mid = curve(g, i, i + 1).at(0.5);
            assertTrue(Math.abs(mid.z) < CLOSE, "auto link " + i + " bulges " + mid.z);
        }
        // Bent at the far end: still no corner anywhere along the run, nor into the line.
        g.put(g.node(autos + 2).moved(new V3(20 * (autos + 1), 60, 30)));
        for (int i = 1; i <= autos; i++) {
            assertSameWay(way(curve(g, i, i + 1), 1), way(curve(g, i + 1, i + 2), 0), "at point " + (i + 1));
        }
        // And from a fixed line before a long run: every one leaves the last along it.
        Graph after = new Graph();
        for (int i = 0; i <= autos + 1; i++) {
            Node.Kind kind = i == 0 ? Node.Kind.LINE : Node.Kind.ARC;
            Node n = Node.at(i + 1, new V3(20 * i, 60, 2 * (i % 3)), kind);
            after.put(i == 0 ? n : n.withCurvature(Node.AUTO));
        }
        for (int i = 1; i <= autos + 1; i++) after.link(i, i + 1);
        for (int i = 1; i < autos + 1; i++) {
            assertSameWay(way(curve(after, i, i + 1), 1), way(curve(after, i + 1, i + 2), 0), "after a line, at point " + (i + 1));
        }
    }

    @Test
    void autoArcsInALoopSettle() {
        // Every link an auto arc, round a closed loop: each looks back round it, and the run is cut off.
        Graph g = new Graph();
        V3[] at = {new V3(0, 60, 0), new V3(30, 60, 0), new V3(30, 60, 30), new V3(0, 60, 30)};
        for (int i = 0; i < at.length; i++) g.put(Node.at(i + 1, at[i], Node.Kind.ARC).withCurvature(Node.AUTO));
        for (int i = 0; i < at.length; i++) g.link(i + 1, (i + 1) % at.length + 1);
        assertEquals(at.length, g.generate().size());
        for (var brushes : g.generate().values()) assertFalse(brushes.isEmpty());
    }

    @Test
    void movingAPointRebuildsTheAutoArcsAfterIt() {
        V3[] at = {new V3(0, 60, 0), new V3(20, 60, 0), new V3(40, 60, 10), new V3(60, 60, 30), new V3(80, 60, 60), new V3(100, 60, 60)};
        Node.Kind[] kinds = {Node.Kind.LINE, Node.Kind.LINE, Node.Kind.ARC, Node.Kind.ARC, Node.Kind.LINE, Node.Kind.LINE};
        Graph g = chain(kinds, at);
        g.put(g.node(3).withCurvature(Node.AUTO));
        g.put(g.node(4).withCurvature(Node.AUTO));
        var touched = g.touching(1);
        assertTrue(touched.contains(new Graph.Link(3, 4)) && touched.contains(new Graph.Link(4, 5)), "the auto run: " + touched);
        assertTrue(touched.contains(new Graph.Link(5, 6)), "and the ramp after it (its joint follows): " + touched);
        Graph fixed = chain(kinds, at);
        assertFalse(fixed.touching(1).contains(new Graph.Link(4, 5)), "fixed arcs don't depend on it");
    }

    /** A link's brushes, as rounded corner lists: equal when the brushes are the same. */
    private static String shape(List<net.martipops.surf.core.Brush> brushes) {
        StringBuilder b = new StringBuilder();
        for (var br : brushes) {
            for (V3 v : br.vertices()) b.append(String.format(java.util.Locale.ROOT, "%.5f %.5f %.5f;", v.x, v.y, v.z));
            b.append('|');
        }
        return b.toString();
    }

    /** Every link whose brushes change when node id moves to there is in touching(id). */
    private static void assertTouchingCoversMove(Graph g, long id, V3 there) {
        var before = g.generate();
        g.put(g.node(id).moved(there));
        var after = g.generate();
        var touched = g.touching(id);
        for (var e : after.entrySet()) {
            if (!shape(e.getValue()).equals(shape(before.get(e.getKey())))) {
                assertTrue(touched.contains(e.getKey()), e.getKey() + " changed but isn't rebuilt: " + touched);
            }
        }
    }

    @Test
    void movingAPointRebuildsTheJointsAfterAThreePointArc() {
        // A -> B (3-point) -> C -> D: moving A bends B-C, so C's joint with C-D changes too (the review's case).
        Node.Kind[] kinds = {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE, Node.Kind.LINE};
        Graph g = chain(kinds, new V3(0, 60, 0), new V3(20, 60, 4), new V3(40, 60, 0), new V3(60, 60, 0));
        assertTouchingCoversMove(g, 1, new V3(0, 60, -4));
        // Smooth joints, and a run of auto arcs after a 3-point one.
        Graph smooth = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.ARC, Node.Kind.ARC, Node.Kind.LINE, Node.Kind.LINE},
            new V3(0, 60, 0), new V3(20, 60, 6), new V3(40, 60, 6), new V3(60, 60, 14), new V3(80, 60, 30), new V3(100, 60, 30));
        for (Node n : List.copyOf(smooth.nodes())) smooth.put(n.withJoint(Node.Joint.SMOOTH));
        smooth.put(smooth.node(3).withCurvature(Node.AUTO));
        smooth.put(smooth.node(4).withCurvature(Node.AUTO));
        assertTouchingCoversMove(smooth, 1, new V3(0, 60, -6));
    }

    @Test
    void aNearlyStraightThreePointArcDoesNotGoTheLongWayRound() {
        // The review's case: C doubles back almost along A-B; the long way round that circle is 333,000 blocks.
        V3 a = new V3(0, 60, 0), b = new V3(2, 60, 0), c = new V3(1, 60, 0.000003);
        Graph g = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE}, a, b, c);
        assertNear(new V3(1, 60, 0), curve(g, 1, 2).at(0.5), "straight");
        assertEquals(1, g.generate().get(new Graph.Link(1, 2)).size());
        // Just inside the limit it's still a circle; just outside, straight.
        // A circle through A and B, centred (1, k), radius just under the limit (the longest side is A-B, 2).
        double r = 0.98 * Generator.MAX_CIRCLE_SPAN * 2, k = Math.sqrt(r * r - 1);
        V3 inside = new V3(1.2, 60, k - Math.sqrt(r * r - 0.04));
        assertTrue(Generator.circleArc(a, b, inside) != null, "inside the span");
        V3 outside = new V3(1.2, 60, -0.0001);
        assertNull(Generator.circleArc(a, b, outside), "far past the span");
        // An ordinary reflex 3-point arc (the third point inside the short side) still goes the long way round.
        V3 p = new V3(0, 60, 0), q = new V3(10, 60, 0), s = new V3(5, 60, -1);
        Generator.Curve reflex = Generator.circleArc(p, q, s);
        assertTrue(reflex != null && reflex.length() > 2 * q.sub(p).length(), "the long way round a 13-block circle");
    }

    @Test
    void savesFromBeforeKeepTheirFormAndNewArcsGetTheirOwn() throws Exception {
        // A graph saved before (format 2, arcs by bend) reads as it was and saves in its old format, in the same
        // form each time (saved maps hold a graph only as the generator writes it). GenVectorTest holds its ramps.
        String arcs = Files.readString(Path.of("..", "testdata", "gen", "cases", "arcs.graph.json"));
        Graph old = Graph.decode(arcs);
        String canonical = old.encode();
        assertTrue(canonical.startsWith("{\"format\": " + Graph.FORMAT_SEGMENTS + ","), canonical);
        assertEquals(canonical, Graph.decode(canonical).encode());
        assertEquals(0.3, old.node(1).curvature());
        assertEquals(-0.2, old.segment(new Graph.Link(2, 3)).bend());
        assertFalse(canonical.contains("auto"));
        // A 3-point node, or an auto turn, needs format 6 (older builds refuse it rather than draw something else).
        Graph three = chain(new Node.Kind[] {Node.Kind.LINE, Node.Kind.ARC3, Node.Kind.LINE}, new V3(0, 60, 0), new V3(10, 60, 4), new V3(20, 60, 0));
        String saved = three.encode();
        assertTrue(saved.startsWith("{\"format\": " + Graph.FORMAT_ARCS + ","), saved);
        assertTrue(saved.contains("\"kind\": \"arc3\""), saved);
        assertEquals(saved, Graph.decode(saved).encode());
        Graph auto = Graph.decode(arcs);
        auto.put(auto.node(2).withCurvature(Node.AUTO));
        auto.setSegment(new Graph.Link(2, 3), new Graph.Segment(Node.Kind.ARC, Node.AUTO, 12));
        String autoSaved = auto.encode();
        assertTrue(autoSaved.startsWith("{\"format\": " + Graph.FORMAT_ARCS + ","), autoSaved);
        assertTrue(autoSaved.contains("\"curvature\": \"auto\"") && autoSaved.contains("\"bend\": \"auto\""), autoSaved);
        Graph back = Graph.decode(autoSaved);
        assertTrue(Node.auto(back.node(2).curvature()) && Node.auto(back.segment(new Graph.Link(2, 3)).bend()));
        assertEquals(autoSaved, back.encode());
        assertEquals(auto.node(2).withId(2).curvature(), auto.node(2).curvature(), "AUTO survives a copy");
        assertEquals(auto.node(2), auto.node(2).withId(2), "and an auto node equals its copy (records compare NaN as equal)");
    }
}
