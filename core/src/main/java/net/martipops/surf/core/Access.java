package net.martipops.surf.core;

import java.util.Locale;

/** Who a server lets do something (rules.properties: build=, loadMaps=): ops, everyone, or ops and a list (Roles). */
public enum Access {
    OPS("ops"), EVERYONE("everyone"), LISTED("listed");

    public final String id;

    Access(String id) {
        this.id = id;
    }

    /** The access with this id (any case), or null. */
    public static Access byId(String id) {
        for (Access a : values()) if (a.id.equals(id.toLowerCase(Locale.ROOT))) return a;
        return null;
    }

    /** Whether a player who is (or isn't) an op, and is (or isn't) on the list, may. */
    public boolean allows(boolean op, boolean listed) {
        return switch (this) {
            case EVERYONE -> true;
            case OPS -> op;
            case LISTED -> op || listed;
        };
    }

    /** The ids, for messages: "ops, everyone or listed". */
    public static String ids() {
        return OPS.id + ", " + EVERYONE.id + " or " + LISTED.id;
    }
}
