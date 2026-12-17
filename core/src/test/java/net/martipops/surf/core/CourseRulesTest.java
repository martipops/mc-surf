package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A saved map's scale, physics and styles hold every run on its course (found unapplied in a bug hunt). */
class CourseRulesTest {
    private static final String COURSE = "surf_minecart~r0123456789ab", FILE = "surf_minecart.json";
    private static final int GROUP = 7;

    @Test
    void theStandardMapTakesAStandardRunInAnyStyle() {
        CourseRules r = new CourseRules(Physics.STANDARD_UNITS_PER_BLOCK, "", List.of());
        assertNull(r.refusal("", Style.NORMAL));
        assertNull(r.refusal(null, Style.SIDEWAYS));
    }

    @Test
    void aMapAtAnotherScaleRefusesTheStandardRunSayingBoth() {
        CourseRules r = new CourseRules(64, "", List.of());
        String why = r.refusal("", Style.NORMAL);
        assertNotNull(why);
        assertTrue(why.contains("64") && why.contains("40"), why);
    }

    @Test
    void aRequiredPhysicsAndItsStylesAreHeldTo() {
        CourseRules r = new CourseRules(Physics.STANDARD_UNITS_PER_BLOCK, "kz", List.of(Style.NORMAL.id, Style.HALF_SIDEWAYS.id));
        assertNotNull(r.refusal("", Style.NORMAL), "the map needs kz");
        assertNull(r.refusal("kz", Style.NORMAL));
        assertNull(r.refusal("kz", Style.HALF_SIDEWAYS));
        assertTrue(r.refusal("kz", Style.SIDEWAYS).contains(Style.SIDEWAYS.id), "a style its boards don't take");
    }

    @Test
    void theyRoundTripAndBadLinesAreRefused() {
        CourseRules r = new CourseRules(64, "kz", List.of(Style.NORMAL.id, Style.SIDEWAYS.id));
        assertEquals(r, CourseRules.parse(r.encode()));
        CourseRules none = new CourseRules(Physics.STANDARD_UNITS_PER_BLOCK, "", List.of());
        assertEquals(none, CourseRules.parse(none.encode()));
        // "-" is a physics tag a map may name (SurfMap's tags are a-z 0-9 . -): required, not read back as none.
        CourseRules dash = new CourseRules(Physics.STANDARD_UNITS_PER_BLOCK, "-", List.of());
        assertEquals(dash, CourseRules.parse(dash.encode()));
        assertNotNull(dash.refusal(null, Style.NORMAL), "a standard run doesn't meet a required \"-\"");
        assertNull(CourseRules.parse("64,kz"), "a field missing");
        assertNull(CourseRules.parse("0,-,-"), "a scale out of range");
        assertNull(CourseRules.parse("40,-,nosuchstyle"));
    }

    @Test
    void theLoadedRecordKeepsThemAndAnOldRecordReadsWithThemUnknown() {
        CourseRules r = new CourseRules(64, "", List.of());
        LoadedCourse m = LoadedCourse.saved(GROUP, FILE, COURSE, r);
        assertEquals(m, LoadedCourse.parse(m.encode()));
        assertEquals(r, LoadedCourse.parse(m.encode()).rules());
        LoadedCourse legacy = LoadedCourse.legacy(GROUP, "surf_utopia.bsp");
        assertEquals(legacy, LoadedCourse.parse(legacy.encode()));
        // A record written before the rules were kept: still read, rules unknown (so no run counts as meeting them).
        LoadedCourse old = LoadedCourse.parse(LoadedCourse.HEADER_1 + "\t" + GROUP + "\t" + FILE + "\t" + COURSE + "\n");
        assertNotNull(old);
        assertEquals(COURSE, old.course());
        assertNull(old.rules());
        assertNull(LoadedCourse.parse(LoadedCourse.HEADER + "\t" + GROUP + "\t" + FILE + "\t" + COURSE + "\tbroken\n"), "a broken rules field");
    }
}
