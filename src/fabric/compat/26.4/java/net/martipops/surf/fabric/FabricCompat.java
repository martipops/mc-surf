package net.martipops.surf.fabric;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.martipops.surf.SurfMod;
import net.martipops.surf.client.GhostRenderer;
import net.martipops.surf.client.SurfClient;
import net.martipops.surf.server.GhostEntity;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

/**
 * The Fabric calls that differ between game versions (src/fabric/java isn't run through Stonecutter): this one is
 * for 26.4; build.fabric.gradle.kts picks the folder for the node's version.
 */
final class FabricCompat {
    private FabricCompat() {}

    /** The HUD layer and the ghost's renderer. */
    static void registerRendering() {
        HudElementRegistry.addLast(SurfClient.HUD, g -> SurfClient.hud(g));
        // Entity renderers are a client registry since 26.4, under the entity type's id (Fabric API dropped its own).
        EntityRendererProvider<GhostEntity> ghost = GhostRenderer::new;
        Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, BuiltInRegistries.ENTITY_TYPE.getKey(SurfMod.GHOST.get()), ghost);
    }
}
