package net.martipops.surf.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Things a map shows but nobody touches: its static props' triangles (signs, lamps, statues), drawn as a mesh, not
 * brushes, so they cost no collision, face culling or brush memory. One Decor holds one map's (group's) triangles in
 * Minecraft coordinates: three corners each, counter-clockwise seen from the front (the side drawn), with texture
 * coordinates in texture widths (0 to 1 across), and a material each (a map material, drawn with the map's
 * textures). Immutable.
 */
public final class Decor {
    /** Floats per triangle: corners (x, y, z three times), texture coordinates (u, v three times). */
    public static final int XYZ = 9, UV = 6;
    /** The most triangles one map may bring (a sanity cap on what a file or packet claims). */
    public static final int MAX_TRIANGLES = 400_000;
    private static final int FORMAT = 1;
    /** No triangles (group 0). */
    public static final Decor EMPTY = new Decor(0, new float[0], new float[0], new int[0], new String[0]);

    public final int group;
    private final float[] xyz, uv;
    private final int[] material;
    private final String[] materials;

    public Decor(int group, float[] xyz, float[] uv, int[] material, String[] materials) {
        int n = material.length;
        if (xyz.length != n * XYZ || uv.length != n * UV) throw new IllegalArgumentException("decor arrays don't agree");
        for (int m : material) if (m < 0 || m >= materials.length) throw new IllegalArgumentException("material " + m);
        this.group = group;
        this.xyz = xyz;
        this.uv = uv;
        this.material = material;
        this.materials = materials;
    }

    public int triangles() {
        return material.length;
    }

    /** Corner c (0 to 2) of triangle i. */
    public V3 corner(int i, int c) {
        int at = i * XYZ + c * 3;
        return new V3(xyz[at], xyz[at + 1], xyz[at + 2]);
    }

    public float u(int i, int c) {
        return uv[i * UV + c * 2];
    }

    public float v(int i, int c) {
        return uv[i * UV + c * 2 + 1];
    }

    public String material(int i) {
        return materials[material[i]];
    }

    /** The same triangles as another group. */
    public Decor withGroup(int g) {
        return new Decor(g, xyz, uv, material, materials);
    }

    /** Turned by quarter turns about a point, as Brush.turned turns brushes (so decor stays on its map). */
    public Decor turned(int quarters, V3 about) {
        float[] out = new float[xyz.length];
        for (int k = 0; k < xyz.length; k += 3) {
            V3 p = Brush.turn(new V3(xyz[k], xyz[k + 1], xyz[k + 2]), quarters, about);
            out[k] = (float) p.x;
            out[k + 1] = (float) p.y;
            out[k + 2] = (float) p.z;
        }
        return new Decor(group, out, uv, material, materials);
    }

    /** Builds a Decor a triangle at a time. */
    public static final class Builder {
        private final List<float[]> corners = new ArrayList<>();
        private final List<float[]> uvs = new ArrayList<>();
        private final List<Integer> mats = new ArrayList<>();
        private final Map<String, Integer> names = new LinkedHashMap<>();

        /** A triangle: corners a, b, c counter-clockwise seen from the side drawn; uv as u, v per corner. */
        public Builder add(V3 a, V3 b, V3 c, float[] uv, String mat) {
            corners.add(new float[] {(float) a.x, (float) a.y, (float) a.z, (float) b.x, (float) b.y, (float) b.z, (float) c.x, (float) c.y, (float) c.z});
            uvs.add(uv.clone());
            mats.add(names.computeIfAbsent(mat, k -> names.size()));
            return this;
        }

        public int size() {
            return mats.size();
        }

        public Decor build(int group) {
            int n = mats.size();
            float[] xyz = new float[n * XYZ], uv = new float[n * UV];
            int[] m = new int[n];
            for (int i = 0; i < n; i++) {
                System.arraycopy(corners.get(i), 0, xyz, i * XYZ, XYZ);
                System.arraycopy(uvs.get(i), 0, uv, i * UV, UV);
                m[i] = mats.get(i);
            }
            return new Decor(group, xyz, uv, m, names.keySet().toArray(new String[0]));
        }
    }

    // --- encoding, shared by saves and the network ---

    public static byte[] encode(Collection<Decor> list) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(FORMAT);
            out.writeInt(list.size());
            for (Decor d : list) {
                out.writeInt(d.group);
                out.writeInt(d.materials.length);
                for (String s : d.materials) out.writeUTF(s);
                out.writeInt(d.triangles());
                for (float f : d.xyz) out.writeFloat(f);
                for (float f : d.uv) out.writeFloat(f);
                for (int m : d.material) out.writeInt(m);
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static List<Decor> decode(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != FORMAT) throw new IOException("unknown decor format");
        int count = in.readInt();
        if (count < 0 || count > MAX_TRIANGLES) throw new IOException("bad decor count " + count);
        List<Decor> out = new ArrayList<>(count);
        for (int k = 0; k < count; k++) {
            int group = in.readInt();
            int names = in.readInt();
            if (names < 0 || names > MAX_TRIANGLES) throw new IOException("bad material count " + names);
            String[] materials = new String[names];
            for (int i = 0; i < names; i++) materials[i] = in.readUTF();
            int n = in.readInt();
            if (n < 0 || n > MAX_TRIANGLES) throw new IOException("bad triangle count " + n);
            float[] xyz = new float[n * XYZ], uv = new float[n * UV];
            int[] m = new int[n];
            for (int i = 0; i < xyz.length; i++) xyz[i] = in.readFloat();
            for (int i = 0; i < uv.length; i++) uv[i] = in.readFloat();
            for (int i = 0; i < n; i++) m[i] = in.readInt();
            try {
                out.add(new Decor(group, xyz, uv, m, materials));
            } catch (IllegalArgumentException e) {
                throw new IOException(e.getMessage());
            }
        }
        return out;
    }

    /**
     * Decor split into pieces of at most this many triangles each (a packet's share), in order; each piece keeps its
     * group and the materials it uses.
     */
    public static List<Decor> pieces(Collection<Decor> list, int maxTriangles) {
        List<Decor> out = new ArrayList<>();
        for (Decor d : list) {
            for (int from = 0; from < d.triangles(); from += maxTriangles) {
                int to = Math.min(d.triangles(), from + maxTriangles);
                Builder b = new Builder();
                for (int i = from; i < to; i++) {
                    float[] uv = new float[UV];
                    System.arraycopy(d.uv, i * UV, uv, 0, UV);
                    b.add(d.corner(i, 0), d.corner(i, 1), d.corner(i, 2), uv, d.material(i));
                }
                out.add(b.build(d.group));
            }
        }
        return out;
    }
}
