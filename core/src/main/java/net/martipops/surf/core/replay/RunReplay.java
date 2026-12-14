package net.martipops.surf.core.replay;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A run recorded in Minecraft, our own replay format (.mcsr, docs/replays.md): one frame per physics step, from a
 * little before leaving the start zone to touching the end, plus who ran it, where, and with which settings.
 * Positions are in the map's Source units (as in the BSP), so a replay survives moving the map
 * (/surf load here) and plays on any placement or scale.
 */
public record RunReplay(Header header, List<Frame> frames, List<Split> splits, Info info, List<Extra> extras) {
    /** "MCSR". */
    public static final int MAGIC = 0x4D435352;
    /** The format without per-step extras (the server's PB recordings). */
    public static final int VERSION = 1;
    /** With Info and one Extra per frame (run history, until 2026-12-14). */
    public static final int VERSION_EXTRAS = 2;
    /** As 2, and Info names the run's track and the steps clipped from its start (run history now). */
    public static final int VERSION_TRACK = 3;
    /** Info.space: the map's Source units, z up, Source angles (v1). */
    public static final int SPACE_MAP = 0;
    /** Info.space: Minecraft world units (pos × blocksPerUnit = blocks), y up, Minecraft yaw and pitch. */
    public static final int SPACE_WORLD = 1;

    /** A run without extras (format 1). */
    public RunReplay(Header header, List<Frame> frames, List<Split> splits) {
        this(header, frames, splits, null, null);
    }

    public RunReplay {
        if ((info == null) != (extras == null)) throw new IllegalArgumentException("info and extras go together");
        if (extras != null && extras.size() != frames.size()) {
            throw new IllegalArgumentException(extras.size() + " extras for " + frames.size() + " frames");
        }
    }

    /**
     * What a history recording adds (format 2): the coordinate space (SPACE_MAP or SPACE_WORLD), blocks per unit, how
     * the attempt ended ("finished", "abandoned", "practice", "free") and the course it was on. Format 3 adds the
     * track its timer was on (Zone.MAIN or a bonus) and the steps a long attempt lost from its start (its splits are
     * that much less than the timer's); a format 2 file has UNKNOWN for both.
     */
    public record Info(int space, double blocksPerUnit, String result, String course, int track, long clipped) {
        /** Not recorded (a format 2 file). */
        public static final int UNKNOWN = -1;

        /** Without a track or clip (as a format 2 file reads). */
        public Info(int space, double blocksPerUnit, String result, String course) {
            this(space, blocksPerUnit, result, course, UNKNOWN, UNKNOWN);
        }

        /** Whether the track and clip are known (format 3). */
        public boolean placed() {
            return track >= 0 && clipped >= 0;
        }
    }

    /**
     * A step's state beyond the frame (format 2): velocity (u/s, the frame's axes), ground and duck (STATE_*), the
     * step's core/Marks and the normals of the planes it touched (x, y, z per plane).
     */
    public record Extra(float vx, float vy, float vz, int state, int marks, float[] contacts) {
        public static final int ON_GROUND = 1, DUCKED = 2;
        public static final int MAX_CONTACTS = 8;

        public double horizontalSpeed(boolean zUp) {
            return zUp ? Math.hypot(vx, vy) : Math.hypot(vx, vz);
        }

        public int contactCount() {
            return contacts.length / 3;
        }
    }
    public static final String EXTENSION = ".mcsr";
    /** The style of a run with no restrictions (styles like sideways come later). */
    public static final String STYLE_NORMAL = "normal";
    /** A sanity cap on frames read (about 15 hours at 66.67 steps/s). */
    public static final int MAX_FRAMES = 4_000_000;
    /**
     * The longest run the server takes a recording of (and the PB recorder records): an hour of steps. A longer run
     * has no recording, so a verified finish of it isn't counted.
     */
    public static final double MAX_RUN_SECONDS = 3600;
    /** Frames of run-up an upload may carry before its start (the PB recorder keeps a second or so). */
    public static final int MAX_RUN_UP_FRAMES = 1000;
    /** Tick rates above this (custom physics) are counted at it for the upload cap, which bounds what any header asks. */
    public static final double MAX_UPLOAD_TICK_RATE = 128;

    /** The most frames an uploaded run at tickRate may have: its hour of steps (at most MAX_UPLOAD_TICK_RATE) and run-up. */
    public static int uploadFrames(double tickRate) {
        double rate = Math.min(MAX_UPLOAD_TICK_RATE, Math.max(0, tickRate));
        return (int) Math.ceil(MAX_RUN_SECONDS * rate) + MAX_RUN_UP_FRAMES;
    }
    private static final int MAX_SPLITS = 4096;

    /**
     * The run. startFrame is the frame of the first step outside the start zone (timer step 1), so the run is frames
     * startFrame .. startFrame + ticks - 1 and its time is ticks / tickRate.
     */
    public record Header(String mapName, String mapSha1, String playerName, UUID player, long timestampMs,
                         String mode, String style, double tickRate, double airAccelerate, long ticks, int startFrame) {
        public double runTime() {
            return ticks / tickRate;
        }
    }

    /** Where the player was after a step (feet, Source units) and how they faced and pressed (Frame.FORWARD etc.). */
    public record Frame(float x, float y, float z, float yaw, float pitch, int buttons) {
        public static final int FORWARD = 1, BACK = 2, LEFT = 4, RIGHT = 8, JUMP = 16, DUCK = 32, ON_GROUND = 64;
    }

    /** A checkpoint reached: its index and the timer steps at that moment. */
    public record Split(int index, long ticks) {}

    public byte[] encode() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(bytes))) {
            out.writeInt(MAGIC);
            // History with its track known is format 3; one read from a format 2 file (track unknown) stays 2.
            out.writeShort(extras == null ? VERSION : info.placed() ? VERSION_TRACK : VERSION_EXTRAS);
            Header h = header;
            out.writeUTF(h.mapName());
            out.writeUTF(h.mapSha1());
            out.writeUTF(h.playerName());
            out.writeLong(h.player().getMostSignificantBits());
            out.writeLong(h.player().getLeastSignificantBits());
            out.writeLong(h.timestampMs());
            out.writeUTF(h.mode());
            out.writeUTF(h.style());
            out.writeDouble(h.tickRate());
            out.writeDouble(h.airAccelerate());
            out.writeLong(h.ticks());
            out.writeInt(h.startFrame());
            out.writeInt(splits.size());
            for (Split s : splits) {
                out.writeInt(s.index());
                out.writeLong(s.ticks());
            }
            out.writeInt(frames.size());
            for (Frame f : frames) {
                out.writeFloat(f.x());
                out.writeFloat(f.y());
                out.writeFloat(f.z());
                out.writeFloat(f.yaw());
                out.writeFloat(f.pitch());
                out.writeByte(f.buttons());
            }
            if (extras != null) {
                out.writeByte(info.space());
                out.writeDouble(info.blocksPerUnit());
                out.writeUTF(info.result());
                out.writeUTF(info.course());
                if (info.placed()) {
                    out.writeInt(info.track());
                    out.writeLong(info.clipped());
                }
                for (Extra e : extras) {
                    out.writeFloat(e.vx());
                    out.writeFloat(e.vy());
                    out.writeFloat(e.vz());
                    out.writeByte(e.state());
                    out.writeInt(e.marks());
                    int n = Math.min(e.contactCount(), Extra.MAX_CONTACTS);
                    out.writeByte(n);
                    for (int i = 0; i < n * 3; i++) out.writeFloat(e.contacts()[i]);
                }
            }
        }
        return bytes.toByteArray();
    }

    /** Reads a replay of either format (a client reading its own files and the server's PBs). */
    public static RunReplay decode(byte[] data) throws IOException {
        return decode(data, true, MAX_FRAMES);
    }

    /** Reads a replay of either format with at most maxFrames frames (checked before any frame is read). */
    public static RunReplay decode(byte[] data, int maxFrames) throws IOException {
        return decode(data, true, Math.min(maxFrames, MAX_FRAMES));
    }

    /**
     * Reads a replay a client uploaded: format 1 only (history's format 2 is client-side and never sent), at a sane
     * tick rate, with at most uploadFrames(its tick rate) frames, and a run no longer than MAX_RUN_SECONDS. All of it is
     * checked before any frame is read, so a small upload can't make the server build a large one.
     */
    public static RunReplay decodeUpload(byte[] data) throws IOException {
        return decode(data, false, -1);
    }

    /** maxFrames: the frame cap, or -1 for an upload's (from the header's tick rate, with its run length checked). */
    private static RunReplay decode(byte[] data, boolean extrasAllowed, int maxFrames) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(new ByteArrayInputStream(data)))) {
            if (in.readInt() != MAGIC) throw new IOException("not an .mcsr replay");
            int version = in.readUnsignedShort();
            boolean history = version == VERSION_EXTRAS || version == VERSION_TRACK;
            if (version != VERSION && !(extrasAllowed && history)) {
                throw new IOException("replay format " + version + ", this reads " + VERSION
                    + (extrasAllowed ? ", " + VERSION_EXTRAS + " and " + VERSION_TRACK : ""));
            }
            Header h = new Header(in.readUTF(), in.readUTF(), in.readUTF(), new UUID(in.readLong(), in.readLong()),
                in.readLong(), in.readUTF(), in.readUTF(), in.readDouble(), in.readDouble(), in.readLong(), in.readInt());
            if (maxFrames < 0) {
                // An upload: its cap comes from its own tick rate, checked first, and its run must fit the hour.
                if (!(h.tickRate() > 0) || h.tickRate() > MAX_TICK_RATE) throw new IOException("bad tick rate " + h.tickRate());
                if (h.ticks() > MAX_RUN_SECONDS * Math.min(MAX_UPLOAD_TICK_RATE, h.tickRate())) {
                    throw new IOException("a run of " + h.ticks() + " steps is longer than the " + (int) (MAX_RUN_SECONDS / 60) + " minutes kept");
                }
                maxFrames = uploadFrames(h.tickRate());
            }
            int ns = in.readInt();
            if (ns < 0 || ns > MAX_SPLITS) throw new IOException("bad split count " + ns);
            List<Split> splits = new ArrayList<>(ns);
            for (int i = 0; i < ns; i++) splits.add(new Split(in.readInt(), in.readLong()));
            int nf = in.readInt();
            if (nf < 0 || nf > maxFrames) throw new IOException("bad frame count " + nf);
            List<Frame> frames = new ArrayList<>(nf);
            for (int i = 0; i < nf; i++) {
                frames.add(new Frame(in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat(), in.readUnsignedByte()));
            }
            Info info = null;
            List<Extra> extras = null;
            if (history) {
                int space = in.readUnsignedByte();
                double bpu = in.readDouble();
                String result = in.readUTF(), course = in.readUTF();
                if (version == VERSION_TRACK) {
                    int track = in.readInt();
                    long clipped = in.readLong();
                    if (track < 0 || track > net.martipops.surf.core.Zone.MAX_TRACK) throw new IOException("bad track " + track);
                    if (clipped < 0) throw new IOException("bad clip " + clipped);
                    info = new Info(space, bpu, result, course, track, clipped);
                } else {
                    info = new Info(space, bpu, result, course);
                }
                extras = new ArrayList<>(nf);
                for (int i = 0; i < nf; i++) {
                    float vx = in.readFloat(), vy = in.readFloat(), vz = in.readFloat();
                    int state = in.readUnsignedByte(), marks = in.readInt(), n = in.readUnsignedByte();
                    if (n > Extra.MAX_CONTACTS) throw new IOException("bad contact count " + n);
                    float[] c = new float[n * 3];
                    for (int k = 0; k < c.length; k++) c[k] = in.readFloat();
                    extras.add(new Extra(vx, vy, vz, state, marks, c));
                }
            }
            // Read to the end: that checks the gzip trailer (a cut file fails here), and nothing may follow the records.
            if (in.read() != -1) throw new IOException("data after the replay's records");
            RunReplay r = new RunReplay(h, frames, splits, info, extras);
            String bad = r.problem();
            if (bad != null) throw new IOException(bad);
            return r;
        }
    }

    /**
     * Why this replay doesn't hold together, or null: its run must lie within its frames, at a sane tick rate, and
     * every number (positions, angles, velocities, normals, scale) must be finite.
     */
    public String problem() {
        Header h = header;
        if (!(h.tickRate() > 0) || h.tickRate() > MAX_TICK_RATE) return "bad tick rate " + h.tickRate();
        if (!Double.isFinite(h.airAccelerate())) return "bad air accelerate " + h.airAccelerate();
        if (h.ticks() <= 0) return "no run (" + h.ticks() + " steps)";
        // Subtraction, not startFrame + ticks: a huge ticks can't overflow past the check.
        if (h.startFrame() < 0 || h.startFrame() > frames.size() || h.ticks() > frames.size() - h.startFrame()) {
            return "run of " + h.ticks() + " steps from frame " + h.startFrame() + " doesn't fit in " + frames.size() + " frames";
        }
        for (int i = 0; i < frames.size(); i++) {
            Frame f = frames.get(i);
            if (!finite(f.x(), f.y(), f.z(), f.yaw(), f.pitch())) return "frame " + i + " isn't finite";
        }
        if (info != null && !(Double.isFinite(info.blocksPerUnit()) && info.blocksPerUnit() > 0)) {
            return "bad scale " + info.blocksPerUnit();
        }
        for (int i = 0; extras != null && i < extras.size(); i++) {
            Extra e = extras.get(i);
            if (!finite(e.vx(), e.vy(), e.vz()) || !finite(e.contacts())) return "frame " + i + "'s velocity or normals aren't finite";
        }
        return null;
    }

    private static boolean finite(float... vs) {
        for (float v : vs) if (!Float.isFinite(v)) return false;
        return true;
    }

    private static final double MAX_TICK_RATE = 1000;

    /** The frame where the run ends (the step that touched the end zone). */
    public int endFrame() {
        return (int) (header.startFrame() + header.ticks() - 1);
    }
}
