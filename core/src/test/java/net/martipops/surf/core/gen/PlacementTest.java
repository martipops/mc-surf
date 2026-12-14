package net.martipops.surf.core.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

class PlacementTest {
    private static final double EPS = 1e-9;
    private static final V3 EYE = new V3(0, 10, 0);
    private static final V3 EAST = new V3(1, 0, 0);

    private static void near(V3 want, V3 got) {
        assertEquals(want.x, got.x, EPS, "x");
        assertEquals(want.y, got.y, EPS, "y");
        assertEquals(want.z, got.z, EPS, "z");
    }

    @Test
    void aimingAtTheAirPlacesAtTheBuildDistance() {
        Placement.Target t = Placement.target(EYE, EAST, null, 12, null);
        near(new V3(12, 10, 0), t.at());
        assertEquals(Placement.Snap.GRID, t.snap());
    }

    @Test
    void theDistanceStaysInRange() {
        near(new V3(Placement.MAX_DISTANCE, 10, 0), Placement.target(EYE, EAST, null, 500, null).at());
        near(new V3(Placement.MIN_DISTANCE, 10, 0), Placement.target(EYE, EAST, null, 0, null).at());
        assertEquals(Placement.DEFAULT_DISTANCE, Placement.clampDistance(Double.NaN), EPS);
    }

    @Test
    void pointsSnapToTheHalfBlockGrid() {
        near(new V3(3.5, 7, -2), Placement.snapToGrid(new V3(3.6, 7.1, -2.2)));
    }

    @Test
    void aBlockUnderTheCrosshairWinsOverTheDistance() {
        near(new V3(4, 64, 1.5), Placement.target(EYE, EAST, new V3(4.1, 64, 1.4), 12, null).at());
    }

    @Test
    void closeInHeightToTheSelectedPointGoesLevelWithIt() {
        V3 selected = new V3(0, 10.3, 5);
        Placement.Target t = Placement.target(EYE, EAST, null, 6, selected);
        assertEquals(10.3, t.at().y, EPS);
        assertEquals(Placement.Snap.LEVEL, t.snap());
        // Far above it: the grid only.
        Placement.Target up = Placement.target(EYE, new V3(1, 1, 0), null, 6, selected);
        assertEquals(Placement.Snap.GRID, up.snap());
    }

    @Test
    void pickTakesTheNearestPointOnTheLookRay() {
        Node far = Node.at(1, new V3(10, 10, 0.3), Node.Kind.LINE);
        Node nearOne = Node.at(2, new V3(5, 10.2, 0), Node.Kind.LINE);
        Node off = Node.at(3, new V3(3, 12, 0), Node.Kind.LINE);
        Node behind = Node.at(4, new V3(-2, 10, 0), Node.Kind.LINE);
        assertEquals(2, Placement.pick(List.of(far, nearOne, off, behind), EYE, EAST, 20).id());
        assertEquals(1, Placement.pick(List.of(far, off, behind), EYE, EAST, 20).id());
        assertNull(Placement.pick(List.of(far), EYE, EAST, 8), "out of reach");
        assertNull(Placement.pick(List.of(off, behind), EYE, EAST, 20));
    }

    @Test
    void pickIndexPicksMarkersTheSameWay() {
        List<V3> markers = List.of(new V3(10, 10, 0.3), new V3(5, 10.2, 0), new V3(5, 13, 0));
        assertEquals(1, Placement.pickIndex(markers, EYE, EAST, 20), "the nearest on the ray");
        assertEquals(-1, Placement.pickIndex(markers, EYE, EAST, 4), "out of reach");
        assertEquals(-1, Placement.pickIndex(List.of(), EYE, EAST, 20));
    }
}
