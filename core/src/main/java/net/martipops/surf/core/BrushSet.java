package net.martipops.surf.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The brushes of one dimension, with a grid index for box queries. Not thread-safe: one side's thread owns it.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 11 (grid index).
 */
public final class BrushSet {
    /** Grid cell size in blocks. */
    private static final int CELL = 16;
    /** A brush spanning more cells than this per axis goes on the "big" list instead of the grid. */
    private static final int MAX_CELLS_PER_AXIS = 64;
    /** The most brushes a saved set holds (decode refuses more): a dimension's placements stay under it (PlacementBudget). */
    public static final int MAX_BRUSHES = 1_000_000;
    /** 2 adds each side's colour (a flag byte, then one int per side if set); 1 still reads. */
    /** 4: as 3, then per brush whether it is solid (a func_illusionary isn't). Older formats read as all solid. */
    private static final int FORMAT = 4;
    /** 3: a material name table first, and per brush optional side textures (name index, s and t, size). */
    private static final int FORMAT_TEXTURES = 3;
    /** 2: side colours, no textures. */
    private static final int FORMAT_COLORS = 2;
    private static final int FORMAT_PLAIN = 1;
    private static final int NO_TEXTURE = -1;
    private static final int TEX_VEC = 4;

    private final Map<Long, Brush> brushes = new LinkedHashMap<>();
    private final Map<Long, List<Brush>> grid = new HashMap<>();
    private final List<Brush> big = new ArrayList<>();
    private int version;
    private int stamp;
    private final Map<Long, Integer> seen = new HashMap<>();

    public int size() { return brushes.size(); }
    public Collection<Brush> all() { return brushes.values(); }
    public Brush get(long id) { return brushes.get(id); }
    /** Changes whenever a brush is added or removed. */
    public int version() { return version; }

    public void add(Brush b) {
        remove(b.id);
        brushes.put(b.id, b);
        if (spans(b) > MAX_CELLS_PER_AXIS) {
            big.add(b);
        } else {
            forCells(b, key -> grid.computeIfAbsent(key, k -> new ArrayList<>()).add(b));
        }
        version++;
    }

    public Brush remove(long id) {
        Brush b = brushes.remove(id);
        if (b == null) return null;
        if (!big.remove(b)) {
            forCells(b, key -> {
                List<Brush> l = grid.get(key);
                if (l != null) {
                    l.remove(b);
                    if (l.isEmpty()) grid.remove(key);
                }
            });
        }
        version++;
        return b;
    }

    public void clear() {
        brushes.clear();
        grid.clear();
        big.clear();
        version++;
    }

    public long maxId() {
        long m = 0;
        for (long id : brushes.keySet()) m = Math.max(m, id);
        return m;
    }

    public int maxGroup() {
        int m = 0;
        for (Brush b : brushes.values()) m = Math.max(m, b.group);
        return m;
    }

    /** Each brush whose bounds touch the box, once. */
    public void query(double x0, double y0, double z0, double x1, double y1, double z1, Consumer<Brush> out) {
        stamp++;
        for (Brush b : big) {
            if (overlaps(b, x0, y0, z0, x1, y1, z1)) out.accept(b);
        }
        int cx0 = cell(x0), cy0 = cell(y0), cz0 = cell(z0), cx1 = cell(x1), cy1 = cell(y1), cz1 = cell(z1);
        if ((long) (cx1 - cx0 + 1) * (cy1 - cy0 + 1) * (cz1 - cz0 + 1) > 4096) {
            for (Brush b : brushes.values()) if (overlaps(b, x0, y0, z0, x1, y1, z1)) out.accept(b);
            return;
        }
        for (int cx = cx0; cx <= cx1; cx++) {
            for (int cy = cy0; cy <= cy1; cy++) {
                for (int cz = cz0; cz <= cz1; cz++) {
                    List<Brush> l = grid.get(key(cx, cy, cz));
                    if (l == null) continue;
                    for (Brush b : l) {
                        Integer last = seen.put(b.id, stamp);
                        if (last != null && last == stamp) continue;
                        if (overlaps(b, x0, y0, z0, x1, y1, z1)) out.accept(b);
                    }
                }
            }
        }
    }

    /** The nearest brush the ray hits within maxDist, or null. */
    public Brush raycast(V3 from, V3 dir, double maxDist) {
        return (Brush) nearestHit(from, dir, maxDist)[0];
    }

    /** The distance to the nearest brush the ray hits within maxDist, or -1. */
    public double raycastDistance(V3 from, V3 dir, double maxDist) {
        Object[] hit = nearestHit(from, dir, maxDist);
        return hit[0] == null ? -1 : (double) hit[1];
    }

    /** {brush or null, distance}. */
    private Object[] nearestHit(V3 from, V3 dir, double maxDist) {
        V3 to = from.addScaled(dir, maxDist);
        Object[] best = {null, Double.MAX_VALUE};
        query(Math.min(from.x, to.x), Math.min(from.y, to.y), Math.min(from.z, to.z),
            Math.max(from.x, to.x), Math.max(from.y, to.y), Math.max(from.z, to.z), b -> {
                double t = b.raycast(from, dir, maxDist);
                if (t >= 0 && t < (double) best[1]) {
                    best[0] = b;
                    best[1] = t;
                }
            });
        return best;
    }

    // --- encoding, shared by saves and the network ---

    public static byte[] encode(Collection<Brush> list) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(FORMAT);
            Map<String, Integer> names = new LinkedHashMap<>();
            for (Brush b : list) {
                for (int k = 0; b.textured() && k < b.sides.length / 4; k++) {
                    Brush.SideTexture t = b.sideTexture(k);
                    if (t != null) names.putIfAbsent(t.material(), names.size());
                }
            }
            out.writeInt(names.size());
            for (String n : names.keySet()) out.writeUTF(n);
            out.writeInt(list.size());
            for (Brush b : list) {
                out.writeLong(b.id);
                out.writeInt(b.group);
                out.writeInt(b.color);
                out.writeShort(b.sides.length / 4);
                for (double v : b.sides) out.writeDouble(v);
                int[] sc = b.sideColors();
                out.writeBoolean(sc != null);
                if (sc != null) for (int c : sc) out.writeInt(c);
                out.writeBoolean(b.textured());
                for (int k = 0; b.textured() && k < b.sides.length / 4; k++) {
                    Brush.SideTexture t = b.sideTexture(k);
                    out.writeInt(t == null ? NO_TEXTURE : names.get(t.material()));
                    if (t == null) continue;
                    for (double v : t.s()) out.writeDouble(v);
                    for (double v : t.t()) out.writeDouble(v);
                    out.writeInt(t.width());
                    out.writeInt(t.height());
                }
                out.writeBoolean(b.solid);
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The brushes encoded in pieces of at most maxBytes each (a packet's cap), in order: a piece over the cap is
     * halved until it fits. A single brush over the cap is still sent alone (it can't be split).
     */
    public static List<byte[]> encodeChunks(List<Brush> list, int maxBytes) {
        List<byte[]> out = new ArrayList<>();
        encodeInto(list, maxBytes, out);
        return out;
    }

    private static void encodeInto(List<Brush> list, int maxBytes, List<byte[]> out) {
        byte[] all = encode(list);
        if (all.length <= maxBytes || list.size() <= 1) {
            out.add(all);
            return;
        }
        int half = list.size() / 2;
        encodeInto(list.subList(0, half), maxBytes, out);
        encodeInto(list.subList(half, list.size()), maxBytes, out);
    }

    /** The brushes in the bytes; one that bounds no volume is skipped. */
    public static List<Brush> decode(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int format = in.readInt();
        if (format != FORMAT && format != FORMAT_TEXTURES && format != FORMAT_COLORS && format != FORMAT_PLAIN) {
            throw new IOException("unknown brush format " + format);
        }
        boolean textures = format == FORMAT || format == FORMAT_TEXTURES;
        String[] names = new String[0];
        if (textures) {
            int count = in.readInt();
            if (count < 0 || count > 1_000_000) throw new IOException("bad material count " + count);
            names = new String[count];
            for (int i = 0; i < count; i++) names[i] = in.readUTF();
        }
        int n = in.readInt();
        if (n < 0 || n > MAX_BRUSHES) throw new IOException("bad brush count " + n);
        List<Brush> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long id = in.readLong();
            int group = in.readInt();
            int color = in.readInt();
            int planes = in.readShort();
            if (planes < 4 || planes > 256) throw new IOException("bad plane count " + planes);
            double[] p = new double[planes * 4];
            for (int k = 0; k < p.length; k++) p[k] = in.readDouble();
            int[] sc = null;
            if (format != FORMAT_PLAIN && in.readBoolean()) {
                sc = new int[planes];
                for (int k = 0; k < planes; k++) sc[k] = in.readInt();
            }
            Brush.SideTexture[] st = null;
            if (textures && in.readBoolean()) {
                st = new Brush.SideTexture[planes];
                for (int k = 0; k < planes; k++) {
                    int name = in.readInt();
                    if (name == NO_TEXTURE) continue;
                    if (name < 0 || name >= names.length) throw new IOException("bad material index " + name);
                    double[] s = new double[TEX_VEC], t = new double[TEX_VEC];
                    for (int j = 0; j < TEX_VEC; j++) s[j] = in.readDouble();
                    for (int j = 0; j < TEX_VEC; j++) t[j] = in.readDouble();
                    st[k] = new Brush.SideTexture(names[name], s, t, in.readInt(), in.readInt());
                }
            }
            boolean solid = format != FORMAT || in.readBoolean();
            Brush b = Brush.fromPlanes(id, group, color, p, sc, st);
            if (b != null) out.add(b.withSolid(solid));
        }
        return out;
    }

    private static int spans(Brush b) {
        return Math.max(cell(b.maxX) - cell(b.minX), Math.max(cell(b.maxY) - cell(b.minY), cell(b.maxZ) - cell(b.minZ))) + 1;
    }

    private static void forCells(Brush b, java.util.function.LongConsumer f) {
        for (int cx = cell(b.minX); cx <= cell(b.maxX); cx++) {
            for (int cy = cell(b.minY); cy <= cell(b.maxY); cy++) {
                for (int cz = cell(b.minZ); cz <= cell(b.maxZ); cz++) f.accept(key(cx, cy, cz));
            }
        }
    }

    private static boolean overlaps(Brush b, double x0, double y0, double z0, double x1, double y1, double z1) {
        return b.maxX >= x0 && b.minX <= x1 && b.maxY >= y0 && b.minY <= y1 && b.maxZ >= z0 && b.minZ <= z1;
    }

    private static int cell(double v) {
        return (int) Math.floor(v / CELL);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }
}
