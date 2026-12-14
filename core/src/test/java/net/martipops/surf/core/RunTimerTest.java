package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;

class RunTimerTest {
    @Test
    void countsStepsFromLeavingTheStartToTouchingTheEnd() {
        RunTimer t = new RunTimer();
        assertNull(t.step(false, false, List.of()), "nothing before the start zone");
        assertNull(t.step(true, false, List.of()));
        assertEquals(RunTimer.State.IN_START, t.state());
        assertEquals(RunTimer.EventType.STARTED, t.step(false, false, List.of()).type());
        for (int i = 0; i < 98; i++) t.step(false, false, List.of());
        RunTimer.Event cp = t.step(false, false, List.of(1));
        assertEquals(RunTimer.EventType.CHECKPOINT, cp.type());
        assertEquals(100, cp.ticks());
        assertNull(t.step(false, false, List.of(1)), "a checkpoint counts once");
        RunTimer.Event end = t.step(false, true, List.of());
        assertEquals(RunTimer.EventType.FINISHED, end.type());
        assertEquals(102, end.ticks());
        assertNull(t.step(false, true, List.of()), "finished stays finished");
        assertEquals(RunTimer.State.FINISHED, t.state());
    }

    @Test
    void reenteringTheStartRearms() {
        RunTimer t = new RunTimer();
        t.step(true, false, List.of());
        t.step(false, false, List.of());
        t.step(false, false, List.of(2));
        t.step(true, false, List.of());
        assertEquals(RunTimer.State.IN_START, t.state());
        assertEquals(0, t.splits().size());
    }

    @Test
    void theLastCheckpointIsTheOneTouchedLastInARunningRun() {
        RunTimer t = new RunTimer();
        assertEquals(RunTimer.NO_CHECKPOINT, t.lastCheckpoint());
        t.step(true, false, List.of());
        t.step(false, false, List.of());
        assertEquals(RunTimer.NO_CHECKPOINT, t.lastCheckpoint(), "none touched yet");
        t.step(false, false, List.of(2));
        t.step(false, false, List.of(1));
        assertEquals(1, t.lastCheckpoint(), "touched last, whatever its number");
        t.step(false, false, List.of(2));
        assertEquals(1, t.lastCheckpoint(), "touching one again doesn't count it again");
        t.step(false, true, List.of());
        assertEquals(RunTimer.NO_CHECKPOINT, t.lastCheckpoint(), "finished: no run to go back into");
    }

    @Test
    void formatsTimes() {
        assertEquals("1:02.345", RunTimer.format(62.345));
        assertEquals("1:00:00.000", RunTimer.format(3600));
        assertEquals("0:01.500", RunTimer.format(100 / 66.666666));
    }
}
