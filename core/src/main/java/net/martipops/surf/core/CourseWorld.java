package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * What a run collides with and which zones it fires (plan I1). Open: everything in the dimension, the brushes and
 * the game's blocks and every zone, as surfing always was. Isolated, on a saved map's track: only that placement's
 * brushes (its group) and its zones, and no blocks: a landing built beside the map, a foreign trigger, or an unloaded
 * chunk reading as air can't change the run. The client's physics and the server's verification both go through
 * here, so they see the same course.
 */
public final class CourseWorld {
    /** group for an open world: nothing isolated. */
    public static final int OPEN = Integer.MIN_VALUE;

    public final BrushSet brushes;
    public final Tracer.BlockBoxes blocks;
    public final List<Zone> zones;
    /** The placement's group, or OPEN. */
    public final int group;
    /** Isolated: the play volume (VOLUME_GROWTH past its brushes and zones), {x0, y0, z0, x1, y1, z1} blocks; else null. */
    private final double[] volume;

    private CourseWorld(BrushSet brushes, Tracer.BlockBoxes blocks, List<Zone> zones, int group, double[] volume) {
        this.brushes = brushes;
        this.blocks = blocks;
        this.zones = zones;
        this.group = group;
        this.volume = volume;
    }

    public static CourseWorld open(BrushSet brushes, Tracer.BlockBoxes blocks, List<Zone> zones) {
        return new CourseWorld(brushes, blocks, zones, OPEN, null);
    }

    /** Only group's brushes (of all) and zones, no blocks. */
    public static CourseWorld isolated(Iterable<Brush> all, List<Zone> zones, int group) {
        BrushSet own = new BrushSet();
        List<Brush> mine = new ArrayList<>();
        for (Brush b : all) {
            if (b.group != group) continue;
            own.add(b);
            mine.add(b);
        }
        List<Zone> ownZones = ownZones(zones, group);
        return new CourseWorld(own, Tracer.NO_BLOCKS, ownZones, group, volume(mine, ownZones));
    }

    public boolean isIsolated() {
        return group != OPEN;
    }

    public Tracer tracer(double scale) {
        return new Tracer(brushes, blocks, scale);
    }

    /**
     * The group a run on this track is isolated to: the saved map's (Zone.saved) whose zones time it, or OPEN. A
     * built or imported course's track, or a saved map's that someone else's zones time, stays open.
     */
    public static int isolatedGroup(List<Zone> zones, int track) {
        // A local edit's track (Zone.LOCAL_EDIT) counts the world around it: open.
        for (Zone z : Tracks.timed(zones, track)) if (z.isSaved()) return z.isLocalEdit() ? OPEN : z.group();
        return OPEN;
    }

    /**
     * The zones a timed run here sees (in its track's start or running): open, all of them; isolated, the placement's
     * own, and of the rest (anyone else's, or an operator's local edit kept in its group) only those wholly outside
     * its play volume. So a start of someone else's crossing the course can't switch the run to another track, but a
     * player who walks off the map can still start another course out there. The timers on both sides (the client's
     * and RunCheck's) go through here; an untimed player sees every zone, so any start is found.
     */
    public List<Zone> timedZones(List<Zone> all) {
        if (!isIsolated()) return all;
        // Compared by content: the server changes its list in place (an immutable list is its own copy, so it's quick).
        if (!all.equals(timedFrom)) {
            List<Zone> out = new ArrayList<>(zones);
            for (Zone z : all) if ((z.group() != group || z.isLocalEdit()) && !inVolume(z)) out.add(z);
            timed = List.copyOf(out);
            timedFrom = List.copyOf(all);
        }
        return timed;
    }

    private List<Zone> timedFrom, timed;

    /** The play volume, {x0, y0, z0, x1, y1, z1} blocks (a copy), or null (open, or an empty placement). */
    public double[] volume() {
        return volume == null ? null : volume.clone();
    }

    /** Whether a box (blocks) reaches into the play volume. */
    public boolean inVolume(double x0, double y0, double z0, double x1, double y1, double z1) {
        return volume != null && x1 > volume[0] && x0 < volume[3] && y1 > volume[1] && y0 < volume[4] && z1 > volume[2] && z0 < volume[5];
    }

    /**
     * What else reaches into the play volume (Eligibility, without the world's blocks, which the server counts):
     * brushes of other groups (of all), and zones that aren't the placement's own (of zones). Open: none.
     */
    public Eligibility foreign(Iterable<Brush> all, List<Zone> zones, int blocks) {
        if (!isIsolated()) return Eligibility.NONE;
        int brushes = 0, others = 0;
        for (Brush b : all) if (b.group != group && inVolume(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) brushes++;
        for (Zone z : zones) if ((z.group() != group || z.isLocalEdit()) && inVolume(z)) others++;
        return new Eligibility(blocks, brushes, others);
    }

    /** Whether the zone reaches into the play volume (an empty placement has none). */
    private boolean inVolume(Zone z) {
        return inVolume(z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ());
    }

    /** How far the play volume reaches past the placement's brushes and zones, blocks: 4 hulls (plan I1). */
    public static final double VOLUME_GROWTH = 4 * 2 * RunCheck.HULL_HALF;

    /** The bounds of the brushes and zones, grown by VOLUME_GROWTH: {x0, y0, z0, x1, y1, z1}, blocks; null if none. */
    private static double[] volume(Iterable<Brush> brushes, List<Zone> zones) {
        double[] v = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        boolean any = false;
        for (Brush b : brushes) {
            grow(v, b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
            any = true;
        }
        for (Zone z : zones) {
            grow(v, z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ());
            any = true;
        }
        if (!any) return null;
        for (int i = 0; i < 3; i++) {
            v[i] -= VOLUME_GROWTH;
            v[i + 3] += VOLUME_GROWTH;
        }
        return v;
    }

    private static void grow(double[] v, double x0, double y0, double z0, double x1, double y1, double z1) {
        v[0] = Math.min(v[0], x0);
        v[1] = Math.min(v[1], y0);
        v[2] = Math.min(v[2], z0);
        v[3] = Math.max(v[3], x1);
        v[4] = Math.max(v[4], y1);
        v[5] = Math.max(v[5], z1);
    }

    private static List<Zone> ownZones(List<Zone> zones, int group) {
        List<Zone> out = new ArrayList<>();
        for (Zone z : zones) if (z.group() == group && !z.isLocalEdit()) out.add(z);
        return List.copyOf(out);
    }

    /**
     * One isolated world kept between ticks (the client's, built from its whole brush set): made again only when the
     * group, the brush set's version or the zones change. Not shared between threads (BrushSet queries aren't).
     */
    public static final class Cache {
        private CourseWorld world;
        private BrushSet from;
        private int version;
        private List<Zone> zonesFrom;

        public CourseWorld isolated(BrushSet all, List<Zone> zones, int group) {
            // The zones compared by content: the server changes its list in place.
            if (world == null || world.group != group || from != all || version != all.version() || !zones.equals(zonesFrom)) {
                world = CourseWorld.isolated(all.all(), zones, group);
                from = all;
                version = all.version();
                zonesFrom = List.copyOf(zones);
            }
            return world;
        }

        /** The zones a timed run on track sees (timedZones), its isolated world kept here; all of them on an open track. */
        public List<Zone> timedZones(BrushSet all, List<Zone> zones, int track) {
            int g = isolatedGroup(zones, track);
            return g == OPEN ? zones : isolated(all, zones, g).timedZones(zones);
        }
    }
}
