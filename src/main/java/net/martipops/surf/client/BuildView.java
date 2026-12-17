package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.NodeItem;
import net.martipops.surf.Platform;
import net.martipops.surf.RampToolItem;
import net.martipops.surf.ScaffoldItem;
import net.martipops.surf.ZoneItem;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.gen.Generator;
import net.martipops.surf.core.gen.Graph;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.Placement;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Build view on the client (docs/builder-plan.md, step 1): while the player holds a builder item it shows the points,
 * their links, the selected point and where the next one goes, and turns clicks on points into build actions. The
 * points come from the server (SurfNet.BuildView); Placement is shared with it, so the ghost is where the point lands.
 */
public final class BuildView {
    /** One point as build view knows it. */
    /** A point as build view knows it: its joint and kind too, so ridges here bend as the server builds them. */
    public record Point(long id, V3 at, int color, Node.Joint joint, Node.Kind kind) {}

    /**
     * One link as build view draws it: its ends, curve and bend (Node.AUTO: auto), whether they're its own or its
     * first point's, and its ridge sampled along it.
     */
    public record Segment(long from, long to, Node.Kind curve, double bend, int pieces, boolean own, List<V3> ridge) {
        /** Where the bend handle sits: the ridge's middle. */
        public V3 handle() {
            return ridge.get(ridge.size() / 2);
        }
    }

    /** Samples along each drawn link (even, so the handle is a sample). */
    static final int RIDGE_SAMPLES = 16;
    /** How often a drag sends its bend to the server (client ticks), and the smallest change worth sending. */
    private static final int DRAG_SEND_TICKS = 3;
    private static final double DRAG_MIN_CHANGE = 0.005;
    /** Below this the look is too flat to meet the handle's level: the drag follows the grab distance instead. */
    private static final double FLAT_LOOK = 0.15;

    private static List<Point> points = List.of();
    private static Map<Long, Point> byId = Map.of();
    private static long[] links = new long[0];
    private static List<Segment> segments = List.of();
    private static long selected = SurfNet.NodeInfo.NO_NODE;
    private static double distance = Placement.DEFAULT_DISTANCE;
    private static String defaults = "";
    /** The handle being dragged (index into segments) or -1; the grab distance; the bend sent last and when. */
    private static int dragging = -1;
    private static double grabDistance, sentBend;
    private static int sinceSend;

    private BuildView() {}

    public static void onView(SurfNet.BuildView v) {
        List<Point> ps = new ArrayList<>(v.ids().length);
        Map<Long, Point> map = new HashMap<>();
        for (int i = 0; i < v.ids().length; i++) {
            V3 at = new V3(v.at()[3 * i], v.at()[3 * i + 1], v.at()[3 * i + 2]);
            Node.Joint joint;
            try {
                joint = new Node.Joint(v.smooth()[i], v.tensions()[i], v.throughs()[i], Node.Joint.Cap.FLAT);
            } catch (IllegalArgumentException e) {
                joint = Node.Joint.CORNER;
            }
            int k = v.kinds()[i];
            Point p = new Point(v.ids()[i], at, v.colors()[i], joint, k >= 0 && k < Node.Kind.values().length ? Node.Kind.values()[k] : Node.Kind.LINE);
            ps.add(p);
            map.put(p.id(), p);
        }
        points = List.copyOf(ps);
        byId = map;
        links = v.links();
        selected = v.selected();
        distance = v.distance();
        defaults = v.defaults();
        Node.Kind[] kinds = Node.Kind.values();
        List<Segment> segs = new ArrayList<>(links.length / 2);
        for (int i = 0; i + 1 < links.length && i / 2 < v.curves().length; i += 2) {
            int c = v.curves()[i / 2];
            segs.add(new Segment(links[i], links[i + 1], c >= 0 && c < kinds.length ? kinds[c] : Node.Kind.LINE, v.bends()[i / 2], v.pieces()[i / 2],
                i / 2 < v.own().length && v.own()[i / 2], List.of()));
        }
        // While dragging, the handle's own bend stays as the drag has it (the server's answer may lag behind).
        if (dragging >= 0 && dragging < segs.size() && dragging < segments.size()) {
            Segment d = segments.get(dragging);
            Segment now = segs.get(dragging);
            if (now.from() == d.from() && now.to() == d.to()) {
                segs.set(dragging, new Segment(d.from(), d.to(), Node.Kind.ARC, d.bend(), d.pieces(), true, List.of()));
            }
            else dragging = -1;
        } else {
            dragging = -1;
        }
        segments = withRidges(segs);
    }

    /** The segments with their ridges sampled, through the same curve code the server builds ramps with. */
    private static List<Segment> withRidges(List<Segment> segs) {
        Graph g = new Graph();
        for (Point p : points) g.put(Node.at(p.id(), p.at(), p.kind()).withJoint(p.joint()));
        // A link that follows its first point takes that point's curve (its kind is the point's); its own segment
        // is its own. So a 3-point arc point bends the links that follow their points, as on the server.
        for (Segment s : segs) {
            Node from = g.node(s.from());
            if (!s.own() && from != null) g.put(from.withCurvature(bend(s.bend())).withSegments(s.pieces()));
        }
        List<Graph.Link> made = new ArrayList<>(segs.size());
        for (Segment s : segs) {
            Graph.Link l = new Graph.Link(s.from(), s.to());
            try {
                g.link(s.from(), s.to());
                if (s.own()) g.setSegment(l, new Graph.Segment(s.curve(), bend(s.bend()), s.pieces()));
                made.add(l);
            } catch (IllegalArgumentException | IllegalStateException e) {
                made.add(null);
            }
        }
        List<Segment> out = new ArrayList<>(segs.size());
        for (int i = 0; i < segs.size(); i++) {
            Segment s = segs.get(i);
            Graph.Link l = made.get(i);
            List<V3> ridge = l == null ? List.of(g.node(s.from()) == null ? V3.ZERO : g.node(s.from()).at(), g.node(s.to()) == null ? V3.ZERO : g.node(s.to()).at())
                : Generator.ridge(g, l, RIDGE_SAMPLES);
            out.add(new Segment(s.from(), s.to(), s.curve(), s.bend(), s.pieces(), s.own(), List.copyOf(ridge)));
        }
        return List.copyOf(out);
    }

    /** A bend as sent (a float), within the limits; AUTO stays AUTO. */
    private static double bend(double b) {
        return Node.auto(b) ? Node.AUTO : Math.max(-Node.MAX_CURVATURE, Math.min(Node.MAX_CURVATURE, b));
    }

    /** The links as build view draws them. */
    public static List<Segment> segments() {
        return segments;
    }

    /** The handle being dragged, or -1. */
    public static int dragging() {
        return dragging;
    }

    /** A zone build view shows (one the builder made, not a loaded map's) and its marker, at its bottom centre. */
    public record ZoneMark(Zone zone, V3 at) {}

    /** The builder's zones with their markers. */
    public static List<ZoneMark> zoneMarks() {
        List<ZoneMark> out = new ArrayList<>();
        for (Zone z : SurfClient.zones()) {
            if (z.group() != 0 || z.kind() == Zone.Kind.PUSH) continue;
            out.add(new ZoneMark(z, new V3((z.minX() + z.maxX()) / 2, z.minY(), (z.minZ() + z.maxZ()) / 2)));
        }
        return out;
    }

    private enum Aimed { NOTHING, POINT, HANDLE, ZONE }

    /** What the crosshair is on (the nearest along the look of a point, a bend handle and a zone marker), and which. */
    private record Aim(Aimed what, int index) {}

    private static final Aim NO_AIM = new Aim(Aimed.NOTHING, -1);

    private static Aim aim() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return NO_AIM;
        V3 eye = eye(p), dir = look(p).normalized();
        Aim best = NO_AIM;
        double bestAlong = Double.POSITIVE_INFINITY;
        int pt = Placement.pickIndex(points.stream().map(Point::at).toList(), eye, dir, Placement.PICK_REACH);
        if (pt >= 0) {
            best = new Aim(Aimed.POINT, pt);
            bestAlong = points.get(pt).at().sub(eye).dot(dir);
        }
        int h = Placement.pickIndex(segments.stream().map(Segment::handle).toList(), eye, dir, Placement.PICK_REACH);
        if (h >= 0 && segments.get(h).handle().sub(eye).dot(dir) < bestAlong) {
            best = new Aim(Aimed.HANDLE, h);
            bestAlong = segments.get(h).handle().sub(eye).dot(dir);
        }
        List<ZoneMark> marks = zoneMarks();
        int z = Placement.pickIndex(marks.stream().map(ZoneMark::at).toList(), eye, dir, Placement.PICK_REACH);
        if (z >= 0 && marks.get(z).at().sub(eye).dot(dir) < bestAlong) best = new Aim(Aimed.ZONE, z);
        return best;
    }

    /** The segment whose bend handle the crosshair is on (index), or -1 (something nearer along the look wins). */
    public static int pickedHandle() {
        Aim a = aim();
        return a.what() == Aimed.HANDLE ? a.index() : -1;
    }

    /** The zone whose marker the crosshair is on, or null (something nearer along the look wins). */
    public static ZoneMark pickedZone() {
        Aim a = aim();
        if (a.what() != Aimed.ZONE) return null;
        List<ZoneMark> marks = zoneMarks();
        return a.index() < marks.size() ? marks.get(a.index()) : null;
    }

    /**
     * Right-click in build view: on a bend handle it starts a drag (held right-click bends the segment), on a zone's
     * marker it opens that zone's settings; either way the click does nothing else. True if build view took it.
     */
    public static boolean use() {
        if (dragging >= 0) return true;
        if (!active()) return false;
        ZoneMark zm = pickedZone();
        if (zm != null) {
            ZoneScreen.query(SurfNet.ZoneRef.of(zm.zone()));
            return true;
        }
        int h = pickedHandle();
        if (h < 0) return false;
        LocalPlayer p = Minecraft.getInstance().player;
        Hints.did(Hints.Hint.BEND);
        dragging = h;
        grabDistance = segments.get(h).handle().sub(eye(p)).length();
        sentBend = segments.get(h).curve() == Node.Kind.ARC ? segments.get(h).bend() : Double.NaN;
        sinceSend = DRAG_SEND_TICKS;
        return true;
    }

    /** Each client tick: a drag follows the crosshair while right-click is held, and ends (sending its bend) when it isn't. */
    static void tick(boolean useHeld) {
        if (dragging < 0) return;
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || dragging >= segments.size()) {
            dragging = -1;
            return;
        }
        Segment s = segments.get(dragging);
        Point a = byId.get(s.from()), b = byId.get(s.to());
        if (a == null || b == null) {
            dragging = -1;
            return;
        }
        V3 eye = eye(p), dir = look(p).normalized();
        // Where the crosshair is: on the handle's level if the look meets it within reach, else at the grab distance.
        double level = s.handle().y;
        V3 target = eye.add(dir.mul(grabDistance));
        if (Math.abs(dir.y) > FLAT_LOOK) {
            double t = (level - eye.y) / dir.y;
            if (t > 0 && t <= Placement.PICK_REACH) target = eye.add(dir.mul(t));
        }
        double bend = Generator.bendThrough(a.at(), b.at(), target);
        // The drawn curve follows at once; the server hears every few ticks and on letting go.
        List<Segment> segs = new ArrayList<>(segments);
        segs.set(dragging, new Segment(s.from(), s.to(), Node.Kind.ARC, bend, s.pieces(), true, List.of()));
        segments = withRidges(segs);
        sinceSend++;
        boolean changed = Double.isNaN(sentBend) || Math.abs(bend - sentBend) >= DRAG_MIN_CHANGE;
        if (changed && (sinceSend >= DRAG_SEND_TICKS || !useHeld)) {
            Platform.toServer(new SurfNet.SegmentEdit(s.from(), s.to(), true, Node.Kind.ARC.ordinal(), bend, s.pieces()));
            sentBend = bend;
            sinceSend = 0;
        }
        if (!useHeld) dragging = -1;
    }

    /** Back to nothing (left the world). */
    public static void clear() {
        points = List.of();
        byId = Map.of();
        links = new long[0];
        segments = List.of();
        dragging = -1;
        selected = SurfNet.NodeInfo.NO_NODE;
    }

    public static List<Point> points() {
        return points;
    }

    /** The links as from/to id pairs. */
    public static long[] links() {
        return links;
    }

    public static Point point(long id) {
        return byId.get(id);
    }

    public static Point selected() {
        return byId.get(selected);
    }

    public static double distance() {
        return distance;
    }

    /** The player's defaults for new ramps, as the server describes them ("8 x 5, 51 deg, smooth stone"). */
    public static String defaults() {
        return defaults;
    }

    /** Whether a node item is in either hand. */
    public static boolean holdingNodeItem() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && (p.getMainHandItem().getItem() instanceof NodeItem || p.getOffhandItem().getItem() instanceof NodeItem);
    }

    /** Whether an item makes build view show. */
    public static boolean builderItem(Item item) {
        return item instanceof NodeItem || item instanceof ZoneItem || item instanceof ScaffoldItem || item instanceof RampToolItem;
    }

    /** Build view shows while a builder item is in either hand. */
    public static boolean active() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && (builderItem(p.getMainHandItem().getItem()) || builderItem(p.getOffhandItem().getItem()));
    }

    private static V3 eye(LocalPlayer p) {
        return new V3(p.getX(), p.getEyeY(), p.getZ());
    }

    private static V3 look(LocalPlayer p) {
        Vec3 l = p.getLookAngle();
        return new V3(l.x, l.y, l.z);
    }

    /** The point the crosshair is on, or null (as the server picks it). */
    public static Point picked() {
        Aim a = aim();
        return a.what() == Aimed.POINT ? points.get(a.index()) : null;
    }

    /** Where a node item would place the next point now, or null when it would pick a point instead. */
    public static Placement.Target ghost() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        boolean zone = holdingZoneItem(), scaffold = holdingScaffold();
        if (p == null || !(zone || scaffold || p.getMainHandItem().getItem() instanceof NodeItem || p.getOffhandItem().getItem() instanceof NodeItem)) {
            return null;
        }
        V3 hit = null;
        if (mc.hitResult instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK) {
            hit = new V3(b.getLocation().x, b.getLocation().y, b.getLocation().z);
        }
        // On a block, scaffold places as any block does (the game shows where); only in the air is there a ghost.
        if (scaffold && !zone) return hit != null ? null : Placement.target(eye(p), look(p), null, distance, null);
        V3 eye = eye(p);
        // A point, handle or zone marker drawn in front of the block takes the click instead.
        V3 on = aimedAt(aim());
        if (on != null && (hit == null || on.sub(eye).length() <= hit.sub(eye).length() + Placement.PICK_RADIUS)) return null;
        if (dragging >= 0) return null;
        Point sel = zone ? null : selected();
        return Placement.target(eye, look(p), hit, distance, sel == null ? null : sel.at());
    }

    /** Where the aimed thing is, or null for nothing. */
    private static V3 aimedAt(Aim a) {
        return switch (a.what()) {
            case POINT -> points.get(a.index()).at();
            case HANDLE -> segments.get(a.index()).handle();
            case ZONE -> {
                List<ZoneMark> marks = zoneMarks();
                yield a.index() < marks.size() ? marks.get(a.index()).at() : null;
            }
            case NOTHING -> null;
        };
    }

    /** What a zone is called on screen: "start zone", "checkpoint 2", "finish zone (Bonus 1)", "reset zone". */
    public static String zoneName(Zone z) {
        String name = switch (z.kind()) {
            case START -> "start zone";
            case END -> "finish zone";
            case CHECKPOINT -> "checkpoint " + z.index();
            case TELEPORT -> "reset zone";
            case PUSH -> "push";
        };
        return z.track() == Zone.MAIN ? name : name + " (" + Zone.trackName(z.track()) + ")";
    }

    /** Whether Surf Scaffold is in either hand (its ghost is the block it would fill), and no node or zone item. */
    public static boolean holdingScaffold() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && (p.getMainHandItem().getItem() instanceof ScaffoldItem || p.getOffhandItem().getItem() instanceof ScaffoldItem);
    }

    /** Whether a zone item is in either hand (its ghost is a zone box). */
    public static boolean holdingZoneItem() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && (p.getMainHandItem().getItem() instanceof ZoneItem || p.getOffhandItem().getItem() instanceof ZoneItem);
    }

    /**
     * Left-click in build view: on a point, it goes (sneak: leaving a gap) and the click does nothing else. True if
     * build view took the click.
     */
    public static boolean attack() {
        if (!active()) return false;
        ZoneMark zm = pickedZone();
        if (zm != null) {
            Platform.toServer(SurfNet.ZoneEdit.removing(SurfNet.ZoneRef.of(zm.zone())));
            return true;
        }
        Point p = picked();
        if (p == null) return false;
        LocalPlayer player = Minecraft.getInstance().player;
        Platform.toServer(new SurfNet.Build(player.isShiftKeyDown() ? SurfNet.Build.REMOVE_GAP : SurfNet.Build.REMOVE, p.id(), 0));
        return true;
    }

    /** Sneak + scroll in build view changes the build distance; true if it took the scroll. */
    public static boolean scroll(double amount) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || !active() || !p.isShiftKeyDown() || amount == 0) return false;
        distance = Placement.clampDistance(distance + Math.signum(amount) * Placement.DISTANCE_STEP);
        Platform.toServer(new SurfNet.Build(SurfNet.Build.DISTANCE, SurfNet.NodeInfo.NO_NODE, (float) distance));
        return true;
    }

    /** The undo and redo keys (only while holding a builder item). */
    static void undo(boolean redo) {
        if (!active()) return;
        Platform.toServer(new SurfNet.Build(redo ? SurfNet.Build.REDO : SurfNet.Build.UNDO, SurfNet.NodeInfo.NO_NODE, 0));
    }

    /** The HUD lines for build view: distance, the snap, and what the keys do. */
    static List<String> hudLines() {
        if (!active()) return List.of();
        Placement.Target t = ghost();
        Point pick = picked();
        ZoneMark zm = pick == null ? pickedZone() : null;
        String what = dragging >= 0 ? String.format(Locale.ROOT, "Bending: %.2f %s (let go to keep it, Z undoes)", Math.abs(segments.get(dragging).bend()),
                segments.get(dragging).bend() >= 0 ? "right" : "left")
            : pick != null ? "On a point: right-click selects, sneak + right-click links, left-click removes"
            : zm != null ? "On a " + zoneName(zm.zone()) + ": right-click or N for its settings, left-click removes it"
            : pickedHandle() >= 0 ? "On a segment's handle: hold right-click and move to bend it"
            : t == null ? "" : t.snap() == Placement.Snap.LEVEL ? "Snap: level with the selected point" : "Snap: half-block grid";
        List<String> lines = new ArrayList<>(List.of(String.format(Locale.ROOT, "Build distance %.0f (sneak + scroll)", distance), what,
            "Z undo, Y redo, " + key(SurfClient.NODE_KEY) + " settings, " + key(SurfClient.QUICK_KEY) + " quick menu"));
        if (holdingNodeItem() && pick == null && !defaults.isEmpty()) {
            // What the next point is placed with: a linked one copies the selected point, a new ramp takes the defaults.
            lines.add(selected() != null ? "Next point copies the selected one; sneak: a new ramp, " + defaults
                : "New ramp: " + defaults + " (" + key(SurfClient.NODE_KEY) + " or " + key(SurfClient.QUICK_KEY) + " here to change)");
        }
        return lines;
    }

    private static String key(net.minecraft.client.KeyMapping k) {
        return k.getTranslatedKeyMessage().getString();
    }
}
