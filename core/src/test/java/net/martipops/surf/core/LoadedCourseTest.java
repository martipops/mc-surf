package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The loaded map's marker: what it says when it matches, and practice (unknown) whenever it doesn't or can't tell. */
class LoadedCourseTest {
    private static final String SAVED_JSON = "surf_minecart.json", OLD_JSON = "surf_old.json", COURSE = "surf_minecart~r0123456789ab";
    private static final int GROUP = 6, OTHER_GROUP = 7;

    @Test
    void aMatchingMarkerSaysWhatTheMapIs() {
        LoadedCourse saved = LoadedCourse.parse(LoadedCourse.saved(GROUP, SAVED_JSON, COURSE).encode());
        assertEquals(LoadedCourse.Kind.SAVED, LoadedCourse.kind(saved, GROUP, SAVED_JSON));
        assertEquals(COURSE, saved.course());
        LoadedCourse old = LoadedCourse.parse(LoadedCourse.legacy(GROUP, OLD_JSON).encode());
        assertEquals(LoadedCourse.Kind.LEGACY, LoadedCourse.kind(old, GROUP, OLD_JSON));
    }

    @Test
    void aStopBetweenTheTwoFilesIsUnknownEitherWay() {
        // The new marker written, .loaded still the old map's: another group and file.
        LoadedCourse newMarker = LoadedCourse.saved(OTHER_GROUP, SAVED_JSON, COURSE);
        assertEquals(LoadedCourse.Kind.UNKNOWN, LoadedCourse.kind(newMarker, GROUP, OLD_JSON));
        // An old marker (the map before) with a .loaded naming a new map: unknown, never the old one's answer.
        assertEquals(LoadedCourse.Kind.UNKNOWN, LoadedCourse.kind(LoadedCourse.legacy(GROUP, OLD_JSON), OTHER_GROUP, SAVED_JSON));
        assertEquals(LoadedCourse.Kind.UNKNOWN, LoadedCourse.kind(null, GROUP, SAVED_JSON), "no marker read");
        assertNull(LoadedCourse.parse("surf_minecart~r0123456789ab\n"), "this branch's first marker, a bare course: not one");
        assertNull(LoadedCourse.parse(""));
    }

    @Test
    void aBspIsNeverASavedMap() {
        assertEquals(LoadedCourse.Kind.LEGACY, LoadedCourse.kind(null, GROUP, "surf_utopia.bsp"));
        assertEquals(LoadedCourse.Kind.LEGACY, LoadedCourse.kind(LoadedCourse.saved(GROUP, "surf_utopia.bsp", COURSE), GROUP, "surf_utopia.bsp"));
    }

    @Test
    void anUnknownMarkerIsWorkedOutOnlyFromTheVeryFile() {
        SurfMap saved = MapDraft.build("surf_minecart", "", "", "3f1c9b0e-0000-4000-8000-000000000000",
            new SurfMap.Made("1.4.0", Physics.MOVEMENT, "2026-12-15T10:00:00Z", ""),
            List.of(Brush.box(0, Tracks.BUILT, 0x336699, 0, 0, 0, 4, 1, 4)), List.of(), "", V3.ZERO, 0).map();
        byte[] bytes = saved.encode().getBytes(StandardCharsets.UTF_8);
        String sha = "aa", other = "bb";
        LoadedCourse back = LoadedCourse.fromFile(GROUP, SAVED_JSON, bytes, sha, sha);
        assertEquals(LoadedCourse.Kind.SAVED, LoadedCourse.kind(back, GROUP, SAVED_JSON));
        assertEquals(CourseNames.saved("surf_minecart", saved.revision()), back.course());
        byte[] old = "{\"format\":1,\"spawn\":{\"at\":[0,0,0]},\"brushes\":[]}".getBytes(StandardCharsets.UTF_8);
        assertEquals(LoadedCourse.Kind.LEGACY, LoadedCourse.kind(LoadedCourse.fromFile(GROUP, OLD_JSON, old, sha, sha), GROUP, OLD_JSON));
        assertNull(LoadedCourse.fromFile(GROUP, SAVED_JSON, bytes, sha, other), "the file changed since it was loaded");
        assertNull(LoadedCourse.fromFile(GROUP, SAVED_JSON, null, sha, ""), "the file is gone");
        assertNull(LoadedCourse.fromFile(GROUP, SAVED_JSON, bytes, "", ""), "no hash kept with the load");
    }
}
