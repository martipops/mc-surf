package net.martipops.surf.core;

import java.util.List;

/**
 * trigger_push as CS:S does it (CTriggerPush::Touch, CBasePlayer::PhysicsSimulate, CGameMovement). While the hull
 * touches push zones, the player's base velocity is the sum of their pushes (set after each move, for the next); an
 * upward push lifts a player off the ground by a unit. Movement then adds the vertical part as an acceleration and the
 * horizontal part to each move. The tick after the player leaves, the base velocity becomes real velocity, scaled by
 * 1 + frametime / 2, and is cleared. With nothing pushing, nothing changes.
 */
public final class Pushes {
    /** How far an upward push lifts a standing player off the ground, units. */
    static final double LIFT = 1;

    private Pushes() {}

    /** Before the move: a push left last tick becomes momentum. */
    public static void beforeMove(MoveState s, double dt) {
        if (!s.pushed && (s.baseVel.x != 0 || s.baseVel.y != 0 || s.baseVel.z != 0)) {
            s.vel = s.vel.add(s.baseVel.mul(1 + dt * 0.5));
            s.baseVel = V3.ZERO;
        }
        s.pushed = false;
    }

    /**
     * After the move: the push zones the hull (a box in blocks) touches set the base velocity. Returns whether any
     * did. A zone's filter applies (standing only, if so).
     */
    public static boolean afterMove(MoveState s, List<Zone> zones, double x0, double y0, double z0, double x1, double y1, double z1) {
        V3 push = V3.ZERO;
        boolean any = false;
        for (Zone z : zones) {
            if (z.kind() != Zone.Kind.PUSH || !z.acts(s.onGround) || !z.touches(x0, y0, z0, x1, y1, z1)) continue;
            push = push.add(z.pushVelocity());
            any = true;
        }
        if (!any) return false;
        if (push.y > 0 && s.onGround) {
            s.onGround = false;
            s.pos = s.pos.add(new V3(0, LIFT, 0));
        }
        s.baseVel = push;
        s.pushed = true;
        return true;
    }
}
