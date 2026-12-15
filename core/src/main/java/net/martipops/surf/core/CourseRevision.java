package net.martipops.surf.core;

import java.util.Collection;
import java.util.Locale;

/**
 * Which layout a built course is: a fingerprint of everything a run there meets, its brushes (sides, and whether
 * they're solid) and its zones (every field). A built course's times, runs and ghosts are kept per revision, so a
 * course rebuilt longer starts a board of its own and never inherits a personal best from the old layout; build the
 * old layout again (or undo back to it) and its board is there again.
 *
 * Order and ids don't count (a reloaded world gives brushes new ids and may list them in another order); neither do
 * colours, textures or brush groups (a hand-built brush and the same generated one are the same wall). Values are
 * taken exactly: the files keep doubles, so a world gives the same revision after a restart.
 */
public final class CourseRevision {
    /** Hex digits of the fingerprint a revision is named by (48 bits). */
    public static final int DIGITS = 12;
    private static final long MASK = (1L << (DIGITS * 4)) - 1;
    /** Per kind of thing, a different seed: a brush and a zone with the same numbers aren't the same thing. */
    private static final long BRUSH_SEED = 0x6272757368L, ZONE_SEED = 0x7a6f6e65L, BLOCK_SEED = 0x626c6f636bL, CELL_SEED = 0x63656c6cL;

    private CourseRevision() {}

    /** The revision of a course made of these brushes and zones: DIGITS lower-case hex digits. */
    public static String of(Collection<Brush> brushes, Collection<Zone> zones) {
        return of(brushes, zones, 0);
    }

    /**
     * As of, with the world's own blocks near the course in it too: blocks, the xor of cell over every block whose
     * collision changed there since the course was begun (0: none), kept as blocks change. A change and its undo
     * cancel, so the revision comes back with the layout.
     */
    public static String of(Collection<Brush> brushes, Collection<Zone> zones, long blocks) {
        return name(layout(brushes, zones), blocks);
    }

    /** A revision from a layout (layout(brushes, zones), worked out once per layout) and its blocks (see of). */
    public static String name(long layout, long blocks) {
        long all = layout;
        if (blocks != 0) all ^= mix(BLOCK_SEED ^ blocks);
        return String.format(Locale.ROOT, "%0" + DIGITS + "x", mix(all) & MASK);
    }

    /** The brushes and zones' part of a revision: the costly part, the same until one changes. */
    public static long layout(Collection<Brush> brushes, Collection<Zone> zones) {
        // A sum and an xor of each thing's own mix: order-free, and a thing twice isn't the same as it once.
        long sum = 0, xor = 0;
        for (Brush b : brushes) {
            long h = mix(BRUSH_SEED ^ (b.solid ? 1 : 0));
            for (double v : b.sides) h = mix(h ^ Double.doubleToLongBits(v));
            sum += h;
            xor ^= mix(h + 1);
        }
        for (Zone z : zones) {
            long h = zone(z);
            sum += h;
            xor ^= mix(h + 1);
        }
        return sum ^ mix(xor) ^ brushes.size() ^ ((long) zones.size() << 32);
    }

    /**
     * One block's part in a revision's blocks: its position (packed, as Minecraft's BlockPos.asLong) and its collision
     * boxes (minX, minY, minZ, maxX, maxY, maxZ each, in the block); 0 with none, so air and a flower are the same.
     */
    public static long cell(long pos, double[] boxes) {
        if (boxes.length == 0) return 0;
        long h = mix(CELL_SEED ^ pos);
        for (double v : boxes) h = mix(h ^ Double.doubleToLongBits(v));
        return h == 0 ? 1 : h;
    }

    private static long zone(Zone z) {
        long h = mix(ZONE_SEED ^ z.kind().ordinal());
        for (double v : new double[] {z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ()}) {
            h = mix(h ^ Double.doubleToLongBits(v));
        }
        h = mix(h ^ Float.floatToIntBits(z.yaw()));
        h = mix(h ^ z.index());
        h = mix(h ^ z.track());
        h = mix(h ^ z.filter().ordinal());
        for (double[] s : z.shapes()) {
            h = mix(h ^ s.length);
            for (double v : s) h = mix(h ^ Double.doubleToLongBits(v));
        }
        return h;
    }

    /** SplitMix64's finaliser: every input bit moves about half the output bits. */
    private static long mix(long x) {
        x = (x ^ (x >>> 30)) * 0xbf58476d1ce4e5b9L;
        x = (x ^ (x >>> 27)) * 0x94d049bb133111ebL;
        return x ^ (x >>> 31);
    }
}
