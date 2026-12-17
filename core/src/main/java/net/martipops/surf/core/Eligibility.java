package net.martipops.surf.core;

/**
 * What else is inside a saved map's play volume (plan I1, ranked eligibility): world blocks with collision, other
 * brushes and other zones. Isolation makes them harmless to a run, which passes through them, but walking through a
 * block you can see is confusing, so the count is said at placement and on finishes. A server with
 * isolatedSolids=refuse (Rules.refuseIsolatedSolids) doesn't rank the map while any are there. blocks counts loaded
 * chunks only: an unloaded one can't matter to an isolated run.
 */
public record Eligibility(int blocks, int brushes, int zones) {
    public static final Eligibility NONE = new Eligibility(0, 0, 0);

    public int total() {
        return blocks + brushes + zones;
    }

    /** "14 blocks and 1 other brush inside are passable on runs", or "nothing else is inside". */
    public String note() {
        if (total() == 0) return "nothing else is inside it";
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (blocks > 0) parts.add(count(blocks, "block", "blocks"));
        if (brushes > 0) parts.add(count(brushes, "other brush", "other brushes"));
        if (zones > 0) parts.add(count(zones, "other zone", "other zones"));
        String what = parts.size() == 1 ? parts.get(0)
            : String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
        return what + " inside " + (total() == 1 ? "is" : "are") + " passable on its runs";
    }

    /** Why the map can't rank under these rules (isolatedSolids=refuse and anything inside), or null. */
    public String refusal(Rules rules) {
        if (!rules.refuseIsolatedSolids() || total() == 0) return null;
        return note().replace(" passable on its runs", "") + ", and this server ranks a map only with nothing else inside ("
            + Rules.ISOLATED_SOLIDS + "=" + Rules.SOLIDS_REFUSE + ")";
    }

    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
