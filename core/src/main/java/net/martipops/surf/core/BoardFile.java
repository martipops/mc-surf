package net.martipops.surf.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * A leaderboard's file ({@code <course>[@tag].times}), read so that no time is ever lost by saving over it: a file that
 * can't be read leaves its board locked (never saved this session), and one with damaged lines is copied aside
 * whole ({@code .damaged}, numbered if taken) before the board, without those lines, may be saved.
 */
public final class BoardFile {
    public static final String DAMAGED = ".damaged";
    private static final String PARTIAL = ".partial";

    private BoardFile() {}

    /** A board as read: saveable false means never write it; problem says why (or what was copied aside), or null. */
    public record Loaded(Leaderboard board, boolean saveable, String problem) {}

    public static Loaded read(Path f) {
        if (!Files.exists(f)) return new Loaded(new Leaderboard(), true, null);
        String text;
        try {
            text = Files.readString(f, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return new Loaded(new Leaderboard(), false, "can't be read (" + e + "): left as it is, and this board isn't saved until it can be");
        }
        List<String> bad = new ArrayList<>();
        Leaderboard b = Leaderboard.decode(text, bad);
        if (bad.isEmpty()) return new Loaded(b, true, null);
        Path copy = f.resolveSibling(f.getFileName() + DAMAGED);
        for (int i = 2; Files.exists(copy); i++) copy = f.resolveSibling(f.getFileName() + DAMAGED + "." + i);
        try {
            Files.copy(f, copy);
        } catch (IOException e) {
            return new Loaded(b, false, bad.size() + " damaged line(s), and it couldn't be copied aside (" + e + "): this board isn't saved");
        }
        return new Loaded(b, true, bad.size() + " damaged line(s) left out; the file as it was is kept as " + copy.getFileName());
    }

    /** Writes the board beside the file and moves it over (a crash leaves the old file or the new, never half). */
    public static void write(Path f, Leaderboard b) throws IOException {
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + PARTIAL);
        Files.writeString(tmp, b.encode(), StandardCharsets.UTF_8);
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
