package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The datapacks' copies never replace or delete a map they didn't put there (by hand, published or trusted). */
class DatapackCopiesTest {
    private static final String COPY = "pack.course.json", HAND = "pack.hand.json";
    private static final String MAP_A = "{\"a\":1}", MAP_B = "{\"b\":2}", MINE = "{\"mine\":true}";

    @TempDir
    Path dir;

    private static MapIndex empty() {
        return MapIndex.parse(MapIndex.HEADER + "\n");
    }

    private static MapIndex trusting(String name) {
        MapIndex i = empty();
        i.put(new MapIndex.Entry(MapIndex.sha256(MINE.getBytes(StandardCharsets.UTF_8)), MapIndex.State.TRUSTED, name, java.util.UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString(), "-"));
        return i;
    }

    private static Map<String, String> want(String... nameText) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < nameText.length; i += 2) m.put(nameText[i], nameText[i + 1]);
        return m;
    }

    private String read(String f) throws IOException {
        return Files.readString(dir.resolve(f), StandardCharsets.UTF_8);
    }

    @Test
    void aDatapacksOwnCopyIsKeptUpToDateAndGoesWithIt() throws IOException {
        DatapackCopies.Result r = DatapackCopies.write(dir, want(COPY, MAP_A), empty());
        assertEquals(List.of(COPY), r.copied());
        assertEquals(MAP_A, read(COPY));
        DatapackCopies.write(dir, want(COPY, MAP_B), empty());
        assertEquals(MAP_B, read(COPY), "its own copy follows the datapack");
        DatapackCopies.write(dir, want(), empty());
        assertFalse(Files.exists(dir.resolve(COPY)), "the datapack gone, so is its copy");
    }

    @Test
    void aMapPutThereByHandIsNeverReplaced() throws IOException {
        Files.writeString(dir.resolve(HAND), MINE, StandardCharsets.UTF_8);
        DatapackCopies.Result r = DatapackCopies.write(dir, want(HAND, MAP_A), empty());
        assertEquals(List.of(HAND), r.refused());
        assertTrue(r.copied().isEmpty());
        assertEquals(MINE, read(HAND), "the hand-put map is as it was");
        DatapackCopies.write(dir, want(), empty());
        assertEquals(MINE, read(HAND), "and isn't deleted when the datapack goes: it never was the datapack's");
    }

    @Test
    void aTrustedMapOfTheDottedNameIsNeverReplacedOrDeleted() throws IOException {
        // Copied by a datapack once, then replaced by hand and trusted under the same dotted name.
        DatapackCopies.write(dir, want(COPY, MAP_A), empty());
        Files.writeString(dir.resolve(COPY), MINE, StandardCharsets.UTF_8);
        MapIndex index = trusting(MapFolder.shortName(COPY));
        DatapackCopies.Result r = DatapackCopies.write(dir, want(COPY, MAP_B), index);
        assertEquals(List.of(COPY), r.refused());
        assertEquals(MINE, read(COPY), "the trusted map stays");
        DatapackCopies.write(dir, want(), index);
        assertEquals(MINE, read(COPY), "and isn't deleted when the datapack goes");
    }

    @Test
    void aCopyReplacedByHandIsNeverDeletedWhenItsDatapackGoes() throws IOException {
        // Copied, then replaced by hand while the server was stopped, left untrusted; then the datapack removed.
        DatapackCopies.write(dir, want(COPY, MAP_A), empty());
        Files.writeString(dir.resolve(COPY), MINE, StandardCharsets.UTF_8);
        DatapackCopies.write(dir, want(), empty());
        assertEquals(MINE, read(COPY), "the replacement isn't the datapack's copy any more, so it stays");
        DatapackCopies.write(dir, want(COPY, MAP_B), empty());
        assertEquals(MINE, read(COPY), "nor is it taken back when the datapack returns");
    }

    @Test
    void aCopyReplacedByHandIsNeverOverwrittenWhileItsDatapackStays() throws IOException {
        DatapackCopies.write(dir, want(COPY, MAP_A), empty());
        Files.writeString(dir.resolve(COPY), MINE, StandardCharsets.UTF_8);
        DatapackCopies.Result r = DatapackCopies.write(dir, want(COPY, MAP_B), empty());
        assertEquals(List.of(COPY), r.refused());
        assertEquals(MINE, read(COPY), "the datapack changed, but the file isn't its copy now");
        DatapackCopies.write(dir, want(), empty());
        assertEquals(MINE, read(COPY), "and the datapack going later doesn't delete it");
    }

    @Test
    void anOlderRecordWithoutDigestsNeverReplacesOrDeletes() throws IOException {
        // A record from before digests: it names the file, but can't say the file is still the copy.
        Files.writeString(dir.resolve(COPY), MINE, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve(DatapackCopies.RECORD), COPY + "\n", StandardCharsets.UTF_8);
        DatapackCopies.Result r = DatapackCopies.write(dir, want(COPY, MAP_B), empty());
        assertEquals(List.of(COPY), r.refused());
        assertEquals(MINE, read(COPY), "not overwritten");
        DatapackCopies.write(dir, want(), empty());
        assertEquals(MINE, read(COPY), "not deleted");
        assertEquals(List.of(COPY), Files.readAllLines(dir.resolve(DatapackCopies.RECORD)), "the uncertain entry is kept as it was");
    }

    @Test
    void anOlderRecordsCopyStillTheDatapacksIsTakenOn() throws IOException {
        Files.writeString(dir.resolve(COPY), MAP_A, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve(DatapackCopies.RECORD), COPY + "\n", StandardCharsets.UTF_8);
        assertEquals(List.of(COPY), DatapackCopies.write(dir, want(COPY, MAP_A), empty()).copied(), "exactly the datapack's text");
        DatapackCopies.write(dir, want(COPY, MAP_B), empty());
        assertEquals(MAP_B, read(COPY), "now recorded with its digest, it follows the datapack");
        DatapackCopies.write(dir, want(), empty());
        assertFalse(Files.exists(dir.resolve(COPY)));
    }

    @Test
    void aNameReachingOutOfTheFolderIsRefused() throws IOException {
        DatapackCopies.Result r = DatapackCopies.write(dir, want("../out.json", MAP_A), empty());
        assertEquals(List.of("../out.json"), r.refused());
        assertFalse(Files.exists(dir.resolveSibling("out.json")));
    }
}
