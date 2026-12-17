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
        assertTrue(Files.isRegularFile(main));
        assertEquals(1, BoardFile.read(main).board().size(Style.NORMAL));
    }

    /**
     * Scenario second pass (2026-12-15): a personal best whose write fails (here the board's folder is a file) was
     * put on the board in memory first, ranked and announced, and gone after a restart. Now the write comes first:
     * it fails, so the finish is refused, nothing ranks, the board in memory is as it was, and after a restart the
     * file still holds just the old time.
     */
    @Test
    void aPersonalBestNotWrittenIsRefusedAndTheBoardKeepsItsOldTimes() throws IOException {
        Path f = dir.resolve("surf@m2.times");
        BoardStore store = new BoardStore(null);
        store.mainOpen(true);
        assertNull(store.submit("surf@m2", f, Style.NORMAL, finish("a", 2000)).refused());
        // A folder where the write's partial file goes: the next write fails, the board's file left as it is.
        Files.createDirectories(f.resolveSibling(f.getFileName() + ".partial"));
        BoardStore.Submitted s = store.submit("surf@m2", f, Style.NORMAL, finish("a", 1000));
        assertNull(s.result(), "not ranked");
        assertNotNull(s.refused());
        assertEquals(2000, store.board("surf@m2", f).best(Style.NORMAL, finish("a", 0).player()).ticks(),
            "the board in memory keeps the old best");
        BoardStore.Submitted slower = store.submit("surf@m2", f, Style.NORMAL, finish("a", 3000));
        assertFalse(slower.result().personalBest(), "a slower time ranks against the old best, not the refused one");
        // A restart over the same files: the board is what was written, the old time.
        BoardStore fresh = new BoardStore(null);
        fresh.mainOpen(true);
        assertEquals(2000, fresh.board("surf@m2", f).best(Style.NORMAL, finish("a", 0).player()).ticks());
        assertEquals(1, fresh.board("surf@m2", f).size(Style.NORMAL));
    }

    /**
     * Bug hunt (2026-12-15): old times moved onto a board (ServerSurf.migrateTimes) went into the board in memory
     * before it was saved, so a board that couldn't be written showed (and later wrote) times that weren't on disk.
     * submitAll writes a copy first: on a failed write the board in memory is as it was.
     */
    @Test
    void oldTimesNotWrittenLeaveTheBoardAsItWas() throws IOException {
        Path f = dir.resolve("surf@m1.times");
        BoardStore store = new BoardStore(null);
        store.mainOpen(true);
        assertNull(store.submit("surf@m1", f, Style.NORMAL, finish("a", 2000)).refused());
        Files.createDirectories(f.resolveSibling(f.getFileName() + ".partial"));
        assertNotNull(store.submitAll("surf@m1", f, Style.NORMAL, List.of(finish("b", 1500), finish("c", 2500))), "not written");
        assertEquals(1, store.board("surf@m1", f).size(Style.NORMAL), "the board in memory keeps only its own time");
        // Written once it can be: both on the board, in memory and on disk.
        Files.delete(f.resolveSibling(f.getFileName() + ".partial"));
        assertNull(store.submitAll("surf@m1", f, Style.NORMAL, List.of(finish("b", 1500), finish("c", 2500))));
        assertEquals(3, store.board("surf@m1", f).size(Style.NORMAL));
        BoardStore fresh = new BoardStore(null);
        fresh.mainOpen(true);
        assertEquals(3, fresh.board("surf@m1", f).size(Style.NORMAL));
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

    /**
     * Scenario review recheck 2 (2026-12-14): a built course passes through a revision per edit, and each was sent its
     * board, which kept an empty board in memory for every one. Shown, a board with no file isn't kept; one with times
     * (on disk or taken this session) is, and shows them.
     */
    @Test
    void boardsOnlyShownArentKept() throws IOException {
        BoardStore store = new BoardStore(null);
        store.mainOpen(true);
        for (int i = 0; i < 100; i++) {
            assertEquals(0, store.view("built-x~r" + i, dir.resolve("built-x~r" + i + ".times")).size(Style.NORMAL));
        }
        assertTrue(store.keys().isEmpty(), "no empty board kept for a revision only looked at");
        Path f = dir.resolve("built-x~r1.times");
        store.submit("built-x~r1", f, Style.NORMAL, finish("a", 1000));
        assertEquals(1, store.view("built-x~r1", f).size(Style.NORMAL));
        assertEquals(java.util.Set.of("built-x~r1"), store.keys());
        BoardStore fresh = new BoardStore(null);
        fresh.mainOpen(true);
        assertEquals(1, fresh.view("built-x~r1", f).size(Style.NORMAL), "read from its file after a restart");
    }
}
