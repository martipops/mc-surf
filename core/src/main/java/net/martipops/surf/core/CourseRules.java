package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a saved map (format 2) asks of the runs on it: its scale (unitsPerBlock, units per file block), the physics tag
 * it requires ("" for none), and the styles its boards take (empty for all). Kept with the loaded map's record
 * (LoadedCourse), and held to by every run on its course: one at another scale, under other physics or in a style it
 * doesn't take is never on its board. Until the physics runs in the file's own coordinates (plan S1), a placement is
 * 1:1 in world blocks, so the run's own scale is what has to match.
 */
public record CourseRules(double unitsPerBlock, String physics, List<String> styles) {
    /** Scales this close are the same (the tag keeps two decimals). */
    private static final double SAME_SCALE = 1e-6;
    private static final String FIELD = ",", NONE = "-";

    public CourseRules {
        styles = List.copyOf(styles);
    }

    /** A saved map's, from its file. */
    public static CourseRules of(SurfMap.Saved s) {
        return new CourseRules(s.unitsPerBlock(), s.physics(), s.styles());
    }

    /**
     * Why a run under this physics tag (null or "" for the standard) and style can't count on the course, or null if
     * it can.
     */
    public String refusal(String runPhysics, Style style) {
        String tag = runPhysics == null ? "" : runPhysics;
        double units = Physics.unitsPerBlock(tag);
        if (Math.abs(units - unitsPerBlock) > SAME_SCALE) {
            return String.format(Locale.ROOT, "this map is made for %s units per block, and your physics runs at %s", num(unitsPerBlock), num(units));
        }
        if (!physics.isEmpty() && !physics.equals(tag)) return "this map needs the physics " + physics;
        if (!styles.isEmpty() && !styles.contains(style.id)) return "this map's boards take " + String.join(", ", styles) + ", not " + style.id;
        return null;
    }

    /**
     * One line: unitsPerBlock, physics (empty for none: "-" is a tag a map may name), styles joined by + (or -, never
     * a style's id). No tabs or commas inside a field.
     */
    public String encode() {
        return num(unitsPerBlock) + FIELD + physics + FIELD + (styles.isEmpty() ? NONE : String.join("+", styles));
    }

    /** The rules in encode's line, or null if it isn't one. */
    public static CourseRules parse(String line) {
        String[] f = line.split(FIELD, -1);
        if (f.length != 3) return null;
        try {
            double units = Double.parseDouble(f[0]);
            if (!(units >= Physics.MIN_UNITS_PER_BLOCK && units <= Physics.MAX_UNITS_PER_BLOCK)) return null;
            List<String> styles = new ArrayList<>();
            if (!f[2].equals(NONE)) for (String s : f[2].split("\\+")) {
                if (Style.byId(s) == null) return null;
                styles.add(s);
            }
            return new CourseRules(units, f[1], styles);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String num(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
