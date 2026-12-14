package net.martipops.surf.core;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A server's leaderboards in memory, over their files (BoardFile). A board that can't be saved never takes a finish:
 * the main boards (no physics tag) while times of older movement code couldn't be moved aside (BoardArchive), and a
 * board whose file couldn't be read (saving would lose its times). A finish there would rank, be announced and vanish
 * on the next start (review, 2026-12-14), so it is refused with the reason instead, and the board is left as it was.
 */
public final class BoardStore {
    /** Why a finish wasn't put on a board. */
    public static final String OLD_MOVEMENT = "the server couldn't set apart times from older movement code, so its"
        + " boards are closed until it can (see its log)";
    public static final String UNREADABLE = "this board's file couldn't be read, so nothing is saved over it (see the"
        + " server log)";

    /**
     * A submitted finish: the board's answer, or why it wasn't taken (refused; result is then null). notSaved: why a
     * personal best the board took couldn't be written (null if it was, or nothing changed).
     */
    public record Submitted(Leaderboard.Result result, String refused, String notSaved) {}

    private final Map<String, Leaderboard> boards = new HashMap<>();
    /** Boards whose file couldn't be read (or kept, damaged): never saved over. */
    private final Set<String> locked = new HashSet<>();
    private boolean mainOpen;
    /** Told of each problem reading a board's file (a log), or null. */
    private final java.util.function.BiConsumer<Path, String> problems;

    public BoardStore(java.util.function.BiConsumer<Path, String> problems) {
        this.problems = problems;
    }

    /** A board's key with no physics tag or archive (no TAG_MARK) is a main or bonus board. */
    public static boolean main(String key) {
        return !key.contains(BoardArchive.TAG_MARK);
    }

    /** Opens or closes the main boards (BoardArchive.ready after the start's archive). */
    public void mainOpen(boolean open) {
        mainOpen = open;
    }

    public boolean mainOpen() {
        return mainOpen;
    }

    /** The board (read from f on first use; empty if it has no times yet, or while it's closed). */
    public Leaderboard board(String key, Path f) {
        return boards.computeIfAbsent(key, k -> {
            if (main(k) && !mainOpen) return new Leaderboard();
            BoardFile.Loaded l = BoardFile.read(f);
            if (l.problem() != null && problems != null) problems.accept(f, l.problem());
            if (!l.saveable()) locked.add(k);
            return l.board();
        });
    }

    /** Why the board can't be saved now, or null if it can. */
    public String refusal(String key) {
        if (main(key) && !mainOpen) return OLD_MOVEMENT;
        if (locked.contains(key)) return UNREADABLE;
        return null;
    }

    /** Puts a finish on the board and saves it if it changed; refused (the board untouched) if it couldn't be saved. */
    public Submitted submit(String key, Path f, Style style, Leaderboard.Entry e) {
        Leaderboard b = board(key, f);
        String why = refusal(key);
        if (why != null) return new Submitted(null, why, null);
        Leaderboard.Result r = b.submit(style, e);
        return new Submitted(r, null, r.personalBest() ? write(key, f, b) : null);
    }

    /** Writes b as the board's file: null if written, else why not. */
    public String write(String key, Path f, Leaderboard b) {
        String why = refusal(key);
        if (why != null) return why;
        try {
            BoardFile.write(f, b);
            return null;
        } catch (IOException ex) {
            return "can't save " + f + ": " + ex;
        }
    }

    /** The board in memory, or null if it hasn't been read. */
    public Leaderboard loaded(String key) {
        return boards.get(key);
    }

    public Set<String> keys() {
        return boards.keySet();
    }

    public void put(String key, Leaderboard b) {
        boards.put(key, b);
    }

    /** Forgets a board (it was cleared or removed): read again next time. */
    public void forget(String key) {
        boards.remove(key);
        locked.remove(key);
    }

    /** Forgets every board (server stop); mainOpen stays, set again by the next start's archive. */
    public void clear() {
        boards.clear();
        locked.clear();
    }
}
