package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/** Brush shapes for building by hand, in blocks. Ids are 0: the caller numbers them. */
public final class Shapes {
    /** How long one spline segment is, in blocks. */
    private static final double SPLINE_STEP = 1.0;
    private static final int MAX_SPLINE_SEGMENTS = 2048;

    private Shapes() {}

    /** Directions a wedge can rise toward. */
    public enum Facing { NORTH, SOUTH, EAST, WEST }

    /** A wedge filling the box, rising from the bottom on one side to the full height on the facing side. */
    public static Brush wedge(double x0, double y0, double z0, double x1, double y1, double z1, Facing f, int color) {
        List<V3> p = new ArrayList<>();
        p.add(new V3(x0, y0, z0)); p.add(new V3(x1, y0, z0)); p.add(new V3(x0, y0, z1)); p.add(new V3(x1, y0, z1));
        switch (f) {
            case EAST -> { p.add(new V3(x1, y1, z0)); p.add(new V3(x1, y1, z1)); }
            case WEST -> { p.add(new V3(x0, y1, z0)); p.add(new V3(x0, y1, z1)); }
            case SOUTH -> { p.add(new V3(x0, y1, z1)); p.add(new V3(x1, y1, z1)); }
            case NORTH -> { p.add(new V3(x0, y1, z0)); p.add(new V3(x1, y1, z0)); }
        }
        return Brush.hull(0, 0, color, p);
    }

    /** A surf ramp filling the box: a prism along the axis with its ridge on top in the middle. */
    public static Brush surfRamp(double x0, double y0, double z0, double x1, double y1, double z1, boolean alongX, int color) {
        List<V3> p = new ArrayList<>();
        if (alongX) {
            double mz = (z0 + z1) / 2;
            for (double x : new double[] {x0, x1}) {
                p.add(new V3(x, y0, z0)); p.add(new V3(x, y0, z1)); p.add(new V3(x, y1, mz));
            }
        } else {
            double mx = (x0 + x1) / 2;
            for (double z : new double[] {z0, z1}) {
                p.add(new V3(x0, y0, z)); p.add(new V3(x1, y0, z)); p.add(new V3(mx, y1, z));
            }
        }
        return Brush.hull(0, 0, color, p);
    }

    /**
     * A curved surf ramp through the points: the ridge follows a smooth curve through them, and each short piece is
     * a convex prism with the given width at the base and height under the ridge.
     */
    /** The slope of a surf ramp's sides, degrees from flat: ramps must be steeper than the standable 45.57. */
    public static double rampAngle(double width, double height) {
        return Math.toDegrees(Math.atan2(height, width / 2));
    }

    /** The two base corners under a ridge point, for a ramp heading along the tangent (as spline() builds them). */
    public static V3[] baseCorners(V3 ridge, V3 tangent, double width, double height) {
        V3 t = tangent.withY(0).normalized();
        if (t.lengthSq() == 0) t = new V3(1, 0, 0);
        V3 side = t.cross(V3.UP).normalized().mul(width / 2);
        V3 down = new V3(0, height, 0);
        return new V3[] {ridge.add(side).sub(down), ridge.sub(side).sub(down)};
    }

    public static List<Brush> spline(List<V3> points, double width, double height, int color) {
        List<V3> curve = sample(points);
        List<Brush> out = new ArrayList<>();
        V3[] prev = null;
        for (int i = 0; i < curve.size(); i++) {
            V3 a = curve.get(Math.max(0, i - 1)), b = curve.get(Math.min(curve.size() - 1, i + 1));
            V3 tangent = b.sub(a).withY(0).normalized();
            if (tangent.lengthSq() == 0) tangent = new V3(1, 0, 0);
            V3 side = tangent.cross(V3.UP).normalized().mul(width / 2);
            V3 ridge = curve.get(i);
            V3[] tri = {ridge, ridge.add(side).sub(new V3(0, height, 0)), ridge.sub(side).sub(new V3(0, height, 0))};
            if (prev != null) {
                Brush piece = Brush.hull(0, 0, color, List.of(prev[0], prev[1], prev[2], tri[0], tri[1], tri[2]));
                if (piece != null) out.add(piece);
            }
            prev = tri;
        }
        return out;
    }

    /** Points along a Catmull-Rom curve through the control points, about one block apart. */
    public static List<V3> sample(List<V3> pts) {
        List<V3> out = new ArrayList<>();
        if (pts.size() < 2) return out;
        for (int i = 0; i < pts.size() - 1; i++) {
            V3 p0 = pts.get(Math.max(0, i - 1)), p1 = pts.get(i), p2 = pts.get(i + 1), p3 = pts.get(Math.min(pts.size() - 1, i + 2));
            int n = Math.max(1, (int) Math.ceil(p2.sub(p1).length() / SPLINE_STEP));
            for (int k = 0; k < n; k++) {
                if (out.size() >= MAX_SPLINE_SEGMENTS) return out;
                out.add(catmull(p0, p1, p2, p3, k / (double) n));
            }
        }
        out.add(pts.get(pts.size() - 1));
        return out;
    }

    private static V3 catmull(V3 p0, V3 p1, V3 p2, V3 p3, double t) {
        double t2 = t * t, t3 = t2 * t;
        return p1.mul(2)
            .add(p2.sub(p0).mul(t))
            .add(p0.mul(2).sub(p1.mul(5)).add(p2.mul(4)).sub(p3).mul(t2))
            .add(p1.mul(3).sub(p0).sub(p2.mul(3)).add(p3).mul(t3))
            .mul(0.5);
    }
}
