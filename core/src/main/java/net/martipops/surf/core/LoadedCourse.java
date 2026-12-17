package net.martipops.surf.core;

/**
 * What a dimension's loaded map is, kept with it on disk ({@code <dim>.course}): its group and file name, and its
 * course if it's a saved map (format 2), or none. It's written before the loaded map's own record (.loaded), so a stop
 * between the two leaves a marker naming the new map's group and file with the old record, or the old marker with the
 * new record: either way they disagree, and a disagreement is UNKNOWN, which plays as practice (fails closed).
 * Plan: docs/maps-scale-export-plan.md, I1 and M2a.
 */
public record LoadedCourse(int group, String map, String course, CourseRules rules) {
    /** Version 2 adds a saved map's rules (CourseRules) as a fifth field; version 1 lines still read, rules unknown. */
    public static final String HEADER = "mcsurf-loaded-course 2", HEADER_1 = "mcsurf-loaded-course 1";
    /** In the file for a map that isn't a saved one (a .bsp, a format 1 map): its course is its file name. */
    public static final String NONE = "-";
    private static final String FIELD = "\t";
    private static final int FIELDS_1 = 4, FIELDS = 5;

    /** What a loaded map's course is: a saved map's (practice for now), a .bsp's or format 1 map's (ranked), or unknown. */
    public enum Kind { SAVED, LEGACY, UNKNOWN }

    /** A saved map's, its rules unknown (null): no run counts as following them. */
    public static LoadedCourse saved(int group, String map, String course) {
        return new LoadedCourse(group, map, course, null);
    }

    public static LoadedCourse saved(int group, String map, String course, CourseRules rules) {
        return new LoadedCourse(group, map, course, rules);
    }

    public static LoadedCourse legacy(int group, String map) {
        return new LoadedCourse(group, map, NONE, null);
    }

    public boolean isSaved() {
        return !course.equals(NONE);
    }

    public String encode() {
        return HEADER + FIELD + group + FIELD + map + FIELD + course + FIELD + (rules == null ? NONE : rules.encode()) + "\n";
    }

    /** The marker in a file's text, or null if it isn't one (a broken or older file: unknown, so practice). */
    public static LoadedCourse parse(String text) {
        String[] f = text.strip().split(FIELD, -1);
        boolean v1 = f.length == FIELDS_1 && f[0].equals(HEADER_1), v2 = f.length == FIELDS && f[0].equals(HEADER);
        if (!(v1 || v2) || f[2].isEmpty() || f[3].isEmpty()) return null;
        CourseRules rules = v2 && !f[4].equals(NONE) ? CourseRules.parse(f[4]) : null;
        if (v2 && !f[4].equals(NONE) && rules == null) return null;
        try {
            return new LoadedCourse(Integer.parseInt(f[1]), f[2], f[3], rules);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * What the loaded map (group, file name) is by this marker: SAVED or LEGACY if the marker names exactly that group
     * and file, else UNKNOWN. A .bsp is never a saved map, whatever the marker says.
     */
    public static Kind kind(LoadedCourse marker, int group, String map) {
        if (MapFolder.isBsp(map)) return Kind.LEGACY;
        if (marker == null || marker.group() != group || !marker.map().equals(map)) return Kind.UNKNOWN;
        return marker.isSaved() ? Kind.SAVED : Kind.LEGACY;
    }

    /**
     * A marker worked out again from the map file (a server starting with an UNKNOWN one): only a file whose SHA-1 is
     * the one the map was loaded from tells; a saved map's course comes from its content. Null: it can't be told (the
     * file is gone, changed, or unreadable), so it stays practice.
     */
    public static LoadedCourse fromFile(int group, String map, byte[] bytes, String loadedSha1, String fileSha1) {
        if (bytes == null || loadedSha1 == null || loadedSha1.isEmpty() || !loadedSha1.equalsIgnoreCase(fileSha1)) return null;
        SurfMap m;
        try {
            m = SurfMap.read(bytes);
        } catch (IllegalArgumentException e) {
            return null;
        }
        return m.saved == null ? legacy(group, map)
            : saved(group, map, CourseNames.saved(MapFolder.shortName(map), m.revision()), CourseRules.of(m.saved));
    }
}
