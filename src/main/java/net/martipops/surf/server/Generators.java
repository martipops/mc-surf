package net.martipops.surf.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * The generator graph of each dimension (core/gen), and the ramps it makes. The graph is what's saved
 * (`<dim>.graph.json`); its ramps are brushes in GROUP, left out of the saved brushes and made again from the graph
 * on load, so a newer generator rebuilds old ramps. A change regenerates only the links it touches.
 */
public final class Generators {
    /** The brush group of generated ramps: not a loaded map (those are 1 up), not hand-built (0). */
    public static final int GROUP = -1;
    static final String FILE = ".graph.json";

    private static final Map<ResourceKey<Level>, Graph> graphs = new HashMap<>();
    /** The brush ids each link's ramp has now. */
    private static final Map<ResourceKey<Level>, Map<Graph.Link, long[]>> made = new HashMap<>();
    /** Each link's ramp surface per texture (RampCost.areas), kept as it's made: survival's cost reads it. */
    private static final Map<ResourceKey<Level>, Map<Graph.Link, Map<String, Double>>> surfaces = new HashMap<>();
    private static final Set<ResourceKey<Level>> dirty = new HashSet<>();
    private static final Map<ResourceKey<Level>, Long> versions = new HashMap<>();
    /**
     * Links in the graph whose ramps aren't made: making them would go past the dimension's budget (a save or an undo
     * past it; build keeps the graph and makes what fits). Tried again whenever ramps are made.
     */
    private static final Map<ResourceKey<Level>, Set<Graph.Link>> held = new HashMap<>();

    private Generators() {}

    static void clearAll() {
        graphs.clear();
        made.clear();
        surfaces.clear();
        dirty.clear();
        versions.clear();
        held.clear();
    }

    public static Graph graph(ResourceKey<Level> dim) {
        return graphs.computeIfAbsent(dim, d -> new Graph());
    }

    /** Reads the saved graph (after the brushes): drops any saved generated brushes, then makes every ramp. */
    static void load(ServerLevel level) {
        ResourceKey<Level> dim = level.dimension();
        long[] stale = ServerSurf.brushes(dim).all().stream().filter(b -> b.group == GROUP).mapToLong(b -> b.id).toArray();
        if (stale.length > 0) ServerSurf.remove(level, stale);
        Path f = ServerSurf.file(dim, FILE);
        if (!Files.isRegularFile(f)) return;
        try {
            Graph g = Graph.decode(Files.readString(f, StandardCharsets.UTF_8));
            graphs.put(dim, g);
            build(level, new HashSet<>(g.links()));
            Builder.changed(dim);
            SurfMod.LOG.info("Generator graph for {}: {} nodes, {} ramps", dim.identifier(), g.nodes().size(), g.links().size());
            String note = heldNote(dim);
            if (note != null) SurfMod.LOG.warn("Generator graph for {}: {}", dim.identifier(), note);
        } catch (IOException | IllegalArgumentException e) {
            SurfMod.LOG.error("Could not read the generator graph {}: {}", f, e.getMessage());
        }
    }

    static void saveAll() {
        for (ResourceKey<Level> dim : new ArrayList<>(dirty)) {
            try {
                ServerSurf.write(ServerSurf.file(dim, FILE), graph(dim).encode().getBytes(StandardCharsets.UTF_8));
                dirty.remove(dim);
            } catch (IOException e) {
                SurfMod.LOG.error("Could not save the generator graph for {}: {}", dim.identifier(), e.toString());
            }
        }
    }

    /** Why the last change was refused (past the brush budget), or null: whoever reports it takes it. */
    private static String refusal;

    /** Why the last change was refused, or null; cleared (one change, one report). */
    public static String takeRefusal() {
        String r = refusal;
        refusal = null;
        return r;
    }

    /**
     * Null if making these links again keeps every ramp and the dimension within the brush budget
     * (Generator.MAX_BRUSHES_PER_LINK, MAX_BRUSHES_PER_WORLD), else why not. Worked out before making anything: each
     * remade link's most brushes (Generator.brushBound), the others' as made.
     */
    private static String overBudget(ResourceKey<Level> dim, Graph g, Set<Graph.Link> redo) {
        return net.martipops.surf.core.gen.Budget.refusal(g, made.getOrDefault(dim, Map.of()), redo);
    }

    /**
     * Adds a node, or changes the one with its id; the ramps it touches are made again. False (nothing changed, the
     * reason in takeRefusal) if that would go past the brush budget.
     */
    public static boolean put(ServerLevel level, Node n) {
        Graph g = graph(level.dimension());
        Node old = g.node(n.id());
        Set<Graph.Link> before = old == null ? Set.of() : g.touching(n.id());
        g.put(n);
        Set<Graph.Link> redo = new HashSet<>(before);
        redo.addAll(g.touching(n.id()));
        List<Node> shared = old != null && !sameRing(old, n) ? shareRing(g, n, redo) : List.of();
        String why = overBudget(level.dimension(), g, redo);
        if (why != null) {
            for (Node m : shared) g.put(m);
            if (old == null) g.remove(n.id());
            else g.put(old);
            refusal = why;
            return false;
        }
        remake(level, redo);
        return true;
    }

    /**
     * Whether two points have the same pipe ring: type, panels, slot, a drawn section, and a quarter-pipe's side (a
     * ramp's: none).
     */
    private static boolean sameRing(Node a, Node b) {
        net.martipops.surf.core.gen.Profile p = a.profile(), q = b.profile();
        if (!p.pipe() && !q.pipe()) return true;
        return p.type() == q.type() && p.panels() == q.panels() && p.slot() == q.slot() && java.util.Objects.equals(p.section(), q.section())
            && (p.type() != net.martipops.surf.core.gen.Profile.Type.QUARTER_PIPE || a.sides() == b.sides());
    }

    /**
     * A pipe's ring is its whole ramp's (Generator.ringNode builds a joined run on its first point's): so the screen
     * shows what's built, every pipe point linked to from, however far along, takes from's ring (keeping its own
     * wall). Ramp points keep theirs (a ramp may run into a pipe; one point made a ramp doesn't make the rest). Their
     * ramps join redo. Returns the points as they were, to put back if the change is refused.
     */
    private static List<Node> shareRing(Graph g, Node from, Set<Graph.Link> redo) {
        List<Node> was = new ArrayList<>();
        if (!from.profile().pipe()) return was;
        java.util.Deque<Long> todo = new java.util.ArrayDeque<>(List.of(from.id()));
        Set<Long> seen = new HashSet<>();
        while (!todo.isEmpty()) {
            long id = todo.pop();
            if (!seen.add(id)) continue;
            Node m = g.node(id);
            if (id != from.id() && m.profile().pipe() && !sameRing(m, from)) {
                Node to = m.withProfile(from.profile().withWall(m.profile().wall()));
                if (from.profile().type() == net.martipops.surf.core.gen.Profile.Type.QUARTER_PIPE) to = to.withSides(from.sides());
                was.add(m);
                g.put(to);
                redo.addAll(g.touching(id));
            }
            // A ramp point ends the pipe: what's past it is another pipe, with its own ring.
            if (!m.profile().pipe()) continue;
            for (Graph.Link l : g.into(id)) todo.push(l.from());
            for (Graph.Link l : g.outOf(id)) todo.push(l.to());
        }
        return was;
    }

    /**
     * Removes a node and its ramps; the ramps next to it (their joints) are made again. False (nothing changed, the
     * reason in takeRefusal) if that would go past the brush budget: a neighbour no longer joined can take more pieces.
     */
    public static boolean remove(ServerLevel level, long id) {
        Graph g = graph(level.dimension());
        if (g.node(id) == null) return false;
        Set<Graph.Link> touching = g.touching(id);
        String before = g.encode();
        g.remove(id);
        return commit(level, g, touching, before);
    }

    /**
     * The change is made in g (redo: the links it touched); g as it was is encoded in before. Within the budget its
     * ramps are made again; past it the graph goes back to before (nothing was made) and the reason to takeRefusal.
     * For changes with no simpler undo (a link or node gone: putting it back must keep the links' order, which picks
     * the joint pairs).
     */
    private static boolean commit(ServerLevel level, Graph g, Set<Graph.Link> redo, String before) {
        String why = overBudget(level.dimension(), g, redo);
        if (why != null) {
            graphs.put(level.dimension(), Graph.decode(before));
            refusal = why;
            return false;
        }
        remake(level, redo);
        return true;
    }

    /** Links two nodes: a ramp forms from one to the other (the neighbours' joints are made again). */
    public static boolean link(ServerLevel level, long from, long to) {
        Graph g = graph(level.dimension());
        if (!g.link(from, to)) return false;
        Set<Graph.Link> redo = new HashSet<>(g.touching(from));
        redo.addAll(g.touching(to));
        // Joining two ramps: the one linked onto takes the ring of the one it's linked from.
        List<Node> shared = shareRing(g, g.node(from), redo);
        String why = overBudget(level.dimension(), g, redo);
        if (why != null) {
            for (Node m : shared) g.put(m);
            g.unlink(from, to);
            refusal = why;
            return false;
        }
        remake(level, redo);
        return true;
    }

    /**
     * Gives a link its own segment (null: it follows its first node again); its ramp and the joints next to it are
     * made again. False if there's no such link.
     */
    public static boolean setSegment(ServerLevel level, Graph.Link l, Graph.Segment s) {
        Graph g = graph(level.dimension());
        if (!g.links().contains(l)) return false;
        Graph.Segment old = g.ownSegment(l) ? g.segment(l) : null;
        g.setSegment(l, s);
        Set<Graph.Link> redo = new HashSet<>(g.touching(l.from()));
        redo.addAll(g.touching(l.to()));
        String why = overBudget(level.dimension(), g, redo);
        if (why != null) {
            g.setSegment(l, old);
            refusal = why;
            return false;
        }
        remake(level, redo);
        return true;
    }

    /**
     * Unlinks two nodes; the ramps next to the link are made again. False if they weren't linked, or (nothing
     * changed, the reason in takeRefusal) if that would go past the brush budget: a branch's other ramps, no longer
     * paired, can take far more pieces.
     */
    public static boolean unlink(ServerLevel level, long a, long b) {
        Graph g = graph(level.dimension());
        Set<Graph.Link> redo = new HashSet<>(g.touching(a));
        redo.addAll(g.touching(b));
        String before = g.encode();
        if (!g.unlink(a, b)) return false;
        return commit(level, g, redo, before);
    }

    /** Every node and ramp in this dimension goes (the brushes too, unless the caller removes them itself). */
    static void clear(ServerLevel level, boolean brushesGoneToo) {
        ResourceKey<Level> dim = level.dimension();
        if (!brushesGoneToo) {
            for (long[] ids : made.getOrDefault(dim, Map.of()).values()) ServerSurf.remove(level, ids);
        }
        made.remove(dim);
        surfaces.remove(dim);
        held.remove(dim);
        if (graphs.remove(dim) != null) dirty.add(dim);
        versions.merge(dim, 1L, Long::sum);
        Builder.changed(dim);
    }

    /** Every ramp's surface in this dimension, per texture (square blocks). */
    public static Map<String, Double> surface(ResourceKey<Level> dim) {
        Map<String, Double> out = new HashMap<>();
        for (Map<String, Double> a : surfaces.getOrDefault(dim, Map.of()).values()) net.martipops.surf.core.gen.RampCost.add(out, a);
        return out;
    }

    /** How many times this dimension's graph has changed (undo checks nobody else built in between). */
    public static long version(ResourceKey<Level> dim) {
        return versions.getOrDefault(dim, 0L);
    }

    /**
     * Puts a whole graph in place of this dimension's (undo and redo): every ramp is taken down and made again, as
     * far as the budget goes (a graph past it is kept, the rest held: heldNote, also in takeRefusal).
     */
    static void replace(ServerLevel level, Graph g) {
        ResourceKey<Level> dim = level.dimension();
        for (long[] ids : made.getOrDefault(dim, Map.of()).values()) ServerSurf.remove(level, ids);
        made.remove(dim);
        surfaces.remove(dim);
        held.remove(dim);
        graphs.put(dim, g);
        remake(level, new HashSet<>(g.links()));
        String note = heldNote(dim);
        if (note != null) refusal = note;
    }

    /**
     * Null if every link's ramp is made, else how many aren't and why (a drawn shape refused, or the graph past the
     * dimension's budget).
     */
    public static String heldNote(ResourceKey<Level> dim) {
        return net.martipops.surf.core.gen.Budget.heldNote(graph(dim), held.getOrDefault(dim, Set.of()));
    }

    /** How many brushes the dimension's ramps have now (of Generator.MAX_BRUSHES_PER_WORLD). */
    public static long madeCount(ResourceKey<Level> dim) {
        long n = 0;
        for (long[] ids : made.getOrDefault(dim, Map.of()).values()) n += ids.length;
        return n;
    }

    /** How many links' ramps aren't made (past the dimension's budget). */
    public static int heldCount(ResourceKey<Level> dim) {
        return held.getOrDefault(dim, Set.of()).size();
    }

    /** Takes down each link's old ramp and, for links still in the graph, makes it again (build). */
    private static void remake(ServerLevel level, Set<Graph.Link> links) {
        ResourceKey<Level> dim = level.dimension();
        versions.merge(dim, 1L, Long::sum);
        Builder.changed(dim);
        Map<Graph.Link, long[]> m = made.computeIfAbsent(dim, d -> new HashMap<>());
        for (Graph.Link l : links) {
            long[] old = m.remove(l);
            if (old != null) ServerSurf.remove(level, old);
            surfaces.computeIfAbsent(dim, d -> new HashMap<>()).remove(l);
        }
        build(level, links);
        dirty.add(dim);
    }

    /**
     * The one place ramps are made (Budget.build), so the dimension's budget holds whatever changed the graph (an
     * edit, an undo, a load): what fits is made, the rest held.
     */
    private static void build(ServerLevel level, Set<Graph.Link> links) {
        ResourceKey<Level> dim = level.dimension();
        net.martipops.surf.core.gen.Budget.build(graph(dim), made.computeIfAbsent(dim, d -> new HashMap<>()), links,
            held.computeIfAbsent(dim, d -> new HashSet<>()), l -> make(level, l));
    }

    /** Makes one link's ramp (only through build): its brush ids. */
    private static long[] make(ServerLevel level, Graph.Link l) {
        Graph g = graph(level.dimension());
        List<Brush> ramp = net.martipops.surf.core.gen.Generator.ramp(g, l);
        List<Brush> added = ServerSurf.add(level, null, ramp, GROUP);
        surfaces.computeIfAbsent(level.dimension(), d -> new HashMap<>())
            .put(l, net.martipops.surf.core.gen.RampCost.areas(ramp, g.node(l.from()).profile().pipe()));
        return added.stream().mapToLong(b -> b.id).toArray();
    }
}
