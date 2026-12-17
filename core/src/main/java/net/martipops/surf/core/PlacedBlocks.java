package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * The world blocks a map put in (its hint signs and the blocks under them), each with what stood there before, so
 * taking the map away puts that back: never air over a block the mod didn't place. A spot someone else changes
 * afterwards (broke the sign, built their own there) is left alone, so removal never touches their block.
 *
 * Crash-safe by order, not by the chunk (which is saved later than this file): an entry is written before its block
 * is set, and the live world and the disk are told apart. A spot whose map went ({@link State#REMOVED}) or that
 * someone else changed ({@link State#LEFT}) stays written down until a start, the only time the world is known to be
 * what's on disk, sees it: one still holding the mod's block there is restored again (removed) or the map's again
 * (left), and one that doesn't is done with.
 *
 * Saved one per line: {@code group x y z kind was}, kind {@code sign} or {@code support} ({@code removed-} or
 * {@code left-} before it), was a block state as Minecraft writes it (no spaces). Lines from before (group x y z 0|1:
 * a sign, and 1 for a support under it, both put into air) still read.
 */
public final class PlacedBlocks {
    /** What the mod put at a spot. */
    public enum Kind { SIGN, SUPPORT }

    /** Where an entry stands. */
    public enum State {
        /** The map's block, in the world now. */
        LIVE,
        /** The map went and the spot was restored in the world; a start makes sure the disk has it. */
        REMOVED,
        /** Someone else's block is there now (or the spot is theirs to keep); a start makes sure the disk has it. */
        LEFT
    }

    /** A block the mod put in for a map's group, the state that was there before, and where it stands. */
    public record Placed(int group, int x, int y, int z, Kind kind, String was, State state) {
        public Placed(int group, int x, int y, int z, Kind kind, String was) {
            this(group, x, y, z, kind, was, State.LIVE);
        }

        public boolean removed() {
            return state == State.REMOVED;
        }

        Placed in(State s) {
            return new Placed(group, x, y, z, kind, was, s);
        }
    }

    /** What stood in a spot a line from before this file kept the old state: air (only air was built over then). */
    public static final String AIR = "minecraft:air";
    private static final String REMOVED = "removed-", LEFT = "left-";

    private final Map<Long, Placed> byPos = new LinkedHashMap<>();

    public boolean isEmpty() {
        return byPos.isEmpty();
    }

    public int size() {
        return byPos.size();
    }

    /** The highest group with a block here (in any state), or 0. */
    public int maxGroup() {
        int g = 0;
        for (Placed p : byPos.values()) g = Math.max(g, p.group);
        return g;
    }

    /** Remembers a placed block (one per spot: a later one there replaces it, in any state). */
    public void add(Placed p) {
        byPos.put(key(p.x, p.y, p.z), p);
    }

    /** What the mod put at this spot (in any state), or null. */
    public Placed at(int x, int y, int z) {
        return byPos.isEmpty() ? null : byPos.get(key(x, y, z));
    }

    /** Forgets the spot (a start saw what it holds on disk, or it never went in); whether it was remembered. */
    public boolean forget(int x, int y, int z) {
        return byPos.remove(key(x, y, z)) != null;
    }

    /** Puts the spot in a state (live again, removed, or left); whether it was remembered. */
    public boolean set(int x, int y, int z, State s) {
        Placed p = at(x, y, z);
        if (p == null) return false;
        byPos.put(key(x, y, z), p.in(s));
        return true;
    }

    /**
     * Someone else changed a live spot: it's left (removal won't touch it), kept until a start. A removed or left spot
     * stays as it is: what a start finds there decides. Whether anything changed.
     */
    public boolean leave(int x, int y, int z) {
        Placed p = at(x, y, z);
        if (p == null || p.state != State.LIVE) return false;
        byPos.put(key(x, y, z), p.in(State.LEFT));
        return true;
    }

    /**
     * Marks the groups' live blocks removed and returns them as they were (live), signs before their supports (a sign
     * comes off before what it stands on), each kind in the order they were put in.
     */
    public List<Placed> take(IntPredicate groups) {
        List<Placed> out = new ArrayList<>();
        for (Kind k : Kind.values()) {
            for (Placed p : byPos.values()) if (p.kind == k && p.state == State.LIVE && groups.test(p.group)) out.add(p);
        }
        for (Placed p : out) byPos.put(key(p.x, p.y, p.z), p.in(State.REMOVED));
        return out;
    }

    /** What a start has to look at: the removed and left spots, signs before supports. */
    public List<Placed> pending() {
        List<Placed> out = new ArrayList<>();
        for (Kind k : Kind.values()) {
            for (Placed p : byPos.values()) if (p.kind == k && p.state != State.LIVE) out.add(p);
        }
        return out;
    }

    public String encode() {
        StringBuilder b = new StringBuilder();
        for (Placed p : byPos.values()) {
            String state = switch (p.state) {
                case LIVE -> "";
                case REMOVED -> REMOVED;
                case LEFT -> LEFT;
            };
            b.append(p.group).append(' ').append(p.x).append(' ').append(p.y).append(' ').append(p.z).append(' ')
                .append(state).append(p.kind == Kind.SIGN ? "sign" : "support").append(' ').append(p.was).append('\n');
        }
        return b.toString();
    }

    /** Reads what encode wrote, or a file from before; a line that doesn't read is skipped. */
    public static PlacedBlocks decode(List<String> lines) {
        PlacedBlocks out = new PlacedBlocks();
        for (String line : lines) {
            String[] f = line.trim().split("\\s+");
            try {
                if (f.length == OLD_FIELDS && (f[4].equals("0") || f[4].equals("1"))) {
                    int g = Integer.parseInt(f[0]), x = Integer.parseInt(f[1]), y = Integer.parseInt(f[2]), z = Integer.parseInt(f[3]);
                    if (f[4].equals("1")) out.add(new Placed(g, x, y - 1, z, Kind.SUPPORT, AIR));
                    out.add(new Placed(g, x, y, z, Kind.SIGN, AIR));
                } else if (f.length == FIELDS) {
                    State s = f[4].startsWith(REMOVED) ? State.REMOVED : f[4].startsWith(LEFT) ? State.LEFT : State.LIVE;
                    String kind = switch (s) {
                        case LIVE -> f[4];
                        case REMOVED -> f[4].substring(REMOVED.length());
                        case LEFT -> f[4].substring(LEFT.length());
                    };
                    Kind k = switch (kind) {
                        case "sign" -> Kind.SIGN;
                        case "support" -> Kind.SUPPORT;
                        default -> null;
                    };
                    if (k == null) continue;
                    out.add(new Placed(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), k, f[5], s));
                }
            } catch (NumberFormatException e) {
                // skipped
            }
        }
        return out;
    }

    /** Minecraft's BlockPos packing is not needed: any one-to-one key over the world's range does. */
    private static long key(int x, int y, int z) {
        return ((long) x & MASK_26) << SHIFT_X | ((long) z & MASK_26) << SHIFT_Z | ((long) y & MASK_12);
    }

    private static final int OLD_FIELDS = 5, FIELDS = 6;
    private static final long MASK_26 = (1L << 26) - 1, MASK_12 = (1L << 12) - 1;
    private static final int SHIFT_Z = 12, SHIFT_X = 38;
}
