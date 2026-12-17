package net.martipops.surf.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * How many map saves may run: one at a time per player, two at once on a server, and one a minute per player. Every
 * save that ran counts against the minute (written, unchanged or failed: each makes and compares the whole draft); a
 * save refused before it ran (no right, a bad name, busy) doesn't. Times are seconds on any clock that moves forward.
 * One budget per server run: a new server gets a new one, so a save still finishing from an old one can't change it.
 * Plan: docs/maps-scale-export-plan.md, V2's budgets.
 */
public final class SaveBudget {
    public static final double PER_PLAYER_SECONDS = 60;
    public static final int PER_SERVER = 2;

    private final Map<UUID, Double> lastRun = new HashMap<>();
    private final Set<UUID> running = new HashSet<>();

    /** Starts a save for the player, or says why not (null: started; call finish after). */
    public synchronized String start(UUID player, double now) {
        if (running.contains(player)) return "your last save is still being written";
        if (running.size() >= PER_SERVER) return "the server is busy saving other maps: try again in a moment";
        Double last = lastRun.get(player);
        if (last != null && now - last < PER_PLAYER_SECONDS) {
            return "one save a minute: try again in " + (long) Math.ceil(PER_PLAYER_SECONDS - (now - last)) + " s";
        }
        running.add(player);
        return null;
    }

    /** The player's save is over. ran: it made and compared a draft (the minute starts now); false: refused first. */
    public synchronized void finish(UUID player, boolean ran, double now) {
        running.remove(player);
        if (ran) lastRun.put(player, now);
    }

    /** How many saves are running (a stopping server waits for none). */
    public synchronized int running() {
        return running.size();
    }

    /** The player's minute starts over (a test hook; a running save stays running). */
    public synchronized void forget(UUID player) {
        lastRun.remove(player);
    }
}
