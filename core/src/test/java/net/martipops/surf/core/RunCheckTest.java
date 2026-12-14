package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RunCheckTest {
    private static final double TICK = 0.05;
    /** Blocks a tick: 20 blocks a second. */
    private static final double SPEED = 1;
    /** A top speed nothing here comes near, blocks a second. */
    private static final double FAST = 1000;

    private static Zone zone(Zone.Kind kind, int index, double x0, double x1) {
        return new Zone(0, x0, 0, -2, x1, 3, 2, x0, 0, 0, 0, kind, index);
    }

    /** A straight course along +X: start 0..4, checkpoint 1 at 50..52, end at 100..104. */
    private static final List<Zone> COURSE = List.of(zone(Zone.Kind.START, 0, 0, 4), zone(Zone.Kind.CHECKPOINT, 1, 50, 52),
        zone(Zone.Kind.END, 0, 100, 104));

    /** Walks from the start to x at SPEED a tick from time 0; returns the time of the last tick. */
    private static double walk(RunCheck c, double toX) {
        double t = 0, x = 2;
        c.observe(COURSE, t, x, 0, 0);
        while (x < toX) {
            t += TICK;
            x += SPEED;
            c.observe(COURSE, t, x, 0, 0);
        }
        return t;
    }

    /** The client's time for the same walk: leaving the start (x 4 + hull) to touching the end (x 100 - hull). */
    private static double clientSeconds() {
        double from = 4 + RunCheck.HULL_HALF, to = 100 - RunCheck.HULL_HALF;
        return (to - from) / SPEED * TICK;
    }

    @Test
    void anHonestRunPasses() {
        RunCheck c = new RunCheck();
        double t = walk(c, 101);
        RunCheck.Verdict v = c.finish(t, t, 0, clientSeconds(), List.of(1), FAST);
        assertEquals(RunCheck.Outcome.OK, v.outcome(), v.reason());
        // The same finish again: the run is over.
        assertEquals(RunCheck.Outcome.REFUSED, c.finish(t, t, 0, clientSeconds(), List.of(1), FAST).outcome());
    }

    @Test
    void aTimeOutsideWhatTheServerSawIsRefused() {
        RunCheck fast = new RunCheck();
        double t = walk(fast, 101);
        RunCheck.Verdict v = fast.finish(t, t, 0, clientSeconds() * 1.5, List.of(), FAST);
        assertEquals(RunCheck.Outcome.REFUSED, v.outcome());
        assertTrue(v.reason().contains("longer"), v.reason());
        RunCheck edited = new RunCheck();
        t = walk(edited, 101);
        v = edited.finish(t, t, 0, clientSeconds() / 2, List.of(), FAST);
        assertEquals(RunCheck.Outcome.REFUSED, v.outcome());
        assertTrue(v.reason().contains("shorter"), v.reason());
    }

    @Test
    void aFinishWaitsBrieflyForTheEnd() {
        RunCheck c = new RunCheck();
        double t = walk(c, 90);
        assertEquals(RunCheck.Outcome.WAIT, c.finish(t, t, 0, clientSeconds(), List.of(), FAST).outcome());
        // The position in the end arrives a tick later.
        double x = 90;
        while (x < 101) {
            t += TICK;
            x += SPEED;
            c.observe(COURSE, t, x, 0, 0);
        }
        assertEquals(RunCheck.Outcome.OK, c.finish(t, t - TICK * 11, 0, clientSeconds(), List.of(), FAST).outcome());
        RunCheck never = new RunCheck();
        t = walk(never, 90);
        RunCheck.Verdict v = never.finish(t + RunCheck.FINISH_WAIT, t, 0, clientSeconds(), List.of(), FAST);
        assertTrue(v.reason().contains("end"), v.reason());
    }

    @Test
    void checkpointsAndStartMustHaveBeenSeen() {
        RunCheck c = new RunCheck();
        double t = walk(c, 101);
        assertTrue(c.finish(t, t, 0, clientSeconds(), List.of(2), FAST).reason().contains("checkpoint 2"));
        RunCheck noStart = new RunCheck();
        noStart.observe(COURSE, 0, 60, 0, 0);
        noStart.observe(COURSE, TICK, 101, 0, 0);
        assertTrue(noStart.finish(TICK, TICK, 0, 1, List.of(), FAST).reason().contains("start"));
    }

    @Test
    void aTeleportDoesntSweepAndAHitchSkipsTheClock() {
        // From the start straight into the end (no destination there): the checkpoint between isn't seen.
        RunCheck c = new RunCheck();
        c.observe(COURSE, 0, 2, 0, 0);
        c.observe(COURSE, TICK, 6, 0, 0);
        c.observe(COURSE, 2 * TICK, 102, 0, 0);
        assertTrue(c.finish(2 * TICK, 2 * TICK, 0, TICK, List.of(1), FAST).reason().contains("checkpoint 1"));
        // A pause mid-run: the time can't be compared, so any time with the zones right passes. (z 1.6 keeps the
        // moves clear of the zones' reset points, which would make them teleports.)
        RunCheck paused = new RunCheck();
        paused.observe(COURSE, 0, 2, 0, 0);
        paused.observe(COURSE, TICK, 6, 0, 0);
        paused.observe(COURSE, TICK + 30, 51, 0, 1.6);
        paused.observe(COURSE, TICK + 30 + TICK, 101, 0, 1.6);
        RunCheck.Verdict v = paused.finish(31, 31, 0, 2.5, List.of(1), FAST);
        assertEquals(RunCheck.Outcome.OK, v.outcome(), v.reason());
    }

    @Test
    void movingFasterThanThePhysicsAllowIsRefused() {
        // 20 blocks a second past a top speed of 10 (with slack: 10 x 1.25 + 2 = 14.5).
        RunCheck c = new RunCheck();
        double t = walk(c, 101);
        RunCheck.Verdict v = c.finish(t, t, 0, clientSeconds(), List.of(1), 10);
        assertEquals(RunCheck.Outcome.REFUSED, v.outcome());
        assertTrue(v.reason().contains("in a second"), v.reason());
        // At a top speed of 20 it passes.
        RunCheck ok = new RunCheck();
        t = walk(ok, 101);
        assertEquals(RunCheck.Outcome.OK, ok.finish(t, t, 0, clientSeconds(), List.of(1), 20).outcome());
    }

    @Test
    void aTeleportToItsDestinationIsntSpeedAndAnyOtherLongJumpIsRefused() {
        // A trigger_teleport sending players to x 70.
        List<Zone> zones = new ArrayList<>(COURSE);
        zones.add(new Zone(0, 200, 0, -2, 204, 3, 2, 70, 0, 0, 0));
        RunCheck c = new RunCheck();
        double t = 0, x = 2;
        c.observe(zones, t, x, 0, 0);
        while (x < 101) {
            t += TICK;
            x = x == 30 ? 70 : x + SPEED; // 40 blocks at once, landing on the destination
            c.observe(zones, t, x, 0, 0);
        }
        RunCheck.Verdict v = c.finish(t, t, 0, 0, List.of(), 25);
        assertTrue(!v.reason().contains("in a second") && !v.reason().contains("at once"), v.reason());
        // 100 blocks at once to nowhere in particular.
        RunCheck far = new RunCheck();
        far.observe(COURSE, 0, 2, 0, 0);
        far.observe(COURSE, TICK, 6, 0, 0);
        far.observe(COURSE, 2 * TICK, 6, 0, 1.6 + 100);
        far.observe(COURSE, 3 * TICK, 101, 0, 1.6);
        v = far.finish(3 * TICK, 3 * TICK, 0, 3 * TICK, List.of(), FAST);
        assertTrue(v.reason().contains("at once"), v.reason());
    }

    @Test
    void aScaleTagChangesTheTopSpeed() {
        String standard = "t100-a150-g800-v3500-auto";
        double top = RunCheck.topSpeed(standard, List.of());
        assertEquals(3500 * Math.sqrt(3) / 40, top, 1e-9);
        assertEquals(top * 2, RunCheck.topSpeed(Physics.withScale(standard, 20), List.of()), 1e-9);
        assertEquals(standard, Physics.withScale(standard, Physics.STANDARD_UNITS_PER_BLOCK));
        List<Zone> pushed = List.of(Zone.push(0, 0, 0, 0, 1, 1, 1, new V3(0, 400, 0), List.of(), Zone.Filter.ANY));
        assertEquals(top + 10, RunCheck.topSpeed(standard, pushed), 1e-9);
    }
}
