package net.martipops.surf.server;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * /surf gen: the generator graph from commands (creative, game masters), the first front end to core/gen. Each
 * player has a current node: the one they placed or picked last. Placing a node links it from the current one, so
 * walking along and placing nodes lays a ramp under your path.
 */
final class GenCommands {
    /** How far from a node you can be to pick it (blocks). */
    static final double PICK_REACH = 8;
    /** Node positions snap to this (blocks). */
    static final double SNAP = 0.5;

    /** Each player's current node id. */
    private static final Map<UUID, Long> current = new HashMap<>();

    private GenCommands() {}

    static void clear() {
        current.clear();
    }

    /** Makes a node the player's current one (the panel opened on it). */
    static void setCurrent(ServerPlayer p, long id) {
        current.put(p.getUUID(), id);
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree() {
        LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal("node").executes(c -> node(c.getSource(), null));
        LiteralArgumentBuilder<CommandSourceStack> kind = Commands.literal("kind");
        LiteralArgumentBuilder<CommandSourceStack> sides = Commands.literal("sides");
        for (Node.Kind k : Node.Kind.values()) {
            String name = k.name().toLowerCase(Locale.ROOT);
            node.then(Commands.literal(name).executes(c -> node(c.getSource(), k)));
            kind.then(Commands.literal(name).executes(c -> set(c.getSource(), n -> n.becoming(k))));
        }
        for (Node.Sides s : Node.Sides.values()) {
            sides.then(Commands.literal(s.name().toLowerCase(Locale.ROOT)).executes(c -> set(c.getSource(), n -> n.withSides(s))));
        }
        return Commands.literal("gen").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(node)
            .then(Commands.literal("end").executes(c -> end(c.getSource())))
            .then(Commands.literal("select").executes(c -> select(c.getSource())))
            .then(Commands.literal("move").executes(c -> move(c.getSource())))
            .then(Commands.literal("link").executes(c -> link(c.getSource(), true)))
            .then(Commands.literal("unlink").executes(c -> link(c.getSource(), false)))
            .then(Commands.literal("remove").executes(c -> remove(c.getSource())))
            .then(Commands.literal("info").executes(c -> info(c.getSource())))
            .then(Commands.literal("set")
                .then(kind)
                .then(sides)
                .then(Commands.literal("width").then(Commands.argument("blocks", DoubleArgumentType.doubleArg(Node.MIN_SIZE, Node.MAX_SIZE))
                    .executes(c -> set(c.getSource(), n -> n.withSize(DoubleArgumentType.getDouble(c, "blocks"), n.height())))))
                .then(Commands.literal("height").then(Commands.argument("blocks", DoubleArgumentType.doubleArg(Node.MIN_SIZE, Node.MAX_SIZE))
                    .executes(c -> set(c.getSource(), n -> n.withSize(n.width(), DoubleArgumentType.getDouble(c, "blocks"))))))
                .then(Commands.literal("curvature").then(Commands.argument("c", DoubleArgumentType.doubleArg(-Node.MAX_CURVATURE, Node.MAX_CURVATURE))
                    .executes(c -> set(c.getSource(), n -> n.withCurvature(DoubleArgumentType.getDouble(c, "c"))))))
                // An arc's turn in degrees (positive: right), or auto: carrying on from the ramp before it.
                .then(Commands.literal("turn")
                    .then(Commands.literal("auto").executes(c -> set(c.getSource(), n -> n.withCurvature(Node.AUTO))))
                    .then(Commands.argument("degrees", DoubleArgumentType.doubleArg(-Node.MAX_TURN_DEGREES, Node.MAX_TURN_DEGREES))
                        .executes(c -> set(c.getSource(), n -> n.withCurvature(Node.bendFor(DoubleArgumentType.getDouble(c, "degrees")))))))
                .then(Commands.literal("texture").then(Commands.argument("block", StringArgumentType.greedyString())
                    .suggests(net.martipops.surf.Suggest.of(java.util.stream.Stream.concat(java.util.stream.Stream.of("colour"),
                        net.martipops.surf.core.gen.Palette.TEXTURES.stream().map(net.martipops.surf.core.gen.Palette::name)).toList()))
                    .executes(c -> {
                        String t = net.martipops.surf.core.gen.Palette.byName(StringArgumentType.getString(c, "block"));
                        if (t == null) return fail(c.getSource(), "Not in the palette: " + String.join(", ",
                            net.martipops.surf.core.gen.Palette.TEXTURES.stream().map(net.martipops.surf.core.gen.Palette::name).toList()) + ", or colour.");
                        return set(c.getSource(), n -> n.withTexture(t));
                    })))
                .then(Commands.literal("segments").then(Commands.argument("n", IntegerArgumentType.integer(0, Node.MAX_SEGMENTS))
                    .executes(c -> set(c.getSource(), n -> n.withSegments(IntegerArgumentType.getInteger(c, "n"))))))
                // A ramp shape another mod registered (SurfApi.registerNodeShape), or "none" for the kind's own path.
                .then(Commands.literal("shape").then(Commands.argument("id", StringArgumentType.greedyString())
                    .suggests(net.martipops.surf.Suggest.server((server, b) -> {
                        // Asked each time: another mod may register a shape after the commands are built.
                        b.suggest(SHAPE_NONE);
                        for (String id : net.martipops.surf.core.gen.NodeShapes.ids()) b.suggest(id);
                        return b.buildFuture();
                    }))
                    .executes(c -> {
                        String id = StringArgumentType.getString(c, "id").strip();
                        if (id.equals(SHAPE_NONE)) return set(c.getSource(), n -> n.withShape(Node.NO_SHAPE));
                        if (net.martipops.surf.core.gen.NodeShapes.get(id) == null) {
                            java.util.List<String> ids = net.martipops.surf.core.gen.NodeShapes.ids();
                            return fail(c.getSource(), "No shape \"" + id + "\" here. " + (ids.isEmpty() ? "No mod has added any."
                                : "Shapes: " + String.join(", ", ids) + ", or " + SHAPE_NONE + "."));
                        }
                        return set(c.getSource(), n -> n.withShape(id));
                    }))));
    }

    private static V3 feet(ServerPlayer p) {
        return new V3(Math.round(p.getX() / SNAP) * SNAP, Math.round(p.getY() / SNAP) * SNAP, Math.round(p.getZ() / SNAP) * SNAP);
    }

    /** The player's current node, if it's still there. */
    private static Node currentNode(ServerPlayer p) {
        Long id = current.get(p.getUUID());
        return id == null ? null : Generators.graph(p.level().dimension()).node(id);
    }

    /** The node nearest the player within reach, other than skip (or null). */
    private static Node nearest(ServerPlayer p, Node skip) {
        Node best = null;
        double bestD = PICK_REACH;
        V3 at = new V3(p.getX(), p.getY(), p.getZ());
        for (Node n : Generators.graph(p.level().dimension()).nodes()) {
            if (skip != null && n.id() == skip.id()) continue;
            double d = n.at().sub(at).length();
            if (d <= bestD) {
                bestD = d;
                best = n;
            }
        }
        return best;
    }

    /** A node at your feet, set like your current node (or the defaults), linked from it. */
    private static int node(CommandSourceStack src, Node.Kind kind) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        ServerLevel level = p.level();
        Graph g = Generators.graph(level.dimension());
        Node from = currentNode(p);
        long id = g.newId();
        Node n = (from == null ? Node.at(id, feet(p), kind == null ? Node.Kind.LINE : kind)
            : Node.at(id, feet(p), kind == null ? from.kind() : kind).styledLike(from)).placedAfter(from);
        if (from != null && from.at().sub(n.at()).length() < SNAP) return fail(src, "Too close to node " + from.id() + ": move along first.");
        try {
            Generators.put(level, n);
            if (from != null && !Generators.link(level, from.id(), id)) {
                String why = Generators.takeRefusal();
                if (why != null) return fail(src, why + ": node " + id + " is placed, not linked.");
            }
        } catch (IllegalStateException e) {
            return fail(src, e.getMessage());
        }
        current.put(p.getUUID(), id);
        src.sendSuccess(() -> Component.literal("Node " + id + " (" + describe(n) + ")" + (from != null ? ", ramp from node " + from.id() : "")
            + ". Walk on and /surf gen node again to carry it on; /surf gen end to stop."), false);
        return 1;
    }

    private static int end(CommandSourceStack src) throws CommandSyntaxException {
        current.remove(src.getPlayerOrException().getUUID());
        src.sendSuccess(() -> Component.literal("The next node starts a new ramp."), false);
        return 1;
    }

    private static int select(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Node n = nearest(p, null);
        if (n == null) return fail(src, "No node within " + (int) PICK_REACH + " blocks.");
        current.put(p.getUUID(), n.id());
        src.sendSuccess(() -> Component.literal("Node " + n.id() + " picked (" + describe(n) + ")."), false);
        return 1;
    }

    private static int move(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Node n = currentNode(p);
        if (n == null) return none(src);
        if (!Generators.put(p.level(), n.moved(feet(p)))) return fail(src, Generators.takeRefusal());
        src.sendSuccess(() -> Component.literal("Node " + n.id() + " moved to you; its ramps followed."), false);
        return 1;
    }

    /** Links (or unlinks) your current node and the nearest other one. */
    private static int link(CommandSourceStack src, boolean on) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Node n = currentNode(p);
        if (n == null) return none(src);
        Node other = nearest(p, n);
        if (other == null) return fail(src, "No other node within " + (int) PICK_REACH + " blocks.");
        boolean changed;
        try {
            changed = on ? Generators.link(p.level(), n.id(), other.id()) : Generators.unlink(p.level(), n.id(), other.id());
        } catch (IllegalStateException e) {
            return fail(src, e.getMessage());
        }
        String why = Generators.takeRefusal();
        if (why != null) return fail(src, why);
        if (!changed) return fail(src, "Nodes " + n.id() + " and " + other.id() + (on ? " are already linked." : " aren't linked."));
        src.sendSuccess(() -> Component.literal((on ? "Linked node " : "Unlinked node ") + n.id() + (on ? " to " : " from ") + other.id() + "."), false);
        return 1;
    }

    private static int remove(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Node n = currentNode(p);
        if (n == null) return none(src);
        if (!Generators.remove(p.level(), n.id())) return fail(src, Generators.takeRefusal());
        current.remove(p.getUUID());
        src.sendSuccess(() -> Component.literal("Node " + n.id() + " and its ramps removed."), false);
        return 1;
    }

    private static int info(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Graph g = Generators.graph(p.level().dimension());
        Node n = currentNode(p);
        src.sendSuccess(() -> Component.literal(g.nodes().size() + " nodes, " + g.links().size() + " ramps here. "
            + (n == null ? "No current node." : "Current: node " + n.id() + " (" + describe(n) + ").")), false);
        return g.nodes().size();
    }

    private static int set(CommandSourceStack src, UnaryOperator<Node> how) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Node n = currentNode(p);
        if (n == null) return none(src);
        Node changed;
        try {
            changed = how.apply(n);
        } catch (IllegalArgumentException e) {
            return fail(src, e.getMessage());
        }
        if (!Generators.put(p.level(), changed)) return fail(src, Generators.takeRefusal());
        src.sendSuccess(() -> Component.literal("Node " + n.id() + ": " + describe(changed) + "."), false);
        return 1;
    }

    private static String describe(Node n) {
        String s = String.format(Locale.ROOT, "%s, %s wide, %s high, %.0f degrees%s", n.kind().label(), trim(n.width()),
            trim(n.height()), n.slopeDegrees(), n.surfable() ? "" : " - too flat to surf, you'd stand on it");
        if (n.kind() == Node.Kind.ARC) s += ", " + turn(n.curvature());
        if (n.sides() != Node.Sides.BOTH) s += ", " + n.sides().name().toLowerCase(Locale.ROOT) + " side only";
        if (n.segments() > 0) s += ", " + n.segments() + " pieces";
        if (!n.texture().isEmpty()) s += ", " + net.martipops.surf.core.gen.Palette.name(n.texture());
        if (!n.shape().isEmpty()) {
            s += ", shape " + n.shape() + (net.martipops.surf.core.gen.NodeShapes.get(n.shape()) == null ? " (not here: its mod is missing, so it follows its kind)" : "");
        }
        return s;
    }

    /** What /surf gen set shape takes to go back to the kind's own path. */
    private static final String SHAPE_NONE = "none";

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** An arc's turn: "turns auto", "turns 90° right" (and its bend, as curvature takes it). */
    private static String turn(double curvature) {
        return "turns " + Node.turnText(curvature) + (Node.auto(curvature) ? "" : " (curvature " + trim(curvature) + ")");
    }

    private static int none(CommandSourceStack src) {
        return fail(src, "No current node: /surf gen node places one, /surf gen select picks the nearest.");
    }

    private static int fail(CommandSourceStack src, String why) {
        src.sendFailure(Component.literal(why));
        return 0;
    }
}
