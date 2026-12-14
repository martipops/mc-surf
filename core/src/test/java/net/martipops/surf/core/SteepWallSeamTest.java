package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The seam fix on a near-vertical surf wall (drawn sections, 2026-12-14). A nudge lifted the surfer a unit off a wall
 * with n.y 0.138; going 2 units straight down nears such a wall by only 0.28, so the next step found no plane under the
 * player, had no seam fix, and the next piece's bevel took 2586 u/s down to 2288. The plane now comes from a longer
 * probe that still only takes a surf wall within the seam reach across its plane.
 */
class SteepWallSeamTest {
    private static final double S = 1.0 / 40;
    /** The run DrawnRampbugTest flagged at runs=2000: drawn#32 (changing closed, 16x16), this seed, BEVEL at tick 15. */
    private static final String WORLD = "drawn#32(";
    private static final long SEED = 152051029307547579L;

    @Test
    void aSurferLiftedOffASteepWallKeepsTheSeamFix() {
        RampbugFuzzTest.World w = DrawnRampbugTest.drawnWorlds(DrawnRampbugTest.SEED_FOR_REPLAY, DrawnRampbugTest.WORLDS)
            .stream().filter(x -> x.name().startsWith(WORLD)).findFirst().orElseThrow();
        Tracer t = new Tracer(w.set(), Tracer.NO_BLOCKS, S);
        RampbugFuzzTest.Tally tally = new RampbugFuzzTest.Tally();
        RampbugFuzzTest.surf(w, MoveConfig.surf(), t, SEED, tally);
        assertTrue(tally.surfSteps > 0, "the run rides the walls: " + tally.report(w.name()));
        assertEquals(0, tally.bugs(), tally.report(w.name()));
    }

    /** The longer probe never makes a plane of a surf wall further off than a nudge leaves, nor of a floor. */
    @Test
    void theSteepWallProbeOnlyTakesAWallWithinTheSeamReach() {
        // A wall rising 0.138 per unit across (n.y 0.138), its face through the origin, solid behind (towards +x).
        V3 n = new V3(-Math.sqrt(1 - 0.138 * 0.138), 0.138, 0);
        BrushSet set = new BrushSet();
        set.add(Brush.fromPlanes(1, 0, 0, new double[] {
            -n.x, -n.y, -n.z, 1, // the back, a block behind
            n.x, n.y, n.z, 0, // the surf face
            0, -1, 0, 40, 0, 1, 0, 40, 0, 0, -1, 40, 0, 0, 1, 40}));
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        for (double off : new double[] {0.5, 1, 2, 2.4, 3, 6}) {
            MoveState s = new MoveState();
            // The hull's corner deepest into the face (max x, min y) at `off` units across the plane from it.
            V3 corner = new V3(Movement.HULL_MAXS.x, Movement.HULL_MINS.y, Movement.HULL_MINS.z);
            s.pos = n.mul(off).sub(corner);
            V3 got = Movement.restingPlane(s, c, t);
            if (off <= Movement.SEAM_PIECE_REACH) {
                assertTrue(got != null && got.dot(n) > 0.9999, off + " u off: the wall is the plane (" + got + ")");
            } else {
                assertEquals(null, got, off + " u off: too far for any nudge, so no plane");
            }
        }
    }
}
