package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.martipops.surf.core.bsp.BspImport;
import org.junit.jupiter.api.Test;

class SurfMapTest {
    private static final String SMALL = """
        {
          "format": 1, "name": "surf_small", "author": "me",
          "spawn": {"at": [0, 1, 0], "yaw": -90},
          "brushes": [
            {"box": [-2, 0, -2, 2, 1, 2], "color": "#336699"},
            {"ramp": {"box": [4, -8, -6, 40, 0, 6], "along": "x"}},
            {"points": [0,5,0, 1,5,0, 0,6,0, 0,5,1], "solid": false},
            {"planes": [1,0,0,10, -1,0,0,-9, 0,1,0,3, 0,-1,0,0, 0,0,1,1, 0,0,-1,1], "drawn": false}
          ],
          "zones": [
            {"kind": "start", "box": [-2, 1, -2, 2, 4, 2], "to": [0, 1, 0], "yaw": -90},
            {"kind": "checkpoint", "index": 1, "box": [10, 0, -6, 12, 4, 6], "to": [11, 1, 0]},
            {"kind": "teleport", "box": [-50, -40, -50, 50, -30, 50], "to": [0, 1, 0], "filter": "standing"}
          ],
          "signs": [{"at": [1.5, 1, 1.9], "yaw": -90, "lines": ["Hello", "there"]}]
        }
        """;

    @Test
    void shorthandBrushesZonesAndSignsRead() {
        SurfMap m = SurfMap.parse(SMALL);
        assertEquals("surf_small", m.name);
        assertEquals(4, m.brushes.size());
        assertEquals(0x336699, m.brushes.get(0).color);
        assertTrue(m.brushes.get(1).faces().stream().anyMatch(f -> f.normal().y > 0.5 && f.normal().y < 0.7), "a surfable slope");
        assertFalse(m.brushes.get(2).solid);
        assertTrue(m.brushes.get(3).faces().stream().noneMatch(Brush.Face::drawn), "an invisible wall");
        assertEquals(Zone.Kind.CHECKPOINT, m.zones.get(1).kind());
        assertEquals(1, m.zones.get(1).index());
        assertEquals(Zone.Filter.STANDING, m.zones.get(2).filter());
        same(new V3(1, 1, 1), m.signs.get(0).at(), "a sign is in a block");
    }

    private static void same(V3 want, V3 got, String what) {
        assertArrayEquals(new double[] {want.x, want.y, want.z}, new double[] {got.x, got.y, got.z}, 1e-9, what);
    }

    @Test
    void encodeReadsBackTheSame() {
        SurfMap m = SurfMap.parse(SMALL);
        SurfMap again = SurfMap.parse(m.encode());
        assertEquals(m.encode(), again.encode());
        assertEquals(m.brushes.size(), again.brushes.size());
        for (int i = 0; i < m.brushes.size(); i++) {
            assertArrayEquals(m.brushes.get(i).sides, again.brushes.get(i).sides, 1e-12);
            assertEquals(m.brushes.get(i).solid, again.brushes.get(i).solid);
        }
        same(m.signs.get(0).at(), again.signs.get(0).at(), "the sign");
        assertEquals(m.signs.get(0).lines(), again.signs.get(0).lines());
    }

    @Test
    void placingMovesEverythingByWholeBlocksFromTheSpawn() {
        SurfMap m = SurfMap.parse(SMALL);
        BspImport.Result r = m.place(new V3(100.3, 64.6, -20.2), 7);
        // Spawn (0, 1, 0) moved by whole blocks to nearest the anchor, resting on the floor under it as a BSP spawn does.
        assertArrayEquals(new double[] {100, 65, -20}, new double[] {r.spawn().x, r.spawn().y, r.spawn().z}, 0.01);
        assertTrue(r.spawn().y > 65, "a hair above the floor, where the movement code stands a player");
        V3 o = new V3(100, 64, -20);
        assertEquals(m.brushes.get(0).minX + o.x, r.brushes().get(0).minX, 1e-9);
        assertEquals(m.brushes.get(0).maxY + o.y, r.brushes().get(0).maxY, 1e-9);
        assertTrue(r.brushes().stream().allMatch(b -> b.group == 7) && r.zones().stream().allMatch(z -> z.group() == 7));
        assertEquals(11 + o.x, r.zones().get(1).destX(), 1e-9);
        same(new V3(101, 65, -19), r.signs().get(0).at(), "the sign");
        // Runs keep positions in map space: unplace undoes place.
        double[] back = BspImport.Result.unplace(r.origin(), r.scale(), BspImport.Result.place(r.origin(), r.scale(), 3, 4, 5));
        assertArrayEquals(new double[] {3, 4, 5}, back, 1e-9);
    }

    /** The example in docs/maps.md reads. */
    @Test
    void theDocsExampleReads() throws java.io.IOException {
        String doc = java.nio.file.Files.readString(java.nio.file.Path.of("..", "docs", "maps.md"));
        int from = doc.indexOf("```json") + "```json".length(), to = doc.indexOf("```", from);
        SurfMap m = SurfMap.parse(doc.substring(from, to));
        assertEquals(3, m.brushes.size());
        assertEquals(3, m.zones.size());
        assertEquals(1, m.signs.size());
    }

    @Test
    void mistakesSayWhere() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> SurfMap.parse("{\"spawn\": {\"at\": [0,0,0]}, \"brushes\": [{\"box\": [0,0,0,1,1]}]}"));
        assertTrue(e.getMessage().contains("brushes[0].box"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class,
            () -> SurfMap.parse("{\"spawn\": {\"at\": [0,0,0]}, \"zones\": [{\"kind\": \"lava\", \"box\": [0,0,0,1,1,1], \"to\": [0,0,0]}]}"));
        assertTrue(e.getMessage().contains("zones[0].kind"), e.getMessage());
        e = assertThrows(IllegalArgumentException.class, () -> SurfMap.parse("{\"format\": 3, \"spawn\": {\"at\": [0,0,0]}}"));
        assertTrue(e.getMessage().contains("newer"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> SurfMap.parse("{\"brushes\": []}"), "a spawn is needed");
        assertThrows(IllegalArgumentException.class,
            () -> SurfMap.parse("{\"spawn\": {\"at\": [0,0,0]}, \"signs\": [{\"at\": [0,0,0], \"lines\": [\"1\",\"2\",\"3\",\"4\",\"5\"]}]}"));
        assertEquals(List.of(), SurfMap.parse("{\"spawn\": {\"at\": [0,0,0]}}").brushes, "everything but the spawn is optional");
    }
}
