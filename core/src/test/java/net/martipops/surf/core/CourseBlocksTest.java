package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Scenario review recheck 2 (2026-12-14): which world blocks a built course is made of, and when they can't be vouched for. */
class CourseBlocksTest {
    private static double[] box(double x, double y, double z) {
        return new double[] {x, y, z, x + 5, y + 4, z + 5};
    }

    private static final double[] HERE = box(0, 64, 0), FAR = box(1000, 64, 0), NEAR_FAR = box(1040, 64, 0);

    /** Two builds 1000 blocks apart: each one's neighbourhood is the course's, the gap between them isn't. */
    @Test
    void distantBuildsCoverTheirOwnNeighbourhoodsOnly() {
        CourseBlocks b = new CourseBlocks();
        b.cover(CourseBlocks.cover(List.of(HERE, FAR)));
        assertTrue(b.covers(2, 64, 2));
        assertTrue(b.covers(-CourseBlocks.MARGIN, 64 + 4 + CourseBlocks.MARGIN, 2), "the margin round it");
        assertTrue(b.covers(1002, 64, 2));
        assertFalse(b.covers(500, 64, 2), "the midpoint, hundreds of blocks from both");
        assertFalse(b.covers(2, 64 + 4 + 3 * CourseBlocks.MARGIN, 2), "far above");
        assertFalse(b.covers(2, 64, 100));
    }

    private static final long STONE = CourseRevision.cell(1, new double[] {0, 0, 0, 1, 1, 1});

    /** Rebuilt over sections watched throughout, the old layout's blocks are vouched for: the same value, its board back. */
    @Test
    void aLayoutBuiltAgainOverWatchedSectionsIsTheSame() {
        CourseBlocks b = new CourseBlocks();
        Set<Long> small = CourseBlocks.cover(List.of(HERE)), big = new HashSet<>(small);
        big.addAll(CourseBlocks.cover(List.of(NEAR_FAR)));
        assertFalse(b.cover(small));
        long before = b.value();
        assertFalse(b.cover(big), "grown: new sections, never left");
        assertFalse(b.cover(small), "and back: the extension's sections are left, the rest watched throughout");
        assertEquals(before, b.value());
        b.changed(STONE);
        assertNotEquals(before, b.value(), "a stone placed by the route");
        b.changed(STONE);
        assertEquals(before, b.value(), "and broken again");
    }

    /**
     * The review's case: the course removed (its sections no course's), a block changed there, the course built again.
     * Its old board mustn't come back: a new epoch.
     */
    @Test
    void sectionsChangedWhileLeftStartANewEpochWhenBack() {
        CourseBlocks b = new CourseBlocks();
        Set<Long> course = CourseBlocks.cover(List.of(HERE));
        b.cover(course);
        long before = b.value();
        assertFalse(b.cover(Set.of()), "removed: its sections are left");
        assertTrue(b.watchesLeft(2, 64, 2));
        b.changedWhileLeft(2, 64, 2);
        assertTrue(b.cover(course), "built again over the changed section");
        assertNotEquals(before, b.value());
        assertEquals(1, b.epoch());
        assertFalse(b.watchesLeft(2, 64, 2), "covered again: watched as the course's");
        assertFalse(b.cover(course), "nothing new: the same epoch");
    }

    /**
     * A zone removed and put back (the self-test's push leg next to a bonus it took away), nothing changed in between:
     * watched throughout, so the old board stays (a blind new epoch cost every course here its board).
     */
    @Test
    void sectionsLeftAndBackUnchangedKeepTheEpoch() {
        CourseBlocks b = new CourseBlocks();
        Set<Long> course = CourseBlocks.cover(List.of(HERE));
        b.cover(course);
        long before = b.value();
        b.cover(Set.of());
        assertFalse(b.cover(course));
        assertEquals(before, b.value());
        b.changedWhileLeft(500, 64, 2);
        assertFalse(b.watchesLeft(500, 64, 2), "never the course's: not watched");
    }

    @Test
    void tooManyLeftStartsANewEpochAndForgetsThem() {
        CourseBlocks b = new CourseBlocks();
        Set<Long> wide = new HashSet<>();
        for (int i = 0; i <= CourseBlocks.MAX_LEFT; i++) wide.add(CourseBlocks.section(i * 16, 0, 0));
        b.cover(wide);
        assertTrue(b.cover(Set.of()), "more than MAX_LEFT left: a new epoch at once");
        assertTrue(b.left().isEmpty());
    }

    @Test
    void savedAndReadBack() {
        CourseBlocks b = new CourseBlocks();
        Set<Long> course = CourseBlocks.cover(List.of(HERE));
        b.cover(course);
        b.changed(STONE);
        b.cover(Set.of());
        b.changedWhileLeft(2, 64, 2);
        CourseBlocks r = CourseBlocks.decode(b.encode());
        assertEquals(b.value(), r.value());
        assertEquals(b.left(), r.left());
        assertTrue(r.cover(course), "a restart keeps what changed while left: built again after it, still a new epoch");
        assertEquals(STONE, CourseBlocks.decode(Long.toHexString(STONE)).value(), "a ledger alone, as first saved");
        assertEquals(0, CourseBlocks.decode("").value());
    }
}
