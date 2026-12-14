package net.martipops.surf.core.bsp;

import java.util.ArrayList;
import java.util.List;

/**
 * Displacements (sculpted terrain) as collision brushes, in Source axes. A displacement is a grid of
 * (2^power + 1)^2 points over a four-sided base face. Each point is the face's point plus its offset vector times its
 * distance (CDispVert). Source collides with its triangles (CDispCollTree). Here each triangle becomes a thin convex
 * prism (a RawBrush): the top is the triangle's own plane, with the face's texture, and three nodraw sides stand on
 * its edges, with a nodraw bottom THICKNESS units below. Brush.fromPlanes then adds the bevels a box trace needs. Where
 * a grid cell's two triangles are coplanar they make one prism, and a flat displacement makes one prism for the face.
 *
 * <p>The grid follows the SDK's CCoreDispInfo: corners from the one nearest the displacement's start position,
 * in the face's winding; row v runs from corner 0 + v (corner 1 - corner 0) / (n - 1) to corner 3 + v (corner 2 -
 * corner 3) / (n - 1), with point (v, u) at index v n + u. The diagonal alternates by the cell's index parity, as
 * Source's collision triangles do. The base brush is not solid in a compiled map (vbsp removes it).
 */
public final class Displacements {
    /** How far each prism reaches below its triangle, units. */
    static final double THICKNESS = 4;
    /** Points within this distance of a plane are on it, units (Hammer snaps to far coarser than this). */
    static final double FLAT_EPS = 0.01;
    /** Triangles with less area than this are skipped, square units. */
    static final double MIN_AREA = 1e-4;
    /** The texture the hidden sides carry. */
    static final String NODRAW = "TOOLS/TOOLSNODRAW";

    private Displacements() {}

    /**
     * The prisms for one displacement. corners: the base face's 4 points in winding order. start: its start position.
     * offsets: n * n * 3 floats (the vectors already times their distances). up: the face's outward normal.
     * top: the face's side (texture, flags, colour, mapping); its plane is replaced per prism.
     */
    public static List<BspReader.RawBrush> build(double[][] corners, double[] start, int power, double[] offsets, double[] up,
                                                 BspReader.Side top, int contents) {
        int n = (1 << power) + 1;
        if (corners.length != 4 || offsets.length < n * n * 3) return List.of();
        int first = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            double d = dist2(corners[i], start);
            if (d < best) { best = d; first = i; }
        }
        double[][] c = new double[4][];
        for (int i = 0; i < 4; i++) c[i] = corners[(first + i) % 4];
        double[][] p = new double[n * n][];
        for (int v = 0; v < n; v++) {
            double t = (double) v / (n - 1);
            double[] left = lerp(c[0], c[1], t), right = lerp(c[3], c[2], t);
            for (int u = 0; u < n; u++) {
                double[] q = lerp(left, right, (double) u / (n - 1));
                int k = v * n + u;
                p[k] = new double[] {q[0] + offsets[k * 3], q[1] + offsets[k * 3 + 1], q[2] + offsets[k * 3 + 2]};
            }
        }
        List<BspReader.RawBrush> out = new ArrayList<>();
        if (flat(p, c, up)) {
            addPrism(out, new double[][] {c[0], c[1], c[2], c[3]}, up, top, contents);
            return out;
        }
        for (int v = 0; v < n - 1; v++) {
            for (int u = 0; u < n - 1; u++) {
                int k = v * n + u;
                double[] a = p[k], b = p[k + n], cc = p[k + n + 1], d = p[k + 1];
                double[][] t1, t2;
                if (k % 2 == 1) {
                    t1 = new double[][] {a, b, d};
                    t2 = new double[][] {d, b, cc};
                } else {
                    t1 = new double[][] {a, b, cc};
                    t2 = new double[][] {a, cc, d};
                }
                double[] n1 = normal(t1, up), n2 = normal(t2, up);
                if (n1 != null && n2 != null && dot(n1, n2) > 1 - 1e-9 && Math.abs(dot(n1, sub(t2[0], t1[0]))) < FLAT_EPS
                    && Math.abs(dot(n1, sub(k % 2 == 1 ? cc : d, t1[0]))) < FLAT_EPS && convex(new double[][] {a, b, cc, d}, n1)) {
                    addPrism(out, new double[][] {a, b, cc, d}, up, top, contents);
                } else {
                    addPrism(out, t1, up, top, contents);
                    addPrism(out, t2, up, top, contents);
                }
            }
        }
        return out;
    }

    /** Whether a planar polygon with normal n turns the same way at every corner. */
    private static boolean convex(double[][] poly, double[] n) {
        int sign = 0;
        for (int i = 0; i < poly.length; i++) {
            double[] a = poly[i], b = poly[(i + 1) % poly.length], c = poly[(i + 2) % poly.length];
            double s = dot(cross(sub(b, a), sub(c, b)), n);
            if (Math.abs(s) < MIN_AREA) return false;
            int sg = s > 0 ? 1 : -1;
            if (sign != 0 && sg != sign) return false;
            sign = sg;
        }
        return true;
    }

    /** Whether every point lies on the base face's plane. */
    private static boolean flat(double[][] p, double[][] c, double[] up) {
        double[] n = normal(new double[][] {c[0], c[1], c[2]}, up);
        if (n == null) return false;
        for (double[] q : p) if (Math.abs(dot(n, sub(q, c[0]))) > FLAT_EPS) return false;
        for (double[] q : c) if (Math.abs(dot(n, sub(q, c[0]))) > FLAT_EPS) return false;
        return true;
    }

    /** One prism over a convex planar polygon (3 or 4 points, any winding), its top facing up's side. */
    private static void addPrism(List<BspReader.RawBrush> out, double[][] poly, double[] up, BspReader.Side top, int contents) {
        double[] n = normal(poly, up);
        if (n == null) return;
        List<BspReader.Side> sides = new ArrayList<>(poly.length + 2);
        double d = dot(n, poly[0]);
        sides.add(new BspReader.Side(n[0], n[1], n[2], d, top.texture(), top.flags(), false, top.rgb(), top.tex()));
        sides.add(hidden(-n[0], -n[1], -n[2], THICKNESS - d));
        double[] centre = new double[3];
        for (double[] q : poly) for (int i = 0; i < 3; i++) centre[i] += q[i] / poly.length;
        for (int i = 0; i < poly.length; i++) {
            double[] a = poly[i], b = poly[(i + 1) % poly.length];
            double[] m = cross(sub(b, a), n);
            double len = Math.sqrt(dot(m, m));
            if (len == 0) return;
            for (int k = 0; k < 3; k++) m[k] /= len;
            if (dot(m, sub(centre, a)) > 0) for (int k = 0; k < 3; k++) m[k] = -m[k];
            sides.add(hidden(m[0], m[1], m[2], dot(m, a)));
        }
        out.add(new BspReader.RawBrush(contents, sides));
    }

    private static BspReader.Side hidden(double x, double y, double z, double d) {
        return new BspReader.Side(x, y, z, d, NODRAW, BspReader.SURF_NODRAW, false);
    }

    /** The polygon's unit normal (from its first three points), turned to up's side; null if degenerate. */
    static double[] normal(double[][] poly, double[] up) {
        double[] n = cross(sub(poly[1], poly[0]), sub(poly[2], poly[0]));
        double len = Math.sqrt(dot(n, n));
        if (len * 0.5 < MIN_AREA) return null;
        for (int k = 0; k < 3; k++) n[k] /= len;
        if (dot(n, up) < 0) for (int k = 0; k < 3; k++) n[k] = -n[k];
        return n;
    }

    private static double[] lerp(double[] a, double[] b, double t) {
        return new double[] {a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t};
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    private static double dist2(double[] a, double[] b) {
        double[] d = sub(a, b);
        return dot(d, d);
    }
}
