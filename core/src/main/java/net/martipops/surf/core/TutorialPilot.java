package net.martipops.surf.core;

/**
 * An autopilot that runs the tutorial (core/Tutorial) from its spawn to the end zone, for recorded clips and as proof
 * the course can be finished: strafe-jump the floor, drop onto ramp 1 near its ridge and surf down it for speed,
 * transfer right onto ramp 2 and surf it, then bunnyhop the pads, one hop per pad. One input per movement step, from
 * the state alone (and the stage reached). Positions in the map's blocks (the tutorial at its own origin), like
 * Tick.step's zones; speeds in units per second.
 */
public final class TutorialPilot {
    /** Minecraft yaw facing +x. */
    private static final double EAST = -90;
    /** Below this speed the floor is walked (strafing gains nothing from standing). */
    private static final double WALK_UNTIL = 240;
    /** Where the floor run aims to leave it: just left of ramp 1's ridge (z 4), so the drop onto it is short. */
    private static final double DROP_Z = 3;
    /** The heading aim looks at least this far ahead (blocks), so steering settles instead of swinging. */
    private static final double MIN_AIM_AHEAD = 8;
    /** A ramp face: steeper than standable, not a wall. */
    private static final double RAMP_NORMAL_Y_MIN = 0.05, RAMP_NORMAL_Y_MAX = 0.7;
    /** Surfing a ramp: how hard it pulls back onto its line (per second), the slide (u/s past the line's) stopped head on, and the share of a push across the velocity that goes up the slope. */
    private static final double LINE_PULL = 2, SLIDE_STOP = 60, UP_SLOPE_SHARE = 0.6;
    /** Degrees off the wanted heading a strafe tolerates before switching sides. */
    private static final double HEADING_SLACK = 3;
    /** Degrees either side of the wanted heading a strafe-jump weaves. */
    private static final double ZIGZAG = 6;
    /** Ramp 1 surfed down to here (z on its left slope) by its end, and ramp 2 likewise. */
    private static final double RAMP1_END_Z = 2, RAMP2_END_Z = Tutorial.R2_Z0 + 1;
    /** Where the transfer starts: past ramp 1's end, so turning right doesn't run into its ridge. */
    private static final double TRANSFER_X = Tutorial.R1_X1;
    /** The transfer aims at ramp 2's left slope here, a block under its ridge (z 12), just past its start. */
    private static final double TRANSFER_Z = (Tutorial.R2_Z0 + Tutorial.R2_Z1) / 2 - 1, TRANSFER_AIM_X = Tutorial.R2_X0 + 2;
    /** Ramp 2 counts as reached once over its left slope. */
    private static final double RAMP2_Z = Tutorial.R2_Z0 + 1;
    /** The pads' period (a pad and a gap), the landing spots half of one apart, and the first on the long first pad. */
    private static final double PAD_PERIOD = Tutorial.PADS[2][0] - Tutorial.PADS[1][0], SPOT_STEP = PAD_PERIOD / 2;
    private static final double FIRST_SPOT = (Tutorial.PADS[1][0] + Tutorial.PADS[1][1]) / 2 - PAD_PERIOD / 4 - PAD_PERIOD;
    /** Blocks a landing may be past its spot before braking for it. */
    private static final double LANDING_SLACK = 0.25;

    public enum Stage { FLOOR, RAMP1, TRANSFER, RAMP2, PADS, DONE }

    private final double scale;
    private Stage stage = Stage.FLOOR;
    /** The side key a strafe-jump holds: 1 D, -1 A. */
    private int side = 1;
    /** Where the ramp being surfed was got onto (x, z), or null. */
    private double[] surfFrom;

    /** Strafe-jumping the floor stops gaining past this speed (u/s): a slower run, for one racing a faster one's ghost. */
    private final double floorTopSpeed;

    /** scale: blocks per unit, as Tick.step takes it. */
    public TutorialPilot(double scale) {
        this(scale, Double.POSITIVE_INFINITY);
    }

    public TutorialPilot(double scale, double floorTopSpeed) {
        this.scale = scale;
        this.floorTopSpeed = floorTopSpeed;
    }

    public Stage stage() {
        return stage;
    }

    public MoveInput next(MoveState s, MoveConfig c) {
        double x = s.pos.x * scale, z = s.pos.z * scale;
        if (stage == Stage.FLOOR && x > Tutorial.FLOOR_X1) stage = Stage.RAMP1;
        if (stage == Stage.RAMP1 && x > TRANSFER_X) {
            stage = Stage.TRANSFER;
            surfFrom = null;
        }
        if (stage == Stage.TRANSFER && x > Tutorial.R2_X0 && z > RAMP2_Z) stage = Stage.RAMP2;
        if (stage == Stage.RAMP2 && x > Tutorial.R2_X1) stage = Stage.PADS;
        if (stage == Stage.PADS && x > Tutorial.END_X0 && s.onGround) stage = Stage.DONE;
        return switch (stage) {
            case FLOOR -> floor(s, c, x, z);
            case RAMP1 -> surf(s, c, x, z, Tutorial.R1_X1, RAMP1_END_Z);
            case TRANSFER -> strafe(s, c, aim(x, z, TRANSFER_AIM_X, TRANSFER_Z), false);
            case RAMP2 -> surf(s, c, x, z, Tutorial.R2_X1, RAMP2_END_Z);
            case PADS -> pads(s, c, x, z);
            case DONE -> brake(s, c, 0, false);
        };
    }

    /** Walk up to speed, then strafe-jump toward the drop point at the floor's end. */
    private MoveInput floor(MoveState s, MoveConfig c, double x, double z) {
        double speed = s.vel.horizontalLength();
        if (speed < WALK_UNTIL) return new MoveInput(c.keySpeed, 0, EAST, 0, false, false);
        if (speed > floorTopSpeed) return strafe(s, c, aim(x, z, Tutorial.FLOOR_X1, DROP_Z), true);
        return zigzag(s, c, aim(x, z, Tutorial.FLOOR_X1, DROP_Z), true);
    }

    /**
     * On a ramp's left slope (normal toward -z), looking along the velocity: the key toward the ridge (D) turns the
     * slide down the slope into speed along it, and how hard it's held sets how fast it slides down, so it reaches
     * endZ by endX, the height traded for speed on the way. Before landing, the same.
     */
    private MoveInput surf(MoveState s, MoveConfig c, double x, double z, double endX, double endZ) {
        // Falling onto it: hands off (a push toward the ridge now could carry it over onto the far side).
        if (surfFrom == null) {
            V3 n = s.lastPlane;
            if (n == null || n.y < RAMP_NORMAL_Y_MIN || n.y > RAMP_NORMAL_Y_MAX) return new MoveInput(0, 0, heading(s.vel) + EAST, 0, false, false);
            surfFrom = new double[] {x, z};
        }
        // The line: from where it got on straight to (endX, endZ), with a pull back onto it.
        double along = Math.min(1, (x - surfFrom[0]) / (endX - surfFrom[0]));
        double lineZ = surfFrom[1] + (endZ - surfFrom[1]) * along;
        double lineSlope = (endZ - surfFrom[1]) / (endX - surfFrom[0]);
        double want = lineSlope * s.vel.x + (lineZ - z) / scale * LINE_PULL;
        double short_ = want - s.vel.z;
        // Sliding down much faster than the line: the wished direction straight at the ridge (+z), against the slide,
        // stops it in a few steps (the air cap counts only the share along the velocity, here negative).
        if (short_ > SLIDE_STOP) return new MoveInput(0, c.keySpeed, EAST, 0, false, false);
        // Else at right angles to the velocity, which turns the slide into speed along the ramp: a step pushes up to
        // the air cap, a share of it up the slope.
        double key = Math.max(0, Math.min(c.keySpeed, short_ / UP_SLOPE_SHARE));
        return new MoveInput(0, key, heading(s.vel) + EAST, 0, false, false);
    }

    /**
     * Air strafe the velocity toward a heading (degrees from +x toward +z): D turns it right, A left. The wished
     * direction at right angles to the velocity gains the most (the air cap allows a step of up to airSpeedCap there).
     */
    private MoveInput strafe(MoveState s, MoveConfig c, double want, boolean jump) {
        double now = heading(s.vel);
        double off = wrap(want - now);
        double key = off > HEADING_SLACK ? c.keySpeed : off < -HEADING_SLACK ? -c.keySpeed : 0;
        return new MoveInput(0, key, now + EAST, 0, jump, false);
    }

    /**
     * Strafe-jump for speed: always on a side key (each step at right angles to the velocity gains speed), switching
     * sides once the heading is ZIGZAG degrees past the wanted one, so it weaves along it.
     */
    private MoveInput zigzag(MoveState s, MoveConfig c, double want, boolean jump) {
        double now = heading(s.vel);
        double off = wrap(want - now);
        if (off > ZIGZAG) side = 1;
        if (off < -ZIGZAG) side = -1;
        return new MoveInput(0, side * c.keySpeed, now + EAST, 0, jump, false);
    }

    /**
     * Bunnyhop the pads, strafing for speed, every landing on a spot: in the air, brake so it comes down on the
     * furthest spot it would reach. The spots are half a period apart, a quarter period either side of each pad's
     * middle, so all are on pads, and a hop of any whole number of them is safe (it needs the speed for one).
     */
    private MoveInput pads(MoveState s, MoveConfig c, double x, double z) {
        double t = secondsToLand(s, c);
        double middle = (Tutorial.PAD_Z0 + Tutorial.PAD_Z1) / 2;
        MoveInput steer = zigzag(s, c, aim(x, z, x + MIN_AIM_AHEAD, middle), true);
        if (s.onGround || Double.isNaN(t)) return steer;
        double land = x + s.vel.x * t * scale;
        double spot = FIRST_SPOT + Math.floor((land + LANDING_SLACK - FIRST_SPOT) / SPOT_STEP) * SPOT_STEP;
        // A spot behind or just ahead is where this hop started (a landing a little short of its spot): not that one.
        if (spot > x + SPOT_STEP / 2 && land > spot + LANDING_SLACK) return brake(s, c, s.vel.horizontalLength() * (spot - x) / (land - x), true);
        return steer;
    }

    /** Seconds until the feet are down at the pads' top, or NaN if they never get there. */
    private double secondsToLand(MoveState s, MoveConfig c) {
        double drop = s.pos.y - Tutorial.PAD_TOP / scale;
        if (drop < 0) return Double.NaN;
        double vy = s.vel.y;
        return (vy + Math.sqrt(vy * vy + 2 * c.gravity * drop)) / c.gravity;
    }

    /**
     * Slow the horizontal speed to target with the back key, looking along the velocity: in the air, a back key of k
     * takes airAccelerate * k * interval off it in one step (on the ground, friction does).
     */
    private MoveInput brake(MoveState s, MoveConfig c, double target, boolean jump) {
        double now = s.vel.horizontalLength();
        double look = heading(s.vel) + EAST;
        if (now <= target || s.onGround) return new MoveInput(0, 0, look, 0, jump, false);
        double key = Math.min(c.keySpeed, (now - target) / (c.airAccelerate * c.tickInterval()));
        return new MoveInput(-key, 0, look, 0, jump, false);
    }

    /** The heading (degrees from +x toward +z) from (x, z) to a point, looking at least MIN_AIM_AHEAD ahead. */
    private static double aim(double x, double z, double toX, double toZ) {
        return Math.toDegrees(Math.atan2(toZ - z, Math.max(MIN_AIM_AHEAD, toX - x)));
    }

    /** The velocity's heading, degrees from +x toward +z. */
    private static double heading(V3 v) {
        return Math.toDegrees(Math.atan2(v.z, v.x));
    }

    private static double wrap(double deg) {
        double d = deg % 360;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
