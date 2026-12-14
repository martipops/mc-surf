package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

class RampCostTest {
    private static final double LENGTH = 40, WIDTH = 8, HEIGHT = 5;
    private static final String STONE = "minecraft:block/stone_bricks";

    private static Graph straight(double length, String texture) {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 10, 0), Node.Kind.LINE).withSize(WIDTH, HEIGHT).withTexture(texture));
        g.put(Node.at(2, new V3(length, 10, 0), Node.Kind.LINE).withSize(WIDTH, HEIGHT).withTexture(texture));
        g.link(1, 2);
        return g;
    }

    @Test
    void aStraightRampCostsItsSurfaceInItsBlock() {
        Map<String, Double> a = RampCost.areas(straight(LENGTH, STONE));
        assertEquals(1, a.size(), a.toString());
        double surf = 2 * LENGTH * Math.hypot(WIDTH / 2, HEIGHT);
        double area = a.get(STONE);
        // The two surf faces and, at most, the two end triangles: the underside isn't surface.
        assertTrue(area >= surf - 1e-6 && area <= surf + WIDTH * HEIGHT + 1e-6, "area " + area + ", surf faces " + surf);
        Map<String, Integer> items = RampCost.items(a);
        assertEquals(Map.of("minecraft:stone_bricks", (int) Math.ceil(area / RampCost.AREA_PER_ITEM)), items);
    }

    @Test
    void longerCostsMoreAndShorterRefunds() {
        Map<String, Double> shortRamp = RampCost.areas(straight(LENGTH / 2, STONE)), longRamp = RampCost.areas(straight(LENGTH, STONE));
        int more = RampCost.change(shortRamp, longRamp).get("minecraft:stone_bricks");
        assertTrue(more > 0);
        assertEquals(-more, RampCost.change(longRamp, shortRamp).get("minecraft:stone_bricks"));
        assertTrue(RampCost.change(longRamp, longRamp).isEmpty(), "no change, nothing to pay");
    }

    @Test
    void colourOnlyRampsAreFree() {
        assertTrue(RampCost.items(RampCost.areas(straight(LENGTH, Palette.NONE))).isEmpty());
    }

    @Test
    void texturesNameTheirBlocks() {
        assertEquals("minecraft:quartz_block", RampCost.blockItem("minecraft:block/quartz_block_side"));
        assertEquals("minecraft:sandstone", RampCost.blockItem("minecraft:block/sandstone_top"));
        assertEquals("minecraft:oak_planks", RampCost.blockItem("minecraft:block/oak_planks"));
    }

    @Test
    void polygonArea() {
        assertEquals(6, RampCost.area(List.of(V3.ZERO, new V3(3, 0, 0), new V3(3, 0, 2), new V3(0, 0, 2))), 1e-9);
    }
}
