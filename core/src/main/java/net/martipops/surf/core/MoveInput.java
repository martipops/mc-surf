package net.martipops.surf.core;

/** One tick's input. Yaw and pitch in Minecraft degrees (yaw 0 faces +Z, pitch down is positive). */
public record MoveInput(double forwardMove, double sideMove, double yaw, double pitch, boolean jump, boolean duck) {
    public static final MoveInput NONE = new MoveInput(0, 0, 0, 0, false, false);

    /** A key that isn't pressed, on the keys line. */
    public static final char UP = '_';

    /**
     * The keys line for the HUD: W A S D in fixed places ('_' when not pressed), then "jump" and "duck" when held.
     * It shows the input the movement got (after a style's filter), so W and S together, which cancel, show neither.
     */
    public String keys() {
        StringBuilder b = new StringBuilder();
        b.append(forwardMove > 0 ? 'W' : UP).append(' ');
        b.append(sideMove < 0 ? 'A' : UP).append(' ');
        b.append(forwardMove < 0 ? 'S' : UP).append(' ');
        b.append(sideMove > 0 ? 'D' : UP);
        if (jump) b.append("  jump");
        if (duck) b.append("  duck");
        return b.toString();
    }
}
