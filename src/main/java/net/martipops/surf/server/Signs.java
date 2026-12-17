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
import net.martipops.surf.core.PlacedBlocks;
import net.martipops.surf.core.SurfMap;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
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
 * nothing solid is under them. They go with their map's group (delgroup, unload, a new load), and what stood in their
 * spots before (air, grass, snow, water) comes back. Remembered per dimension in {@code <dim>.signs} (core/PlacedBlocks,
 * which says how it stays right across a crash); a spot someone else changes afterwards is theirs, and is never
 * touched again, and a support something of theirs now stands on or hangs from stays.
 */
public final class Signs {
    private static final String EXT = ".signs";
    /** The block a sign stands on where there's nothing solid. */
    private static final BlockState SUPPORT = Blocks.POLISHED_ANDESITE.defaultBlockState();
    private static final BlockState SIGN = Blocks.OAK_SIGN.defaultBlockState();
    /** Turn a reader's yaw into the way the sign's face points: towards the reader. */
    private static final float FACING_READER = 180;
    /** A change seen by no one (no client, no neighbour): to try a spot's old block before it's kept. */
    private static final int SILENT = Block.UPDATE_INVISIBLE | Block.UPDATE_KNOWN_SHAPE;

    private static final Map<ResourceKey<Level>, PlacedBlocks> placed = new HashMap<>();
    /** Set while this class changes blocks itself, so its own changes aren't taken for someone else's. */
    private static boolean changing;

    private Signs() {}

    /** One sign to put in: where, its block, and whether a support goes under it. */
    private record Plan(SurfMap.Sign sign, BlockPos pos, BlockState here, BlockState under, boolean support) {}

    public static void place(ServerLevel level, int group, List<SurfMap.Sign> signs) {
        if (signs.isEmpty()) return;
        PlacedBlocks list = list(level.dimension());
        // First what goes where, as if the earlier signs of this map were in already; all of it written down before a
        // block changes, so a crash part way leaves nothing of the mod's in the world it doesn't know of.
        Map<BlockPos, BlockState> planned = new HashMap<>();
        List<Plan> plans = new ArrayList<>();
        for (SurfMap.Sign s : signs) {
            BlockPos pos = BlockPos.containing(s.at().x, s.at().y, s.at().z);
            if (!level.isInWorldBounds(pos) || !level.isInWorldBounds(pos.below())) continue;
            // Only into air or what a placed block replaces (grass, snow, water): never over a block of the world's.
            // What was there is kept, and comes back when the map goes. The support likewise.
            BlockState here = planned.getOrDefault(pos, level.getBlockState(pos));
            if (!here.canBeReplaced()) continue;
            BlockState under = planned.getOrDefault(pos.below(), level.getBlockState(pos.below()));
            if (!under.isSolid() && !under.canBeReplaced()) continue;
            boolean support = !under.isSolid();
            BlockState sign = SIGN.setValue(StandingSignBlock.ROTATION, RotationSegment.convertToSegment(s.yaw() + FACING_READER));
            planned.put(pos, sign);
            if (support) planned.put(pos.below(), SUPPORT);
            plans.add(new Plan(s, pos, here, under, support));
            if (support) list.add(new PlacedBlocks.Placed(group, pos.getX(), pos.getY() - 1, pos.getZ(), PlacedBlocks.Kind.SUPPORT, BlockStateParser.serialize(under)));
            list.add(new PlacedBlocks.Placed(group, pos.getX(), pos.getY(), pos.getZ(), PlacedBlocks.Kind.SIGN, BlockStateParser.serialize(here)));
        }
        if (plans.isEmpty()) return;
        if (!save(level.dimension())) {
            // Not written down: none go in (they couldn't be taken away again).
            for (Plan pl : plans) {
                list.forget(pl.pos.getX(), pl.pos.getY(), pl.pos.getZ());
                if (pl.support) list.forget(pl.pos.getX(), pl.pos.getY() - 1, pl.pos.getZ());
            }
            SurfMod.LOG.error("The map's {} hint sign(s) weren't put in: {} couldn't be written", plans.size(), ServerSurf.file(level.dimension(), EXT));
            return;
        }
        boolean forgot = false;
        changing = true;
        try {
            for (Plan pl : plans) {
                BlockPos pos = pl.pos;
                boolean supported = !pl.support || level.setBlock(pos.below(), SUPPORT, Block.UPDATE_CLIENTS);
                if (!supported || !level.setBlock(pos, planned.get(pos), Block.UPDATE_CLIENTS)) {
                    // Not in: only what went in stays remembered.
                    if (supported && pl.support) level.setBlock(pos.below(), pl.under, Block.UPDATE_CLIENTS);
                    list.forget(pos.getX(), pos.getY(), pos.getZ());
                    if (pl.support) list.forget(pos.getX(), pos.getY() - 1, pos.getZ());
                    forgot = true;
                    continue;
                }
                write(level, pos, pl.sign);
            }
        } finally {
            changing = false;
        }
        if (forgot) save(level.dimension());
    }

    private static void write(ServerLevel level, BlockPos pos, SurfMap.Sign s) {
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity be)) return;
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

    /** How a spot's restore went. */
    private enum Restore {
        /** What was there is back (in the world: the chunk on disk has it once it's saved). */
        DONE,
        /** Not the mod's block there now: left as it is. */
        NOT_OURS,
        /** Something of someone's stands on it or hangs from it: the support stays, theirs now. */
        HOLDS,
        /** The world didn't take the change: tried again at the next start. */
        FAILED
    }

    /** The blocks the dimension's signs took, supports included (PlacementBudget counts them as signs: on the safe side). */
    public static int count(ResourceKey<Level> dim) {
        return list(dim).size();
    }

    /**
     * Takes away the signs of the groups matching (and the blocks put under them), if they're still there, and puts
     * back what stood there before. They stay written down as removed until a start sees the restore on disk.
     */
    public static void remove(ServerLevel level, IntPredicate groups) {
        PlacedBlocks list = list(level.dimension());
        if (list.isEmpty()) return;
        List<PlacedBlocks.Placed> gone = list.take(groups);
        if (gone.isEmpty()) return;
        // Removed, on disk before any block changes; if that can't be written, nothing changes (the signs stay, still
        // the map's, and go at the next removal that can be written down).
        if (!save(level.dimension())) {
            for (PlacedBlocks.Placed p : gone) list.set(p.x(), p.y(), p.z(), PlacedBlocks.State.LIVE);
            SurfMod.LOG.error("A map's {} hint sign block(s) stay: {} couldn't be written", gone.size(), ServerSurf.file(level.dimension(), EXT));
            return;
        }
        HolderLookup.RegistryLookup<Block> blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        changing = true;
        try {
            for (PlacedBlocks.Placed p : gone) {
                switch (restore(level, blocks, p)) {
                    // Stays removed until a start finds the restore on disk (FAILED: a start tries again).
                    case DONE, FAILED -> { }
                    // Someone's block now: the disk may still have the map's until its chunk saves, so a start decides.
                    case NOT_OURS -> list.set(p.x(), p.y(), p.z(), PlacedBlocks.State.LEFT);
                    // The map's support, kept for what stands on it: the same block live and on disk, nothing to recover.
                    case HOLDS -> held(list, p);
                }
            }
        } finally {
            changing = false;
        }
        save(level.dimension());
    }

    private static void held(PlacedBlocks list, PlacedBlocks.Placed p) {
        list.forget(p.x(), p.y(), p.z());
        SurfMod.LOG.info("A map sign's support at {} {} {} stays: something stands on it", p.x(), p.y(), p.z());
    }

    /**
     * A start (ServerSurf.start, every level's files read): the one time the world is what's on disk. A removed spot
     * still holding the mod's block (the stop came before its chunk was saved with the restore) is restored again; a
     * left one still holding it (someone's change never reached the disk) is the map's again while its map is here,
     * else left as it is. A spot that doesn't hold the mod's block is done with.
     */
    public static void recover(ServerLevel level) {
        PlacedBlocks list = list(level.dimension());
        List<PlacedBlocks.Placed> pending = list.pending();
        if (pending.isEmpty()) return;
        HolderLookup.RegistryLookup<Block> blocks = level.registryAccess().lookupOrThrow(Registries.BLOCK);
        changing = true;
        try {
            for (PlacedBlocks.Placed p : pending) {
                if (!isOurs(level, p)) {
                    list.forget(p.x(), p.y(), p.z());
                    continue;
                }
                if (p.state() == PlacedBlocks.State.LEFT) {
                    // The map's again while its map is here; once it's gone, left as it is: a player's polished andesite
                    // looks just like the map's support, and a block the mod may not have placed is never taken.
                    if (ServerSurf.hasGroup(level.dimension(), p.group())) list.set(p.x(), p.y(), p.z(), PlacedBlocks.State.LIVE);
                    else list.forget(p.x(), p.y(), p.z());
                    continue;
                }
                switch (restore(level, blocks, p)) {
                    case DONE, FAILED -> { } // made sure of at the next start
                    case NOT_OURS -> list.forget(p.x(), p.y(), p.z());
                    case HOLDS -> held(list, p);
                }
            }
        } finally {
            changing = false;
        }
        save(level.dimension());
        SurfMod.LOG.info("Map signs in {}: {} spot(s) from before the last stop checked, {} still to make sure of at the next start",
            level.dimension().identifier(), pending.size(), list.pending().size());
    }

    /** Whether the spot holds the mod's block: its sign (waxed: a player's own isn't) or its support. */
    private static boolean isOurs(ServerLevel level, PlacedBlocks.Placed p) {
        BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
        if (!level.getBlockState(pos).is(ours(p.kind()))) return false;
        return p.kind() != PlacedBlocks.Kind.SIGN || level.getBlockEntity(pos) instanceof SignBlockEntity be && be.isWaxed();
    }

    private static Restore restore(ServerLevel level, HolderLookup.RegistryLookup<Block> blocks, PlacedBlocks.Placed p) {
        BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
        BlockState now = level.getBlockState(pos);
        // Still the mod's block (a change by anything else left the spot, but a chunk edited outside the game wouldn't
        // have told it); a sign that isn't waxed is a player's, put in its place.
        if (!isOurs(level, p)) return Restore.NOT_OURS;
        BlockState was = before(blocks, p.was());
        // Tried unseen first: a neighbour that can't stand without the block (a player's sign on the support, a torch
        // on its side) keeps it, as a block they built on.
        if (!level.setBlock(pos, was, SILENT)) return Restore.FAILED;
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            BlockState ns = level.getBlockState(n);
            if (!ns.isAir() && !ns.canSurvive(level, n)) {
                level.setBlock(pos, now, SILENT);
                return Restore.HOLDS;
            }
        }
        level.sendBlockUpdated(pos, now, was, Block.UPDATE_CLIENTS);
        was.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS);
        return Restore.DONE;
    }

    /**
     * A block changed in the level (ServerSurf.blockChanged, server thread): a live sign or support of a map's that
     * isn't there any more (broken, built over) is left, so taking the map away leaves what's there now; it stays
     * written down until a start sees what the disk has. A removed spot's change is the start's to judge too.
     */
    static void blockChanged(ServerLevel level, BlockPos pos, BlockState now) {
        if (changing || !ServerSurf.running()) return;
        // Read from its file once per dimension (a sign broken before any map change since a start counts too).
        PlacedBlocks list = list(level.dimension());
        PlacedBlocks.Placed p = list.at(pos.getX(), pos.getY(), pos.getZ());
        // A sign's own state changing (water flowing into it) leaves it the mod's.
        if (p == null || now.is(ours(p.kind()))) return;
        if (list.leave(pos.getX(), pos.getY(), pos.getZ())) save(level.dimension());
    }

    /** The highest map group with a sign in the dimension (0 if none): its number stays taken (ServerSurf.load). */
    static int maxGroup(ResourceKey<Level> dim) {
        return list(dim).maxGroup();
    }

    private static Block ours(PlacedBlocks.Kind kind) {
        return kind == PlacedBlocks.Kind.SIGN ? SIGN.getBlock() : SUPPORT.getBlock();
    }

    /** The state kept for a spot; air if it doesn't read (a block from a mod that's gone). */
    private static BlockState before(HolderLookup.RegistryLookup<Block> blocks, String was) {
        try {
            return BlockStateParser.parseForBlock(blocks, was, false).blockState();
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException e) {
            SurfMod.LOG.warn("A map sign's spot held {}, which doesn't read now: left as air", was);
            return Blocks.AIR.defaultBlockState();
        }
    }

    private static PlacedBlocks list(ResourceKey<Level> dim) {
        return placed.computeIfAbsent(dim, d -> {
            Path f = ServerSurf.file(d, EXT);
            if (!Files.isRegularFile(f)) return new PlacedBlocks();
            try {
                return PlacedBlocks.decode(Files.readAllLines(f, StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                SurfMod.LOG.warn("Can't read {}: {}", f, e.toString());
                return new PlacedBlocks();
            }
        });
    }

    /** Writes the dimension's list (a whole new file, renamed in); whether it's on disk. */
    private static boolean save(ResourceKey<Level> dim) {
        PlacedBlocks list = placed.get(dim);
        Path f = ServerSurf.file(dim, EXT);
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".partial");
            Files.writeString(tmp, list == null ? "" : list.encode(), StandardCharsets.UTF_8);
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            SurfMod.LOG.error("Can't save {}: {}", f, e.toString());
            return false;
        }
    }

    /** Blocks between the self-test's spots, and how far above the player they are. */
    private static final int SELFTEST_STEP = 3, SELFTEST_UP = 12, SELFTEST_SPOTS = 7;

    /**
     * The self-test's sign check (client/SignsTest, single player; server thread), in the air above at, under a group
     * of its own (from the allocator, like a map's): a map's signs go into grass and water and come off leaving them, a
     * support goes under one over air and comes off, a sign isn't put over stone, a sign and a support a player built
     * after breaking the map's stay when the map goes, and so does a support a player's sign now stands on. The removed
     * spots are written down as removed until a start (crash safety), and a start's check restores a spot still
     * holding the mod's block. What's wrong, or empty. Every spot is air before and after.
     */
    public static List<String> selfCheck(ServerLevel level, BlockPos at) {
        List<String> wrong = new ArrayList<>();
        BlockPos base = at.above(SELFTEST_UP);
        BlockPos[] spot = new BlockPos[SELFTEST_SPOTS];
        for (int i = 0; i < SELFTEST_SPOTS; i++) {
            spot[i] = base.east(i * SELFTEST_STEP);
            if (!level.isInWorldBounds(spot[i]) || !level.isInWorldBounds(spot[i].below())
                || !level.getBlockState(spot[i]).isAir() || !level.getBlockState(spot[i].below()).isAir()) {
                return List.of("no room for the check at " + spot[i].toShortString());
            }
        }
        int group = ServerSurf.newGroup();
        BlockState stone = Blocks.STONE.defaultBlockState(), grass = Blocks.SHORT_GRASS.defaultBlockState(), water = Blocks.WATER.defaultBlockState();
        int flags = Block.UPDATE_CLIENTS;
        // 0 grass on stone, 1 air over air (a support), 2 air on stone (the player's sign), 3 stone (no sign),
        // 4 air over air (the player's support), 5 water on stone, 6 air over air (the player's sign on the map's support).
        level.setBlock(spot[0].below(), stone, flags);
        level.setBlock(spot[0], grass, flags);
        level.setBlock(spot[2].below(), stone, flags);
        level.setBlock(spot[3], stone, flags);
        level.setBlock(spot[5].below(), stone, flags);
        level.setBlock(spot[5], water, flags);
        PlacedBlocks list = list(level.dimension());
        try {
            List<SurfMap.Sign> signs = new ArrayList<>();
            for (BlockPos s : spot) signs.add(new SurfMap.Sign(new net.martipops.surf.core.V3(s.getX(), s.getY(), s.getZ()), 0, List.of("self-test")));
            place(level, group, signs);
            for (int i : new int[] {0, 1, 2, 4, 5, 6}) if (!level.getBlockState(spot[i]).is(Blocks.OAK_SIGN)) wrong.add("no sign put at spot " + i);
            if (!level.getBlockState(spot[1].below()).is(SUPPORT.getBlock())) wrong.add("no support under spot 1");
            if (!level.getBlockState(spot[3]).is(Blocks.STONE)) wrong.add("a sign went over stone");
            // The player breaks the map's sign and puts their own there; the same with a support; and a sign of their
            // own on the map's support.
            level.setBlock(spot[2], Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(spot[2], SIGN, Block.UPDATE_ALL);
            level.setBlock(spot[4].below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(spot[4].below(), SUPPORT, Block.UPDATE_ALL);
            level.setBlock(spot[6], Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(spot[6], SIGN, Block.UPDATE_ALL);
            remove(level, g -> g == group);
            if (!level.getBlockState(spot[0]).is(Blocks.SHORT_GRASS)) wrong.add("the grass didn't come back (" + level.getBlockState(spot[0]) + ")");
            if (!level.getBlockState(spot[1]).isAir() || !level.getBlockState(spot[1].below()).isAir()) wrong.add("spot 1's sign or support stayed");
            if (!level.getBlockState(spot[2]).is(Blocks.OAK_SIGN)) wrong.add("the player's own sign was taken away");
            if (!level.getBlockState(spot[4]).isAir()) wrong.add("spot 4's sign stayed");
            if (!level.getBlockState(spot[4].below()).is(SUPPORT.getBlock())) wrong.add("the player's own block was taken away");
            if (!level.getBlockState(spot[5]).is(Blocks.WATER)) wrong.add("the water didn't come back (" + level.getBlockState(spot[5]) + ")");
            if (!level.getBlockState(spot[3]).is(Blocks.STONE)) wrong.add("the stone went");
            if (!level.getBlockState(spot[6]).is(Blocks.OAK_SIGN)) wrong.add("the player's sign on the map's support broke");
            if (!level.getBlockState(spot[6].below()).is(SUPPORT.getBlock())) wrong.add("the support under the player's sign went");
            // Crash safety: the restored spots are still written down (as removed) for the next start.
            PlacedBlocks.Placed kept = list.at(spot[0].getX(), spot[0].getY(), spot[0].getZ());
            if (kept == null || !kept.removed()) wrong.add("the grass spot's entry went before a start saw its restore on disk");
            // Someone builds on the restored spot: its recovery must stay until a start (recheck 2026-12-15).
            level.setBlock(spot[0], stone, Block.UPDATE_ALL);
            kept = list.at(spot[0].getX(), spot[0].getY(), spot[0].getZ());
            if (kept == null || !kept.removed()) wrong.add("a block on a restored spot dropped its recovery before a start");
            PlacedBlocks.Placed left = list.at(spot[2].getX(), spot[2].getY(), spot[2].getZ());
            if (left == null || left.state() != PlacedBlocks.State.LEFT) wrong.add("the player's sign's spot wasn't kept as left until a start");
            // A stop before those chunks were saved: the disk had the map's signs at spots 0 and 1. The start's check
            // restores them, leaves the player's sign and andesite (its map is gone), then (at the start after) the
            // spots whose restore is there are done with.
            for (int i : new int[] {0, 1}) {
                level.setBlock(spot[i], SIGN, flags);
                if (level.getBlockEntity(spot[i]) instanceof SignBlockEntity be) be.setWaxed(true);
            }
            recover(level);
            if (!level.getBlockState(spot[0]).is(Blocks.SHORT_GRASS)) wrong.add("a start didn't bring back the grass under a sign from before a stop");
            if (!level.getBlockState(spot[1]).isAir()) wrong.add("a start didn't take away a sign left from before a stop");
            if (!level.getBlockState(spot[2]).is(Blocks.OAK_SIGN)) wrong.add("a start took the player's own sign");
            if (!level.getBlockState(spot[4].below()).is(SUPPORT.getBlock())) wrong.add("a start took the player's own block");
            if (list.at(spot[2].getX(), spot[2].getY(), spot[2].getZ()) != null || list.at(spot[4].getX(), spot[4].getY() - 1, spot[4].getZ()) != null) {
                wrong.add("a start kept the player's spots");
            }
            recover(level);
            if (list.at(spot[0].getX(), spot[0].getY(), spot[0].getZ()) != null) wrong.add("a start didn't forget a spot whose restore is done");
        } finally {
            remove(level, g -> g == group);
            changing = true;
            try {
                for (BlockPos s : spot) {
                    level.setBlock(s, Blocks.AIR.defaultBlockState(), flags);
                    level.setBlock(s.below(), Blocks.AIR.defaultBlockState(), flags);
                    list.forget(s.getX(), s.getY(), s.getZ());
                    list.forget(s.getX(), s.getY() - 1, s.getZ());
                }
            } finally {
                changing = false;
            }
            save(level.dimension());
        }
        return wrong;
    }

    /** A spot pending this long and through a world save after it is on disk as the live world has it. */
    private static final long ON_DISK_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
    /** When each pending spot was first seen pending at a world save (server thread; per dimension, by BlockPos.asLong). */
    private static final Map<ResourceKey<Level>, Map<Long, Long>> pendingSince = new HashMap<>();

    /**
     * The world was saved (ServerSurf.saveAll: autosave, /save-all, stop). A removed or left spot that was already
     * pending at a save a while before, and no longer holds the mod's block, has its chunk on disk as the world has it
     * now: done with, without waiting for a start. (Two saves apart, so the earlier one's chunk writes have finished;
     * a chunk not loaded now is left for the start.)
     */
    static void worldSaved(net.minecraft.server.MinecraftServer server) {
        long now = System.nanoTime();
        for (Map.Entry<ResourceKey<Level>, PlacedBlocks> e : placed.entrySet()) {
            ServerLevel level = server.getLevel(e.getKey());
            if (level == null) continue;
            PlacedBlocks list = e.getValue();
            Map<Long, Long> since = pendingSince.computeIfAbsent(e.getKey(), d -> new HashMap<>());
            java.util.Set<Long> seen = new java.util.HashSet<>();
            boolean changed = false;
            for (PlacedBlocks.Placed p : list.pending()) {
                long k = BlockPos.asLong(p.x(), p.y(), p.z());
                seen.add(k);
                Long first = since.putIfAbsent(k, now);
                if (first == null || now - first < ON_DISK_NANOS) continue;
                if (!level.isLoaded(BlockPos.of(k)) || isOurs(level, p)) continue;
                list.forget(p.x(), p.y(), p.z());
                seen.remove(k);
                changed = true;
            }
            since.keySet().retainAll(seen);
            if (changed) save(e.getKey());
        }
    }

    /** Forget everything in memory (server stop). */
    public static void clear() {
        placed.clear();
        pendingSince.clear();
    }
}
