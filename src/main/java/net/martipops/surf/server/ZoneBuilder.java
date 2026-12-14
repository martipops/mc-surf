package net.martipops.surf.server;

import java.util.Locale;
import java.util.Optional;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.ZoneBlock;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.gen.Placement;
import net.martipops.surf.net.SurfNet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * Zone items and the zone screen (builder plan D8): a zone item places a zone, not a block, on the block face the
 * crosshair is on or in the air at the build distance (as node items place points); build view shows zones and a
 * marker at each one's bottom centre; right-click a marker for its settings, left-click removes it. Zones of loaded
 * maps (group above 0) aren't the builder's to change.
 */
public final class ZoneBuilder {
    /** A zone box's sides and height (blocks). */
    public static final double MIN_SIZE = 0.5, MAX_SIZE = 64;
    /** The highest checkpoint number the screen may give. */
    public static final int MAX_INDEX = 999;
    /** How far from the eye a zone's marker may be to change it (as far as points can be picked). */
    private static final double REACH = Placement.PICK_REACH;

    private ZoneBuilder() {}

    /** A zone item used: hit is where the crosshair meets a block (null: the air, at the build distance). */
    public static void use(ServerPlayer p, ZoneBlock.Kind kind, ItemStack stack, V3 hit) {
        if (!ServerRules.checkBuild(p)) return;
        ServerLevel level = p.level();
        Placement.Target t = Placement.target(Builder.eye(p), Builder.look(p), hit, Builder.distance(p), null);
        V3 at = t.at();
        Zone[] out = new Zone[1];
        Builder.zoneEdit(p, "place " + at, () -> (out[0] = ZoneBlocks.make(level, ZoneBlocks.box(at.x, at.y, at.z), kind, p.getYRot(), Zone.MAIN, Zone.MAIN, -1)) != null);
        Zone made = out[0];
        if (made == null) {
            p.sendOverlayMessage(Component.literal("No start zone yet: place a Start Zone first, then resets send you to it"));
            return;
        }
        String what = switch (kind) {
            case START -> "Start zone placed, facing your way";
            case FINISH -> "Finish zone placed";
            case CHECKPOINT -> "Checkpoint " + made.index() + " placed";
            case RESET -> "Reset zone placed: it sends you to the start";
        };
        p.sendOverlayMessage(Component.literal(what + " (right-click its marker for settings, left-click removes it)"));
        if (!p.getAbilities().instabuild) stack.shrink(1);
    }

    /** The builder's zone this names, if it's there (not a map's). */
    private static Optional<Zone> find(ServerLevel level, SurfNet.ZoneRef ref) {
        return ServerSurf.zones(level.dimension()).stream().filter(z -> z.group() == 0 && ref.matches(z)).findFirst();
    }

    private static V3 marker(Zone z) {
        return new V3((z.minX() + z.maxX()) / 2, z.minY(), (z.minZ() + z.maxZ()) / 2);
    }

    private static boolean inReach(ServerPlayer p, Zone z) {
        return marker(z).sub(Builder.eye(p)).length() <= REACH;
    }

    /** The zone screen asks for a zone's settings. */
    public static void query(ServerPlayer p, SurfNet.ZoneQuery q) {
        Optional<Zone> z = find(p.level(), q.ref());
        if (z.isEmpty() || !inReach(p, z.get())) {
            Platform.toPlayer(p, SurfNet.ZoneInfo.none("That zone is gone, out of reach, or part of a loaded map."));
            return;
        }
        reply(p, z.get(), "");
    }

    /** The zone screen's changes (or remove): checked, applied, answered. */
    public static void edit(ServerPlayer p, SurfNet.ZoneEdit e) {
        if (!ServerRules.mayBuild(p)) {
            Platform.toPlayer(p, SurfNet.ZoneInfo.none(ServerRules.NO_BUILD));
            return;
        }
        ServerLevel level = p.level();
        Optional<Zone> found = find(level, e.ref());
        if (found.isEmpty() || !inReach(p, found.get())) {
            Platform.toPlayer(p, SurfNet.ZoneInfo.none("That zone is gone, out of reach, or part of a loaded map."));
            return;
        }
        Zone old = found.get();
        ZoneBlock.Kind kind = ZoneBlocks.itemKind(old.kind());
        if (kind == null) {
            reply(p, old, "Pushes are changed with /surf push.");
            return;
        }
        if (e.remove()) {
            Builder.zoneEdit(p, "remove " + e.ref(), () -> ServerSurf.removeZones(level, e.ref()::matches) > 0);
            clearBlockUnder(level, old);
            if (!p.getAbilities().instabuild) p.getInventory().add(new ItemStack(SurfMod.zoneItem(kind)));
            Platform.toPlayer(p, SurfNet.ZoneInfo.none("Zone removed"));
            return;
        }
        boolean sizeOk = ok(e.sizeX()) && ok(e.height()) && ok(e.sizeZ());
        boolean trackOk = e.track() >= Zone.MAIN && e.track() <= Zone.MAX_TRACK;
        boolean indexOk = kind == ZoneBlock.Kind.CHECKPOINT ? e.index() >= 1 && e.index() <= MAX_INDEX
            : kind != ZoneBlock.Kind.RESET || e.index() == Zone.TO_DEST || e.index() == Zone.TO_CHECKPOINT;
        if (!sizeOk || !trackOk || !indexOk || !Float.isFinite(e.yaw())) {
            reply(p, old, String.format(Locale.ROOT, "Not allowed: sizes %s to %s, tracks up to %d, checkpoints 1 to %d.",
                MIN_SIZE, MAX_SIZE, Zone.MAX_TRACK, MAX_INDEX));
            return;
        }
        if (kind == ZoneBlock.Kind.RESET && ZoneBlocks.start(level, e.sendsTo()).isEmpty()) {
            reply(p, old, e.sendsTo() == Zone.MAIN ? "There's no start zone to send you to." : Zone.trackName(e.sendsTo()) + " has no start zone.");
            return;
        }
        V3 m = marker(old);
        double[] b = {m.x - e.sizeX() / 2, m.y, m.z - e.sizeZ() / 2, m.x + e.sizeX() / 2, m.y + e.height(), m.z + e.sizeZ() / 2};
        float yaw = net.minecraft.util.Mth.wrapDegrees(e.yaw());
        int track = kind == ZoneBlock.Kind.RESET ? Zone.MAIN : e.track();
        String[] note = {""};
        Zone[] made = new Zone[1];
        // Screen edits keep the bottom centre: one zone's run of clicks is one undo step.
        Builder.zoneEdit(p, "edit " + marker(old), () -> {
            // A start keeps its resets: replaced in place on its own track (make finds it), only removed first when it
            // moves to another track. Others are removed first, and a checkpoint taking a number in use swaps with it.
            if (kind != ZoneBlock.Kind.START || track != old.track()) ServerSurf.removeZones(level, e.ref()::matches);
            if (kind == ZoneBlock.Kind.START && track != old.track() && ZoneBlocks.start(level, track).isPresent()) {
                note[0] = "Replaced " + (track == Zone.MAIN ? "the main" : Zone.trackName(track) + "'s") + " start.";
            }
            if (kind == ZoneBlock.Kind.CHECKPOINT && (e.index() != old.index() || track != old.track())) {
                note[0] = swapCheckpoint(level, track, e.index(), track == old.track() ? old.index() : ZoneBlocks.nextCheckpoint(level, track));
            }
            // Before make: the old block's removal takes the zones over it.
            clearBlockUnder(level, old);
            made[0] = ZoneBlocks.make(level, b, kind, yaw, track, e.sendsTo(),
                kind == ZoneBlock.Kind.CHECKPOINT || kind == ZoneBlock.Kind.RESET ? e.index() : -1,
                kind == ZoneBlock.Kind.START && track == old.track() ? old : null);
            return true;
        });
        reply(p, made[0], note[0]);
    }

    private static boolean ok(double size) {
        return size >= MIN_SIZE && size <= MAX_SIZE;
    }

    /** Gives the checkpoint on this track numbered index (if any) the number free instead; a note saying so. */
    private static String swapCheckpoint(ServerLevel level, int track, int index, int free) {
        Optional<Zone> other = ServerSurf.zones(level.dimension()).stream()
            .filter(z -> z.kind() == Zone.Kind.CHECKPOINT && z.track() == track && z.index() == index).findFirst();
        if (other.isEmpty()) return "";
        Zone o = other.get();
        ServerSurf.removeZones(level, z -> z == o);
        ServerSurf.addZones(level, java.util.List.of(new Zone(o.group(), o.minX(), o.minY(), o.minZ(), o.maxX(), o.maxY(), o.maxZ(), o.destX(),
            o.destY(), o.destZ(), o.yaw(), o.kind(), free, o.shapes(), o.filter(), o.track())));
        return "Swapped numbers with checkpoint " + index + " (now " + free + ").";
    }

    /** An older build's zone block under the zone (invisible now) goes with it. */
    private static void clearBlockUnder(ServerLevel level, Zone z) {
        BlockPos pos = ZoneBlocks.blockUnder(level, z);
        if (pos != null) level.setBlock(pos, Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
    }

    private static void reply(ServerPlayer p, Zone z, String note) {
        int sendsTo = z.kind() == Zone.Kind.TELEPORT ? ZoneBlocks.sendsTo(p.level(), z) : SurfNet.ZoneInfo.NO_TRACK;
        Platform.toPlayer(p, new SurfNet.ZoneInfo(true, SurfNet.ZoneRef.of(z), z.track(), z.index(), z.yaw(), sendsTo, note));
    }
}
