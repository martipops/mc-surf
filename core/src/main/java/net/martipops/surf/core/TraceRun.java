package net.martipops.surf.core;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;

/**
 * Runs an input script through the engine on a real map and writes the per-tick trace, in Source coordinates, to
 * compare against the same script played by a bot in CS:S (docs/physics.md section 19).
 *
 * <p>Script (CSV, '#' lines are comments): a line {@code start,x,y,z,vx,vy,vz} (Source units, z up), then one line
 * per tick {@code forwardmove,sidemove,yaw,pitch,buttons} with Source angles (yaw 0 = +x, counter-clockwise) and
 * buttons as Source's IN_JUMP (2) and IN_DUCK (4) bits. Output: {@code tick,x,y,z,vx,vy,vz,onground}, tick 0 being
 * the start, each later line the state after that tick's move.
 *
 * <p>Usage: {@code trace <map.bsp> <script.csv> <out.csv> [airaccelerate] [tickrate]}
 */
public final class TraceRun {
    /** Source's button bits. */
    static final int IN_JUMP = 1 << 1, IN_DUCK = 1 << 2;
    /** Blocks per unit inside the engine; any scale gives the same trace, this is the game's. */
    private static final double SCALE = 1.0 / 40;

    record Tick(double forward, double side, double yaw, double pitch, int buttons) {}

    record Script(V3 startPos, V3 startVel, List<Tick> ticks) {}

    private TraceRun() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("usage: trace <map.bsp> <script.csv> <out.csv> [airaccelerate] [tickrate]");
            System.exit(2);
        }
        BspReader.BspMap map = BspReader.read(Files.readAllBytes(Path.of(args[0])));
        Script script = parse(Files.readAllLines(Path.of(args[1])));
        MoveConfig cfg = MoveConfig.surf();
        if (args.length > 3) cfg.airAccelerate = Double.parseDouble(args[3]);
        if (args.length > 4) cfg.tickRate = Double.parseDouble(args[4]);
        cfg.autoBhop = false; // the script's own jump presses decide
        List<double[]> trace = run(map, script, cfg);
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(Path.of(args[2])))) {
            w.println("tick,x,y,z,vx,vy,vz,onground");
            for (int i = 0; i < trace.size(); i++) {
                double[] r = trace.get(i);
                w.printf(Locale.ROOT, "%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%d%n", i, r[0], r[1], r[2], r[3], r[4], r[5], (int) r[6]);
            }
        }
    }

    static Script parse(List<String> lines) {
        V3 pos = V3.ZERO, vel = V3.ZERO;
        List<Tick> ticks = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split(",");
            if (f[0].equals("start")) {
                pos = new V3(d(f[1]), d(f[2]), d(f[3]));
                vel = new V3(d(f[4]), d(f[5]), d(f[6]));
            } else {
                ticks.add(new Tick(d(f[0]), d(f[1]), d(f[2]), d(f[3]), Integer.parseInt(f[4].trim())));
            }
        }
        return new Script(pos, vel, ticks);
    }

    /** Rows of {x, y, z, vx, vy, vz, onground} in Source coordinates, the start first. */
    static List<double[]> run(BspReader.BspMap map, Script script, MoveConfig cfg) {
        V3 anchor = BspImport.originAnchor(map, SCALE);
        BrushSet set = new BrushSet();
        long id = 1;
        for (Brush b : BspImport.convert(map, SCALE, anchor, BspImport.Filter.ALL, 1).brushes()) set.add(b.withId(id++, 1));
        return run(set, script, cfg);
    }

    /** As above, on brushes already built (in blocks at SCALE, Source's origin at Minecraft's). */
    static List<double[]> run(BrushSet set, Script script, MoveConfig cfg) {
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, SCALE);
        MoveState s = new MoveState();
        s.pos = toEngine(script.startPos());
        s.vel = toEngine(script.startVel());
        List<double[]> out = new ArrayList<>();
        out.add(row(s)); // tick 0: the start as given (the reference logs it the same way)
        Movement.teleported(s, cfg, t);
        for (Tick k : script.ticks()) {
            // Source yaw a (counter-clockwise from +x) faces Minecraft yaw -90 - a; pitch has the same sign.
            MoveInput in = new MoveInput(k.forward(), k.side(), -90 - k.yaw(), k.pitch(),
                (k.buttons() & IN_JUMP) != 0, (k.buttons() & IN_DUCK) != 0);
            Movement.step(s, in, cfg, t);
            out.add(row(s));
        }
        return out;
    }

    /** Source (x, y, z up) to the engine's Minecraft axes (x, y up, z = -y). */
    static V3 toEngine(V3 src) {
        return BspImport.toMc(src.x, src.y, src.z);
    }

    private static double[] row(MoveState s) {
        // Back to Source: x = x, y = -z, z = y.
        return new double[] {s.pos.x, -s.pos.z, s.pos.y, s.vel.x, -s.vel.z, s.vel.y, s.onGround ? 1 : 0};
    }

    private static double d(String s) {
        return Double.parseDouble(s.trim());
    }
}
