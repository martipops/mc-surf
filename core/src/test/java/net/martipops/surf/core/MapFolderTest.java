package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapFolderTest {
    /** A relative game folder with a "." in it, as the dev and launcher runs give: the bug found no map at all. */
    @Test
    void findsMapsUnderARelativeGameFolder() throws IOException {
        Path game = Path.of("build", "tmp", "mapFolderTest", ".");
        Path dir = MapFolder.under(game, "mcsurf");
        assertTrue(dir.isAbsolute());
        Files.createDirectories(dir);
        Files.write(dir.resolve("surf_Beginner.bsp"), new byte[] {1});
        Files.write(dir.resolve("notes.txt"), new byte[] {1});
        assertEquals(List.of("surf_Beginner.bsp"), MapFolder.list(dir));
        for (String typed : List.of("surf_Beginner.bsp", "surf_beginner", "SURF_BEGINNER.BSP", " surf_beginner ")) {
            assertEquals(dir.resolve("surf_Beginner.bsp"), MapFolder.find(dir, typed).orElseThrow(), typed);
        }
        // The same folder, still relative, works too.
        assertTrue(MapFolder.find(game.resolve("mcsurf").resolve("maps"), "surf_beginner").isPresent());
        assertFalse(MapFolder.find(dir, "surf_missing").isPresent());
        assertFalse(MapFolder.find(dir, "../maps/surf_beginner").isPresent());
        assertFalse(MapFolder.find(dir, "notes.txt").isPresent());
    }

    @Test
    void ownJsonMapsAreListedToo() throws IOException {
        Path dir = MapFolder.under(Path.of("build", "tmp", "mapFolderJsonTest"), "mcsurf");
        Files.createDirectories(dir.resolve("zones"));
        Files.write(dir.resolve("surf_tutorial.json"), new byte[] {1});
        Files.write(dir.resolve("zones").resolve("surf_x.json"), new byte[] {1}); // Momentum zones live in a sub-folder
        assertEquals(List.of("surf_tutorial.json"), MapFolder.list(dir));
        assertEquals("surf_tutorial", MapFolder.shortName("surf_tutorial.json"));
        assertEquals(dir.resolve("surf_tutorial.json"), MapFolder.find(dir, "surf_tutorial").orElseThrow());
    }

    /**
     * Review recheck 3 (2026-12-14): a course's name starts its board files' names, and @ ends it there (a physics
     * tag or an older movement's archive follows). surf_test@m1.bsp's main board would be surf_test's archive, and
     * surf_test@night's would be skipped by the archive as tagged. Such maps aren't loaded; they're named instead.
     */
    @Test
    void mapsWithTheBoardSeparatorInTheirNameAreRefused() throws IOException {
        Path dir = MapFolder.under(Path.of("build", "tmp", "mapFolderAtTest"), "mcsurf");
        Files.createDirectories(dir);
        for (String n : List.of("surf_test.bsp", "surf_test@m1.bsp", "surf_test@night.bsp", "surf_x@y.json")) {
            Files.write(dir.resolve(n), new byte[] {1});
        }
        assertEquals(List.of("surf_test.bsp"), MapFolder.list(dir));
        assertEquals(List.of("surf_test@m1.bsp", "surf_test@night.bsp", "surf_x@y.json"), MapFolder.refused(dir));
        assertTrue(MapFolder.find(dir, "surf_test@m1").isEmpty(), "not loadable by name either");
        assertTrue(MapFolder.find(dir, "surf_test@night.bsp").isEmpty());
        assertEquals(dir.resolve("surf_test.bsp"), MapFolder.find(dir, "surf_test").orElseThrow());
    }

    /**
     * Scenario review recheck (2026-12-14): a map named like a built course (built-minecraft_overworld~r<rev>.json)
     * shared that course's board and runs folder, and /surf clear deleted them; surf_x~bonus1 would be surf_x's bonus.
     */
    @Test
    void mapsNamedLikeABuiltCourseOrABonusAreRefused() throws IOException {
        Path dir = MapFolder.under(Path.of("build", "tmp", "mapFolderBuiltTest"), "mcsurf");
        Files.createDirectories(dir);
        for (String n : List.of("surf_ok.bsp", "built-minecraft_overworld~r0123456789ab.json", "Built-x.bsp", "surf_x~bonus1.bsp",
            "surf_built-in.bsp")) {
            Files.write(dir.resolve(n), new byte[] {1});
        }
        assertEquals(List.of("surf_built-in.bsp", "surf_ok.bsp"), MapFolder.list(dir));
        assertEquals(List.of("built-minecraft_overworld~r0123456789ab.json", "Built-x.bsp", "surf_x~bonus1.bsp"), MapFolder.refused(dir));
        assertTrue(MapFolder.find(dir, "built-minecraft_overworld~r0123456789ab").isEmpty());
        assertTrue(MapFolder.refusal("surf_x~bonus1.bsp").startsWith("~"));
    }

    /** What the old check did: a relative folder, the file normalized, then startsWith: never true. */
    @Test
    void theOldCheckFailedForEveryFile() {
        Path dir = Path.of(".").resolve("mcsurf").resolve("maps");
        assertFalse(dir.resolve("surf_beginner.bsp").normalize().startsWith(dir));
    }
}
