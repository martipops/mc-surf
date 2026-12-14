package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Tracks: the main course (track 0) and its bonuses (1, 2...), each with its own start, checkpoints and end. The timer
 * runs one track at a time: standing in a track's start makes it the timed one (another track's run is dropped, as
 * on shavit servers), and only that track's checkpoints and end count.
 */
public final class Tracks {
    /** No start zone touched. */
    public static final int NONE = -1;

    /** One step's contact: the start's track (or NONE), whether the timed track's end is touched, its checkpoints. */
    public record Touch(int start, boolean end, List<Integer> checkpoints) {}

    private Tracks() {}

    /**
     * What the hull (a box in blocks) touches, for timing track: the start it stands in (the timed track's own if it
     * touches several), that track's end and checkpoints.
     */
    public static Touch touch(List<Zone> zones, int track, double x0, double y0, double z0, double x1, double y1, double z1) {
        int start = NONE;
        boolean end = false;
        List<Integer> cps = new ArrayList<>();
        for (Zone z : zones) {
            if (!z.timer() || !z.touches(x0, y0, z0, x1, y1, z1)) continue;
            switch (z.kind()) {
                case START -> {
                    if (start == NONE || z.track() == track) start = z.track();
                }
                case END -> end |= z.track() == track;
                case CHECKPOINT -> {
                    if (z.track() == track) cps.add(z.index());
                }
                default -> { }
            }
        }
        return new Touch(start, end, cps);
    }

    /** The tracks that have a start zone here, main first. */
    public static List<Integer> tracks(List<Zone> zones) {
        TreeSet<Integer> t = new TreeSet<>();
        for (Zone z : zones) if (z.kind() == Zone.Kind.START) t.add(z.track());
        return new ArrayList<>(t);
    }

    /**
     * Stage times from a run's splits (steps since the start): stage 1 runs from the start to checkpoint 1, stage
     * k + 1 from checkpoint k to the next, the last to the finish (total; 0 while running). On a staged map the
     * checkpoints are the stage starts.
     */
    public static long[] stages(List<RunTimer.Split> splits, long total) {
        List<RunTimer.Split> sorted = new ArrayList<>(splits);
        sorted.sort((a, b) -> Long.compare(a.ticks(), b.ticks()));
        long[] out = new long[sorted.size() + (total > 0 ? 1 : 0)];
        long from = 0;
        for (int i = 0; i < sorted.size(); i++) {
            out[i] = sorted.get(i).ticks() - from;
            from = sorted.get(i).ticks();
        }
        if (total > 0) out[sorted.size()] = total - from;
        return out;
    }
}
