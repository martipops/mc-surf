package net.martipops.surf;

import net.martipops.surf.server.SurfCommands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

/**
 * Right-click a block: corner 1 (sneaking: corner 2), or a spline point while a spline is being drawn.
 * Right-click air: the same at the ramp looked at, or a point a few blocks ahead (building in the sky).
 */
public final class RampToolItem extends Item {
    public RampToolItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getPlayer() instanceof ServerPlayer p) {
            if (!p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) {
                return InteractionResult.FAIL;
            }
            if (!SurfCommands.addSplinePoint(p, ctx.getClickedPos())) {
                SurfCommands.setPos(p, ctx.getClickedPos(), !p.isShiftKeyDown());
            }
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer p) {
            if (!p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)) {
                return InteractionResult.FAIL;
            }
            BlockPos at = SurfCommands.airTarget(p);
            if (!SurfCommands.addSplinePointAt(p, at)) SurfCommands.setPos(p, at, !p.isShiftKeyDown());
        }
        return InteractionResult.SUCCESS;
    }
}
