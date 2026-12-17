package net.martipops.surf.net;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.SurfMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The mod's packets. Both sides need the mod: a server without it never gets a mode switch. */
public final class SurfNet {
    private SurfNet() {}

    /** A style id's length at most (they're short: "hsw"). */
    static final int STYLE_CHARS = 16;
    static final int PHYSICS_CHARS = net.martipops.surf.core.Physics.MAX_TAG_CHARS;
    /** Checkpoint splits per finish at most, as {index, ticks} pairs. */
    static final int MAX_SPLIT_LONGS = 2 * 256;
    /** A course name's length at most (map file names). */
    static final int BOARD_NAME_CHARS = 256;
    /** A board slice's text at most: ~11 entries with up to 256 splits each fit well inside. */
    static final int BOARD_CHARS = 128 * 1024;
    /** The rules text at most (a dozen short key=value lines). */
    static final int RULES_CHARS = 4096;
    /** A box in a placement preview: min x y z, max x y z. */
    public static final int BOX_FLOATS = 6;
    /** Boxes in a placement preview at most: the bounds, the spawn and up to 510 brushes. */
    public static final int MAX_PREVIEW_BOXES = 512;
    static final int MAX_PREVIEW_FLOATS = MAX_PREVIEW_BOXES * BOX_FLOATS;

    static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> typeOf(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(SurfMod.ID, path));
    }

    /**
     * Both ways: the movement mode, and (client to server) the run style's id ("" from the server: unchanged) and
     * the physics tag (Physics.tag) the player runs with ("" from the server).
     */
    public record Mode(int mode, String style, String physics) implements CustomPacketPayload {
        public static final Type<Mode> TYPE = typeOf("mode");
        public static final StreamCodec<FriendlyByteBuf, Mode> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeVarInt(p.mode); buf.writeUtf(p.style, STYLE_CHARS); buf.writeUtf(p.physics, PHYSICS_CHARS); },
            buf -> new Mode(buf.readVarInt(), buf.readUtf(STYLE_CHARS), buf.readUtf(PHYSICS_CHARS)));
        @Override public Type<Mode> type() { return TYPE; }
    }

    /** Server to client: brushes to add (reset first clears the dimension's set). */
    public record Brushes(boolean reset, byte[] data) implements CustomPacketPayload {
        public static final Type<Brushes> TYPE = typeOf("brushes");
        public static final StreamCodec<FriendlyByteBuf, Brushes> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeBoolean(p.reset); buf.writeByteArray(p.data); },
            buf -> new Brushes(buf.readBoolean(), buf.readByteArray(SurfMod.MAX_PACKET_BYTES)));
        @Override public Type<Brushes> type() { return TYPE; }
    }

    /**
     * Server to client: map decor (core Decor, encoded) to add; reset first clears the dimension's decor. The whole
     * dimension's decor is sent whenever it changes, in pieces.
     */
    public record DecorMesh(boolean reset, byte[] data) implements CustomPacketPayload {
        public static final Type<DecorMesh> TYPE = typeOf("decor");
        public static final StreamCodec<FriendlyByteBuf, DecorMesh> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeBoolean(p.reset); buf.writeByteArray(p.data); },
            buf -> new DecorMesh(buf.readBoolean(), buf.readByteArray(SurfMod.MAX_PACKET_BYTES)));
        @Override public Type<DecorMesh> type() { return TYPE; }
    }

    /** Server to client: brushes removed. */
    /** The dimension's teleport zones, the whole list (Zone.encode). */
    /**
     * Server to client: the dimension's zones, in pieces (Zone.encodeChunks): first starts the list afresh, last
     * ends it, and only then does the client take the whole list (a big list fits no one packet).
     */
    public record Zones(boolean first, boolean last, byte[] data) implements CustomPacketPayload {
        public static final Type<Zones> TYPE = typeOf("zones");
        public static final StreamCodec<FriendlyByteBuf, Zones> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeBoolean(p.first);
                buf.writeBoolean(p.last);
                buf.writeByteArray(p.data);
            }, buf -> new Zones(buf.readBoolean(), buf.readBoolean(), buf.readByteArray(SurfMod.MAX_PACKET_BYTES)));
        @Override public Type<Zones> type() { return TYPE; }
    }

    /**
     * Server to client: the course's board in the player's style (top entries and the player's own, as
     * Leaderboard.encode text), with the player's real rank and the board's size; course "" when there's none here.
     * physics: "" for the main board (the server's standard physics), else the tag of the player's own physics.
     */
    /** ranked: false on a practice course (a saved map in this version), whose runs go on no board. */
    public record Board(String course, String style, String physics, int rank, int of, String entries, boolean ranked) implements CustomPacketPayload {
        public static final Type<Board> TYPE = typeOf("board");
        public static final StreamCodec<FriendlyByteBuf, Board> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeUtf(p.course, BOARD_NAME_CHARS);
                buf.writeUtf(p.style, STYLE_CHARS);
                buf.writeUtf(p.physics, PHYSICS_CHARS);
                buf.writeVarInt(p.rank);
                buf.writeVarInt(p.of);
                buf.writeUtf(p.entries, BOARD_CHARS);
                buf.writeBoolean(p.ranked);
            },
            buf -> new Board(buf.readUtf(BOARD_NAME_CHARS), buf.readUtf(STYLE_CHARS), buf.readUtf(PHYSICS_CHARS), buf.readVarInt(),
                buf.readVarInt(), buf.readUtf(BOARD_CHARS), buf.readBoolean()));
        @Override public Type<Board> type() { return TYPE; }
    }

    /**
     * Server to client: a datapack or command acts on the player's run. STOP: the timer and recording stop (no time).
     * RESET_DONE: the server has carried out the player's R (Reset) whose id is value: they're where it put them,
     * standing still, so practice ends if that's the reset the client still waits for (sent after the teleport, which
     * arrives first). value is 0 for other actions.
     */
    public record RunControl(int action, int value) implements CustomPacketPayload {
        public static final int STOP = 0, RESET_DONE = 1;
        public static final Type<RunControl> TYPE = typeOf("run_control");
        public static final StreamCodec<FriendlyByteBuf, RunControl> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeVarInt(p.action);
                buf.writeVarInt(p.value);
            },
            buf -> new RunControl(buf.readVarInt(), buf.readVarInt()));

        public RunControl(int action) {
            this(action, 0);
        }

        @Override public Type<RunControl> type() { return TYPE; }
    }

    /** Server to client: the server's rules (core/Rules.encode text: only what the server sets), on join and reload. */
    public record Rules(String text) implements CustomPacketPayload {
        public static final Type<Rules> TYPE = typeOf("rules");
        public static final StreamCodec<FriendlyByteBuf, Rules> CODEC = CustomPacketPayload.codec(
            (p, buf) -> buf.writeUtf(p.text, RULES_CHARS), buf -> new Rules(buf.readUtf(RULES_CHARS)));
        @Override public Type<Rules> type() { return TYPE; }
    }

    /**
     * Server to client: a map placement being previewed (map "" ends it). boxes are min/max corners, 6 floats each,
     * relative to the anchor (the map's spawn point): the map's bounds first, then the spawn, then its largest brushes.
     * clear: the map is above the terrain under it.
     */
    public record Preview(String map, double x, double y, double z, float[] boxes, boolean clear) implements CustomPacketPayload {
        public static final Type<Preview> TYPE = typeOf("preview");
        public static final StreamCodec<FriendlyByteBuf, Preview> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeUtf(p.map, BOARD_NAME_CHARS);
                buf.writeDouble(p.x);
                buf.writeDouble(p.y);
                buf.writeDouble(p.z);
                buf.writeVarInt(p.boxes.length);
                for (float f : p.boxes) buf.writeFloat(f);
                buf.writeBoolean(p.clear);
            },
            buf -> {
                String map = buf.readUtf(BOARD_NAME_CHARS);
                double x = buf.readDouble(), y = buf.readDouble(), z = buf.readDouble();
                int n = buf.readVarInt();
                if (n < 0 || n > MAX_PREVIEW_FLOATS || n % BOX_FLOATS != 0) throw new IllegalArgumentException("bad preview");
                float[] boxes = new float[n];
                for (int i = 0; i < n; i++) boxes[i] = buf.readFloat();
                return new Preview(map, x, y, z, boxes, buf.readBoolean());
            });
        @Override public Type<Preview> type() { return TYPE; }
    }

    public record Remove(long[] ids) implements CustomPacketPayload {
        public static final Type<Remove> TYPE = typeOf("remove");
        public static final StreamCodec<FriendlyByteBuf, Remove> CODEC =
            CustomPacketPayload.codec((p, buf) -> buf.writeLongArray(p.ids), buf -> new Remove(buf.readLongArray()));
        @Override public Type<Remove> type() { return TYPE; }
    }

    /** Server to client: the player's building selection, packed block positions (Long.MIN_VALUE = unset). */
    /** The building selection: corners (Long.MIN_VALUE if unset), spline ridge points, the spline's width and height. */
    public record Selection(long pos1, long pos2, long[] points, double width, double height) implements CustomPacketPayload {
        public static final Type<Selection> TYPE = typeOf("selection");
        public static final StreamCodec<FriendlyByteBuf, Selection> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeLong(p.pos1); buf.writeLong(p.pos2); buf.writeLongArray(p.points); buf.writeDouble(p.width); buf.writeDouble(p.height); },
            buf -> new Selection(buf.readLong(), buf.readLong(), buf.readLongArray(), buf.readDouble(), buf.readDouble()));
        @Override public Type<Selection> type() { return TYPE; }
    }

    /**
     * Client to server: R. track: the track whose start the player last stood in (main or bonus N); its start puts
     * them back, else the surf spawn. id: the client's number for this R, sent back in RunControl RESET_DONE (0: none).
     */
    public record Reset(int track, int id) implements CustomPacketPayload {
        public static final Type<Reset> TYPE = typeOf("reset");
        public static final StreamCodec<FriendlyByteBuf, Reset> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeVarInt(p.track);
                buf.writeVarInt(p.id);
            },
            buf -> new Reset(buf.readVarInt(), buf.readVarInt()));

        public Reset(int track) {
            this(track, 0);
        }

        @Override public Type<Reset> type() { return TYPE; }
    }

    /**
     * Client to server: a finished run (physics steps from leaving the start to touching the end, at this tick rate),
     * its style, the physics tag it was set with, and its checkpoint splits ({index, ticks} pairs, flattened).
     */
    /** track: main (0) or bonus N (Zone.MAIN, protocol 9). */
    public record Finish(long ticks, double tickRate, String style, String physics, long[] splits, int track) implements CustomPacketPayload {
        public static final Type<Finish> TYPE = typeOf("finish");
        public static final StreamCodec<FriendlyByteBuf, Finish> CODEC = CustomPacketPayload.codec(
            (p, buf) -> {
                buf.writeVarLong(p.ticks);
                buf.writeDouble(p.tickRate);
                buf.writeUtf(p.style, STYLE_CHARS);
                buf.writeUtf(p.physics, PHYSICS_CHARS);
                buf.writeLongArray(p.splits);
                buf.writeVarInt(p.track);
            },
            buf -> {
                Finish f = new Finish(buf.readVarLong(), buf.readDouble(), buf.readUtf(STYLE_CHARS), buf.readUtf(PHYSICS_CHARS),
                    buf.readLongArray(), buf.readVarInt());
                if (f.splits.length > MAX_SPLIT_LONGS || f.splits.length % 2 != 0) throw new IllegalArgumentException("bad splits");
                if (f.track < net.martipops.surf.core.Zone.MAIN || f.track > net.martipops.surf.core.Zone.MAX_TRACK) {
                    throw new IllegalArgumentException("bad track");
                }
                return f;
            });
        @Override public Type<Finish> type() { return TYPE; }
    }

    /**
     * Client to server, after a Finish: the run's recording (an encoded RunReplay, positions in Minecraft blocks, the
     * server fills in who and where), in parts, since a serverbound payload is capped at 32 KiB.
     */
    public record RunUpload(int part, int parts, byte[] data) implements CustomPacketPayload {
        /** Bytes per part, under the serverbound payload cap with room for the header. */
        public static final int PART_BYTES = 30_000;
        /** At most this many parts (about 15 MB, many hours of run). */
        public static final int MAX_PARTS = 512;
        public static final Type<RunUpload> TYPE = typeOf("run_upload");
        public static final StreamCodec<FriendlyByteBuf, RunUpload> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeVarInt(p.part); buf.writeVarInt(p.parts); buf.writeByteArray(p.data); },
            buf -> new RunUpload(buf.readVarInt(), buf.readVarInt(), buf.readByteArray(PART_BYTES)));
        @Override public Type<RunUpload> type() { return TYPE; }
    }

    /** Text sizes in the node panel packets. */
    private static final int TEXTURE_CHARS = 128, NOTE_CHARS = 256;

    /** Client to server: open the node panel on the point the crosshair is on (its id), else (NodeInfo.NO_NODE) the nearest. */
    public record NodeQuery(long id) implements CustomPacketPayload {
        public static final Type<NodeQuery> TYPE = typeOf("node_query");
        public static final StreamCodec<FriendlyByteBuf, NodeQuery> CODEC = CustomPacketPayload.codec(
            (p, buf) -> buf.writeLong(p.id), buf -> new NodeQuery(buf.readLong()));
        @Override public Type<NodeQuery> type() { return TYPE; }
    }

    /** Longest ramp shape id (NodeShapes), and how many of the server's shapes the panel is told. */
    public static final int SHAPE_CHARS = net.martipops.surf.core.gen.NodeShapes.MAX_ID, MAX_SHAPES = 64;

    /** The segments out of a node the settings screen lists. */
    public static final int MAX_PANEL_SEGMENTS = 16;

    /**
     * One segment out of a node, for the settings screen: to the node with id "to"; own: it has its own curve (else
     * it follows the node's kind, curvature and segments, given here as they apply); curve is a Node.Kind ordinal.
     */
    public record SegmentInfo(long to, boolean own, int curve, double bend, int pieces) {
        static void write(FriendlyByteBuf buf, SegmentInfo s) {
            buf.writeLong(s.to);
            buf.writeBoolean(s.own);
            buf.writeVarInt(s.curve);
            buf.writeDouble(s.bend);
            buf.writeVarInt(s.pieces);
        }

        static SegmentInfo read(FriendlyByteBuf buf) {
            return new SegmentInfo(buf.readLong(), buf.readBoolean(), buf.readVarInt(), buf.readDouble(), buf.readVarInt());
        }
    }

    /**
     * A point's profile (Profile): type is a Profile.Type ordinal; section a drawn profile's (Section), else null.
     * On the wire the section follows the slot: a flag, then the corner count, each corner's x and y, and closed.
     */
    public record ProfileInfo(int type, double wall, int panels, double slot, net.martipops.surf.core.gen.Section section) {
        public static final ProfileInfo RAMP = of(net.martipops.surf.core.gen.Profile.RAMP);

        public static ProfileInfo of(net.martipops.surf.core.gen.Profile p) {
            return new ProfileInfo(p.type().ordinal(), p.wall(), p.panels(), p.slot(), p.section());
        }

        /** As a Profile; throws IllegalArgumentException when out of range. */
        public net.martipops.surf.core.gen.Profile profile() {
            var types = net.martipops.surf.core.gen.Profile.Type.values();
            if (type < 0 || type >= types.length) throw new IllegalArgumentException("profile " + type);
            return new net.martipops.surf.core.gen.Profile(types[type], wall, panels, slot, section);
        }

        static void write(FriendlyByteBuf buf, ProfileInfo p) {
            buf.writeVarInt(p.type);
            buf.writeDouble(p.wall);
            buf.writeVarInt(p.panels);
            buf.writeDouble(p.slot);
            buf.writeBoolean(p.section != null);
            if (p.section != null) {
                buf.writeVarInt(p.section.points().size());
                for (var c : p.section.points()) {
                    buf.writeDouble(c.x());
                    buf.writeDouble(c.y());
                }
                buf.writeBoolean(p.section.closed());
            }
        }

        /** Throws IllegalArgumentException for a section that breaks Section's rules (a bad packet). */
        static ProfileInfo read(FriendlyByteBuf buf) {
            int type = buf.readVarInt();
            double wall = buf.readDouble(), slot;
            int panels = buf.readVarInt();
            slot = buf.readDouble();
            net.martipops.surf.core.gen.Section section = null;
            if (buf.readBoolean()) {
                int n = buf.readVarInt();
                if (n < 0 || n > net.martipops.surf.core.gen.Section.MAX_POINTS) throw new IllegalArgumentException("section of " + n + " points");
                List<net.martipops.surf.core.gen.Section.Corner> pts = new ArrayList<>();
                for (int i = 0; i < n; i++) pts.add(new net.martipops.surf.core.gen.Section.Corner(buf.readDouble(), buf.readDouble()));
                section = new net.martipops.surf.core.gen.Section(pts, buf.readBoolean());
            }
            return new ProfileInfo(type, wall, panels, slot, section);
        }
    }

    /** A point's joint (Node.Joint); cap is a Node.Joint.Cap ordinal. */
    public record JointInfo(boolean smooth, double tension, long through, int cap) {
        public static final JointInfo CORNER = of(net.martipops.surf.core.gen.Node.Joint.CORNER);

        public static JointInfo of(net.martipops.surf.core.gen.Node.Joint j) {
            return new JointInfo(j.smooth(), j.tension(), j.through(), j.cap().ordinal());
        }

        /** As a Node.Joint; throws IllegalArgumentException when out of range. */
        public net.martipops.surf.core.gen.Node.Joint joint() {
            var caps = net.martipops.surf.core.gen.Node.Joint.Cap.values();
            if (cap < 0 || cap >= caps.length) throw new IllegalArgumentException("cap " + cap);
            return new net.martipops.surf.core.gen.Node.Joint(smooth, tension, through, caps[cap]);
        }

        static void write(FriendlyByteBuf buf, JointInfo j) {
            buf.writeBoolean(j.smooth);
            buf.writeDouble(j.tension);
            buf.writeLong(j.through);
            buf.writeVarInt(j.cap);
        }

        static JointInfo read(FriendlyByteBuf buf) {
            return new JointInfo(buf.readBoolean(), buf.readDouble(), buf.readLong(), buf.readVarInt());
        }
    }

    /**
     * Server to client: a node's settings for the settings screen (id NO_NODE: none, note says why). kindLocked: the
     * kind is the item it was placed with (survival). shape: its ramp shape from another mod ("" for the kind's own);
     * shapes: the ones the server has, to pick from. x, y, z: where it is; bank, bias: Node's; segments: the links
     * out of it; joint: its joint; throughOptions: the neighbours that may carry on through it (a branch or merge,
     * else none) and carriesOn the one that does; end: a chain ends here (so its cap shows); profile: its cross-section.
     */
    public record NodeInfo(long id, int kind, double width, double height, double curvature, int sides, String texture, boolean kindLocked,
                           String note, String shape, List<String> shapes, double x, double y, double z, double bank, double bias,
                           List<SegmentInfo> segments, JointInfo joint, List<Long> throughOptions, long carriesOn, boolean end,
                           ProfileInfo profile)
        implements CustomPacketPayload {
        public static final long NO_NODE = -1;
        /**
         * Not a point: the player's defaults for new ramps (what a point that starts a ramp is placed with). A
         * NodeQuery, NodeEdit or Build with this id reads or changes them.
         */
        public static final long DEFAULTS = -2;
        public static final Type<NodeInfo> TYPE = typeOf("node_info");
        public static final StreamCodec<FriendlyByteBuf, NodeInfo> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeLong(p.id);
            buf.writeVarInt(p.kind);
            buf.writeDouble(p.width);
            buf.writeDouble(p.height);
            buf.writeDouble(p.curvature);
            buf.writeVarInt(p.sides);
            buf.writeUtf(p.texture, TEXTURE_CHARS);
            buf.writeBoolean(p.kindLocked);
            buf.writeUtf(p.note, NOTE_CHARS);
            buf.writeUtf(p.shape, SHAPE_CHARS);
            List<String> s = p.shapes.subList(0, Math.min(MAX_SHAPES, p.shapes.size()));
            buf.writeVarInt(s.size());
            for (String id : s) buf.writeUtf(id, SHAPE_CHARS);
            buf.writeDouble(p.x);
            buf.writeDouble(p.y);
            buf.writeDouble(p.z);
            buf.writeDouble(p.bank);
            buf.writeDouble(p.bias);
            List<SegmentInfo> segs = p.segments.subList(0, Math.min(MAX_PANEL_SEGMENTS, p.segments.size()));
            buf.writeVarInt(segs.size());
            for (SegmentInfo si : segs) SegmentInfo.write(buf, si);
            JointInfo.write(buf, p.joint);
            List<Long> opts = p.throughOptions.subList(0, Math.min(MAX_PANEL_SEGMENTS, p.throughOptions.size()));
            buf.writeVarInt(opts.size());
            for (long o : opts) buf.writeLong(o);
            buf.writeLong(p.carriesOn);
            buf.writeBoolean(p.end);
            ProfileInfo.write(buf, p.profile);
        }, buf -> {
            long id = buf.readLong();
            int kind = buf.readVarInt();
            double width = buf.readDouble(), height = buf.readDouble(), curvature = buf.readDouble();
            int sides = buf.readVarInt();
            String texture = buf.readUtf(TEXTURE_CHARS);
            boolean locked = buf.readBoolean();
            String note = buf.readUtf(NOTE_CHARS), shape = buf.readUtf(SHAPE_CHARS);
            int n = Math.min(MAX_SHAPES, buf.readVarInt());
            List<String> s = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) s.add(buf.readUtf(SHAPE_CHARS));
            double x = buf.readDouble(), y = buf.readDouble(), z = buf.readDouble(), bank = buf.readDouble(), bias = buf.readDouble();
            int m = Math.min(MAX_PANEL_SEGMENTS, buf.readVarInt());
            List<SegmentInfo> segs = new java.util.ArrayList<>(m);
            for (int i = 0; i < m; i++) segs.add(SegmentInfo.read(buf));
            JointInfo joint = JointInfo.read(buf);
            int k = Math.min(MAX_PANEL_SEGMENTS, buf.readVarInt());
            List<Long> opts = new java.util.ArrayList<>(k);
            for (int i = 0; i < k; i++) opts.add(buf.readLong());
            return new NodeInfo(id, kind, width, height, curvature, sides, texture, locked, note, shape, List.copyOf(s), x, y, z, bank, bias,
                List.copyOf(segs), joint, List.copyOf(opts), buf.readLong(), buf.readBoolean(), ProfileInfo.read(buf));
        });
        @Override public Type<NodeInfo> type() { return TYPE; }

        /** No node: the note says why. */
        public static NodeInfo none(String note) {
            return new NodeInfo(NO_NODE, 0, 0, 0, 0, 0, "", true, note, "", List.of(), 0, 0, 0, 0, 0, List.of(), JointInfo.CORNER, List.of(),
                net.martipops.surf.core.gen.Node.Joint.AUTO, false, ProfileInfo.RAMP);
        }

        /** The same settings with another note. */
        public NodeInfo withNote(String n) {
            return new NodeInfo(id, kind, width, height, curvature, sides, texture, kindLocked, n, shape, shapes, x, y, z, bank, bias, segments,
                joint, throughOptions, carriesOn, end, profile);
        }

        /** The same settings with another profile. */
        public NodeInfo withProfile(ProfileInfo p) {
            return new NodeInfo(id, kind, width, height, curvature, sides, texture, kindLocked, note, shape, shapes, x, y, z, bank, bias, segments,
                joint, throughOptions, carriesOn, end, p);
        }

        /** The edit that sets a node to these settings. */
        public NodeEdit edit() {
            return new NodeEdit(id, kind, width, height, curvature, sides, texture, shape, x, y, z, bank, bias, joint, profile);
        }
    }

    /**
     * Client to server: the settings screen's settings for a node, its place included (the server checks them, and
     * that the player may edit it there).
     */
    public record NodeEdit(long id, int kind, double width, double height, double curvature, int sides, String texture, String shape,
                           double x, double y, double z, double bank, double bias, JointInfo joint, ProfileInfo profile)
        implements CustomPacketPayload {
        public static final Type<NodeEdit> TYPE = typeOf("node_edit");
        public static final StreamCodec<FriendlyByteBuf, NodeEdit> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeLong(p.id);
            buf.writeVarInt(p.kind);
            buf.writeDouble(p.width);
            buf.writeDouble(p.height);
            buf.writeDouble(p.curvature);
            buf.writeVarInt(p.sides);
            buf.writeUtf(p.texture, TEXTURE_CHARS);
            buf.writeUtf(p.shape, SHAPE_CHARS);
            buf.writeDouble(p.x);
            buf.writeDouble(p.y);
            buf.writeDouble(p.z);
            buf.writeDouble(p.bank);
            buf.writeDouble(p.bias);
            JointInfo.write(buf, p.joint);
            ProfileInfo.write(buf, p.profile);
        }, buf -> new NodeEdit(buf.readLong(), buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readVarInt(),
            buf.readUtf(TEXTURE_CHARS), buf.readUtf(SHAPE_CHARS), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
            buf.readDouble(), JointInfo.read(buf), ProfileInfo.read(buf)));

        public NodeEdit withJoint(JointInfo j) {
            return new NodeEdit(id, kind, width, height, curvature, sides, texture, shape, x, y, z, bank, bias, j, profile);
        }

        public NodeEdit withProfile(ProfileInfo p) {
            return new NodeEdit(id, kind, width, height, curvature, sides, texture, shape, x, y, z, bank, bias, joint, p);
        }
        @Override public Type<NodeEdit> type() { return TYPE; }
    }

    /**
     * Client to server: a segment's settings (the link from one node to another): own false makes it follow its first
     * node again; curve is a Node.Kind ordinal.
     */
    public record SegmentEdit(long from, long to, boolean own, int curve, double bend, int pieces) implements CustomPacketPayload {
        public static final Type<SegmentEdit> TYPE = typeOf("segment_edit");
        public static final StreamCodec<FriendlyByteBuf, SegmentEdit> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeLong(p.from);
            buf.writeLong(p.to);
            buf.writeBoolean(p.own);
            buf.writeVarInt(p.curve);
            buf.writeDouble(p.bend);
            buf.writeVarInt(p.pieces);
        }, buf -> new SegmentEdit(buf.readLong(), buf.readLong(), buf.readBoolean(), buf.readVarInt(), buf.readDouble(), buf.readVarInt()));
        @Override public Type<SegmentEdit> type() { return TYPE; }
    }

    /** Asks the server for its map list. */
    /**
     * Fabric's handshake while configuring (core Handshake): the server sends its protocol, the client answers with
     * its own. Never changes shape, so any two protocols read each other's.
     */
    public record Hello(String protocol) implements CustomPacketPayload {
        private static final int MAX_LENGTH = 32;
        public static final Type<Hello> TYPE = typeOf("hello");
        public static final StreamCodec<FriendlyByteBuf, Hello> CODEC = CustomPacketPayload.codec(
            (p, buf) -> buf.writeUtf(p.protocol, MAX_LENGTH),
            buf -> new Hello(buf.readUtf(MAX_LENGTH)));
        @Override public Type<Hello> type() { return TYPE; }
    }

    public record RequestMaps() implements CustomPacketPayload {
        public static final Type<RequestMaps> TYPE = typeOf("request_maps");
        public static final StreamCodec<FriendlyByteBuf, RequestMaps> CODEC = StreamCodec.unit(new RequestMaps());
        @Override public Type<RequestMaps> type() { return TYPE; }
    }

    /** The server's .bsp maps, the one loaded in the player's dimension ("" if none), whether they may load, and the folder. */
    public record MapList(java.util.List<String> maps, String loaded, boolean canLoad, String folder) implements CustomPacketPayload {
        private static final int MAX_MAPS = 4096;
        public static final Type<MapList> TYPE = typeOf("map_list");
        public static final StreamCodec<FriendlyByteBuf, MapList> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeVarInt(p.maps.size());
            for (String m : p.maps) buf.writeUtf(m);
            buf.writeUtf(p.loaded);
            buf.writeBoolean(p.canLoad);
            buf.writeUtf(p.folder);
        }, buf -> {
            int n = Math.min(buf.readVarInt(), MAX_MAPS);
            java.util.List<String> maps = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) maps.add(buf.readUtf());
            return new MapList(maps, buf.readUtf(), buf.readBoolean(), buf.readUtf());
        });
        @Override public Type<MapList> type() { return TYPE; }
    }

    /**
     * Server to client: open the save dialog (/surf map save with no name). The name and author to start from, what
     * would go in (lines to show), whether the dimension has a main start for the spawn, and the player's drafts.
     */
    public record DraftDialog(String name, String author, java.util.List<String> summary, boolean hasStart, java.util.List<String> drafts)
            implements CustomPacketPayload {
        private static final int MAX_LINES = 64, MAX_DRAFTS = 64, LINE_CHARS = 256;
        public static final Type<DraftDialog> TYPE = typeOf("draft_dialog");
        public static final StreamCodec<FriendlyByteBuf, DraftDialog> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeUtf(p.name, net.martipops.surf.core.SurfMap.MAX_NAME);
            buf.writeUtf(p.author, net.martipops.surf.core.SurfMap.MAX_NAME);
            lines(buf, p.summary, MAX_LINES);
            buf.writeBoolean(p.hasStart);
            lines(buf, p.drafts, MAX_DRAFTS);
        }, buf -> new DraftDialog(buf.readUtf(net.martipops.surf.core.SurfMap.MAX_NAME), buf.readUtf(net.martipops.surf.core.SurfMap.MAX_NAME),
            lines(buf, MAX_LINES), buf.readBoolean(), lines(buf, MAX_DRAFTS)));
        @Override public Type<DraftDialog> type() { return TYPE; }

        private static void lines(FriendlyByteBuf buf, java.util.List<String> l, int max) {
            int n = Math.min(l.size(), max);
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) buf.writeUtf(l.get(i), LINE_CHARS);
        }

        private static java.util.List<String> lines(FriendlyByteBuf buf, int max) {
            int n = buf.readVarInt();
            if (n < 0 || n > max) throw new IllegalArgumentException("too many lines: " + n);
            java.util.List<String> l = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(buf.readUtf(LINE_CHARS));
            return l;
        }
    }

    /**
     * Server to client: how a save went (also said in chat). ok: saved (written, or unchanged: it held exactly this
     * already); the draft's full revision when ok; what the player was told.
     */
    public record DraftResult(boolean ok, boolean written, String name, String revision, String message) implements CustomPacketPayload {
        private static final int REVISION_CHARS = 64, MESSAGE_CHARS = 512;
        public static final Type<DraftResult> TYPE = typeOf("draft_result");
        public static final StreamCodec<FriendlyByteBuf, DraftResult> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeBoolean(p.ok);
            buf.writeBoolean(p.written);
            buf.writeUtf(p.name, net.martipops.surf.core.SurfMap.MAX_NAME);
            buf.writeUtf(p.revision, REVISION_CHARS);
            buf.writeUtf(p.message.length() > MESSAGE_CHARS ? p.message.substring(0, MESSAGE_CHARS) : p.message, MESSAGE_CHARS);
        }, buf -> new DraftResult(buf.readBoolean(), buf.readBoolean(), buf.readUtf(net.martipops.surf.core.SurfMap.MAX_NAME),
            buf.readUtf(REVISION_CHARS), buf.readUtf(MESSAGE_CHARS)));
        @Override public Type<DraftResult> type() { return TYPE; }
    }

    /**
     * Client to server: save the build as a draft (the dialog's Save). The same checks as /surf map save <name>
     * (server/DraftSaves): the server decides who may, never the client. spawnHere: where the player stands, not
     * the main start's reset point.
     */
    public record DraftSave(String name, String author, String description, boolean spawnHere) implements CustomPacketPayload {
        public static final Type<DraftSave> TYPE = typeOf("draft_save");
        public static final StreamCodec<FriendlyByteBuf, DraftSave> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeUtf(p.name, net.martipops.surf.core.SurfMap.MAX_NAME);
            buf.writeUtf(p.author, net.martipops.surf.core.SurfMap.MAX_NAME);
            buf.writeUtf(p.description, net.martipops.surf.core.SurfMap.MAX_DESCRIPTION);
            buf.writeBoolean(p.spawnHere);
        }, buf -> new DraftSave(buf.readUtf(net.martipops.surf.core.SurfMap.MAX_NAME), buf.readUtf(net.martipops.surf.core.SurfMap.MAX_NAME),
            buf.readUtf(net.martipops.surf.core.SurfMap.MAX_DESCRIPTION), buf.readBoolean()));
        @Override public Type<DraftSave> type() { return TYPE; }
    }

    /**
     * Server to client: what build view draws in the player's dimension. Each point's id, position (x y z per point in
     * at), colour, joint and kind (a Node.Kind ordinal: a 3-point arc bends the links next to it); the links as
     * from/to id pairs, each with its curve (a Node.Kind ordinal), bend (NaN: auto) and pieces as they apply (its own
     * segment's, or its first point's) and whether it has its own; the player's selected point (NO_NODE: none) and
     * build distance; and their defaults for new ramps, as a line for the HUD.
     */
    public record BuildView(long[] ids, float[] at, int[] colors, boolean[] smooth, float[] tensions, long[] throughs, int[] kinds,
                            long[] links, int[] curves, float[] bends, int[] pieces, boolean[] own, long selected, float distance,
                            String defaults) implements CustomPacketPayload {
        /** The longest defaults line. */
        static final int DEFAULTS_CHARS = 160;
        public static final Type<BuildView> TYPE = typeOf("build_view");
        /** At most this many points and link ends (the generator graph's own limits). */
        static final int MAX_POINTS = net.martipops.surf.core.gen.Graph.MAX_NODES, MAX_LINK_IDS = 2 * net.martipops.surf.core.gen.Graph.MAX_LINKS;
        public static final StreamCodec<FriendlyByteBuf, BuildView> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeVarInt(p.ids.length);
            for (int i = 0; i < p.ids.length; i++) {
                buf.writeLong(p.ids[i]);
                buf.writeFloat(p.at[3 * i]);
                buf.writeFloat(p.at[3 * i + 1]);
                buf.writeFloat(p.at[3 * i + 2]);
                buf.writeInt(p.colors[i]);
                buf.writeBoolean(p.smooth[i]);
                buf.writeFloat(p.tensions[i]);
                buf.writeLong(p.throughs[i]);
                buf.writeVarInt(p.kinds[i]);
            }
            buf.writeVarInt(p.links.length);
            for (long id : p.links) buf.writeLong(id);
            for (int i = 0; i < p.links.length / 2; i++) {
                buf.writeVarInt(p.curves[i]);
                buf.writeFloat(p.bends[i]);
                buf.writeVarInt(p.pieces[i]);
                buf.writeBoolean(p.own[i]);
            }
            buf.writeLong(p.selected);
            buf.writeFloat(p.distance);
            buf.writeUtf(p.defaults, DEFAULTS_CHARS);
        }, buf -> {
            int n = Math.min(buf.readVarInt(), MAX_POINTS);
            long[] ids = new long[n];
            float[] at = new float[3 * n];
            int[] colors = new int[n];
            boolean[] smooth = new boolean[n];
            float[] tensions = new float[n];
            long[] throughs = new long[n];
            int[] kinds = new int[n];
            for (int i = 0; i < n; i++) {
                ids[i] = buf.readLong();
                at[3 * i] = buf.readFloat();
                at[3 * i + 1] = buf.readFloat();
                at[3 * i + 2] = buf.readFloat();
                colors[i] = buf.readInt();
                smooth[i] = buf.readBoolean();
                tensions[i] = buf.readFloat();
                throughs[i] = buf.readLong();
                kinds[i] = buf.readVarInt();
            }
            int m = Math.min(buf.readVarInt(), MAX_LINK_IDS) & ~1;
            long[] links = new long[m];
            for (int i = 0; i < m; i++) links[i] = buf.readLong();
            int[] curves = new int[m / 2], pieces = new int[m / 2];
            float[] bends = new float[m / 2];
            boolean[] own = new boolean[m / 2];
            for (int i = 0; i < m / 2; i++) {
                curves[i] = buf.readVarInt();
                bends[i] = buf.readFloat();
                pieces[i] = buf.readVarInt();
                own[i] = buf.readBoolean();
            }
            long selected = buf.readLong();
            float distance = buf.readFloat();
            return new BuildView(ids, at, colors, smooth, tensions, throughs, kinds, links, curves, bends, pieces, own, selected, distance,
                buf.readUtf(DEFAULTS_CHARS));
        });
        @Override public Type<BuildView> type() { return TYPE; }
    }

    /** Client to server: a build action on a point (see the ops), or a new build distance (value). */
    public record Build(int op, long id, float value) implements CustomPacketPayload {
        /** Select the point; remove it (its neighbours join up); remove it leaving a gap; link or unlink it with the
         *  selected point; undo; redo; set the build distance to value; then the quick menu's: change the point's
         *  width, height or bank by value, or give it the next kind; scale its size by value (angles kept); flip it;
         *  step its block by value along the palette; copy the point before it in its ramp; give it the defaults;
         *  scale every point of its ramp by value; make its settings the defaults; give it the next profile (ramp,
         *  tube, half-pipe, quarter-pipe). With NodeInfo.DEFAULTS as the id, WIDTH, HEIGHT, BANK, SCALE, FLIP, BLOCK
         *  and PROFILE change the defaults. */
        public static final int SELECT = 0, REMOVE = 1, REMOVE_GAP = 2, LINK = 3, UNDO = 4, REDO = 5, DISTANCE = 6, WIDTH = 7, HEIGHT = 8,
            BANK = 9, NEXT_KIND = 10, SCALE = 11, FLIP = 12, BLOCK = 13, COPY_PREVIOUS = 14, APPLY_DEFAULTS = 15, SCALE_RAMP = 16,
            SET_DEFAULTS = 17, PROFILE = 18;
        public static final Type<Build> TYPE = typeOf("build");
        public static final StreamCodec<FriendlyByteBuf, Build> CODEC = CustomPacketPayload.codec(
            (p, buf) -> { buf.writeVarInt(p.op); buf.writeLong(p.id); buf.writeFloat(p.value); },
            buf -> new Build(buf.readVarInt(), buf.readLong(), buf.readFloat()));
        @Override public Type<Build> type() { return TYPE; }
    }

    /**
     * A zone named by its kind (a Zone.Kind ordinal) and box: both sides have the zones through the same codec, so
     * the numbers match exactly.
     */
    public record ZoneRef(int kind, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public static ZoneRef of(net.martipops.surf.core.Zone z) {
            return new ZoneRef(z.kind().ordinal(), z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ());
        }

        public boolean matches(net.martipops.surf.core.Zone z) {
            return z.kind().ordinal() == kind && z.minX() == minX && z.minY() == minY && z.minZ() == minZ && z.maxX() == maxX && z.maxY() == maxY
                && z.maxZ() == maxZ;
        }

        static void write(FriendlyByteBuf buf, ZoneRef r) {
            buf.writeVarInt(r.kind);
            buf.writeDouble(r.minX);
            buf.writeDouble(r.minY);
            buf.writeDouble(r.minZ);
            buf.writeDouble(r.maxX);
            buf.writeDouble(r.maxY);
            buf.writeDouble(r.maxZ);
        }

        static ZoneRef read(FriendlyByteBuf buf) {
            return new ZoneRef(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                buf.readDouble());
        }
    }

    /** Client to server: open the zone settings screen on this zone. */
    public record ZoneQuery(ZoneRef ref) implements CustomPacketPayload {
        public static final Type<ZoneQuery> TYPE = typeOf("zone_query");
        public static final StreamCodec<FriendlyByteBuf, ZoneQuery> CODEC = CustomPacketPayload.codec(
            (p, buf) -> ZoneRef.write(buf, p.ref), buf -> new ZoneQuery(ZoneRef.read(buf)));
        @Override public Type<ZoneQuery> type() { return TYPE; }
    }

    /**
     * Server to client: a zone's settings for the zone screen (found false: none, note says why). track: its track
     * (a reset: MAIN); index: a checkpoint's number; yaw: its facing; sendsTo: the track whose start a reset sends
     * you to (NO_TRACK: none of them).
     */
    public record ZoneInfo(boolean found, ZoneRef ref, int track, int index, float yaw, int sendsTo, String note) implements CustomPacketPayload {
        public static final int NO_TRACK = -1;
        public static final Type<ZoneInfo> TYPE = typeOf("zone_info");
        public static final StreamCodec<FriendlyByteBuf, ZoneInfo> CODEC = CustomPacketPayload.codec((p, buf) -> {
            buf.writeBoolean(p.found);
            ZoneRef.write(buf, p.ref);
            buf.writeVarInt(p.track);
            buf.writeVarInt(p.index);
            buf.writeFloat(p.yaw);
            buf.writeVarInt(p.sendsTo + 1);
            buf.writeUtf(p.note, NOTE_CHARS);
        }, buf -> new ZoneInfo(buf.readBoolean(), ZoneRef.read(buf), buf.readVarInt(), buf.readVarInt(), buf.readFloat(), buf.readVarInt() - 1,
            buf.readUtf(NOTE_CHARS)));
        @Override public Type<ZoneInfo> type() { return TYPE; }

        public static ZoneInfo none(String note) {
            return new ZoneInfo(false, new ZoneRef(0, 0, 0, 0, 0, 0, 0), 0, 0, 0, NO_TRACK, note);
        }

        /** The edit that sets the zone to these settings, with this box size (x, height, z). */
        public ZoneEdit edit(double sizeX, double height, double sizeZ) {
            return new ZoneEdit(ref, false, track, index, sizeX, height, sizeZ, yaw, sendsTo);
        }

        public ZoneEdit edit() {
            return edit(ref.maxX - ref.minX, ref.maxY - ref.minY, ref.maxZ - ref.minZ);
        }
    }

    /**
     * Client to server: the zone screen's settings for a zone (remove: take it away). The box keeps its bottom
     * centre and takes this size; sendsTo (resets) picks whose start it sends you to.
     */
    public record ZoneEdit(ZoneRef ref, boolean remove, int track, int index, double sizeX, double height, double sizeZ, float yaw, int sendsTo)
        implements CustomPacketPayload {
        public static final Type<ZoneEdit> TYPE = typeOf("zone_edit");
        public static final StreamCodec<FriendlyByteBuf, ZoneEdit> CODEC = CustomPacketPayload.codec((p, buf) -> {
            ZoneRef.write(buf, p.ref);
            buf.writeBoolean(p.remove);
            buf.writeVarInt(p.track);
            buf.writeVarInt(p.index);
            buf.writeDouble(p.sizeX);
            buf.writeDouble(p.height);
            buf.writeDouble(p.sizeZ);
            buf.writeFloat(p.yaw);
            buf.writeVarInt(p.sendsTo + 1);
        }, buf -> new ZoneEdit(ZoneRef.read(buf), buf.readBoolean(), buf.readVarInt(), buf.readVarInt(), buf.readDouble(), buf.readDouble(),
            buf.readDouble(), buf.readFloat(), buf.readVarInt() - 1));
        @Override public Type<ZoneEdit> type() { return TYPE; }

        public static ZoneEdit removing(ZoneRef ref) {
            return new ZoneEdit(ref, true, 0, 0, 0, 0, 0, 0, ZoneInfo.NO_TRACK);
        }
    }
}
