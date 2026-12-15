package net.martipops.surf.mixin;

import net.martipops.surf.server.ServerSurf;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Every block whose state changes in a server level: Level.setBlock ends with updatePOIOnBlockStateChange(pos, old,
 * new) once the chunk holds the new state, for players, commands (/fill, /setblock), pistons and explosions alike.
 * Near a built course, the change is part of it (ServerSurf.blockChanged).
 */
@Mixin(ServerLevel.class)
public abstract class BlockChangeMixin {
    @Inject(method = "updatePOIOnBlockStateChange", at = @At("HEAD"))
    private void mcsurf$courseBlocks(BlockPos pos, BlockState old, BlockState now, CallbackInfo ci) {
        ServerSurf.blockChanged((ServerLevel) (Object) this, pos, old, now);
    }
}
