package net.martipops.surf.core.replay;

import java.util.List;

/**
 * Lines one run up against another by place, not by time (the replay viewer's compare): for each frame of run A,
 * the point of run B's path nearest to where A is, as a fractional frame of B (PlaceMatcher), both in blocks at their
 * own scales. gap(i) is then how much later A got there than B did, both counted from their own start frames; NaN
 * where A is off B's line (no honest answer there).
 */
public final class RunCompare {
    /** How far along B the matcher looks when it has lost the line: this many seconds ahead. */
    public static final double AHEAD_SECONDS = 2;
    /**
     * Two runs whose starts (their first timed frames) are farther apart than this, in blocks, aren't on the same
     * placement of the course (it was moved, or it's another map of the same name): they aren't compared.
     */
    public static final double SAME_PLACE_BLOCKS = 16;

    private final double[] match;
    private final boolean[] on;
    private final double rateA, rateB;
    private final int startA, startB;

    private RunCompare(double[] match, boolean[] on, double rateA, double rateB, int startA, int startB) {
        this.match = match;
        this.on = on;
        this.rateA = rateA;
        this.rateB = rateB;
        this.startA = startA;
        this.startB = startB;
    }

    /** Frames of b searched ahead when the line is lost: AHEAD_SECONDS at b's rate. */
    public static int ahead(RunReplay b) {
        return Math.max(1, (int) Math.ceil(AHEAD_SECONDS * b.header().tickRate()));
    }

    /** A run's scale (blocks per unit): its history info's, or 1 for a recording without one (positions in blocks). */
    public static double scale(RunReplay r) {
        return r.info() == null ? 1 : r.info().blocksPerUnit();
    }

    /** Where a run's frame i is, in blocks. */
    public static double[] blocks(RunReplay r, int i) {
        RunReplay.Frame f = r.frames().get(i);
        double s = scale(r);
        return new double[] {f.x() * s, f.y() * s, f.z() * s};
    }

    /** Why a and b can't be compared (they don't start in the same place), or null. */
    public static String problem(RunReplay a, RunReplay b) {
        double[] p = blocks(a, clamp(a.header().startFrame(), a.frames().size()));
        double[] q = blocks(b, clamp(b.header().startFrame(), b.frames().size()));
        double d = Math.sqrt((p[0] - q[0]) * (p[0] - q[0]) + (p[1] - q[1]) * (p[1] - q[1]) + (p[2] - q[2]) * (p[2] - q[2]));
        if (d > SAME_PLACE_BLOCKS) return String.format(java.util.Locale.ROOT, "the two runs start %.0f blocks apart: not the same course placement", d);
        return null;
    }

    /** Matches every frame of a to b. Before a's start frame, frames pair up by count from the two starts. */
    public static RunCompare of(RunReplay a, RunReplay b) {
        List<RunReplay.Frame> fa = a.frames(), fb = b.frames();
        int sa = clamp(a.header().startFrame(), fa.size()), sb = clamp(b.header().startFrame(), fb.size());
        PlaceMatcher m = new PlaceMatcher(fb, scale(b), sb, ahead(b), PlaceMatcher.marks(b));
        double[] match = new double[fa.size()];
        boolean[] on = new boolean[fa.size()];
        for (int i = 0; i < fa.size(); i++) {
            if (i < sa) {
                match[i] = clamp(sb - (sa - i), fb.size());
                continue;
            }
            double[] p = blocks(a, i);
            match[i] = m.next(p[0], p[1], p[2]);
            on[i] = m.matched();
        }
        return new RunCompare(match, on, a.header().tickRate(), b.header().tickRate(), sa, sb);
    }

    /** B's fractional frame matched to A's frame i (where it last was, if A is off B's line there). */
    public double match(int i) {
        return match[Math.max(0, Math.min(match.length - 1, i))];
    }

    /** Whether A's frame i is on B's line (a timed frame within PlaceMatcher.FAR_BLOCKS of it). */
    public boolean matched(int i) {
        return on[Math.max(0, Math.min(on.length - 1, i))];
    }

    /** Seconds A is behind B at A's frame i (negative: ahead), each from its own start; NaN off B's line or before A's start. */
    public double gap(int i) {
        int k = Math.max(0, Math.min(match.length - 1, i));
        if (!on[k]) return Double.NaN;
        return (k - startA) / rateA - (match[k] - startB) / rateB;
    }

    /**
     * The last checkpoint a run had passed at frame i: its index, its time (seconds from the start), and how much later
     * than other it was there (seconds; negative: earlier; NaN if other has no such split, or there's no other).
     */
    public record SplitAt(int index, double seconds, double delta) {}

    /**
     * The last split of a passed by frame i (its timer's step k is frame startFrame + k - 1), against other's split of
     * the same checkpoint; null before a's first split. other may be null. Times are the timer's own (a clipped
     * attempt's splits plus what it lost from its start). Checkpoint numbers are per track, so there's a delta only
     * when both runs record their track (format 3) and it's the same one.
     */
    public static SplitAt splitAt(RunReplay a, RunReplay other, int i) {
        long step = (long) i - a.header().startFrame() + 1;
        RunReplay.Split last = null;
        for (RunReplay.Split s : a.splits()) if (s.ticks() <= step && (last == null || s.ticks() >= last.ticks())) last = s;
        if (last == null) return null;
        double seconds = (last.ticks() + clipped(a)) / a.header().tickRate();
        double delta = Double.NaN;
        if (other != null && sameTrack(a, other)) {
            for (RunReplay.Split s : other.splits()) {
                if (s.index() == last.index()) delta = seconds - (s.ticks() + clipped(other)) / other.header().tickRate();
            }
        }
        return new SplitAt(last.index(), seconds, delta);
    }

    /** Whether both runs are known to be on the same track (format 3 history; else their checkpoints can't be matched). */
    public static boolean sameTrack(RunReplay a, RunReplay b) {
        return a.info() != null && b.info() != null && a.info().placed() && b.info().placed() && a.info().track() == b.info().track();
    }

    /** The steps a run lost from its start (0 if none or not recorded). */
    private static long clipped(RunReplay r) {
        return r.info() != null && r.info().placed() ? r.info().clipped() : 0;
    }

    private static int clamp(int i, int n) {
        return Math.max(0, Math.min(n - 1, i));
    }
}
