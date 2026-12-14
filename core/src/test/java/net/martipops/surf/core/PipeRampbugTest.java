package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.Profile;
import net.martipops.surf.core.replay.RunReplay;
import net.martipops.surf.core.replay.RunVerify;
import org.junit.jupiter.api.Test;

/**
 * Tubes, half-pipes and quarter-pipes (docs/shapes-plan.md) through the rampbug fuzzer (RampbugFuzzTest's worlds and
 * runs, seeded on their inside surf faces), and a check that doesn't trust the detector: a tube cut twice as fine
 * along its length is the same surface, so every step over it must come out the same (SplitRampTest's idea).
 */
class PipeRampbugTest {
    private static final double S = 1.0 / 40;
    private static final long SEED = 20261214L;
    /** How many pipe worlds (RampbugFuzzTest.replayOneRun rebuilds them for a "pipe#..." name). */
    static final int WORLDS = 32;
    private static final int RUNS = Integer.getInteger("rampfuzz.runs", 400) / 4;
    /** Inside panels are small triangles (about 1 x 1 block halves): seed on any with this much area (blocks^2). */
    private static final double MIN_SEED_AREA = 0.2;
    /** A tube's inside face looks across at its other wall within this many of its sizes; its outside sees the sky. */
    private static final double ACROSS = 3;
    /** Sizes kept where the rampbug finder needs them: panels at least about a block wide round the ring (blocks). */
    private static final double MIN_SIZE = 8, MAX_SIZE = 16;

    /**
     * The made profiles, as they were before drawn sections (index 0, the ramp, is skipped below): spelled out so a
     * new Profile.Type doesn't reshuffle these worlds. Drawn sections have their own: DrawnRampbugTest.
     */
    private static final Profile.Type[] TYPES = {Profile.Type.RAMP, Profile.Type.TUBE, Profile.Type.HALF_PIPE, Profile.Type.QUARTER_PIPE};

    static List<RampbugFuzzTest.World> pipeWorlds(long seed, int count) {
        Random r = new Random(seed);
        List<RampbugFuzzTest.World> out = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            Profile.Type type = TYPES[1 + k % (TYPES.length - 1)];
            Profile p = Profile.RAMP.withType(type).withWall(1 + r.nextDouble());
            if (type == Profile.Type.TUBE && r.nextBoolean()) p = p.withSlot(Profile.SLOT_STEP * (1 + r.nextInt(4)));
            boolean curved = r.nextBoolean();
            int nodes = curved ? 3 + r.nextInt(3) : 2;
            double w = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE), h = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE);
            // A tube may be turned (its slot to a side); an open pipe stays upright so its outside faces down.
            double bank = type == Profile.Type.TUBE && r.nextBoolean() ? (r.nextDouble() - 0.5) * 120 : 0;
            Node.Sides sides = type == Profile.Type.QUARTER_PIPE && r.nextBoolean() ? Node.Sides.LEFT : Node.Sides.BOTH;
            Graph g = new Graph();
            double heading = r.nextDouble() * Math.PI * 2;
            V3 at = new V3(0, 60, 0);
            for (int i = 0; i < nodes; i++) {
                g.put(Node.at(i + 1, at, curved ? Node.Kind.SPLINE : Node.Kind.LINE).withSize(w, h).withSides(sides)
                    .withJoint(Node.Joint.SMOOTH).withProfile(p).withBank(bank));
                if (i > 0) g.link(i, i + 1);
                heading += curved ? (r.nextDouble() - 0.5) * Math.toRadians(60) : 0;
                double step = 25 + r.nextDouble() * 25;
                at = at.add(new V3(Math.cos(heading) * step, -(2 + r.nextDouble() * 6), Math.sin(heading) * step));
            }
            List<Brush> brushes = new ArrayList<>();
            for (List<Brush> part : g.generate().values()) brushes.addAll(part);
            String name = String.format(Locale.ROOT, "pipe#%d(%s%s, %s, %.0fx%.0f, bank %.0f)", k, p.typeName(),
                p.slot() > 0 ? " slot " + (int) p.slot() : "", curved ? nodes + " spline nodes" : "straight", w, h, bank);
            out.add(insideWorld(name, brushes, type == Profile.Type.TUBE, Math.max(w, h)));
        }
        out.addAll(changingWorlds(seed, count, count / 2));
        return out;
    }

    /** Mixed into the seed for the changing worlds, so the worlds above stay as they were. */
    private static final long CHANGING_SALT = 0x5eed_c0de_17_4bL;

    /**
     * Pipes whose settings change along them (the shapes review): a tube's turn from node to node anywhere in a
     * full turn, or an open pipe's a little; each node's own panels and wall (each link takes its first node's);
     * spline or pitched corner joints. Numbered on from first, so names stay unique.
     */
    static List<RampbugFuzzTest.World> changingWorlds(long seed, int first, int count) {
        Random r = new Random(seed ^ CHANGING_SALT);
        List<RampbugFuzzTest.World> out = new ArrayList<>();
        for (int j = 0; j < count; j++) {
            Profile.Type type = TYPES[1 + j % (TYPES.length - 1)];
            boolean tube = type == Profile.Type.TUBE, corner = r.nextBoolean();
            int nodes = 3 + r.nextInt(3);
            double w = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE), h = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE);
            Graph g = new Graph();
            double heading = r.nextDouble() * Math.PI * 2;
            V3 at = new V3(0, 60, 0);
            StringBuilder banks = new StringBuilder();
            for (int i = 0; i < nodes; i++) {
                int panels = Profile.MIN_PANELS + PANEL_STEP * r.nextInt((Profile.MAX_PANELS - Profile.MIN_PANELS) / PANEL_STEP + 1);
                Profile p = Profile.RAMP.withType(type).withWall(0.5 + 1.5 * r.nextDouble()).withPanels(panels);
                double bank = tube ? (r.nextDouble() - 0.5) * 360 : (r.nextDouble() - 0.5) * 60;
                banks.append(i == 0 ? "" : "/").append(Math.round(bank));
                g.put(Node.at(i + 1, at, corner ? Node.Kind.LINE : Node.Kind.SPLINE).withSize(w, h)
                    .withJoint(corner ? Node.Joint.CORNER : Node.Joint.SMOOTH).withProfile(p).withBank(bank));
                if (i > 0) g.link(i, i + 1);
                heading += (r.nextDouble() - 0.5) * Math.toRadians(corner ? 20 : 60);
                double step = 25 + r.nextDouble() * 25;
                // Corner joints pitch: down a lot, then a little (the pipe's slope changes at each joint).
                double drop = corner && i % 2 == 1 ? 1 + r.nextDouble() * 2 : 4 + r.nextDouble() * 8;
                at = at.add(new V3(Math.cos(heading) * step, -drop, Math.sin(heading) * step));
            }
            List<Brush> brushes = new ArrayList<>();
            for (List<Brush> part : g.generate().values()) brushes.addAll(part);
            String name = String.format(Locale.ROOT, "pipe#%d(changing %s, %d %s nodes, %.0fx%.0f, bank %s)", first + j, Profile.RAMP.withType(type).typeName(),
                nodes, corner ? "corner" : "spline", w, h, banks);
            out.add(insideWorld(name, brushes, tube, Math.max(w, h)));
        }
        return out;
    }

    /** Panel counts the changing worlds pick from (the settings screen's step). */
    private static final int PANEL_STEP = 4;

    /** As RampbugFuzzTest.world, seeded on inside faces: surf-steep, and for a tube looking across at its far wall. */
    static RampbugFuzzTest.World insideWorld(String name, List<Brush> brushes, boolean tube, double size) {
        BrushSet set = new BrushSet();
        List<Brush> placed = new ArrayList<>();
        long id = 1;
        for (Brush b : brushes) {
            Brush pb = b.withId(id++, 1);
            set.add(pb);
            placed.add(pb);
        }
        List<Brush.Face> faces = new ArrayList<>();
        for (Brush b : placed) {
            for (Brush.Face f : b.faces()) {
                if (!RampbugDetector.surfSteep(f.normal()) || RampbugFuzzTest.area(f.points()) < MIN_SEED_AREA) continue;
                if (tube) {
                    V3 mid = V3.ZERO;
                    for (V3 v : f.points()) mid = mid.add(v);
                    mid = mid.mul(1.0 / f.points().size()).addScaled(f.normal(), 0.05);
                    if (set.raycastDistance(mid, f.normal(), ACROSS * size) < 0) continue;
                }
                faces.add(f);
            }
        }
        return new RampbugFuzzTest.World(name, set, faces);
    }

    private static RampbugFuzzTest.Tally fuzzAll(boolean css, StringBuilder perWorld) {
        MoveConfig c = MoveConfig.surf();
        c.cssRampbugs = css;
        RampbugFuzzTest.Tally all = new RampbugFuzzTest.Tally();
        long seed = SEED;
        for (RampbugFuzzTest.World w : pipeWorlds(SEED, WORLDS)) {
            assertTrue(!w.faces().isEmpty(), w.name() + " has inside faces to surf");
            RampbugFuzzTest.Tally t = RampbugFuzzTest.fuzz(w, c, RUNS, seed++);
            all.runs += t.runs;
            all.steps += t.steps;
            all.surfSteps += t.surfSteps;
            all.nudges += t.nudges;
            for (var en : t.counts.entrySet()) {
                all.counts.merge(en.getKey(), en.getValue(), Integer::sum);
                var ex = all.examples.computeIfAbsent(en.getKey(), x -> new ArrayList<>());
                for (String s : t.examples.get(en.getKey())) if (ex.size() < 3) ex.add(s);
            }
            if (t.bugs() > 0) perWorld.append(t.report(w.name()));
        }
        return all;
    }

    @Test
    void pipesNeverCatchTheSurfer() {
        StringBuilder sb = new StringBuilder();
        RampbugFuzzTest.Tally t = fuzzAll(false, sb);
        System.out.println(t.report("pipes"));
        assertTrue(t.surfSteps > t.runs * 5, "the surfers rode the pipes: " + t.report("pipes"));
        assertEquals(0, t.bugs(), t.report("pipes") + sb);
    }

    /** CS:S's counts on the same pipes (printed for the report; CS:S's own seams may catch, that's its behaviour). */
    @Test
    void pipesWithCssRampbugsForComparison() {
        RampbugFuzzTest.Tally t = fuzzAll(true, new StringBuilder());
        System.out.println(t.report("pipes, CS:S rampbugs on"));
    }

    // ---- what a recording carries (SplitRampTest.stepsDependOnlyOnWhatARecordingCarries, on pipes) ----

    private static final int RECORDED_RUNS = 24, RECORDED_TICKS = 120;

    /**
     * The server re-simulates a run from positions (RunVerify): a step must not depend on the plane touched in the
     * step before. In a tube the start-of-step probe is the likeliest to meet another panel than the one ridden, so
     * every step is taken again with that plane wiped and must come out the same to the bit, and the server must
     * accept every run.
     */
    @Test
    void pipeStepsDependOnlyOnWhatARecordingCarries() {
        int runs = 0, nudged = 0, riding = 0;
        long seed = SEED + 1;
        for (RampbugFuzzTest.World w : pipeWorlds(SEED, WORLDS)) {
            Tracer t = new Tracer(w.set(), Tracer.NO_BLOCKS, S);
            Random rnd = new Random(seed++);
            for (int k = 0; k < RECORDED_RUNS; k++) {
                long runSeed = rnd.nextLong();
                Random run = new Random(runSeed);
                MoveConfig c = MoveConfig.surf();
                MoveState s = start(w, t, run);
                if (s == null) continue;
                boolean hold = run.nextBoolean();
                List<RunReplay.Frame> frames = new ArrayList<>();
                for (int i = 0; i < RECORDED_TICKS; i++) {
                    float look = (float) (Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90);
                    double key = 0;
                    if (hold && i > 0 && s.lastPlane != null) {
                        double rad = Math.toRadians(look);
                        V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                        key = right.dot(new V3(-s.lastPlane.x, 0, -s.lastPlane.z)) > 0 ? c.keySpeed : -c.keySpeed;
                    }
                    if (i > 0) {
                        MoveInput in = new MoveInput(0, key, look, 0, false, false);
                        MoveState blind = s.copy();
                        blind.lastPlane = null;
                        Tick.step(s, in, c, t, List.of(), S, null);
                        Tick.step(blind, in, c, t, List.of(), S, null);
                        String where = w.name() + " seed " + runSeed + " step " + i;
                        assertTrue(same(s.pos, blind.pos) && same(s.vel, blind.vel) && s.onGround == blind.onGround,
                            where + ": the plane touched before changed the step: " + s.pos + " v " + s.vel + " vs " + blind.pos + " v " + blind.vel);
                        if (s.lastPlane != null && RampbugDetector.surfSteep(s.lastPlane)) riding++;
                    }
                    V3 p = s.pos.mul(S);
                    int buttons = (key > 0 ? RunReplay.Frame.RIGHT : 0) | (key < 0 ? RunReplay.Frame.LEFT : 0) | (s.onGround ? RunReplay.Frame.ON_GROUND : 0);
                    frames.add(new RunReplay.Frame((float) p.x, (float) p.y, (float) p.z, look, 0, buttons));
                }
                nudged += s.rampbugFixes;
                runs++;
                var v = RunVerify.verify(frames, 2, frames.size() - 1, c, t, List.of(), S);
                assertTrue(v.ok(), w.name() + " seed " + runSeed + ": the server refuses the run (" + v.misses() + " misses, worst " + v.worst()
                    + " u at frame " + v.worstFrame() + ")");
            }
        }
        System.out.printf(Locale.ROOT, "pipes, recording check: %d runs, %d riding steps, %d seam nudges%n", runs, riding, nudged);
        // About a third of starts are clear (a hull set against a tube's inside often clips the next crease), as in
        // RampbugFuzzTest's runs.
        assertTrue(runs > WORLDS * RECORDED_RUNS / 4, "enough starts were clear: " + runs + " of " + WORLDS * RECORDED_RUNS);
        assertTrue(riding > runs * 20, "the surfers rode the pipes: " + riding + " riding steps in " + runs + " runs");
    }

    private static boolean same(V3 a, V3 b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }

    /** A start riding a random inside face as RampbugFuzzTest.surf makes it, or null if it starts in a wall. */
    private static MoveState start(RampbugFuzzTest.World w, Tracer t, Random r) {
        Brush.Face f = w.faces().get(r.nextInt(w.faces().size()));
        V3 n = f.normal();
        V3 corner = new V3(n.x >= 0 ? Movement.HULL_MINS.x : Movement.HULL_MAXS.x, n.y >= 0 ? Movement.HULL_MINS.y : Movement.HULL_MAXS.y,
            n.z >= 0 ? Movement.HULL_MINS.z : Movement.HULL_MAXS.z);
        MoveState s = new MoveState();
        s.pos = RampbugFuzzTest.pointOn(f.points(), r).mul(1 / S).sub(corner).addScaled(n, 0.1);
        if (t.trace(s.pos, s.pos, Movement.HULL_MINS, Movement.HULL_MAXS).startSolid) return null;
        V3 along = V3.UP.cross(n).normalized();
        if (r.nextBoolean()) along = along.mul(-1);
        V3 down = new V3(0, -1, 0).sub(n.mul(-n.y)).normalized();
        double speed = SPEED_FROM + r.nextDouble() * (SPEED_TO - SPEED_FROM);
        s.vel = along.mul(speed).addScaled(down, speed * r.nextDouble() * 0.3);
        s.lastPlane = n;
        return s;
    }

    // ---- speed kept ----

    /** Start speeds (u/s) for the speed and recording runs: under the speed cap even after the drop. */
    private static final double SPEED_FROM = 500, SPEED_TO = 2000;
    private static final int KEPT_RUNS = 300, KEPT_TICKS = 60;

    /**
     * Bug events don't show what creases cost: the detector calls a concave crease's loss KINK or FLOOR (real
     * geometry). Hands off (no keys, so no air acceleration) and riding a wall every tick, speed is only gravity and
     * what the creases take: a run keeps exit speed / sqrt(v0^2 + 2 g drop) of it. Printed per pipe type, straight
     * (ring creases only: a straight panel's diagonal is flat) and curved (its diagonals and section seams bend too),
     * with a straight plain ramp (no creases) as the baseline.
     */
    @Test
    void speedKeptRidingPipes() {
        java.util.Map<String, List<Double>> kept = new java.util.TreeMap<>();
        java.util.Map<String, String> worstRun = new java.util.HashMap<>();
        java.util.Map<String, Double> worstKept = new java.util.HashMap<>();
        long seed = SEED + 2;
        List<RampbugFuzzTest.World> worlds = new ArrayList<>(pipeWorlds(SEED, WORLDS));
        worlds.add(baselineRamp());
        String trace = System.getProperty("pipe.trace");
        for (RampbugFuzzTest.World w : worlds) {
            String kind = w.name().replaceAll("^[a-z]+#\\d+\\(([a-z-]+)[^,]*, ([a-z]+|\\d+ spline nodes).*$", "$1 $2").replaceAll("\\d+ spline nodes", "curved");
            Tracer t = new Tracer(w.set(), Tracer.NO_BLOCKS, S);
            Random rnd = new Random(seed++);
            MoveConfig c = MoveConfig.surf();
            for (int k = 0; k < KEPT_RUNS; k++) {
                long runSeed = rnd.nextLong();
                boolean print = trace != null && trace.equals(w.name().substring(0, w.name().indexOf('(')) + "|" + runSeed);
                MoveState s = start(w, t, new Random(runSeed));
                if (s == null) continue;
                double v0 = s.vel.length(), y0 = s.pos.y;
                int ridden = 0;
                for (int i = 0; i < KEPT_TICKS; i++) {
                    float look = (float) (Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90);
                    if (print) System.out.printf(Locale.ROOT, "tick %d pos %s vel %s (%.1f) plane %s%n", i, s.pos, s.vel, s.vel.length(), s.lastPlane);
                    Movement.step(s, new MoveInput(0, 0, look, 0, false, false), c, t);
                    if (s.onGround) break;
                    if (s.lastPlane != null && RampbugDetector.surfSteep(s.lastPlane)) ridden++;
                }
                double ideal = Math.sqrt(Math.max(0, v0 * v0 + 2 * c.gravity * (y0 - s.pos.y)));
                // Only runs that rode a wall every tick: a flight across the pipe and a landing on the far wall loses
                // speed into that wall (real, and not what a crease costs).
                if (s.onGround || ridden < KEPT_TICKS || ideal < 1 || ideal > c.maxVelocity) continue;
                double ratio = s.vel.length() / ideal;
                kept.computeIfAbsent(kind, x -> new ArrayList<>()).add(ratio);
                if (ratio < worstKept.getOrDefault(kind, Double.MAX_VALUE)) {
                    worstKept.put(kind, ratio);
                    worstRun.put(kind, w.name().substring(0, w.name().indexOf('(')) + "|" + runSeed);
                }
            }
        }
        StringBuilder sb = new StringBuilder("pipes, speed kept over " + KEPT_TICKS + " hands-off ticks (exit / sqrt(v0^2 + 2 g drop)):\n");
        kept.forEach((kind, l) -> {
            java.util.Collections.sort(l);
            sb.append(String.format(Locale.ROOT, "  %-26s %4d runs  median %.4f  5th percentile %.4f  worst %.4f (-Dpipe.trace=\"%s\")%n", kind,
                l.size(), l.get(l.size() / 2), l.get(l.size() / 20), l.get(0), worstRun.get(kind)));
        });
        System.out.print(sb);
        assertTrue(kept.size() > 3, "speed measured on the kinds of pipe: " + sb);
    }

    /** A straight plain ramp, the baseline: no creases, so it keeps all its speed (but for rounding). */
    private static RampbugFuzzTest.World baselineRamp() {
        Graph g = new Graph();
        g.put(Node.at(1, new V3(0, 60, 0), Node.Kind.LINE).withSize(12, 10));
        g.put(Node.at(2, new V3(80, 50, 0), Node.Kind.LINE).withSize(12, 10));
        g.link(1, 2);
        List<Brush> brushes = new ArrayList<>();
        for (List<Brush> part : g.generate().values()) brushes.addAll(part);
        return insideWorld("ramp#0(plain-ramp, straight)", brushes, false, 0);
    }

    // ---- the split check ----

    private static final int TUBES = 8, STARTS = 30, TICKS = 90, PIECES = 12;
    private static final double LENGTH = 60;
    /** How far one step may come out apart: rounding only (units, units per second). */
    private static final double SAME_POS = 1e-6, SAME_VEL = 1e-4;

    @Test
    void aTubeCutTwiceAsFineIsTheSameTubeAtAnySpeed() {
        String fixed = compare(false);
        assertTrue(fixed == null, "a step over the finer tube came out unlike the coarser one (" + fixed + ")");
        assertTrue(compare(true) != null, "with CS:S rampbugs the finer tube differs somewhere (the control)");
    }

    private static List<Brush> straightTube(Random rnd, V3 from, V3 to, Profile p, double w, double h, int pieces) {
        Graph g = new Graph();
        g.put(Node.at(1, from, Node.Kind.LINE).withSize(w, h).withProfile(p));
        g.put(Node.at(2, to, Node.Kind.LINE).withSize(w, h).withProfile(p));
        g.link(1, 2);
        g.setSegment(new Graph.Link(1, 2), new Graph.Segment(Node.Kind.LINE, 0, pieces));
        List<Brush> out = new ArrayList<>();
        for (List<Brush> part : g.generate().values()) out.addAll(part);
        return out;
    }

    /** Null if every step over the finer tube came out as over the coarser, else the worst step. */
    private static String compare(boolean css) {
        Random rnd = new Random(SEED);
        double worst = 0;
        String worstWhat = "none";
        int touching = 0, steps = 0;
        for (int k = 0; k < TUBES; k++) {
            double yaw = rnd.nextDouble() * Math.PI * 2;
            V3 dir = new V3(Math.cos(yaw), 0, Math.sin(yaw));
            V3 from = new V3(rnd.nextInt(200) - 100, 40 + rnd.nextInt(40), rnd.nextInt(200) - 100);
            V3 to = from.addScaled(dir, LENGTH).add(new V3(0, -rnd.nextDouble() * 6, 0));
            Profile p = Profile.RAMP.withType(k % 2 == 0 ? Profile.Type.TUBE : Profile.Type.HALF_PIPE).withWall(1);
            double w = MIN_SIZE + rnd.nextDouble() * 6, h = MIN_SIZE + rnd.nextDouble() * 6;
            RampbugFuzzTest.World coarse = insideWorld("coarse", straightTube(rnd, from, to, p, w, h, PIECES), p.type() == Profile.Type.TUBE,
                Math.max(w, h));
            RampbugFuzzTest.World fine = insideWorld("fine", straightTube(rnd, from, to, p, w, h, 2 * PIECES), false, 0);
            Tracer tc = new Tracer(coarse.set(), Tracer.NO_BLOCKS, S), tf = new Tracer(fine.set(), Tracer.NO_BLOCKS, S);
            for (int i = 0; i < STARTS; i++) {
                long seed = rnd.nextLong();
                Random run = new Random(seed);
                MoveConfig c = MoveConfig.surf();
                c.cssRampbugs = css;
                Brush.Face f = coarse.faces().get(run.nextInt(coarse.faces().size()));
                V3 n = f.normal();
                MoveState s = new MoveState();
                V3 corner = new V3(n.x >= 0 ? Movement.HULL_MINS.x : Movement.HULL_MAXS.x, n.y >= 0 ? Movement.HULL_MINS.y : Movement.HULL_MAXS.y,
                    n.z >= 0 ? Movement.HULL_MINS.z : Movement.HULL_MAXS.z);
                s.pos = RampbugFuzzTest.pointOn(f.points(), run).mul(1 / S).sub(corner).addScaled(n, 0.1);
                if (tc.trace(s.pos, s.pos, Movement.HULL_MINS, Movement.HULL_MAXS).startSolid) continue;
                double speed = 300 + run.nextDouble() * 2700;
                V3 along = dir.mul(run.nextBoolean() ? 1 : -1);
                s.vel = along.mul(speed).add(new V3(0, -run.nextDouble() * 200, 0));
                boolean hold = run.nextBoolean();
                for (int t = 0; t < TICKS; t++) {
                    double look = Math.toDegrees(Math.atan2(s.vel.z, s.vel.x)) - 90;
                    double rad = Math.toRadians(look);
                    V3 right = new V3(-Math.cos(rad), 0, -Math.sin(rad));
                    V3 plane = s.lastPlane == null ? n : s.lastPlane;
                    double key = hold ? (right.dot(new V3(-plane.x, 0, -plane.z)) > 0 ? c.keySpeed : -c.keySpeed) : 0;
                    MoveInput in = new MoveInput(0, key, look, 0, false, false);
                    MoveState other = s.copy();
                    Movement.step(s, in, c, tc);
                    Movement.step(other, in, c, tf);
                    steps++;
                    if (s.lastPlane != null) touching++;
                    double dp = s.pos.sub(other.pos).length(), dv = s.vel.sub(other.vel).length();
                    double off = Math.max(dp / SAME_POS, dv / SAME_VEL);
                    if (off > worst) {
                        worst = off;
                        worstWhat = String.format(Locale.ROOT, "%s %d seed %d tick %d: %.3g u, %.3g u/s apart; coarse %s v %s plane %s, fine %s v %s plane %s",
                            p.typeName(), k, seed, t, dp, dv, s.pos, s.vel, s.lastPlane, other.pos, other.vel, other.lastPlane);
                    }
                    if (s.onGround) break;
                }
            }
        }
        assertTrue(touching > steps / 4, "the surfers spent most steps on the pipe walls: " + touching + " of " + steps);
        return worst <= 1 ? null : worstWhat;
    }
}
