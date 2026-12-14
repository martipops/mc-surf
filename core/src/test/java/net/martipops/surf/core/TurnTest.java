package net.martipops.surf.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.martipops.surf.core.bsp.BspImport;
import org.junit.jupiter.api.Test;

/** Turning a placed map by quarter turns (/surf place rotate) moves all of it alike, exactly, and four turns undo. */
class TurnTest {
    private static final double EPS = 1e-9;
    private static final V3 ABOUT = new V3(10, 64, -5);

    private static double[] xyz(V3 v) {
        return new double[] {v.x, v.y, v.z};
    }

    @Test
    void aTurnGoesFromSouthToWest() {
        assertArrayEquals(new double[] {-1, 0, 0}, xyz(Brush.turnDir(new V3(0, 0, 1), 1)), EPS);
        assertArrayEquals(new double[] {9, 64, -5}, xyz(Brush.turn(new V3(10, 64, -4), 1, ABOUT)), EPS);
        assertArrayEquals(new double[] {3, 7, 2}, xyz(Brush.turn(new V3(3, 7, 2), 4, ABOUT)), EPS);
        assertArrayEquals(xyz(Brush.turn(new V3(3, 7, 2), -1, ABOUT)), xyz(Brush.turn(new V3(3, 7, 2), 3, ABOUT)), EPS);
    }

    @Test
    void brushesAndTheirTexturesTurn() {
        Brush.SideTexture tex = new Brush.SideTexture("m", new double[] {1, 0, 0.5, 3}, new double[] {0, 1, 0, 0}, 16, 16);
        double[] planes = {1, 0, 0, 12, -1, 0, 0, -10, 0, 1, 0, 65, 0, -1, 0, -64, 0, 0, 1, 1, 0, 0, -1, 0};
        Brush.SideTexture[] t = new Brush.SideTexture[6];
        java.util.Arrays.fill(t, tex);
        Brush b = Brush.fromPlanes(1, 2, 0x123456, planes, null, t).withSolid(false);
        Brush q = b.turned(1, ABOUT);
        // x 10..12, z 0..1 about (10, -5): (x, z) -> (-(z+5)+10, (x-10)-5) = x 4..5, z -5..-3
        assertArrayEquals(new double[] {4, 64, -5, 5, 65, -3}, new double[] {q.minX, q.minY, q.minZ, q.maxX, q.maxY, q.maxZ}, EPS);
        assertEquals(false, q.solid);
        assertEquals(b.id, q.id);
        V3 p = new V3(11, 64.5, 0.5), pt = Brush.turn(p, 1, ABOUT);
        assertEquals(tex.u(p), q.sideTexture(0).u(pt), EPS, "a texture stays on the same spot of the brush");
        assertEquals(tex.v(p), q.sideTexture(0).v(pt), EPS);
        Brush back = q.turned(3, ABOUT);
        assertArrayEquals(new double[] {b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ},
            new double[] {back.minX, back.minY, back.minZ, back.maxX, back.maxY, back.maxZ}, EPS);
    }

    @Test
    void aWholeMapTurnsAlikeAndPlaceFollows() {
        SurfMap m = Tutorial.map();
        BspImport.Result r = m.place(new V3(100, 70, 200), 3);
        BspImport.Result t = r.turned(1);
        V3 a = r.anchor();
        assertEquals(1, t.turns());
        assertEquals(r.spawnYaw() + 90, t.spawnYaw(), EPS);
        assertArrayEquals(xyz(Brush.turn(r.spawn(), 1, a)), xyz(t.spawn()), EPS);
        for (int i = 0; i < r.brushes().size(); i++) {
            Brush b = r.brushes().get(i), c = t.brushes().get(i);
            assertEquals(b.maxX - b.minX, c.maxZ - c.minZ, EPS, "x extent becomes z extent");
        }
        Zone z = r.zones().get(0), y = t.zones().get(0);
        assertArrayEquals(xyz(Brush.turn(new V3(z.destX(), z.destY(), z.destZ()), 1, a)), xyz(new V3(y.destX(), y.destY(), y.destZ())), EPS);
        assertEquals(z.yaw() + 90, y.yaw(), EPS);
        // A point in map space lands where the turned map put it, and unplace undoes place (runs and ghosts).
        V3 placed = BspImport.Result.place(r.origin(), r.scale(), r.turns(), 3, 4, 5);
        V3 turnedPlaced = BspImport.Result.place(t.origin(), t.scale(), t.turns(), 3, 4, 5);
        assertArrayEquals(xyz(Brush.turn(placed, 1, a)), xyz(turnedPlaced), EPS);
        assertArrayEquals(new double[] {3, 4, 5}, BspImport.Result.unplace(t.origin(), t.scale(), t.turns(), turnedPlaced), EPS);
        // Four turns are where it started; signs stay on whole blocks.
        BspImport.Result round = t.turned(1).turned(1).turned(1);
        assertEquals(0, round.turns());
        assertArrayEquals(xyz(r.spawn()), xyz(round.spawn()), EPS);
        List<SurfMap.Sign> s0 = r.signs(), s4 = round.signs();
        for (int i = 0; i < s0.size(); i++) assertArrayEquals(xyz(s0.get(i).at()), xyz(s4.get(i).at()), EPS);
        for (SurfMap.Sign s : t.signs()) assertEquals(Math.floor(s.at().x), s.at().x, EPS);
    }
}
