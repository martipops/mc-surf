package net.martipops.surf.mixin;

import net.martipops.surf.client.ClientPhysics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While a mode is on, Minecraft doesn't move the local player: ClientPhysics does, every frame. */
@Mixin(Player.class)
public abstract class PlayerTravelMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void mcsurf$skipTravel(Vec3 input, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer && ClientPhysics.controlling()) ci.cancel();
    }
}
