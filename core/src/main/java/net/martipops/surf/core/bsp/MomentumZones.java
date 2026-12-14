package net.martipops.surf.core.bsp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.core.Json;
import net.martipops.surf.core.Zone;

/**
 * Momentum Mod's zone files (maps/zones/online/&lt;map&gt;.json, docs/maps.md): the main track's start, checkpoints
 * (stage starts on a linear map) and end. A region is a polygon prism; we keep its bounding box, a little larger than a
 * slanted or rounded region. Momentum ships its own map versions, so a file is checked against the map first: every
 * teleport destination it names must exist, and every region must lie inside the map.
 */
public final class MomentumZones {
    /** A zone in Source units: the box, then where a reset to it puts you (x, y, z, yaw). */
    public record SourceZone(Zone.Kind kind, int index, double[] box, double[] dest, int track) {}

    /** Units a region may stick out of the world's bounds and still count as this map's. */
    private static final double BOUNDS_SLACK = 64;

    private MomentumZones() {}

    /**
     * The zones of the main track (start first), then each bonus as track 1, 2... Throws IllegalArgumentException if
     * the file doesn't fit this map. A bonus that doesn't fit is an error too: the file is for another version.
     */
    @SuppressWarnings("unchecked")
    public static List<SourceZone> read(String json, BspReader.BspMap map) {
        Map<String, Object> root = (Map<String, Object>) Json.parse(json);
        Map<String, Object> tracks = (Map<String, Object>) need(root, "tracks");
        Map<String, Object> main = (Map<String, Object>) need(tracks, "main");
        Map<String, double[]> targets = targets(map);
        double[] world = map.models().isEmpty() ? null : map.models().get(0);
        List<SourceZone> out = new ArrayList<>();
        track((Map<String, Object>) need(main, "zones"), Zone.MAIN, targets, world, out);
        if (out.stream().noneMatch(z -> z.kind() == Zone.Kind.START)) throw new IllegalArgumentException("no start zone");
        Object bonuses = tracks.get("bonuses");
        if (bonuses instanceof List<?> list) {
            for (int b = 0; b < list.size() && b < Zone.MAX_TRACK; b++) {
                Object zones = list.get(b) instanceof Map<?, ?> m ? m.get("zones") : null;
                if (zones instanceof Map<?, ?> z) track((Map<String, Object>) z, b + 1, targets, world, out);
            }
        }
        return out;
    }

    /** One track's zones: each segment's checkpoints (the first of the first segment is the start), then the end. */
    @SuppressWarnings("unchecked")
    private static void track(Map<String, Object> zones, int track, Map<String, double[]> targets, double[] world, List<SourceZone> out) {
        int checkpoint = 0;
        List<Object> segments = (List<Object>) need(zones, "segments");
        for (int s = 0; s < segments.size(); s++) {
            List<Object> cps = (List<Object>) need((Map<String, Object>) segments.get(s), "checkpoints");
            for (int k = 0; k < cps.size(); k++) {
                boolean start = s == 0 && k == 0;
                Zone.Kind kind = start ? Zone.Kind.START : Zone.Kind.CHECKPOINT;
                int index = start ? 0 : ++checkpoint;
                for (Object r : (List<Object>) need((Map<String, Object>) cps.get(k), "regions")) {
                    out.add(region((Map<String, Object>) r, kind, index, targets, world, track));
                }
            }
        }
        Object end = zones.get("end");
        if (end != null) {
            for (Object r : (List<Object>) need((Map<String, Object>) end, "regions")) {
                out.add(region((Map<String, Object>) r, Zone.Kind.END, 0, targets, world, track));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static SourceZone region(Map<String, Object> r, Zone.Kind kind, int index, Map<String, double[]> targets, double[] world, int track) {
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        for (Object p : (List<Object>) need(r, "points")) {
            List<Object> xy = (List<Object>) p;
            double x = ((Number) xy.get(0)).doubleValue(), y = ((Number) xy.get(1)).doubleValue();
            x0 = Math.min(x0, x); y0 = Math.min(y0, y);
            x1 = Math.max(x1, x); y1 = Math.max(y1, y);
        }
        double bottom = ((Number) need(r, "bottom")).doubleValue(), height = ((Number) need(r, "height")).doubleValue();
        double[] box = {x0, y0, bottom, x1, y1, bottom + height};
        if (world != null && (x0 < world[0] - BOUNDS_SLACK || y0 < world[1] - BOUNDS_SLACK || bottom < world[2] - BOUNDS_SLACK
            || x1 > world[3] + BOUNDS_SLACK || y1 > world[4] + BOUNDS_SLACK || bottom + height > world[5] + BOUNDS_SLACK)) {
            throw new IllegalArgumentException(kind + " zone lies outside this map: a different version of it?");
        }
        double[] dest;
        Object name = r.get("teleDestTargetname");
        Object pos = r.get("teleDestPos");
        if (name instanceof String n && !n.isEmpty()) {
            dest = targets.get(n.toLowerCase(Locale.ROOT));
            if (dest == null) throw new IllegalArgumentException("the zones name a teleport destination \"" + n + "\" this map doesn't have");
        } else if (pos instanceof List<?> l && l.size() >= 3) {
            Object yaw = r.get("teleDestYaw");
            dest = new double[] {((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue(), ((Number) l.get(2)).doubleValue(),
                yaw instanceof Number y ? y.doubleValue() : 0};
        } else {
            dest = new double[] {(x0 + x1) / 2, (y0 + y1) / 2, bottom, 0};
        }
        return new SourceZone(kind, index, box, dest, track);
    }

    private static Object need(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (v == null) throw new IllegalArgumentException("zone file has no \"" + key + "\"");
        return v;
    }

    /** targetname (lower case) to origin and yaw, the first entity of each name with an origin. */
    static Map<String, double[]> targets(BspReader.BspMap map) {
        Map<String, double[]> t = new HashMap<>();
        for (Map<String, String> e : map.entities()) {
            String name = e.get("targetname");
            double[] org = BspImport.numbers(e.get("origin"), 3);
            if (name == null || org == null) continue;
            double[] ang = BspImport.numbers(e.get("angles"), 3);
            t.putIfAbsent(name.toLowerCase(Locale.ROOT), new double[] {org[0], org[1], org[2], ang == null ? 0 : ang[1]});
        }
        return t;
    }
}
