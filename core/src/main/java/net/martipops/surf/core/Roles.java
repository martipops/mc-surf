package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A server's role lists (rules.properties' build=listed, loadMaps=listed): which players are builders and which load
 * maps, by UUID, each with the name they last had (for people reading the file). Saved as text, one per line:
 * {@code builder <uuid> <name>}; # comments. Mutable: /surf role changes it, the server saves it.
 */
public final class Roles {
    public enum Role {
        BUILDER("builder"), MAP_LOADER("maploader"), MAP_SAVER("mapsaver"), PUBLISHER("publisher");

        public final String id;

        Role(String id) {
            this.id = id;
        }

        public static Role byId(String id) {
            for (Role r : values()) if (r.id.equals(id.toLowerCase(Locale.ROOT))) return r;
            return null;
        }
    }

    private static final String HEADER = """
        # mc-surf roles: who builds (build=listed in rules.properties), who loads maps (loadMaps=listed), who saves
        # map drafts (saveDrafts=listed) and who publishes drafts into the maps folder (publisher), besides ops.
        # One a line: builder, maploader, mapsaver or publisher, then <uuid> <name>. /surf role add|remove|list changes
        # this file.
        """;

    private final Map<Role, Map<UUID, String>> lists = new EnumMap<>(Role.class);

    public Roles() {
        for (Role r : Role.values()) lists.put(r, new TreeMap<>());
    }

    public boolean has(Role r, UUID id) {
        return lists.get(r).containsKey(id);
    }

    /** Puts the player on the list (their name kept up to date); false if they were on it already. */
    public boolean add(Role r, UUID id, String name) {
        return lists.get(r).put(id, name) == null;
    }

    /** False if they weren't on it. */
    public boolean remove(Role r, UUID id) {
        return lists.get(r).remove(id) != null;
    }

    /** The player on the list with this name (any case), or null. */
    public UUID byName(Role r, String name) {
        for (var e : lists.get(r).entrySet()) if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    /** The names on a list, sorted. */
    public List<String> names(Role r) {
        List<String> out = new ArrayList<>(lists.get(r).values());
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** The roles in the text; bad lines are left out, each with a line in problems. */
    public static Roles parse(String text, List<String> problems) {
        Roles out = new Roles();
        int lineNo = 0;
        for (String raw : text.split("\n")) {
            lineNo++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] parts = line.split("\\s+", 3);
            Role r = Role.byId(parts[0]);
            if (r == null || parts.length < 2) {
                problems.add("line " + lineNo + ": not \"builder <uuid> <name>\" or \"maploader <uuid> <name>\": \"" + line + "\"");
                continue;
            }
            try {
                out.add(r, UUID.fromString(parts[1]), parts.length > 2 ? parts[2] : parts[1]);
            } catch (IllegalArgumentException e) {
                problems.add("line " + lineNo + ": \"" + parts[1] + "\" isn't a UUID");
            }
        }
        return out;
    }

    /** The file: the header, then every entry; parse(encode()) gives these roles back. */
    public String encode() {
        StringBuilder b = new StringBuilder(HEADER);
        for (Role r : Role.values()) {
            for (var e : lists.get(r).entrySet()) b.append(r.id).append(' ').append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        }
        return b.toString();
    }
}
