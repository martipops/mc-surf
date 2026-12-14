package net.martipops.surf.core.tex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.martipops.surf.core.bsp.BspReader;
import org.junit.jupiter.api.Test;

/** VTF decoding on hand-made files, and the whole lookup on a real map with the user's CS:S install (if present). */
class TextureTest {
    private static final int HEADER = 80;
    private static final Path STEAM = Path.of(System.getProperty("user.home"), ".local", "share", "Steam", "steamapps", "common");
    private static final Path CSS = STEAM.resolve("Counter-Strike Source");
    private static final Path UTOPIA = Path.of("..", "maps", "surf_utopia_v3.bsp");

    /** A VTF 7.2 header with no low-res image, one frame, one mip of the given format, then the data. */
    private static byte[] vtf(int format, int w, int h, int mips, byte[] data) {
        ByteBuffer b = ByteBuffer.allocate(HEADER + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, 0x00465456).putInt(4, 7).putInt(8, 2).putInt(12, HEADER);
        b.putShort(16, (short) w).putShort(18, (short) h).putShort(24, (short) 1);
        b.putInt(52, format).put(56, (byte) mips).putInt(57, -1).putShort(63, (short) 1);
        b.put(HEADER, data);
        return b.array();
    }

    @Test
    void blends() {
        assertEquals(TextureLibrary.Blend.TRANSLUCENT, TextureLibrary.blendOf("\"LightmappedGeneric\"\n{\n\"$basetexture\" \"glass/glass01\"\n\"$translucent\" \"1\"\n}"));
        assertEquals(TextureLibrary.Blend.TRANSLUCENT, TextureLibrary.blendOf("LightmappedGeneric { $TRANSLUCENT 1 }"));
        assertEquals(TextureLibrary.Blend.CUTOUT, TextureLibrary.blendOf("\"$alphatest\" 1"));
        assertEquals(TextureLibrary.Blend.OPAQUE, TextureLibrary.blendOf("\"$translucent\" \"0\""));
    }

    @Test
    void bgr888Pixels() throws IOException {
        byte[] px = {10, 20, 30, 40, 50, 60, 70, 80, 90, 1, 2, 3};
        Vtf.Image img = Vtf.decode(vtf(3, 2, 2, 1, px), 64);
        assertEquals(2, img.width());
        assertEquals(0xFF1E140A, img.argb()[0]);
        assertEquals(0xFF030201, img.argb()[3]);
    }

    @Test
    void dxt1SolidBlock() throws IOException {
        // c0 = pure red (0xF800) > c1 = 0: four-colour mode; all indices 0 → red.
        byte[] block = {0x00, (byte) 0xF8, 0, 0, 0, 0, 0, 0};
        Vtf.Image img = Vtf.decode(vtf(13, 4, 4, 1, block), 64);
        for (int p : img.argb()) assertEquals(0xFFFF0000, p);
    }

    @Test
    void dxt5AlphaFromItsBlock() throws IOException {
        byte[] block = new byte[16];
        block[0] = (byte) 0x80; // alpha0 = 128, indices all 0
        block[1] = 0;
        block[8] = (byte) 0xE0; // colour0 = 0x07E0 green
        block[9] = 0x07;
        Vtf.Image img = Vtf.decode(vtf(15, 4, 4, 1, block), 64);
        assertEquals(0x8000FF00, img.argb()[5]);
    }

    @Test
    void picksTheMipThatFits() throws IOException {
        // 8x8 RGB888 with 4 mips stored smallest first: 1x1, 2x2, 4x4, 8x8. Asking for 4 must give the 4x4 one.
        int[] sides = {1, 2, 4, 8};
        int total = 0;
        for (int s : sides) total += s * s * 3;
        byte[] data = new byte[total];
        int at = 0;
        for (int s : sides) {
            for (int i = 0; i < s * s * 3; i++) data[at + i] = (byte) s;
            at += s * s * 3;
        }
        Vtf.Image img = Vtf.decode(vtf(2, 8, 8, 4, data), 4);
        assertEquals(4, img.width());
        assertEquals(0xFF040404, img.argb()[0]);
    }

    @Test
    void utopiaTexturesFromTheGameFiles() throws IOException {
        Path cssPak = CSS.resolve("cstrike").resolve("cstrike_pak_dir.vpk");
        Path hl2 = CSS.resolve("hl2").resolve("hl2_textures_dir.vpk");
        assumeTrue(Files.exists(UTOPIA) && Files.exists(cssPak) && Files.exists(hl2), "no map or CS:S install");
        byte[] bsp = Files.readAllBytes(UTOPIA);
        Set<String> names = new LinkedHashSet<>();
        for (BspReader.RawBrush b : BspReader.read(bsp).brushes()) {
            for (BspReader.Side s : b.sides()) {
                if ((s.flags() & (BspReader.SURF_NODRAW | BspReader.SURF_SKY | BspReader.SURF_SKY2D | BspReader.SURF_TRIGGER)) == 0
                    && !s.texture().isEmpty() && !s.texture().toLowerCase().startsWith("tools/")) names.add(s.texture());
            }
        }
        TextureLibrary lib = TextureLibrary.open(bsp, List.of(cssPak, hl2));
        List<String> missing = new ArrayList<>();
        for (String n : names) {
            Vtf.Image img = lib.texture(n, 64);
            if (img == null) missing.add(n);
            else assertTrue(img.width() <= 64 && img.height() <= 64);
        }
        List<String> seeThrough = names.stream().filter(n -> lib.blend(n) != TextureLibrary.Blend.OPAQUE).map(n -> n + "=" + lib.blend(n)).toList();
        System.out.printf("utopia: %d materials, %d found, missing %s (pakfile %d files), not opaque %s%n",
            names.size(), names.size() - missing.size(), missing, lib.pakFiles(), seeThrough);
        assertNotNull(names.isEmpty() ? null : names);
        // Water's shader has no $basetexture (it keeps its average colour); everything else must be found.
        List<String> notWater = missing.stream().filter(n -> !n.toLowerCase().contains("water")).toList();
        assertTrue(notWater.isEmpty(), "missing " + notWater);
        assertTrue(missing.size() < names.size(), "nothing found");
    }
}
