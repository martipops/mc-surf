package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A saved map's run collides only with its placement and fires only its zones (plan I1): a landing built beside it
 * (group 0), another map's brushes, the game's blocks and foreign zones are nothing to it.
 */
class CourseWorldTest {
    private static final double S = MovementTest.S;
    private static final int MAP = 7, OTHER = 3;
    private static final String COURSE = "surf_iso~r0123456789ab";
    private static final V3 HULL_MIN = new V3(-16, 0, -16), HULL_MAX = new V3(16, 72, 16);
    /** The game's blocks: one solid block under x 10..11. */
    private static final Tracer.BlockBoxes A_BLOCK = (x0, y0, z0, x1, y1, z1, sink) -> {
        if (x1 >= 10 && x0 <= 11 && y0 <= 0 && y1 >= -1) sink.box(10, -1, -1, 11, 0, 1);
    };

    private static BrushSet world() {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, MAP, 0, -5, -1, -5, 5, 0, 5)); // the map's floor, x -5..5
        b.add(Brush.box(2, Tracks.BUILT, 0, 20, -1, -5, 25, 0, 5)); // a landing built beside it, x 20..25
        b.add(Brush.box(3, OTHER, 0, 30, -1, -5, 35, 0, 5)); // another map's, x 30..35
        return b;
    }

    private static List<Zone> zones() {
        Zone start = new Zone(MAP, -1, 0, -1, 1, 2, 1, 0, 0, 0, 0, Zone.Kind.START, 0).withSaved(COURSE);
        Zone end = new Zone(MAP, 3, 0, -1, 4, 2, 1, 0, 0, 0, 0, Zone.Kind.END, 0).withSaved(COURSE);
        Zone foreign = new Zone(Tracks.BUILT, 2, 0, -1, 3, 2, 1, 22, 1, 0, 0, Zone.Kind.TELEPORT, 0);
        return List.of(start, end, foreign);
    }

    /** Whether a hull dropped onto x (blocks) lands on something. */
    private static boolean landsAt(CourseWorld w, double x) {
        return w.tracer(S).trace(new V3(x / S, 40, 0), new V3(x / S, -40, 0), HULL_MIN, HULL_MAX).hit();
    }

    @Test
    void theOpenWorldHasEverything() {
        CourseWorld open = CourseWorld.open(world(), A_BLOCK, zones());
        assertFalse(open.isIsolated());
        for (double x : new double[] {0, 10.5, 22, 32}) assertTrue(landsAt(open, x), "open lands at " + x);
    }

    @Test
    void anIsolatedRunHasOnlyItsMap() {
        CourseWorld iso = CourseWorld.isolated(world().all(), zones(), MAP);
        assertTrue(iso.isIsolated());
        assertTrue(landsAt(iso, 0), "its own floor");
        assertFalse(landsAt(iso, 10.5), "the game's block isn't there");
        assertFalse(landsAt(iso, 22), "the landing built beside it isn't there");
        assertFalse(landsAt(iso, 32), "another map isn't there");
        assertEquals(2, iso.zones.size(), "its own zones only: the foreign teleport doesn't fire");
        assertTrue(iso.zones.stream().allMatch(z -> z.group() == MAP));
    }

    @Test
    void aSavedMapsTrackIsIsolatedToItsGroup() {
        assertEquals(MAP, CourseWorld.isolatedGroup(zones(), Zone.MAIN));
        // A built course's track, or none, stays open.
        List<Zone> built = List.of(new Zone(Tracks.BUILT, 0, 0, 0, 1, 1, 1, 0, 0, 0, 0, Zone.Kind.START, 0),
            new Zone(Tracks.BUILT, 5, 0, 0, 6, 1, 1, 0, 0, 0, 0, Zone.Kind.END, 0));
        assertEquals(CourseWorld.OPEN, CourseWorld.isolatedGroup(built, Zone.MAIN));
        assertEquals(CourseWorld.OPEN, CourseWorld.isolatedGroup(zones(), 1));
    }

    @Test
    void theCacheIsMadeAgainOnlyWhenSomethingChanges() {
        CourseWorld.Cache cache = new CourseWorld.Cache();
        BrushSet all = world();
        List<Zone> zs = zones();
        CourseWorld a = cache.isolated(all, zs, MAP);
        assertSame(a, cache.isolated(all, zs, MAP));
        all.add(Brush.box(4, MAP, 0, 5, -1, -5, 8, 0, 5));
        CourseWorld b = cache.isolated(all, zs, MAP);
        assertNotSame(a, b, "a brush added: made again");
        assertTrue(landsAt(b, 6.5));
        // Zones are compared by content (the server's list changes in place): an equal copy is the same world.
        java.util.List<Zone> copy = new java.util.ArrayList<>(zs);
        assertSame(b, cache.isolated(all, copy, MAP), "the same zones in another list: kept");
        copy.remove(copy.size() - 1);
        assertNotSame(b, cache.isolated(all, copy, MAP), "a zone gone, in place: made again");
    }
}
