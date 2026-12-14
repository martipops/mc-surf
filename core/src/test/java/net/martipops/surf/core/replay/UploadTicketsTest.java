package net.martipops.surf.core.replay;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class UploadTicketsTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);

    @Test
    void aResultCountsOnceForItsOwnTicket() {
        UploadTickets t = new UploadTickets();
        long a = t.start(A);
        assertTrue(t.wanted(A, a));
        assertTrue(t.claim(A, a));
        assertFalse(t.claim(A, a), "only once");
    }

    @Test
    void aFinishTimingOutCancelsItsDecode() {
        // The review's case: the finish's wait runs out while its upload is still being decoded; the late result
        // must not come back (to be held, and picked up by a later finish with the same time).
        UploadTickets t = new UploadTickets();
        long late = t.start(A);
        t.cancel(A); // the finish timed out (or was refused)
        assertFalse(t.wanted(A, late), "the decoder can skip it");
        assertFalse(t.claim(A, late), "its result isn't used");
        // The next run's upload counts as usual.
        long next = t.start(A);
        assertTrue(t.claim(A, next));
    }

    @Test
    void aNewerUploadReplacesAnOlderOneAndAFailureLeavesTheNewer() {
        UploadTickets t = new UploadTickets();
        long old = t.start(A), newer = t.start(A);
        assertFalse(t.claim(A, old));
        t.drop(A, old); // the old decode failed after the newer started
        assertTrue(t.wanted(A, newer));
        t.drop(A, newer);
        assertFalse(t.claim(A, newer), "a failed decode's ticket is gone");
    }

    @Test
    void playersDontCancelEachOther() {
        UploadTickets t = new UploadTickets();
        long a = t.start(A), b = t.start(B);
        t.cancel(A);
        assertTrue(t.claim(B, b));
        assertFalse(t.claim(A, a));
    }
}
