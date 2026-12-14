package net.martipops.surf.fabric;

import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.martipops.surf.SurfMod;
import net.martipops.surf.client.GhostRenderer;
import net.martipops.surf.client.SurfClient;

/**
 * The Fabric calls that differ between game versions (src/fabric/java isn't run through Stonecutter): this one is
 * for 26.1.x; build.fabric.gradle.kts picks the folder for the node's version.
 */
final class FabricCompat {
    private FabricCompat() {}

    /** The HUD layer and the ghost's renderer. */
    static void registerRendering() {
        HudElementRegistry.addLast(SurfClient.HUD, (g, dt) -> SurfClient.hud(g));
        EntityRendererRegistry.register(SurfMod.GHOST.get(), GhostRenderer::new);
    }
}
