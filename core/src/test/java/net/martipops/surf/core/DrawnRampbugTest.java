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
import net.martipops.surf.core.gen.Section;
import org.junit.jupiter.api.Test;

/**
 * Drawn sections (graph format 5) through the rampbug fuzzer, as PipeRampbugTest does for the made pipes: the four
 * presets the editors offer (circle, box, drop, V) and random star-shaped sections, straight and along splines,
 * one section per pipe and sections that change from point to point. Seeded on the inside faces.
 */
class DrawnRampbugTest {
    private static final long SEED = 20261215L;
    /** The worlds' seed, for RampbugFuzzTest.replayOneRun. */
    static final long SEED_FOR_REPLAY = SEED;
    /** Worlds of each kind (RampbugFuzzTest.replayOneRun rebuilds them for a "drawn#..." name). */
    static final int WORLDS = 32;
    private static final int RUNS = Integer.getInteger("rampfuzz.runs", 400) / 4;
    /** Sizes as the pipe fuzzer keeps them (blocks). */
    private static final double MIN_SIZE = 8, MAX_SIZE = 16;
    /** A random section's corners: how many, how far out (fractions of the size), the least angle between two. */
    private static final int MIN_CORNERS = 3, MAX_CORNERS = 10;
    private static final double MIN_RADIUS = 0.2, MIN_GAP = 0.25;
    /** An open random section's opening (radians, centred on straight up): this much plus up to as much again. */
    private static final double OPENING = Math.toRadians(40);
    /** A closed section is turned between these either way (degrees); an open one stays upright, its outside down. */
    private static final double MIN_BANK = 20, MAX_BANK = 60;

    /** The presets of both editors (surf-editor section_edit.rs). */
    static final List<Section> PRESETS = List.of(
        Section.circle(Section.DEFAULT_CORNERS),
        corners(true, -0.5, -0.5, 0.5, -0.5, 0.5, 0.5, -0.5, 0.5),
        corners(false, -0.25, 0.5, -0.5, 0, 0, -0.5, 0.5, 0, 0.25, 0.5),
        corners(false, -0.5, 0.5, 0, -0.5, 0.5, 0.5));
    static final String[] PRESET_NAMES = {"circle", "box", "drop", "V"};

    static Section corners(boolean closed, double... xy) {
        List<Section.Corner> pts = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) pts.add(new Section.Corner(xy[i], xy[i + 1]));
        return new Section(pts, closed);
    }

    /**
     * A random star-shaped section: corners at sorted angles round the centre (at least MIN_GAP apart), each at its own
     * distance, kept within the square. An open one leaves its opening at the top.
     */
    static Section randomSection(Random r, boolean closed) {
        // A few corners can leave more than half a turn between two of them (not star-shaped): draw again.
        for (int tries = 0; tries < MAX_TRIES; tries++) {
            try {
                return tryRandomSection(r, closed);
            } catch (IllegalArgumentException notASection) {
                // Again.
            }
        }
        return Section.circle(Section.DEFAULT_CORNERS);
    }

    private static final int MAX_TRIES = 100;

    private static Section tryRandomSection(Random r, boolean closed) {
        int n = MIN_CORNERS + r.nextInt(MAX_CORNERS - MIN_CORNERS + 1);
        double from = closed ? 0 : Math.PI + (OPENING + r.nextDouble() * OPENING) / 2;
        double to = closed ? 2 * Math.PI : 3 * Math.PI - (from - Math.PI);
        double free = (to - from) - (closed ? n : n - 1) * MIN_GAP;
        if (free <= 0) return Section.circle(Section.DEFAULT_CORNERS);
        double[] cuts = new double[n];
        for (int i = 0; i < n; i++) cuts[i] = r.nextDouble() * free;
        java.util.Arrays.sort(cuts);
        List<Section.Corner> pts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double a = from + cuts[i] + i * MIN_GAP;
            // Within the circle of radius REACH, so always within the square and at its own angle.
            double reach = MIN_RADIUS + r.nextDouble() * (Section.REACH - MIN_RADIUS);
            pts.add(new Section.Corner(reach * Math.sin(a), -reach * Math.cos(a)));
        }
        return new Section(pts, closed);
    }

    /** Presets and random sections on straight and spline pipes, then pipes whose section changes at every point. */
    static List<RampbugFuzzTest.World> drawnWorlds(long seed, int count) {
        Random r = new Random(seed);
        List<RampbugFuzzTest.World> out = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            boolean preset = k < 2 * PRESETS.size();
            Section s = preset ? PRESETS.get(k % PRESETS.size()) : randomSection(r, r.nextBoolean());
            String what = preset ? PRESET_NAMES[k % PRESETS.size()] : (s.closed() ? "closed " : "open ") + s.points().size() + "-corner";
            boolean curved = preset ? k >= PRESETS.size() : r.nextBoolean();
            out.add(world(r, String.format(Locale.ROOT, "drawn#%d(%s", k, what), List.of(s), curved, 0.75 + r.nextDouble() * 1.25));
        }
        for (int j = 0; j < count / 2; j++) {
            boolean closed = r.nextBoolean();
            List<Section> along = new ArrayList<>();
            int nodes = 3 + r.nextInt(3);
            for (int i = 0; i < nodes; i++) along.add(r.nextInt(3) == 0 ? PRESETS.get(closed ? r.nextInt(2) : 2 + r.nextInt(2)) : randomSection(r, closed));
            out.add(world(r, String.format(Locale.ROOT, "drawn#%d(changing %s", count + j, closed ? "closed" : "open"), along, true, 0.5 + 1.5 * r.nextDouble()));
        }
        return out;
    }

    /** One pipe: a node per section (a single section is used on two nodes), its inside faces seeded. */
    private static RampbugFuzzTest.World world(Random r, String name, List<Section> sections, boolean curved, double wall) {
        int nodes = sections.size() == 1 ? (curved ? 3 + r.nextInt(3) : 2) : sections.size();
        double w = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE), h = MIN_SIZE + r.nextDouble() * (MAX_SIZE - MIN_SIZE);
        boolean closed = sections.get(0).closed();
        Graph g = new Graph();
        double heading = r.nextDouble() * Math.PI * 2;
        V3 at = new V3(0, 60, 0);
        StringBuilder banks = new StringBuilder();
        for (int i = 0; i < nodes; i++) {
            Section s = sections.get(Math.min(i, sections.size() - 1));
            // Turned, so even a box has surf-steep walls inside.
            double bank = closed ? (r.nextBoolean() ? 1 : -1) * (MIN_BANK + r.nextDouble() * (MAX_BANK - MIN_BANK)) : 0;
            banks.append(i == 0 ? "" : "/").append(Math.round(bank));
            Profile p = Profile.RAMP.withWall(wall).withSection(s);
            g.put(Node.at(i + 1, at, curved ? Node.Kind.SPLINE : Node.Kind.LINE).withSize(w, h).withJoint(Node.Joint.SMOOTH).withProfile(p).withBank(bank));
            if (i > 0) g.link(i, i + 1);
            heading += curved ? (r.nextDouble() - 0.5) * Math.toRadians(60) : 0;
            double step = 25 + r.nextDouble() * 25;
            at = at.add(new V3(Math.cos(heading) * step, -(2 + r.nextDouble() * 6), Math.sin(heading) * step));
        }
        List<Brush> brushes = new ArrayList<>();
        for (List<Brush> part : g.generate().values()) brushes.addAll(part);
        String full = String.format(Locale.ROOT, "%s, %s, %.0fx%.0f, bank %s)", name, curved ? nodes + " spline nodes" : "straight", w, h, banks);
        // Open or closed, only faces that look across at the far wall: the pipe's inside. Its end caps look out at
        // nothing; on a sloped pipe they're stepped (each prism's cap tilts a little its own way), real lips that
        // aren't the drawn surface under test.
        return PipeRampbugTest.insideWorld(full, brushes, true, Math.max(w, h));
    }

    @Test
    void everyRandomSectionIsValidAndStarShaped() {
        Random r = new Random(SEED);
        for (int i = 0; i < 2000; i++) {
            Section s = randomSection(r, r.nextBoolean());
            assertTrue(s.points().size() >= MIN_CORNERS || s.equals(Section.circle(Section.DEFAULT_CORNERS)), s.toString());
        }
    }

    @Test
    void drawnSectionsNeverCatchTheSurfer() {
        MoveConfig c = MoveConfig.surf();
        RampbugFuzzTest.Tally all = new RampbugFuzzTest.Tally();
        StringBuilder perWorld = new StringBuilder();
        long seed = SEED;
        for (RampbugFuzzTest.World w : drawnWorlds(SEED, WORLDS)) {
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
        System.out.println(all.report("drawn sections"));
        assertTrue(all.surfSteps > all.runs * 5, "the surfers rode the sections: " + all.report("drawn sections"));
        assertEquals(0, all.bugs(), all.report("drawn sections") + perWorld);
    }
}
