package net.martipops.surf.core;

/**
 * Strafe sync, as surf and bhop timers show it: of the airborne steps (off ramps) where the player both turns and
 * holds a strafe key, the share where the turn goes the same way as the key (turning right with D held). Counted
 * per jump: landing closes the jump and keeps its figure. docs/physics.md section 18.
 */
public final class StrafeSync {
    private static final double FULL_TURN = 360, HALF_TURN = 180, PERCENT = 100;
    private double lastYaw;
    private boolean haveYaw;
    private int turning, synced;
    private double lastJump = -1;

    /**
     * Call once per physics step. Minecraft yaw grows turning right; sideMove > 0 is right (D).
     * @param free in the air and not touching a ramp
     */
    public void step(boolean free, double yaw, double sideMove) {
        if (!free) {
            if (turning > 0) lastJump = PERCENT * synced / turning;
            turning = 0;
            synced = 0;
        } else if (haveYaw) {
            double d = yaw - lastYaw;
            d -= FULL_TURN * Math.floor((d + HALF_TURN) / FULL_TURN);
            if (d != 0 && sideMove != 0) {
                turning++;
                if (Math.signum(d) == Math.signum(sideMove)) synced++;
            }
        }
        lastYaw = yaw;
        haveYaw = true;
    }

    /** This jump's sync so far, or the last jump's once landed; -1 if none yet. */
    public double percent() {
        return turning > 0 ? PERCENT * synced / turning : lastJump;
    }

    public void reset() {
        haveYaw = false;
        turning = 0;
        synced = 0;
        lastJump = -1;
    }
}
