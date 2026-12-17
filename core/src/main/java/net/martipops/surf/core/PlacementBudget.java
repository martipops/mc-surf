package net.martipops.surf.core;

import java.util.Locale;

/**
 * The room a dimension has for placed maps, reserved before a placement changes anything: the existing content plus
 * the new map's must fit, since the new map goes in whole before the one it replaces comes out (a failure part way
 * then leaves the old course as it was). The limits are what the world's own files read back (BrushSet.decode,
 * Zone.decode): past them a saved world wouldn't load again.
 */
public final class PlacementBudget {
    /** Brushes saved with the world (generated ramps aren't: the graph makes them again). BrushSet.MAX_BRUSHES. */
    public static final long MAX_BRUSHES = BrushSet.MAX_BRUSHES;
    /** Zones in a dimension: Zone.MAX_ZONES. */
    public static final long MAX_ZONES = Zone.MAX_ZONES;
    /** Hint signs in a dimension (each a block in the world). */
    public static final long MAX_SIGNS = 4L * SurfMap.MAX_SIGNS;
    /** Decor triangles in a dimension, every map's (one map's is at most Decor.MAX_TRIANGLES). */
    public static final long MAX_TRIANGLES = 4L * Decor.MAX_TRIANGLES;

    /** How much of each there is (or comes, or goes). */
    public record Count(long brushes, long zones, long signs, long triangles) {
        public static final Count NONE = new Count(0, 0, 0, 0);

        public Count plus(Count o) {
            return new Count(brushes + o.brushes, zones + o.zones, signs + o.signs, triangles + o.triangles);
        }
    }

    private PlacementBudget() {}

    /** Null if a placement of adding fits beside what the dimension has, else why not (nothing should change then). */
    public static String refusal(Count has, Count adding) {
        Count peak = has.plus(adding);
        String over = over("brushes", peak.brushes, MAX_BRUSHES);
        if (over == null) over = over("zones", peak.zones, MAX_ZONES);
        if (over == null) over = over("signs", peak.signs, MAX_SIGNS);
        if (over == null) over = over("decor triangles", peak.triangles, MAX_TRIANGLES);
        return over;
    }

    private static String over(String what, long n, long max) {
        if (n <= max) return null;
        return String.format(Locale.ROOT, "Too much here: with the map placed this dimension would hold %d %s, at most %d. Nothing was changed",
            n, what, max);
    }
}
