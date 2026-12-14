package net.martipops.surf.core.replay;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Run history on disk (docs/practice-plan.md): every attempt as an .mcsr in root/&lt;course&gt;/, named by when it
 * was run and how it ended, the newest `keep` per course kept; files moved into root/&lt;course&gt;/kept/ are never
 * pruned.
 */
public final class History {
    public static final String KEPT = "kept";
    /** A history file's name: yyyyMMdd-HHmmss-SSS-result.mcsr, so names sort by time. */
    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);
    private static final String PARTIAL = ".partial";
    /** A result in a file name: a short lowercase word (finished, abandoned, practice, free...). */
    private static final Pattern RESULT = Pattern.compile("[a-z]{1,16}");
    /** A file save writes: yyyyMMdd-HHmmss-SSS-result[-n].mcsr; group 1 the stamp, 2 the result. */
    private static final Pattern FILE = Pattern.compile("(\\d{8}-\\d{6}-\\d{3})-([a-z]{1,16})(?:-\\d{1,6})?\\.mcsr");

    /** A file in the history: where it is, whether it's kept, and its name's time and result. */
    public record Entry(Path file, boolean kept, String stamp, String result) {}

    private final Path root;

    public History(Path root) {
        this.root = root;
    }

    public Path root() {
        return root;
    }

    /** A course name as a folder name: letters, digits, '-', '_' and '.', anything else '_'. */
    public static String folder(String course) {
        String s = course.replaceAll("[^A-Za-z0-9_.-]", "_");
        return s.isEmpty() || s.startsWith(".") ? "_" + s : s;
    }

    public Path dir(String course) {
        return root.resolve(folder(course));
    }

    /**
     * A folder history works in (a course's, or its kept/): it must be a real folder, not a link, so listing, saving,
     * keeping and pruning never reach outside the history (a linked course folder could point at other files).
     * Missing is fine (nothing there yet). The root is checked the same way (save, list, keep), so history stays under
     * the game folder. (A folder swapped for a link between the check and the use isn't guarded against.)
     */
    private static void checkDir(Path dir) throws IOException {
        if (Files.isSymbolicLink(dir)) throw new IOException(dir + " is a link: run history won't follow it");
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(dir + " isn't a folder");
        }
    }

    private static void makeDir(Path dir) throws IOException {
        checkDir(dir);
        Files.createDirectories(dir);
        checkDir(dir);
    }

    /** Whether a name is free in a course folder: neither loose nor in kept/ (so a later Keep can't collide). */
    private static boolean free(Path dir, String name) {
        return !Files.exists(dir.resolve(name), LinkOption.NOFOLLOW_LINKS) && !Files.exists(dir.resolve(KEPT).resolve(name), LinkOption.NOFOLLOW_LINKS)
            && !Files.exists(dir.resolve(name + PARTIAL), LinkOption.NOFOLLOW_LINKS);
    }

    /** Writes a recording (.partial, then renamed) and prunes the course to keep files; returns the file. */
    public Path save(String course, RunReplay r, int keep) throws IOException {
        Path dir = dir(course);
        makeDir(root);
        makeDir(dir);
        checkDir(dir.resolve(KEPT));
        String stamp = NAME.format(Instant.ofEpochMilli(r.header().timestampMs()).atZone(ZoneId.systemDefault()));
        String result = r.info() == null ? "run" : r.info().result();
        if (!RESULT.matcher(result).matches()) throw new IOException("bad result \"" + result + "\" (a lowercase word)");
        String name = stamp + "-" + result + RunReplay.EXTENSION;
        for (int n = 2; !free(dir, name); n++) name = stamp + "-" + result + "-" + n + RunReplay.EXTENSION;
        Path file = dir.resolve(name);
        Path partial = file.resolveSibling(file.getFileName() + PARTIAL);
        Files.write(partial, r.encode());
        try {
            Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(partial, file);
        }
        prune(course, keep);
        return file;
    }

    /**
     * Deletes the course's oldest unkept files beyond keep (and any .partial left by a crash): only regular files
     * named as save names them, in the course's own folder.
     */
    public void prune(String course, int keep) throws IOException {
        List<Entry> loose = new ArrayList<>();
        for (Entry e : list(course)) if (!e.kept()) loose.add(e);
        for (int i = Math.max(0, keep); i < loose.size(); i++) Files.deleteIfExists(loose.get(i).file());
        Path dir = dir(course);
        checkDir(dir);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.toList()) {
                String n = p.getFileName().toString();
                if (!n.endsWith(PARTIAL) || !FILE.matcher(n.substring(0, n.length() - PARTIAL.length())).matches()) continue;
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(p);
            }
        }
    }

    /**
     * Moves a history file into its course's kept/ folder (never pruned); returns where it went. The file must be one
     * of this history's: a regular file named as save names them, loose in a course folder under the root.
     */
    public Path keep(Path file) throws IOException {
        Path dir = file.getParent();
        if (dir != null && dir.getFileName().toString().equals(KEPT) && dir.getParent() != null
            && root.equals(dir.getParent().getParent())) {
            return file;
        }
        if (dir == null || !root.equals(dir.getParent())) throw new IOException(file + " isn't in the run history");
        String name = file.getFileName().toString();
        if (!FILE.matcher(name).matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException(file + " isn't a history recording");
        }
        checkDir(root);
        checkDir(dir);
        Path kept = dir.resolve(KEPT);
        makeDir(kept);
        Path to = kept.resolve(name);
        String base = name.substring(0, name.length() - RunReplay.EXTENSION.length());
        // Unique already (save picks names free in both folders); a file copied in by hand gets a -n.
        for (int n = 2; Files.exists(to, LinkOption.NOFOLLOW_LINKS); n++) to = kept.resolve(base + "-" + n + RunReplay.EXTENSION);
        // No REPLACE_EXISTING: a file that turned up there meanwhile is never overwritten.
        return Files.move(file, to);
    }

    /** The course's files, newest first, kept ones included (refused if its folder or kept/ is a link). */
    public List<Entry> list(String course) throws IOException {
        List<Entry> out = new ArrayList<>();
        Path dir = dir(course);
        checkDir(root);
        checkDir(dir);
        checkDir(dir.resolve(KEPT));
        collect(dir, false, out);
        collect(dir.resolve(KEPT), true, out);
        out.sort(Comparator.comparing(Entry::stamp).reversed());
        return out;
    }

    /** The courses with a history folder (real folders, not links), by name; refused if the root is a link. */
    public List<String> courses() throws IOException {
        checkDir(root);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return List.of();
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)).map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    /** Regular files named as save names them (anything else there is left alone, never listed or pruned). */
    private static void collect(Path dir, boolean kept, List<Entry> out) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return;
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.toList()) {
                Matcher m = FILE.matcher(p.getFileName().toString());
                if (!m.matches() || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                out.add(new Entry(p, kept, m.group(1), m.group(2)));
            }
        }
    }
}
