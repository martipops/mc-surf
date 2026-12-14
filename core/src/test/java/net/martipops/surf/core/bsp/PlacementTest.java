package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import org.junit.jupiter.api.Test;

/**
 * Every map with zones (gitignored maps/, so this skips without them), placed as the game places it: the same anchor
 * must give the same brushes, zones, spawn (R) and teleport destinations to 0.01 block on every load, and the R point
 * must stand in the start zone, and in no teleport. Zone files go with the build their .sha1 sidecar names, as in the game.
 */
class PlacementTest {
    private static final double SCALE = 1.0 / 40;
    private static final double SAME = 0.01;
    /** BspImport's floor search under the spawn, and Source's ground check (units). */
    private static final double FLOOR_SEARCH = 64, GROUND_CHECK = 2;
    /** A saved placement somewhere up in the world (blocks). */
    private static final V3 ANCHOR = new V3(1288.69, 476.88, 1027.28);
    private static final Path MAPS = Path.of("..", "maps"), MOMENTUM = MAPS.resolve("momentum");

    private record Case(String name, BspReader.BspMap map, List<MomentumZones.SourceZone> zones) {}

    private static List<Case> cases() throws Exception {
        List<Case> out = new ArrayList<>();
        for (Path dir : List.of(MAPS, MOMENTUM)) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.list(dir)) {
                for (Path f : s.filter(p -> p.toString().endsWith(".bsp")).sorted().toList()) {
                    BspReader.BspMap map = BspReader.read(Files.readAllBytes(f));
                    String shortName = f.getFileName().toString().replace(".bsp", "");
                    // As the game: a zone file is used unless its .sha1 sidecar names another build of the map.
                    Path zf = MOMENTUM.resolve("zones").resolve(shortName + ".json");
                    Path side = MOMENTUM.resolve("zones").resolve(shortName + ".sha1");
                    boolean fits = !Files.isRegularFile(side) || Files.readString(side).trim().split("\\s+")[0].equalsIgnoreCase(
                        java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(f))));
                    List<MomentumZones.SourceZone> zones = fits && Files.isRegularFile(zf) ? MomentumZones.read(Files.readString(zf), map) : null;
                    out.add(new Case(dir.getFileName() + "/" + shortName, map, zones));
                }
            }
        }
        return out;
    }

    @Test
    void everyLoadPutsTheMapAndRInTheSamePlaceAndRStandsInTheStartZone() throws Exception {
        List<Case> cases = cases();
        assumeTrue(!cases.isEmpty(), "no maps in " + MAPS.toAbsolutePath());
        for (Case c : cases) {
            // As /surf load imports (the whole map).
            BspImport.Result a = BspImport.convert(c.map(), SCALE, ANCHOR, BspImport.Filter.ALL, 1, c.zones());
            BspImport.Result b = BspImport.convert(c.map(), SCALE, ANCHOR, BspImport.Filter.ALL, 1, c.zones());
            // The map's spawn point goes on the saved anchor, exactly; R is the floor straight under it.
            assertTrue(a.anchor().sub(ANCHOR).length() < SAME, c.name() + ": placed at " + a.anchor() + ", not the anchor");
            V3 drop = ANCHOR.sub(a.spawn());
            assertTrue(Math.abs(drop.x) < SAME && Math.abs(drop.z) < SAME && drop.y > -SAME && drop.y <= FLOOR_SEARCH * SCALE,
                c.name() + ": R " + a.spawn() + " is not under the anchor");
            // R stands on the floor under it: if a floor is within the search, a hull at R touches it within the
            // ground check. (Imported brushes share id 0 until placed, so each gets its own here.)
            net.martipops.surf.core.BrushSet set = new net.martipops.surf.core.BrushSet();
            long[] id = {0};
            a.brushes().forEach(br -> set.add(br.withId(++id[0], br.group)));
            V3 r = a.spawn().mul(1 / SCALE);
            net.martipops.surf.core.Tracer.Result down = new net.martipops.surf.core.Tracer(set, net.martipops.surf.core.Tracer.NO_BLOCKS, SCALE)
                .trace(r, r.sub(new V3(0, FLOOR_SEARCH, 0)), Movement.HULL_MINS, Movement.HULL_MAXS);
            assertTrue(!down.hit() || down.fraction * FLOOR_SEARCH < GROUND_CHECK,
                c.name() + ": R " + a.spawn() + " floats " + down.fraction * FLOOR_SEARCH + " u over the floor");
            assertTrue(a.spawn().sub(b.spawn()).length() < SAME, c.name() + ": R moved between loads");
            assertTrue(a.origin().sub(b.origin()).length() < SAME, c.name() + ": map moved between loads");
            assertEquals(a.zones().size(), b.zones().size(), c.name());
            for (int i = 0; i < a.zones().size(); i++) {
                Zone za = a.zones().get(i), zb = b.zones().get(i);
                double d = Math.abs(za.minX() - zb.minX()) + Math.abs(za.minY() - zb.minY()) + Math.abs(za.minZ() - zb.minZ())
                    + Math.abs(za.destX() - zb.destX()) + Math.abs(za.destY() - zb.destY()) + Math.abs(za.destZ() - zb.destZ());
                assertTrue(d < SAME, c.name() + ": zone " + i + " moved between loads");
            }
            // The R point stands in a start zone (the timer arms there).
            V3 s = a.spawn();
            V3 lo = s.add(Movement.HULL_MINS.mul(SCALE)), hi = s.add(Movement.HULL_MAXS.mul(SCALE));
            boolean inStart = a.zones().stream().anyMatch(z -> z.kind() == Zone.Kind.START && z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z));
            assertTrue(inStart, c.name() + ": R at " + s + " is outside every start zone");
            // And no teleport fires on it (R must not throw you straight into a trigger).
            List<Zone> under = a.zones().stream().filter(z -> !z.timer() && z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z)).toList();
            assertFalse(!under.isEmpty(), c.name() + ": R at " + s + " stands in a teleport: " + under.stream().map(z -> String.format(
                "box (%.2f %.2f %.2f)-(%.2f %.2f %.2f) to (%.2f %.2f %.2f), %d shapes, %s", z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(),
                z.maxZ(), z.destX(), z.destY(), z.destZ(), z.shapes().size(), z.filter())).toList());
        }
    }
}
