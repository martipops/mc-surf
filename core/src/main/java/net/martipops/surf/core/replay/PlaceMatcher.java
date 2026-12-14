package net.martipops.surf.core.replay;

import java.util.List;

/**
 * Follows a position along a recorded path, one step at a time, in blocks (each run at its own scale, so runs at
 * different scales line up). Each call walks from where the last match was (one frame on) to the nearest point of
 * the path: down the distance along the path, forward or back, to the first local minimum. That keeps to the right
 * part of the path where it crosses itself or passes a spot twice, which a plain nearest-point search a few seconds
 * ahead doesn't. When that point is more than FAR_BLOCKS away (a teleport, a different line), it looks for the nearest
 * point in a window ahead instead; if that's far too, the position is off the path: the match holds, and matched()
 * says no. RunCompare lines up whole runs with it; the history ghost a live run.
 */
public final class PlaceMatcher {
    /** Farther than this from the path (blocks), a position isn't on it. */
    public static final double FAR_BLOCKS = 4;
    /** A few frames back are allowed (a slower run lingers). */
    public static final int BACK_FRAMES = 4;
    /**
     * A step longer than this (blocks) is a jump even without a teleport mark (a recording without marks): no move
     * covers it in one step (3500 u/s is about 1.3 blocks a step at 40 u a block and 66.67 steps/s, 35 at 10 u a
     * block and 10 steps/s). Shorter jumps are known only by their marks.
     */
    public static final double JUMP_BLOCKS = 32;

    private final List<RunReplay.Frame> path;
    private final double scale;
    private final int start, ahead;
    /** cut[k]: the step from frame k - 1 to frame k is a jump (a teleport), not a path anyone travelled. */
    private final boolean[] cut;
    private int j;
    private boolean first = true, matched;
    private double distance = Double.NaN;

    /**
     * path: the recorded frames, at scale blocks per unit; start: where matching begins (its run's start frame);
     * ahead: frames searched on when the walk finds nothing near, and the most the walk goes in one call (so a miss
     * costs a bounded amount of work).
     */
    public PlaceMatcher(List<RunReplay.Frame> path, double scale, int start, int ahead) {
        this(path, scale, start, ahead, null);
    }

    /** As above, with each frame's marks (Marks.TELEPORT cuts the path before that frame), or null for none. */
    public PlaceMatcher(List<RunReplay.Frame> path, double scale, int start, int ahead, int[] marks) {
        if (path.isEmpty()) throw new IllegalArgumentException("an empty path");
        if (!(scale > 0) || !Double.isFinite(scale)) throw new IllegalArgumentException("bad scale " + scale);
        this.path = path;
        this.scale = scale;
        this.start = Math.max(0, Math.min(path.size() - 1, start));
        this.ahead = Math.max(1, ahead);
        this.j = this.start;
        cut = new boolean[path.size()];
        for (int k = 1; k < path.size(); k++) {
            boolean marked = marks != null && k < marks.length && (marks[k] & net.martipops.surf.core.Marks.TELEPORT) != 0;
            cut[k] = marked || Math.sqrt(between(k - 1, k)) > JUMP_BLOCKS;
        }
    }

    /** A run's marks, frame by frame (none for a recording without extras). */
    public static int[] marks(RunReplay r) {
        if (r.extras() == null) return null;
        int[] m = new int[r.extras().size()];
        for (int i = 0; i < m.length; i++) m[i] = r.extras().get(i).marks();
        return m;
    }

    /** Whether the step into frame k is a jump (a teleport): nothing between k - 1 and k was travelled. */
    public boolean cutBefore(int k) {
        return k > 0 && k < cut.length && cut[k];
    }

    private double between(int u, int w) {
        RunReplay.Frame a = path.get(u), b = path.get(w);
        double dx = (b.x() - a.x()) * scale, dy = (b.y() - a.y()) * scale, dz = (b.z() - a.z()) * scale;
        return dx * dx + dy * dy + dz * dz;
    }

    /** Starts over from the start frame. */
    public void reset() {
        j = start;
        first = true;
        matched = false;
        distance = Double.NaN;
    }

    /** Whether the last position was on the path (within FAR_BLOCKS of it). */
    public boolean matched() {
        return matched;
    }

    /** How far the last position was from its match, blocks. */
    public double distance() {
        return distance;
    }

    /** The path's fractional frame nearest to (x, y, z) in blocks, moving on from the last match. */
    public double next(double x, double y, double z) {
        int from = Math.min(path.size() - 1, first ? start : j + 1);
        first = false;
        int lo = Math.max(start, j - BACK_FRAMES);
        int k = from;
        double d = dist2(x, y, z, k);
        // Down the distance along the path: forward first, else back (never before lo), never across a jump, and at
        // most ahead frames on (the window below covers farther).
        int far = Math.min(path.size() - 1, from + ahead);
        while (k + 1 <= far && !cut[k + 1] && dist2(x, y, z, k + 1) < d) d = dist2(x, y, z, ++k);
        if (k == from) while (k - 1 >= lo && !cut[k] && dist2(x, y, z, k - 1) < d) d = dist2(x, y, z, --k);
        double frac = along(x, y, z, k);
        double off = offPath(x, y, z, k, frac);
        if (off > FAR_BLOCKS) {
            // Not near where the walk leads (a teleport, a different line): the nearest point a little way ahead.
            for (int c = lo; c <= Math.min(path.size() - 1, j + ahead); c++) {
                double dc = dist2(x, y, z, c);
                if (dc < d) {
                    d = dc;
                    k = c;
                }
            }
            frac = along(x, y, z, k);
            off = offPath(x, y, z, k, frac);
        }
        matched = off <= FAR_BLOCKS;
        distance = off;
        if (!matched) return j; // off the path: the match holds where it was
        j = k;
        return k + frac;
    }

    /** How far the point is from the path at frame k + frac (between k and its neighbour), blocks. */
    private double offPath(double x, double y, double z, int k, double frac) {
        int o = frac >= 0 ? Math.min(path.size() - 1, k + 1) : Math.max(0, k - 1);
        double t = Math.abs(frac);
        RunReplay.Frame a = path.get(k), b = path.get(o);
        double px = (a.x() + (b.x() - a.x()) * t) * scale, py = (a.y() + (b.y() - a.y()) * t) * scale, pz = (a.z() + (b.z() - a.z()) * t) * scale;
        return Math.sqrt((x - px) * (x - px) + (y - py) * (y - py) + (z - pz) * (z - pz));
    }

    /**
     * Where the point falls between frame k and its neighbours, as a fraction of a frame (-1..1): its projection on
     * the segment ahead of k, or else the one behind it (never a jump's); 0 if it's beside k itself.
     */
    private double along(double x, double y, double z, int k) {
        if (k + 1 < path.size() && !cut[k + 1]) {
            double t = project(x, y, z, k, k + 1);
            if (t > 0) return Math.min(t, 1);
        }
        if (k > 0 && !cut[k]) {
            double t = project(x, y, z, k, k - 1);
            if (t > 0) return -Math.min(t, 1);
        }
        return 0;
    }

    /** The point's projection on the segment from frame u to frame w, as a fraction of it; 0 for a zero-length one. */
    private double project(double x, double y, double z, int u, int w) {
        RunReplay.Frame a = path.get(u), b = path.get(w);
        double ax = a.x() * scale, ay = a.y() * scale, az = a.z() * scale;
        double dx = b.x() * scale - ax, dy = b.y() * scale - ay, dz = b.z() * scale - az;
        double len2 = dx * dx + dy * dy + dz * dz;
        if (len2 == 0) return 0;
        return ((x - ax) * dx + (y - ay) * dy + (z - az) * dz) / len2;
    }

    private double dist2(double x, double y, double z, int k) {
        RunReplay.Frame q = path.get(k);
        double dx = x - q.x() * scale, dy = y - q.y() * scale, dz = z - q.z() * scale;
        return dx * dx + dy * dy + dz * dz;
    }
}
