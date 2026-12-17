package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A run is pinned when the server sees it leave its start (plan I3): a finish whose course, placement, track or
 * physics is no longer the pin's isn't counted, saying why, and the world it's verified against is the one the start
 * found, whatever the dimension holds by the time the recording arrives.
 */
class RunPinTest {
    private static final int MAP = 7;
    private static final String COURSE = "surf_minecart~r0123456789ab", OTHER = "surf_minecart~rba9876543210";
    private static final V3 AT = new V3(100, 64, 100);
    private static final double SCALE = 1;
    private static final int TURNS = 1;

    private static RunPin pin(Rules rules) {
        return new RunPin(Zone.MAIN, COURSE, AT, SCALE, TURNS, null, rules, null);
    }

    /** The free rules with this gravity (a reload that changes the physics). */
    private static Rules withGravity(double gravity) {
        Rules f = Rules.FREE;
        return new Rules(f.tickRate(), f.surfAirAccelerate(), f.bhopAirAccelerate(), gravity, f.maxVelocity(), f.autoBhop(), f.styles(),
            f.loadMaps(), f.build(), f.survival(), f.checkRuns(), f.loadTest(), f.saveDrafts(), f.refuseIsolatedSolids());
    }

    @Test
    void theSameRunIsCounted() {
        assertNull(pin(Rules.FREE).voidReason(Zone.MAIN, COURSE, new V3(100, 64, 100), SCALE, TURNS, Rules.FREE, null, false));
    }

    @Test
    void aMapLoadedOrPlacedAgainDuringTheRunVoidsIt() {
        RunPin p = pin(Rules.FREE);
        assertEquals(RunPin.COURSE_CHANGED, p.voidReason(Zone.MAIN, OTHER, AT, SCALE, TURNS, Rules.FREE, null, false), "another revision");
        assertEquals(RunPin.COURSE_CHANGED, p.voidReason(Zone.MAIN, COURSE, new V3(200, 64, 100), SCALE, TURNS, Rules.FREE, null, false), "moved");
        assertEquals(RunPin.COURSE_CHANGED, p.voidReason(Zone.MAIN, COURSE, AT, SCALE / 4, TURNS, Rules.FREE, null, false), "rescaled");
        assertEquals(RunPin.COURSE_CHANGED, p.voidReason(Zone.MAIN, COURSE, AT, SCALE, TURNS + 1, Rules.FREE, null, false), "turned");
        assertEquals(RunPin.TRACK_CHANGED, p.voidReason(1, COURSE, AT, SCALE, TURNS, Rules.FREE, null, false));
    }

    @Test
    void aRulesReloadThatChangesThePhysicsVoidsIt() {
        RunPin p = pin(Rules.FREE);
        assertEquals(RunPin.PHYSICS_CHANGED, p.voidReason(Zone.MAIN, COURSE, AT, SCALE, TURNS, withGravity(400), null, false));
        // A reload that leaves the physics as it was (here: the same rules again) doesn't.
        assertNull(p.voidReason(Zone.MAIN, COURSE, AT, SCALE, TURNS, withGravity(Rules.FREE.standard().gravity()), null, false));
    }

    @Test
    void thePinnedWorldStaysAsTheStartFoundIt() {
        // The server keeps the isolated world a start found; an edit since makes the cache a new one, not change it.
        BrushSet all = new BrushSet();
        all.add(Brush.box(1, MAP, 0, -5, -1, -5, 5, 0, 5));
        List<Zone> zones = new ArrayList<>(List.of(new Zone(MAP, -1, 0, -1, 1, 2, 1, 0, 0, 0, 0, Zone.Kind.START, 0).withSaved(COURSE)));
        CourseWorld.Cache cache = new CourseWorld.Cache();
        CourseWorld pinned = cache.isolated(all, zones, MAP);
        int brushes = pinned.brushes.all().size();
        all.add(Brush.box(2, MAP, 0, 5, -1, -5, 9, 0, 5));
        zones.add(new Zone(MAP, 3, 0, -1, 4, 2, 1, 0, 0, 0, 0, Zone.Kind.END, 0).withSaved(COURSE));
        assertNotSame(pinned, cache.isolated(all, zones, MAP), "the edit makes another world");
        assertEquals(brushes, pinned.brushes.all().size(), "the pinned one keeps its brushes");
        assertEquals(1, pinned.zones.size(), "and its zones");
    }
}
