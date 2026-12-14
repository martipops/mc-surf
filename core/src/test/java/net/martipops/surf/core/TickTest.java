package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import org.junit.jupiter.api.Test;

class TickTest {
    private static final double S = MovementTest.S;
    private static final double EPS = 1e-6;
    /** Where the start and the checkpoint put you, blocks. */
    private static final V3 START = new V3(100, 10, 0), CHECKPOINT = new V3(200, 20, 0);
    private static final float START_YAW = 90, CHECKPOINT_YAW = -45;

    private static Zone reset(int index) {
        return new Zone(0, -2, -2, -2, 2, 4, 2, START.x, START.y, START.z, START_YAW, Zone.Kind.TELEPORT, index);
    }

    private static final Zone CP = new Zone(0, 190, 19, -5, 210, 25, 5, CHECKPOINT.x, CHECKPOINT.y, CHECKPOINT.z, CHECKPOINT_YAW,
        Zone.Kind.CHECKPOINT, 1);

    private static Zone fall(Zone reset, Zone checkpoint) {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveState s = MovementTest.standingAt(V3.ZERO);
        Zone used = Tick.step(s, MoveInput.NONE, MoveConfig.surf(), t, List.of(reset, CP), S, checkpoint);
        assertEquals(0, s.vel.length(), EPS, "a teleport stops you");
        V3 at = s.pos.mul(S);
        assertEquals(used.destX(), at.x, EPS);
        assertEquals(used.destY(), at.y, EPS);
        return used;
    }

    @Test
    void aCheckpointResetSendsYouToYourLastCheckpoint() {
        Zone used = fall(reset(Zone.TO_CHECKPOINT), CP);
        assertSame(CP, used, "its destination and yaw are the checkpoint's");
        assertEquals(CHECKPOINT_YAW, used.yaw());
    }

    @Test
    void withNoCheckpointYetItSendsYouToItsOwnDestination() {
        Zone r = reset(Zone.TO_CHECKPOINT);
        assertSame(r, fall(r, null));
    }

    @Test
    void anOrdinaryResetIgnoresTheCheckpoint() {
        Zone r = reset(Zone.TO_DEST);
        assertSame(r, fall(r, CP));
    }

    /** Run history's per-step record (core/Marks): a teleport is marked, the floor is the contact, both cleared next step. */
    @Test
    void aStepRecordsItsMarksAndContacts() {
        Tracer t = new Tracer(MovementTest.floor(), Tracer.NO_BLOCKS, S);
        MoveState s = MovementTest.standingAt(V3.ZERO);
        s.marks = Marks.SPEED_LOSS;
        Tick.step(s, MoveInput.NONE, MoveConfig.surf(), t, List.of(reset(Zone.TO_DEST)), S, null);
        assertEquals(Marks.TELEPORT, s.marks, "the teleport, and last step's marks cleared");
        s = MovementTest.standingAt(V3.ZERO);
        Tick.step(s, MoveInput.NONE, MoveConfig.surf(), t, List.of(), S, null);
        assertEquals(0, s.marks);
        assertEquals(s.lastPlane == null ? 0 : 1, s.contactCount, "the plane touched is the step's contact");
    }

    @Test
    void aSpeedLossNeedsBothAShareAndAnAmount() {
        org.junit.jupiter.api.Assertions.assertTrue(Marks.speedLoss(2000, 1000));
        org.junit.jupiter.api.Assertions.assertFalse(Marks.speedLoss(2000, 1500), "25% is a turn, not a loss");
        org.junit.jupiter.api.Assertions.assertFalse(Marks.speedLoss(300, 150), "half of a crawl is under the amount");
        assertEquals("rampbug fix, rampbug detector, end face, teleport",
            Marks.describe(Marks.RAMPBUG_FIX | Marks.DETECTOR | Marks.cause(RampbugDetector.Cause.END_FACE) | Marks.TELEPORT));
        assertEquals(8, Marks.cause(RampbugDetector.Cause.values()[0]), "causes start at bit 8");
        assertEquals(0, Marks.cause(RampbugDetector.Cause.values()[RampbugDetector.Cause.values().length - 1])
            & (Marks.TELEPORT | Marks.RESUMED), "and stay below the replay tools' bits");
    }
}
