package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ZoneChunksTest {
    /** A packet's room in these tests: small, so a few shaped zones pass it. */
    private static final int ROOM = 4096;
    private static final int PLANES = 6;
    private static final int MANY = 200;

    /** A zone shaped by convex pieces of six planes each (a map trigger's brushes). */
    private static Zone shaped(int i, int pieces) {
        List<double[]> shapes = new ArrayList<>();
        for (int s = 0; s < pieces; s++) {
            double[] planes = new double[PLANES * 4];
            for (int k = 0; k < planes.length; k++) planes[k] = i + s + k;
            shapes.add(planes);
        }
        return new Zone(1, i, 0, 0, i + 1, 1, 1, 0, 0, 0, 0, Zone.Kind.CHECKPOINT, i, shapes);
    }

    private static List<Zone> decodeAll(List<byte[]> pieces) throws IOException {
        List<Zone> all = new ArrayList<>();
        for (byte[] b : pieces) all.addAll(Zone.decode(b));
        return all;
    }

    @Test
    void aListPastOnePacketGoesInPiecesEachWithinIt() throws IOException {
        List<Zone> zones = new ArrayList<>();
        for (int i = 0; i < MANY; i++) zones.add(shaped(i, 1));
        assertTrue(Zone.encode(zones).length > ROOM, "the test list must not fit one packet");
        List<byte[]> pieces = Zone.encodeChunks(zones, ROOM);
        assertTrue(pieces.size() > 1);
        for (byte[] b : pieces) assertTrue(b.length <= ROOM, "a piece of " + b.length + " bytes");
        List<Zone> back = decodeAll(pieces);
        assertEquals(zones.size(), back.size(), "every zone, once");
        for (int i = 0; i < zones.size(); i++) {
            assertEquals(zones.get(i).index(), back.get(i).index(), "in order");
            assertArrayEquals(zones.get(i).shapes().get(0), back.get(i).shapes().get(0), "shapes whole");
        }
    }

    @Test
    void noZonesIsOneEmptyPiece() throws IOException {
        List<byte[]> pieces = Zone.encodeChunks(List.of(), ROOM);
        assertEquals(1, pieces.size(), "one piece, so the client still hears the list is empty");
        assertTrue(decodeAll(pieces).isEmpty());
    }

    @Test
    void aZoneTooBigAloneIsSaidSoAndRefused() {
        Zone big = shaped(0, ROOM / (PLANES * 4 * Double.BYTES) + 1);
        assertFalse(big.fits(ROOM));
        assertTrue(shaped(1, 1).fits(ROOM));
        assertThrows(IllegalArgumentException.class, () -> Zone.encodeChunks(List.of(shaped(1, 1), big), ROOM));
    }
}
