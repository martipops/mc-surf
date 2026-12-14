package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Which brushes the importer keeps: surf maps build ramp collision as clip or nodraw brushes (surf_utopia_v3). */
class ImportFilterTest {
    private static final double SLOPE_UP = 0.65; // a ~49 degree surf slope's normal z
    private static final int DETAIL = 0x08000000;

    private static BspReader.RawBrush brush(int contents, String texture, int flags) {
        double side = Math.sqrt(1 - SLOPE_UP * SLOPE_UP);
        return new BspReader.RawBrush(contents, List.of(
            new BspReader.Side(0, side, SLOPE_UP, 100, texture, flags, false), // the slope
            new BspReader.Side(0, 0, -1, 0, texture, flags, false),
            new BspReader.Side(0, -1, 0, 0, texture, flags, false)));
    }

    @Test
    void playerClipRampsAreRamps() {
        // surf_utopia_v3: 190 of these (detail + player clip, textured tools/toolsplayerclip, nodraw).
        BspReader.RawBrush clip = brush(DETAIL | BspReader.CONTENTS_PLAYERCLIP, "TOOLS/TOOLSPLAYERCLIP", BspReader.SURF_NODRAW);
        assertTrue(BspImport.keep(clip, BspImport.Filter.RAMPS));
        assertTrue(BspImport.keep(clip, BspImport.Filter.ALL));
    }

    @Test
    void nodrawSolidRampsAreRamps() {
        BspReader.RawBrush nodraw = brush(BspReader.CONTENTS_SOLID, "TOOLS/TOOLSNODRAW", BspReader.SURF_NODRAW);
        assertTrue(BspImport.keep(nodraw, BspImport.Filter.RAMPS));
    }

    @Test
    void theRunStartsAtTheMapsStartDestination() {
        // surf_kitsune: players spawn in a room whose exit teleports them to "start"; R and the load must agree on it.
        java.util.Map<String, String> ct = java.util.Map.of("classname", "info_player_counterterrorist", "origin", "16 -1240 97");
        java.util.Map<String, String> start = java.util.Map.of("classname", "info_teleport_destination", "targetname", "Start",
            "origin", "0 -1456 200", "angles", "0 90 0");
        BspReader.BspMap map = new BspReader.BspMap(20, List.of(), List.of(ct, start), List.of());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] {0, -1456, 200, 90}, BspImport.spawn(map));
        BspReader.BspMap noStart = new BspReader.BspMap(20, List.of(), List.of(ct), List.of());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new double[] {16, -1240, 97, 0}, BspImport.spawn(noStart));
    }

    @Test
    void brushEntitiesArePlacedAtTheirOriginOrLeftOut() {
        // Three copies of one ramp brush, in model space: owned by a func_brush at x 1000, a trigger_teleport and a
        // func_rotating. Only the func_brush's is solid and standing still in the game; it must land at its origin.
        BspReader.RawBrush slope = brush(BspReader.CONTENTS_SOLID, "CONCRETE/WALL", 0);
        List<BspReader.Side> sides = new java.util.ArrayList<>(slope.sides());
        sides.add(new BspReader.Side(1, 0, 0, 0, "CONCRETE/WALL", 0, false)); // x <= 0
        sides.add(new BspReader.Side(-1, 0, 0, 100, "CONCRETE/WALL", 0, false)); // x >= -100
        BspReader.RawBrush local = new BspReader.RawBrush(slope.contents(), sides);
        List<BspReader.RawBrush> brushes = List.of(
            new BspReader.RawBrush(local.contents(), local.sides(), 1),
            new BspReader.RawBrush(local.contents(), local.sides(), 2),
            new BspReader.RawBrush(local.contents(), local.sides(), 3));
        List<java.util.Map<String, String>> ents = List.of(
            java.util.Map.of("classname", "func_brush", "model", "*1", "origin", "1000 0 0"),
            java.util.Map.of("classname", "trigger_teleport", "model", "*2"),
            java.util.Map.of("classname", "func_rotating", "model", "*3", "origin", "0 0 0"));
        double[] world = {-4096, -4096, -4096, 4096, 4096, 4096};
        BspReader.BspMap map = new BspReader.BspMap(20, brushes, ents, List.of(world, world, world, world));
        List<net.martipops.surf.core.Brush> out = BspImport.convert(map, 1, new net.martipops.surf.core.V3(0, 0, 0),
            BspImport.Filter.ALL, 1).brushes();
        org.junit.jupiter.api.Assertions.assertEquals(1, out.size(), "only the func_brush's");
        // The brush spans Source x -100..0: shifted by +1000 its max x is 1000. The map's
        // spawn (none: the origin) lands at 0, so Minecraft x = Source x.
        org.junit.jupiter.api.Assertions.assertEquals(1000, out.get(0).maxX, 1e-6);
    }

    @Test
    void waterAndLaddersAreNot() {
        int water = 0x20;
        assertFalse(BspImport.keep(brush(water, "WATER/WATER", 0), BspImport.Filter.ALL));
        assertFalse(BspImport.keep(brush(BspReader.CONTENTS_SOLID | BspReader.CONTENTS_LADDER, "TOOLS/TOOLSINVISIBLELADDER", 0),
            BspImport.Filter.ALL));
    }
}
