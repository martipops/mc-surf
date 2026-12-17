package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.Platform;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.Palette;
import net.martipops.surf.core.gen.Presets;
import net.martipops.surf.core.gen.Profile;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * The settings screen for a ramp point (docs/builder-plan.md D7): the node key (N) on a point, like a command block.
 * Four tabs: Point (nudge it, bank, joint, tension, branch carry-on, end cap), Segment (the point's kind, curve and shape, then each link out of it: follow
 * the point, or its own curve, bend and pieces), Ramp (width, height, each face's slope, sides, presets, copy and
 * paste), Block (the palette).
 * Every click applies at once (the server checks it and answers, and it's one undo step), so the ramp changes behind
 * the screen: the panel sits on the left and the world stays visible. The game doesn't pause.
 */
public final class NodeScreen extends Screen {
    private static final int PANEL_LEFT = 6, PANEL_WIDTH = 236, ROW = 22, BUTTON_HEIGHT = 20, GAP = 4, LABEL_WIDTH = 64, STEP_WIDTH = 20;
    private static final int TITLE_Y = 6, TABS_Y = 18, TOP = TABS_Y + ROW + GAP;
    private static final int SWATCH = 22, SWATCHES_PER_ROW = 8, ICON_INSET = 3;
    private static final int TEXT_COLOUR = 0xFFFFFFFF, NOTE_COLOUR = 0xFFA0A0A0, WARN_COLOUR = 0xFFFF8060, PICKED_COLOUR = 0xFFFFD040;
    private static final int PANEL_COLOUR = 0xF4101018, PREVIEW_COLOUR = 0xFF8FC0FF, PREVIEW_BASE_COLOUR = 0xFF606070;
    /**
     * The box right of the panel: the cross-section (how many pixels a block is at most), its slopes, then any
     * warning or note, wrapped, in up to NOTE_LINES lines.
     */
    private static final int PREVIEW_GAP = 10, PREVIEW_W = 140, PREVIEW_H = 80, PREVIEW_MAX_SCALE = 8, NOTE_LINES = 6;
    /** Preset buttons per row. */
    private static final int PRESETS_PER_ROW = 3;
    /** Scale's step: the size times this (or divided by it), as the quick menu's Bigger and Smaller. */
    private static final double SCALE_STEP = QuickMenu.SCALE_STEP;
    private static final double SIZE_STEP = 1, NUDGE_STEP = 0.5, BANK_STEP = 5, SLOPE_STEP = 1, TENSION_STEP = 0.1;
    /** An arc's turn step (degrees), and the Auto button's width beside it. */
    private static final double TURN_STEP = 15;
    private static final int AUTO_WIDTH = 34;
    /** A turn this close to a step counts as on it (degrees), so a step from it goes to the next one. */
    private static final double ON_STEP = 1e-6;
    /** Pieces step on a segment (0 is automatic: about one a block). */
    private static final int PIECES_STEP = 4;
    /** A pipe's steps: wall (blocks), panels round the ring (4 keeps a half and a quarter whole), turning (degrees). */
    private static final double WALL_STEP = 0.25, PIPE_BANK_STEP = Profile.SLOT_STEP;
    private static final int PANELS_STEP = 4;

    enum Tab { POINT, SEGMENT, RAMP, BLOCK }

    /** The tab and segment shown, kept between openings. */
    private static Tab tab = Tab.RAMP;
    private static int segmentIndex;
    /** Copied ramp settings (Copy, Paste), kept between openings. */
    private static SurfNet.NodeInfo copied;

    private SurfNet.NodeInfo info;
    /** Where each palette swatch sits (x, y), to draw its icon and the picked frame. */
    private final List<int[]> swatchAt = new ArrayList<>();
    /** The row labels of the open tab and their y. */
    private final List<String> labels = new ArrayList<>();
    private final List<Integer> labelY = new ArrayList<>();

    private NodeScreen(SurfNet.NodeInfo info) {
        super(Component.literal("Ramp point"));
        this.info = info;
    }

    /**
     * Whether the player asked for the screen (the node key) and the answer hasn't come yet: only that answer opens
     * it. Answers to edits (the screen's own, or a bend handle drag) only refresh a screen that's open.
     */
    private static boolean asked;

    /**
     * The node key: ask the server for the point the crosshair is on; on a zone's marker, that zone. On nothing: with
     * a node item in hand, the defaults new ramps start with; else the nearest point.
     */
    static void request() {
        BuildView.ZoneMark zm = BuildView.pickedZone();
        if (zm != null) {
            ZoneScreen.query(SurfNet.ZoneRef.of(zm.zone()));
            return;
        }
        BuildView.Point p = BuildView.picked();
        query(p != null ? p.id() : BuildView.holdingNodeItem() ? SurfNet.NodeInfo.DEFAULTS : SurfNet.NodeInfo.NO_NODE);
    }

    /** Whether the screen shows the defaults for new ramps (not a point). */
    private boolean onDefaults() {
        return info.id() == SurfNet.NodeInfo.DEFAULTS;
    }

    /** A build op on the shown point, then the point again (the op changes it on the server). */
    private void op(int op, float value) {
        Platform.toServer(new SurfNet.Build(op, info.id(), value));
        query(info.id());
    }

    /** Asks for the screen on this point (NO_NODE: the nearest), as the node key does (the self-test uses it too). */
    public static void query(long id) {
        asked = true;
        Platform.toServer(new SurfNet.NodeQuery(id));
    }

    /** The server's answer: open the screen (if asked), or refresh it, or say why there's none. */
    public static void onInfo(SurfNet.NodeInfo info) {
        Minecraft mc = Minecraft.getInstance();
        boolean wanted = asked;
        asked = false;
        if (info.id() == SurfNet.NodeInfo.NO_NODE) {
            if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(info.note()));
            if (mc.screen instanceof NodeScreen) mc.setScreen(null);
            return;
        }
        if (mc.screen instanceof NodeScreen s && s.info.id() == info.id()) {
            s.info = info;
            s.rebuildWidgets();
        } else if (mc.screen instanceof SectionScreen ss && ss.parent().info.id() == info.id()) {
            // Drawing its section: the point's screen underneath is kept up to date for when it comes back.
            ss.parent().info = info;
        } else if (wanted) {
            mc.setScreen(new NodeScreen(info));
        }
    }

    /** Opens a tab on the shown screen (the self-test's pictures of each). */
    static void showTab(Tab t) {
        tab = t;
        if (Minecraft.getInstance().screen instanceof NodeScreen s) s.rebuildWidgets();
    }

    /** The node shown (for the self-test), or null. */
    public static SurfNet.NodeInfo shown() {
        return Minecraft.getInstance().screen instanceof NodeScreen s ? s.info : null;
    }

    /** Sends a change, as a click on the screen does (the self-test uses it too). */
    public static void send(SurfNet.NodeInfo i) {
        Platform.toServer(i.edit());
    }

    /** Sends a segment change, as a click on the Segment tab does (the self-test uses it too). */
    public static void sendSegment(long from, SurfNet.SegmentInfo s) {
        Platform.toServer(new SurfNet.SegmentEdit(from, s.to(), s.own(), s.curve(), s.bend(), s.pieces()));
    }

    /** The node the screen shows, as core sees it (for slopes, the cross-section and presets). */
    private static Node node(SurfNet.NodeInfo i) {
        return new Node(i.id(), new V3(i.x(), i.y(), i.z()), Node.Kind.values()[i.kind()], i.width(), i.height(), i.curvature(), 0,
            Node.Sides.values()[i.sides()], Node.DEFAULT_COLOR, i.texture(), i.shape(), i.bank(), i.bias(), i.joint().joint(),
            i.profile().profile());
    }

    /** Info with a node's settings in place of the shown ones (what the server says about its links kept). */
    private SurfNet.NodeInfo with(Node n) {
        SurfNet.NodeInfo i = info;
        return new SurfNet.NodeInfo(i.id(), n.kind().ordinal(), n.width(), n.height(), n.curvature(), n.sides().ordinal(), n.texture(),
            i.kindLocked(), "", n.shape(), i.shapes(), n.at().x, n.at().y, n.at().z, n.bank(), n.bias(), i.segments(),
            SurfNet.JointInfo.of(n.joint()), i.throughOptions(), i.carriesOn(), i.end(), SurfNet.ProfileInfo.of(n.profile()));
    }

    /** Applies a change to the shown node (if it's allowed: limits are checked here and again on the server). */
    private void change(java.util.function.UnaryOperator<Node> f) {
        Node n;
        try {
            n = f.apply(node(info));
        } catch (IllegalArgumentException e) {
            info = info.withNote(e.getMessage());
            rebuildWidgets();
            return;
        }
        info = with(n);
        send(info);
        rebuildWidgets();
    }

    /** The shape after this one: the kind's own, then each of the server's in turn, then the kind's own again. */
    static String nextShape(String shape, List<String> shapes) {
        int at = shapes.indexOf(shape);
        if (shape.isEmpty()) return shapes.isEmpty() ? Node.NO_SHAPE : shapes.get(0);
        return at < 0 || at + 1 >= shapes.size() ? Node.NO_SHAPE : shapes.get(at + 1);
    }

    private static double clampSize(double v) {
        return Math.max(Node.MIN_SIZE, Math.min(Node.MAX_SIZE, v));
    }

    /** A bank within what the node's profile allows (a pipe turns all the way round). */
    private static double clampBank(Node n, double v) {
        double max = Node.maxBank(n.profile());
        return Math.max(-max, Math.min(max, v));
    }

    /** A bank step: fine for a ramp's faces, coarse for turning a pipe round. */
    private static double bankStep(Node n) {
        return n.profile().pipe() ? PIPE_BANK_STEP : BANK_STEP;
    }

    /** The profile buttons' labels (Profile.Type order), short to fit four across; the tooltip names each in full. */
    private static final String[] PROFILE_BUTTONS = {"Ramp", "Tube", "Half", "Qtr", "Drawn"};

    private static double wall(double w) {
        return Math.max(Profile.MIN_WALL, Math.min(Profile.MAX_WALL, w));
    }

    private static int panels(int n) {
        return Math.max(Profile.MIN_PANELS, Math.min(Profile.MAX_PANELS, n));
    }

    private static double slot(double degrees) {
        return Math.max(0, Math.min(Profile.MAX_SLOT, degrees));
    }

    /**
     * The bend one turn step from this one (way: 1 more to the right, -1 more to the left), to the next whole step:
     * an old save's 106 degrees goes to 120 or 105. From auto, from straight.
     */
    private static double stepTurn(double bend, int way) {
        double deg = Node.auto(bend) ? 0 : Node.turnDegrees(bend);
        double steps = way > 0 ? Math.floor(deg / TURN_STEP + ON_STEP) + 1 : Math.ceil(deg / TURN_STEP - ON_STEP) - 1;
        return Node.bendFor(steps * TURN_STEP);
    }

    /**
     * A turn row: a stepper showing the turn ("90° right", "auto"), or idle when it isn't an arc, and an Auto button
     * that carries on from the ramp before it.
     */
    private void turnRow(int y, double bend, boolean active, String idle, java.util.function.DoubleConsumer set) {
        int stepperW = valueW() - AUTO_WIDTH - GAP;
        stepper(valueX(), y, stepperW, active ? Node.turnText(bend) : idle, () -> set.accept(stepTurn(bend, -1)),
            () -> set.accept(stepTurn(bend, 1)), active);
        Button auto = Button.builder(Component.literal("Auto"), b -> set.accept(Node.AUTO))
            .bounds(valueX() + stepperW + GAP, y, AUTO_WIDTH, BUTTON_HEIGHT)
            .tooltip(Tooltip.create(Component.literal("Turn as far as carries on from the ramp before it, so there's no corner"))).build();
        auto.active = active && !Node.auto(bend);
        addRenderableWidget(auto);
    }

    /** A kind on a button: "Line", "Arc", "Spline", "3-point". */
    private static String kindButton(Node.Kind k) {
        return k == Node.Kind.ARC3 ? "3-point" : title(k.name());
    }

    @Override
    protected void init() {
        swatchAt.clear();
        labels.clear();
        labelY.clear();
        // Tabs: the open one is shown pressed.
        Tab[] tabs = Tab.values();
        int tw = (PANEL_WIDTH - (tabs.length - 1) * GAP) / tabs.length;
        for (Tab t : tabs) {
            Button b = Button.builder(Component.literal(title(t.name())), btn -> {
                tab = t;
                rebuildWidgets();
            }).bounds(PANEL_LEFT + t.ordinal() * (tw + GAP), TABS_Y, tw, BUTTON_HEIGHT).build();
            b.active = tab != t;
            addRenderableWidget(b);
        }
        int y = switch (tab) {
            case POINT -> pointTab(TOP);
            case SEGMENT -> segmentTab(TOP);
            case RAMP -> rampTab(TOP);
            case BLOCK -> blockTab(TOP);
        };
        addRenderableWidget(Button.builder(Component.literal("Done"), btn -> onClose())
            .bounds(PANEL_LEFT + PANEL_WIDTH / 4, y + GAP, PANEL_WIDTH / 2, BUTTON_HEIGHT).build());
    }

    private int valueX() {
        return PANEL_LEFT + LABEL_WIDTH;
    }

    private int valueW() {
        return PANEL_WIDTH - LABEL_WIDTH;
    }

    private void label(String text, int y) {
        labels.add(text);
        labelY.add(y);
    }

    /**
     * Point: nudge each axis by half a block, bank, the joint (corner or smooth), spline tension, and where it
     * applies which link carries on through a branch or merge, and the cap where a chain ends.
     */
    private int pointTab(int y) {
        String[] axes = {"X", "Y", "Z"};
        // The defaults have no place.
        for (int a = 0; a < axes.length && !onDefaults(); a++) {
            int axis = a;
            double v = axis == 0 ? info.x() : axis == 1 ? info.y() : info.z();
            label(axes[a], y);
            stepper(valueX(), y, valueW(), trim(v), () -> nudge(axis, -NUDGE_STEP), () -> nudge(axis, NUDGE_STEP), true);
            y += ROW;
        }
        label("Bank", y);
        String bank = info.bank() == 0 ? (info.profile().profile().pipe() ? "upright" : "flat")
            : String.format(Locale.ROOT, info.profile().profile().pipe() ? "turned %.0f deg %s" : "%.0f deg, %s side down", Math.abs(info.bank()),
                info.bank() > 0 ? "right" : "left");
        stepper(valueX(), y, valueW(), bank, () -> change(n -> n.withBank(clampBank(n, n.bank() - bankStep(n)))),
            () -> change(n -> n.withBank(clampBank(n, n.bank() + bankStep(n)))), true);
        y += ROW;
        Node.Joint j = info.joint().joint();
        label("Joint", y);
        int half = (valueW() - GAP) / 2;
        Button corner = Button.builder(Component.literal("Corner"), btn -> change(n -> n.withJoint(n.joint().withSmooth(false))))
            .bounds(valueX(), y, half, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("The ramps meet at an angle"))).build();
        corner.active = j.smooth();
        addRenderableWidget(corner);
        Button smooth = Button.builder(Component.literal("Smooth"), btn -> change(n -> n.withJoint(n.joint().withSmooth(true))))
            .bounds(valueX() + half + GAP, y, half, BUTTON_HEIGHT)
            .tooltip(Tooltip.create(Component.literal("The ramps bend near the point so the ridge has no corner"))).build();
        smooth.active = !j.smooth();
        addRenderableWidget(smooth);
        y += ROW;
        label("Tension", y);
        String tension = j.tension() == 0 ? "0 (splines)" : String.format(Locale.ROOT, "%.1f %s", j.tension(), j.tension() > 0 ? "tighter" : "looser");
        stepper(valueX(), y, valueW(), tension, () -> change(n -> n.withJoint(n.joint().withTension(tension(n.joint().tension() - TENSION_STEP)))),
            () -> change(n -> n.withJoint(n.joint().withTension(tension(n.joint().tension() + TENSION_STEP)))), true);
        y += ROW;
        List<Long> options = info.throughOptions();
        if (!options.isEmpty()) {
            // A click steps through: automatic (the straightest), then each neighbour that may carry on.
            label("Carries on", y);
            String which = j.through() == Node.Joint.AUTO ? String.format(Locale.ROOT, "auto (to point %d)", info.carriesOn())
                : "to point " + j.through();
            addRenderableWidget(Button.builder(Component.literal(which), btn -> change(n -> n.withJoint(n.joint().withThrough(nextThrough(j.through(), options)))))
                .bounds(valueX(), y, valueW(), BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal("Which ramp joins on through this branch; the others start here"))).build());
            y += ROW;
        }
        if (info.end()) {
            label("End", y);
            for (Node.Joint.Cap c : Node.Joint.Cap.values()) {
                Button b = Button.builder(Component.literal(title(c.name())), btn -> change(n -> n.withJoint(n.joint().withCap(c))))
                    .bounds(valueX() + c.ordinal() * (half + GAP), y, half, BUTTON_HEIGHT).build();
                b.active = j.cap() != c;
                addRenderableWidget(b);
            }
            y += ROW;
        }
        return y;
    }

    /** The through after this one: automatic, then each option in turn, then automatic again. */
    static long nextThrough(long through, List<Long> options) {
        int at = options.indexOf(through);
        if (through == Node.Joint.AUTO) return options.isEmpty() ? Node.Joint.AUTO : options.get(0);
        return at < 0 || at + 1 >= options.size() ? Node.Joint.AUTO : options.get(at + 1);
    }

    private static double tension(double t) {
        return Math.max(-Node.Joint.MAX_TENSION, Math.min(Node.Joint.MAX_TENSION, Math.round(t / TENSION_STEP) * TENSION_STEP));
    }

    private void nudge(int axis, double by) {
        change(n -> n.moved(n.at().add(new V3(axis == 0 ? by : 0, axis == 1 ? by : 0, axis == 2 ? by : 0))));
    }

    /** Segment: the point's kind, curve and shape (for segments that follow it), then one segment out of it at a time. */
    private int segmentTab(int y) {
        label(info.kindLocked() ? "Kind (item)" : "Kind", y);
        Node.Kind[] kinds = Node.Kind.values();
        int each = (valueW() - (kinds.length - 1) * GAP) / kinds.length;
        for (Node.Kind k : kinds) {
            Button b = Button.builder(Component.literal(kindButton(k)), btn -> change(n -> n.becoming(k)))
                .bounds(valueX() + k.ordinal() * (each + GAP), y, each, BUTTON_HEIGHT).build();
            b.active = !info.kindLocked() && info.kind() != k.ordinal();
            if (k == Node.Kind.ARC3) b.setTooltip(Tooltip.create(Component.literal("One circle through the points before and after this one")));
            addRenderableWidget(b);
        }
        y += ROW;
        boolean arc = info.kind() == Node.Kind.ARC.ordinal();
        label("Turn", y);
        turnRow(y, info.curvature(), arc, "(arcs)", c -> change(n -> n.withCurvature(c)));
        y += ROW;
        // Shape: a click steps through the kind's own path and the shapes other mods added on the server.
        label("Shape", y);
        boolean missing = !info.shape().isEmpty() && !info.shapes().contains(info.shape());
        String shapeLabel = info.shape().isEmpty() ? (info.shapes().isEmpty() ? "the kind's (no others here)" : "the kind's")
            : info.shape() + (missing ? " (missing)" : "");
        Button shapeButton = Button.builder(Component.literal(shapeLabel), btn -> change(n -> n.withShape(nextShape(n.shape(), info.shapes()))))
            .bounds(valueX(), y, valueW(), BUTTON_HEIGHT).build();
        shapeButton.active = !info.shapes().isEmpty() || !info.shape().isEmpty();
        addRenderableWidget(shapeButton);
        y += ROW + GAP;
        List<SurfNet.SegmentInfo> segs = info.segments();
        if (segs.isEmpty()) {
            label(onDefaults() ? "Segments belong to points, not the defaults." : "No segment out of this point: link one first.", y);
            return y + ROW;
        }
        if (segmentIndex >= segs.size()) segmentIndex = 0;
        SurfNet.SegmentInfo s = segs.get(segmentIndex);
        label("Segment", y);
        Button which = Button.builder(Component.literal(String.format(Locale.ROOT, "to point %d (%d of %d)", s.to(), segmentIndex + 1, segs.size())), btn -> {
            segmentIndex = (segmentIndex + 1) % segs.size();
            rebuildWidgets();
        }).bounds(valueX(), y, valueW(), BUTTON_HEIGHT).build();
        which.active = segs.size() > 1;
        addRenderableWidget(which);
        y += ROW;
        // Follow (the point's kind) or a curve of its own.
        label("Curve", y);
        int curveW = (valueW() - kinds.length * GAP) / (kinds.length + 1);
        Button follow = Button.builder(Component.literal("Point's"), btn -> segment(s, false, s.curve(), s.bend(), s.pieces()))
            .bounds(valueX(), y, curveW, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("Follow the point's kind and curve"))).build();
        follow.active = s.own();
        addRenderableWidget(follow);
        Node.Kind now = s.curve() >= 0 && s.curve() < kinds.length ? kinds[s.curve()] : Node.Kind.LINE;
        for (Node.Kind k : kinds) {
            Button b = Button.builder(Component.literal(kindButton(k)),
                    btn -> segment(s, true, k.ordinal(), Node.curvatureBecoming(now, k, s.bend()), s.pieces()))
                .bounds(valueX() + (k.ordinal() + 1) * (curveW + GAP), y, curveW, BUTTON_HEIGHT).build();
            b.active = !(s.own() && s.curve() == k.ordinal());
            if (k == Node.Kind.ARC3) b.setTooltip(Tooltip.create(Component.literal("One circle with the next or previous link")));
            addRenderableWidget(b);
        }
        y += ROW;
        boolean bends = s.own() && s.curve() == Node.Kind.ARC.ordinal();
        label("Turn", y);
        turnRow(y, s.bend(), bends, "(own arc)", b -> segment(s, true, s.curve(), b, s.pieces()));
        y += ROW;
        label("Pieces", y);
        stepper(valueX(), y, valueW(), s.pieces() == 0 ? "auto" : Integer.toString(s.pieces()),
            () -> segment(s, true, s.curve(), s.bend(), Math.max(0, s.pieces() - PIECES_STEP)),
            () -> segment(s, true, s.curve(), s.bend(), Math.min(Node.MAX_SEGMENTS, s.pieces() + PIECES_STEP)), s.own());
        return y + ROW;
    }

    private void segment(SurfNet.SegmentInfo s, boolean own, int curve, double bend, int pieces) {
        sendSegment(info.id(), new SurfNet.SegmentInfo(s.to(), own, curve, bend, pieces));
    }

    /**
     * Ramp: the profile (a ramp, or a tube, half-pipe or quarter-pipe with its wall, panels and a tube's slot), width,
     * height, a ramp's face slopes, sides (a ramp's, or which side a quarter-pipe is on), presets, copy and paste.
     */
    private int rampTab(int y) {
        Profile prof = info.profile().profile();
        label("Profile", y);
        Profile.Type[] types = Profile.Type.values();
        int q = (valueW() - (types.length - 1) * GAP) / types.length;
        for (Profile.Type t : types) {
            String full = Profile.RAMP.withType(t).typeName();
            Button b = Button.builder(Component.literal(PROFILE_BUTTONS[t.ordinal()]), btn -> change(n -> n.withProfile(n.profile().withType(t))))
                .bounds(valueX() + t.ordinal() * (q + GAP), y, q, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal(title(full)))).build();
            b.active = prof.type() != t;
            addRenderableWidget(b);
        }
        y += ROW;
        if (prof.type() == Profile.Type.DRAWN) {
            // The section is drawn on a screen of its own.
            label("Section", y);
            int corners = prof.section().points().size();
            addRenderableWidget(Button.builder(Component.literal("Draw (" + corners + " corners, " + (prof.section().closed() ? "closed" : "open") + ")"),
                btn -> drawSection()).bounds(valueX(), y, valueW(), BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal("Drag its corners on a grid, start from a circle, box, drop or V"))).build());
            y += ROW;
        }
        if (prof.pipe()) {
            label("Wall", y);
            stepper(valueX(), y, valueW(), trim(prof.wall()) + (prof.wall() == 1 ? " block" : " blocks"),
                () -> change(n -> n.withProfile(n.profile().withWall(wall(n.profile().wall() - WALL_STEP)))),
                () -> change(n -> n.withProfile(n.profile().withWall(wall(n.profile().wall() + WALL_STEP)))), true);
            y += ROW;
            label("Panels", y);
            stepper(valueX(), y, valueW(), prof.panels() + " round",
                () -> change(n -> n.withProfile(n.profile().withPanels(panels(n.profile().panels() - PANELS_STEP)))),
                () -> change(n -> n.withProfile(n.profile().withPanels(panels(n.profile().panels() + PANELS_STEP)))), true);
            y += ROW;
            if (prof.type() == Profile.Type.TUBE) {
                label("Slot", y);
                stepper(valueX(), y, valueW(), prof.slot() == 0 ? "closed" : String.format(Locale.ROOT, "%.0f deg open", prof.slot()),
                    () -> change(n -> n.withProfile(n.profile().withSlot(slot(n.profile().slot() - Profile.SLOT_STEP)))),
                    () -> change(n -> n.withProfile(n.profile().withSlot(slot(n.profile().slot() + Profile.SLOT_STEP)))), true);
                y += ROW;
            }
        }
        label("Width", y);
        stepper(valueX(), y, valueW(), trim(info.width()), () -> change(n -> n.withSize(clampSize(n.width() - SIZE_STEP), n.height())),
            () -> change(n -> n.withSize(clampSize(n.width() + SIZE_STEP), n.height())), true);
        y += ROW;
        label("Height", y);
        stepper(valueX(), y, valueW(), trim(info.height()), () -> change(n -> n.withSize(n.width(), clampSize(n.height() - SIZE_STEP))),
            () -> change(n -> n.withSize(n.width(), clampSize(n.height() + SIZE_STEP))), true);
        y += ROW;
        // Scale: width and height together, so every angle stays (this point, or the defaults).
        label("Scale", y);
        stepper(valueX(), y, valueW(), "same angles",
            () -> change(n -> n.scaled(1 / SCALE_STEP)), () -> change(n -> n.scaled(SCALE_STEP)), true);
        y += ROW;
        if (!onDefaults()) {
            // The same for every point linked to this one: the whole ramp, angles kept.
            label("Whole ramp", y);
            stepper(valueX(), y, valueW(), "every point, same angles", () -> op(SurfNet.Build.SCALE_RAMP, (float) (1 / SCALE_STEP)),
                () -> op(SurfNet.Build.SCALE_RAMP, (float) SCALE_STEP), true);
            y += ROW;
        }
        Node n0 = node(info);
        // A pipe's faces follow its ellipse: no slopes of their own. A quarter-pipe's Sides picks its side.
        for (boolean right : prof.pipe() ? new boolean[0] : new boolean[] {false, true}) {
            boolean has = n0.sides() == Node.Sides.BOTH || (right ? n0.sides() == Node.Sides.RIGHT : n0.sides() == Node.Sides.LEFT);
            label(right ? "Right slope" : "Left slope", y);
            double own = Math.round(n0.faceSlope(right));
            stepper(valueX(), y, valueW(), String.format(Locale.ROOT, "%.0f deg", right ? n0.rightSlopeDegrees() : n0.leftSlopeDegrees()),
                () -> change(n -> n.withFaceSlope(right, own - SLOPE_STEP)), () -> change(n -> n.withFaceSlope(right, own + SLOPE_STEP)), has);
            y += ROW;
        }
        if (!prof.pipe() || prof.type() == Profile.Type.QUARTER_PIPE) {
            label(prof.pipe() ? "Side" : "Sides", y);
            Node.Sides[] sides = prof.pipe() ? new Node.Sides[] {Node.Sides.LEFT, Node.Sides.RIGHT} : Node.Sides.values();
            int each = (valueW() - (sides.length - 1) * GAP) / sides.length;
            // A quarter-pipe with BOTH is on the right (Generator.ringAngles).
            Node.Sides shown = prof.pipe() && info.sides() == Node.Sides.BOTH.ordinal() ? Node.Sides.RIGHT : Node.Sides.values()[info.sides()];
            for (int k = 0; k < sides.length; k++) {
                Node.Sides s = sides[k];
                Button b = Button.builder(Component.literal(title(s.name())), btn -> change(n -> n.withSides(s)))
                    .bounds(valueX() + k * (each + GAP), y, each, BUTTON_HEIGHT).build();
                b.active = shown != s;
                addRenderableWidget(b);
            }
        }
        y += ROW + GAP;
        // Presets, across the whole panel, a few to a row; Copy and Paste share the last slot.
        int pw = (PANEL_WIDTH - (PRESETS_PER_ROW - 1) * GAP) / PRESETS_PER_ROW;
        for (int i = 0; i < Presets.ALL.size(); i++) {
            Presets.Preset p = Presets.ALL.get(i);
            addRenderableWidget(Button.builder(Component.literal(p.name()), btn -> change(p::applyTo))
                .bounds(PANEL_LEFT + (i % PRESETS_PER_ROW) * (pw + GAP), y + (i / PRESETS_PER_ROW) * ROW, pw, BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal(String.format(Locale.ROOT, "%s wide, %s high, %s", trim(p.width()), trim(p.height()),
                    title(p.sides().name()).toLowerCase(Locale.ROOT))))).build());
        }
        int slot = Presets.ALL.size();
        int sx = PANEL_LEFT + (slot % PRESETS_PER_ROW) * (pw + GAP), sy = y + (slot / PRESETS_PER_ROW) * ROW, half = (pw - GAP) / 2;
        addRenderableWidget(Button.builder(Component.literal("Copy"), btn -> {
            copied = info;
            rebuildWidgets();
        }).bounds(sx, sy, half, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("Copy this point's ramp settings"))).build());
        Button paste = Button.builder(Component.literal("Paste"), btn -> change(n -> pasted(n, copied)))
            .bounds(sx + half + GAP, sy, half, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("Give this point the copied settings"))).build();
        paste.active = copied != null;
        addRenderableWidget(paste);
        y += (slot / PRESETS_PER_ROW + 1) * ROW;
        if (!onDefaults()) {
            // Between this point and the defaults new ramps start with, either way.
            label("Defaults", y);
            int half2 = (valueW() - GAP) / 2;
            addRenderableWidget(Button.builder(Component.literal("Use them"), btn -> op(SurfNet.Build.APPLY_DEFAULTS, 0))
                .bounds(valueX(), y, half2, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("Give this point your defaults for new ramps"))).build());
            addRenderableWidget(Button.builder(Component.literal("Set from this"), btn -> op(SurfNet.Build.SET_DEFAULTS, 0))
                .bounds(valueX() + half2 + GAP, y, half2, BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal("New ramps start like this point from now on"))).build());
            y += ROW;
        }
        return y;
    }

    /** "Ramp point 3", or the defaults': the title of this screen and of the section screen. */
    private String pointName() {
        return onDefaults() ? "Defaults for new ramps" : String.format(Locale.ROOT, "Ramp point %d", info.id());
    }

    /** Opens the section screen on the shown point, if it's drawn (its Section row; the self-test uses it too). */
    static void drawSection() {
        if (Minecraft.getInstance().screen instanceof NodeScreen s && s.info.profile().profile().type() == Profile.Type.DRAWN) {
            Minecraft.getInstance().setScreen(new SectionScreen(s, s.pointName(), node(s.info)));
        }
    }

    /** The section screen's Done: the point gets the drawn section, as one change. */
    void drawn(net.martipops.surf.core.gen.Section s) {
        change(n -> n.withProfile(n.profile().withSection(s)));
    }

    /** This node with the copied one's settings (its own place kept, and its kind if that's locked). */
    private Node pasted(Node n, SurfNet.NodeInfo c) {
        Node from = node(c);
        Node styled = n.styledLike(from);
        return info.kindLocked() ? styled : styled.withKind(from.kind());
    }

    /** Block: the colour (no texture), then each block of the palette. */
    private int blockTab(int y) {
        List<String> all = palette();
        int gridLeft = PANEL_LEFT + (PANEL_WIDTH - SWATCHES_PER_ROW * SWATCH) / 2;
        for (int n = 0; n < all.size(); n++) {
            String t = all.get(n);
            int sx = gridLeft + (n % SWATCHES_PER_ROW) * SWATCH, sy = y + (n / SWATCHES_PER_ROW) * SWATCH;
            Button b = Button.builder(Component.literal(t.isEmpty() ? "C" : ""), btn -> change(node -> node.withTexture(t)))
                .bounds(sx, sy, SWATCH - 2, SWATCH - 2).tooltip(Tooltip.create(Component.literal(Palette.name(t)))).build();
            addRenderableWidget(b);
            swatchAt.add(new int[] {sx, sy});
        }
        int rows = (all.size() + SWATCHES_PER_ROW - 1) / SWATCHES_PER_ROW;
        return y + rows * SWATCH;
    }

    private static List<String> palette() {
        List<String> all = new ArrayList<>();
        all.add(Palette.NONE);
        all.addAll(Palette.TEXTURES);
        return all;
    }

    private void stepper(int x, int y, int w, String label, Runnable less, Runnable more, boolean active) {
        Button minus = Button.builder(Component.literal("-"), b -> less.run()).bounds(x, y, STEP_WIDTH, BUTTON_HEIGHT).build();
        Button plus = Button.builder(Component.literal("+"), b -> more.run()).bounds(x + w - STEP_WIDTH, y, STEP_WIDTH, BUTTON_HEIGHT).build();
        Button value = Button.builder(Component.literal(label), b -> { }).bounds(x + STEP_WIDTH + GAP, y, w - 2 * (STEP_WIDTH + GAP), BUTTON_HEIGHT).build();
        value.active = false;
        minus.active = active;
        plus.active = active;
        addRenderableWidget(minus);
        addRenderableWidget(value);
        addRenderableWidget(plus);
    }

    private static String title(String enumName) {
        String s = enumName.charAt(0) + enumName.substring(1).toLowerCase(Locale.ROOT);
        return s.replace('_', ' ');
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** The block item that shows a palette texture: "minecraft:block/quartz_block_side" is quartz_block. */
    private static ItemStack icon(String texture) {
        Identifier id = Identifier.tryParse(texture);
        if (id == null) return ItemStack.EMPTY;
        String name = id.getPath().substring(id.getPath().lastIndexOf('/') + 1);
        if (name.endsWith("_side")) name = name.substring(0, name.length() - "_side".length());
        if (name.endsWith("_top")) name = name.substring(0, name.length() - "_top".length());
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath(id.getNamespace(), name)));
    }

    /** Only the panel is dimmed: the world behind stays clear, so the ramp shows each change. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        g.fill(PANEL_LEFT - GAP, 0, PANEL_LEFT + PANEL_WIDTH + GAP, height, PANEL_COLOUR);
        int px = PANEL_LEFT + PANEL_WIDTH + PREVIEW_GAP;
        g.fill(px, TOP, px + PREVIEW_W, boxBottom(), PANEL_COLOUR);
    }

    /** The bottom of the box right of the panel: the cross-section and slopes, and the note lines. */
    private int boxBottom() {
        return TOP + PREVIEW_H + 2 * (font.lineHeight + 1) + NOTE_LINES * (font.lineHeight + 1) + GAP;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        Node n = node(info);
        g.text(font, onDefaults() ? "Defaults for new ramps (no point here)" : pointName(), PANEL_LEFT, TITLE_Y, TEXT_COLOUR);
        for (int i = 0; i < labels.size(); i++) g.text(font, labels.get(i), PANEL_LEFT, labelY.get(i) + (BUTTON_HEIGHT - font.lineHeight) / 2 + 1, TEXT_COLOUR);
        crossSection(g, n);
        if (tab == Tab.BLOCK) swatches(g);
        // The server's note (a refused change) first, else what's wrong with the profile; wrapped in the box.
        String note = !info.note().isEmpty() ? info.note() : warning(n);
        if (!note.isEmpty()) {
            int px = PANEL_LEFT + PANEL_WIDTH + PREVIEW_GAP + GAP, y = TOP + PREVIEW_H + 2 * (font.lineHeight + 1) + GAP;
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal(note), PREVIEW_W - 2 * GAP);
            for (int i = 0; i < lines.size() && i < NOTE_LINES; i++) g.text(font, lines.get(i), px, y + i * (font.lineHeight + 1), WARN_COLOUR);
        }
    }

    /** What's wrong with the profile, or "". */
    private static String warning(Node n) {
        // A pipe's faces follow its ring, which goes round past upright on purpose: nothing to warn about.
        if (n.profile().pipe()) return "";
        if (n.overhangs()) return "A face leans past upright: less bank, or a shallower face.";
        if (n.surfable()) return "";
        boolean bothHave = n.sides() == Node.Sides.BOTH;
        boolean rightLow = bothHave ? n.rightSlopeDegrees() <= n.leftSlopeDegrees() : n.sides() == Node.Sides.RIGHT;
        return String.format(Locale.ROOT, "%s face %.0f deg: standable, not surfable (needs over %.2f).", rightLow ? "Right" : "Left", n.slopeDegrees(),
            Node.STANDABLE_DEGREES);
    }

    /** The profile looking along the ramp: ridge at the top middle, faces drawn as lines, the base dimmer. */
    private void crossSection(GuiGraphicsExtractor g, Node n) {
        if (n.profile().pipe()) {
            pipeSection(g, n);
            return;
        }
        int px = PANEL_LEFT + PANEL_WIDTH + PREVIEW_GAP;
        double[] c = n.corners();
        double spanX = Math.max(Math.abs(c[0]), Math.abs(c[2])) * 2, spanY = Math.max(-c[1], -c[3]);
        double scale = Math.min(PREVIEW_MAX_SCALE, Math.min((PREVIEW_W - 2 * GAP) / Math.max(spanX, 1e-3), (PREVIEW_H - 2 * GAP) / Math.max(spanY, 1e-3)));
        int rx = px + PREVIEW_W / 2, ry = TOP + GAP;
        int ax = rx + (int) Math.round(c[0] * scale), ay = ry - (int) Math.round(c[1] * scale);
        int bx = rx + (int) Math.round(c[2] * scale), by = ry - (int) Math.round(c[3] * scale);
        line(g, rx, ry, ax, ay, PREVIEW_COLOUR);
        line(g, rx, ry, bx, by, PREVIEW_COLOUR);
        line(g, ax, ay, bx, by, PREVIEW_BASE_COLOUR);
        int ty = TOP + PREVIEW_H;
        g.text(font, String.format(Locale.ROOT, "L %.0f  R %.0f", n.leftSlopeDegrees(), n.rightSlopeDegrees()), px + GAP, ty, NOTE_COLOUR);
        if (n.bank() != 0) g.text(font, String.format(Locale.ROOT, "bank %.0f", n.bank()), px + GAP, ty + font.lineHeight + 1, NOTE_COLOUR);
    }

    /**
     * A pipe looking along the ramp: its inside ring (as the generator builds it, turned by its bank) round the axis
     * (a dot), fitted to the box; under it the profile and wall, and how far it's turned.
     */
    private void pipeSection(GuiGraphicsExtractor g, Node n) {
        int px = PANEL_LEFT + PANEL_WIDTH + PREVIEW_GAP;
        double[][] ring = net.martipops.surf.core.gen.Generator.ringOutline(n);
        double reach = 1e-3;
        for (double[] c : ring) reach = Math.max(reach, Math.max(Math.abs(c[0]), Math.abs(c[1])));
        // The axis in the box's middle, so the ring fits whichever way it's turned.
        double scale = Math.min(PREVIEW_MAX_SCALE, (Math.min(PREVIEW_W, PREVIEW_H) / 2.0 - GAP) / reach);
        int cx = px + PREVIEW_W / 2, cy = TOP + PREVIEW_H / 2;
        int[] xs = new int[ring.length], ys = new int[ring.length];
        for (int k = 0; k < ring.length; k++) {
            xs[k] = cx + (int) Math.round(ring[k][0] * scale);
            ys[k] = cy - (int) Math.round(ring[k][1] * scale);
        }
        for (int k = 0; k + 1 < ring.length; k++) line(g, xs[k], ys[k], xs[k + 1], ys[k + 1], PREVIEW_COLOUR);
        if (net.martipops.surf.core.gen.Generator.closedRing(n.profile())) {
            line(g, xs[ring.length - 1], ys[ring.length - 1], xs[0], ys[0], PREVIEW_COLOUR);
        }
        g.fill(cx - 1, cy - 1, cx + 1, cy + 1, PREVIEW_BASE_COLOUR);
        int ty = TOP + PREVIEW_H;
        g.text(font, n.profile().typeName() + ", wall " + trim(n.profile().wall()), px + GAP, ty, NOTE_COLOUR);
        if (n.bank() != 0) g.text(font, String.format(Locale.ROOT, "turned %.0f", n.bank()), px + GAP, ty + font.lineHeight + 1, NOTE_COLOUR);
    }

    /** A one-pixel line, as small fills. */
    private static void line(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int colour) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            int x = steps == 0 ? x0 : x0 + Math.round((x1 - x0) * i / (float) steps);
            int y = steps == 0 ? y0 : y0 + Math.round((y1 - y0) * i / (float) steps);
            g.fill(x, y, x + 1, y + 1, colour);
        }
    }

    private void swatches(GuiGraphicsExtractor g) {
        List<String> all = palette();
        for (int n = 0; n < swatchAt.size() && n < all.size(); n++) {
            int[] at = swatchAt.get(n);
            if (!all.get(n).isEmpty()) g.item(icon(all.get(n)), at[0] + ICON_INSET - 1, at[1] + ICON_INSET - 1);
            if (all.get(n).equals(info.texture())) g.outline(at[0] - 1, at[1] - 1, SWATCH, SWATCH, PICKED_COLOUR);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
