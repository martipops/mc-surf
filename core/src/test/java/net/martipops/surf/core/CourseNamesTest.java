package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Review recheck (2026-12-14): built and imported courses shared a namespace, and /surf clear deleted by a name prefix,
 * so it could take an import's times and recordings, and the times kept from before revisions with them.
 */
class CourseNamesTest {
    private static final String DIM = "built-minecraft_overworld", REV = "0123456789ab";

    @Test
    void aBuiltCourseIsItsRevisionsAndNothingElse() {
        String course = CourseNames.built(DIM, REV);
        assertEquals("built-minecraft_overworld~r0123456789ab", course);
        assertTrue(CourseNames.isBuilt(DIM, course));
        assertTrue(CourseNames.isBuilt(DIM, course + "~bonus2"));
        assertTrue(CourseNames.isBuilt(DIM, course + "@t100-a150"));
        assertTrue(CourseNames.isBuilt(DIM, course + "~bonus1@m1"));
        assertFalse(CourseNames.isBuilt(DIM, DIM), "kept from before revisions: never cleared");
        assertFalse(CourseNames.isBuilt(DIM, DIM + "~bonus1"));
        assertFalse(CourseNames.isBuilt(DIM, DIM + "_nether~r" + REV), "another dimension's");
        assertFalse(CourseNames.isBuilt(DIM, DIM + "~r0123"), "not a revision");
        assertFalse(CourseNames.isBuilt(DIM, DIM + "~r0123456789abc"));
        assertFalse(CourseNames.isBuilt(DIM, DIM + "~rexample"), "a name a map could once have had");
        assertFalse(CourseNames.isBuilt(DIM, "surf_utopia"));
    }

    @Test
    void timesFromBeforeRevisionsAreTold() {
        assertTrue(CourseNames.legacy(DIM));
        assertTrue(CourseNames.legacy(DIM + "~bonus3"));
        assertTrue(CourseNames.legacy(DIM + "@m1"));
        assertFalse(CourseNames.legacy(CourseNames.built(DIM, REV)));
        assertFalse(CourseNames.legacy(CourseNames.built(DIM, REV) + "~bonus1"));
        assertFalse(CourseNames.legacy("surf_utopia"));
    }
}
