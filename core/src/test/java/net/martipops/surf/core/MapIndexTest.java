package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The publish index binds trust to a file's exact bytes. */
class MapIndexTest {
    private static final String ID = "3f1c9b0e-1234-4abc-9def-0123456789ab", OWNER = "0f1e2d3c-4b5a-4968-8776-655443322110";
    private static final byte[] FILE = "{\"format\": 2}".getBytes(StandardCharsets.UTF_8);

    private static MapIndex withMinecart() {
        MapIndex idx = MapIndex.parse(MapIndex.HEADER + "\n");
        idx.put(new MapIndex.Entry(MapIndex.sha256(FILE), MapIndex.State.PUBLISHED, "surf_minecart", ID, OWNER));
        return idx;
    }

    @Test
    void readsBackWhatItWrites() {
        MapIndex idx = withMinecart();
        idx.put(new MapIndex.Entry(MapIndex.sha256(new byte[] {1}), MapIndex.State.TRUSTED, "by_hand", OTHER_ID, MapIndex.NO_OWNER));
        assertEquals(idx.encode(), MapIndex.parse(idx.encode()).encode());
        assertEquals(2, MapIndex.parse(idx.encode()).entries().size());
    }

    private static final String OTHER_ID = "9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d";

    @Test
    void conflictingRowsRefuseTheFile() {
        String row = MapIndex.sha256(FILE) + "\tpublished\tsurf_minecart\t" + ID + "\t" + OWNER + "\n";
        String sameNameOtherCase = MapIndex.sha256(new byte[] {1}) + "\ttrusted\tSurf_Minecart\t" + OTHER_ID + "\t-\n";
        String sameId = MapIndex.sha256(new byte[] {1}) + "\ttrusted\tsurf_other\t" + ID + "\t-\n";
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + row + row), "a row twice");
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + row + sameNameOtherCase), "a name in another case");
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + row + sameId), "one id under two names");
        // A deliberate update (a new publish) replaces the entry.
        MapIndex idx = withMinecart();
        idx.put(new MapIndex.Entry(MapIndex.sha256(new byte[] {2}), MapIndex.State.PUBLISHED, "surf_minecart", ID, OWNER));
        assertEquals(1, idx.entries().size());
        assertTrue(idx.accepts("surf_minecart", new byte[] {2}));
        // put holds parse's rule: one id under a second name is refused, and the index still reads back.
        assertThrows(IllegalArgumentException.class, () -> idx.put(new MapIndex.Entry(MapIndex.sha256(new byte[] {3}), MapIndex.State.TRUSTED,
            "surf_other", ID, MapIndex.NO_OWNER)));
        assertEquals(1, MapIndex.parse(idx.encode()).entries().size());
    }

    @Test
    void builtCourseNamesAreRefused() {
        MapIndex idx = withMinecart();
        assertThrows(IllegalArgumentException.class, () -> idx.put(new MapIndex.Entry(MapIndex.sha256(FILE), MapIndex.State.TRUSTED,
            "built-overworld", OTHER_ID, MapIndex.NO_OWNER)));
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + MapIndex.sha256(FILE)
            + "\ttrusted\tBUILT-x\t" + OTHER_ID + "\t-\n"));
    }

    @Test
    void onlyTheExactBytesAreAccepted() {
        MapIndex idx = withMinecart();
        assertTrue(idx.accepts("surf_minecart", FILE));
        byte[] replaced = "{\"format\": 2 }".getBytes(StandardCharsets.UTF_8);
        assertFalse(idx.accepts("surf_minecart", replaced), "a file replaced under the same name");
        assertFalse(idx.accepts("other", FILE), "the same bytes under another name");
        assertFalse(idx.accepts("SURF_MINECART", FILE), "another spelling of the name");
    }

    @Test
    void oneNameIsOneMap() {
        MapIndex idx = withMinecart();
        idx.put(new MapIndex.Entry(MapIndex.sha256(new byte[] {2}), MapIndex.State.PUBLISHED, "Surf_Minecart", ID, OWNER));
        assertEquals(1, idx.entries().size(), "names compare without case");
        assertFalse(idx.accepts("surf_minecart", FILE));
    }

    @Test
    void badEntriesAreRefused() {
        String sha = MapIndex.sha256(FILE);
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse("something else\n"));
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + sha + "\tpublished\tx\t" + ID + "\t-\n"),
            "a published map has an owner");
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + sha + "\tstolen\tx\t" + ID + "\t-\n"));
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\nabc\ttrusted\tx\t" + ID + "\t-\n"));
        assertThrows(IllegalArgumentException.class, () -> MapIndex.parse(MapIndex.HEADER + "\n" + sha + "\ttrusted\t../x\t" + ID + "\t-\n"));
    }
}
