package net.martipops.surf.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.IOException;
import java.nio.file.Path;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.replay.AttemptRecorder;
import net.martipops.surf.core.replay.PlaceMatcher;
import net.martipops.surf.core.replay.RunCompare;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.world.phys.Vec3;

/**
 * A finished run from the history raced as a ghost (History's Race): client-side only, drawn as an outlined hull
 * with a short trail, running on the live timer (it waits at its start while you're in the start zone and sets off
 * with you). The HUD shows how far behind or ahead you are by place, as the viewer's compare does: where you are now,
 * how much later you got there than the ghost did.
 */
final class HistoryGhost {
    static final int COLOUR = 0xFF4DD2FF;
    /** The trail behind the ghost: this many seconds, one segment every TRAIL_STEP frames. */
    private static final double TRAIL_SECONDS = 1;
    private static final int TRAIL_STEP = 2;

    private static RunReplay run;
    private static Path file;
    private static PlaceMatcher matcher;
    /** The live run's timer steps (-1 while not racing), and the gap by place (NaN until known). */
    private static long ticks = -1;
    private static double gap = Double.NaN;
    private static double liveRate = 1;
    /** The live run started far from the ghost's start: another placement, nothing to compare. */
    private static boolean elsewhere;
    /** The live run's finish step was matched: the result holds until the next run. */
    private static boolean finishTaken;

    private HistoryGhost() {}

    static boolean active() {
        return run != null;
    }

    static Path file() {
        return file;
    }

    /** Races a history file from now on; the reason it can't, or null. */
    static String set(Path f) {
        RunReplay r;
        try {
            r = ClientHistory.read(f);
        } catch (IOException | RuntimeException e) {
            return e.getMessage();
        }
        if (r.info() == null || r.info().space() != RunReplay.SPACE_WORLD) return f.getFileName() + " isn't a history file";
        if (!AttemptRecorder.FINISHED.equals(r.info().result())) return "Only a finished run can be raced";
        String here = ClientHistory.course();
        if (!r.info().course().equals(here)) return f.getFileName() + " is from " + r.info().course() + ", you're on " + here;
        run = r;
        file = f;
        // In blocks, at the run's own scale: it races fine at another one.
        matcher = new PlaceMatcher(r.frames(), r.info().blocksPerUnit(), r.header().startFrame(), RunCompare.ahead(r), PlaceMatcher.marks(r));
        ticks = -1;
        gap = Double.NaN;
        elsewhere = false;
        finishTaken = false;
        return null;
    }

    static void clear() {
        run = null;
        file = null;
        matcher = null;
        ticks = -1;
        gap = Double.NaN;
        elsewhere = false;
        finishTaken = false;
    }

    /**
     * Each physics step of a timed run, after the timer: the live position (blocks) and the timer. Out of a run
     * the ghost waits at its start; on a run it follows the timer, and the gap is measured where you are.
     */
    static void step(double x, double y, double z, RunTimer timer, double rate) {
        if (run == null) return;
        liveRate = rate;
        RunTimer.State st = timer.state();
        if (st != RunTimer.State.RUNNING && st != RunTimer.State.FINISHED) {
            ticks = -1;
            gap = Double.NaN;
            elsewhere = false;
            finishTaken = false;
            matcher.reset();
            return;
        }
        // The finish step itself is taken once (its time and place), then the result stays up.
        if (st == RunTimer.State.FINISHED && finishTaken) return;
        if (st == RunTimer.State.FINISHED) finishTaken = true;
        if (ticks < 0) {
            // Setting off: a run that started far from where the ghost did is on another placement of the course.
            double[] s = RunCompare.blocks(run, run.header().startFrame());
            elsewhere = Math.sqrt((x - s[0]) * (x - s[0]) + (y - s[1]) * (y - s[1]) + (z - s[2]) * (z - s[2])) > RunCompare.SAME_PLACE_BLOCKS;
        }
        ticks = timer.ticks();
        if (elsewhere) {
            gap = Double.NaN;
            return;
        }
        double at = matcher.next(x, y, z);
        // Off the ghost's line (a different route, a teleport): no gap until back on it.
        gap = matcher.matched() ? ticks / rate - (at + 1 - run.header().startFrame()) / run.header().tickRate() : Double.NaN;
    }

    /** Seconds behind the ghost where you are now (negative: ahead), or NaN when not racing. */
    static double gap() {
        return gap;
    }

    /** The HUD line under the timer, or null. */
    static String hudLine() {
        if (run == null) return null;
        if (elsewhere) return "Ghost: recorded on another placement of this course";
        if (ticks < 0) return "Ghost: " + RunTimer.format(run.header().runTime()) + " (leave the start to race it)";
        if (Double.isNaN(gap)) return "Ghost: off its line";
        return "Ghost " + RunTimer.formatDelta(gap);
    }

    /** The ghost's frame now: its start until you set off, then as far into its run as you are into yours. */
    private static double frameNow() {
        int start = run.header().startFrame(), n = run.frames().size();
        if (ticks < 1) return start;
        double f = start + (ticks - 1) * run.header().tickRate() / liveRate;
        return Math.min(n - 1, f);
    }

    /** In BrushRenderer's custom geometry pass: the hull where the ghost is, and its trail. */
    static void draw(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam) {
        if (run == null) return;
        double s = run.info().blocksPerUnit();
        double now = frameNow();
        int here = (int) Math.floor(now), n = run.frames().size();
        int back = (int) Math.ceil(TRAIL_SECONDS * run.header().tickRate());
        for (int i = Math.max(0, here - back); i + TRAIL_STEP <= here; i += TRAIL_STEP) {
            if (!jumpIn(i, i + TRAIL_STEP)) BrushRenderer.line(pose, buf, cam, at(i, s), at(i + TRAIL_STEP, s), COLOUR);
        }
        RunReplay.Frame f = run.frames().get(here), g = run.frames().get(Math.min(n - 1, here + 1));
        // Across a teleport it sits at the frame before (it didn't travel the space between).
        double a = matcher.cutBefore(here + 1) ? 0 : now - here;
        double x = (f.x() + (g.x() - f.x()) * a) * s, y = (f.y() + (g.y() - f.y()) * a) * s, z = (f.z() + (g.z() - f.z()) * a) * s;
        boolean ducked = (run.extras().get(here).state() & RunReplay.Extra.DUCKED) != 0;
        V3 lo = Movement.HULL_MINS.mul(s), hi = (ducked ? Movement.DUCK_MAXS : Movement.HULL_MAXS).mul(s);
        BrushRenderer.outline(pose, buf, cam, x + lo.x, y + lo.y, z + lo.z, x + hi.x, y + hi.y, z + hi.z, COLOUR);
    }

    /** Whether the ghost jumped (a teleport) somewhere between frames i and j. */
    private static boolean jumpIn(int i, int j) {
        for (int k = i + 1; k <= j; k++) if (matcher.cutBefore(k)) return true;
        return false;
    }

    private static V3 at(int i, double s) {
        RunReplay.Frame f = run.frames().get(i);
        return new V3(f.x() * s, f.y() * s + 0.05, f.z() * s);
    }
}
