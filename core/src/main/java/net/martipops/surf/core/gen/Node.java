package net.martipops.surf.core.gen;

import net.martipops.surf.core.V3;

/**
 * A generator node: a point on a ramp's ridge (blocks, Minecraft axes), and how the ramp from it to the nodes it
 * links to is shaped. Width, height, bank and bias belong to this node; along a link they blend into the next node's.
 *
 * @param kind      LINE: straight to the next node. ARC: a circular arc to it, bulging sideways by curvature times the
 *                  distance (positive: to the right going along). SPLINE: a smooth curve through the nodes before and
 *                  after too, so a chain of spline nodes bends without corners. ARC3: a 3-point arc through this node:
 *                  the ramps in from the node before and out to the node after are one circle through all three (in
 *                  plan), so the ridge keeps its direction here; straight with the three in a line. At a chain's
 *                  end it makes no circle: the link out of it is straight, one into it keeps its own curve.
 * @param width     the ramp's width at the base (blocks); a one-sided ramp is half as wide (one slope of it). A pipe's
 *                  inside width (Profile)
 * @param height    the ridge's height above the base (blocks). Sides are surfable when steeper than 45.57 degrees:
 *                  height over half the width above 1.02. A pipe's inside height (Profile)
 * @param curvature an ARC's bulge as a fraction of the distance to the next node, -0.5 to 0.5 (0.5: a half circle),
 *                  which sets how far it turns (turnDegrees: a bulge to the right turns left, 180 degrees for a half
 *                  circle); or AUTO: as
 *                  far as keeps the ridge's direction from the ramp before it (Generator). A custom shape may read it
 *                  too
 * @param segments  pieces per link; 0 picks about one a block (curves need them, a LINE is one piece)
 * @param sides     both slopes (a classic surf ramp), or only the LEFT or RIGHT one (with a straight back). A
 *                  quarter-pipe's side (BOTH: RIGHT)
 * @param color     0xRRGGBB, what the ramp is drawn in without a texture (or before it loads)
 * @param texture   the block texture the ramp is built with (Palette), or Palette.NONE for its colour
 * @param shape     a shape another mod registered (NodeShapes, "namespace:name") that replaces the kind's path, or
 *                  NO_SHAPE for the kind's own. If that mod is gone, the path falls back to the kind's.
 * @param bank      degrees the profile is rolled about the ridge, -45 to 45 (positive: the right side down, so the
 *                  right face is steeper by this and the left one shallower by this). Going round a curve, bank
 *                  toward its inside makes the inside face the fast one. A pipe turns about its axis, -180 to 180
 * @param bias      where the ridge sits across the width, -0.9 to 0.9: the right half is width/2 times (1 + bias),
 *                  the left (1 - bias). So the faces get their own slopes with the same width and height.
 * @param joint     how the ramps through this point join, and how a chain ending here ends (Joint)
 * @param profile   the cross-section swept along its links (Profile): a ramp, or a tube, half-pipe or quarter-pipe
 */
public record Node(long id, V3 at, Kind kind, double width, double height, double curvature, int segments, Sides sides, int color,
                   String texture, String shape, double bank, double bias, Joint joint, Profile profile) {
    /** Saved and sent by ordinal too: new kinds go at the end. */
    public enum Kind {
        LINE("line"), ARC("arc"), SPLINE("spline"), ARC3("3-point arc");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** What a player reads: "line", "arc", "spline", "3-point arc". */
        public String label() {
            return label;
        }
    }

    public enum Sides { BOTH, LEFT, RIGHT }

    /**
     * How ramps join at a point.
     *
     * @param smooth  false (a corner): the segments meet at an angle, on one mitred section. true: both segments bend
     *                near the point so the ridge keeps one direction through it (no seam)
     * @param tension a spline's tightness at this point, -1 to 1: 0 is the plain smooth curve, toward 1 tighter (1:
     *                a sharp point), toward -1 looser (it swings wider)
     * @param through at a branch or merge (one link on one side, several on the other): the neighbour whose link
     *                carries on from the single one (joined, smooth or mitred); the rest start ramps of their own.
     *                AUTO: the one that goes straightest
     * @param cap     the end where a chain ends at this point (one link): FLAT, or POINTED (a nose as long as the
     *                ridge is high, so its end has no flat face to hit)
     */
    public record Joint(boolean smooth, double tension, long through, Cap cap) {
        public enum Cap { FLAT, POINTED }

        public static final double MAX_TENSION = 1;
        /** No neighbour chosen to carry on through: the straightest. */
        public static final long AUTO = -1;
        /** Today's joint (every point saved before joints existed): a corner, a plain spline, a flat end. */
        public static final Joint CORNER = new Joint(false, 0, AUTO, Cap.FLAT);
        /** A smooth joint (what a point placed with a node item starts with). */
        public static final Joint SMOOTH = new Joint(true, 0, AUTO, Cap.FLAT);

        public Joint {
            if (!(Math.abs(tension) <= MAX_TENSION)) throw new IllegalArgumentException("tension " + tension + ": -1 to 1");
            if (cap == null) cap = Cap.FLAT;
        }

        public Joint withSmooth(boolean s) {
            return new Joint(s, tension, through, cap);
        }

        public Joint withTension(double t) {
            return new Joint(smooth, t, through, cap);
        }

        public Joint withThrough(long id) {
            return new Joint(smooth, tension, id, cap);
        }

        public Joint withCap(Cap c) {
            return new Joint(smooth, tension, through, c);
        }
    }

    public static final double MIN_SIZE = 0.5, MAX_SIZE = 256, MAX_CURVATURE = 0.5;
    public static final int MAX_SEGMENTS = 512;
    /** The most a profile may be rolled (degrees), and the furthest the ridge may sit off the middle (of a half). */
    public static final double MAX_BANK = 45, MAX_BIAS = 0.9;
    /** The most a pipe may be turned about its axis (degrees): all the way round, so a slot can face anywhere. */
    public static final double MAX_PIPE_BANK = 180;
    /** The steepest slope a player can stand on (degrees): ramp sides must be steeper to surf. */
    public static final double STANDABLE_DEGREES = 45.57;
    /** A face steeper than this leans over its base (degrees). */
    public static final double OVERHANG_DEGREES = 90;
    public static final double DEFAULT_WIDTH = 8, DEFAULT_HEIGHT = 5, DEFAULT_CURVATURE = 0.25;
    /**
     * An arc's curvature (or a segment's bend) that turns as far as keeps the ridge's direction from the ramp before
     * it (or, at a chain's start, into the ramp after it). Not a number, so no arithmetic takes it for a bend: check
     * with auto() first.
     */
    public static final double AUTO = Double.NaN;
    /** The furthest an arc turns (degrees): a half circle, at curvature 0.5. */
    public static final double MAX_TURN_DEGREES = 180;
    public static final int DEFAULT_COLOR = 0x5B8FD9;
    /** No custom shape: the kind's own path. */
    public static final String NO_SHAPE = "";

    public Node {
        if (!(width >= MIN_SIZE && width <= MAX_SIZE)) throw new IllegalArgumentException("width " + width + ": " + MIN_SIZE + " to " + MAX_SIZE);
        if (!(height >= MIN_SIZE && height <= MAX_SIZE)) throw new IllegalArgumentException("height " + height + ": " + MIN_SIZE + " to " + MAX_SIZE);
        if (!validBend(curvature)) throw new IllegalArgumentException("curvature " + curvature + ": -0.5 to 0.5, or auto");
        if (segments < 0 || segments > MAX_SEGMENTS) throw new IllegalArgumentException("segments " + segments + ": 0 to " + MAX_SEGMENTS);
        if (!Double.isFinite(at.x) || !Double.isFinite(at.y) || !Double.isFinite(at.z)) throw new IllegalArgumentException("position");
        if (texture == null) texture = Palette.NONE;
        if (!Palette.allowed(texture)) throw new IllegalArgumentException("texture " + texture + " isn't in the palette");
        if (shape == null) shape = NO_SHAPE;
        if (!shape.isEmpty() && !NodeShapes.validId(shape)) throw new IllegalArgumentException("shape \"" + shape + "\": namespace:name");
        if (profile == null) profile = Profile.RAMP;
        double maxBank = maxBank(profile);
        if (!(Math.abs(bank) <= maxBank)) throw new IllegalArgumentException("bank " + bank + ": -" + maxBank + " to " + maxBank);
        if (!(Math.abs(bias) <= MAX_BIAS)) throw new IllegalArgumentException("bias " + bias + ": -" + MAX_BIAS + " to " + MAX_BIAS);
        if (joint == null) joint = Joint.CORNER;
    }

    /** Whether a curvature or bend is AUTO. */
    public static boolean auto(double bend) {
        return Double.isNaN(bend);
    }

    /** A curvature or bend within -0.5 to 0.5, or AUTO. */
    public static boolean validBend(double bend) {
        return auto(bend) || Math.abs(bend) <= MAX_CURVATURE;
    }

    /**
     * How far an arc with this bend turns (degrees, positive to the right going along): -4 atan(2 bend), as an arc
     * bulging to the right of its chord turns left.
     */
    public static double turnDegrees(double bend) {
        return -Math.toDegrees(4 * Math.atan(2 * bend));
    }

    /** The bend that turns this far (degrees, positive to the right, -180 to 180; past that a half circle). */
    public static double bendFor(double turnDegrees) {
        double t = Math.max(-MAX_TURN_DEGREES, Math.min(MAX_TURN_DEGREES, turnDegrees));
        // A half circle is exactly the old 0.5 (tan(45 degrees) is a hair under 1 in doubles).
        if (Math.abs(t) == MAX_TURN_DEGREES) return -Math.copySign(MAX_CURVATURE, t);
        return Math.max(-MAX_CURVATURE, Math.min(MAX_CURVATURE, -Math.tan(Math.toRadians(t) / 4) / 2));
    }

    /** A curvature or bend as a player reads it: "auto", "straight", or how far it turns ("90° right"). */
    public static String turnText(double bend) {
        if (auto(bend)) return "auto";
        long deg = Math.round(turnDegrees(bend));
        if (deg == 0) return "straight";
        return Math.abs(deg) + "° " + (deg > 0 ? "right" : "left");
    }

    /** How far a node with this profile may bank (degrees either way). */
    public static double maxBank(Profile p) {
        return p.pipe() ? MAX_PIPE_BANK : MAX_BANK;
    }

    /** A ramp (every node before profiles existed). */
    public Node(long id, V3 at, Kind kind, double width, double height, double curvature, int segments, Sides sides, int color,
                String texture, String shape, double bank, double bias, Joint joint) {
        this(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, bank, bias, joint, Profile.RAMP);
    }

    /** A node with a corner joint (every node before joints existed). */
    public Node(long id, V3 at, Kind kind, double width, double height, double curvature, int segments, Sides sides, int color,
                String texture, String shape, double bank, double bias) {
        this(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, bank, bias, Joint.CORNER);
    }

    /** A node with no bank, its ridge in the middle (every node before banking existed). */
    public Node(long id, V3 at, Kind kind, double width, double height, double curvature, int segments, Sides sides, int color,
                String texture, String shape) {
        this(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, 0, 0);
    }

    /** A node with the defaults: a straight ramp 8 wide and 5 high (51 degrees), in its colour. */
    public static Node at(long id, V3 at, Kind kind) {
        return new Node(id, at, kind, DEFAULT_WIDTH, DEFAULT_HEIGHT, DEFAULT_CURVATURE, 0, Sides.BOTH, DEFAULT_COLOR, Palette.NONE, NO_SHAPE);
    }

    public Node withId(long newId) {
        return new Node(newId, at, kind, width, height, curvature, segments, sides, color, texture, shape, bank, bias, joint, profile);
    }

    public Node moved(V3 to) {
        return new Node(id, to, kind, width, height, curvature, segments, sides, color, texture, shape, bank, bias, joint, profile);
    }

    public Node withKind(Kind k) {
        return new Node(id, at, k, width, height, curvature, segments, sides, color, texture, shape, bank, bias, joint, profile);
    }

    /**
     * Turned into another kind by a player: an arc made from another kind starts turning AUTO (so it carries on from
     * the ramp before it), and a node that stops being an arc keeps a plain number (an AUTO it can't use would make
     * its graph's file need the newest format); anything else is withKind.
     */
    public Node becoming(Kind k) {
        return withKind(k).withCurvature(curvatureBecoming(kind, k, curvature));
    }

    /**
     * A newly placed node's curvature, placed linked after from (null: starting a ramp): an arc copies the turn of
     * an arc it follows, and otherwise starts AUTO; any other kind keeps a plain number (an AUTO copied from an arc
     * it follows would only make its graph's file need the newest format).
     */
    public Node placedAfter(Node from) {
        if (kind == Kind.ARC) return withCurvature(from != null && from.kind == Kind.ARC ? from.curvature : AUTO);
        return auto(curvature) ? withCurvature(DEFAULT_CURVATURE) : this;
    }

    /** A curvature or bend going from one kind (or curve) to another: see becoming. */
    public static double curvatureBecoming(Kind from, Kind to, double bend) {
        if (to == Kind.ARC && from != Kind.ARC) return AUTO;
        if (to != Kind.ARC && auto(bend)) return DEFAULT_CURVATURE;
        return bend;
    }

    public Node withSize(double w, double h) {
        return new Node(id, at, kind, w, h, curvature, segments, sides, color, texture, shape, bank, bias, joint, profile);
    }

    public Node withCurvature(double c) {
        return new Node(id, at, kind, width, height, c, segments, sides, color, texture, shape, bank, bias, joint, profile);
    }

    public Node withSegments(int n) {
        return new Node(id, at, kind, width, height, curvature, n, sides, color, texture, shape, bank, bias, joint, profile);
    }

    public Node withSides(Sides s) {
        return new Node(id, at, kind, width, height, curvature, segments, s, color, texture, shape, bank, bias, joint, profile);
    }

    public Node withColor(int c) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, c, texture, shape, bank, bias, joint, profile);
    }

    public Node withTexture(String t) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, t, shape, bank, bias, joint, profile);
    }

    public Node withShape(String s) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, texture, s, bank, bias, joint, profile);
    }

    public Node withBank(double degrees) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, degrees, bias, joint, profile);
    }

    public Node withBias(double b) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, bank, b, joint, profile);
    }

    public Node withJoint(Joint j) {
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, bank, bias, j, profile);
    }

    /** With another profile; a bank past what it allows (a pipe's turned back to a ramp) stops at its limit. */
    public Node withProfile(Profile p) {
        double max = maxBank(p == null ? Profile.RAMP : p);
        return new Node(id, at, kind, width, height, curvature, segments, sides, color, texture, shape, Math.max(-max, Math.min(max, bank)),
            bias, joint, p);
    }

    /**
     * This node's id, place and kind with another node's settings (size, curve, sides, colour, texture, shape, bank,
     * bias, joint, profile). The joint's through stays this node's own: it names one of this node's neighbours.
     */
    public Node styledLike(Node o) {
        return new Node(id, at, kind, o.width, o.height, o.curvature, o.segments, o.sides, o.color, o.texture, o.shape, o.bank, o.bias,
            o.joint.withThrough(joint.through()), o.profile);
    }

    /**
     * The smallest and largest factor this node's size can be scaled by (width and height together) and stay within
     * MIN_SIZE..MAX_SIZE; a pipe's wall stays within its limits too.
     */
    public double[] scaleRange() {
        double lo = Math.max(MIN_SIZE / width, MIN_SIZE / height), hi = Math.min(MAX_SIZE / width, MAX_SIZE / height);
        if (profile.pipe()) {
            lo = Math.max(lo, Profile.MIN_WALL / profile.wall());
            hi = Math.min(hi, Profile.MAX_WALL / profile.wall());
        }
        return new double[] {lo, hi};
    }

    /**
     * Bigger or smaller with the same angles: width and height times the factor (kept in scaleRange, so a factor past
     * the limits stops at them), and a pipe's wall with them. Bank and bias stay, so every face keeps its slope.
     */
    public Node scaled(double factor) {
        if (!(factor > 0) || !Double.isFinite(factor)) throw new IllegalArgumentException("scale " + factor + ": above 0");
        double[] r = scaleRange();
        double f = Math.max(r[0], Math.min(r[1], factor));
        Node n = withSize(width * f, height * f);
        return profile.pipe() ? n.withProfile(profile.withWall(profile.wall() * f)) : n;
    }

    /**
     * Mirrored across the ridge: a one-sided ramp's slope goes to the other side, and bank and bias swap sides (so
     * the right face gets the left one's slope and back). A quarter-pipe goes to the other side.
     */
    public Node flipped() {
        Sides s = switch (sides) {
            case BOTH -> profile.type() == Profile.Type.QUARTER_PIPE ? Sides.LEFT : Sides.BOTH;
            case LEFT -> Sides.RIGHT;
            case RIGHT -> Sides.LEFT;
        };
        return new Node(id, at, kind, width, height, curvature, segments, s, color, texture, shape, -bank, -bias, joint, profile);
    }

    /** How far the right base corner is from under the ridge, before bank (blocks). */
    public double rightHalf() {
        return width / 2 * (1 + bias);
    }

    /** How far the left base corner is from under the ridge, before bank (blocks). */
    public double leftHalf() {
        return width / 2 * (1 - bias);
    }

    /** The right face's slope, degrees from flat, bank included. */
    public double rightSlopeDegrees() {
        return Math.toDegrees(Math.atan2(height, rightHalf())) + bank;
    }

    /** The left face's slope, degrees from flat, bank included. */
    public double leftSlopeDegrees() {
        return Math.toDegrees(Math.atan2(height, leftHalf())) - bank;
    }

    /**
     * This node with one face's own slope (degrees from flat, before bank) set by moving that side's base corner;
     * the other side, the height and the bank stay. Width and bias follow. Throws IllegalArgumentException when that
     * would take the width or bias past their limits.
     */
    public Node withFaceSlope(boolean right, double degrees) {
        if (!(degrees > 0 && degrees < OVERHANG_DEGREES)) throw new IllegalArgumentException("slope " + degrees + ": between 0 and 90");
        double half = height / Math.tan(Math.toRadians(degrees));
        double r = right ? half : rightHalf(), l = right ? leftHalf() : half;
        double w = r + l;
        return withSize(w, height).withBias((r - l) / w);
    }

    /** One face's own slope (degrees from flat, before bank). */
    public double faceSlope(boolean right) {
        return Math.toDegrees(Math.atan2(height, right ? rightHalf() : leftHalf()));
    }

    /**
     * Its cross-section as drawn looking along the ramp: offsets from the ridge (across: positive to the right; up:
     * positive up), bank applied, as {rightAcross, rightUp, leftAcross, leftUp}. A one-sided ramp's missing side is
     * the point under the ridge.
     */
    public double[] corners() {
        double b = Math.toRadians(bank), cos = Math.cos(b), sin = Math.sin(b);
        double ra = sides == Sides.LEFT ? 0 : rightHalf(), la = sides == Sides.RIGHT ? 0 : -leftHalf();
        return new double[] {ra * cos - height * sin, -ra * sin - height * cos, la * cos - height * sin, -la * sin - height * cos};
    }

    /** The slope of its sides, degrees from flat: the shallower of the faces it has (the one a player might stand on). */
    public double slopeDegrees() {
        return switch (sides) {
            case BOTH -> Math.min(rightSlopeDegrees(), leftSlopeDegrees());
            case RIGHT -> rightSlopeDegrees();
            case LEFT -> leftSlopeDegrees();
        };
    }

    /** Whether every face it has is steep enough to surf (not stand on). */
    public boolean surfable() {
        return slopeDegrees() > STANDABLE_DEGREES;
    }

    /** Whether a face it has leans past upright (bank steeper than the face can take). */
    public boolean overhangs() {
        return switch (sides) {
            case BOTH -> Math.max(rightSlopeDegrees(), leftSlopeDegrees()) > OVERHANG_DEGREES;
            case RIGHT -> rightSlopeDegrees() > OVERHANG_DEGREES;
            case LEFT -> leftSlopeDegrees() > OVERHANG_DEGREES;
        };
    }
}
