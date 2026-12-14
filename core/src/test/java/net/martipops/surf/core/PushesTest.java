package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class PushesTest {
    private static final double S = MovementTest.S;
    private static final double PUSH = 600;
    private static final double EPS = 1e-9;

    /** One tick as ClientPhysics runs it: momentum from a push just left, the move, then the pushes touched. */
    private static void tick(MoveState s, MoveConfig c, Tracer t, List<Zone> zones) {
        Pushes.beforeMove(s, c.tickInterval());
        Movement.step(s, MoveInput.NONE, c, t);
        V3 lo = s.pos.add(Movement.HULL_MINS).mul(S), hi = s.pos.add(Movement.maxs(s)).mul(S);
        Pushes.afterMove(s, zones, lo.x, lo.y, lo.z, hi.x, hi.y, hi.z);
    }

    @Test
    void aSidewaysPushCarriesThePlayerAndLeavesItsSpeedAfter() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        // A push +X from x -1 to 2 blocks: the player stands in it at the origin.
        List<Zone> zones = List.of(Zone.push(0, -1, -1, -1, 2, 3, 1, new V3(PUSH, 0, 0), List.of(), Zone.Filter.ANY));
        MoveState s = MovementTest.standingAt(V3.ZERO);
        Pushes.afterMove(s, zones, -0.4, 0, -0.4, 0.4, 1.5, 0.4);
        assertTrue(s.pushed);
        double x0 = s.pos.x;
        tick(s, c, t, zones);
        assertEquals(PUSH * c.tickInterval(), s.pos.x - x0, 1e-6, "the push carries the move");
        assertEquals(0, s.vel.x, EPS, "but isn't the player's own velocity yet");
        // Walk on until the hull leaves the zone; the next tick the push becomes the player's speed.
        int ticks = 0;
        while (s.pushed && ticks++ < 200) tick(s, c, t, zones);
        assertFalse(s.pushed);
        V3 base = s.baseVel;
        Pushes.beforeMove(s, c.tickInterval());
        assertEquals(base.x * (1 + c.tickInterval() / 2), s.vel.x, 1e-6);
        assertSame(V3.ZERO, s.baseVel);
    }

    private static void assertSame(V3 want, V3 got) {
        assertEquals(want.x, got.x, EPS);
        assertEquals(want.y, got.y, EPS);
        assertEquals(want.z, got.z, EPS);
    }

    @Test
    void aWeakUpwardPushOnlyLiftsAUnitATick() {
        // Under the non-jump speed after a tick, the ground check lands the player again (as in CS:S): the push lifts
        // a unit each tick it's touched, no more.
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        List<Zone> zones = List.of(Zone.push(0, -1, -1, -1, 1, 10, 1, new V3(0, 1000, 0), List.of(), Zone.Filter.ANY));
        MoveState s = MovementTest.standingAt(V3.ZERO);
        Pushes.afterMove(s, zones, -0.4, 0, -0.4, 0.4, 1.5, 0.4);
        tick(s, c, t, zones);
        assertEquals(0, s.vel.y, EPS);
    }

    @Test
    void anUpwardPushLiftsAndAccelerates() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        // Strong enough to beat the non-jump speed in one tick, so the player is airborne after it.
        double up = 20000;
        List<Zone> zones = List.of(Zone.push(0, -1, -1, -1, 1, 10, 1, new V3(0, up, 0), List.of(), Zone.Filter.ANY));
        MoveState s = MovementTest.standingAt(V3.ZERO);
        Pushes.afterMove(s, zones, -0.4, 0, -0.4, 0.4, 1.5, 0.4);
        assertFalse(s.onGround, "lifted off the ground");
        assertEquals(Pushes.LIFT, s.pos.y, EPS);
        tick(s, c, t, zones);
        // StartGravity: -g dt/2 + up dt; FinishGravity: -g dt/2.
        assertEquals((up - c.gravity) * c.tickInterval(), s.vel.y, 1e-6);
    }

    @Test
    void withoutPushesMovementIsUnchanged() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState a = MovementTest.standingAt(V3.ZERO), b = MovementTest.standingAt(V3.ZERO);
        MoveInput in = new MoveInput(400, 200, 30, 0, true, false);
        for (int i = 0; i < 300; i++) {
            Movement.step(a, in, c, t);
            Pushes.beforeMove(b, c.tickInterval());
            Movement.step(b, in, c, t);
            Pushes.afterMove(b, List.of(), 0, 0, 0, 0, 0, 0);
        }
        // Exactly the same, not just close.
        assertEquals(a.pos.x, b.pos.x, 0);
        assertEquals(a.pos.y, b.pos.y, 0);
        assertEquals(a.pos.z, b.pos.z, 0);
        assertEquals(a.vel.x, b.vel.x, 0);
        assertEquals(a.vel.y, b.vel.y, 0);
        assertEquals(a.vel.z, b.vel.z, 0);
    }

    @Test
    void aPushKeepsItsVelocityThroughSavesTurnsAndMoves() throws IOException {
        Zone z = Zone.push(3, 0, 0, 0, 1, 1, 1, new V3(PUSH, 0, 0), List.of(), Zone.Filter.ANY);
        assertFalse(z.timer());
        Zone back = Zone.decode(Zone.encode(List.of(z))).get(0);
        assertEquals(Zone.Kind.PUSH, back.kind());
        assertSame(new V3(PUSH, 0, 0), back.pushVelocity());
        // A quarter turn turns the direction (Brush.turnDir), not about the pivot.
        assertSame(Brush.turnDir(new V3(PUSH, 0, 0), 1), z.turned(1, new V3(100, 0, 100)).pushVelocity());
        // Moving the map doesn't move a velocity.
        assertSame(new V3(PUSH, 0, 0), SurfMap.moved(z, new V3(50, 5, 50), 3).pushVelocity());
    }
}
