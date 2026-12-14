package net.martipops.surf.core.gen;

import java.util.List;

/**
 * Ready-made ramp profiles for the settings screen (docs/builder-plan.md D7): a click sets a node's width, height,
 * bias, bank and sides to one of these; its place, curve and block stay.
 */
public final class Presets {
    /** A profile: blocks, Node's bias and bank, and its sides. */
    public record Preset(String name, double width, double height, double bias, double bank, Node.Sides sides) {
        /** A node with this profile (its place, curve and block kept). */
        public Node applyTo(Node n) {
            return n.withSize(width, height).withBias(bias).withBank(bank).withSides(sides);
        }
    }

    /** The classic surf ramp: 8 wide, 5 high, 51 degrees each side. */
    public static final Preset CLASSIC = new Preset("Classic", Node.DEFAULT_WIDTH, Node.DEFAULT_HEIGHT, 0, 0, Node.Sides.BOTH);
    /** Steep sides (63 degrees): slower to lose height, harder to hold. */
    public static final Preset STEEP = new Preset("Steep", 6, 6, 0, 0, Node.Sides.BOTH);
    /** Wide and tall (49 degrees): room to move up and down the face. */
    public static final Preset WIDE = new Preset("Wide", 14, 8, 0, 0, Node.Sides.BOTH);
    /** A one-sided ramp to carry speed across a gap to the next one (49 degrees). */
    public static final Preset TRANSFER = new Preset("Transfer", 12, 7, 0, 0, Node.Sides.RIGHT);
    /** A low, flat pad to land and jump off (standable on purpose). */
    public static final Preset BHOP_PAD = new Preset("Bhop pad", 4, Node.MIN_SIZE, 0, 0, Node.Sides.BOTH);

    public static final List<Preset> ALL = List.of(CLASSIC, STEEP, WIDE, TRANSFER, BHOP_PAD);

    private Presets() {}
}
