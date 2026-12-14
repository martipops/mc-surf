package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** What the settings screen reads and sets on a node: face slopes, the drawn cross-section, presets. */
class NodeProfileTest {
    private static final double EPS = 1e-9;
    private static final Node BASE = Node.at(1, V3.ZERO, Node.Kind.LINE);

    @Test
    void settingOneFaceSlopeKeepsTheOtherSide() {
        Node n = BASE.withFaceSlope(true, 40);
        assertEquals(40, n.faceSlope(true), EPS);
        assertEquals(BASE.leftHalf(), n.leftHalf(), EPS, "the left corner didn't move");
        assertEquals(BASE.faceSlope(false), n.faceSlope(false), EPS);
        assertEquals(BASE.height(), n.height(), EPS);
        assertEquals(n.rightHalf() + n.leftHalf(), n.width(), EPS);
        // And back again.
        Node back = n.withFaceSlope(true, BASE.faceSlope(true));
        assertEquals(BASE.width(), back.width(), 1e-6);
        assertEquals(0, back.bias(), 1e-6);
        // Bank adds on top of a face's own slope.
        assertEquals(40 + 10, n.withBank(10).rightSlopeDegrees(), EPS);
        assertThrows(IllegalArgumentException.class, () -> BASE.withFaceSlope(true, 89), "the corner would come too close: bias past 0.9");
        assertThrows(IllegalArgumentException.class, () -> BASE.withFaceSlope(false, 0));
    }

    @Test
    void theDrawnCrossSectionIsTheOneTheGeneratorBuilds() {
        Node n = BASE.withBias(0.3).withBank(15);
        double[] c = n.corners();
        // A link east from (0,5,0): going east the right is south (+z). Probes just inside each drawn corner.
        Graph g = new Graph();
        g.put(n.withId(1).moved(new V3(0, 5, 0)));
        g.put(n.withId(2).moved(new V3(20, 5, 0)));
        g.link(1, 2);
        List<Brush> r = g.generate().values().iterator().next();
        V3 ridge = new V3(10, 5, 0);
        V3 right = ridge.add(new V3(0, c[1], c[0])), left = ridge.add(new V3(0, c[3], c[2]));
        V3 middle = ridge.add(right).add(left).mul(1 / 3.0);
        for (V3 corner : List.of(right, left)) {
            V3 in = corner.add(middle.sub(corner).mul(0.05)), out = corner.sub(middle.sub(corner).mul(0.05));
            assertTrue(r.stream().anyMatch(b -> b.contains(in, 1e-6)), "inside by " + corner);
            assertFalse(r.stream().anyMatch(b -> b.contains(out, 1e-6)), "outside past " + corner);
        }
        // One-sided: the missing side is straight down from the ridge (rolled with the bank).
        double[] one = n.withSides(Node.Sides.RIGHT).corners();
        assertEquals(-n.height() * Math.sin(Math.toRadians(15)), one[2], EPS);
    }

    @Test
    void presetsAreSurfableExceptTheBhopPad() {
        for (Presets.Preset p : Presets.ALL) {
            Node n = p.applyTo(BASE.withTexture("minecraft:block/stone_bricks"));
            assertEquals(p.width(), n.width(), EPS);
            assertEquals("minecraft:block/stone_bricks", n.texture(), "the block stays");
            if (p == Presets.BHOP_PAD) assertFalse(n.surfable(), "a pad is for standing on");
            else assertTrue(n.surfable(), p.name() + " at " + n.slopeDegrees() + " degrees");
        }
    }
}
