package net.martipops.surf.core.replay;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Which run upload's decode still counts, per player, for the server's upload decoder (server/Runs): each decode
 * gets a ticket when it starts, and its result is used only if the ticket is still that player's when it comes back.
 * A newer upload replaces the ticket; anything that ends the finish's wait (a refusal, its timeout, a failed decode)
 * cancels it, so a late result can't come back as a recording waiting for a finish. Safe across threads.
 */
public final class UploadTickets {
    private final AtomicLong next = new AtomicLong();
    private final Map<UUID, Long> current = new ConcurrentHashMap<>();

    /** A new decode for player id: its ticket (any older one of theirs no longer counts). */
    public long start(UUID id) {
        long t = next.incrementAndGet();
        current.put(id, t);
        return t;
    }

    /** Whether ticket t is still id's (the decoder skips work that no longer counts). */
    public boolean wanted(UUID id, long t) {
        Long c = current.get(id);
        return c != null && c == t;
    }

    /** Takes ticket t, if it's still id's: true once, for the result to be used. */
    public boolean claim(UUID id, long t) {
        return current.remove(id, t);
    }

    /** Whatever decode id has going no longer counts. */
    public void cancel(UUID id) {
        current.remove(id);
    }

    /** Ticket t no longer counts (its decode failed); a newer one of id's is left alone. */
    public void drop(UUID id, long t) {
        current.remove(id, t);
    }
}
