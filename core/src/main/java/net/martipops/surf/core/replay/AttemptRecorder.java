package net.martipops.surf.core.replay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Records every attempt for run history (docs/practice-plan.md), not just finished runs: frames with their extras
 * (velocity, contacts, marks), one per physics step. Between attempts it keeps a short run-up; an attempt opens
 * (a timed run starting, practice, free surfing), grows (the oldest frames go past maxFrames, a ring buffer) and
 * closes, handing over an Attempt if it's long enough and moved far enough to be worth keeping.
 */
public final class AttemptRecorder {
    /** What an attempt is: a timed run, practice (after a pause or a tele), or surfing without timer zones. */
    public enum Kind { TIMED, PRACTICE, FREE }

    /**
     * A closed attempt: frames from startFrame on are the attempt itself (before it, the run-up). clipped: the steps a
     * long attempt lost from its start (its splits count from the kept start; add clipped for the timer's own times).
     */
    public record Attempt(Kind kind, String result, List<RunReplay.Frame> frames, List<RunReplay.Extra> extras, int startFrame,
                          List<RunReplay.Split> splits, long clipped) {
        public long ticks() {
            return frames.size() - startFrame;
        }
    }

    public static final String FINISHED = "finished", ABANDONED = "abandoned", PRACTICE = "practice", FREE = "free";

    private final int preFrames, maxFrames, minFrames;
    private final double minMove;
    private final ArrayDeque<RunReplay.Frame> frames = new ArrayDeque<>();
    private final ArrayDeque<RunReplay.Extra> extras = new ArrayDeque<>();
    private Kind open;
    private int startFrame;
    /** Steps of the open attempt itself dropped off the front (once its run-up was gone): a very long attempt. */
    private int clipped;

    /**
     * preFrames: run-up kept before an attempt; maxFrames: the most kept (the oldest go first); minFrames and minMove:
     * shorter attempts (steps after the run-up) or ones that never got minMove from their first frame (frame units)
     * aren't handed over.
     */
    public AttemptRecorder(int preFrames, int maxFrames, int minFrames, double minMove) {
        if (maxFrames <= preFrames) throw new IllegalArgumentException("maxFrames must exceed preFrames");
        this.preFrames = preFrames;
        this.maxFrames = maxFrames;
        this.minFrames = minFrames;
        this.minMove = minMove;
    }

    /** The open attempt's kind, or null between attempts. */
    public Kind open() {
        return open;
    }

    /** Opens an attempt (closing nothing: close the last one first); the run-up so far comes with it. */
    public void open(Kind kind) {
        open = kind;
        startFrame = frames.size();
        clipped = 0;
    }

    /** One physics step. */
    public void step(RunReplay.Frame f, RunReplay.Extra x) {
        frames.addLast(f);
        extras.addLast(x);
        int cap = open == null ? preFrames : maxFrames;
        while (frames.size() > cap) {
            frames.removeFirst();
            extras.removeFirst();
            if (open != null && startFrame > 0) startFrame--;
            else if (open != null) clipped++;
        }
    }

    /**
     * Closes the open attempt (finished says whether a timed run touched the end) and returns it if it's worth
     * keeping, else null. Frames start over (a new run-up).
     */
    public Attempt close(boolean finished, List<RunReplay.Split> splits) {
        Kind k = open;
        // Nothing open (standing in the start): the run-up keeps rolling, for the attempt that opens next.
        if (k == null) return null;
        open = null;
        Attempt a = null;
        if (frames.size() > startFrame && frames.size() - startFrame >= minFrames && moved()) {
            String result = switch (k) {
                case TIMED -> finished ? FINISHED : ABANDONED;
                case PRACTICE -> PRACTICE;
                case FREE -> FREE;
            };
            // A long attempt lost its first `clipped` steps: its splits count from the kept start, and any before it go.
            List<RunReplay.Split> kept = new ArrayList<>();
            for (RunReplay.Split s : splits) if (s.ticks() > clipped) kept.add(new RunReplay.Split(s.index(), s.ticks() - clipped));
            a = new Attempt(k, result, List.copyOf(frames), List.copyOf(extras), startFrame, List.copyOf(kept), clipped);
        }
        frames.clear();
        extras.clear();
        startFrame = 0;
        clipped = 0;
        return a;
    }

    /** Drops everything, open attempt included (leaving the world). */
    public void reset() {
        open = null;
        frames.clear();
        extras.clear();
        startFrame = 0;
        clipped = 0;
    }

    private boolean moved() {
        List<RunReplay.Frame> fs = new ArrayList<>(frames);
        RunReplay.Frame first = fs.get(startFrame);
        double min = minMove * minMove;
        for (int i = startFrame; i < fs.size(); i++) {
            RunReplay.Frame f = fs.get(i);
            double dx = f.x() - first.x(), dy = f.y() - first.y(), dz = f.z() - first.z();
            if (dx * dx + dy * dy + dz * dz >= min) return true;
        }
        return false;
    }
}
