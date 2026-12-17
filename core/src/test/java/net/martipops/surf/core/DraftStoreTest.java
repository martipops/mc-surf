package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Drafts on disk: the same build twice is the same bytes, quotas hold, a crash leaves the old draft, a restart reads it. */
class DraftStoreTest {
    private static final UUID STEVE = UUID.fromString("0f1e2d3c-4b5a-4968-8776-655443322110"),
        ALEX = UUID.fromString("1a2b3c4d-5e6f-4a1b-9c2d-3e4f5a6b7c8d");
    /** Room for a draft to grow by a few digits, far less than a draft. */
    private static final int SLACK_BYTES = 64;
    private static final String MORNING = "2026-12-15T10:00:00Z", NOON = "2026-12-15T12:00:00Z";

    @TempDir
    Path tmp;

    /** A build: one box at x, a start on it. */
    static BiFunction<String, String, SurfMap> build(double x) {
        return (id, at) -> MapDraft.build("surf_minecart", "Steve", "", id, new SurfMap.Made("1.4.0", Physics.MOVEMENT, at, ""),
            List.of(Brush.box(0, Tracks.BUILT, 0x336699, x, 0, 0, x + 4, 1, 4)),
            List.of(new Zone(Tracks.BUILT, 0, 1, 0, 4, 4, 4, 2, 1, 2, 0, Zone.Kind.START, 0, List.of(), Zone.Filter.ANY, Zone.MAIN)),
            "", V3.ZERO, 0).map();
    }

    @Test
    void theSameBuildSavesTheSameBytesTwice() throws Exception {
        DraftStore store = new DraftStore(tmp);
        DraftStore.Saved first = store.save(STEVE, "surf_minecart", build(0), MORNING);
        assertEquals(DraftStore.Outcome.WRITTEN, first.outcome());
        byte[] bytes = Files.readAllBytes(first.file());
        DraftStore.Saved again = store.save(STEVE, "surf_minecart", build(0), NOON);
        assertEquals(DraftStore.Outcome.UNCHANGED, again.outcome(), "nothing changed, so nothing is written");
        assertArrayEquals(bytes, Files.readAllBytes(first.file()));
        assertEquals(MORNING, again.map().saved.made().at(), "made.at moves only when the content does");
        // Changed: written again, the same id, a new made.at.
        DraftStore.Saved moved = store.save(STEVE, "surf_minecart", build(1), NOON);
        assertEquals(DraftStore.Outcome.WRITTEN, moved.outcome());
        assertEquals(first.map().saved.id(), moved.map().saved.id(), "the same map, a new version");
        assertEquals(NOON, moved.map().saved.made().at());
        assertNotEquals(first.map().revision(), moved.map().revision());
    }

    @Test
    void aDraftReadsBackAfterARestart() throws Exception {
        SurfMap saved = new DraftStore(tmp).save(STEVE, "surf_minecart", build(0), MORNING).map();
        DraftStore restarted = new DraftStore(tmp);
        SurfMap back = restarted.read(STEVE, "surf_minecart");
        assertEquals(saved.encode(), back.encode());
        assertEquals(saved.revision(), back.revision());
        assertTrue(back.revisionMatches());
        assertEquals(List.of("surf_minecart"), restarted.names(STEVE));
        assertTrue(Files.isRegularFile(tmp.resolve(STEVE.toString()).resolve("surf_minecart.json")), "in the player's own folder");
    }

    @Test
    void aCrashBeforeTheRenameLeavesTheOldDraft() throws Exception {
        DraftStore store = new DraftStore(tmp);
        SurfMap old = store.save(STEVE, "surf_minecart", build(0), MORNING).map();
        Path partial = tmp.resolve(STEVE.toString()).resolve("surf_minecart.json" + DraftStore.PARTIAL);
        Files.writeString(partial, "{\"format\": 2, \"half a fi");
        assertEquals(List.of("surf_minecart"), store.names(STEVE), "a .partial isn't a draft");
        assertEquals(old.encode(), store.read(STEVE, "surf_minecart").encode(), "the old draft is whole");
        assertEquals(DraftStore.Outcome.WRITTEN, store.save(STEVE, "surf_minecart", build(1), NOON).outcome(), "and the next save goes through");
        assertTrue(Files.notExists(partial), "over the stale .partial");
    }

    @Test
    void quotasHold() throws Exception {
        DraftStore store = new DraftStore(tmp, 2, Long.MAX_VALUE, DraftStore.GZIP_OVER);
        store.save(STEVE, "a", build(0), MORNING);
        store.save(STEVE, "b", build(0), MORNING);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> store.save(STEVE, "c", build(0), MORNING));
        assertTrue(e.getMessage().contains("2 drafts"), e.getMessage());
        assertEquals(DraftStore.Outcome.WRITTEN, store.save(STEVE, "a", build(1), NOON).outcome(), "replacing one of them is fine");
        store.save(ALEX, "c", build(0), MORNING);
        // The server's bytes: room for what's there and a few bytes more, not another draft.
        DraftStore full = new DraftStore(tmp, 20, store.totalBytes() + SLACK_BYTES, DraftStore.GZIP_OVER);
        e = assertThrows(IllegalArgumentException.class, () -> full.save(ALEX, "d", build(0), MORNING));
        assertTrue(e.getMessage().contains("full"), e.getMessage());
        assertEquals(DraftStore.Outcome.WRITTEN, full.save(ALEX, "c", build(1), NOON).outcome(), "the same size in place of its old self");
    }

    @Test
    void largeDraftsAreGzippedInTheSameOneFile() throws Exception {
        Path file = tmp.resolve(STEVE.toString()).resolve("surf_minecart" + DraftStore.JSON);
        DraftStore gzipping = new DraftStore(tmp, 20, Long.MAX_VALUE, 1);
        DraftStore.Saved s = gzipping.save(STEVE, "surf_minecart", build(0), MORNING);
        assertEquals(file, s.file());
        byte[] stored = Files.readAllBytes(file);
        assertTrue((stored[0] & 0xff) == 0x1f && (stored[1] & 0xff) == 0x8b, "gzip, by its first bytes");
        assertEquals(s.map().revision(), gzipping.read(STEVE, "surf_minecart").revision());
        // Plain again: the same file, renamed over in one step, so there's never a second copy to choose between.
        DraftStore.Saved p = new DraftStore(tmp).save(STEVE, "surf_minecart", build(1), NOON);
        assertEquals(file, p.file());
        assertEquals('{', Files.readAllBytes(file)[0]);
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count(), "one file for the draft");
        }
    }

    @Test
    void draftsShareOneNamespaceWithoutCase() throws Exception {
        DraftStore store = new DraftStore(tmp);
        store.save(STEVE, "surf_minecart", build(0), MORNING);
        assertEquals(STEVE, store.otherOwner(ALEX, "surf_minecart"));
        assertNull(store.otherOwner(STEVE, "surf_minecart"), "your own isn't another's");
        assertNull(store.otherOwner(ALEX, "surf_other"));
        // A file put in by hand in another case is the same name.
        Files.createDirectories(tmp.resolve(ALEX.toString()));
        Files.copy(tmp.resolve(STEVE.toString()).resolve("surf_minecart.json"), tmp.resolve(ALEX.toString()).resolve("Surf_Other.json"));
        assertEquals(ALEX, store.otherOwner(STEVE, "surf_other"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> store.save(STEVE, "surf_other", build(0), MORNING));
        assertTrue(e.getMessage().contains("another player"), e.getMessage());
    }

    @Test
    void twoPlayersSavingOneNameAtOnceGetOneDraft() throws Exception {
        DraftStore store = new DraftStore(tmp);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1), inMake = new java.util.concurrent.CountDownLatch(1);
        // Steve's save holds while it's being made; Alex tries the same name meanwhile.
        BiFunction<String, String, SurfMap> slow = (id, at) -> {
            inMake.countDown();
            await(go);
            return build(0).apply(id, at);
        };
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        java.util.concurrent.Future<DraftStore.Saved> steve = pool.submit(() -> store.save(STEVE, "surf_minecart", slow, MORNING));
        await(inMake);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> new DraftStore(tmp).save(ALEX, "surf_minecart", build(0), MORNING),
            "another store on the same folder shares the reservation");
        assertTrue(e.getMessage().contains("another player is saving"), e.getMessage());
        go.countDown();
        assertEquals(DraftStore.Outcome.WRITTEN, steve.get(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS).outcome());
        pool.shutdown();
        assertNull(new DraftStore(tmp).file(ALEX, "surf_minecart"));
    }

    @Test
    void twoDraftsThatFitAloneButNotTogether() throws Exception {
        long one = new DraftStore(tmp.resolve("measure")).save(STEVE, "a", build(0), MORNING).bytes();
        Path root = tmp.resolve("full");
        java.util.concurrent.CyclicBarrier bothMade = new java.util.concurrent.CyclicBarrier(2);
        BiFunction<String, String, SurfMap> together = (id, at) -> {
            try {
                bothMade.await(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            return build(0).apply(id, at);
        };
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var steve = pool.submit(() -> new DraftStore(root, 20, one + SLACK_BYTES, DraftStore.GZIP_OVER).save(STEVE, "a", together, MORNING));
        var alex = pool.submit(() -> new DraftStore(root, 20, one + SLACK_BYTES, DraftStore.GZIP_OVER).save(ALEX, "b", together, MORNING));
        int written = 0, refused = 0;
        for (var f : List.of(steve, alex)) {
            try {
                f.get(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
                written++;
            } catch (java.util.concurrent.ExecutionException ex) {
                assertTrue(ex.getCause() instanceof IllegalArgumentException && ex.getCause().getMessage().contains("full"), String.valueOf(ex.getCause()));
                refused++;
            }
        }
        pool.shutdown();
        assertEquals(List.of(1, 1), List.of(written, refused), "both were made at once; only one fits");
        assertTrue(new DraftStore(root).totalBytes() <= one + SLACK_BYTES);
    }

    @Test
    void reconcileClearsWhatACrashLeft() throws Exception {
        DraftStore store = new DraftStore(tmp);
        store.save(STEVE, "surf_minecart", build(0), MORNING);
        Path partial = tmp.resolve(STEVE.toString()).resolve("surf_other.json" + DraftStore.PARTIAL);
        Files.writeString(partial, "half");
        long before = store.totalBytes();
        assertTrue(before > Files.size(partial), "a .partial takes room too, until it's cleared");
        assertEquals(1, store.reconcile());
        assertTrue(Files.notExists(partial));
        assertEquals(List.of("surf_minecart"), store.names(STEVE));
    }

    @Test
    void theBudgetHolds() {
        SaveBudget b = new SaveBudget();
        UUID a = STEVE, c = ALEX, d = UUID.fromString("2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e");
        assertNull(b.start(a, 0));
        assertTrue(b.start(a, 0).contains("still being written"), "one save at a time per player");
        assertNull(b.start(c, 0));
        assertTrue(b.start(d, 0).contains("busy"), "two at once per server");
        b.finish(c, false, 1);
        assertNull(b.start(c, 1), "a save refused before it ran doesn't count against the minute");
        b.finish(a, true, 10);
        b.finish(c, true, 10);
        assertTrue(b.start(a, 69).contains("one save a minute"), "one that ran does, written or not");
        assertNull(b.start(a, 70));
        assertEquals(1, b.running());
    }

    private static final int WAIT_SECONDS = 10;

    private static void await(java.util.concurrent.CountDownLatch l) {
        try {
            if (!l.await(WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("timed out");
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
