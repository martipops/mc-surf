package net.martipops.surf.mixin;

import net.martipops.surf.server.ServerSurf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Imported maps reach far below the world: a player in a mode isn't killed by the void (the reset key brings them back). */
@Mixin(Entity.class)
public abstract class BelowWorldMixin {
    @Inject(method = "onBelowWorld", at = @At("HEAD"), cancellable = true)
    private void mcsurf$noVoidDeath(CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer p && ServerSurf.surfing(p)) ci.cancel();
    }
}
