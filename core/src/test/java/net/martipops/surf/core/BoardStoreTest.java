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

/** A board that can't be saved takes no finish, so nothing ranks that a restart would lose (review, 2026-12-14). */
class BoardStoreTest {
    @TempDir
    Path dir;

    private static Leaderboard.Entry finish(String name, long ticks) {
        return new Leaderboard.Entry(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), name, ticks, 66.67, 0, List.of());
    }

    /**
     * The start's archive of older movement code's boards failed (a move or the marker write): the main board stays
     * closed. A finish there is refused with the reason, not ranked, and neither the board in memory nor the old
     * file on disk changes. Tagged boards have keys of their own and keep taking finishes.
     */
    @Test
    void aFailedMigrationKeepsTheMainBoardsFromTakingFinishes() throws IOException {
        Path main = dir.resolve("surf.times");
        Files.writeString(main, "old movement's times, not moved aside", StandardCharsets.UTF_8);
        BoardStore store = new BoardStore(null);
        store.mainOpen(false);

        BoardStore.Submitted s = store.submit("surf", main, Style.NORMAL, finish("a", 1000));
        assertNull(s.result(), "no rank for a finish that can't be kept");
        assertEquals(BoardStore.OLD_MOVEMENT, s.refused());
        assertEquals(0, store.board("surf", main).size(Style.NORMAL), "the board in memory is untouched");
        assertEquals("old movement's times, not moved aside", Files.readString(main), "and so is the file");
        assertNotNull(store.write("surf", main, store.board("surf", main)), "nor can anything else save it");
        assertEquals(BoardStore.OLD_MOVEMENT, store.submit("surf~bonus1", dir.resolve("surf~bonus1.times"), Style.NORMAL, finish("a", 900)).refused(),
            "bonus boards are main boards too");

        Path tagged = dir.resolve("surf@t100-a150-g800-v3500-auto-m3.times");
        BoardStore.Submitted t = store.submit("surf@t100-a150-g800-v3500-auto-m3", tagged, Style.NORMAL, finish("a", 1000));
        assertNull(t.refused(), "a tagged board isn't closed by the main boards' archive");
        assertTrue(t.result().personalBest());
        assertNull(t.notSaved());
        assertTrue(Files.isRegularFile(tagged));
    }

    /** Once the archive worked the main boards take finishes, rank them and save them. */
    @Test
    void anOpenMainBoardRanksAndSaves() {
        Path main = dir.resolve("surf.times");
        BoardStore store = new BoardStore(null);
        store.mainOpen(true);
        BoardStore.Submitted s = store.submit("surf", main, Style.NORMAL, finish("a", 1000));
        assertNull(s.refused());
        assertEquals(1, s.result().rank());
        assertNull(s.notSaved());
        assertTrue(Files.isRegularFile(main));
        assertEquals(1, BoardFile.read(main).board().size(Style.NORMAL));
    }

    /** A board whose file couldn't be read (BoardFile's lock) refuses finishes the same way. */
    @Test
    void anUnreadableBoardTakesNoFinish() throws IOException {
        Path f = dir.resolve("surf@m2.times");
        Files.createDirectories(f); // a directory where the file should be: it can't be read
        BoardStore store = new BoardStore(null);
        store.mainOpen(true);
        BoardStore.Submitted s = store.submit("surf@m2", f, Style.NORMAL, finish("a", 1000));
        assertNull(s.result());
        assertEquals(BoardStore.UNREADABLE, s.refused());
        assertEquals(0, store.board("surf@m2", f).size(Style.NORMAL));
        assertTrue(Files.isDirectory(f), "nothing was written over it");
        store.forget("surf@m2");
        assertFalse(store.keys().contains("surf@m2"));
    }
}
