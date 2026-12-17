package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Physics;
import net.martipops.surf.core.Preset;
import net.martipops.surf.core.Rules;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The client settings as a plain screen, for loaders without a config screen of their own (Fabric, through Mod
 * Menu). The same fields as /surfc and NeoForge's config screen: numbers in boxes (an out-of-range or unreadable
 * value turns red and isn't kept), switches as buttons. Done saves and goes back.
 */
public final class SettingsScreen extends Screen {
    /** Widths at most: a column's label and field; both columns shrink to fit a narrow screen (labels first). */
    private static final int MAX_LABEL_WIDTH = 150, FIELD_WIDTH = 60, ROW = 22, TOP = 36, HEIGHT = 18, GAP = 8, DONE_WIDTH = 150;
    private int labelWidth = MAX_LABEL_WIDTH;
    private static final int LABEL_PAD = 4;
    private static final String ELLIPSIS = "...";
    private static final int TEXT_COLOUR = 0xFFFFFFFF, BAD_COLOUR = 0xFFFF5050, GOOD_COLOUR = 0xFFE0E0E0;

    private final Screen parent;
    /** The physics when the screen opened: a change restarts the run on Done. */
    private Physics physicsBefore;
    /** The scale when the screen opened: part of the physics tag too. */
    private double scaleBefore = Double.NaN;
    /** "CS:S rampbugs" when the screen opened: part of the physics tag too. */
    private final boolean cssRampbugsBefore = ClientConfig.cssRampbugs;
    private final List<Runnable> keep = new ArrayList<>();
    private final List<Label> labels = new ArrayList<>();

    private record Label(String text, int x, int y) {}

    public SettingsScreen(Screen parent) {
        super(Component.literal("mc-surf settings"));
        this.parent = parent;
    }

    private static Component name(String key) {
        return Component.translatable(SurfMod.ID + ".configuration." + key);
    }

    @Override
    protected void init() {
        keep.clear();
        labels.clear();
        labelWidth = Math.min(MAX_LABEL_WIDTH, (width - GAP * 5) / 2 - FIELD_WIDTH);
        int column = labelWidth + FIELD_WIDTH;
        int left = (width - 2 * column - GAP * 3) / 2;
        int right = left + column + GAP * 3;
        int y = TOP;
        if (physicsBefore == null) physicsBefore = ClientConfig.physics(); // init runs again after a preset or a resize
        if (Double.isNaN(scaleBefore)) scaleBefore = ClientConfig.unitsPerBlock;
        // One click per preset: keeps what's typed so far, takes the preset's physics, and shows them.
        Preset[] presets = Preset.values();
        int span = 2 * column + GAP * 3;
        int each = (span - GAP * (presets.length - 1)) / presets.length;
        for (int i = 0; i < presets.length; i++) {
            Preset p = presets[i];
            Button b = Button.builder(Component.literal(p.label), btn -> {
                for (Runnable r : keep) r.run();
                ClientConfig.apply(p);
                rebuildWidgets();
            }).bounds(left + i * (each + GAP), y, each, HEIGHT).build();
            b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(p.physics.describe(false))));
            b.active = Preset.matching(ClientConfig.physics()) != p; // the one in use is greyed out
            addRenderableWidget(b);
        }
        y += ROW;
        number(left, y, "tickRate", () -> ClientConfig.tickRate, ClientConfig.MIN_TICK_RATE, ClientConfig.MAX_TICK_RATE, v -> ClientConfig.tickRate = v);
        toggle(right, y, "autoBhop", ClientConfig.autoBhop, v -> ClientConfig.autoBhop = v);
        y += ROW;
        number(left, y, "surfAirAccelerate", () -> ClientConfig.surfAirAccelerate, 0, ClientConfig.MAX_AIR_ACCELERATE, v -> ClientConfig.surfAirAccelerate = v);
        toggle(right, y, "showHud", ClientConfig.showHud, v -> ClientConfig.showHud = v);
        y += ROW;
        number(left, y, "bhopAirAccelerate", () -> ClientConfig.bhopAirAccelerate, 0, ClientConfig.MAX_AIR_ACCELERATE, v -> ClientConfig.bhopAirAccelerate = v);
        toggle(right, y, "showSync", ClientConfig.showSync, v -> ClientConfig.showSync = v);
        y += ROW;
        number(left, y, "gravity", () -> ClientConfig.gravity, 0, ClientConfig.MAX_GRAVITY, v -> ClientConfig.gravity = v);
        toggle(right, y, "showTimer", ClientConfig.showTimer, v -> ClientConfig.showTimer = v);
        y += ROW;
        number(left, y, "maxVelocity", () -> ClientConfig.maxVelocity, ClientConfig.MIN_MAX_VELOCITY, ClientConfig.MAX_MAX_VELOCITY, v -> ClientConfig.maxVelocity = v);
        toggle(right, y, "showHints", ClientConfig.showHints, v -> ClientConfig.showHints = v);
        y += ROW;
        number(left, y, "unitsPerBlock", () -> ClientConfig.unitsPerBlock, ClientConfig.MIN_UNITS_PER_BLOCK, ClientConfig.MAX_UNITS_PER_BLOCK, v -> ClientConfig.unitsPerBlock = v);
        toggle(right, y, "mapTextures", ClientConfig.mapTextures, v -> ClientConfig.mapTextures = v);
        y += ROW;
        toggle(right, y, "onboarded", ClientConfig.onboarded, v -> ClientConfig.onboarded = v);
        toggle(left, y, "showKeys", ClientConfig.showKeys, v -> ClientConfig.showKeys = v);
        y += ROW;
        number(left, y, "historyKeep", () -> ClientConfig.historyKeep, 0, ClientConfig.MAX_HISTORY_KEEP, v -> ClientConfig.historyKeep = (int) Math.round(v));
        toggle(right, y, "cssRampbugs", ClientConfig.cssRampbugs, v -> ClientConfig.cssRampbugs = v);
        y += ROW;
        toggle(left, y, "quietChat", ClientConfig.quietChat, v -> ClientConfig.quietChat = v);
        y += ROW + GAP;
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
            .bounds((width - DONE_WIDTH) / 2, y, DONE_WIDTH, HEIGHT + 2).build());
    }

    /** The tooltip of a setting the server fixes. */
    private static final Component FIXED = Component.literal("Fixed by this server's rules (/surf rules)");
    private static final int FIXED_COLOUR = 0xFFA0A0A0;

    /**
     * A labelled number box; its value is kept on Done if it reads and is in range. A value the server's rules fix
     * (the key is a Rules key) shows the server's number, greyed and locked.
     */
    private void number(int x, int y, String key, DoubleSupplier now, double min, double max, Consumer<Double> set) {
        labels.add(new Label(name(key).getString(), x, y + (HEIGHT - font.lineHeight) / 2 + 1));
        EditBox box = new EditBox(font, x + labelWidth, y, FIELD_WIDTH, HEIGHT, name(key));
        Double fixed = ClientConfig.serverRules.fixed(key);
        if (fixed != null) {
            box.setValue(format(fixed));
            box.setEditable(false);
            box.setTextColorUneditable(FIXED_COLOUR);
            box.setTooltip(net.minecraft.client.gui.components.Tooltip.create(FIXED));
            addRenderableWidget(box);
            return;
        }
        box.setValue(format(now.getAsDouble()));
        box.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(SurfMod.ID + ".configuration." + key + ".tooltip")));
        box.setResponder(s -> box.setTextColor(parse(s, min, max) == null ? BAD_COLOUR : GOOD_COLOUR));
        addRenderableWidget(box);
        keep.add(() -> {
            Double v = parse(box.getValue(), min, max);
            if (v != null) set.accept(v);
        });
    }

    /** A labelled on/off button; the choice is kept on Done. */
    private void toggle(int x, int y, String key, boolean now, Consumer<Boolean> set) {
        labels.add(new Label(name(key).getString(), x, y + (HEIGHT - font.lineHeight) / 2 + 1));
        boolean[] on = {now};
        Button b = Button.builder(onOff(now), btn -> {
            on[0] = !on[0];
            btn.setMessage(onOff(on[0]));
        }).bounds(x + labelWidth, y, FIELD_WIDTH, HEIGHT).build();
        b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(SurfMod.ID + ".configuration." + key + ".tooltip")));
        if (key.equals(Rules.AUTO_BHOP) && ClientConfig.serverRules.autoBhop() != null) {
            b.setMessage(onOff(ClientConfig.serverRules.autoBhop()));
            b.active = false;
            b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(FIXED));
            addRenderableWidget(b);
            return;
        }
        addRenderableWidget(b);
        keep.add(() -> set.accept(on[0]));
    }

    private static Component onOff(boolean on) {
        return Component.translatable(on ? "options.on" : "options.off");
    }

    private static String format(double v) {
        return v == Math.rint(v) ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.2f", v);
    }

    /** The number, or null if it doesn't read or is out of range. */
    static Double parse(String s, double min, double max) {
        try {
            double v = Double.parseDouble(s.trim());
            return Double.isFinite(v) && v >= min && v <= max ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public void onClose() {
        for (Runnable r : keep) r.run();
        ClientConfig.save();
        if (!ClientConfig.physics().equals(physicsBefore) || ClientConfig.unitsPerBlock != scaleBefore
            || ClientConfig.cssRampbugs != cssRampbugsBefore) SurfClient.physicsChanged();
        minecraft.setScreen(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        g.centeredText(font, title, width / 2, 14, TEXT_COLOUR);
        // A label too long for its column is cut short; the tooltip says the rest.
        for (Label l : labels) {
            String t = l.text();
            int room = labelWidth - LABEL_PAD;
            if (font.width(t) > room) t = font.plainSubstrByWidth(t, room - font.width(ELLIPSIS)) + ELLIPSIS;
            g.text(font, t, l.x(), l.y(), TEXT_COLOUR, true);
        }
    }
}
