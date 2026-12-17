package net.martipops.surf.core.replay;

import java.util.List;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.Tick;
import net.martipops.surf.core.Tracer;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;

/**
 * Re-simulates a recorded run (our own replays carry each step's yaw, pitch and buttons) through the same step the
 * game runs (core/Tick) with the physics it should have been run with, and checks each step lands where the
 * recording says. Positions are re-synced from the recording every step (so float rounding doesn't add up), the
 * velocity and the rest of the state are the simulation's own. A run made with other physics, another scale, a
 * speed or position hack, or edited frames lands somewhere else, step after step.
 *
 * <p>Start: the state after the frame before the run, its velocity from the move between the two frames before it
 * (less the half gravity a step ends with in the air). After a miss the velocity is taken from the frames again,
 * so one odd step (a lag correction) counts once, not for the rest of the run.
 */
public final class RunVerify {
    /** A step landing farther than this from its recorded position misses, units. */
    public static final double STEP_TOLERANCE = 0.5;
    /** A run passes with misses on at most this share of its steps, or MIN_MISSES, whichever is more. */
    public static final double MISS_SHARE = 0.01;
    public static final int MIN_MISSES = 3;
    private static final double MS_PER_SECOND = 1000;

    /**
     * Frames needed before the first step checked: the step starts from the frame before it, with the velocity of the
     * move into that frame.
     */
    public static final int SEED_FRAMES = 2;

    /**
     * steps compared; misses; the worst miss (units) and its frame; refused: why the recording couldn't be checked at
     * all (then it isn't ok), or null.
     */
    public record Result(int steps, int misses, double worst, int worstFrame, String refused) {
        public boolean ok() {
            return refused == null && steps > 0 && misses <= Math.max(MIN_MISSES, (int) (steps * MISS_SHARE));
        }

        static Result refuse(String why) {
            return new Result(0, 0, 0, -1, why);
        }
    }

    private RunVerify() {}

    /**
     * Frames in Minecraft blocks and axes (as uploaded), checking every step from frame from to frame to inclusive;
     * cfg the physics to hold it to; scale blocks per unit. A run that can't be checked step by step over all of that
     * window (fewer than SEED_FRAMES frames before from, frames missing before to, an empty window) is refused, not
     * passed: the result says why.
     */
    public static Result verify(List<RunReplay.Frame> frames, int from, int to, MoveConfig cfg, Tracer tracer, List<Zone> zones,
                                double scale) {
        if (from < SEED_FRAMES) return Result.refuse("the recording has fewer than " + SEED_FRAMES + " frames before the run");
        if (to < from) return Result.refuse("the recording has no steps to check");
        if (to >= frames.size()) return Result.refuse("the recording ends before the run does");
        double range = preciseRange(scale);
        for (int k = from - SEED_FRAMES; k <= to; k++) {
            RunReplay.Frame f = frames.get(k);
            if (Math.abs(f.x()) >= range || Math.abs(f.y()) >= range || Math.abs(f.z()) >= range) {
                return Result.refuse(String.format(java.util.Locale.ROOT,
                    "the run goes %.0f blocks from the world's centre: at this scale a recording is only precise enough to check within %.0f",
                    Math.max(Math.abs(f.x()), Math.max(Math.abs(f.y()), Math.abs(f.z()))), range));
            }
        }
        return check(frames, from, to, cfg, tracer, zones, scale);
    }

    /**
     * Recorded positions are floats (blocks): their spacing, which doubles at each power of two, must stay this many
     * times under STEP_TOLERANCE. A step is checked from one rounded frame to the next, so each rounding counts.
     */
    public static final double PRECISION_MARGIN = 4;
    /** Past any world there is: the range search stops here. */
    private static final double FARTHEST = 1 << 30;

    /**
     * How far from 0 (blocks, on any axis, exclusive) a recording at this scale (blocks per unit) can be checked: the
     * first power of two whose float spacing, in units, is past STEP_TOLERANCE / PRECISION_MARGIN. At 1:1 (40 units a
     * block) 32,768 blocks; a 1:4 placement a quarter of that. Until the physics runs in the file's own coordinates
     * (plan S1), a run farther out can't be verified, and is refused, not missed.
     */
    public static double preciseRange(double scale) {
        double room = STEP_TOLERANCE / PRECISION_MARGIN * scale;
        double r = 1;
        while (r < FARTHEST && Math.ulp((float) r) <= room) r *= 2;
        return r;
    }

    /** verify's step by step check, without its refusals (the tests: what a run past preciseRange would do). */
    static Result check(List<RunReplay.Frame> frames, int from, int to, MoveConfig cfg, Tracer tracer, List<Zone> zones, double scale) {
        MoveState s = new MoveState();
        resync(s, frames, from - 1, cfg, scale, tracer);
        int steps = 0, misses = 0, worstFrame = -1;
        double worst = 0;
        for (int k = from; k <= to; k++) {
            RunReplay.Frame f = frames.get(k);
            s.pos = pos(frames.get(k - 1), scale);
            Zone fired = Tick.step(s, input(f, cfg), cfg, tracer, zones, scale);
            // A reset to the last checkpoint: which one the client had isn't recorded, so a landing on any
            // checkpoint's destination is that teleport (RunCheck holds the run to touching them in order).
            if (fired != null && fired.toCheckpoint()) {
                Zone cp = checkpointAt(zones, pos(f, scale), scale);
                if (cp != null) s.pos = new V3(cp.destX(), cp.destY(), cp.destZ()).mul(1 / scale);
            }
            double miss = s.pos.sub(pos(f, scale)).length();
            steps++;
            if (miss > worst) {
                worst = miss;
                worstFrame = k;
            }
            if (miss > STEP_TOLERANCE) {
                misses++;
                resync(s, frames, k, cfg, scale, tracer);
            }
        }
        return new Result(steps, misses, worst, worstFrame, null);
    }

    /** The checkpoint whose destination is within STEP_TOLERANCE units of at (units), or null. */
    private static Zone checkpointAt(List<Zone> zones, V3 at, double scale) {
        for (Zone z : zones) {
            if (z.kind() == Zone.Kind.CHECKPOINT && new V3(z.destX(), z.destY(), z.destZ()).mul(1 / scale).sub(at).length() <= STEP_TOLERANCE) return z;
        }
        return null;
    }

    /** The input a frame records: keys at the config's key speed, the yaw and pitch, jump and duck. */
    static MoveInput input(RunReplay.Frame f, MoveConfig cfg) {
        int b = f.buttons();
        double fwd = ((b & RunReplay.Frame.FORWARD) != 0 ? 1 : 0) - ((b & RunReplay.Frame.BACK) != 0 ? 1 : 0);
        double side = ((b & RunReplay.Frame.RIGHT) != 0 ? 1 : 0) - ((b & RunReplay.Frame.LEFT) != 0 ? 1 : 0);
        return new MoveInput(fwd * cfg.keySpeed, side * cfg.keySpeed, f.yaw(), f.pitch(), (b & RunReplay.Frame.JUMP) != 0,
            (b & RunReplay.Frame.DUCK) != 0);
    }

    /**
     * The state after frame k, from the frames: position, the last move's velocity, ground, duck, jump held, and the
     * surface it rests on in the air (Movement.restingPlane; the seam fix works its plane out from the position itself,
     * so this is only the rampbug detector's "ridden").
     */
    private static void resync(MoveState s, List<RunReplay.Frame> frames, int k, MoveConfig cfg, double scale, Tracer tracer) {
        RunReplay.Frame f = frames.get(k);
        V3 vel = pos(f, scale).sub(pos(frames.get(k - 1), scale)).mul(1 / cfg.tickInterval());
        s.onGround = (f.buttons() & RunReplay.Frame.ON_GROUND) != 0;
        s.vel = s.onGround ? vel.withY(0) : vel.withY(vel.y - cfg.gravity * 0.5 * cfg.tickInterval());
        s.ducked = (f.buttons() & RunReplay.Frame.DUCK) != 0;
        s.jumpHeld = (f.buttons() & RunReplay.Frame.JUMP) != 0;
        s.baseVel = V3.ZERO;
        s.pushed = false;
        s.pos = pos(f, scale);
        s.stamina = cfg.stamina ? stamina(frames, k, cfg.tickInterval()) : 0;
        s.lastPlane = s.onGround ? null : Movement.restingPlane(s, cfg, tracer);
    }

    /**
     * Stamina after frame k: what the last jump in the frames left (a jump step is one that leaves the ground with
     * jump held), or none if no jump is recent enough to matter.
     */
    private static double stamina(List<RunReplay.Frame> frames, int k, double dt) {
        int lookBack = (int) Math.ceil(Movement.staminaAfterJump(0) / MS_PER_SECOND / dt);
        for (int j = k; j >= 1 && j >= k - lookBack; j--) {
            int now = frames.get(j).buttons(), before = frames.get(j - 1).buttons();
            boolean left = (before & RunReplay.Frame.ON_GROUND) != 0 && (now & RunReplay.Frame.ON_GROUND) == 0;
            if (left && (now & RunReplay.Frame.JUMP) != 0) return Movement.staminaAfterJump((k - j) * dt);
        }
        return 0;
    }

    private static V3 pos(RunReplay.Frame f, double scale) {
        return new V3(f.x(), f.y(), f.z()).mul(1 / scale);
    }
}
