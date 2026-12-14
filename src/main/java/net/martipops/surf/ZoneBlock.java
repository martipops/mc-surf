package net.martipops.surf;

import java.util.Locale;
import net.martipops.surf.server.ZoneBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
//? if >=26.4 {
/*import net.minecraft.world.level.block.sounds.BlockSoundSets;
*///?} else {
import net.minecraft.world.level.block.SoundType;
//?}
import net.minecraft.world.level.block.state.BlockState;

/**
 * The zone block from before zones were placed as data (builder plan, step 5): kept registered so older worlds
 * load. Its zone (above it) still works, but the block is invisible with no collision (builder plan D8: zone blocks
 * stop being solid). Removing that zone in build view takes the block too. New zones come from ZoneItem.
 * Start: the run timer starts when you leave it, and R brings you back to it. Finish: the run ends there.
 * Checkpoint: a split. Reset: falling into it sends you back to the start.
 */
public final class ZoneBlock extends Block {
    public enum Kind { START, FINISH, CHECKPOINT, RESET }

    private final Kind kind;

    public ZoneBlock(Properties props, Kind kind) {
        super(props);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    /** The registry name for a kind: start_zone, finish_zone, checkpoint_zone, reset_zone. */
    public static String name(Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT) + "_zone";
    }

    /** Explosions can't break one (bedrock's resistance): only a builder (ZoneBreakMixin) or a command removes a zone. */
    static final float BLAST_PROOF = 3_600_000f;

    /** Nothing to bump into or see; pistons can't move it (its zone would stay behind), nor blasts break it. */
    public static Properties properties(Properties p) {
        //? if >=26.4 {
        /*var stone = BlockSoundSets.STONE;
        *///?} else {
        SoundType stone = SoundType.STONE;
        //?}
        return p.strength(NodeBlock.HARDNESS, BLAST_PROOF).sound(stone).noCollision().noOcclusion().noLootTable()
            .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK);
    }

    @Override
    protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
        return net.minecraft.world.level.block.RenderShape.INVISIBLE;
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos,
                                                                   net.minecraft.world.phys.shapes.CollisionContext ctx) {
        return net.minecraft.world.phys.shapes.Shapes.empty();
    }

    /** Only builders may break one (it takes its zone with it): for anyone else it doesn't break. */
    @Override
    protected float getDestroyProgress(BlockState state, net.minecraft.world.entity.player.Player player, net.minecraft.world.level.BlockGetter level,
                                       BlockPos pos) {
        if (player instanceof net.minecraft.server.level.ServerPlayer sp && !net.martipops.surf.server.ServerRules.mayBuild(sp)) return 0;
        return super.getDestroyProgress(state, player, level, pos);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean movedByPiston) {
        super.onPlace(state, level, pos, old, movedByPiston);
        if (level instanceof ServerLevel sl && !old.is(this)) ZoneBlocks.placed(sl, pos, kind, 0);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        // Facing the way the player faced when placing it: where R points you, at a start.
        if (level instanceof ServerLevel sl && placer != null) ZoneBlocks.placed(sl, pos, kind, placer.getYRot());
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
        if (!level.getBlockState(pos).is(this)) ZoneBlocks.removed(level, pos, kind);
    }
}
