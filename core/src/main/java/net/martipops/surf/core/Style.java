package net.martipops.surf.core;

import java.util.Locale;

/**
 * Run styles, as on CS:S surf servers: each limits which movement keys count, and each keeps its own times. The
 * filter runs on the input before the physics, so a key the style forbids simply does nothing.
 */
public enum Style {
    /** Every key. */
    NORMAL("normal", "Normal"),
    /** Sideways: W and S only (you strafe facing sideways). */
    SIDEWAYS("sw", "Sideways"),
    /** Half-sideways: W together with A or D only; W, A or D alone do nothing. */
    HALF_SIDEWAYS("hsw", "Half-Sideways"),
    /** W only. */
    W_ONLY("w", "W-Only"),
    /** A and D only. */
    AD_ONLY("ad", "A/D-Only"),
    /** Backwards: no W (you surf facing backwards, with S and A/D). */
    BACKWARDS("bw", "Backwards");

    public final String id;
    public final String label;

    Style(String id, String label) {
        this.id = id;
        this.label = label;
    }

    /** The style with this id (or name, any case), or null. */
    public static Style byId(String s) {
        if (s == null) return null;
        String k = s.toLowerCase(Locale.ROOT);
        for (Style st : values()) if (st.id.equals(k) || st.name().toLowerCase(Locale.ROOT).equals(k)) return st;
        return null;
    }

    /** The style an id names, NORMAL if it names none (old recordings say "normal" or nothing). */
    public static Style orNormal(String s) {
        Style st = byId(s);
        return st == null ? NORMAL : st;
    }

    /** The input with the keys this style forbids taken out. */
    public MoveInput filter(MoveInput in) {
        double fwd = in.forwardMove(), side = in.sideMove();
        switch (this) {
            case SIDEWAYS -> side = 0;
            case HALF_SIDEWAYS -> {
                if (!(fwd > 0 && side != 0)) {
                    fwd = 0;
                    side = 0;
                }
            }
            case W_ONLY -> {
                fwd = Math.max(0, fwd);
                side = 0;
            }
            case AD_ONLY -> fwd = 0;
            case BACKWARDS -> fwd = Math.min(0, fwd);
            default -> { }
        }
        if (fwd == in.forwardMove() && side == in.sideMove()) return in;
        return new MoveInput(fwd, side, in.yaw(), in.pitch(), in.jump(), in.duck());
    }
}
