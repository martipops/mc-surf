package net.martipops.surf.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Publishing drafts into the maps folder, trusting saved maps put there by hand, and taking them out again. Every
 * change happens under the drafts' lock (DraftStore.locked), so a draft saved at the same moment sees the maps folder
 * and its index (.published, MapIndex) as they are, and two changes can't interleave. Who may do which is the server's
 * to check (it passes admin and the acting player); the rules about names, ids and owners are here, and they're
 * checked against the file actually in the folder and the index as it is under the lock, never a remembered row.
 *
 * <p>A file that isn't as the index has it (changed or replaced by hand) gives nobody an owner's rights over it:
 * an admin trusts it as it is (trust) or takes it out (remove) first. The one exception is a publish whose file
 * already holds exactly the draft's bytes: that's a publish a stop interrupted between the file and the index, and
 * publishing again finishes it. Plan: docs/maps-scale-export-plan.md, V1 and V2.
 */
public final class MapLibrary {
    /** Map files whose names share one namespace with drafts and each other (.json.gz: reserved, see below). */
    public static final List<String> EXTENSIONS = List.of(MapFolder.EXTENSION, SurfMap.EXTENSION, SurfMap.EXTENSION + ".gz");
    /** A map taken out, or the old file a publish replaced: kept beside, never listed (its name ends in neither). */
    public static final String REMOVED = ".removed-";
    /** The most kept-aside copies one name gets within one second (-2, -3, ...) before giving up. */
    private static final int MAX_SAME_SECOND = 1000;

    /** A publish done: the file, the map, the index entry, and the old file kept aside (null if there was none). */
    public record Published(Path file, SurfMap map, MapIndex.Entry entry, Path keptAside) {}

    /** The file in the folder under a name, read once: its bytes, what it decodes to (null map: not a saved map). */
    private record Live(Path file, byte[] bytes, SurfMap map) {
        boolean saved() {
            return map != null && map.saved != null;
        }
    }

    private final Path maps;
    private final DraftStore drafts;

    public MapLibrary(Path maps, DraftStore drafts) {
        this.maps = maps.toAbsolutePath().normalize();
        this.drafts = drafts;
    }

    public Path maps() {
        return maps;
    }

    /** The maps folder's index, or an empty one if there's none yet; one that can't be read refuses (IOException). */
    public MapIndex index() throws IOException {
        return index(maps);
    }

    static MapIndex index(Path maps) throws IOException {
        Path f = maps.resolve(MapIndex.FILE);
        if (!Files.isRegularFile(f)) return MapIndex.parse(MapIndex.HEADER + "\n");
        try {
            return MapIndex.parse(Files.readString(f, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new IOException("the maps folder's " + MapIndex.FILE + " can't be read (" + e.getMessage() + "): fix it or move it aside");
        }
    }

    /**
     * The map file of that name in the folder (any case, any map extension), or null. Two (surf_x.json and
     * Surf_X.json, or surf_x.bsp and surf_x.json) are refused: which one the name means would be left to chance.
     */
    public static Path installed(Path maps, String name) throws IOException {
        if (!Files.isDirectory(maps)) return null;
        List<Path> found = new ArrayList<>();
        try (Stream<Path> s = Files.list(maps)) {
            for (Path f : s.filter(Files::isRegularFile).toList()) {
                String file = f.getFileName().toString().toLowerCase(Locale.ROOT);
                for (String ext : EXTENSIONS) if (file.equals(name.toLowerCase(Locale.ROOT) + ext)) found.add(f);
            }
        }
        if (found.size() > 1) {
            found.sort(null);
            throw new IllegalArgumentException("the maps folder has " + found.size() + " files called " + name + " ("
                + String.join(", ", found.stream().map(f -> f.getFileName().toString()).toList()) + "): keep one");
        }
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * Why owner may not have a draft of this name because of the maps folder, or null: a map of that name is there,
     * unless it's the owner's own published map (a draft of it is how it changes).
     */
    public static String draftRefusal(Path maps, UUID owner, String name) throws IOException {
        if (maps == null || installed(maps, name) == null) return null;
        MapIndex.Entry e = index(maps).get(name);
        if (e != null && e.state() == MapIndex.State.PUBLISHED && e.owner().equals(owner.toString())) return null;
        return "the server has a map called " + name + " already: pick another name";
    }

    /**
     * Publishes the draft of that name (whoever's it is: drafts share one namespace) as maps/<name>.json, exactly its
     * bytes, and records them in the index with the draft's owner. A map of that name already there is replaced only if
     * it's a saved map as the index has it, of the same id, and the actor is its owner or an admin; the old file is kept
     * aside. The same id holds for admins too: another map's name is never taken over.
     */
    public Published publish(UUID actor, boolean admin, String name, String now) throws IOException {
        return drafts.locked(() -> {
            UUID owner = drafts.ownerOf(name);
            if (owner == null) throw new IllegalArgumentException("no draft called " + name + " (/surf map drafts lists yours)");
            Path draft = drafts.file(owner, name);
            if (Files.size(draft) > SurfMap.MAX_STORED_BYTES) throw new IllegalArgumentException(name + "'s draft is over " + (SurfMap.MAX_STORED_BYTES >> 20) + " MiB");
            byte[] bytes = Files.readAllBytes(draft);
            SurfMap map = SurfMap.read(bytes);
            if (map.saved == null) throw new IllegalArgumentException(name + "'s draft isn't a saved map (format 2)");
            String key = DraftStore.nameOf(draft);
            MapIndex idx = index();
            MapIndex.Entry was = idx.get(key);
            Live live = live(key);
            if (live != null) {
                if (!live.saved()) throw new IllegalArgumentException("the server has a map called " + key + " already (not a saved map)");
                if (!live.map().saved.id().equals(map.saved.id())) {
                    throw new IllegalArgumentException(key + " in the maps folder is another map (another id): pick another name");
                }
                // Exactly the draft's bytes already: a publish stopped before its index line; this one finishes it.
                boolean finishing = Arrays.equals(live.bytes(), bytes);
                boolean asIndexed = was != null && idx.accepts(DraftStore.nameOf(live.file()), live.bytes()) && was.id().equals(map.saved.id());
                if (!finishing && !asIndexed) {
                    throw new IllegalArgumentException(key + " in the maps folder isn't as it was published (changed by hand): an admin trusts it "
                        + "as it is (/surf map trust) or takes it out first");
                }
                if (!admin && was != null && !was.owner().equals(actor.toString())) {
                    throw new IllegalArgumentException(key + " is published already: only its owner or an admin replaces it");
                }
            }
            MapIndex.Entry entry = new MapIndex.Entry(MapIndex.sha256(bytes), MapIndex.State.PUBLISHED, key, map.saved.id(), owner.toString());
            idx.put(entry); // refuses an id that's another name's already
            Files.createDirectories(maps);
            Path out = maps.resolve(key + SurfMap.EXTENSION);
            // The new file staged first, so the old one is set aside only once there's a whole one to take its place.
            Path tmp = out.resolveSibling(out.getFileName() + DraftStore.PARTIAL);
            Files.write(tmp, bytes);
            Path aside = null;
            if (live != null && !Arrays.equals(live.bytes(), bytes)) {
                aside = keepAside(live.file(), now, live.file().equals(out));
            } else if (live != null && !live.file().equals(out)) {
                aside = keepAside(live.file(), now, false); // the same bytes under another case: one file stays
            }
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            // The file first, then the index: a stop between leaves the file not matching its line, so it's refused (not
            // shared, exported or ranked) until it's published again, which finishes it (above). It never fails open.
            write(maps.resolve(MapIndex.FILE), idx.encode().getBytes(StandardCharsets.UTF_8));
            return new Published(out, map, entry, aside);
        });
    }

    /**
     * Trusts a saved map put in the maps folder by hand: its bytes as they are now go in the index. It keeps the
     * entry's owner if the index had this map (same id) before, else it has none. Only .json: a .json.gz name is
     * reserved (no map loads from one; gzip inside a .json does).
     */
    public MapIndex.Entry trust(String name) throws IOException {
        return drafts.locked(() -> {
            Path have = installed(maps, name);
            if (have != null && !MapFolder.isSurfMap(have.getFileName().toString()) && !MapFolder.isBsp(have.getFileName().toString())) {
                throw new IllegalArgumentException(have.getFileName() + ": a .json.gz doesn't load; gzip the map inside " + name + SurfMap.EXTENSION
                    + " instead");
            }
            if (have == null || !MapFolder.isSurfMap(have.getFileName().toString())) {
                throw new IllegalArgumentException("no saved map called " + name + SurfMap.EXTENSION + " in the maps folder");
            }
            Live live = read(have);
            if (!live.saved()) throw new IllegalArgumentException(name + " is a format 1 map: those load as they always have, with no trust");
            String key = DraftStore.nameOf(have);
            MapIndex idx = index();
            MapIndex.Entry was = idx.get(key);
            boolean same = was != null && was.id().equals(live.map().saved.id());
            MapIndex.Entry entry = new MapIndex.Entry(MapIndex.sha256(live.bytes()), same ? was.state() : MapIndex.State.TRUSTED, key,
                live.map().saved.id(), same ? was.owner() : MapIndex.NO_OWNER);
            if (was != null && !same) idx.remove(key); // another map under the name now: the old one's line goes
            idx.put(entry);
            write(maps.resolve(MapIndex.FILE), idx.encode().getBytes(StandardCharsets.UTF_8));
            return entry;
        });
    }

    /**
     * Takes a saved map out: its file kept aside, its entry gone. Its owner, if the file is as the index has it; an
     * admin in any case (a file changed by hand is theirs to settle). Only saved maps: a .bsp or a format 1 map is
     * moved by hand.
     */
    public Path remove(UUID actor, boolean admin, String name, String now) throws IOException {
        return drafts.locked(() -> {
            Live live = live(name);
            if (live == null) throw new IllegalArgumentException("no saved map called " + name);
            if (!live.saved()) throw new IllegalArgumentException(name + " isn't a saved map: move it out of the maps folder by hand");
            String key = DraftStore.nameOf(live.file());
            MapIndex idx = index();
            MapIndex.Entry e = idx.get(key);
            boolean asIndexed = e != null && idx.accepts(key, live.bytes()) && e.id().equals(live.map().saved.id());
            if (!admin) {
                if (!asIndexed) throw new IllegalArgumentException(key + " isn't as it was published (changed by hand, or never published): an admin takes it out");
                if (!e.owner().equals(actor.toString())) throw new IllegalArgumentException("only " + key + "'s owner or an admin takes it out");
            }
            Path aside = keepAside(live.file(), now, false);
            if (e != null) {
                idx.remove(key);
                write(maps.resolve(MapIndex.FILE), idx.encode().getBytes(StandardCharsets.UTF_8));
            }
            return aside;
        });
    }

    /** How a saved map file stands: published, trusted, or neither (its bytes don't match an entry, or there's none). */
    public enum Standing { PUBLISHED, TRUSTED, UNTRUSTED }

    public static Standing standing(Path maps, String name, byte[] bytes) throws IOException {
        MapIndex idx = index(maps);
        if (!idx.accepts(name, bytes)) return Standing.UNTRUSTED;
        return idx.get(name).state() == MapIndex.State.PUBLISHED ? Standing.PUBLISHED : Standing.TRUSTED;
    }

    /** The file under that name, read once (bounded), or null if there's none. A .bsp or .json.gz isn't decoded. */
    private Live live(String name) throws IOException {
        Path have = installed(maps, name);
        if (have == null) return null;
        if (!MapFolder.isSurfMap(have.getFileName().toString())) return new Live(have, new byte[0], null);
        return read(have);
    }

    private static Live read(Path f) throws IOException {
        if (Files.size(f) > SurfMap.MAX_STORED_BYTES) throw new IllegalArgumentException(f.getFileName() + " is over " + (SurfMap.MAX_STORED_BYTES >> 20) + " MiB");
        byte[] b = Files.readAllBytes(f);
        try {
            return new Live(f, b, SurfMap.read(b));
        } catch (IllegalArgumentException e) {
            return new Live(f, b, null); // not a readable map: not a saved one
        }
    }

    /** Moves (or copies, keep: the file is about to be replaced in place) f aside, under a name nothing has yet. */
    private static Path keepAside(Path f, String now, boolean copy) throws IOException {
        String base = f.getFileName() + REMOVED + now.replace(':', '-');
        for (int i = 1; i <= MAX_SAME_SECOND; i++) {
            Path aside = f.resolveSibling(i == 1 ? base : base + "-" + i);
            try {
                // Neither replaces a file already there (an earlier copy kept the same second stays): no REPLACE_EXISTING,
                // and no ATOMIC_MOVE, which on Linux renames over an existing file.
                if (copy) Files.copy(f, aside, StandardCopyOption.COPY_ATTRIBUTES);
                else Files.move(f, aside);
                return aside;
            } catch (FileAlreadyExistsException e) {
                // taken: the next number
            }
        }
        throw new IOException("too many copies of " + f.getFileName() + " kept aside this second");
    }

    private static void write(Path out, byte[] bytes) throws IOException {
        Path tmp = out.resolveSibling(out.getFileName() + DraftStore.PARTIAL);
        Files.write(tmp, bytes);
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
