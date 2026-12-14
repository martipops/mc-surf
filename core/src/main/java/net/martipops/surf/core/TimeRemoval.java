package net.martipops.surf.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * An admin takes a player's time off a board (/surf admin times remove). Never half done: the time comes off a copy
 * of the board, the copy is saved, and only then does it replace the board in use; the player's kept runs of the
 * course move aside after that (kept as {@code <file>.removed-<millis>}, nothing lost for good). If the save fails
 * nothing changes; if a run can't be moved, the result says which.
 */
public final class TimeRemoval {
    /** Between a run's file name and when it was taken off. */
    public static final String REMOVED = ".removed-";

    /**
     * What happened. board: the new board to use (null if nothing came off or it wasn't saved); removed: times
     * taken off; saved: whether the board was saved; problems: what went wrong (runs that stayed), one line each.
     */
    public record Result(Leaderboard board, int removed, boolean saved, List<String> problems) {
        public boolean done() {
            return saved && problems.isEmpty();
        }
    }

    private TimeRemoval() {}

    /**
     * Takes player's times (style, or null: all) off a copy of board, saves the copy with save (false: not saved),
     * then moves each of runs that exists aside, stamped with now (millis).
     */
    public static Result remove(Leaderboard board, Style style, UUID player, Predicate<Leaderboard> save, List<Path> runs, long now) {
        Leaderboard copy = Leaderboard.decode(board.encode());
        int n = copy.remove(style, player);
        if (n == 0) return new Result(null, 0, false, List.of());
        if (!save.test(copy)) return new Result(null, n, false, List.of("the board couldn't be saved: nothing was taken off"));
        List<String> problems = new ArrayList<>();
        for (Path run : runs) {
            if (!Files.exists(run)) continue;
            try {
                Files.move(run, run.resolveSibling(run.getFileName() + REMOVED + now));
            } catch (IOException e) {
                problems.add("the run " + run.getFileName() + " stayed (" + e.getMessage() + "): delete it by hand, or its ghost stays");
            }
        }
        return new Result(copy, n, true, problems);
    }
}
