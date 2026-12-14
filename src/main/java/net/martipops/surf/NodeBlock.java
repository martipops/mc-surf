package net.martipops.surf;

import java.util.Locale;
import net.martipops.surf.core.gen.Node;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The ramp node block from before points were data (builder plan, step 1): kept registered so older worlds load,
 * but it's invisible, has no collision and does nothing. Its point lives on in the generator graph; breaking that
 * point with the builder takes the block away too. New points come from NodeItem.
 */
public final class NodeBlock extends Block {
    /** Block hardness and blast resistance (stone-like: a pickaxe mines it, creepers don't). ZoneBlock shares them. */
    public static final float HARDNESS = 1.5f, RESISTANCE = 6f;

    private final Node.Kind kind;

    public NodeBlock(Properties props, Node.Kind kind) {
        super(props);
        this.kind = kind;
    }

    public Node.Kind kind() {
        return kind;
    }

    /** The registry name for a kind: line_node, arc_node, spline_node (the block and the item share it). */
    public static String name(Node.Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT) + "_node";
    }

    /** Nothing to bump into, nothing to see, and anything can be placed where it is. */
    public static Properties properties(Properties p, Node.Kind kind) {
        return p.noCollision().noOcclusion().replaceable().noLootTable();
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return Shapes.empty();
    }
}
