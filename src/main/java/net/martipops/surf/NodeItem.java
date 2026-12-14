package net.martipops.surf;

import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.server.Builder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * A ramp node item (line, arc, spline). Right-click places a point, not a block: on the block the crosshair is on,
 * or in the air at the build distance (sneak + scroll changes it). The server's Builder does the rest.
 */
public final class NodeItem extends Item {
    private final Node.Kind kind;

    public NodeItem(Properties props, Node.Kind kind) {
        super(props);
        this.kind = kind;
    }

    public Node.Kind kind() {
        return kind;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getPlayer() instanceof ServerPlayer p) {
            Vec3 hit = ctx.getClickLocation();
            Builder.use(p, kind, ctx.getItemInHand(), new V3(hit.x, hit.y, hit.z));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer p) Builder.use(p, kind, p.getItemInHand(hand), null);
        return InteractionResult.SUCCESS;
    }
}
