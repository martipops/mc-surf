package net.martipops.surf;

import net.martipops.surf.core.Tracer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A level's block collision boxes for the tracer, on either side: the client's physics and the server's run
 * verification trace the same blocks. Unloaded chunks are open air.
 */
public final class LevelBlocks {
    /** A query over more blocks than this returns none (a runaway trace). */
    private static final long MAX_BLOCKS_PER_QUERY = 32768;

    private LevelBlocks() {}

    public static Tracer.BlockBoxes of(Level level) {
        return (x0, y0, z0, x1, y1, z1, sink) -> {
            int ax = (int) Math.floor(x0), ay = (int) Math.floor(y0), az = (int) Math.floor(z0);
            int bx = (int) Math.floor(x1), by = (int) Math.floor(y1), bz = (int) Math.floor(z1);
            if ((long) (bx - ax + 1) * (by - ay + 1) * (bz - az + 1) > MAX_BLOCKS_PER_QUERY) return;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            for (int x = ax; x <= bx; x++) {
                for (int z = az; z <= bz; z++) {
                    m.set(x, ay, z);
                    if (!level.isLoaded(m)) continue;
                    for (int y = ay; y <= by; y++) {
                        m.set(x, y, z);
                        BlockState st = level.getBlockState(m);
                        if (st.isAir()) continue;
                        VoxelShape shape = st.getCollisionShape(level, m);
                        if (shape.isEmpty()) continue;
                        for (AABB bb : shape.toAabbs()) {
                            sink.box(bb.minX + x, bb.minY + y, bb.minZ + z, bb.maxX + x, bb.maxY + y, bb.maxZ + z);
                        }
                    }
                }
            }
        };
    }
}
