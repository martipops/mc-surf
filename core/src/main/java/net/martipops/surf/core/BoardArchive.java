package net.martipops.surf.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Keeps leaderboards honest across movement versions (Physics.MOVEMENT). A server's times folder notes the movement
 * its main boards were set with (file MARKER, none: 1). When the code moves on, each main or bonus board
 * ({@code <course>.times}, {@code <course>~bonusN.times}) is moved aside to {@code <course>@m<old>.times}: the old
 * times stay, in the same format, but no longer rank against times set with the new code. Boards of other physics
 * ({@code <course>@<tag>.times}) need nothing: their tags name the movement (or none, for 1), so new times never
 * land on them.
 */
public final class BoardArchive {
    /** The file in the times folder holding the movement version its main boards were set with. */
    public static final String MARKER = "movement";
    public static final String EXTENSION = ".times";
    /** Between a course and a physics tag (or an archive) in a board's file name. */
    public static final String TAG_MARK = "@";
    private static final String PARTIAL = ".partial";

    private BoardArchive() {}

    /** The movement version a times folder's main boards were set with (1 if it doesn't say). */
    public static int movement(Path dir) {
        Path f = dir.resolve(MARKER);
        if (!Files.isRegularFile(f)) return 1;
        try {
            return Integer.parseInt(Files.readString(f, StandardCharsets.UTF_8).trim());
        } catch (IOException | NumberFormatException e) {
            return 1;
        }
    }

    /**
     * Moves the main and bonus boards of an older movement aside (see the class), and the folder of saved personal
     * best runs (runsDir, may be null) beside it as {@code <runs>@m<old>}, then notes the current movement. Returns
     * what moved, as "from -> to" names. A folder that doesn't exist yet is made and marked, so the first boards a new
     * server saves are known to be this movement's. Nothing is ever overwritten: a name already taken gets a number
     * ({@code <course>@m1.2.times}). Throws if anything can't be moved; the marker is then not written, and the
     * caller must keep the main boards closed (see {@link #ready}).
     */
    public static List<String> archiveOldMovement(Path dir, Path runsDir) throws IOException {
        List<String> moved = new ArrayList<>();
        Files.createDirectories(dir);
        int old = movement(dir);
        if (old == Physics.MOVEMENT) return moved;
        List<Path> boards;
        try (var s = Files.list(dir)) {
            boards = s.filter(f -> {
                String n = f.getFileName().toString();
                return n.endsWith(EXTENSION) && !n.contains(TAG_MARK);
            }).sorted().toList();
        }
        for (Path f : boards) {
            String n = f.getFileName().toString();
            Path target = free(dir, archiveKey(n.substring(0, n.length() - EXTENSION.length()), old), EXTENSION);
            Files.move(f, target, StandardCopyOption.ATOMIC_MOVE);
            moved.add(n + " -> " + target.getFileName());
        }
        if (runsDir != null && Files.isDirectory(runsDir)) {
            Path target = free(runsDir.getParent(), runsDir.getFileName() + TAG_MARK + "m" + old, "");
            Files.move(runsDir, target, StandardCopyOption.ATOMIC_MOVE);
            moved.add(runsDir.getFileName() + " -> " + target.getFileName());
        }
        // The marker last, written beside and moved over, so a crash before it just archives again next start.
        Path partial = dir.resolve(MARKER + PARTIAL);
        Files.writeString(partial, Integer.toString(Physics.MOVEMENT), StandardCharsets.UTF_8);
        Files.move(partial, dir.resolve(MARKER), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return moved;
    }

    /** Whether a times folder's main boards hold this movement's times (archived and marked): only then open them. */
    public static boolean ready(Path dir) {
        return Files.isRegularFile(dir.resolve(MARKER)) && movement(dir) == Physics.MOVEMENT;
    }

    /** name + ext in dir if free, else name.2 + ext, name.3 + ext, ... */
    private static Path free(Path dir, String name, String ext) {
        Path p = dir.resolve(name + ext);
        for (int i = 2; Files.exists(p); i++) p = dir.resolve(name + "." + i + ext);
        return p;
    }

    /** The board an older movement's times go on: {@code <course>@m<movement>}. */
    public static String archiveKey(String course, int movement) {
        return course + TAG_MARK + "m" + movement;
    }
}
