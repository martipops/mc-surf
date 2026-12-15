package net.martipops.surf.core.tex;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds a map's textures: material name (as the BSP's texdata names it) → {@code materials/<name>.vmt} →
 * {@code $basetexture} → {@code .vtf} → a small decoded image. Looks in the map's own pakfile first (lump 40, a
 * zip), then in the game's VPKs, opened read-only. Nothing is written anywhere; the caller decides what to keep.
 * Private use: the images are the games' assets and stay on the player's machine.
 */
public final class TextureLibrary {
    private static final int LUMP_PAKFILE = 40;
    private static final int LUMP_TABLE = 8, LUMP_RECORD = 16;
    /** Patch materials can include materials that include others; stop a loop. */
    private static final int MAX_INCLUDES = 4;
    private static final Pattern BASE_TEXTURE = Pattern.compile("\"?\\$basetexture\"?\\s+\"?([^\"\\s]+)\"?", Pattern.CASE_INSENSITIVE);
    private static final Pattern INCLUDE = Pattern.compile("\"?include\"?\\s+\"?([^\"\\s]+)\"?", Pattern.CASE_INSENSITIVE);

    private final Map<String, byte[]> pak = new HashMap<>();
    private final List<Vpk> vpks = new ArrayList<>();
    private final Map<String, Vtf.Image> cache = new HashMap<>();
    private int found, missing;

    /** The map's pakfile (from its BSP bytes) plus these {@code *_dir.vpk} files, searched in order. */
    public static TextureLibrary open(byte[] bsp, List<Path> vpkDirFiles) throws IOException {
        return open(List.of(bsp), vpkDirFiles);
    }

    /** Several maps' pakfiles (their materials have map-specific names, so they don't clash), then the VPKs. */
    public static TextureLibrary open(List<byte[]> bsps, List<Path> vpkDirFiles) throws IOException {
        TextureLibrary lib = new TextureLibrary();
        for (byte[] bsp : bsps) lib.readPak(bsp);
        for (Path p : vpkDirFiles) lib.vpks.add(Vpk.open(p));
        return lib;
    }

    /** Files in the map's pakfile. */
    public int pakFiles() {
        return pak.size();
    }

    public int found() {
        return found;
    }

    public int missing() {
        return missing;
    }

    /** The material's base texture at most {@code maxSize} pixels a side, or null if it can't be found or read. */
    public Vtf.Image texture(String material, int maxSize) {
        String key = material.toLowerCase(Locale.ROOT).replace('\\', '/') + "@" + maxSize;
        if (cache.containsKey(key)) return cache.get(key);
        Vtf.Image img = null;
        try {
            String base = baseTexture("materials/" + strip(material) + ".vmt", 0);
            byte[] vtf = base == null ? null : file("materials/" + strip(base) + ".vtf");
            if (vtf != null) img = Vtf.decode(vtf, maxSize);
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        if (img == null) missing++;
        else found++;
        cache.put(key, img);
        return img;
    }

    /** How a material's alpha is used: not at all, as a cut-out mask ($alphatest), or blended ($translucent). */
    public enum Blend { OPAQUE, CUTOUT, TRANSLUCENT }

    private static final Pattern TRANSLUCENT = Pattern.compile("\"?\\$translucent\"?\\s+\"?1", Pattern.CASE_INSENSITIVE);
    private static final Pattern ALPHA_TEST = Pattern.compile("\"?\\$alphatest\"?\\s+\"?1", Pattern.CASE_INSENSITIVE);

    /** The material's blend, from its VMT (and what it includes); OPAQUE if it can't be read. */
    public Blend blend(String material) {
        try {
            return blend("materials/" + strip(material) + ".vmt", 0);
        } catch (IOException | RuntimeException e) {
            return Blend.OPAQUE;
        }
    }

    /** The blend in a VMT's text (an include is followed if the text names none). */
    public static Blend blendOf(String vmt) {
        if (TRANSLUCENT.matcher(vmt).find()) return Blend.TRANSLUCENT;
        if (ALPHA_TEST.matcher(vmt).find()) return Blend.CUTOUT;
        return Blend.OPAQUE;
    }

    private Blend blend(String vmtPath, int depth) throws IOException {
        byte[] vmt = file(vmtPath);
        if (vmt == null) return Blend.OPAQUE;
        String text = new String(vmt, StandardCharsets.ISO_8859_1);
        Blend b = blendOf(text);
        Matcher inc = INCLUDE.matcher(text);
        if (b == Blend.OPAQUE && inc.find() && depth < MAX_INCLUDES) return blend(inc.group(1).toLowerCase(Locale.ROOT).replace('\\', '/'), depth + 1);
        return b;
    }

    private String baseTexture(String vmtPath, int depth) throws IOException {
        byte[] vmt = file(vmtPath);
        if (vmt == null) return null;
        String text = new String(vmt, StandardCharsets.ISO_8859_1);
        Matcher m = BASE_TEXTURE.matcher(text);
        if (m.find()) return m.group(1);
        Matcher inc = INCLUDE.matcher(text);
        if (inc.find() && depth < MAX_INCLUDES) return baseTexture(inc.group(1).toLowerCase(Locale.ROOT).replace('\\', '/'), depth + 1);
        return null;
    }

    private byte[] file(String path) throws IOException {
        String p = path.toLowerCase(Locale.ROOT).replace('\\', '/');
        byte[] b = pak.get(p);
        if (b != null) return b;
        for (Vpk v : vpks) {
            b = v.read(p);
            if (b != null) return b;
        }
        return null;
    }

    /** Material names may carry an extension or a leading "materials/". */
    private static String strip(String name) {
        String n = name.toLowerCase(Locale.ROOT).replace('\\', '/');
        if (n.startsWith("materials/")) n = n.substring("materials/".length());
        if (n.endsWith(".vmt") || n.endsWith(".vtf")) n = n.substring(0, n.length() - 4);
        return n;
    }

    /** Reads lump 40 (a zip, stored, deflated or LZMA as Momentum's maps pack it) into memory: its materials only. */
    private void readPak(byte[] bsp) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(bsp).order(ByteOrder.LITTLE_ENDIAN);
        int at = LUMP_TABLE + LUMP_PAKFILE * LUMP_RECORD;
        int ofs = b.getInt(at), len = b.getInt(at + 4);
        if (len <= 0 || ofs < 0 || ofs + len > bsp.length) return;
        Map<String, byte[]> files = net.martipops.surf.core.bsp.PakZip.read(bsp, ofs, len,
            n -> n.toLowerCase(Locale.ROOT).replace('\\', '/').startsWith("materials/"));
        for (var e : files.entrySet()) pak.put(e.getKey().toLowerCase(Locale.ROOT).replace('\\', '/'), e.getValue());
    }
}
