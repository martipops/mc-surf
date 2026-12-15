package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A built course's revision names its layout (scenario review, 2026-12-14: rebuilt routes inherited old boards). */
class CourseRevisionTest {
    private static List<Brush> ramp(double length) {
        return List.of(Shapes.surfRamp(0, 60, -6, length, 68, 6, true, 0x8FB8E8), Brush.box(7, 0, 0x808080, -4, 58, -4, 0, 60, 4));
    }

    private static List<Zone> zones(double finishX) {
        return List.of(new Zone(0, -2, 60, -6, 2, 72, 6, 0, 62, 2.5, -90, Zone.Kind.START, 0),
            new Zone(0, finishX, 60, -6, finishX + 2, 72, 6, 0, 62, 2.5, -90, Zone.Kind.END, 0));
    }

    /** The rebuilt course of scenario 26: the finish moved on, the ramp longer. Each change alone is a new layout. */
    @Test
    void aRebuiltCourseIsANewRevision() {
        String short_ = CourseRevision.of(ramp(20), zones(18));
        assertEquals(CourseRevision.DIGITS, short_.length());
        assertNotEquals(short_, CourseRevision.of(ramp(40), zones(38)));
        assertNotEquals(short_, CourseRevision.of(ramp(20), zones(19)), "the finish alone moved");
        assertNotEquals(short_, CourseRevision.of(ramp(21), zones(18)), "the ramp alone grew");
        List<Zone> bonus = new ArrayList<>(zones(18));
        bonus.add(zones(18).get(0).withTrack(1));
        assertNotEquals(short_, CourseRevision.of(ramp(20), bonus), "a bonus start, otherwise the same as the main one");
        List<Brush> twice = new ArrayList<>(ramp(20));
        twice.add(ramp(20).get(0));
        assertNotEquals(short_, CourseRevision.of(twice, zones(18)), "a brush twice isn't the brush once");
        assertEquals(short_, CourseRevision.of(ramp(20), zones(18)), "and the old layout built again is the old revision");
    }

    /** What a restart changes (ids, order) and what no run meets (colour, group) leave the revision alone. */
    @Test
    void idsOrderColourAndGroupDontCount() throws IOException {
        String r = CourseRevision.of(ramp(20), zones(18));
        List<Brush> other = new ArrayList<>();
        for (Brush b : ramp(20)) other.add(0, b.withId(b.id + 1000, -1));
        assertEquals(r, CourseRevision.of(other, List.of(zones(18).get(1), zones(18).get(0))));
        assertEquals(r, CourseRevision.of(List.of(Shapes.surfRamp(0, 60, -6, 20, 68, 6, true, 0xFF0000), Brush.box(7, 0, 0x00FF00, -4, 58, -4, 0, 60, 4)),
            zones(18)));
        // Saved and read back, as a restart does.
        assertEquals(r, CourseRevision.of(BrushSet.decode(BrushSet.encode(ramp(20))), Zone.decode(Zone.encode(zones(18)))));
    }

    private static final double[] FULL = {0, 0, 0, 1, 1, 1}, SLAB = {0, 0, 0, 1, 0.5, 1}, NONE = {};

    /**
     * Review recheck (2026-12-14): a world block placed on a built route changed the route but not its revision. The
     * blocks near it are in the revision now, as the xor of each changed block's cell, so the change and its undo
     * cancel; a block with no collision (a flower) is the same as air.
     */
    @Test
    void worldBlocksNearTheCourseCount() {
        String r = CourseRevision.of(ramp(20), zones(18));
        long pos = 0x123456789L, other = 0x123456788L;
        long placed = CourseRevision.cell(pos, NONE) ^ CourseRevision.cell(pos, FULL);
        assertEquals(r, CourseRevision.of(ramp(20), zones(18), 0), "no block changed is the course alone");
        assertNotEquals(r, CourseRevision.of(ramp(20), zones(18), placed), "a stone placed on the route");
        long slabbed = placed ^ CourseRevision.cell(pos, FULL) ^ CourseRevision.cell(pos, SLAB);
        assertNotEquals(CourseRevision.of(ramp(20), zones(18), placed), CourseRevision.of(ramp(20), zones(18), slabbed), "then made a slab");
        assertNotEquals(placed, CourseRevision.cell(other, NONE) ^ CourseRevision.cell(other, FULL), "the same stone next to it");
        long undone = slabbed ^ CourseRevision.cell(pos, SLAB) ^ CourseRevision.cell(pos, NONE);
        assertEquals(r, CourseRevision.of(ramp(20), zones(18), undone), "and broken again");
        assertEquals(0, CourseRevision.cell(pos, NONE));
    }
}
