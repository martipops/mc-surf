package net.martipops.surf.mixin;

import net.martipops.surf.client.ReplayView;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The replay viewer's loose camera: while it's open the camera sits where the viewer puts it (following the run or
 * flown freely), detached so the player's own body shows where they stand. The player never moves.
 */
@Mixin(Camera.class)
public abstract class ReplayCameraMixin {
    @Shadow
    private boolean detached;

    @Shadow
    protected abstract void setPosition(Vec3 pos);

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Inject(method = "alignWithEntity", at = @At("TAIL"))
    private void mcsurf$replayCamera(float partialTicks, CallbackInfo ci) {
        if (!ReplayView.active()) return;
        // Plays on and moves the camera here, once a frame just before the world is drawn, so the camera and the
        // drawn hull are at the same playhead (a hook earlier in the frame left the camera a frame behind).
        ReplayView.frame(net.minecraft.client.Minecraft.getInstance());
        setRotation(ReplayView.cameraYaw(), ReplayView.cameraPitch());
        setPosition(ReplayView.cameraPos());
        detached = true;
    }
}
