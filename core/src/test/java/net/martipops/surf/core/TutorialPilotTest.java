package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/** The tutorial can be run start to end in the engine: TutorialPilot does it without a fall, in every stage. */
class TutorialPilotTest {
    private static final double S = 1.0 / Physics.STANDARD_UNITS_PER_BLOCK;
    /** Longest the run may take (seconds). */
    private static final double MAX_SECONDS = 40;
    /** Trace lines this often (steps), with -Dpilot.trace=true. */
    private static final int TRACE_EVERY = 16;
    private static final boolean TRACE = Boolean.getBoolean("pilot.trace");

    /** The slower run's top speed on the floor (u/s), as the README clip races the full run's ghost with it. */
    static final double SLOWER_FLOOR = 480;

    @Test
    void thePilotFinishesTheTutorial() {
        double full = run(new TutorialPilot(S));
        double slower = run(new TutorialPilot(S, SLOWER_FLOOR));
        assertTrue(slower > full, "the capped run is slower (" + slower + " s against " + full + " s), so its ghost race has the ghost ahead");
    }

    /** Runs the pilot from the spawn to the end zone without a fall; returns the seconds it took. */
    private static double run(TutorialPilot pilot) {
        SurfMap map = Tutorial.map();
        BrushSet set = new BrushSet();
        // Ids as placing the map gives them (the map's own are all 0).
        for (int i = 0; i < map.brushes.size(); i++) set.add(map.brushes.get(i).withId(i + 1, 0));
        Tracer t = new Tracer(set, Tracer.NO_BLOCKS, S);
        MoveConfig c = MoveConfig.surf();
        MoveState s = new MoveState();
        s.pos = map.spawn.mul(1 / S);
        Zone end = map.zones.stream().filter(z -> z.kind() == Zone.Kind.END).findFirst().orElseThrow();
        int steps = (int) (MAX_SECONDS / c.tickInterval()), falls = 0, at = -1;
        boolean wasDown = false;
        for (int i = 0; i < steps && at < 0; i++) {
            MoveInput in = pilot.next(s, c);
            Zone fired = Tick.step(s, in, c, t, map.zones, S);
            if (fired != null) {
                falls++;
                if (TRACE) System.out.printf(Locale.ROOT, "fell in %s at step %d%n", pilot.stage(), i);
            }
            V3 b = s.pos.mul(S);
            if (TRACE && s.onGround != wasDown && pilot.stage().compareTo(TutorialPilot.Stage.PADS) >= 0) {
                System.out.printf(Locale.ROOT, "  %s at x %.2f, %.0f u/s%n", s.onGround ? "landed" : "jumped", b.x, s.vel.horizontalLength());
            }
            wasDown = s.onGround;
            if (TRACE && i % TRACE_EVERY == 0) {
                System.out.printf(Locale.ROOT, "%5.2fs %-8s (%.1f, %.1f, %.1f) %4.0f u/s keys %.0f/%.0f yaw %.0f%n", i * c.tickInterval(),
                    pilot.stage(), b.x, b.y, b.z, s.vel.horizontalLength(), in.forwardMove(), in.sideMove(), in.yaw());
            }
            if (end.touches(b.x - 0.4, b.y, b.z - 0.4, b.x + 0.4, b.y + 1.8, b.z + 0.4)) at = i;
        }
        assertEquals(0, falls, "no falls");
        assertTrue(at >= 0, "reached the end zone");
        if (TRACE) System.out.printf(Locale.ROOT, "end at %.2f s%n", at * c.tickInterval());
        return at * c.tickInterval();
    }
}
