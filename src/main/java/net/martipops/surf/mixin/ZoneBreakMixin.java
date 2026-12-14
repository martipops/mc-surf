package net.martipops.surf.mixin;

import net.martipops.surf.ZoneBlock;
import net.martipops.surf.server.ServerRules;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Only builders break zone blocks (each takes its zone with it). Every way a player breaks a block goes through
 * destroyBlock: mining, and creative's instant break, which never asks the destroy progress ZoneBlock also zeroes.
 * Refused: the block stays and the client is told it's still there.
 */
@Mixin(ServerPlayerGameMode.class)
public abstract class ZoneBreakMixin {
    @Shadow protected ServerLevel level;
    @Shadow @Final protected ServerPlayer player;

    @Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
    private void mcsurf$buildersOnly(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (level.getBlockState(pos).getBlock() instanceof ZoneBlock && !ServerRules.checkBuild(player)) {
            player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            cir.setReturnValue(false);
        }
    }
}
