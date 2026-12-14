package net.martipops.surf.core;

/** The player's physical state, in units and units per second, origin at the feet centre. */
public final class MoveState {
    public V3 pos = V3.ZERO;
    public V3 vel = V3.ZERO;
    public boolean onGround;
    public boolean ducked;
    /** Jump was held last tick (for jumping on press when auto bunnyhop is off). */
    public boolean jumpHeld;
    /** The surface touched last tick (a ramp while surfing), or null. */
    public V3 lastPlane;
    /** Times the rampbug fix let a move slip past a seam (a statistic for tests and the debug HUD). */
    public long rampbugFixes;
    /** CS:S's m_flStamina, in milliseconds of slowdown left; set by a jump, run down by each tick. */
    public double stamina;
    /** Source's base velocity (trigger_push, see Pushes), units per second; zero when nothing pushes. */
    public V3 baseVel = V3.ZERO;
    /** A push zone was touched after the last move (Source's FL_BASEVELOCITY). */
    public boolean pushed;
    /** This step's flags (core/Marks), for run history; Tick.step clears them first. */
    public int marks;
    /** Most contact planes recorded per step. */
    public static final int MAX_CONTACTS = 4;
    /** The planes the move touched this step (normals), for run history; Tick.step clears them first. */
    public final V3[] contacts = new V3[MAX_CONTACTS];
    public int contactCount;

    /** Notes a plane the move touched this step (kept once, up to MAX_CONTACTS). */
    public void touched(V3 normal) {
        if (normal == null) return;
        for (int i = 0; i < contactCount; i++) {
            V3 c = contacts[i];
            if (c.x == normal.x && c.y == normal.y && c.z == normal.z) return;
        }
        if (contactCount < MAX_CONTACTS) contacts[contactCount++] = normal;
    }

    /** Clears the per-step record (marks and contacts). */
    public void clearStep() {
        marks = 0;
        contactCount = 0;
    }

    public MoveState copy() {
        MoveState s = new MoveState();
        s.pos = pos; s.vel = vel; s.onGround = onGround; s.ducked = ducked; s.jumpHeld = jumpHeld; s.lastPlane = lastPlane; s.rampbugFixes = rampbugFixes; s.stamina = stamina;
        s.baseVel = baseVel; s.pushed = pushed;
        return s;
    }
}
