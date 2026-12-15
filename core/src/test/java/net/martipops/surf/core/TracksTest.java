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

    private static final int MAP = 3, OTHER_MAP = 5;

    private static Zone of(int group, Zone z) {
        return new Zone(group, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ(), z.destX(), z.destY(), z.destZ(), z.yaw(),
            z.kind(), z.index(), z.shapes(), z.filter(), z.track());
    }

    @Test
    void aBuiltRouteOnAMapsTrackDoesntTime() {
        // Main built first (start at 0, end at 20), then a map loaded with its own main start (200) and end (220).
        List<Zone> zones = List.of(at(0, Zone.Kind.START, 0, Zone.MAIN), at(20, Zone.Kind.END, 0, Zone.MAIN),
            of(MAP, at(200, Zone.Kind.START, 0, Zone.MAIN)), of(MAP, at(220, Zone.Kind.END, 0, Zone.MAIN)));
        assertEquals(MAP, Tracks.owner(zones, Zone.MAIN));
        assertEquals(Tracks.NONE, touch(zones, Zone.MAIN, 0).start(), "the built start doesn't start a run on the map's main");
        assertFalse(touch(zones, Zone.MAIN, 20).end(), "the built finish doesn't finish the map's main");
        assertEquals(Zone.MAIN, touch(zones, Zone.MAIN, 200).start());
        assertTrue(touch(zones, Zone.MAIN, 220).end());
        assertEquals(List.of(Zone.MAIN), Tracks.tracks(zones));
        // What the main course's ghosts arm on (Ghosts.touching): the map's main zones alone.
        assertEquals(zones.subList(2, 4), Tracks.timed(zones, Zone.MAIN));
        assertEquals(List.of(), Tracks.timed(zones, BONUS));
    }

    @Test
    void aMapsLoneZoneTakesItsTrackWhole() {
        // A built bonus start and end, and a map with only an end on that track: the track is the map's (no start of
        // its own, so nothing times it), never a built start that finishes in the map's end.
        List<Zone> zones = List.of(at(100, Zone.Kind.START, 0, BONUS), at(120, Zone.Kind.END, 0, BONUS),
            of(MAP, at(300, Zone.Kind.END, 0, BONUS)), of(MAP, at(310, Zone.Kind.CHECKPOINT, 1, BONUS)));
        assertEquals(MAP, Tracks.owner(zones, BONUS));
        assertEquals(Tracks.NONE, touch(zones, BONUS, 100).start());
        assertFalse(touch(zones, BONUS, 120).end());
        assertTrue(touch(zones, BONUS, 300).end());
        assertEquals(List.of(), Tracks.tracks(zones));
        assertFalse(Tracks.timing(zones, zones.get(0)));
        assertTrue(Tracks.timing(zones, zones.get(3)));
    }

    @Test
    void theImportWithAStartOwnsASharedTrack() {
        List<Zone> zones = List.of(of(OTHER_MAP, at(0, Zone.Kind.END, 0, Zone.MAIN)), of(OTHER_MAP + 1, at(10, Zone.Kind.START, 0, Zone.MAIN)),
            of(OTHER_MAP + 1, at(20, Zone.Kind.END, 0, Zone.MAIN)));
        assertEquals(OTHER_MAP + 1, Tracks.owner(zones, Zone.MAIN));
        assertFalse(touch(zones, Zone.MAIN, 0).end());
        assertTrue(touch(zones, Zone.MAIN, 20).end());
        // Built zones keep their own tracks: main is the map's, a built bonus is the builder's.
        List<Zone> beside = List.of(of(MAP, at(0, Zone.Kind.START, 0, Zone.MAIN)), at(100, Zone.Kind.START, 0, BONUS));
        assertEquals(Tracks.BUILT, Tracks.owner(beside, BONUS));
        assertEquals(List.of(Zone.MAIN, BONUS), Tracks.tracks(beside));
    }
}
