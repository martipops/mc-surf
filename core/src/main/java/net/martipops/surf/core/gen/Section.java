package net.martipops.surf.core.gen;

import java.util.ArrayList;
import java.util.List;

/**
 * A drawn cross-section (graph format 5; the spec is surf-editor's docs/drawn-sections.md, and surf-graph's
 * node.rs Section keeps the same rules and words). Corners are fractions of the node's width (across, right
 * positive looking along the path) and height (up), centred on the path, so -0.5 to 0.5 each. They go
 * counter-clockwise, every edge facing away from the centre: the inside is surfed and the wall goes outside, as in a
 * tube.
 *
 * @param points the corners
 * @param closed whether the last corner joins the first
 */
public record Section(List<Corner> points, boolean closed) {
    /** One corner: x across, y up, as fractions of the node's width and height. */
    public record Corner(double x, double y) {}

    public static final int MAX_POINTS = 32;
    /** How far a corner may be from the centre in each axis (a fraction of the size). */
    public static final double REACH = 0.5;
    /** The least turn about the centre an edge may make (cross product of its ends): every edge faces out. */
    public static final double MIN_SPAN = 1e-4;
    /**
     * The least an edge may span round the centre, and the least angle it may meet each of its corners' radii at
     * (degrees). A sliver edge, or one lying nearly along a radius, has no room to turn: a banked pipe's brushes
     * would cross the bore (docs/drawn-sections.md, rule 4).
     */
    public static final double MIN_EDGE_DEGREES = 3;

    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** Slack on "once round" for rounding in the summed angles. */
    private static final double TURN_SLACK = 1e-9;
    /** A profile newly made drawn starts as a circle of this many corners. */
    public static final int DEFAULT_CORNERS = 12;

    public Section {
        points = List.copyOf(points);
        String bad = problem(points, closed);
        if (bad != null) throw new IllegalArgumentException(bad);
    }

    /** A closed circle of this many corners (as a tube with no slot). */
    public static Section circle(int corners) {
        List<Corner> pts = new ArrayList<>();
        for (int i = 0; i < corners; i++) {
            double a = 2 * Math.PI * i / corners;
            pts.add(new Corner(REACH * Math.sin(a), -REACH * Math.cos(a)));
        }
        return new Section(pts, true);
    }

    /** The edges between corners (a closed section's last corner joins its first). */
    public int edges() {
        int n = points.size();
        return n < 2 ? 0 : closed ? n : n - 1;
    }

    /** What's wrong with a section of n points, by count alone (null if nothing). */
    static String countProblem(int n, boolean closed) {
        int least = closed ? 3 : 2;
        return n < least || n > MAX_POINTS ? "section: " + least + " to " + MAX_POINTS + " points, not " + n : null;
    }

    /** Why these corners aren't a section, or null if they are (in surf-graph's order and words). */
    static String problem(List<Corner> pts, boolean closed) {
        int n = pts.size();
        String count = countProblem(n, closed);
        if (count != null) return count;
        for (int i = 0; i < n; i++) {
            Corner p = pts.get(i);
            if (!(Double.isFinite(p.x) && Double.isFinite(p.y) && Math.abs(p.x) <= REACH && Math.abs(p.y) <= REACH)) {
                return "section point " + i + ": each of x and y -0.5 to 0.5";
            }
        }
        int edges = closed ? n : n - 1;
        double turn = 0;
        for (int k = 0; k < edges; k++) {
            Corner p = pts.get(k), q = pts.get((k + 1) % n);
            double cross = p.x * q.y - p.y * q.x, span = Math.atan2(cross, p.x * q.x + p.y * q.y);
            if (cross < MIN_SPAN) return "section edge " + k + ": corners go counter-clockwise round the centre, each edge facing out";
            if (Math.toDegrees(span) < MIN_EDGE_DEGREES) return "section edge " + k + ": spans under " + num(MIN_EDGE_DEGREES) + " degrees round the centre";
            // The edge line's distance from the centre over a corner's: the sine of the angle there between them.
            double edge = Math.hypot(q.x - p.x, q.y - p.y);
            double least = Math.min(cross / edge / Math.hypot(p.x, p.y), cross / edge / Math.hypot(q.x, q.y));
            if (Math.toDegrees(Math.asin(Math.min(1, least))) < MIN_EDGE_DEGREES) {
                return "section edge " + k + ": lies within " + num(MIN_EDGE_DEGREES) + " degrees of a line from the centre";
            }
            turn += span;
        }
        if (closed && turn > 2 * Math.PI + TURN_SLACK) return "section: it goes round the centre more than once";
        if (!closed && turn >= 2 * Math.PI) return "section: an open section goes less than once round the centre";
        return null;
    }
}
