package net.martipops.surf.core.replay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.core.RunTimer;

/**
 * Records a run as the timer sees it, one frame per physics step: it keeps the last few frames before the start
 * (the run-up a ghost shows in the start zone) and every frame of the run, and hands over the finished run once.
 * A run abandoned (back into the start zone, or longer than RunReplay.MAX_RUN_SECONDS of steps) is dropped.
 */
public final class RunRecorder {
    /** A finished run's frames, in the recorder's coordinates: the run is ticks frames from startFrame. */
    public record Run(List<RunReplay.Frame> frames, int startFrame, long ticks, List<RunReplay.Split> splits) {}

    private final int preFrames;
    private final ArrayDeque<RunReplay.Frame> before = new ArrayDeque<>();
    private final List<RunReplay.Frame> run = new ArrayList<>();
    private boolean recording;
    private int startFrame;
    /** The run's step limit (MAX_RUN_SECONDS at its tick rate). */
    private long maxTicks;
    private Run done;

    /** preFrames: frames kept from before the start (steps). */
    public RunRecorder(int preFrames) {
        if (preFrames > RunReplay.MAX_RUN_UP_FRAMES) throw new IllegalArgumentException("more run-up than an upload may carry");
        this.preFrames = preFrames;
    }

    /** step at the fastest tick rate the upload cap counts (tests; the game passes its own). */
    public void step(RunReplay.Frame f, RunTimer timer, RunTimer.Event e) {
        step(f, timer, e, RunReplay.MAX_UPLOAD_TICK_RATE);
    }

    /**
     * Call after each physics step, once the timer has stepped: the frame, the timer, what its step caused, and the
     * physics' tick rate. A run longer than the server takes (RunReplay.MAX_RUN_SECONDS of steps) stops being
     * recorded: it's dropped, as the server would refuse it.
     */
    public void step(RunReplay.Frame f, RunTimer timer, RunTimer.Event e, double tickRate) {
        if (e != null && e.type() == RunTimer.EventType.STARTED) {
            run.clear();
            run.addAll(before);
            startFrame = run.size();
            run.add(f);
            maxTicks = (long) Math.floor(RunReplay.MAX_RUN_SECONDS * Math.min(RunReplay.MAX_UPLOAD_TICK_RATE, tickRate));
            recording = true;
            return;
        }
        if (recording && run.size() - startFrame >= maxTicks) {
            // The hour's steps are all recorded and the run goes on: past what the server takes, so it isn't kept.
            recording = false;
            run.clear();
        }
        if (recording && timer.state() == RunTimer.State.RUNNING) {
            run.add(f);
            return;
        }
        if (recording && e != null && e.type() == RunTimer.EventType.FINISHED) {
            run.add(f);
            List<RunReplay.Split> splits = new ArrayList<>();
            for (RunTimer.Split s : timer.splits()) splits.add(new RunReplay.Split(s.index(), s.ticks()));
            done = new Run(List.copyOf(run), startFrame, e.ticks(), splits);
        }
        if (recording) {
            recording = false;
            run.clear();
            before.clear();
        }
        before.addLast(f);
        while (before.size() > preFrames) before.removeFirst();
    }

    /** The run just finished, once (null otherwise). */
    public Run takeFinished() {
        Run r = done;
        done = null;
        return r;
    }

    public void reset() {
        recording = false;
        run.clear();
        before.clear();
        done = null;
    }
}
