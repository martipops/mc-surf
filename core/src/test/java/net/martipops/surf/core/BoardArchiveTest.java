package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoardArchiveTest {
    @TempDir
    Path dir;

    private void write(String name, String text) throws IOException {
        Files.writeString(dir.resolve(name), text, StandardCharsets.UTF_8);
    }

    /** Main and bonus boards of the old movement move aside with their times; other physics' boards stay. */
    @Test
    void theOldMovementsMainBoardsMoveAsideOnce() throws IOException {
        write("surf_kitsune.times", "kitsune times");
        write("surf_kitsune~bonus1.times", "bonus times");
        write("surf_kitsune@t100-a150-g800-v3500-auto.times", "custom times");
        var moved = BoardArchive.archiveOldMovement(dir, null);
        assertEquals(2, moved.size(), moved.toString());
        assertFalse(Files.exists(dir.resolve("surf_kitsune.times")), "the main board starts empty for the new movement");
        assertEquals("kitsune times", Files.readString(dir.resolve("surf_kitsune@m1.times")), "its times kept, set apart");
        assertEquals("bonus times", Files.readString(dir.resolve("surf_kitsune~bonus1@m1.times")));
        assertTrue(Files.exists(dir.resolve("surf_kitsune@t100-a150-g800-v3500-auto.times")), "a movement-1 tag's board stays");
        assertEquals(Physics.MOVEMENT, BoardArchive.movement(dir));
        assertTrue(BoardArchive.ready(dir));
        // New times on the main board are the new movement's: a second start moves nothing.
        write("surf_kitsune.times", "new times");
        assertTrue(BoardArchive.archiveOldMovement(dir, null).isEmpty());
        assertEquals("new times", Files.readString(dir.resolve("surf_kitsune.times")));
    }

    /**
     * A server marked movement 2 (the rampbug fixes) meets movement 3 (the tracer's leave fix): its boards and runs go
     * to @m2, beside the @m1 archives an earlier move left, which stay as they are.
     */
    @Test
    void aMovementTwoServersBoardsGoToTheirOwnArchive() throws IOException {
        write(BoardArchive.MARKER, "2");
        write("surf.times", "movement 2 times");
        write("surf@m1.times", "movement 1 times");
        write("surf@t66.67-a150-g800-v3500-auto-m2.times", "movement 2 custom");
        Path runs = dir.resolve("replays").resolve("runs");
        Files.createDirectories(runs);
        Files.writeString(runs.resolve("p.mcsr"), "movement 2 run", StandardCharsets.UTF_8);
        var moved = BoardArchive.archiveOldMovement(dir, runs);
        assertTrue(moved.contains("surf.times -> surf@m2.times"), moved.toString());
        assertTrue(moved.contains("runs -> runs@m2"), moved.toString());
        assertEquals(2, moved.size(), moved.toString());
        assertEquals("movement 2 times", Files.readString(dir.resolve("surf@m2.times")));
        assertEquals("movement 1 times", Files.readString(dir.resolve("surf@m1.times")), "the older archive stays");
        assertTrue(Files.exists(dir.resolve("surf@t66.67-a150-g800-v3500-auto-m2.times")), "a movement-2 tag's board stays");
        assertEquals("movement 2 run", Files.readString(dir.resolve("replays").resolve("runs@m2").resolve("p.mcsr")));
        assertEquals(3, BoardArchive.movement(dir));
        assertTrue(BoardArchive.ready(dir));
    }

    /**
     * Review recheck of 2026-12-14: a new server has no times folder; its first board, saved after the first start,
     * was taken for an old movement's on the next start. The folder is made and marked on the first start now.
     */
    @Test
    void aNewServersFirstBoardIsKeptOnTheNextStart() throws IOException {
        Path fresh = dir.resolve("times");
        assertTrue(BoardArchive.archiveOldMovement(fresh, null).isEmpty());
        assertTrue(BoardArchive.ready(fresh), "made and marked");
        Files.writeString(fresh.resolve("surf.times"), "first new times", StandardCharsets.UTF_8);
        assertTrue(BoardArchive.archiveOldMovement(fresh, null).isEmpty(), "the next start moves nothing");
        assertEquals("first new times", Files.readString(fresh.resolve("surf.times")));
    }

    /** An archive name already taken (a copy restored, a start cut short): the old board still leaves, numbered. */
    @Test
    void aTakenArchiveNameNeverLeavesOldTimesOnTheMainBoard() throws IOException {
        write("surf.times", "old times");
        write("surf@m1.times", "older archive");
        write("surf@m1.2.times", "another");
        var moved = BoardArchive.archiveOldMovement(dir, null);
        assertEquals(1, moved.size(), moved.toString());
        assertFalse(Files.exists(dir.resolve("surf.times")), "nothing old is left on the main board");
        assertEquals("old times", Files.readString(dir.resolve("surf@m1.3.times")));
        assertEquals("older archive", Files.readString(dir.resolve("surf@m1.times")), "and nothing is overwritten");
        assertEquals("another", Files.readString(dir.resolve("surf@m1.2.times")));
    }

    /** Saved personal best runs (the ghosts) move aside with the boards: a new PB isn't held to an old run. */
    @Test
    void savedRunsMoveAsideWithTheBoards() throws IOException {
        Path runs = dir.resolve("replays").resolve("runs");
        Files.createDirectories(runs.resolve("surf_kitsune"));
        Files.writeString(runs.resolve("surf_kitsune").resolve("player.mcsr"), "old run", StandardCharsets.UTF_8);
        Path times = dir.resolve("times");
        Files.createDirectories(times);
        var moved = BoardArchive.archiveOldMovement(times, runs);
        assertTrue(moved.contains("runs -> runs@m1"), moved.toString());
        assertFalse(Files.exists(runs));
        assertEquals("old run", Files.readString(dir.resolve("replays").resolve("runs@m1").resolve("surf_kitsune").resolve("player.mcsr")));
    }

    /** If a board can't be moved, the folder isn't marked, so the server keeps its main boards closed. */
    @Test
    void aFailedMoveLeavesTheBoardsClosed() throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"), "needs file permissions");
        write("surf.times", "old times");
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeTrue(!Files.isWritable(dir), "the folder can still be written (root)");
            assertThrows(IOException.class, () -> BoardArchive.archiveOldMovement(dir, null));
            assertFalse(BoardArchive.ready(dir));
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    /** A server with no times yet has nothing to move. */
    @Test
    void nothingToMoveIsFine() throws IOException {
        assertTrue(BoardArchive.archiveOldMovement(dir, null).isEmpty());
        assertEquals(Physics.MOVEMENT, BoardArchive.movement(dir));
        assertFalse(BoardArchive.ready(dir.resolve("missing")), "a folder never marked isn't ready");
    }

    /** New tags name the movement, so a new custom-physics time never lands on an old board. */
    @Test
    void tagsNameTheirMovement() {
        Physics p = new Physics(100, 150, 150, 800, 3500, true);
        String tag = p.tag(false);
        assertEquals(Physics.MOVEMENT, Physics.movement(tag));
        assertEquals(1, Physics.movement("t100-a150-g800-v3500-auto"), "a tag from before versions is movement 1");
        assertEquals(p, Physics.parse(tag));
        assertEquals(p, Physics.parse("t100-a150-g800-v3500-auto"), "and still reads");
        assertFalse(tag.equals("t100-a150-g800-v3500-auto"), "so the two never share a board");
        assertEquals("surf@m1", BoardArchive.archiveKey("surf", 1), "where times from before versions go");
    }
}
