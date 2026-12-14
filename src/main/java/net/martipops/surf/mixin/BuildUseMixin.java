package net.martipops.surf.mixin;

import net.martipops.surf.client.BuildView;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Right-click on a segment's bend handle in build view starts a drag (BuildView.use) instead of placing a point or
 * using the block behind it; while the drag lasts, held right-click does nothing else.
 */
@Mixin(Minecraft.class)
public abstract class BuildUseMixin {
    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void mcsurf$buildUse(CallbackInfo ci) {
        if (BuildView.use()) ci.cancel();
    }
}
