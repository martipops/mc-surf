package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The bundled tutorial map, built in code (no file to keep in step): a start floor to learn strafe jumps on, a first
 * surf ramp, a transfer to a second ramp, then bhop pads to the end. Each stage has a checkpoint and a fall catch
 * that puts you back at its start, and hint signs say what to do. Blocks, y up; you run towards +x.
 */
public final class Tutorial {
    public static final String FILE = "surf_tutorial" + SurfMap.EXTENSION;
    public static final String NAME = "surf_tutorial";
    /** Bump when the layout changes: an older copy in the maps folder is written over (only ours, by author). */
    public static final int VERSION = 1;
    public static final String AUTHOR = "mc-surf";

    /** Minecraft yaw facing +x. */
    private static final float EAST = -90;
    private static final int FLOOR = 0x9A9A9A, START = 0x6FB86F, RAMP_A = 0x5B8FD9, RAMP_B = 0xD98F5B, PAD = 0x8FBF8F, END = 0xE0C050;

    // The layout, package-visible for TutorialPilot.
    // The start floor (strafe stage), top at y 0.
    static final double FLOOR_X0 = -4, FLOOR_X1 = 40, HALF_WIDTH = 6;
    // Ramp 1: its left slope lies under the path (ridge at z 4), so dropping off the floor lands on it.
    static final double R1_X0 = 44, R1_X1 = 104, R1_Y0 = -14, R1_Y1 = -6, R1_Z0 = -2, R1_Z1 = 10;
    // Ramp 2, further along, lower and to the right: reached by a transfer.
    static final double R2_X0 = 110, R2_X1 = 170, R2_Y0 = -20, R2_Y1 = -12, R2_Z0 = 6, R2_Z1 = 18;
    // Bhop pads and the end platform, tops at PAD_TOP.
    static final double PAD_TOP = -24, PAD_Z0 = 2, PAD_Z1 = 22;
    static final double[][] PADS = {{176, 196}, {200, 212}, {216, 228}, {232, 244}};
    static final double END_X0 = 248, END_X1 = 262;
    /** Fall catches: a layer this far under everything. */
    private static final double CATCH_Y0 = -50, CATCH_Y1 = -35, CATCH_HALF_WIDTH = 40;
    private static final double ZONE_HEIGHT = 4, CP_DEPTH = 4, SLAB = 1;

    private Tutorial() {}

    public static SurfMap map() {
        List<Brush> b = new ArrayList<>();
        List<Zone> z = new ArrayList<>();
        List<SurfMap.Sign> s = new ArrayList<>();
        V3 spawn = new V3(0, 0, 0);

        // Stage 1: the start floor. Strafe jumps across it; the start zone is its first few blocks.
        b.add(Brush.box(0, 0, START, FLOOR_X0, -SLAB, -HALF_WIDTH, 4, 0, HALF_WIDTH));
        b.add(Brush.box(0, 0, FLOOR, 4, -SLAB, -HALF_WIDTH, FLOOR_X1, 0, HALF_WIDTH));
        z.add(zone(Zone.Kind.START, 0, FLOOR_X0, 0, -HALF_WIDTH, 4, ZONE_HEIGHT, HALF_WIDTH, spawn));
        s.add(sign(2, -4, 0, "Welcome!", "V: surf mode", "R: restart", "Go: timer on"));
        s.add(sign(14, -4, 0, "Strafe jumps:", "jump, then hold", "A + turn left", "or D + right"));

        // Stage 2: drop onto ramp 1's left side and surf it.
        V3 cp1 = new V3(FLOOR_X1 - 3, 0, 0);
        z.add(zone(Zone.Kind.CHECKPOINT, 1, FLOOR_X1 - CP_DEPTH, 0, -HALF_WIDTH, FLOOR_X1, ZONE_HEIGHT, HALF_WIDTH, cp1));
        b.add(Shapes.surfRamp(R1_X0, R1_Y0, R1_Z0, R1_X1, R1_Y1, R1_Z1, true, RAMP_A));
        s.add(sign(FLOOR_X1 - 6, -4, 0, "Surf: land on", "the ramp side,", "hold A or D", "into it. No W"));
        s.add(sign(FLOOR_X1 - 6, 4, 0, "Look along it.", "Turn a little", "to go higher", "or lower"));

        // Stage 3: at ramp 1's end, cross the gap to ramp 2 (lower, to the right).
        V3 cp2 = new V3(R2_X0 + 2, R2_Y1 + 4, 10); // above ramp 2's left side: you drop onto it
        z.add(zone(Zone.Kind.CHECKPOINT, 2, R2_X0, R2_Y0, R2_Z0 - HALF_WIDTH, R2_X0 + CP_DEPTH, R1_Y1 + ZONE_HEIGHT, R2_Z1, cp2));
        b.add(Shapes.surfRamp(R2_X0, R2_Y0, R2_Z0, R2_X1, R2_Y1, R2_Z1, true, RAMP_B));
        s.add(sign(FLOOR_X1 - 2, 4, 0, "Transfer: at", "the ramp's end", "strafe right", "onto ramp 2"));

        // Stage 4: land on the pads and bunnyhop across the gaps to the end.
        V3 cp3 = new V3(PADS[0][0] + 2, PAD_TOP, (PAD_Z0 + PAD_Z1) / 2);
        for (double[] p : PADS) b.add(Brush.box(0, 0, PAD, p[0], PAD_TOP - SLAB, PAD_Z0, p[1], PAD_TOP, PAD_Z1));
        z.add(zone(Zone.Kind.CHECKPOINT, 3, PADS[0][0], PAD_TOP, PAD_Z0, PADS[0][0] + CP_DEPTH, PAD_TOP + ZONE_HEIGHT, PAD_Z1, cp3));
        s.add(sign(PADS[0][0] + 6, PAD_Z1 - 1, PAD_TOP, "Bhop: hold", "jump, strafe", "left and right", "to keep speed"));

        b.add(Brush.box(0, 0, END, END_X0, PAD_TOP - SLAB, PAD_Z0, END_X1, PAD_TOP, PAD_Z1));
        V3 end = new V3(END_X1 - 4, PAD_TOP, (PAD_Z0 + PAD_Z1) / 2);
        z.add(zone(Zone.Kind.END, 0, END_X0 + 2, PAD_TOP, PAD_Z0, END_X1, PAD_TOP + ZONE_HEIGHT, PAD_Z1, end));
        s.add(sign(END_X1 - 2, PAD_Z0 + 1, PAD_TOP, "Done!", "Real maps: M", "Again: R", ""));

        // Falls: back to the start of the stage you fell from.
        z.add(fall(FLOOR_X0 - CATCH_HALF_WIDTH, FLOOR_X1, spawn));
        z.add(fall(FLOOR_X1, R2_X0 - 2, cp1));
        z.add(fall(R2_X0 - 2, PADS[0][0] - 2, cp2));
        z.add(fall(PADS[0][0] - 2, END_X1 + CATCH_HALF_WIDTH, cp3));

        return new SurfMap(NAME, AUTHOR, "The mc-surf tutorial (v" + VERSION + "): strafing, a first ramp, a transfer and bhop.",
            spawn, EAST, b, z, s);
    }

    private static Zone zone(Zone.Kind kind, int index, double x0, double y0, double z0, double x1, double y1, double z1, V3 to) {
        return new Zone(0, x0, y0, z0, x1, y1, z1, to.x, to.y, to.z, EAST, kind, index);
    }

    private static Zone fall(double x0, double x1, V3 to) {
        return new Zone(0, x0, CATCH_Y0, -CATCH_HALF_WIDTH, x1, CATCH_Y1, CATCH_HALF_WIDTH, to.x, to.y, to.z, EAST);
    }

    /** A sign standing on a block that stands on the floor at floorY, read facing +x. */
    private static SurfMap.Sign sign(double x, double z, double floorY, String... lines) {
        return new SurfMap.Sign(new V3(x, floorY + 1, z), EAST, List.of(lines));
    }
}
