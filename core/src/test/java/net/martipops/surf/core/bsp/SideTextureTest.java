package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

/** Texture mapping carried from Source space into Minecraft space, and through the brush encoding. */
class SideTextureTest {
    private static final double SCALE = 1.0 / 40;
    private static final V3 ORIGIN = new V3(100, 64, -20);
    private static final int W = 64, H = 128;
    private static final double EPS = 1e-9;

    private static BspReader.Side side(double[] s, double[] t) {
        return new BspReader.Side(1, 0, 0, 0, "CONCRETE/WALL", 0, false, 0x808080, new BspReader.TexVecs(s, t, W, H));
    }

    @Test
    void uvMatchesSourceAtAnyPoint() {
        double[] s = {1, 0, 0, 5}, t = {0, 0.5, -1, 3};
        double[] eo = {16, -32, 8}; // a brush entity's origin: the side's own space is world minus this
        BspReader.RawBrush rb = new BspReader.RawBrush(0, List.of(side(s, t)), 1);
        Brush.SideTexture tex = BspImport.sideTextures(rb, new int[] {0xFF808080}, eo, SCALE, ORIGIN)[0];
        double[][] points = {{10, 20, 30}, {-300, 45.5, 2}, {0, 0, 0}};
        for (double[] local : points) {
            V3 mc = BspImport.Result.place(ORIGIN, SCALE, local[0] + eo[0], local[1] + eo[1], local[2] + eo[2]);
            double u = (s[0] * local[0] + s[1] * local[1] + s[2] * local[2] + s[3]) / W;
            double v = (t[0] * local[0] + t[1] * local[1] + t[2] * local[2] + t[3]) / H;
            assertEquals(u, tex.u(mc), EPS);
            assertEquals(v, tex.v(mc), EPS);
        }
    }

    @Test
    void hiddenSidesGetNoTexture() {
        BspReader.RawBrush rb = new BspReader.RawBrush(0, List.of(side(new double[] {1, 0, 0, 0}, new double[] {0, 1, 0, 0})), 0);
        assertNull(BspImport.sideTextures(rb, new int[] {0}, new double[3], SCALE, ORIGIN));
        assertNull(BspImport.sideTextures(rb, null, new double[3], SCALE, ORIGIN));
    }

    @Test
    void texturesSurviveEncoding() throws IOException {
        double[] planes = {1, 0, 0, 1, -1, 0, 0, 0, 0, 1, 0, 1, 0, -1, 0, 0, 0, 0, 1, 1, 0, 0, -1, 0};
        int[] colors = new int[6];
        java.util.Arrays.fill(colors, 0xFF808080);
        Brush.SideTexture[] st = new Brush.SideTexture[6];
        st[0] = new Brush.SideTexture("CONCRETE/A", new double[] {1, 2, 3, 4}, new double[] {5, 6, 7, 8}, W, H);
        st[3] = new Brush.SideTexture("METAL/B", new double[] {0, 1, 0, 0}, new double[] {0, 0, 1, 0}, 32, 32);
        Brush b = Brush.fromPlanes(7, 3, 0x808080, planes, colors, st);
        assertNotNull(b);
        Brush back = BrushSet.decode(BrushSet.encode(List.of(b))).get(0);
        int textured = 0;
        for (int k = 0; k < b.sides.length / 4; k++) {
            Brush.SideTexture a = b.sideTexture(k), c = back.sideTexture(k);
            if (a == null) {
                assertNull(c);
                continue;
            }
            textured++;
            assertEquals(a.material(), c.material());
            assertEquals(a.width(), c.width());
            for (int j = 0; j < 4; j++) {
                assertEquals(a.s()[j], c.s()[j]);
                assertEquals(a.t()[j], c.t()[j]);
            }
        }
        assertEquals(2, textured);
    }

    @Test
    void chunksStayUnderTheCap() throws IOException {
        double[] planes = {1, 0, 0, 1, -1, 0, 0, 0, 0, 1, 0, 1, 0, -1, 0, 0, 0, 0, 1, 1, 0, 0, -1, 0};
        List<Brush> many = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) many.add(Brush.fromPlanes(i + 1, 0, 0x808080, planes));
        int cap = BrushSet.encode(many).length / 5;
        List<byte[]> chunks = BrushSet.encodeChunks(many, cap);
        int back = 0;
        for (byte[] c : chunks) {
            org.junit.jupiter.api.Assertions.assertTrue(c.length <= cap);
            back += BrushSet.decode(c).size();
        }
        assertEquals(many.size(), back);
    }
}
