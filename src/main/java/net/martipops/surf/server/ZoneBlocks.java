package net.martipops.surf.server;

import java.util.Locale;
import java.util.Optional;
import net.martipops.surf.ZoneBlock;
import net.martipops.surf.core.Zone;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * The zones that zone items (ZoneBuilder) and the zone blocks of older builds make: a box (ZONE_HALF each way,
 * ZONE_HEIGHT tall, unless the zone screen resized it), saved with the level's other zones. One start and one finish
 * per track (a new one replaces the old, as /surf zone does); checkpoints are numbered in the order they're placed;
 * a reset zone sends you to a track's start (moving that start re-aims the resets aimed at it; without a start a
 * reset makes no zone, and says so).
 */
public final class ZoneBlocks {
    /** The zone's box: this far each way from its bottom centre, and this tall (blocks). */
    public static final double ZONE_HALF = 2.5, ZONE_HEIGHT = 4;
    /** Two boxes or places this close are the same. */
    private static final double SAME = 1e-6;
    private static final double CENTRE = 0.5;

    private ZoneBlocks() {}

    public static Zone.Kind zoneKind(ZoneBlock.Kind k) {
        return switch (k) {
            case START -> Zone.Kind.START;
            case FINISH -> Zone.Kind.END;
            case CHECKPOINT -> Zone.Kind.CHECKPOINT;
            case RESET -> Zone.Kind.TELEPORT;
        };
    }

    /** The zone item kind that makes zones of this kind, or null (pushes). */
    public static ZoneBlock.Kind itemKind(Zone.Kind k) {
        return switch (k) {
            case START -> ZoneBlock.Kind.START;
            case END -> ZoneBlock.Kind.FINISH;
            case CHECKPOINT -> ZoneBlock.Kind.CHECKPOINT;
            case TELEPORT -> ZoneBlock.Kind.RESET;
            case PUSH -> null;
        };
    }

    /** The default box with this bottom centre: minX, minY, minZ, maxX, maxY, maxZ. */
    public static double[] box(double cx, double y, double cz) {
        return new double[] {cx - ZONE_HALF, y, cz - ZONE_HALF, cx + ZONE_HALF, y + ZONE_HEIGHT, cz + ZONE_HALF};
    }

    /** A zone block's box: the default box on its top. */
    public static double[] box(BlockPos pos) {
        return box(pos.getX() + CENTRE, pos.getY() + 1, pos.getZ() + CENTRE);
    }

    private static boolean at(Zone z, double[] b) {
        return Math.abs(z.minX() - b[0]) < SAME && Math.abs(z.minY() - b[1]) < SAME && Math.abs(z.minZ() - b[2]) < SAME
            && Math.abs(z.maxX() - b[3]) < SAME && Math.abs(z.maxY() - b[4]) < SAME && Math.abs(z.maxZ() - b[5]) < SAME;
    }

    /** The zone of this kind with this box, if there is one. */
    public static Optional<Zone> zoneAt(ServerLevel level, double[] b, ZoneBlock.Kind kind) {
        Zone.Kind zk = zoneKind(kind);
        return ServerSurf.zones(level.dimension()).stream().filter(z -> z.kind() == zk && at(z, b)).findFirst();
    }

    /** The zone this block made, if it's there. */
    public static Optional<Zone> zoneOf(ServerLevel level, BlockPos pos, ZoneBlock.Kind kind) {
        return zoneAt(level, box(pos), kind);
    }

    /** A zone block is in place (placed, or placed again with the placer's facing): its zone, made or remade. */
    public static void placed(ServerLevel level, BlockPos pos, ZoneBlock.Kind kind, float yaw) {
        Zone made = make(level, box(pos), kind, yaw, Zone.MAIN, Zone.MAIN, -1);
        if (made == null) tell(level, pos, "No start zone yet: place a Start Zone, then this reset again");
    }

    /**
     * Makes a zone of this kind with this box, facing yaw, on a track (start, finish, checkpoint), replacing the one
     * of that kind already there with that box. A checkpoint takes index if it's 1 or more, else keeps the number of
     * the one it replaces, else the track's next. A reset sends you to the start of track sendsTo (index
     * Zone.TO_CHECKPOINT: to your run's last checkpoint first). Null when a reset
     * has no start to send you to (nothing is made). A start that moves takes the resets aimed at it along.
     */
    public static Zone make(ServerLevel level, double[] b, ZoneBlock.Kind kind, float yaw, int track, int sendsTo, int index) {
        return make(level, b, kind, yaw, track, sendsTo, index, null);
    }

    /** As make; a new start takes the resets aimed at replacing along (null: at the track's start now). */
    public static Zone make(ServerLevel level, double[] b, ZoneBlock.Kind kind, float yaw, int track, int sendsTo, int index, Zone replacing) {
        double cx = (b[0] + b[3]) / 2, y = b[1], cz = (b[2] + b[5]) / 2;
        Zone.Kind zk = zoneKind(kind);
        Zone made;
        switch (kind) {
            case START, FINISH -> {
                Optional<Zone> old = kind != ZoneBlock.Kind.START ? Optional.empty() : replacing != null ? Optional.of(replacing) : start(level, track);
                made = new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5], cx, y, cz, yaw, zk, 0).withTrack(track);
                ServerSurf.setTimerZone(level, made, true);
                if (kind == ZoneBlock.Kind.START) reaimResets(level, old.orElse(null), made);
            }
            case CHECKPOINT -> {
                int n = index >= 1 ? index : zoneAt(level, b, kind).filter(z -> z.track() == track).map(Zone::index)
                    .orElseGet(() -> nextCheckpoint(level, track));
                made = new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5], cx, y, cz, yaw, zk, n).withTrack(track);
                ServerSurf.setTimerZone(level, made, true);
            }
            case RESET -> {
                Optional<Zone> start = start(level, sendsTo);
                if (start.isEmpty()) return null;
                ServerSurf.removeZones(level, z -> z.kind() == Zone.Kind.TELEPORT && z.group() == 0 && at(z, b));
                Zone s = start.get();
                // index: TO_CHECKPOINT sends you to your run's last checkpoint first; else (or -1) to the start.
                made = new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5], s.destX(), s.destY(), s.destZ(), s.yaw(), Zone.Kind.TELEPORT,
                    index == Zone.TO_CHECKPOINT ? Zone.TO_CHECKPOINT : Zone.TO_DEST);
                ServerSurf.addZones(level, java.util.List.of(made));
            }
            default -> throw new IllegalStateException();
        }
        return made;
    }

    /** The number after the highest checkpoint on this track. */
    public static int nextCheckpoint(ServerLevel level, int track) {
        return ServerSurf.zones(level.dimension()).stream()
            .filter(z -> z.group() == net.martipops.surf.core.Tracks.BUILT && z.kind() == Zone.Kind.CHECKPOINT && z.track() == track)
            .mapToInt(Zone::index).max().orElse(0) + 1;
    }

    /** Whether a loaded map has timer zones on this track (any group above 0): it's the map's, not the builder's. */
    public static boolean mapsTrack(ServerLevel level, int track) {
        return ServerSurf.zones(level.dimension()).stream().anyMatch(z -> z.group() > 0 && z.timer() && z.track() == track);
    }

    /**
     * The track a zone item's new zone goes on, or NO_TRACK (every one taken). A zone placed never replaces one: a
     * Start or Finish goes on the first track (main, then the bonuses) that has none of its kind and isn't a map's,
     * so the second Start beside a main route is Bonus 1's and the route keeps working (its settings move it). A
     * Checkpoint goes on the first track, not a map's, with a start the builder placed (else the first not a map's).
     */
    public static int placingTrack(ServerLevel level, ZoneBlock.Kind kind) {
        Zone.Kind zk = zoneKind(kind);
        for (int t = Zone.MAIN; t <= Zone.MAX_TRACK; t++) {
            if (mapsTrack(level, t)) continue;
            int track = t;
            boolean taken = ServerSurf.zones(level.dimension()).stream().anyMatch(z -> z.kind() == zk && z.track() == track);
            if (kind == ZoneBlock.Kind.CHECKPOINT ? builtStart(level, t) : !taken) return t;
        }
        if (kind != ZoneBlock.Kind.CHECKPOINT) return NO_TRACK;
        for (int t = Zone.MAIN; t <= Zone.MAX_TRACK; t++) if (!mapsTrack(level, t)) return t;
        return NO_TRACK;
    }

    public static final int NO_TRACK = -1;

    /** The track a new reset sends you to: the first with a start the builder placed, else the main one. */
    public static int resetTarget(ServerLevel level) {
        for (int t = Zone.MAIN; t <= Zone.MAX_TRACK; t++) if (builtStart(level, t)) return t;
        return Zone.MAIN;
    }

    private static boolean builtStart(ServerLevel level, int track) {
        return ServerSurf.zones(level.dimension()).stream().anyMatch(z -> z.kind() == Zone.Kind.START && z.group() == 0 && z.track() == track);
    }

    /**
     * The builder's resets that send you to this start and to no other (a start where another one is keeps them):
     * they go with it when it's removed, or they'd send you on to where it was.
     */
    public static java.util.List<Zone> aimedAt(ServerLevel level, Zone start) {
        java.util.List<Zone> all = ServerSurf.zones(level.dimension());
        boolean another = all.stream().anyMatch(z -> z != start && z.kind() == Zone.Kind.START && sameDest(z, start));
        if (another) return java.util.List.of();
        return all.stream().filter(z -> z.kind() == Zone.Kind.TELEPORT && z.group() == 0 && sameDest(z, start)).toList();
    }

    /** A zone block is gone: its zone goes with it (a reset zone's, too; a start's resets, see aimedAt). */
    public static void removed(ServerLevel level, BlockPos pos, ZoneBlock.Kind kind) {
        double[] b = box(pos);
        Zone.Kind zk = zoneKind(kind);
        java.util.List<Zone> gone = ServerSurf.zones(level.dimension()).stream().filter(z -> z.kind() == zk && z.group() == 0 && at(z, b)).toList();
        java.util.List<Zone> resets = new java.util.ArrayList<>();
        for (Zone z : gone) if (z.kind() == Zone.Kind.START) resets.addAll(aimedAt(level, z));
        ServerSurf.removeZones(level, z -> gone.contains(z) || resets.contains(z));
    }

    /** The start of this track, if there is one. */
    public static Optional<Zone> start(ServerLevel level, int track) {
        return ServerSurf.zones(level.dimension()).stream().filter(z -> z.kind() == Zone.Kind.START && z.track() == track).findFirst();
    }

    /** The track whose start a reset sends you to, or -1 (none: its start moved away or went). */
    public static int sendsTo(ServerLevel level, Zone reset) {
        for (Zone z : ServerSurf.zones(level.dimension())) if (z.kind() == Zone.Kind.START && sameDest(z, reset)) return z.track();
        return -1;
    }

    private static boolean sameDest(Zone a, Zone b) {
        return Math.abs(a.destX() - b.destX()) < SAME && Math.abs(a.destY() - b.destY()) < SAME && Math.abs(a.destZ() - b.destZ()) < SAME;
    }

    /**
     * A start was made: the resets aimed at the start it replaced follow it, and (main track) so do the reset blocks
     * of older builds, which always sent you to the start.
     */
    private static void reaimResets(ServerLevel level, Zone old, Zone start) {
        java.util.function.Predicate<Zone> follows = z -> z.kind() == Zone.Kind.TELEPORT && z.group() == 0
            && (old != null && sameDest(z, old) || start.track() == Zone.MAIN && isResetBlockZone(level, z));
        java.util.List<Zone> aimed = new java.util.ArrayList<>();
        for (Zone z : ServerSurf.zones(level.dimension())) {
            if (follows.test(z)) aimed.add(new Zone(0, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), start.destX(), start.destY(),
                start.destZ(), start.yaw(), Zone.Kind.TELEPORT, z.index()));
        }
        if (aimed.isEmpty()) return;
        ServerSurf.removeZones(level, follows);
        ServerSurf.addZones(level, aimed);
    }

    /** The zone sits over a reset zone block (its box is that block's). */
    private static boolean isResetBlockZone(ServerLevel level, Zone z) {
        BlockPos pos = BlockPos.containing(z.minX() + ZONE_HALF, z.minY() - 1, z.minZ() + ZONE_HALF);
        return level.getBlockState(pos).getBlock() instanceof ZoneBlock zb && zb.kind() == ZoneBlock.Kind.RESET && at(z, box(pos));
    }

    /** The zone block of an older build under a zone made by it, or null. */
    public static BlockPos blockUnder(ServerLevel level, Zone z) {
        BlockPos pos = BlockPos.containing((z.minX() + z.maxX()) / 2, z.minY() - 1, (z.minZ() + z.maxZ()) / 2);
        ZoneBlock.Kind k = itemKind(z.kind());
        return k != null && level.getBlockState(pos).getBlock() instanceof ZoneBlock zb && zb.kind() == k && at(z, box(pos)) ? pos : null;
    }

    private static void tell(ServerLevel level, BlockPos pos, String text) {
        var p = level.getNearestPlayer(pos.getX() + CENTRE, pos.getY(), pos.getZ() + CENTRE, TELL_REACH, false);
        if (p != null) p.sendOverlayMessage(Component.literal(String.format(Locale.ROOT, "%s", text)));
    }

    private static final double TELL_REACH = 8;
}
