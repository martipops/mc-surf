package net.martipops.surf.core;

/**
 * Sweeps the player's box through the brushes and the game's block boxes. Positions go in and come out in
 * Hammer units; the world is kept in blocks, so the tracer converts with the scale (blocks per unit).
 *
 * <p>AGENTS / PORTERS: docs/physics.md section 10 has the algorithm and the PARALLEL_EPS bug it fixes;
 * keep that tolerance in any port.
 */
public final class Tracer {
    /** How far a trace stops short of a surface, in units: keeps the box from resting exactly on a plane. */
    public static final double DIST_EPSILON = 0.03125;
    /** Moving toward a plane by less than this (in blocks) is moving along it: rounding, not a hit. */
    private static final double PARALLEL_EPS = 1e-9;
    /** Real crossings (fractions of the move) this close are a tie: rounding, not geometry. */
    private static final double REAL_TIE = 1e-9;

    /** The game's solid block boxes in a region, in blocks. */
    public interface BlockBoxes {
        void collect(double x0, double y0, double z0, double x1, double y1, double z1, BoxSink sink);
    }

    public interface BoxSink {
        void box(double x0, double y0, double z0, double x1, double y1, double z1);
    }

    public static final BlockBoxes NO_BLOCKS = (x0, y0, z0, x1, y1, z1, sink) -> {};

    public static final class Result {
        public double fraction = 1;
        /** Where the surface hit is really met (no epsilon), as a fraction; picks between brushes touched at once. */
        double realFraction = Double.POSITIVE_INFINITY;
        public V3 end;
        /** The surface hit, or null. */
        public V3 normal;
        public boolean startSolid;
        public boolean allSolid;
        /** The brush hit, or null (nothing, or a block box): what the rampbug finder and detector inspect. */
        public Brush brush;
        /** Whether the plane hit is one of the brush's bevels (axial or edge), not one of its own sides. */
        public boolean bevel;

        public boolean hit() { return fraction < 1; }
    }

    private final BrushSet brushes;
    private final BlockBoxes blocks;
    private final double scale;
    private final double[] boxPlanes = new double[24];

    public Tracer(BrushSet brushes, BlockBoxes blocks, double scale) {
        this.brushes = brushes;
        this.blocks = blocks;
        this.scale = scale;
    }

    public double scale() { return scale; }

    /**
     * Which plane of a brush a trace reports as hit. true (CS:S, Quake): the last plane entered after each plane is
     * pushed out by DIST_EPSILON. A hull riding a ramp sits within that epsilon of it, so at a seam, lip or curve
     * joint it is already "inside" the next piece's slope and the next piece's front edge (a bevel or end face) is
     * the last plane entered: the rampbug. false (the default): the plane the hull really crosses last decides, and
     * the trace still stops DIST_EPSILON short of it. docs/physics.md section 10 and 15.
     */
    private boolean cssEntry;

    /** Sets the CS:S hit-plane choice (MoveConfig.cssRampbugs) for the following traces. */
    public void cssEntry(boolean css) { this.cssEntry = css; }

    /** Sweeps the box [mins, maxs] around the origin from start to end (all in units). */
    public Result trace(V3 start, V3 end, V3 mins, V3 maxs) {
        Result r = new Result();
        double s = scale;
        // Work in blocks.
        double sx = start.x * s, sy = start.y * s, sz = start.z * s;
        double ex = end.x * s, ey = end.y * s, ez = end.z * s;
        double mnx = mins.x * s, mny = mins.y * s, mnz = mins.z * s, mxx = maxs.x * s, mxy = maxs.y * s, mxz = maxs.z * s;
        double eps = DIST_EPSILON * s;
        double margin = eps * 4;
        double x0 = Math.min(sx, ex) + mnx - margin, y0 = Math.min(sy, ey) + mny - margin, z0 = Math.min(sz, ez) + mnz - margin;
        double x1 = Math.max(sx, ex) + mxx + margin, y1 = Math.max(sy, ey) + mxy + margin, z1 = Math.max(sz, ez) + mxz + margin;
        double[] hitNormal = new double[3];
        boolean[] any = {false};
        boolean css = cssEntry;
        Clip clip = (planes, count) -> clipBrush(planes, count, sx, sy, sz, ex, ey, ez, mnx, mny, mnz, mxx, mxy, mxz, eps, css, r, hitNormal, any);
        brushes.query(x0, y0, z0, x1, y1, z1, b -> {
            if (r.allSolid || !b.solid) return;
            int plane = clip.run(b.collision, b.collision.length / 4);
            if (plane >= 0) {
                r.brush = b;
                r.bevel = plane >= b.sides.length / 4;
            }
        });
        blocks.collect(x0, y0, z0, x1, y1, z1, (bx0, by0, bz0, bx1, by1, bz1) -> {
            if (r.allSolid) return;
            double[] p = boxPlanes;
            p[0] = 1; p[1] = 0; p[2] = 0; p[3] = bx1;
            p[4] = -1; p[5] = 0; p[6] = 0; p[7] = -bx0;
            p[8] = 0; p[9] = 1; p[10] = 0; p[11] = by1;
            p[12] = 0; p[13] = -1; p[14] = 0; p[15] = -by0;
            p[16] = 0; p[17] = 0; p[18] = 1; p[19] = bz1;
            p[20] = 0; p[21] = 0; p[22] = -1; p[23] = -bz0;
            if (clip.run(p, 6) >= 0) {
                r.brush = null;
                r.bevel = false;
            }
        });
        if (r.allSolid) {
            r.fraction = 0;
            r.end = start;
        } else {
            r.end = r.fraction >= 1 ? end : start.add(end.sub(start).mul(r.fraction));
        }
        if (any[0]) r.normal = new V3(hitNormal[0], hitNormal[1], hitNormal[2]);
        return r;
    }

    private interface Clip {
        /** Returns the index of the plane that became the closest hit, or -1 if this brush didn't. */
        int run(double[] planes, int count);
    }

    /** The swept-box test against one convex brush: slab clipping with the planes pushed out by the box. */
    private static int clipBrush(double[] pl, int count, double sx, double sy, double sz, double ex, double ey, double ez,
                                  double mnx, double mny, double mnz, double mxx, double mxy, double mxz, double eps,
                                  boolean css, Result r, double[] hitNormal, boolean[] any) {
        double enter = -1, leave = 1;
        // Without css: the plane crossed last for real (no epsilon) is the hit, and enter is its epsilon-short stop.
        double realEnter = Double.NEGATIVE_INFINITY;
        // Without css: where the hull really (no epsilon) comes out of the first plane it leaves.
        double realLeave = Double.POSITIVE_INFINITY;
        boolean startOut = false, endOut = false;
        int hit = -1;
        for (int i = 0; i < count; i++) {
            double nx = pl[i * 4], ny = pl[i * 4 + 1], nz = pl[i * 4 + 2];
            // The box corner deepest into the plane.
            double cx = nx >= 0 ? mnx : mxx, cy = ny >= 0 ? mny : mxy, cz = nz >= 0 ? mnz : mxz;
            double dist = pl[i * 4 + 3] - (nx * cx + ny * cy + nz * cz);
            double d1 = nx * sx + ny * sy + nz * sz - dist;
            double d2 = nx * ex + ny * ey + nz * ez - dist;
            if (d2 > 0) endOut = true;
            if (d1 > 0) startOut = true;
            // In front and not moving into it (moving along it counts, within rounding): no hit from this brush.
            if (d1 > 0 && (d2 >= eps || d2 >= d1 - PARALLEL_EPS)) return -1;
            if (d1 <= 0 && d2 <= 0) continue;
            if (d1 > d2) {
                double f = (d1 - eps) / (d1 - d2);
                if (f < 0) f = 0;
                if (css) {
                    if (f > enter) {
                        enter = f;
                        hit = i;
                    }
                } else {
                    double real = d1 / (d1 - d2);
                    // A tie (the hull at a corner of the brush, two planes through the contact) goes to the plane
                    // listed first: a real side before an axial bevel before an edge bevel. A neighbouring piece
                    // carries the side on; rounding used to hand the corner's edge bevel the win.
                    if (real > realEnter + REAL_TIE) {
                        realEnter = real;
                        enter = f;
                        hit = i;
                    }
                }
            } else {
                double f = (d1 + eps) / (d1 - d2);
                if (f > 1) f = 1;
                if (f < leave) leave = f;
                if (d1 < d2) realLeave = Math.min(realLeave, d1 / (d1 - d2));
            }
        }
        if (!startOut) {
            r.startSolid = true;
            if (!endOut) r.allSolid = true;
            return -1;
        }
        if (css) {
            if (enter < leave && enter > -1 && enter < r.fraction && hit >= 0) {
                r.fraction = Math.max(0, enter);
                setHit(pl, hit, hitNormal, any);
                return hit;
            }
            return -1;
        }
        // Ours: the nearest stop wins as in CS:S, but two brushes stopping the hull at the same fraction (two pieces of
        // a ramp it touches at once, both at 0) are told apart by which is really met first; the first listed used to
        // win, so a seam's bevel could stand in for the surface under it.
        // The leave is counted DIST_EPSILON early, so a hull that starts within that epsilon inside one plane (a bevel
        // a degree off the side it rests on, at a seam) and creeps out of it while moving into another is let into
        // the brush: it sinks under the surface it rides and the next step starts inside it (ALL_SOLID) or meets the
        // next piece's end from under the surface. Wedged between two walls, the slide does that every step (drawn
        // sections' V and star creases, 2026-12-14). A real overlap is a hit whatever the epsilon says.
        boolean hidden = !(enter < leave) && realEnter <= 1 && realEnter < realLeave;
        if ((enter < leave || hidden) && enter > -1 && hit >= 0) {
            double f = Math.max(0, enter);
            boolean tie = any[0] && Math.abs(f - r.fraction) <= REAL_TIE;
            if (tie ? realEnter < r.realFraction - REAL_TIE : f < r.fraction) {
                r.fraction = Math.min(f, r.fraction);
                r.realFraction = realEnter;
                setHit(pl, hit, hitNormal, any);
                return hit;
            }
            if (tie) r.fraction = Math.min(f, r.fraction); // the stop stays the nearer one
        }
        return -1;
    }

    private static void setHit(double[] pl, int hit, double[] hitNormal, boolean[] any) {
        hitNormal[0] = pl[hit * 4];
        hitNormal[1] = pl[hit * 4 + 1];
        hitNormal[2] = pl[hit * 4 + 2];
        any[0] = true;
    }
}
