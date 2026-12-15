package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The world's own blocks a built course is made of, as part of its revision (CourseRevision.of's blocks). The course's
 * blocks are those in the chunk sections (16 cubed) near its built zones and ramps: each one's box, MARGIN blocks out,
 * and the sections that touches (two builds far apart cover their own neighbourhoods, never the gap between). A
 * collision change in a covered section goes into the ledger (an xor of CourseRevision.cell, so a change and its undo
 * cancel); one elsewhere is no course's.
 *
 * A section that was covered and left (its zone or ramp removed or moved) is still watched, for whether its collision
 * changes while it's no course's: if it does, a layout built again over it mustn't get its old board back, so its
 * return starts a new epoch, which is in every revision from then on. A section left and back with nothing changed in
 * it, or covered throughout, was watched throughout, so building the old layout again (or undoing back to it) gets the
 * old board back. At most MAX_LEFT sections are remembered as left; past that, a new epoch is started and they're
 * forgotten (as if they'd all changed and come back). Changes while the server is off aren't seen at all.
 */
public final class CourseBlocks {
    /** How far round a built zone or ramp the world's blocks are the course's. */
    public static final int MARGIN = 16;
    /** Sections remembered as left before a new epoch is started instead. */
    public static final int MAX_LEFT = 4096;
    /** A box covering more sections than this covers only its first ones (a runaway brush). */
    public static final int MAX_SECTIONS_PER_BOX = 1 << 16;
    private static final int SECTION_SHIFT = 4;
    /** Bits per axis in a packed section key (x and z, then y), as signed values. */
    private static final int XZ_BITS = 22, Y_BITS = 20;
    private static final long XZ_MASK = (1L << XZ_BITS) - 1, Y_MASK = (1L << Y_BITS) - 1;
    /** Mixed with the ledger per epoch: epoch 0 leaves it as it is. */
    private static final long EPOCH_MIX = 0x9e3779b97f4a7c15L;

    private Set<Long> covered = new HashSet<>();
    private final Set<Long> left = new HashSet<>();
    /** Sections left whose collision changed since (a subset of left). */
    private final Set<Long> changedWhileLeft = new HashSet<>();
    /** In encode: a section left that changed since. */
    private static final String CHANGED_MARK = "!";
    private long ledger;
    private long epoch;

    /** The section key of a block. */
    public static long section(int x, int y, int z) {
        return pack(x >> SECTION_SHIFT, y >> SECTION_SHIFT, z >> SECTION_SHIFT);
    }

    private static long pack(int sx, int sy, int sz) {
        return ((sx & XZ_MASK) << (XZ_BITS + Y_BITS)) | ((sz & XZ_MASK) << Y_BITS) | (sy & Y_MASK);
    }

    /**
     * The sections near these boxes (minX, minY, minZ, maxX, maxY, maxZ each, in blocks: the built zones and ramps),
     * MARGIN out.
     */
    public static Set<Long> cover(List<double[]> boxes) {
        Set<Long> out = new HashSet<>();
        for (double[] b : boxes) {
            int x0 = (int) Math.floor(b[0]) - MARGIN >> SECTION_SHIFT, y0 = (int) Math.floor(b[1]) - MARGIN >> SECTION_SHIFT;
            int z0 = (int) Math.floor(b[2]) - MARGIN >> SECTION_SHIFT, x1 = (int) Math.floor(b[3]) + MARGIN >> SECTION_SHIFT;
            int y1 = (int) Math.floor(b[4]) + MARGIN >> SECTION_SHIFT, z1 = (int) Math.floor(b[5]) + MARGIN >> SECTION_SHIFT;
            int n = 0;
            for (int x = x0; x <= x1 && n < MAX_SECTIONS_PER_BOX; x++) {
                for (int z = z0; z <= z1 && n < MAX_SECTIONS_PER_BOX; z++) {
                    for (int y = y0; y <= y1 && n < MAX_SECTIONS_PER_BOX; y++, n++) out.add(pack(x, y, z));
                }
            }
        }
        return out;
    }

    /** Whether a block's section is the course's (see cover). */
    public boolean covers(int x, int y, int z) {
        return covered.contains(section(x, y, z));
    }

    /** A covered block's collision changed: cellChange is CourseRevision.cell before, xor after. */
    public void changed(long cellChange) {
        ledger ^= cellChange;
    }

    /** Whether a block's section was the course's and is watched for changes while it isn't (see the class). */
    public boolean watchesLeft(int x, int y, int z) {
        return left.contains(section(x, y, z));
    }

    /** A block's collision changed in a section left (watchesLeft): built over again, it's a new epoch. */
    public void changedWhileLeft(int x, int y, int z) {
        long s = section(x, y, z);
        if (left.contains(s)) changedWhileLeft.add(s);
    }

    /**
     * The course's zones and ramps changed: these sections are its now (cover). A section covered again after it
     * changed while left starts a new epoch; sections no longer covered are remembered as left. Whether the epoch moved.
     */
    public boolean cover(Set<Long> now) {
        boolean back = false;
        for (Long s : now) {
            if (covered.contains(s) || !left.remove(s)) continue;
            back |= changedWhileLeft.remove(s);
        }
        for (Long s : covered) if (!now.contains(s)) left.add(s);
        covered = now;
        if (left.size() > MAX_LEFT) {
            left.clear();
            changedWhileLeft.clear();
            back = true;
        }
        if (back) epoch++;
        return back;
    }

    /** What goes into the revision (CourseRevision.name's blocks): the ledger, in its epoch. */
    public long value() {
        return epoch == 0 ? ledger : ledger ^ (epoch * EPOCH_MIX);
    }

    public long ledger() {
        return ledger;
    }

    public long epoch() {
        return epoch;
    }

    public Set<Long> left() {
        return Set.copyOf(left);
    }

    /** One text line: ledger, epoch, then the sections left in hex (CHANGED_MARK first: changed since). */
    public String encode() {
        StringBuilder sb = new StringBuilder(Long.toHexString(ledger)).append(' ').append(Long.toHexString(epoch));
        for (Long s : new ArrayList<>(left)) {
            sb.append(' ').append(changedWhileLeft.contains(s) ? CHANGED_MARK : "").append(Long.toHexString(s));
        }
        return sb.append('\n').toString();
    }

    /**
     * Reads encode's line (what's covered is worked out from the course on load); a ledger alone (the first saves) is
     * epoch 0 with nothing left.
     */
    public static CourseBlocks decode(String line) {
        CourseBlocks b = new CourseBlocks();
        String[] p = line.trim().split("\\s+");
        if (p.length == 0 || p[0].isEmpty()) return b;
        b.ledger = Long.parseUnsignedLong(p[0], 16);
        if (p.length > 1) b.epoch = Long.parseUnsignedLong(p[1], 16);
        for (int i = 2; i < p.length; i++) {
            boolean changed = p[i].startsWith(CHANGED_MARK);
            long s = Long.parseUnsignedLong(changed ? p[i].substring(CHANGED_MARK.length()) : p[i], 16);
            b.left.add(s);
            if (changed) b.changedWhileLeft.add(s);
        }
        return b;
    }
}
