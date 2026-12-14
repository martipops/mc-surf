package net.martipops.surf.fabric.mixin;

import net.martipops.surf.client.SurfClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fabric only: SurfClient.frame() at the start of each frame, before the frame's state (the camera among it) is
 * extracted, as NeoForge's RenderFrameEvent.Pre. The physics places the player, then the camera follows it.
 */
@Mixin(GameRenderer.class)
abstract class FrameMixin {
    @Inject(method = "extract", at = @At("HEAD"))
    private void mcsurf$frame(DeltaTracker deltaTracker, boolean advanceGameTime, CallbackInfo ci) {
        SurfClient.frame();
    }
}
