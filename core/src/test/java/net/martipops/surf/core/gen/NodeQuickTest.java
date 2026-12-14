package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** The builder's quick changes: scale with the angles kept, flip, the block step. */
class NodeQuickTest {
    private static final double EPS = 1e-9;

    private static Node node() {
        return Node.at(1, V3.ZERO, Node.Kind.LINE).withBank(10).withBias(0.2);
    }

    @Test
    void scaleKeepsEveryAngle() {
        Node n = node(), s = n.scaled(1.5);
        assertEquals(n.width() * 1.5, s.width(), EPS);
        assertEquals(n.height() * 1.5, s.height(), EPS);
        assertEquals(n.leftSlopeDegrees(), s.leftSlopeDegrees(), EPS);
        assertEquals(n.rightSlopeDegrees(), s.rightSlopeDegrees(), EPS);
        assertEquals(n.bank(), s.bank(), EPS);
    }

    @Test
    void scaleStopsAtTheSizeLimitsWithTheAngleKept() {
        Node n = node().withSize(100, 50);
        Node big = n.scaled(10);
        assertEquals(Node.MAX_SIZE, big.width(), EPS);
        assertEquals(n.height() / n.width(), big.height() / big.width(), EPS);
        Node small = n.scaled(1e-3);
        assertEquals(Node.MIN_SIZE, small.height(), EPS);
        assertEquals(n.height() / n.width(), small.height() / small.width(), EPS);
        assertThrows(IllegalArgumentException.class, () -> n.scaled(0));
        assertThrows(IllegalArgumentException.class, () -> n.scaled(Double.NaN));
    }

    @Test
    void flipMirrorsTheFaces() {
        Node n = node(), f = n.flipped();
        assertEquals(n.leftSlopeDegrees(), f.rightSlopeDegrees(), EPS);
        assertEquals(n.rightSlopeDegrees(), f.leftSlopeDegrees(), EPS);
        assertEquals(Node.Sides.RIGHT, n.withSides(Node.Sides.LEFT).flipped().sides());
        assertEquals(Node.Sides.LEFT, n.withSides(Node.Sides.RIGHT).flipped().sides());
        assertEquals(n, f.flipped());
    }

    @Test
    void blockStepWrapsThroughTheColour() {
        String last = Palette.TEXTURES.get(Palette.TEXTURES.size() - 1);
        assertEquals(Palette.NONE, Palette.step(last, 1));
        assertEquals(Palette.TEXTURES.get(0), Palette.step(Palette.NONE, 1));
        assertEquals(last, Palette.step(Palette.NONE, -1));
        assertEquals(Palette.TEXTURES.get(1), Palette.step(Palette.TEXTURES.get(0), 1));
    }
}
