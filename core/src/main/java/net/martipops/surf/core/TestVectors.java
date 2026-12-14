package net.martipops.surf.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;

/**
 * Language-neutral test vectors (docs/porting.md): a movement config, a start state, per-tick
 * inputs, the geometry they touch as convex brushes, and the trace real CS:S produced, with tolerances. Any port of
 * the engine replays the inputs and must stay within them.
 *
 * <p>Make one: {@code java -cp core.jar net.martipops.surf.core.TestVectors <map.bsp> <script.csv> <css.out> <out.json>
 * <name> [airaccelerate] [tickrate]} (the trace from a CS:S server run of the same script, docs/physics.md section 19).
 */
public final class TestVectors {
    /** Brushes within this many units of the trace's bounds go into the vector. */
    private static final double GEOMETRY_MARGIN = 256;
    /** Tolerances: CS:S's own traces matched ours within 0.08 u and 0.34 u/s when measured (physics.md 19). */
    public static final double POS_TOLERANCE = 0.15, VEL_TOLERANCE = 0.5;
    private static final double SCALE = 1.0 / 40;
    /** A tick's move longer than its speed allows times this, plus this many units, is a teleport. */
    private static final double TELEPORT_FACTOR = 2, TELEPORT_SLACK = 64;

    public record Vector(String name, MoveConfig config, TraceRun.Script script, List<double[][]> brushes,
                         List<double[]> expected, double posTolerance, double velTolerance) {}

    private TestVectors() {}

    public static void main(String[] a) throws IOException {
        if (a.length < 5) {
            System.err.println("usage: TestVectors <map.bsp> <script.csv> <css.out> <out.json> <name> [airaccelerate] [tickrate]");
            System.exit(2);
        }
        BspReader.BspMap map = BspReader.read(Files.readAllBytes(Path.of(a[0])));
        TraceRun.Script script = TraceRun.parse(Files.readAllLines(Path.of(a[1])));
        List<double[]> expected = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(a[2]))) {
            if (line.isBlank() || line.startsWith("tick")) continue;
            String[] f = line.split(",");
            double[] r = new double[8];
            for (int i = 0; i < 8; i++) r[i] = Double.parseDouble(f[i].trim());
            expected.add(r);
        }
        MoveConfig cfg = MoveConfig.surf();
        if (a.length > 5) cfg.airAccelerate = Double.parseDouble(a[5]);
        if (a.length > 6) cfg.tickRate = Double.parseDouble(a[6]);
        cfg.autoBhop = false;
        // The map's trigger_teleports aren't in a vector: end it on the tick before CS:S teleported the bot (a move
        // far longer than its speed allows).
        double dt = cfg.tickInterval();
        for (int i = 1; i < expected.size(); i++) {
            double[] p = expected.get(i - 1), q = expected.get(i);
            double moved = Math.sqrt(Math.pow(q[1] - p[1], 2) + Math.pow(q[2] - p[2], 2) + Math.pow(q[3] - p[3], 2));
            double speed = Math.max(Math.sqrt(p[4] * p[4] + p[5] * p[5] + p[6] * p[6]), Math.sqrt(q[4] * q[4] + q[5] * q[5] + q[6] * q[6]));
            if (moved > speed * dt * TELEPORT_FACTOR + TELEPORT_SLACK) {
                System.out.println("CS:S teleported at tick " + i + ": the vector ends at tick " + (i - 1));
                expected = new ArrayList<>(expected.subList(0, i));
                script = new TraceRun.Script(script.startPos(), script.startVel(), new ArrayList<>(script.ticks().subList(0, i - 1)));
                break;
            }
        }
        // The geometry near the trace, as each brush's face planes in Source coordinates (scale 1).
        double x0 = 1e18, y0 = 1e18, z0 = 1e18, x1 = -1e18, y1 = -1e18, z1 = -1e18;
        for (double[] r : expected) {
            x0 = Math.min(x0, r[1]); y0 = Math.min(y0, r[2]); z0 = Math.min(z0, r[3]);
            x1 = Math.max(x1, r[1]); y1 = Math.max(y1, r[2]); z1 = Math.max(z1, r[3]);
        }
        List<double[][]> brushes = new ArrayList<>();
        for (Brush b : BspImport.convert(map, 1, BspImport.originAnchor(map, 1), BspImport.Filter.ALL, 1).brushes()) {
            // b is in Minecraft axes at scale 1: Source x = x, y = -z, z = y.
            double sx0 = b.minX, sx1 = b.maxX, sy0 = -b.maxZ, sy1 = -b.minZ, sz0 = b.minY, sz1 = b.maxY;
            if (sx1 < x0 - GEOMETRY_MARGIN || sx0 > x1 + GEOMETRY_MARGIN || sy1 < y0 - GEOMETRY_MARGIN || sy0 > y1 + GEOMETRY_MARGIN
                || sz1 < z0 - GEOMETRY_MARGIN || sz0 > z1 + GEOMETRY_MARGIN) continue;
            List<double[]> planes = new ArrayList<>();
            for (Brush.Face f : b.faces()) {
                V3 n = f.normal();
                double d = n.dot(f.points().get(0));
                planes.add(new double[] {n.x, -n.z, n.y, d});
            }
            brushes.add(planes.toArray(new double[0][]));
        }
        Files.writeString(Path.of(a[3]), write(new Vector(a[4], cfg, script, brushes, expected, POS_TOLERANCE, VEL_TOLERANCE),
            "CS:S dedicated server (app 232330), map " + Path.of(a[0]).getFileName()));
        System.out.println("vector " + a[4] + ": " + script.ticks().size() + " ticks, " + brushes.size() + " brushes");
    }

    static String write(Vector v, String source) {
        StringBuilder b = new StringBuilder();
        b.append("{\n  \"name\": \"").append(v.name()).append("\",\n");
        b.append("  \"source\": \"").append(source).append("\",\n");
        b.append("  \"units\": \"Source (Hammer) units and axes, z up; angles in degrees, yaw 0 = +x counter-clockwise\",\n");
        MoveConfig c = v.config();
        b.append(String.format(Locale.ROOT, "  \"config\": {\"tickrate\": %s, \"gravity\": %s, \"friction\": %s, \"stopspeed\": %s, "
                + "\"accelerate\": %s, \"airaccelerate\": %s, \"maxspeed\": %s, \"maxvelocity\": %s, \"jumpspeed\": %s, \"stamina\": %s},\n",
            num(c.tickRate), num(c.gravity), num(c.friction), num(c.stopSpeed), num(c.accelerate), num(c.airAccelerate),
            num(c.maxSpeed), num(c.maxVelocity), num(c.jumpSpeed), c.stamina));
        b.append("  \"hull\": {\"mins\": [-16, -16, 0], \"maxs\": [16, 16, 62], \"duckedMaxs\": [16, 16, 45]},\n");
        b.append(String.format(Locale.ROOT, "  \"start\": {\"pos\": [%s, %s, %s], \"vel\": [%s, %s, %s]},%n",
            num(v.script().startPos().x), num(v.script().startPos().y), num(v.script().startPos().z),
            num(v.script().startVel().x), num(v.script().startVel().y), num(v.script().startVel().z)));
        b.append("  \"inputsFormat\": [\"forwardmove\", \"sidemove\", \"yaw\", \"pitch\", \"buttons (IN_JUMP 2, IN_DUCK 4)\"],\n");
        b.append("  \"inputs\": [\n");
        List<TraceRun.Tick> ticks = v.script().ticks();
        for (int i = 0; i < ticks.size(); i++) {
            TraceRun.Tick t = ticks.get(i);
            b.append(String.format(Locale.ROOT, "    [%s, %s, %s, %s, %d]%s%n", num(t.forward()), num(t.side()), num(t.yaw()), num(t.pitch()),
                t.buttons(), i + 1 < ticks.size() ? "," : ""));
        }
        b.append("  ],\n  \"brushesFormat\": \"each brush: its face planes [nx, ny, nz, d], solid where n.p <= d for all\",\n");
        b.append("  \"brushes\": [\n");
        for (int i = 0; i < v.brushes().size(); i++) {
            b.append("    [");
            double[][] planes = v.brushes().get(i);
            for (int k = 0; k < planes.length; k++) {
                double[] p = planes[k];
                b.append(String.format(Locale.ROOT, "[%s, %s, %s, %s]%s", num(p[0]), num(p[1]), num(p[2]), num(p[3]), k + 1 < planes.length ? ", " : ""));
            }
            b.append("]").append(i + 1 < v.brushes().size() ? ",\n" : "\n");
        }
        b.append("  ],\n  \"expectedFormat\": [\"tick (0 = the start, before any move)\", \"x\", \"y\", \"z\", \"vx\", \"vy\", \"vz\", \"onground\"],\n");
        b.append("  \"expected\": [\n");
        for (int i = 0; i < v.expected().size(); i++) {
            double[] r = v.expected().get(i);
            b.append(String.format(Locale.ROOT, "    [%d, %s, %s, %s, %s, %s, %s, %d]%s%n", (int) r[0], num(r[1]), num(r[2]), num(r[3]),
                num(r[4]), num(r[5]), num(r[6]), (int) r[7], i + 1 < v.expected().size() ? "," : ""));
        }
        b.append(String.format(Locale.ROOT, "  ],%n  \"tolerance\": {\"pos\": %s, \"vel\": %s}%n}%n", num(v.posTolerance()), num(v.velTolerance())));
        return b.toString();
    }

    private static String num(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString((long) d);
        return Double.toString(d); // the shortest text that reads back exactly (1000/15 stays 66.66666666666667)
    }

    @SuppressWarnings("unchecked")
    public static Vector read(String json) {
        Map<String, Object> m = (Map<String, Object>) Json.parse(json);
        Map<String, Object> c = (Map<String, Object>) m.get("config");
        MoveConfig cfg = MoveConfig.surf();
        cfg.tickRate = d(c.get("tickrate"));
        cfg.gravity = d(c.get("gravity"));
        cfg.friction = d(c.get("friction"));
        cfg.stopSpeed = d(c.get("stopspeed"));
        cfg.accelerate = d(c.get("accelerate"));
        cfg.airAccelerate = d(c.get("airaccelerate"));
        cfg.maxSpeed = d(c.get("maxspeed"));
        cfg.maxVelocity = d(c.get("maxvelocity"));
        cfg.jumpSpeed = d(c.get("jumpspeed"));
        cfg.stamina = Boolean.TRUE.equals(c.get("stamina"));
        cfg.autoBhop = false;
        Map<String, Object> start = (Map<String, Object>) m.get("start");
        List<TraceRun.Tick> ticks = new ArrayList<>();
        for (Object o : (List<Object>) m.get("inputs")) {
            List<Object> t = (List<Object>) o;
            ticks.add(new TraceRun.Tick(d(t.get(0)), d(t.get(1)), d(t.get(2)), d(t.get(3)), (int) d(t.get(4))));
        }
        TraceRun.Script script = new TraceRun.Script(v3(start.get("pos")), v3(start.get("vel")), ticks);
        List<double[][]> brushes = new ArrayList<>();
        for (Object o : (List<Object>) m.get("brushes")) {
            List<Object> planes = (List<Object>) o;
            double[][] out = new double[planes.size()][];
            for (int k = 0; k < out.length; k++) {
                List<Object> p = (List<Object>) planes.get(k);
                out[k] = new double[] {d(p.get(0)), d(p.get(1)), d(p.get(2)), d(p.get(3))};
            }
            brushes.add(out);
        }
        List<double[]> expected = new ArrayList<>();
        for (Object o : (List<Object>) m.get("expected")) {
            List<Object> r = (List<Object>) o;
            double[] row = new double[r.size()];
            for (int i = 0; i < row.length; i++) row[i] = d(r.get(i));
            expected.add(row);
        }
        Map<String, Object> tol = (Map<String, Object>) m.get("tolerance");
        return new Vector((String) m.get("name"), cfg, script, brushes, expected, d(tol.get("pos")), d(tol.get("vel")));
    }

    /** Replays a vector through the engine: rows of {x, y, z, vx, vy, vz, onground}, Source coordinates, start first. */
    public static List<double[]> replay(Vector v) {
        BrushSet set = new BrushSet();
        long id = 1;
        for (double[][] planes : v.brushes()) {
            double[] mc = new double[planes.length * 4];
            for (int k = 0; k < planes.length; k++) {
                V3 n = BspImport.toMc(planes[k][0], planes[k][1], planes[k][2]);
                mc[k * 4] = n.x;
                mc[k * 4 + 1] = n.y;
                mc[k * 4 + 2] = n.z;
                mc[k * 4 + 3] = planes[k][3] * SCALE;
            }
            Brush b = Brush.fromPlanes(id++, 1, 0, mc);
            if (b != null) set.add(b);
        }
        return TraceRun.run(set, v.script(), v.config());
    }

    private static double d(Object o) {
        return ((Number) o).doubleValue();
    }

    @SuppressWarnings("unchecked")
    private static V3 v3(Object o) {
        List<Object> l = (List<Object>) o;
        return new V3(d(l.get(0)), d(l.get(1)), d(l.get(2)));
    }
}
