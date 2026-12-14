package net.martipops.surf.core.gen;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The brush budget every graph change keeps to (the host's Generators): at most Generator.MAX_BRUSHES_PER_LINK
 * brushes a link, Generator.MAX_BRUSHES_PER_WORLD a dimension. Two halves: an edit is checked before anything is
 * made (refusal) and refused past it; ramps are only ever made through build, which makes what fits and holds the
 * rest (a save or an undo past the budget keeps its graph).
 */
public final class Budget {
    private Budget() {}

    /**
     * Null if making these links again (redo) keeps every ramp and the dimension within the budget, else why not:
     * each redo link's most brushes (Generator.brushBound), every other made link's count as made.
     */
    public static String refusal(Graph g, Map<Graph.Link, long[]> made, Set<Graph.Link> redo) {
        long total = 0;
        for (var e : made.entrySet()) if (!redo.contains(e.getKey())) total += e.getValue().length;
        for (Graph.Link l : redo) {
            if (!g.links().contains(l)) continue;
            String shape = Generator.shapeRefusal(g, l);
            if (shape != null) return shape;
            long n = Generator.brushBound(g, l);
            if (n > Generator.MAX_BRUSHES_PER_LINK) {
                return String.format(Locale.ROOT, "Too fine: that ramp would take up to %d pieces, at most %d (fewer panels or pieces, or less turn)",
                    n, Generator.MAX_BRUSHES_PER_LINK);
            }
            total += n;
        }
        if (total > Generator.MAX_BRUSHES_PER_WORLD) {
            return String.format(Locale.ROOT, "Too much here: the ramps would take up to %d pieces, at most %d in a dimension", total,
                Generator.MAX_BRUSHES_PER_WORLD);
        }
        return null;
    }

    /**
     * Makes, in the graph's order, these links' ramps (not made yet) and then any held ones, while the brushes made so
     * far plus the next ramp's most (brushBound, at most a link's cap: ramp() cuts a link down to it) stay within the
     * dimension's budget; make makes one and returns its brush ids, which go in made. What doesn't fit goes in held
     * (held links no longer in the graph leave it). These links first: an edit checked by refusal against what's made
     * always fits, and a held ramp only takes the room left over.
     * <p>A link whose shape refusal turns it down (Generator.shapeRefusal: a drawn pipe squashed or folding over
     * itself) is held too, never made: a saved graph, an undo or a replaced one goes through here without refusal,
     * and is kept as it is (heldNote says which and why). The check is on the steps the link is made with.
     */
    public static void build(Graph g, Map<Graph.Link, long[]> made, Set<Graph.Link> links, Set<Graph.Link> held,
                             Function<Graph.Link, long[]> make) {
        held.retainAll(new HashSet<>(g.links()));
        long total = 0;
        for (long[] ids : made.values()) total += ids.length;
        for (boolean heldPass : new boolean[] {false, true}) {
            for (Graph.Link l : g.links()) {
                if (made.containsKey(l) || (heldPass ? !held.contains(l) : !links.contains(l))) continue;
                if (Generator.shapeRefusal(g, l) != null) {
                    held.add(l);
                    continue;
                }
                long most = Math.min(Generator.brushBound(g, l), Generator.MAX_BRUSHES_PER_LINK);
                if (total + most > Generator.MAX_BRUSHES_PER_WORLD) {
                    held.add(l);
                    continue;
                }
                held.remove(l);
                long[] ids = make.apply(l);
                made.put(l, ids);
                total += ids.length;
            }
        }
    }

    /** Null if no ramp is held, else how many aren't built and why (all of them past the dimension's budget). */
    public static String heldNote(int held) {
        if (held == 0) return null;
        return String.format(Locale.ROOT, "%d ramp%s not built: past the most pieces in a dimension (%d). The points are kept; take"
            + " some ramps away and they're built", held, held == 1 ? "" : "s", Generator.MAX_BRUSHES_PER_WORLD);
    }

    /**
     * Null if no ramp is held, else why each kind isn't built: the shapes refused (the first's words and ramp, and
     * how many), then those past the dimension's budget.
     */
    public static String heldNote(Graph g, Set<Graph.Link> held) {
        int shaped = 0;
        String first = null;
        for (Graph.Link l : g.links()) {
            if (!held.contains(l)) continue;
            String why = Generator.shapeRefusal(g, l);
            if (why == null) continue;
            if (shaped++ == 0) first = String.format(Locale.ROOT, "the ramp from %d to %d: %s", l.from(), l.to(), why);
        }
        String budget = heldNote(held.size() - shaped);
        if (shaped == 0) return budget;
        String shape = shaped == 1 ? "1 ramp not built, " + first
            : String.format(Locale.ROOT, "%d ramps not built for their shape, first %s", shaped, first);
        shape += ". The points are kept; change them and it's built";
        return budget == null ? shape : shape + ". " + budget;
    }
}
