package net.martipops.surf.api;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.martipops.surf.SurfMode;
import net.martipops.surf.client.ClientConfig;
import net.martipops.surf.client.ClientPhysics;
import net.martipops.surf.client.SurfClient;
import net.martipops.surf.core.RunTimer;

/**
 * mc-surf's client API for other mods (docs/api.md): the local player's surf state and run events, for HUDs and
 * the like. Client side only; call from the render thread. Source-compatible within a major version.
 */
public final class SurfClientApi {
    /** A run event: started, a checkpoint (index, its number), or finished; seconds: the run time so far. */
    public record RunEvent(Type type, int index, double seconds) {
        public enum Type { STARTED, CHECKPOINT, FINISHED }
    }

    private static final List<Consumer<RunEvent>> RUN = new CopyOnWriteArrayList<>();

    private SurfClientApi() {}

    /** Calls this on each run start, checkpoint and finish of the local player. */
    public static void onRun(Consumer<RunEvent> listener) {
        RUN.add(listener);
    }

    /** For mc-surf itself: tells the listeners. A listener that throws is logged and skipped. */
    public static void fireRun(RunTimer.Event e) {
        if (RUN.isEmpty()) return;
        RunEvent r = new RunEvent(RunEvent.Type.valueOf(e.type().name()), e.index(), e.ticks() / tickRate());
        for (Consumer<RunEvent> l : RUN) {
            try {
                l.accept(r);
            } catch (RuntimeException ex) {
                net.martipops.surf.SurfMod.LOG.error("A surf run listener failed", ex);
            }
        }
    }

    private static double tickRate() {
        return ClientConfig.effectivePhysics().tickRate();
    }

    /** The movement mode: vanilla, surf or bhop. */
    public static SurfMode mode() {
        return SurfClient.mode();
    }

    /** Horizontal speed, in Source units per second (what the HUD shows). */
    public static double speed() {
        return ClientPhysics.speed();
    }

    /** The player is sliding on a ramp. */
    public static boolean onRamp() {
        return ClientPhysics.surfingRamp();
    }

    /** The run timer's state: idle, in the start zone, running or finished. */
    public static RunTimer.State runState() {
        return ClientPhysics.timerState();
    }

    /** The run time so far (or the finished time), seconds. */
    public static double runSeconds() {
        return ClientPhysics.timerTicks() / tickRate();
    }
}
