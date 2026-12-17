package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.CourseWorld;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.Tick;
import net.martipops.surf.core.Tracer;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import org.junit.jupiter.api.Test;

/**
 * One saved map, two placements (plan I1, world coordinates): a run on it is the same run wherever it's placed and
 * whatever stands beside it, and verifies the same, within the range a recording's floats can be checked in
 * (RunVerify.preciseRange). Past it, at a million blocks, the floats can't hold a step to the tolerance: such a run
 * is refused with the distance said, not passed or failed on rounding.
 */
class CrossPlacementTest {
    private static final double S = 1.0 / 40;
    private static final int MAP = 5, OTHER = 9, STEPS = 600;
    private static final int STRAFE_STEPS = 40, STAND_STEPS = 5;
    private static final double TURN = 2.5;
    /** The far placement: a million blocks out on x and z. */
    private static final double FAR = 1_000_000;
    /** Frames of one run, placed apart, compared after taking the placement off: blocks. */
    private static final double SAME_RUN = 1e-3;

    /** Auto bunnyhop over the map's floor, as RunVerifyTest's run: most steps in the air. */
    private static MoveConfig hopping() {
        MoveConfig c = MoveConfig.surf();
        c.autoBhop = true;
        return c;
    }

    /**
     * All the dimension's brushes with the map placed at (at, 0, at) blocks: its floor and wall, and, if asked, a
     * foreign ceiling over the floor, low enough that every hop's head meets it (a player stands 1.8 blocks tall and
     * hops about 1.4).
     */
    private static BrushSet placed(double at, boolean foreign) {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, MAP, 0, at - 500, -1, at - 500, at + 500, 0, at + 500));
        b.add(Brush.box(2, MAP, 0, at + 30, 0, at - 500, at + 31, 20, at + 500));
        if (foreign) b.add(Brush.box(3, OTHER, 0, at - 500, CEILING, at - 500, at + 500, CEILING + 1, at + 500));
        return b;
    }

    /** The foreign ceiling's underside, blocks above the floor. */
    private static final double CEILING = 2.5;

    /** A run recorded as the client does (float blocks), stepped in this world from (at, 0, at). */
    private static List<RunReplay.Frame> record(CourseWorld w, MoveConfig cfg, double at) {
        Tracer t = w.tracer(S);
        MoveState s = new MoveState();
        s.pos = new V3(at / S, 0, at / S);
        s.onGround = true;
        List<RunReplay.Frame> frames = new ArrayList<>();
        double yaw = 0;
        for (int i = 0; i < STEPS; i++) {
            boolean right = (i / STRAFE_STEPS) % 2 == 0;
            yaw += right ? TURN : -TURN;
            boolean standing = i < STAND_STEPS;
            MoveInput in = standing ? new MoveInput(0, 0, (float) yaw, 0, false, false)
                : new MoveInput(i < STRAFE_STEPS ? cfg.keySpeed : 0, right ? cfg.keySpeed : -cfg.keySpeed, (float) yaw, 0, true, false);
            Tick.step(s, in, cfg, t, w.zones, S, null);
            V3 p = s.pos.mul(S);
            int b = (in.forwardMove() > 0 ? RunReplay.Frame.FORWARD : 0) | (in.sideMove() > 0 ? RunReplay.Frame.RIGHT : 0)
                | (in.sideMove() < 0 ? RunReplay.Frame.LEFT : 0) | (in.jump() ? RunReplay.Frame.JUMP : 0)
                | (s.onGround ? RunReplay.Frame.ON_GROUND : 0);
            frames.add(new RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, (float) yaw, 0, b));
        }
        return frames;
    }

    private static CourseWorld isolated(double at, boolean foreign) {
        return CourseWorld.isolated(placed(at, foreign).all(), List.<Zone>of(), MAP);
    }

    /** The largest gap between two runs' frames, the second's placement taken off (blocks). */
    private static double apart(List<RunReplay.Frame> a, List<RunReplay.Frame> b, double offset) {
        double worst = 0;
        for (int i = 0; i < a.size(); i++) {
            RunReplay.Frame f = a.get(i), g = b.get(i);
            worst = Math.max(worst, Math.max(Math.abs(f.x() - (g.x() - offset)), Math.max(Math.abs(f.y() - g.y()), Math.abs(f.z() - (g.z() - offset)))));
        }
        return worst;
    }

    @Test
    void aForeignWallIsNothingToAnIsolatedRun() {
        MoveConfig cfg = hopping();
        List<RunReplay.Frame> alone = record(isolated(0, false), cfg, 0);
        List<RunReplay.Frame> beside = record(isolated(0, true), cfg, 0);
        assertEquals(0, apart(alone, beside, 0), "isolated, the run is the same frame for frame");
        List<RunReplay.Frame> open = record(CourseWorld.open(placed(0, true), Tracer.NO_BLOCKS, List.of()), cfg, 0);
        assertTrue(apart(alone, open, 0) > 1, "open, the foreign wall changes the run (so the test can tell)");
        // And the server, verifying isolated, passes the isolated run whatever stands beside it.
        CourseWorld server = isolated(0, true);
        RunVerify.Result r = RunVerify.verify(beside, RunVerify.SEED_FRAMES, STEPS - 1, cfg, server.tracer(S), server.zones, S);
        assertTrue(r.ok(), "verified isolated: " + r);
        assertEquals(0, r.misses());
    }

    @Test
    void theSameRunOnASecondPlacementWithinRange() {
        MoveConfig cfg = hopping();
        double second = RunVerify.preciseRange(S) / 2;
        List<RunReplay.Frame> here = record(isolated(0, false), cfg, 0);
        List<RunReplay.Frame> there = record(isolated(second, true), cfg, second);
        assertTrue(apart(here, there, second) < SAME_RUN, "the same run, placement taken off: " + apart(here, there, second));
        CourseWorld w = isolated(second, true);
        RunVerify.Result r = RunVerify.verify(there, RunVerify.SEED_FRAMES, STEPS - 1, cfg, w.tracer(S), w.zones, S);
        assertTrue(r.ok(), "verified at " + second + " blocks: " + r);
        assertEquals(0, r.misses(), "no step off by the floats' rounding");
    }

    @Test
    void justInsideTheRangeEveryStepStillChecks() {
        MoveConfig cfg = hopping();
        // The run hops about 20 blocks around its start: started that much inside the edge, it never crosses it.
        double edge = RunVerify.preciseRange(S) - 64;
        CourseWorld w = isolated(edge, false);
        List<RunReplay.Frame> run = record(w, cfg, edge);
        RunVerify.Result r = RunVerify.verify(run, RunVerify.SEED_FRAMES, STEPS - 1, cfg, w.tracer(S), w.zones, S);
        assertTrue(r.ok(), "verified just inside the range: " + r);
        assertEquals(0, r.misses());
    }

    @Test
    void aMillionBlocksOutTheFloatsCantHoldItAndItIsRefusedSayingSo() {
        MoveConfig cfg = hopping();
        CourseWorld w = isolated(FAR, false);
        List<RunReplay.Frame> run = record(w, cfg, FAR);
        // What checking it anyway would do: steps off by the rounding alone, a fair run failed.
        RunVerify.Result unchecked = RunVerify.check(run, RunVerify.SEED_FRAMES, STEPS - 1, cfg, w.tracer(S), w.zones, S);
        assertFalse(unchecked.ok(), "at a million blocks the floats miss: " + unchecked);
        RunVerify.Result r = RunVerify.verify(run, RunVerify.SEED_FRAMES, STEPS - 1, cfg, w.tracer(S), w.zones, S);
        assertFalse(r.ok());
        assertNotNull(r.refused());
        assertTrue(r.refused().contains("32768"), "the distance is said: " + r.refused());
    }

    @Test
    void theRangeIsStatedPerScale() {
        assertEquals(32768, RunVerify.preciseRange(S), "1:1, 40 units a block");
        assertEquals(8192, RunVerify.preciseRange(S / 4), "a 1:4 placement");
        assertNotEquals(RunVerify.preciseRange(S), RunVerify.preciseRange(S * 4));
    }
}
