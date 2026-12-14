package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Flags on one physics step (MoveState.marks, cleared at the start of each Tick.step), recorded per frame in run
 * history (.mcsr v2) so the replay viewer and scripts/mcsr.py can jump to them. Bits 1-2 and 16-17 are the replay
 * tools'; DETECTOR and the cause bits from 8 belong to the in-game rampbug detector.
 */
public final class Marks {
    /** The rampbug fix let a move slip past a seam this step (MoveState.rampbugFixes went up). */
    public static final int RAMPBUG_FIX = 1;
    /** Horizontal speed fell sharply in one airborne step (see SpeedLoss). */
    public static final int SPEED_LOSS = 2;
    /** The rampbug detector flagged this step; its cause bits (8 and up, below TELEPORT) say why. */
    public static final int DETECTOR = 4;
    /** The first cause bit: a detector event's cause is bit CAUSE_SHIFT + its ordinal (8 to 1 << 15). */
    public static final int CAUSE_SHIFT = 3;

    /** The bit of a rampbug detector cause. */
    public static int cause(RampbugDetector.Cause c) {
        return 1 << (CAUSE_SHIFT + c.ordinal());
    }

    /** The position jumped: a trigger_teleport, a tele to a checkpoint, or the end of a pause. */
    public static final int TELEPORT = 1 << 16;
    /** The step right after a practice pause ended. */
    public static final int RESUMED = 1 << 17;
    /** Any mark the viewer stops at with "next flag" (the jumps are context, not problems). */
    public static final int FLAGGED = ~(TELEPORT | RESUMED);

    /** A speed loss: both a share of the speed and an absolute drop, in one step, while airborne before and after. */
    public static final double SPEED_LOSS_SHARE = 0.3, SPEED_LOSS_MIN = 200;

    private Marks() {}

    /** Whether one airborne step from speed a to speed b (horizontal, u/s) is a speed loss. */
    public static boolean speedLoss(double a, double b) {
        return a - b > SPEED_LOSS_MIN && b < a * (1 - SPEED_LOSS_SHARE);
    }

    /** The names of the marks set, e.g. "rampbug fix, speed loss" ("" for none). */
    public static String describe(int marks) {
        List<String> out = new ArrayList<>();
        if ((marks & RAMPBUG_FIX) != 0) out.add("rampbug fix");
        if ((marks & SPEED_LOSS) != 0) out.add("speed loss");
        if ((marks & DETECTOR) != 0) out.add("rampbug detector");
        for (RampbugDetector.Cause c : RampbugDetector.Cause.values()) {
            if ((marks & cause(c)) != 0) out.add(c.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '));
        }
        if ((marks & TELEPORT) != 0) out.add("teleport");
        if ((marks & RESUMED) != 0) out.add("resumed");
        return String.join(", ", out);
    }
}
