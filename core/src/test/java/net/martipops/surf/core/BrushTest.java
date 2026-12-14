package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class BrushTest {
    @Test
    void wedgeHasFiveSides() {
        Brush w = Brush.hull(1, 0, 0, List.of(
            new V3(0, 0, 0), new V3(4, 0, 0), new V3(0, 0, 4), new V3(4, 0, 4), new V3(4, 4, 0), new V3(4, 4, 4)));
        assertNotNull(w);
        assertEquals(5, w.sides.length / 4);
        assertEquals(5, w.faces().size());
        assertEquals(6, w.vertices().size());
        assertTrue(w.contains(new V3(3, 1, 2), 1e-9));
        assertFalse(w.contains(new V3(1, 3, 2), 1e-9));
    }

    @Test
    void facesWindCounterClockwiseFromOutside() {
        Brush b = Brush.box(1, 0, 0, 0, 0, 0, 1, 1, 1);
        for (Brush.Face f : b.faces()) {
            List<V3> p = f.points();
            V3 n = p.get(1).sub(p.get(0)).cross(p.get(2).sub(p.get(0)));
            assertTrue(n.dot(f.normal()) > 0, "face " + f.normal());
        }
    }

    @Test
    void encodingRoundTrips() throws Exception {
        BrushSet set = new BrushSet();
        set.add(Brush.box(7, 3, 0xFF8800, 0, 0, 0, 2, 3, 4));
        List<Brush> back = BrushSet.decode(BrushSet.encode(set.all()));
        assertEquals(1, back.size());
        assertEquals(7, back.get(0).id);
        assertEquals(3, back.get(0).group);
        assertEquals(0xFF8800, back.get(0).color);
        assertEquals(4, back.get(0).maxZ, 1e-9);
    }

    @Test
    void queryFindsBrushesOnce() {
        BrushSet set = new BrushSet();
        set.add(Brush.box(1, 0, 0, 0, 0, 0, 40, 40, 40));
        int[] n = {0};
        set.query(-1, -1, -1, 41, 41, 41, b -> n[0]++);
        assertEquals(1, n[0]);
        set.remove(1);
        n[0] = 0;
        set.query(-1, -1, -1, 41, 41, 41, b -> n[0]++);
        assertEquals(0, n[0]);
    }

    @Test
    void raycastHitsTheNearFace() {
        Brush b = Brush.box(1, 0, 0, 5, 0, 0, 6, 1, 1);
        assertEquals(5, b.raycast(new V3(0, 0.5, 0.5), new V3(1, 0, 0), 100), 1e-9);
        assertEquals(-1, b.raycast(new V3(0, 5, 0.5), new V3(1, 0, 0), 100), 1e-9);
    }
}
