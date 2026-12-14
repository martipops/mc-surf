package net.martipops.surf.core.bsp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;

/**
 * A map's solid static props (prop_static with vphysics collision) whose model the map packs, as brushes: each convex
 * piece of the model's collision (.phy) becomes a hull brush, and each hull face takes the material and texture
 * mapping of the model's render triangle (.mdl/.vvd/.vtx) lying on it. A face no render triangle lies on is nodraw,
 * as in the game (collision the model doesn't draw). Surf maps build ramps this way (surf_utopia_v3's ramp 4 is
 * models/utopia/ramp3.mdl). Props whose model isn't packed (stock game models) are left out.
 *
 * <p>Read from the map's bytes at import; nothing of a model is stored.
 */
final class StaticProps {
    private StaticProps() {}

    /** The game lump and the pakfile. */
    private static final int LUMP_GAME = 35, LUMP_PAKFILE = 40;
    private static final int LUMP_TABLE = 8, LUMP_RECORD = 16;
    /** Game lump directory entry: id, flags (u16), version (u16), file offset, length. */
    private static final int GAME_ENTRY = 16;
    private static final int SPRP = ('s' << 24) | ('p' << 16) | ('r' << 8) | 'p';
    /** A static prop's model name in the dictionary. */
    private static final int NAME_LEN = 128;
    /** In a static prop record (all versions): origin, angles, model index (u16), solid type (u8). */
    private static final int PROP_ANGLES = 12, PROP_MODEL = 24, PROP_SOLID = 30;
    /** A prop record must reach past its solid byte. */
    private static final int MIN_PROP_SIZE = PROP_SOLID + 1;
    /** Solid types: none, bounding box, vphysics. Only vphysics props have a collision model to build. */
    private static final int SOLID_VPHYSICS = 6;

    /** .phy: file header size; per solid a byte size then (newer files) a 28-byte "VPHY" header. */
    private static final int PHY_HEADER = 16, VPHY_HEADER = 28;
    private static final int VPHY = ('Y' << 24) | ('H' << 16) | ('P' << 8) | 'V';
    /** IVP compact surface: offset of the ledge tree root (from the surface). */
    private static final int SURFACE_TREE_ROOT = 32;
    /** Ledge tree node: right child offset (0: a leaf), ledge offset; 28 bytes. */
    private static final int NODE_SIZE = 28;
    /** Compact ledge: point array offset, triangle count (s16 at 12); 16-byte header, 16-byte triangles. */
    private static final int LEDGE_HEADER = 16, LEDGE_TRIANGLES = 12, TRIANGLE_SIZE = 16, EDGE_SIZE = 4, POINT_SIZE = 16;
    /** IVP units are metres with y down: Source x = x, y = z, z = -y, in inches. */
    private static final double INCHES_PER_METRE = 1 / 0.0254;
    /** Ledge tree depth bound (a malformed file can't loop). */
    private static final int MAX_DEPTH = 64;

    /** .mdl header: texture, cd-path, skin and body part tables. */
    private static final int MDL_TEXTURES = 204, MDL_CDTEXTURES = 212, MDL_SKINS = 220, MDL_BODYPARTS = 232;
    private static final int MDL_TEXTURE_SIZE = 64, MDL_BODYPART_SIZE = 16, MDL_MODEL_SIZE = 148, MDL_MESH_SIZE = 116;
    /** In a studio model: mesh count and offset, vertex index (bytes into the .vvd's vertices). */
    private static final int MODEL_MESHES = 72, MODEL_VERTEX_INDEX = 84;
    /** In a studio mesh: material (skin reference), first vertex (within the model). */
    private static final int MESH_VERTEX_OFFSET = 12;

    /** .vvd: LOD 0 vertex count, fixups, vertex data; 48-byte vertices (position at 16, uv at 40). */
    private static final int VVD_LOD0_COUNT = 16, VVD_FIXUPS = 48, VVD_DATA = 56, VVD_VERTEX = 48, VVD_POS = 16, VVD_UV = 40;
    private static final int VVD_FIXUP_SIZE = 12;
    /** .vtx (version 7): header 36 bytes, body parts at 28; nested part, model, LOD, mesh, strip group records. */
    private static final int VTX_BODYPARTS = 28, VTX_PART = 8, VTX_MODEL = 8, VTX_LOD = 12, VTX_MESH = 9, VTX_GROUP = 25, VTX_VERTEX = 9;
    /** In a .vtx vertex: the vertex's index within its mesh. */
    private static final int VTX_ORIG_ID = 4;

    /** A hull face and a render triangle on it: normals this close, triangle corners this far (units) from the face. */
    private static final double SAME_NORMAL = 0.999, ON_FACE = 1.0;
    /** Triangles thinner than this (square units) give no texture mapping. */
    private static final double MIN_TRIANGLE_AREA = 1e-3;

    /** A render triangle in model space: corners, their texture coordinates, its material (path under materials/). */
    public record Triangle(V3[] p, double[][] uv, String material) {}

    /**
     * A map's static props: the solid ones as brushes (CONTENTS_SOLID, in the world, model 0) shaped by their
     * collision models and wearing their look; the rest (not solid, or no collision model) as decor, their render
     * triangles in Source world coordinates, front clockwise as Source draws them.
     */
    public record Props(List<BspReader.RawBrush> hulls, List<Triangle> decor) {
        static final Props NONE = new Props(List.of(), List.of());
    }

    /** The map's props (Props.NONE when it has none it can read). */
    static Props read(byte[] file) {
        List<BspReader.RawBrush> out = new ArrayList<>();
        List<Triangle> decor = new ArrayList<>();
        try {
            ByteBuffer buf = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
            byte[] sprp = sprp(file, buf);
            if (sprp == null) return Props.NONE;
            Map<String, byte[]> pak = pak(file, buf);
            if (pak.isEmpty()) return Props.NONE;
            ByteBuffer s = ByteBuffer.wrap(sprp).order(ByteOrder.LITTLE_ENDIAN);
            // Every count is checked against the lump's length: a lump this reader doesn't know gives none, not a
            // huge allocation.
            int names = s.getInt(0);
            if (names < 0 || 4L + (long) names * NAME_LEN + 4 > sprp.length) return Props.NONE;
            String[] dict = new String[names];
            for (int k = 0; k < names; k++) dict[k] = cString(sprp, 4 + k * NAME_LEN, NAME_LEN).toLowerCase(Locale.ROOT).replace('\\', '/');
            int p = 4 + names * NAME_LEN;
            int leaves = s.getInt(p);
            if (leaves < 0 || p + 4L + leaves * 2L + 4 > sprp.length) return Props.NONE;
            p += 4 + leaves * 2;
            int props = s.getInt(p);
            p += 4;
            if (props <= 0 || (sprp.length - p) / props < MIN_PROP_SIZE) return Props.NONE;
            int size = (sprp.length - p) / props;
            Map<String, List<List<V3>>> pieces = new HashMap<>();
            Map<String, List<Triangle>> looks = new HashMap<>();
            for (int k = 0; k < props; k++) {
                int q = p + k * size;
                int model = Short.toUnsignedInt(s.getShort(q + PROP_MODEL));
                if (model >= names) continue;
                String mdl = dict[model];
                if (!mdl.endsWith(".mdl")) continue;
                String base = mdl.substring(0, mdl.length() - ".mdl".length());
                boolean solid = (s.get(q + PROP_SOLID) & 0xFF) == SOLID_VPHYSICS;
                List<List<V3>> hulls = solid ? pieces.computeIfAbsent(base, b -> phy(pak.get(b + ".phy"))) : List.of();
                List<Triangle> tris = looks.computeIfAbsent(base, b -> mesh(pak.get(b + ".mdl"), pak.get(b + ".vvd"), pak.get(b + ".dx90.vtx"), pak));
                double[] origin = {s.getFloat(q), s.getFloat(q + 4), s.getFloat(q + 8)};
                double[][] turn = turn(s.getFloat(q + PROP_ANGLES), s.getFloat(q + PROP_ANGLES + 4), s.getFloat(q + PROP_ANGLES + 8));
                List<Triangle> placed = new ArrayList<>(tris.size());
                for (Triangle t : tris) {
                    placed.add(new Triangle(new V3[] {place(t.p[0], turn, origin), place(t.p[1], turn, origin), place(t.p[2], turn, origin)}, t.uv, t.material));
                }
                if (hulls.isEmpty()) {
                    // Nothing to stand on (not solid, or no collision model): drawn only, as decor. Whole props only:
                    // one that would take the map past the cap is left out, not cut short.
                    if (decor.size() + placed.size() <= net.martipops.surf.core.Decor.MAX_TRIANGLES) decor.addAll(placed);
                    continue;
                }
                for (List<V3> hull : hulls) {
                    List<V3> world = new ArrayList<>(hull.size());
                    for (V3 v : hull) world.add(place(v, turn, origin));
                    BspReader.RawBrush b = brush(world, placed);
                    if (b != null) out.add(b);
                }
            }
        } catch (RuntimeException | IOException bad) {
            // A malformed game lump, pakfile or model: the props are left out, the map still loads.
            return Props.NONE;
        }
        return new Props(out, decor);
    }

    /** The static prop game lump's bytes, or null. */
    static byte[] sprp(byte[] file, ByteBuffer buf) throws IOException {
        int at = LUMP_TABLE + LUMP_GAME * LUMP_RECORD;
        int ofs = buf.getInt(at), len = buf.getInt(at + 4);
        if (ofs <= 0 || len < 4 || (long) ofs + len > file.length) return null;
        int count = buf.getInt(ofs);
        for (int i = 0; i < count; i++) {
            int e = ofs + 4 + i * GAME_ENTRY;
            if (e + GAME_ENTRY > file.length) return null;
            if (buf.getInt(e) != SPRP) continue;
            int o = buf.getInt(e + 8), l = buf.getInt(e + 12);
            if (o < 0 || l <= 0 || (long) o + l > file.length) return null;
            // A compressed game lump's directory length is its unpacked size (a 12-byte empty list can be a longer
            // LZMA block): the block's own header says how much to read.
            return Lzma.isBlock(file, o) ? Lzma.decodeBlock(file, o) : java.util.Arrays.copyOfRange(file, o, o + l);
        }
        return null;
    }

    /** The pakfile's models/ and materials/ entries (lower-case paths). */
    static Map<String, byte[]> pak(byte[] file, ByteBuffer buf) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        int at = LUMP_TABLE + LUMP_PAKFILE * LUMP_RECORD;
        int ofs = buf.getInt(at), len = buf.getInt(at + 4);
        if (ofs <= 0 || len <= 0 || (long) ofs + len > file.length) return out;
        // Read from the central directory: Momentum maps pack with LZMA, which ZipInputStream refuses.
        out.putAll(PakZip.read(file, ofs, len, name -> name.startsWith("models/") || name.startsWith("materials/")));
        return out;
    }

    /** A .phy's convex pieces, each its points in model space (Source units); empty if absent or unreadable. */
    static List<List<V3>> phy(byte[] phy) {
        List<List<V3>> out = new ArrayList<>();
        if (phy == null || phy.length < PHY_HEADER) return out;
        ByteBuffer b = ByteBuffer.wrap(phy).order(ByteOrder.LITTLE_ENDIAN);
        int solids = b.getInt(8), p = b.getInt(0);
        for (int i = 0; i < solids && p + 4 <= phy.length; i++) {
            int size = b.getInt(p);
            int start = p + 4;
            int surface = b.getInt(start) == VPHY ? start + VPHY_HEADER : start;
            if (start + size > phy.length || surface + SURFACE_TREE_ROOT + 4 > phy.length) break;
            ledges(b, surface + b.getInt(surface + SURFACE_TREE_ROOT), 0, out);
            p = start + size;
        }
        return out;
    }

    /** The leaves of a ledge tree: each leaf's compact ledge is one convex piece. */
    private static void ledges(ByteBuffer b, int node, int depth, List<List<V3>> out) {
        if (depth > MAX_DEPTH || node < 0 || node + NODE_SIZE > b.limit()) return;
        int right = b.getInt(node);
        if (right != 0) {
            ledges(b, node + NODE_SIZE, depth + 1, out);
            ledges(b, node + right, depth + 1, out);
            return;
        }
        int ledge = node + b.getInt(node + 4);
        if (ledge < 0 || ledge + LEDGE_HEADER > b.limit()) return;
        int points = ledge + b.getInt(ledge);
        int tris = b.getShort(ledge + LEDGE_TRIANGLES);
        Map<Integer, V3> seen = new java.util.TreeMap<>();
        for (int t = 0; t < tris; t++) {
            int tri = ledge + LEDGE_HEADER + t * TRIANGLE_SIZE;
            for (int e = 0; e < 3; e++) {
                int index = Short.toUnsignedInt(b.getShort(tri + 4 + e * EDGE_SIZE));
                int at = points + index * POINT_SIZE;
                if (at < 0 || at + 12 > b.limit()) return;
                seen.computeIfAbsent(index, k -> new V3(b.getFloat(at) * INCHES_PER_METRE, b.getFloat(at + 8) * INCHES_PER_METRE,
                    -b.getFloat(at + 4) * INCHES_PER_METRE));
            }
        }
        if (seen.size() >= 4) out.add(new ArrayList<>(seen.values()));
    }

    /** The model's LOD 0 render triangles with their materials; empty if a file is missing or unreadable. */
    static List<Triangle> mesh(byte[] mdl, byte[] vvd, byte[] vtx, Map<String, byte[]> pak) {
        List<Triangle> out = new ArrayList<>();
        if (mdl == null || vvd == null || vtx == null) return out;
        try {
            ByteBuffer m = ByteBuffer.wrap(mdl).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer v = ByteBuffer.wrap(vvd).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer x = ByteBuffer.wrap(vtx).order(ByteOrder.LITTLE_ENDIAN);
            String[] materials = materials(mdl, m, pak);
            int[] skin0 = new int[m.getInt(MDL_SKINS)];
            for (int i = 0; i < skin0.length; i++) skin0[i] = m.getShort(m.getInt(MDL_SKINS + 8) + i * 2);
            int[] order = vertexOrder(v);
            int dataStart = v.getInt(VVD_DATA);
            int parts = Math.min(m.getInt(MDL_BODYPARTS), x.getInt(VTX_BODYPARTS));
            for (int bp = 0; bp < parts; bp++) {
                int mPart = m.getInt(MDL_BODYPARTS + 4) + bp * MDL_BODYPART_SIZE;
                int xPart = x.getInt(VTX_BODYPARTS + 4) + bp * VTX_PART;
                int models = Math.min(m.getInt(mPart + 4), x.getInt(xPart));
                for (int mo = 0; mo < models; mo++) {
                    int mModel = mPart + m.getInt(mPart + 12) + mo * MDL_MODEL_SIZE;
                    int xModel = xPart + x.getInt(xPart + 4) + mo * VTX_MODEL;
                    int xLod = xModel + x.getInt(xModel + 4);
                    int modelFirst = m.getInt(mModel + MODEL_VERTEX_INDEX) / VVD_VERTEX;
                    int meshes = Math.min(m.getInt(mModel + MODEL_MESHES), x.getInt(xLod));
                    for (int me = 0; me < meshes; me++) {
                        int mMesh = mModel + m.getInt(mModel + MODEL_MESHES + 4) + me * MDL_MESH_SIZE;
                        int xMesh = xLod + x.getInt(xLod + 4) + me * VTX_MESH;
                        int ref = m.getInt(mMesh);
                        int tex = ref >= 0 && ref < skin0.length ? skin0[ref] : ref;
                        String material = tex >= 0 && tex < materials.length ? materials[tex] : "";
                        int meshFirst = modelFirst + m.getInt(mMesh + MESH_VERTEX_OFFSET);
                        int groups = x.getInt(xMesh);
                        for (int g = 0; g < groups; g++) {
                            int grp = xMesh + x.getInt(xMesh + 4) + g * VTX_GROUP;
                            int verts = grp + x.getInt(grp + 4), indices = grp + x.getInt(grp + 12), count = x.getInt(grp + 8);
                            for (int i = 0; i + 2 < count; i += 3) {
                                V3[] pts = new V3[3];
                                double[][] uv = new double[3][];
                                for (int c = 0; c < 3; c++) {
                                    int local = Short.toUnsignedInt(x.getShort(indices + (i + c) * 2));
                                    int id = meshFirst + Short.toUnsignedInt(x.getShort(verts + local * VTX_VERTEX + VTX_ORIG_ID));
                                    int at = dataStart + order[id] * VVD_VERTEX;
                                    pts[c] = new V3(v.getFloat(at + VVD_POS), v.getFloat(at + VVD_POS + 4), v.getFloat(at + VVD_POS + 8));
                                    uv[c] = new double[] {v.getFloat(at + VVD_UV), v.getFloat(at + VVD_UV + 4)};
                                }
                                out.add(new Triangle(pts, uv, material));
                            }
                        }
                    }
                }
            }
        } catch (RuntimeException bad) {
            // Unreadable render mesh: the hulls stay, drawn nowhere (collision only).
            return new ArrayList<>();
        }
        return out;
    }

    /** LOD 0's vertex i is the .vvd's vertex order[i] (fixups reorder; none: the identity). */
    private static int[] vertexOrder(ByteBuffer v) {
        int n = v.getInt(VVD_LOD0_COUNT), fixups = v.getInt(VVD_FIXUPS), table = v.getInt(VVD_FIXUPS + 4);
        int[] order = new int[n];
        if (fixups == 0) {
            for (int i = 0; i < n; i++) order[i] = i;
            return order;
        }
        int k = 0;
        for (int f = 0; f < fixups; f++) {
            int at = table + f * VVD_FIXUP_SIZE;
            int src = v.getInt(at + 4), count = v.getInt(at + 8);
            for (int i = 0; i < count && k < n; i++) order[k++] = src + i;
        }
        return order;
    }

    /** Each texture's material path under materials/ (without .vmt): the first cd path the pakfile has it in. */
    private static String[] materials(byte[] mdl, ByteBuffer m, Map<String, byte[]> pak) {
        int n = m.getInt(MDL_TEXTURES), table = m.getInt(MDL_TEXTURES + 4);
        int cds = m.getInt(MDL_CDTEXTURES), cdTable = m.getInt(MDL_CDTEXTURES + 4);
        String[] out = new String[n];
        for (int i = 0; i < n; i++) {
            int t = table + i * MDL_TEXTURE_SIZE;
            String name = cString(mdl, t + m.getInt(t), mdl.length).toLowerCase(Locale.ROOT).replace('\\', '/');
            String found = name;
            for (int c = 0; c < cds; c++) {
                String cd = cString(mdl, m.getInt(cdTable + c * 4), mdl.length).toLowerCase(Locale.ROOT).replace('\\', '/');
                if (!cd.isEmpty() && !cd.endsWith("/")) cd += "/";
                if (pak.containsKey("materials/" + cd + name + ".vmt")) {
                    found = cd + name;
                    break;
                }
                if (c == 0) found = cd + name;
            }
            out[i] = found;
        }
        return out;
    }

    /** The hull of one placed piece, each side textured from the render triangle lying on it (nodraw if none). */
    private static BspReader.RawBrush brush(List<V3> points, List<Triangle> tris) {
        Brush hull = Brush.hull(0, 0, 0, points);
        if (hull == null) return null;
        List<BspReader.Side> sides = new ArrayList<>();
        for (Brush.Face f : hull.faces()) {
            double d = f.normal().dot(f.points().get(0));
            Triangle on = null;
            double best = MIN_TRIANGLE_AREA;
            for (Triangle t : tris) {
                V3 n = t.p[1].sub(t.p[0]).cross(t.p[2].sub(t.p[0]));
                double area = n.length() / 2;
                // Source winds render triangles clockwise (their cross product points in): either way round.
                if (area <= best || Math.abs(n.mul(1 / (2 * area)).dot(f.normal())) < SAME_NORMAL) continue;
                boolean flat = true;
                for (V3 c : t.p) flat &= Math.abs(f.normal().dot(c) - d) <= ON_FACE;
                if (!flat) continue;
                on = t;
                best = area;
            }
            V3 n = f.normal();
            if (on == null) {
                sides.add(new BspReader.Side(n.x, n.y, n.z, d, NODRAW, BspReader.SURF_NODRAW, false));
            } else {
                sides.add(new BspReader.Side(n.x, n.y, n.z, d, on.material, 0, false, BspReader.NO_COLOR, mapping(on)));
            }
        }
        return new BspReader.RawBrush(BspReader.CONTENTS_SOLID, sides, 0);
    }

    private static final String NODRAW = "TOOLS/TOOLSNODRAW";

    /** Texture vectors (in 0-1 units: width and height 1) that give the triangle's corners their texture coordinates. */
    private static BspReader.TexVecs mapping(Triangle t) {
        V3 e1 = t.p[1].sub(t.p[0]), e2 = t.p[2].sub(t.p[0]);
        double a = e1.dot(e1), b = e1.dot(e2), c = e2.dot(e2), det = a * c - b * b;
        double[][] vecs = new double[2][];
        for (int k = 0; k < 2; k++) {
            double du1 = t.uv[1][k] - t.uv[0][k], du2 = t.uv[2][k] - t.uv[0][k];
            // s = x e1 + y e2 in the triangle's plane, with s·e1 = du1 and s·e2 = du2.
            double x = (du1 * c - du2 * b) / det, y = (du2 * a - du1 * b) / det;
            V3 s = e1.mul(x).add(e2.mul(y));
            vecs[k] = new double[] {s.x, s.y, s.z, t.uv[0][k] - s.dot(t.p[0])};
        }
        return new BspReader.TexVecs(vecs[0], vecs[1], 1, 1);
    }

    /** Source's angle matrix (pitch, yaw, roll in degrees): columns forward, left, up. */
    static double[][] turn(double pitchDeg, double yawDeg, double rollDeg) {
        double cp = Math.cos(Math.toRadians(pitchDeg)), sp = Math.sin(Math.toRadians(pitchDeg));
        double cy = Math.cos(Math.toRadians(yawDeg)), sy = Math.sin(Math.toRadians(yawDeg));
        double cr = Math.cos(Math.toRadians(rollDeg)), sr = Math.sin(Math.toRadians(rollDeg));
        return new double[][] {
            {cp * cy, sr * sp * cy - cr * sy, cr * sp * cy + sr * sy},
            {cp * sy, sr * sp * sy + cr * cy, cr * sp * sy - sr * cy},
            {-sp, sr * cp, cr * cp}};
    }

    private static V3 place(V3 p, double[][] m, double[] o) {
        return new V3(m[0][0] * p.x + m[0][1] * p.y + m[0][2] * p.z + o[0], m[1][0] * p.x + m[1][1] * p.y + m[1][2] * p.z + o[1],
            m[2][0] * p.x + m[2][1] * p.y + m[2][2] * p.z + o[2]);
    }

    private static String cString(byte[] b, int at, int max) {
        int end = at;
        while (end < b.length && end < at + max && b[end] != 0) end++;
        return new String(b, at, end - at, java.nio.charset.StandardCharsets.US_ASCII).trim();
    }
}
