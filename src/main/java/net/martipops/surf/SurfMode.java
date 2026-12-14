package net.martipops.surf;

import net.martipops.surf.core.MoveConfig;

/** The movement modes: vanilla leaves Minecraft's movement alone. */
public enum SurfMode {
    VANILLA, SURF, BHOP;

    public boolean active() {
        return this != VANILLA;
    }

    public SurfMode next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public static SurfMode byId(int id) {
        return id >= 0 && id < values().length ? values()[id] : VANILLA;
    }

    public static SurfMode byName(String name) {
        for (SurfMode m : values()) if (m.name().equalsIgnoreCase(name)) return m;
        return null;
    }

    /** This mode's default movement settings. */
    public MoveConfig defaults() {
        return this == BHOP ? MoveConfig.bhop() : MoveConfig.surf();
    }

    public String label() {
        return name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT);
    }
}
