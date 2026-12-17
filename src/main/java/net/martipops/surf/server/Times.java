package net.martipops.surf.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.BoardStore;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.Style;
import net.martipops.surf.net.SurfNet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The server's leaderboards: one {@link Leaderboard} per course (a loaded map, or a dimension's built course), each
 * player's best per style with its splits, in {@code <server>/mcsurf/times/<course>.times}. Times set with other
 * physics than the server's standard (Rules.board) are kept apart, per physics tag, in {@code <course>@<tag>.times}.
 * Read on first use, written (a .partial, then moved over) after each personal best.
 */
public final class Times {
    public static final String DIR = "times";
    private static final String EXTENSION = net.martipops.surf.core.BoardArchive.EXTENSION;

    /**
     * The boards (core/BoardStore). The main boards (no physics tag) open only once boards of older movement code were
     * moved aside and the folder marked (archiveOldMovement); a board whose file couldn't be read is locked. A board
     * that can't be saved takes no finish: it's refused with the reason, so no time ranks that a restart would lose.
     */
    private static final BoardStore store = new BoardStore((f, problem) -> SurfMod.LOG.error("Times {}: {}", f, problem));

    private Times() {}

    public static boolean mainOpen() {
        return store.mainOpen();
    }

    /** The course's board (empty if it has no times yet). */
    public static Leaderboard board(MinecraftServer server, String course) {
        return store.board(key(course), file(server, key(course)));
    }

    /** As board, to show: one with no times and no file isn't kept in memory (BoardStore.view). */
    public static Leaderboard view(MinecraftServer server, String course) {
        return store.view(key(course), file(server, key(course)));
    }

    /**
     * Submits a finish and saves the board if it changed. Refused (result null, the reason in refused) if the board
     * can't be saved: the player is told, and nothing ranks.
     */
    public static BoardStore.Submitted submit(MinecraftServer server, String course, Style style, Leaderboard.Entry e) {
        BoardStore.Submitted s = store.submit(key(course), file(server, key(course)), style, e);
        if (s.refused() != null) SurfMod.LOG.error("{}'s finish on {} not taken: {}", e.name(), course, s.refused());
        return s;
    }

    /** Puts these entries on the course's board and saves it (BoardStore.submitAll); false, the board untouched, if not. */
    public static boolean submitAll(MinecraftServer server, String course, Style style, List<Leaderboard.Entry> entries) {
        String why = store.submitAll(key(course), file(server, key(course)), style, entries);
        if (why != null) SurfMod.LOG.error("Times for {} not saved: {}", course, why);
        return why == null;
    }

    /** Saves the course's board; false if it wasn't saved. */
    public static boolean save(MinecraftServer server, String course) {
        Leaderboard b = store.loaded(key(course));
        return b != null && write(server, course, b);
    }

    /** Writes b as the course's board file (unless the board can't be saved, see BoardStore); false if it wasn't. */
    private static boolean write(MinecraftServer server, String course, Leaderboard b) {
        String why = store.write(key(course), file(server, key(course)), b);
        if (why != null) SurfMod.LOG.error("Times for {} not saved: {}", course, why);
        return why == null;
    }

    /** The board times set before movement versions existed go on (movement 1's archive): course@m1. */
    public static String legacyKey(String course) {
        return net.martipops.surf.core.BoardArchive.archiveKey(key(course), 1);
    }

    /** Entries a player's client is sent: the top this many, and their own. */
    public static final int SENT = 10;

    /** Sends the player the board for the course here in their style (an empty one if there's no course). */
    public static void send(ServerPlayer p) {
        Style style = ServerSurf.style(p);
        Runs.Course course = Runs.course(p.level().dimension());
        if (course == null) {
            Platform.toPlayer(p, new SurfNet.Board("", style.id, "", 0, 0, "", true));
            return;
        }
        String physics = ServerSurf.board(p);
        // Shown, not kept: a built course is sent each revision it passes through as it's edited, most never finished.
        Leaderboard b = view(p.level().getServer(), boardKey(course.key(), physics));
        Platform.toPlayer(p, new SurfNet.Board(key(course.key()), style.id, physics, b.rank(style, p.getUUID()), b.size(style),
            b.slice(style, SENT, p.getUUID()).encode(), !course.practice()));
    }

    /** Between a course and a physics tag in a board's name. */
    private static final String TAG_MARK = net.martipops.surf.core.BoardArchive.TAG_MARK;
    /** Between a course and its bonus number in a board's name: surf_x~bonus1. */
    private static final String BONUS_MARK = "~bonus";

    /** The course a track's times go on: the course itself for the main track, course~bonusN for bonus N. */
    public static String trackKey(String course, int track) {
        return track == net.martipops.surf.core.Zone.MAIN ? course : key(course) + BONUS_MARK + track;
    }

    /** The board for a course and physics: the course's own ("" physics, the standard), or course@tag. */
    public static String boardKey(String course, String physics) {
        return physics.isEmpty() ? course : key(course) + TAG_MARK + physics;
    }

    /** Sends everyone in the level their board (the course or its times changed). */
    public static void sendLevel(ServerLevel level) {
        for (ServerPlayer p : level.players()) send(p);
    }

    /** Built courses were cleared: the boards (in memory and on disk) whose names this accepts go with them. */
    public static void clearCourses(MinecraftServer server, java.util.function.Predicate<String> boards) {
        for (String b : List.copyOf(store.keys())) if (boards.test(b)) store.forget(b);
        Path dir = server.getServerDirectory().resolve(SurfMod.ID).resolve(DIR);
        if (!Files.isDirectory(dir)) return;
        try (var s = Files.list(dir)) {
            for (Path f : s.toList()) {
                String n = f.getFileName().toString();
                if (n.endsWith(EXTENSION) && boards.test(n.substring(0, n.length() - EXTENSION.length()))) Files.deleteIfExists(f);
            }
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't remove times in {}: {}", dir, e.toString());
        }
    }

    /** Every board on disk or in memory (course names, with ~bonusN and @tag parts), sorted. */
    public static List<String> boards(MinecraftServer server) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>(store.keys());
        Path dir = server.getServerDirectory().resolve(SurfMod.ID).resolve(DIR);
        if (Files.isDirectory(dir)) {
            try (var s = Files.list(dir)) {
                for (Path f : s.toList()) {
                    String n = f.getFileName().toString();
                    if (n.endsWith(EXTENSION)) out.add(n.substring(0, n.length() - EXTENSION.length()));
                }
            } catch (IOException e) {
                SurfMod.LOG.warn("Can't list the boards in {}: {}", dir, e.toString());
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * Takes a player's time (one style, or null: all) off a board (core/TimeRemoval): the board is saved first, and
     * only then do their kept runs of the course move aside (ghosts race them otherwise). A failed save changes nothing.
     */
    public static net.martipops.surf.core.TimeRemoval.Result removeTime(MinecraftServer server, String board, java.util.UUID player, Style style) {
        // Only main-course boards with the standard physics keep recordings (Runs): one per style.
        List<Path> runs = new java.util.ArrayList<>();
        if (BoardStore.main(key(board)) && !board.contains(BONUS_MARK)) {
            for (Style s : Style.values()) {
                if (style == null || s == style) runs.add(Runs.dir(server, board, s).resolve(player + net.martipops.surf.core.replay.RunReplay.EXTENSION));
            }
        }
        var r = net.martipops.surf.core.TimeRemoval.remove(board(server, board), style, player, b -> write(server, board, b), runs,
            System.currentTimeMillis());
        if (r.saved()) store.put(key(board), r.board());
        for (String p : r.problems()) SurfMod.LOG.error("Taking {}'s time off {}: {}", player, board, p);
        return r;
    }

    /**
     * Clears a whole board: its file is kept beside it as {@code <board>.times.cleared-<millis>} (nothing is lost
     * for good) and it starts empty. False if it couldn't be moved.
     */
    public static boolean clearBoard(MinecraftServer server, String board) {
        String k = key(board);
        Path f = file(server, k);
        try {
            if (Files.isRegularFile(f)) Files.move(f, f.resolveSibling(f.getFileName() + CLEARED + System.currentTimeMillis()));
        } catch (IOException e) {
            SurfMod.LOG.error("Can't clear the board {}: {}", f, e.toString());
            return false;
        }
        store.forget(k);
        return true;
    }

    /** Between a cleared board's file name and when it was cleared. */
    private static final String CLEARED = ".cleared-";

    /**
     * On server start, before any board is read: boards and saved personal best runs set with older movement code
     * move aside (core/BoardArchive), so the main boards and ghosts only rank times set with this code. The old ones
     * stay as {@code <course>@m<N>.times} and {@code runs@m<N>}. Opens the main boards only if that worked.
     */
    public static void archiveOldMovement(MinecraftServer server) {
        Path dir = server.getServerDirectory().resolve(SurfMod.ID).resolve(DIR);
        try {
            Path runs = Ghosts.dir(server).resolve(Runs.RUNS_DIR);
            for (String m : net.martipops.surf.core.BoardArchive.archiveOldMovement(dir, runs)) {
                SurfMod.LOG.info("Times set with older movement code kept apart: {}", m);
            }
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.error("Can't set apart times from older movement code in {} ({}): the main boards stay closed until it can",
                dir, e.toString());
        }
        store.mainOpen(net.martipops.surf.core.BoardArchive.ready(dir));
        for (String m : net.martipops.surf.core.MapFolder.refused(SurfCommands.mapsDir(server))) {
            SurfMod.LOG.warn("Map {} not loaded: {}; rename it to load it", m, net.martipops.surf.core.MapFolder.refusal(m));
        }
        List<String> legacy = boards(server).stream().filter(Runs::legacy).toList();
        if (!legacy.isEmpty()) {
            SurfMod.LOG.warn("Kept from before built courses had revisions, matching no course now: {} (mcsurf/{}; docs/replays.md "
                + "says how to give one to a course)", legacy, DIR);
        }
    }

    /** Forget everything in memory (server stop). */
    public static void clear() {
        store.clear(); // mainOpen stays: archiveOldMovement sets it on each start, before this runs
    }

    private static String key(String course) {
        return net.martipops.surf.core.MapFolder.shortName(course.toLowerCase(Locale.ROOT));
    }

    /** The self-test's broken boards (play.sh selftest-boards): what's in the way of a board's file, as it puts it. */
    public static final String BROKEN_UNREADABLE = "unreadable", BROKEN_UNWRITABLE = "unwritable", BROKEN_FIX = "fix";
    private static final String PARTIAL = ".partial";

    /**
     * For the self-test: a course's board made unreadable (a folder where its file goes: read on next use, it's locked)
     * or unwritable (a folder where its write's partial file goes: the file is left as it is), or both undone (fix).
     * The board's file, or null if how isn't one of these or the way was blocked by something else.
     */
    public static Path selfTestBreak(MinecraftServer server, String course, String how) throws IOException {
        String k = key(course);
        Path f = file(server, k);
        Path partial = f.resolveSibling(f.getFileName() + PARTIAL);
        switch (how) {
            case BROKEN_UNREADABLE -> {
                if (Files.isRegularFile(f)) return null;
                store.forget(k);
                Files.createDirectories(f);
            }
            case BROKEN_UNWRITABLE -> Files.createDirectories(partial);
            case BROKEN_FIX -> {
                for (Path d : List.of(f, partial)) if (Files.isDirectory(d)) Files.delete(d);
                store.forget(k);
            }
            default -> {
                return null;
            }
        }
        return f;
    }

    private static Path file(MinecraftServer server, String key) {
        return server.getServerDirectory().resolve(SurfMod.ID).resolve(DIR).resolve(key + EXTENSION);
    }
}
