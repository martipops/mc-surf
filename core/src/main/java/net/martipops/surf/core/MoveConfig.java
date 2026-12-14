package net.martipops.surf.core;

/**
 * The movement settings, in Hammer units and seconds, named after the Source console variables they stand for.
 * Defaults follow Counter-Strike: Source and the usual community surf and bhop server settings.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 2 (every constant and its Source cvar).
 */
public final class MoveConfig {
    public double gravity = 800;
    /** Ground acceleration (sv_accelerate). */
    public double accelerate = 5;
    /** Air acceleration (sv_airaccelerate): 150 on most surf servers, 1000 on bhop servers. */
    public double airAccelerate = 150;
    public double friction = 4;
    public double stopSpeed = 75;
    /** The fastest the player wishes to move (a knife's 250). */
    public double maxSpeed = 250;
    /** Per-axis velocity cap (sv_maxvelocity). */
    public double maxVelocity = 3500;
    /** The cap on wished speed in the air: what makes strafing gain speed. */
    public double airSpeedCap = 30;
    /** Upward speed of a jump: reaches 57 units at 800 gravity. */
    public double jumpSpeed = Math.sqrt(2 * 800 * 57.0);
    public double stepSize = 18;
    /** Ground no steeper than this (the up part of its normal) can be stood on. */
    public double standableNormal = 0.7;
    /** Moving up faster than this means not on the ground. */
    public double nonJumpVelocity = 140;
    /** Wished speed on keyboard (cl_forwardspeed, cl_sidespeed). */
    public double keySpeed = 400;
    /** Ducked speed factor on the ground. */
    public double duckSpeed = 0.34;
    /** Holding jump jumps again on landing. */
    public boolean autoBhop = true;
    /** CS:S's jump stamina: a jump slows the landing and the next jump for 1.3 s (docs/physics.md section 19). */
    public boolean stamina = true;
    /**
     * "CS:S rampbugs": reproduce CS:S's own rampbugs, for parity work. Off (the default), the trace picks the plane
     * the hull really hits and the seam fix slips past seams and small lips (docs/physics.md section 15).
     */
    public boolean cssRampbugs = false;
    /** Simulation steps per second: 66.67 (CS:S default, 15 ms) or 100. */
    public double tickRate = 1000.0 / 15.0;

    public static MoveConfig surf() {
        return new MoveConfig();
    }

    public static MoveConfig bhop() {
        MoveConfig c = new MoveConfig();
        c.airAccelerate = 1000;
        return c;
    }

    public double tickInterval() {
        return 1.0 / tickRate;
    }

    public MoveConfig copy() {
        MoveConfig c = new MoveConfig();
        c.gravity = gravity; c.accelerate = accelerate; c.airAccelerate = airAccelerate; c.friction = friction;
        c.stopSpeed = stopSpeed; c.maxSpeed = maxSpeed; c.maxVelocity = maxVelocity; c.airSpeedCap = airSpeedCap;
        c.jumpSpeed = jumpSpeed; c.stepSize = stepSize; c.standableNormal = standableNormal;
        c.nonJumpVelocity = nonJumpVelocity; c.keySpeed = keySpeed; c.duckSpeed = duckSpeed; c.autoBhop = autoBhop;
        c.stamina = stamina; c.tickRate = tickRate; c.cssRampbugs = cssRampbugs;
        return c;
    }
}
