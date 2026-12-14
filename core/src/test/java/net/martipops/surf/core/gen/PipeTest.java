package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** Tubes, half-pipes and quarter-pipes (Profile, docs/shapes-plan.md). */
class PipeTest {
    private static final double ON = 1e-6;
    /** Along a straight link from x 0 to LEN at height Y: the axis's right is +z (Generator.section's right). */
    private static final double LEN = 20, Y = 20, MID = LEN / 2;
    private static final double W = 8, H = 6, WALL = 1;

    private static Graph straight(Profile p) {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, Y, 0), Node.Kind.LINE).withSize(W, H).withProfile(p));
        g.put(Node.at(2, new V3(LEN, Y, 0), Node.Kind.LINE).withSize(W, H).withProfile(p));
        g.link(1, 2);
        return g;
    }

    private static Profile tube() {
        return Profile.RAMP.withType(Profile.Type.TUBE);
    }

    private static List<Brush> all(Graph g) {
        return g.generate().values().stream().flatMap(List::stream).toList();
    }

    private static boolean solid(List<Brush> bs, V3 p) {
        for (Brush b : bs) if (b.contains(p, ON)) return true;
        return false;
    }

    /** A point across (z) and up (y) from the middle of the axis. */
    private static V3 at(double across, double up) {
        return new V3(MID, Y + up, across);
    }

    @Test
    void aClosedTubeIsOnePanelPerRingStepWithTheInsideClear() {
        List<Brush> r = all(straight(tube()));
        int panels = Profile.DEFAULT_PANELS;
        assertEquals(2 * panels + panels, r.size(), "one piece long: two prisms a panel, a wedge at every ring corner");
        for (Brush b : r) assertEquals(6, b.vertices().size(), "prisms and wedges have 6 corners");
        assertFalse(solid(r, at(0, 0)), "the axis is open");
        assertFalse(solid(r, at(W / 2 - 0.3, 0)), "just inside the right wall is open");
        assertFalse(solid(r, at(0, -H / 2 + 0.3)), "just above the floor is open");
        assertTrue(solid(r, at(W / 2 + WALL / 2, 0)), "the right wall");
        assertTrue(solid(r, at(-W / 2 - WALL / 2, 0)), "the left wall");
        assertTrue(solid(r, at(0, -H / 2 - WALL / 2)), "the floor");
        assertTrue(solid(r, at(0, H / 2 + WALL / 2)), "the roof");
        assertFalse(solid(r, at(0, -H / 2 - WALL - 0.1)), "the wall is only as thick as set");
    }

    @Test
    void aSlotOpensTheBottomAndBankTurnsIt() {
        Graph g = straight(tube().withSlot(60));
        List<Brush> r = all(g);
        assertFalse(solid(r, at(0, -H / 2 - WALL / 2)), "no floor under a slot");
        assertTrue(solid(r, at(0, H / 2 + WALL / 2)), "the roof is still there");
        assertTrue(solid(r, at(W / 2 + WALL / 2, 0)), "and the sides");
        g.put(g.node(1).withBank(180));
        g.put(g.node(2).withBank(180));
        r = all(g);
        assertTrue(solid(r, at(0, -H / 2 - WALL / 2)), "turned round: a floor");
        assertFalse(solid(r, at(0, H / 2 + WALL / 2)), "and the slot on top");
    }

    @Test
    void aHalfPipeIsTheLowerHalfWidthRimToRimHeightDeep() {
        List<Brush> r = all(straight(Profile.RAMP.withType(Profile.Type.HALF_PIPE)));
        int half = Profile.DEFAULT_PANELS / 2;
        assertEquals(2 * half + half - 1, r.size(), "half the ring's panels, wedges between them");
        assertTrue(solid(r, at(0, -H - WALL / 2)), "the bottom is height below the node");
        assertTrue(solid(r, at(W / 2 + WALL / 2, -0.2)), "the right rim at the node's height");
        assertTrue(solid(r, at(-W / 2 - WALL / 2, -0.2)), "the left rim");
        assertFalse(solid(r, at(0, 0.5)), "nothing above the rim line");
        assertFalse(solid(r, at(0, -H + 0.3)), "the inside is open");
    }

    @Test
    void aQuarterPipeIsOneSideAndFlipSwapsIt() {
        Graph g = straight(Profile.RAMP.withType(Profile.Type.QUARTER_PIPE));
        List<Brush> r = all(g);
        int quarter = Profile.DEFAULT_PANELS / 4;
        assertEquals(2 * quarter + quarter - 1, r.size(), "a quarter of the ring's panels, wedges between them");
        assertTrue(solid(r, at(0.2, -H - WALL / 2)), "the floor under the node");
        assertTrue(solid(r, at(W + WALL / 2, -0.2)), "the lip, width out to the right");
        assertFalse(solid(r, at(-W - WALL / 2, -0.2)), "nothing on the left");
        g.put(g.node(1).flipped());
        g.put(g.node(2).flipped());
        r = all(g);
        assertEquals(Node.Sides.LEFT, g.node(1).sides(), "flip puts it on the left");
        assertTrue(solid(r, at(-W - WALL / 2, -0.2)), "flipped: the lip on the left");
        assertFalse(solid(r, at(W + WALL / 2, -0.2)), "and nothing on the right");
    }

    @Test
    void panelsAlongACurveShareTheirCornersExactly() {
        Graph g = new Graph();
        V3[] at = {new V3(0, Y, 0), new V3(20, Y + 4, 10), new V3(40, Y, 0), new V3(60, Y - 4, -10)};
        for (int i = 0; i < at.length; i++) {
            g.put(Node.at(i + 1, at[i], Node.Kind.SPLINE).withSize(W, H).withJoint(Node.Joint.SMOOTH).withProfile(tube()));
        }
        for (int i = 1; i < at.length; i++) g.link(i, i + 1);
        List<Brush> r = all(g);
        assertTrue(r.size() > 3 * Profile.DEFAULT_PANELS, "a spline tube is many pieces long: " + r.size());
        // Every brush is a prism (an inside triangle pushed out) or a wedge between two (its 6 corners all theirs):
        // 6 corners each, no extra ones (slivers), and at least the 3 inside ones the same point in another brush.
        // Hull corners are worked out again from each brush's planes, so "the same" allows the last bits.
        Map<List<Long>, List<Integer>> cells = new HashMap<>();
        for (int i = 0; i < r.size(); i++) {
            assertEquals(6, r.get(i).vertices().size(), "brush " + i + " has extra corners: " + r.get(i).vertices());
            for (V3 v : r.get(i).vertices()) cells.computeIfAbsent(cell(v), x -> new ArrayList<>()).add(i);
        }
        StringBuilder bad = new StringBuilder();
        int count = 0;
        for (int i = 0; i < r.size(); i++) {
            int shared = 0;
            for (V3 v : r.get(i).vertices()) if (sharedWithAnother(r, cells, i, v)) shared++;
            if (shared < 3) {
                count++;
                if (bad.length() < 1500) bad.append(r.get(i).vertices()).append("; ");
            }
        }
        assertEquals(0, count, count + " of " + r.size() + " brushes don't share an inside triangle: " + bad);
    }

    /** How near two corners must be to count as one (blocks): far finer than a sliver anything could catch on. */
    private static final double CORNER_GRID = 1e-5;

    private static List<Long> cell(V3 v) {
        return List.of((long) Math.floor(v.x / CORNER_GRID), (long) Math.floor(v.y / CORNER_GRID), (long) Math.floor(v.z / CORNER_GRID));
    }

    private static boolean sharedWithAnother(List<Brush> r, Map<List<Long>, List<Integer>> cells, int self, V3 v) {
        List<Long> c = cell(v);
        for (long dx = -1; dx <= 1; dx++) {
            for (long dy = -1; dy <= 1; dy++) {
                for (long dz = -1; dz <= 1; dz++) {
                    for (int o : cells.getOrDefault(List.of(c.get(0) + dx, c.get(1) + dy, c.get(2) + dz), List.of())) {
                        if (o == self) continue;
                        for (V3 w : r.get(o).vertices()) if (w.sub(v).length() < CORNER_GRID) return true;
                    }
                }
            }
        }
        return false;
    }

    @Test
    void itSavesAndOldFilesLoadAsRamps() {
        Graph g = straight(tube().withSlot(45).withWall(2).withPanels(32));
        String json = g.encode();
        assertTrue(json.startsWith("{\"format\": " + Graph.FORMAT_PROFILES), json);
        assertEquals(g.node(1).profile(), Graph.decode(json).node(1).profile());
        Graph plain = straight(Profile.RAMP);
        assertFalse(plain.encode().contains("profile"), "a ramp saves as before");
        assertEquals(Profile.RAMP, Graph.decode(plain.encode()).node(1).profile());
    }

    // --- the shapes review (docs/shapes-plan.md): twist, joints, profile changes, cost, budget ---

    /** An 8 x 8 pipe from x 0 to 10 at y 0, its bank going from one value to the other. */
    private static Graph twisted(Profile p, double from, double to) {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p).withBank(from));
        g.put(Node.at(2, new V3(10, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p).withBank(to));
        g.link(1, 2);
        return g;
    }

    /** How far round the axis the bore must be open: well inside an 8 x 8 ring's 4 (its panels' chords at 3.97). */
    private static final double BORE = 3.5;

    /** Nothing solid within BORE of the axis from a to b (the axis's ring plane is across x), sampled finely. */
    private static void boreOpen(List<Brush> r, V3 from, V3 to, String what) {
        int steps = 200, round = 16;
        for (int i = 0; i <= steps; i++) {
            V3 c = from.add(to.sub(from).mul(i / (double) steps));
            assertFalse(solid(r, c), what + ": the axis at " + c + " is open");
            for (int k = 0; k < round; k++) {
                double a = 2 * Math.PI * k / round;
                V3 p = c.add(new V3(0, BORE * Math.cos(a), BORE * Math.sin(a)));
                assertFalse(solid(r, p), what + ": open " + BORE + " from the axis at " + p);
            }
        }
    }

    @Test
    void aBankChangeTurnsThePipeWithoutCuttingAcrossTheBore() {
        // The review's case: a closed 8 x 8 tube, bank 0 to 180, one piece by its own count.
        Graph g = twisted(tube(), 0, 180);
        List<Brush> r = all(g);
        boreOpen(r, new V3(0, 0, 0), new V3(10, 0, 0), "0 to 180");
        assertEquals(Profile.DEFAULT_PANELS, Generator.pipePieces(Profile.DEFAULT_PANELS, g.node(1), g.node(2), 1),
            "180 degrees at half a 15-degree panel a piece");
        // Round past 180: -170 to 170 is 20 degrees the short way (on down past -180), not 340 back up.
        Graph wrap = twisted(tube(), -170, 170);
        assertEquals(-20, Generator.turn(wrap.node(1), wrap.node(2)), 1e-9);
        assertEquals(3, Generator.pipePieces(Profile.DEFAULT_PANELS, wrap.node(1), wrap.node(2), 1), "20 degrees: three pieces of at most 7.5");
        boreOpen(all(wrap), new V3(0, 0, 0), new V3(10, 0, 0), "-170 to 170");
        // An explicit piece count is raised too.
        g.setSegment(new Graph.Link(1, 2), new Graph.Segment(Node.Kind.LINE, 0, 2));
        boreOpen(all(g), new V3(0, 0, 0), new V3(10, 0, 0), "two pieces asked for");
        // A quarter-pipe turned 90 and a half-pipe turned 180 along the link.
        boreOpen(all(twisted(Profile.RAMP.withType(Profile.Type.QUARTER_PIPE), 0, 90)), new V3(0, 0, 0), new V3(10, 0, 0), "quarter-pipe 0 to 90");
        boreOpen(all(twisted(Profile.RAMP.withType(Profile.Type.HALF_PIPE), -90, 90)), new V3(0, 0, 0), new V3(10, 0, 0), "half-pipe -90 to 90");
    }

    /** Two 8 x 8 links meeting at (10, 5, 0) between (0, 0, 0) and (20, 0, 0); node 2's profile may differ. */
    private static Graph pitched(Profile first, Profile second) {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(first));
        g.put(Node.at(2, new V3(10, 5, 0), Node.Kind.LINE).withSize(8, 8).withProfile(second));
        g.put(Node.at(3, new V3(20, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(second));
        g.link(1, 2);
        g.link(2, 3);
        return g;
    }

    /** The wall all round the joint's ring (in the plane x = 10, round (10, 5, 0)) between these radii is solid. */
    private static void jointWallSolid(List<Brush> r, double from, double to, String what) {
        for (int k = 0; k < 72; k++) {
            double a = 2 * Math.PI * k / 72;
            for (double rho = from; rho <= to + 1e-9; rho += (to - from) / 4) {
                V3 p = new V3(10, 5 + rho * Math.cos(a), rho * Math.sin(a));
                assertTrue(solid(r, p), what + ": the wall at the joint, " + p);
            }
        }
    }

    @Test
    void matchingTubesJoinWithNoNotchInTheOutsideWall() {
        List<Brush> r = all(pitched(tube(), tube()));
        // The review's point: right above the joint, in the roof.
        assertTrue(solid(r, new V3(10, 9.2, 0)), "the roof over the joint");
        jointWallSolid(r, 4.15, 4.85, "matching tubes");
        boreOpen(r, new V3(0, 0, 0), new V3(10, 5, 0), "first link");
        boreOpen(r, new V3(10, 5, 0), new V3(20, 0, 0), "second link");
    }

    @Test
    void aJointBetweenDifferentProfilesKeepsTheBoreOpenAndTheWallWhole() {
        // Each link takes its first node's profile: here the second link's wall, panels or slot differ.
        Map<String, Profile> second = Map.of("a thicker wall", tube().withWall(2), "twice the panels", tube().withPanels(Profile.MAX_PANELS),
            "fewer panels", tube().withPanels(Profile.MIN_PANELS));
        for (var e : second.entrySet()) {
            Graph g = pitched(tube(), e.getValue());
            // The ring is the run's: the second link ends and starts on the first's (no lip at the joint).
            assertEquals(1, Generator.ringNode(g, new Graph.Link(2, 3)).id(), e.getKey() + ": the second link takes the run's ring");
            List<Brush> r = all(g);
            jointWallSolid(r, 4.15, 4.85, e.getKey());
            boreOpen(r, new V3(0, 0, 0), new V3(10, 5, 0), e.getKey() + ", first link");
            boreOpen(r, new V3(10, 5, 0), new V3(20, 0, 0), e.getKey() + ", second link");
        }
        // A slot opening on the second link: the bore stays open (its bottom is open past the joint, as asked).
        List<Brush> slotted = all(pitched(tube(), tube().withSlot(60)));
        boreOpen(slotted, new V3(0, 0, 0), new V3(10, 5, 0), "slot after, first link");
        boreOpen(slotted, new V3(10, 5, 0), new V3(20, 0, 0), "slot after, second link");
    }

    @Test
    void cuttingAPipeFinerCostsTheSame() {
        // The review's case: a straight 32-block 8 x 8 smooth-stone tube, wall 1, 48 panels, 1 piece or 32.
        Profile p = tube().withPanels(Profile.MAX_PANELS);
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p).withTexture(STONE));
        g.put(Node.at(2, new V3(32, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p).withTexture(STONE));
        g.link(1, 2);
        Map<String, Integer> one = RampCost.items(RampCost.areas(g));
        g.setSegment(new Graph.Link(1, 2), new Graph.Segment(Node.Kind.LINE, 0, 32));
        Map<String, Integer> fine = RampCost.items(RampCost.areas(g));
        assertEquals(one, fine, "the same tube cut 32 times");
        // The inside (32 x 25.1 round), the outside (32 x 31.4 round) and the two end rims (about 28 each): about
        // 1,860 square blocks, 466 stones; the review's 2,081 counted the faces where pieces meet too.
        int stones = one.values().iterator().next();
        assertTrue(stones > 420 && stones < 520, "priced by its outside, inside and ends: " + stones);
    }

    private static final String STONE = "minecraft:block/smooth_stone";

    @Test
    void aLinkNeverMakesMoreThanTheBudgetAndTheBoundCoversWhatIsMade() {
        // The review's case: 32 long, 48 panels, 512 pieces: past the budget, so the host refuses it (brushBound);
        // made anyway (a graph saved before), it's cut down to the budget.
        Profile p = tube().withPanels(Profile.MAX_PANELS);
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p));
        g.put(Node.at(2, new V3(32, 0, 0), Node.Kind.LINE).withSize(8, 8).withProfile(p));
        g.link(1, 2);
        Graph.Link l = new Graph.Link(1, 2);
        g.setSegment(l, new Graph.Segment(Node.Kind.LINE, 0, Node.MAX_SEGMENTS));
        assertTrue(Generator.brushBound(g, l) > Generator.MAX_BRUSHES_PER_LINK, "the host can tell before making it");
        assertTrue(Generator.ramp(g, l).size() <= Generator.MAX_BRUSHES_PER_LINK, "never more than the budget");
        // The bound is never below what's made: straight, twisted, bent at a joint, and a ramp.
        List<Graph> cases = List.of(straight(tube()), twisted(tube(), 0, 180), pitched(tube(), tube().withPanels(Profile.MAX_PANELS)),
            straight(Profile.RAMP));
        for (Graph c : cases) {
            for (Graph.Link k : c.links()) {
                int made = Generator.ramp(c, k).size();
                assertTrue(Generator.brushBound(c, k) >= made, "bound " + Generator.brushBound(c, k) + " >= " + made);
            }
        }
    }

    @Test
    void scalingScalesTheWallAndARampStopsBankAtItsLimit() {
        Node n = Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withProfile(tube().withWall(2));
        assertEquals(4, n.scaled(2).profile().wall(), 1e-9, "the wall scales with the size");
        assertEquals(Profile.MAX_WALL, n.scaled(100).profile().wall(), 1e-9, "and stops at its limit");
        Node turned = n.withBank(120);
        assertEquals(Node.MAX_BANK, turned.withProfile(Profile.RAMP).bank(), 1e-9, "back to a ramp: bank stops at 45");
        assertThrows(IllegalArgumentException.class, () -> Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withBank(120));
        assertThrows(IllegalArgumentException.class, () -> tube().withPanels(Profile.MAX_PANELS + 1));
        assertEquals(Profile.Type.TUBE, Profile.RAMP.nextType().type(), "the quick menu's cycle");
        Profile drawn = Profile.RAMP.withType(Profile.Type.QUARTER_PIPE).nextType();
        assertEquals(Profile.Type.DRAWN, drawn.type(), "then drawn");
        assertEquals(Section.circle(Section.DEFAULT_CORNERS), drawn.section(), "starting as a circle");
        assertEquals(Profile.Type.RAMP, drawn.nextType().type(), "and round to a ramp");
        assertEquals(null, drawn.nextType().section(), "the drawing dropped with the profile");
    }
}
