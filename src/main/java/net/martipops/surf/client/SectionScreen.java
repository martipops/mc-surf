package net.martipops.surf.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.core.gen.Node;
import net.martipops.surf.core.gen.Section;
import net.martipops.surf.core.gen.SectionDraft;
import net.martipops.surf.core.gen.SectionEdits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Drawing a drawn point's section, a screen of its own (opened from the settings screen's Ramp tab, its Section row):
 * the corners on a grid at the point's true width and height, each edge coloured by what its inside face is to a
 * surfer (blue surf, green floor, red wall or ceiling) with its angle. Drag a corner (snapped), click an edge to add one,
 * right-click a corner to take it away; with Mirror on, the corner's mirror image across the middle does the same.
 * Presets to start from, the ends closed or open, Undo. An edit that breaks a rule isn't taken: the screen says why and
 * keeps the last good section. Nothing is sent until Done (one change, one undo step on the server); Cancel and Esc
 * leave the point as it was.
 */
public final class SectionScreen extends Screen {
    private static final int MARGIN = 10, TITLE_Y = 6, TOP = 22, GAP = 4, ROW = 22, BUTTON_HEIGHT = 20;
    /** The side column: at most this wide, and at most this share of the screen (the canvas gets the rest). */
    private static final int MAX_SIDE_WIDTH = 220, SIDE_GAP = 14, LABEL_WIDTH = 64, STEP_WIDTH = 20;
    private static final double SIDE_SHARE = 0.45;
    /** Inside the canvas, round the reach box (pixels). */
    private static final int PAD = 14;
    /** How near a corner or an edge the mouse must be to pick it (pixels); a corner's drawn half-size. */
    private static final double CORNER_HIT = 6, EDGE_HIT = 5;
    private static final int CORNER_HALF = 3, EDGE_THICK = 2;
    /** Grid lines are drawn at a multiple of the snap step at least this far apart (pixels). */
    private static final double MIN_GRID_GAP = 8;
    /** A dash and its gap on the reach box and an open section's left-out side (pixels). */
    private static final int DASH = 4;
    /** Every edge's angle is written beside it up to this many edges; past it, only the one the mouse is on. */
    private static final int LABEL_EDGES = 8;
    /** How far out from an edge's middle its angle is written (pixels). */
    private static final int LABEL_OUT = 9;

    private static final int BACK = 0xFF101018, CANVAS = 0xFF151B24, GRID = 0xFF263040, AXIS = 0xFF3D4B60, REACH = 0xFF55637A;
    private static final int SURF = 0xFF5B8FD9, FLOOR = 0xFF4CD964, WALL = 0xFFFF5F57, CORNER = 0xFFE8EEF6, LIT = 0xFFFFD34D;
    private static final int TEXT = 0xFFFFFFFF, NOTE = 0xFFA0A0A0, ANGLE = 0xFFE0C050, WARN = 0xFFFF8060, WARN_BACK = 0xFF3A1E1E;

    /** Mirror and snap, kept between openings. */
    private static boolean mirror = true;
    private static SectionDraft.Snap snap = SectionDraft.Snap.EIGHTHS;

    private final NodeScreen parent;
    /** "Ramp point 3", or the defaults' name: the screen's title starts with it. */
    private final String pointName;
    /** The point's width and height (blocks; Screen's own width and height are the screen's) and bank. */
    private final double wide, high, bank;
    /** The section, its undo steps and the corner being dragged. */
    private final SectionEdits edits;
    /** Why the last edit wasn't taken (or what the size makes of the section), or "". */
    private String problem = "";
    /** The corner shown on the Corner row: the last one picked. */
    private int picked = -1;

    SectionScreen(NodeScreen parent, String pointName, Node n) {
        super(Component.literal("Draw the section"));
        this.parent = parent;
        this.pointName = pointName;
        this.wide = n.width();
        this.high = n.height();
        this.bank = n.bank();
        Section s = n.profile().section();
        this.edits = new SectionEdits(s != null ? s : Section.circle(Section.DEFAULT_CORNERS));
        sizeCheck();
    }

    private Section section() {
        return edits.section();
    }

    /** The settings screen this was opened from (Done and Cancel go back to it). */
    NodeScreen parent() {
        return parent;
    }

    /** The section drawn so far (for the self-test). */
    public static Section shown() {
        return Minecraft.getInstance().screen instanceof SectionScreen s ? s.section() : null;
    }

    /** Starts the open screen from a preset, as its button does (the self-test uses it too). */
    static void preset(SectionDraft.Preset p) {
        if (Minecraft.getInstance().screen instanceof SectionScreen s) s.take(p.section());
    }

    /** Done on the open screen, as its button (the self-test uses it too). */
    static void finish() {
        if (Minecraft.getInstance().screen instanceof SectionScreen s) s.done();
    }

    // --- Edits ---

    /** Takes a section as the new one, the old one an undo step. */
    private void take(Section s) {
        boolean wasDragging = edits.dragging() != SectionEdits.NONE;
        if (!edits.take(s) && !wasDragging) return;
        changed();
    }

    /** After the section changed under the screen: the picked corner still one of it, the size checked again. */
    private void changed() {
        picked = Math.min(picked, section().points().size() - 1);
        sizeCheck();
        rebuildWidgets();
    }

    /** An edit, or why not: the last good section stays. */
    private void edit(java.util.function.Supplier<Section> f) {
        try {
            take(f.get());
        } catch (IllegalArgumentException e) {
            problem = e.getMessage();
        }
    }

    /** What the point's size makes of the section ("" if fine). */
    private void sizeCheck() {
        String bad = SectionDraft.sizeProblem(section(),wide, high);
        problem = bad == null ? "" : bad;
    }

    /** Ctrl+Z or the button: mid-drag, it undoes the drag so far and ends it (the drag's index is the old list's). */
    private void undoOne() {
        boolean wasDragging = edits.dragging() != SectionEdits.NONE;
        if (edits.undo() || wasDragging) changed();
    }

    private void done() {
        Minecraft.getInstance().setScreen(parent);
        parent.drawn(section());
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    // --- Layout ---

    private int sideX() {
        return width - MARGIN - sideW();
    }

    private int sideW() {
        return Math.min(MAX_SIDE_WIDTH, (int) (width * SIDE_SHARE));
    }

    private int canvasLeft() {
        return MARGIN;
    }

    private int canvasRight() {
        return sideX() - SIDE_GAP;
    }

    private int canvasBottom() {
        return height - MARGIN;
    }

    /** Pixels per block: the point's width and height fit inside the canvas, less its padding. */
    private double scale() {
        double w = canvasRight() - canvasLeft() - 2 * PAD, h = canvasBottom() - TOP - 2 * PAD;
        return Math.max(1e-3, Math.min(w / wide, h / high));
    }

    private double centreX() {
        return (canvasLeft() + canvasRight()) / 2.0;
    }

    private double centreY() {
        return (TOP + canvasBottom()) / 2.0;
    }

    private double screenX(double x) {
        return centreX() + x * wide * scale();
    }

    private double screenY(double y) {
        return centreY() - y * high * scale();
    }

    private boolean onCanvas(double mx, double my) {
        return mx >= canvasLeft() && mx < canvasRight() && my >= TOP && my < canvasBottom();
    }

    /** The mouse as a snapped corner. */
    private Section.Corner at(double mx, double my) {
        double x = (mx - centreX()) / scale() / wide, y = -(my - centreY()) / scale() / high;
        return SectionDraft.snapped(x, y, wide, high, snap);
    }

    /** The corner under the mouse, or -1. */
    private int cornerAt(double mx, double my) {
        int best = -1;
        double bestD = CORNER_HIT;
        for (int i = 0; i < section().points().size(); i++) {
            Section.Corner c = section().points().get(i);
            double d = Math.hypot(screenX(c.x()) - mx, screenY(c.y()) - my);
            if (d <= bestD) {
                best = i;
                bestD = d;
            }
        }
        return best;
    }

    /** The edge under the mouse (k: corner k to the next), or -1. */
    private int edgeAt(double mx, double my) {
        int best = -1, n = section().points().size();
        double bestD = EDGE_HIT;
        for (int k = 0; k < section().edges(); k++) {
            Section.Corner p = section().points().get(k), q = section().points().get((k + 1) % n);
            double d = toSegment(mx, my, screenX(p.x()), screenY(p.y()), screenX(q.x()), screenY(q.y()));
            if (d <= bestD) {
                best = k;
                bestD = d;
            }
        }
        return best;
    }

    private static double toSegment(double x, double y, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
        double t = len2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / len2));
        return Math.hypot(ax + t * dx - x, ay + t * dy - y);
    }

    // --- Widgets ---

    @Override
    protected void init() {
        int x = sideX(), y = TOP + ROW / 2, vx = x + LABEL_WIDTH, vw = sideW() - LABEL_WIDTH;
        // Start from: the four presets, across the whole side.
        y += ROW;
        SectionDraft.Preset[] presets = SectionDraft.Preset.values();
        int pw = (sideW() - (presets.length - 1) * GAP) / presets.length;
        for (int i = 0; i < presets.length; i++) {
            SectionDraft.Preset p = presets[i];
            Button b = Button.builder(Component.literal(p.label()), btn -> take(p.section()))
                .bounds(x + i * (pw + GAP), y, pw, BUTTON_HEIGHT).build();
            b.active = !section().equals(p.section());
            addRenderableWidget(b);
        }
        y += ROW + GAP;
        // Ends: closed or open.
        int half = (vw - GAP) / 2;
        Button closed = Button.builder(Component.literal("Closed"), b -> edit(() -> SectionDraft.closed(section(),true)))
            .bounds(vx, y, half, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("The last corner joins the first: a tube"))).build();
        Button open = Button.builder(Component.literal("Open"), b -> edit(() -> SectionDraft.closed(section(),false)))
            .bounds(vx + half + GAP, y, half, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("The last corner and the first aren't joined"))).build();
        closed.active = !section().closed();
        open.active = section().closed();
        addRenderableWidget(closed);
        addRenderableWidget(open);
        y += ROW;
        addRenderableWidget(Button.builder(Component.literal(mirror ? "On: sides alike" : "Off"), b -> {
            mirror = !mirror;
            rebuildWidgets();
        }).bounds(vx, y, vw, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("A corner's mirror image across the middle moves, comes and goes with it")))
            .build());
        y += ROW;
        stepper(vx, y, vw, snap.label(), () -> {
            snap = snap.step(-1);
            rebuildWidgets();
        }, () -> {
            snap = snap.step(1);
            rebuildWidgets();
        });
        // Undo, Cancel, Done at the bottom.
        int third = (sideW() - 2 * GAP) / 3, by = buttonsY();
        Button u = Button.builder(Component.literal("Undo"), b -> undoOne()).bounds(x, by, third, BUTTON_HEIGHT).build();
        u.active = edits.canUndo();
        addRenderableWidget(u);
        addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose()).bounds(x + third + GAP, by, third, BUTTON_HEIGHT).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> done()).bounds(x + 2 * (third + GAP), by, third, BUTTON_HEIGHT)
            .tooltip(Tooltip.create(Component.literal("Give the point this section"))).build());
    }

    private void stepper(int x, int y, int w, String label, Runnable less, Runnable more) {
        addRenderableWidget(Button.builder(Component.literal("<"), b -> less.run()).bounds(x, y, STEP_WIDTH, BUTTON_HEIGHT).build());
        Button value = Button.builder(Component.literal(label), b -> { }).bounds(x + STEP_WIDTH + GAP, y, w - 2 * (STEP_WIDTH + GAP), BUTTON_HEIGHT).build();
        value.active = false;
        addRenderableWidget(value);
        addRenderableWidget(Button.builder(Component.literal(">"), b -> more.run()).bounds(x + w - STEP_WIDTH, y, STEP_WIDTH, BUTTON_HEIGHT).build());
    }

    // --- Mouse and keys ---

    /** Where the mouse last was (off the screen until it moves). */
    private double mouseAtX = -1, mouseAtY = -1;

    @Override
    public void mouseMoved(double x, double y) {
        mouseAtX = x;
        mouseAtY = y;
        super.mouseMoved(x, y);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (!onCanvas(e.x(), e.y())) return super.mouseClicked(e, doubleClick);
        int c = cornerAt(e.x(), e.y());
        if (e.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            if (c >= 0) edit(() -> SectionDraft.removed(section(),c, mirror));
            return true;
        }
        if (e.button() != InputConstants.MOUSE_BUTTON_LEFT) return true;
        if (c >= 0) {
            edits.startDrag(c);
            picked = c;
            return true;
        }
        int k = edgeAt(e.x(), e.y());
        if (k >= 0) {
            Section.Corner at = at(e.x(), e.y());
            edit(() -> SectionDraft.added(section(),k, at, mirror));
            if (problem.isEmpty()) picked = k + 1;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (edits.dragging() == SectionEdits.NONE) return super.mouseDragged(e, dx, dy);
        try {
            if (edits.dragTo(at(e.x(), e.y()), mirror)) sizeCheck();
        } catch (IllegalArgumentException ex) {
            problem = ex.getMessage();
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        // The whole drag is one undo step.
        if (!edits.endDrag()) return super.mouseReleased(e);
        rebuildWidgets();
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (e.key() == InputConstants.KEY_Z && e.hasControlDown()) {
            undoOne();
            return true;
        }
        return super.keyPressed(e);
    }

    // --- Drawing ---

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        g.fill(0, 0, width, height, BACK);
        g.fill(canvasLeft(), TOP, canvasRight(), canvasBottom(), CANVAS);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        g.text(font, pointName + ": draw the section", MARGIN, TITLE_Y, TEXT);
        grid(g);
        // The mouse as last moved (26.4's render isn't given it).
        boolean over = onCanvas(mouseAtX, mouseAtY);
        int dragging = edits.dragging();
        int hoverCorner = dragging != SectionEdits.NONE ? dragging : over ? cornerAt(mouseAtX, mouseAtY) : -1;
        int hoverEdge = hoverCorner < 0 && over ? edgeAt(mouseAtX, mouseAtY) : -1;
        edges(g, hoverEdge);
        corners(g, hoverCorner);
        side(g, hoverCorner >= 0 ? hoverCorner : picked);
    }

    /** Grid lines every snap step (or a multiple, so they're not too close), the middle's axes, the reach box dashed. */
    private void grid(GuiGraphicsExtractor g) {
        double step = snap.blocks() > 0 ? snap.blocks() : SectionDraft.Snap.EIGHTHS.blocks();
        while (step * scale() < MIN_GRID_GAP) step *= 2;
        double gap = step * scale();
        int l = canvasLeft(), r = canvasRight(), t = TOP, b = canvasBottom();
        for (int i = (int) Math.ceil((l - centreX()) / gap); centreX() + i * gap < r; i++) {
            int x = (int) Math.round(centreX() + i * gap);
            g.fill(x, t, x + 1, b, i == 0 ? AXIS : GRID);
        }
        for (int i = (int) Math.ceil((t - centreY()) / gap); centreY() + i * gap < b; i++) {
            int y = (int) Math.round(centreY() + i * gap);
            g.fill(l, y, r, y + 1, i == 0 ? AXIS : GRID);
        }
        int x0 = (int) Math.round(screenX(-Section.REACH)), x1 = (int) Math.round(screenX(Section.REACH));
        int y0 = (int) Math.round(screenY(Section.REACH)), y1 = (int) Math.round(screenY(-Section.REACH));
        dashed(g, x0, y0, x1, y0, REACH);
        dashed(g, x0, y1, x1, y1, REACH);
        dashed(g, x0, y0, x0, y1, REACH);
        dashed(g, x1, y0, x1, y1, REACH);
        // The size, in the canvas's corner (where it's changed, if that fits too).
        String size = String.format(Locale.ROOT, "%s x %s blocks", trim(wide), trim(high)), where = size + " (Width, Height on the Ramp tab)";
        g.text(font, font.width(where) <= r - l - 2 * GAP ? where : size, l + GAP, t + GAP, NOTE);
    }

    /** Each edge in its face's colour, its angle beside it; an open section's left-out side dashed. */
    private void edges(GuiGraphicsExtractor g, int hoverEdge) {
        List<Section.Corner> pts = section().points();
        int n = pts.size();
        List<SectionDraft.EdgeFace> faces = SectionDraft.faces(section(),wide, high, bank);
        for (int k = 0; k < faces.size(); k++) {
            Section.Corner p = pts.get(k), q = pts.get((k + 1) % n);
            int colour = colour(faces.get(k).face());
            thick(g, screenX(p.x()), screenY(p.y()), screenX(q.x()), screenY(q.y()), k == hoverEdge ? LIT : colour);
            if (faces.size() <= LABEL_EDGES || k == hoverEdge) {
                // Outward (right of a counter-clockwise edge), in screen pixels: y goes down.
                double ex = screenX(q.x()) - screenX(p.x()), ey = screenY(q.y()) - screenY(p.y()), len = Math.max(1e-6, Math.hypot(ex, ey));
                double ox = -ey / len, oy = ex / len;
                double mx = (screenX(p.x()) + screenX(q.x())) / 2 + ox * LABEL_OUT, my = (screenY(p.y()) + screenY(q.y())) / 2 + oy * LABEL_OUT;
                String text = String.format(Locale.ROOT, "%.0f° %s", faces.get(k).degrees(), word(faces.get(k).face()));
                g.text(font, text, (int) Math.round(mx - font.width(text) / 2.0), (int) Math.round(my - font.lineHeight / 2.0), ANGLE);
            }
        }
        if (!section().closed()) {
            Section.Corner last = pts.get(n - 1), first = pts.get(0);
            dashed(g, (int) Math.round(screenX(last.x())), (int) Math.round(screenY(last.y())), (int) Math.round(screenX(first.x())),
                (int) Math.round(screenY(first.y())), NOTE);
            String text = "open: this side is left out";
            int mx = (int) Math.round((screenX(last.x()) + screenX(first.x())) / 2), my = (int) Math.round((screenY(last.y()) + screenY(first.y())) / 2);
            g.text(font, text, mx - font.width(text) / 2, my + GAP, NOTE);
        }
    }

    private void corners(GuiGraphicsExtractor g, int hover) {
        for (int i = 0; i < section().points().size(); i++) {
            Section.Corner c = section().points().get(i);
            int x = (int) Math.round(screenX(c.x())), y = (int) Math.round(screenY(c.y()));
            g.fill(x - CORNER_HALF - 1, y - CORNER_HALF - 1, x + CORNER_HALF + 2, y + CORNER_HALF + 2, CANVAS);
            g.fill(x - CORNER_HALF, y - CORNER_HALF, x + CORNER_HALF + 1, y + CORNER_HALF + 1, i == hover || i == picked ? LIT : CORNER);
        }
    }

    /** The side's labels, the corner shown, how to draw, the colours and the problem (if any). */
    private void side(GuiGraphicsExtractor g, int corner) {
        int x = sideX(), y = TOP + ROW / 2, ty = (BUTTON_HEIGHT - font.lineHeight) / 2 + 1;
        g.text(font, "Start from", x, y + ty, TEXT);
        y += ROW + ROW + GAP;
        g.text(font, "Ends", x, y + ty, TEXT);
        y += ROW;
        g.text(font, "Mirror", x, y + ty, TEXT);
        y += ROW;
        g.text(font, "Snap", x, y + ty, TEXT);
        y += ROW;
        g.text(font, "Corner", x, y + ty, TEXT);
        int n = section().points().size();
        String shown = corner < 0 || corner >= n ? "none picked (" + n + " corners)" : String.format(Locale.ROOT, "%d of %d: x %.2f, y %.2f", corner + 1, n,
            section().points().get(corner).x(), section().points().get(corner).y());
        g.text(font, shown, x + LABEL_WIDTH, y + ty, NOTE);
        y += ROW + GAP;
        // Below: how to draw, the colours, the problem. Short of room above the buttons, how to draw goes first, then
        // the colours: the problem always shows.
        int line = font.lineHeight + 2, room = buttonsY() - GAP - y;
        List<net.minecraft.util.FormattedCharSequence> hints = font.split(Component.literal(HINT), sideW());
        List<net.minecraft.util.FormattedCharSequence> bad = problem.isEmpty() ? List.of() : font.split(Component.literal(problem), sideW() - 2 * GAP);
        int hintH = hints.size() * line + GAP, legendH = 2 * line + GAP, badH = bad.isEmpty() ? 0 : bad.size() * (font.lineHeight + 1) + 2 * GAP;
        boolean showLegend = legendH + badH <= room, showHints = showLegend && hintH + legendH + badH <= room;
        if (showHints) {
            for (var h : hints) {
                g.text(font, h, x, y, NOTE);
                y += line;
            }
            y += GAP;
        }
        if (showLegend) {
            // The colours, each word in its own.
            int lx = word(g, "blue", SURF, x, y);
            lx = word(g, " surf  ", NOTE, lx, y);
            lx = word(g, "green", FLOOR, lx, y);
            word(g, " floor", NOTE, lx, y);
            y += line;
            lx = word(g, "red", WALL, x, y);
            word(g, " wall or ceiling", NOTE, lx, y);
            y += line + GAP;
        }
        if (!bad.isEmpty()) {
            g.fill(x, y, x + sideW(), y + badH, WARN_BACK);
            for (int i = 0; i < bad.size(); i++) g.text(font, bad.get(i), x + GAP, y + GAP + i * (font.lineHeight + 1), WARN);
        }
    }

    private static final String HINT = "Drag a corner. Click an edge to add one. Right-click a corner to take it away.";

    /** Where Undo, Cancel and Done sit. */
    private int buttonsY() {
        return canvasBottom() - BUTTON_HEIGHT;
    }

    private int word(GuiGraphicsExtractor g, String s, int colour, int x, int y) {
        g.text(font, s, x, y, colour);
        return x + font.width(s);
    }

    private static int colour(SectionDraft.Face f) {
        return switch (f) {
            case SURF -> SURF;
            case FLOOR -> FLOOR;
            case WALL -> WALL;
        };
    }

    private static String word(SectionDraft.Face f) {
        return switch (f) {
            case SURF -> "surf";
            case FLOOR -> "floor";
            case WALL -> "wall";
        };
    }

    /** A line EDGE_THICK pixels wide, as small fills. */
    private static void thick(GuiGraphicsExtractor g, double x0, double y0, double x1, double y1, int colour) {
        int steps = (int) Math.ceil(Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : i / (double) steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t) - EDGE_THICK / 2, y = (int) Math.round(y0 + (y1 - y0) * t) - EDGE_THICK / 2;
            g.fill(x, y, x + EDGE_THICK, y + EDGE_THICK, colour);
        }
    }

    /** A one-pixel dashed line. */
    private static void dashed(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int colour) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            if ((i / DASH) % 2 == 1) continue;
            int x = steps == 0 ? x0 : x0 + Math.round((x1 - x0) * i / (float) steps);
            int y = steps == 0 ? y0 : y0 + Math.round((y1 - y0) * i / (float) steps);
            g.fill(x, y, x + 1, y + 1, colour);
        }
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
