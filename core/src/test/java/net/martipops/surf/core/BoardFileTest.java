package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Review recheck 3 (2026-12-14): saving a board must never lose times its file held. */
class BoardFileTest {
    @TempDir
    Path dir;

    private static Leaderboard oneTime(long ticks) {
        Leaderboard b = new Leaderboard();
        b.submit(Style.NORMAL, new Leaderboard.Entry(new UUID(1, 2), "someone", ticks, 66.67, 0, List.of()));
        return b;
    }

    @Test
    void aMissingBoardStartsEmptyAndSaves() throws IOException {
        Path f = dir.resolve("surf.times");
        BoardFile.Loaded l = BoardFile.read(f);
        assertTrue(l.saveable());
        assertNull(l.problem());
        BoardFile.write(f, oneTime(1000));
        assertEquals(1, BoardFile.read(f).board().size(Style.NORMAL));
    }

    /**
     * The reviewer's case: an old-movement archive (surf@m1.times) that can't be read, and the legacy import about to
     * save onto it. The board is locked: the file stays as it is (nothing saved over it).
     */
    @Test
    void aBoardThatCantBeReadIsNeverSavedOver() throws IOException {
        Path f = dir.resolve("surf@m1.times");
        Files.createDirectories(f); // something there that can't be read as a file
        BoardFile.Loaded l = BoardFile.read(f);
        assertFalse(l.saveable(), "locked");
        assertNotNull(l.problem(), "and said why");
        assertTrue(Files.isDirectory(f), "left as it is");
    }

    /** Damaged lines are left out of the board, but the file as it was is copied aside first, whole. */
    @Test
    void damagedLinesAreKeptInACopyBeforeAnySave() throws IOException {
        Path f = dir.resolve("surf.times");
        String good = oneTime(1000).encode();
        String text = good + "normal not-a-uuid 12 x\nthis line is damaged\n";
        Files.writeString(f, text, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("surf.times.damaged"), "an earlier copy", StandardCharsets.UTF_8);
        BoardFile.Loaded l = BoardFile.read(f);
        assertTrue(l.saveable());
        assertEquals(1, l.board().size(Style.NORMAL), "the good time read");
        assertTrue(l.problem().contains("2 damaged"), l.problem());
        assertEquals(text, Files.readString(dir.resolve("surf.times.damaged.2")), "the whole file kept, beside the earlier copy");
        assertEquals("an earlier copy", Files.readString(dir.resolve("surf.times.damaged")));
        BoardFile.write(f, l.board());
        assertEquals(good, Files.readString(f));
    }

    /** A file whose lines are all fine (and blank lines) needs no copy. */
    @Test
    void aGoodBoardIsReadAsItIs() throws IOException {
        Path f = dir.resolve("surf.times");
        Files.writeString(f, oneTime(1000).encode() + "\n\n", StandardCharsets.UTF_8);
        BoardFile.Loaded l = BoardFile.read(f);
        assertTrue(l.saveable());
        assertNull(l.problem());
        try (var s = Files.list(dir)) {
            assertEquals(1, s.count(), "no copy made");
        }
    }
}
