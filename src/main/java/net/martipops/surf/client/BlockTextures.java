package net.martipops.surf.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.martipops.surf.SurfMod;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * Vanilla block textures (core/gen Palette) as repeating textures for generated ramps: read from the game's own
 * resources (so a resource pack's look comes along), one texture each, the first frame of an animated one.
 * Render thread.
 */
final class BlockTextures {
    /** Each texture id's registered texture, or empty if it couldn't be read (not tried again). */
    private static final Map<String, Optional<Identifier>> loaded = new HashMap<>();

    private BlockTextures() {}

    /** The texture for "minecraft:block/stone" and the like, or null if it can't be read. */
    static Identifier texture(String id) {
        return loaded.computeIfAbsent(id, BlockTextures::load).orElse(null);
    }

    private static Optional<Identifier> load(String id) {
        Identifier tex = Identifier.tryParse(id);
        if (tex == null) return Optional.empty();
        Identifier file = Identifier.fromNamespaceAndPath(tex.getNamespace(), "textures/" + tex.getPath() + ".png");
        Minecraft mc = Minecraft.getInstance();
        var res = mc.getResourceManager().getResource(file);
        if (res.isEmpty()) return Optional.empty();
        try (InputStream in = res.get().open(); NativeImage img = NativeImage.read(in)) {
            // An animated texture is a strip of square frames: the first one.
            int size = img.getWidth();
            NativeImage frame = new NativeImage(size, Math.min(size, img.getHeight()), false);
            for (int y = 0; y < frame.getHeight(); y++) for (int x = 0; x < size; x++) frame.setPixel(x, y, img.getPixel(x, y));
            Identifier out = Identifier.fromNamespaceAndPath(SurfMod.ID, "blocktex/" + tex.getNamespace() + "/" + tex.getPath());
            Textures.register(out, () -> SurfMod.ID + " " + id, frame);
            return Optional.of(out);
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.warn("Could not read block texture {}: {}", id, e.toString());
            return Optional.empty();
        }
    }
}
