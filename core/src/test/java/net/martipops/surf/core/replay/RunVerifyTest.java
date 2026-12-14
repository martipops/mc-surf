package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.Tick;
import net.martipops.surf.core.Tracer;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import org.junit.jupiter.api.Test;

class RunVerifyTest {
    private static final double S = 1.0 / 40;
    private static final int STEPS = 1500;
    /** A strafe every this many steps, turning this many degrees a step: bunnyhopping in circles over a floor. */
    private static final int STRAFE_STEPS = 40;
    private static final double TURN = 2.5;
    private static final int STAND_STEPS = 5;

    /** Surf physics with auto bunnyhop, so the run spends most steps in the air, where the air acceleration tells. */
    private static MoveConfig hopping() {
        MoveConfig c = MoveConfig.surf();
        c.autoBhop = true;
        return c;
    }

    private static Tracer world(double scale) {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, 0, 0, -500, -1, -500, 500, 0, 500));
        // A wall to run into now and then.
        b.add(Brush.box(2, 0, 0, 30, 0, -500, 31, 20, 500));
        return new Tracer(b, Tracer.NO_BLOCKS, scale);
    }

    /** A run as the client records it: each step's position (float blocks), yaw, pitch and buttons. */
    private static List<RunReplay.Frame> record(MoveConfig cfg, double scale) {
        return record(cfg, scale, List.of(), null);
    }

    /** As above, through these zones, with this as the run's last checkpoint (the client passes it to Tick). */
    private static List<RunReplay.Frame> record(MoveConfig cfg, double scale, List<Zone> zones, Zone checkpoint) {
        Tracer t = world(scale);
        MoveState s = new MoveState();
        s.onGround = true;
        List<RunReplay.Frame> frames = new ArrayList<>();
        double yaw = 0;
        for (int i = 0; i < STEPS; i++) {
            boolean right = (i / STRAFE_STEPS) % 2 == 0;
            yaw += right ? TURN : -TURN;
            // Standing still first (as a recording starts in the start zone), so the first jump has a frame before it.
            boolean standing = i < STAND_STEPS;
            MoveInput in = standing ? new MoveInput(0, 0, (float) yaw, 0, false, false)
                : new MoveInput(i < STRAFE_STEPS ? cfg.keySpeed : 0, right ? cfg.keySpeed : -cfg.keySpeed, (float) yaw, 0, true, false);
            Tick.step(s, in, cfg, t, zones, scale, checkpoint);
            V3 p = s.pos.mul(scale);
            int b = (in.forwardMove() > 0 ? RunReplay.Frame.FORWARD : 0) | (in.sideMove() > 0 ? RunReplay.Frame.RIGHT : 0)
                | (in.sideMove() < 0 ? RunReplay.Frame.LEFT : 0) | (in.jump() ? RunReplay.Frame.JUMP : 0)
                | (s.onGround ? RunReplay.Frame.ON_GROUND : 0);
            frames.add(new RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, (float) yaw, 0, b));
        }
        return frames;
    }

    @Test
    void aRecordingTooShortToCheckIsRefusedNotPassed() {
        MoveConfig cfg = hopping();
        List<RunReplay.Frame> run = record(cfg, S);
        Tracer t = world(S);
        // One frame (the review's case: it used to throw), and a run starting before two seed frames.
        RunVerify.Result one = RunVerify.verify(run.subList(0, 1), 0, 0, cfg, t, List.of(), S);
        assertFalse(one.ok());
        assertNotNull(one.refused());
        RunVerify.Result early = RunVerify.verify(run, 1, 40, cfg, t, List.of(), S);
        assertFalse(early.ok(), "no clamping past the first step: it's refused");
        // Two frames with the ranked window ending before frame 2: used to be zero steps, ok.
        RunVerify.Result empty = RunVerify.verify(run.subList(0, 2), 0, 1, cfg, t, List.of(), S);
        assertFalse(empty.ok());
        assertEquals(0, empty.steps());
        // An empty window, and one running past the frames.
        assertFalse(RunVerify.verify(run, 10, 9, cfg, t, List.of(), S).ok(), "no steps");
        assertFalse(RunVerify.verify(run.subList(0, 20), 2, 40, cfg, t, List.of(), S).ok(), "frames missing before the end");
        // Two seed frames and one step is the least that's checked.
        RunVerify.Result least = RunVerify.verify(run, 2, 2, cfg, t, List.of(), S);
        assertNull(least.refused());
        assertEquals(1, least.steps());
        assertTrue(least.ok());
    }

    @Test
    void aShortUploadDecodedThenVerifiedIsRefusedWithoutThrowing() {
        // Any v1 the upload decoder accepts must get an answer from the verifier, not an exception.
        MoveConfig cfg = hopping();
        List<RunReplay.Frame> run = record(cfg, S);
        for (int n = 1; n <= 4; n++) {
            for (int start = 0; start < n; start++) {
                for (int ticks = 0; ticks <= n - start; ticks++) {
                    var h = new RunReplay.Header("m", "", "p", new java.util.UUID(0, 0), 0, "surf", "normal", cfg.tickRate, 150, ticks, start);
                    RunReplay up;
                    try {
                        up = RunReplay.decodeUpload(new RunReplay(h, run.subList(0, n), List.of()).encode());
                    } catch (java.io.IOException refusedByTheDecoder) {
                        assertTrue(ticks == 0, "only an empty run is the decoder's to refuse: " + refusedByTheDecoder.getMessage());
                        continue;
                    }
                    RunVerify.Result r = RunVerify.verify(up.frames(), up.header().startFrame(), up.endFrame(), cfg, world(S), List.of(), S);
                    if (start < RunVerify.SEED_FRAMES || ticks == 0) assertFalse(r.ok(), n + " frames from " + start + ", " + ticks + " ticks");
                    else assertEquals(ticks, r.steps(), "every step checked");
                }
            }
        }
    }

    @Test
    void aCustomPhysicsRunReproducesUnderWhatItsTagNames() {
        // Low gravity, more air acceleration and a scale of 20: the server reads them back from the run's tag.
        net.martipops.surf.core.Physics custom = new net.martipops.surf.core.Physics(1000.0 / 15.0, 300, 300, 400, 3500, true);
        String tag = net.martipops.surf.core.Physics.withScale(custom.tag(false), 20);
        MoveConfig played = custom.apply(MoveConfig.surf(), false);
        double scale = 1 / net.martipops.surf.core.Physics.unitsPerBlock(tag);
        List<RunReplay.Frame> run = record(played, scale);
        MoveConfig named = net.martipops.surf.core.Physics.parse(tag).apply(MoveConfig.surf(), false);
        named.tickRate = played.tickRate; // the server takes the run's own (the tag rounds it)
        RunVerify.Result r = RunVerify.verify(run, 2, run.size() - 1, named, world(scale), List.of(), scale);
        assertTrue(r.ok() && r.misses() == 0, r.toString());
        // The standard physics don't reproduce it.
        MoveConfig standard = hopping();
        assertFalse(RunVerify.verify(run, 2, run.size() - 1, standard, world(S), List.of(), S).ok());
    }

    @Test
    void anHonestRunReproduces() {
        MoveConfig cfg = hopping();
        List<RunReplay.Frame> run = record(cfg, S);
        RunVerify.Result r = RunVerify.verify(run, 2, run.size() - 1, cfg, world(S), List.of(), S);
        // Mostly in the air, where any physics difference tells.
        long air = run.stream().filter(f -> (f.buttons() & RunReplay.Frame.ON_GROUND) == 0).count();
        assertTrue(air > STEPS * 0.9, "airborne steps " + air);
        assertTrue(r.ok(), r.toString());
        assertEquals(0, r.misses(), r.toString());
        // Only float rounding of the recorded positions (stamina comes back from the last jump in the frames).
        assertTrue(r.worst() < 0.05, r.toString());
        assertTrue(r.worst() < 0.05, r.toString());
    }

    @Test
    void otherPhysicsOrAnotherScaleDont() {
        MoveConfig cfg = hopping();
        // Recorded with lower gravity (longer hops), checked against the standard. (Air acceleration barely shows in
        // slow strafing: the 30 u/s wish speed caps the gain long before it does.)
        MoveConfig light = cfg.copy();
        light.gravity = cfg.gravity * 0.75;
        List<RunReplay.Frame> cheat = record(light, S);
        RunVerify.Result r = RunVerify.verify(cheat, 2, cheat.size() - 1, cfg, world(S), List.of(), S);
        assertFalse(r.ok(), r.toString());
        // Recorded at 20 units a block (twice as fast in blocks), checked at 40.
        double half = 1.0 / 20;
        List<RunReplay.Frame> scaled = record(cfg, half);
        r = RunVerify.verify(scaled, 2, scaled.size() - 1, cfg, world(S), List.of(), S);
        assertFalse(r.ok(), r.toString());
    }

    @Test
    void aResetToTheLastCheckpointReproduces() {
        MoveConfig cfg = hopping();
        // A reset (to the last checkpoint, else far away) where the run passes at step RESET_STEP; the checkpoint
        // puts you back at the origin.
        RunReplay.Frame at = record(cfg, S).get(RESET_STEP);
        Zone reset = new Zone(0, at.x() - RESET_HALF, at.y() - RESET_HALF, at.z() - RESET_HALF, at.x() + RESET_HALF, at.y() + RESET_HALF,
            at.z() + RESET_HALF, FAR, 0, FAR, 0, Zone.Kind.TELEPORT, Zone.TO_CHECKPOINT);
        Zone cp = new Zone(0, -1, 0, -1, 1, 2, 1, 0, 0, 0, 0, Zone.Kind.CHECKPOINT, 1);
        List<Zone> zones = List.of(reset, cp);
        List<RunReplay.Frame> run = record(cfg, S, zones, cp);
        boolean jumped = false;
        for (int i = 1; i < run.size(); i++) {
            RunReplay.Frame a = run.get(i - 1), b = run.get(i);
            jumped |= Math.hypot(b.x() - a.x(), b.z() - a.z()) > RESET_HALF && Math.abs(b.x()) < RESET_HALF && Math.abs(b.z()) < RESET_HALF;
        }
        assertTrue(jumped, "the run was sent back to the checkpoint");
        RunVerify.Result r = RunVerify.verify(run, 2, run.size() - 1, cfg, world(S), zones, S);
        assertEquals(0, r.misses(), r.toString());
    }

    private static final int RESET_STEP = 300;
    private static final double RESET_HALF = 0.5, FAR = 400;

    @Test
    void oneOddStepCountsOnce() {
        MoveConfig cfg = hopping();
        List<RunReplay.Frame> run = new ArrayList<>(record(cfg, S));
        // A lag correction: from step 700 on, everything 3 units over.
        double shift = 3 * S;
        for (int i = 700; i < run.size(); i++) {
            RunReplay.Frame f = run.get(i);
            run.set(i, new RunReplay.Frame((float) (f.x() + shift), f.y(), f.z(), f.yaw(), f.pitch(), f.buttons()));
        }
        RunVerify.Result r = RunVerify.verify(run, 2, run.size() - 1, cfg, world(S), List.of(), S);
        assertTrue(r.ok(), r.toString());
        assertTrue(r.misses() >= 1 && r.misses() <= 2, r.toString());
    }
}
