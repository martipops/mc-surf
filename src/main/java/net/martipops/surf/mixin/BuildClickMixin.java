package net.martipops.surf.mixin;

import net.martipops.surf.client.BuildView;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Left-click on a point in build view removes the point (BuildView.attack) instead of hitting the block behind it;
 * while that click is held, the block behind isn't mined either.
 */
@Mixin(Minecraft.class)
public abstract class BuildClickMixin {
    @Unique
    private boolean mcsurf$buildClickHeld;

    @Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
    private void mcsurf$buildAttack(CallbackInfoReturnable<Boolean> cir) {
        if (BuildView.attack()) {
            mcsurf$buildClickHeld = true;
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void mcsurf$holdBuildAttack(boolean held, CallbackInfo ci) {
        if (!held) mcsurf$buildClickHeld = false;
        if (mcsurf$buildClickHeld) ci.cancel();
    }
}
