package net.martipops.surf.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.martipops.surf.server.ServerSurf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A player in a movement mode moves by their own client physics, like Momentum: the server takes their positions
 * as they come and passes them on. Off: "moved too quickly", "moved wrongly" and the floating kick, for them only.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerMoveChecksMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "shouldCheckPlayerMovement", at = @At("HEAD"), cancellable = true)
    private void mcsurf$noSpeedCheck(boolean fallFlying, CallbackInfoReturnable<Boolean> cir) {
        if (ServerSurf.surfing(player)) cir.setReturnValue(false);
    }

    /** No "moved wrongly": block collisions don't know the ramps. */
    @ModifyExpressionValue(method = "handleMovePlayer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerPlayer;isInPostImpulseGraceTime()Z"))
    private boolean mcsurf$noWronglyCheck(boolean original) {
        return original || ServerSurf.surfing(player);
    }

    /** The position is accepted as sent. */
    @ModifyExpressionValue(method = "handleMovePlayer", at = @At(value = "FIELD",
        target = "Lnet/minecraft/server/level/ServerPlayer;noPhysics:Z"))
    private boolean mcsurf$acceptPosition(boolean original) {
        return original || ServerSurf.surfing(player);
    }

    /**
     * Surfing is long airtime: no floating kick. NeoForge patches vanilla's read of Abilities.mayfly into a mayFly()
     * call, so exactly one of these two applies on each loader (hence require = 0 on both).
     */
    @ModifyExpressionValue(method = "handleMovePlayer", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerPlayer;mayFly()Z"))
    private boolean mcsurf$mayFloat(boolean original) {
        return original || ServerSurf.surfing(player);
    }

    /** The vanilla form of the check above (Fabric). */
    @ModifyExpressionValue(method = "handleMovePlayer", require = 0, at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/entity/player/Abilities;mayfly:Z"))
    private boolean mcsurf$mayFloatVanilla(boolean original) {
        return original || ServerSurf.surfing(player);
    }
}
