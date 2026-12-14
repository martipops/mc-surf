package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class StyleTest {
    private static final double KEY = 450;

    private static MoveInput in(double fwd, double side) {
        return new MoveInput(fwd, side, 10, 5, true, false);
    }

    private static void allows(Style s, double fwd, double side, double wantFwd, double wantSide) {
        MoveInput out = s.filter(in(fwd, side));
        assertEquals(wantFwd, out.forwardMove(), s + " fwd " + fwd + " side " + side);
        assertEquals(wantSide, out.sideMove(), s + " fwd " + fwd + " side " + side);
        assertEquals(10, out.yaw());
        assertEquals(true, out.jump());
    }

    @Test
    void filters() {
        allows(Style.NORMAL, KEY, -KEY, KEY, -KEY);
        allows(Style.SIDEWAYS, KEY, KEY, KEY, 0);
        allows(Style.SIDEWAYS, -KEY, -KEY, -KEY, 0);
        allows(Style.HALF_SIDEWAYS, KEY, KEY, KEY, KEY);
        allows(Style.HALF_SIDEWAYS, KEY, 0, 0, 0);
        allows(Style.HALF_SIDEWAYS, 0, KEY, 0, 0);
        allows(Style.HALF_SIDEWAYS, -KEY, KEY, 0, 0);
        allows(Style.W_ONLY, KEY, KEY, KEY, 0);
        allows(Style.W_ONLY, -KEY, 0, 0, 0);
        allows(Style.AD_ONLY, KEY, -KEY, 0, -KEY);
        allows(Style.BACKWARDS, KEY, KEY, 0, KEY);
        allows(Style.BACKWARDS, -KEY, KEY, -KEY, KEY);
    }

    @Test
    void unchangedInputIsTheSameObject() {
        MoveInput i = in(KEY, 0);
        assertSame(i, Style.W_ONLY.filter(i));
    }

    @Test
    void ids() {
        assertEquals(Style.HALF_SIDEWAYS, Style.byId("HSW"));
        assertEquals(Style.SIDEWAYS, Style.byId("sideways"));
        assertNull(Style.byId("fast"));
        assertEquals(Style.NORMAL, Style.orNormal(""));
    }
}
