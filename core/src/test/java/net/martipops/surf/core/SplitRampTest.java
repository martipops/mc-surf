package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.martipops.surf.core.replay.RunReplay;
import net.martipops.surf.core.replay.RunVerify;
import org.junit.jupiter.api.Test;

/**
 * A check that doesn't trust the rampbug detector (review of 2026-12-14: it only looks at steps that start riding a
 * plane at 200 u/s or more). A straight ramp cut into aligned pieces is the same surface as the ramp whole, so every
 * step a surfer takes over it must come out as over the whole one: seeded starts at any speed (slow ones too),
 * riding from the start or landing on it first (no plane from the step before), hands off or holding into it. Each
 * step starts from the whole ramp's state and is taken on both, so rounding can't build up (a slow surfer holding
 * into a ramp is chaotic: 1e-7 u becomes 1 u in 30 steps) and any seam shows in the step it acts.
 */
class SplitRampTest {
    private static final double S = 1.0 / 40;
    private static final int RAMPS = 12, STARTS = 40, TICKS = 90;
    private static final long SEED = 20261214L;
    /** Blocks: piece lengths, the ramp's length, base width and height. */
    private static final double MIN_PIECE = 0.5, MAX_PIECE = 3, LENGTH = 120, WIDTH = 10, HEIGHT = 6;
    /** How far one step may come out apart: rounding only (units, units per second). */
    private static final double SAME_POS = 1e-6, SAME_VEL = 1e-4;

    @Test
    void aRampCutIntoAlignedPiecesIsTheSameRampAtAnySpeed() {
        String fixed = compare(false);
        assertTrue(fixed == null, "a step over the cut ramp came out unlike the whole one (" + fixed + ")");
        // The control: CS:S's own seams catch, and this check must see it.
        assertTrue(compare(true) != null, "with CS:S rampbugs the cut ramp differs somewhere");
    }

    /** Null if every step over the cut ramp came out as over the whole one, else the worst step. */
    private static String compare(boolean css) {
        Random rnd = new Random(SEED);
        double worst = 0;
        String worstWhat = "none";
        int touching = 0;
        for (int r = 0; r < RAMPS; r++) {
            double yaw = rnd.nextDouble() * Math.PI * 2;
            V3 dir = new V3(Math.cos(yaw), 0, Math.sin(yaw));
            V3 origin = new V3(rnd.nextInt(200) - 100, rnd.nextInt(40), rnd.nextInt(200) - 100);
            BrushSet whole = new BrushSet(), split = new BrushSet();
            whole.add(RampSeamTest.prism(origin, origin.addScaled(dir, LENGTH), dir, WIDTH, HEIGHT).withId(1, 0));
            long id = 1;
            for (double at = 0; at < LENGTH; ) {
                double len = Math.min(LENGTH - at, MIN_PIECE + rnd.nextDouble() * (MAX_PIECE - MIN_PIECE));
                split.add(RampSeamTest.prism(origin.addScaled(dir, at), origin.addScaled(dir, at + len), dir, WIDTH, HEIGHT).withId(id++, 0));
                at += len;
            }
            Tracer tw = new Tracer(whole, Tracer.NO_BLOCKS, S), ts = new Tracer(split, Tracer.NO_BLOCKS, S);
            for (int k = 0; k < STARTS; k++) {
                long seed = rnd.nextLong();
                Random run = new Random(seed);
                MoveConfig c = MoveConfig.surf();
                c.cssRampbugs = css;
                boolean left = run.nextBoolean();
                V3 side = V3.UP.cross(dir).normalized().mul(left ? 1 : -1);
                double slope = Math.atan2(HEIGHT, WIDTH / 2);
                V3 n = side.mul(Math.sin(slope)).add(new V3(0, Math.cos(slope), 0)).normalized();
                MoveState s = start(run, origin, dir, side, n);
                boolean hold = run.nextBoolean();
                for (int i = 0; i < TICKS; i++) {
                    double look = Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90;
                    double rad = Math.toRadians(look);
                    V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                    double key = hold ? (right.dot(new V3(-n.x, 0, -n.z)) > 0 ? c.keySpeed : -c.keySpeed) : 0;
                    MoveInput in = new MoveInput(0, key, look, 0, false, false);
                    MoveState cut = s.copy();
                    Movement.step(s, in, c, tw);
                    Movement.step(cut, in, c, ts);
                    if (s.lastPlane != null) touching++;
                    double dp = s.pos.sub(cut.pos).length(), dv = s.vel.sub(cut.vel).length();
                    double off = Math.max(dp / SAME_POS, dv / SAME_VEL);
                    if (off > worst) {
                        worst = off;
                        worstWhat = String.format(java.util.Locale.ROOT, "ramp %d seed %d tick %d: %.3g u, %.3g u/s apart; whole %s v %s ground %s plane %s,"
                            + " cut %s v %s ground %s plane %s", r, seed, i, dp, dv, s.pos, s.vel, s.onGround, s.lastPlane, cut.pos, cut.vel,
                            cut.onGround, cut.lastPlane);
                    }
                }
            }
        }
        assertTrue(touching > RAMPS * STARTS * TICKS / 4, "the surfers spent most steps on the ramp: " + touching);
        return worst <= 1 ? null : worstWhat;
    }

    /**
     * The server re-simulates a run from its recording, rebuilding the state from positions at the start and after a
     * miss (RunVerify), so a step must not depend on anything a recording can't carry. The seam fix used the plane
     * touched in the step before, and a run that left a ramp over a gap parted from the client by 21 u (review
     * recheck, 2026-12-14). Ramps cut into pieces with random gaps (up to a block, wider than the hull) and lips (up
     * to 2 u, what the fix slips), surfed through the client's tick from seeded starts: every step taken again with
     * that plane wiped comes out the same to the bit, and the server accepts every run.
     */
    @Test
    void stepsDependOnlyOnWhatARecordingCarries() {
        Random rnd = new Random(SEED + 1);
        int nudged = 0, runs = 0;
        for (int r = 0; r < GAP_RAMPS; r++) {
            double yaw = rnd.nextDouble() * Math.PI * 2;
            V3 dir = new V3(Math.cos(yaw), 0, Math.sin(yaw));
            V3 origin = new V3(rnd.nextInt(200) - 100, rnd.nextInt(40), rnd.nextInt(200) - 100);
            BrushSet set = new BrushSet();
            long id = 1;
            for (double at = 0; at < LENGTH; ) {
                double len = Math.min(LENGTH - at, MIN_PIECE + rnd.nextDouble() * (MAX_PIECE - MIN_PIECE));
                V3 lift = new V3(0, rnd.nextInt(3) == 0 ? rnd.nextDouble() * MAX_LIP * S : 0, 0);
                set.add(RampSeamTest.prism(origin.addScaled(dir, at).add(lift), origin.addScaled(dir, at + len).add(lift), dir, WIDTH, HEIGHT)
                    .withId(id++, 0));
                at += len + (rnd.nextInt(4) == 0 ? rnd.nextDouble() * MAX_GAP : 0);
            }
            Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
            for (int k = 0; k < GAP_STARTS; k++) {
                Random run = new Random(rnd.nextLong());
                MoveConfig c = MoveConfig.surf();
                V3 side = V3.UP.cross(dir).normalized().mul(run.nextBoolean() ? 1 : -1);
                double slope = Math.atan2(HEIGHT, WIDTH / 2);
                V3 n = side.mul(Math.sin(slope)).add(new V3(0, Math.cos(slope), 0)).normalized();
                MoveState s = start(run, origin, dir, side, n);
                boolean hold = run.nextBoolean();
                List<RunReplay.Frame> frames = new ArrayList<>();
                for (int i = 0; i < GAP_TICKS; i++) {
                    float look = (float) (Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90);
                    double rad = Math.toRadians(look);
                    V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                    double key = hold && i > 0 ? (right.dot(new V3(-n.x, 0, -n.z)) > 0 ? c.keySpeed : -c.keySpeed) : 0;
                    // A frame holds the state a step left and the keys of the next step (as the client records).
                    if (i > 0) {
                        MoveInput in = new MoveInput(0, key, look, 0, false, false);
                        // What a recording can't carry (the plane touched last) must not change the step.
                        MoveState blind = s.copy();
                        blind.lastPlane = null;
                        Tick.step(s, in, c, t, List.of(), S, null);
                        Tick.step(blind, in, c, t, List.of(), S, null);
                        assertTrue(same(s.pos, blind.pos) && same(s.vel, blind.vel) && s.onGround == blind.onGround,
                            "ramp " + r + " start " + k + " step " + i + ": the plane touched before changed the step: " + s.pos + " v " + s.vel
                                + " vs " + blind.pos + " v " + blind.vel);
                    }
                    V3 p = s.pos.mul(S);
                    int buttons = (key > 0 ? RunReplay.Frame.RIGHT : 0) | (key < 0 ? RunReplay.Frame.LEFT : 0)
                        | (s.onGround ? RunReplay.Frame.ON_GROUND : 0);
                    frames.add(new RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, look, 0, buttons));
                }
                nudged += s.rampbugFixes;
                runs++;
                var v = RunVerify.verify(frames, 2, frames.size() - 1, c, t, List.of(), S);
                assertTrue(v.ok(), "ramp " + r + " start " + k + ": the server refuses the run (" + v.misses() + " misses, worst " + v.worst()
                    + " u at frame " + v.worstFrame() + ")");
            }
        }
        assertTrue(nudged > runs / 4, "the seam fix was used along the way: " + nudged + " nudges in " + runs + " runs");
    }

    private static final int GAP_RAMPS = 10, GAP_STARTS = 30, GAP_TICKS = 60;

    /** The same to the bit. */
    private static boolean same(V3 a, V3 b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }
    /** Blocks: the widest gap between pieces; units: the highest lip. */
    private static final double MAX_GAP = 1, MAX_LIP = 2;

    /**
     * A seeded start: a point on the chosen slope, 50 to 3000 u/s along the ramp (either way, some down or up the
     * slope), either resting on the slope riding it or 1 to 30 u above it with no plane yet.
     */
    private static MoveState start(Random run, V3 origin, V3 dir, V3 side, V3 n) {
        double along = 10 + run.nextDouble() * (LENGTH - 40), in = 0.5 + run.nextDouble() * (WIDTH / 2 - 1.5);
        V3 onFace = origin.addScaled(dir, along).addScaled(side, in).add(new V3(0, HEIGHT - in * HEIGHT / (WIDTH / 2), 0)).mul(1 / S);
        V3 corner = new V3(n.x >= 0 ? -16 : 16, 0, n.z >= 0 ? -16 : 16);
        MoveState s = new MoveState();
        boolean riding = run.nextBoolean();
        s.pos = onFace.sub(corner).addScaled(n, riding ? 0.05 : 1 + run.nextDouble() * 29);
        double speed = 50 + run.nextDouble() * 2950;
        V3 downSlope = new V3(-n.x, 0, -n.z).normalized();
        s.vel = dir.mul(run.nextBoolean() ? 1 : -1).addScaled(downSlope, run.nextDouble() - 0.5).normalized().mul(speed);
        s.lastPlane = riding ? n : null;
        return s;
    }
}
