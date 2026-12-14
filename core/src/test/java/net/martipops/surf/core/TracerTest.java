package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The box trace against a slanted brush must match the exact brush + box shape: no invisible walls past edges. */
class TracerTest {
    private static final double BOUNDARY = 1e-3;

    @Test
    void solidTestMatchesTheExactBrushPlusBoxShape() {
        // A tetrahedron whose edges run diagonally: faces alone overreach past them; edge bevels must fix it.
        List<V3> tet = List.of(new V3(0, 0, 0), new V3(4, 0, 0), new V3(0, 0, 4), new V3(0, 3, 0));
        Brush b = Brush.hull(1, 0, 0, tet);
        assertNotNull(b);
        BrushSet set = new BrushSet();
        set.add(b);
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, 1.0);
        V3 mins = new V3(-0.5, 0, -0.5), maxs = new V3(0.5, 1.8, 0.5);
        // The exact shape: the hull of every brush vertex minus every box corner (the origin sits at the feet).
        List<V3> sum = new ArrayList<>();
        for (V3 v : tet) {
            for (int c = 0; c < 8; c++) {
                V3 corner = new V3((c & 1) == 0 ? mins.x : maxs.x, (c & 2) == 0 ? mins.y : maxs.y, (c & 4) == 0 ? mins.z : maxs.z);
                sum.add(v.sub(corner));
            }
        }
        Brush exact = Brush.hull(2, 0, 0, sum);
        assertNotNull(exact);
        int checked = 0, wrong = 0;
        for (double x = -2; x <= 6; x += 0.13) {
            for (double y = -3; y <= 4; y += 0.13) {
                for (double z = -2; z <= 6; z += 0.13) {
                    V3 p = new V3(x, y, z);
                    boolean inside = exact.contains(p, -BOUNDARY);
                    boolean outside = !exact.contains(p, BOUNDARY);
                    if (!inside && !outside) continue;
                    checked++;
                    if (t.trace(p, p, mins, maxs).startSolid != inside) wrong++;
                }
            }
        }
        assertEquals(0, wrong, "of " + checked + " points");
    }

    /**
     * A sweep the tracer calls clear never ends inside the brush. The case is a real one (drawn sections' V preset on a
     * spline, 2026-12-14): the hull, wedged in the V, rests DIST_EPSILON off one wall prism's side and a little inside
     * that prism's bevel a degree off it. Sliding along the other wall it creeps out of the bevel while moving into
     * the side. Quake's leave epsilon calls the brush left before it's entered, so CS:S lets the hull sink into the
     * wall and the next trace starts in solid (ALL_SOLID: stopped dead).
     */
    @Test
    void aSweepIntoTheSideItRestsOnIsAHitThoughItLeavesABevel() {
        // The wall prism's real sides (blocks), as generated; its bevels follow from them.
        double[] sides = {
            0.9302715872183669, 0.3664945382468351, -0.01662911451218841, 15.847690071225559,
            0.009358428131099493, 0.02160639117125403, 0.9997227534088987, -22.67852953434428,
            -0.03139561347618575, 0.03436711045630668, -0.9989160210815211, 26.335888178337154,
            0.3628087598414777, -0.9122969377350801, 0.18995815639630853, -47.79565431839461,
            -0.9302715872183669, -0.3664945382468351, 0.016629114512189222, -14.324497028079456};
        BrushSet set = new BrushSet();
        set.add(Brush.fromPlanes(131, 0, 0, sides));
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, 1.0 / 40);
        V3 from = new V3(-71.80440044356766, 1909.4336937704409, -967.5703251350129);
        V3 to = new V3(-72.41625150127717, 1911.1271470498114, -957.6444931345334);
        V3 mins = Movement.HULL_MINS, maxs = Movement.HULL_MAXS;
        assertFalse(t.trace(from, from, mins, maxs).startSolid, "the hull starts clear of the wall");

        Tracer.Result ours = t.trace(from, to, mins, maxs);
        assertTrue(ours.hit(), "the sweep runs into the side it rests on");
        assertTrue(ours.normal.dot(new V3(sides[0], sides[1], sides[2])) > 0.9999, "the hit is that side: " + ours.normal);
        assertFalse(t.trace(ours.end, ours.end, mins, maxs).startSolid, "and stops outside the wall");

        t.cssEntry(true);
        Tracer.Result css = t.trace(from, to, mins, maxs);
        assertFalse(css.hit(), "CS:S's tracer calls the sweep clear");
        V3 sunk = from.add(to.sub(from).mul(0.2856)); // where the slide stopped on the next wall piece
        assertTrue(t.trace(sunk, sunk, mins, maxs).startSolid, "and lets the hull into the wall");
    }
}
