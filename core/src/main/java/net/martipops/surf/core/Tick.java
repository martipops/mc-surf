package net.martipops.surf.core;

import java.util.List;

/**
 * One physics step as the game runs it, shared by the client and the server's run verification (RunVerify), so
 * the two can't drift apart. Momentum from a push left last tick (Pushes.beforeMove), the move (Movement.step), then
 * a trigger_teleport the hull touches (moved to its destination, stopped, the ground checked as Source does), or else
 * the pushes it touches (Pushes.afterMove).
 */
public final class Tick {
    private Tick() {}

    /** Advances the state one step; zones and scale (blocks per unit) as the world has them. Returns the teleport that fired, or null. */
    public static Zone step(MoveState s, MoveInput in, MoveConfig c, Tracer t, List<Zone> zones, double scale) {
        return step(s, in, c, t, zones, scale, null);
    }

    /**
     * As above, with the zone of the run's last checkpoint (null: none): a teleport that sends you there
     * (Zone.toCheckpoint) uses its destination. Returns the zone whose destination and yaw were used, or null.
     */
    public static Zone step(MoveState s, MoveInput in, MoveConfig c, Tracer t, List<Zone> zones, double scale, Zone checkpoint) {
        return step(s, in, c, t, zones, scale, checkpoint, null, 0);
    }

    /**
     * As above, watched by a rampbug detector (null: none) as step number tick: a flagged step gets Marks.DETECTOR
     * and its cause's bit when the cause is a bug, and detector.last() is its event.
     */
    public static Zone step(MoveState s, MoveInput in, MoveConfig c, Tracer t, List<Zone> zones, double scale, Zone checkpoint,
                            RampbugDetector detector, long tick) {
        Zone fired = move(s, in, c, t, zones, scale, checkpoint, detector);
        if (detector != null) {
            RampbugDetector.Event e = detector.end(s, tick, fired != null);
            if (e != null && e.cause().bug) s.marks |= Marks.DETECTOR | Marks.cause(e.cause());
        }
        return fired;
    }

    private static Zone move(MoveState s, MoveInput in, MoveConfig c, Tracer t, List<Zone> zones, double scale, Zone checkpoint,
                             RampbugDetector detector) {
        s.clearStep();
        long fixes = s.rampbugFixes;
        boolean airborne = !s.onGround;
        double speed = s.vel.horizontalLength();
        Pushes.beforeMove(s, c.tickInterval());
        if (detector != null) detector.begin(s);
        Movement.step(s, in, c, t, detector);
        // Run history's flags (core/Marks): the contact plane, a seam the fix let through, a sudden loss in the air.
        s.touched(s.lastPlane);
        if (s.rampbugFixes > fixes) s.marks |= Marks.RAMPBUG_FIX;
        if (airborne && !s.onGround && Marks.speedLoss(speed, s.vel.horizontalLength())) s.marks |= Marks.SPEED_LOSS;
        V3 maxs = Movement.maxs(s);
        V3 lo = s.pos.add(Movement.HULL_MINS).mul(scale), hi = s.pos.add(maxs).mul(scale);
        for (Zone z : zones) {
            if (z.kind() != Zone.Kind.TELEPORT || !z.acts(s.onGround) || !z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z)) continue;
            if (z.toCheckpoint() && checkpoint != null) z = checkpoint;
            s.pos = new V3(z.destX(), z.destY(), z.destZ()).mul(1 / scale);
            s.vel = V3.ZERO;
            s.onGround = false;
            // A push doesn't follow the player through a teleport (our choice: no momentum appears at the destination).
            s.baseVel = V3.ZERO;
            s.pushed = false;
            Movement.teleported(s, c, t);
            s.marks = (s.marks & ~Marks.SPEED_LOSS) | Marks.TELEPORT;
            return z;
        }
        Pushes.afterMove(s, zones, lo.x, lo.y, lo.z, hi.x, hi.y, hi.z);
        return null;
    }
}
