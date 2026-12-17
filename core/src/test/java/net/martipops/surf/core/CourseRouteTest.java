package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Whose course a track is, from what a world holds, and above all from what a world restored after a stop part way
 * through a save holds: the server writes .zones, then .course (the marker), then .loaded, and a stop after any of
 * them must never leave a saved map's track on a board. The world here goes through the real encodings (Zone.encode,
 * LoadedCourse.encode), as a restart reads them.
 */
class CourseRouteTest {
    private static final int BONUS = 1, OLD_GROUP = 3, NEW_GROUP = 7;
    private static final String SAVED_JSON = "surf_minecart.json", COURSE = "surf_minecart~r0123456789ab", BSP = "surf_utopia.bsp";

    private static Zone timer(int group, Zone.Kind kind, int track, double x) {
        return new Zone(group, x, 0, 0, x + 4, 4, 4, x + 2, 1, 2, 0, kind, 0, List.of(), Zone.Filter.ANY, track);
    }

    /** A map's start and end on the main track and on bonus 1, in group g. */
    private static List<Zone> course(int g, double x) {
        return List.of(timer(g, Zone.Kind.START, Zone.MAIN, x), timer(g, Zone.Kind.END, Zone.MAIN, x + 20),
            timer(g, Zone.Kind.START, BONUS, x + 40), timer(g, Zone.Kind.END, BONUS, x + 60));
    }

    private static List<Zone> tagged(List<Zone> zones, String course) {
        return zones.stream().map(z -> z.withSaved(course)).toList();
    }

    /** One world as on disk: its zones, its marker (or none), and .loaded's map and group (or none). */
    private record Disk(byte[] zones, String marker, String map, Integer group) {}

    private static Disk disk(List<Zone> zones, LoadedCourse marker, String map, Integer group) {
        return new Disk(Zone.encode(zones), marker == null ? null : marker.encode(), map, group);
    }

    /** After a stop with `written` of the three files (zones, course, loaded) written from after over before. */
    private static Disk stopped(Disk before, Disk after, int written) {
        return new Disk(written >= 1 ? after.zones : before.zones, written >= 2 ? after.marker : before.marker,
            written >= 3 ? after.map : before.map, written >= 3 ? after.group : before.group);
    }

    /** What a restart reads, and the routes of the main and bonus tracks. */
    private static List<CourseRoute.Route> routes(Disk d) throws Exception {
        List<Zone> zones = Zone.decode(d.zones);
        LoadedCourse marker = d.marker == null ? null : LoadedCourse.parse(d.marker);
        List<CourseRoute.Route> out = new ArrayList<>();
        for (int track : new int[] {Zone.MAIN, BONUS}) out.add(CourseRoute.route(zones, track, d.map, d.group, marker));
        return out;
    }

    @Test
    void aFirstSavedMapIsNeverRankedAfterAStopAnywhere() throws Exception {
        Disk before = disk(List.of(), null, "", null);
        Disk after = disk(tagged(course(NEW_GROUP, 100), COURSE), LoadedCourse.saved(NEW_GROUP, SAVED_JSON, COURSE), SAVED_JSON, NEW_GROUP);
        for (int written = 1; written <= 3; written++) {
            for (CourseRoute.Route r : routes(stopped(before, after, written))) {
                assertEquals(CourseRoute.Kind.SAVED, r.kind(), "after " + written + " files");
                assertTrue(r.practice());
                assertEquals(COURSE, r.course());
                assertEquals(written == 3, r.loaded(), "the loaded record agrees only once it's all written");
            }
        }
    }

    @Test
    void aSavedMapReplacingALegacyMapIsNeverRankedAfterAStopAnywhere() throws Exception {
        Disk before = disk(course(OLD_GROUP, 0), LoadedCourse.legacy(OLD_GROUP, BSP), BSP, OLD_GROUP);
        Disk after = disk(tagged(course(NEW_GROUP, 100), COURSE), LoadedCourse.saved(NEW_GROUP, SAVED_JSON, COURSE), SAVED_JSON, NEW_GROUP);
        // Nothing written yet: the legacy map is just as it was, on its own boards.
        for (CourseRoute.Route r : routes(stopped(before, after, 0))) {
            assertEquals(CourseRoute.Kind.MAP, r.kind());
            assertFalse(r.practice(), "a genuine legacy map keeps ranking");
        }
        for (int written = 1; written <= 3; written++) {
            for (CourseRoute.Route r : routes(stopped(before, after, written))) {
                assertEquals(CourseRoute.Kind.SAVED, r.kind(), "after " + written + " files");
                assertTrue(r.practice());
            }
        }
    }

    @Test
    void aLegacyMapReplacingASavedOneRanksOnlyOnceItsZonesAreWritten() throws Exception {
        Disk before = disk(tagged(course(OLD_GROUP, 0), COURSE), LoadedCourse.saved(OLD_GROUP, SAVED_JSON, COURSE), SAVED_JSON, OLD_GROUP);
        Disk after = disk(course(NEW_GROUP, 100), LoadedCourse.legacy(NEW_GROUP, BSP), BSP, NEW_GROUP);
        assertTrue(routes(stopped(before, after, 0)).stream().allMatch(CourseRoute.Route::practice), "the saved map, practice");
        // Zones written, the marker and .loaded still the saved map's: the bsp's zones aren't the loaded map's yet.
        for (CourseRoute.Route r : routes(stopped(before, after, 1))) assertEquals(CourseRoute.Kind.BUILT, r.kind(), "an import that isn't the loaded map");
        // The marker written, .loaded still the saved map's: they disagree, so the loaded record is UNKNOWN.
        for (CourseRoute.Route r : routes(stopped(before, after, 2))) assertEquals(CourseRoute.Kind.BUILT, r.kind());
        for (CourseRoute.Route r : routes(stopped(before, after, 3))) {
            assertEquals(CourseRoute.Kind.MAP, r.kind());
            assertFalse(r.practice());
        }
    }

    @Test
    void aBuiltBonusBesideASavedMapStillRanks() throws Exception {
        List<Zone> zones = new ArrayList<>(tagged(List.of(timer(NEW_GROUP, Zone.Kind.START, Zone.MAIN, 100), timer(NEW_GROUP, Zone.Kind.END, Zone.MAIN, 120)), COURSE));
        zones.add(timer(Tracks.BUILT, Zone.Kind.START, BONUS, 0));
        zones.add(timer(Tracks.BUILT, Zone.Kind.END, BONUS, 20));
        LoadedCourse marker = LoadedCourse.saved(NEW_GROUP, SAVED_JSON, COURSE);
        assertEquals(CourseRoute.Kind.SAVED, CourseRoute.route(Zone.decode(Zone.encode(zones)), Zone.MAIN, SAVED_JSON, NEW_GROUP, marker).kind());
        CourseRoute.Route bonus = CourseRoute.route(Zone.decode(Zone.encode(zones)), BONUS, SAVED_JSON, NEW_GROUP, marker);
        assertEquals(CourseRoute.Kind.BUILT, bonus.kind());
        assertFalse(bonus.practice());
    }

    @Test
    void theTagSurvivesEveryZoneTransform() throws Exception {
        Zone z = timer(NEW_GROUP, Zone.Kind.START, BONUS, 0).withSaved(COURSE);
        assertEquals(COURSE, Zone.decode(Zone.encode(List.of(z))).get(0).saved());
        assertEquals(COURSE, z.turned(1, V3.ZERO).saved());
        assertEquals(COURSE, z.withTrack(2).saved());
        assertEquals(COURSE, SurfMap.moved(z, new V3(1, 2, 3), NEW_GROUP).saved());
        assertTrue(Zone.tagsSaved(Zone.encode(List.of(z))));
    }
}
