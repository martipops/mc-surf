package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.Tracer;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

class DisplacementsTest {
    private static final Path BEGINNER = Path.of("..", "maps", "surf_beginner.bsp");
    /** A 256-unit square face at z 0, power 2: a 5 by 5 grid 64 units apart. */
    private static final double[][] FACE = {{0, 0, 0}, {0, 256, 0}, {256, 256, 0}, {256, 0, 0}};
    private static final int POWER = 2, N = 5, CENTRE = 12;
    private static final double PEAK = 64;
    private static final double[] UP = {0, 0, 1};
    private static final BspReader.Side TOP = new BspReader.Side(0, 0, 1, 0, "DEV/GROUND", 0, false);
    /** A trace stops this close to a surface (Tracer's DIST_EPSILON). */
    private static final double TRACE_EPS = 0.05;

    private static List<BspReader.RawBrush> bump() {
        double[] offsets = new double[N * N * 3];
        offsets[CENTRE * 3 + 2] = PEAK;
        return Displacements.build(FACE, new double[] {0, 0, 0}, POWER, offsets, UP, TOP, BspReader.CONTENTS_SOLID);
    }

    /** The prisms as brushes in Minecraft axes at 1 block per unit, as BspImport places them (Source origin at 0). */
    private static int bricks;

    private static Tracer tracer(List<BspReader.RawBrush> raw) {
        bricks = 0;
        BrushSet set = new BrushSet();
        for (BspReader.RawBrush rb : raw) {
            double[] planes = new double[rb.sides().size() * 4];
            int i = 0;
            for (BspReader.Side s : rb.sides()) {
                V3 n = BspImport.toMc(s.nx(), s.ny(), s.nz());
                planes[i++] = n.x; planes[i++] = n.y; planes[i++] = n.z; planes[i++] = s.d();
            }
            // BrushSet keys brushes by id: each needs its own.
            Brush b = Brush.fromPlanes(bricks + 1, 0, 0, planes);
            if (b != null) set.add(b);
            if (b != null) bricks++;
        }
        return new Tracer(set, Tracer.NO_BLOCKS, 1);
    }

    /** Where a standing hull dropped from high above Source (x, y) comes to rest, its feet's height. */
    private static double landing(Tracer t, double x, double y) {
        V3 from = BspImport.toMc(x, y, 300), to = BspImport.toMc(x, y, -100);
        return t.trace(from, to, Movement.HULL_MINS, Movement.HULL_MAXS).end.y;
    }

    @Test
    void aFlatDisplacementIsOnePrism() {
        List<BspReader.RawBrush> flat = Displacements.build(FACE, new double[] {0, 0, 0}, POWER, new double[N * N * 3], UP, TOP,
            BspReader.CONTENTS_SOLID);
        assertEquals(1, flat.size());
        assertEquals(0, landing(tracer(flat), 128, 128), TRACE_EPS);
    }

    @Test
    void aBumpIsWalkedOnWhereItsTrianglesAre() {
        List<BspReader.RawBrush> raw = bump();
        // 16 cells, the four round the peak split in two (the rest are flat cells, one prism each).
        assertEquals(20, raw.size());
        Tracer t = tracer(raw);
        assertEquals(20, bricks, "every prism makes a brush");
        assertEquals(PEAK, landing(t, 128, 128), TRACE_EPS, "on the peak");
        // Centred on (64, 128), the hull's highest support is at x 80 on the slope up to the peak: 16 units.
        assertEquals(16, landing(t, 64, 128), TRACE_EPS);
        assertEquals(0, landing(t, 20, 20), TRACE_EPS, "flat ground in a corner");
        // The top carries the face's texture, the rest are hidden.
        for (BspReader.RawBrush rb : raw) {
            assertEquals("DEV/GROUND", rb.sides().get(0).texture());
            for (BspReader.Side s : rb.sides().subList(1, rb.sides().size())) assertEquals(BspReader.SURF_NODRAW, s.flags());
        }
    }

    @Test
    void theStartPositionPicksTheFirstCorner() {
        // The same raised point, with the grid started from the opposite corner: index 6 is now (192, 192)'s neighbour.
        double[] offsets = new double[N * N * 3];
        offsets[(N + 1) * 3 + 2] = PEAK; // grid point (1, 1)
        Tracer fromOrigin = tracer(Displacements.build(FACE, new double[] {0, 0, 0}, POWER, offsets, UP, TOP, BspReader.CONTENTS_SOLID));
        Tracer fromFar = tracer(Displacements.build(FACE, new double[] {256, 256, 0}, POWER, offsets, UP, TOP, BspReader.CONTENTS_SOLID));
        assertEquals(PEAK, landing(fromOrigin, 64, 64), TRACE_EPS);
        assertEquals(PEAK, landing(fromFar, 192, 192), TRACE_EPS);
    }

    /** Momentum's build of beginner: version 20 with LZMA lumps and faces lump version 1. */
    private static final Path MOMENTUM_BEGINNER = Path.of("..", "maps", "momentum", "surf_beginner.bsp");

    @Test
    void surfBeginnersDisplacementsLoad() throws IOException {
        assumeTrue(Files.exists(BEGINNER), "needs maps/surf_beginner.bsp");
        int css = beginnerPrisms(BEGINNER);
        if (Files.exists(MOMENTUM_BEGINNER)) assertEquals(css, beginnerPrisms(MOMENTUM_BEGINNER), "Momentum's compressed build");
    }

    private static int beginnerPrisms(Path map) throws IOException {
        byte[] file = Files.readAllBytes(map);
        ByteBuffer h = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        int brushLump = 18, brushSize = 12;
        // A compressed lump's header length is the compressed size; its fourCC holds the real one.
        int raw = h.getInt(8 + brushLump * 16 + 12);
        int realBrushes = (raw != 0 ? raw : h.getInt(8 + brushLump * 16 + 4)) / brushSize;
        List<BspReader.RawBrush> all = BspReader.read(file).brushes();
        List<BspReader.RawBrush> disp = all.subList(realBrushes, all.size());
        assertTrue(disp.size() >= 6, "at least a prism per displacement: " + disp.size());
        // Its 6 displacements sculpt one 432 by 512 box at x -5936..-5504, y 6848..7360, z -256..-224.
        for (BspReader.RawBrush rb : disp) {
            BspReader.Side top = rb.sides().get(0);
            assertTrue(top.texture() != null && !top.texture().isEmpty());
            assertEquals(BspReader.CONTENTS_SOLID, rb.contents() & BspReader.CONTENTS_SOLID);
        }
        return disp.size();
    }
}
