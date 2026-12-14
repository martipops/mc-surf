package net.martipops.surf.server;

import net.martipops.surf.SurfMod;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The perf pass's big built course (/surf selftest perfcourse <n>, scripts/play.sh perf): n generator points in one
 * winding, falling chain ahead of the player, Line, Arc and Spline in turn, as a long player-built course would be.
 * The server logs how long building it took.
 */
public final class PerfCourse {
    /** Blocks between points along the course, and how far it starts ahead of and above the player. */
    public static final double STEP = 12, AHEAD = 24, ABOVE = 40;
    /** The weave across (blocks) and how fast it swings (radians per point), and the drop per point. */
    static final double WEAVE = 30, SWING = 0.25, DROP = 0.4;

    private PerfCourse() {}

    /** Where point i goes for a course starting at (x, y, z) running along +X. */
    static V3 point(double x, double y, double z, int i) {
        return new V3(x + AHEAD + i * STEP, y + ABOVE - i * DROP, z + WEAVE * Math.sin(i * SWING));
    }

    static int build(ServerPlayer p, int n) {
        ServerLevel level = p.level();
        Graph g = Generators.graph(level.dimension());
        Node.Kind[] kinds = Node.Kind.values();
        double x = Math.floor(p.getX()), y = Math.floor(p.getY()), z = Math.floor(p.getZ());
        long started = System.nanoTime();
        long prev = -1;
        for (int i = 0; i < n; i++) {
            long id = g.newId();
            Generators.put(level, Node.at(id, point(x, y, z, i), kinds[i % kinds.length]));
            if (prev >= 0) Generators.link(level, prev, id);
            prev = id;
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        SurfMod.LOG.info("PERF course: {} points built in {} ms", n, ms);
        return n;
    }
}
