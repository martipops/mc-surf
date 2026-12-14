package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The tutorial map is a whole course: start, checkpoints in order, end, ramps you can surf, signs that fit. */
class TutorialTest {
    /** Characters that fit on a line of a sign. */
    private static final int SIGN_CHARS = 15;
    /** Steepest standable slope's normal y (45.57 degrees): ramp sides must be steeper. */
    private static final double STANDABLE_NORMAL_Y = 0.7;

    private final SurfMap map = Tutorial.map();

    @Test
    void itIsACourseInStages() {
        List<Zone> z = map.zones;
        assertEquals(1, z.stream().filter(q -> q.kind() == Zone.Kind.START).count());
        assertEquals(1, z.stream().filter(q -> q.kind() == Zone.Kind.END).count());
        assertEquals(List.of(1, 2, 3), z.stream().filter(q -> q.kind() == Zone.Kind.CHECKPOINT).map(Zone::index).sorted().toList());
        // Stages run towards +x: start, checkpoints, end.
        double last = Double.NEGATIVE_INFINITY;
        for (Zone.Kind k : new Zone.Kind[] {Zone.Kind.START, Zone.Kind.CHECKPOINT, Zone.Kind.END}) {
            for (Zone q : z.stream().filter(q -> q.kind() == k).sorted((a, b) -> Integer.compare(a.index(), b.index())).toList()) {
                assertTrue(q.minX() > last, k + " " + q.index() + " after the one before");
                last = q.minX();
            }
        }
        assertTrue(z.stream().filter(q -> q.kind() == Zone.Kind.TELEPORT).count() >= 4, "a fall catch per stage");
    }

    @Test
    void everyPlaceYouAreSentToStandsOnSomething() {
        assertTrue(supported(map.spawn), "spawn");
        for (Zone q : map.zones) {
            V3 to = new V3(q.destX(), q.destY(), q.destZ());
            assertTrue(supported(to), q.kind() + " " + q.index() + " sends you to " + to + ", above nothing");
            assertTrue(!q.touches(to.x - 0.4, to.y, to.z - 0.4, to.x + 0.4, to.y + 1.8, to.z + 0.4) || q.kind() != Zone.Kind.TELEPORT,
                "a fall catch doesn't send you into itself");
        }
    }

    /** Some brush is under the point (within its x/z span, top at or below it). */
    private boolean supported(V3 p) {
        return map.brushes.stream().anyMatch(b -> b.minX <= p.x && p.x <= b.maxX && b.minZ <= p.z && p.z <= b.maxZ && b.minY <= p.y);
    }

    @Test
    void rampsAreSurfableAndSignsFit() {
        long slopes = map.brushes.stream().flatMap(b -> b.faces().stream())
            .filter(f -> f.normal().y > 0.1 && f.normal().y < STANDABLE_NORMAL_Y).count();
        assertEquals(4, slopes, "two ramps, two sides each, steeper than standable");
        assertTrue(map.signs.size() >= 6);
        for (SurfMap.Sign s : map.signs) {
            assertTrue(s.lines().size() <= SurfMap.SIGN_LINES);
            for (String l : s.lines()) assertTrue(l.length() <= SIGN_CHARS, "\"" + l + "\" fits on a sign");
        }
        SurfMap again = SurfMap.parse(map.encode());
        assertEquals(map.encode(), again.encode(), "written as a map file, it reads back the same");
    }
}
