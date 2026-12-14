package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Comparing two runs by place: the gap is how much later one got somewhere than the other. */
class RunCompareTest {
    private static final double RATE = 200.0 / 3;
    private static final double EPS = 1e-6;

    /** A run along x at speed units per frame, still for `wait` frames first, the timer starting after them. */
    private static RunReplay run(double speed, int wait, int n) {
        List<RunReplay.Frame> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double x = Math.max(0, i - wait) * speed;
            fs.add(new RunReplay.Frame((float) x, 0, 0, 0, 0, 0));
        }
        return run(fs, wait);
    }

    private static RunReplay run(List<RunReplay.Frame> fs, int start) {
        RunReplay.Header h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, fs.size() - start, start);
        return new RunReplay(h, fs, List.of());
    }

    @Test
    void aRunAgainstItselfHasNoGap() {
        RunReplay a = run(10, 5, 200);
        RunCompare c = RunCompare.of(a, a);
        for (int i = 5; i < 200; i++) assertEquals(0, c.gap(i), EPS, "frame " + i);
    }

    @Test
    void theSlowerRunFallsBehindByTheTimeItLoses() {
        // A moves 5 units a frame, B 10: A reaches x = 500 at frame 100, B at frame 50.
        RunReplay a = run(5, 0, 300), b = run(10, 0, 300);
        RunCompare c = RunCompare.of(a, b);
        assertEquals(50, c.match(100), EPS);
        assertEquals(50 / RATE, c.gap(100), EPS);
        // The other way round: B at its frame 50 is where A gets at 100, so B is 50 frames ahead.
        assertEquals(-50 / RATE, RunCompare.of(b, a).gap(50), EPS);
    }

    @Test
    void eachRunCountsFromItsOwnStart() {
        // The same pace; B waits 30 frames longer in the start zone, which isn't time lost.
        RunReplay a = run(10, 10, 200), b = run(10, 40, 230);
        RunCompare c = RunCompare.of(a, b);
        for (int i = 10; i < 200; i++) assertEquals(0, c.gap(i), EPS, "frame " + i);
    }

    @Test
    void betweenFramesTheMatchIsFractional() {
        // B samples every 10 units; A sits 25 units in at frame 1, which is B's frame 2.5.
        List<RunReplay.Frame> fa = List.of(new RunReplay.Frame(0, 0, 0, 0, 0, 0), new RunReplay.Frame(25, 0, 0, 0, 0, 0));
        RunCompare c = RunCompare.of(run(fa, 0), run(10, 0, 50));
        assertEquals(2.5, c.match(1), EPS);
    }

    /** A history run (with its scale): positions in blocks given, stored in units of that scale. */
    private static RunReplay scaled(double blocksPerUnit, double[][] blocks, int start) {
        List<RunReplay.Frame> fs = new ArrayList<>();
        List<RunReplay.Extra> xs = new ArrayList<>();
        for (double[] b : blocks) {
            fs.add(new RunReplay.Frame((float) (b[0] / blocksPerUnit), (float) (b[1] / blocksPerUnit), (float) (b[2] / blocksPerUnit), 0, 0, 0));
            xs.add(new RunReplay.Extra(0, 0, 0, 0, 0, new float[0]));
        }
        RunReplay.Header h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, fs.size() - start, start);
        return new RunReplay(h, fs, List.of(), new RunReplay.Info(RunReplay.SPACE_WORLD, blocksPerUnit, "finished", "c"), xs);
    }

    private static double[][] line(int n, double step) {
        double[][] out = new double[n][];
        for (int i = 0; i < n; i++) out[i] = new double[] {i * step, 64, 0};
        return out;
    }

    @Test
    void runsAtDifferentScalesLineUpInBlocks() {
        // The same steps in blocks, one recorded at 40 units a block, the other at 80: no gap anywhere.
        RunReplay a = scaled(1 / 40.0, line(100, 0.5), 0), b = scaled(1 / 80.0, line(100, 0.5), 0);
        RunCompare c = RunCompare.of(a, b);
        for (int i = 0; i < 100; i++) {
            assertEquals(i, c.match(i), 1e-4, "frame " + i);
            assertEquals(0, c.gap(i), 1e-6, "frame " + i);
        }
    }

    @Test
    void aPathCrossingItsStartDoesNotCaptureTheFirstMatch() {
        // B starts 0.1 block from A's start, goes out and comes back through A's start at frame 4, then on past it.
        double[][] bPath = {{0.1, 64, 0}, {1, 64, 0}, {2, 64, 0}, {1, 64, 0}, {0, 64, 0}, {-1, 64, 0}, {-2, 64, 0}};
        double[][] aPath = {{0, 64, 0}, {1, 64, 0}, {2, 64, 0}, {1, 64, 0}, {0, 64, 0}, {-1, 64, 0}, {-2, 64, 0}};
        RunCompare c = RunCompare.of(scaled(1 / 40.0, aPath, 0), scaled(1 / 40.0, bPath, 0));
        assertEquals(0, c.match(0), 0.2, "A's start is B's start, not B's frame 4");
        for (int i = 0; i < aPath.length; i++) assertEquals(0, c.gap(i), 0.2 / RATE + 1e-6, "frame " + i);
        // Matches never jump back: frame by frame they go on.
        for (int i = 1; i < aPath.length; i++) assertTrue(c.match(i) >= c.match(i - 1) - 1e-9, "frame " + i);
    }

    @Test
    void offTheOtherLineThereIsNoGap() {
        // A runs alongside B, 10 blocks to the side for its middle part.
        double[][] aPath = line(60, 0.5);
        for (int i = 20; i < 40; i++) aPath[i] = new double[] {i * 0.5, 64, 10};
        RunCompare c = RunCompare.of(scaled(1 / 40.0, aPath, 0), scaled(1 / 40.0, line(60, 0.5), 0));
        assertEquals(0, c.gap(10), 1e-6);
        assertTrue(Double.isNaN(c.gap(30)) && !c.matched(30), "10 blocks off: no answer");
        assertEquals(0, c.gap(50), 1e-6, "back on the line, matched again");
    }

    @Test
    void aTeleportIsNotPathTravelled() {
        // The review's case: B jumps from x=0 to x=100 in one step; x=50 was never visited.
        double[][] jump = {{0, 64, 0}, {100, 64, 0}};
        PlaceMatcher m = new PlaceMatcher(scaled(1 / 40.0, jump, 0).frames(), 1 / 40.0, 0, 10);
        m.next(50, 64, 0);
        assertTrue(!m.matched(), "halfway along a jump is off the path, at " + m.distance());
        // A short jump is known by its mark: B teleports 3 blocks sideways at frame 10.
        double[][] path = line(20, 0.5);
        for (int i = 10; i < 20; i++) path[i][2] = 3;
        RunReplay b = scaled(1 / 40.0, path, 0);
        List<RunReplay.Extra> xs = new ArrayList<>(b.extras());
        xs.set(10, new RunReplay.Extra(0, 0, 0, 0, net.martipops.surf.core.Marks.TELEPORT, new float[0]));
        RunReplay marked = new RunReplay(b.header(), b.frames(), List.of(), b.info(), xs);
        PlaceMatcher mm = new PlaceMatcher(marked.frames(), 1 / 40.0, 0, 10, PlaceMatcher.marks(marked));
        assertTrue(mm.cutBefore(10) && !mm.cutBefore(9));
        for (int i = 0; i < 9; i++) mm.next(i * 0.5, 64, 0);
        double at = mm.next(4.75, 64, 1.5); // between frames 9 and 10, on the line the jump would draw
        assertEquals(9, at, 1e-9, "no projection onto the jump: frame 9 itself");
        assertEquals(Math.hypot(0.25, 1.5), mm.distance(), 1e-6);
    }

    @Test
    void aMissCostsBoundedWork() {
        // A long straight run, and samples on a parallel line 5 blocks off near its far end: each miss used to walk
        // the whole path again. 90 000 frames each way must line up quickly.
        int n = 90_000;
        RunReplay b = scaled(1 / 40.0, line(n, 0.5), 0);
        double[][] far = new double[n][];
        for (int i = 0; i < n; i++) far[i] = new double[] {(n - 1) * 0.5, 64, 5};
        far[0] = new double[] {0, 64, 0}; // the same start
        RunReplay a = scaled(1 / 40.0, far, 0);
        long t0 = System.nanoTime();
        RunCompare c = RunCompare.of(a, b);
        double seconds = (System.nanoTime() - t0) / 1e9;
        assertTrue(seconds < 5, "took " + seconds + " s");
        assertTrue(Double.isNaN(c.gap(n / 2)), "off the line: no gap");
    }

    /** A history run on the main track, nothing clipped. */
    private static RunReplay withSplits(int start, int frames, List<RunReplay.Split> splits) {
        return withSplits(start, frames, splits, 0, 0);
    }

    /** A history run on this track (Info.UNKNOWN: an old format 2 file) with this many steps clipped from its start. */
    private static RunReplay withSplits(int start, int frames, List<RunReplay.Split> splits, int track, long clipped) {
        List<RunReplay.Frame> fs = new ArrayList<>();
        List<RunReplay.Extra> xs = new ArrayList<>();
        for (int i = 0; i < frames; i++) {
            fs.add(new RunReplay.Frame(i, 0, 0, 0, 0, 0));
            xs.add(new RunReplay.Extra(0, 0, 0, 0, 0, new float[0]));
        }
        RunReplay.Header h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, frames - start, start);
        RunReplay.Info info = track == RunReplay.Info.UNKNOWN ? new RunReplay.Info(RunReplay.SPACE_WORLD, 1, "finished", "c")
            : new RunReplay.Info(RunReplay.SPACE_WORLD, 1, "finished", "c", track, clipped);
        return new RunReplay(h, fs, splits, info, xs);
    }

    @Test
    void splitsAreComparedOnlyOnTheSameKnownTrack() {
        List<RunReplay.Split> one = List.of(new RunReplay.Split(1, 10));
        RunReplay main = withSplits(0, 60, one, 0, 0);
        // A bonus run's checkpoint 1 is another checkpoint: no delta, though the numbers match.
        assertTrue(Double.isNaN(RunCompare.splitAt(main, withSplits(0, 60, List.of(new RunReplay.Split(1, 4)), 1, 0), 30).delta()));
        // An old file doesn't say its track: no delta either way round.
        RunReplay old = withSplits(0, 60, List.of(new RunReplay.Split(1, 4)), RunReplay.Info.UNKNOWN, 0);
        assertTrue(Double.isNaN(RunCompare.splitAt(main, old, 30).delta()));
        assertTrue(Double.isNaN(RunCompare.splitAt(old, main, 30).delta()));
        assertEquals(4 / RATE, RunCompare.splitAt(old, null, 30).seconds(), 1e-12, "its own time still shows");
        // The same bonus track: compared.
        RunReplay bonus = withSplits(0, 60, List.of(new RunReplay.Split(1, 4)), 1, 0);
        assertEquals(6 / RATE, RunCompare.splitAt(withSplits(0, 60, one, 1, 0), bonus, 30).delta(), 1e-12);
    }

    @Test
    void aClippedRunsSplitsCountFromTheTimersOwnStart() {
        // Both reach checkpoint 1 at the timer's step 70; one lost its first 60 steps (its split reads 10).
        RunReplay full = withSplits(0, 100, List.of(new RunReplay.Split(1, 70)), 0, 0);
        RunReplay clipped = withSplits(0, 40, List.of(new RunReplay.Split(1, 10)), 0, 60);
        RunCompare.SplitAt s = RunCompare.splitAt(clipped, full, 20);
        assertEquals(70 / RATE, s.seconds(), 1e-12, "the timer's time, not the clipped file's");
        assertEquals(0, s.delta(), 1e-12, "level, not 60 steps apart");
    }

    @Test
    void theSplitAtTheCursorIsAgainstTheOtherRunsSameCheckpoint() {
        // A reaches checkpoint 1 at step 10 and 2 at step 30; B at steps 12 and 25. A starts at frame 5.
        RunReplay a = withSplits(5, 60, List.of(new RunReplay.Split(1, 10), new RunReplay.Split(2, 30)));
        RunReplay b = withSplits(0, 60, List.of(new RunReplay.Split(1, 12), new RunReplay.Split(2, 25)));
        assertNull(RunCompare.splitAt(a, b, 13), "step 9: before the first checkpoint");
        RunCompare.SplitAt one = RunCompare.splitAt(a, b, 14); // step 10
        assertEquals(1, one.index());
        assertEquals(10 / RATE, one.seconds(), 1e-12);
        assertEquals(-2 / RATE, one.delta(), 1e-12, "2 steps earlier than B");
        RunCompare.SplitAt two = RunCompare.splitAt(a, b, 50);
        assertEquals(2, two.index());
        assertEquals(5 / RATE, two.delta(), 1e-12, "5 steps later than B");
        // No other run, or one without that checkpoint: no delta.
        assertTrue(Double.isNaN(RunCompare.splitAt(a, null, 50).delta()));
        assertTrue(Double.isNaN(RunCompare.splitAt(a, withSplits(0, 60, List.of(new RunReplay.Split(1, 12))), 50).delta()));
    }

    @Test
    void runsStartingFarApartAreNotCompared() {
        double[][] moved = line(20, 0.5);
        for (double[] p : moved) p[2] += 100;
        RunReplay a = scaled(1 / 40.0, line(20, 0.5), 0);
        assertNotNull(RunCompare.problem(a, scaled(1 / 40.0, moved, 0)), "the course was moved between them");
        assertNull(RunCompare.problem(a, scaled(1 / 80.0, line(20, 0.5), 0)), "the same place at another scale");
    }

    @Test
    void aSpotPassedTwiceMatchesTheRightPass() {
        // The run goes out along x and comes back the same way: coming back, every spot is also one it passed going
        // out (frame 150 is where frame 50 was), but the search only moves forward, so it keeps to the return.
        List<RunReplay.Frame> out = new ArrayList<>();
        for (int i = 0; i <= 100; i++) out.add(new RunReplay.Frame(i * 10, 0, 0, 0, 0, 0));
        for (int i = 99; i >= 0; i--) out.add(new RunReplay.Frame(i * 10, 0, 0, 0, 0, 0));
        RunReplay r = run(out, 0);
        RunCompare c = RunCompare.of(r, r);
        assertEquals(150, c.match(150), EPS);
        assertEquals(0, c.gap(150), EPS);
    }
}
