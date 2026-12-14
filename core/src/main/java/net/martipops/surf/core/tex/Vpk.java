package net.martipops.surf.core.tex;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A Valve VPK archive (versions 1 and 2), opened read-only from its {@code _dir.vpk}: the directory tree is read
 * once, file data on demand from the numbered archives beside it ({@code name_000.vpk}, ...). Paths are lower-case
 * with forward slashes, e.g. {@code materials/concrete/concretefloor001a.vtf}.
 */
public final class Vpk {
    private static final int SIGNATURE = 0x55AA1234;
    private static final int HEADER_V1 = 12, HEADER_V2 = 28;
    /** Archive index meaning "the data follows the tree in the _dir file". */
    private static final int IN_DIR = 0x7FFF;
    private static final int TERMINATOR = 0xFFFF;
    private static final String DIR_SUFFIX = "_dir.vpk";
    /** VPK writes " " for an empty path or extension. */
    private static final String EMPTY = " ";

    private record Entry(byte[] preload, int archive, long offset, int length) {}

    private final Path dirFile;
    private final int dataStart;
    private final Map<String, Entry> entries = new HashMap<>();

    private Vpk(Path dirFile, int dataStart) {
        this.dirFile = dirFile;
        this.dataStart = dataStart;
    }

    /** Opens a {@code *_dir.vpk} (reads its tree, not its data). */
    public static Vpk open(Path dirFile) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(dirFile)).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != SIGNATURE) throw new IOException("not a VPK: " + dirFile);
        int version = b.getInt();
        int treeSize = b.getInt();
        int header = switch (version) {
            case 1 -> HEADER_V1;
            case 2 -> HEADER_V2;
            default -> throw new IOException("VPK version " + version + ": " + dirFile);
        };
        b.position(header);
        Vpk vpk = new Vpk(dirFile, header + treeSize);
        while (true) {
            String ext = string(b);
            if (ext.isEmpty()) break;
            while (true) {
                String dir = string(b);
                if (dir.isEmpty()) break;
                while (true) {
                    String name = string(b);
                    if (name.isEmpty()) break;
                    b.getInt(); // CRC
                    int preloadLen = Short.toUnsignedInt(b.getShort());
                    int archive = Short.toUnsignedInt(b.getShort());
                    long offset = Integer.toUnsignedLong(b.getInt());
                    int length = b.getInt();
                    if (Short.toUnsignedInt(b.getShort()) != TERMINATOR) throw new IOException("bad VPK entry: " + dirFile);
                    byte[] preload = new byte[preloadLen];
                    b.get(preload);
                    String path = (dir.equals(EMPTY) ? "" : dir + "/") + name + (ext.equals(EMPTY) ? "" : "." + ext);
                    vpk.entries.put(path.toLowerCase(Locale.ROOT), new Entry(preload, archive, offset, length));
                }
            }
        }
        return vpk;
    }

    public boolean has(String path) {
        return entries.containsKey(path.toLowerCase(Locale.ROOT));
    }

    public int size() {
        return entries.size();
    }

    /** The file's bytes, or null if the archive doesn't have it. */
    public byte[] read(String path) throws IOException {
        Entry e = entries.get(path.toLowerCase(Locale.ROOT));
        if (e == null) return null;
        byte[] out = new byte[e.preload.length + e.length];
        System.arraycopy(e.preload, 0, out, 0, e.preload.length);
        if (e.length > 0) {
            Path file;
            long at;
            if (e.archive == IN_DIR) {
                file = dirFile;
                at = dataStart + e.offset;
            } else {
                String base = dirFile.getFileName().toString();
                String stem = base.substring(0, base.length() - DIR_SUFFIX.length());
                file = dirFile.resolveSibling(String.format(Locale.ROOT, "%s_%03d.vpk", stem, e.archive));
                at = e.offset;
            }
            try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "r")) {
                f.seek(at);
                f.readFully(out, e.preload.length, e.length);
            }
        }
        return out;
    }

    private static String string(ByteBuffer b) {
        int start = b.position();
        while (b.get() != 0) { /* to the terminator */ }
        return new String(b.array(), start, b.position() - start - 1, StandardCharsets.ISO_8859_1);
    }
}
