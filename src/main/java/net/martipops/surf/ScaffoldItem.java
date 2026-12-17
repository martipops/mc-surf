package net.martipops.surf;

import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Placement;
import net.martipops.surf.server.Builder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
//? if >=26.4 {
/*import net.minecraft.world.level.block.sounds.BlockSoundSets;
*///?} else {
import net.minecraft.world.level.block.SoundType;
//?}
import net.minecraft.world.level.block.state.BlockState;

/**
 * Surf Scaffold (builder plan D2): a cheap block that breaks at once, for building platforms and start areas up
 * where the ramps are. On a block it places like any block; aimed at the air it goes at the build distance (sneak +
 * scroll), where the ghost in build view shows, as node and zone items do.
 */
public final class ScaffoldItem extends BlockItem {
    /** The block's and item's registry name. */
    public static final String NAME = "surf_scaffold";

    public ScaffoldItem(Block block, Properties props) {
        super(block, props);
    }

    /** The block: breaks at once (any tool, or a hand), scaffolding's sound, drops itself. */
    public static Block.Properties blockProperties(Block.Properties p) {
        //? if >=26.4 {
        /*return p.instabreak().sound(BlockSoundSets.SCAFFOLDING);
        *///?} else {
        return p.instabreak().sound(SoundType.SCAFFOLDING);
        //?}
    }

    /** Where it goes in the air: the cell holding the build distance's target (selected point ignored). */
    public static BlockPos airTarget(V3 eye, V3 dir, double distance) {
        V3 t = Placement.target(eye, dir, null, distance, null).at();
        return BlockPos.containing(t.x, t.y, t.z);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (!(player instanceof ServerPlayer p)) return InteractionResult.SUCCESS;
        BlockPos pos = airTarget(Builder.eye(p), Builder.look(p), Builder.distance(p));
        BlockState here = level.getBlockState(pos);
        if (!level.isInWorldBounds(pos) || !here.canBeReplaced() || !level.mayInteract(p, pos) || !p.mayBuild()) return InteractionResult.FAIL;
        BlockState state = getBlock().defaultBlockState();
        // As a block placed on a block: never into a player or mob, and the item only goes if the block went in.
        if (!level.isUnobstructed(state, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())) return InteractionResult.FAIL;
        // Through the loader's place check, so a claim or protection mod can refuse it as it would a block on a block.
        if (!Platform.get().placeByPlayer(p, hand, p.level(), pos, state, net.minecraft.core.Direction.UP)) return InteractionResult.FAIL;
        //? if >=26.4 {
        /*var sound = state.getSounds(level);
        sound.placeSound().ifPresent(s -> level.playSound(null, pos, s.value(), SoundSource.BLOCKS, (sound.volume() + 1) / 2, sound.pitch() * PITCH));
        *///?} else {
        SoundType sound = state.getSoundType();
        level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, (sound.getVolume() + 1) / 2, sound.getPitch() * PITCH);
        //?}
        if (!p.getAbilities().instabuild) p.getItemInHand(hand).shrink(1);
        return InteractionResult.SUCCESS;
    }

    /** Vanilla's placing pitch factor. */
    private static final float PITCH = 0.8f;
}
