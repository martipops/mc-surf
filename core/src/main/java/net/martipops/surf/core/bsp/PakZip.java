package net.martipops.surf.core.bsp;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * A BSP's pakfile (lump 40): a zip read from its central directory, so entries packed with LZMA (method 14: what
 * Momentum Mod and newer Source games write, which java.util.zip refuses) come out as well as stored and deflated
 * ones. A zip LZMA entry is a 2-byte version, a 2-byte property size, the properties, then a raw LZMA stream; the
 * central directory has its sizes.
 */
public final class PakZip {
    private static final int END_SIGNATURE = 0x06054b50, CENTRAL_SIGNATURE = 0x02014b50, LOCAL_SIGNATURE = 0x04034b50;
    private static final int END_SIZE = 22, MAX_COMMENT = 0xFFFF, CENTRAL_SIZE = 46, LOCAL_SIZE = 30;
    public static final int STORED = 0, DEFLATED = 8, LZMA = 14;
    /** The LZMA properties a zip entry carries (lc/lp/pb and the dictionary size). */
    private static final int LZMA_PROPS = 5, LZMA_HEADER = 4;
    /** The most one entry may unpack to (bytes): a pakfile holds models and textures, not gigabytes. */
    static final int MAX_ENTRY = 256 << 20;

    private PakZip() {}

    /**
     * The entries whose (lower-case, forward-slash) names keep accepts, from the zip in file[offset, offset+length).
     * An entry in a method it can't read, or that doesn't add up, is left out.
     */
    public static Map<String, byte[]> read(byte[] file, int offset, int length, Predicate<String> keep) throws IOException {
        Map<String, byte[]> out = new HashMap<>();
        int end = endRecord(file, offset, length);
        if (end < 0) throw new IOException("no zip end record");
        int entries = u16(file, end + 10);
        long dir = offset + u32(file, end + 16);
        for (int i = 0; i < entries; i++) {
            if (dir + CENTRAL_SIZE > offset + length || u32(file, (int) dir) != CENTRAL_SIGNATURE) break;
            int c = (int) dir;
            int method = u16(file, c + 10);
            long packed = u32(file, c + 20), size = u32(file, c + 24);
            int nameLen = u16(file, c + 28), extraLen = u16(file, c + 30), commentLen = u16(file, c + 32);
            long local = offset + u32(file, c + 42);
            String name = new String(file, c + CENTRAL_SIZE, nameLen, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).replace('\\', '/');
            dir += CENTRAL_SIZE + nameLen + extraLen + commentLen;
            if (!keep.test(name) || name.endsWith("/") || size > MAX_ENTRY) continue;
            if (local + LOCAL_SIZE > offset + length || u32(file, (int) local) != LOCAL_SIGNATURE) continue;
            long data = local + LOCAL_SIZE + u16(file, (int) local + 26) + u16(file, (int) local + 28);
            if (data + packed > offset + length) continue;
            byte[] b = unpack(file, (int) data, (int) packed, (int) size, method);
            if (b != null) out.put(name, b);
        }
        return out;
    }

    /** One entry's bytes, or null for a method it can't read. */
    private static byte[] unpack(byte[] file, int at, int packed, int size, int method) throws IOException {
        switch (method) {
            case STORED:
                return java.util.Arrays.copyOfRange(file, at, at + size);
            case DEFLATED: {
                Inflater inf = new Inflater(true);
                try {
                    inf.setInput(file, at, packed);
                    byte[] out = new byte[size];
                    int n = 0;
                    while (n < size && !inf.finished()) {
                        int got = inf.inflate(out, n, size - n);
                        if (got == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                        n += got;
                    }
                    if (n != size) throw new IOException("deflate entry short: " + n + " of " + size);
                    return out;
                } catch (DataFormatException e) {
                    throw new IOException(e);
                } finally {
                    inf.end();
                }
            }
            case LZMA: {
                int propsSize = u16(file, at + 2);
                if (propsSize != LZMA_PROPS || packed < LZMA_HEADER + propsSize) throw new IOException("bad zip LZMA header");
                int props = at + LZMA_HEADER;
                return Lzma.decode(file, props, props + propsSize, at + packed, size);
            }
            default:
                return null;
        }
    }

    /** Where the end-of-central-directory record starts (searched back from the end, past any comment), or -1. */
    private static int endRecord(byte[] file, int offset, int length) {
        int last = offset + length - END_SIZE;
        for (int i = last; i >= Math.max(offset, last - MAX_COMMENT); i--) {
            if (u32(file, i) == END_SIGNATURE) return i;
        }
        return -1;
    }

    private static int u16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static long u32(byte[] b, int at) {
        return Integer.toUnsignedLong(Lzma.le32(b, at));
    }
}
