package net.martipops.surf.core.gen;

/**
 * The cross-section a link sweeps along its curve (docs/shapes-plan.md). RAMP is the classic surf ramp (the node is
 * its ridge, Node's width, height, sides, bias and bank shape it). The pipes are walls round the node's axis, their
 * inside width x height, the wall growing outward:
 * <ul>
 *   <li>TUBE: an ellipse width x height round the node, closed, or with a slot open along its bottom</li>
 *   <li>HALF_PIPE: the lower half of an ellipse, width rim to rim and height deep (the node mid-rim)</li>
 *   <li>QUARTER_PIPE: one lower quadrant, width out and height up from the node (Node.sides: RIGHT, or LEFT)</li>
 *   <li>DRAWN: the node's own section (Section, graph format 5), width x height round the node</li>
 * </ul>
 * Bank turns a pipe about the node (a tube's slot to a side or the top).
 *
 * @param type    which cross-section
 * @param wall    a pipe's wall thickness (blocks)
 * @param panels  a pipe's steps round a whole ellipse (a half-pipe uses half, a quarter-pipe a quarter); each panel is
 *                one convex brush. Limits from the rampbug finder: more than MAX_PANELS puts creases under ~7 degrees,
 *                near the tracer's 5.7-degree same-plane merge; fewer than MIN_PANELS leaves corners to catch on. A
 *                drawn ring's panels are its edges; panels still sets how finely a twist is cut along a link
 * @param slot    degrees open along a tube's bottom (0: closed)
 * @param section a drawn profile's section; null for every other type
 */
public record Profile(Type type, double wall, int panels, double slot, Section section) {
    public enum Type { RAMP, TUBE, HALF_PIPE, QUARTER_PIPE, DRAWN }

    public static final double MIN_WALL = 0.25, MAX_WALL = 8, DEFAULT_WALL = 1;
    public static final int MIN_PANELS = 12, MAX_PANELS = 48, DEFAULT_PANELS = 24;
    public static final double MAX_SLOT = 180, SLOT_STEP = 15;
    /** Today's ramp (every point saved before profiles existed). */
    public static final Profile RAMP = new Profile(Type.RAMP, DEFAULT_WALL, DEFAULT_PANELS, 0);

    public Profile {
        if (type == null) type = Type.RAMP;
        if (!(wall >= MIN_WALL && wall <= MAX_WALL)) throw new IllegalArgumentException("wall " + wall + ": " + MIN_WALL + " to " + MAX_WALL);
        if (panels < MIN_PANELS || panels > MAX_PANELS) throw new IllegalArgumentException("panels " + panels + ": " + MIN_PANELS + " to " + MAX_PANELS);
        if (!(slot >= 0 && slot <= MAX_SLOT)) throw new IllegalArgumentException("slot " + slot + ": 0 to " + MAX_SLOT);
        // Section's own constructor checked its corners; here only that a drawn profile has one and no other does
        // (none reads as an open section of no corners, as surf-graph says it).
        if (type == Type.DRAWN && section == null) throw new IllegalArgumentException("section: 2 to " + Section.MAX_POINTS + " points, not 0");
        if (type != Type.DRAWN && section != null) throw new IllegalArgumentException("section: only a drawn profile has one");
    }

    /** Every profile but a drawn one (no section). */
    public Profile(Type type, double wall, int panels, double slot) {
        this(type, wall, panels, slot, null);
    }

    public boolean pipe() {
        return type != Type.RAMP;
    }

    /** This profile as another type: made drawn, it starts as a circle (Section.DEFAULT_CORNERS); made anything else, the drawing goes. */
    public Profile withType(Type t) {
        Section s = t != Type.DRAWN ? null : section != null ? section : Section.circle(Section.DEFAULT_CORNERS);
        return new Profile(t, wall, panels, slot, s);
    }

    public Profile withWall(double w) {
        return new Profile(type, w, panels, slot, section);
    }

    public Profile withPanels(int n) {
        return new Profile(type, wall, n, slot, section);
    }

    public Profile withSlot(double degrees) {
        return new Profile(type, wall, panels, degrees, section);
    }

    /** A drawn profile with this section. */
    public Profile withSection(Section s) {
        return new Profile(Type.DRAWN, wall, panels, slot, s);
    }

    /** The next type round (the quick menu's Profile slice). */
    public Profile nextType() {
        Type[] all = Type.values();
        return withType(all[(type.ordinal() + 1) % all.length]);
    }

    /** "tube", "half-pipe", ... as the HUD says it. */
    public String typeName() {
        return switch (type) {
            case RAMP -> "ramp";
            case TUBE -> "tube";
            case HALF_PIPE -> "half-pipe";
            case QUARTER_PIPE -> "quarter-pipe";
            case DRAWN -> "drawn";
        };
    }
}
