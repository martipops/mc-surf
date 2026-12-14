package net.martipops.surf.core.gen;

import java.util.List;
import java.util.Locale;

/**
 * The block textures a generated ramp can take, like picking which block to build with. Each entry is a vanilla
 * block texture id ("minecraft:block/stone"); on a brush it's the material "mc:" + id (MATERIAL_PREFIX), drawn from
 * the game's own resources (not a map's private textures).
 */
public final class Palette {
    /** A brush side's material for a block texture starts with this. */
    public static final String MATERIAL_PREFIX = "mc:";
    /** No texture: the ramp is drawn in its colour (the placeholder look). */
    public static final String NONE = "";

    /** The palette, in panel order. */
    public static final List<String> TEXTURES = List.of(
        "minecraft:block/smooth_stone", "minecraft:block/stone", "minecraft:block/stone_bricks", "minecraft:block/polished_andesite",
        "minecraft:block/polished_deepslate", "minecraft:block/deepslate_tiles", "minecraft:block/quartz_block_side",
        "minecraft:block/sandstone_top", "minecraft:block/prismarine_bricks", "minecraft:block/oak_planks", "minecraft:block/spruce_planks",
        "minecraft:block/dark_oak_planks", "minecraft:block/white_concrete", "minecraft:block/light_gray_concrete",
        "minecraft:block/light_blue_concrete", "minecraft:block/blue_concrete", "minecraft:block/red_concrete", "minecraft:block/lime_concrete",
        "minecraft:block/orange_concrete", "minecraft:block/black_concrete", "minecraft:block/glass", "minecraft:block/packed_ice",
        "minecraft:block/copper_block", "minecraft:block/gold_block");

    /** What new ramps from node blocks are built with: native-looking stone. */
    public static final String DEFAULT_BLOCK = "minecraft:block/smooth_stone";

    private Palette() {}

    /** Whether a node may carry this texture (NONE or a palette entry). */
    public static boolean allowed(String texture) {
        return NONE.equals(texture) || TEXTURES.contains(texture);
    }

    /**
     * The texture this many places along the panel's order (NONE first, then TEXTURES), wrapping round; one not in
     * the palette counts as NONE.
     */
    public static String step(String texture, int by) {
        int n = TEXTURES.size() + 1;
        int at = TEXTURES.indexOf(texture) + 1;
        int to = Math.floorMod(at + by, n);
        return to == 0 ? NONE : TEXTURES.get(to - 1);
    }

    /** The material for a texture id. */
    public static String material(String texture) {
        return MATERIAL_PREFIX + texture;
    }

    /** The texture id of a block material, or null if it isn't one. */
    public static String texture(String material) {
        return material != null && material.startsWith(MATERIAL_PREFIX) ? material.substring(MATERIAL_PREFIX.length()) : null;
    }

    /** A short name: "minecraft:block/stone_bricks" is "stone bricks"; NONE is "colour". */
    public static String name(String texture) {
        if (NONE.equals(texture)) return "colour";
        String s = texture.substring(texture.lastIndexOf('/') + 1).replace('_', ' ');
        return s.endsWith(" side") || s.endsWith(" top") ? s.substring(0, s.lastIndexOf(' ')) : s.toLowerCase(Locale.ROOT);
    }

    /** A texture by its short name or id (as typed in a command), or null. */
    public static String byName(String name) {
        String n = name.toLowerCase(Locale.ROOT).replace('_', ' ');
        if (n.equals("colour") || n.equals("color") || n.equals("none")) return NONE;
        for (String t : TEXTURES) if (t.equals(name) || name(t).equals(n)) return t;
        return null;
    }
}
