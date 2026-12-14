package net.martipops.surf.core.bsp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.Decor;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;

/**
 * Turns a map's brushes into world brushes. Source is Z-up and Minecraft Y-up: a Source point (x, y, z) goes to
 * blocks (x, z, -y) * scale, a rotation, so slopes and handedness are kept. The map is placed so its spawn point
 * lands on the anchor.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 13 (axes, plane conversion, ramp filter).
 */
public final class BspImport {
    /**
     * What convert() makes, as a number: raise it whenever the brushes, zones or spawn it gives for the same map
     * change. A world remembers the version its loaded map was imported with and imports the map again at start if
     * it's older (5: func_illusionary drawn but not solid, invisible solid brushes kept; 4: walls and floors,
     * trigger shapes and filters, spawn on the floor; 0: before versions were kept).
     */
    public static final int VERSION = 5;

    /** Up part of a ramp's normal: steeper than flat ground, shallower than a wall, too steep to stand on. */
    private static final double RAMP_MIN_UP = 0.05;
    private static final double RAMP_MAX_UP = 0.7;
    /** RAMPS also keeps every solid brush this close to the spawn (units): the start platform, so the reset works. */
    static final double START_AREA_RADIUS = 768;
    /** Teleports followed from the spawn (a chain longer than this is a loop). */
    private static final int MAX_SPAWN_HOPS = 4;
    /** How far below the spawn a floor is looked for (units): mappers put spawns a few units up. */
    private static final double SPAWN_DROP = 64;
    private static final int[] PALETTE = {0x5B8DEF, 0xE0705B, 0x6CC28A, 0xE8C14F, 0xA77BDB, 0x4FC4C9, 0xE58FB8, 0xB0B6BE};
    private static final int HIDDEN = BspReader.SURF_NODRAW | BspReader.SURF_SKY | BspReader.SURF_SKY2D
        | BspReader.SURF_TRIGGER | BspReader.SURF_HINT | BspReader.SURF_SKIP;

    public enum Filter {
        /** Brushes with a surfable slope, plus the solid brushes around the spawn (the start area). */
        RAMPS,
        /** Every solid brush with a visible side. */
        ALL
    }

    /**
     * The brushes (ids 0: the caller numbers them), where the spawn landed, and the placement: a Source point s lands
     * at toMc(s)·scale + origin (place), which puts replays and anything else in Source units on the map.
     */
    /**
     * spawn: where R puts you (the anchor set down on the floor under it); anchor: where the map's spawn point was
     * placed (save this to place the map the same way again).
     */
    /**
     * A converted map, placed. signs: hint signs to put in the world (mc-surf maps only; none from a .bsp). turns:
     * quarter turns it was turned by about its anchor (Brush.turn), part of the placement as origin and scale are.
     */
    public record Result(List<Brush> brushes, V3 spawn, float spawnYaw, int skipped, List<Zone> zones, V3 origin, double scale, V3 anchor,
                         List<net.martipops.surf.core.SurfMap.Sign> signs, int turns, Decor decor) {
        public Result(List<Brush> brushes, V3 spawn, float spawnYaw, int skipped, List<Zone> zones, V3 origin, double scale, V3 anchor,
                      List<net.martipops.surf.core.SurfMap.Sign> signs) {
            this(brushes, spawn, spawnYaw, skipped, zones, origin, scale, anchor, signs, 0, Decor.EMPTY);
        }

        public V3 place(double x, double y, double z) {
            return place(origin, scale, turns, x, y, z);
        }

        public static V3 place(V3 origin, double scale, double x, double y, double z) {
            return place(origin, scale, 0, x, y, z);
        }

        /** A Source point on a map placed with this origin, scale and turns. */
        public static V3 place(V3 origin, double scale, int turns, double x, double y, double z) {
            return Brush.turnDir(toMc(x, y, z).mul(scale), turns).add(origin);
        }

        /** The inverse of place: a Minecraft point back in the map's Source units, {x, y, z}. */
        public static double[] unplace(V3 origin, double scale, V3 mc) {
            return unplace(origin, scale, 0, mc);
        }

        public static double[] unplace(V3 origin, double scale, int turns, V3 mc) {
            V3 d = Brush.turnDir(mc.sub(origin), -turns).mul(1 / scale);
            return new double[] {d.x, -d.z, d.y};
        }

        /** The map turned by quarter turns about its anchor (each as Minecraft's yaw grows by 90): all of it, exactly. */
        public Result turned(int quarters) {
            int q = Math.floorMod(quarters, Brush.QUARTERS);
            if (q == 0) return this;
            List<Brush> bs = new ArrayList<>(brushes.size());
            for (Brush b : brushes) bs.add(b.turned(q, anchor));
            List<Zone> zs = new ArrayList<>(zones.size());
            for (Zone z : zones) zs.add(z.turned(q, anchor));
            List<net.martipops.surf.core.SurfMap.Sign> ss = new ArrayList<>(signs.size());
            V3 half = new V3(BLOCK_CENTRE, 0, BLOCK_CENTRE);
            for (var s : signs) {
                V3 c = Brush.turn(s.at().add(half), q, anchor); // the block's centre, turned, back to its corner
                ss.add(new net.martipops.surf.core.SurfMap.Sign(new V3(Math.floor(c.x), s.at().y, Math.floor(c.z)),
                    s.yaw() + q * QUARTER_TURN, s.lines()));
            }
            return new Result(bs, Brush.turn(spawn, q, anchor), spawnYaw + q * QUARTER_TURN, skipped, zs, Brush.turn(origin, q, anchor),
                scale, anchor, ss, (turns + q) % Brush.QUARTERS, decor.turned(q, anchor));
        }

        private static final double BLOCK_CENTRE = 0.5;

        /** A Minecraft yaw (0 = +z, clockwise) as Source's (0 = +x, counter-clockwise), degrees; place turns it back. */
        public static float sourceYaw(float mcYaw) {
            return -mcYaw - QUARTER_TURN;
        }

        public static float mcYaw(float sourceYaw) {
            return -sourceYaw - QUARTER_TURN;
        }

        private static final float QUARTER_TURN = 90;
    }

    private BspImport() {}

    /** The anchor that keeps Source's origin at Minecraft's: coordinates map 1:1 (scaled), for trace comparisons. */
    public static V3 originAnchor(BspReader.BspMap map, double scale) {
        double[] s = spawn(map);
        return toMc(s[0], s[1], s[2]).mul(scale);
    }

    /**
     * @param scale  blocks per Hammer unit
     * @param anchor where the map's spawn goes, in blocks
     */
    public static Result convert(BspReader.BspMap map, double scale, V3 anchor, Filter filter, int group) {
        return convert(map, scale, anchor, filter, group, null);
    }

    /**
     * As above, with the map's Momentum Mod zones (MomentumZones.read) for the timer: its start, checkpoints and end
     * replace the map's own timer triggers, and the start's destination becomes the spawn. Null: the map's own.
     */
    public static Result convert(BspReader.BspMap map, double scale, V3 anchor, Filter filter, int group,
                                 List<MomentumZones.SourceZone> momentum) {
        double[] spawnSrc = spawn(map);
        if (momentum != null) {
            for (MomentumZones.SourceZone z : momentum) if (z.kind() == Zone.Kind.START) { spawnSrc = z.dest(); break; }
        }
        spawnSrc = throughTeleports(map, spawnSrc);
        // o: where Source's origin lands, so that the spawn lands on the anchor.
        V3 spawnMc = toMc(spawnSrc[0], spawnSrc[1], spawnSrc[2]).mul(scale);
        V3 o = anchor.sub(spawnMc);
        List<Brush> out = new ArrayList<>();
        int skipped = 0;
        double startArea = START_AREA_RADIUS * scale;
        Map<Integer, double[]> placed = staticEntityOrigins(map);
        Map<Integer, double[]> illusions = filter == Filter.ALL ? illusionaryOrigins(map) : Map.of();
        for (BspReader.RawBrush rb : map.brushes()) {
            // A brush entity's brushes are relative to it: placed at its origin if it stands still, else left out.
            double[] illusion = rb.model() == 0 ? null : illusions.get(rb.model());
            double[] eo = rb.model() == 0 ? ZERO_ORIGIN : illusion != null ? illusion : placed.get(rb.model());
            if (eo == null) continue;
            boolean ramp = illusion != null ? anyVisible(rb) : keep(rb, filter);
            if (!ramp && !(filter == Filter.RAMPS && keep(rb, Filter.ALL))) continue;
            double[] planes = new double[rb.sides().size() * 4];
            int[] colors = sideColors(rb);
            int i = 0;
            for (BspReader.Side s : rb.sides()) {
                V3 n = toMc(s.nx(), s.ny(), s.nz());
                double d = s.d() + s.nx() * eo[0] + s.ny() * eo[1] + s.nz() * eo[2];
                planes[i++] = n.x;
                planes[i++] = n.y;
                planes[i++] = n.z;
                planes[i++] = d * scale + n.dot(o);
            }
            Brush b = Brush.fromPlanes(0, group, colour(rb), planes, colors, sideTextures(rb, colors, eo, scale, o));
            if (b == null) {
                if (ramp) skipped++;
            } else if (ramp || near(b, anchor, startArea)) {
                out.add(illusion != null ? b.withSolid(false) : b);
            }
        }
        hideCoveredClipRamps(out, ILLUSION_TOUCH * scale);
        float yaw = (float) (-90 - spawnSrc[3]);
        List<Zone> zones = new ArrayList<>(teleports(map, scale, o, group));
        zones.addAll(pushes(map, scale, o, group));
        if (momentum == null) {
            zones.addAll(timerZones(map, scale, o, group, anchor, yaw));
        } else {
            for (MomentumZones.SourceZone z : momentum) {
                double[] b = z.box();
                V3 p = toMc(b[0], b[1], b[2]).mul(scale).add(o), q = toMc(b[3], b[4], b[5]).mul(scale).add(o);
                V3 d = toMc(z.dest()[0], z.dest()[1], z.dest()[2]).mul(scale).add(o);
                zones.add(new Zone(group, Math.min(p.x, q.x), Math.min(p.y, q.y), Math.min(p.z, q.z),
                    Math.max(p.x, q.x), Math.max(p.y, q.y), Math.max(p.z, q.z), d.x, d.y, d.z, (float) (-90 - z.dest()[3]), z.kind(), z.index())
                    .withTrack(z.track()));
            }
        }
        Decor decor = filter == Filter.ALL ? decor(map, scale, o, group) : Decor.EMPTY.withGroup(group);
        return new Result(out, onFloor(out, anchor, scale), yaw, skipped, zones, o, scale, anchor, List.of(), 0, decor);
    }

    /**
     * The static props' drawn-only triangles placed as the brushes are (Source to Minecraft axes, scaled, moved by
     * o). Source draws a triangle's front clockwise; the axes change keeps handedness, so two corners swap to make
     * it counter-clockwise, as Decor keeps them.
     */
    static Decor decor(BspReader.BspMap map, double scale, V3 o, int group) {
        Decor.Builder b = new Decor.Builder();
        for (StaticProps.Triangle t : map.decor()) {
            V3[] p = new V3[3];
            for (int c = 0; c < 3; c++) p[c] = toMc(t.p()[c].x, t.p()[c].y, t.p()[c].z).mul(scale).add(o);
            double[][] uv = t.uv();
            b.add(p[0], p[2], p[1], new float[] {(float) uv[0][0], (float) uv[0][1], (float) uv[2][0], (float) uv[2][1], (float) uv[1][0],
                (float) uv[1][1]}, t.material());
        }
        return b.build(group);
    }

    /**
     * The spawn set down on the floor under it, if one is within SPAWN_DROP units. Mappers put spawns a little above
     * the floor; standing still within the ground check (2 u) you hover there, else you drop, so where R left you
     * depended on how you arrived. On the floor, every R ends at the same point.
     */
    public static V3 onFloor(List<Brush> brushes, V3 anchor, double scale) {
        net.martipops.surf.core.BrushSet set = new net.martipops.surf.core.BrushSet();
        // Imported brushes have no ids yet (the host gives them out), and a set keeps one brush per id.
        long id = 0;
        for (Brush b : brushes) if (b.maxY >= anchor.y - SPAWN_DROP * scale && b.minY <= anchor.y) set.add(b.withId(++id, b.group));
        net.martipops.surf.core.Tracer t = new net.martipops.surf.core.Tracer(set, net.martipops.surf.core.Tracer.NO_BLOCKS, scale);
        V3 start = anchor.mul(1 / scale);
        net.martipops.surf.core.Tracer.Result r = t.trace(start, start.sub(new V3(0, SPAWN_DROP, 0)), Movement.HULL_MINS, Movement.HULL_MAXS);
        if (r.startSolid || !r.hit()) return anchor;
        return r.end.mul(scale);
    }

    /** Half the width of the start zone made around the spawn when the map names none, units. */
    static final double AUTO_START_HALF = 128;
    /** Its height above the spawn, units (a little below too, so standing on the floor counts). */
    static final double AUTO_START_HEIGHT = 128;
    private static final double AUTO_START_BELOW = 8;
    /** Momentum's filter that passes a player touching a surface (standing). */
    private static final String SURFACE_FILTER = "filter_momentum_surface_collision";
    /** Groups: 1 "bonus" or "bonus_N" (absent on the main track), 2 its N, 3 the zone, 4 and 5 a checkpoint or stage number. */
    private static final java.util.regex.Pattern MOD_ZONE =
        java.util.regex.Pattern.compile("mod_zone_(bonus(?:_(\\d+))?_)?(start|end|checkpoint_(\\d+)|stage_(\\d+))");

    /**
     * Timer zones: triggers named in the shavit/KZ convention (targetname mod_zone_start, mod_zone_end,
     * mod_zone_checkpoint_N, mod_zone_stage_N) if the map has them, and a start zone around the spawn if it has none.
     * Surf maps for KSF-style servers usually keep zones in the server's database, so the end is placed by hand.
     */
    static List<Zone> timerZones(BspReader.BspMap map, double scale, V3 o, int group, V3 anchor, float spawnYaw) {
        List<Zone> zones = new ArrayList<>();
        boolean haveStart = false;
        for (Map<String, String> e : map.entities()) {
            String cls = e.get("classname"), name = e.get("targetname");
            if (cls == null || !cls.startsWith("trigger_") || name == null) continue;
            java.util.regex.Matcher m = MOD_ZONE.matcher(name.toLowerCase(Locale.ROOT));
            if (!m.matches()) continue;
            double[] box = modelBox(map, e, scale, o);
            if (box == null) continue;
            Zone.Kind kind;
            int index = 0;
            // mod_zone_bonus_start is bonus 1; mod_zone_bonus_2_start bonus 2.
            int track = m.group(1) == null ? Zone.MAIN : m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
            if (track > Zone.MAX_TRACK) continue;
            if (m.group(3).equals("start")) kind = Zone.Kind.START;
            else if (m.group(3).equals("end")) kind = Zone.Kind.END;
            else {
                kind = Zone.Kind.CHECKPOINT;
                index = Integer.parseInt(m.group(4) != null ? m.group(4) : m.group(5));
            }
            haveStart |= kind == Zone.Kind.START && track == Zone.MAIN;
            zones.add(new Zone(group, box[0], box[1], box[2], box[3], box[4], box[5],
                (box[0] + box[3]) / 2, box[1], (box[2] + box[5]) / 2, spawnYaw, kind, index, modelShapes(map, e, scale, o)).withTrack(track));
        }
        if (!haveStart) {
            double h = AUTO_START_HALF * scale;
            zones.add(new Zone(group, anchor.x - h, anchor.y - AUTO_START_BELOW * scale, anchor.z - h,
                anchor.x + h, anchor.y + AUTO_START_HEIGHT * scale, anchor.z + h,
                anchor.x, anchor.y, anchor.z, spawnYaw, Zone.Kind.START, 0));
        }
        return zones;
    }

    /** A brush entity's model index ("*N"), or -1. */
    private static int modelIndex(BspReader.BspMap map, Map<String, String> e) {
        String model = e.get("model");
        if (model == null || !model.startsWith("*")) return -1;
        try {
            int idx = Integer.parseInt(model.substring(1));
            return idx > 0 && idx < map.models().size() ? idx : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /**
     * A brush entity's real volume: its model's brushes as convex plane sets in blocks (Zone.shapes), shifted by
     * the entity's origin and placed like everything else (a Source plane n·p <= d becomes n'·w <= scale (d + n·eo)
     * + n'·o, n' = toMc(n)). Bevel sides included: they make a box test exact. Empty if the model has no brushes.
     */
    static List<double[]> modelShapes(BspReader.BspMap map, Map<String, String> e, double scale, V3 o) {
        int idx = modelIndex(map, e);
        if (idx < 0) return List.of();
        double[] eo = numbers(e.get("origin"), 3);
        if (eo == null) eo = ZERO_ORIGIN;
        List<double[]> shapes = new ArrayList<>();
        for (BspReader.RawBrush b : map.brushes()) {
            if (b.model() != idx || b.sides().isEmpty()) continue;
            double[] planes = new double[b.sides().size() * 4];
            int k = 0;
            for (BspReader.Side s : b.sides()) {
                V3 n = toMc(s.nx(), s.ny(), s.nz());
                planes[k++] = n.x;
                planes[k++] = n.y;
                planes[k++] = n.z;
                planes[k++] = scale * (s.d() + s.nx() * eo[0] + s.ny() * eo[1] + s.nz() * eo[2]) + n.dot(o);
            }
            shapes.add(planes);
        }
        return shapes;
    }

    /** A brush entity's model bounds in blocks (min x, y, z, max x, y, z), or null. */
    private static double[] modelBox(BspReader.BspMap map, Map<String, String> e, double scale, V3 o) {
        int idx = modelIndex(map, e);
        if (idx < 0) return null;
        double[] m = map.models().get(idx);
        double[] eo = numbers(e.get("origin"), 3);
        double ox = eo == null ? 0 : eo[0], oy = eo == null ? 0 : eo[1], oz = eo == null ? 0 : eo[2];
        V3 a = toMc(m[0] + ox, m[1] + oy, m[2] + oz).mul(scale).add(o);
        V3 b = toMc(m[3] + ox, m[4] + oy, m[5] + oz).mul(scale).add(o);
        return new double[] {Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z), Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z)};
    }

    /** trigger_push spawnflags: acts on clients (players); acts once and turns itself off. */
    static final int PUSH_CLIENTS = 1, PUSH_ONCE = 128;

    /**
     * The map's trigger_pushes as push zones (Pushes): the brush entity's own volume, pushing at speed along pushdir
     * turned by the entity's angles (Source's VectorRotate). Left out: disabled at start, not for players, one-shot
     * pushes (they need the map's logic to turn back on), and filtered ones.
     */
    static List<Zone> pushes(BspReader.BspMap map, double scale, V3 o, int group) {
        List<Zone> zones = new ArrayList<>();
        for (Map<String, String> e : map.entities()) {
            if (!"trigger_push".equals(e.get("classname")) || "1".equals(e.get("StartDisabled"))) continue;
            int flags = (int) number(e.get("spawnflags"), 0);
            if ((flags & PUSH_CLIENTS) == 0 || (flags & PUSH_ONCE) != 0) continue;
            String filterName = e.get("filtername");
            if (filterName != null && !filterName.isEmpty()) continue;
            double speed = number(e.get("speed"), 0);
            double[] dir = numbers(e.get("pushdir"), 3);
            if (speed == 0 || dir == null) continue;
            double[] box = modelBox(map, e, scale, o);
            if (box == null) continue;
            double[] ang = numbers(e.get("angles"), 3);
            double[] v = rotate(forward(dir[0], dir[1]), ang == null ? new double[3] : ang);
            V3 vel = toMc(v[0] * speed, v[1] * speed, v[2] * speed);
            zones.add(Zone.push(group, box[0], box[1], box[2], box[3], box[4], box[5], vel, modelShapes(map, e, scale, o), Zone.Filter.ANY));
        }
        return zones;
    }

    /** Source's AngleVectors forward for pitch and yaw (degrees): (cp cy, cp sy, -sp). */
    static double[] forward(double pitch, double yaw) {
        double p = Math.toRadians(pitch), y = Math.toRadians(yaw);
        return new double[] {Math.cos(p) * Math.cos(y), Math.cos(p) * Math.sin(y), -Math.sin(p)};
    }

    /** v turned by Source angles {pitch, yaw, roll}: VectorRotate with AngleMatrix's rows. */
    static double[] rotate(double[] v, double[] angles) {
        double p = Math.toRadians(angles[0]), y = Math.toRadians(angles[1]), r = Math.toRadians(angles[2]);
        double sp = Math.sin(p), cp = Math.cos(p), sy = Math.sin(y), cy = Math.cos(y), sr = Math.sin(r), cr = Math.cos(r);
        double[][] m = {
            {cp * cy, sr * sp * cy - cr * sy, cr * sp * cy + sr * sy},
            {cp * sy, sr * sp * sy + cr * cy, cr * sp * sy - sr * cy},
            {-sp, sr * cp, cr * cp}};
        return new double[] {
            m[0][0] * v[0] + m[0][1] * v[1] + m[0][2] * v[2],
            m[1][0] * v[0] + m[1][1] * v[1] + m[1][2] * v[2],
            m[2][0] * v[0] + m[2][1] * v[1] + m[2][2] * v[2]};
    }

    /** A number key value, or the default if it's missing or not a number. */
    static double number(String s, double fallback) {
        if (s == null) return fallback;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /**
     * The map's trigger_teleports as zones: the brush entity's model bounds, sent to its target's origin and yaw
     * (info_teleport_destination, or any entity with that targetname). Disabled-at-start ones are skipped: they need
     * the map's logic to turn on.
     */
    static List<Zone> teleports(BspReader.BspMap map, double scale, V3 o, int group) {
        Map<String, double[]> targets = new java.util.HashMap<>();
        for (Map<String, String> e : map.entities()) {
            String name = e.get("targetname");
            double[] org = numbers(e.get("origin"), 3);
            if (name == null || org == null) continue;
            name = name.toLowerCase(Locale.ROOT); // Source entity names are case-insensitive
            if (targets.containsKey(name)) continue;
            double[] ang = numbers(e.get("angles"), 3);
            targets.put(name, new double[] {org[0], org[1], org[2], ang == null ? 0 : ang[1]});
        }
        Map<String, String> filterClasses = new java.util.HashMap<>();
        for (Map<String, String> e : map.entities()) {
            String name = e.get("targetname"), cls = e.get("classname");
            if (name != null && cls != null && cls.startsWith("filter_")) filterClasses.putIfAbsent(name.toLowerCase(Locale.ROOT), cls);
        }
        List<Zone> zones = new ArrayList<>();
        for (Map<String, String> e : map.entities()) {
            if (!"trigger_teleport".equals(e.get("classname")) || "1".equals(e.get("StartDisabled"))) continue;
            // A filter decides who it teleports. Momentum's surface-collision filter ("filter_standing" on surf_utopia's
            // jail teleports) passes a player on the ground: real runs fly through those triggers. Filters on names or
            // combinations need the map's logic (kitsune renames players per stage), so those triggers are left out,
            // as disabled ones are.
            Zone.Filter filter = Zone.Filter.ANY;
            String filterName = e.get("filtername");
            if (filterName != null && !filterName.isEmpty()) {
                String cls = filterClasses.get(filterName.toLowerCase(Locale.ROOT));
                if (!SURFACE_FILTER.equals(cls)) continue;
                filter = Zone.Filter.STANDING;
            }
            String target = e.get("target");
            double[] dest = target == null ? null : targets.get(target.toLowerCase(Locale.ROOT));
            double[] box = modelBox(map, e, scale, o);
            if (box == null || dest == null) continue;
            V3 d = toMc(dest[0], dest[1], dest[2]).mul(scale).add(o);
            // The trigger's own brushes decide, not its bounds: a slanted or L-shaped trigger's box reaches far past
            // it (on surf_utopia, real runs went through 9-11 of those boxes).
            zones.add(new Zone(group, box[0], box[1], box[2], box[3], box[4], box[5], d.x, d.y, d.z, (float) (-90 - dest[3]),
                Zone.Kind.TELEPORT, 0, modelShapes(map, e, scale, o), filter));
        }
        return zones;
    }

    private static boolean near(Brush b, V3 p, double r) {
        double dx = Math.max(0, Math.max(b.minX - p.x, p.x - b.maxX));
        double dy = Math.max(0, Math.max(b.minY - p.y, p.y - b.maxY));
        double dz = Math.max(0, Math.max(b.minZ - p.z, p.z - b.maxZ));
        return dx * dx + dy * dy + dz * dz <= r * r;
    }

    public static V3 toMc(double x, double y, double z) {
        return new V3(x, z, -y);
    }

    static boolean visible(BspReader.Side s) {
        return (s.flags() & HIDDEN) == 0 && !s.texture().toUpperCase(Locale.ROOT).startsWith("TOOLS/");
    }

    /**
     * Whether to import a brush. A brush the player collides with (solid, window, grate or player clip) is a ramp by
     * its shape alone, whatever its textures: surf maps often build the collision as player-clip or nodraw brushes
     * and show a non-solid func_illusionary (surf_utopia_v3: 190 clip ramps, 13 nodraw ramps, 20 grate ramps were
     * dropped when ramps had to have a visible steep face). With ALL, every brush a player collides with, visible or
     * not: one with no visible face (nodraw, sky, tool textures) is solid and undrawn, an invisible wall as in the
     * game (surf_utopia has 235 of them; they were left out before importer version 5).
     */
    static boolean keep(BspReader.RawBrush rb, Filter filter) {
        int c = rb.contents();
        if ((c & BspReader.CONTENTS_LADDER) != 0) return false;
        if ((c & PLAYER_SOLID) == 0) return false;
        if (filter == Filter.ALL) return true;
        for (BspReader.Side s : rb.sides()) {
            if (!s.bevel() && s.nz() > RAMP_MIN_UP && s.nz() < RAMP_MAX_UP) return true;
        }
        return false;
    }

    /** A func_illusionary's brush is drawn (not solid) if it has a face to see. */
    static boolean anyVisible(BspReader.RawBrush rb) {
        for (BspReader.Side s : rb.sides()) if (!s.bevel() && visible(s)) return true;
        return false;
    }

    /** Contents a player collides with. */
    private static final int PLAYER_SOLID = BspReader.CONTENTS_SOLID | BspReader.CONTENTS_WINDOW
        | BspReader.CONTENTS_GRATE | BspReader.CONTENTS_PLAYERCLIP;

    /**
     * Each side's colour (Brush.sideColors), or null to draw the whole brush in colour(rb). A brush with visible faces
     * shows them in their texture's average colour and hides the rest (nodraw, sky, tool faces: solid, not drawn). A
     * brush with none: a ramp is drawn whole (surf maps build ramps from clip or nodraw brushes under a non-solid
     * func_illusionary we don't import, and you must see what you surf); anything else (player-clip walls) is hidden.
     */
    static int[] sideColors(BspReader.RawBrush rb) {
        boolean anyVisible = false;
        for (BspReader.Side s : rb.sides()) if (!s.bevel() && visible(s)) anyVisible = true;
        if (!anyVisible && keep(rb, Filter.RAMPS)) return null;
        int fallback = OPAQUE | colour(rb);
        int[] out = new int[rb.sides().size()];
        for (int k = 0; k < out.length; k++) {
            BspReader.Side s = rb.sides().get(k);
            if (!anyVisible || s.bevel() || !visible(s)) out[k] = HIDDEN_FACE;
            else out[k] = s.rgb() == BspReader.NO_COLOR ? fallback : OPAQUE | s.rgb();
        }
        return out;
    }

    /**
     * Each drawn side's texture mapped into Minecraft space, or null if no side has one. A side's texel u is
     * s·p + s3 for p in the brush's own Source space; p = toMc⁻¹(mc - o)/scale - eo, and toMc is a rotation, so
     * s_mc = toMc(s)/scale and s3_mc = s3 - s·eo - toMc(s)·o/scale (the same for t).
     */
    static Brush.SideTexture[] sideTextures(BspReader.RawBrush rb, int[] colors, double[] eo, double scale, V3 o) {
        if (colors == null) return null;
        Brush.SideTexture[] out = new Brush.SideTexture[rb.sides().size()];
        boolean any = false;
        for (int k = 0; k < out.length; k++) {
            BspReader.Side s = rb.sides().get(k);
            if ((colors[k] >>> 24) == 0 || s.tex() == null || s.texture().isEmpty()) continue;
            out[k] = new Brush.SideTexture(s.texture(), mcVec(s.tex().s(), eo, scale, o), mcVec(s.tex().t(), eo, scale, o),
                s.tex().width(), s.tex().height());
            any = true;
        }
        return any ? out : null;
    }

    private static double[] mcVec(double[] v, double[] eo, double scale, V3 o) {
        V3 m = toMc(v[0], v[1], v[2]).mul(1 / scale);
        return new double[] {m.x, m.y, m.z, v[3] - (v[0] * eo[0] + v[1] * eo[1] + v[2] * eo[2]) - m.dot(o)};
    }

    private static final int OPAQUE = 0xFF000000;
    /** Alpha 0: the side is solid but not drawn. */
    private static final int HIDDEN_FACE = 0;

    private static int colour(BspReader.RawBrush rb) {
        for (BspReader.Side s : rb.sides()) {
            if (!s.bevel() && visible(s) && s.nz() > RAMP_MIN_UP && s.nz() < RAMP_MAX_UP) {
                return PALETTE[Math.floorMod(s.texture().toUpperCase(Locale.ROOT).hashCode(), PALETTE.length)];
            }
        }
        return 0x9AA0A6;
    }

    private static final double[] ZERO_ORIGIN = {0, 0, 0};
    /** Brush entities that stand still and block players, so their brushes are imported (at the entity's origin). */
    private static final java.util.Set<String> STATIC_BRUSH_ENTITIES = java.util.Set.of("func_brush", "func_wall", "func_wall_toggle");
    /** func_brush "Solidity" 1: never solid. */
    private static final String NEVER_SOLID = "1";

    /**
     * Model index to origin (Source units) for the brush entities whose brushes we import: static ones, enabled and
     * solid, not rotated (a rotated one would need its brushes turned too; none of our maps has one). Moving ones
     * (func_rotating, doors, func_physbox, buttons, trains) are left out: they'd stand frozen where the map starts them.
     */
    static Map<Integer, double[]> staticEntityOrigins(BspReader.BspMap map) {
        Map<Integer, double[]> out = new java.util.HashMap<>();
        for (Map<String, String> e : map.entities()) {
            String model = e.get("model");
            if (model == null || !model.startsWith("*") || !STATIC_BRUSH_ENTITIES.contains(e.get("classname"))) continue;
            if ("1".equals(e.get("StartDisabled")) || NEVER_SOLID.equals(e.get("Solidity"))) continue;
            double[] ang = numbers(e.get("angles"), 3);
            if (ang != null && (ang[0] != 0 || ang[1] != 0 || ang[2] != 0)) continue;
            double[] org = numbers(e.get("origin"), 3);
            try {
                out.put(Integer.parseInt(model.substring(1)), org == null ? ZERO_ORIGIN : org);
            } catch (NumberFormatException ignored) {
                // not a brush model reference
            }
        }
        return out;
    }

    private static final String ILLUSIONARY = "func_illusionary";
    /** A func_illusionary face this close to a clip ramp's slope (units) is that slope's visible face. */
    private static final double ILLUSION_TOUCH = 2;

    /**
     * A ramp with no visible face is drawn whole so you see what you surf (sideColors). Where a func_illusionary
     * shows it, the clip brush is hidden instead: both drawn on the same surface would flicker.
     */
    static void hideCoveredClipRamps(List<Brush> out, double touch) {
        List<Brush> illusions = out.stream().filter(b -> !b.solid).toList();
        if (illusions.isEmpty()) return;
        for (int i = 0; i < out.size(); i++) {
            Brush b = out.get(i);
            if (!b.solid || b.sideColors() != null) continue;
            for (Brush s : illusions) {
                if (s.minX <= b.maxX + touch && s.maxX >= b.minX - touch && s.minY <= b.maxY + touch && s.maxY >= b.minY - touch
                    && s.minZ <= b.maxZ + touch && s.maxZ >= b.minZ - touch && sharesSlope(b, s, touch)) {
                    out.set(i, b.withSideColors(new int[b.sides.length / 4]));
                    break;
                }
            }
        }
    }

    /** Cosine above which two faces count as facing the same way. */
    private static final double SAME_FACING = 0.99;

    /** Whether one of the ramp's slopes lies in a face of the cover: same facing, same plane to within touch. */
    private static boolean sharesSlope(Brush ramp, Brush cover, double touch) {
        for (Brush.Face f : ramp.faces()) {
            if (!(f.normal().y > RAMP_MIN_UP && f.normal().y < RAMP_MAX_UP) || f.points().isEmpty()) continue;
            double d = f.normal().dot(f.points().get(0));
            for (Brush.Face g : cover.faces()) {
                // The cover's top on the slope (same facing), or its underside lying on it (facing away).
                double facing = f.normal().dot(g.normal());
                if (g.points().isEmpty() || Math.abs(facing) < SAME_FACING) continue;
                double gd = g.normal().dot(g.points().get(0));
                if (Math.abs(Math.signum(facing) * gd - d) <= touch) return true;
            }
        }
        return false;
    }

    /**
     * Model index to origin for func_illusionary entities that aren't rotated: drawn, never solid. Surf maps use them
     * for what you see over clip collision (walls, windows, ramp faces): surf_utopia has 106 such brushes, which were
     * missing before importer version 5.
     */
    static Map<Integer, double[]> illusionaryOrigins(BspReader.BspMap map) {
        Map<Integer, double[]> out = new java.util.HashMap<>();
        for (Map<String, String> e : map.entities()) {
            String model = e.get("model");
            if (model == null || !model.startsWith("*") || !ILLUSIONARY.equals(e.get("classname"))) continue;
            double[] ang = numbers(e.get("angles"), 3);
            if (ang != null && (ang[0] != 0 || ang[1] != 0 || ang[2] != 0)) continue;
            double[] org = numbers(e.get("origin"), 3);
            try {
                out.put(Integer.parseInt(model.substring(1)), org == null ? ZERO_ORIGIN : org);
            } catch (NumberFormatException ignored) {
                // not a brush model reference
            }
        }
        return out;
    }

    /** The teleport destination surf maps send players to for the start of the course, by convention. */
    private static final String START_DESTINATION = "start";

    /**
     * x, y, z, yaw (Source) of where a run starts: the map's "start" teleport destination if it has one (where its
     * own triggers send players back to the start, e.g. surf_kitsune's spawn room exit), else the first spawn point,
     * else the middle of the map.
     */
    /**
     * Where a player standing at spawn {x, y, z, yaw} really starts: if a teleport fires on them there (surf_guitar_hi's
     * player spawn stands in one that sends you to the map start), at its destination, as the game would move them on
     * the first tick; followed a few times, for chains.
     */
    static double[] throughTeleports(BspReader.BspMap map, double[] spawnSrc) {
        List<Zone> teleports = teleports(map, 1, V3.ZERO, 0); // Minecraft axes, Hammer units, Source origin at 0
        double[] s = spawnSrc;
        for (int hop = 0; hop < MAX_SPAWN_HOPS; hop++) {
            V3 p = toMc(s[0], s[1], s[2]);
            V3 lo = p.add(Movement.HULL_MINS), hi = p.add(Movement.HULL_MAXS);
            Zone hit = null;
            for (Zone z : teleports) if (z.acts(true) && z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z)) { hit = z; break; }
            if (hit == null) return s;
            // Back to Source: x = x, y = -z, z = y; Minecraft yaw b is Source yaw -90 - b.
            s = new double[] {hit.destX(), -hit.destZ(), hit.destY(), -90 - hit.yaw()};
        }
        return s;
    }

    /** The map's teleport destinations (info_teleport_destination origins), Source {x, y, z}. */
    public static List<double[]> destinations(BspReader.BspMap map) {
        List<double[]> out = new ArrayList<>();
        for (Map<String, String> e : map.entities()) {
            if (!"info_teleport_destination".equals(e.get("classname"))) continue;
            double[] o = numbers(e.get("origin"), 3);
            if (o != null) out.add(o);
        }
        return out;
    }

    static double[] spawn(BspReader.BspMap map) {
        for (Map<String, String> e : map.entities()) {
            if (!"info_teleport_destination".equals(e.get("classname"))) continue;
            if (!START_DESTINATION.equalsIgnoreCase(e.get("targetname"))) continue;
            double[] o = numbers(e.get("origin"), 3);
            double[] a = numbers(e.get("angles"), 3);
            if (o != null) return new double[] {o[0], o[1], o[2], a == null ? 0 : a[1]};
        }
        for (String cls : new String[] {"info_player_counterterrorist", "info_player_terrorist", "info_player_start", "info_player_deathmatch"}) {
            for (Map<String, String> e : map.entities()) {
                if (!cls.equals(e.get("classname"))) continue;
                double[] o = numbers(e.get("origin"), 3);
                double[] a = numbers(e.get("angles"), 3);
                if (o != null) return new double[] {o[0], o[1], o[2], a == null ? 0 : a[1]};
            }
        }
        return new double[] {0, 0, 0, 0};
    }

    static double[] numbers(String s, int n) {
        if (s == null) return null;
        String[] parts = s.trim().split("\\s+");
        if (parts.length < n) return null;
        double[] out = new double[n];
        try {
            for (int i = 0; i < n; i++) out[i] = Double.parseDouble(parts[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }
}
