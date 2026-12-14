package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

class GeneratorTest {
    private static final double EPS = 1e-6;
    /** How far inside a ramp a probe point sits (blocks). */
    private static final double IN = 0.05;

    /** Inside or on some piece (a probe on the face two pieces share is in both, just). */
    private static boolean inAny(List<Brush> bs, V3 p) {
        for (Brush b : bs) if (b.contains(p, ON)) return true;
        return false;
    }

    private static final double ON = 1e-6;

    private static Graph chain(Node.Kind kind, V3... at) {
        Graph g = new Graph();
        for (int i = 0; i < at.length; i++) g.put(Node.at(i + 1, at[i], kind));
        for (int i = 1; i < at.length; i++) g.link(i, i + 1);
        return g;
    }

    private static List<Brush> all(Graph g) {
        return g.generate().values().stream().flatMap(List::stream).toList();
    }

    @Test
    void aRegisteredShapeReplacesTheKindsPath() {
        // A ramp that dips 3 blocks in the middle (a "valley"), from a mod.
        NodeShapes.register("testmod:valley", (a, b, before, after, t) ->
            a.at().add(b.at().sub(a.at()).mul(t)).sub(new V3(0, 3 * Math.sin(Math.PI * t), 0)));
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0));
        g.put(g.node(1).withShape("testmod:valley"));
        List<Brush> r = all(g);
        assertTrue(r.size() > 1, "a shaped LINE gets pieces along its length: " + r.size());
        // In the middle the ridge is 3 lower: under the straight ridge is now air, under the dipped one ramp.
        assertFalse(inAny(r, new V3(10, 10 - 2 * IN, 0)), "the straight ridge isn't there");
        assertTrue(inAny(r, new V3(10, 7 - 2 * IN, 0)), "the dipped ridge is");
        // Saved and read back with its shape.
        assertEquals("testmod:valley", Graph.decode(g.encode()).node(1).shape());
    }

    @Test
    void aMissingOrBrokenShapeFallsBackToTheKind() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0));
        g.put(g.node(1).withShape("gonemod:nothing"));
        List<Brush> r = all(g);
        assertEquals(1, r.size(), "no such shape: a plain line");
        NodeShapes.register("testmod:broken", (a, b, before, after, t) -> {
            throw new IllegalStateException("bug in another mod");
        });
        g.put(g.node(1).withShape("testmod:broken"));
        assertTrue(inAny(all(g), new V3(10, 10 - 2 * IN, 0)), "a shape that throws: straight");
        assertThrows(IllegalArgumentException.class, () -> NodeShapes.register("No Namespace", (a, b, x, y, t) -> a.at()));
        assertThrows(IllegalArgumentException.class, () -> g.node(1).withShape("bad id"));
    }

    /**
     * Where a base corner should be, worked out from angles (not the generator's rotation): half across and height
     * below the ridge make a face at atan(height/half) from flat; the bank tips it by the given degrees more.
     */
    private static V3 corner(V3 ridge, V3 across, double half, double height, double extraDegrees) {
        double len = Math.hypot(half, height);
        double ang = Math.atan2(height, half) + Math.toRadians(extraDegrees);
        return ridge.add(across.mul(len * Math.cos(ang))).sub(new V3(0, len * Math.sin(ang), 0));
    }

    /** A probe a tenth of the way from a corner toward the section's middle (inside), or as far out past it. */
    private static V3 nearCorner(V3 c, V3 middle, boolean inside) {
        V3 toward = middle.sub(c).mul(0.1);
        return inside ? c.add(toward) : c.sub(toward);
    }

    private static final V3 SOUTH = new V3(0, 0, 1), NORTH = new V3(0, 0, -1);

    /** Probes both base corners of the section halfway along a line east from (0,5,0) to (20,5,0). */
    private static void assertCorners(List<Brush> r, double rightHalf, double leftHalf, double height, double bank, String what) {
        V3 ridge = new V3(10, 5, 0);
        // Going east the right is south.
        V3 rc = corner(ridge, SOUTH, rightHalf, height, bank), lc = corner(ridge, NORTH, leftHalf, height, -bank);
        V3 middle = ridge.add(rc).add(lc).mul(1 / 3.0);
        assertTrue(inAny(r, nearCorner(rc, middle, true)), what + ": inside by the right corner " + rc);
        assertFalse(inAny(r, nearCorner(rc, middle, false)), what + ": outside past the right corner " + rc);
        assertTrue(inAny(r, nearCorner(lc, middle, true)), what + ": inside by the left corner " + lc);
        assertFalse(inAny(r, nearCorner(lc, middle, false)), what + ": outside past the left corner " + lc);
    }

    @Test
    void biasMovesTheRidgeSoTheFacesHaveTheirOwnSlopes() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0));
        for (long id = 1; id <= 2; id++) g.put(g.node(id).withBias(0.5));
        // 8 wide: 6 to the right, 2 to the left.
        assertCorners(all(g), 6, 2, 5, 0, "bias 0.5");
        Node n = g.node(1);
        assertEquals(Math.toDegrees(Math.atan2(5, 6)), n.rightSlopeDegrees(), EPS);
        assertEquals(Math.toDegrees(Math.atan2(5, 2)), n.leftSlopeDegrees(), EPS);
        assertFalse(n.surfable(), "the right face is 40 degrees: you'd stand on it");
        assertTrue(n.withSides(Node.Sides.LEFT).surfable(), "a left-only ramp has just the 68 degree face");
    }

    @Test
    void bankRollsTheProfileAboutTheRidge() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0));
        for (long id = 1; id <= 2; id++) g.put(g.node(id).withBank(20));
        assertCorners(all(g), 4, 4, 5, 20, "bank 20");
        Node n = g.node(1);
        double face = Math.toDegrees(Math.atan2(5, 4));
        assertEquals(face + 20, n.rightSlopeDegrees(), EPS, "right side down: steeper by the bank");
        assertEquals(face - 20, n.leftSlopeDegrees(), EPS, "left side up: shallower by the bank");
        assertFalse(n.surfable(), "51 - 20 = 31 degrees on the left: standable");
        assertFalse(n.overhangs());
        assertTrue(n.withSize(2, 10).withBank(45).overhangs(), "a steep face rolled 45 more leans past upright");
        // A one-sided ramp's back rolls with it.
        g.put(g.node(1).withSides(Node.Sides.RIGHT));
        assertTrue(inAny(all(g), new V3(10, 5 - 2 * IN, 0)), "still solid under the ridge");
    }

    @Test
    void bankAndBiasBlendAlongALink() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0));
        g.put(g.node(1).withBank(0));
        g.put(g.node(2).withBank(30));
        // Two pieces from an unbanked section to one banked 30: the section they share halfway is banked 15.
        g.put(g.node(1).withSegments(2));
        assertCorners(all(g), 4, 4, 5, 15, "halfway from bank 0 to 30");
    }

    @Test
    void bankAndBiasAreSavedOnlyWhenSet() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0));
        String plain = g.encode();
        assertFalse(plain.contains("bank") || plain.contains("bias"), "an unbanked graph saves as before");
        g.put(g.node(1).withBank(-12.5).withBias(0.25));
        Graph back = Graph.decode(g.encode());
        assertEquals(-12.5, back.node(1).bank(), EPS);
        assertEquals(0.25, back.node(1).bias(), EPS);
        assertEquals(0, back.node(2).bank(), EPS);
        assertThrows(IllegalArgumentException.class, () -> g.node(1).withBank(50));
        assertThrows(IllegalArgumentException.class, () -> g.node(1).withBias(1));
    }

    @Test
    void aLinkWithoutItsOwnSegmentFollowsItsFirstNode() {
        Graph g = chain(Node.Kind.ARC, new V3(0, 5, 0), new V3(20, 5, 0));
        Graph.Link l = g.links().get(0);
        assertFalse(g.ownSegment(l));
        assertEquals(new Graph.Segment(Node.Kind.ARC, Node.DEFAULT_CURVATURE, 0), g.segment(l), "an old world's arc node: an arc link");
        g.put(g.node(1).withKind(Node.Kind.LINE));
        assertEquals(Node.Kind.LINE, g.segment(l).curve(), "and it keeps following the node");
    }

    @Test
    void aSegmentCurvesOneLinkOnly() {
        // A straight chain east, then the first link alone made an arc bending 0.3 to the right (south): 6 blocks out.
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0), new V3(40, 5, 0));
        Graph.Link first = g.links().get(0), second = g.links().get(1);
        g.setSegment(first, new Graph.Segment(Node.Kind.ARC, 0.3, 0));
        Map<Graph.Link, List<Brush>> r = g.generate();
        assertTrue(r.get(first).size() > 1, "an arc is cut into pieces");
        assertTrue(inAny(r.get(first), new V3(10, 5 - 2 * IN, 6)), "its ridge bulges 6 to the south halfway");
        assertFalse(inAny(r.get(first), new V3(10, 5 - 2 * IN, 0)), "not along the straight line");
        assertEquals(1, r.get(second).size(), "the next link stays a straight wedge");
        // Pieces on the segment: exactly that many.
        g.setSegment(first, new Graph.Segment(Node.Kind.ARC, 0.3, 7));
        assertEquals(7, g.generate().get(first).size());
        // Back to following the node.
        g.setSegment(first, null);
        assertEquals(1, g.generate().get(first).size());
    }

    @Test
    void theBendHandleFindsTheBendThatPutsTheMiddleThere() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 10));
        Graph.Link l = g.links().get(0);
        V3 a = g.node(1).at(), b = g.node(2).at();
        for (double bend : new double[] {0.3, -0.15, 0.5}) {
            g.setSegment(l, new Graph.Segment(Node.Kind.ARC, bend, 0));
            List<V3> ridge = Generator.ridge(g, l, 2);
            assertEquals(3, ridge.size());
            assertTrue(ridge.get(0).sub(a).length() < 1e-6 && ridge.get(2).sub(b).length() < 1e-6, "from one node to the other");
            assertEquals(bend, Generator.bendThrough(a, b, ridge.get(1)), 1e-6, "the arc's middle gives its bend back");
        }
        // Dragged past the limit: clamped; height doesn't matter; a zero-length link doesn't bend.
        assertEquals(Node.MAX_CURVATURE, Generator.bendThrough(a, b, a.add(b).mul(0.5).add(new V3(-100, 30, 200))), 1e-9);
        assertEquals(0, Generator.bendThrough(a, a, b), 1e-9);
        // A straight link's ridge is the straight line.
        g.setSegment(l, null);
        assertTrue(Generator.ridge(g, l, 4).get(2).sub(a.add(b).mul(0.5)).length() < 1e-9);
    }

    @Test
    void segmentsAreSavedAndGoWithTheirLink() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0), new V3(40, 5, 0));
        String plain = g.encode();
        assertTrue(plain.startsWith("{\"format\": " + Graph.FORMAT + ","), "no segments: the format older builds read");
        Graph.Link first = g.links().get(0);
        Graph.Segment s = new Graph.Segment(Node.Kind.SPLINE, -0.2, 12);
        g.setSegment(first, s);
        String saved = g.encode();
        assertTrue(saved.startsWith("{\"format\": " + Graph.FORMAT_SEGMENTS + ","), "segments: the newer format");
        Graph back = Graph.decode(saved);
        assertEquals(s, back.segment(first));
        assertTrue(back.ownSegment(first));
        assertFalse(back.ownSegment(back.links().get(1)));
        assertEquals(saved, back.encode(), "read back, it saves the same");
        // Unlinking or removing a node drops the segment; linking again follows the node.
        g.unlink(1, 2);
        g.link(1, 2);
        assertFalse(g.ownSegment(new Graph.Link(1, 2)));
        g.setSegment(new Graph.Link(2, 3), s);
        g.remove(3);
        assertFalse(g.encode().contains("\"curve\""));
        assertThrows(IllegalArgumentException.class, () -> g.setSegment(new Graph.Link(2, 3), s), "no such link");
        assertThrows(IllegalArgumentException.class, () -> new Graph.Segment(Node.Kind.ARC, 0.6, 0));
        assertThrows(IllegalArgumentException.class, () -> Graph.decode("{\"format\": " + (Graph.FORMAT_SECTIONS + 1) + ", \"nodes\": [], \"links\": []}"),
            "a newer format");
    }

    @Test
    void aLineIsOneWedgeUnderItsRidge() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0));
        List<Brush> r = all(g);
        assertEquals(1, r.size());
        // 8 wide, 5 high: inside just under the ridge and above the base, outside past the slope.
        assertTrue(inAny(r, new V3(10, 5 - 2 * IN, 0)));
        assertTrue(inAny(r, new V3(10, IN, 3.9)));
        assertFalse(inAny(r, new V3(10, 4, 3)), "above the slope");
        assertFalse(inAny(r, new V3(10, 5.5, 0)), "above the ridge");
        assertTrue(Node.at(1, V3.ZERO, Node.Kind.LINE).surfable());
        assertFalse(Node.at(1, V3.ZERO, Node.Kind.LINE).withSize(12, 5).surfable(), "40 degrees: you'd stand on it");
    }

    @Test
    void anArcBulgesByItsCurvature() {
        V3 a = new V3(0, 5, 0), b = new V3(20, 9, 0);
        Generator.Curve c = Generator.arc(a, b, 0.25);
        V3 mid = c.at(0.5);
        // Going along +X, right is +Z (x cross up); the bulge is a quarter of the 20-block chord.
        assertEquals(10, mid.x, EPS);
        assertEquals(5, mid.z, EPS);
        assertEquals(7, mid.y, EPS);
        assertEquals(0, c.at(0).sub(a).length(), EPS);
        assertEquals(0, c.at(1).sub(b).length(), EPS);
        Generator.Curve left = Generator.arc(a, b, -0.5);
        assertEquals(-10, left.at(0.5).z, EPS, "a half circle the other way");
        // Every sample of the arc lies on one circle.
        double r = (100 + 25) / 10.0;
        for (int i = 0; i <= 10; i++) {
            V3 p = c.at(i / 10.0);
            assertEquals(r, Math.hypot(p.x - 10, p.z - (5 - r)), EPS);
        }
    }

    @Test
    void anArcRampFollowsItsCurve() {
        Graph g = chain(Node.Kind.ARC, new V3(0, 5, 0), new V3(20, 5, 0));
        List<Brush> r = all(g);
        assertTrue(r.size() > 10, "pieces about a block each: " + r.size());
        Generator.Curve c = Generator.arc(new V3(0, 5, 0), new V3(20, 5, 0), Node.DEFAULT_CURVATURE);
        for (int i = 1; i < 20; i++) assertTrue(inAny(r, c.at(i / 20.0).sub(new V3(0, 2 * IN, 0))), "under the ridge at " + i);
    }

    @Test
    void aCornerHasNoGapAndNoOverlap() {
        // A right-angle turn: along +X, then along +Z.
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0), new V3(20, 5, 20));
        List<Brush> r = all(g);
        assertEquals(2, r.size());
        // Around the corner, under the slopes on both sides of the ridge: every point is in exactly one piece.
        for (double dx = -3.5; dx <= 3.5; dx += 0.5) {
            for (double dz = -3.5; dz <= 3.5; dz += 0.5) {
                V3 p = new V3(20 + dx, IN, dz);
                boolean under = Math.abs(dx) < 3.9 || Math.abs(dz) < 3.9;
                if (!under) continue;
                int n = 0;
                for (Brush b : r) if (b.contains(p, -IN / 4)) n++;
                assertTrue(n <= 1, "overlap at " + p);
            }
        }
        // Just either side of the mitre, under the ridge (half a block down: the slopes fall 1.25 a block), there is ramp.
        assertTrue(inAny(r, new V3(19.8, 4.5, 0.2)));
        assertTrue(inAny(r, new V3(20.2, 4.5, 0.2)));
        assertTrue(inAny(r, new V3(19.8, 4.5, -0.2)));
        // And the outer corner (the turn is to the right, so it's on the left: -Z then +X) is filled out to the
        // mitred base corner at 24 0 -4.
        assertTrue(inAny(r, new V3(23.5, IN, -3.5)));
        assertFalse(inAny(r, new V3(24.5, IN, -4.5)));
    }

    @Test
    void aSplineChainBendsWithoutCorners() {
        Graph g = chain(Node.Kind.SPLINE, new V3(0, 5, 0), new V3(20, 5, 5), new V3(40, 5, 0), new V3(60, 5, 10));
        // The tangent leaving a node equals the tangent arriving there.
        for (long id = 2; id <= 3; id++) {
            Generator.Curve in = Generator.curve(g, g.node(id - 1), g.node(id)), out = Generator.curve(g, g.node(id), g.node(id + 1));
            V3 tin = in.tangent(1).normalized(), tout = out.tangent(0).normalized();
            assertTrue(tin.dot(tout) > 0.9999, "smooth at node " + id + ": " + tin + " vs " + tout);
        }
        List<Brush> r = all(g);
        assertFalse(r.isEmpty());
        assertTrue(inAny(r, new V3(20, 5 - 3 * IN, 5)));
    }

    @Test
    void widthAndHeightBlendAlongALink() {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 10, 0), Node.Kind.LINE).withSize(8, 5).withSegments(4));
        g.put(Node.at(2, new V3(40, 10, 0), Node.Kind.LINE).withSize(16, 10));
        g.link(1, 2);
        List<Brush> r = all(g);
        assertEquals(4, r.size());
        // Halfway: 12 wide, 7.5 high, so the base is at 2.5 and its edge 6 out.
        assertTrue(inAny(r, new V3(20, 2.5 + IN, 5.8)));
        assertFalse(inAny(r, new V3(20, 2.5 - IN, 0)), "below the base");
    }

    @Test
    void aOneSidedRampHasAStraightBack() {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 5, 0), Node.Kind.LINE).withSides(Node.Sides.RIGHT));
        g.put(Node.at(2, new V3(20, 5, 0), Node.Kind.LINE));
        g.link(1, 2);
        List<Brush> r = all(g);
        assertTrue(inAny(r, new V3(10, IN, 3.8)), "the right (+Z) slope");
        assertFalse(inAny(r, new V3(10, IN, -IN * 2)), "nothing left of the ridge");
    }

    @Test
    void editingTheGraph() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(20, 5, 0), new V3(40, 5, 0), new V3(60, 5, 0));
        assertFalse(g.link(2, 1), "already linked the other way");
        assertThrows(IllegalArgumentException.class, () -> g.link(1, 1));
        assertThrows(IllegalArgumentException.class, () -> g.link(1, 99));
        assertEquals(3, g.touching(2).size(), "its two links and the next one along");
        assertEquals(5, g.newId());
        assertTrue(g.remove(2));
        assertEquals(1, g.links().size());
        assertFalse(g.remove(2));
        g.put(g.node(3).moved(new V3(40, 6, 0)));
        assertEquals(6, g.node(3).at().y, EPS);
        assertThrows(IllegalArgumentException.class, () -> Node.at(1, V3.ZERO, Node.Kind.LINE).withSize(0, 5));
        assertThrows(IllegalArgumentException.class, () -> Node.at(1, V3.ZERO, Node.Kind.ARC).withCurvature(0.7));
    }

    @Test
    void savedAndReadBackTheSame() {
        Graph g = chain(Node.Kind.ARC, new V3(0, 5, 0), new V3(20.5, 5, 0), new V3(40, 7.25, -3));
        g.put(g.node(2).withKind(Node.Kind.SPLINE).withSize(10, 7).withSides(Node.Sides.LEFT).withColor(0x123456).withSegments(9).withCurvature(-0.1));
        Graph back = Graph.decode(g.encode());
        assertEquals(g.encode(), back.encode());
        assertEquals(g.links(), back.links());
        Map<Graph.Link, List<Brush>> a = g.generate(), b = back.generate();
        for (Graph.Link l : g.links()) assertEquals(a.get(l).size(), b.get(l).size());
        assertEquals(0x123456, back.node(2).color());
        assertTrue(back.newId() > 3);
    }

    @Test
    void aRampTakesItsBlockTexture() {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 5, 0), Node.Kind.ARC).withTexture("minecraft:block/stone_bricks"));
        g.put(Node.at(2, new V3(20, 5, 0), Node.Kind.LINE));
        g.link(1, 2);
        List<Brush> r = all(g);
        for (Brush b : r) {
            for (int i = 0; i < b.sides.length / 4; i++) {
                Brush.SideTexture t = b.sideTexture(i);
                assertEquals("mc:minecraft:block/stone_bricks", t.material());
                V3 n = new V3(b.sides[i * 4], b.sides[i * 4 + 1], b.sides[i * 4 + 2]);
                V3 s = new V3(t.s()[0], t.s()[1], t.s()[2]), v = new V3(t.t()[0], t.t()[1], t.t()[2]);
                // In the side's own plane, square (no stretch), v running downhill.
                assertEquals(0, s.dot(n), EPS);
                assertEquals(0, v.dot(n), EPS);
                assertEquals(1, s.length(), EPS);
                assertEquals(1, v.length(), EPS);
                assertTrue(v.y <= EPS);
            }
        }
        assertEquals("stone bricks", Palette.name("minecraft:block/stone_bricks"));
        assertEquals("minecraft:block/quartz_block_side", Palette.byName("quartz block"));
        assertEquals(Palette.NONE, Palette.byName("colour"));
        assertThrows(IllegalArgumentException.class, () -> Node.at(1, V3.ZERO, Node.Kind.LINE).withTexture("minecraft:block/bedrock"));
        Graph back = Graph.decode(g.encode());
        assertEquals("minecraft:block/stone_bricks", back.node(1).texture());
        assertEquals(Palette.NONE, back.node(2).texture());
        assertFalse(all(chain(Node.Kind.LINE, new V3(0, 5, 0), new V3(9, 5, 0))).get(0).textured(), "colour only: no texture");
    }

    @Test
    void mistakesInASavedGraphSayWhere() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> Graph.decode("{\"nodes\": [{\"id\": 1, \"at\": [0, 0, 0]}, {\"id\": 2, \"at\": [1, 0]}]}"));
        assertTrue(e.getMessage().startsWith("nodes[1]"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> Graph.decode("{\"nodes\": [{\"id\": 1, \"at\": [0, 0, 0]}], \"links\": [[1, 2]]}"));
        assertTrue(e.getMessage().startsWith("links[0]"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> Graph.decode("{\"format\": 99}"));
        assertTrue(e.getMessage().contains("newer"), e.getMessage());
    }

    // --- joints (builder step 4) ---

    private static final double SAME_WAY = 1e-3;

    private static V3 dirIn(Graph g, long from, long to) {
        return Generator.curve(g, g.node(from), g.node(to)).velocity(1).normalized();
    }

    private static V3 dirOut(Graph g, long from, long to) {
        return Generator.curve(g, g.node(from), g.node(to)).velocity(0).normalized();
    }

    @Test
    void aSmoothJointKeepsTheRidgesDirectionThroughThePoint() {
        // East 20, then a right angle south 20.
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0), new V3(20, 10, 20));
        assertTrue(dirIn(g, 1, 2).dot(dirOut(g, 2, 3)) < 0.1, "a corner turns at the point");
        g.put(g.node(2).withJoint(Node.Joint.SMOOTH));
        assertEquals(1, dirIn(g, 1, 2).dot(dirOut(g, 2, 3)), SAME_WAY, "smooth: one direction through the point");
        assertEquals(0, Generator.curve(g, g.node(1), g.node(2)).at(1).sub(g.node(2).at()).length(), EPS, "still ends on the point");
        assertEquals(0, Generator.curve(g, g.node(2), g.node(3)).at(0).sub(g.node(2).at()).length(), EPS, "still starts on it");
        Map<Graph.Link, List<Brush>> r = g.generate();
        assertTrue(r.get(new Graph.Link(1, 2)).size() > 1 && r.get(new Graph.Link(2, 3)).size() > 1, "the bent lines are in pieces");
        assertTrue(inAny(all(g), g.node(2).at().add(new V3(0, -IN, 0))), "no gap at the joint");
        // The ridge still passes the point, so it swings a little to the outside (north) just before it, to come in
        // heading between east and south; not far: for a right angle the cubic's peak (4/27) times the velocity's
        // change (0.77 of the link) is 0.11 of the link.
        double swing = 0;
        for (int i = 0; i <= 20; i++) swing = Math.min(swing, Generator.curve(g, g.node(1), g.node(2)).at(i / 20.0).z);
        assertTrue(swing < -EPS && swing > -SMOOTH_SWING * 20, "the swing before the point: " + swing);
    }

    private static final double SMOOTH_SWING = 0.12;

    @Test
    void aSmoothJointOnAStraightChainChangesNothing() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0), new V3(40, 10, 0));
        for (long id = 1; id <= 3; id++) g.put(g.node(id).withJoint(Node.Joint.SMOOTH));
        g.generate().values().forEach(r -> assertEquals(1, r.size(), "a straight smooth chain stays one piece a link"));
        Graph two = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 10));
        two.put(two.node(1).withJoint(Node.Joint.SMOOTH));
        assertEquals(1, two.generate().get(new Graph.Link(1, 2)).size(), "a chain's ends have nothing to join");
    }

    @Test
    void tensionTightensASpline() {
        // An arch: the middle link bulges out (south) past its chord.
        V3[] arch = {new V3(0, 10, 0), new V3(20, 10, 10), new V3(40, 10, 10), new V3(60, 10, 0)};
        Graph loose = chain(Node.Kind.SPLINE, arch), tight = chain(Node.Kind.SPLINE, arch);
        for (long id = 1; id <= 4; id++) tight.put(tight.node(id).withJoint(Node.Joint.CORNER.withTension(0.8)));
        V3 chordMid = arch[1].add(arch[2]).mul(0.5);
        double l = Generator.curve(loose, loose.node(2), loose.node(3)).at(0.5).sub(chordMid).length();
        double t = Generator.curve(tight, tight.node(2), tight.node(3)).at(0.5).sub(chordMid).length();
        assertTrue(l > EPS && t < l / 2, "tension pulls the curve toward its chord: " + l + " -> " + t);
        assertThrows(IllegalArgumentException.class, () -> Node.Joint.CORNER.withTension(1.5));
    }

    @Test
    void aBranchCarriesOnThroughTheStraightestOrTheChosenLink() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0), new V3(40, 10, 8));
        g.put(Node.at(4, new V3(25, 10, 25), Node.Kind.LINE));
        g.link(2, 4);
        g.put(g.node(2).withJoint(Node.Joint.SMOOTH));
        assertEquals(List.of(3L, 4L), Generator.throughOptions(g, 2));
        assertEquals(3, Generator.carriesOn(g, 2), "the straightest carries on");
        assertEquals(1, dirIn(g, 1, 2).dot(dirOut(g, 2, 3)), SAME_WAY, "smooth into the one carrying on");
        assertEquals(1, g.generate().get(new Graph.Link(2, 4)).size(), "the other starts a ramp of its own, straight");
        g.put(g.node(2).withJoint(Node.Joint.SMOOTH.withThrough(4)));
        assertEquals(4, Generator.carriesOn(g, 2), "the chosen one carries on");
        assertEquals(1, dirIn(g, 1, 2).dot(dirOut(g, 2, 4)), SAME_WAY, "smooth into the chosen one");
        assertEquals(1, g.generate().get(new Graph.Link(2, 3)).size(), "now the straight one starts its own");
        assertEquals(List.of(), Generator.throughOptions(g, 3), "an end has no options");
        assertEquals(Node.Joint.AUTO, Generator.carriesOn(g, 1));
    }

    @Test
    void aPointedCapPutsANoseOnAChainsEnd() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0));
        int flat = g.generate().get(new Graph.Link(1, 2)).size();
        V3 inNose = new V3(-2.5, 9.7, 0), inEndNose = new V3(22.5, 9.7, 0);
        assertFalse(inAny(all(g), inNose), "flat: nothing before the start");
        g.put(g.node(1).withJoint(Node.Joint.CORNER.withCap(Node.Joint.Cap.POINTED)));
        g.put(g.node(2).withJoint(Node.Joint.CORNER.withCap(Node.Joint.Cap.POINTED)));
        assertEquals(flat + 2, g.generate().get(new Graph.Link(1, 2)).size(), "one nose at each end");
        assertTrue(inAny(all(g), inNose) && inAny(all(g), inEndNose), "the noses reach out half their length");
        assertFalse(inAny(all(g), new V3(-5 - IN, 10, 0)), "a nose is as long as the ridge is high");
        // A middle point's cap does nothing: no chain ends there.
        Graph three = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0), new V3(40, 10, 0));
        three.put(three.node(2).withJoint(Node.Joint.CORNER.withCap(Node.Joint.Cap.POINTED)));
        assertEquals(1, three.generate().get(new Graph.Link(1, 2)).size());
    }

    @Test
    void jointsAreSavedInTheNewerFormatOnlyWhenThereAreAny() {
        Graph g = chain(Node.Kind.LINE, new V3(0, 10, 0), new V3(20, 10, 0), new V3(40, 10, 8));
        assertTrue(g.encode().startsWith("{\"format\": " + Graph.FORMAT + ","), "plain corners: the oldest format");
        assertFalse(g.encode().contains("joint"));
        Node.Joint j = new Node.Joint(true, 0.3, 3, Node.Joint.Cap.POINTED);
        g.put(g.node(2).withJoint(j));
        String saved = g.encode();
        assertTrue(saved.startsWith("{\"format\": " + Graph.FORMAT_JOINTS + ","), saved);
        Graph back = Graph.decode(saved);
        assertEquals(j, back.node(2).joint());
        assertEquals(Node.Joint.CORNER, back.node(1).joint(), "a point saved without a joint is a corner");
        assertThrows(IllegalArgumentException.class, () -> Graph.decode(saved.replace("\"smooth\": true", "\"smooth\": 1")));
    }

    @Test
    void aBendTighterThanTheRampIsWideDoesNotFoldOverItself() {
        // A hairpin: radius about 3 blocks, the ramp 12 wide, so the inside base corners would run backwards.
        Graph g = chain(Node.Kind.SPLINE, new V3(0, 10, 0), new V3(6, 10, 3), new V3(0, 10, 6));
        for (Node n : g.nodes()) g.put(n.withSize(12, 5));
        List<Brush> pieces = all(g);
        // No piece's middle lies inside another piece: folded pieces cross their neighbours (a rampbug at the source,
        // docs/physics.md section 15).
        int crossed = 0;
        StringBuilder which = new StringBuilder();
        for (Brush a : pieces) {
            V3 mid = V3.ZERO;
            for (V3 v : a.vertices()) mid = mid.add(v);
            mid = mid.mul(1.0 / a.vertices().size());
            for (Brush b : pieces) {
                if (b != a && b.contains(mid, -IN)) {
                    crossed++;
                    which.append("\n  ").append(a.vertices()).append(" inside ").append(b.vertices());
                }
            }
        }
        assertEquals(0, crossed, "pieces folded into each other on the inside of the bend:" + which);
    }
}
