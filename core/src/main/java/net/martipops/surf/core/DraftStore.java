package net.martipops.surf.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * Map drafts on a server: {@code <server>/mcsurf/drafts/<player uuid>/<name>.json}, never in the maps folder. One file
 * per draft, always that name: plain JSON, or gzip (read by its first bytes) when large, so switching between the two
 * is the same single rename. A draft keeps its id across saves, and its made.at unless what it holds changed, so saving
 * the same build twice gives the same bytes (and writes nothing the second time). Writes go to .partial, then are
 * renamed over the old file: a crash leaves the old draft whole, and a .partial left behind is cleared (reconcile).
 *
 * <p>Every store on one folder shares one lock and one set of names being saved (a save reserves its name first, so
 * two players can't save one name at once), and the namespace, the old file and the quotas are checked again under
 * that lock just before the rename. Making and encoding the draft happens outside it.
 * Plan: docs/maps-scale-export-plan.md, M1 and V2.
 */
public final class DraftStore {
    /** Drafts a player may have, and bytes all drafts on a server may take. */
    public static final int MAX_PER_PLAYER = 20;
    public static final long MAX_TOTAL_BYTES = 256L << 20;
    /** A draft larger than this as JSON is stored gzipped. */
    public static final int GZIP_OVER = 8 << 20;
    public static final String DIR = "drafts", JSON = SurfMap.EXTENSION, PARTIAL = ".partial";

    /** What a save did: wrote the draft, or found it already holding exactly this. */
    public enum Outcome { WRITTEN, UNCHANGED }

    public record Saved(Outcome outcome, Path file, SurfMap map, long bytes) {}

    /** Per drafts folder: its lock, and the names being saved now (lower case) with whose save it is. */
    private static final class Shared {
        final Map<String, UUID> saving = new HashMap<>();
    }

    private static final Map<Path, Shared> SHARED = new ConcurrentHashMap<>();

    private final Path root;
    /** The server's maps folder, whose names drafts share (null: none, as in some tests). */
    private final Path maps;
    private final Shared shared;
    private final int maxPerPlayer, gzipOver;
    private final long maxTotal;

    public DraftStore(Path root) {
        this(root, null);
    }

    public DraftStore(Path root, Path maps) {
        this(root, maps, MAX_PER_PLAYER, MAX_TOTAL_BYTES, GZIP_OVER);
    }

    /** With other limits (tests). */
    DraftStore(Path root, int maxPerPlayer, long maxTotal, int gzipOver) {
        this(root, null, maxPerPlayer, maxTotal, gzipOver);
    }

    DraftStore(Path root, Path maps, int maxPerPlayer, long maxTotal, int gzipOver) {
        this.maps = maps == null ? null : maps.toAbsolutePath().normalize();
        this.root = root.toAbsolutePath().normalize();
        this.shared = SHARED.computeIfAbsent(this.root, r -> new Shared());
        this.maxPerPlayer = maxPerPlayer;
        this.maxTotal = maxTotal;
        this.gzipOver = gzipOver;
    }

    /** The drafts folder under a server's folder: {@code <server>/mcsurf/drafts}. */
    public static DraftStore under(Path serverDir, String modId) {
        return new DraftStore(serverDir.toAbsolutePath().normalize().resolve(modId).resolve(DIR), MapFolder.under(serverDir, modId));
    }

    /** Something done with the drafts and the maps folder held still: under the lock every save commits under. */
    public interface Locked<T> {
        T run() throws IOException;
    }

    public <T> T locked(Locked<T> work) throws IOException {
        synchronized (shared) {
            return work.run();
        }
    }

    /** Who has a draft of this name (any case), or null. */
    public UUID ownerOf(String name) throws IOException {
        for (UUID u : owners()) if (file(u, name) != null) return u;
        return null;
    }

    public Path root() {
        return root;
    }

    public Path dir(UUID owner) {
        return root.resolve(owner.toString());
    }

    /** A player's drafts' names, sorted (a .partial isn't one). */
    public List<String> names(UUID owner) throws IOException {
        List<String> out = new ArrayList<>();
        for (Path f : drafts(dir(owner))) out.add(nameOf(f));
        out.sort(null);
        return out;
    }

    /** The file holding a player's draft of that name (any case on disk), or null. */
    public Path file(UUID owner, String name) throws IOException {
        for (Path f : drafts(dir(owner))) if (nameOf(f).equalsIgnoreCase(name)) return f;
        return null;
    }

    /** Another player who has a draft of this name, in any case (drafts share one namespace), or null. */
    public UUID otherOwner(UUID owner, String name) throws IOException {
        for (UUID u : owners()) if (!u.equals(owner) && file(u, name) != null) return u;
        return null;
    }

    /** Bytes the drafts folder takes: drafts, and any .partial a crash left. */
    public long totalBytes() throws IOException {
        long total = 0;
        for (UUID u : owners()) for (Path f : all(dir(u))) total += Files.size(f);
        return total;
    }

    /** A player's draft, read as any saved map is (caps, gzip), or null if there's none. */
    public SurfMap read(UUID owner, String name) throws IOException {
        Path f = file(owner, name);
        return f == null ? null : SurfMap.read(Files.readAllBytes(f));
    }

    /** Clears every .partial a crash left (a server starting: no save is running); how many went. */
    public int reconcile() throws IOException {
        synchronized (shared) {
            if (!shared.saving.isEmpty()) return 0; // a save is running: its .partial is live
            int n = 0;
            for (UUID u : owners()) {
                for (Path f : all(dir(u))) {
                    if (f.getFileName().toString().endsWith(PARTIAL) && Files.deleteIfExists(f)) n++;
                }
            }
            return n;
        }
    }

    /**
     * Saves a draft. make builds the map from its id and its made.at: the old draft's id if there is one (else a new
     * one), and the old made.at if that gives back exactly the old draft (nothing is written then), else now.
     * Refusals (the name taken, a cap, a quota) throw IllegalArgumentException with what to tell the player.
     */
    public Saved save(UUID owner, String name, BiFunction<String, String, SurfMap> make, String now) throws IOException {
        String key = name.toLowerCase(Locale.ROOT);
        synchronized (shared) {
            UUID busy = shared.saving.get(key);
            if (busy != null) throw new IllegalArgumentException(busy.equals(owner) ? "that draft is being saved already" : "another player is saving a draft called " + name);
            refuseTaken(owner, name);
            shared.saving.put(key, owner);
        }
        try {
            SurfMap old;
            try {
                old = read(owner, name);
            } catch (IllegalArgumentException e) {
                old = null; // a draft this can't read (edited by hand): replaced, with a new id
            }
            String id = old != null && old.saved != null ? old.saved.id() : UUID.randomUUID().toString();
            if (old != null && old.saved != null) {
                SurfMap same = make.apply(id, old.saved.made().at());
                if (same.encode().equals(old.encode())) {
                    Path f = file(owner, name);
                    return new Saved(Outcome.UNCHANGED, f, same, Files.size(f));
                }
            }
            SurfMap map = make.apply(id, now);
            byte[] json = map.encode().getBytes(StandardCharsets.UTF_8);
            byte[] stored = json.length > gzipOver ? gzip(json) : json;
            if (stored.length > SurfMap.MAX_STORED_BYTES) throw new IllegalArgumentException("too large: over " + (SurfMap.MAX_STORED_BYTES >> 20) + " MiB even gzipped");
            synchronized (shared) {
                // Again, now: what's on disk may have changed while the draft was being made.
                refuseTaken(owner, name);
                Path had = file(owner, name);
                if (had == null && names(owner).size() >= maxPerPlayer) {
                    throw new IllegalArgumentException("you have " + maxPerPlayer + " drafts already: remove one first");
                }
                long after = totalBytes() - (had == null ? 0 : Files.size(had)) + stored.length;
                if (after > maxTotal) throw new IllegalArgumentException("the server's drafts are full (" + (maxTotal >> 20) + " MiB)");
                Path dir = dir(owner);
                Files.createDirectories(dir);
                Path out = had != null ? had : dir.resolve(key + JSON), tmp = dir.resolve(out.getFileName() + PARTIAL);
                Files.write(tmp, stored);
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return new Saved(Outcome.WRITTEN, out, map, stored.length);
            }
        } finally {
            synchronized (shared) {
                shared.saving.remove(key);
            }
        }
    }

    private void refuseTaken(UUID owner, String name) throws IOException {
        if (otherOwner(owner, name) != null) throw new IllegalArgumentException("another player has a draft called " + name + ": pick another name");
        String installed = MapLibrary.draftRefusal(maps, owner, name);
        if (installed != null) throw new IllegalArgumentException(installed);
    }

    private List<UUID> owners() throws IOException {
        if (!Files.isDirectory(root)) return List.of();
        List<UUID> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(root)) {
            for (Path d : s.filter(Files::isDirectory).toList()) {
                try {
                    out.add(UUID.fromString(d.getFileName().toString()));
                } catch (IllegalArgumentException e) {
                    // not a player's folder
                }
            }
        }
        return out;
    }

    /** Every file in a player's folder (drafts and .partial). */
    private static List<Path> all(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).toList();
        }
    }

    private static List<Path> drafts(Path dir) throws IOException {
        return all(dir).stream().filter(f -> f.getFileName().toString().endsWith(JSON)).toList();
    }

    static String nameOf(Path f) {
        String n = f.getFileName().toString();
        return n.substring(0, n.length() - JSON.length());
    }

    private static byte[] gzip(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }
}
