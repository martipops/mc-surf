package net.martipops.surf.core.gen;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import net.martipops.surf.core.V3;

/**
 * Ramp shapes other mods add (SurfApi.registerNodeShape): a node whose shape names one follows that path to the
 * next node instead of its kind's. Ids are "namespace:name" (a mod id, then the shape), lowercase.
 */
public final class NodeShapes {
    /**
     * A path from node a to node b: the ridge point a fraction t of the way along (0 at a, 1 at b; blocks, Minecraft
     * axes). before and after are the nodes on either side when the chain has exactly one (a spline needs them), else
     * a's and b's positions mirrored. It should start at a.at() and end at b.at() so ramps join; what it returns is
     * used as given, except a point that isn't finite (or a shape that throws), which makes the link straight.
     */
    @FunctionalInterface
    public interface Shape {
        V3 at(Node a, Node b, V3 before, V3 after, double t);
    }

    /** Longest id. */
    public static final int MAX_ID = 64;
    private static final Pattern ID = Pattern.compile("[a-z0-9_.\\-]+:[a-z0-9_./\\-]+");
    private static final Map<String, Shape> shapes = new ConcurrentHashMap<>();

    private NodeShapes() {}

    /** Whether id is a well-formed shape id. */
    public static boolean validId(String id) {
        return id != null && id.length() <= MAX_ID && ID.matcher(id).matches();
    }

    /** Adds (or replaces) a shape. */
    public static void register(String id, Shape shape) {
        if (!validId(id)) throw new IllegalArgumentException("shape id \"" + id + "\": namespace:name, lowercase");
        if (shape == null) throw new IllegalArgumentException("no shape");
        shapes.put(id, shape);
    }

    /** The shape with this id, or null (none registered: its mod isn't here). */
    public static Shape get(String id) {
        return id == null || id.isEmpty() ? null : shapes.get(id);
    }

    /** The registered ids, sorted. */
    public static List<String> ids() {
        return shapes.keySet().stream().sorted().toList();
    }
}
