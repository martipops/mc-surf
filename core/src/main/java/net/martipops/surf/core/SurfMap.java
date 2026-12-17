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
 *
 * <p>Format 2 is a saved map (docs/maps.md, docs/maps-scale-export-plan.md): the same, plus its own scale, an id, an
 * exact content revision (MapRevision), how it was made, the generator graph it came from, a thumbnail and a showcase
 * ghost. It's strict where format 1 is lenient: every field is on an allowlist, brushes are planes with unit normals,
 * blocks are palette blocks, and everything is capped. Format 1 maps read and write exactly as they always have.
 */
public final class SurfMap {
    public static final int FORMAT = 1;
    /** A saved map's format, and the newest this reads. */
    public static final int FORMAT_SAVED = 2, NEWEST = FORMAT_SAVED;
    public static final String EXTENSION = ".json";
    /** Sanity limits on a parsed file. */
    public static final int MAX_BRUSHES = 1 << 17, MAX_ZONES = 1 << 12, MAX_SIGNS = 1 << 10, SIGN_LINES = 4, SIGN_LINE_CHARS = 64;
    /** A file as stored (plain or gzip), and its JSON once expanded: a gzip bomb stops at the second. */
    public static final int MAX_STORED_BYTES = 16 << 20, MAX_EXPANDED_BYTES = 64 << 20;
    /** Format 2's own limits. */
    public static final int MAX_PLANES = 64, MAX_NAME = 64, MAX_DESCRIPTION = 1024, MAX_BLOCK = 128, MAX_PHYSICS = 128,
        MAX_TIER = 10, MAX_THUMBNAIL_BYTES = 256 << 10, MAX_SHOWCASE_BYTES = 1 << 20, MAX_ZONE_SHAPES = 1 << 10;
    /** The most a saved map's content may span on any axis, in its own blocks. */
    public static final double MAX_SPAN = 30_000;
    /** Units per block of a map that names none: the standard scale. */
    public static final double STANDARD_UNITS_PER_BLOCK = Physics.STANDARD_UNITS_PER_BLOCK;
    /** Where a saved brush came from: a ramp the graph generates, or a shape. */
    public static final String FROM_GRAPH = "graph", FROM_SHAPE = "shape";
    /** How far from 1 a format 2 plane's normal may be (the writer normalises). */
    private static final double UNIT_NORMAL_EPS = 1e-9;
    private static final java.util.regex.Pattern UUID = java.util.regex.Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
        PHYSICS = java.util.regex.Pattern.compile("[a-z0-9.-]{1," + MAX_PHYSICS + "}"),
        REVISION = java.util.regex.Pattern.compile("[0-9a-f]{64}");
    private static final java.util.Set<String> TOP_KEYS = java.util.Set.of("format", "name", "author", "description", "id", "revisionVersion",
        "revision", "unitsPerBlock", "made", "spawn", "bounds", "physics", "styles", "tier", "brushes", "zones", "signs", "graph", "thumbnail",
        "showcase"),
        MADE_KEYS = java.util.Set.of("mod", "movement", "at", "builtRevision"),
        SPAWN_KEYS = java.util.Set.of("at", "yaw"),
        BRUSH_KEYS = java.util.Set.of("planes", "color", "sideColors", "solid", "block", "from"),
        ZONE_KEYS = java.util.Set.of("kind", "index", "box", "to", "yaw", "push", "filter", "track", "shapes"),
        SIGN_KEYS = java.util.Set.of("at", "yaw", "lines");

    /** How a saved map was made: the mod version, its movement version, when (ISO-8601) and from which built revision. */
    public record Made(String mod, int movement, String at, String builtRevision) {}

    /**
     * What a saved map (format 2) has beyond format 1. brushFrom has one entry per brush (FROM_GRAPH or FROM_SHAPE);
     * graph is the generator graph's JSON (Graph.encode) or ""; thumbnail (a PNG) and showcase (an .mcsr) are base64
     * or "". tier 0 is none, physics "" requires none, styles empty allows all.
     */
    public record Saved(String id, double unitsPerBlock, Made made, List<String> brushFrom, List<String> styles, int tier, String physics,
                        String graph, String thumbnail, String showcase) {
        public Saved {
            brushFrom = List.copyOf(brushFrom);
            styles = List.copyOf(styles);
        }
    }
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
    /** A saved map's extras, or null for a format 1 map. */
    public final Saved saved;
    /** The revision a format 2 file said it was ("" otherwise): compare revisionMatches. */
    public final String statedRevision;

    public SurfMap(String name, String author, String description, V3 spawn, float spawnYaw, List<Brush> brushes, List<Zone> zones,
                   List<Sign> signs) {
        this(name, author, description, spawn, spawnYaw, brushes, zones, signs, null, "");
    }

    private SurfMap(String name, String author, String description, V3 spawn, float spawnYaw, List<Brush> brushes, List<Zone> zones,
                    List<Sign> signs, Saved saved, String statedRevision) {
        this.name = name;
        this.author = author;
        this.description = description;
        this.spawn = spawn;
        this.spawnYaw = spawnYaw;
        this.brushes = List.copyOf(brushes);
        this.zones = List.copyOf(zones);
        this.signs = List.copyOf(signs);
        if (saved != null && saved.brushFrom().size() != this.brushes.size()) {
            throw new IllegalArgumentException("one brushFrom entry per brush (" + this.brushes.size() + "), not " + saved.brushFrom().size());
        }
        this.saved = saved;
        this.statedRevision = statedRevision;
    }

    /**
     * This map as a saved one (format 2) with these extras; its brushes' planes are normalised as format 2 needs. What
     * it gives back is what reading its own file gives (one checked, canonical form, the graph's too): anything the
     * reader refuses (caps, span, a field it can't hold) throws here, before a file is written, and so does anything
     * that would play differently once read back (its revision must survive).
     */
    public SurfMap withSaved(Saved s) {
        List<Brush> unit = new ArrayList<>(brushes.size());
        for (Brush b : brushes) unit.add(normalised(b));
        SurfMap made = new SurfMap(name, author, description, spawn, spawnYaw, unit, zones, signs, s, "");
        String text = made.encodeSaved();
        if (text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_EXPANDED_BYTES) throw new IllegalArgumentException("over " + (MAX_EXPANDED_BYTES >> 20) + " MiB as JSON");
        SurfMap back = parse(text);
        if (!back.revision().equals(made.revision())) throw new IllegalArgumentException("it wouldn't play the same once read back");
        return back;
    }

    /** The map's scale: its own for a saved map, the standard one otherwise. */
    public double unitsPerBlock() {
        return saved == null ? STANDARD_UNITS_PER_BLOCK : saved.unitsPerBlock();
    }

    /** Its full revision (MapRevision). */
    public String revision() {
        return MapRevision.of(this, unitsPerBlock());
    }

    /** False when a format 2 file said another revision than its content has (edited by hand). */
    public boolean revisionMatches() {
        return statedRevision.isEmpty() || statedRevision.equals(revision());
    }

    /** A brush with every plane's normal of unit length (the distance with it), or itself if they all are. */
    private static Brush normalised(Brush b) {
        double[] p = b.sides.clone();
        boolean changed = false;
        for (int i = 0; i + 3 < p.length; i += PLANE_NUMBERS) {
            double len = Math.sqrt(p[i] * p[i] + p[i + 1] * p[i + 1] + p[i + 2] * p[i + 2]);
            if (len == 1) continue;
            for (int k = 0; k < PLANE_NUMBERS; k++) p[i + k] /= len;
            changed = true;
        }
        if (!changed) return b;
        Brush n = Brush.fromPlanes(b.id, b.group, b.color, p, b.sideColors(), textures(b));
        return n == null ? b : n.withSolid(b.solid);
    }

    private static Brush.SideTexture[] textures(Brush b) {
        if (!b.textured()) return null;
        Brush.SideTexture[] t = new Brush.SideTexture[b.sides.length / PLANE_NUMBERS];
        for (int i = 0; i < t.length; i++) t[i] = b.sideTexture(i);
        return t;
    }

    /**
     * The map placed with its spawn at anchor (moved by whole blocks, so the map keeps to the block grid and its
     * signs stand where it says), its brushes and zones in this group (scale 1: it's in blocks). A format 1 map's
     * destinations and spawn are dropped onto the floor under them; a saved map's are exact, as saved and hashed.
     */
    public BspImport.Result place(V3 anchor, int group) {
        boolean exact = saved != null;
        V3 d = anchor.sub(spawn);
        V3 o = new V3(Math.rint(d.x), Math.rint(d.y), Math.rint(d.z));
        anchor = spawn.add(o);
        List<Brush> bs = new ArrayList<>(brushes.size());
        for (Brush b : brushes) bs.add(moved(b, o).withId(0, group));
        List<Zone> zs = new ArrayList<>(zones.size());
        for (Zone z : zones) {
            Zone m = moved(z, o, group);
            V3 at = new V3(m.destX(), m.destY(), m.destZ());
            V3 to = exact || m.kind() == Zone.Kind.PUSH ? at : settle(bs, at);
            zs.add(new Zone(group, m.minX(), m.minY(), m.minZ(), m.maxX(), m.maxY(), m.maxZ(), to.x, to.y, to.z, m.yaw(), m.kind(),
                m.index(), m.shapes(), m.filter(), m.track(), m.saved()));
        }
        List<Sign> ss = new ArrayList<>(signs.size());
        for (Sign s : signs) ss.add(new Sign(s.at.add(o), s.yaw, s.lines));
        // origin and scale as BspImport's (Result.place / unplace): with scale 1 a map point p is at toMc(p) + origin.
        return new BspImport.Result(bs, exact ? anchor : settle(bs, anchor), spawnYaw, 0, zs, o, 1, anchor, ss);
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
            z.destX() + d.x, z.destY() + d.y, z.destZ() + d.z, z.yaw(), z.kind(), z.index(), shapes, z.filter(), z.track(), z.saved());
    }

    // --- reading ---

    /**
     * Reads a map file as stored: plain JSON or gzip, at most MAX_STORED_BYTES, expanding to at most
     * MAX_EXPANDED_BYTES (counted while it expands), UTF-8. A mistake throws IllegalArgumentException.
     */
    public static SurfMap read(byte[] stored) {
        if (stored.length > MAX_STORED_BYTES) throw new IllegalArgumentException("over " + (MAX_STORED_BYTES >> 20) + " MiB as stored");
        byte[] json = stored;
        if (stored.length >= 2 && (stored[0] & 0xff) == 0x1f && (stored[1] & 0xff) == 0x8b) {
            try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(stored))) {
                json = in.readNBytes(MAX_EXPANDED_BYTES + 1);
            } catch (java.io.IOException e) {
                throw new IllegalArgumentException("not readable gzip: " + e.getMessage());
            }
            if (json.length > MAX_EXPANDED_BYTES) throw new IllegalArgumentException("over " + (MAX_EXPANDED_BYTES >> 20) + " MiB once expanded");
        }
        try {
            return parse(java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(json)).toString());
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IllegalArgumentException("not UTF-8 text");
        }
    }

    /** What a saved map loaded where only format 1 maps may go is refused with. */
    public static final String SAVED_NOT_LOADABLE = "a saved map (format 2): this build doesn't load saved maps from the maps folder yet";

    /**
     * Reads a map for the places that load maps today (/surf load and place, reimport, datapacks): format 1 only. A
     * saved map (format 2) is refused there: it needs its own scale, trust and boards, which those paths don't have.
     */
    public static SurfMap parseLegacy(String json) {
        SurfMap m = parse(json);
        if (m.saved != null) throw new IllegalArgumentException(SAVED_NOT_LOADABLE);
        return m;
    }

    /** Reads a map; a mistake throws IllegalArgumentException naming where it is. */
    @SuppressWarnings("unchecked")
    public static SurfMap parse(String json) {
        Object root;
        try {
            root = Json.parseStrict(json);
        } catch (IllegalArgumentException strict) {
            // A key twice: format 1 files keep the last one, as they always have; a saved map is refused.
            root = Json.parse(json);
            if (root instanceof Map<?, ?> r && Double.valueOf(FORMAT_SAVED).equals(r.get("format"))) throw strict;
        }
        if (!(root instanceof Map)) throw new IllegalArgumentException("a map is a JSON object");
        Map<String, Object> m = (Map<String, Object>) root;
        double format = num(m, "format", FORMAT);
        if (format != Math.rint(format)) throw new IllegalArgumentException("format: a whole number");
        if (format > NEWEST) throw new IllegalArgumentException("format " + (int) format + " is newer than this mod reads (" + NEWEST + ")");
        boolean saved = format == FORMAT_SAVED;
        if (saved) allowOnly(m, TOP_KEYS, "");
        Map<String, Object> spawn = obj(m.get("spawn"), "spawn");
        if (saved) allowOnly(spawn, SPAWN_KEYS, "spawn.");
        V3 at = point(spawn.get("at"), "spawn.at");
        float yaw = yaw(spawn, "spawn.yaw");
        List<Brush> brushes = new ArrayList<>();
        List<String> from = new ArrayList<>();
        List<Object> bl = list(m.getOrDefault("brushes", List.of()), "brushes");
        if (bl.size() > MAX_BRUSHES) throw new IllegalArgumentException("more than " + MAX_BRUSHES + " brushes");
        for (int i = 0; i < bl.size(); i++) {
            Map<String, Object> b = obj(bl.get(i), "brushes[" + i + "]");
            if (saved) {
                brushes.add(savedBrush(b, "brushes[" + i + "]"));
                from.add(brushFrom(b, "brushes[" + i + "]"));
            } else {
                brushes.add(brush(b, "brushes[" + i + "]"));
            }
        }
        List<Zone> zones = new ArrayList<>();
        List<Object> zl = list(m.getOrDefault("zones", List.of()), "zones");
        if (zl.size() > MAX_ZONES) throw new IllegalArgumentException("more than " + MAX_ZONES + " zones");
        for (int i = 0; i < zl.size(); i++) {
            Map<String, Object> z = obj(zl.get(i), "zones[" + i + "]");
            if (saved) allowOnly(z, ZONE_KEYS, "zones[" + i + "].");
            zones.add(zone(z, "zones[" + i + "]", saved));
        }
        List<Sign> signs = new ArrayList<>();
        List<Object> sl = list(m.getOrDefault("signs", List.of()), "signs");
        if (sl.size() > MAX_SIGNS) throw new IllegalArgumentException("more than " + MAX_SIGNS + " signs");
        for (int i = 0; i < sl.size(); i++) {
            Map<String, Object> s = obj(sl.get(i), "signs[" + i + "]");
            if (saved) allowOnly(s, SIGN_KEYS, "signs[" + i + "].");
            signs.add(sign(s, "signs[" + i + "]"));
        }
        String name = str(m, "name", ""), author = str(m, "author", ""), description = str(m, "description", "");
        if (!saved) return new SurfMap(name, author, description, at, yaw, brushes, zones, signs);
        capped(name, MAX_NAME, "name");
        capped(author, MAX_NAME, "author");
        capped(description, MAX_DESCRIPTION, "description");
        SurfMap map = new SurfMap(name, author, description, at, yaw, brushes, zones, signs, savedExtras(m, from), revisionStated(m));
        spanCheck(map);
        return map;
    }

    /** A format 2 file's extras, checked. */
    private static Saved savedExtras(Map<String, Object> m, List<String> from) {
        String id = str(m, "id", "");
        if (!UUID.matcher(id).matches()) throw new IllegalArgumentException("id: a lower-case UUID");
        if (whole(m, "revisionVersion", MapRevision.VERSION) != MapRevision.VERSION) {
            throw new IllegalArgumentException("revisionVersion: " + MapRevision.VERSION + " is the only one");
        }
        double units = num(m, "unitsPerBlock", STANDARD_UNITS_PER_BLOCK);
        if (units < Physics.MIN_UNITS_PER_BLOCK || units > Physics.MAX_UNITS_PER_BLOCK) {
            throw new IllegalArgumentException("unitsPerBlock: " + Physics.MIN_UNITS_PER_BLOCK + " to " + Physics.MAX_UNITS_PER_BLOCK);
        }
        Made made = new Made("", 0, "", "");
        if (m.containsKey("made")) {
            Map<String, Object> md = obj(m.get("made"), "made");
            allowOnly(md, MADE_KEYS, "made.");
            made = new Made(capped(str(md, "mod", ""), MAX_NAME, "made.mod"), whole(md, "movement", 0),
                capped(str(md, "at", ""), MAX_NAME, "made.at"), capped(str(md, "builtRevision", ""), MAX_NAME, "made.builtRevision"));
        }
        if (m.containsKey("bounds")) box(m.get("bounds"), "bounds"); // a hint for the library: checked, never trusted
        String physics = str(m, "physics", "");
        if (!physics.isEmpty() && !PHYSICS.matcher(physics).matches()) throw new IllegalArgumentException("physics: a physics tag (a-z 0-9 . -)");
        List<String> styles = new ArrayList<>();
        for (Object o : list(m.getOrDefault("styles", List.of()), "styles")) {
            Style st = o instanceof String s ? Style.byId(s) : null;
            if (st == null || !st.id.equals(o)) throw new IllegalArgumentException("styles: style ids (normal, sw, hsw, w, ad, bw)");
            if (!styles.contains(st.id)) styles.add(st.id);
        }
        int tier = whole(m, "tier", 0);
        if (tier < 0 || tier > MAX_TIER) throw new IllegalArgumentException("tier: 0 to " + MAX_TIER);
        String graph = "";
        if (m.containsKey("graph")) {
            Object given = obj(m.get("graph"), "graph");
            try {
                graph = net.martipops.surf.core.gen.Graph.decode(Json.write(given)).encode();
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("graph: " + e.getMessage());
            }
            // The graph is kept only in the form the generator writes: a field it doesn't know, or one it would
            // write otherwise (a default spelt out), would mean one thing here and another once saved again.
            if (!Json.parse(graph).equals(given)) {
                throw new IllegalArgumentException("graph: not as the generator writes it (an unknown field, or a default spelt out)");
            }
        }
        return new Saved(id, units, made, from, styles, tier, physics, graph, base64(m, "thumbnail", MAX_THUMBNAIL_BYTES),
            base64(m, "showcase", MAX_SHOWCASE_BYTES));
    }

    private static String revisionStated(Map<String, Object> m) {
        String r = str(m, "revision", "");
        if (!r.isEmpty() && !REVISION.matcher(r).matches()) throw new IllegalArgumentException("revision: 64 hex digits");
        return r;
    }

    /** A format 2 brush: planes only, unit normals, at most MAX_PLANES, a palette block if any. */
    private static Brush savedBrush(Map<String, Object> m, String where) {
        allowOnly(m, BRUSH_KEYS, where + ".");
        if (!m.containsKey("planes")) throw new IllegalArgumentException(where + ": a saved map's brushes are planes");
        double[] p = numbers(m.get("planes"), where + ".planes");
        if (p.length / PLANE_NUMBERS > MAX_PLANES) throw new IllegalArgumentException(where + ".planes: at most " + MAX_PLANES + " planes");
        for (int i = 0; i + 3 < p.length; i += PLANE_NUMBERS) {
            double len = Math.sqrt(p[i] * p[i] + p[i + 1] * p[i + 1] + p[i + 2] * p[i + 2]);
            if (Math.abs(len - 1) > UNIT_NORMAL_EPS) throw new IllegalArgumentException(where + ".planes: plane " + i / PLANE_NUMBERS + "'s normal isn't of unit length");
        }
        Brush b = brush(m, where);
        if (b.sides.length != p.length) throw new IllegalArgumentException(where + ".planes: a plane carries no face (a saved map has none)");
        if (m.containsKey("block")) {
            String block = capped(str(m, "block", ""), MAX_BLOCK, where + ".block");
            if (block.isEmpty() || !net.martipops.surf.core.gen.Palette.allowed(block)) {
                throw new IllegalArgumentException(where + ".block: a palette block");
            }
            b = b.withMaterial(net.martipops.surf.core.gen.Palette.material(block)).withSolid(b.solid);
        }
        return b;
    }

    private static String brushFrom(Map<String, Object> m, String where) {
        String f = str(m, "from", FROM_SHAPE);
        if (!f.equals(FROM_GRAPH) && !f.equals(FROM_SHAPE)) throw new IllegalArgumentException(where + ".from: \"graph\" or \"shape\"");
        return f;
    }

    /** Refuses any key not on the list (a saved map carries only what's documented). */
    private static void allowOnly(Map<String, Object> m, java.util.Set<String> keys, String where) {
        for (String k : m.keySet()) if (!keys.contains(k)) throw new IllegalArgumentException(where + k + ": not a field of a saved map");
    }

    private static String capped(String s, int max, String where) {
        if (s.length() > max) throw new IllegalArgumentException(where + ": at most " + max + " characters");
        return s;
    }

    /** A base64 field, "" when absent, at most max bytes decoded. */
    private static String base64(Map<String, Object> m, String key, int max) {
        String s = str(m, key, "");
        if (s.isEmpty()) return s;
        String tooLarge = key + ": at most " + (max >> 10) + " KiB";
        if (s.length() > (max + 2) / 3 * 4) throw new IllegalArgumentException(tooLarge);
        byte[] bytes;
        try {
            bytes = java.util.Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(key + ": base64");
        }
        // The encoded length rounds up to a whole quartet: the decoded length is what counts.
        if (bytes.length > max) throw new IllegalArgumentException(tooLarge);
        return s;
    }

    /** Everything a saved map holds within MAX_SPAN on each axis. */
    private static void spanCheck(SurfMap m) {
        double[] lo = {m.spawn.x, m.spawn.y, m.spawn.z}, hi = lo.clone();
        for (Brush b : m.brushes) grow(lo, hi, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        for (Zone z : m.zones) {
            grow(lo, hi, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ());
            if (z.kind() != Zone.Kind.PUSH) grow(lo, hi, z.destX(), z.destY(), z.destZ(), z.destX(), z.destY(), z.destZ());
        }
        for (Sign s : m.signs) grow(lo, hi, s.at.x, s.at.y, s.at.z, s.at.x, s.at.y, s.at.z);
        // The graph's points too: a draft placed and edited regenerates its ramps from them.
        if (!m.saved.graph().isEmpty()) {
            for (net.martipops.surf.core.gen.Node n : net.martipops.surf.core.gen.Graph.decode(m.saved.graph()).nodes()) {
                V3 p = n.at();
                grow(lo, hi, p.x, p.y, p.z, p.x, p.y, p.z);
            }
        }
        for (int a = 0; a < lo.length; a++) {
            if (hi[a] - lo[a] > MAX_SPAN) throw new IllegalArgumentException("spans more than " + (long) MAX_SPAN + " blocks on " + "xyz".charAt(a));
        }
    }

    private static void grow(double[] lo, double[] hi, double ax, double ay, double az, double bx, double by, double bz) {
        lo[0] = Math.min(lo[0], ax); lo[1] = Math.min(lo[1], ay); lo[2] = Math.min(lo[2], az);
        hi[0] = Math.max(hi[0], bx); hi[1] = Math.max(hi[1], by); hi[2] = Math.max(hi[2], bz);
    }

    /** The box around everything (brushes, zones, spawn, signs) in the map's own blocks. */
    public double[] bounds() {
        double[] lo = {spawn.x, spawn.y, spawn.z}, hi = lo.clone();
        for (Brush b : brushes) grow(lo, hi, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        for (Zone z : zones) grow(lo, hi, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ());
        for (Sign s : signs) grow(lo, hi, s.at.x, s.at.y, s.at.z, s.at.x, s.at.y, s.at.z);
        return new double[] {lo[0], lo[1], lo[2], hi[0], hi[1], hi[2]};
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

    /**
     * A zone. strict (format 2): only the fields its kind uses, whole numbers whole, a filter that's one, and its
     * shapes (its real volume, if not its box) kept, since they're what triggers and what the revision hashes.
     */
    private static Zone zone(Map<String, Object> m, String where, boolean strict) {
        String kind = str(m, "kind", "");
        Zone.Kind k;
        try {
            k = Zone.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(where + ".kind: start, end, checkpoint, teleport or push");
        }
        double[] b = box(m.get("box"), where + ".box");
        Object f = m.get("filter");
        if (strict && f != null && !"standing".equals(f) && !"any".equals(f)) throw new IllegalArgumentException(where + ".filter: \"standing\" or \"any\"");
        Zone.Filter filter = "standing".equals(f) ? Zone.Filter.STANDING : Zone.Filter.ANY;
        List<double[]> shapes = strict ? shapes(m.get("shapes"), where + ".shapes") : List.of();
        if (k == Zone.Kind.PUSH) {
            if (strict) {
                for (String unused : List.of("to", "yaw", "index", "track")) {
                    if (m.containsKey(unused)) throw new IllegalArgumentException(where + "." + unused + ": not a field of a push zone");
                }
            }
            // "push": the velocity in units per second, [x, y, z] (y up).
            return Zone.push(0, b[0], b[1], b[2], b[3], b[4], b[5], point(m.get("push"), where + ".push"), shapes, filter);
        }
        if (strict && m.containsKey("push")) throw new IllegalArgumentException(where + ".push: only a push zone's");
        V3 to = point(m.get("to"), where + ".to");
        int defaultIndex = k == Zone.Kind.CHECKPOINT ? 1 : 0;
        int index = strict ? whole(m, "index", defaultIndex) : (int) num(m, "index", defaultIndex);
        int track = strict ? whole(m, "track", Zone.MAIN) : (int) num(m, "track", Zone.MAIN);
        if (track < Zone.MAIN || track > Zone.MAX_TRACK || (k == Zone.Kind.TELEPORT && track != Zone.MAIN)) {
            throw new IllegalArgumentException(where + ".track: 0 (main) or a bonus number up to " + Zone.MAX_TRACK + ", timer zones only");
        }
        return new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5], to.x, to.y, to.z, yaw(m, where + ".yaw"), k, index, shapes, filter, track);
    }

    /** A saved zone's shapes: none when absent, else lists of planes (4 numbers each, at most MAX_PLANES). */
    private static List<double[]> shapes(Object o, String where) {
        if (o == null) return List.of();
        List<Object> l = list(o, where);
        if (l.isEmpty() || l.size() > MAX_ZONE_SHAPES) throw new IllegalArgumentException(where + ": 1 to " + MAX_ZONE_SHAPES + " (leave it out for the box)");
        List<double[]> out = new ArrayList<>(l.size());
        for (int i = 0; i < l.size(); i++) {
            double[] p = numbers(l.get(i), where + "[" + i + "]");
            if (p.length == 0 || p.length % PLANE_NUMBERS != 0 || p.length / PLANE_NUMBERS > MAX_PLANES) {
                throw new IllegalArgumentException(where + "[" + i + "]: 1 to " + MAX_PLANES + " planes of 4 numbers");
            }
            out.add(p);
        }
        return out;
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
        return new Sign(new V3(Math.floor(at.x), Math.floor(at.y), Math.floor(at.z)), yaw(m, where + ".yaw"), lines);
    }

    /** A yaw (degrees), refused if it's too large to be one (as a float it would be infinite, which JSON can't hold). */
    private static float yaw(Map<String, Object> m, String where) {
        float y = (float) num(m, "yaw", 0);
        if (!Float.isFinite(y)) throw new IllegalArgumentException(where + ": a number of degrees");
        return y;
    }

    /** A whole number that fits an int (a saved map's counts and versions: 1.5 is refused, not cut to 1). */
    private static int whole(Map<String, Object> m, String key, int otherwise) {
        double d = num(m, key, otherwise);
        if (d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) throw new IllegalArgumentException(key + ": a whole number");
        return (int) d;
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

    /**
     * The map as JSON (brushes as planes), readable by parse: format 1, or format 2 for a saved map. A saved map is
     * written in one fixed order with its revision, so the same content always gives the same bytes.
     */
    public String encode() {
        if (saved != null) return encodeSaved();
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

    private String encodeSaved() {
        Saved s = saved;
        StringBuilder b = new StringBuilder();
        b.append("{\n  \"format\": ").append(FORMAT_SAVED).append(",\n");
        b.append("  \"name\": ").append(quote(name)).append(",\n");
        b.append("  \"author\": ").append(quote(author)).append(",\n");
        b.append("  \"description\": ").append(quote(description)).append(",\n");
        b.append("  \"id\": ").append(quote(s.id())).append(",\n");
        b.append("  \"revisionVersion\": ").append(MapRevision.VERSION).append(",\n");
        b.append("  \"revision\": ").append(quote(revision())).append(",\n");
        b.append("  \"unitsPerBlock\": ").append(num(s.unitsPerBlock())).append(",\n");
        Made md = s.made();
        b.append("  \"made\": {\"mod\": ").append(quote(md.mod())).append(", \"movement\": ").append(md.movement())
            .append(", \"at\": ").append(quote(md.at())).append(", \"builtRevision\": ").append(quote(md.builtRevision())).append("},\n");
        b.append("  \"spawn\": {\"at\": ").append(nums(spawn.x, spawn.y, spawn.z)).append(", \"yaw\": ").append(num(spawnYaw)).append("},\n");
        b.append("  \"bounds\": ").append(nums(bounds())).append(",\n");
        if (!s.physics().isEmpty()) b.append("  \"physics\": ").append(quote(s.physics())).append(",\n");
        if (!s.styles().isEmpty()) {
            b.append("  \"styles\": [");
            for (int i = 0; i < s.styles().size(); i++) b.append(i == 0 ? "" : ", ").append(quote(s.styles().get(i)));
            b.append("],\n");
        }
        if (s.tier() != 0) b.append("  \"tier\": ").append(s.tier()).append(",\n");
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
            String block = block(br);
            if (block != null) b.append(", \"block\": ").append(quote(block));
            b.append(", \"from\": ").append(quote(s.brushFrom().get(i))).append('}');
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
            if (!z.shapes().isEmpty()) {
                b.append(", \"shapes\": [");
                for (int k = 0; k < z.shapes().size(); k++) b.append(k == 0 ? "" : ", ").append(nums(z.shapes().get(k)));
                b.append(']');
            }
            b.append('}');
        }
        b.append(zones.isEmpty() ? "],\n" : "\n  ],\n");
        b.append("  \"signs\": [");
        for (int i = 0; i < signs.size(); i++) {
            Sign sg = signs.get(i);
            b.append(i == 0 ? "\n" : ",\n").append("    {\"at\": ").append(nums(sg.at.x, sg.at.y, sg.at.z)).append(", \"yaw\": ").append(num(sg.yaw));
            b.append(", \"lines\": [");
            for (int k = 0; k < sg.lines.size(); k++) b.append(k == 0 ? "" : ", ").append(quote(sg.lines.get(k)));
            b.append("]}");
        }
        b.append(signs.isEmpty() ? "]" : "\n  ]");
        if (!s.graph().isEmpty()) b.append(",\n  \"graph\": ").append(Json.write(Json.parse(s.graph())));
        if (!s.thumbnail().isEmpty()) b.append(",\n  \"thumbnail\": ").append(quote(s.thumbnail()));
        if (!s.showcase().isEmpty()) b.append(",\n  \"showcase\": ").append(quote(s.showcase()));
        return b.append("\n}\n").toString();
    }

    /** The palette block every side of a brush is textured with, or null (colour only, or mixed). */
    private static String block(Brush b) {
        if (!b.textured()) return null;
        String block = null;
        for (int i = 0; i < b.sides.length / PLANE_NUMBERS; i++) {
            Brush.SideTexture t = b.sideTexture(i);
            String id = t == null ? null : net.martipops.surf.core.gen.Palette.texture(t.material());
            if (id == null || (block != null && !block.equals(id))) return null;
            block = id;
        }
        return block != null && net.martipops.surf.core.gen.Palette.allowed(block) ? block : null;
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
