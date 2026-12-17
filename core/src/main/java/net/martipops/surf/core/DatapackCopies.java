package net.martipops.surf.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The datapacks' maps copied into the maps folder (server/DatapackMaps, docs/maps.md). Only a file that is still
 * exactly what a datapack put there (named in the record the last copy left, its bytes still hashing to the digest
 * recorded) and that isn't published or trusted (in the index) is ever replaced or deleted. A file of the same name
 * put or changed in any other way stays as it is, and the datapack's map isn't used. The caller holds the maps
 * folder's lock (DraftStore.locked), and passes the index as it is under it.
 */
public final class DatapackCopies {
    /** The copies made last time, a line each ({@code name<TAB>sha256}; a bare name from an older record), in the maps folder. */
    public static final String RECORD = ".datapack-maps";
    private static final String PARTIAL = ".partial";

    /** What a copy did: the files now the datapacks' (in order), and those left alone (a map of that name was there). */
    public record Result(List<String> copied, List<String> refused, boolean hadBefore) {}

    private DatapackCopies() {}

    /**
     * want: file name (namespace.name.json) to its text. The record has a line per copy, {@code name<TAB>sha256} of
     * the bytes written; a line with no digest (an older record) can't say the file is still the copy, so its file is
     * never replaced or deleted, only taken on if it already holds the datapack's text exactly.
     */
    public static Result write(Path dir, Map<String, String> want, MapIndex index) throws IOException {
        Path record = dir.resolve(RECORD);
        Map<String, String> before = new LinkedHashMap<>();
        if (Files.isRegularFile(record)) {
            for (String line : Files.readAllLines(record, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                int tab = line.indexOf(FIELD);
                before.put(tab < 0 ? line : line.substring(0, tab), tab < 0 ? UNKNOWN : line.substring(tab + 1));
            }
        }
        // What stays recorded: each copy made now, and every older entry this sync can't vouch for (kept as it was).
        Map<String, String> after = new LinkedHashMap<>();
        for (Map.Entry<String, String> old : before.entrySet()) {
            String name = old.getKey();
            if (want.containsKey(name) || !safe(name)) continue;
            if (ours(dir, name, old.getValue(), index)) Files.deleteIfExists(dir.resolve(name));
            else if (old.getValue().equals(UNKNOWN) && Files.exists(dir.resolve(name))) after.put(name, UNKNOWN);
        }
        List<String> copied = new ArrayList<>(), refused = new ArrayList<>();
        for (Map.Entry<String, String> e : want.entrySet()) {
            String name = e.getKey();
            if (!safe(name)) {
                refused.add(name);
                continue;
            }
            Path out = dir.resolve(name);
            byte[] text = e.getValue().getBytes(StandardCharsets.UTF_8);
            String digest = MapIndex.sha256(text);
            if (Files.exists(out)) {
                String had = before.get(name);
                boolean same = MapIndex.sha256(Files.readAllBytes(out)).equals(digest) && index.get(MapFolder.shortName(name)) == null;
                // Already exactly the datapack's (and not published or trusted): taken on as its copy, whatever the record said.
                if (!same && (had == null || !ours(dir, name, had, index))) {
                    refused.add(name);
                    if (had != null && had.equals(UNKNOWN)) after.put(name, UNKNOWN);
                    continue;
                }
                if (same) {
                    copied.add(name);
                    after.put(name, digest);
                    continue;
                }
            }
            Path tmp = dir.resolve(name + PARTIAL);
            Files.write(tmp, text);
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            copied.add(name);
            after.put(name, digest);
        }
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, String> e : after.entrySet()) lines.add(e.getValue().equals(UNKNOWN) ? e.getKey() : e.getKey() + FIELD + e.getValue());
        // Written whole, then moved in: a crash part way leaves the record before, never half of one.
        Path partial = dir.resolve(RECORD + PARTIAL);
        Files.write(partial, lines, StandardCharsets.UTF_8);
        Files.move(partial, record, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return new Result(List.copyOf(copied), List.copyOf(refused), !before.isEmpty());
    }

    private static final String FIELD = "\t", UNKNOWN = "";

    /** A map file directly in the folder. */
    private static boolean safe(String file) {
        return MapFolder.isSurfMap(file) && !file.contains("/") && !file.contains("\\");
    }

    /**
     * Whether the file is still the datapack's copy: recorded with the digest of the bytes written, the file's bytes
     * still hash to it, and it's neither published nor trusted. A file replaced by hand since is not.
     */
    private static boolean ours(Path dir, String file, String recorded, MapIndex index) throws IOException {
        if (recorded.equals(UNKNOWN) || index.get(MapFolder.shortName(file)) != null) return false;
        Path f = dir.resolve(file);
        return Files.isRegularFile(f) && MapIndex.sha256(Files.readAllBytes(f)).equals(recorded);
    }
}
