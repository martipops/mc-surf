package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The bottom of a ramp, where it meets a floor (a brush, Minecraft blocks, a ramp sunk into the floor, ramps cut into
 * pieces): sliding down and along it must never stop the surfer dead, the playtest's "rampbug at the bottom".
 * docs/physics.md section 15.
 */
class RampBottomTest {
    private static final double S = 1.0 / 40;
    private static final int TICKS = 200;
    /** A "stop": horizontal speed falls below this share of the last tick's while above STOP_FROM u/s. */
    private static final double STOP_SHARE = 0.6, STOP_FROM = 200;

    /** Minecraft blocks filling everything below topY (a superflat floor). */
    private static Tracer.BlockBoxes floorBlocks(int topY) {
        return (x0, y0, z0, x1, y1, z1, sink) -> {
            for (int x = (int) Math.floor(x0); x <= Math.floor(x1); x++)
                for (int y = (int) Math.floor(y0); y <= Math.min(Math.floor(y1), topY - 1); y++)
                    for (int z = (int) Math.floor(z0); z <= Math.floor(z1); z++)
                        sink.box(x, y, z, x + 1, y + 1, z + 1);
        };
    }

    private record Setup(String name, BrushSet set, Tracer.BlockBoxes blocks) {}

    private static List<Setup> setups() {
        List<Setup> out = new ArrayList<>();
        // A ramp 8 wide, 5 high along X (51 degrees), ridge at z = 4, its base at y = 0.
        Brush floor = Brush.box(0, 0, 0, -50, -1, -50, 250, 0, 60);
        BrushSet brushFloor = new BrushSet();
        brushFloor.add(Shapes.surfRamp(-2, 0, 0, 200, 5, 8, true, 0).withId(1, 0));
        brushFloor.add(floor.withId(2, 0));
        out.add(new Setup("brush floor", brushFloor, Tracer.NO_BLOCKS));
        BrushSet onBlocks = new BrushSet();
        onBlocks.add(Shapes.surfRamp(-2, 0, 0, 200, 5, 8, true, 0).withId(1, 0));
        out.add(new Setup("block floor", onBlocks, floorBlocks(0)));
        BrushSet sunk = new BrushSet();
        sunk.add(Shapes.surfRamp(-2, -1, -0.8, 200, 5, 8.8, true, 0).withId(1, 0));
        sunk.add(floor.withId(2, 0));
        out.add(new Setup("sunk into the floor", sunk, Tracer.NO_BLOCKS));
        BrushSet pieces = new BrushSet();
        long id = 1;
        for (int x = -2; x < 200; x++) pieces.add(Shapes.surfRamp(x, 0, 0, x + 1, 5, 8, true, 0).withId(id++, 0));
        pieces.add(floor.withId(id, 0));
        out.add(new Setup("1-block pieces on a brush floor", pieces, Tracer.NO_BLOCKS));
        BrushSet piecesOnBlocks = new BrushSet();
        id = 1;
        for (int x = -2; x < 200; x++) piecesOnBlocks.add(Shapes.surfRamp(x, 0, 0, x + 1, 5, 8, true, 0).withId(id++, 0));
        out.add(new Setup("1-block pieces on blocks", piecesOnBlocks, floorBlocks(0)));
        return out;
    }

    @Test
    void slidingOffTheBottomOfARampNeverStopsTheSurfer() {
        List<String> stops = new ArrayList<>();
        int runs = 0;
        for (Setup su : setups()) {
            for (double speed : new double[] {300, 800, 1500, 3000}) {
                for (double down : new double[] {0, 100, 400}) {
                    for (double z : new double[] {5.0, 6.5}) {
                        for (int key : new int[] {0, -400}) {
                            runs++;
                            Tracer t = new Tracer(su.set(), su.blocks(), S);
                            MoveConfig c = MoveConfig.surf();
                            MoveState s = new MoveState();
                            // On the +Z slope, the hull's ridge-side bottom edge just above the surface.
                            double edge = z - 16 * S, surface = 5 - 5.0 / 4 * (edge - 4) + 0.02;
                            s.pos = new V3(1 / S, surface / S, z / S);
                            s.vel = new V3(speed, 0, down);
                            double prev = speed;
                            for (int i = 0; i < TICKS; i++) {
                                Movement.step(s, new MoveInput(0, key, -90, 0, false, false), c, t);
                                double h = s.vel.horizontalLength();
                                if (prev > STOP_FROM && h < prev * STOP_SHARE) {
                                    stops.add(String.format(java.util.Locale.ROOT, "%s, %.0f u/s, down %.0f, z %.1f, key %d: tick %d %.0f -> %.0f",
                                        su.name(), speed, down, z, key, i, prev, h));
                                    break;
                                }
                                prev = h;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(stops.isEmpty(), stops.size() + " of " + runs + " runs stopped: " + String.join("; ", stops));
    }
}
