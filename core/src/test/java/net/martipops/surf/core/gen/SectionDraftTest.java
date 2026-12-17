package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The section screen's edits (SectionDraft): presets, snapping, mirrored moves, adds and removes, faces. */
class SectionDraftTest {
    private static final double EPS = 1e-9;
    /** The mockup's point: 12 wide, 9 high. */
    private static final double W = 12, H = 9;

    private static Section.Corner c(double x, double y) {
        return new Section.Corner(x, y);
    }

    private static void assertCorner(Section.Corner want, Section.Corner got) {
        assertEquals(want.x(), got.x(), EPS, "x of " + got);
        assertEquals(want.y(), got.y(), EPS, "y of " + got);
    }

    /** Every corner's mirror image is a corner too. */
    private static void assertSymmetric(Section s) {
        for (Section.Corner p : s.points()) {
            assertTrue(s.points().stream().anyMatch(q -> Math.abs(q.x() + p.x()) < EPS && Math.abs(q.y() - p.y()) < EPS), "no mirror of " + p + " in " + s);
        }
    }

    @Test
    void presetsAreTheStandaloneEditorsAndKeepTheRules() {
        assertEquals(Section.circle(Section.DEFAULT_CORNERS), SectionDraft.Preset.CIRCLE.section());
        Section box = SectionDraft.Preset.BOX.section(), drop = SectionDraft.Preset.DROP.section(), v = SectionDraft.Preset.V.section();
        assertTrue(box.closed());
        assertEquals(List.of(c(-0.5, -0.5), c(0.5, -0.5), c(0.5, 0.5), c(-0.5, 0.5)), box.points());
        assertEquals(List.of(c(-0.25, 0.5), c(-0.5, 0), c(0, -0.5), c(0.5, 0), c(0.25, 0.5)), drop.points());
        assertEquals(List.of(c(-0.5, 0.5), c(0, -0.5), c(0.5, 0.5)), v.points());
        assertTrue(!drop.closed() && !v.closed());
        for (SectionDraft.Preset p : SectionDraft.Preset.values()) assertNull(SectionDraft.sizeProblem(p.section(), W, H), p.label());
    }

    @Test
    void aVIsSurfedInsideAndABoxHasAFloorAndWalls() {
        List<SectionDraft.EdgeFace> v = SectionDraft.faces(SectionDraft.Preset.V.section(), W, H, 0);
        assertEquals(2, v.size());
        for (SectionDraft.EdgeFace f : v) {
            assertEquals(SectionDraft.Face.SURF, f.face());
            // 6 across, 9 down: the face is atan(9 / 6) from flat, the mockup's 56 degrees.
            assertEquals(Math.toDegrees(Math.atan2(9, 6)), f.degrees(), 1e-6);
        }
        List<SectionDraft.EdgeFace> box = SectionDraft.faces(SectionDraft.Preset.BOX.section(), W, H, 0);
        assertEquals(List.of(SectionDraft.Face.FLOOR, SectionDraft.Face.WALL, SectionDraft.Face.WALL, SectionDraft.Face.WALL),
            box.stream().map(SectionDraft.EdgeFace::face).toList(), "floor, right wall, ceiling, left wall");
        assertEquals(0, box.get(0).degrees(), 1e-9);
        assertEquals(180, box.get(2).degrees(), 1e-9);
        // Turned a quarter, the floor is a wall.
        assertEquals(SectionDraft.Face.WALL, SectionDraft.faces(SectionDraft.Preset.BOX.section(), W, H, 90).get(0).face());
        // The drop's two lower edges: floors at 12 x 9 (6 across, 4.5 down: 37 degrees, the mockup's).
        List<SectionDraft.EdgeFace> drop = SectionDraft.faces(SectionDraft.Preset.DROP.section(), W, H, 0);
        assertEquals(SectionDraft.Face.FLOOR, drop.get(1).face());
        assertEquals(Math.toDegrees(Math.atan2(4.5, 6)), drop.get(1).degrees(), 1e-6);
    }

    @Test
    void cornersSnapToTheStepInBlocksWithinReach() {
        // 0.123 of 12 blocks is 1.476: eighths make it 1.5, 0.125 of the width.
        Section.Corner s = SectionDraft.snapped(0.123, 0.9, W, H, SectionDraft.Snap.EIGHTHS);
        assertEquals(0.125, s.x(), EPS);
        assertEquals(Section.REACH, s.y(), EPS);
        assertEquals(1.0 / 12, SectionDraft.snapped(0.1, 0, W, H, SectionDraft.Snap.WHOLE).x(), EPS);
        assertEquals(0.123, SectionDraft.snapped(0.123, 0, W, H, SectionDraft.Snap.OFF).x(), EPS);
        assertEquals(-Section.REACH, SectionDraft.snapped(-3, 0, W, H, SectionDraft.Snap.OFF).x(), EPS);
        assertEquals(SectionDraft.Snap.SIXTEENTHS, SectionDraft.Snap.EIGHTHS.step(1));
        assertEquals(SectionDraft.Snap.WHOLE, SectionDraft.Snap.WHOLE.step(-1));
        assertEquals(SectionDraft.Snap.OFF, SectionDraft.Snap.OFF.step(1));
    }

    @Test
    void aMirroredMoveMovesBothSidesAndAPlainOneOnlyOne() {
        Section drop = SectionDraft.Preset.DROP.section();
        // The right corner (0.5, 0) in to (0.375, -0.125): its image, (-0.5, 0), goes to (-0.375, -0.125).
        Section both = SectionDraft.moved(drop, 3, c(0.375, -0.125), true);
        assertCorner(c(0.375, -0.125), both.points().get(3));
        assertCorner(c(-0.375, -0.125), both.points().get(1));
        assertSymmetric(both);
        Section one = SectionDraft.moved(drop, 3, c(0.375, -0.125), false);
        assertCorner(c(-0.5, 0), one.points().get(1));
        // A corner on the middle has no image: only it moves.
        Section bottom = SectionDraft.moved(drop, 2, c(0, -0.375), true);
        assertCorner(c(-0.5, 0), bottom.points().get(1));
        assertCorner(c(0, -0.375), bottom.points().get(2));
    }

    @Test
    void aMoveThatBreaksTheRulesIsRefusedWithTheReason() {
        // The box's bottom right corner dragged past the bottom left: the edge turns clockwise.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> SectionDraft.moved(SectionDraft.Preset.BOX.section(), 1, c(-0.5, -0.4), false));
        assertTrue(e.getMessage().startsWith("section edge "), e.getMessage());
        // A mirrored corner dragged onto the middle lands on its image: refused too.
        assertThrows(IllegalArgumentException.class, () -> SectionDraft.moved(SectionDraft.Preset.DROP.section(), 3, c(0, 0), true));
    }

    @Test
    void aMirroredAddPutsACornerOnEachSide() {
        // On the V's right edge (corner 1 to 2), and its image on the left edge.
        Section v = SectionDraft.added(SectionDraft.Preset.V.section(), 1, c(0.25, 0), true);
        assertEquals(List.of(c(-0.5, 0.5), c(-0.25, 0), c(0, -0.5), c(0.25, 0), c(0.5, 0.5)), v.points());
        // On the left edge (0): the image goes after the bottom.
        Section left = SectionDraft.added(SectionDraft.Preset.V.section(), 0, c(-0.25, 0), true);
        assertEquals(v.points(), left.points());
        // The box's floor is its own image: both corners go on it, in order.
        Section box = SectionDraft.added(SectionDraft.Preset.BOX.section(), 0, c(0.25, -0.5), true);
        assertEquals(List.of(c(-0.5, -0.5), c(-0.25, -0.5), c(0.25, -0.5), c(0.5, -0.5), c(0.5, 0.5), c(-0.5, 0.5)), box.points());
        // Closed, the last edge joins the first corner: an add there goes at the end. Unmirrored, one corner.
        Section closing = SectionDraft.added(SectionDraft.Preset.BOX.section(), 3, c(-0.5, 0), false);
        assertEquals(5, closing.points().size());
        assertCorner(c(-0.5, 0), closing.points().get(4));
        Section plain = SectionDraft.added(SectionDraft.Preset.V.section(), 1, c(0.25, 0), false);
        assertEquals(4, plain.points().size());
    }

    @Test
    void aMirroredRemoveTakesBothAndTooFewIsRefused() {
        Section drop = SectionDraft.removed(SectionDraft.Preset.DROP.section(), 1, true);
        assertEquals(List.of(c(-0.25, 0.5), c(0, -0.5), c(0.25, 0.5)), drop.points());
        assertEquals(4, SectionDraft.removed(SectionDraft.Preset.DROP.section(), 1, false).points().size());
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> SectionDraft.removed(SectionDraft.Preset.V.section(), 0, true));
        assertTrue(e.getMessage().startsWith("section: 2 to "), e.getMessage());
    }

    @Test
    void endsOpenAndCloseWithinTheRules() {
        Section open = SectionDraft.closed(SectionDraft.Preset.BOX.section(), false);
        assertTrue(!open.closed());
        assertEquals(3, open.edges());
        // A V closed is a triangle: its new top edge runs right to left, facing up and out.
        assertEquals(3, SectionDraft.closed(SectionDraft.Preset.V.section(), true).edges());
        // An open ring going 358 degrees round can't close: the closing edge would span 2, under the rule's 3.
        List<Section.Corner> pts = new java.util.ArrayList<>();
        int n = 12;
        double most = Math.toRadians(358);
        for (int i = 0; i < n; i++) pts.add(c(Section.REACH * Math.sin(most * i / (n - 1)), -Section.REACH * Math.cos(most * i / (n - 1))));
        Section nearly = new Section(pts, false);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SectionDraft.closed(nearly, true));
        assertTrue(e.getMessage().contains("spans under"), e.getMessage());
    }

    @Test
    void aSectionSquashedByItsSizeIsTold() {
        // A 32-corner circle squashed flat: its edges near the sides span almost nothing round the centre.
        Section fine = Section.circle(Section.MAX_POINTS);
        assertNull(SectionDraft.sizeProblem(fine, W, H));
        assertEquals(Generator.SQUASH_REFUSAL, SectionDraft.sizeProblem(fine, Node.MAX_SIZE, Node.MIN_SIZE));
    }
}
