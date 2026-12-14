package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.core.bsp.BspImport;

/**
 * mc-surf's own map format: one JSON file, in Minecraft blocks and axes (y up). Brushes, timer and teleport zones,
 * the spawn, hint signs and a name, author and description. Placing it puts its spawn where the player chose; every
 * other point keeps its offset from the spawn. Written by datapacks and the tutorial; documented in docs/maps.md.
 *
 * <p>A brush is given as {@code planes} (nx, ny, nz, d per plane, n·p <= d inside), a {@code box} (x0, y0, z0, x1,
 * y1, z1), a {@code ramp} (a box with a ridge along {@code along}, "x" or "z", sloping down both sides) or
 * {@code points} (their convex hull, x y z flattened). Optional: {@code color} "#rrggbb", {@code solid} false (drawn,
 * not collided: decoration), {@code drawn} false (collided, not drawn: an invisible wall).
 */
public final class SurfMap {
    public static final int FORMAT = 1;
    public static final String EXTENSION = ".json";
    /** Sanity limits on a parsed file. */
    public static final int MAX_BRUSHES = 1 << 17, MAX_ZONES = 1 << 12, MAX_SIGNS = 1 << 10, SIGN_LINES = 4, SIGN_LINE_CHARS = 64;
    private static final int DEFAULT_COLOR = 0xB0B0B0;
    private static final int OPAQUE = 0xFF000000;
    private static final int RGB = 0xFFFFFF;
    private static final int HEX = 16;
    private static final int BOX_NUMBERS = 6, POINT_NUMBERS = 3, PLANE_NUMBERS = 4;

    /** A hint sign: a standing sign at a block position (the block it's in), turned to yaw (Minecraft degrees). */
    public record Sign(V3 at, float yaw, List<String> lines) {
        public Sign {
            lines = List.copyOf(lines);
        }
    }

    public final String name, author, description;
    public final V3 spawn;
    public final float spawnYaw;
    public final List<Brush> brushes;
    public final List<Zone> zones;
    public final List<Sign> signs;

    public SurfMap(String name, String author, String description, V3 spawn, float spawnYaw, List<Brush> brushes, List<Zone> zones,
                   List<Sign> signs) {
        this.name = name;
        this.author = author;
        this.description = description;
        this.spawn = spawn;
        this.spawnYaw = spawnYaw;
        this.brushes = List.copyOf(brushes);
        this.zones = List.copyOf(zones);
        this.signs = List.copyOf(signs);
    }

    /**
     * The map placed with its spawn at anchor (moved by whole blocks, so the map keeps to the block grid and its
     * signs stand where it says), its brushes and zones in this group (scale 1: it's in blocks).
     */
    public BspImport.Result place(V3 anchor, int group) {
        V3 d = anchor.sub(spawn);
        V3 o = new V3(Math.rint(d.x), Math.rint(d.y), Math.rint(d.z));
        anchor = spawn.add(o);
        List<Brush> bs = new ArrayList<>(brushes.size());
        for (Brush b : brushes) bs.add(moved(b, o).withId(0, group));
        List<Zone> zs = new ArrayList<>(zones.size());
        for (Zone z : zones) {
            Zone m = moved(z, o, group);
            V3 at = new V3(m.destX(), m.destY(), m.destZ());
            V3 to = m.kind() == Zone.Kind.PUSH ? at : settle(bs, at);
            zs.add(new Zone(group, m.minX(), m.minY(), m.minZ(), m.maxX(), m.maxY(), m.maxZ(), to.x, to.y, to.z, m.yaw(), m.kind(),
                m.index(), m.shapes(), m.filter(), m.track()));
        }
        List<Sign> ss = new ArrayList<>(signs.size());
        for (Sign s : signs) ss.add(new Sign(s.at.add(o), s.yaw, s.lines));
        // origin and scale as BspImport's (Result.place / unplace): with scale 1 a map point p is at toMc(p) + origin.
        return new BspImport.Result(bs, settle(bs, anchor), spawnYaw, 0, zs, o, 1, anchor, ss);
    }

    /** Hull traces run in Source units: this many blocks each (the import default, 40 units a block). */
    private static final double TRACE_SCALE = 1.0 / 40;
    /** A point is lifted this much (blocks) before it's dropped onto the floor, so a point on the floor finds it. */
    private static final double SETTLE_LIFT = 0.25;

    /**
     * Where a player sent to p comes to rest: dropped onto the floor under it as a BSP spawn is (resting a hair above
     * it, where the movement code leaves a player standing), or p itself in the air (a drop onto a ramp).
     */
    private static V3 settle(List<Brush> placed, V3 p) {
        V3 lifted = p.add(new V3(0, SETTLE_LIFT, 0));
        V3 rest = BspImport.onFloor(placed, lifted, TRACE_SCALE);
        return rest == lifted || rest.y < p.y - SETTLE_LIFT ? p : rest;
    }

    static Brush moved(Brush b, V3 o) {
        double[] p = b.sides.clone();
        for (int i = 0; i + 3 < p.length; i += PLANE_NUMBERS) p[i + 3] += p[i] * o.x + p[i + 1] * o.y + p[i + 2] * o.z;
        Brush m = Brush.fromPlanes(b.id, b.group, b.color, p, b.sideColors());
        return m.withSolid(b.solid);
    }

    static Zone moved(Zone z, V3 o, int group) {
        List<double[]> shapes = new ArrayList<>();
        for (double[] s : z.shapes()) {
            double[] q = s.clone();
            for (int i = 0; i + 3 < q.length; i += PLANE_NUMBERS) q[i + 3] += q[i] * o.x + q[i + 1] * o.y + q[i + 2] * o.z;
            shapes.add(q);
        }
        // A push's "destination" is its velocity: it doesn't move with the map.
        V3 d = z.kind() == Zone.Kind.PUSH ? V3.ZERO : o;
        return new Zone(group, z.minX() + o.x, z.minY() + o.y, z.minZ() + o.z, z.maxX() + o.x, z.maxY() + o.y, z.maxZ() + o.z,
            z.destX() + d.x, z.destY() + d.y, z.destZ() + d.z, z.yaw(), z.kind(), z.index(), shapes, z.filter(), z.track());
    }

    // --- reading ---

    /** Reads a map; a mistake throws IllegalArgumentException naming where it is. */
    @SuppressWarnings("unchecked")
    public static SurfMap parse(String json) {
        Object root = Json.parse(json);
        if (!(root instanceof Map)) throw new IllegalArgumentException("a map is a JSON object");
        Map<String, Object> m = (Map<String, Object>) root;
        double format = num(m, "format", FORMAT);
        if (format > FORMAT) throw new IllegalArgumentException("format " + (int) format + " is newer than this mod reads (" + FORMAT + ")");
        Map<String, Object> spawn = obj(m.get("spawn"), "spawn");
        V3 at = point(spawn.get("at"), "spawn.at");
        float yaw = (float) num(spawn, "yaw", 0);
        List<Brush> brushes = new ArrayList<>();
        List<Object> bl = list(m.getOrDefault("brushes", List.of()), "brushes");
        if (bl.size() > MAX_BRUSHES) throw new IllegalArgumentException("more than " + MAX_BRUSHES + " brushes");
        for (int i = 0; i < bl.size(); i++) brushes.add(brush(obj(bl.get(i), "brushes[" + i + "]"), "brushes[" + i + "]"));
        List<Zone> zones = new ArrayList<>();
        List<Object> zl = list(m.getOrDefault("zones", List.of()), "zones");
        if (zl.size() > MAX_ZONES) throw new IllegalArgumentException("more than " + MAX_ZONES + " zones");
        for (int i = 0; i < zl.size(); i++) zones.add(zone(obj(zl.get(i), "zones[" + i + "]"), "zones[" + i + "]"));
        List<Sign> signs = new ArrayList<>();
        List<Object> sl = list(m.getOrDefault("signs", List.of()), "signs");
        if (sl.size() > MAX_SIGNS) throw new IllegalArgumentException("more than " + MAX_SIGNS + " signs");
        for (int i = 0; i < sl.size(); i++) signs.add(sign(obj(sl.get(i), "signs[" + i + "]"), "signs[" + i + "]"));
        return new SurfMap(str(m, "name", ""), str(m, "author", ""), str(m, "description", ""), at, yaw, brushes, zones, signs);
    }

    private static Brush brush(Map<String, Object> m, String where) {
        int color = m.containsKey("color") ? color(m.get("color"), where + ".color") : DEFAULT_COLOR;
        Brush b;
        if (m.containsKey("planes")) {
            double[] p = numbers(m.get("planes"), where + ".planes");
            if (p.length % PLANE_NUMBERS != 0) throw new IllegalArgumentException(where + ".planes: 4 numbers per plane");
            b = Brush.fromPlanes(0, 0, color, p);
        } else if (m.containsKey("box")) {
            double[] x = box(m.get("box"), where + ".box");
            b = Brush.box(0, 0, color, x[0], x[1], x[2], x[3], x[4], x[5]);
        } else if (m.containsKey("ramp")) {
            Map<String, Object> r = obj(m.get("ramp"), where + ".ramp");
            double[] x = box(r.get("box"), where + ".ramp.box");
            String along = str(r, "along", "x");
            if (!along.equals("x") && !along.equals("z")) throw new IllegalArgumentException(where + ".ramp.along: \"x\" or \"z\"");
            b = Shapes.surfRamp(x[0], x[1], x[2], x[3], x[4], x[5], along.equals("x"), color);
        } else if (m.containsKey("points")) {
            double[] p = numbers(m.get("points"), where + ".points");
            if (p.length % POINT_NUMBERS != 0) throw new IllegalArgumentException(where + ".points: 3 numbers per point");
            List<V3> pts = new ArrayList<>();
            for (int i = 0; i < p.length; i += POINT_NUMBERS) pts.add(new V3(p[i], p[i + 1], p[i + 2]));
            b = Brush.hull(0, 0, color, pts);
        } else {
            throw new IllegalArgumentException(where + ": needs planes, box, ramp or points");
        }
        if (b == null) throw new IllegalArgumentException(where + ": encloses no volume");
        if (m.containsKey("sideColors")) {
            List<Object> sc = list(m.get("sideColors"), where + ".sideColors");
            if (sc.size() != b.sides.length / PLANE_NUMBERS) {
                throw new IllegalArgumentException(where + ".sideColors: one per side (" + b.sides.length / PLANE_NUMBERS + ")");
            }
            int[] c = new int[sc.size()];
            for (int i = 0; i < c.length; i++) c[i] = argb(sc.get(i), where + ".sideColors[" + i + "]");
            b = b.withSideColors(c);
        }
        if (Boolean.FALSE.equals(m.get("drawn"))) {
            int[] hidden = new int[b.sides.length / PLANE_NUMBERS]; // alpha 0: solid, not drawn
            b = b.withSideColors(hidden);
        }
        if (Boolean.FALSE.equals(m.get("solid"))) b = b.withSolid(false);
        return b;
    }

    private static Zone zone(Map<String, Object> m, String where) {
        String kind = str(m, "kind", "");
        Zone.Kind k;
        try {
            k = Zone.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(where + ".kind: start, end, checkpoint, teleport or push");
        }
        double[] b = box(m.get("box"), where + ".box");
        Zone.Filter filter = "standing".equals(m.get("filter")) ? Zone.Filter.STANDING : Zone.Filter.ANY;
        if (k == Zone.Kind.PUSH) {
            // "push": the velocity in units per second, [x, y, z] (y up).
            return Zone.push(0, b[0], b[1], b[2], b[3], b[4], b[5], point(m.get("push"), where + ".push"), List.of(), filter);
        }
        V3 to = point(m.get("to"), where + ".to");
        int index = (int) num(m, "index", k == Zone.Kind.CHECKPOINT ? 1 : 0);
        int track = (int) num(m, "track", Zone.MAIN);
        if (track < Zone.MAIN || track > Zone.MAX_TRACK || (k == Zone.Kind.TELEPORT && track != Zone.MAIN)) {
            throw new IllegalArgumentException(where + ".track: 0 (main) or a bonus number up to " + Zone.MAX_TRACK + ", timer zones only");
        }
        return new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5], to.x, to.y, to.z, (float) num(m, "yaw", 0), k, index, List.of(), filter, track);
    }

    private static Sign sign(Map<String, Object> m, String where) {
        V3 at = point(m.get("at"), where + ".at");
        List<String> lines = new ArrayList<>();
        for (Object o : list(m.getOrDefault("lines", List.of()), where + ".lines")) {
            if (!(o instanceof String s)) throw new IllegalArgumentException(where + ".lines: text");
            if (s.length() > SIGN_LINE_CHARS) throw new IllegalArgumentException(where + ".lines: at most " + SIGN_LINE_CHARS + " characters a line");
            lines.add(s);
        }
        if (lines.size() > SIGN_LINES) throw new IllegalArgumentException(where + ".lines: at most " + SIGN_LINES);
        return new Sign(new V3(Math.floor(at.x), Math.floor(at.y), Math.floor(at.z)), (float) num(m, "yaw", 0), lines);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Object o, String where) {
        if (!(o instanceof Map)) throw new IllegalArgumentException(where + ": expected an object");
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o, String where) {
        if (!(o instanceof List)) throw new IllegalArgumentException(where + ": expected a list");
        return (List<Object>) o;
    }

    private static double num(Map<String, Object> m, String key, double otherwise) {
        Object o = m.get(key);
        if (o == null) return otherwise;
        if (!(o instanceof Double d) || !Double.isFinite(d)) throw new IllegalArgumentException(key + ": expected a number");
        return d;
    }

    private static String str(Map<String, Object> m, String key, String otherwise) {
        Object o = m.get(key);
        if (o == null) return otherwise;
        if (!(o instanceof String s)) throw new IllegalArgumentException(key + ": expected text");
        return s;
    }

    private static double[] numbers(Object o, String where) {
        List<Object> l = list(o, where);
        double[] out = new double[l.size()];
        for (int i = 0; i < out.length; i++) {
            if (!(l.get(i) instanceof Double d) || !Double.isFinite(d)) throw new IllegalArgumentException(where + ": numbers only");
            out[i] = d;
        }
        return out;
    }

    private static V3 point(Object o, String where) {
        double[] p = numbers(o, where);
        if (p.length != POINT_NUMBERS) throw new IllegalArgumentException(where + ": [x, y, z]");
        return new V3(p[0], p[1], p[2]);
    }

    private static double[] box(Object o, String where) {
        double[] b = numbers(o, where);
        if (b.length != BOX_NUMBERS) throw new IllegalArgumentException(where + ": [x0, y0, z0, x1, y1, z1]");
        return new double[] {Math.min(b[0], b[3]), Math.min(b[1], b[4]), Math.min(b[2], b[5]),
            Math.max(b[0], b[3]), Math.max(b[1], b[4]), Math.max(b[2], b[5])};
    }

    private static int color(Object o, String where) {
        return argb(o, where) & RGB;
    }

    /** "#rrggbb" (opaque) or "#aarrggbb". */
    private static int argb(Object o, String where) {
        if (!(o instanceof String s) || !s.startsWith("#") || s.length() != 7 && s.length() != 9) {
            throw new IllegalArgumentException(where + ": \"#rrggbb\" or \"#aarrggbb\"");
        }
        try {
            long v = Long.parseLong(s.substring(1), HEX);
            return s.length() == 7 ? OPAQUE | (int) v : (int) v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(where + ": \"#rrggbb\" or \"#aarrggbb\"");
        }
    }

    // --- writing ---

    /** The map as JSON (brushes as planes), readable by parse. */
    public String encode() {
        StringBuilder b = new StringBuilder();
        b.append("{\n  \"format\": ").append(FORMAT).append(",\n");
        b.append("  \"name\": ").append(quote(name)).append(",\n");
        b.append("  \"author\": ").append(quote(author)).append(",\n");
        b.append("  \"description\": ").append(quote(description)).append(",\n");
        b.append("  \"spawn\": {\"at\": ").append(nums(spawn.x, spawn.y, spawn.z)).append(", \"yaw\": ").append(num(spawnYaw)).append("},\n");
        b.append("  \"brushes\": [");
        for (int i = 0; i < brushes.size(); i++) {
            Brush br = brushes.get(i);
            b.append(i == 0 ? "\n" : ",\n").append("    {\"planes\": ").append(nums(br.sides));
            b.append(", \"color\": ").append(quote(String.format(Locale.ROOT, "#%06x", br.color)));
            int[] sc = br.sideColors();
            if (sc != null) {
                b.append(", \"sideColors\": [");
                for (int k = 0; k < sc.length; k++) b.append(k == 0 ? "" : ", ").append(quote(String.format(Locale.ROOT, "#%08x", sc[k])));
                b.append(']');
            }
            if (!br.solid) b.append(", \"solid\": false");
            b.append('}');
        }
        b.append(brushes.isEmpty() ? "],\n" : "\n  ],\n");
        b.append("  \"zones\": [");
        for (int i = 0; i < zones.size(); i++) {
            Zone z = zones.get(i);
            b.append(i == 0 ? "\n" : ",\n").append("    {\"kind\": ").append(quote(z.kind().name().toLowerCase(Locale.ROOT)));
            if (z.kind() == Zone.Kind.CHECKPOINT || z.index() != 0) b.append(", \"index\": ").append(z.index());
            b.append(", \"box\": ").append(nums(z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ()));
            if (z.kind() == Zone.Kind.PUSH) b.append(", \"push\": ").append(nums(z.destX(), z.destY(), z.destZ()));
            else b.append(", \"to\": ").append(nums(z.destX(), z.destY(), z.destZ())).append(", \"yaw\": ").append(num(z.yaw()));
            if (z.filter() == Zone.Filter.STANDING) b.append(", \"filter\": \"standing\"");
            if (z.track() != Zone.MAIN) b.append(", \"track\": ").append(z.track());
            b.append('}');
        }
        b.append(zones.isEmpty() ? "],\n" : "\n  ],\n");
        b.append("  \"signs\": [");
        for (int i = 0; i < signs.size(); i++) {
            Sign s = signs.get(i);
            b.append(i == 0 ? "\n" : ",\n").append("    {\"at\": ").append(nums(s.at.x, s.at.y, s.at.z)).append(", \"yaw\": ").append(num(s.yaw));
            b.append(", \"lines\": [");
            for (int k = 0; k < s.lines.size(); k++) b.append(k == 0 ? "" : ", ").append(quote(s.lines.get(k)));
            b.append("]}");
        }
        b.append(signs.isEmpty() ? "]\n" : "\n  ]\n");
        return b.append("}\n").toString();
    }

    private static String nums(double... v) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) b.append(i == 0 ? "" : ", ").append(num(v[i]));
        return b.append(']').toString();
    }

    /** Whole numbers plain, others as Java writes them (exact on reading back). */
    private static String num(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(v);
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\t' -> b.append("\\t");
                case '\r' -> b.append("\\r");
                default -> {
                    if (c < ' ') b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }
}
