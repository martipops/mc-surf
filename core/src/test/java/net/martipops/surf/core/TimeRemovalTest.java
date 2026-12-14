package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /surf admin times remove: the board saved first, the kept runs moved aside after; never half done. */
class TimeRemovalTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);
    private static final double RATE = 66.6667;
    private static final long NOW = 1234;

    @TempDir
    Path dir;

    private static Leaderboard board() {
        Leaderboard b = new Leaderboard();
        b.submit(Style.NORMAL, new Leaderboard.Entry(A, "alice", 1000, RATE, 1, List.of()));
        b.submit(Style.NORMAL, new Leaderboard.Entry(B, "bob", 900, RATE, 2, List.of()));
        return b;
    }

    private Path run(String name) throws IOException {
        Path f = dir.resolve(name);
        Files.writeString(f, "run");
        return f;
    }

    @Test
    void aFailedSaveChangesNothing() throws IOException {
        Leaderboard b = board();
        Path run = run("alice.mcsr");
        TimeRemoval.Result r = TimeRemoval.remove(b, null, A, x -> false, List.of(run), NOW);
        assertFalse(r.saved());
        assertNull(r.board(), "no new board to use");
        assertEquals(2, b.size(), "the board in use still has the time");
        assertTrue(Files.exists(run), "and the run is still there: its ghost and the board agree");
    }

    @Test
    void savedFirstThenTheRunsMoveAside() throws IOException {
        Leaderboard b = board();
        Path run = run("alice.mcsr");
        Path missing = dir.resolve("alice-sw.mcsr");
        Leaderboard[] saved = new Leaderboard[1];
        TimeRemoval.Result r = TimeRemoval.remove(b, null, A, x -> {
            saved[0] = x;
            // The save comes before any run moves.
            assertTrue(Files.exists(run));
            return true;
        }, List.of(run, missing), NOW);
        assertTrue(r.done(), r.problems().toString());
        assertEquals(1, r.removed());
        assertEquals(1, r.board().size());
        assertEquals(r.board(), saved[0], "the board saved is the one to use");
        assertEquals(2, b.size(), "the old board isn't changed in place");
        assertFalse(Files.exists(run));
        assertTrue(Files.exists(dir.resolve("alice.mcsr" + TimeRemoval.REMOVED + NOW)), "kept aside, not deleted");
    }

    @Test
    void aRunThatCantMoveIsReported() throws IOException {
        Leaderboard b = board();
        // The run's aside name is taken by a folder with something in it, so the move fails.
        Path run = run("alice.mcsr");
        Path aside = dir.resolve("alice.mcsr" + TimeRemoval.REMOVED + NOW);
        Files.createDirectories(aside.resolve("full"));
        TimeRemoval.Result r = TimeRemoval.remove(b, null, A, x -> true, List.of(run), NOW);
        assertTrue(r.saved());
        assertFalse(r.done(), "off the board, but the run stayed: not a plain success");
        assertEquals(1, r.problems().size());
        assertTrue(Files.exists(run));
    }

    @Test
    void noTimeNoSave() {
        Leaderboard b = board();
        TimeRemoval.Result r = TimeRemoval.remove(b, null, new UUID(0, 9), x -> {
            throw new AssertionError("nothing to save");
        }, List.of(), NOW);
        assertEquals(0, r.removed());
    }
}
