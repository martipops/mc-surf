package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import org.junit.jupiter.api.Test;

/**
 * The rampbug finder: thousands of seeded surfs over imported ramps (gitignored maps/, skipped without them),
 * builder-generated courses (arcs, splines, corners, smooth joints, branches, end caps) and straight ramps cut into
 * pieces at any angle, each step checked by RampbugDetector. A failure prints every bug cause with counts and the
 * worst examples, each reproducible from its seed. docs/physics.md section 15.
 *
 * <p>Scale it up with {@code -Drampfuzz.runs=N} (runs per world; default below) through
 * {@code ./gradlew :core:test --tests '*RampbugFuzzTest*' -Drampfuzz.runs=2000}.
 */
class RampbugFuzzTest {
    private static final double S = 1.0 / 40;
    private static final int DEFAULT_RUNS = 400;
    private static final int RUNS = Integer.getInteger("rampfuzz.runs", DEFAULT_RUNS);
    private static final long SEED = Long.getLong("rampfuzz.seed", 20261214L);
    /** Steps per run at most (3 s at 66.67 Hz), and steps off every ramp after which a run ends. */
    private static final int MAX_STEPS = 200, OFF_RAMP_STEPS = 20;
    private static final double MIN_SPEED = 500, MAX_SPEED = 3000;
    /** Faces smaller than this (square blocks) aren't seeded: a hull doesn't fit on them. */
    private static final double MIN_FACE_AREA = 2;
    /** Gap between hull and ramp at the start (units). */
    private static final double START_GAP = 0.1;
    /** Examples printed per cause. */
    private static final int EXAMPLES = 3;

    /** Where the maps are: the repo's gitignored maps/, from the main checkout or a worktree under .worktrees/. */
    static Path mapsDir() {
        String env = System.getenv("SURF_MAPS");
        if (env != null) return Path.of(env);
        for (Path p : List.of(Path.of("..", "maps"), Path.of("..", "..", "..", "maps"))) {
            if (Files.isDirectory(p)) return p;
        }
        return Path.of("..", "maps");
    }

    /** One world to surf: brushes, and the surf faces runs start on. */
    record World(String name, BrushSet set, List<Brush.Face> faces) {}

    static World world(String name, Iterable<Brush> brushes) {
        BrushSet set = new BrushSet();
        List<Brush.Face> faces = new ArrayList<>();
        long id = 1;
        for (Brush b : brushes) {
            Brush placed = b.withId(id++, 1);
            set.add(placed);
            if (!placed.solid) continue;
            for (Brush.Face f : placed.faces()) {
                if (RampbugDetector.surfSteep(f.normal()) && area(f.points()) >= MIN_FACE_AREA) faces.add(f);
            }
        }
        return new World(name, set, faces);
    }

    /** Counts per cause, and examples of each. */
    static final class Tally {
        final Map<RampbugDetector.Cause, Integer> counts = new EnumMap<>(RampbugDetector.Cause.class);
        final Map<RampbugDetector.Cause, List<String>> examples = new EnumMap<>(RampbugDetector.Cause.class);
        long runs, steps, surfSteps, nudges;

        void add(RampbugDetector.Event e, String where) {
            counts.merge(e.cause(), 1, Integer::sum);
            List<String> ex = examples.computeIfAbsent(e.cause(), k -> new ArrayList<>());
            if (ex.size() < EXAMPLES) ex.add(where + ": " + e.describe());
        }

        int bugs() {
            int n = 0;
            for (var en : counts.entrySet()) if (en.getKey().bug) n += en.getValue();
            return n;
        }

        String report(String name) {
            StringBuilder sb = new StringBuilder(String.format(Locale.ROOT,
                "%s: %d runs, %d steps (%d riding a ramp), seam nudges %d, bug events %d%n", name, runs, steps, surfSteps, nudges, bugs()));
            for (var en : counts.entrySet()) {
                sb.append(String.format(Locale.ROOT, "  %-16s %6d%s%n", en.getKey(), en.getValue(), en.getKey().bug ? "  BUG" : ""));
                for (String ex : examples.get(en.getKey())) sb.append("      ").append(ex).append('\n');
            }
            return sb.toString();
        }
    }

    /** Surfs RUNS seeded runs over the world's surf faces. */
    static Tally fuzz(World w, MoveConfig c, int runs, long seed) {
        Tally tally = new Tally();
        if (w.faces().isEmpty()) return tally;
        Tracer t = new Tracer(w.set(), Tracer.NO_BLOCKS, S);
        Random rnd = new Random(seed);
        for (int run = 0; run < runs; run++) {
            long runSeed = rnd.nextLong();
            surf(w, c, t, runSeed, tally);
        }
        return tally;
    }

    /** One run from its own seed (so any event can be replayed alone). */
    static void surf(World w, MoveConfig c, Tracer t, long runSeed, Tally tally) {
        Random r = new Random(runSeed);
        Brush.Face f = w.faces().get(r.nextInt(w.faces().size()));
        V3 n = f.normal();
        V3 p0 = pointOn(f.points(), r).mul(1 / S);
        // The hull's corner deepest into the plane rests just off the face at p0.
        V3 maxs = Movement.HULL_MAXS, mins = Movement.HULL_MINS;
        V3 corner = new V3(n.x >= 0 ? mins.x : maxs.x, n.y >= 0 ? mins.y : maxs.y, n.z >= 0 ? mins.z : maxs.z);
        MoveState s = new MoveState();
        s.pos = p0.sub(corner).addScaled(n, START_GAP);
        if (t.trace(s.pos, s.pos, mins, maxs).startSolid) return;
        V3 along = V3.UP.cross(n).normalized();
        if (r.nextBoolean()) along = along.mul(-1);
        V3 down = new V3(0, -1, 0).sub(n.mul(-n.y)).normalized();
        double speed = MIN_SPEED + r.nextDouble() * (MAX_SPEED - MIN_SPEED);
        s.vel = along.mul(speed).addScaled(down, speed * r.nextDouble() * 0.3);
        s.lastPlane = n;
        int style = r.nextInt(3); // 0: hands off, 1: hold into the ramp while drifting off it, 2: always hold into it
        RampbugDetector det = new RampbugDetector(c, t.scale());
        tally.runs++;
        int off = 0;
        V3 ramp = n;
        for (int i = 0; i < MAX_STEPS && off < OFF_RAMP_STEPS; i++) {
            double yaw = Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90;
            double side = 0;
            if (style > 0 && ramp != null) {
                double rad = Math.toRadians(yaw);
                V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                V3 into = new V3(-ramp.x, 0, -ramp.z);
                boolean drifting = s.vel.x * ramp.x + s.vel.z * ramp.z > 0;
                if (style == 2 || drifting) side = right.dot(into) > 0 ? c.keySpeed : -c.keySpeed;
            }
            long fixes = s.rampbugFixes;
            det.begin(s);
            Movement.Probe probe = det;
            if (TRACE != null) {
                Movement.Probe print = TRACE;
                System.out.printf(Locale.ROOT, "tick %d pos %s vel %s (%.1f) side %.0f plane %s%n", i, s.pos, s.vel, s.vel.length(), side, s.lastPlane);
                probe = new Movement.Probe() {
                    @Override public void contact(Tracer.Result tr, V3 b, V3 a, boolean g) { det.contact(tr, b, a, g); print.contact(tr, b, a, g); }
                    @Override public void unbugged(double n) { det.unbugged(n); print.unbugged(n); }
                    @Override public void stopped(Movement.Stop why) { det.stopped(why); print.stopped(why); }
                    @Override public void unstuck(V3 f, V3 to) { det.unstuck(f, to); print.unstuck(f, to); }
                };
            }
            Movement.step(s, new MoveInput(0, side, yaw, 0, false, false), c, t, probe);
            tally.steps++;
            tally.nudges += s.rampbugFixes - fixes;
            RampbugDetector.Event e = det.end(s, i, false);
            if (e != null) tally.add(e, String.format(Locale.ROOT, "%s seed %d", w.name(), runSeed));
            boolean riding = !s.onGround && s.lastPlane != null && RampbugDetector.surfSteep(s.lastPlane);
            if (riding) {
                tally.surfSteps++;
                ramp = s.lastPlane;
                off = 0;
            } else {
                off++;
            }
            if (s.onGround || s.vel.length() < 50) break;
        }
    }

    /** A uniformly random point on a convex polygon. */
    static V3 pointOn(List<V3> pts, Random r) {
        double total = area(pts), pick = r.nextDouble() * total, acc = 0;
        V3 a = pts.get(0);
        for (int i = 1; i + 1 < pts.size(); i++) {
            V3 b = pts.get(i), cc = pts.get(i + 1);
            double ar = b.sub(a).cross(cc.sub(a)).length() / 2;
            acc += ar;
            if (acc >= pick || i + 2 == pts.size()) {
                double u = r.nextDouble(), v = r.nextDouble();
                if (u + v > 1) { u = 1 - u; v = 1 - v; }
                return a.add(b.sub(a).mul(u)).add(cc.sub(a).mul(v));
            }
        }
        return a;
    }

    static double area(List<V3> pts) {
        double a = 0;
        for (int i = 1; i + 1 < pts.size(); i++) a += pts.get(i).sub(pts.get(0)).cross(pts.get(i + 1).sub(pts.get(0))).length() / 2;
        return a;
    }

    // ---- The worlds ----

    /** Straight ramps at random yaws, cut into pieces of random lengths, a hair of misalignment between some. */
    static List<World> seamWorlds(long seed, int count) {
        Random r = new Random(seed);
        List<World> out = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            List<Brush> brushes = new ArrayList<>();
            double yaw = r.nextDouble() * Math.PI * 2;
            V3 dir = new V3(Math.cos(yaw), 0, Math.sin(yaw));
            double width = 6 + r.nextDouble() * 8, height = 4 + r.nextDouble() * 4;
            double x = 0;
            V3 base = new V3(r.nextDouble() * 100, 20 + r.nextDouble() * 20, r.nextDouble() * 100);
            double jitter = k % 3 == 0 ? 0 : (k % 3 == 1 ? 1e-4 : 0.02); // blocks: none, float-level, visible
            while (x < 160) {
                double len = 0.5 + r.nextDouble() * 12;
                V3 a = base.add(dir.mul(x)), b = base.add(dir.mul(x + len));
                V3 off = new V3((r.nextDouble() - 0.5) * jitter, (r.nextDouble() - 0.5) * jitter, (r.nextDouble() - 0.5) * jitter);
                Brush piece = prism(a.add(off), b.add(off), dir, width, height);
                if (piece != null) brushes.add(piece);
                x += len;
            }
            out.add(world(String.format(Locale.ROOT, "seams#%d(yaw %.0f, jitter %s)", k, Math.toDegrees(yaw), jitter), brushes));
        }
        return out;
    }

    static Brush prism(V3 a, V3 b, V3 dir, double width, double height) {
        return RampSeamTest.prism(a, b, dir, width, height);
    }

    /** Random builder courses: chains of LINE, ARC and SPLINE nodes with corner and smooth joints, caps, branches. */
    static List<World> builderWorlds(long seed, int count) {
        Random r = new Random(seed);
        List<World> out = new ArrayList<>();
        Node.Kind[] kinds = Node.Kind.values();
        for (int k = 0; k < count; k++) {
            Graph g = new Graph();
            int nodes = 3 + r.nextInt(6);
            double heading = r.nextDouble() * Math.PI * 2, y = 40;
            V3 at = new V3(0, y, 0);
            Node.Kind kind = kinds[r.nextInt(kinds.length)];
            double width = 6 + r.nextDouble() * 8, height = 4 + r.nextDouble() * 4;
            boolean smooth = r.nextBoolean();
            for (int i = 0; i < nodes; i++) {
                Node.Joint joint = (smooth ? Node.Joint.SMOOTH : Node.Joint.CORNER)
                    .withTension(r.nextDouble() * 1.4 - 0.7)
                    .withCap(r.nextBoolean() ? Node.Joint.Cap.POINTED : Node.Joint.Cap.FLAT);
                Node node = Node.at(i + 1, at, r.nextInt(4) == 0 ? kinds[r.nextInt(kinds.length)] : kind)
                    .withSize(width, height).withJoint(joint);
                if (r.nextInt(4) == 0) node = node.withBank((r.nextDouble() - 0.5) * 30);
                g.put(node);
                if (i > 0) g.link(i, i + 1);
                heading += (r.nextDouble() - 0.5) * Math.toRadians(70);
                double step = 12 + r.nextDouble() * 30;
                at = at.add(new V3(Math.cos(heading) * step, (r.nextDouble() - 0.6) * 6, Math.sin(heading) * step));
            }
            if (nodes > 3 && r.nextInt(3) == 0) {
                // A branch off a middle node.
                int from = 2 + r.nextInt(nodes - 2);
                Node mid = g.node(from);
                double h = heading + (r.nextBoolean() ? 1 : -1) * Math.toRadians(30 + r.nextDouble() * 40);
                g.put(Node.at(nodes + 1, mid.at().add(new V3(Math.cos(h) * 25, -3, Math.sin(h) * 25)), kind).withSize(width, height));
                g.link(from, nodes + 1);
            }
            List<Brush> brushes = new ArrayList<>();
            for (List<Brush> ramp : g.generate().values()) brushes.addAll(ramp);
            out.add(world(String.format(Locale.ROOT, "builder#%d(%s, %d nodes, %s)", k, kind, nodes, smooth ? "smooth" : "corner"), brushes));
        }
        return out;
    }

    static World mapWorld(Path bsp) throws IOException {
        BspReader.BspMap map = BspReader.read(Files.readAllBytes(bsp));
        V3 anchor = BspImport.originAnchor(map, S);
        return world(bsp.getFileName().toString().replace(".bsp", ""), BspImport.convert(map, S, anchor, BspImport.Filter.ALL, 1).brushes());
    }

    /**
     * Replays one run tick by tick: {@code -Drampfuzz.replay="<world name prefix>|<seed>"}, the world and seed an
     * event names (worlds are rebuilt from the default seed). Prints every step's state and contacts.
     */
    @Test
    void replayOneRun() throws IOException {
        String spec = System.getProperty("rampfuzz.replay");
        assumeTrue(spec != null, "set -Drampfuzz.replay=\"<world>|<seed>\" to replay a run");
        String[] parts = spec.split("\\|");
        List<World> worlds = new ArrayList<>(seamWorlds(SEED, 24));
        worlds.addAll(builderWorlds(SEED, 40));
        // Pipes (PipeRampbugTest): "pipe#2(" names one.
        if (parts[0].startsWith("pipe#")) worlds.addAll(PipeRampbugTest.pipeWorlds(SEED, PipeRampbugTest.WORLDS));
        // Drawn sections (DrawnRampbugTest): "drawn#3(" names one.
        if (parts[0].startsWith("drawn#")) worlds.addAll(DrawnRampbugTest.drawnWorlds(DrawnRampbugTest.SEED_FOR_REPLAY, DrawnRampbugTest.WORLDS));
        if (parts[0].startsWith("surf_")) {
            for (String m : List.of("surf_beginner.bsp", "surf_kitsune.bsp", "surf_utopia_v3.bsp", "momentum/surf_utopia.bsp")) {
                Path p = mapsDir().resolve(m);
                if (Files.exists(p) && p.getFileName().toString().replace(".bsp", "").equals(parts[0])) worlds.add(mapWorld(p));
            }
        }
        World w = worlds.stream().filter(x -> x.name().startsWith(parts[0])).findFirst().orElseThrow();
        MoveConfig c = config();
        Tracer t = new Tracer(w.set(), Tracer.NO_BLOCKS, S);
        java.util.Set<Long> shown = new java.util.HashSet<>();
        Movement.Probe printer = new Movement.Probe() {
            @Override public void contact(Tracer.Result tr, V3 before, V3 after, boolean grounded) {
                System.out.printf(Locale.ROOT, "     hit f=%.4f n=%s brush=%s bevel=%s  %.1f -> %.1f%n", tr.fraction, tr.normal,
                    tr.brush == null ? "-" : tr.brush.id, tr.bevel, before.length(), after.length());
                if (tr.brush != null && shown.add(tr.brush.id)) {
                    for (Brush.Face f : tr.brush.faces()) System.out.println("        face n=" + f.normal() + " pts=" + f.points());
                }
            }
            @Override public void unbugged(double nudge) { System.out.println("     seam nudge " + nudge); }
            @Override public void stopped(Movement.Stop why) { System.out.println("     stop " + why); }
            @Override public void unstuck(V3 from, V3 to) { System.out.println("     unstuck " + from + " -> " + to); }
        };
        Tally tally = new Tally();
        TRACE = printer;
        try {
            surf(w, c, t, Long.parseLong(parts[1]), tally);
        } finally {
            TRACE = null;
        }
        System.out.println(tally.report(w.name()));
    }

    /** Set by replayOneRun: a probe that prints each step too. */
    private static Movement.Probe TRACE;

    /**
     * The surf settings; {@code -Drampfuzz.css=true} turns on "CS:S rampbugs" to measure CS:S's own behaviour (the
     * tests then fail, printing CS:S's counts: the "before" numbers in docs/physics.md section 15).
     */
    private static MoveConfig config() {
        MoveConfig c = MoveConfig.surf();
        c.cssRampbugs = Boolean.getBoolean("rampfuzz.css");
        return c;
    }

    // ---- The tests ----

    private static Tally sum(List<World> worlds, MoveConfig c, int runsEach, StringBuilder report) {
        Tally all = new Tally();
        long seed = SEED;
        for (World w : worlds) {
            Tally t = fuzz(w, c, runsEach, seed++);
            merge(all, t);
            if (t.bugs() > 0) report.append(t.report(w.name()));
        }
        return all;
    }

    private static void merge(Tally into, Tally t) {
        into.runs += t.runs;
        into.steps += t.steps;
        into.surfSteps += t.surfSteps;
        into.nudges += t.nudges;
        for (var en : t.counts.entrySet()) {
            into.counts.merge(en.getKey(), en.getValue(), Integer::sum);
            List<String> ex = into.examples.computeIfAbsent(en.getKey(), k -> new ArrayList<>());
            for (String s : t.examples.get(en.getKey())) if (ex.size() < EXAMPLES) ex.add(s);
        }
    }

    private static void check(String name, Tally total, StringBuilder perWorld) {
        System.out.println(total.report(name));
        assertEquals(0, total.bugs(), total.report(name) + perWorld);
    }

    @Test
    void piecesOfStraightRampsAtAnyAngleNeverCatchTheSurfer() {
        StringBuilder sb = new StringBuilder();
        Tally t = sum(seamWorlds(SEED, 24), config(), Math.max(1, RUNS / 8), sb);
        check("seams", t, sb);
    }

    @Test
    void cssRampbugsStillCatchOnPerfectlyAlignedSeams() {
        // The parity setting must keep CS:S's own rampbug: pieces of straight ramps at any angle, lined up exactly
        // (no jitter), still catch the surfer with "CS:S rampbugs" on, and never with it off (docs/physics.md 15).
        List<World> aligned = new ArrayList<>();
        List<World> all = seamWorlds(SEED, 24);
        for (int k = 0; k < all.size(); k += 3) aligned.add(all.get(k));
        MoveConfig css = MoveConfig.surf();
        css.cssRampbugs = true;
        Tally caught = sum(aligned, css, Math.max(1, RUNS / 8), new StringBuilder());
        Tally fixed = sum(aligned, MoveConfig.surf(), Math.max(1, RUNS / 8), new StringBuilder());
        System.out.println(caught.report("aligned seams, CS:S rampbugs on"));
        assertTrue(caught.bugs() > 0, "CS:S's seam catch is gone from the parity setting:\n" + caught.report("css"));
        assertEquals(0, fixed.bugs(), fixed.report("fixed"));
    }

    @Test
    void builderCoursesNeverCatchTheSurfer() {
        StringBuilder sb = new StringBuilder();
        Tally t = sum(builderWorlds(SEED, 40), config(), Math.max(1, RUNS / 8), sb);
        check("builder", t, sb);
    }

    @Test
    void importedRampsNeverCatchTheSurfer() throws IOException {
        Path dir = mapsDir();
        List<Path> maps = new ArrayList<>();
        for (String m : List.of("surf_beginner.bsp", "surf_kitsune.bsp", "surf_utopia_v3.bsp", "momentum/surf_utopia.bsp")) {
            if (Files.exists(dir.resolve(m))) maps.add(dir.resolve(m));
        }
        assumeTrue(!maps.isEmpty(), "needs the gitignored maps/ (surf_beginner, kitsune, utopia_v3, momentum/surf_utopia)");
        List<World> worlds = new ArrayList<>();
        for (Path p : maps) worlds.add(mapWorld(p));
        StringBuilder sb = new StringBuilder();
        Tally t = sum(worlds, config(), RUNS, sb);
        check("maps", t, sb);
    }
}
