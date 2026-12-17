package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What else is inside a saved map's play volume (plan I1): other brushes and zones reaching into its bounds grown by
 * 4 hulls are counted (the server adds the world's blocks); what's said about them; and isolatedSolids=refuse, which
 * stops ranking while any are there.
 */
class EligibilityTest {
    private static final int MAP = 7, OTHER = 9;
    private static final String COURSE = "surf_minecart~r0123456789ab";

    private static BrushSet brushes(double otherAt) {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, MAP, 0, 0, -1, -4, 100, 0, 4));
        b.add(Brush.box(2, OTHER, 0, otherAt, 0, -1, otherAt + 1, 1, 1));
        return b;
    }

    private static List<Zone> zones(double otherAt) {
        List<Zone> z = new ArrayList<>();
        z.add(new Zone(MAP, 0, 0, -2, 4, 3, 2, 0, 0, 0, 0, Zone.Kind.START, 0).withSaved(COURSE));
        z.add(new Zone(Tracks.BUILT, otherAt, 0, -1, otherAt + 1, 2, 1, 0, 0, 0, 0, Zone.Kind.TELEPORT, 0));
        return z;
    }

    private static Eligibility count(double otherAt, int blocks) {
        BrushSet b = brushes(otherAt);
        List<Zone> z = zones(otherAt);
        return CourseWorld.isolated(b.all(), z, MAP).foreign(b.all(), z, blocks);
    }

    @Test
    void whatReachesIntoTheVolumeIsCounted() {
        assertEquals(new Eligibility(14, 1, 1), count(50, 14), "a brush and a zone on the route, and the world's blocks");
        // Just past the bounds, within 4 hulls: still inside.
        assertEquals(new Eligibility(0, 1, 1), count(100 + CourseWorld.VOLUME_GROWTH / 2, 0));
        assertEquals(Eligibility.NONE, count(100 + CourseWorld.VOLUME_GROWTH + 1, 0), "out past the volume: nothing");
    }

    @Test
    void anOpenWorldCountsNothing() {
        BrushSet b = brushes(50);
        assertEquals(Eligibility.NONE, CourseWorld.open(b, Tracer.NO_BLOCKS, zones(50)).foreign(b.all(), zones(50), 14));
    }

    @Test
    void itSaysWhatsInside() {
        assertEquals("14 blocks, 1 other brush and 2 other zones inside are passable on its runs", new Eligibility(14, 1, 2).note());
        assertEquals("1 block inside is passable on its runs", new Eligibility(1, 0, 0).note());
        assertEquals("nothing else is inside it", Eligibility.NONE.note());
    }

    @Test
    void isolatedSolidsRefuseStopsRankingWhileAnythingIsInside() {
        List<String> problems = new ArrayList<>();
        Rules refuse = Rules.parse(Rules.ISOLATED_SOLIDS + "=" + Rules.SOLIDS_REFUSE, problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertTrue(refuse.refuseIsolatedSolids());
        assertTrue(Rules.parse(refuse.encode(), new ArrayList<>()).refuseIsolatedSolids(), "survives the trip to clients");
        assertFalse(Rules.FREE.refuseIsolatedSolids(), "pass by default");
        assertNull(new Eligibility(14, 0, 0).refusal(Rules.FREE), "passed through: still ranks");
        String why = new Eligibility(14, 0, 0).refusal(refuse);
        assertNotNull(why);
        assertTrue(why.contains("14 blocks") && why.contains("isolatedSolids=refuse"), why);
        assertNull(Eligibility.NONE.refusal(refuse), "nothing inside: ranks");
        Rules.parse(Rules.ISOLATED_SOLIDS + "=maybe", problems);
        assertEquals(1, problems.size(), "a bad value is a problem");
    }
}
