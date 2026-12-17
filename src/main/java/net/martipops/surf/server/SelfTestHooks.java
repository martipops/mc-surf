package net.martipops.surf.server;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * Faults the self-test sets on purpose (a placement refused for room, or failing at a step), and only there: the
 * hooks exist only when the game runs as a self-test (Platform.SELFTEST_RUN: the self-test client, whose integrated
 * server shares the JVM, or the dev server scripts/play.sh starts for one), so a normal server never registers them,
 * whoever asks. A fault is the asking player's, in that dimension, for their next placement only, and none outlives the
 * server.
 */
public final class SelfTestHooks {
    public static final boolean ENABLED = net.martipops.surf.Platform.SELFTEST_RUN;

    private record Armed(ResourceKey<Level> dim, ServerSurf.Fault fault) {}

    private static final Map<UUID, Armed> faults = new HashMap<>();

    private SelfTestHooks() {}

    /** The player's next placement in their dimension fails so. */
    static void arm(ServerPlayer p, ServerSurf.Fault fault) {
        if (!ENABLED) return;
        faults.put(p.getUUID(), new Armed(p.level().dimension(), fault));
    }

    /** The fault armed for this player's placement here (taken: it's for one), else NONE; NONE for no player. */
    static ServerSurf.Fault take(ServerPlayer by, ResourceKey<Level> dim) {
        if (!ENABLED || by == null) return ServerSurf.Fault.NONE;
        Armed a = faults.remove(by.getUUID());
        return a != null && a.dim().equals(dim) ? a.fault() : ServerSurf.Fault.NONE;
    }

    /** A server starting or stopping: no fault carries over. */
    static void clear() {
        faults.clear();
    }
}
