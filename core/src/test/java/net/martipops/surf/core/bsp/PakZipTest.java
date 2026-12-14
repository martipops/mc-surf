package net.martipops.surf.core.bsp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** The pakfile reader: stored, deflated and (on Momentum maps) LZMA entries, read from the central directory. */
class PakZipTest {
    @Test
    void storedAndDeflatedEntriesComeOutAsWritten() throws Exception {
        byte[] stored = "stored bytes".getBytes(StandardCharsets.UTF_8);
        byte[] deflated = "deflated ".repeat(200).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // Junk before the zip, as in a BSP: offsets are from the zip's own start.
        byte[] before = new byte[37];
        bytes.write(before);
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            ZipEntry s = new ZipEntry("Models\\A.MDL");
            s.setMethod(ZipEntry.STORED);
            s.setSize(stored.length);
            CRC32 crc = new CRC32();
            crc.update(stored);
            s.setCrc(crc.getValue());
            zip.putNextEntry(s);
            zip.write(stored);
            zip.putNextEntry(new ZipEntry("materials/b.vmt"));
            zip.write(deflated);
            zip.putNextEntry(new ZipEntry("sound/c.wav"));
            zip.write(1);
            zip.setComment("a comment");
        }
        byte[] all = bytes.toByteArray();
        Map<String, byte[]> got = PakZip.read(all, before.length, all.length - before.length, n -> !n.startsWith("sound/"));
        assertEquals(2, got.size(), "names lower-cased with forward slashes, the filtered one left out: " + got.keySet());
        assertArrayEquals(stored, got.get("models/a.mdl"));
        assertArrayEquals(deflated, got.get("materials/b.vmt"));
    }

    /** surf_guitar_hi (Momentum, private, not in the repo): its pakfile is LZMA, and its decor props come in. */
    @Test
    void momentumLzmaPakfileGivesItsProps() throws Exception {
        Path f = Path.of("..", "maps", "momentum", "surf_guitar_hi.bsp");
        if (!Files.exists(f)) return;
        byte[] raw = Files.readAllBytes(f);
        Map<String, byte[]> pak = StaticProps.pak(raw, ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN));
        long models = pak.keySet().stream().filter(n -> n.endsWith(".mdl")).count();
        assertTrue(models > 0, "models unpacked: " + models + " of " + pak.size() + " entries");
        StaticProps.Props props = StaticProps.read(raw);
        System.out.printf("guitar_hi: %d pak entries, %d models, %d prop hull brushes, %d decor triangles%n", pak.size(), models, props.hulls().size(),
            props.decor().size());
        assertFalse(props.decor().isEmpty(), "guitar_hi's static props come in (as decor: none has a collision model)");
    }
}
