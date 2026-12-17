package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.martipops.surf.core.bsp.BspImport;
import org.junit.jupiter.api.Test;

/**
 * What saved maps (format 2) must leave as it was: format 1 maps read and write exactly as before, are placed at
 * scale 1 (their coordinates are blocks), and the course names boards are kept under don't change. The digests were
 * taken from the code before format 2 existed.
 */
class MapMigrationTest {
    private static final Path EXAMPLE = Path.of("..", "testdata", "datapacks", "mcsurf_example", "data", "example", "mcsurf", "maps",
        "surf_small.json");
    /** SHA-256 of SurfMap.encode() for the example datapack's map and for the tutorial, before format 2. */
    private static final String EXAMPLE_ENCODED = "426c6d0231af03e5b44a0e375224a8ad96e8da76cbccc2c0c62d5a4e2fb1520b",
        TUTORIAL_ENCODED = "b3327ce9dc63eebfe5877ecece2947b03c06b2408a85290f0b4c75499a3e4c76";

    private static String sha256(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void formatOneMapsWriteExactlyAsBefore() throws Exception {
        SurfMap example = SurfMap.parse(Files.readString(EXAMPLE));
        assertEquals(EXAMPLE_ENCODED, sha256(example.encode()), "the example datapack's map");
        assertEquals(TUTORIAL_ENCODED, sha256(Tutorial.map().encode()), "the tutorial");
        assertTrue(example.encode().startsWith("{\n  \"format\": 1,"), "a format 1 map stays format 1");
    }

    @Test
    void aFormatOneMapIsPlacedAtScaleOne() throws Exception {
        SurfMap example = SurfMap.parse(Files.readString(EXAMPLE));
        BspImport.Result r = example.place(new V3(500.4, 70, -300.6), 3);
        // Its placement and replay scale is 1 (blocks already), whatever the movement's 1/40 is.
        assertEquals(1, r.scale());
        double[] back = BspImport.Result.unplace(r.origin(), r.scale(), BspImport.Result.place(r.origin(), r.scale(), 7, 8, 9));
        assertEquals(7, back[0], 1e-9);
        assertEquals(8, back[1], 1e-9);
        assertEquals(9, back[2], 1e-9);
    }

    @Test
    void courseNamesAreKept() {
        String built = CourseNames.built("built-minecraft_overworld", "0123456789ab");
        assertEquals("built-minecraft_overworld~r0123456789ab", built);
        assertTrue(CourseNames.isBuilt("built-minecraft_overworld", built + "~bonus1@surf-66.67"));
        assertTrue(CourseNames.legacy("built-minecraft_overworld"));
        assertFalse(CourseNames.legacy("surf_beginner"));
    }
}
