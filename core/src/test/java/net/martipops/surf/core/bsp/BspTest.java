package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;
import org.junit.jupiter.api.Test;

class BspTest {
    /** A tiny map in the documented layout: one ramp brush (a prism along Source X), one wall-less floor, a spawn. */
    static byte[] tinyMap() {
        // Planes (Source axes, Z up). Ramp: ridge at z=128 along x, slopes down to y=±96 at z=0, x in [0, 1024].
        float s = (float) (1 / Math.sqrt(1 + (96.0 / 128) * (96.0 / 128)));
        float[][] planes = {
            {0, 0, -1, 0},                     // bottom
            {1, 0, 0, 1024}, {-1, 0, 0, 0},    // ends
            {0, s, s * 96f / 128f, 96 * s},    // +Y slope: n·p <= d
            {0, -s, s * 96f / 128f, 96 * s},   // -Y slope
            // floor box: x,y in [-64, 64], z in [-16, 0]
            {0, 0, 1, 0}, {0, 0, -1, 16}, {1, 0, 0, 64}, {-1, 0, 0, 64}, {0, 1, 0, 64}, {0, -1, 0, 64},
        };
        String[] tex = {"SURF/RAMP_BLUE", "TOOLS/TOOLSNODRAW", "CONCRETE/FLOOR"};
        int[][] texinfo = {{0, 0}, {1, 0x80}, {2, 0}}; // texdata, flags
        int[][] sides = {{0, 1}, {1, 1}, {2, 1}, {3, 0}, {4, 0}, {5, 2}, {6, 1}, {7, 1}, {8, 1}, {9, 1}, {10, 1}};
        int[][] brushes = {{0, 5, 1}, {5, 6, 1}};
        String ents = "{\n\"classname\" \"worldspawn\"\n}\n{\n\"classname\" \"info_player_counterterrorist\"\n\"origin\" \"0 0 1\"\n\"angles\" \"0 90 0\"\n}\n";

        byte[][] lumps = new byte[64][];
        lumps[0] = (ents + "\0").getBytes(StandardCharsets.ISO_8859_1);
        ByteBuffer p = le(planes.length * 20);
        for (float[] pl : planes) { p.putFloat(pl[0]).putFloat(pl[1]).putFloat(pl[2]).putFloat(pl[3]).putInt(0); }
        lumps[1] = p.array();
        ByteBuffer td = le(tex.length * 32);
        for (int i = 0; i < tex.length; i++) { td.putFloat(0).putFloat(0).putFloat(0).putInt(i).putInt(0).putInt(0).putInt(0).putInt(0); }
        lumps[2] = td.array();
        ByteBuffer ti = le(texinfo.length * 72);
        for (int[] t : texinfo) { for (int k = 0; k < 16; k++) ti.putFloat(0); ti.putInt(t[1]).putInt(t[0]); }
        lumps[6] = ti.array();
        ByteBuffer br = le(brushes.length * 12);
        for (int[] b : brushes) br.putInt(b[0]).putInt(b[1]).putInt(b[2]);
        lumps[18] = br.array();
        ByteBuffer bs = le(sides.length * 8);
        for (int[] sd : sides) bs.putShort((short) sd[0]).putShort((short) sd[1]).putShort((short) 0).putShort((short) 0);
        lumps[19] = bs.array();
        ByteArrayOutputStream strData = new ByteArrayOutputStream();
        ByteBuffer strTable = le(tex.length * 4);
        for (String t : tex) { strTable.putInt(strData.size()); strData.writeBytes((t + "\0").getBytes(StandardCharsets.ISO_8859_1)); }
        lumps[43] = strData.toByteArray();
        lumps[44] = strTable.array();

        int header = 8 + 64 * 16 + 4;
        int total = header;
        for (byte[] l : lumps) if (l != null) total += l.length;
        ByteBuffer f = le(total);
        f.putInt('V' | ('B' << 8) | ('S' << 16) | ('P' << 24)).putInt(20);
        int at = header;
        for (byte[] l : lumps) {
            int n = l == null ? 0 : l.length;
            f.putInt(at).putInt(n).putInt(0).putInt(0);
            at += n;
        }
        f.putInt(1);
        for (byte[] l : lumps) if (l != null) f.put(l);
        return f.array();
    }

    static ByteBuffer le(int n) {
        return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void readsBrushesTexturesAndEntities() throws Exception {
        BspReader.BspMap m = BspReader.read(tinyMap());
        assertEquals(20, m.version());
        assertEquals(2, m.brushes().size());
        assertEquals("SURF/RAMP_BLUE", m.brushes().get(0).sides().get(3).texture());
        assertEquals(0x80, m.brushes().get(0).sides().get(0).flags());
        assertEquals(2, m.entities().size());
    }

    @Test
    void rampsOnlyKeepsTheRampAndTheStartAreaAndPlacesTheSpawnOnTheAnchor() throws Exception {
        BspReader.BspMap m = BspReader.read(tinyMap());
        double scale = 1.0 / 32;
        V3 anchor = new V3(100, 70, -50);
        BspImport.Result r = BspImport.convert(m, scale, anchor, BspImport.Filter.RAMPS, 5);
        // The ramp, and the floor under the spawn (kept as the start area).
        assertEquals(2, r.brushes().size());
        Brush ramp = r.brushes().get(0).maxY > r.brushes().get(1).maxY ? r.brushes().get(0) : r.brushes().get(1);
        assertEquals(5, ramp.group);
        // The ridge (Source z 128) is 4 blocks above the spawn's height (Source z 1).
        assertEquals(70 + (128 - 1) * scale, ramp.maxY, 1e-3);
        // Source +X runs to Minecraft +X; Source +Y to Minecraft -Z.
        assertEquals(100 + 1024 * scale, ramp.maxX, 1e-3);
        assertEquals(-50 + 96 * scale, ramp.maxZ, 1e-3);
        // Spawn facing Source +Y (yaw 90) faces Minecraft -Z (yaw 180, or -180).
        assertEquals(-180, r.spawnYaw(), 1e-6);
        // The slopes point up.
        int up = 0;
        for (Brush.Face f : ramp.faces()) if (f.normal().y > 0.5) up++;
        assertEquals(2, up);
        assertTrue(ramp.contains(new V3(110, 70 + 10 * scale, -50), 1e-9));
    }

    @Test
    void allKeepsTheFloorToo() throws Exception {
        BspImport.Result r = BspImport.convert(BspReader.read(tinyMap()), 1.0 / 32, V3.ZERO, BspImport.Filter.ALL, 1);
        assertEquals(2, r.brushes().size());
    }

    @Test
    void entitiesParse() {
        List<java.util.Map<String, String>> e = BspReader.parseEntities("{ \"a\" \"1\" \"b\" \"two words\" }{\"c\" \"3\"}");
        assertEquals(2, e.size());
        assertEquals("two words", e.get(0).get("b"));
    }

    @Test
    void triggerTeleportsBecomeZonesSentToTheirDestination() {
        java.util.List<java.util.Map<String, String>> ents = java.util.List.of(
            java.util.Map.of("classname", "info_player_counterterrorist", "origin", "0 0 0", "angles", "0 0 0"),
            java.util.Map.of("classname", "trigger_teleport", "model", "*1", "origin", "100 0 -50", "target", "Stage2"),
            java.util.Map.of("classname", "trigger_teleport", "model", "*1", "origin", "0 0 0", "target", "x", "StartDisabled", "1"),
            java.util.Map.of("classname", "info_teleport_destination", "targetname", "stage2", "origin", "320 64 32", "angles", "0 90 0"));
        java.util.List<double[]> models = java.util.List.of(new double[6], new double[] {-32, -16, -8, 32, 16, 8});
        BspReader.BspMap m = new BspReader.BspMap(20, java.util.List.of(), ents, models);
        double scale = 1.0 / 32;
        BspImport.Result r = BspImport.convert(m, scale, new V3(10, 20, 30), BspImport.Filter.RAMPS, 3);
        java.util.List<net.martipops.surf.core.Zone> tps = r.zones().stream().filter(q -> !q.timer()).toList();
        assertEquals(1, tps.size(), "the disabled one is skipped; names match case-insensitively");
        net.martipops.surf.core.Zone z = tps.get(0);
        // No mod_zone_start in the map: a start zone is made around the spawn (the anchor).
        java.util.List<net.martipops.surf.core.Zone> starts = r.zones().stream().filter(q -> q.kind() == net.martipops.surf.core.Zone.Kind.START).toList();
        assertEquals(1, starts.size());
        assertTrue(starts.get(0).touches(9.9, 20, 29.9, 10.1, 21.8, 30.1));
        assertEquals(3, z.group());
        // Bounds are relative to the entity origin: Source x 68..132, y -16..16, z -58..-42.
        assertEquals(10 + 68 * scale, z.minX(), 1e-9);
        assertEquals(10 + 132 * scale, z.maxX(), 1e-9);
        assertEquals(20 - 58 * scale, z.minY(), 1e-9);
        assertEquals(30 - 16 * scale, z.minZ(), 1e-9);
        assertEquals(10 + 320 * scale, z.destX(), 1e-9);
        assertEquals(20 + 32 * scale, z.destY(), 1e-9);
        assertEquals(30 - 64 * scale, z.destZ(), 1e-9);
        assertEquals(-180, z.yaw(), 1e-6);
    }

    @Test
    void namedTimerTriggersBecomeTimerZones() {
        java.util.List<java.util.Map<String, String>> ents = java.util.List.of(
            java.util.Map.of("classname", "info_player_counterterrorist", "origin", "0 0 0"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_start"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "MOD_ZONE_END", "origin", "640 0 0"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_checkpoint_3", "origin", "320 0 0"));
        java.util.List<double[]> models = java.util.List.of(new double[6], new double[] {-32, -32, 0, 32, 32, 64});
        BspImport.Result r = BspImport.convert(new BspReader.BspMap(20, java.util.List.of(), ents, models), 1.0 / 32, V3.ZERO, BspImport.Filter.RAMPS, 1);
        java.util.Map<net.martipops.surf.core.Zone.Kind, Long> kinds = r.zones().stream()
            .collect(java.util.stream.Collectors.groupingBy(net.martipops.surf.core.Zone::kind, java.util.stream.Collectors.counting()));
        assertEquals(1L, kinds.get(net.martipops.surf.core.Zone.Kind.START), "the map's start: no automatic one");
        assertEquals(1L, kinds.get(net.martipops.surf.core.Zone.Kind.END));
        net.martipops.surf.core.Zone cp = r.zones().stream().filter(q -> q.kind() == net.martipops.surf.core.Zone.Kind.CHECKPOINT).findFirst().orElseThrow();
        assertEquals(3, cp.index());
        assertEquals(10 - 1, cp.minX(), 1e-9);
    }

    @Test
    void triggerPushesBecomePushZones() {
        java.util.List<java.util.Map<String, String>> ents = java.util.List.of(
            java.util.Map.of("classname", "info_player_counterterrorist", "origin", "0 0 0"),
            // Along Source +Y at 500: Minecraft -Z.
            java.util.Map.of("classname", "trigger_push", "model", "*1", "pushdir", "0 90 0", "speed", "500", "spawnflags", "1"),
            // Straight up (pitch -90), turned by the entity's yaw: still up.
            java.util.Map.of("classname", "trigger_push", "model", "*1", "pushdir", "-90 0 0", "speed", "1000", "spawnflags", "1",
                "angles", "0 45 0"),
            // Left out: not for players, one-shot, disabled.
            java.util.Map.of("classname", "trigger_push", "model", "*1", "pushdir", "0 0 0", "speed", "500", "spawnflags", "2"),
            java.util.Map.of("classname", "trigger_push", "model", "*1", "pushdir", "0 0 0", "speed", "500", "spawnflags", "129"),
            java.util.Map.of("classname", "trigger_push", "model", "*1", "pushdir", "0 0 0", "speed", "500", "spawnflags", "1",
                "StartDisabled", "1"));
        java.util.List<double[]> models = java.util.List.of(new double[6], new double[] {-32, -32, 0, 32, 32, 64});
        BspImport.Result r = BspImport.convert(new BspReader.BspMap(20, java.util.List.of(), ents, models), 1.0 / 32, V3.ZERO, BspImport.Filter.RAMPS, 1);
        java.util.List<net.martipops.surf.core.Zone> pushes = r.zones().stream()
            .filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.PUSH).toList();
        assertEquals(2, pushes.size());
        V3 a = pushes.get(0).pushVelocity(), b = pushes.get(1).pushVelocity();
        assertEquals(0, a.x, 1e-9);
        assertEquals(0, a.y, 1e-9);
        assertEquals(-500, a.z, 1e-9);
        assertEquals(1000, b.y, 1e-9);
        assertEquals(0, b.horizontalLength(), 1e-9);
    }

    @Test
    void bonusTriggersBecomeBonusTracks() {
        java.util.List<java.util.Map<String, String>> ents = java.util.List.of(
            java.util.Map.of("classname", "info_player_counterterrorist", "origin", "0 0 0"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_start"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_bonus_start", "origin", "640 0 0"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_bonus_end", "origin", "960 0 0"),
            java.util.Map.of("classname", "trigger_multiple", "model", "*1", "targetname", "mod_zone_bonus_2_checkpoint_1", "origin", "1280 0 0"));
        java.util.List<double[]> models = java.util.List.of(new double[6], new double[] {-32, -32, 0, 32, 32, 64});
        BspImport.Result r = BspImport.convert(new BspReader.BspMap(20, java.util.List.of(), ents, models), 1.0 / 32, V3.ZERO, BspImport.Filter.RAMPS, 1);
        java.util.List<net.martipops.surf.core.Zone> timers = r.zones().stream().filter(net.martipops.surf.core.Zone::timer).toList();
        assertEquals(4, timers.size(), "the map's own start: no automatic one");
        assertEquals(java.util.List.of(0, 1, 1, 2), timers.stream().map(net.martipops.surf.core.Zone::track).toList());
        assertEquals(net.martipops.surf.core.Zone.Kind.END, timers.get(2).kind());
        assertEquals(1, timers.get(3).index());
    }
}
