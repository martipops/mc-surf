package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class StrafeSyncTest {
    @Test
    void countsTurnsThatMatchTheKey() {
        StrafeSync s = new StrafeSync();
        s.step(true, 0, 0);
        // 3 steps turning right with D, 1 turning right with A: 75 %.
        s.step(true, 2, 400);
        s.step(true, 4, 400);
        s.step(true, 6, 400);
        s.step(true, 8, -400);
        assertEquals(75, s.percent(), 1e-9);
        // Landing keeps the jump's figure; across the -180/180 wrap a right turn is still right.
        s.step(false, 8, 0);
        assertEquals(75, s.percent(), 1e-9);
        s.step(true, 179, 0);
        s.step(true, -179, 400);
        assertEquals(100, s.percent(), 1e-9);
    }
}
