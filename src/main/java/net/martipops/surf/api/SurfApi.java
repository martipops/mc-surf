package net.martipops.surf.api;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.Zone;
import net.martipops.surf.server.RunHooks;
import net.martipops.surf.server.ServerSurf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * mc-surf's server API for other mods (docs/api.md). Everything here stays source-compatible within a major
 * version; the rest of the mod's classes may change. Call from the server thread.
 *
 * <p>Movement is the client's: the server learns of a run when it finishes. Run start, splits, speed and "on a
 * ramp" are client events and state, in {@link SurfClientApi}.
 */
public final class SurfApi {
    /**
     * A finish the server accepted. seconds: the run time. style: the style's id ("normal", "sideways", ...).
     * course: the map or built course it counts on, or "" when there's no board here (then rank is 0 and neither
     * best flag is set). rank: 1 = the record, on the board it went to. track: 0 the main course, N bonus N.
     */
    public record Finish(ServerPlayer player, double seconds, String style, String course, int rank, boolean personalBest,
                         boolean record, int track) {}

    private static final List<Consumer<Finish>> FINISH = new CopyOnWriteArrayList<>();

    private SurfApi() {}

    /** Calls this on every accepted finish, after the time is saved and announced. */
    public static void onFinish(Consumer<Finish> listener) {
        FINISH.add(listener);
    }

    /** For mc-surf itself: tells the listeners. A listener that throws is logged and skipped. */
    public static void fireFinish(Finish f) {
        for (Consumer<Finish> l : FINISH) {
            try {
                l.accept(f);
            } catch (RuntimeException e) {
                net.martipops.surf.SurfMod.LOG.error("A surf finish listener failed", e);
            }
        }
    }

    /** The player's movement mode: vanilla, surf or bhop. */
    public static SurfMode mode(ServerPlayer p) {
        return ServerSurf.mode(p);
    }

    /** Sets the player's movement mode and tells their client. */
    public static void setMode(ServerPlayer p, SurfMode m) {
        ServerSurf.setMode(p, m, true);
    }

    /**
     * Adds surfable brushes (convex pieces, in blocks; build them with Brush.hull or Brush.box, or the ramp
     * generator in net.martipops.surf.core.gen) as one ramp, saved with the level and sent to players. Returns its
     * group, to remove it with {@link #removeRamp}.
     */
    public static int addRamp(ServerLevel level, Collection<Brush> pieces) {
        int group = ServerSurf.newGroup();
        ServerSurf.add(level, null, pieces, group);
        return group;
    }

    /** Removes a ramp added with {@link #addRamp}; how many pieces went. */
    public static int removeRamp(ServerLevel level, int group) {
        return ServerSurf.removeGroup(level, group);
    }

    /** The zones of the player's dimension (start, end, checkpoints, teleports), read-only. */
    public static List<Zone> zones(ServerLevel level) {
        return List.copyOf(ServerSurf.zones(level.dimension()));
    }

    /** Sends the player to a zone (index: the checkpoint number, else 0); false if there's none. Not the start: the run stops. */
    public static boolean toZone(ServerPlayer p, Zone.Kind kind, int index) {
        return RunHooks.toZone(p, kind, index);
    }

    /** Stops the player's run without a time; it starts again from the start zone. */
    public static void stopRun(ServerPlayer p) {
        RunHooks.stop(p);
    }

    /**
     * Adds a ramp shape of your own for the generator's nodes: a node set to it ({@code /surf gen set shape <id>})
     * follows your path to the next node instead of its kind's (line, arc, spline). id is "yourmodid:name". Register
     * it on the server when your mod starts (before levels load, so saved nodes find it); a level saved with a shape
     * whose mod is gone builds those links by their kind instead. See docs/api.md.
     */
    public static void registerNodeShape(String id, net.martipops.surf.core.gen.NodeShapes.Shape shape) {
        net.martipops.surf.core.gen.NodeShapes.register(id, shape);
    }
}
