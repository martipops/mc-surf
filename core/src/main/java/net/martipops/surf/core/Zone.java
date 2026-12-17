package net.martipops.surf.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A volume in world blocks. TELEPORT (a map's trigger_teleport): a player whose box touches it is moved to the
 * destination, stopped, and turned to the yaw. START / END / CHECKPOINT (index = stage or checkpoint number): the
 * run timer's zones; their destination is where a reset to that zone puts you. See docs/physics.md section 17.
 */
public record Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                   double destX, double destY, double destZ, float yaw, Kind kind, int index, List<double[]> shapes,
                   Filter filter, int track, String saved) {
    /** The main track; bonus N is track N. Teleports carry MAIN. */
    public static final int MAIN = 0;
    /** Sanity limit on a track number. */
    public static final int MAX_TRACK = 99;
    /**
     * PUSH: a trigger_push. Its destination fields hold the push velocity instead, in units per second (Minecraft
     * axes, y up); see Pushes.
     */
    public enum Kind { TELEPORT, START, END, CHECKPOINT, PUSH }

    /** Who a zone acts on: everyone, or (a map trigger's filter_momentum_surface_collision) only a player standing on ground. */
    public enum Filter { ANY, STANDING }

    /** Format 1 had teleports only, no kind or index; format 2 no shapes or filter; format 3 no track; format 4 no saved. */
    private static final int FORMAT = 5;
    /** saved for a zone that isn't a saved map's. */
    public static final String NOT_SAVED = "";
    /** Sanity limit on saved's length (a course: a map name, ~r and 12 hex digits). */
    private static final int MAX_SAVED = 128;
    /** Sanity limits on decoded shapes: shapes per zone, planes per shape. */
    private static final int MAX_SHAPES = 1 << 12, MAX_PLANES = 1 << 10;

    /**
     * shapes: the zone's real volume, if it isn't its box: convex pieces in blocks, each planes {nx, ny, nz, d, ...}
     * with n·p <= d inside (a map trigger's brushes, bevels included, so a box test against them is exact). The box
     * is their bounds. Empty: the box is the zone.
     */
    /*
     * saved: the course of the saved map (format 2) this zone came from (name~r<revision>), or NOT_SAVED. It's in the
     * zone itself, on disk and on the wire, so a zone restored without its map's other records (a stop part way
     * through saving the world) still says it's a saved map's: its track is practice, never a built course's board.
     */
    public Zone {
        shapes = List.copyOf(shapes);
        if (track < MAIN || track > MAX_TRACK) throw new IllegalArgumentException("bad track " + track);
        if (saved == null || saved.length() > MAX_SAVED) throw new IllegalArgumentException("bad saved course");
    }

    public Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                double destX, double destY, double destZ, float yaw, Kind kind, int index, List<double[]> shapes, Filter filter, int track) {
        this(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, filter, track, NOT_SAVED);
    }

    public Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                double destX, double destY, double destZ, float yaw, Kind kind, int index, List<double[]> shapes, Filter filter) {
        this(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, filter, MAIN);
    }

    /** This zone on another track. */
    public Zone withTrack(int t) {
        return new Zone(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, filter, t, saved);
    }

    /** This zone as a saved map's (its course), or as no saved map's (NOT_SAVED). */
    public Zone withSaved(String course) {
        return new Zone(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, filter, track, course);
    }

    public boolean isSaved() {
        return !saved.isEmpty();
    }

    /**
     * Added to a saved map's course on the zones of a track an operator changed here (/surf zone): still the map's
     * zones (its group; never saved into a draft), but no longer its course. The track is a local edit: its runs go on
     * this world's own board, keyed by everything here (CourseRoute: BUILT), never the map's, and aren't isolated.
     */
    public static final String LOCAL_EDIT = "~local";

    /** Whether this is a saved map's zone on a track changed here (LOCAL_EDIT). */
    public boolean isLocalEdit() {
        return saved.endsWith(LOCAL_EDIT);
    }

    /** A saved map's zone as a local edit's (unchanged if it is one already, or isn't a saved map's). */
    public Zone asLocalEdit() {
        return !isSaved() || isLocalEdit() ? this : withSaved(saved + LOCAL_EDIT);
    }

    /** This zone in another group. */
    public Zone withGroup(int g) {
        return new Zone(g, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, filter, track, saved);
    }

    /** "Bonus N" for a bonus track, "" for the main one. */
    public static String trackName(int track) {
        return track == MAIN ? "" : "Bonus " + track;
    }

    public Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                double destX, double destY, double destZ, float yaw, Kind kind, int index, List<double[]> shapes) {
        this(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, shapes, Filter.ANY);
    }

    public Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                double destX, double destY, double destZ, float yaw, Kind kind, int index) {
        this(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, kind, index, List.of());
    }

    /** The zone acts on a player in this state (its filter passes). */
    public boolean acts(boolean onGround) {
        return filter != Filter.STANDING || onGround;
    }

    public Zone(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                double destX, double destY, double destZ, float yaw) {
        this(group, minX, minY, minZ, maxX, maxY, maxZ, destX, destY, destZ, yaw, Kind.TELEPORT, 0);
    }

    /** This zone turned by quarter turns about a vertical axis through about (Brush.turn): box, shapes, destination, yaw. */
    public Zone turned(int quarters, V3 about) {
        int q = Math.floorMod(quarters, Brush.QUARTERS);
        if (q == 0) return this;
        V3 a = Brush.turn(new V3(minX, minY, minZ), q, about), b = Brush.turn(new V3(maxX, maxY, maxZ), q, about);
        // A push's velocity is a direction: turned, not moved about the pivot.
        V3 to = kind == Kind.PUSH ? Brush.turnDir(new V3(destX, destY, destZ), q) : Brush.turn(new V3(destX, destY, destZ), q, about);
        List<double[]> turnedShapes = new ArrayList<>(shapes.size());
        for (double[] s : shapes) {
            double[] t = new double[s.length];
            for (int i = 0; i + 3 < s.length; i += 4) {
                V3 n = new V3(s[i], s[i + 1], s[i + 2]), m = Brush.turnDir(n, q);
                t[i] = m.x; t[i + 1] = m.y; t[i + 2] = m.z;
                t[i + 3] = s[i + 3] - n.dot(about) + m.dot(about);
            }
            turnedShapes.add(t);
        }
        return new Zone(group, Math.min(a.x, b.x), minY, Math.min(a.z, b.z), Math.max(a.x, b.x), maxY, Math.max(a.z, b.z),
            to.x, to.y, to.z, yaw + q * QUARTER_TURN_DEGREES, kind, index, turnedShapes, filter, track, saved);
    }

    private static final float QUARTER_TURN_DEGREES = 90;

    public boolean timer() {
        return kind == Kind.START || kind == Kind.END || kind == Kind.CHECKPOINT;
    }

    /**
     * A teleport's index: TO_DEST (a map's trigger_teleport, a reset to a start) sends you to its destination;
     * TO_CHECKPOINT (a builder reset) to the last checkpoint of your run, or its destination if you have none.
     */
    public static final int TO_DEST = 0, TO_CHECKPOINT = 1;

    /** Whether this is a teleport that sends you to your run's last checkpoint first. */
    public boolean toCheckpoint() {
        return kind == Kind.TELEPORT && index == TO_CHECKPOINT;
    }

    /** A push zone with this velocity (units/s, Minecraft axes) over the box. */
    public static Zone push(int group, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, V3 velocity,
                            List<double[]> shapes, Filter filter) {
        return new Zone(group, minX, minY, minZ, maxX, maxY, maxZ, velocity.x, velocity.y, velocity.z, 0, Kind.PUSH, 0, shapes, filter);
    }

    /** A push zone's velocity, units/s. */
    public V3 pushVelocity() {
        return new V3(destX, destY, destZ);
    }

    /** The most zones a saved list holds (decode refuses more): a dimension's placements stay under it (PlacementBudget). */
    public static final int MAX_ZONES = 1 << 16;

    /** The box (blocks) overlaps this zone: its bounds, and then one of its shapes if it has any. */
    public boolean touches(double x0, double y0, double z0, double x1, double y1, double z1) {
        if (!(x1 > minX && x0 < maxX && y1 > minY && y0 < maxY && z1 > minZ && z0 < maxZ)) return false;
        if (shapes.isEmpty()) return true;
        for (double[] s : shapes) if (boxInside(s, x0, y0, z0, x1, y1, z1)) return true;
        return false;
    }

    /** The box overlaps the convex shape: for every plane, the box's lowest point along n is inside it. */
    private static boolean boxInside(double[] s, double x0, double y0, double z0, double x1, double y1, double z1) {
        for (int i = 0; i + 3 < s.length; i += 4) {
            double nx = s[i], ny = s[i + 1], nz = s[i + 2], d = s[i + 3];
            double low = nx * (nx >= 0 ? x0 : x1) + ny * (ny >= 0 ? y0 : y1) + nz * (nz >= 0 ? z0 : z1);
            if (low >= d) return false;
        }
        return true;
    }

    public static byte[] encode(List<Zone> zones) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(FORMAT);
            out.writeInt(zones.size());
            for (Zone z : zones) {
                out.writeInt(z.group);
                for (double v : new double[] {z.minX, z.minY, z.minZ, z.maxX, z.maxY, z.maxZ, z.destX, z.destY, z.destZ}) out.writeDouble(v);
                out.writeFloat(z.yaw);
                out.writeByte(z.kind.ordinal());
                out.writeInt(z.index);
                out.writeInt(z.shapes.size());
                for (double[] s : z.shapes) {
                    out.writeInt(s.length / 4);
                    for (double v : s) out.writeDouble(v);
                }
                out.writeByte(z.filter.ordinal());
                out.writeByte(z.track);
                out.writeUTF(z.saved);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /**
     * The zones in pieces of at most maxBytes encoded (each a whole encode, in order; at least one, empty for none),
     * for packets: halved until each fits. Throws if one zone alone doesn't (see fits).
     */
    public static List<byte[]> encodeChunks(List<Zone> zones, int maxBytes) {
        List<byte[]> out = new ArrayList<>();
        encodeInto(zones, maxBytes, out);
        return out;
    }

    private static void encodeInto(List<Zone> zones, int maxBytes, List<byte[]> out) {
        byte[] all = encode(zones);
        if (all.length <= maxBytes) {
            out.add(all);
            return;
        }
        if (zones.size() <= 1) throw new IllegalArgumentException("a zone of " + all.length + " bytes, more than a packet's " + maxBytes);
        int half = zones.size() / 2;
        encodeInto(zones.subList(0, half), maxBytes, out);
        encodeInto(zones.subList(half, zones.size()), maxBytes, out);
    }

    /** Whether this zone alone encodes within maxBytes (it can go in a packet: encodeChunks). */
    public boolean fits(int maxBytes) {
        return encode(List.of(this)).length <= maxBytes;
    }

    /** Whether encoded zones are from a build that tags saved maps' zones (format 5 on): older ones never had any. */
    public static boolean tagsSaved(byte[] data) {
        return data.length >= Integer.BYTES && java.nio.ByteBuffer.wrap(data).getInt() >= FORMAT_SAVED_TAG;
    }

    private static final int FORMAT_SAVED_TAG = 5;

    public static List<Zone> decode(byte[] data) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int format = in.readInt();
            if (format < 1 || format > FORMAT) throw new IOException("unknown zone format " + format);
            int n = in.readInt();
            if (n < 0 || n > MAX_ZONES) throw new IOException("bad zone count " + n);
            List<Zone> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int g = in.readInt();
                double[] v = new double[9];
                for (int k = 0; k < 9; k++) v[k] = in.readDouble();
                float yaw = in.readFloat();
                Kind kind = Kind.TELEPORT;
                int index = 0;
                if (format >= 2) {
                    int k = in.readByte();
                    if (k < 0 || k >= Kind.values().length) throw new IOException("bad zone kind " + k);
                    kind = Kind.values()[k];
                    index = in.readInt();
                }
                List<double[]> shapes = new ArrayList<>();
                if (format >= 3) {
                    int ns = in.readInt();
                    if (ns < 0 || ns > MAX_SHAPES) throw new IOException("bad shape count " + ns);
                    for (int s = 0; s < ns; s++) {
                        int np = in.readInt();
                        if (np < 0 || np > MAX_PLANES) throw new IOException("bad plane count " + np);
                        double[] planes = new double[np * 4];
                        for (int k = 0; k < planes.length; k++) planes[k] = in.readDouble();
                        shapes.add(planes);
                    }
                }
                Filter filter = Filter.ANY;
                if (format >= 3) {
                    int f = in.readByte();
                    if (f < 0 || f >= Filter.values().length) throw new IOException("bad zone filter " + f);
                    filter = Filter.values()[f];
                }
                int track = MAIN;
                if (format >= 4) {
                    track = in.readByte();
                    if (track < MAIN || track > MAX_TRACK) throw new IOException("bad zone track " + track);
                }
                String saved = NOT_SAVED;
                if (format >= 5) {
                    saved = in.readUTF();
                    if (saved.length() > MAX_SAVED) throw new IOException("bad saved course");
                }
                out.add(new Zone(g, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], yaw, kind, index, shapes, filter, track, saved));
            }
            return out;
        }
    }
}
