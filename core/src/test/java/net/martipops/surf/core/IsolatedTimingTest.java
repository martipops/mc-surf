package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A timed run on a saved map's track sees only its placement's zones inside its play volume (plan I1;
 * CourseWorld.timedZones): a start of someone else's crossing the course, here a built bonus start, can't switch it
 * to another track, on the server (RunCheck) or in the client's timer (which takes its zones from the same
 * CourseWorld.Cache.timedZones). A start out past the volume is still found, so a player who walks off the map can
 * start something else; untimed, every start is found.
 */
class IsolatedTimingTest {
    private static final int MAP = 7, BONUS = 1, FAR_BONUS = 2;
    private static final String COURSE = "surf_minecart~r0123456789ab";
    private static final double TICK = 0.05, SPEED = 1, FAST = 1000;
    /** The foreign bonus start, across the route halfway (x); another one far off the map. */
    private static final double FOREIGN_AT = 50, FAR_AT = 300;

    private static Zone zone(int group, Zone.Kind kind, int track, double x0, double x1) {
        return new Zone(group, x0, 0, -2, x1, 3, 2, x0, 0, 0, 0, kind, 0, List.of(), Zone.Filter.ANY, track);
    }

    /** The map's floor under the whole route, its group's (blocks). */
    private static BrushSet brushes(boolean saved) {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, saved ? MAP : Tracks.BUILT, 0, -2, -1, -4, 106, 0, 4));
        return b;
    }

    /** Main start 0..4 and end 100..104 along +x, the saved map's when saved, else the world's own; the foreign starts. */
    private static List<Zone> zones(boolean saved) {
        Zone start = zone(saved ? MAP : Tracks.BUILT, Zone.Kind.START, Zone.MAIN, 0, 4);
        Zone end = zone(saved ? MAP : Tracks.BUILT, Zone.Kind.END, Zone.MAIN, 100, 104);
        if (saved) {
            start = start.withSaved(COURSE);
            end = end.withSaved(COURSE);
        }
        return new ArrayList<>(List.of(start, end, zone(Tracks.BUILT, Zone.Kind.START, BONUS, FOREIGN_AT, FOREIGN_AT + 2),
            zone(Tracks.BUILT, Zone.Kind.START, FAR_BONUS, FAR_AT, FAR_AT + 2)));
    }

    /** The server's check of a walk from the main start through the foreign start to the end, then the main finish. */
    private static RunCheck.Outcome serverFinish(BrushSet brushes, List<Zone> zones) {
        CourseWorld.Cache cache = new CourseWorld.Cache();
        RunCheck c = new RunCheck();
        double t = 0, x = 2;
        c.observe(zones, k -> cache.timedZones(brushes, zones, k), t, x, 0, 0);
        while (x < 101) {
            t += TICK;
            x += SPEED;
            c.observe(zones, k -> cache.timedZones(brushes, zones, k), t, x, 0, 0);
        }
        double seconds = (100 - RunCheck.HULL_HALF - (4 + RunCheck.HULL_HALF)) / SPEED * TICK;
        return c.finish(t, t, Zone.MAIN, seconds, List.of(), FAST).outcome();
    }

    /** What the client's timer touches with its feet at x, timed on main or not (owners from all zones, as it does). */
    private static Tracks.Touch clientTouch(BrushSet brushes, List<Zone> all, boolean timed, double x) {
        List<Zone> zones = timed ? new CourseWorld.Cache().timedZones(brushes, all, Zone.MAIN) : all;
        double[] b = RunCheck.box(x, 0, 0);
        return Tracks.touch(zones, all, Zone.MAIN, b[0], b[1], b[2], b[3], b[4], b[5]);
    }

    @Test
    void leavingZonesOutNeverMakesAnotherGroupsTrackTiming() {
        // Two maps' bonus starts on one track number: the lower group's (it times the track) inside the volume, the
        // other's out past it. Timed, the far one must stay what it is in the full list: not timing.
        int lower = 3, higher = 4;
        List<Zone> zones = zones(true);
        zones.set(2, zone(lower, Zone.Kind.START, BONUS, FOREIGN_AT, FOREIGN_AT + 2));
        zones.set(3, zone(higher, Zone.Kind.START, BONUS, FAR_AT, FAR_AT + 2));
        BrushSet b = brushes(true);
        assertEquals(Tracks.NONE, clientTouch(b, zones, false, FAR_AT + 1).start(), "untimed: the lower group times the bonus");
        assertEquals(Tracks.NONE, clientTouch(b, zones, true, FAR_AT + 1).start(), "timed: still not the higher group's");
    }

    @Test
    void aForeignStartAcrossASavedMapsRouteNeverSwitchesTheRun() {
        BrushSet b = brushes(true);
        List<Zone> zones = zones(true);
        assertEquals(RunCheck.Outcome.OK, serverFinish(b, zones), "the server's run stays on the map's main track and finishes");
        assertEquals(Tracks.NONE, clientTouch(b, zones, true, FOREIGN_AT + 1).start(), "the client's timed run doesn't see it");
        assertEquals(BONUS, clientTouch(b, zones, false, FOREIGN_AT + 1).start(), "untimed, the foreign start is found");
    }

    @Test
    void aStartOutPastThePlayVolumeIsStillFound() {
        // Walked off the map mid-run: out there another course's start picks the player up, as it always did.
        assertEquals(FAR_BONUS, clientTouch(brushes(true), zones(true), true, FAR_AT + 1).start());
    }

    @Test
    void onABuiltCourseTheSameStartStillSwitches() {
        // The world's own course isn't isolated: crossing a start there switches, as it always did (so the test can tell).
        BrushSet b = brushes(false);
        List<Zone> zones = zones(false);
        assertEquals(RunCheck.Outcome.REFUSED, serverFinish(b, zones), "switched to the bonus, the main finish isn't the run");
        assertEquals(BONUS, clientTouch(b, zones, true, FOREIGN_AT + 1).start());
    }

    @Test
    void anOperatorsLocalEditInTheMapsGroupIsNotTheMapsOwn() {
        List<Zone> zones = zones(true);
        zones.set(2, zone(MAP, Zone.Kind.START, BONUS, FOREIGN_AT, FOREIGN_AT + 2).withSaved(COURSE).asLocalEdit());
        BrushSet b = brushes(true);
        assertTrue(new CourseWorld.Cache().timedZones(b, zones, Zone.MAIN).stream().noneMatch(Zone::isLocalEdit));
        assertEquals(RunCheck.Outcome.OK, serverFinish(b, zones));
    }

    @Test
    void aZoneChangedInPlaceIsSeen() {
        // The server's list changes in place: the cache compares its contents, not the list.
        BrushSet b = brushes(true);
        List<Zone> zones = zones(true);
        CourseWorld.Cache cache = new CourseWorld.Cache();
        assertEquals(zones.size() - 1, cache.timedZones(b, zones, Zone.MAIN).size(), "the crossing start left out");
        zones.remove(3);
        assertEquals(zones.size() - 1, cache.timedZones(b, zones, Zone.MAIN).size(), "the far start gone too");
    }
}
