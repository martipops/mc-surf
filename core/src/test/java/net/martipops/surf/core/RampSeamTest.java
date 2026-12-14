package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Seams between ramp pieces (spline pieces, an imported ramp split into brushes) must not catch the hull: that is a
 * "rampbug", a surfer stopped dead mid-ramp. See docs/physics.md section 15.
 */
class RampSeamTest {
    private static final double S = 1.0 / 40;
    private static final double TICKS_2S = 133;

    /** Surfs along +X on the +Z slope of whatever ramp; returns {lowest speed seen, final speed, ticks on the ramp}. */
    /** intoRamp: the side key toward the ridge, -400 (A) on a +Z slope, +400 (D) on a -Z slope. */
    private static double[] surf(BrushSet set, double startZ, double surfaceAtStart, double speed, boolean steer, int intoRamp) {
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = new MoveState();
        s.pos = new V3(1 / S, surfaceAtStart / S, startZ / S);
        s.vel = new V3(speed, 0, 0);
        double lowest = Double.MAX_VALUE;
        int on = 0;
        for (int i = 0; i < TICKS_2S; i++) {
            double yaw = -90;
            // Minecraft yaw facing the velocity: forward = (-sin yaw, cos yaw), so yaw = atan2(vz, vx) - 90.
            if (steer) yaw = Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90;
            // Hold A (toward the ridge) only while drifting away from it, along the ramp's outward normal: how a
            // surfer holds a line on a ramp that bends away.
            boolean drifting = s.lastPlane == null || s.vel.x * s.lastPlane.x + s.vel.z * s.lastPlane.z > 0;
            Movement.step(s, new MoveInput(0, drifting ? intoRamp : 0, yaw, 0, false, false), c, t);
            lowest = Math.min(lowest, s.vel.horizontalLength());
            if (s.lastPlane != null && s.lastPlane.y > 0.05 && s.lastPlane.y < 0.7 && !s.onGround) on++;
        }
        return new double[] {lowest, s.vel.horizontalLength(), on};
    }

    @Test
    void aStraightRampCutIntoPiecesDoesNotStopTheSurfer() {
        BrushSet set = new BrushSet();
        long id = 1;
        // 1-block pieces, a ramp 8 wide and 5 high along X (51 degrees), ridge at z = 4.
        for (int x = -2; x < 120; x++) set.add(Shapes.surfRamp(x, 0, 0, x + 1, 5, 8, true, 0).withId(id++, 0));
        // Start on the +Z slope (z > 4), the hull's ridge-side bottom edge just above the surface.
        double z = 6, edge = z - 16 * S, surface = 5 - 5.0 / 4 * (edge - 4) + 0.02;
        double[] r = surf(set, z, surface, 1500, false, -400);
        assertTrue(r[0] > 1450, "never slowed at a seam: lowest " + r[0]);
        assertTrue(r[2] > TICKS_2S * 0.9, "stayed on the ramp: " + r[2]);
    }

    /**
     * Surfs a straight ramp at yaw degrees cut into 2-block pieces, the second piece of each pair raised by lift
     * blocks (a lip); returns {lowest speed, ticks on the ramp}.
     */
    private static final int DIAGONAL_TICKS = 45;

    /** A symmetric ramp prism from ridge point a to b (base width, ridge height above the base) as a hull of its 6 corners. */
    static Brush prism(V3 a, V3 b, V3 dir, double width, double height) {
        V3 side = V3.UP.cross(dir).normalized().mul(width / 2);
        List<V3> pts = new ArrayList<>();
        for (V3 p : new V3[] {a, b}) {
            pts.add(p.add(new V3(0, height, 0)));
            pts.add(p.add(side));
            pts.add(p.sub(side));
        }
        return Brush.hull(0, 0, 0, pts);
    }

    private static double[] diagonal(double yawDegrees, double lift, boolean css) {
        double yaw = Math.toRadians(yawDegrees);
        V3 dir = new V3(Math.cos(yaw), 0, Math.sin(yaw));
        BrushSet set = new BrushSet();
        long id = 1;
        for (int i = 0; i < 60; i++) {
            V3 a = dir.mul(i * 2.0).add(new V3(0, i % 2 == 1 ? lift : 0, 0)), b = dir.mul(i * 2.0 + 2);
            b = b.add(new V3(0, a.y, 0));
            set.add(prism(a, b, dir, 10, 6).withId(id++, 0));
        }
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        c.cssRampbugs = css;
        // On the left slope (normal toward dir x up), 2 blocks in from the ridge, the hull's low corner just off it.
        V3 side = V3.UP.cross(dir).normalized();
        double slope = Math.atan2(6, 5);
        V3 n = side.mul(Math.sin(slope)).add(new V3(0, Math.cos(slope), 0)).normalized();
        V3 onFace = dir.mul(4).add(side.mul(2)).add(new V3(0, 6 - 2 * 6 / 5.0, 0)).mul(1 / S);
        V3 corner = new V3(n.x >= 0 ? -16 : 16, 0, n.z >= 0 ? -16 : 16);
        MoveState s = new MoveState();
        s.pos = onFace.sub(corner).addScaled(n, 0.1);
        s.vel = dir.mul(1500);
        s.lastPlane = n;
        double lowest = Double.MAX_VALUE;
        int on = 0, marked = 0;
        // The game's step (core/Tick) watched by the in-game rampbug detector, as ClientPhysics runs it.
        RampbugDetector detector = new RampbugDetector(c, S);
        // Holding into the ramp while drifting off it, as a surfer holds a line (and as surf() does).
        for (int i = 0; i < DIAGONAL_TICKS; i++) {
            double look = Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90;
            double rad = Math.toRadians(look);
            V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
            boolean drifting = s.vel.x * n.x + s.vel.z * n.z > 0;
            double key = !drifting ? 0 : right.dot(new V3(-n.x, 0, -n.z)) > 0 ? c.keySpeed : -c.keySpeed;
            Tick.step(s, new MoveInput(0, key, look, 0, false, false), c, t, List.of(), S, null, detector, i);
            lowest = Math.min(lowest, s.vel.length());
            if (s.lastPlane != null && s.lastPlane.y > 0.05 && s.lastPlane.y < 0.7 && !s.onGround) on++;
            if ((s.marks & Marks.DETECTOR) != 0) marked++;
        }
        return new double[] {lowest, on, marked};
    }

    @Test
    void aLipUnderTwoUnitsIsSlippedOver() {
        // A diagonal ramp in pieces, every other one 0.8 u (0.02 blocks) higher: a lip the seam fix nudges over, which
        // CS:S doesn't. A 4 u lip is really there and stays one.
        double[] small = diagonal(38, 0.02, false), smallCss = diagonal(38, 0.02, true), tall = diagonal(38, 0.1, false);
        assertTrue(small[0] > 1450, "a 0.8 u lip doesn't stop the surfer: lowest " + small[0]);
        assertTrue(small[1] >= DIAGONAL_TICKS - 1, "stayed on the ramp: " + small[1]);
        assertTrue(smallCss[0] < 1450, "\"CS:S rampbugs\" keeps CS:S's catch on the lip: lowest " + smallCss[0]);
        // The in-game detector marks the catch for run history, and has nothing to mark once it's fixed.
        assertTrue(smallCss[2] > 0, "the detector marked CS:S's catch");
        assertEquals(0, small[2], "nothing to mark with the fix on");
        assertTrue(tall[0] < 1400, "a 4 u lip is real and still costs speed: lowest " + tall[0]);
    }

    @Test
    void aCurvedSplineRampKeepsTheSurferMoving() {
        List<V3> ridge = new ArrayList<>();
        // A gentle bend: 100 blocks along X curving 20 blocks toward -Z, ridge 6 above the base.
        for (int i = 0; i <= 5; i++) {
            double x = i * 20;
            ridge.add(new V3(x, 6, 4 - 20 * Math.pow(i / 5.0, 2)));
        }
        BrushSet set = new BrushSet();
        long id = 1;
        for (Brush b : Shapes.spline(ridge, 10, 6, 0)) set.add(b.withId(id++, 0));
        // Start on the inner (-Z) slope, the side facing the bend's centre: there the ramp pushes the surfer round
        // (on the outer side it curves away, and a surfer falls off it, in CS:S too).
        double z = 2, edge = z + 16 * S, surface = 6 - 6.0 / 5 * (4 - edge) + 0.02;
        double[] r = surf(set, z, surface, 1500, true, 400);
        assertTrue(r[0] > 1200, "no dead stop on the curve's seams: lowest " + r[0] + ", final " + r[1]);
        assertTrue(r[2] > TICKS_2S * 0.8, "followed the curve on the ramp: " + r[2] + " ticks");
    }

    @Test
    void generatorRampsKeepTheSurferMoving() {
        // The same bend built by the core generator: spline nodes along it, 10 wide and 6 high.
        net.martipops.surf.core.gen.Graph g = new net.martipops.surf.core.gen.Graph();
        for (int i = 0; i <= 5; i++) {
            g.put(net.martipops.surf.core.gen.Node.at(i + 1, new V3(i * 20, 6, 4 - 20 * Math.pow(i / 5.0, 2)),
                net.martipops.surf.core.gen.Node.Kind.SPLINE).withSize(10, 6));
            if (i > 0) g.link(i, i + 1);
        }
        BrushSet set = new BrushSet();
        long id = 1;
        for (List<Brush> ramp : g.generate().values()) for (Brush b : ramp) set.add(b.withId(id++, 0));
        double z = 2, edge = z + 16 * S, surface = 6 - 6.0 / 5 * (4 - edge) + 0.02;
        double[] r = surf(set, z, surface, 1500, true, 400);
        assertTrue(r[0] > 1200, "no dead stop on the generated seams and joints: lowest " + r[0] + ", final " + r[1]);
        assertTrue(r[2] > TICKS_2S * 0.8, "followed the curve on the ramp: " + r[2] + " ticks");

        // And straight line nodes, a joint every 10 blocks, kinked a little at each: the mitres hold.
        g = new net.martipops.surf.core.gen.Graph();
        for (int i = 0; i <= 12; i++) {
            g.put(net.martipops.surf.core.gen.Node.at(i + 1, new V3(i * 10, 5, 4 + (i % 2) * 0.3), net.martipops.surf.core.gen.Node.Kind.LINE));
            if (i > 0) g.link(i, i + 1);
        }
        set = new BrushSet();
        for (List<Brush> ramp : g.generate().values()) for (Brush b : ramp) set.add(b.withId(id++, 0));
        z = 6;
        edge = z - 16 * S;
        surface = 5 - 5.0 / 4 * (edge - 4) + 0.02;
        r = surf(set, z, surface, 1500, false, -400);
        assertTrue(r[0] > 1400, "never slowed at a mitred joint: lowest " + r[0]);
        assertTrue(r[2] > TICKS_2S * 0.9, "stayed on the ramp: " + r[2]);
    }

    /** A box in units (corner a to corner b) as a brush at scale S. */
    private static Brush unitBox(long id, double ax, double ay, double az, double bx, double by, double bz) {
        return Brush.box(id, 0, 0, ax * S, ay * S, az * S, bx * S, by * S, bz * S);
    }

    /**
     * The seam fix slips past seams only: a low freestanding box met at a glance is real, and the nudge that would
     * clear it must not jump the hull through the corner of another brush beside it (review of 2026-12-14: the
     * nudge was tried from the moved start without sweeping there, and without asking whether the hit was a seam).
     */
    @Test
    void theSeamFixNeverSlipsPastARealObstacleOrThroughAnotherBrush() {
        // With the second box (its corner is in the nudge's path) and without it (only the seam check stops the nudge).
        for (int k = 0; k < 4; k++) {
            boolean css = k % 2 == 1, corner = k < 2;
            BrushSet set = new BrushSet();
            set.add(unitBox(1, 17, -10, -100, 17.125, 0.2, 100));
            if (corner) set.add(unitBox(2, -30, -10, -30, -16.05, 100, -15.90));
            Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
            MoveConfig c = MoveConfig.surf();
            c.cssRampbugs = css;
            MoveState s = new MoveState();
            s.vel = new V3(200, 0, 300);
            double r13 = Math.sqrt(13);
            s.lastPlane = new V3(-2.4 / r13, 0.6, 1.6 / r13);
            Movement.step(s, MoveInput.NONE, c, t);
            assertEquals(0, s.rampbugFixes, "no seam nudge (CS:S rampbugs " + css + ")");
            assertTrue(s.pos.x + Movement.HULL_MAXS.x <= 17 + 1e-6, "the hull stopped at the low box: x " + s.pos.x);
            assertEquals(0, s.vel.x, 1e-9, "and lost its speed into it");
        }
    }

    /**
     * A real lip on a ramp (a seam the fix slips past) with the corner of a box beside the hull's top edge: the
     * nudge that clears the lip would pass through the corner and end clear of the box, so it may not be taken.
     */
    @Test
    void theSeamNudgeIsSweptAndStopsAtABrushInTheWay() {
        double[] free = lipBesideBox(false), boxed = lipBesideBox(true);
        assertTrue(free[1] > 0, "control: without the box the nudge slips past the lips (" + free[1] + " nudges)");
        assertEquals(0, boxed[1], "with the box's corner in the way: no nudge");
        assertTrue(boxed[0] < free[0], "so the lip catches: lowest " + boxed[0] + " vs " + free[0] + " u/s");
    }

    /**
     * A ramp along +X in 2-block pieces, every other one 0.02 blocks higher, surfed at 1500 u/s from the left slope,
     * hands off, to the first lips. Returns {lowest speed, nudges taken}.
     */
    private static double[] lipBesideBox(boolean box) {
        V3 dir = new V3(1, 0, 0);
        BrushSet set = new BrushSet();
        long id = 1;
        for (int i = 0; i < 30; i++) {
            V3 a = dir.mul(i * 2.0).add(new V3(0, i % 2 == 1 ? 0.02 : 0, 0)), b = dir.mul(i * 2.0 + 2).add(new V3(0, a.y, 0));
            set.add(prism(a, b, dir, 10, 6).withId(id++, 0));
        }
        V3 side = V3.UP.cross(dir).normalized();
        double slope = Math.atan2(6, 5);
        V3 n = side.mul(Math.sin(slope)).add(new V3(0, Math.cos(slope), 0)).normalized();
        V3 lo = new V3(n.x >= 0 ? -16 : 16, 0, n.z >= 0 ? -16 : 16);
        V3 onFace = dir.mul(1).add(side.mul(2)).add(new V3(0, 6 - 2 * 6 / 5.0, 0)).mul(1 / S);
        MoveState s = new MoveState();
        s.pos = onFace.sub(lo).addScaled(n, 0.05);
        s.vel = dir.mul(1500);
        s.lastPlane = n;
        if (box) {
            // The nudge moves the hull up (n.y) and away from the ridge (n.z < 0). A box over the hull's ridge-side
            // top edge, BOX_GAP above it and reaching BOX_OVERLAP over it: the nudge's path crosses its corner, but
            // a 1 u nudge ends clear of it (moved more than BOX_OVERLAP away from the ridge).
            double top = s.pos.y + Movement.HULL_MAXS.y, edge = s.pos.z + Movement.HULL_MAXS.z;
            set.add(unitBox(id, s.pos.x - 200, top + BOX_GAP, edge - BOX_OVERLAP, s.pos.x + 3000, top + 400, edge + 400));
        }
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        double lowest = Double.MAX_VALUE;
        for (int i = 0; i < BOX_TICKS; i++) {
            Movement.step(s, new MoveInput(0, 0, -90, 0, false, false), c, t);
            lowest = Math.min(lowest, s.vel.length());
        }
        return new double[] {lowest, s.rampbugFixes};
    }

    /**
     * Client and server agree on the seam fix: a run recorded as the client plays it (Tick.step, frames of float
     * blocks) over lipped seams, using the nudge, re-simulates on the server (RunVerify) with no step off, started
     * from any frame: the verifier rebuilds the surface the client was riding (review of 2026-12-14: it started
     * with none, and missed by 1.7 u on the step after).
     */
    @Test
    void aRunUsingTheSeamFixReproducesOnTheServerFromAnyFrame() {
        for (double yawDeg : new double[] {0, 38}) {
            double yawR = Math.toRadians(yawDeg);
            V3 dir = new V3(Math.cos(yawR), 0, Math.sin(yawR));
            BrushSet set = new BrushSet();
            long id = 1;
            for (int i = 0; i < 60; i++) {
                V3 a = dir.mul(i * 2.0).add(new V3(0, i % 2 == 1 ? 0.02 : 0, 0)), b = dir.mul(i * 2.0 + 2).add(new V3(0, a.y, 0));
                set.add(prism(a, b, dir, 10, 6).withId(id++, 0));
            }
            Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
            MoveConfig c = MoveConfig.surf();
            V3 side = V3.UP.cross(dir).normalized();
            double slope = Math.atan2(6, 5);
            V3 n = side.mul(Math.sin(slope)).add(new V3(0, Math.cos(slope), 0)).normalized();
            V3 corner = new V3(n.x >= 0 ? -16 : 16, 0, n.z >= 0 ? -16 : 16);
            MoveState s = new MoveState();
            s.pos = dir.mul(4).add(side.mul(2)).add(new V3(0, 6 - 2 * 6 / 5.0, 0)).mul(1 / S).sub(corner).addScaled(n, 0.1);
            s.vel = dir.mul(1500);
            List<net.martipops.surf.core.replay.RunReplay.Frame> frames = new ArrayList<>();
            for (int i = 0; i < DIAGONAL_TICKS + 2; i++) {
                // Two frames hovering first: a recording has frames before the run, the verifier starts from them.
                boolean go = i >= 2;
                float look = (float) (Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90);
                double rad = Math.toRadians(look);
                V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                boolean drifting = s.vel.x * n.x + s.vel.z * n.z > 0;
                double key = !go || !drifting ? 0 : right.dot(new V3(-n.x, 0, -n.z)) > 0 ? c.keySpeed : -c.keySpeed;
                if (go) Tick.step(s, new MoveInput(0, key, look, 0, false, false), c, t, List.of(), S, null);
                else s.lastPlane = null;
                V3 p = s.pos.mul(S);
                int buttons = (key > 0 ? net.martipops.surf.core.replay.RunReplay.Frame.RIGHT : 0)
                    | (key < 0 ? net.martipops.surf.core.replay.RunReplay.Frame.LEFT : 0)
                    | (s.onGround ? net.martipops.surf.core.replay.RunReplay.Frame.ON_GROUND : 0);
                frames.add(new net.martipops.surf.core.replay.RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, look, 0, buttons));
            }
            assertTrue(s.rampbugFixes > 0, "the run used the seam fix (yaw " + yawDeg + ")");
            for (int from = 4; from < frames.size() - 1; from++) {
                var r = net.martipops.surf.core.replay.RunVerify.verify(frames, from, frames.size() - 1, c, t, List.of(), S);
                assertEquals(0, r.misses(), "yaw " + yawDeg + ", verified from frame " + from + ": worst " + r.worst() + " u at " + r.worstFrame());
            }
        }
    }

    /**
     * Review recheck of 2026-12-14, its fixture as given: two pieces of a ramp 34 u apart, the second's top 0.25 u
     * higher. The hull slides off the first, over the gap, into the second's edge. The client used to remember the
     * first piece's plane over the gap and slip the lip with it; the server, starting from the frame over the gap,
     * had nothing to remember and missed by 21.04 u. The seam fix now takes its plane from the position the step
     * starts at, which the recording carries, so the server reproduces the run from every frame.
     */
    @Test
    void aRunLeavingARampOverAGapReproducesOnTheServerFromAnyFrame() {
        BrushSet set = new BrushSet();
        set.add(Brush.fromPlanes(1, 0, 0, new double[] {
            -1, 0, 0, 60 * S, 1, 0, 0, -17 * S, 0, -1, 0, 10 * S, 0, 0, -1, 20 * S, 0, 0, 1, 20 * S, 0, 0.6, 0.8, -12.8 * S}));
        set.add(Brush.fromPlanes(2, 0, 0, new double[] {
            -1, 0, 0, -17 * S, 1, 0, 0, 40 * S, 0, -1, 0, 10 * S, 0, 0, -1, 20 * S, 0, 0, 1, 20 * S, 0, 0.6, 0.8, (-12.8 + 0.25) * S}));
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = new MoveState();
        s.pos = new V3(-23, 0.03, 0);
        s.vel = new V3(1500, 0, 0);
        s.lastPlane = new V3(0, 0.6, 0.8);
        List<net.martipops.surf.core.replay.RunReplay.Frame> frames = new ArrayList<>();
        boolean overGap = false;
        for (int i = 0; i < GAP_TICKS; i++) {
            V3 p = s.pos.mul(S);
            frames.add(new net.martipops.surf.core.replay.RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, 0, 0,
                s.onGround ? net.martipops.surf.core.replay.RunReplay.Frame.ON_GROUND : 0));
            if (i > 0 && Movement.restingPlane(s, c, t) == null) overGap = true;
            Tick.step(s, MoveInput.NONE, c, t, List.of(), S, null);
        }
        assertTrue(overGap, "a frame of the run is over the gap, with no ramp under it");
        for (int from = 2; from < frames.size() - 1; from++) {
            var r = net.martipops.surf.core.replay.RunVerify.verify(frames, from, frames.size() - 1, c, t, List.of(), S);
            assertEquals(0, r.misses(), "verified from frame " + from + ": worst " + r.worst() + " u at " + r.worstFrame());
        }
    }

    private static final int GAP_TICKS = 8;

    /** The box's gap above the hull's top and its reach over the hull's edge (units); ticks to the first lips. */
    private static final double BOX_GAP = 0.1, BOX_OVERLAP = 0.7;
    private static final int BOX_TICKS = 6;
}
