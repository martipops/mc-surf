package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LeaderboardTest {
    private static final double RATE = 66.666666;
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3);

    private static Leaderboard.Entry e(UUID p, String name, long ticks, long date) {
        return new Leaderboard.Entry(p, name, ticks, RATE, date, List.of(new RunTimer.Split(1, ticks / 2)));
    }

    @Test
    void personalBestsRanksAndRecords() {
        Leaderboard b = new Leaderboard();
        Leaderboard.Result r = b.submit(Style.NORMAL, e(A, "alice", 1000, 1));
        assertTrue(r.record());
        assertNull(r.previous());
        r = b.submit(Style.NORMAL, e(B, "bob", 900, 2));
        assertTrue(r.record());
        assertEquals("alice", r.recordBefore().name());
        r = b.submit(Style.NORMAL, e(A, "alice", 1100, 3));
        assertFalse(r.personalBest());
        assertEquals(2, r.rank());
        r = b.submit(Style.NORMAL, e(A, "alice", 950, 4));
        assertTrue(r.personalBest());
        assertFalse(r.record());
        assertEquals(1000, r.previous().ticks());
        b.submit(Style.NORMAL, e(C, "carol", 950, 5)); // ties alice: the earlier run ranks first
        assertEquals(List.of("bob", "alice", "carol"), b.top(Style.NORMAL, 10).stream().map(Leaderboard.Entry::name).toList());
        assertEquals(2, b.top(Style.NORMAL, 2).size());
    }

    @Test
    void anAdminTakesATimeOffByName() {
        Leaderboard b = new Leaderboard();
        b.submit(Style.NORMAL, e(A, "alice", 1000, 1));
        b.submit(Style.SIDEWAYS, e(A, "alice", 2000, 2));
        b.submit(Style.NORMAL, e(B, "bob", 900, 3));
        assertEquals(3, b.size());
        assertEquals(A, b.playerNamed("ALICE"));
        assertNull(b.playerNamed("carol"));
        assertEquals(1, b.remove(Style.SIDEWAYS, A), "one style");
        assertEquals(1, b.remove(null, A), "every style: the normal one left");
        assertEquals(0, b.remove(null, A));
        assertEquals("bob", b.record(Style.NORMAL).name());
        assertEquals(1, b.size());
    }

    @Test
    void stylesAreSeparate() {
        Leaderboard b = new Leaderboard();
        b.submit(Style.NORMAL, e(A, "alice", 1000, 1));
        assertTrue(b.submit(Style.SIDEWAYS, e(A, "alice", 2000, 2)).record());
        assertEquals(1000, b.best(Style.NORMAL, A).ticks());
        assertEquals(0, b.rank(Style.W_ONLY, A));
    }

    @Test
    void sliceAndGaps() {
        Leaderboard b = new Leaderboard();
        for (int i = 0; i < 20; i++) b.submit(Style.NORMAL, e(new UUID(1, i), "p" + i, 1000 + i, i));
        b.submit(Style.SIDEWAYS, e(A, "alice", 5000, 1));
        b.submit(Style.NORMAL, e(A, "alice", 3000, 30));
        Leaderboard s = b.slice(Style.NORMAL, 5, A);
        assertEquals(6, s.size(Style.NORMAL));
        assertEquals(3000, s.best(Style.NORMAL, A).ticks());
        assertEquals(0, s.size(Style.SIDEWAYS));
        Leaderboard.Entry pb = s.best(Style.NORMAL, A); // split at CP1: 1500 ticks
        assertEquals(3.0, pb.splitGap(1, 1500 + 200, RATE), 1e-3);
        assertTrue(Double.isNaN(pb.splitGap(2, 10, RATE)));
        assertEquals("-0.250", RunTimer.formatDelta(-0.25));
        assertEquals("+1:02.000", RunTimer.formatDelta(62));
    }

    @Test
    void roundTrip() {
        Leaderboard b = new Leaderboard();
        b.submit(Style.NORMAL, e(A, "alice", 1000, 1));
        b.submit(Style.HALF_SIDEWAYS, new Leaderboard.Entry(B, "bob", 1234, 100, 7, List.of()));
        Leaderboard back = Leaderboard.decode(b.encode() + "garbage line\n");
        assertEquals(1000, back.best(Style.NORMAL, A).ticks());
        assertEquals(500, back.best(Style.NORMAL, A).split(1).ticks());
        assertEquals(100, back.best(Style.HALF_SIDEWAYS, B).tickRate());
        assertTrue(back.best(Style.HALF_SIDEWAYS, B).splits().isEmpty());
    }
}
