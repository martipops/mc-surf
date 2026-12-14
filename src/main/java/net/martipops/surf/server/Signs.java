package net.martipops.surf.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.SurfMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RotationSegment;

/**
 * A map's hint signs (SurfMap.Sign), as real standing signs: waxed (no one edits them), on a stone block where
 * nothing solid is under them. They go with their map's group (delgroup, unload, a new load); remembered per
 * dimension in {@code <dim>.signs} (group x y z, then 1 if the block under it was put there too).
 */
public final class Signs {
    private static final String EXT = ".signs";
    private static final int FIELDS = 5;
    /** The block a sign stands on where there's nothing solid. */
    private static final BlockState SUPPORT = Blocks.POLISHED_ANDESITE.defaultBlockState();
    private static final BlockState SIGN = Blocks.OAK_SIGN.defaultBlockState();
    /** Turn a reader's yaw into the way the sign's face points: towards the reader. */
    private static final float FACING_READER = 180;

    private record Placed(int group, BlockPos pos, boolean support) {}

    private static final Map<ResourceKey<Level>, List<Placed>> placed = new HashMap<>();

    private Signs() {}

    public static void place(ServerLevel level, int group, List<SurfMap.Sign> signs) {
        if (signs.isEmpty()) return;
        List<Placed> list = list(level.dimension());
        for (SurfMap.Sign s : signs) {
            BlockPos pos = BlockPos.containing(s.at().x, s.at().y, s.at().z);
            if (!level.isInWorldBounds(pos)) continue;
            boolean support = !level.getBlockState(pos.below()).isSolid();
            if (support) level.setBlock(pos.below(), SUPPORT, Block.UPDATE_CLIENTS);
            level.setBlock(pos, SIGN.setValue(StandingSignBlock.ROTATION, RotationSegment.convertToSegment(s.yaw() + FACING_READER)),
                Block.UPDATE_CLIENTS);
            if (level.getBlockEntity(pos) instanceof SignBlockEntity be) {
                //? if >=26.3 {
                /*// Immutable since 26.3: all four lines at once, blanks after the given ones.
                List<Component> lines = new java.util.ArrayList<>();
                for (int i = 0; i < SignText.LINES; i++) lines.add(i < s.lines().size() ? Component.literal(s.lines().get(i)) : Component.empty());
                be.setText(new SignText(lines, lines, net.minecraft.world.item.DyeColor.BLACK, false),
                    net.minecraft.world.level.block.entity.SignTextSlot.FRONT);
                *///?} else {
                SignText text = new SignText();
                for (int i = 0; i < s.lines().size(); i++) text = text.setMessage(i, Component.literal(s.lines().get(i)));
                be.setText(text, true);
                //?}
                be.setWaxed(true);
                be.setChanged();
                level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), Block.UPDATE_CLIENTS);
            }
            list.add(new Placed(group, pos, support));
        }
        save(level.dimension());
    }

    /** Takes away the signs of the groups matching (and the blocks put under them), if they're still there. */
    public static void remove(ServerLevel level, IntPredicate groups) {
        List<Placed> list = list(level.dimension());
        if (list.isEmpty()) return;
        boolean any = false;
        for (Placed p : new ArrayList<>(list)) {
            if (!groups.test(p.group)) continue;
            if (level.getBlockState(p.pos).is(Blocks.OAK_SIGN)) level.setBlock(p.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            if (p.support && level.getBlockState(p.pos.below()).is(SUPPORT.getBlock())) {
                level.setBlock(p.pos.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            list.remove(p);
            any = true;
        }
        if (any) save(level.dimension());
    }

    private static List<Placed> list(ResourceKey<Level> dim) {
        return placed.computeIfAbsent(dim, d -> {
            List<Placed> l = new ArrayList<>();
            Path f = ServerSurf.file(d, EXT);
            if (!Files.isRegularFile(f)) return l;
            try {
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String[] p = line.trim().split("\\s+");
                    if (p.length != FIELDS) continue;
                    l.add(new Placed(Integer.parseInt(p[0]), new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])),
                        p[4].equals("1")));
                }
            } catch (IOException | RuntimeException e) {
                SurfMod.LOG.warn("Can't read {}: {}", f, e.toString());
            }
            return l;
        });
    }

    private static void save(ResourceKey<Level> dim) {
        StringBuilder b = new StringBuilder();
        for (Placed p : placed.getOrDefault(dim, List.of())) {
            b.append(p.group).append(' ').append(p.pos.getX()).append(' ').append(p.pos.getY()).append(' ').append(p.pos.getZ())
                .append(' ').append(p.support ? 1 : 0).append('\n');
        }
        Path f = ServerSurf.file(dim, EXT);
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".partial");
            Files.writeString(tmp, b.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            SurfMod.LOG.error("Can't save {}: {}", f, e.toString());
        }
    }

    /** Forget everything in memory (server stop). */
    public static void clear() {
        placed.clear();
    }
}
