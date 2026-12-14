package net.martipops.surf.core;

/** An immutable 3-vector. The engine is Y-up, like Minecraft. */
public final class V3 {
    public static final V3 ZERO = new V3(0, 0, 0);
    public static final V3 UP = new V3(0, 1, 0);

    public final double x, y, z;

    public V3(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public V3 add(V3 o) { return new V3(x + o.x, y + o.y, z + o.z); }
    public V3 sub(V3 o) { return new V3(x - o.x, y - o.y, z - o.z); }
    public V3 mul(double s) { return new V3(x * s, y * s, z * s); }
    public V3 addScaled(V3 o, double s) { return new V3(x + o.x * s, y + o.y * s, z + o.z * s); }
    public double dot(V3 o) { return x * o.x + y * o.y + z * o.z; }
    public V3 cross(V3 o) { return new V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
    public double length() { return Math.sqrt(x * x + y * y + z * z); }
    public double lengthSq() { return x * x + y * y + z * z; }
    public double horizontalLength() { return Math.sqrt(x * x + z * z); }
    public V3 withY(double ny) { return new V3(x, ny, z); }

    public V3 normalized() {
        double l = length();
        return l < 1e-12 ? ZERO : mul(1.0 / l);
    }

    public boolean isFinite() { return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z); }

    @Override
    public String toString() {
        return String.format(java.util.Locale.ROOT, "(%.3f, %.3f, %.3f)", x, y, z);
    }
}
