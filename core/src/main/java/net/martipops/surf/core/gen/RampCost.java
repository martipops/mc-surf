package net.martipops.surf.core.gen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.V3;

/**
 * What a ramp's surface costs in survival (builder plan D11): one block of its texture per AREA_PER_ITEM square
 * blocks of drawn surface (not the underside), rounded up per block kind over all the ramps of the dimension. Colour-only ramps cost nothing.
 * Engine-free: textures and items are ids ("minecraft:block/stone_bricks" costs "minecraft:stone_bricks").
 */
public final class RampCost {
    /** Square blocks of ramp surface one block item covers. */
    public static final double AREA_PER_ITEM = 4;
    /** Texture names that aren't their block's: the part of the name to drop (quartz_block_side is quartz_block). */
    private static final List<String> FACE_SUFFIXES = List.of("_side", "_top", "_bottom", "_front", "_end");
    private static final String BLOCK_PATH = "block/";
    /** A face whose normal points down more than this (the underside) isn't surface: nobody sees or surfs it. */
    private static final double DOWN = 0.7;
    /** Below this a surface is nothing (rounding). */
    private static final double TINY = 1e-6;

    private RampCost() {}

    /** Drawn surface area of a ramp's brushes (not its underside), as areas(brushes, false). */
    public static Map<String, Double> areas(List<Brush> brushes) {
        return areas(brushes, false);
    }

    /**
     * Drawn surface area (square blocks) of one ramp's brushes per texture id; faces with no block texture don't
     * count. Only the outside: a face two brushes share (the same corners) is inside it, where the pieces meet, so
     * cutting a ramp finer costs nothing more. A ramp's underside (faces pointing down) is free, nobody sees or surfs
     * it; withUnderside counts it too (a pipe: a tube's roof is surfed from below).
     */
    public static Map<String, Double> areas(List<Brush> brushes, boolean withUnderside) {
        Map<String, Integer> faces = new HashMap<>();
        for (Brush b : brushes) for (Brush.Face f : b.faces()) faces.merge(key(f.points()), 1, Integer::sum);
        Map<String, Double> out = new HashMap<>();
        for (Brush b : brushes) {
            for (Brush.Face f : b.faces()) {
                if (!f.drawn() || f.texture() == null || !withUnderside && f.normal().y < -DOWN) continue;
                if (faces.get(key(f.points())) > 1) continue;
                String tex = Palette.texture(f.texture().material());
                if (tex == null) continue;
                out.merge(tex, area(f.points()), Double::sum);
            }
        }
        return out;
    }

    /** Every ramp of the graph's surface, as areas does (a pipe's with its underside). */
    public static Map<String, Double> areas(Graph g) {
        Map<String, Double> out = new HashMap<>();
        for (Graph.Link l : g.links()) add(out, areas(Generator.ramp(g, l), g.node(l.from()).profile().pipe()));
        return out;
    }

    /** Corners nearer than this (blocks) are the same corner when matching faces. */
    private static final double SAME_CORNER = 1e-5;

    /** A face's corners, rounded and sorted: two brushes' faces with the same key are one face seen from both sides. */
    private static String key(List<V3> pts) {
        List<String> corners = new java.util.ArrayList<>(pts.size());
        for (V3 p : pts) {
            corners.add(Math.round(p.x / SAME_CORNER) + "," + Math.round(p.y / SAME_CORNER) + "," + Math.round(p.z / SAME_CORNER));
        }
        java.util.Collections.sort(corners);
        return String.join(";", corners);
    }

    /** Adds b's areas into a. */
    public static void add(Map<String, Double> a, Map<String, Double> b) {
        b.forEach((k, v) -> a.merge(k, v, Double::sum));
    }

    /** The items these areas cost: block item id to count (a block kind with no surface isn't listed). */
    public static Map<String, Integer> items(Map<String, Double> areas) {
        Map<String, Integer> out = new TreeMap<>();
        areas.forEach((tex, area) -> {
            if (area > TINY) out.merge(blockItem(tex), (int) Math.ceil(area / AREA_PER_ITEM - TINY), Integer::sum);
        });
        return out;
    }

    /** How many more of each item after costs than before (negative: fewer, a refund). */
    public static Map<String, Integer> change(Map<String, Double> before, Map<String, Double> after) {
        Map<String, Integer> out = new TreeMap<>(items(after));
        items(before).forEach((k, v) -> out.merge(k, -v, Integer::sum));
        out.values().removeIf(v -> v == 0);
        return out;
    }

    /** The block item of a block texture: "minecraft:block/quartz_block_side" is "minecraft:quartz_block". */
    public static String blockItem(String texture) {
        int colon = texture.indexOf(':');
        String ns = colon < 0 ? "minecraft" : texture.substring(0, colon);
        String path = colon < 0 ? texture : texture.substring(colon + 1);
        if (path.startsWith(BLOCK_PATH)) path = path.substring(BLOCK_PATH.length());
        for (String s : FACE_SUFFIXES) {
            if (path.endsWith(s)) {
                path = path.substring(0, path.length() - s.length());
                break;
            }
        }
        return ns + ":" + path;
    }

    /** A planar polygon's area (Newell's method). */
    static double area(List<V3> pts) {
        V3 sum = V3.ZERO;
        for (int i = 0; i < pts.size(); i++) sum = sum.add(pts.get(i).cross(pts.get((i + 1) % pts.size())));
        return sum.length() / 2;
    }
}
