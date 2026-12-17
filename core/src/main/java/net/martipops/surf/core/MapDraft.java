package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns what was built in a dimension into a saved map (format 2): only content players built goes in, never what an
 * import brought. Engine-free, so the rules are tested here and the server only snapshots and writes.
 * Plan: docs/maps-scale-export-plan.md, M1 and V1.
 *
 * <p>Provenance comes from the server's own groups, never from a file: generated ramps are GENERATED (-1), Ramp Tool
 * shapes and builder zones are Tracks.BUILT (0), and every import, loaded map or API ramp has its own group above 0.
 * Everything is moved by whole blocks so the spawn is at the origin (the map stays on the block grid).
 */
public final class MapDraft {
    /** The brush group of generated ramps (the server's Generators.GROUP). */
    public static final int GENERATED = -1;
    /** A draft's name: lower-case letters, digits, _ and -, at most SurfMap.MAX_NAME. */
    public static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1," + SurfMap.MAX_NAME + "}");

    /**
     * The map, and what was left out: an import's brushes and zones beside the build; the builder's finishes and
     * checkpoints on a track that has no start (a saved map never has one that can't be run); and the builder's resets
     * that aren't aimed at a start the draft has (one aimed at a loaded map's start would carry the map's place out).
     */
    public record Result(SurfMap map, int leftOutBrushes, int leftOutZones, int leftOutNoStart, int leftOutResets) {}

    /** Where a draft's players start: a place and a yaw. */
    public record Spawn(V3 at, float yaw) {}

    /** The builder's main start's reset point, or null if there's no main start among the builder's zones. */
    public static Spawn mainStart(List<Zone> zones) {
        for (Zone z : zones) {
            if (z.group() == Tracks.BUILT && !z.isSaved() && z.kind() == Zone.Kind.START && z.track() == Zone.MAIN) return new Spawn(new V3(z.destX(), z.destY(), z.destZ()), z.yaw());
        }
        return null;
    }

    /** Whether a brush or zone group is authored: generated ramps and the builder's own (an import's is above 0). */
    public static boolean authored(int group) {
        return group == GENERATED || group == Tracks.BUILT;
    }

    private MapDraft() {}

    /** Why a name can't be a draft's, or null if it can. */
    public static String nameRefusal(String name) {
        if (!NAME.matcher(name).matches()) return "a map name is lower-case letters, digits, _ and - (at most " + SurfMap.MAX_NAME + ")";
        if (MapFolder.refusedName(name + SurfMap.EXTENSION)) return MapFolder.refusal(name + SurfMap.EXTENSION);
        return null;
    }

    /**
     * Builds the draft. brushes and zones are everything in the dimension (any group); graphJson is the dimension's
     * graph (Graph.encode, or "" for none); spawn and spawnYaw are where players start. unitsPerBlock is the standard
     * scale for anything built in Minecraft.
     *
     * <p>Brushes go in a canonical order, so the same build saves the same bytes however it came to be: the shapes in
     * the order they were built (a restart keeps it), then the generated pieces sorted by their planes (a restart
     * makes them again from the graph, in another order than the edits did).
     */
    public static Result build(String name, String author, String description, String id, SurfMap.Made made, List<Brush> brushes,
                               List<Zone> zones, String graphJson, V3 spawn, float spawnYaw) {
        V3 o = new V3(-Math.rint(spawn.x), -Math.rint(spawn.y), -Math.rint(spawn.z));
        List<Brush> shapes = new ArrayList<>(), generated = new ArrayList<>();
        int leftBrushes = 0, leftZones = 0, leftNoStart = 0, leftResets = 0;
        for (Brush b : brushes) {
            if (!authored(b.group)) {
                leftBrushes++;
                continue;
            }
            Brush m = SurfMap.moved(b, o).withId(0, 0);
            // Moving keeps planes and colours; a palette block (the only material a saved map keeps) goes back on.
            String material = b.textured() && b.sideTexture(0) != null ? b.sideTexture(0).material() : null;
            if (net.martipops.surf.core.gen.Palette.texture(material) != null) m = m.withMaterial(material).withSolid(b.solid);
            (b.group == GENERATED ? generated : shapes).add(m);
        }
        generated.sort(MapDraft::byPlanes);
        List<Brush> bs = new ArrayList<>(shapes);
        bs.addAll(generated);
        List<String> from = new ArrayList<>();
        for (int i = 0; i < bs.size(); i++) from.add(i < shapes.size() ? SurfMap.FROM_SHAPE : SurfMap.FROM_GRAPH);
        java.util.Set<Integer> started = new java.util.HashSet<>();
        List<Zone> starts = new ArrayList<>();
        for (Zone z : zones) {
            if (z.group() == Tracks.BUILT && !z.isSaved() && z.kind() == Zone.Kind.START) {
                started.add(z.track());
                starts.add(z);
            }
        }
        List<Zone> zs = new ArrayList<>();
        for (Zone z : zones) {
            if (z.group() != Tracks.BUILT || z.isSaved()) { // a saved map's zone is never the builder's, whatever its group
                leftZones++;
                continue;
            }
            boolean timer = z.kind() == Zone.Kind.END || z.kind() == Zone.Kind.CHECKPOINT;
            if (timer && !started.contains(z.track())) {
                leftNoStart++;
                continue;
            }
            // A reset is made aimed at a start, its destination copied from the start's (and moved with it): one whose
            // destination is no start's in the draft was aimed at a loaded map's start, or at one since gone.
            if (z.kind() == Zone.Kind.TELEPORT && starts.stream().noneMatch(s -> sameDestination(s, z))) {
                leftResets++;
                continue;
            }
            zs.add(SurfMap.moved(z, o, 0));
        }
        String graph = "";
        if (!graphJson.isEmpty()) {
            net.martipops.surf.core.gen.Graph g = net.martipops.surf.core.gen.Graph.decode(graphJson);
            if (!g.nodes().isEmpty()) graph = moved(graphJson, o);
        }
        SurfMap plain = new SurfMap(name, author, description, spawn.add(o), spawnYaw, bs, zs, List.of());
        SurfMap.Saved saved = new SurfMap.Saved(id, SurfMap.STANDARD_UNITS_PER_BLOCK, made, from, List.of(), 0, "", graph, "", "");
        return new Result(plain.withSaved(saved), leftBrushes, leftZones, leftNoStart, leftResets);
    }

    /** Exactly the same destination and yaw: a reset's are a copy of its start's. */
    private static boolean sameDestination(Zone start, Zone reset) {
        return start.destX() == reset.destX() && start.destY() == reset.destY() && start.destZ() == reset.destZ() && start.yaw() == reset.yaw();
    }

    /** Brushes by their planes, then solidity and colour: a total order on what's saved. */
    private static int byPlanes(Brush a, Brush b) {
        int c = java.util.Arrays.compare(a.sides, b.sides);
        if (c != 0) return c;
        c = Boolean.compare(a.solid, b.solid);
        return c != 0 ? c : Integer.compare(a.color, b.color);
    }

    /** A graph's JSON with every node moved by o (a node's "at" is its only position). */
    @SuppressWarnings("unchecked")
    static String moved(String graphJson, V3 o) {
        Map<String, Object> g = (Map<String, Object>) Json.parse(graphJson);
        for (Object n : (List<Object>) g.getOrDefault("nodes", List.of())) {
            Map<String, Object> node = (Map<String, Object>) n;
            List<Object> at = (List<Object>) node.get("at");
            node.put("at", List.of((Double) at.get(0) + o.x, (Double) at.get(1) + o.y, (Double) at.get(2) + o.z));
        }
        return net.martipops.surf.core.gen.Graph.decode(Json.write(g)).encode();
    }
}
