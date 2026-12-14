package net.martipops.surf.core;

import java.util.Locale;

/**
 * One-click physics: the settings of the places people surf. CS:S is the mod's default (a stock surf server).
 * Momentum Mod runs surf and bhop at 100 tick. KSF-like approximates KSF's CS:GO surf servers (85.3 tick, as
 * commonly reported; tune to taste). Minecraft fun is ours: floatier, more air control, a higher speed cap.
 */
public enum Preset {
    CSS("css", "CS:S", new Physics(Preset.TICK_66, 150, 1000, 800, 3500, true)),
    MOMENTUM("momentum", "Momentum", new Physics(100, 150, 1000, 800, 3500, true)),
    KSF("ksf", "KSF-like", new Physics(Preset.TICK_85, 150, 1000, 800, 3500, true)),
    FUN("fun", "Minecraft fun", new Physics(Preset.TICK_66, 400, 1000, 600, 6000, true));

    /** CS:S's default 15 ms step. */
    public static final double TICK_66 = 1000.0 / 15.0;
    /** An 11.72 ms step (85.33 a second). */
    public static final double TICK_85 = 256.0 / 3.0;
    private static final double SAME = 1e-6;

    public final String id;
    public final String label;
    public final Physics physics;

    Preset(String id, String label, Physics physics) {
        this.id = id;
        this.label = label;
        this.physics = physics;
    }

    public static Preset byId(String id) {
        if (id == null) return null;
        for (Preset p : values()) if (p.id.equals(id.toLowerCase(Locale.ROOT))) return p;
        return null;
    }

    /** The preset these settings are, or null if they're the player's own mix. */
    public static Preset matching(Physics s) {
        for (Preset p : values()) {
            Physics q = p.physics;
            if (Math.abs(q.tickRate() - s.tickRate()) < SAME && Math.abs(q.surfAirAccelerate() - s.surfAirAccelerate()) < SAME
                && Math.abs(q.bhopAirAccelerate() - s.bhopAirAccelerate()) < SAME && Math.abs(q.gravity() - s.gravity()) < SAME
                && Math.abs(q.maxVelocity() - s.maxVelocity()) < SAME && q.autoBhop() == s.autoBhop()) {
                return p;
            }
        }
        return null;
    }
}
