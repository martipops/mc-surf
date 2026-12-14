package net.martipops.surf;

import net.martipops.surf.core.V3;
import net.martipops.surf.server.ZoneBuilder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A zone item (start, finish, checkpoint, reset). Right-click places a zone, not a block: on the block face the
 * crosshair is on, or in the air at the build distance (sneak + scroll changes it). Right-clicking a zone's marker
 * in build view opens its settings instead (the client sees to that).
 */
public final class ZoneItem extends Item {
    private final ZoneBlock.Kind kind;

    public ZoneItem(Properties props, ZoneBlock.Kind kind) {
        super(props);
        this.kind = kind;
    }

    public ZoneBlock.Kind kind() {
        return kind;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getPlayer() instanceof ServerPlayer p) {
            Vec3 hit = ctx.getClickLocation();
            ZoneBuilder.use(p, kind, ctx.getItemInHand(), new V3(hit.x, hit.y, hit.z));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer p) ZoneBuilder.use(p, kind, p.getItemInHand(hand), null);
        return InteractionResult.SUCCESS;
    }
}
