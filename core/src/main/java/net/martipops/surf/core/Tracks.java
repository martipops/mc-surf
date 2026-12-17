package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Tracks: the main course (track 0) and its bonuses (1, 2...), each with its own start, checkpoints and end. The timer
 * runs one track at a time: standing in a track's start makes it the timed one (another track's run is dropped, as
 * on shavit servers), and only that track's checkpoints and end count.
 */
public final class Tracks {
    /** No start zone touched. */
    public static final int NONE = -1;

    /** One step's contact: the start's track (or NONE), whether the timed track's end is touched, its checkpoints. */
    public record Touch(int start, boolean end, List<Integer> checkpoints) {}

    private Tracks() {}

    /**
     * What the hull (a box in blocks) touches, for timing track: the start it stands in (the timed track's own if it
     * touches several), that track's end and checkpoints.
     */
    public static Touch touch(List<Zone> zones, int track, double x0, double y0, double z0, double x1, double y1, double z1) {
        return touch(zones, zones, track, x0, y0, z0, x1, y1, z1);
    }

    /**
     * The same, over the zones a run sees (seen: an isolated run's, CourseWorld.timedZones), with which group times
     * each track worked out from all of them: leaving zones out never makes another group's track timing.
     */
    public static Touch touch(List<Zone> seen, List<Zone> all, int track, double x0, double y0, double z0, double x1, double y1, double z1) {
        List<Zone> zones = seen;
        int start = NONE;
        boolean end = false;
        List<Integer> cps = new ArrayList<>();
        Map<Integer, Integer> owners = owners(all);
        for (Zone z : zones) {
            if (!timing(owners, z) || !z.touches(x0, y0, z0, x1, y1, z1)) continue;
            switch (z.kind()) {
                case START -> {
                    if (start == NONE || z.track() == track) start = z.track();
                }
                case END -> end |= z.track() == track;
                case CHECKPOINT -> {
                    if (z.track() == track) cps.add(z.index());
                }
                default -> { }
            }
        }
        return new Touch(start, end, cps);
    }

    /** The tracks that have a start zone here (of the group timing them, see owner), main first. */
    public static List<Integer> tracks(List<Zone> zones) {
        TreeSet<Integer> t = new TreeSet<>();
        Map<Integer, Integer> owners = owners(zones);
        for (Zone z : zones) if (z.kind() == Zone.Kind.START && timing(owners, z)) t.add(z.track());
        return new ArrayList<>(t);
    }

    /** The group of zones built in the world (zone items, /surf zone); an imported map's are its own, above 0. */
    public static final int BUILT = 0;

    /**
     * The group whose timer zones time a track: an imported map's (group above 0) if one has timer zones on it, the
     * one with a start there first (else the lowest); else the builder's (BUILT). A track is one course: a built
     * start or finish on a map's track, or a map's lone zone on a built track, never mixes the two. The client's timer,
     * the server's run check and the verifier all go by this (through touch), and the server's choice of board too.
     */
    public static int owner(List<Zone> zones, int track) {
        return owners(zones).getOrDefault(track, BUILT);
    }

    /**
     * The saved map (its course, name~r<revision>) whose zones time this track, or Zone.NOT_SAVED: the zones say it
     * themselves (Zone.saved), whatever else the world remembers about what's loaded.
     */
    public static String savedCourse(List<Zone> zones, int track) {
        for (Zone z : timed(zones, track)) if (z.isSaved()) return z.saved();
        return Zone.NOT_SAVED;
    }

    /**
     * An operator's timer zone z on a track a saved map times (/surf zone): it replaces the zones of its kind and track
     * (and index, for a checkpoint), joins the owning map's group, and the track becomes a local edit (Zone.LOCAL_EDIT,
     * on all the owner's timer zones there), so it still times the track but the track is no longer the map's course.
     * zones is changed in place. The saved map's course, or null (no saved map times the track: nothing changed).
     */
    public static String setLocalEdit(List<Zone> zones, Zone z) {
        String saved = savedCourse(zones, z.track());
        if (saved.isEmpty()) return null;
        int owner = owner(zones, z.track());
        Zone edit = z.withGroup(owner).withSaved(saved).asLocalEdit();
        zones.removeIf(q -> q.kind() == edit.kind() && q.track() == edit.track() && (edit.kind() != Zone.Kind.CHECKPOINT || q.index() == edit.index()));
        zones.replaceAll(q -> q.timer() && q.track() == edit.track() && q.group() == owner ? q.asLocalEdit() : q);
        zones.add(edit);
        return saved.endsWith(Zone.LOCAL_EDIT) ? saved.substring(0, saved.length() - Zone.LOCAL_EDIT.length()) : saved;
    }

    /** The timer zones timing this track: its owner's (see owner) on it. */
    public static List<Zone> timed(List<Zone> zones, int track) {
        Map<Integer, Integer> owners = owners(zones);
        List<Zone> out = new ArrayList<>();
        for (Zone z : zones) if (z.track() == track && timing(owners, z)) out.add(z);
        return out;
    }

    /** Whether z times its track: a timer zone of the group that owns it (see owner). */
    public static boolean timing(List<Zone> zones, Zone z) {
        return timing(owners(zones), z);
    }

    private static boolean timing(Map<Integer, Integer> owners, Zone z) {
        return z.timer() && z.group() == owners.getOrDefault(z.track(), BUILT);
    }

    /** Each track's owner (see owner); a track with only built timer zones is left out (BUILT). */
    private static Map<Integer, Integer> owners(List<Zone> zones) {
        Map<Integer, Integer> start = new HashMap<>(), any = new HashMap<>();
        for (Zone z : zones) {
            if (!z.timer() || z.group() <= BUILT) continue;
            any.merge(z.track(), z.group(), Math::min);
            if (z.kind() == Zone.Kind.START) start.merge(z.track(), z.group(), Math::min);
        }
        any.putAll(start);
        return any;
    }

    /**
     * Stage times from a run's splits (steps since the start): stage 1 runs from the start to checkpoint 1, stage
     * k + 1 from checkpoint k to the next, the last to the finish (total; 0 while running). On a staged map the
     * checkpoints are the stage starts.
     */
    public static long[] stages(List<RunTimer.Split> splits, long total) {
        List<RunTimer.Split> sorted = new ArrayList<>(splits);
        sorted.sort((a, b) -> Long.compare(a.ticks(), b.ticks()));
        long[] out = new long[sorted.size() + (total > 0 ? 1 : 0)];
        long from = 0;
        for (int i = 0; i < sorted.size(); i++) {
            out[i] = sorted.get(i).ticks() - from;
            from = sorted.get(i).ticks();
        }
        if (total > 0) out[sorted.size()] = total - from;
        return out;
    }
}
