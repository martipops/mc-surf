package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import net.martipops.surf.core.RunTimer;
import org.junit.jupiter.api.Test;

/** Our replay format round-trips, and the recorder cuts exactly the timer's run out of the steps. */
class RunReplayTest {
    private static final int PRE = 5;
    private static final double RATE = 200.0 / 3;

    private static RunReplay.Frame frame(int i) {
        return new RunReplay.Frame(i, -i * 2f, 0.5f * i, i % 360, -10, i % 2 == 0 ? RunReplay.Frame.FORWARD : RunReplay.Frame.JUMP);
    }

    /** Steps a timer and the recorder through: 8 steps in the start zone, 20 out, a checkpoint at 10, the end at 20. */
    private static RunRecorder.Run record(RunRecorder rec, RunTimer t, int firstFrame) {
        int i = firstFrame;
        for (int k = 0; k < 8; k++, i++) rec.step(frame(i), t, t.step(true, false, List.of()));
        for (int k = 1; k <= 20; k++, i++) {
            RunTimer.Event e = t.step(false, k == 20, k == 10 ? List.of(3) : List.of());
            rec.step(frame(i), t, e);
        }
        return rec.takeFinished();
    }

    @Test
    void recorderCutsTheRun() {
        RunRecorder rec = new RunRecorder(PRE);
        RunTimer t = new RunTimer();
        RunRecorder.Run run = record(rec, t, 0);
        assertNotNull(run);
        assertEquals(20, run.ticks());
        assertEquals(PRE, run.startFrame(), "the run-up before the start");
        assertEquals(PRE + 20, run.frames().size());
        assertEquals(frame(8), run.frames().get(run.startFrame()), "the first step outside the start zone");
        assertEquals(frame(27), run.frames().get(run.frames().size() - 1), "the step that touched the end");
        assertEquals(List.of(new RunReplay.Split(3, 10)), run.splits());
        assertNull(rec.takeFinished(), "handed over once");
    }

    @Test
    void anAbandonedRunIsDropped() {
        RunRecorder rec = new RunRecorder(PRE);
        RunTimer t = new RunTimer();
        for (int k = 0; k < 8; k++) rec.step(frame(k), t, t.step(true, false, List.of()));
        for (int k = 0; k < 30; k++) rec.step(frame(100 + k), t, t.step(false, false, List.of()));
        // Back into the start zone: the timer starts over, and so does the recording.
        RunRecorder.Run run = record(rec, t, 200);
        assertNotNull(run);
        assertEquals(PRE + 20, run.frames().size());
        assertEquals(frame(208), run.frames().get(run.startFrame()));
    }

    @Test
    void roundTrip() throws IOException {
        RunRecorder.Run run = record(new RunRecorder(PRE), new RunTimer(), 0);
        RunReplay.Header h = new RunReplay.Header("surf_utopia_v3", "ABC123", "martipops", new UUID(1, 2), 1765600000000L,
            "surf", "normal", RATE, 150, run.ticks(), run.startFrame());
        RunReplay r = new RunReplay(h, run.frames(), run.splits());
        RunReplay back = RunReplay.decode(r.encode());
        assertEquals(r, back);
        assertEquals(20 / RATE, back.header().runTime(), 1e-12);
        assertEquals(PRE + 19, back.endFrame());
    }

    /** Frames go back to Source units with unplace, the inverse of place; yaws turn the same way. */
    @Test
    void unplaceUndoesPlace() {
        net.martipops.surf.core.V3 origin = new net.martipops.surf.core.V3(120.5, 64, -33.25);
        double scale = 1.0 / 32;
        net.martipops.surf.core.V3 mc = net.martipops.surf.core.bsp.BspImport.Result.place(origin, scale, -13739.26, -51.94, 12807.03);
        double[] back = net.martipops.surf.core.bsp.BspImport.Result.unplace(origin, scale, mc);
        assertEquals(-13739.26, back[0], 1e-9);
        assertEquals(-51.94, back[1], 1e-9);
        assertEquals(12807.03, back[2], 1e-9);
        // Minecraft's east (yaw -90, +x) is Source's yaw 0 (+x); Minecraft's south (yaw 0, +z = Source -y) is -90.
        assertEquals(0, net.martipops.surf.core.bsp.BspImport.Result.sourceYaw(-90), 1e-6);
        assertEquals(-90, net.martipops.surf.core.bsp.BspImport.Result.sourceYaw(0), 1e-6);
        assertEquals(37, net.martipops.surf.core.bsp.BspImport.Result.mcYaw(net.martipops.surf.core.bsp.BspImport.Result.sourceYaw(37)), 1e-6);
    }

    @Test
    void aRunOutsideItsFramesIsRefused() throws IOException {
        RunReplay.Header h = new RunReplay.Header("m", "", "p", new UUID(0, 0), 0, "surf", "normal", RATE, 150, 10, 5);
        byte[] bad = new RunReplay(h, List.of(frame(0), frame(1)), List.of()).encode();
        assertThrows(IOException.class, () -> RunReplay.decode(bad));
    }
}
