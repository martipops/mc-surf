package net.martipops.surf;

import java.nio.file.Path;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The little the shared game code needs from the mod loader. Each loader's entry point (src/neoforge/java,
 * src/fabric/java) installs its own before anything runs; everything else in src/main is plain Minecraft.
 */
public abstract class Platform {
    private static Platform current;

    public static Platform get() {
        if (current == null) throw new IllegalStateException("no mod loader platform installed");
        return current;
    }

    public static void install(Platform p) {
        current = p;
    }

    /** Client to server (call on a client only). */
    public abstract void sendToServer(CustomPacketPayload payload);

    public abstract void sendToPlayer(ServerPlayer p, CustomPacketPayload payload);

    /** To everyone in the level's dimension. */
    public void sendToLevel(ServerLevel level, CustomPacketPayload payload) {
        for (ServerPlayer p : level.players()) {
            net.martipops.surf.net.NetStats.sent(payload, true);
            sendToPlayer(p, payload);
        }
    }

    /** The loader's config folder. */
    public abstract Path configDir();

    // Shorthands.

    public static void toServer(CustomPacketPayload payload) {
        net.martipops.surf.net.NetStats.sent(payload, false);
        get().sendToServer(payload);
    }

    public static void toPlayer(ServerPlayer p, CustomPacketPayload payload) {
        net.martipops.surf.net.NetStats.sent(payload, true);
        get().sendToPlayer(p, payload);
    }

    public static void toLevel(ServerLevel level, CustomPacketPayload payload) {
        get().sendToLevel(level, payload);
    }
}
