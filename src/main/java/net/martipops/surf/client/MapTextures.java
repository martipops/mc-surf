package net.martipops.surf.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.tex.TextureLibrary;
import net.martipops.surf.core.tex.Vtf;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * An imported map's own textures, where this computer has the game files (proof of concept, private use): the
 * materials the brushes name are looked up in the maps' pakfiles (the local {@code mcsurf/maps}) and the CS:S
 * VPKs in the usual Steam folders, decoded off the render thread to at most {@link #SIZE} pixels a side, and
 * registered as one repeating texture each. Nothing is written to disk and nothing is sent anywhere; without the
 * files, faces keep their average colours.
 */
final class MapTextures {
    /** Pixels a side at most: a 512-unit texture covers 12.8 blocks at 1/40 scale, so about 10 pixels a block. */
    static final int SIZE = 128;
    private static final List<String> STEAM_COMMON = List.of(
        ".local/share/Steam/steamapps/common", ".steam/steam/steamapps/common", ".var/app/com.valvesoftware.Steam/.local/share/Steam/steamapps/common");
    private static final List<String> WINDOWS_COMMON = List.of("C:/Program Files (x86)/Steam/steamapps/common", "C:/Program Files/Steam/steamapps/common");
    /** The VPKs searched, in order, under the CS:S install. */
    private static final List<String> VPKS = List.of("cstrike/cstrike_pak_dir.vpk", "hl2/hl2_textures_dir.vpk", "hl2/hl2_misc_dir.vpk");
    private static final String CSS = "Counter-Strike Source";

    private static TextureLibrary library;
    private static boolean libraryTried;
    /** A system property: true reads no CS:S install or map pakfile (recordings for the public, scripts/media.sh). */
    static final String NO_GAME_TEXTURES = "mcsurf.textures.none";
    private static CompletableFuture<Map<String, Decoded>> pending;
    private static final Map<String, Identifier> ready = new HashMap<>();
    /** Each loaded material's blend, and the alpha its faces are drawn with (glass with no alpha in its image). */
    private static final Map<String, TextureLibrary.Blend> blends = new HashMap<>();
    private static final Map<String, Integer> alphas = new HashMap<>();
    /** The alpha of glass drawn without a texture, or with one that has no alpha of its own. */
    static final int GLASS_ALPHA = 0x70;
    private static final int OPAQUE_ALPHA = 0xFF;
    private static final String GLASS = "glass";

    private record Decoded(Vtf.Image image, TextureLibrary.Blend blend) {}

    /**
     * How the material's faces blend: from its VMT once its texture is loaded, else glass by its name (a map's
     * glass without the game files), else opaque.
     */
    static TextureLibrary.Blend blend(String material) {
        String key = material.toLowerCase(Locale.ROOT);
        TextureLibrary.Blend b = blends.get(key);
        if (b != null) return b;
        return key.contains(GLASS) ? TextureLibrary.Blend.TRANSLUCENT : TextureLibrary.Blend.OPAQUE;
    }

    /** The alpha the material's faces are drawn with (0xFF: the texture's own). */
    static int alpha(String material, boolean textured) {
        String key = material.toLowerCase(Locale.ROOT);
        // A block texture (glass) carries its own alpha.
        if (textured && net.martipops.surf.core.gen.Palette.texture(material) != null) return OPAQUE_ALPHA;
        if (blend(key) != TextureLibrary.Blend.TRANSLUCENT) return OPAQUE_ALPHA;
        return textured ? alphas.getOrDefault(key, GLASS_ALPHA) : GLASS_ALPHA;
    }
    /** Materials asked for and not found (or being decoded): not asked again. */
    private static final Set<String> asked = new HashSet<>();
    private static int version;

    private MapTextures() {}

    /** Bumped when textures arrive, so meshes that use them are rebuilt. */
    static int version() {
        poll();
        return version;
    }

    /** The material's texture if it's loaded, else null (it is then requested, once). */
    static Identifier texture(String material) {
        String block = net.martipops.surf.core.gen.Palette.texture(material);
        if (block != null) return BlockTextures.texture(block);
        String key = material.toLowerCase(Locale.ROOT);
        Identifier id = ready.get(key);
        if (id == null && asked.add(key)) want.add(key);
        return id;
    }

    private static final Set<String> want = new HashSet<>();

    /** Starts decoding what was asked for since the last call, and registers what finished. Render thread. */
    private static void poll() {
        if (pending != null && pending.isDone()) {
            Map<String, Decoded> got = pending.getNow(Map.of());
            pending = null;
            for (var e : got.entrySet()) {
                blends.put(e.getKey(), e.getValue().blend());
                ready.put(e.getKey(), register(e.getKey(), e.getValue()));
            }
            if (!got.isEmpty()) version++;
        }
        if (pending == null && !want.isEmpty()) {
            List<String> batch = new ArrayList<>(want);
            want.clear();
            pending = CompletableFuture.supplyAsync(() -> decode(batch));
        }
    }

    private static Map<String, Decoded> decode(List<String> materials) {
        Map<String, Decoded> out = new HashMap<>();
        TextureLibrary lib = library();
        if (lib == null) return out;
        synchronized (MapTextures.class) {
            for (String m : materials) {
                Vtf.Image img = lib.texture(m, SIZE);
                if (img != null) out.put(m, new Decoded(img, lib.blend(m)));
            }
            SurfMod.LOG.info("Map textures: {} of {} decoded ({} found, {} missing so far)", out.size(), materials.size(), lib.found(), lib.missing());
        }
        return out;
    }

    private static synchronized TextureLibrary library() {
        if (libraryTried) return library;
        libraryTried = true;
        if (Boolean.getBoolean(NO_GAME_TEXTURES)) {
            SurfMod.LOG.info("Map textures: off ({})", NO_GAME_TEXTURES);
            return null;
        }
        Path css = null;
        List<Path> roots = new ArrayList<>();
        String home = System.getProperty("user.home");
        for (String c : STEAM_COMMON) roots.add(Path.of(home, c));
        for (String c : WINDOWS_COMMON) roots.add(Path.of(c));
        for (Path r : roots) if (Files.isDirectory(r.resolve(CSS))) { css = r.resolve(CSS); break; }
        List<Path> vpks = new ArrayList<>();
        if (css != null) for (String v : VPKS) if (Files.exists(css.resolve(v))) vpks.add(css.resolve(v));
        List<byte[]> bsps = new ArrayList<>();
        Path maps = Minecraft.getInstance().gameDirectory.toPath().resolve(SurfMod.ID).resolve("maps");
        try (var files = Files.isDirectory(maps) ? Files.list(maps) : java.util.stream.Stream.<Path>empty()) {
            for (Path p : files.filter(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".bsp")).toList()) bsps.add(Files.readAllBytes(p));
        } catch (IOException e) {
            SurfMod.LOG.warn("Map textures: can't read {}: {}", maps, e.toString());
        }
        if (vpks.isEmpty() && bsps.isEmpty()) {
            SurfMod.LOG.info("Map textures: no CS:S install or local maps found; faces keep their colours");
            return null;
        }
        try {
            library = TextureLibrary.open(bsps, vpks);
            SurfMod.LOG.info("Map textures: {} VPK(s) from {}, {} map pakfile(s) ({} files)", vpks.size(), css, bsps.size(), library.pakFiles());
        } catch (IOException e) {
            SurfMod.LOG.warn("Map textures: can't open the game files: {}", e.toString());
        }
        return library;
    }

    /**
     * One repeating texture for the material. Opaque materials drop their alpha (often other data in Source); a
     * translucent or cut-out one keeps it, and translucent glass whose image has none is drawn at GLASS_ALPHA.
     */
    private static Identifier register(String material, Decoded d) {
        Vtf.Image img = d.image();
        boolean keepAlpha = d.blend() != TextureLibrary.Blend.OPAQUE;
        boolean anyAlpha = false;
        NativeImage ni = new NativeImage(img.width(), img.height(), false);
        for (int y = 0; y < img.height(); y++) {
            for (int x = 0; x < img.width(); x++) {
                int argb = img.argb()[y * img.width() + x];
                anyAlpha |= (argb >>> 24) != OPAQUE_ALPHA;
                ni.setPixel(x, y, keepAlpha ? argb : argb | 0xFF000000);
            }
        }
        alphas.put(material, anyAlpha ? OPAQUE_ALPHA : GLASS_ALPHA);
        String path = "maptex/" + Integer.toHexString(material.hashCode()) + "_" + material.replaceAll("[^a-z0-9_./-]", "_");
        Identifier id = Identifier.fromNamespaceAndPath(SurfMod.ID, path);
        Textures.register(id, () -> SurfMod.ID + " " + material, ni);
        return id;
    }
}
