package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A convex solid: the points p with n·p <= d for every plane. Stored in world block coordinates (Minecraft axes),
 * so changing the movement scale never moves a ramp.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 11 (sides, axial bevels, missing edge bevels).
 */
public final class Brush {
    /** Planes closer than this (in normal and distance) are the same plane. */
    private static final double SAME_PLANE_EPS = 1e-5;
    /** A point this close to a plane lies on it. */
    private static final double ON_PLANE_EPS = 5e-4;

    public final long id;
    /** 0 for hand-built brushes; an imported map's brushes share their own group number. */
    public final int group;
    /** 0xRRGGBB. */
    public final int color;
    /** The brush's own sides, nx, ny, nz, d per plane: what is saved and drawn. */
    public final double[] sides;
    /**
     * Sides plus bevel planes, for box traces: the axial planes, and each edge crossed with each axis. With them the
     * pushed-out planes are exactly the faces of brush + box (a Minkowski sum), so there are no invisible walls past
     * slanted edges. See docs/physics.md section 11.
     */
    final double[] collision;
    public final double minX, minY, minZ, maxX, maxY, maxZ;
    private final List<V3> vertices;

    /**
     * Per side (as in sides), its own colour 0xAARRGGBB: alpha 0 is a side that is solid but not drawn (a map's
     * nodraw, clip or sky faces). Null: every side drawn in color.
     */
    private final int[] sideColors;
    /** Per side, its texture from an imported map (entries may be null), or null for none at all. */
    private final SideTexture[] sideTextures;

    /**
     * A side's texture: the map's material name and its mapping in world space (blocks), u = (s·p + s[3]) / width,
     * v = (t·p + t[3]) / height. Drawn only where the client has the game's own files (read locally, never shipped).
     */
    public record SideTexture(String material, double[] s, double[] t, int width, int height) {
        public double u(V3 p) { return (s[0] * p.x + s[1] * p.y + s[2] * p.z + s[3]) / width; }
        public double v(V3 p) { return (t[0] * p.x + t[1] * p.y + t[2] * p.z + t[3]) / height; }
    }

    /**
     * Whether players collide with it. A map's func_illusionary is drawn but not solid (surf maps show walls,
     * windows and ramp faces with it over clip brushes): imported as a brush that traces pass through.
     */
    public final boolean solid;

    private Brush(long id, int group, int color, double[] sides, List<V3> vertices, int[] sideColors, SideTexture[] sideTextures, boolean solid) {
        this.solid = solid;
        this.id = id;
        this.group = group;
        this.color = color;
        this.sides = sides;
        this.vertices = vertices;
        this.sideColors = sideColors;
        this.sideTextures = sideTextures;
        double ax = Double.POSITIVE_INFINITY, ay = ax, az = ax, bx = Double.NEGATIVE_INFINITY, by = bx, bz = bx;
        for (V3 v : vertices) {
            ax = Math.min(ax, v.x); ay = Math.min(ay, v.y); az = Math.min(az, v.z);
            bx = Math.max(bx, v.x); by = Math.max(by, v.y); bz = Math.max(bz, v.z);
        }
        minX = ax; minY = ay; minZ = az; maxX = bx; maxY = by; maxZ = bz;
        this.collision = withEdgeBevels(withAxialBevels(sides, ax, ay, az, bx, by, bz), sides, vertices);
    }

    /** A brush from planes, or null if they bound no volume. */
    public static Brush fromPlanes(long id, int group, int color, double[] planes) {
        return fromPlanes(id, group, color, planes, null);
    }

    /** As above, with each plane's own colour (planeColors[i] for plane i; see sideColors), or null. */
    public static Brush fromPlanes(long id, int group, int color, double[] planes, int[] planeColors) {
        return fromPlanes(id, group, color, planes, planeColors, null);
    }

    /** As above, with each plane's texture too (planeTextures[i] for plane i, entries may be null), or null. */
    public static Brush fromPlanes(long id, int group, int color, double[] planes, int[] planeColors, SideTexture[] planeTextures) {
        List<V3> verts = vertices(planes);
        if (verts.size() < 4) return null;
        // Keep only planes that carry a face: bevels and redundant planes drop out of the saved sides.
        List<double[]> kept = new ArrayList<>();
        List<Integer> keptColors = new ArrayList<>();
        List<SideTexture> keptTextures = new ArrayList<>();
        for (int i = 0; i < planes.length; i += 4) {
            double[] p = {planes[i], planes[i + 1], planes[i + 2], planes[i + 3]};
            int on = 0;
            for (V3 v : verts) if (Math.abs(p[0] * v.x + p[1] * v.y + p[2] * v.z - p[3]) < ON_PLANE_EPS * scaleOf(p[3])) on++;
            if (on >= 3 && !containsPlane(kept, p)) {
                kept.add(p);
                if (planeColors != null) keptColors.add(planeColors[i / 4]);
                if (planeTextures != null) keptTextures.add(planeTextures[i / 4]);
            }
        }
        if (kept.size() < 4) return null;
        double[] sides = new double[kept.size() * 4];
        for (int i = 0; i < kept.size(); i++) System.arraycopy(kept.get(i), 0, sides, i * 4, 4);
        int[] sc = null;
        if (planeColors != null) {
            sc = new int[keptColors.size()];
            for (int i = 0; i < sc.length; i++) sc[i] = keptColors.get(i);
        }
        SideTexture[] st = planeTextures == null ? null : keptTextures.toArray(new SideTexture[0]);
        return new Brush(id, group, color, sides, verts, sc, st, true);
    }

    /** Side i's texture, or null. */
    public SideTexture sideTexture(int i) {
        return sideTextures == null ? null : sideTextures[i];
    }

    /** Whether any side has a texture. */
    public boolean textured() {
        return sideTextures != null;
    }

    /** Each side's colour (0xAARRGGBB, alpha 0: not drawn), or null if every side is drawn in color. */
    public int[] sideColors() {
        return sideColors == null ? null : sideColors.clone();
    }

    /** Whether every side is drawn in color (no side colours of its own). */
    public boolean wholeInColour() {
        return sideColors == null;
    }

    /** Side i's colour, 0xAARRGGBB; alpha 0: solid but not drawn. */
    public int sideColor(int i) {
        return sideColors == null ? 0xFF000000 | color : sideColors[i];
    }

    /** The convex hull of the points as a brush, or null if they are flat or too few. */
    public static Brush hull(long id, int group, int color, List<V3> points) {
        List<double[]> planes = new ArrayList<>();
        int n = points.size();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                for (int k = j + 1; k < n; k++) {
                    V3 a = points.get(i), b = points.get(j), c = points.get(k);
                    V3 nrm = b.sub(a).cross(c.sub(a));
                    double len = nrm.length();
                    if (len < 1e-9) continue;
                    nrm = nrm.mul(1.0 / len);
                    double d = nrm.dot(a);
                    int above = 0, below = 0;
                    for (V3 p : points) {
                        double s = nrm.dot(p) - d;
                        if (s > 1e-7) above++;
                        else if (s < -1e-7) below++;
                    }
                    double[] pl;
                    if (above == 0) pl = new double[] {nrm.x, nrm.y, nrm.z, d};
                    else if (below == 0) pl = new double[] {-nrm.x, -nrm.y, -nrm.z, -d};
                    else continue;
                    if (!containsPlane(planes, pl)) planes.add(pl);
                }
            }
        }
        if (planes.size() < 4) return null;
        double[] flat = new double[planes.size() * 4];
        for (int i = 0; i < planes.size(); i++) System.arraycopy(planes.get(i), 0, flat, i * 4, 4);
        return fromPlanes(id, group, color, flat);
    }

    /**
     * A point turned by quarter turns about a vertical axis through about: each turn as Minecraft's yaw grows by 90
     * (south to west, clockwise seen from above): (x, z) to (-z, x) about it. Exact: no rounding.
     */
    public static V3 turn(V3 p, int quarters, V3 about) {
        double x = p.x - about.x, z = p.z - about.z;
        for (int i = 0; i < Math.floorMod(quarters, QUARTERS); i++) {
            double t = x;
            x = -z;
            z = t;
        }
        return new V3(about.x + x, p.y, about.z + z);
    }

    /** A direction turned the same way (no centre). */
    public static V3 turnDir(V3 d, int quarters) {
        return turn(d, quarters, V3.ZERO);
    }

    public static final int QUARTERS = 4;

    /** This brush turned by quarter turns about a vertical axis through about (see turn), its textures with it. */
    public Brush turned(int quarters, V3 about) {
        if (Math.floorMod(quarters, QUARTERS) == 0) return this;
        int n = sides.length / 4;
        double[] p = new double[sides.length];
        SideTexture[] tex = sideTextures == null ? null : new SideTexture[n];
        for (int i = 0; i < n; i++) {
            V3 nrm = new V3(sides[i * 4], sides[i * 4 + 1], sides[i * 4 + 2]), t = turnDir(nrm, quarters);
            // n·p <= d about the old point is t·p' <= d - n·a + t·a about the turned one.
            double d = sides[i * 4 + 3] - nrm.dot(about) + t.dot(about);
            p[i * 4] = t.x; p[i * 4 + 1] = t.y; p[i * 4 + 2] = t.z; p[i * 4 + 3] = d;
            if (tex != null && sideTextures[i] != null) tex[i] = turned(sideTextures[i], quarters, about);
        }
        Brush b = fromPlanes(id, group, color, p, sideColors, tex);
        return b.withSolid(solid);
    }

    private static SideTexture turned(SideTexture t, int quarters, V3 about) {
        return new SideTexture(t.material(), turnedAxis(t.s(), quarters, about), turnedAxis(t.t(), quarters, about), t.width(), t.height());
    }

    /** A texture axis (a·p + a[3]) for turned points: the same value at the turned point. */
    private static double[] turnedAxis(double[] a, int quarters, V3 about) {
        V3 v = new V3(a[0], a[1], a[2]), t = turnDir(v, quarters);
        return new double[] {t.x, t.y, t.z, a[3] + v.dot(about) - t.dot(about)};
    }

    /** An axis-aligned box. */
    public static Brush box(long id, int group, int color, double x0, double y0, double z0, double x1, double y1, double z1) {
        return fromPlanes(id, group, color, new double[] {
            1, 0, 0, x1, -1, 0, 0, -x0, 0, 1, 0, y1, 0, -1, 0, -y0, 0, 0, 1, z1, 0, 0, -1, -z0});
    }

    public List<V3> vertices() { return vertices; }

    /** Each side's polygon, counter-clockwise seen from outside. */
    /**
     * Its faces, worked out once (a brush never changes): FaceCull and the renderer ask for a brush's faces over and
     * over (each hider's, for every face near it), and working them out each time was most of a big map's cull.
     */
    public List<Face> faces() {
        List<Face> f = faces;
        if (f == null) {
            f = computeFaces();
            faces = f;
        }
        return f;
    }

    /** Immutable once made, so a thread that sees it sees it whole. */
    private List<Face> faces;

    private List<Face> computeFaces() {
        List<Face> out = new ArrayList<>();
        for (int i = 0; i < sides.length; i += 4) {
            V3 n = new V3(sides[i], sides[i + 1], sides[i + 2]);
            double d = sides[i + 3];
            List<V3> on = new ArrayList<>();
            for (V3 v : vertices) if (Math.abs(n.dot(v) - d) < ON_PLANE_EPS * scaleOf(d)) on.add(v);
            if (on.size() < 3) continue;
            V3 c = V3.ZERO;
            for (V3 v : on) c = c.add(v);
            final V3 centre = c.mul(1.0 / on.size());
            V3 u = (Math.abs(n.y) < 0.9 ? V3.UP : new V3(1, 0, 0)).cross(n).normalized();
            V3 w = n.cross(u);
            on.sort((p, q) -> Double.compare(
                Math.atan2(p.sub(centre).dot(w), p.sub(centre).dot(u)),
                Math.atan2(q.sub(centre).dot(w), q.sub(centre).dot(u))));
            out.add(new Face(n, List.copyOf(on), sideColor(i / 4), sideTexture(i / 4)));
        }
        return List.copyOf(out);
    }

    /** One side's outline, colour (0xAARRGGBB; alpha 0: not drawn) and texture (or null). */
    public record Face(V3 normal, List<V3> points, int argb, SideTexture texture) {
        public boolean drawn() { return (argb >>> 24) != 0; }
    }

    /** The point is inside (or on) the brush. */
    public boolean contains(V3 p, double margin) {
        for (int i = 0; i < sides.length; i += 4) {
            if (sides[i] * p.x + sides[i + 1] * p.y + sides[i + 2] * p.z - sides[i + 3] > margin) return false;
        }
        return true;
    }

    /** The distance along the ray to the brush's surface, or -1 if it misses (a starting point inside is 0). */
    public double raycast(V3 from, V3 dir, double maxDist) {
        double enter = 0, leave = maxDist;
        for (int i = 0; i < sides.length; i += 4) {
            double dn = sides[i] * dir.x + sides[i + 1] * dir.y + sides[i + 2] * dir.z;
            double dist = sides[i + 3] - (sides[i] * from.x + sides[i + 1] * from.y + sides[i + 2] * from.z);
            if (Math.abs(dn) < 1e-12) {
                if (dist < 0) return -1;
                continue;
            }
            double t = dist / dn;
            if (dn < 0) enter = Math.max(enter, t);
            else leave = Math.min(leave, t);
            if (enter > leave) return -1;
        }
        return enter;
    }

    public Brush withId(long newId, int newGroup) {
        return new Brush(newId, newGroup, color, sides, vertices, sideColors, sideTextures, solid);
    }

    /** This brush with each side's colour (see sideColors; alpha 0 hides a side), or null for all in color. */
    public Brush withSideColors(int[] colors) {
        if (colors != null && colors.length != sides.length / 4) throw new IllegalArgumentException("one colour per side");
        return new Brush(id, group, color, sides, vertices, colors == null ? null : colors.clone(), sideTextures, solid);
    }

    /** UV units per block for withMaterial: one texture repeat a block, as blocks are. */
    private static final int ONE_PER_BLOCK = 1;
    /** A side whose normal is this close to vertical maps its texture flat (x, z), like a floor. */
    private static final double FLAT = 0.999;

    /**
     * This brush with every side textured by one material, mapped in the side's own plane (no stretching on slopes):
     * u along the side horizontally, v down its slope; one repeat per block. Floors and ceilings map x and z.
     */
    public Brush withMaterial(String material) {
        SideTexture[] tex = new SideTexture[sides.length / 4];
        for (int i = 0; i < tex.length; i++) {
            V3 n = new V3(sides[i * 4], sides[i * 4 + 1], sides[i * 4 + 2]);
            V3 s, t;
            if (Math.abs(n.y) > FLAT) {
                s = new V3(1, 0, 0);
                t = new V3(0, 0, 1);
            } else {
                s = n.cross(V3.UP).normalized();
                t = s.cross(n).normalized();
                if (t.y > 0) t = t.mul(-1); // v grows downwards, as a block's texture does
            }
            tex[i] = new SideTexture(material, new double[] {s.x, s.y, s.z, 0}, new double[] {t.x, t.y, t.z, 0}, ONE_PER_BLOCK, ONE_PER_BLOCK);
        }
        return new Brush(id, group, color, sides, vertices, sideColors, tex, solid);
    }

    /** This brush, solid or not (drawn either way). */
    public Brush withSolid(boolean isSolid) {
        return isSolid == solid ? this : new Brush(id, group, color, sides, vertices, sideColors, sideTextures, isSolid);
    }

    private static double scaleOf(double d) {
        return Math.max(1.0, Math.abs(d) * 1e-3);
    }

    private static boolean containsPlane(List<double[]> planes, double[] p) {
        for (double[] q : planes) {
            if (Math.abs(q[0] - p[0]) < SAME_PLANE_EPS && Math.abs(q[1] - p[1]) < SAME_PLANE_EPS
                && Math.abs(q[2] - p[2]) < SAME_PLANE_EPS && Math.abs(q[3] - p[3]) < SAME_PLANE_EPS * scaleOf(p[3]) * 10) {
                return true;
            }
        }
        return false;
    }

    /** Every corner: the meeting points of three planes that lie inside all the others. */
    static List<V3> vertices(double[] planes) {
        List<V3> out = new ArrayList<>();
        int n = planes.length / 4;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                for (int k = j + 1; k < n; k++) {
                    V3 p = intersect(planes, i, j, k);
                    if (p == null) continue;
                    boolean inside = true;
                    for (int m = 0; m < n && inside; m++) {
                        double s = planes[m * 4] * p.x + planes[m * 4 + 1] * p.y + planes[m * 4 + 2] * p.z - planes[m * 4 + 3];
                        if (s > ON_PLANE_EPS * scaleOf(planes[m * 4 + 3])) inside = false;
                    }
                    if (!inside) continue;
                    boolean dup = false;
                    for (V3 q : out) {
                        if (q.sub(p).lengthSq() < 1e-8) { dup = true; break; }
                    }
                    if (!dup) out.add(p);
                }
            }
        }
        return out;
    }

    private static V3 intersect(double[] pl, int i, int j, int k) {
        V3 n1 = new V3(pl[i * 4], pl[i * 4 + 1], pl[i * 4 + 2]);
        V3 n2 = new V3(pl[j * 4], pl[j * 4 + 1], pl[j * 4 + 2]);
        V3 n3 = new V3(pl[k * 4], pl[k * 4 + 1], pl[k * 4 + 2]);
        V3 c23 = n2.cross(n3);
        double det = n1.dot(c23);
        if (Math.abs(det) < 1e-9) return null;
        V3 p = c23.mul(pl[i * 4 + 3]).add(n3.cross(n1).mul(pl[j * 4 + 3])).add(n1.cross(n2).mul(pl[k * 4 + 3]));
        return p.mul(1.0 / det);
    }

    private static final V3[] AXES = {new V3(1, 0, 0), new V3(0, 1, 0), new V3(0, 0, 1)};
    /** An edge crossed with an axis shorter than this is (nearly) parallel to the axis: the axial planes cover it. */
    private static final double MIN_BEVEL_CROSS = 1e-6;

    /**
     * Adds a support plane for every edge direction crossed with every axis, both ways round. Any support plane of
     * the brush is safe to add (it never cuts the brush + box shape); these are the ones that complete it.
     */
    private static double[] withEdgeBevels(double[] planes, double[] sides, List<V3> verts) {
        List<double[]> all = new ArrayList<>();
        for (int i = 0; i < planes.length; i += 4) all.add(new double[] {planes[i], planes[i + 1], planes[i + 2], planes[i + 3]});
        int n = sides.length / 4;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                int shared = 0;
                for (V3 v : verts) if (onPlane(sides, i, v) && onPlane(sides, j, v)) shared++;
                if (shared < 2) continue;
                V3 edge = new V3(sides[i * 4], sides[i * 4 + 1], sides[i * 4 + 2])
                    .cross(new V3(sides[j * 4], sides[j * 4 + 1], sides[j * 4 + 2]));
                for (V3 axis : AXES) {
                    V3 c = edge.cross(axis);
                    double len = c.length();
                    if (len < MIN_BEVEL_CROSS) continue;
                    c = c.mul(1.0 / len);
                    for (V3 nrm : new V3[] {c, c.mul(-1)}) {
                        double d = Double.NEGATIVE_INFINITY;
                        for (V3 v : verts) d = Math.max(d, nrm.dot(v));
                        double[] pl = {nrm.x, nrm.y, nrm.z, d};
                        if (!containsPlane(all, pl)) all.add(pl);
                    }
                }
            }
        }
        double[] out = new double[all.size() * 4];
        for (int i = 0; i < all.size(); i++) System.arraycopy(all.get(i), 0, out, i * 4, 4);
        return out;
    }

    private static boolean onPlane(double[] sides, int i, V3 v) {
        double d = sides[i * 4 + 3];
        return Math.abs(sides[i * 4] * v.x + sides[i * 4 + 1] * v.y + sides[i * 4 + 2] * v.z - d) < ON_PLANE_EPS * scaleOf(d);
    }

    private static double[] withAxialBevels(double[] sides, double ax, double ay, double az, double bx, double by, double bz) {
        double[][] axial = {
            {1, 0, 0, bx}, {-1, 0, 0, -ax}, {0, 1, 0, by}, {0, -1, 0, -ay}, {0, 0, 1, bz}, {0, 0, -1, -az}};
        List<double[]> extra = new ArrayList<>();
        outer:
        for (double[] a : axial) {
            for (int i = 0; i < sides.length; i += 4) {
                if (Math.abs(sides[i] - a[0]) < 1e-6 && Math.abs(sides[i + 1] - a[1]) < 1e-6 && Math.abs(sides[i + 2] - a[2]) < 1e-6) {
                    continue outer;
                }
            }
            extra.add(a);
        }
        double[] out = new double[sides.length + extra.size() * 4];
        System.arraycopy(sides, 0, out, 0, sides.length);
        for (int i = 0; i < extra.size(); i++) System.arraycopy(extra.get(i), 0, out, sides.length + i * 4, 4);
        return out;
    }
}
