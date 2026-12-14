package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.Platform;
import net.martipops.surf.core.Zone;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.server.ZoneBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The zone settings screen (builder plan D8): right-click (or N on) a zone's marker in build view. Its track (or,
 * for a reset, whose start it sends you to), a checkpoint's number, the box's size (it keeps its bottom centre),
 * its facing (where R points you, for a start), and Remove. Like the point screen, each click applies at once, the
 * panel sits on the left with the world in view, and the game doesn't pause.
 */
public final class ZoneScreen extends Screen {
    private static final int PANEL_LEFT = 6, PANEL_WIDTH = 236, ROW = 22, BUTTON_HEIGHT = 20, GAP = 4, LABEL_WIDTH = 64, STEP_WIDTH = 20;
    private static final int TITLE_Y = 6, TOP = TITLE_Y + ROW, NOTE_LINES = 3;
    private static final int TEXT_COLOUR = 0xFFFFFFFF, WARN_COLOUR = 0xFFFF8060, PANEL_COLOUR = 0xF4101018;
    private static final double SIZE_STEP = 0.5;
    private static final float YAW_STEP = 45;
    /** Compass names for each 45 degrees of yaw from south (Minecraft's 0). */
    private static final String[] COMPASS = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};

    /** Whether the player asked for the screen and the answer hasn't come: only that answer opens it. */
    private static boolean asked;

    private SurfNet.ZoneInfo info;
    private final List<String> labels = new ArrayList<>();
    private final List<Integer> labelY = new ArrayList<>();

    private ZoneScreen(SurfNet.ZoneInfo info) {
        super(Component.literal("Zone"));
        this.info = info;
    }

    /** Asks for the screen on this zone (right-click or N on its marker; the self-test uses it too). */
    public static void query(SurfNet.ZoneRef ref) {
        asked = true;
        Platform.toServer(new SurfNet.ZoneQuery(ref));
    }

    /** The server's answer: open the screen (if asked), refresh it, or close it saying why. */
    public static void onInfo(SurfNet.ZoneInfo info) {
        Minecraft mc = Minecraft.getInstance();
        boolean wanted = asked;
        asked = false;
        if (!info.found()) {
            if (mc.player != null) mc.player.sendOverlayMessage(Component.literal(info.note()));
            if (mc.screen instanceof ZoneScreen) mc.setScreen(null);
            return;
        }
        // An edit's answer names the zone as it is now (a resize changes its box), so an open screen takes it.
        if (mc.screen instanceof ZoneScreen s) {
            s.info = info;
            s.rebuildWidgets();
        } else if (wanted) {
            mc.setScreen(new ZoneScreen(info));
        }
    }

    /** The zone shown (for the self-test), or null. */
    public static SurfNet.ZoneInfo shown() {
        return Minecraft.getInstance().screen instanceof ZoneScreen s ? s.info : null;
    }

    /** Sends a change, as a click does (the self-test uses it too). */
    public static void send(SurfNet.ZoneEdit e) {
        Platform.toServer(e);
    }

    private Zone.Kind kind() {
        return Zone.Kind.values()[info.ref().kind()];
    }

    private double sizeX() {
        return info.ref().maxX() - info.ref().minX();
    }

    private double sizeZ() {
        return info.ref().maxZ() - info.ref().minZ();
    }

    private double height() {
        return info.ref().maxY() - info.ref().minY();
    }

    private void edit(int track, int index, double sx, double h, double sz, float yaw, int sendsTo) {
        send(new SurfNet.ZoneEdit(info.ref(), false, track, index, sx, h, sz, yaw, sendsTo));
    }

    private static double size(double v) {
        return Math.max(ZoneBuilder.MIN_SIZE, Math.min(ZoneBuilder.MAX_SIZE, Math.round(v / SIZE_STEP) * SIZE_STEP));
    }

    private static int track(int t) {
        return Math.max(Zone.MAIN, Math.min(Zone.MAX_TRACK, t));
    }

    @Override
    protected void init() {
        labels.clear();
        labelY.clear();
        int y = TOP;
        int x = PANEL_LEFT + LABEL_WIDTH, w = PANEL_WIDTH - LABEL_WIDTH;
        SurfNet.ZoneInfo i = info;
        double sx = sizeX(), h = height(), sz = sizeZ();
        if (kind() == Zone.Kind.TELEPORT) {
            label("Sends to", y);
            String to = i.sendsTo() == SurfNet.ZoneInfo.NO_TRACK ? "nowhere (start moved)"
                : i.sendsTo() == Zone.MAIN ? "the main start" : Zone.trackName(i.sendsTo()) + "'s start";
            int from = Math.max(Zone.MAIN, i.sendsTo());
            stepper(x, y, w, to, () -> edit(i.track(), i.index(), sx, h, sz, i.yaw(), track(from - 1)),
                () -> edit(i.track(), i.index(), sx, h, sz, i.yaw(), track(from + 1)), true);
            y += ROW;
            label("In a run", y);
            boolean cp = i.index() == Zone.TO_CHECKPOINT;
            addRenderableWidget(Button.builder(Component.literal(cp ? "To your last checkpoint" : "To the start"),
                    b -> edit(i.track(), cp ? Zone.TO_DEST : Zone.TO_CHECKPOINT, sx, h, sz, i.yaw(), from))
                .bounds(x, y, w, BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.literal("Where falling in sends you while a run is going: its start, or the last "
                    + "checkpoint you touched (the timer keeps running). With no checkpoint yet, the start.")))
                .build());
        } else {
            label("Track", y);
            stepper(x, y, w, i.track() == Zone.MAIN ? "Main" : Zone.trackName(i.track()),
                () -> edit(track(i.track() - 1), i.index(), sx, h, sz, i.yaw(), i.sendsTo()),
                () -> edit(track(i.track() + 1), i.index(), sx, h, sz, i.yaw(), i.sendsTo()), true);
        }
        y += ROW;
        if (kind() == Zone.Kind.CHECKPOINT) {
            label("Number", y);
            stepper(x, y, w, Integer.toString(i.index()), () -> edit(i.track(), Math.max(1, i.index() - 1), sx, h, sz, i.yaw(), i.sendsTo()),
                () -> edit(i.track(), Math.min(ZoneBuilder.MAX_INDEX, i.index() + 1), sx, h, sz, i.yaw(), i.sendsTo()), true);
            y += ROW;
        }
        label("Width (X)", y);
        stepper(x, y, w, trim(sx), () -> edit(i.track(), i.index(), size(sx - SIZE_STEP), h, sz, i.yaw(), i.sendsTo()),
            () -> edit(i.track(), i.index(), size(sx + SIZE_STEP), h, sz, i.yaw(), i.sendsTo()), true);
        y += ROW;
        label("Depth (Z)", y);
        stepper(x, y, w, trim(sz), () -> edit(i.track(), i.index(), sx, h, size(sz - SIZE_STEP), i.yaw(), i.sendsTo()),
            () -> edit(i.track(), i.index(), sx, h, size(sz + SIZE_STEP), i.yaw(), i.sendsTo()), true);
        y += ROW;
        label("Height", y);
        stepper(x, y, w, trim(h), () -> edit(i.track(), i.index(), sx, size(h - SIZE_STEP), sz, i.yaw(), i.sendsTo()),
            () -> edit(i.track(), i.index(), sx, size(h + SIZE_STEP), sz, i.yaw(), i.sendsTo()), true);
        y += ROW;
        if (kind() != Zone.Kind.TELEPORT) {
            label("Facing", y);
            stepper(x, y, w, facing(i.yaw()), () -> edit(i.track(), i.index(), sx, h, sz, i.yaw() - YAW_STEP, i.sendsTo()),
                () -> edit(i.track(), i.index(), sx, h, sz, i.yaw() + YAW_STEP, i.sendsTo()), true);
            y += ROW;
            Button mine = Button.builder(Component.literal("Face my way"), b -> {
                var p = Minecraft.getInstance().player;
                if (p != null) edit(i.track(), i.index(), sx, h, sz, p.getYRot(), i.sendsTo());
            }).bounds(x, y, w, BUTTON_HEIGHT).tooltip(Tooltip.create(Component.literal("Where R points you, for a start"))).build();
            addRenderableWidget(mine);
            y += ROW;
        }
        int half = (PANEL_WIDTH - GAP) / 2;
        addRenderableWidget(Button.builder(Component.literal("Remove"), b -> send(SurfNet.ZoneEdit.removing(info.ref())))
            .bounds(PANEL_LEFT, y + GAP, half, BUTTON_HEIGHT).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
            .bounds(PANEL_LEFT + half + GAP, y + GAP, half, BUTTON_HEIGHT).build());
    }

    private void label(String text, int y) {
        labels.add(text);
        labelY.add(y);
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

    /** "45 deg (south-west)". */
    static String facing(float yaw) {
        float wrapped = ((yaw % 360) + 360) % 360;
        int octant = Math.round(wrapped / YAW_STEP) % COMPASS.length;
        return String.format(Locale.ROOT, "%.0f deg (%s)", wrapped, COMPASS[octant]);
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    private int bottom() {
        return TOP + (labels.size() + 2) * ROW + GAP + font.lineHeight * NOTE_LINES;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        g.fill(PANEL_LEFT - GAP, 0, PANEL_LEFT + PANEL_WIDTH + GAP, Math.min(height, bottom()), PANEL_COLOUR);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        String name = BuildView.zoneName(new Zone(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, kind(), info.index()).withTrack(info.track()));
        g.text(font, name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1), PANEL_LEFT, TITLE_Y, TEXT_COLOUR);
        for (int i = 0; i < labels.size(); i++) g.text(font, labels.get(i), PANEL_LEFT, labelY.get(i) + (BUTTON_HEIGHT - font.lineHeight) / 2 + 1, TEXT_COLOUR);
        if (!info.note().isEmpty()) {
            int y = bottom() - font.lineHeight * NOTE_LINES;
            List<net.minecraft.util.FormattedCharSequence> lines = font.split(Component.literal(info.note()), PANEL_WIDTH);
            for (int i = 0; i < lines.size() && i < NOTE_LINES; i++) g.text(font, lines.get(i), PANEL_LEFT, y + i * (font.lineHeight + 1), WARN_COLOUR);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
