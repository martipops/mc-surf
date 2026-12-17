package net.martipops.surf.server;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.martipops.surf.NodeBlock;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.Palette;
import net.martipops.surf.core.gen.Placement;
import net.martipops.surf.core.gen.RampCost;
import net.martipops.surf.net.SurfNet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The ramp builder on the server (docs/builder-plan.md, step 1). Points are data in the generator graph, not blocks:
 * a node item places one where Placement says (on a block, or in the air at the player's build distance), linked from
 * the player's selected point. Clicking a point selects it (sneak: links or unlinks it with the selected one);
 * breaking one lets its neighbours join up. Every change can be undone. Players in a dimension are sent what build
 * view draws whenever its graph changes.
 */
public final class Builder {
    /** Undo steps kept per player. */
    public static final int UNDO_STEPS = 50;
    /** How far apart a new point and the selected one can be and still link (blocks): survival, creative. */
    public static final double LINK_REACH = 64, CREATIVE_LINK_REACH = 256;
    /** How far away a point can be picked or broken. */
    public static final double PICK_REACH = Placement.PICK_REACH;
    /** Two points this close are the same place. */
    private static final double SAME = 1e-6;

    /** A graph as it was before one change, in its dimension. */
    /** One undo step: the graph before a point change, or (graph null) the builder zones before a zone change. */
    private record Step(ResourceKey<Level> dim, String graph, byte[] zones) {
        Step(ResourceKey<Level> dim, String graph) {
            this(dim, graph, null);
        }
    }

    private static final class State {
        ResourceKey<Level> dim;
        long selected = SurfNet.NodeInfo.NO_NODE;
        double distance = Placement.DEFAULT_DISTANCE;
        final Deque<Step> undo = new ArrayDeque<>();
        final Deque<Step> redo = new ArrayDeque<>();
        /** The graph's version just after this player's last change (undo refuses if someone changed it since). */
        long version = -1;
        /** How many held ramps (past the dimension's budget: Generators.heldNote) this player was last told of. */
        int heldTold;
        /** What the last settings edit changed and when (game ticks): more of the same soon after is the same step. */
        String lastEdit = "";
        long lastEditTick;
        /** The builder zones just after this player's last zone change (a zone undo refuses if they've changed since). */
        byte[] zonesAfter;
    }

    /** Edits of the same thing this close together (game ticks) make one undo step (a drag, a run of + clicks). */
    static final int MERGE_TICKS = 20;

    private static final Map<UUID, State> states = new HashMap<>();
    private static final Set<ResourceKey<Level>> changed = new HashSet<>();
    /**
     * Each player's defaults for new ramps: what a point that starts a ramp is placed with (one linked on from the
     * selected point copies that one instead). Kept when they leave, until the server stops.
     */
    private static final Map<UUID, Node> defaults = new HashMap<>();
    /** The defaults before a player changes them: smooth stone, 8 wide and 5 high, smooth joints. */
    static final Node FIRST_DEFAULTS = Node.at(SurfNet.NodeInfo.DEFAULTS, V3.ZERO, Node.Kind.LINE).withTexture(Palette.DEFAULT_BLOCK)
        .withJoint(Node.Joint.SMOOTH);
    /** The most one quick scale may change a size by (a factor, or its inverse). */
    static final double MAX_QUICK_SCALE = 4;

    private Builder() {}

    static void clear() {
        states.clear();
        changed.clear();
        defaults.clear();
    }

    /**
     * The player's defaults for new ramps (id NodeInfo.DEFAULTS, at the origin, a line: the item gives the kind), as
     * saved in this world (FIRST_DEFAULTS if they never set any, or the file can't be read).
     */
    public static Node defaults(ServerPlayer p) {
        return defaults.computeIfAbsent(p.getUUID(), id -> loadDefaults(defaultsFile(p.level().getServer(), id)));
    }

    /**
     * Makes a node's settings the player's defaults for new ramps (its place, kind and neighbours aren't kept), saved
     * in the world so they last through restarts.
     */
    public static Node setDefaults(ServerPlayer p, Node n) {
        Node d = FIRST_DEFAULTS.styledLike(n);
        defaults.put(p.getUUID(), d);
        saveDefaults(defaultsFile(p.level().getServer(), p.getUUID()), d);
        send(p);
        return d;
    }

    /** Where a player's defaults are saved: world/mcsurf/builder-defaults/(uuid).json, a one-point graph. */
    public static java.nio.file.Path defaultsFile(MinecraftServer server, UUID id) {
        return server.getWorldPath(WORLD_DIR).resolve(DEFAULTS_DIR).resolve(id + DEFAULTS_EXTENSION);
    }

    private static final net.minecraft.world.level.storage.LevelResource WORLD_DIR = new net.minecraft.world.level.storage.LevelResource(SurfMod.ID);
    private static final String DEFAULTS_DIR = "builder-defaults", DEFAULTS_EXTENSION = ".json", PARTIAL = ".partial";
    /** The id the saved point has in its file (a graph's ids are its own; the defaults' id is NodeInfo.DEFAULTS). */
    private static final long SAVED_ID = 1;

    /** Reads saved defaults: the file's one point's settings, or FIRST_DEFAULTS if there's none or it's unreadable. */
    public static Node loadDefaults(java.nio.file.Path f) {
        if (!java.nio.file.Files.isRegularFile(f)) return FIRST_DEFAULTS;
        try {
            Node saved = Graph.decode(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8)).node(SAVED_ID);
            return saved == null ? FIRST_DEFAULTS : FIRST_DEFAULTS.styledLike(saved);
        } catch (java.io.IOException | IllegalArgumentException e) {
            SurfMod.LOG.warn("Can't read builder defaults {}: {}", f, e.toString());
            return FIRST_DEFAULTS;
        }
    }

    /** Saves defaults (a .partial file, then moved over the old one, so a crash leaves the old or the new). */
    private static void saveDefaults(java.nio.file.Path f, Node d) {
        Graph g = new Graph();
        g.put(d.withId(SAVED_ID));
        try {
            java.nio.file.Files.createDirectories(f.getParent());
            java.nio.file.Path tmp = f.resolveSibling(f.getFileName() + PARTIAL);
            java.nio.file.Files.writeString(tmp, g.encode(), java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.io.IOException e) {
            SurfMod.LOG.error("Can't save builder defaults {}: {}", f, e.toString());
        }
    }

    /** A node's settings in a few words, for the HUD and messages: "8 x 5, 51 deg, smooth stone". */
    public static String describe(Node n) {
        net.martipops.surf.core.gen.Profile p = n.profile();
        if (p.pipe()) {
            // "tube 8 x 6, wall 1, 60 deg slot, turned 90, smooth stone"
            String side = p.type() == net.martipops.surf.core.gen.Profile.Type.QUARTER_PIPE
                ? (n.sides() == Node.Sides.LEFT ? ", left side" : ", right side") : "";
            String slot = p.type() == net.martipops.surf.core.gen.Profile.Type.DRAWN
                ? String.format(Locale.ROOT, ", %d corners%s", p.section().points().size(), p.section().closed() ? "" : ", open")
                : p.type() != net.martipops.surf.core.gen.Profile.Type.TUBE ? "" : p.slot() == 0 ? ", closed"
                : String.format(Locale.ROOT, ", %.0f deg slot", p.slot());
            String turned = n.bank() == 0 ? "" : String.format(Locale.ROOT, ", turned %.0f", n.bank());
            return String.format(Locale.ROOT, "%s %s x %s, wall %s%s%s%s, %s", p.typeName(), size(n.width()), size(n.height()), size(p.wall()), side,
                slot, turned, Palette.name(n.texture()));
        }
        String slope = n.sides() == Node.Sides.BOTH && Math.round(n.leftSlopeDegrees()) != Math.round(n.rightSlopeDegrees())
            ? String.format(Locale.ROOT, "%.0f/%.0f deg", n.leftSlopeDegrees(), n.rightSlopeDegrees())
            : String.format(Locale.ROOT, "%.0f deg", n.slopeDegrees());
        String sides = n.sides() == Node.Sides.BOTH ? "" : ", " + n.sides().name().toLowerCase(Locale.ROOT) + " side only";
        String bank = n.bank() == 0 ? "" : String.format(Locale.ROOT, ", bank %.0f", n.bank());
        return String.format(Locale.ROOT, "%s x %s, %s%s%s, %s", size(n.width()), size(n.height()), slope, bank, sides, Palette.name(n.texture()));
    }

    private static String size(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    public static void forget(ServerPlayer p) {
        states.remove(p.getUUID());
    }

    public static V3 eye(ServerPlayer p) {
        return new V3(p.getX(), p.getEyeY(), p.getZ());
    }

    public static V3 look(ServerPlayer p) {
        Vec3 l = p.getLookAngle();
        return new V3(l.x, l.y, l.z);
    }

    /** The player's build distance (sneak + scroll): where an item places in the air. */
    public static double distance(ServerPlayer p) {
        return state(p).distance;
    }

    private static State state(ServerPlayer p) {
        State s = states.computeIfAbsent(p.getUUID(), k -> new State());
        ResourceKey<Level> dim = p.level().dimension();
        if (!dim.equals(s.dim)) {
            // Another dimension: its own points, so nothing selected and no history to undo here.
            s.dim = dim;
            s.selected = SurfNet.NodeInfo.NO_NODE;
            s.undo.clear();
            s.redo.clear();
        }
        return s;
    }

    /** The selected point in the player's dimension, or null. */
    public static Node selected(ServerPlayer p) {
        return Generators.graph(p.level().dimension()).node(state(p).selected);
    }

    /** A dimension's graph changed: its players get build view again at the end of the tick. */
    static void changed(ResourceKey<Level> dim) {
        changed.add(dim);
    }

    /** Joined, or changed dimension. */
    public static void arrived(ServerPlayer p) {
        state(p);
        send(p);
    }

    public static void tick(MinecraftServer server) {
        if (changed.isEmpty()) return;
        for (ResourceKey<Level> dim : changed) {
            ServerLevel level = server.getLevel(dim);
            if (level != null) for (ServerPlayer p : level.players()) send(p);
        }
        changed.clear();
    }

    /** Right-click with a node item: hit is where the crosshair met a block (null: the air). */
    public static void use(ServerPlayer p, Node.Kind kind, ItemStack stack, V3 hit) {
        if (!ServerRules.checkBuild(p)) return;
        State s = state(p);
        Graph g = Generators.graph(s.dim);
        V3 eye = eye(p), dir = look(p);
        Node picked = Placement.pick(g.nodes(), eye, dir, PICK_REACH);
        // A point drawn in front of the block the crosshair is on takes the click.
        if (picked != null && (hit == null || picked.at().sub(eye).length() <= hit.sub(eye).length() + Placement.PICK_RADIUS)) {
            if (p.isShiftKeyDown()) toggleLink(p, s, picked.id());
            else select(p, s, picked.id());
            return;
        }
        Node from = g.node(s.selected);
        Placement.Target t = Placement.target(eye, dir, hit, s.distance, from == null ? null : from.at());
        for (Node n : g.nodes()) {
            if (n.at().sub(t.at()).length() < SAME) {
                select(p, s, n.id());
                return;
            }
        }
        Map<String, Double> surfaceBefore = Generators.surface(s.dim);
        record(s, g);
        Node n;
        try {
            // A point that starts a ramp takes the player's defaults (smooth joints at first, builder plan D6); a linked
            // one copies the selected one, so a whole chain keeps one setup.
            n = defaults(p).withId(g.newId()).moved(t.at()).withKind(kind);
            boolean link = from != null && !p.isShiftKeyDown();
            double d = from == null ? 0 : from.at().sub(n.at()).length();
            double reach = p.isCreative() ? CREATIVE_LINK_REACH : LINK_REACH;
            if (link && d > reach) {
                link = false;
                p.sendOverlayMessage(Component.literal(String.format(Locale.ROOT,
                    "%.0f blocks from the selected point (at most %.0f): a new ramp starts here", d, reach)));
            }
            if (link) n = n.styledLike(from);
            // An arc starts turning auto (carrying on from the ramp before it), unless it copies another arc's turn.
            n = n.placedAfter(link ? from : null);
            Generators.put(p.level(), n);
            if (link && !Generators.link(p.level(), from.id(), n.id())) {
                // Past the brush budget (a long pipe, finely cut): the point stays, on its own.
                String why = Generators.takeRefusal();
                p.sendOverlayMessage(Component.literal((why == null ? "Not linked" : why) + ": the point is placed, not linked"));
            } else if (link) {
                p.sendOverlayMessage(Component.literal(String.format(Locale.ROOT,
                    "Ramp: %.1f blocks (sneak to place a point that starts a new ramp)", d)));
            } else if (from == null || p.isShiftKeyDown()) {
                p.sendOverlayMessage(Component.literal("Point placed: place the next one and a ramp forms between them"));
            }
        } catch (IllegalStateException e) {
            s.undo.pop();
            p.sendOverlayMessage(Component.literal(e.getMessage()));
            return;
        }
        if (!paySurface(p, s, surfaceBefore, s.undo.peek().graph)) {
            s.undo.pop();
            return;
        }
        done(s);
        if (!p.getAbilities().instabuild) stack.shrink(1);
        s.selected = n.id();
        send(p);
    }

    /** A build packet from the client. */
    public static void action(ServerPlayer p, SurfNet.Build b) {
        if (!ServerRules.checkBuild(p)) return;
        State s = state(p);
        switch (b.op()) {
            case SurfNet.Build.SELECT -> {
                Node n = reachable(p, b.id());
                if (n != null) select(p, s, n.id());
            }
            case SurfNet.Build.REMOVE, SurfNet.Build.REMOVE_GAP -> {
                Node n = reachable(p, b.id());
                if (n != null) remove(p, s, n, b.op() == SurfNet.Build.REMOVE);
            }
            case SurfNet.Build.LINK -> {
                Node n = reachable(p, b.id());
                if (n != null) toggleLink(p, s, n.id());
            }
            case SurfNet.Build.UNDO -> undo(p, s, s.undo, s.redo, "Undone", "Nothing to undo");
            case SurfNet.Build.REDO -> undo(p, s, s.redo, s.undo, "Redone", "Nothing to redo");
            case SurfNet.Build.DISTANCE -> {
                s.distance = Placement.clampDistance(b.value());
                send(p);
            }
            case SurfNet.Build.WIDTH, SurfNet.Build.HEIGHT, SurfNet.Build.BANK, SurfNet.Build.NEXT_KIND, SurfNet.Build.SCALE, SurfNet.Build.FLIP,
                SurfNet.Build.BLOCK, SurfNet.Build.COPY_PREVIOUS, SurfNet.Build.APPLY_DEFAULTS, SurfNet.Build.SCALE_RAMP, SurfNet.Build.SET_DEFAULTS,
                SurfNet.Build.PROFILE -> {
                if (b.id() == SurfNet.NodeInfo.DEFAULTS) {
                    quickDefaults(p, b.op(), b.value());
                    return;
                }
                Node n = reachable(p, b.id());
                if (n != null) quick(p, n, b.op(), b.value());
            }
            default -> { }
        }
    }

    /** A quick change and what to say about it. */
    private record Quick(Node node, String what) {}

    /**
     * The quick changes that need nothing but the node (a point or the defaults): width, height or bank by a step
     * (kept in range), scale by a factor (angles kept), flip, the block a step along the palette. Null for any other
     * op, or a value out of bounds.
     */
    private static Quick quickChange(Node n, int op, float by) {
        if (!Float.isFinite(by)) return null;
        return switch (op) {
            case SurfNet.Build.WIDTH -> {
                Node c = n.withSize(Math.max(Node.MIN_SIZE, Math.min(Node.MAX_SIZE, n.width() + by)), n.height());
                yield new Quick(c, String.format(Locale.ROOT, "Width %.1f", c.width()));
            }
            case SurfNet.Build.HEIGHT -> {
                Node c = n.withSize(n.width(), Math.max(Node.MIN_SIZE, Math.min(Node.MAX_SIZE, n.height() + by)));
                yield new Quick(c, String.format(Locale.ROOT, "Height %.1f", c.height()));
            }
            case SurfNet.Build.BANK -> {
                double max = Node.maxBank(n.profile());
                Node c = n.withBank(Math.max(-max, Math.min(max, n.bank() + by)));
                yield new Quick(c, String.format(Locale.ROOT, n.profile().pipe() ? "Turned %.0f" : "Bank %.0f", c.bank()));
            }
            case SurfNet.Build.PROFILE -> {
                Node c = n.withProfile(n.profile().nextType());
                yield new Quick(c, "Profile: " + c.profile().typeName());
            }
            case SurfNet.Build.SCALE -> {
                if (!scaleAllowed(by)) yield null;
                Node c = n.scaled(by);
                yield new Quick(c, String.format(Locale.ROOT, "Size %s x %s, same angles", size(c.width()), size(c.height())));
            }
            case SurfNet.Build.FLIP -> {
                Node c = n.flipped();
                yield new Quick(c, n.sides() == Node.Sides.BOTH ? "Flipped: the faces swapped slopes" : "Flipped to the " + c.sides().name().toLowerCase(Locale.ROOT) + " side");
            }
            case SurfNet.Build.BLOCK -> {
                Node c = n.withTexture(Palette.step(n.texture(), by < 0 ? -1 : 1));
                yield new Quick(c, "Block: " + Palette.name(c.texture()));
            }
            default -> null;
        };
    }

    private static boolean scaleAllowed(float by) {
        return by >= 1 / MAX_QUICK_SCALE && by <= MAX_QUICK_SCALE;
    }

    /** A quick change to the player's defaults (the menu with no point, or the settings screen's buttons on them). */
    private static void quickDefaults(ServerPlayer p, int op, float by) {
        Quick q = quickChange(defaults(p), op, by);
        if (q == null) {
            p.sendOverlayMessage(Component.literal("That needs a point: look at one"));
            return;
        }
        Node d = setDefaults(p, q.node());
        p.sendOverlayMessage(Component.literal("New ramps: " + describe(d)));
    }

    /** The point before this one in its ramp (the one linking into it, else the one it links to), or null. */
    private static Node previous(Graph g, Node n) {
        List<Graph.Link> in = g.into(n.id());
        if (!in.isEmpty()) return g.node(in.get(0).from());
        List<Graph.Link> out = g.outOf(n.id());
        return out.isEmpty() ? null : g.node(out.get(0).to());
    }

    /**
     * The quick menu's change to a point: those of quickChange, the next kind (not in survival, where the kind is
     * the item's), copying the point before it, the defaults, scaling its whole ramp, or making it the defaults.
     * One undo step, merged with the settings screen's like edits.
     */
    private static void quick(ServerPlayer p, Node n, int op, float by) {
        Graph g = Generators.graph(p.level().dimension());
        Node changed;
        String what;
        switch (op) {
            case SurfNet.Build.NEXT_KIND -> {
                if (NodePanel.kindLocked(p, n)) {
                    p.sendOverlayMessage(Component.literal("In survival a point's kind is the item it was placed with"));
                    return;
                }
                Node.Kind[] kinds = Node.Kind.values();
                changed = n.becoming(kinds[(n.kind().ordinal() + 1) % kinds.length]);
                what = "Kind " + changed.kind().label();
            }
            case SurfNet.Build.COPY_PREVIOUS -> {
                Node prev = previous(g, n);
                if (prev == null) {
                    p.sendOverlayMessage(Component.literal("No point before this one in its ramp to copy"));
                    return;
                }
                changed = n.styledLike(prev);
                what = "Copied point " + prev.id() + ": " + describe(changed);
            }
            case SurfNet.Build.APPLY_DEFAULTS -> {
                changed = n.styledLike(defaults(p));
                what = "Defaults: " + describe(changed);
            }
            case SurfNet.Build.SET_DEFAULTS -> {
                Node d = setDefaults(p, n);
                p.sendOverlayMessage(Component.literal("New ramps start like this point: " + describe(d)));
                return;
            }
            case SurfNet.Build.SCALE_RAMP -> {
                scaleRamp(p, g, n, by);
                return;
            }
            default -> {
                Quick q = quickChange(n, op, by);
                if (q == null) return;
                changed = q.node();
                what = q.what();
            }
        }
        if (changed.equals(n)) return;
        if (!edit(p, "node " + n.id(), () -> Generators.put(p.level(), changed)).isEmpty()) return;
        // A pipe's faces follow its ring (standable at the bottom on purpose): no warning for those.
        boolean warn = !changed.profile().pipe() && !changed.surfable();
        p.sendOverlayMessage(Component.literal(what + (warn ? " (a face is standable now)" : "")));
    }

    /**
     * Every point linked to this one, however far along (its ramp, branches included), scaled by one factor: kept to
     * what every point can take, so the angles stay throughout. One undo step.
     */
    private static void scaleRamp(ServerPlayer p, Graph g, Node n, float by) {
        if (!Float.isFinite(by) || !scaleAllowed(by)) return;
        List<Node> ramp = new java.util.ArrayList<>();
        Set<Long> seen = new HashSet<>();
        Deque<Long> todo = new ArrayDeque<>(List.of(n.id()));
        while (!todo.isEmpty()) {
            long id = todo.pop();
            if (!seen.add(id)) continue;
            Node m = g.node(id);
            if (m == null) continue;
            ramp.add(m);
            for (Graph.Link l : g.into(id)) todo.push(l.from());
            for (Graph.Link l : g.outOf(id)) todo.push(l.to());
        }
        double lo = 0, hi = Double.MAX_VALUE;
        for (Node m : ramp) {
            double[] r = m.scaleRange();
            lo = Math.max(lo, r[0]);
            hi = Math.min(hi, r[1]);
        }
        double f = Math.max(lo, Math.min(hi, by));
        if (Math.abs(f - 1) < SAME) {
            p.sendOverlayMessage(Component.literal("The ramp is as " + (by > 1 ? "big" : "small") + " as a point can be"));
            return;
        }
        // f is within every point's range (scaleRange covers a pipe's wall too), so scaled() uses it as it is.
        String refused = edit(p, "ramp scale " + n.id(), () -> {
            for (Node m : ramp) Generators.put(p.level(), m.scaled(f));
            return true;
        });
        if (!refused.isEmpty()) return;
        p.sendOverlayMessage(Component.literal(String.format(Locale.ROOT, "Whole ramp (%d points) scaled by %.2f, same angles", ramp.size(), f)));
    }

    /** The point with this id, if it's in the player's dimension and close enough to touch. */
    private static Node reachable(ServerPlayer p, long id) {
        Node n = Generators.graph(p.level().dimension()).node(id);
        return n != null && n.at().sub(eye(p)).length() <= PICK_REACH ? n : null;
    }

    private static void select(ServerPlayer p, State s, long id) {
        s.selected = id;
        p.sendOverlayMessage(Component.literal("Point selected: the next one links from here (sneak + click another to link them)"));
        send(p);
    }

    private static void toggleLink(ServerPlayer p, State s, long id) {
        Graph g = Generators.graph(s.dim);
        Node from = g.node(s.selected);
        if (from == null || from.id() == id) {
            select(p, s, id);
            return;
        }
        Map<String, Double> surfaceBefore = Generators.surface(s.dim);
        record(s, g);
        try {
            if (g.linked(from.id(), id)) {
                if (!Generators.unlink(p.level(), from.id(), id)) {
                    // Past the brush budget (the ramps left, no longer paired, would take more): nothing changed.
                    s.undo.pop();
                    String why = Generators.takeRefusal();
                    p.sendOverlayMessage(Component.literal(why == null ? "Not unlinked" : why));
                    return;
                }
                p.sendOverlayMessage(Component.literal("Unlinked"));
            } else if (Generators.link(p.level(), from.id(), id)) {
                p.sendOverlayMessage(Component.literal("Linked"));
            } else {
                // Past the brush budget: nothing changed.
                s.undo.pop();
                String why = Generators.takeRefusal();
                p.sendOverlayMessage(Component.literal(why == null ? "Not linked" : why));
                return;
            }
        } catch (IllegalStateException e) {
            s.undo.pop();
            p.sendOverlayMessage(Component.literal(e.getMessage()));
            return;
        }
        if (!paySurface(p, s, surfaceBefore, s.undo.peek().graph)) {
            s.undo.pop();
            return;
        }
        done(s);
        s.selected = id;
        send(p);
    }

    /** Takes a point away; joinUp: a point in the middle of a chain lets its two neighbours link instead. */
    private static void remove(ServerPlayer p, State s, Node n, boolean joinUp) {
        Graph g = Generators.graph(s.dim);
        Map<String, Double> surfaceBefore = Generators.surface(s.dim);
        record(s, g);
        List<Graph.Link> in = g.into(n.id()), out = g.outOf(n.id());
        if (!Generators.remove(p.level(), n.id())) {
            // Past the brush budget (its neighbours, no longer joined, would take more): nothing changed.
            s.undo.pop();
            String why = Generators.takeRefusal();
            p.sendOverlayMessage(Component.literal(why == null ? "Not removed" : why));
            return;
        }
        g = Generators.graph(s.dim);
        if (joinUp && in.size() == 1 && out.size() == 1) {
            long a = in.get(0).from(), c = out.get(0).to();
            if (a != c && !g.linked(a, c)) {
                try {
                    // Past the brush budget the gap stays, as with a full graph.
                    if (!Generators.link(p.level(), a, c)) Generators.takeRefusal();
                } catch (IllegalStateException e) {
                    // Full graph: the gap stays.
                }
            }
        }
        // Joining the neighbours up can make a longer ramp than the two it replaces.
        if (!paySurface(p, s, surfaceBefore, s.undo.peek().graph)) {
            s.undo.pop();
            return;
        }
        removeLegacyBlock(p.level(), n);
        done(s);
        if (s.selected == n.id()) s.selected = !in.isEmpty() ? in.get(0).from() : !out.isEmpty() ? out.get(0).to() : SurfNet.NodeInfo.NO_NODE;
        if (!p.getAbilities().instabuild) {
            ItemStack back = new ItemStack(SurfMod.nodeItem(n.kind()));
            if (!p.getInventory().add(back)) p.drop(back, false);
        }
        p.sendOverlayMessage(Component.literal(joinUp ? "Point removed (Z undoes it)" : "Point removed, leaving a gap (Z undoes it)"));
        send(p);
    }

    /** A node block from before points were data, under the point: it goes too. */
    private static void removeLegacyBlock(ServerLevel level, Node n) {
        BlockPos below = BlockPos.containing(n.at().x, n.at().y - 1, n.at().z);
        if (level.getBlockState(below).getBlock() instanceof NodeBlock) level.removeBlock(below, false);
    }

    /** Undo (from = undo, to = redo) or redo (the other way round). */
    private static void undo(ServerPlayer p, State s, Deque<Step> from, Deque<Step> to, String did, String none) {
        Step step = from.peek();
        if (step == null || !step.dim.equals(s.dim)) {
            p.sendOverlayMessage(Component.literal(none));
            return;
        }
        if (step.graph == null) {
            undoZones(p, s, step, from, to, did);
            return;
        }
        if (Generators.version(s.dim) != s.version) {
            p.sendOverlayMessage(Component.literal("The ramps changed since your last change (someone else, or a command): "
                + did.toLowerCase(Locale.ROOT) + " would take that back too, so it's off. Your history starts again here."));
            s.undo.clear();
            s.redo.clear();
            return;
        }
        Graph g;
        try {
            g = Graph.decode(step.graph);
        } catch (IllegalArgumentException e) {
            SurfMod.LOG.error("Builder history unreadable: {}", e.getMessage());
            from.clear();
            return;
        }
        if (!p.getAbilities().instabuild && !settleItems(p, Generators.graph(s.dim), g, did)) return;
        from.pop();
        s.lastEdit = "";
        to.push(new Step(s.dim, Generators.graph(s.dim).encode()));
        Generators.takeRefusal();
        Generators.replace(p.level(), g);
        s.version = Generators.version(s.dim);
        if (g.node(s.selected) == null) s.selected = SurfNet.NodeInfo.NO_NODE;
        // A step past the dimension's budget (made before it, or by someone else since) is put back, its ramps held.
        String held = Generators.takeRefusal();
        p.sendOverlayMessage(Component.literal(held == null ? did : did + ": " + held));
        send(p);
    }

    /** The zones the zone builder makes and changes: group 0 (not a loaded map's), and not pushes. */
    private static boolean builderZone(Zone z) {
        return z.group() == 0 && z.kind() != Zone.Kind.PUSH;
    }

    private static List<Zone> builderZones(ResourceKey<Level> dim) {
        return ServerSurf.zones(dim).stream().filter(Builder::builderZone).toList();
    }

    /**
     * A zone change as one undo step (placing, the zone screen, removing): the builder zones are recorded, the change
     * made, and kept as this player's last. Changes of the same thing (what) within MERGE_TICKS of each other (a run of
     * + clicks on one zone) are one step. The change says whether it did anything; if not, the step is dropped.
     */
    public static void zoneEdit(ServerPlayer p, String what, java.util.function.BooleanSupplier change) {
        State s = state(p);
        long now = p.level().getGameTime();
        byte[] before = Zone.encode(builderZones(s.dim));
        boolean ours = s.zonesAfter != null && java.util.Arrays.equals(before, s.zonesAfter);
        // Someone else changed the zones since our last change: our older zone steps would take theirs back too.
        if (s.zonesAfter != null && !ours) s.undo.removeIf(st -> st.graph == null);
        String key = ZONE_EDIT + what;
        boolean merge = key.equals(s.lastEdit) && now - s.lastEditTick <= MERGE_TICKS && ours && !s.undo.isEmpty() && s.undo.peek().graph == null;
        if (!merge) {
            s.undo.push(new Step(s.dim, null, before));
            while (s.undo.size() > UNDO_STEPS) s.undo.removeLast();
        }
        if (!change.getAsBoolean()) {
            if (!merge) s.undo.pop();
            return;
        }
        s.redo.clear();
        s.lastEdit = key;
        s.lastEditTick = now;
        s.zonesAfter = Zone.encode(builderZones(s.dim));
    }

    /** zoneEdit's merge keys start with this, so they never match a point edit's. */
    private static final String ZONE_EDIT = "zone ";

    private static void undoZones(ServerPlayer p, State s, Step step, Deque<Step> from, Deque<Step> to, String did) {
        List<Zone> now = builderZones(s.dim);
        byte[] current = Zone.encode(now);
        if (s.zonesAfter == null || !java.util.Arrays.equals(current, s.zonesAfter)) {
            p.sendOverlayMessage(Component.literal("The zones changed since your last zone change (someone else, or a command): "
                + did.toLowerCase(Locale.ROOT) + " would take that back too, so it's off for zones."));
            s.undo.removeIf(st -> st.graph == null);
            s.redo.removeIf(st -> st.graph == null);
            return;
        }
        List<Zone> then;
        try {
            then = Zone.decode(step.zones);
        } catch (java.io.IOException e) {
            SurfMod.LOG.error("Builder zone history unreadable: {}", e.getMessage());
            from.pop();
            return;
        }
        if (!p.getAbilities().instabuild && !settleZoneItems(p, now, then, did)) return;
        from.pop();
        s.lastEdit = "";
        to.push(new Step(s.dim, null, current));
        ServerSurf.removeZones(p.level(), Builder::builderZone);
        ServerSurf.addZones(p.level(), then);
        s.zonesAfter = Zone.encode(builderZones(s.dim));
        p.sendOverlayMessage(Component.literal(did + " (zones)"));
    }

    /** As settleItems, for zone items: zones brought back cost theirs, zones taken away give theirs back. */
    private static boolean settleZoneItems(ServerPlayer p, List<Zone> now, List<Zone> then, String did) {
        Map<net.martipops.surf.ZoneBlock.Kind, Integer> change = new java.util.EnumMap<>(net.martipops.surf.ZoneBlock.Kind.class);
        for (Zone z : then) {
            var k = ZoneBlocks.itemKind(z.kind());
            if (k != null) change.merge(k, 1, Integer::sum);
        }
        for (Zone z : now) {
            var k = ZoneBlocks.itemKind(z.kind());
            if (k != null) change.merge(k, -1, Integer::sum);
        }
        Map<net.minecraft.world.item.Item, Integer> items = new java.util.HashMap<>();
        for (var e : change.entrySet()) items.merge(SurfMod.zoneItem(e.getKey()), e.getValue(), Integer::sum);
        return settle(p, items, did.equals("Undone") ? "Can't undo" : "Can't redo");
    }

    /**
     * Survival's items for an undo or redo (builder plan D11): points it brings back cost their items, points it takes
     * away give theirs back, per kind, as placing and removing do (else Z after a removal would copy items). If the
     * player lacks the items, nothing changes and false is returned.
     */
    private static boolean settleItems(ServerPlayer p, Graph now, Graph then, String did) {
        Map<net.minecraft.world.item.Item, Integer> items = new java.util.HashMap<>();
        for (Node n : then.nodes()) items.merge(SurfMod.nodeItem(n.kind()), 1, Integer::sum);
        for (Node n : now.nodes()) items.merge(SurfMod.nodeItem(n.kind()), -1, Integer::sum);
        surfaceItems(Generators.surface(p.level().dimension()), RampCost.areas(then)).forEach((k, v) -> items.merge(k, v, Integer::sum));
        return settle(p, items, did.equals("Undone") ? "Can't undo" : "Can't redo");
    }

    /** The block items the ramp surface's change from before to after costs (negative: refunded); unknown blocks are free. */
    private static Map<net.minecraft.world.item.Item, Integer> surfaceItems(Map<String, Double> before, Map<String, Double> after) {
        Map<net.minecraft.world.item.Item, Integer> out = new java.util.HashMap<>();
        RampCost.change(before, after).forEach((id, n) -> {
            var key = net.minecraft.resources.Identifier.tryParse(id);
            var item = key == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(key).orElse(null);
            if (item != null && item != net.minecraft.world.item.Items.AIR) out.merge(item, n, Integer::sum);
        });
        return out;
    }

    /**
     * Survival (builder plan D11): the ramp surface a change just made costs its blocks, and surface it took away is
     * refunded. If the player lacks them the graph goes back to prev (encoded, as it was before) and false is returned.
     */
    private static boolean paySurface(ServerPlayer p, State s, Map<String, Double> before, String prev) {
        if (p.getAbilities().instabuild || prev == null) return true;
        if (settle(p, surfaceItems(before, Generators.surface(s.dim)), "Not built")) return true;
        putBack(p, s, prev);
        return false;
    }

    /** Takes (positive) or gives back (negative) these items; false, changing nothing, if the player lacks some. */
    private static boolean settle(ServerPlayer p, Map<net.minecraft.world.item.Item, Integer> items, String why) {
        var inv = p.getInventory();
        for (var e : items.entrySet()) {
            int have = inv.countItem(e.getKey());
            if (e.getValue() > have) {
                String msg = String.format(Locale.ROOT, "%s: that needs %d %s, you have %d", why, e.getValue(),
                    new ItemStack(e.getKey()).getHoverName().getString(), have);
                p.sendOverlayMessage(Component.literal(msg));
                SurfMod.LOG.debug("Builder, {}: {}", p.getName().getString(), msg);
                lastUnpaid = msg;
                return false;
            }
        }
        for (var e : items.entrySet()) {
            var item = e.getKey();
            int n = e.getValue();
            for (int slot = 0; slot < inv.getContainerSize() && n > 0; slot++) {
                ItemStack st = inv.getItem(slot);
                if (!st.is(item)) continue;
                int take = Math.min(n, st.getCount());
                st.shrink(take);
                n -= take;
            }
            if (n < 0) {
                ItemStack back = new ItemStack(item, -n);
                if (!inv.add(back)) p.drop(back, false);
            }
        }
        return true;
    }

    /**
     * A change from the settings screen, as one undo step: the graph is recorded, the change made, and the player's
     * history stays theirs (their own edit doesn't count as someone else's). The change says whether it did anything;
     * if not, the step is dropped. "what" names the thing edited: more edits of it within MERGE_TICKS of each other
     * (a bend handle drag, a run of + clicks) join one step, so one Z takes the whole run back.
     */
    public static String edit(ServerPlayer p, String what, java.util.function.BooleanSupplier change) {
        State s = state(p);
        long now = p.level().getGameTime();
        // More of the same edit just after the last one (and nobody else changed anything): it joins that step.
        boolean merge = what.equals(s.lastEdit) && now - s.lastEditTick <= MERGE_TICKS && Generators.version(s.dim) == s.version && !s.undo.isEmpty();
        // The graph just before: put back if the change goes past the brush budget part way, or survival can't pay
        // for the surface it makes.
        String prev = Generators.graph(s.dim).encode();
        long versionBefore = Generators.version(s.dim);
        Map<String, Double> surfaceBefore = p.getAbilities().instabuild ? Map.of() : Generators.surface(s.dim);
        Generators.takeRefusal();
        if (!merge) record(s, Generators.graph(s.dim));
        boolean did = change.getAsBoolean();
        String refused = Generators.takeRefusal();
        if (refused != null) {
            if (Generators.version(s.dim) != versionBefore) putBack(p, s, prev);
            p.sendOverlayMessage(Component.literal(refused));
            if (!merge) s.undo.pop();
            return refused;
        }
        if (!did) {
            if (!merge) s.undo.pop();
            return "";
        }
        if (!paySurface(p, s, surfaceBefore, prev)) {
            if (!merge) s.undo.pop();
            return lastUnpaid;
        }
        s.lastEdit = what;
        s.lastEditTick = now;
        if (merge) s.redo.clear();
        done(s);
        return "";
    }

    /** Why the last payment was refused (settle's message), for the settings screen's note. */
    private static String lastUnpaid = "";

    /** The graph as it was before a change that didn't go through (part of it had). */
    private static void putBack(ServerPlayer p, State s, String prev) {
        try {
            Generators.replace(p.level(), Graph.decode(prev));
            // The graph from just before a change was within the budget: nothing held to report.
            Generators.takeRefusal();
        } catch (IllegalArgumentException e) {
            SurfMod.LOG.error("Builder could not put the graph back: {}", e.getMessage());
        }
        done(s);
        send(p);
    }

    /**
     * Before a change: the graph as it is now goes on the undo stack (and redo is no longer possible). If someone
     * else changed the graph since this player's last change, their older steps go first: undoing back past that
     * change would take it away too.
     */
    private static void record(State s, Graph g) {
        if (Generators.version(s.dim) != s.version) s.undo.clear();
        s.lastEdit = "";
        s.undo.push(new Step(s.dim, g.encode()));
        while (s.undo.size() > UNDO_STEPS) s.undo.removeLast();
        s.redo.clear();
    }

    private static void done(State s) {
        s.version = Generators.version(s.dim);
    }

    /** What build view draws for this player: every point and link in their dimension, their selection and distance. */
    static void send(ServerPlayer p) {
        State s = state(p);
        Graph g = Generators.graph(s.dim);
        // Ramps not built (a save or undo past the dimension's budget, or a drawn shape refused): told once in chat,
        // again when that changes.
        int held = Generators.heldCount(s.dim);
        if (held != s.heldTold) {
            s.heldTold = held;
            String note = Generators.heldNote(s.dim);
            if (note != null) p.sendSystemMessage(Component.literal(note).withStyle(net.minecraft.ChatFormatting.GOLD));
        }
        List<Node> nodes = List.copyOf(g.nodes());
        long[] ids = new long[nodes.size()];
        float[] at = new float[3 * nodes.size()];
        int[] colors = new int[nodes.size()];
        boolean[] smooth = new boolean[nodes.size()];
        float[] tensions = new float[nodes.size()];
        long[] throughs = new long[nodes.size()];
        int[] kinds = new int[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            Node n = nodes.get(i);
            ids[i] = n.id();
            kinds[i] = n.kind().ordinal();
            at[3 * i] = (float) n.at().x;
            at[3 * i + 1] = (float) n.at().y;
            at[3 * i + 2] = (float) n.at().z;
            colors[i] = n.color();
            smooth[i] = n.joint().smooth();
            tensions[i] = (float) n.joint().tension();
            throughs[i] = n.joint().through();
        }
        List<Graph.Link> links = g.links();
        long[] ends = new long[2 * links.size()];
        int[] curves = new int[links.size()], pieces = new int[links.size()];
        float[] bends = new float[links.size()];
        boolean[] own = new boolean[links.size()];
        for (int i = 0; i < links.size(); i++) {
            ends[2 * i] = links.get(i).from();
            ends[2 * i + 1] = links.get(i).to();
            Graph.Segment seg = g.segment(links.get(i));
            curves[i] = seg.curve().ordinal();
            bends[i] = (float) seg.bend();
            pieces[i] = seg.pieces();
            own[i] = g.ownSegment(links.get(i));
        }
        long sel = g.node(s.selected) == null ? SurfNet.NodeInfo.NO_NODE : s.selected;
        Platform.toPlayer(p, new SurfNet.BuildView(ids, at, colors, smooth, tensions, throughs, kinds, ends, curves, bends, pieces, own, sel,
            (float) s.distance, describe(defaults(p))));
    }
}
