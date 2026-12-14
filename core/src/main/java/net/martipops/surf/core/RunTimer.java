package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The run timer, counted in physics steps like a Source timer plugin counts ticks, so a time is exact and the same
 * on any frame rate: seconds = steps / tick rate. Standing in the start zone arms it; leaving starts it (the first
 * step outside is step 1); touching a checkpoint records a split (each index once, in any order); touching the end
 * finishes. See docs/physics.md section 17.
 */
public final class RunTimer {
    public enum State { IDLE, IN_START, RUNNING, FINISHED }

    public enum EventType { STARTED, CHECKPOINT, FINISHED }

    /** What a step caused; ticks are steps since the start. */
    public record Event(EventType type, int index, long ticks) {}

    /** A checkpoint reached: its index and the steps since the start. */
    public record Split(int index, long ticks) {}

    private State state = State.IDLE;
    private long ticks;
    private final List<Split> splits = new ArrayList<>();

    public State state() { return state; }

    /** Steps since the start (the final time once finished). */
    public long ticks() { return ticks; }

    public List<Split> splits() { return splits; }

    /** The checkpoint the running run touched last (where a checkpoint reset sends you), or NO_CHECKPOINT. */
    public int lastCheckpoint() {
        return state != State.RUNNING || splits.isEmpty() ? NO_CHECKPOINT : splits.get(splits.size() - 1).index();
    }

    public static final int NO_CHECKPOINT = -1;

    public void reset() {
        state = State.IDLE;
        ticks = 0;
        splits.clear();
    }

    /** Call once after every physics step with whether the hull touches each kind of zone; null if nothing happened. */
    public Event step(boolean inStart, boolean inEnd, List<Integer> checkpoints) {
        if (inStart) {
            if (state != State.IN_START) {
                state = State.IN_START;
                ticks = 0;
                splits.clear();
            }
            return null;
        }
        if (state == State.IN_START) {
            state = State.RUNNING;
            ticks = 1;
            return new Event(EventType.STARTED, 0, ticks);
        }
        if (state != State.RUNNING) return null;
        ticks++;
        for (int cp : checkpoints) {
            boolean seen = false;
            for (Split s : splits) seen |= s.index() == cp;
            if (!seen) {
                splits.add(new Split(cp, ticks));
                if (!inEnd) return new Event(EventType.CHECKPOINT, cp, ticks);
            }
        }
        if (inEnd) {
            state = State.FINISHED;
            return new Event(EventType.FINISHED, 0, ticks);
        }
        return null;
    }

    /** A gap with its sign: +s.mmm under a minute, else +m:ss.mmm ("-" when ahead). */
    public static String formatDelta(double seconds) {
        String sign = seconds < 0 ? "-" : "+";
        double a = Math.abs(seconds);
        return sign + (Math.round(a * 1000) < 60_000 ? String.format(java.util.Locale.ROOT, "%.3f", a) : format(a));
    }

    /** m:ss.mmm (or h:mm:ss.mmm). */
    public static String format(double seconds) {
        long ms = Math.round(seconds * 1000);
        long h = ms / 3_600_000, m = ms / 60_000 % 60, s = ms / 1000 % 60, f = ms % 1000;
        return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d.%03d", h, m, s, f)
            : String.format(java.util.Locale.ROOT, "%d:%02d.%03d", m, s, f);
    }
}
