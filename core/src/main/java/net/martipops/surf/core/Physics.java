package net.martipops.surf.core;

import java.util.Locale;

/**
 * The movement settings a player may change that change how fast a run can be: step rate, air acceleration (one
 * for surf mode, one for bhop), gravity, the speed cap and auto bunnyhop. Presets, server rules and the tags on
 * times are made of these.
 */
public record Physics(double tickRate, double surfAirAccelerate, double bhopAirAccelerate, double gravity, double maxVelocity,
                      boolean autoBhop) {
    /** The air acceleration in use: bhop mode's or surf mode's. */
    public double airAccelerate(boolean bhop) {
        return bhop ? bhopAirAccelerate : surfAirAccelerate;
    }

    /** These settings over a mode's movement defaults. */
    public MoveConfig apply(MoveConfig c, boolean bhop) {
        c.tickRate = tickRate;
        c.airAccelerate = airAccelerate(bhop);
        c.gravity = gravity;
        c.maxVelocity = maxVelocity;
        c.autoBhop = autoBhop;
        return c;
    }

    /**
     * A short tag of what a time was set with, safe in a file name: {@code t66.67-a150-g800-v3500-auto}. Times with
     * the same tag compare fairly; the air acceleration is the one in use (surf or bhop mode).
     */
    public String tag(boolean bhop) {
        return "t" + num(tickRate) + "-a" + num(airAccelerate(bhop)) + "-g" + num(gravity) + "-v" + num(maxVelocity)
            + (autoBhop ? "-auto" : "-manual") + MOVEMENT_MARK + MOVEMENT;
    }

    /**
     * The movement code's version, in every tag (-m3): a change that moves a surfer differently with the same
     * settings gets a new number, so times set with the old code stay on boards of their own and old clients' runs
     * aren't held to the new code. A tag without it is movement 1. 2: the rampbug fixes (2026-12-14). 3: the tracer
     * never lets the hull into a brush it really overlaps (the leave epsilon; drawn sections' creases, 2026-12-14).
     */
    public static final int MOVEMENT = 3;
    private static final String MOVEMENT_MARK = "-m";
    private static final java.util.regex.Pattern MOVEMENT_VERSION = java.util.regex.Pattern.compile("-(?:auto|manual)-m([0-9]+)");

    /** The movement version a tag was set with (1 for a tag from before versions). */
    public static int movement(String tag) {
        if (tag == null) return 1;
        java.util.regex.Matcher m = MOVEMENT_VERSION.matcher(tag);
        if (!m.find()) return 1;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /**
     * The standard scale, units per block. A player on another one moves through the same blocks faster or slower,
     * so their tag says so (withScale) and their times go on a board of their own.
     */
    public static final double STANDARD_UNITS_PER_BLOCK = 40;
    /** The scale range the settings allow. */
    public static final double MIN_UNITS_PER_BLOCK = 1, MAX_UNITS_PER_BLOCK = 1024;
    /** CS:S's speed cap, for a tag without one. */
    public static final double DEFAULT_MAX_VELOCITY = 3500;
    private static final java.util.regex.Pattern SCALE = java.util.regex.Pattern.compile("-s([0-9.]+)"),
        SPEED_CAP = java.util.regex.Pattern.compile("-v([0-9.]+)");

    /** A tag with the scale added if it isn't the standard one ({@code ...-auto-s20}). */
    public static String withScale(String tag, double unitsPerBlock) {
        return unitsPerBlock == STANDARD_UNITS_PER_BLOCK ? tag : tag + "-s" + num(unitsPerBlock);
    }

    /** A tag's scale (the standard one if it names none), within the settings' range. */
    public static double unitsPerBlock(String tag) {
        return tagNumber(tag, SCALE, STANDARD_UNITS_PER_BLOCK, MIN_UNITS_PER_BLOCK, MAX_UNITS_PER_BLOCK);
    }

    /** A tag's speed cap, units/s, within the rules' range. */
    public static double maxVelocity(String tag) {
        return tagNumber(tag, SPEED_CAP, DEFAULT_MAX_VELOCITY, Rules.MIN_MAX_VELOCITY, Rules.MAX_MAX_VELOCITY);
    }

    private static double tagNumber(String tag, java.util.regex.Pattern p, double fallback, double min, double max) {
        if (tag == null) return fallback;
        java.util.regex.Matcher m = p.matcher(tag);
        if (!m.find()) return fallback;
        try {
            return Math.max(min, Math.min(max, Double.parseDouble(m.group(1))));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * The end of a tag set with "CS:S rampbugs" on (MoveConfig.cssRampbugs): seams that catch change times, so those
     * go on a board of their own and are re-simulated with CS:S's rampbugs.
     */
    public static final String CSS_RAMPBUGS = "-cssbugs";

    /** A tag with CSS_RAMPBUGS added when on (after the scale, if any). */
    public static String withCssRampbugs(String tag, boolean on) {
        return on ? tag + CSS_RAMPBUGS : tag;
    }

    /** Whether a tag was set with CS:S rampbugs on. */
    public static boolean cssRampbugs(String tag) {
        return tag != null && tag.endsWith(CSS_RAMPBUGS);
    }

    private static final java.util.regex.Pattern WHOLE_TAG = java.util.regex.Pattern.compile(
        "t([0-9.]+)-a([0-9.]+)-g([0-9.]+)-v([0-9.]+)-(auto|manual)(?:-m[0-9]+)?(?:-s[0-9.]+)?(?:" + CSS_RAMPBUGS + ")?");

    /**
     * The settings a tag names (tag's inverse; the air acceleration is both modes'), or null if it isn't one or a
     * value is outside what the rules allow. Its numbers are rounded to two decimals, as tag writes them.
     */
    public static Physics parse(String tag) {
        if (tag == null) return null;
        java.util.regex.Matcher m = WHOLE_TAG.matcher(tag);
        if (!m.matches()) return null;
        try {
            double t = Double.parseDouble(m.group(1)), a = Double.parseDouble(m.group(2)), g = Double.parseDouble(m.group(3)),
                v = Double.parseDouble(m.group(4));
            if (t < Rules.MIN_TICK_RATE || t > Rules.MAX_TICK_RATE || a > Rules.MAX_AIR_ACCELERATE || g > Rules.MAX_GRAVITY
                || v < Rules.MIN_MAX_VELOCITY || v > Rules.MAX_MAX_VELOCITY) return null;
            return new Physics(t, a, a, g, v, m.group(5).equals("auto"));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** How far a tag's rounded tick rate may be from the run's own (two decimals). */
    public static final double TAG_ROUNDING = 0.005;

    /** Longest tag accepted from a client. */
    public static final int MAX_TAG_CHARS = 64;

    /** Whether text could be a tag (what tag() makes: letters, digits, dots and dashes), safe as a file name part. */
    public static boolean isTag(String s) {
        return s != null && !s.isEmpty() && s.length() <= MAX_TAG_CHARS && s.matches("t[a-z0-9.\\-]*");
    }

    /** Readable: "66.67 tick, airaccelerate 150, gravity 800, speed cap 3500, auto bhop". */
    public String describe(boolean bhop) {
        return num(tickRate) + " tick, airaccelerate " + num(airAccelerate(bhop)) + ", gravity " + num(gravity)
            + ", speed cap " + num(maxVelocity) + (autoBhop ? ", auto bhop" : ", manual bhop");
    }

    /** Whole numbers plain, others to two decimals. */
    static String num(double v) {
        return v == Math.rint(v) ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.2f", v);
    }
}
