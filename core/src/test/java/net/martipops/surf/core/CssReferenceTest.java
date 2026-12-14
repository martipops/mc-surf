package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Numbers measured on a real CS:S server (a scripted fake client, logged every tick;
 * docs/physics.md section 19). The engine must reproduce them exactly; if one changes, re-measure, don't re-tune.
 */
class CssReferenceTest {
    private static final double S = MovementTest.S;
    private static final double KEY = 400;
    /** Printed precision of the reference traces. */
    private static final double EPS = 0.001;

    private static MoveConfig cfg() {
        MoveConfig c = MoveConfig.surf();
        c.autoBhop = false; // CS:S: holding jump doesn't jump again
        c.tickRate = 1000.0 / 15;
        return c;
    }

    private static MoveState walkToFullSpeed(Tracer t, MoveConfig c) {
        MoveState s = MovementTest.standingAt(V3.ZERO);
        for (int i = 0; i < 60; i++) Movement.step(s, new MoveInput(KEY, 0, 0, 0, false, false), c, t);
        assertEquals(250, s.vel.horizontalLength(), EPS);
        return s;
    }

    @Test
    void aStandingJumpLeavesItsTickAt283_99() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = cfg();
        MoveState s = walkToFullSpeed(t, c);
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, true, false), c, t);
        assertFalse(s.onGround);
        assertEquals(283.9933, s.vel.y, EPS);
    }

    @Test
    void theLandingAfterAJumpIsSlowedByStamina() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = cfg();
        MoveState s = walkToFullSpeed(t, c);
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, true, false), c, t);
        assertEquals(Movement.STAMINA_JUMP, s.stamina, EPS); // 1315.7894
        int air = 0;
        while (!s.onGround) {
            Movement.step(s, new MoveInput(KEY, 0, 0, 0, false, false), c, t);
            air++;
        }
        assertEquals(48, air); // CS:S: jump at tick 41, on the ground at tick 89
        assertEquals(250, s.vel.horizontalLength(), EPS); // the landing tick keeps its speed
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, false, false), c, t);
        assertEquals(226.5990, s.vel.horizontalLength(), EPS);
    }

    @Test
    void jumpingAgainWithStaminaLeftIsWeaker() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = cfg();
        MoveState s = walkToFullSpeed(t, c);
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, true, false), c, t);
        while (!s.onGround) Movement.step(s, new MoveInput(KEY, 0, 0, 0, false, false), c, t);
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, false, false), c, t); // one ground tick, as in the trace
        Movement.step(s, new MoveInput(KEY, 0, 0, 0, true, false), c, t);
        assertEquals(252.1740, s.vel.y, EPS);
    }

    @Test
    void duckingInTheAirLiftsTheOrigin8_5() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = cfg();
        MoveState s = new MoveState();
        s.pos = new V3(0, 96, 0);
        for (int i = 0; i < 5; i++) Movement.step(s, MoveInput.NONE, c, t);
        double before = s.pos.y, vy = s.vel.y;
        Movement.step(s, new MoveInput(0, 0, 0, 0, false, true), c, t);
        assertTrue(s.ducked);
        double fall = (vy + s.vel.y) / 2 * c.tickInterval();
        assertEquals(8.5, s.pos.y - before - fall, EPS);
    }
}
