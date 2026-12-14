package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class MovementTest {
    static final double S = 1.0 / 40; // blocks per unit

    static BrushSet floor() {
        BrushSet b = new BrushSet();
        b.add(Brush.box(1, 0, 0, -100, -1, -100, 100, 0, 100));
        return b;
    }

    static MoveState standingAt(V3 posUnits) {
        MoveState s = new MoveState();
        s.pos = posUnits;
        s.onGround = true;
        return s;
    }

    @Test
    void walkingReachesMaxSpeed() {
        Tracer t = new Tracer(floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = standingAt(new V3(0, 0.0, 0));
        for (int i = 0; i < 200; i++) Movement.step(s, new MoveInput(400, 0, 0, 0, false, false), c, t);
        assertEquals(250, s.vel.horizontalLength(), 1.0);
        assertTrue(s.onGround);
        assertEquals(0, s.pos.y, 0.1);
        assertTrue(s.pos.z > 500, "moved forward (+Z at yaw 0): " + s.pos);
    }

    @Test
    void jumpReachesFiftySevenUnits() {
        Tracer t = new Tracer(floor(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = standingAt(V3.ZERO);
        Movement.step(s, new MoveInput(0, 0, 0, 0, false, false), c, t);
        double top = 0;
        Movement.step(s, new MoveInput(0, 0, 0, 0, true, false), c, t);
        for (int i = 0; i < 100; i++) {
            Movement.step(s, MoveInput.NONE, c, t);
            top = Math.max(top, s.pos.y);
        }
        assertEquals(57, top, 1.5);
        assertTrue(s.onGround);
    }

    @Test
    void airStrafingGainsSpeed() {
        Tracer t = new Tracer(new BrushSet(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        c.gravity = 0;
        MoveState s = new MoveState();
        s.vel = new V3(0, 0, 300);
        double yaw = 0;
        for (int i = 0; i < 67; i++) {
            // Turn right while holding right: the classic strafe.
            yaw += 1.5;
            Movement.step(s, new MoveInput(0, 400, yaw, 0, false, false), c, t);
        }
        assertTrue(s.vel.horizontalLength() > 330, "speed " + s.vel.horizontalLength());
    }

    @Test
    void holdingForwardInTheAirGainsNothing() {
        Tracer t = new Tracer(new BrushSet(), Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        c.gravity = 0;
        MoveState s = new MoveState();
        s.vel = new V3(0, 0, 300);
        for (int i = 0; i < 67; i++) Movement.step(s, new MoveInput(400, 0, 0, 0, false, false), c, t);
        assertEquals(300, s.vel.horizontalLength(), 1e-6);
    }

    /** A surf ramp along X: a prism whose two 53-degree slopes (too steep to stand on) meet at a ridge. */
    static Brush ramp() {
        // In blocks: 6 wide (z -3..3), 4 high, 200 long.
        return Brush.hull(2, 0, 0, List.of(
            new V3(-100, 0, -3), new V3(-100, 0, 3), new V3(-100, 4, 0),
            new V3(100, 0, -3), new V3(100, 0, 3), new V3(100, 4, 0)));
    }

    @Test
    void surfingKeepsSpeedAlongTheRamp() {
        BrushSet b = new BrushSet();
        b.add(ramp());
        Tracer t = new Tracer(b, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = new MoveState();
        // On the +Z slope, halfway up, moving along +X (yaw -90 faces +X).
        // The slope: y = 4 - 4/3 z (blocks). The hull's bottom edge nearest the ridge rests just above it.
        double zBlocks = 1.5;
        double edgeZ = zBlocks - 16 * S;
        s.pos = new V3(-80 / S, (4 - 4.0 / 3 * edgeZ + 0.02) / S, zBlocks / S);
        s.vel = new V3(800, 0, 0);
        int touching = 0;
        for (int i = 0; i < 67; i++) {
            // Facing +X the ridge (-Z) is on the left: hold left into the ramp, as a surfer does.
            Movement.step(s, new MoveInput(0, -400, -90, 0, false, false), c, t);
            if (s.lastPlane != null && s.lastPlane.y > 0.5 && s.lastPlane.y < 0.7) touching++;
            assertFalse(s.onGround, "a 53-degree ramp is never ground");
        }
        assertTrue(touching > 50, "slid on the ramp most ticks: " + touching);
        assertTrue(s.vel.x > 750, "kept most of its speed along the ramp: " + s.vel);
        // It slides down the slope (away from the ridge) under gravity, but stays on the ramp's surface.
        double surfaceY = 4 - 4.0 / 3 * (s.pos.z * S - 16 * S); // the slope under the hull's inner bottom edge
        assertTrue(Math.abs(s.pos.y * S - surfaceY) < 0.2, "stayed on the surface: " + s.pos);
    }

    @Test
    void wallsStopThePlayer() {
        BrushSet b = floor();
        b.add(Brush.box(3, 0, 0, -10, 0, 5, 10, 5, 6));
        Tracer t = new Tracer(b, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = standingAt(V3.ZERO);
        for (int i = 0; i < 300; i++) Movement.step(s, new MoveInput(400, 0, 0, 0, false, false), c, t);
        // The wall's face is at z = 5 blocks = 200 units; the hull reaches 16 units ahead.
        assertTrue(s.pos.z <= 200 - 16 + 0.01, "stopped at the wall: " + s.pos);
        assertTrue(s.pos.z > 200 - 16 - 1, "reached the wall: " + s.pos);
    }

    @Test
    void blockBoxesCollideToo() {
        Tracer.BlockBoxes ground = (x0, y0, z0, x1, y1, z1, sink) -> {
            for (int x = (int) Math.floor(x0); x <= Math.floor(x1); x++) {
                for (int z = (int) Math.floor(z0); z <= Math.floor(z1); z++) {
                    if (Math.floor(y0) <= -1) sink.box(x, -1, z, x + 1, 0, z + 1);
                }
            }
        };
        Tracer t = new Tracer(new BrushSet(), ground, S);
        MoveState s = new MoveState();
        s.pos = new V3(0, 40, 0);
        for (int i = 0; i < 100; i++) Movement.step(s, MoveInput.NONE, MoveConfig.surf(), t);
        assertTrue(s.onGround);
        // Landed and standing still: on the ground within the 2 u probe, not snapped onto it (as CS:S, which
        // was measured leaving a still player 1 u up; docs/physics.md section 19).
        assertTrue(s.pos.y >= 0 && s.pos.y < 2, "stands within 2 u of the floor: " + s.pos.y);
    }

    @Test
    void stairsAreSteppedUp() {
        BrushSet b = floor();
        b.add(Brush.box(4, 0, 0, -10, 0, 3, 10, 0.4, 20)); // 16 units high: under the 18-unit step
        Tracer t = new Tracer(b, Tracer.NO_BLOCKS, S);
        MoveState s = standingAt(V3.ZERO);
        for (int i = 0; i < 150; i++) Movement.step(s, new MoveInput(400, 0, 0, 0, false, false), MoveConfig.surf(), t);
        assertTrue(s.pos.z > 4 / S, "walked onto the step: " + s.pos);
        assertEquals(0.4 / S, s.pos.y, 0.5);
    }
}
