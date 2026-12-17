package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * An operator's /surf zone on a saved map's track (plan I1, mixed-world play stays local): the track is a local edit,
 * on this world's own board (BUILT, keyed by everything here), never the map's, not isolated, and it still finishes.
 * The bonus track nobody touched stays the map's.
 */
class LocalEditTest {
    private static final int MAP = 7, BONUS = 1;
    private static final String FILE = "surf_minecart.json", COURSE = "surf_minecart~r0123456789ab";

    private static Zone timer(int group, Zone.Kind kind, int track, double x) {
        return new Zone(group, x, 0, 0, x + 4, 4, 4, x + 2, 1, 2, 0, kind, 0, List.of(), Zone.Filter.ANY, track);
    }

    /** The loaded saved map: start and end on the main track and bonus 1, tagged with its course. */
    private static List<Zone> map() {
        List<Zone> z = new ArrayList<>();
        z.add(timer(MAP, Zone.Kind.START, Zone.MAIN, 0).withSaved(COURSE));
        z.add(timer(MAP, Zone.Kind.END, Zone.MAIN, 20).withSaved(COURSE));
        z.add(timer(MAP, Zone.Kind.START, BONUS, 40).withSaved(COURSE));
        z.add(timer(MAP, Zone.Kind.END, BONUS, 60).withSaved(COURSE));
        return z;
    }

    private static CourseRoute.Route route(List<Zone> zones, int track) {
        return CourseRoute.route(zones, track, FILE, MAP, LoadedCourse.saved(MAP, FILE, COURSE));
    }

    /** An operator's new end on the main track, as /surf zone makes it (the builder's group). */
    private static Zone newEnd() {
        return timer(Tracks.BUILT, Zone.Kind.END, Zone.MAIN, 30);
    }

    @Test
    void anOperatorsZoneMakesTheTrackALocalEditOnTheWorldsBoard() {
        List<Zone> zones = map();
        assertEquals(CourseRoute.Kind.SAVED, route(zones, Zone.MAIN).kind(), "before: the map's");
        assertEquals(COURSE, Tracks.setLocalEdit(zones, newEnd()), "says whose track it was");
        CourseRoute.Route r = route(zones, Zone.MAIN);
        assertEquals(CourseRoute.Kind.BUILT, r.kind(), "the world's own course, keyed by everything here");
        assertFalse(r.practice(), "ranked there, never on the map's board");
        assertEquals(CourseWorld.OPEN, CourseWorld.isolatedGroup(zones, Zone.MAIN), "the world around it counts");
        assertEquals(CourseRoute.Kind.SAVED, route(zones, BONUS).kind(), "the bonus nobody touched stays the map's");
        assertEquals(MAP, CourseWorld.isolatedGroup(zones, BONUS));
    }

    @Test
    void theEditedTrackStillFinishesAtTheNewEndOnly() {
        List<Zone> zones = map();
        Tracks.setLocalEdit(zones, newEnd());
        assertEquals(MAP, Tracks.owner(zones, Zone.MAIN), "still the map's zones, its group");
        Tracks.Touch atNew = Tracks.touch(zones, Zone.MAIN, 31, 1, 1, 32, 2, 2);
        assertTrue(atNew.end(), "the new end times the track");
        Tracks.Touch atOld = Tracks.touch(zones, Zone.MAIN, 21, 1, 1, 22, 2, 2);
        assertFalse(atOld.end(), "the old end is gone");
        Tracks.Touch atStart = Tracks.touch(zones, Zone.MAIN, 1, 1, 1, 2, 2, 2);
        assertEquals(Zone.MAIN, atStart.start(), "the map's start still starts it");
    }

    @Test
    void itSurvivesARestartAndASecondEdit() throws Exception {
        List<Zone> zones = map();
        Tracks.setLocalEdit(zones, newEnd());
        List<Zone> back = new ArrayList<>(Zone.decode(Zone.encode(zones)));
        assertEquals(CourseRoute.Kind.BUILT, route(back, Zone.MAIN).kind(), "the mark is in the zones, on disk");
        assertEquals(COURSE, Tracks.setLocalEdit(back, timer(Tracks.BUILT, Zone.Kind.START, Zone.MAIN, -10)),
            "a second edit names the map's course, not a local edit's");
        assertEquals(CourseRoute.Kind.BUILT, route(back, Zone.MAIN).kind());
        for (Zone z : back) if (z.track() == Zone.MAIN) assertEquals(COURSE + Zone.LOCAL_EDIT, z.saved(), "marked once");
    }

    @Test
    void aTrackNoSavedMapTimesIsLeftAlone() {
        List<Zone> zones = new ArrayList<>(List.of(timer(Tracks.BUILT, Zone.Kind.START, Zone.MAIN, 0)));
        assertNull(Tracks.setLocalEdit(zones, newEnd()));
        assertEquals(1, zones.size(), "nothing changed: the caller sets it as before");
    }
}
