package net.martipops.surf.core;

/**
 * What a run is of, pinned by the server when it saw the run leave its start (plan I3): its track, the course key,
 * the placement (origin, scale, quarter turns), the world it's verified against (a saved map's track: its isolated
 * CourseWorld, kept as it was; any other track: null, the world as it is, which any edit since voids anyway), and the
 * server's rules in force (immutable: a reload makes new ones). The deferred verification uses the pin, not what the
 * world holds by the time the recording arrives; a finish whose course or physics is no longer the pin's isn't
 * counted, and voidReason says why. eligibility: what else was inside the saved map's play volume at the start (plan
 * I1, counted again at each run start), or null on an open track.
 */
public record RunPin(int track, String course, V3 origin, double scale, int turns, CourseWorld world, Rules rules,
                     Eligibility eligibility) {
    public static final String COURSE_CHANGED = "the map was loaded, unloaded or placed again during your run: run it again";
    public static final String PHYSICS_CHANGED = "the server's physics changed during your run: run it again";
    public static final String TRACK_CHANGED = "your run changed tracks: run it again";

    /**
     * Why a finish on track, under the physics tag (null: the standard) in bhop or surf, with the course and the rules
     * as they are now, isn't the pinned run's, or null if it is. The physics changed if the standard did, or the board
     * the tag goes on.
     */
    public String voidReason(int track, String course, V3 origin, double scale, int turns, Rules now, String tag, boolean bhop) {
        if (track != this.track) return TRACK_CHANGED;
        if (!course.equals(this.course) || !same(origin, this.origin) || scale != this.scale || turns != this.turns) return COURSE_CHANGED;
        if (!physics(rules, tag, bhop).equals(physics(now, tag, bhop))) return PHYSICS_CHANGED;
        return null;
    }

    /** What the run's physics is under rules: the standard, and the board its tag goes on. */
    private static String physics(Rules r, String tag, boolean bhop) {
        Physics standard = r.standard();
        return standard + "|" + (tag == null ? "" : r.board(tag, bhop));
    }

    /** The same point (V3 has no equals; a course may have no origin). */
    private static boolean same(V3 a, V3 b) {
        if (a == null || b == null) return a == b;
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }
}
