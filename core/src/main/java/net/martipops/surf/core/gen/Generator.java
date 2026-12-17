package net.martipops.surf.core.gen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;

/**
 * Turns a link of the graph into a ramp: the ridge follows the link's curve (its Graph.Segment), sampled
 * into pieces; at each sample a cross-section (the ridge and the base corners under it, across the way the curve
 * goes) is made, and each pair of neighbouring sections becomes one convex piece. Width and height blend from one
 * node to the next.
 *
 * <p>Joints: at a node with one link in and one out, or one on one side and several on the other (a branch or a
 * merge, where the node's Joint.through or else the straightest picks which one carries on), the pair ends on the
 * same section. A corner joint mitres it (along the bisector, widened to keep the slopes' planes); a smooth joint
 * bends both curves near the node to the bisector, so the ridge keeps its direction. Either way there are no gaps
 * or overlaps. Other links start ramps of their own. A chain's end may get a pointed cap.
 */
public final class Generator {
    /** Blocks per piece when a node asks for automatic segments (curves); a straight link is one piece. */
    static final double STEP = 1.0;
    /** A mitre widens a section by at most this (very sharp corners would grow without bound). */
    static final double MAX_MITRE = 2;
    /** A smooth joint turning less than this (degrees) is already straight through: the curves stay as they are. */
    static final double STRAIGHT_DEGREES = 1;
    private static final double STRAIGHT_COS = Math.cos(Math.toRadians(STRAIGHT_DEGREES));
    /** A pointed cap's nose is this many times as long as the ridge is high. */
    static final double POINT_LENGTH_PER_HEIGHT = 1;
    /** Parameter step for tangents by finite differences. */
    private static final double DT = 1e-4;
    /** Horizontal lengths below this are no direction. */
    private static final double TINY = 1e-9;
    private static final V3 FALLBACK = new V3(1, 0, 0);

    private Generator() {}

    /**
     * The most brushes one link may make, and one dimension's generated ramps together. A host refuses an edit that
     * would go past either before making anything (brushBound); ramp() itself never makes more than the first.
     */
    public static final int MAX_BRUSHES_PER_LINK = 8192, MAX_BRUSHES_PER_WORLD = 131072;
    /**
     * Upper bounds on a link's brushes: per ramp piece (its hull), its two end caps; per pipe panel step (two prisms,
     * wedges round the ring, on the diagonal and between sections); per ring panel at a joint end (a wedge out to the
     * ring plane and its run-on past each corner).
     */
    static final int BRUSHES_PER_PIECE = 1, CAP_BRUSHES = 2, BRUSHES_PER_PIPE_PANEL = 5, JOINT_BRUSHES_PER_PANEL = 3;
    /**
     * A pipe turns (its bank changing along the link) at most this share of one panel's angle per section: a bigger
     * twist makes a panel's triangles cut across the bore. Pieces are added to keep to it.
     */
    static final double MAX_TWIST_PER_PANEL = 0.5;

    /** The ramp along one link (brush ids 0, group 0: the host numbers them). */
    public static List<Brush> ramp(Graph g, Graph.Link link) {
        Node a = g.node(link.from()), b = g.node(link.to());
        Curve c = curve(g, a, b);
        int n = pieces(a, g.segment(link), c);
        if (a.profile().pipe()) {
            Node ring = ringNode(g, link);
            return pipe(g, link, ring, a, b, c, pipeSteps(ring, a, b, n));
        }
        List<Brush> out = new ArrayList<>(n + 2);
        V3[][] secs = new V3[n + 1][];
        for (int i = 0; i <= n; i++) {
            double t = i / (double) n;
            V3 tangent = c.tangent(t);
            double widen = 1;
            if (i == 0 || i == n) {
                Mitre m = mitre(g, link, i == 0, tangent);
                tangent = m.dir;
                widen = m.widen;
            }
            secs[i] = section(c.at(t), tangent, lerp(a.rightHalf(), b.rightHalf(), t) * widen, lerp(a.leftHalf(), b.leftHalf(), t) * widen,
                lerp(a.height(), b.height(), t), lerp(a.bank(), b.bank(), t), a.sides());
        }
        pinch(secs);
        V3[] prev = null;
        for (int i = 0; i <= n; i++) {
            V3[] sec = secs[i];
            if (i == 0 && pointedEnd(g, a)) add(out, a, sec, c.at(0).sub(horizontal(c.tangent(0)).mul(a.height() * POINT_LENGTH_PER_HEIGHT)));
            if (prev != null) add(out, a, prev, sec);
            if (i == n && pointedEnd(g, b)) add(out, a, sec, c.at(1).add(horizontal(c.tangent(1)).mul(b.height() * POINT_LENGTH_PER_HEIGHT)));
            prev = sec;
        }
        return out;
    }

    /** At most how many brushes ramp() makes for this link, worked out without making them. */
    public static long brushBound(Graph g, Graph.Link link) {
        Node a = g.node(link.from()), b = g.node(link.to());
        int n = pieces(a, g.segment(link), curve(g, a, b));
        if (!a.profile().pipe()) return (long) n * BRUSHES_PER_PIECE + CAP_BRUSHES;
        Node ring = ringNode(g, link);
        return ((long) pipePieces(ring, a, b, n) * BRUSHES_PER_PIPE_PANEL + 2 * JOINT_BRUSHES_PER_PANEL) * ringPanels(ring);
    }

    // --- pipes (Profile: tube, half-pipe, quarter-pipe) ---

    /**
     * The node whose ring a pipe link has (its profile type, panels and slot, and a quarter-pipe's side): the first of
     * the run of pipe links joined to it (Generator.pair), walking back. So the links meeting at a joint always end
     * and start on the same ring, whatever their own nodes say: a different ring there would be a lip inside the bore
     * (12 panels against 48 on a 12-wide half-pipe is a fifth of a block). The wall is each link's own (outside).
     */
    static Node ringNode(Graph g, Graph.Link link) {
        Graph.Link cur = link;
        java.util.Set<Graph.Link> seen = new java.util.HashSet<>();
        while (seen.add(cur)) {
            Graph.Link[] p = pair(g, g.node(cur.from()));
            if (p == null || !p[1].equals(cur) || !g.node(p[0].from()).profile().pipe()) break;
            cur = p[0];
        }
        // Round a loop: every link of it is joined, so the walk ends where it started; that link's first node.
        return g.node(cur.from());
    }

    /** A pipe's pieces: the link's own, or more so no section turns by more than MAX_TWIST_PER_PANEL of a panel. */
    static int pipePieces(int panels, Node a, Node b, int n) {
        double perPiece = MAX_TWIST_PER_PANEL * 360.0 / panels;
        return Math.max(n, (int) Math.ceil(Math.abs(turn(a, b)) / perPiece - 1e-9));
    }

    /**
     * As pipePieces by panels, for the ring a link is built on. A drawn ring's panels needn't be even, or face the
     * centre: one may span far less than 360 / panels round it, or lie nearly along a radius. Turned by more than a
     * little of its room (twistRoom), a panel's triangles tip past the axis, and the bore is then on their outside
     * (where the brushes go). So a drawn ring turns by at most MAX_TWIST_PER_PANEL of its least room per piece, as
     * seen at the size of either end.
     */
    static int pipePieces(Node ring, Node a, Node b, int n) {
        Profile p = ring.profile();
        if (p.type() != Profile.Type.DRAWN) return pipePieces(p.panels(), a, b, n);
        double degrees = Math.min(360.0 / p.panels(), Math.min(twistRoom(p, a.width(), a.height()), twistRoom(p, b.width(), b.height())));
        return Math.max(n, (int) Math.ceil(Math.abs(turn(a, b)) / (MAX_TWIST_PER_PANEL * degrees) - 1e-9));
    }

    /**
     * How far a drawn ring can turn (degrees) at this width and height before a panel's edge could pass its centre:
     * per edge, the least of its span round the centre and, at each of its corners, the angle between the corner's
     * radius and the edge's line (small for an edge along a radius from a corner near the centre).
     */
    static double twistRoom(Profile p, double width, double height) {
        double[][] c = ringCorners(p, Node.Sides.BOTH);
        int panels = closedRing(p) ? c.length : c.length - 1;
        double least = 360;
        for (int k = 0; k < panels; k++) {
            double[] u = c[k], v = c[(k + 1) % c.length];
            double ux = u[0] * width, uy = u[1] * height, vx = v[0] * width, vy = v[1] * height;
            double cross = ux * vy - uy * vx, ex = vx - ux, ey = vy - uy;
            double edge = Math.hypot(ex, ey), ru = Math.hypot(ux, uy), rv = Math.hypot(vx, vy);
            least = Math.min(least, Math.toDegrees(Math.atan2(cross, ux * vx + uy * vy)));
            // The edge line's distance from the centre, over each corner's: the sine of the angle at that corner.
            if (edge > TINY && ru > TINY) least = Math.min(least, Math.toDegrees(Math.asin(Math.min(1, cross / edge / ru))));
            if (edge > TINY && rv > TINY) least = Math.min(least, Math.toDegrees(Math.asin(Math.min(1, cross / edge / rv))));
        }
        return least;
    }

    /**
     * How far a pipe turns from a to b (degrees): the short way round, so -170 to 170 is 20 degrees, not 340 (a pipe
     * turned 180 either way is the same pipe).
     */
    static double turn(Node a, Node b) {
        double d = (b.bank() - a.bank()) % 360;
        if (d > 180) d -= 360;
        if (d <= -180) d += 360;
        return d;
    }

    /** The panels round one ring (a closed tube's ring wraps: its last corner joins its first). */
    static int ringPanels(Node a) {
        int corners = ringCorners(a.profile(), a.sides()).length;
        return closedRing(a.profile()) ? corners : corners - 1;
    }

    /**
     * A pipe along one link: at each sample a ring of inside corners (Generator.ringSection), mitred at joints and
     * pinched in tight bends as a ramp's sections are. Each panel (one ring step between two neighbouring sections)
     * is split into two triangles, and each triangle is a prism pushed out by the wall along its own normal.
     * <p>Why not one hull per panel: on a curve a panel's four corners aren't in one plane, and Brush.hull merges
     * nearly-flat faces, moving corners by up to ~3e-4 blocks differently in neighbouring panels (seams that don't
     * line up, extra corners: slivers). A triangle prism's faces are flat exactly, so every inside corner is the same
     * point in every brush that has it (docs/shapes-plan.md, rampbug-safe seams). The diagonal is the one that makes a
     * valley seen from inside (like the ring's own bend), never a ridge.
     * <p>Neighbouring prisms leave a V-shaped gap on the outside, nothing at the inside. Wherever two triangles meet at
     * a crease over WEDGE_MIN_DEGREES a wedge fills it, a prism of the two prisms' sides (flat exactly too): round the
     * ring, along a panel's diagonal, and between sections where the pipe bends. At a joint the next link's prisms
     * aren't known here, so each link fills from its own end triangles out to the joint's ring plane (the same plane
     * for both links: the rings are shared there), and the two fills meet in it.
     * <p>The bank turns the pipe the short way round (Generator.turn), and pipePieces keeps each section's turn small,
     * so a panel never cuts across the bore.
     */
    /** A pipe link's section steps: its pieces, more for a turn, within the budget (a graph saved before it is cut down). */
    private static int pipeSteps(Node ring, Node a, Node b, int n) {
        int perRing = ringPanels(ring);
        return Math.max(1, Math.min(pipePieces(ring, a, b, n),
            (MAX_BRUSHES_PER_LINK / perRing - 2 * JOINT_BRUSHES_PER_PANEL) / BRUSHES_PER_PIPE_PANEL));
    }

    /**
     * Whether a panel (corners p00, p01 on one ring, p10, p11 on the next) is split along p00-p11, else p01-p10: the
     * diagonal that makes a valley seen from inside.
     */
    private static boolean firstDiagonal(V3 p00, V3 p01, V3 p10, V3 p11, V3 axis) {
        V3 n1 = outward(p00, p01, p11, axis);
        return n1 == null || n1.dot(p10.sub(p00)) <= 0;
    }

    /**
     * One of a pipe's inside triangles, for checks: its corners, how far along its step each is (0 on the ring
     * before, 1 on the ring after), and the axis points of the two rings.
     */
    record BoreTriangle(V3[] corners, double[] along, V3 axis0, V3 axis1) {}

    /** A pipe link's inside triangles, as pipe splits its panels. */
    static List<BoreTriangle> boreTriangles(Graph g, Graph.Link link) {
        V3[][] secs = pipeRings(g, link);
        Profile p = ringNode(g, link).profile();
        int m = secs[0].length - 1, ringPanels = closedRing(p) ? m : m - 1;
        List<BoreTriangle> out = new ArrayList<>();
        for (int i = 1; i < secs.length; i++) {
            V3[] s0 = secs[i - 1], s1 = secs[i];
            V3 axis = s0[0].add(s1[0]).mul(0.5);
            for (int k = 0; k < ringPanels; k++) {
                int k1 = (k + 1) % m;
                V3 p00 = s0[1 + k], p01 = s0[1 + k1], p10 = s1[1 + k], p11 = s1[1 + k1];
                boolean first = firstDiagonal(p00, p01, p10, p11, axis);
                out.add(new BoreTriangle(first ? new V3[] {p00, p01, p11} : new V3[] {p00, p01, p10}, new double[] {0, 0, 1}, s0[0], s1[0]));
                out.add(new BoreTriangle(first ? new V3[] {p00, p11, p10} : new V3[] {p01, p11, p10}, new double[] {0, 1, 1}, s0[0], s1[0]));
            }
        }
        return out;
    }

    /** A pipe link's rings as its brushes are built on them: per section, the axis point then each inside corner. */
    static V3[][] pipeRings(Graph g, Graph.Link link) {
        Node a = g.node(link.from()), b = g.node(link.to());
        Curve c = curve(g, a, b);
        Node ring = ringNode(g, link);
        return rings(g, link, ring, a, b, c, pipeSteps(ring, a, b, pieces(a, g.segment(link), c)));
    }

    /**
     * Why a drawn pipe link can't be made, by its shape (null if it can). Its section at either end's size (Section's
     * rule 4 holds for the drawing, but a node much wider than high squashes its angles), and whether it folds over
     * itself: at a sharp corner joint or a tight bend pinch would hold corners back, or a panel's triangles (one
     * step's and the next's) part by more than a right angle. Its panels would fold back over each other and its
     * wall stand in the bore.
     */
    public static String shapeRefusal(Graph g, Graph.Link link) {
        Node a = g.node(link.from()), b = g.node(link.to());
        if (!a.profile().pipe()) return null;
        Node ring = ringNode(g, link);
        Profile p = ring.profile();
        if (p.type() != Profile.Type.DRAWN) return null;
        if (Math.min(twistRoom(p, a.width(), a.height()), twistRoom(p, b.width(), b.height())) < Section.MIN_EDGE_DEGREES) return SQUASH_REFUSAL;
        double[][] corners = ringCorners(p, ring.sides());
        boolean closed = closedRing(p);
        Curve c = curve(g, a, b);
        V3[][] raw = rings(g, link, ring, a, b, c, pipeSteps(ring, a, b, pieces(a, g.segment(link), c)), false);
        V3[][] secs = new V3[raw.length][];
        for (int i = 0; i < raw.length; i++) secs[i] = raw[i].clone();
        pinch(secs, true);
        // A ring with a notch may not be pinched: its bore isn't inside every panel, and a corner held back folds its
        // wall into it. A convex ring's pinch is a tube's (a fan round the inside of a tight bend), outside its bore.
        boolean notched = false;
        for (boolean nk : notches(corners, closed)) notched |= nk;
        for (int i = 0; notched && i < raw.length; i++) {
            for (int k = 0; k < raw[i].length; k++) if (secs[i][k] != raw[i][k]) return FOLD_REFUSAL;
        }
        // Per panel, on the rings as built, its triangles' normals step by step (as pipe splits them): no two
        // neighbours past a right angle.
        int m = corners.length, panels = closed ? m : m - 1;
        V3[] last = new V3[panels];
        for (int i = 1; i < secs.length; i++) {
            V3[] s0 = secs[i - 1], s1 = secs[i];
            V3 axis = s0[0].add(s1[0]).mul(0.5);
            for (int k = 0; k < panels; k++) {
                int k1 = (k + 1) % m;
                V3 p00 = s0[1 + k], p01 = s0[1 + k1], p10 = s1[1 + k], p11 = s1[1 + k1];
                boolean first = firstDiagonal(p00, p01, p10, p11, axis);
                V3 n1 = first ? outward(p00, p01, p11, axis) : outward(p00, p01, p10, axis);
                V3 n2 = first ? outward(p00, p11, p10, axis) : outward(p01, p11, p10, axis);
                if (n1 != null && n2 != null && n1.dot(n2) < 0) return FOLD_REFUSAL;
                if (n1 != null && last[k] != null && n1.dot(last[k]) < 0) return FOLD_REFUSAL;
                last[k] = n2 != null ? n2 : n1;
            }
        }
        return null;
    }

    /** shapeRefusal's words. */
    public static final String FOLD_REFUSAL =
        "Folds over itself: a drawn section can't bend that sharply here (make the joint Smooth, or bend less)";
    public static final String SQUASH_REFUSAL = "Too squashed: at this width and height an edge of the drawn section spans under "
        + (int) Section.MIN_EDGE_DEGREES + " degrees round the centre, or lies that near a line from it (make the size squarer)";

    private static V3[][] rings(Graph g, Graph.Link link, Node ring, Node a, Node b, Curve c, int n) {
        return rings(g, link, ring, a, b, c, n, true);
    }

    private static V3[][] rings(Graph g, Graph.Link link, Node ring, Node a, Node b, Curve c, int n, boolean pinched) {
        Profile p = ring.profile();
        double[][] corners = ringCorners(p, ring.sides());
        double turn = turn(a, b);
        V3[][] secs = new V3[n + 1][];
        for (int i = 0; i <= n; i++) {
            double t = i / (double) n;
            V3 tangent = c.tangent(t);
            double widen = 1;
            if (i == 0 || i == n) {
                Mitre m = mitre(g, link, i == 0, tangent);
                tangent = m.dir;
                widen = m.widen;
            }
            double[] axes = semiAxes(p.type(), lerp(a.width(), b.width(), t), lerp(a.height(), b.height(), t));
            secs[i] = ringSection(c.at(t), tangent, axes[0] * widen, axes[1], a.bank() + turn * t, corners);
        }
        if (pinched) pinch(secs, p.type() == Profile.Type.DRAWN);
        return secs;
    }

    private static List<Brush> pipe(Graph g, Graph.Link link, Node ring, Node a, Node b, Curve c, int n) {
        // The ring's layout is its run's (ringNode); the wall this link's own.
        Profile p = ring.profile().withWall(a.profile().wall());
        double[][] corners = ringCorners(p, ring.sides());
        boolean closed = closedRing(p);
        V3[][] secs = rings(g, link, ring, a, b, c, n);
        int m = corners.length;
        int ringPanels = closed ? m : m - 1;
        double wall = p.wall();
        List<Brush> out = new ArrayList<>(n * ringPanels * BRUSHES_PER_PIPE_PANEL);
        // Per section step and panel: the outward normal of the triangle holding the panel's edge on the ring before
        // (t1 on either diagonal) and on the ring after (t2).
        V3[][] startNormal = new V3[n + 1][ringPanels], endNormal = new V3[n + 1][ringPanels];
        boolean[] notch = notches(corners, closed);
        // Only a ring with a notch needs sector cuts: a convex one's bore is inside every panel's plane, so a brush
        // outside its own panel is outside the bore (and a drawn circle stays exactly the tube it draws).
        boolean notched = false;
        for (boolean nk : notch) notched |= nk;
        boolean[] narrow = narrowCorners(corners, closed);
        // Per section step and ring corner: a drawn ring's sector cuts (Cut; null for a made ring, an open ring's ends),
        // through the corner's lengthwise edge and the axis point of the ring before (cut0) or after (cut1). A step
        // that twists has no one plane through the edge and both: each is exact on its own ring, and a brush keeps
        // to both (behind the corner the two leave a sliver between sectors, outside the bore).
        Cut[][] cut0 = new Cut[n + 1][m], cut1 = new Cut[n + 1][m];
        // Per step, its axis direction, for a drawn ring's brushes pushed out across the pipe (across; null: along normals).
        V3[] along = new V3[n + 1];
        // A drawn ring's brushes keep to this link's side of each joint's shared ring (flat, never pinched): past it
        // is the next link's bore.
        Cut[] ends = NO_CUTS;
        if (notched && joined(g, link, true)) ends = join(ends, only(sideOf(secs[0], secs[1][0])));
        if (notched && joined(g, link, false)) ends = join(ends, only(sideOf(secs[n], secs[n - 1][0])));
        // A notched ring's brushes keep to their own stretch: step i between rings i - 1 and i (each where it's flat;
        // a pinched ring bounds nothing). Fore: the side of ring i toward ring i + 1; back: toward ring i - 1.
        Cut[] fore = new Cut[n + 1], back = new Cut[n + 1];
        for (int i = 0; notched && i <= n; i++) {
            if (!flat(secs[i])) continue;
            if (i < n) fore[i] = sideOf(secs[i], secs[i + 1][0]);
            if (i > 0) back[i] = sideOf(secs[i], secs[i - 1][0]);
        }
        for (int i = 1; i <= n; i++) {
            V3[] s0 = secs[i - 1], s1 = secs[i];
            V3 axis = s0[0].add(s1[0]).mul(0.5);
            if (p.type() == Profile.Type.DRAWN) along[i] = direction(s0[0], s1[0]);
            // Per ring corner k: the outward normal of the triangle on each side of the edge s0[k]-s1[k].
            V3[] before = new V3[m], after = new V3[m];
            V3[][] tri1 = new V3[ringPanels][], tri2 = new V3[ringPanels][];
            boolean[] firstDiagonal = new boolean[ringPanels];
            for (int k = 0; k < ringPanels; k++) {
                int k1 = (k + 1) % m;
                V3 p00 = s0[1 + k], p01 = s0[1 + k1], p10 = s1[1 + k], p11 = s1[1 + k1];
                // Diagonal p00-p11: triangles (p00, p01, p11) and (p00, p11, p10); or p01-p10: (p00, p01, p10), (p01, p11, p10).
                boolean first = firstDiagonal(p00, p01, p10, p11, axis);
                tri1[k] = first ? new V3[] {p00, p01, p11} : new V3[] {p00, p01, p10};
                tri2[k] = first ? new V3[] {p00, p11, p10} : new V3[] {p01, p11, p10};
                firstDiagonal[k] = first;
                V3 nt1 = outward(tri1[k][0], tri1[k][1], tri1[k][2], axis), nt2 = outward(tri2[k][0], tri2[k][1], tri2[k][2], axis);
                // The edge p00-p10 (ring corner k) is in t2 on the first diagonal, t1 on the other; p01-p11 the reverse.
                after[k] = first ? nt2 : nt1;
                before[k1] = first ? nt1 : nt2;
                startNormal[i][k] = nt1;
                endNormal[i][k] = nt2;
            }
            for (int k = 0; notched && k < m; k++) {
                if (!closed && (k == 0 || k == m - 1)) continue;
                V3 axisWay = s1[0].sub(s0[0]), next = s0[1 + (k + 1) % m];
                cut0[i][k] = sectorCut(s0[1 + k], s1[1 + k], s0[0], axisWay, next);
                cut1[i][k] = sectorCut(s0[1 + k], s1[1 + k], s1[0], axisWay, next);
            }
            V3 u = along[i];
            for (int k = 0; k < ringPanels; k++) {
                int k1 = (k + 1) % m;
                Cut[] cuts = join(join(join(panelCuts(cut0[i], k, m), panelCuts(cut1[i], k, m)), ends), stretch(fore[i - 1], back[i]));
                prism(out, a, tri1[k], startNormal[i][k], wall, cuts, u);
                prism(out, a, tri2[k], endNormal[i][k], wall, cuts, u);
                // The diagonal, shared by both triangles.
                if (firstDiagonal[k]) wedge(out, a, s0[1 + k], s1[1 + k1], startNormal[i][k], endNormal[i][k], wall, cuts, u, u);
                else wedge(out, a, s0[1 + k1], s1[1 + k], startNormal[i][k], endNormal[i][k], wall, cuts, u, u);
            }
            // Round the ring: at a notch the cut panels already meet, and a wedge there would stand in the bore. Elsewhere
            // a drawn ring's wedge keeps to its two panels' sectors (when they span under half a turn: a convex wedge).
            for (int k = 0; k < m; k++) {
                if (notch[k] && cut0[i][k] != null) continue;
                // An open ring's end corner has no cut (nothing lies past it round the centre): the other side's alone.
                Cut[] cuts = NO_CUTS;
                int kb = (k - 1 + m) % m, ka = (k + 1) % m;
                boolean loEnd = !closed && kb == 0, hiEnd = !closed && ka == m - 1;
                if (narrow[k] || loEnd || hiEnd) {
                    Cut[] lo = loEnd ? NO_CUTS : pair(cut0[i][kb], cut1[i][kb], false), hi = hiEnd ? NO_CUTS : pair(cut0[i][ka], cut1[i][ka], true);
                    if (lo != null && hi != null) cuts = join(lo, hi);
                }
                wedge(out, a, s0[1 + k], s1[1 + k], before[k], after[k], wall, join(join(cuts, ends), stretch(fore[i - 1], back[i])), u, u);
            }
        }
        // Between sections, where the pipe bends: the ring edge between one step's panel and the next's.
        for (int i = 1; i < n; i++) {
            for (int k = 0; k < ringPanels; k++) {
                // On ring i: both steps' cuts exact there.
                Cut[] cuts = join(join(join(panelCuts(cut1[i], k, m), panelCuts(cut0[i + 1], k, m)), ends), stretch(fore[i - 1], back[i + 1]));
                wedge(out, a, secs[i][1 + k], secs[i][1 + (k + 1) % m], endNormal[i][k], startNormal[i + 1][k], wall, cuts, along[i], along[i + 1]);
            }
        }
        // At a joint: out to the shared ring plane, from this link's side.
        if (joined(g, link, true)) jointFill(out, a, secs[0], startNormal[1], ringPanels, wall, cut0[1], notched, along[1], ends);
        if (joined(g, link, false)) jointFill(out, a, secs[n], endNormal[n], ringPanels, wall, cut1[n], notched, along[n], ends);
        return out;
    }

    /**
     * Per ring corner, whether the corners either side of it are under half a turn apart round the centre (going
     * through it): then the sectors of its two panels together are convex, and its wedge can keep to them.
     */
    static boolean[] narrowCorners(double[][] corners, boolean closed) {
        int m = corners.length;
        boolean[] out = new boolean[m];
        for (int k = 0; k < m; k++) {
            if (!closed && (k == 0 || k == m - 1)) continue;
            double[] p = corners[(k - 1 + m) % m], r = corners[(k + 1) % m];
            out[k] = p[0] * r[1] - p[1] * r[0] > 0;
        }
        return out;
    }

    /**
     * Per ring corner, whether the outline turns inward there (clockwise, in a ring that goes counter-clockwise): a
     * drawn section's notch. Width, height and bank don't change which (they scale and turn the outline). A made
     * profile has none, and an open ring's two ends are no corner between panels.
     */
    static boolean[] notches(double[][] corners, boolean closed) {
        int m = corners.length;
        boolean[] out = new boolean[m];
        for (int k = 0; k < m; k++) {
            if (!closed && (k == 0 || k == m - 1)) continue;
            double[] p = corners[(k - 1 + m) % m], q = corners[k], r = corners[(k + 1) % m];
            out[k] = (q[0] - p[0]) * (r[1] - q[1]) - (q[1] - p[1]) * (r[0] - q[0]) < 0;
        }
        return out;
    }

    /**
     * A plane each brush of a panel keeps to one side of (normal . p >= offset). A drawn section goes once round the
     * centre with every edge facing out, so each panel has its own sector of the pipe, under half a turn: between
     * the planes through the axis and its two corners' lengthwise edges. Within its sector the panel is the bore's
     * only wall, so a brush on its outside kept to the sector never reaches the bore. Without the cut a panel's prism
     * pushed out along its own normal can cross a notch (or, thick and turning, a whole valley) into another
     * panel's part of the bore. docs/shapes-plan.md, drawn sections.
     */
    private record Cut(V3 normal, double offset) {
        Cut flipped() {
            return new Cut(normal.mul(-1), -offset);
        }
    }

    private static final Cut[] NO_CUTS = {};

    /** Numbers per plane in a brush's sides (nx, ny, nz, d). */
    private static final int PLANE = 4;

    /**
     * The sector cut at a corner whose lengthwise edge is e0-e1: the plane through it and the step's axis point
     * (through the corner and along the axis if the edge is pinched), facing the panel after (toward its far corner,
     * after); null if there's no such plane.
     */
    private static Cut sectorCut(V3 e0, V3 e1, V3 axis, V3 along, V3 after) {
        V3 edge = e1.sub(e0);
        V3 nrm = (edge.lengthSq() < TINY ? along : edge).cross(axis.sub(e0));
        if (nrm.lengthSq() < TINY) return null;
        nrm = nrm.normalized();
        if (nrm.dot(after.sub(e0)) < 0) nrm = nrm.mul(-1);
        return new Cut(nrm, nrm.dot(e0));
    }

    /**
     * The way a brush on a triangle with normal n is pushed out: along n, or for a drawn ring (along: the step's axis
     * direction) across the pipe, n without its part along the axis. A drawn ring's panel twisted or pinched can face
     * nearly along the pipe, and pushed along its normal by a thick wall would reach back over the steps before into
     * the bore there (an uneven ring turned is another shape at each step). Across, it keeps to its own stretch, and
     * is still outside its triangle (by the wall times the sine of its normal's angle
     * to the axis: thin where it faces along the pipe). A normal exactly along the axis is kept.
     */
    private static V3 across(V3 n, V3 along) {
        if (along == null) return n;
        V3 v = n.sub(along.mul(n.dot(along)));
        return v.lengthSq() < TINY ? n : v.normalized();
    }

    /** The unit direction from a to b, or null if they meet. */
    private static V3 direction(V3 a, V3 b) {
        V3 d = b.sub(a);
        return d.lengthSq() < TINY ? null : d.normalized();
    }

    /**
     * The side of a flat ring (axis point then corners) that toward is on: its plane (Newell's normal over every
     * corner), as a cut keeping to that side; null if the ring has no plane.
     */
    private static Cut sideOf(V3[] ring, V3 toward) {
        double nx = 0, ny = 0, nz = 0;
        for (int k = 1; k < ring.length; k++) {
            V3 p = ring[k], q = ring[k + 1 < ring.length ? k + 1 : 1];
            nx += (p.y - q.y) * (p.z + q.z);
            ny += (p.z - q.z) * (p.x + q.x);
            nz += (p.x - q.x) * (p.y + q.y);
        }
        V3 nrm = new V3(nx, ny, nz);
        if (nrm.lengthSq() < TINY) return null;
        nrm = nrm.normalized();
        if (nrm.dot(toward.sub(ring[0])) < 0) nrm = nrm.mul(-1);
        return new Cut(nrm, nrm.dot(ring[0]));
    }

    /** The cuts keeping between two ring sides (either may be null: no bound there). */
    private static Cut[] stretch(Cut fore, Cut back) {
        return join(only(fore), only(back));
    }

    /** A ring's corners this far (blocks) from its plane at most: flat. */
    private static final double FLAT = 1e-6;

    /** Whether a ring (axis point then corners) lies in one plane (it's pinched if not). */
    private static boolean flat(V3[] ring) {
        Cut c = sideOf(ring, ring[0]);
        if (c == null) return false;
        for (int k = 1; k < ring.length; k++) if (Math.abs(c.normal().dot(ring[k]) - c.offset()) > FLAT) return false;
        return true;
    }

    /** The outside of a plane through p with outward normal n (null if there's no normal): a cut keeping out of the bore. */
    private static Cut outside(V3 n, V3 p) {
        return n == null ? null : new Cut(n, n.dot(p));
    }

    /** The cuts panel k keeps inside: its first corner's (the side after it) and its second's (the side before). */
    private static Cut[] panelCuts(Cut[] at, int k, int m) {
        Cut lo = at[k], hi = at[(k + 1) % m];
        if (lo == null && hi == null) return NO_CUTS;
        if (lo == null) return new Cut[] {hi.flipped()};
        if (hi == null) return new Cut[] {lo};
        return new Cut[] {lo, hi.flipped()};
    }

    private static Cut[] join(Cut[] x, Cut[] y) {
        if (y.length == 0) return x;
        if (x.length == 0) return y;
        Cut[] out = Arrays.copyOf(x, x.length + y.length);
        System.arraycopy(y, 0, out, x.length, y.length);
        return out;
    }

    /**
     * A wedge along the edge e0-e1 filling the outside gap between two prisms pushed out along normals l and r, if
     * they part by at least WEDGE_MIN_DEGREES (nothing if either is missing: a pinched triangle).
     */
    private static void wedge(List<Brush> out, Node a, V3 e0, V3 e1, V3 l, V3 r, double wall, Cut[] cuts) {
        wedge(out, a, e0, e1, l, r, wall, cuts, null, null);
    }

    /**
     * As wedge, each side pushed out across the pipe of its own step (alongL, alongR: see across; null: along its
     * normal). Pushed across, a side's corners needn't be outside the other triangle (nor, folded past a right angle,
     * along their normals): the wedge then keeps to the outside of both, where the gap it fills is.
     */
    private static void wedge(List<Brush> out, Node a, V3 e0, V3 e1, V3 l, V3 r, double wall, Cut[] cuts, V3 alongL, V3 alongR) {
        if (l == null || r == null || l.dot(r) > WEDGE_MIN_COS) return;
        if (alongL != null || alongR != null) cuts = join(cuts, new Cut[] {outside(l, e0), outside(r, e0)});
        V3 pl = across(l, alongL).mul(wall), pr = across(r, alongR).mul(wall);
        add(out, a, cuts, new V3[] {e0, e1}, e0.add(pl), e1.add(pl), e0.add(pr), e1.add(pr));
    }

    /**
     * Fills from a link's end triangles (their outward normals, per ring panel) out to its end ring's plane: for each
     * ring edge, a wedge between the triangle's normal and the outward direction in the plane, square to the edge.
     * The link on the other side of the joint does the same from its side, and in the plane the two meet.
     */
    private static void jointFill(List<Brush> out, Node a, V3[] ring, V3[] normals, int ringPanels, double wall, Cut[] sectorCuts, boolean notched, V3 along, Cut[] ends) {
        int m = ring.length - 1;
        if (m < 3) return;
        V3 axis = ring[0];
        // The ring is flat (ringSection): its plane from three corners spread round it.
        V3 c0 = ring[1], c1 = ring[1 + m / 3], c2 = ring[1 + 2 * m / 3];
        V3 plane = c1.sub(c0).cross(c2.sub(c0));
        if (plane.lengthSq() < TINY) return;
        plane = plane.normalized();
        V3[] in = new V3[ringPanels];
        for (int k = 0; k < ringPanels; k++) {
            V3 e0 = ring[1 + k], e1 = ring[1 + (k + 1) % m];
            V3 d = plane.cross(e1.sub(e0));
            if (d.lengthSq() < TINY) continue;
            d = d.normalized();
            if (d.dot(e0.add(e1).mul(0.5).sub(axis)) < 0) d = d.mul(-1);
            in[k] = d;
        }
        // At each ring corner the two edges' fills part by the ring's bend there: each fill runs on past its corners
        // along its edge by wall x tan(half that bend), so the two overlap over the corner (a sweep's chord). The run-on
        // is a short wedge of its own at each end, sharing the edge's wedge's end corners: all prisms with parallel
        // edges, so flat exactly, every corner another brush's too.
        boolean closed = ringPanels == m;
        for (int k = 0; k < ringPanels; k++) {
            V3 n = normals[k], d = in[k];
            if (n == null || d == null || n.dot(d) > WEDGE_MIN_COS) continue;
            V3 e0 = ring[1 + k], e1 = ring[1 + (k + 1) % m], u = e1.sub(e0).normalized();
            Cut[] cuts = join(panelCuts(sectorCuts, k, m), ends);
            // The panel's side pushed as its prism is (across), the ring plane's as it lies.
            wedge(out, a, e0, e1, n, d, wall, cuts, along, null);
            V3 dBefore = closed || k > 0 ? in[(k - 1 + ringPanels) % ringPanels] : null;
            V3 dAfter = closed || k < ringPanels - 1 ? in[(k + 1) % ringPanels] : null;
            // Only over a convex corner: at a notch (a drawn section's inward corner) the edge carried on past its
            // corner runs into the bore, and the two fills already overlap outside.
            if (dBefore != null && ring[1 + (k - 1 + m) % m].sub(e0).dot(d) >= 0) dBefore = null;
            if (dAfter != null && ring[1 + (k + 2) % m].sub(e1).dot(d) >= 0) dAfter = null;
            double before = wall * halfBendTan(d, dBefore), after = wall * halfBendTan(d, dAfter);
            // A run-on lies past the corner, in the next panel's sector: a drawn ring keeps it there, and outside that
            // panel's end triangle (over a sharp corner it would otherwise reach round into the bore).
            int kb = (k - 1 + ringPanels) % ringPanels, ka = (k + 1) % ringPanels;
            Cut[] cutsBefore = notched ? join(join(panelCuts(sectorCuts, kb, m), only(outside(normals[kb], e0))), ends) : NO_CUTS;
            Cut[] cutsAfter = notched ? join(join(panelCuts(sectorCuts, ka, m), only(outside(normals[ka], e1))), ends) : NO_CUTS;
            if (before > TINY) wedge(out, a, e0.sub(u.mul(before)), e0, n, d, wall, cutsBefore, along, null);
            if (after > TINY) wedge(out, a, e1, e1.add(u.mul(after)), n, d, wall, cutsAfter, along, null);
        }
    }

    /** A corner's two sector cuts (flipped: kept to the side before it), or null if it hasn't both. */
    private static Cut[] pair(Cut c0, Cut c1, boolean flipped) {
        if (c0 == null || c1 == null) return null;
        return flipped ? new Cut[] {c0.flipped(), c1.flipped()} : new Cut[] {c0, c1};
    }

    private static Cut[] only(Cut c) {
        return c == null ? NO_CUTS : new Cut[] {c};
    }

    /** tan of half the angle between two unit directions (0 if there's no other one: an open ring's end). */
    private static double halfBendTan(V3 d, V3 other) {
        if (other == null) return 0;
        double cos = Math.max(-1, Math.min(1, d.dot(other)));
        return Math.tan(Math.acos(cos) / 2);
    }

    /** Whether a link meets another at this end (Generator.pair joins them there): its ring there is shared. */
    private static boolean joined(Graph g, Graph.Link link, boolean atStart) {
        Graph.Link[] p = pair(g, g.node(atStart ? link.from() : link.to()));
        return p != null && p[atStart ? 1 : 0].equals(link);
    }

    /** Creases at least this sharp (degrees) get a wedge filling the gap their prisms leave outside. */
    static final double WEDGE_MIN_DEGREES = 2;
    private static final double WEDGE_MIN_COS = Math.cos(Math.toRadians(WEDGE_MIN_DEGREES));

    /** A triangle's unit normal pointing away from the axis point, or null if it has no area (pinched). */
    private static V3 outward(V3 p, V3 q, V3 r, V3 axis) {
        V3 nrm = q.sub(p).cross(r.sub(p));
        double len = nrm.length();
        if (len < TINY) return null;
        nrm = nrm.mul(1 / len);
        return nrm.dot(p.add(q).add(r).mul(1.0 / 3).sub(axis)) < 0 ? nrm.mul(-1) : nrm;
    }

    /** A triangle pushed out along its normal by wall: a prism whose every face is flat exactly. */
    private static void prism(List<Brush> out, Node a, V3[] tri, V3 nrm, double wall, Cut[] cuts) {
        prism(out, a, tri, nrm, wall, cuts, null);
    }

    /** As prism, pushed out across the pipe (across: see wedge; null: along the normal). */
    private static void prism(List<Brush> out, Node a, V3[] tri, V3 nrm, double wall, Cut[] cuts, V3 along) {
        if (nrm == null) return;
        V3 off = across(nrm, along).mul(wall);
        add(out, a, cuts, tri, tri[0].add(off), tri[1].add(off), tri[2].add(off));
    }

    /**
     * A pipe's inside semi-axes {across, up} from the node's width and height: a tube's ellipse is width x height; a
     * half-pipe's half ellipse is width rim to rim and height deep; a quarter-pipe's quadrant width out and height up.
     */
    static double[] semiAxes(Profile.Type type, double width, double height) {
        return switch (type) {
            case TUBE -> new double[] {width / 2, height / 2};
            case HALF_PIPE -> new double[] {width / 2, height};
            default -> new double[] {width, height};
        };
    }

    /** Whether the ring goes all the way round (a tube with no slot, a closed drawn section): its last panel joins its first. */
    public static boolean closedRing(Profile p) {
        return switch (p.type()) {
            case TUBE -> p.slot() == 0;
            case DRAWN -> p.section().closed();
            default -> false;
        };
    }

    /**
     * The ring's corners as {across, up} for semi-axes of 1: round the ellipse at ringAngles for the made profiles
     * ({sin phi, -cos phi}: times rx and ry, the same doubles as rx sin phi and -ry cos phi, a sign moves exactly), the
     * section's own for a drawn one.
     */
    static double[][] ringCorners(Profile p, Node.Sides sides) {
        if (p.type() == Profile.Type.DRAWN) {
            List<Section.Corner> pts = p.section().points();
            double[][] out = new double[pts.size()][];
            for (int k = 0; k < out.length; k++) out[k] = new double[] {pts.get(k).x(), pts.get(k).y()};
            return out;
        }
        double[] angles = ringAngles(p, sides);
        double[][] out = new double[angles.length][];
        for (int k = 0; k < out.length; k++) out[k] = new double[] {Math.sin(angles[k]), -Math.cos(angles[k])};
        return out;
    }

    /**
     * The ring's corner angles (radians from straight down, toward the right positive). A closed tube's are the
     * panels' starts (the last panel ends on the first); an open profile's run from its one end to its other. A part
     * of the ring gets its share of the whole ring's panels (at least one).
     */
    static double[] ringAngles(Profile p, Node.Sides sides) {
        double from, to;
        switch (p.type()) {
            case TUBE -> {
                double half = Math.toRadians(p.slot()) / 2;
                from = half;
                to = 2 * Math.PI - half;
            }
            case HALF_PIPE -> {
                from = -Math.PI / 2;
                to = Math.PI / 2;
            }
            default -> {
                boolean left = sides == Node.Sides.LEFT;
                from = left ? -Math.PI / 2 : 0;
                to = left ? 0 : Math.PI / 2;
            }
        }
        double share = (to - from) / (2 * Math.PI);
        int steps = Math.max(1, (int) Math.round(p.panels() * share));
        boolean closed = closedRing(p);
        double[] out = new double[closed ? steps : steps + 1];
        for (int i = 0; i < out.length; i++) out[i] = from + (to - from) * i / steps;
        return out;
    }

    /**
     * A pipe's section at an axis point heading along tangent: {axis, inside corners...}. An inside corner at angle
     * phi (from straight down, toward the right) is (across, up) = (rx sin phi, -ry cos phi) from the axis; the whole
     * ring is then turned about the axis by bank degrees (positive: the right side down, as a ramp banks).
     */
    /**
     * A pipe's inside ring at a point, looking along the ramp: each corner as {across (right positive), up} from the
     * axis, in ring order, as ringSection places them (for the settings screen's picture). A closed ring's last
     * corner joins its first.
     */
    public static double[][] ringOutline(Node n) {
        Profile p = n.profile();
        double[] axes = semiAxes(p.type(), n.width(), n.height());
        double[][] corners = ringCorners(p, n.sides());
        double b = Math.toRadians(n.bank()), cos = Math.cos(b), sin = Math.sin(b);
        double[][] out = new double[corners.length][];
        for (int k = 0; k < corners.length; k++) {
            double across = axes[0] * corners[k][0], up = axes[1] * corners[k][1];
            out[k] = new double[] {across * cos + up * sin, -across * sin + up * cos};
        }
        return out;
    }

    static V3[] ringSection(V3 axis, V3 tangent, double rx, double ry, double bank, double[][] corners) {
        V3 right = horizontal(tangent).cross(V3.UP).normalized();
        double b = Math.toRadians(bank), cos = Math.cos(b), sin = Math.sin(b);
        int m = corners.length;
        V3[] out = new V3[1 + m];
        out[0] = axis;
        for (int k = 0; k < m; k++) {
            out[1 + k] = axis.add(rolled(right, rx * corners[k][0], ry * corners[k][1], cos, sin));
        }
        return out;
    }

    /**
     * Keeps a bend tighter than the ramp is wide from folding over itself. On the inside of such a bend a section's
     * base corner would land behind the last one's (against the way the ridge goes), the pieces would cross, and
     * their slanted end faces and bevels would stick out of the slope: a rampbug at the source. Such a corner stays
     * where the last section had it instead, so the inside of a tight bend is a fan round one point.
     * The end sections are shared with the neighbouring links at a joint, so they never move: a forward pass pins
     * inner sections' corners to the one before, then a backward pass pins any still ahead of the next one (near
     * the end) to it. docs/physics.md section 15.
     */
    static void pinch(V3[][] secs) {
        pinch(secs, false);
    }

    /**
     * As pinch; along the axis itself if alongAxis (a drawn pipe's ring), not level. A drawn ring may turn fast on a
     * sloping pipe, and its corners' turning has a level part: measured level, the corners on one side would seem to
     * go back, stay pinned while the rest went on, and then jump (a panel lying along the pipe). Along the axis,
     * turning moves no corner back; only folding over does.
     */
    static void pinch(V3[][] secs, boolean alongAxis) {
        int n = secs.length - 1;
        for (int i = 1; i < n; i++) pinTo(secs[i - 1], secs[i], secs[i - 1], secs[i], alongAxis);
        for (int i = n - 1; i >= 1; i--) pinTo(secs[i], secs[i + 1], secs[i + 1], secs[i], alongAxis);
    }

    /** Pins corners of target to source where, going from 'from' to 'to', a corner moves less than the ridge allows. */
    private static void pinTo(V3[] from, V3[] to, V3[] source, V3[] target, boolean alongAxis) {
        V3 way = alongAxis ? to[0].sub(from[0]) : to[0].sub(from[0]).withY(0);
        if (way.lengthSq() < TINY) return;
        for (int k = 1; k < target.length; k++) {
            V3 moved = alongAxis ? to[k].sub(from[k]) : to[k].sub(from[k]).withY(0);
            if (moved.dot(way) < PINCH_MIN * way.lengthSq()) target[k] = source[k];
        }
    }

    /**
     * A base corner must move along the ridge's way by at least this share of the ridge's own step, or it is pinched:
     * corners that barely move make sliver pieces whose end faces stand almost along the slope.
     */
    static final double PINCH_MIN = 0.05;

    /** Adds the convex piece around these sections (and points), in the link's first node's colour and block. */
    private static void add(List<Brush> out, Node a, V3[] sec, V3... more) {
        add(out, a, NO_CUTS, sec, more);
    }

    /**
     * As add, the piece kept to each of cuts (Generator.Cut: a drawn ring's sectors): its hull's sides and one per
     * cut, the brush they bound (a side that ends up carrying no face drops out).
     */
    private static void add(List<Brush> out, Node a, Cut[] cuts, V3[] sec, V3... more) {
        List<V3> pts = new ArrayList<>(sec.length + more.length);
        for (V3 p : sec) pts.add(p);
        for (V3 p : more) pts.add(p);
        Brush piece = Brush.hull(0, 0, a.color(), pts);
        if (piece != null && cuts.length > 0) {
            double[] planes = java.util.Arrays.copyOf(piece.sides, piece.sides.length + cuts.length * PLANE);
            for (int i = 0; i < cuts.length; i++) {
                // A side is n . p <= d; a cut keeps n . p >= offset.
                V3 n = cuts[i].normal();
                int at = piece.sides.length + i * PLANE;
                planes[at] = -n.x;
                planes[at + 1] = -n.y;
                planes[at + 2] = -n.z;
                planes[at + 3] = -cuts[i].offset();
            }
            piece = Brush.fromPlanes(0, 0, a.color(), planes);
        }
        if (piece != null) out.add(a.texture().isEmpty() ? piece : piece.withMaterial(Palette.material(a.texture())));
    }

    /** Whether a chain ends at this node (one link) with a pointed cap. */
    private static boolean pointedEnd(Graph g, Node n) {
        return n.joint().cap() == Node.Joint.Cap.POINTED && g.into(n.id()).size() + g.outOf(n.id()).size() == 1;
    }

    /**
     * The pair of links that join at a node, {in, out}: its only link in and only link out, or at a branch or merge
     * (one link on one side, several on the other) the single one and the one that carries on from it (the node's
     * Joint.through if it names one, else the one going straightest). Null when nothing joins there.
     */
    static Graph.Link[] pair(Graph g, Node at) {
        return pair(g, at, null);
    }

    /** pair, with the links gathered (adj), or asking the graph (null). */
    private static Graph.Link[] pair(Graph g, Node at, Adjacency adj) {
        List<Graph.Link> in = adj == null ? g.into(at.id()) : adj.into(at.id()), out = adj == null ? g.outOf(at.id()) : adj.outOf(at.id());
        if (in.isEmpty() || out.isEmpty() || in.size() > 1 && out.size() > 1) return null;
        if (in.size() == 1 && out.size() == 1) return new Graph.Link[] {in.get(0), out.get(0)};
        if (in.size() == 1) {
            Graph.Link only = in.get(0);
            return new Graph.Link[] {only, carrying(g, at, out, horizontal(at.at().sub(g.node(only.from()).at())), false)};
        }
        Graph.Link only = out.get(0);
        return new Graph.Link[] {carrying(g, at, in, horizontal(g.node(only.to()).at().sub(at.at())), true), only};
    }

    /** Of these links on one side of a node, the one its through names, else the one closest to going along way. */
    private static Graph.Link carrying(Graph g, Node at, List<Graph.Link> options, V3 way, boolean incoming) {
        Graph.Link best = null;
        double straightest = Double.NEGATIVE_INFINITY;
        for (Graph.Link l : options) {
            long other = incoming ? l.from() : l.to();
            if (other == at.joint().through()) return l;
            V3 d = incoming ? at.at().sub(g.node(other).at()) : g.node(other).at().sub(at.at());
            double along = horizontal(d).dot(way);
            if (along > straightest) {
                straightest = along;
                best = l;
            }
        }
        return best;
    }

    /**
     * The neighbours a node's through may name: at a branch its links out's ends, at a merge its links in's
     * starts; none elsewhere (the settings screen offers them).
     */
    public static List<Long> throughOptions(Graph g, long id) {
        List<Graph.Link> in = g.into(id), out = g.outOf(id);
        List<Long> ids = new ArrayList<>();
        if (in.size() == 1 && out.size() > 1) for (Graph.Link l : out) ids.add(l.to());
        if (out.size() == 1 && in.size() > 1) for (Graph.Link l : in) ids.add(l.from());
        return ids;
    }

    /** The neighbour that carries on through a branch or merge (its through, or the straightest), or AUTO for none. */
    public static long carriesOn(Graph g, long id) {
        Node n = g.node(id);
        Graph.Link[] p = n == null || throughOptions(g, id).isEmpty() ? null : pair(g, n);
        if (p == null) return Node.Joint.AUTO;
        return g.outOf(id).size() > 1 ? p[1].to() : p[0].from();
    }

    /** The ridge of a link sampled at samples + 1 evenly spaced points from its first node to its second (build view). */
    public static List<V3> ridge(Graph g, Graph.Link link, int samples) {
        Curve c = curve(g, g.node(link.from()), g.node(link.to()));
        int n = Math.max(1, samples);
        List<V3> out = new ArrayList<>(n + 1);
        for (int i = 0; i <= n; i++) out.add(c.at(i / (double) n));
        return out;
    }

    /**
     * The arc bend that puts a link's middle at (or, in plan, nearest) this point: how far it sits to the right of
     * the chord from a to b, over the chord's length, clamped to the curvature limits (the bend handle's drag). 0 for
     * links too short to bend.
     */
    public static double bendThrough(V3 a, V3 b, V3 at) {
        V3 chord = b.sub(a).withY(0);
        double len = chord.length();
        if (len < TINY) return 0;
        V3 right = chord.mul(1 / len).cross(V3.UP).normalized();
        V3 mid = a.add(b).mul(0.5);
        double off = at.sub(mid).withY(0).dot(right) / len;
        return Math.max(-Node.MAX_CURVATURE, Math.min(Node.MAX_CURVATURE, off));
    }

    private static int pieces(Node a, Graph.Segment s, Curve c) {
        if (s.pieces() > 0) return s.pieces();
        if (c instanceof Straight) return 1;
        return Math.max(1, Math.min(Node.MAX_SEGMENTS, (int) Math.ceil(c.length() / STEP)));
    }

    /**
     * The section at a ridge point heading along tangent: the ridge, and the base corners rightHalf to the right and
     * leftHalf to the left, height below (right first), the whole profile then rolled about the ridge by bank degrees
     * (positive: the right side down). One-sided: the ridge, its one base corner, and the point under the ridge.
     */
    static V3[] section(V3 ridge, V3 tangent, double rightHalf, double leftHalf, double height, double bank, Node.Sides sides) {
        V3 t = horizontal(tangent);
        V3 right = t.cross(V3.UP).normalized();
        double b = Math.toRadians(bank), cos = Math.cos(b), sin = Math.sin(b);
        V3 r = ridge.add(rolled(right, rightHalf, -height, cos, sin));
        V3 l = ridge.add(rolled(right, -leftHalf, -height, cos, sin));
        V3 under = ridge.add(rolled(right, 0, -height, cos, sin));
        return switch (sides) {
            case BOTH -> new V3[] {ridge, r, l};
            case RIGHT -> new V3[] {ridge, r, under};
            case LEFT -> new V3[] {ridge, l, under};
        };
    }

    /** The offset across (along right) and up, rolled so that across tips down by the bank's angle. */
    private static V3 rolled(V3 right, double across, double up, double cos, double sin) {
        double x = across * cos + up * sin, y = -across * sin + up * cos;
        return right.mul(x).add(new V3(0, y, 0));
    }

    private record Mitre(V3 dir, double widen) {}

    /**
     * The direction the section at a link's start (or end) faces, and how much wider it is: the bisector of the way
     * in and the way out where the link is one of the pair joining at that node, else the curve's own. (At a smooth
     * joint the curves already share a direction there, so that is the bisector, with no widening.)
     */
    private static Mitre mitre(Graph g, Graph.Link link, boolean atStart, V3 own) {
        Node at = g.node(atStart ? link.from() : link.to());
        Graph.Link[] p = pair(g, at);
        if (p == null || !p[atStart ? 1 : 0].equals(link)) return new Mitre(own, 1);
        Node before = g.node(p[0].from()), after = g.node(p[1].to());
        V3 tin = horizontal(curve(g, before, at).tangent(1)), tout = horizontal(curve(g, at, after).tangent(0));
        V3 bis = tin.add(tout);
        if (bis.lengthSq() < TINY) return new Mitre(own, 1); // doubling straight back: no mitre
        bis = bis.normalized();
        double cos = Math.max(1 / MAX_MITRE, bis.dot(tin));
        return new Mitre(bis, 1 / cos);
    }

    private static V3 horizontal(V3 v) {
        V3 h = v.withY(0);
        return h.lengthSq() < TINY ? FALLBACK : h.normalized();
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    // --- curves ---

    /** A ridge curve from t = 0 (the link's first node) to t = 1. */
    interface Curve {
        V3 at(double t);

        default V3 tangent(double t) {
            double t0 = Math.max(0, t - DT), t1 = Math.min(1, t + DT);
            return at(t1).sub(at(t0));
        }

        /** The derivative by t (blocks per whole curve). */
        default V3 velocity(double t) {
            double t0 = Math.max(0, t - DT), t1 = Math.min(1, t + DT);
            return at(t1).sub(at(t0)).mul(1 / (t1 - t0));
        }

        default double length() {
            double len = 0;
            V3 p = at(0);
            int steps = 64;
            for (int i = 1; i <= steps; i++) {
                V3 q = at(i / (double) steps);
                len += q.sub(p).length();
                p = q;
            }
            return len;
        }
    }

    /**
     * A curve bent near its ends to new end velocities: the added Hermite terms are zero at both ends and change
     * only the velocity at their own end, so the curve still runs from node to node.
     */
    private record Smoothed(Curve raw, V3 d0, V3 d1) implements Curve {
        @Override
        public V3 at(double t) {
            double t2 = t * t, t3 = t2 * t;
            return raw.at(t).add(d0.mul(t3 - 2 * t2 + t)).add(d1.mul(t3 - t2));
        }
    }

    /** The ridge from a to b: the link's own curve, bent near a node with a smooth joint to keep its direction there. */
    static Curve curve(Graph g, Node a, Node b) {
        Curve raw = rawCurve(g, a, b);
        V3 m0 = smoothEnd(g, a, b, true, raw), m1 = smoothEnd(g, a, b, false, raw);
        if (m0 == null && m1 == null) return raw;
        return new Smoothed(raw, m0 == null ? V3.ZERO : m0.sub(raw.velocity(0)), m1 == null ? V3.ZERO : m1.sub(raw.velocity(1)));
    }

    /**
     * The velocity a smooth joint gives the link from a to b at its start (or end): along the bisector of the way
     * in and the way out (the joining links' own curves), as fast as the link already is there. Null where that
     * node isn't smooth, the link isn't one of the pair joining there, or it already goes straight through.
     */
    private static V3 smoothEnd(Graph g, Node a, Node b, boolean atStart, Curve raw) {
        Node at = atStart ? a : b;
        if (!at.joint().smooth()) return null;
        Graph.Link[] p = pair(g, at);
        if (p == null || !p[atStart ? 1 : 0].equals(new Graph.Link(a.id(), b.id()))) return null;
        V3 vin = atStart ? rawCurve(g, g.node(p[0].from()), a).velocity(1) : raw.velocity(1);
        V3 vout = atStart ? raw.velocity(0) : rawCurve(g, b, g.node(p[1].to())).velocity(0);
        if (vin.lengthSq() < TINY || vout.lengthSq() < TINY) return null;
        V3 din = vin.normalized(), dout = vout.normalized();
        if (din.dot(dout) > STRAIGHT_COS) return null;
        V3 bis = din.add(dout);
        if (bis.lengthSq() < TINY) return null; // doubling straight back: no direction to keep
        return bis.normalized().mul((atStart ? vout : vin).length());
    }

    /** A straight link: one piece is enough. */
    private record Straight(V3 a, V3 b) implements Curve {
        @Override
        public V3 at(double t) {
            return lerpV(a, b, t);
        }
    }

    /** The links into and out of each node, gathered once, so walking a long run of auto arcs stays linear. */
    private record Adjacency(Map<Long, List<Graph.Link>> in, Map<Long, List<Graph.Link>> out) {
        static Adjacency of(Graph g) {
            Map<Long, List<Graph.Link>> in = new HashMap<>(), out = new HashMap<>();
            for (Graph.Link l : g.links()) {
                out.computeIfAbsent(l.from(), k -> new ArrayList<>()).add(l);
                in.computeIfAbsent(l.to(), k -> new ArrayList<>()).add(l);
            }
            return new Adjacency(in, out);
        }

        List<Graph.Link> into(long id) {
            return in.getOrDefault(id, List.of());
        }

        List<Graph.Link> outOf(long id) {
            return out.getOrDefault(id, List.of());
        }
    }

    /** Three points this close to a line (twice the triangle's area over the longest side squared) make no circle. */
    private static final double COLLINEAR = 1e-6;
    /**
     * A 3-point circle wider than this many times the three points' longest side is taken as a line: its short arc
     * is within 1/128 of one, and its long way round (points doubling back) would be a huge detour.
     */
    static final double MAX_CIRCLE_SPAN = 16;

    /** The link's own curve from a to b (its segment's kind, or a custom shape), before any smoothing. */
    private static Curve rawCurve(Graph g, Node a, Node b) {
        NodeShapes.Shape custom = NodeShapes.get(a.shape());
        if (custom != null) {
            V3 before = before(g, a, b), after = after(g, a, b);
            return t -> {
                try {
                    V3 q = custom.at(a, b, before, after, t);
                    if (q != null && q.isFinite()) return q;
                } catch (RuntimeException e) {
                    // another mod's shape failed: this link goes straight
                }
                return lerpV(a.at(), b.at(), t);
            };
        }
        Graph.Segment seg = g.segment(a.id(), b.id());
        Curve through = throughArc(g, a, b, seg, null);
        if (through != null) return through;
        return switch (seg.curve()) {
            case LINE, ARC3 -> new Straight(a.at(), b.at());
            case ARC -> arc(a.at(), b.at(), Node.auto(seg.bend()) ? autoBend(g, a, b) : seg.bend());
            case SPLINE -> {
                V3 p0 = before(g, a, b), p3 = after(g, a, b);
                V3 p1 = a.at(), p2 = b.at();
                // A cardinal spline: each end's tangent scaled down by its node's tension (0: Catmull-Rom).
                V3 m1 = p2.sub(p0).mul((1 - a.joint().tension()) / 2), m2 = p3.sub(p1).mul((1 - b.joint().tension()) / 2);
                yield t -> hermite(p1, m1, p2, m2, t);
            }
        };
    }

    /**
     * The link from a to b as half of a 3-point arc: the circle through a's node before, a and b when a is an ARC3
     * point, else through a, b and b's node after when b is one (each where that point joins the link to another).
     * A link with its own segment is half of one only if its curve is ARC3 (then through either end that joins it on).
     * Straight if the three points make no circle (in a line); null if neither end is such a point. adj: the links
     * gathered (or null: ask the graph).
     */
    private static Curve throughArc(Graph g, Node a, Node b, Graph.Segment seg, Adjacency adj) {
        Graph.Link l = new Graph.Link(a.id(), b.id());
        boolean own = g.ownSegment(l);
        if (own && seg.curve() != Node.Kind.ARC3) return null;
        V3 other = null;
        if (own || a.kind() == Node.Kind.ARC3) {
            Graph.Link[] p = pair(g, a, adj);
            if (p != null && p[1].equals(l)) other = g.node(p[0].from()).at();
        }
        if (other == null && (own || b.kind() == Node.Kind.ARC3)) {
            Graph.Link[] p = pair(g, b, adj);
            if (p != null && p[0].equals(l)) other = g.node(p[1].to()).at();
        }
        if (other == null) return null;
        Curve c = circleArc(a.at(), b.at(), other);
        return c != null ? c : new Straight(a.at(), b.at());
    }

    /** Whether a link's curve is an arc it settles AUTO (not a custom shape's, nor half of a 3-point arc). */
    private static boolean autoArc(Graph g, Node a, Node b, Adjacency adj) {
        Graph.Segment seg = g.segment(a.id(), b.id());
        return seg.curve() == Node.Kind.ARC && Node.auto(seg.bend()) && NodeShapes.get(a.shape()) == null
            && throughArc(g, a, b, seg, adj) == null;
    }

    /**
     * From a to b round the circle (in plan) through a, b and other, the way that doesn't pass other; the height
     * goes linearly from a's to b's. Null if the three are in a line (or two are one point), or so nearly that the
     * circle is wider than MAX_CIRCLE_SPAN times their longest side.
     */
    static Curve circleArc(V3 a, V3 b, V3 other) {
        double bx = b.x - a.x, bz = b.z - a.z, cx = other.x - a.x, cz = other.z - a.z;
        double d = 2 * (bx * cz - bz * cx);
        double longest = Math.max(bx * bx + bz * bz, Math.max(cx * cx + cz * cz, (cx - bx) * (cx - bx) + (cz - bz) * (cz - bz)));
        if (longest < TINY || Math.abs(d) < COLLINEAR * longest) return null;
        double b2 = bx * bx + bz * bz, c2 = cx * cx + cz * cz;
        double ux = (cz * b2 - bz * c2) / d, uz = (bx * c2 - cx * b2) / d;
        V3 centre = new V3(a.x + ux, 0, a.z + uz);
        double r = Math.hypot(ux, uz);
        if (r > MAX_CIRCLE_SPAN * Math.sqrt(longest)) return null;
        double a0 = Math.atan2(a.z - centre.z, a.x - centre.x), a1 = Math.atan2(b.z - centre.z, b.x - centre.x);
        double ao = Math.atan2(other.z - centre.z, other.x - centre.x);
        double sweep = wrap(a1 - a0);
        if (between(a0, wrap(ao - a0), sweep)) sweep = sweep > 0 ? sweep - 2 * Math.PI : sweep + 2 * Math.PI;
        double s = sweep;
        return t -> {
            double ang = a0 + s * t;
            return new V3(centre.x + r * Math.cos(ang), a.y + (b.y - a.y) * t, centre.z + r * Math.sin(ang));
        };
    }

    /**
     * The bend of an AUTO arc from a to b, settled with the whole run of auto arcs it's in, so neighbouring ones
     * meet without a corner however long the run. From the fixed ramp before the run: the first arc leaves along the
     * way that ramp arrives, each next one along the way the last arrives. With nothing fixed before it (the run
     * starts a chain): back from the fixed ramp after it, each arriving along the way the next one leaves; with
     * nothing fixed after either, the last turns Node.DEFAULT_CURVATURE. A closed loop of auto arcs: the default.
     * Past a half circle, a half circle.
     */
    private static double autoBend(Graph g, Node a, Node b) {
        Adjacency adj = Adjacency.of(g);
        // Back along the run to the ramp before it.
        java.util.ArrayDeque<Node[]> run = new java.util.ArrayDeque<>();
        run.addFirst(new Node[] {a, b});
        java.util.Set<Long> seen = new java.util.HashSet<>();
        seen.add(a.id());
        Node from = a, to = b;
        V3 before = null;
        while (true) {
            Graph.Link[] p = pair(g, from, adj);
            if (p == null || !p[1].equals(new Graph.Link(from.id(), to.id()))) break;
            Node prev = g.node(p[0].from());
            if (!autoArc(g, prev, from, adj)) {
                before = rawCurve(g, prev, from).velocity(1).withY(0);
                break;
            }
            if (!seen.add(prev.id())) return Node.DEFAULT_CURVATURE; // round a loop of auto arcs: nothing fixed
            run.addFirst(new Node[] {prev, from});
            to = from;
            from = prev;
        }
        if (before != null && before.lengthSq() > TINY) {
            V3 way = before;
            double bend = 0;
            for (Node[] l : run) {
                V3 chord = l[1].at().sub(l[0].at()).withY(0);
                if (chord.lengthSq() < TINY) {
                    bend = 0;
                    continue;
                }
                bend = bendLeaving(chord, way);
                way = arriving(chord, bend);
            }
            return bend;
        }
        // Nothing fixed before: on along the run to the ramp after it, then settle back from there to this link.
        List<Node[]> ahead = new ArrayList<>();
        ahead.add(new Node[] {a, b});
        java.util.Set<Long> seenAhead = new java.util.HashSet<>();
        seenAhead.add(b.id());
        from = a;
        to = b;
        V3 after = null;
        while (true) {
            Graph.Link[] p = pair(g, to, adj);
            if (p == null || !p[0].equals(new Graph.Link(from.id(), to.id()))) break;
            Node next = g.node(p[1].to());
            if (!autoArc(g, to, next, adj)) {
                V3 out = rawCurve(g, to, next).velocity(0).withY(0);
                if (out.lengthSq() > TINY) after = out;
                break;
            }
            if (!seenAhead.add(next.id())) return Node.DEFAULT_CURVATURE;
            ahead.add(new Node[] {to, next});
            from = to;
            to = next;
        }
        V3 way = after;
        double bend = Node.DEFAULT_CURVATURE;
        for (int i = ahead.size() - 1; i >= 0; i--) {
            V3 chord = ahead.get(i)[1].at().sub(ahead.get(i)[0].at()).withY(0);
            if (chord.lengthSq() < TINY) {
                bend = 0;
                continue;
            }
            // An arc is symmetric about its chord: arriving along way is leaving along way mirrored.
            bend = way == null ? Node.DEFAULT_CURVATURE : -bendLeaving(chord, way);
            way = leaving(chord, bend);
        }
        return bend;
    }

    /** The way an arc with this bend leaves along its chord: half its turn off the chord (bend = tan(half) / 2). */
    private static V3 leaving(V3 chord, double bend) {
        V3 dir = chord.normalized(), right = dir.cross(V3.UP).normalized();
        double half = 2 * Math.atan(2 * bend);
        return dir.mul(Math.cos(half)).add(right.mul(Math.sin(half)));
    }

    /** The way an arc with this bend arrives: its leaving way mirrored in the chord. */
    private static V3 arriving(V3 chord, double bend) {
        V3 dir = chord.normalized(), right = dir.cross(V3.UP).normalized();
        double half = 2 * Math.atan(2 * bend);
        return dir.mul(Math.cos(half)).sub(right.mul(Math.sin(half)));
    }

    /**
     * The arc bend that leaves along way: the angle from the chord to way (positive to the right) is half the arc's
     * turn, so the bend is tan(angle / 2) / 2, up to a half circle either way.
     */
    static double bendLeaving(V3 chord, V3 way) {
        V3 dir = chord.withY(0).normalized(), right = dir.cross(V3.UP).normalized();
        double angle = Math.atan2(way.dot(right), way.dot(dir));
        if (Math.abs(angle) >= Math.PI / 2) return Math.copySign(Node.MAX_CURVATURE, angle);
        return Math.tan(angle / 2) / 2;
    }

    /** The node before a that joins the link from a to b (Generator.pair), else a mirrored away from b. */
    private static V3 before(Graph g, Node a, Node b) {
        Graph.Link[] p = pair(g, a);
        return p != null && p[1].equals(new Graph.Link(a.id(), b.id())) ? g.node(p[0].from()).at() : a.at().sub(b.at().sub(a.at()));
    }

    /** The node after b that joins the link from a to b, else b mirrored away from a. */
    private static V3 after(Graph g, Node a, Node b) {
        Graph.Link[] p = pair(g, b);
        return p != null && p[0].equals(new Graph.Link(a.id(), b.id())) ? g.node(p[1].to()).at() : b.at().add(b.at().sub(a.at()));
    }

    private static V3 lerpV(V3 a, V3 b, double t) {
        return a.add(b.sub(a).mul(t));
    }

    /**
     * A circular arc (in plan) from a to b bulging to the right of a-to-b by curvature times the distance; the height
     * goes linearly from a's to b's.
     */
    static Curve arc(V3 a, V3 b, double curvature) {
        V3 chord = b.sub(a).withY(0);
        double len = chord.length();
        double sag = curvature * len;
        if (Math.abs(sag) < TINY || len < TINY) return t -> lerpV(a, b, t);
        V3 dir = chord.mul(1 / len), right = dir.cross(V3.UP).normalized();
        // A circle through a, b and the bulge point m + right*sag: its centre sits on the perpendicular at the middle.
        double r = (len * len / 4 + sag * sag) / (2 * Math.abs(sag));
        V3 mid = a.add(b).mul(0.5).withY(0);
        V3 centre = mid.add(right.mul(Math.signum(sag) * (Math.abs(sag) - r)));
        double a0 = Math.atan2(a.z - centre.z, a.x - centre.x), a1 = Math.atan2(b.z - centre.z, b.x - centre.x);
        V3 bulge = mid.add(right.mul(sag));
        double am = Math.atan2(bulge.z - centre.z, bulge.x - centre.x);
        // Sweep from a0 to a1 the way that passes the bulge point.
        double sweep = wrap(a1 - a0);
        if (!between(a0, wrap(am - a0), sweep)) sweep = sweep > 0 ? sweep - 2 * Math.PI : sweep + 2 * Math.PI;
        double s = sweep;
        return t -> {
            double ang = a0 + s * t;
            return new V3(centre.x + r * Math.cos(ang), a.y + (b.y - a.y) * t, centre.z + r * Math.sin(ang));
        };
    }

    /** An angle in (-pi, pi]. */
    private static double wrap(double x) {
        while (x <= -Math.PI) x += 2 * Math.PI;
        while (x > Math.PI) x -= 2 * Math.PI;
        return x;
    }

    /** Whether the offset off (from the start) lies within a sweep (either sign). */
    private static boolean between(double start, double off, double sweep) {
        return sweep >= 0 ? off >= 0 && off <= sweep : off <= 0 && off >= sweep;
    }

    /** The cubic from p1 (velocity m1) to p2 (velocity m2). */
    private static V3 hermite(V3 p1, V3 m1, V3 p2, V3 m2, double t) {
        double t2 = t * t, t3 = t2 * t;
        return p1.mul(2 * t3 - 3 * t2 + 1).add(m1.mul(t3 - 2 * t2 + t)).add(p2.mul(3 * t2 - 2 * t3)).add(m2.mul(t3 - t2));
    }
}
