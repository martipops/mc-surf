package net.martipops.surf.mixin;

import net.martipops.surf.client.BuildView;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sneak + scroll in build view changes the build distance instead of the hotbar slot. */
@Mixin(MouseHandler.class)
public abstract class BuildScrollMixin {
    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void mcsurf$buildDistance(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (net.minecraft.client.Minecraft.getInstance().screen == null && BuildView.scroll(yOffset)) ci.cancel();
    }
}
