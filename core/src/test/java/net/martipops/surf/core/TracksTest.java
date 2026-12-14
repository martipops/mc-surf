package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class TracksTest {
    private static final int BONUS = 1;

    /** A unit box at x, on a track. */
    private static Zone at(double x, Zone.Kind kind, int index, int track) {
        return new Zone(0, x, 0, 0, x + 1, 1, 1, x, 0, 0, 0, kind, index).withTrack(track);
    }

    private static Tracks.Touch touch(List<Zone> zones, int track, double x) {
        return Tracks.touch(zones, track, x + 0.25, 0.25, 0.25, x + 0.75, 0.75, 0.75);
    }

    private static final List<Zone> ZONES = List.of(
        at(0, Zone.Kind.START, 0, Zone.MAIN), at(10, Zone.Kind.CHECKPOINT, 1, Zone.MAIN), at(20, Zone.Kind.END, 0, Zone.MAIN),
        at(100, Zone.Kind.START, 0, BONUS), at(110, Zone.Kind.CHECKPOINT, 1, BONUS), at(120, Zone.Kind.END, 0, BONUS));

    @Test
    void onlyTheTimedTracksCheckpointsAndEndCount() {
        assertEquals(Zone.MAIN, touch(ZONES, BONUS, 0).start());
        assertEquals(BONUS, touch(ZONES, Zone.MAIN, 100).start());
        assertEquals(Tracks.NONE, touch(ZONES, Zone.MAIN, 50).start());
        assertTrue(touch(ZONES, Zone.MAIN, 20).end());
        assertFalse(touch(ZONES, BONUS, 20).end(), "the main end doesn't finish a bonus run");
        assertTrue(touch(ZONES, BONUS, 120).end());
        assertEquals(List.of(1), touch(ZONES, BONUS, 110).checkpoints());
        assertEquals(List.of(), touch(ZONES, Zone.MAIN, 110).checkpoints());
        assertEquals(List.of(Zone.MAIN, BONUS), Tracks.tracks(ZONES));
    }

    @Test
    void stagesRunBetweenCheckpoints() {
        List<RunTimer.Split> splits = List.of(new RunTimer.Split(2, 250), new RunTimer.Split(1, 100));
        assertArrayEquals(new long[] {100, 150, 50}, Tracks.stages(splits, 300));
        assertArrayEquals(new long[] {100, 150}, Tracks.stages(splits, 0));
    }

    @Test
    void theTrackIsSavedAndChecked() throws IOException {
        List<Zone> back = Zone.decode(Zone.encode(ZONES));
        for (int i = 0; i < ZONES.size(); i++) assertEquals(ZONES.get(i).track(), back.get(i).track());
        assertEquals(BONUS, ZONES.get(3).turned(1, V3.ZERO).track());
        assertThrows(IllegalArgumentException.class, () -> at(0, Zone.Kind.START, 0, Zone.MAX_TRACK + 1));
        assertEquals("Bonus 2", Zone.trackName(2));
        assertEquals("", Zone.trackName(Zone.MAIN));
    }
}
