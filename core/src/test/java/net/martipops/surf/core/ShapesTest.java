package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class ShapesTest {
    @Test
    void wedgeRisesTowardItsFacing() {
        Brush w = Shapes.wedge(0, 0, 0, 4, 4, 4, Shapes.Facing.EAST, 0);
        assertNotNull(w);
        assertTrue(w.contains(new V3(3.9, 3.5, 2), 1e-9));
        assertFalse(w.contains(new V3(0.5, 3.5, 2), 1e-9));
    }

    @Test
    void surfRampHasTwoSlopes() {
        Brush r = Shapes.surfRamp(0, 0, 0, 20, 4, 6, true, 0);
        int slopes = 0;
        for (Brush.Face f : r.faces()) if (f.normal().y > 0.1 && f.normal().y < 0.9) slopes++;
        assertEquals(2, slopes);
    }

    @Test
    void splineMakesPiecesAlongTheCurve() {
        List<Brush> s = Shapes.spline(List.of(new V3(0, 10, 0), new V3(10, 10, 5), new V3(20, 8, 0)), 6, 4, 0);
        assertTrue(s.size() > 15, "pieces: " + s.size());
        for (Brush b : s) assertTrue(b.maxY <= 10.5 && b.minY >= 3.5);
    }
}
