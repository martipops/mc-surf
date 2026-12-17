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

    /** This mod's version, as its loader read it ("" if it couldn't say): what a saved map records it was made with. */
    public abstract String modVersion();

    /**
     * Puts state at pos for a player as a block they placed by hand (server thread), through the loader's own check
     * for that, so a claim or protection mod can refuse it as it would any block; whether it went in. On is the face
     * it's taken to be placed on (air placement: UP, as if on the block below).
     */
    /**
     * The self-test's stand-in for a claim mod (/surf selftest refuseplace on|off, game masters): while set, each
     * loader's own listener refuses every block a player places, as a claim would (SurfNeoForge, SurfFabric).
     */
    public static volatile boolean refusePlacesForSelfTest;

    /**
     * A self-test run (-Dmcsurf.selftest=true: the self-test clients, and dev servers scripts/play.sh starts for
     * them): only then do the test-only commands exist and the stand-in claim refuse anything.
     */
    public static final boolean SELFTEST_RUN = Boolean.getBoolean("mcsurf.selftest");

    /** Whether the self-test's stand-in claim refuses players' blocks now. */
    public static boolean refusingPlacesForSelfTest() {
        return SELFTEST_RUN && refusePlacesForSelfTest;
    }

    public boolean placeByPlayer(ServerPlayer p, net.minecraft.world.InteractionHand hand, ServerLevel level, net.minecraft.core.BlockPos pos,
                                 net.minecraft.world.level.block.state.BlockState state, net.minecraft.core.Direction on) {
        return level.setBlock(pos, state, net.minecraft.world.level.block.Block.UPDATE_ALL);
    }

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
