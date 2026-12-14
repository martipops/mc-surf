package net.martipops.surf.core.gen;

import java.util.Collection;
import java.util.List;
import net.martipops.surf.core.V3;

/**
 * Where the builder puts a point, and which point the crosshair is on. Engine-free and shared: the server places
 * with it and the client draws its preview ghost with it, so the ghost is exactly where the point will go.
 */
public final class Placement {
    /** Points snap to this grid (blocks). */
    public static final double GRID = 0.5;
    /** The build distance for points placed in the air (blocks): its range and the starting value. */
    public static final double MIN_DISTANCE = 2, MAX_DISTANCE = 32, DEFAULT_DISTANCE = 8;
    /** One sneak + scroll notch changes the build distance by this much. */
    public static final double DISTANCE_STEP = 1;
    /** A point this close in height to the selected one goes level with it (blocks). */
    public static final double LEVEL_SNAP = 0.75;
    /** The crosshair is on a point when its ray passes this close to it (blocks). */
    public static final double PICK_RADIUS = 0.6;
    /** How far away a point can be picked: as far as points can be placed, and its pick radius. */
    public static final double PICK_REACH = MAX_DISTANCE + PICK_RADIUS;

    /** Which snap placed a point (shown to the player). */
    public enum Snap { GRID, LEVEL }

    /** A point to place, and the snap that put it there. */
    public record Target(V3 at, Snap snap) {}

    private Placement() {}

    /**
     * Where the next point goes. hit is where the crosshair meets a block within reach (null: aiming at the air, so
     * the point goes distance blocks along the look); selected is the selected point's position (null: none).
     */
    public static Target target(V3 eye, V3 dir, V3 hit, double distance, V3 selected) {
        V3 raw = hit != null ? hit : eye.addScaled(dir.normalized(), clampDistance(distance));
        V3 p = snapToGrid(raw);
        if (selected != null && Math.abs(raw.y - selected.y) < LEVEL_SNAP) {
            return new Target(p.withY(selected.y), Snap.LEVEL);
        }
        return new Target(p, Snap.GRID);
    }

    /** A build distance kept within range. */
    public static double clampDistance(double d) {
        if (!Double.isFinite(d)) return DEFAULT_DISTANCE;
        return Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, d));
    }

    /** The nearest grid point. */
    public static V3 snapToGrid(V3 p) {
        return new V3(snap(p.x), snap(p.y), snap(p.z));
    }

    private static double snap(double v) {
        return Math.round(v / GRID) * GRID;
    }

    /**
     * The point the crosshair is on: the nearest one in front within reach whose distance from the look ray is under
     * PICK_RADIUS, or null.
     */
    public static Node pick(Collection<Node> nodes, V3 eye, V3 dir, double reach) {
        List<Node> list = List.copyOf(nodes);
        int i = pickIndex(list.stream().map(Node::at).toList(), eye, dir, reach);
        return i < 0 ? null : list.get(i);
    }

    /** As pick, for any marker points: the index of the one the crosshair is on, or -1. */
    public static int pickIndex(List<V3> points, V3 eye, V3 dir, double reach) {
        V3 d = dir.normalized();
        int best = -1;
        double bestAlong = Double.POSITIVE_INFINITY;
        for (int i = 0; i < points.size(); i++) {
            V3 to = points.get(i).sub(eye);
            double along = to.dot(d);
            if (along < 0 || along > reach) continue;
            double off = to.sub(d.mul(along)).length();
            if (off < PICK_RADIUS && along < bestAlong) {
                best = i;
                bestAlong = along;
            }
        }
        return best;
    }
}
