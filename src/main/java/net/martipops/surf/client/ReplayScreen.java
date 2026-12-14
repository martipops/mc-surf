package net.martipops.surf.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Locale;
import net.martipops.surf.core.Marks;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The replay viewer's controls (docs/practice-plan.md): the world stays live and in view, the camera is ReplayView's.
 * Space plays and pauses, Left/Right step a tick (Shift: a second), 1-6 set the speed, N and P jump to the next and
 * previous flagged step, F switches between following the run and a free camera (WASD, E up, Q down, Ctrl faster,
 * right-drag to look), K keeps the file, a click on the timeline seeks, Esc closes. When comparing (History's
 * Compare), the other run is drawn in blue: its path, its hull where it was at the same time, its speed at the same
 * place on the graph, and how far behind or ahead the open run is; C stops comparing.
 */
public final class ReplayScreen extends Screen {
    private static final int MARGIN = 10, GRAPH_HEIGHT = 44, BAR_HEIGHT = 5, PAD = 4;
    /** The graph takes at most this fraction (1/n) of the window's height. */
    private static final int GRAPH_SHARE = 10;
    private static final int BACK = 0x99000000, TEXT = 0xFFFFFFFF, HEAD = 0xFFFFE070, KEYS = 0xFFA0D0FF, NORMAL = 0xFFFF9090,
        FLAG = 0xFFFFD34D, NOTE = 0xFFC0C0C0, BAR_BACK = 0xFF555555, BAR_DONE = 0xFFFFE070, PLAYHEAD = 0xFFFFFFFF;
    private static final int FLAG_MARK = 3;
    /** The speed graph's area under its line: this alpha over the line's colour. */
    private static final int GRAPH_FILL_ALPHA = 0x50000000;
    /** The game's HUD (hotbar, chat, hints) is hidden while the viewer is up; this was its setting before. */
    private boolean hidGui;
    /** Degrees of turn per pixel dragged (right button). */
    private static final double LOOK_SPEED = 0.3;
    /** Right mouse button. */
    private static final int LOOK_BUTTON = 1;
    private String status = "";

    ReplayScreen() {
        super(Component.literal("Replay viewer"));
    }

    @Override
    protected void init() {
        if (ReplayView.takeStoppedRun()) status = "The run you were on stopped counting (practice): reset with R for a timed run";
        if (!hudHidden()) {
            hideHud(true);
            hidGui = true;
        }
    }

    private static boolean hudHidden() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc.options.hideGui;
    }

    private static void hideHud(boolean hide) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        //? if >=26.3 {
        /*if (mc.gui.hud.isHidden() != hide) mc.gui.hud.toggle();
        *///?} else {
        mc.options.hideGui = hide;
        //?}
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        // Nothing: the world is the picture.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        if (!ReplayView.active()) return;
        RunReplay r = ReplayView.run();
        int t = ReplayView.tick(), n = ReplayView.frames();
        RunReplay.Frame f = r.frames().get(t);
        RunReplay.Extra x = r.extras().get(t);
        double rate = r.header().tickRate();
        double now = ReplayView.speedAt(t), before = t > 0 ? ReplayView.speedAt(t - 1) : now;
        java.util.List<String> lines = new java.util.ArrayList<>();
        java.util.List<Integer> colours = new java.util.ArrayList<>();
        add(lines, colours, String.format(Locale.ROOT, "tick %d / %d   %+.3f s   x%s   %s", t, n - 1, (t - r.header().startFrame()) / rate,
            speedLabel(), ReplayView.playing() ? "playing" : "paused"), HEAD);
        add(lines, colours, String.format(Locale.ROOT, "speed %.0f -> %.0f u/s  (%+.0f)   vertical %.0f", before, now, now - before, x.vy()), TEXT);
        add(lines, colours, String.format(Locale.ROOT, "keys %s   yaw %.1f  pitch %.1f   %s%s", keys(f.buttons()), f.yaw(), f.pitch(),
            (x.state() & RunReplay.Extra.ON_GROUND) != 0 ? "ground" : "air", (x.state() & RunReplay.Extra.DUCKED) != 0 ? ", ducked" : ""), KEYS);
        StringBuilder nb = new StringBuilder(x.contactCount() == 0 ? "no contact" : "normal");
        for (int c = 0; c < x.contactCount(); c++) {
            nb.append(String.format(Locale.ROOT, " (%.3f, %.3f, %.3f)", x.contacts()[c * 3], x.contacts()[c * 3 + 1], x.contacts()[c * 3 + 2]));
        }
        add(lines, colours, nb.toString(), NORMAL);
        int flag = ReplayView.flagHere();
        String marks = Marks.describe(x.marks());
        if (flag > 0) add(lines, colours, "flag " + flag + " of " + ReplayView.flags().size() + ": " + marks, FLAG);
        else if (!marks.isEmpty()) add(lines, colours, marks, FLAG);
        else add(lines, colours, ReplayView.flags().size() + " flagged step(s)   " + r.info().result() + "   "
            + ReplayView.file().getFileName(), NOTE);
        if (ReplayView.comparing()) {
            double gap = ReplayView.gap(), them = ReplayView.otherSpeedAt(t);
            String where = Double.isNaN(gap) ? "off its line here (or not started)"
                : String.format(Locale.ROOT, "%.3f s %s   speed %+.0f u/s", Math.abs(gap), gap > 0 ? "behind" : "ahead", now - them);
            add(lines, colours, "vs " + ReplayView.otherFile().getFileName() + ":  " + where, ReplayView.OTHER_COLOUR);
        }
        // The last checkpoint passed, and against the compared run at the same one.
        var split = net.martipops.surf.core.replay.RunCompare.splitAt(r, ReplayView.comparing() ? ReplayView.other() : null, t);
        if (split != null) {
            String vs = Double.isNaN(split.delta()) ? "" : "   " + RunTimer.formatDelta(split.delta()) + " vs the other run";
            add(lines, colours, "checkpoint " + split.index() + " at " + RunTimer.format(split.seconds()) + vs,
                Double.isNaN(split.delta()) ? TEXT : ReplayView.OTHER_COLOUR);
        }
        int w = 0;
        for (String l : lines) w = Math.max(w, font.width(l));
        int lh = font.lineHeight + 2;
        g.fill(MARGIN - PAD, MARGIN - PAD, MARGIN + w + PAD, MARGIN + lines.size() * lh + PAD, BACK);
        for (int i = 0; i < lines.size(); i++) g.text(font, lines.get(i), MARGIN, MARGIN + i * lh, colours.get(i), true);
        timeline(g, t, n);
        java.util.List<String> help = helpLines();
        for (int i = 0; i < help.size(); i++) g.text(font, help.get(i), MARGIN, height - MARGIN - (help.size() - i) * lh + 2, NOTE, true);
        if (!status.isEmpty()) g.text(font, status, MARGIN, graphTop() - FLAG_MARK * 2 - PAD - lh, TEXT, true);
    }

    /** The keys help at the bottom: one line, or two where the window is too narrow for one. */
    private java.util.List<String> helpLines() {
        String a = "Space play · ←/→ tick (Shift: 1 s) · 1-6 speed · N/P next/prev flag";
        String b = "F " + (ReplayView.freeCamera() ? "follow · WASD E/Q fly, right-drag look" : "free cam") + " · K keep"
            + (ReplayView.comparing() ? " · C stop comparing" : "") + " · Esc";
        String one = a + " · " + b;
        return font.width(one) <= width - 2 * MARGIN ? java.util.List.of(one) : java.util.List.of(a, b);
    }

    /** The speed graph's height: GRAPH_HEIGHT, less on a short window. */
    private int graphHeight() {
        return Math.min(GRAPH_HEIGHT, height / GRAPH_SHARE);
    }

    /** The progress bar's top (above the help lines). */
    private int barTop() {
        return height - MARGIN - helpLines().size() * (font.lineHeight + 2) - PAD - BAR_HEIGHT;
    }

    private int graphTop() {
        return barTop() - PAD - graphHeight();
    }

    private static void add(java.util.List<String> lines, java.util.List<Integer> colours, String l, int c) {
        lines.add(l);
        colours.add(c);
    }

    /** The speed graph (one column per pixel, coloured as the path), flags, the progress bar and the playhead. */
    private void timeline(GuiGraphicsExtractor g, int t, int n) {
        int left = MARGIN, right = width - MARGIN, barTop = barTop(), graphHeight = graphHeight();
        int graphBottom = barTop - PAD, graphTop = graphBottom - graphHeight;
        g.fill(left - PAD, graphTop - PAD - FLAG_MARK * 2, right + PAD, barTop + BAR_HEIGHT + PAD, BACK);
        int span = Math.max(1, right - left);
        double top = ReplayView.topSpeed();
        for (int col = 0; col < span; col++) {
            int i = (int) ((long) col * (n - 1) / span);
            double share = ReplayView.speedAt(i) / top;
            int h = (int) Math.round(share * graphHeight);
            int c = ReplayView.speedColour(share);
            // A faint area under a solid line.
            g.fill(left + col, graphBottom - h, left + col + 1, graphBottom, (c & 0x00FFFFFF) | GRAPH_FILL_ALPHA);
            g.fill(left + col, graphBottom - h - 1, left + col + 1, graphBottom - h + 1, c);
            if (ReplayView.comparing()) {
                // The compared run's speed at the same place: a thin line over the open run's.
                int oh = (int) Math.round(ReplayView.otherSpeedAt(i) / top * graphHeight);
                g.fill(left + col, graphBottom - oh, left + col + 1, graphBottom - oh + 1, ReplayView.OTHER_COLOUR);
            }
        }
        for (int f : ReplayView.flags()) {
            int fx = left + (int) ((long) f * span / Math.max(1, n - 1));
            g.fill(fx - FLAG_MARK, graphTop - FLAG_MARK * 2, fx + FLAG_MARK, graphTop - FLAG_MARK, ReplayView.FLAG_COLOUR);
        }
        int px = left + (int) ((long) t * span / Math.max(1, n - 1));
        g.fill(left, barTop, right, barTop + BAR_HEIGHT, BAR_BACK);
        g.fill(left, barTop, px, barTop + BAR_HEIGHT, BAR_DONE);
        g.fill(px, graphTop - FLAG_MARK, px + 1, barTop + BAR_HEIGHT, PLAYHEAD);
    }

    private static String keys(int b) {
        StringBuilder s = new StringBuilder();
        if ((b & RunReplay.Frame.FORWARD) != 0) s.append("W ");
        if ((b & RunReplay.Frame.LEFT) != 0) s.append("A ");
        if ((b & RunReplay.Frame.BACK) != 0) s.append("S ");
        if ((b & RunReplay.Frame.RIGHT) != 0) s.append("D ");
        if ((b & RunReplay.Frame.JUMP) != 0) s.append("jump ");
        if ((b & RunReplay.Frame.DUCK) != 0) s.append("duck ");
        return s.isEmpty() ? "-" : s.toString().trim();
    }

    private static String speedLabel() {
        double s = ReplayView.speed();
        return s == Math.rint(s) ? String.valueOf((int) s) : String.valueOf(s);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (!ReplayView.active()) return super.keyPressed(e);
        int k = e.key();
        int second = (int) Math.round(ReplayView.run().header().tickRate());
        if (k == InputConstants.KEY_SPACE) ReplayView.togglePlay();
        else if (k == InputConstants.KEY_RIGHT) ReplayView.step(e.hasShiftDown() ? second : 1);
        else if (k == InputConstants.KEY_LEFT) ReplayView.step(e.hasShiftDown() ? -second : -1);
        else if (k >= InputConstants.KEY_1 && k < InputConstants.KEY_1 + ReplayView.SPEEDS.length) ReplayView.setSpeed(k - InputConstants.KEY_1);
        else if (k == InputConstants.KEY_N) status = ReplayView.jumpFlag(1) ? "" : "No flagged step after this one";
        else if (k == InputConstants.KEY_P) status = ReplayView.jumpFlag(-1) ? "" : "No flagged step before this one";
        else if (k == InputConstants.KEY_F) ReplayView.toggleCamera();
        else if (k == InputConstants.KEY_K) keep();
        else if (k == InputConstants.KEY_C && ReplayView.comparing()) ReplayView.uncompare();
        else return super.keyPressed(e);
        return true;
    }

    private void keep() {
        try {
            var moved = ClientHistory.history().keep(ReplayView.file());
            ReplayView.file(moved);
            status = "Kept: " + moved.getFileName() + " (never pruned)";
        } catch (java.io.IOException ex) {
            status = "Could not keep it: " + ex.getMessage();
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (ReplayView.active() && e.button() == 0 && onTimeline(e.y())) {
            seekTo(e.x());
            return true;
        }
        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (!ReplayView.active()) return super.mouseDragged(e, dx, dy);
        if (e.button() == LOOK_BUTTON) {
            ReplayView.look(dx * LOOK_SPEED, dy * LOOK_SPEED);
            return true;
        }
        if (e.button() == 0 && onTimeline(e.y())) {
            seekTo(e.x());
            return true;
        }
        return super.mouseDragged(e, dx, dy);
    }

    /** Whether a mouse height is on the graph or the progress bar (a click there seeks). */
    private boolean onTimeline(double y) {
        return y >= graphTop() && y <= barTop() + BAR_HEIGHT;
    }

    private void seekTo(double mouseX) {
        double share = (mouseX - MARGIN) / Math.max(1, width - 2 * MARGIN);
        ReplayView.step(0);
        ReplayView.seek(share * (ReplayView.frames() - 1));
    }

    @Override
    public void onClose() {
        ReplayView.close();
        super.onClose();
    }

    @Override
    public void removed() {
        if (hidGui) hideHud(false);
        hidGui = false;
        ReplayView.close();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
