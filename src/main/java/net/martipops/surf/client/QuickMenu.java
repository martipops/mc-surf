package net.martipops.surf.client;

import java.util.List;
import net.martipops.surf.Platform;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The builder's radial quick menu (builder plan D7): the quick-menu key on a point in build view puts the changes
 * people make most in a ring around the crosshair, so a tweak doesn't need the settings screen: bigger or smaller
 * (angles kept), bank, the block, copy the point before it or take the defaults, flip. With no point under the
 * crosshair (a node item in hand) the same ring changes the defaults new ramps start with. A radial menu: hold the
 * key, move the mouse toward a slice (it lights past a small dead zone; direction picks, not the label's box) and
 * let go to apply it. A tap leaves it open: then a click anywhere in a slice's wedge applies it (clicks of one kind
 * in a row are one undo step). The world stays in view and the game doesn't pause. Esc, the key again, or a click
 * in the middle closes it.
 */
public final class QuickMenu extends Screen {
    /** The ring is an ellipse (wider than tall, so twelve labels clear each other); button size, in GUI pixels. */
    private static final int RADIUS_X = 140, RADIUS_Y = 100, BUTTON_WIDTH = 64, BUTTON_HEIGHT = 20, CENTRE_SIZE = 20;
    /** How much one click scales the size by (width and height together), and changes bank (degrees). */
    static final float SCALE_STEP = 1.25f, BANK_STEP = 5;
    private static final int HINT_COLOUR = 0xFFE0E0E0, TITLE_COLOUR = 0xFFFFFFFF, OFF_TEXT = 0xFF707070, HINT_BELOW = 14, TITLE_ABOVE = 14;
    /** Slice label fills: plain, pointed at, not usable here; the lit one's frame and line. */
    private static final int SLICE = 0xC0303040, SLICE_LIT = 0xE05080C0, SLICE_OFF = 0x80202028, LIT_FRAME = 0xFFFFD040, LINE_DOT_EVERY = 2;
    /** Within this far of the middle (GUI pixels) no slice is picked; letting go of the key sooner than TAP_MS there keeps it open. */
    private static final double DEAD_ZONE = 14;
    private static final long TAP_MS = 250;

    /** One choice in the ring: its label, what it sends for the point, its tooltip, and whether it needs a point. */
    private record Choice(String label, int op, float value, String tip, boolean pointOnly) {}

    /** Clockwise from the top, each opposite its undoing (or its pair). NODE_SETTINGS is the settings screen. */
    private static final int NODE_SETTINGS = -1;
    private static final List<Choice> RING = List.of(
        new Choice("Bigger", SurfNet.Build.SCALE, SCALE_STEP, "Width and height up together: the same angles", false),
        new Choice("Bank right", SurfNet.Build.BANK, BANK_STEP, "Roll it: the right side down", false),
        new Choice("Next block", SurfNet.Build.BLOCK, 1, "The next block in the palette", false),
        new Choice("Copy prev", SurfNet.Build.COPY_PREVIOUS, 0, "Copy the point before it in its ramp", true),
        new Choice("Flip side", SurfNet.Build.FLIP, 0, "Mirror it: a one-sided ramp's slope (a quarter-pipe) goes to the other side", false),
        new Choice("Profile", SurfNet.Build.PROFILE, 0, "The next profile: ramp, tube, half-pipe, quarter-pipe", false),
        new Choice("Smaller", SurfNet.Build.SCALE, 1 / SCALE_STEP, "Width and height down together: the same angles", false),
        new Choice("Bank left", SurfNet.Build.BANK, -BANK_STEP, "Roll it: the left side down", false),
        new Choice("Prev block", SurfNet.Build.BLOCK, -1, "The block before in the palette", false),
        new Choice("Defaults", SurfNet.Build.APPLY_DEFAULTS, 0, "Give it your defaults for new ramps", true),
        new Choice("Settings", NODE_SETTINGS, 0, "Every setting", false),
        new Choice("Next kind", SurfNet.Build.NEXT_KIND, 0, "Line, arc, spline in turn (the item gives new points theirs)", true));
    /** The dim box behind the ring, so the HUD and chat don't show through. */
    private static final int BACKDROP_COLOUR = 0xEC101018, BACKDROP_MARGIN = 8;

    private final long id;

    private QuickMenu(long id) {
        super(Component.literal("Quick menu"));
        this.id = id;
    }

    /** The key: opens the ring on the point looked at, else (a node item in hand) on the defaults, else says why not. */
    static void request() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof QuickMenu) {
            mc.setScreen(null);
            return;
        }
        BuildView.Point p = BuildView.active() ? BuildView.picked() : null;
        long on = p != null ? p.id() : BuildView.holdingNodeItem() ? SurfNet.NodeInfo.DEFAULTS : SurfNet.NodeInfo.NO_NODE;
        if (on != SurfNet.NodeInfo.NO_NODE) {
            QuickMenu q = new QuickMenu(on);
            q.keyHeld = true;
            mc.setScreen(q);
        } else if (mc.player != null) {
            mc.player.sendOverlayMessage(Component.literal("Hold a node item for the quick menu: on a point it changes the point, else your defaults"));
        }
    }

    /** Opens the ring on this point, or on the defaults (NodeInfo.DEFAULTS) (the key's way in; the self-test's too). */
    public static void open(long id) {
        Minecraft.getInstance().setScreen(new QuickMenu(id));
    }

    /** Whether the ring is open, and on which point (the self-test reads it). */
    public static long shownOn() {
        return Minecraft.getInstance().screen instanceof QuickMenu q ? q.id : SurfNet.NodeInfo.NO_NODE;
    }

    /** What a choice does: the Build op for the point (or the defaults), or the settings screen. */
    public static void choose(long id, int op, float value) {
        if (op == NODE_SETTINGS) {
            NodeScreen.query(id);
            return;
        }
        Platform.toServer(new SurfNet.Build(op, id, value));
    }

    private boolean onDefaults() {
        return id == SurfNet.NodeInfo.DEFAULTS;
    }

    /**
     * The slice a direction from the centre points at (GUI pixels, y down), or -1 inside the dead zone. Directions
     * are measured on the ring's ellipse squashed to a circle, so each slice is the wedge round its label.
     */
    public static int sliceAt(double dx, double dy) {
        if (Math.hypot(dx, dy) < DEAD_ZONE) return -1;
        double angle = Math.atan2(dx / RADIUS_X, -dy / RADIUS_Y);
        int n = RING.size();
        return Math.floorMod((int) Math.round(angle / (2 * Math.PI / n)), n);
    }

    /** The slice under the mouse, or -1 (the dead zone, or one that needs a point while on the defaults). */
    private int highlighted() {
        int s = sliceAt(lastX - width / 2.0, lastY - height / 2.0);
        return s >= 0 && usable(RING.get(s)) ? s : -1;
    }

    private boolean usable(Choice c) {
        return !(c.pointOnly() && onDefaults());
    }

    /**
     * A flick: the slice this direction points at is applied and the ring closes (the key let go). In the dead zone
     * nothing happens and the ring stays open, to click. True if a slice was applied (the self-test calls it too).
     */
    public static boolean flick(double dx, double dy) {
        if (!(Minecraft.getInstance().screen instanceof QuickMenu q)) return false;
        int s = sliceAt(dx, dy);
        if (s < 0 || !q.usable(RING.get(s))) return false;
        Choice c = RING.get(s);
        q.onClose();
        choose(q.id, c.op(), c.value());
        return true;
    }

    /** The mouse as it last moved or clicked (GUI pixels); the middle until it moves. */
    private int lastX, lastY;
    /** When the ring opened (ms): letting go of the key this soon, in the dead zone, is a tap (the ring stays). */
    private final long openedAt = System.currentTimeMillis();
    /** Whether the key that opened the ring is still down (opened by the key, not let go yet). */
    private boolean keyHeld;

    @Override
    protected void init() {
        lastX = width / 2;
        lastY = height / 2;
    }

    /** Where slice i's label box sits (its left and top). */
    private int[] boxAt(int i) {
        double angle = 2 * Math.PI * i / RING.size();
        return new int[] {width / 2 + (int) Math.round(Math.sin(angle) * RADIUS_X) - BUTTON_WIDTH / 2,
            height / 2 - (int) Math.round(Math.cos(angle) * RADIUS_Y) - BUTTON_HEIGHT / 2};
    }

    @Override
    public void mouseMoved(double x, double y) {
        lastX = (int) x;
        lastY = (int) y;
        super.mouseMoved(x, y);
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent e, boolean doubleClick) {
        // A click picks the slice the mouse points at (anywhere in its wedge) and the ring stays for more; in the
        // middle it closes.
        lastX = (int) e.x();
        lastY = (int) e.y();
        int s = highlighted();
        if (s >= 0) choose(id, RING.get(s).op(), RING.get(s).value());
        else if (sliceAt(lastX - width / 2.0, lastY - height / 2.0) < 0) onClose();
        return true;
    }

    @Override
    public boolean keyReleased(net.minecraft.client.input.KeyEvent e) {
        // Hold the key, flick toward a slice, let go: that slice. A quick tap leaves the ring open to click.
        if (SurfClient.QUICK_KEY.matches(e)) {
            keyHeld = false;
            boolean applied = flick(lastX - width / 2.0, lastY - height / 2.0);
            if (!applied && System.currentTimeMillis() - openedAt > TAP_MS) onClose();
            return true;
        }
        return super.keyReleased(e);
    }

    private int top() {
        return height / 2 - RADIUS_Y - BUTTON_HEIGHT / 2 - TITLE_ABOVE - BACKDROP_MARGIN;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        int cx = width / 2, cy = height / 2, halfW = RADIUS_X + BUTTON_WIDTH / 2 + BACKDROP_MARGIN;
        int bottom = cy + RADIUS_Y + HINT_BELOW + font.lineHeight + BACKDROP_MARGIN;
        g.fill(cx - halfW, top(), cx + halfW, bottom, BACKDROP_COLOUR);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        int cx = width / 2, cy = height / 2, lit = highlighted();
        // The slices' labels; the one the mouse points at lit, with a line to it from the middle.
        for (int i = 0; i < RING.size(); i++) {
            Choice c = RING.get(i);
            int[] b = boxAt(i);
            int fill = i == lit ? SLICE_LIT : usable(c) ? SLICE : SLICE_OFF;
            g.fill(b[0], b[1], b[0] + BUTTON_WIDTH, b[1] + BUTTON_HEIGHT, fill);
            if (i == lit) g.outline(b[0], b[1], BUTTON_WIDTH, BUTTON_HEIGHT, LIT_FRAME);
            g.centeredText(font, Component.literal(c.label()), b[0] + BUTTON_WIDTH / 2, b[1] + (BUTTON_HEIGHT - font.lineHeight) / 2 + 1,
                usable(c) ? TITLE_COLOUR : OFF_TEXT);
        }
        g.fill(cx - CENTRE_SIZE / 2, cy - CENTRE_SIZE / 2, cx + CENTRE_SIZE / 2, cy + CENTRE_SIZE / 2, lit < 0 ? SLICE_LIT : SLICE);
        if (lit >= 0) {
            int[] b = boxAt(lit);
            line(g, cx, cy, b[0] + BUTTON_WIDTH / 2, b[1] + BUTTON_HEIGHT / 2);
        }
        String title = onDefaults() ? "New ramps: " + BuildView.defaults() : "Point " + id;
        g.centeredText(font, Component.literal(title), cx, top() + BACKDROP_MARGIN / 2, TITLE_COLOUR);
        String hint = lit >= 0 ? RING.get(lit).tip()
            : onDefaults() ? "Points that start a ramp use these; the next copies the last" : "Hold " + SurfClient.QUICK_KEY.getTranslatedKeyMessage().getString() + ", point, let go (or click); Z undoes";
        g.centeredText(font, Component.literal(hint), cx, cy + RADIUS_Y + HINT_BELOW, HINT_COLOUR);
    }

    /** A line of small squares from the middle toward the lit slice, stopping short of its label. */
    private static void line(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = CENTRE_SIZE / 2; i < steps - BUTTON_HEIGHT; i += LINE_DOT_EVERY) {
            int x = x0 + Math.round((x1 - x0) * i / (float) steps), y = y0 + Math.round((y1 - y0) * i / (float) steps);
            g.fill(x, y, x + 1, y + 1, LIT_FRAME);
        }
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        if (SurfClient.QUICK_KEY.matches(e)) {
            // The key held since it opened the ring repeats: only a fresh press (after a tap) closes it.
            if (!keyHeld) onClose();
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
