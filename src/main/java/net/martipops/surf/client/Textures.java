package net.martipops.surf.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/** An image made in code, registered as a texture under an id, the same on every version (26.4 has providers). */
public final class Textures {
    private Textures() {}

    /** Registers image as the texture id; the texture manager owns it from here (it may be closed). */
    public static void register(Identifier id, Supplier<String> label, NativeImage image) {
        //? if >=26.4 {
        /*// Uploaded at once; the image isn't kept.
        Minecraft.getInstance().getTextureManager().registerProvider(id, new net.minecraft.client.renderer.texture.ExternalTextureProvider(
            net.minecraft.client.renderer.texture.TextureResources.from2dImage(label, image)));
        image.close();
        *///?} else {
        Minecraft.getInstance().getTextureManager().register(id, new net.minecraft.client.renderer.texture.DynamicTexture(label, image));
        //?}
    }
}
