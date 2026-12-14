package net.martipops.surf.server;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.Platform;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Generator;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.NodeShapes;
import net.martipops.surf.core.gen.Palette;
import net.martipops.surf.net.SurfNet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The quick-settings panel's server side (the same in creative and survival): which node a player may tune, and
 * applying their changes. Anyone may tune a point within reach (as far as points can be placed); outside creative
 * its kind stays the item it was placed with.
 */
public final class NodePanel {
    /** How far from the player a node can be tuned (blocks). */
    public static final double REACH = 8;
    /** How far a looked-at point may be: as far as points can be placed. */
    private static final double LOOK_REACH = net.martipops.surf.core.gen.Placement.PICK_REACH;
    /** The furthest one settings-screen edit may move a point (blocks): nudges, not teleports. */
    private static final double MAX_NUDGE = 1;

    private NodePanel() {}

    /** The panel's node: the point the crosshair is on, else the nearest the player may tune; answered with NodeInfo. */
    public static void query(ServerPlayer p, SurfNet.NodeQuery q) {
        if (q.id() == SurfNet.NodeInfo.DEFAULTS) {
            reply(p, Builder.defaults(p), "");
            return;
        }
        Node n = null;
        if (q.id() != SurfNet.NodeInfo.NO_NODE) {
            Node looked = Generators.graph(p.level().dimension()).node(q.id());
            if (looked != null && looked.at().sub(Builder.eye(p)).length() <= LOOK_REACH) n = looked;
        }
        if (n == null) n = nearest(p);
        if (n == null) {
            reply(p, null, "No ramp node within " + (int) REACH + " blocks: place one with a ramp node item.");
            return;
        }
        GenCommands.setCurrent(p, n.id());
        reply(p, n, "");
    }

    /** The panel's changes: checked (the player may tune it, the values are allowed), applied, answered. */
    public static void edit(ServerPlayer p, SurfNet.NodeEdit e) {
        if (!ServerRules.mayBuild(p)) {
            reply(p, null, ServerRules.NO_BUILD);
            return;
        }
        if (e.id() == SurfNet.NodeInfo.DEFAULTS) {
            editDefaults(p, e);
            return;
        }
        ServerLevel level = p.level();
        Node n = Generators.graph(level.dimension()).node(e.id());
        if (n == null || !mayTune(p, n)) {
            reply(p, null, "That node is gone or out of reach.");
            return;
        }
        Node.Kind[] kinds = Node.Kind.values();
        Node.Sides[] sides = Node.Sides.values();
        // A shape: none, one the server has, or the node's own (kept even if its mod is gone).
        boolean shapeOk = e.shape().isEmpty() || e.shape().equals(n.shape()) || NodeShapes.get(e.shape()) != null;
        if (e.kind() < 0 || e.kind() >= kinds.length || e.sides() < 0 || e.sides() >= sides.length || !Palette.allowed(e.texture()) || !shapeOk) {
            reply(p, n, "Not allowed.");
            return;
        }
        Node.Kind kind = kindLocked(p, n) ? n.kind() : kinds[e.kind()];
        V3 at = new V3(e.x(), e.y(), e.z());
        // A nudge, not a teleport: the point may move at most this far in one edit, and stays in reach.
        if (!at.isFinite() || at.sub(n.at()).length() > MAX_NUDGE || at.sub(Builder.eye(p)).length() > LOOK_REACH) {
            reply(p, n, "Too far: move a point a little at a time, and stay near it.");
            return;
        }
        Node changed;
        try {
            Node.Joint joint = e.joint().joint();
            // Through names a neighbour that may carry on here, or none (the straightest).
            if (joint.through() != Node.Joint.AUTO
                && !Generator.throughOptions(Generators.graph(level.dimension()), n.id()).contains(joint.through())) {
                joint = joint.withThrough(Node.Joint.AUTO);
            }
            changed = new Node(n.id(), at, kind, e.width(), e.height(), e.curvature(), n.segments(), sides[e.sides()], n.color(), e.texture(),
                e.shape(), e.bank(), e.bias(), joint, e.profile().profile());
        } catch (IllegalArgumentException ex) {
            reply(p, n, ex.getMessage());
            return;
        }
        String note = changed.equals(n) ? "" : Builder.edit(p, "node " + n.id(), () -> Generators.put(level, changed));
        // What the point is now (a refused change, too much or unpaid, left it as it was), and why if refused.
        Node now = Generators.graph(level.dimension()).node(n.id());
        reply(p, now != null ? now : n, note);
    }

    /**
     * The settings screen on the player's defaults for new ramps: the same limits as a point's, but no place, kind
     * (the item gives it) or neighbours, and no undo step (nothing in the world changes).
     */
    private static void editDefaults(ServerPlayer p, SurfNet.NodeEdit e) {
        Node d = Builder.defaults(p);
        Node.Sides[] sides = Node.Sides.values();
        boolean shapeOk = e.shape().isEmpty() || NodeShapes.get(e.shape()) != null;
        if (e.sides() < 0 || e.sides() >= sides.length || !Palette.allowed(e.texture()) || !shapeOk) {
            reply(p, d, "Not allowed.");
            return;
        }
        Node changed;
        try {
            changed = new Node(d.id(), d.at(), d.kind(), e.width(), e.height(), e.curvature(), d.segments(), sides[e.sides()], d.color(), e.texture(),
                e.shape(), e.bank(), e.bias(), e.joint().joint().withThrough(Node.Joint.AUTO), e.profile().profile());
        } catch (IllegalArgumentException ex) {
            reply(p, d, ex.getMessage());
            return;
        }
        reply(p, changed.equals(d) ? d : Builder.setDefaults(p, changed), "");
    }

    /** A segment's settings from the screen: the link must be out of a node the player may tune. */
    public static void segment(ServerPlayer p, SurfNet.SegmentEdit e) {
        if (!ServerRules.mayBuild(p)) {
            reply(p, null, ServerRules.NO_BUILD);
            return;
        }
        ServerLevel level = p.level();
        Graph g = Generators.graph(level.dimension());
        Node n = g.node(e.from());
        Graph.Link link = new Graph.Link(e.from(), e.to());
        if (n == null || !mayTune(p, n) || !g.links().contains(link)) {
            reply(p, null, "That segment is gone or out of reach.");
            return;
        }
        Graph.Segment s = null;
        if (e.own()) {
            Node.Kind[] kinds = Node.Kind.values();
            if (e.curve() < 0 || e.curve() >= kinds.length) {
                reply(p, n, "Not allowed.");
                return;
            }
            try {
                s = new Graph.Segment(kinds[e.curve()], e.bend(), e.pieces());
            } catch (IllegalArgumentException ex) {
                reply(p, n, ex.getMessage());
                return;
            }
        }
        Graph.Segment want = s;
        boolean same = want == null ? !g.ownSegment(link) : g.ownSegment(link) && want.equals(g.segment(link));
        String note = same ? "" : Builder.edit(p, "segment " + link.from() + " " + link.to(), () -> Generators.setSegment(level, link, want));
        reply(p, Generators.graph(level.dimension()).node(e.from()), note);
    }

    private static void reply(ServerPlayer p, Node n, String note) {
        if (n == null) {
            Platform.toPlayer(p, SurfNet.NodeInfo.none(note));
            return;
        }
        if (n.id() == SurfNet.NodeInfo.DEFAULTS) {
            // The defaults: no place, neighbours or segments; the kind is the item's.
            Platform.toPlayer(p, new SurfNet.NodeInfo(n.id(), n.kind().ordinal(), n.width(), n.height(), n.curvature(), n.sides().ordinal(),
                n.texture(), true, note, n.shape(), NodeShapes.ids(), 0, 0, 0, n.bank(), n.bias(), List.of(), SurfNet.JointInfo.of(n.joint()),
                List.of(), Node.Joint.AUTO, false, SurfNet.ProfileInfo.of(n.profile())));
            return;
        }
        Graph g = Generators.graph(p.level().dimension());
        List<SurfNet.SegmentInfo> segs = new ArrayList<>();
        for (Graph.Link l : g.outOf(n.id())) {
            Graph.Segment s = g.segment(l);
            segs.add(new SurfNet.SegmentInfo(l.to(), g.ownSegment(l), s.curve().ordinal(), s.bend(), s.pieces()));
        }
        Platform.toPlayer(p, new SurfNet.NodeInfo(n.id(), n.kind().ordinal(), n.width(), n.height(), n.curvature(), n.sides().ordinal(),
            n.texture(), kindLocked(p, n), note, n.shape(), NodeShapes.ids(), n.at().x, n.at().y, n.at().z, n.bank(), n.bias(), segs,
            SurfNet.JointInfo.of(n.joint()), Generator.throughOptions(g, n.id()), Generator.carriesOn(g, n.id()),
            g.into(n.id()).size() + g.outOf(n.id()).size() == 1, SurfNet.ProfileInfo.of(n.profile())));
    }

    /** In survival the kind is the item the point was placed with: changing it would swap items for free. */
    static boolean kindLocked(ServerPlayer p, Node n) {
        return !p.isCreative();
    }

    /** Anyone may tune a point in reach: points are placed with items, like blocks. */
    private static boolean mayTune(ServerPlayer p, Node n) {
        return n.at().sub(Builder.eye(p)).length() <= LOOK_REACH;
    }

    private static Node nearest(ServerPlayer p) {
        V3 at = new V3(p.getX(), p.getY(), p.getZ());
        Node best = null;
        double bestD = REACH;
        for (Node n : Generators.graph(p.level().dimension()).nodes()) {
            double d = n.at().sub(at).length();
            if (d <= bestD) {
                bestD = d;
                best = n;
            }
        }
        return best;
    }
}
