package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** The brush budget (shapes recheck): every way the graph changes keeps a dimension within it. */
class BudgetTest {
    private static final Profile FINE_TUBE = Profile.RAMP.withType(Profile.Type.TUBE).withPanels(Profile.MAX_PANELS);
    private static final double TUBE_SIZE = 8;
    /** Copies of one layout this far apart (blocks) along z, so they never touch. */
    private static final double APART = 1000;
    /** The recheck's saved-graph case: a 32-block straight tube cut into 512 pieces, 29 copies. */
    private static final int SAVED_COPIES = 29, SAVED_PIECES = Node.MAX_SEGMENTS;
    private static final double SAVED_LENGTH = 32;

    private static Node tube(long id, V3 at) {
        return Node.at(id, at, Node.Kind.LINE).withSize(TUBE_SIZE, TUBE_SIZE).withProfile(FINE_TUBE).withJoint(Node.Joint.SMOOTH);
    }

    /** Makes ramps as Generators does: ids only (their count is what the budget counts). */
    private static long[] make(Graph g, Graph.Link l) {
        return new long[Generator.ramp(g, l).size()];
    }

    private static long total(Map<Graph.Link, long[]> made) {
        long t = 0;
        for (long[] ids : made.values()) t += ids.length;
        return t;
    }

    @Test
    void unlinkingABranchPastTheBudgetIsRefused() {
        // The recheck's case: A -> B -> C straight, B -> D off the side. The straight pair is joined, so each ramp is
        // short; unlinked from C, B's two left turn, and B -> D alone would be past a link's budget.
        Graph g = new Graph();
        g.put(tube(1, new V3(-10, 0, 0)));
        g.put(tube(2, new V3(0, 0, 0)));
        g.put(tube(3, new V3(10, 0, 0)));
        g.put(tube(4, new V3(0, 0, 48)));
        g.link(1, 2);
        g.link(2, 3);
        g.link(2, 4);
        Map<Graph.Link, long[]> made = new HashMap<>();
        Budget.build(g, made, new HashSet<>(g.links()), new HashSet<>(), l -> make(g, l));
        assertEquals(3, made.size(), "all three ramps made");
        Set<Graph.Link> redo = new HashSet<>(g.touching(2));
        redo.addAll(g.touching(3));
        g.unlink(2, 3);
        String why = Budget.refusal(g, made, redo);
        assertNotNull(why, "the unlink is refused");
        assertTrue(why.startsWith("Too fine"), why);
    }

    @Test
    void aChangeThatWouldPassTheDimensionsBudgetIsRefused() {
        // A dimension nearly full (one ramp's worth short): one more ramp of a few hundred is too much.
        Graph g = new Graph();
        g.put(tube(1, new V3(0, 0, 0)));
        g.put(tube(2, new V3(10, 0, 0)));
        g.link(1, 2);
        Map<Graph.Link, long[]> made = new HashMap<>();
        made.put(new Graph.Link(100, 101), new long[(int) (Generator.MAX_BRUSHES_PER_WORLD - 1)]);
        String why = Budget.refusal(g, made, Set.of(new Graph.Link(1, 2)));
        assertNotNull(why, "past the dimension's budget");
        assertTrue(why.startsWith("Too much here"), why);
        made.clear();
        assertNull(Budget.refusal(g, made, Set.of(new Graph.Link(1, 2))), "an empty dimension has room");
    }

    @Test
    void aSavePastTheBudgetKeepsItsGraphAndMakesOnlyWhatFits() {
        Graph g = new Graph();
        for (int k = 0; k < SAVED_COPIES; k++) {
            long a = 2L * k + 1, b = a + 1;
            g.put(tube(a, new V3(0, 0, k * APART)).withJoint(Node.Joint.CORNER));
            g.put(tube(b, new V3(SAVED_LENGTH, 0, k * APART)).withJoint(Node.Joint.CORNER));
            g.link(a, b);
            g.setSegment(new Graph.Link(a, b), new Graph.Segment(Node.Kind.LINE, 0, SAVED_PIECES));
        }
        String saved = g.encode();
        Map<Graph.Link, long[]> made = new HashMap<>();
        Set<Graph.Link> held = new HashSet<>();
        Budget.build(g, made, new HashSet<>(g.links()), held, l -> make(g, l));
        assertTrue(total(made) <= Generator.MAX_BRUSHES_PER_WORLD, "made " + total(made) + ", at most " + Generator.MAX_BRUSHES_PER_WORLD);
        assertFalse(held.isEmpty(), "some ramps held");
        assertEquals(g.links().size(), made.size() + held.size(), "every ramp made or held");
        assertEquals(saved, g.encode(), "the graph is kept as saved");
        assertNotNull(Budget.heldNote(held.size()), "and the player is told");
        assertNull(Budget.heldNote(0));

        // Some taken away: the held ones are made the next time ramps are made, still within the budget.
        int heldBefore = held.size();
        for (int k = 0; k < heldBefore; k++) {
            Graph.Link l = new Graph.Link(2L * k + 1, 2L * k + 2);
            made.remove(l);
            g.remove(l.from());
            g.remove(l.to());
        }
        Budget.build(g, made, Set.of(), held, l -> make(g, l));
        assertTrue(held.isEmpty(), "held ramps made once there's room: " + held.size() + " left");
        assertEquals(g.links().size(), made.size());
        assertTrue(total(made) <= Generator.MAX_BRUSHES_PER_WORLD);
    }

    /** The review's saved drawn links: a star squashed 12 x 1 and banked 90, and one 0.1 long turning 180 (folds). */
    private static Graph refusedShapes() {
        Profile star = Profile.RAMP.withWall(8).withSection(SectionTest.star16());
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(12, 1).withProfile(star));
        g.put(Node.at(2, new V3(0, 0, -24), Node.Kind.LINE).withSize(12, 1).withProfile(star).withBank(90));
        g.link(1, 2);
        g.put(Node.at(3, new V3(0, 0, APART), Node.Kind.LINE).withSize(12, 12).withProfile(star));
        g.put(Node.at(4, new V3(0, 0, APART - 0.1), Node.Kind.LINE).withSize(12, 12).withProfile(star).withBank(180));
        g.link(3, 4);
        g.put(tube(5, new V3(0, 0, 2 * APART)));
        g.put(tube(6, new V3(10, 0, 2 * APART)));
        g.link(5, 6);
        return Graph.decode(g.encode());
    }

    @Test
    void aSavedGraphsRefusedShapesAreHeldNotBuilt() {
        Graph g = refusedShapes();
        Graph.Link squashed = new Graph.Link(1, 2), folded = new Graph.Link(3, 4), fine = new Graph.Link(5, 6);
        assertEquals(Generator.SQUASH_REFUSAL, Generator.shapeRefusal(g, squashed));
        assertEquals(Generator.FOLD_REFUSAL, Generator.shapeRefusal(g, folded));
        String saved = g.encode();
        Map<Graph.Link, long[]> made = new HashMap<>();
        Set<Graph.Link> held = new HashSet<>();
        Budget.build(g, made, new HashSet<>(g.links()), held, l -> make(g, l));
        assertEquals(Set.of(squashed, folded), held, "both held, never made");
        assertEquals(Set.of(fine), made.keySet(), "the rest built");
        assertEquals(saved, g.encode(), "the graph is kept as saved");
        String note = Budget.heldNote(g, held);
        assertEquals("2 ramps not built for their shape, first the ramp from 1 to 2: " + Generator.SQUASH_REFUSAL
            + ". The points are kept; change them and it's built", note);

        // Made squarer: built the next time ramps are made; the fold's still held, and said alone.
        g.put(g.node(1).withSize(12, 12));
        g.put(g.node(2).withSize(12, 12));
        Budget.build(g, made, Set.of(squashed), held, l -> make(g, l));
        assertTrue(made.containsKey(squashed));
        assertEquals(Set.of(folded), held);
        assertEquals("1 ramp not built, the ramp from 3 to 4: " + Generator.FOLD_REFUSAL + ". The points are kept; change them and it's built",
            Budget.heldNote(g, held));
        held.clear();
        assertNull(Budget.heldNote(g, held));
    }

    @Test
    void anEditsOwnRampsGoBeforeHeldOnes() {
        // A held ramp and an edit's: the edit's goes first though it comes later in the graph.
        Graph g = new Graph();
        g.put(tube(1, new V3(0, 0, 0)));
        g.put(tube(2, new V3(10, 0, 0)));
        g.put(tube(3, new V3(0, 0, APART)));
        g.put(tube(4, new V3(10, 0, APART)));
        g.link(1, 2);
        g.link(3, 4);
        Graph.Link first = new Graph.Link(1, 2), edit = new Graph.Link(3, 4);
        long one = Generator.brushBound(g, edit);
        Map<Graph.Link, long[]> made = new HashMap<>();
        // Room for exactly one more ramp.
        made.put(new Graph.Link(100, 101), new long[(int) (Generator.MAX_BRUSHES_PER_WORLD - one)]);
        Set<Graph.Link> held = new HashSet<>(Set.of(first));
        Budget.build(g, made, Set.of(edit), held, l -> make(g, l));
        assertTrue(made.containsKey(edit), "the edit's ramp is made");
        assertEquals(Set.of(first), held, "the held one waits");
    }

    /** A drawn pipe's pieces for the drawn-section cases: cut fine, and turned most of the way round. */
    private static final int DRAWN_PIECES = 64;
    private static final double DRAWN_TURN = 170;

    private static Graph drawnPipe(Section s) {
        Profile p = Profile.RAMP.withSection(s);
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 0, 0), Node.Kind.LINE).withSize(TUBE_SIZE, TUBE_SIZE).withProfile(p));
        g.put(Node.at(2, new V3(0, -8, 64), Node.Kind.LINE).withSize(TUBE_SIZE, TUBE_SIZE).withProfile(p).withBank(DRAWN_TURN));
        g.link(1, 2);
        g.setSegment(new Graph.Link(1, 2), new Graph.Segment(Node.Kind.LINE, 0, DRAWN_PIECES));
        return g;
    }

    @Test
    void aDrawnSectionCountsItsCorners() {
        // 32 corners round a fine, turning pipe: past a link's budget. The same pipe drawn as a box has room.
        Graph fine = drawnPipe(Section.circle(Section.MAX_POINTS));
        String why = Budget.refusal(fine, new HashMap<>(), Set.of(new Graph.Link(1, 2)));
        assertNotNull(why, "32 corners on 64 pieces is too fine");
        assertTrue(why.startsWith("Too fine"), why);
        Graph box = drawnPipe(SectionTest.of(true, -0.5, -0.5, 0.5, -0.5, 0.5, 0.5, -0.5, 0.5));
        assertNull(Budget.refusal(box, new HashMap<>(), Set.of(new Graph.Link(1, 2))), "a box has room");
    }

    @Test
    void aDrawnPipeNeverMakesMoreThanItsBound() {
        // Notched sections (their corners cut, no wedge at a notch), at a joint and turning: the bound still holds.
        for (Section s : new Section[] {SectionTest.NOTCHED, Section.circle(Section.MAX_POINTS), SectionTest.DROP}) {
            Graph g = drawnPipe(s);
            g.put(Node.at(3, new V3(30, -12, 90), Node.Kind.LINE).withSize(TUBE_SIZE, TUBE_SIZE).withProfile(Profile.RAMP.withSection(s)));
            g.link(2, 3);
            for (Graph.Link l : g.links()) {
                int made = Generator.ramp(g, l).size();
                assertTrue(made > 0 && made <= Generator.brushBound(g, l), s + " " + l + ": " + made + " of " + Generator.brushBound(g, l));
            }
        }
    }
}
