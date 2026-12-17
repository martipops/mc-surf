package net.martipops.surf.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The maps folder's index of published and trusted saved maps ({@code mcsurf/maps/.published}): per map name, the
 * SHA-256 of the file's exact bytes (graph and metadata included, not only the playable revision), its id and its
 * owner. A saved map is shared, exported or ranked only if its bytes hash to its name's entry, so a file replaced under
 * the same name is refused until it's published or trusted again. Plan: docs/maps-scale-export-plan.md, V1 and V2.
 *
 * <p>The file is text: a header line, then one line per map, tab-separated:
 * {@code <sha256>\t<published|trusted>\t<name>\t<id>\t<owner uuid, or ->}. Names compare without case, so one name
 * can't stand for two maps.
 */
public final class MapIndex {
    public static final String FILE = ".published";
    public static final String HEADER = "mcsurf-maps-index 1";
    /** Published: put in from a draft by someone with the right. Trusted: put in by hand, then trusted by an admin. */
    public enum State { PUBLISHED, TRUSTED }

    public record Entry(String sha256, State state, String name, String id, String owner) {}

    /** No owner (a trusted file put in by hand). */
    public static final String NO_OWNER = "-";
    private static final String FIELD = "\t";
    private static final int FIELDS = 5;
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}"),
        NAME = Pattern.compile("[A-Za-z0-9_.-]{1," + SurfMap.MAX_NAME + "}"),
        UUID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final Map<String, Entry> byName = new LinkedHashMap<>();

    /** Reads an index; any line that isn't right refuses the whole file, saying which. */
    public static MapIndex parse(String text) {
        MapIndex idx = new MapIndex();
        String[] lines = text.split("\n", -1);
        if (lines.length == 0 || !lines[0].equals(HEADER)) throw new IllegalArgumentException("line 1: not " + HEADER);
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isEmpty()) continue;
            String[] f = lines[i].split(FIELD, -1);
            if (f.length != FIELDS) throw new IllegalArgumentException("line " + (i + 1) + ": " + FIELDS + " fields");
            State st;
            try {
                st = State.valueOf(f[1].toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": published or trusted");
            }
            String where = "line " + (i + 1);
            // On disk a name (any case) or an id is in once: two rows for one would leave which one counts to chance.
            if (idx.byName.containsKey(key(f[2]))) throw new IllegalArgumentException(where + ": " + f[2] + " is on an earlier line (names compare without case)");
            idx.put(new Entry(f[0], st, f[2], f[3], f[4]), where);
        }
        return idx;
    }

    /** The index as text (parse reads it back). */
    public String encode() {
        StringBuilder b = new StringBuilder(HEADER).append('\n');
        for (Entry e : byName.values()) {
            b.append(e.sha256()).append(FIELD).append(e.state().name().toLowerCase(Locale.ROOT)).append(FIELD).append(e.name())
                .append(FIELD).append(e.id()).append(FIELD).append(e.owner()).append('\n');
        }
        return b.toString();
    }

    /** Adds or replaces the entry for e's name (a deliberate update: a new publish of the same map). */
    public void put(Entry e) {
        put(e, "the entry");
    }

    private void put(Entry e, String where) {
        if (!SHA.matcher(e.sha256()).matches()) throw new IllegalArgumentException(where + ": a SHA-256 in hex");
        if (!NAME.matcher(e.name()).matches()) throw new IllegalArgumentException(where + ": a map name (letters, digits, _ . -)");
        if (MapFolder.refusedName(e.name())) throw new IllegalArgumentException(where + ": " + MapFolder.refusal(e.name()));
        if (!UUID.matcher(e.id()).matches()) throw new IllegalArgumentException(where + ": a map id");
        if (!e.owner().equals(NO_OWNER) && !UUID.matcher(e.owner()).matches()) throw new IllegalArgumentException(where + ": an owner UUID or -");
        if (e.state() == State.PUBLISHED && e.owner().equals(NO_OWNER)) throw new IllegalArgumentException(where + ": a published map has an owner");
        // One id, one name: on disk and in an update alike, so put never makes an index parse would refuse.
        for (Entry other : byName.values()) {
            if (other.id().equals(e.id()) && !key(other.name()).equals(key(e.name()))) {
                throw new IllegalArgumentException(where + ": map id " + e.id() + " is " + other.name() + "'s already");
            }
        }
        byName.put(key(e.name()), e);
    }

    public void remove(String name) {
        byName.remove(key(name));
    }

    /** The entry for a name (any case), or null. */
    public Entry get(String name) {
        return byName.get(key(name));
    }

    public List<Entry> entries() {
        return new ArrayList<>(byName.values());
    }

    /** Whether these exact bytes are the published or trusted file of that name. */
    public boolean accepts(String name, byte[] bytes) {
        Entry e = get(name);
        return e != null && e.name().equals(name) && e.sha256().equals(sha256(bytes));
    }

    /** SHA-256 of bytes, hex. */
    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java", e);
        }
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
