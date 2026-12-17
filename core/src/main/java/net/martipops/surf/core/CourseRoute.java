package net.martipops.surf.core;

import java.util.List;

/**
 * Whose course a run on a track is, from what the world holds (its zones, and its record of the loaded map): the
 * server's Runs.course turns this into a course, a board and a placement. Pure, so what a world restored after a stop
 * part way through a save would rank can be tested here.
 *
 * <p>The order: a track timed by a saved map's zones (Zone.saved) is that map's, practice, whatever the loaded record
 * says; then the loaded map's or a built course, as before saved maps. A loaded map is practice unless its record
 * says LEGACY (a .bsp or a format 1 map) for exactly its group and file.
 */
public final class CourseRoute {
    /** SAVED: a saved map's (practice); MAP: the loaded map's; BUILT: the course built here; NONE: no course. */
    public enum Kind { SAVED, MAP, BUILT, NONE }

    /**
     * kind, and for SAVED its course and whether the loaded record agrees it's the loaded map (that group, that
     * course); practice: whether its runs stay off boards.
     */
    public record Route(Kind kind, String course, boolean loaded, boolean practice) {}

    private CourseRoute() {}

    /** map: the loaded map's file name ("" for none); group: its group (null: none kept); marker: its LoadedCourse. */
    public static Route route(List<Zone> zones, int track, String map, Integer group, LoadedCourse marker) {
        LoadedCourse.Kind loaded = LoadedCourse.kind(marker, group == null ? -1 : group, map);
        String saved = Tracks.savedCourse(zones, track);
        // A saved map's track an operator changed here: this world's own course (its board keyed by everything here),
        // never the map's.
        if (saved.endsWith(Zone.LOCAL_EDIT)) return built();
        if (!saved.isEmpty()) {
            int owner = Tracks.owner(zones, track);
            boolean agrees = group != null && group == owner && loaded == LoadedCourse.Kind.SAVED && marker.course().equals(saved);
            return new Route(Kind.SAVED, saved, agrees, true);
        }
        Route mapRoute = new Route(Kind.MAP, map, true, loaded != LoadedCourse.Kind.LEGACY);
        // Loaded before its group was kept: all its zones and brushes are the map's.
        if (!map.isEmpty() && group == null) return mapRoute;
        int owner = Tracks.owner(zones, track);
        if (owner != Tracks.BUILT) return group != null && owner == group ? mapRoute : built();
        boolean start = false, end = false, anyStart = false, anyEnd = false;
        for (Zone z : zones) {
            if (z.group() != Tracks.BUILT) continue;
            boolean isStart = z.kind() == Zone.Kind.START, isEnd = z.kind() == Zone.Kind.END;
            start |= isStart && z.track() == track;
            end |= isEnd && z.track() == track;
            anyStart |= isStart;
            anyEnd |= isEnd;
        }
        boolean isBuilt = start && end;
        if (!isBuilt && !map.isEmpty()) return mapRoute;
        if (!isBuilt && !(track == Zone.MAIN && anyStart && anyEnd)) return new Route(Kind.NONE, "", false, false);
        return built();
    }

    private static Route built() {
        return new Route(Kind.BUILT, "", false, false);
    }
}
