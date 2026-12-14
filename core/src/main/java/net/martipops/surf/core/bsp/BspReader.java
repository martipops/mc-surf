package net.martipops.surf.core.bsp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;


/**
 * Reads the collision brushes and entities of a Source engine map (VBSP, versions 19 to 21: Counter-Strike: Source
 * and its era), from the publicly documented file layout: a header of 64 lump entries, then the lumps.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 13 (lumps and record sizes).
 */
public final class BspReader {
    private static final int IDENT = 'V' | ('B' << 8) | ('S' << 16) | ('P' << 24);
    private static final int LUMP_COUNT = 64;
    private static final int LUMP_ENTITIES = 0;
    private static final int LUMP_PLANES = 1;
    private static final int LUMP_TEXDATA = 2;
    private static final int LUMP_TEXINFO = 6;
    private static final int LUMP_MODELS = 14;
    private static final int LUMP_BRUSHES = 18;
    private static final int LUMP_BRUSHSIDES = 19;
    private static final int LUMP_TEXDATA_STRING_DATA = 43;
    private static final int LUMP_TEXDATA_STRING_TABLE = 44;
    private static final int PLANE_SIZE = 20;
    private static final int TEXINFO_SIZE = 72;
    private static final int TEXDATA_SIZE = 32;
    /** Texdata's width (then height) in its record, after reflectivity and the name id. */
    private static final int TEXDATA_WIDTH = 16;
    private static final int BRUSH_SIZE = 12;
    /** mins (3 floats), maxs (3 floats), origin (3 floats), headnode, firstface, numfaces. */
    private static final int MODEL_SIZE = 48;
    private static final int BRUSHSIDE_SIZE = 8;
    /**
     * Version 25 maps (Momentum Mod's, Strata Source) with brush-side lump version 1: u32 plane, i32 texinfo,
     * i32 dispinfo, u8 bevel, u8 thin, 2 bytes padding.
     */
    private static final int BRUSHSIDE_V1_SIZE = 16;
    private static final int BRUSHSIDE_V1_BEVEL = 12;
    private static final int OLDEST_VERSION = 19, NEWEST_VERSION = 25;
    /** Displacement lumps (read for versions before Momentum's 25, whose face and dispinfo records differ). */
    private static final int LUMP_VERTEXES = 3, LUMP_FACES = 7, LUMP_EDGES = 12, LUMP_SURFEDGES = 13, LUMP_DISPINFO = 26,
        LUMP_DISP_VERTS = 33;
    private static final int FACE_SIZE = 56, FACE_SIDE = 2, FACE_FIRST_EDGE = 4, FACE_EDGES = 8, FACE_TEXINFO = 10;
    private static final int DISPINFO_SIZE = 176, DISPINFO_VERT_START = 12, DISPINFO_POWER = 20, DISPINFO_MIN_TESS = 24,
        DISPINFO_CONTENTS = 32, DISPINFO_FACE = 36;
    private static final int DISP_VERT_SIZE = 20, EDGE_SIZE = 4, VERTEX_SIZE = 12;
    /** minTess with its top bit set carries the displacement's flags; this one is "no hull collision" (unverified). */
    private static final int DISP_FLAGS_MAGIC = 0x80000000, DISP_NO_HULL = 0x4;
    /** Hammer's largest displacement power. */
    private static final int MAX_DISP_POWER = 4;
    private static final int LUMP_NODES = 5;
    private static final int LUMP_LEAFS = 10;
    private static final int LUMP_LEAFBRUSHES = 17;
    /** Nodes: CS:S 32 bytes; version 25 node lump version 1, 48 (float bounds, u32 face range). Children at 4 and 8. */
    private static final int NODE_SIZE = 32, NODE_V1_SIZE = 48, NODE_CHILDREN = 4;
    /** Leaves: lump version 1, 32 bytes; version 0 (with ambient light), 56; first leaf brush at 24 (u16, u16 count). */
    private static final int LEAF_SIZE = 32, LEAF_V0_SIZE = 56, LEAF_BRUSHES = 24;
    /** Version 25 leaf lump version 2: 56 bytes, first leaf brush u32 at 44, u32 count after it. */
    private static final int LEAF_V2_SIZE = 56, LEAF_V2_BRUSHES = 44;
    /** A model's head node, in its 48-byte record. */
    private static final int MODEL_HEADNODE = 36;

    public static final int CONTENTS_SOLID = 0x1;
    public static final int CONTENTS_WINDOW = 0x2;
    public static final int CONTENTS_GRATE = 0x8;
    public static final int CONTENTS_PLAYERCLIP = 0x10000;
    public static final int CONTENTS_LADDER = 0x20000000;
    public static final int SURF_SKY2D = 0x2;
    public static final int SURF_SKY = 0x4;
    public static final int SURF_TRIGGER = 0x40;
    public static final int SURF_NODRAW = 0x80;
    public static final int SURF_HINT = 0x100;
    public static final int SURF_SKIP = 0x200;

    /** One side of a brush: its plane (Source axes, Z up; inside is n·p <= d), texture name and flags. */
    public record Side(double nx, double ny, double nz, double d, String texture, int flags, boolean bevel, int rgb, TexVecs tex) {
        /** rgb: the texture's average colour 0xRRGGBB (texdata reflectivity, gamma-corrected), or NO_COLOR. */
        public Side(double nx, double ny, double nz, double d, String texture, int flags, boolean bevel) {
            this(nx, ny, nz, d, texture, flags, bevel, NO_COLOR, null);
        }
    }

    /**
     * A side's texture mapping (texinfo textureVecs, Source axes): texel u = s·p + s[3], v = t·p + t[3] for a point
     * p in map units; divide by width and height (texdata) for 0-1 texture coordinates.
     */
    public record TexVecs(double[] s, double[] t, int width, int height) {}

    /** A side whose texture has no known colour. */
    public static final int NO_COLOR = -1;
    /** Texdata reflectivity is linear light; shown on screen through this gamma. */
    private static final double DISPLAY_GAMMA = 2.2;
    private static final int CHANNEL_MAX = 255;

    /** model: the brush model it belongs to, 0 the world (or not in any leaf), N a brush entity's "*N". */
    public record RawBrush(int contents, List<Side> sides, int model) {
        public RawBrush(int contents, List<Side> sides) {
            this(contents, sides, 0);
        }
    }

    /** decor: the static props' drawn-only triangles (StaticProps.Props.decor), Source world coordinates. */
    public record BspMap(int version, List<RawBrush> brushes, List<java.util.Map<String, String>> entities, List<double[]> models,
                         List<StaticProps.Triangle> decor) {
        public BspMap(int version, List<RawBrush> brushes, List<java.util.Map<String, String>> entities, List<double[]> models) {
            this(version, brushes, entities, models, List.of());
        }

        public BspMap(int version, List<RawBrush> brushes, List<java.util.Map<String, String>> entities) {
            this(version, brushes, entities, List.of());
        }
    }

    private BspReader() {}

    public static BspMap read(byte[] file) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        if (file.length < 8 + LUMP_COUNT * 16 || buf.getInt(0) != IDENT) throw new IOException("not a Source map (no VBSP header)");
        int version = buf.getInt(4);
        if (version < OLDEST_VERSION || version > NEWEST_VERSION) {
            throw new IOException("unsupported map version " + version + " (" + OLDEST_VERSION + "-" + NEWEST_VERSION + " read)");
        }
        int[] lumpVersion = new int[LUMP_COUNT];
        byte[][] raw = new byte[LUMP_COUNT][];
        for (int lump : new int[] {LUMP_ENTITIES, LUMP_PLANES, LUMP_TEXDATA, LUMP_TEXINFO, LUMP_MODELS, LUMP_BRUSHES, LUMP_BRUSHSIDES,
            LUMP_TEXDATA_STRING_DATA, LUMP_TEXDATA_STRING_TABLE, LUMP_NODES, LUMP_LEAFS, LUMP_LEAFBRUSHES,
            LUMP_VERTEXES, LUMP_FACES, LUMP_EDGES, LUMP_SURFEDGES, LUMP_DISPINFO, LUMP_DISP_VERTS}) {
            boolean dispLump = lump == LUMP_VERTEXES || lump == LUMP_FACES || lump == LUMP_EDGES || lump == LUMP_SURFEDGES
                || lump == LUMP_DISPINFO || lump == LUMP_DISP_VERTS;
            if (version >= NEWEST_VERSION && dispLump) continue;
            int at = 8 + lump * 16;
            int o = buf.getInt(at), l = buf.getInt(at + 4);
            lumpVersion[lump] = buf.getInt(at + 8);
            if (o < 0 || l < 0 || (long) o + l > file.length) throw new IOException("lump " + lump + " out of bounds");
            // Compressed lumps (newer games, Momentum Mod) are Source LZMA blocks.
            raw[lump] = Lzma.isBlock(file, o) && l >= Lzma.HEADER_SIZE ? Lzma.decodeBlock(file, o) : java.util.Arrays.copyOfRange(file, o, o + l);
        }
        // Each lump read from its own buffer: offset 0, length its (decompressed) size.
        int[] len = new int[LUMP_COUNT];
        ByteBuffer[] lumps = new ByteBuffer[LUMP_COUNT];
        for (int i = 0; i < LUMP_COUNT; i++) {
            if (raw[i] == null) continue;
            lumps[i] = ByteBuffer.wrap(raw[i]).order(ByteOrder.LITTLE_ENDIAN);
            len[i] = raw[i].length;
        }
        boolean wideSides = version >= NEWEST_VERSION && lumpVersion[LUMP_BRUSHSIDES] >= 1;
        int sideSize = wideSides ? BRUSHSIDE_V1_SIZE : BRUSHSIDE_SIZE;

        // Texture names, through texinfo -> texdata -> string table -> string data.
        int strTableN = len[LUMP_TEXDATA_STRING_TABLE] / 4;
        String[] texNames = new String[len[LUMP_TEXDATA] / TEXDATA_SIZE];
        int[] texColors = new int[texNames.length];
        int[] texW = new int[texNames.length], texH = new int[texNames.length];
        for (int i = 0; i < texNames.length; i++) {
            texColors[i] = reflectivity(lumps[LUMP_TEXDATA], i * TEXDATA_SIZE);
            texW[i] = lumps[LUMP_TEXDATA].getInt(i * TEXDATA_SIZE + TEXDATA_WIDTH);
            texH[i] = lumps[LUMP_TEXDATA].getInt(i * TEXDATA_SIZE + TEXDATA_WIDTH + 4);
            int nameId = lumps[LUMP_TEXDATA].getInt(i * TEXDATA_SIZE + 12);
            String name = "";
            if (nameId >= 0 && nameId < strTableN) {
                int strOfs = lumps[LUMP_TEXDATA_STRING_TABLE].getInt(nameId * 4);
                if (strOfs >= 0) name = cString(raw[LUMP_TEXDATA_STRING_DATA], strOfs, len[LUMP_TEXDATA_STRING_DATA]);
            }
            texNames[i] = name;
        }
        int texInfoN = len[LUMP_TEXINFO] / TEXINFO_SIZE;
        int[] texFlags = new int[texInfoN];
        String[] texInfoName = new String[texInfoN];
        int[] texInfoColor = new int[texInfoN];
        TexVecs[] texInfoVecs = new TexVecs[texInfoN];
        for (int i = 0; i < texInfoN; i++) {
            int at = i * TEXINFO_SIZE;
            texFlags[i] = lumps[LUMP_TEXINFO].getInt(at + 64);
            int texData = lumps[LUMP_TEXINFO].getInt(at + 68);
            boolean known = texData >= 0 && texData < texNames.length;
            texInfoName[i] = known ? texNames[texData] : "";
            texInfoColor[i] = known ? texColors[texData] : NO_COLOR;
            if (known && texW[texData] > 0 && texH[texData] > 0) {
                double[] s = new double[4], t = new double[4];
                for (int k = 0; k < 4; k++) {
                    s[k] = lumps[LUMP_TEXINFO].getFloat(at + 4 * k);
                    t[k] = lumps[LUMP_TEXINFO].getFloat(at + 16 + 4 * k);
                }
                texInfoVecs[i] = new TexVecs(s, t, texW[texData], texH[texData]);
            }
        }

        int planeN = len[LUMP_PLANES] / PLANE_SIZE;
        int sideN = len[LUMP_BRUSHSIDES] / sideSize;
        int brushN = len[LUMP_BRUSHES] / BRUSH_SIZE;
        int[] owner = brushOwners(version, lumpVersion, lumps, len, brushN);
        ByteBuffer bb = lumps[LUMP_BRUSHES], sb = lumps[LUMP_BRUSHSIDES], pb = lumps[LUMP_PLANES];
        List<RawBrush> brushes = new ArrayList<>(brushN);
        for (int i = 0; i < brushN; i++) {
            int at = i * BRUSH_SIZE;
            int first = bb.getInt(at), count = bb.getInt(at + 4), contents = bb.getInt(at + 8);
            if (first < 0 || count < 0 || first + count > sideN) continue;
            List<Side> sides = new ArrayList<>(count);
            for (int k = first; k < first + count; k++) {
                int sat = k * sideSize;
                long planeNum;
                int texInfo;
                boolean bevel;
                if (wideSides) {
                    planeNum = Integer.toUnsignedLong(sb.getInt(sat));
                    texInfo = sb.getInt(sat + 4);
                    bevel = sb.get(sat + BRUSHSIDE_V1_BEVEL) != 0;
                } else {
                    planeNum = Short.toUnsignedInt(sb.getShort(sat));
                    texInfo = sb.getShort(sat + 2);
                    bevel = sb.getShort(sat + 6) != 0;
                }
                if (planeNum >= planeN) continue;
                int pat = (int) planeNum * PLANE_SIZE;
                String tex = texInfo >= 0 && texInfo < texInfoN ? texInfoName[texInfo] : "";
                int flags = texInfo >= 0 && texInfo < texInfoN ? texFlags[texInfo] : 0;
                int rgb = texInfo >= 0 && texInfo < texInfoN ? texInfoColor[texInfo] : NO_COLOR;
                TexVecs vecs = texInfo >= 0 && texInfo < texInfoN ? texInfoVecs[texInfo] : null;
                sides.add(new Side(pb.getFloat(pat), pb.getFloat(pat + 4), pb.getFloat(pat + 8), pb.getFloat(pat + 12), tex, flags, bevel, rgb, vecs));
            }
            brushes.add(new RawBrush(contents, sides, owner[i]));
        }
        if (lumps[LUMP_DISPINFO] != null) {
            brushes.addAll(displacements(lumps, len, texInfoName, texFlags, texInfoColor, texInfoVecs));
        }
        StaticProps.Props props = StaticProps.read(file);
        brushes.addAll(props.hulls());

        // Brush entities' bounds (model *N), for trigger volumes. Model 0 is the world.
        List<double[]> models = new ArrayList<>();
        for (int i = 0; i < len[LUMP_MODELS] / MODEL_SIZE; i++) {
            int at = i * MODEL_SIZE;
            double[] m = new double[6];
            for (int k = 0; k < 6; k++) m[k] = lumps[LUMP_MODELS].getFloat(at + k * 4);
            models.add(m);
        }
        String entText = cString(raw[LUMP_ENTITIES], 0, len[LUMP_ENTITIES]);
        return new BspMap(version, brushes, parseEntities(entText), models, props.decor());
    }

    /**
     * The world's displacements as collision prisms (Displacements). Skipped: ones with no hull collision, not solid
     * to players, or whose base face isn't four-sided.
     */
    private static List<RawBrush> displacements(ByteBuffer[] lumps, int[] len, String[] texName, int[] texFlags, int[] texColor,
                                                TexVecs[] texVecs) {
        List<RawBrush> out = new ArrayList<>();
        ByteBuffer di = lumps[LUMP_DISPINFO], dv = lumps[LUMP_DISP_VERTS], fa = lumps[LUMP_FACES], ed = lumps[LUMP_EDGES],
            se = lumps[LUMP_SURFEDGES], vx = lumps[LUMP_VERTEXES], pl = lumps[LUMP_PLANES];
        if (dv == null || fa == null || ed == null || se == null || vx == null) return out;
        int faceN = len[LUMP_FACES] / FACE_SIZE, edgeN = len[LUMP_EDGES] / EDGE_SIZE, seN = len[LUMP_SURFEDGES] / 4;
        int vertN = len[LUMP_VERTEXES] / VERTEX_SIZE, dvN = len[LUMP_DISP_VERTS] / DISP_VERT_SIZE, planeN = len[LUMP_PLANES] / PLANE_SIZE;
        for (int i = 0; i < len[LUMP_DISPINFO] / DISPINFO_SIZE; i++) {
            int at = i * DISPINFO_SIZE;
            int minTess = di.getInt(at + DISPINFO_MIN_TESS), contents = di.getInt(at + DISPINFO_CONTENTS);
            if ((minTess & DISP_FLAGS_MAGIC) != 0 && (minTess & DISP_NO_HULL) != 0) continue;
            if ((contents & (CONTENTS_SOLID | CONTENTS_PLAYERCLIP)) == 0) continue;
            int power = di.getInt(at + DISPINFO_POWER), vertStart = di.getInt(at + DISPINFO_VERT_START);
            int face = Short.toUnsignedInt(di.getShort(at + DISPINFO_FACE));
            int n = (1 << Math.max(0, Math.min(power, MAX_DISP_POWER))) + 1;
            if (power < 1 || power > MAX_DISP_POWER || face >= faceN || vertStart < 0 || vertStart + n * n > dvN) continue;
            int fat = face * FACE_SIZE;
            int firstEdge = fa.getInt(fat + FACE_FIRST_EDGE), edges = fa.getShort(fat + FACE_EDGES);
            int planeNum = Short.toUnsignedInt(fa.getShort(fat)), texInfo = fa.getShort(fat + FACE_TEXINFO);
            if (edges != 4 || firstEdge < 0 || firstEdge + 4 > seN || planeNum >= planeN) continue;
            double[][] corners = new double[4][];
            boolean ok = true;
            for (int k = 0; k < 4 && ok; k++) {
                int e = se.getInt((firstEdge + k) * 4);
                int edge = Math.abs(e);
                if (edge >= edgeN) { ok = false; break; }
                int v = Short.toUnsignedInt(ed.getShort(edge * EDGE_SIZE + (e >= 0 ? 0 : 2)));
                if (v >= vertN) { ok = false; break; }
                corners[k] = new double[] {vx.getFloat(v * VERTEX_SIZE), vx.getFloat(v * VERTEX_SIZE + 4), vx.getFloat(v * VERTEX_SIZE + 8)};
            }
            if (!ok) continue;
            double sign = fa.get(fat + FACE_SIDE) != 0 ? -1 : 1;
            double[] up = {sign * pl.getFloat(planeNum * PLANE_SIZE), sign * pl.getFloat(planeNum * PLANE_SIZE + 4),
                sign * pl.getFloat(planeNum * PLANE_SIZE + 8)};
            double[] start = {di.getFloat(at), di.getFloat(at + 4), di.getFloat(at + 8)};
            double[] offsets = new double[n * n * 3];
            for (int k = 0; k < n * n; k++) {
                int vat = (vertStart + k) * DISP_VERT_SIZE;
                double dist = dv.getFloat(vat + 12);
                for (int c = 0; c < 3; c++) offsets[k * 3 + c] = dv.getFloat(vat + c * 4) * dist;
            }
            boolean known = texInfo >= 0 && texInfo < texName.length;
            Side top = new Side(0, 0, 1, 0, known ? texName[texInfo] : "", known ? texFlags[texInfo] : 0, false,
                known ? texColor[texInfo] : NO_COLOR, known ? texVecs[texInfo] : null);
            out.addAll(Displacements.build(corners, start, power, offsets, up, top, contents));
        }
        return out;
    }

    /**
     * Which model each brush belongs to: walk every model's BSP tree from its head node to the leaves and their brush
     * lists. Brush entities' brushes are stored relative to the entity, so the importer needs this to place or skip
     * them (surf_utopia's func_rotating fans otherwise stand as invisible walls round the map's origin).
     */
    private static int[] brushOwners(int version, int[] lumpVersion, ByteBuffer[] lumps, int[] len, int brushN) {
        int[] owner = new int[brushN];
        boolean wide = version >= NEWEST_VERSION;
        int nodeSize = wide && lumpVersion[LUMP_NODES] >= 1 ? NODE_V1_SIZE : NODE_SIZE;
        boolean leafV2 = wide && lumpVersion[LUMP_LEAFS] >= 2;
        int leafSize = leafV2 ? LEAF_V2_SIZE : lumpVersion[LUMP_LEAFS] == 0 ? LEAF_V0_SIZE : LEAF_SIZE;
        boolean wideLeafBrushes = wide && lumpVersion[LUMP_LEAFBRUSHES] >= 1;
        int leafBrushSize = wideLeafBrushes ? 4 : 2;
        int nodeN = len[LUMP_NODES] / nodeSize, leafN = len[LUMP_LEAFS] / leafSize, lbN = len[LUMP_LEAFBRUSHES] / leafBrushSize;
        ByteBuffer nodes = lumps[LUMP_NODES], leafs = lumps[LUMP_LEAFS], lb = lumps[LUMP_LEAFBRUSHES], models = lumps[LUMP_MODELS];
        int modelN = len[LUMP_MODELS] / MODEL_SIZE;
        boolean[] seenLeaf = new boolean[leafN];
        boolean[] seenNode = new boolean[nodeN];
        // Entities first and the world last, so a brush listed by both counts as the entity's.
        for (int m = modelN - 1; m >= 0; m--) {
            java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
            stack.push(models.getInt(m * MODEL_SIZE + MODEL_HEADNODE));
            while (!stack.isEmpty()) {
                int n = stack.pop();
                if (n < 0) {
                    int leaf = -1 - n;
                    if (leaf >= leafN || seenLeaf[leaf]) continue;
                    seenLeaf[leaf] = true;
                    long first, count;
                    if (leafV2) {
                        first = Integer.toUnsignedLong(leafs.getInt(leaf * leafSize + LEAF_V2_BRUSHES));
                        count = Integer.toUnsignedLong(leafs.getInt(leaf * leafSize + LEAF_V2_BRUSHES + 4));
                    } else {
                        first = Short.toUnsignedInt(leafs.getShort(leaf * leafSize + LEAF_BRUSHES));
                        count = Short.toUnsignedInt(leafs.getShort(leaf * leafSize + LEAF_BRUSHES + 2));
                    }
                    for (long k = first; k < first + count && k < lbN; k++) {
                        long b = wideLeafBrushes ? Integer.toUnsignedLong(lb.getInt((int) k * 4)) : Short.toUnsignedInt(lb.getShort((int) k * 2));
                        if (b < brushN && owner[(int) b] == 0) owner[(int) b] = m;
                    }
                } else if (n < nodeN && !seenNode[n]) {
                    seenNode[n] = true;
                    stack.push(nodes.getInt(n * nodeSize + NODE_CHILDREN));
                    stack.push(nodes.getInt(n * nodeSize + NODE_CHILDREN + 4));
                }
            }
        }
        return owner;
    }

    /** The entity lump's text: { "key" "value" ... } blocks. */
    static List<java.util.Map<String, String>> parseEntities(String text) {
        List<java.util.Map<String, String>> out = new ArrayList<>();
        java.util.Map<String, String> cur = null;
        int i = 0, n = text.length();
        String pendingKey = null;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '{') {
                cur = new HashMap<>();
                pendingKey = null;
                i++;
            } else if (c == '}') {
                if (cur != null) out.add(cur);
                cur = null;
                i++;
            } else if (c == '"') {
                int end = text.indexOf('"', i + 1);
                if (end < 0) break;
                String s = text.substring(i + 1, end);
                if (cur != null) {
                    if (pendingKey == null) pendingKey = s;
                    else {
                        cur.putIfAbsent(pendingKey, s);
                        pendingKey = null;
                    }
                }
                i = end + 1;
            } else {
                i++;
            }
        }
        return out;
    }

    /** A texdata entry's reflectivity (three floats, linear 0-1, the texture's average) as 0xRRGGBB, or NO_COLOR. */
    private static int reflectivity(ByteBuffer td, int at) {
        int rgb = 0;
        for (int k = 0; k < 3; k++) {
            double v = td.getFloat(at + k * 4);
            if (!Double.isFinite(v) || v < 0) return NO_COLOR;
            int c = (int) Math.round(Math.pow(Math.min(1, v), 1 / DISPLAY_GAMMA) * CHANNEL_MAX);
            rgb = rgb << 8 | c;
        }
        return rgb;
    }

    private static String cString(byte[] b, int from, int limit) {
        int end = from;
        while (end < limit && end < b.length && b[end] != 0) end++;
        return new String(b, from, Math.max(0, end - from), StandardCharsets.ISO_8859_1);
    }
}
