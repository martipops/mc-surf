package net.martipops.surf.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The folder of .bsp maps and finding a map in it by name. Pure java.nio, so the rules are tested in :core.
 * The folder is always made absolute and normalized first: a relative game folder (".") would otherwise make
 * every resolved file fail the "inside the folder" check, which is the bug where no map was ever found.
 */
public final class MapFolder {
    public static final String EXTENSION = ".bsp";

    private MapFolder() {}

    /** The maps folder under a game or server folder, absolute: {@code <game>/mcsurf/maps}. */
    public static Path under(Path gameDir, String modId) {
        return gameDir.toAbsolutePath().normalize().resolve(modId).resolve("maps");
    }

    /**
     * The map files in the folder (.bsp, and mc-surf's own .json maps), by file name, sorted; empty if there's no
     * folder. Names with BoardArchive.TAG_MARK (@) are left out (see {@link #refused}).
     */
    public static List<String> list(Path dir) {
        return maps(dir).filter(n -> !refusedName(n)).toList();
    }

    /**
     * Map files in the folder that aren't loaded because of their name (see refusedName). Renamed, they load (their
     * times from before stay apart).
     */
    public static List<String> refused(Path dir) {
        return maps(dir).filter(MapFolder::refusedName).toList();
    }

    private static final String BUILT_PREFIX = CourseNames.BUILT_PREFIX, COURSE_MARK = CourseNames.COURSE_MARK;

    /**
     * Whether a map file's name can't be a course's: a course's name starts its board and recordings' names, so it
     * mustn't hold what ends it there. BoardArchive.TAG_MARK (@) comes before a physics tag or an older movement's
     * archive ("surf_x@m1" would be surf_x's archive); COURSE_MARK (~) before a bonus or a built revision
     * ("surf_x~bonus1" would be surf_x's bonus); and built courses' names start with BUILT_PREFIX, so a map named
     * like one would share its times and runs (and /surf clear would take them).
     */
    public static boolean refusedName(String fileName) {
        return fileName.contains(BoardArchive.TAG_MARK) || fileName.contains(COURSE_MARK)
            || fileName.regionMatches(true, 0, BUILT_PREFIX, 0, BUILT_PREFIX.length());
    }

    /** Why refusedName refuses a map file's name, for the log. */
    public static String refusal(String fileName) {
        if (fileName.contains(BoardArchive.TAG_MARK)) return "@ separates a course from its physics tag in board names";
        if (fileName.contains(COURSE_MARK)) return "~ separates a course from its bonus or revision in board names";
        return "names starting " + BUILT_PREFIX + " are courses built in a world";
    }

    private static Stream<String> maps(Path dir) {
        if (!Files.isDirectory(dir)) return Stream.empty();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).map(f -> f.getFileName().toString())
                .filter(n -> isBsp(n) || isSurfMap(n))
                .sorted(String.CASE_INSENSITIVE_ORDER).toList().stream();
        } catch (IOException e) {
            return Stream.empty();
        }
    }

    public static boolean isBsp(String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(EXTENSION);
    }

    /** An mc-surf map (SurfMap, JSON). */
    public static boolean isSurfMap(String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(SurfMap.EXTENSION);
    }

    /** The name shown and typed: the file name without ".bsp" or ".json". */
    public static String shortName(String fileName) {
        String ext = isBsp(fileName) ? EXTENSION : isSurfMap(fileName) ? SurfMap.EXTENSION : "";
        return fileName.substring(0, fileName.length() - ext.length());
    }

    /**
     * The map file for a name typed by a player: with or without ".bsp", any case. Only files directly in the
     * folder are found, so a name can't reach outside it.
     */
    public static Optional<Path> find(Path dir, String name) {
        String want = shortName(name.trim());
        if (want.isEmpty() || want.contains("/") || want.contains("\\")) return Optional.empty();
        Path abs = dir.toAbsolutePath().normalize();
        for (String f : list(abs)) {
            if (shortName(f).equalsIgnoreCase(want)) return Optional.of(abs.resolve(f));
        }
        return Optional.empty();
    }
}
