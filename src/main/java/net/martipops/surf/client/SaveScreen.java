package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.Platform;
import net.martipops.surf.core.MapDraft;
import net.martipops.surf.core.SurfMap;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The save dialog (/surf map save with no name; docs/mockups/maps-save-dialog): a name, author and description, where
 * players start, and what goes in, as the server counted it. Save sends it (SurfNet.DraftSave), and the server checks
 * everything again (server/DraftSaves) and says in chat how it went. The name is checked here only to say so early.
 */
public final class SaveScreen extends Screen {
    private static final int WIDTH = 300, ROW = 24, BUTTON_HEIGHT = 20, GAP = 4, LABEL_WIDTH = 72, TOP = 26;
    private static final int TEXT_COLOUR = 0xFFFFFFFF, NOTE_COLOUR = 0xFFA0A0A0, WARN_COLOUR = 0xFFFF8060, GOOD_COLOUR = 0xFF80E080,
        PANEL_COLOUR = 0xF4101018;

    private final SurfNet.DraftDialog info;
    private String name, author, description = "";
    private boolean spawnHere;
    private Button save;
    private final List<int[]> labelAt = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private int linesY, buttonsY, shownLines;
    private EditBox nameBox, descriptionBox;

    private SaveScreen(SurfNet.DraftDialog info) {
        super(Component.literal("Save as a map draft"));
        this.info = info;
        this.name = info.name();
        this.author = info.author();
        this.spawnHere = !info.hasStart();
    }

    /** The last save's result (chat says it too), or null before any. */
    private static SurfNet.DraftResult lastResult;

    public static void onResult(SurfNet.DraftResult r) {
        lastResult = r;
    }

    /** The last save's result, then none until the next (the self-test waits on it). */
    public static SurfNet.DraftResult takeResult() {
        SurfNet.DraftResult r = lastResult;
        lastResult = null;
        return r;
    }

    /** The server's answer to /surf map save: open the dialog. */
    public static void open(SurfNet.DraftDialog info) {
        Minecraft.getInstance().setScreen(new SaveScreen(info));
    }

    /** The open dialog (for the self-test), or null. */
    public static SaveScreen shown() {
        return Minecraft.getInstance().screen instanceof SaveScreen s ? s : null;
    }

    /** What the server said would go in. */
    public SurfNet.DraftDialog info() {
        return info;
    }

    /**
     * Fills in the name and saves, as typing it and clicking Save does (the self-test uses it): the text goes into
     * the boxes, so their responders decide whether Save is active. False, and nothing sent, if the Save button
     * couldn't be clicked: not active for this name, or not on screen.
     */
    public boolean saveAs(String draftName, String draftDescription) {
        nameBox.setValue(draftName);
        descriptionBox.setValue(draftDescription);
        if (!save.active || save.getY() < 0 || save.getY() + save.getHeight() > height) return false;
        send();
        return true;
    }

    private int left() {
        return (width - WIDTH) / 2;
    }

    @Override
    protected void init() {
        labels.clear();
        labelAt.clear();
        int x = left() + LABEL_WIDTH, w = WIDTH - LABEL_WIDTH, y = TOP;
        nameBox = field("Name", x, y, w, name, SurfMap.MAX_NAME, s -> name = s);
        nameBox.setTooltip(Tooltip.create(Component.literal("Lower-case letters, digits, _ and -")));
        nameBox.setResponder(s -> {
            name = s;
            nameBox.setTextColor(MapDraft.nameRefusal(s) == null ? TEXT_COLOUR : WARN_COLOUR);
            if (save != null) save.active = MapDraft.nameRefusal(s) == null;
        });
        y += ROW;
        field("Author", x, y, w, author, SurfMap.MAX_NAME, s -> author = s).setTooltip(Tooltip.create(Component.literal("Your name by default")));
        y += ROW;
        descriptionBox = field("Description", x, y, w, description, SurfMap.MAX_DESCRIPTION, s -> description = s);
        y += ROW;
        label("Spawn", y);
        Button spawn = Button.builder(Component.literal(spawnLabel()), b -> {
            spawnHere = !spawnHere;
            b.setMessage(Component.literal(spawnLabel()));
        }).bounds(x, y, w, BUTTON_HEIGHT).build();
        spawn.active = info.hasStart();
        if (!info.hasStart()) spawn.setTooltip(Tooltip.create(Component.literal("No main start here: players start where you stand")));
        addRenderableWidget(spawn);
        y += ROW;
        linesY = y;
        // Save and Cancel stay on screen: pinned under the summary, or to the bottom when the summary runs long (it's
        // cut to fit then, with a line saying how much more there is).
        int line = font.lineHeight + 2, bottom = height - BUTTON_HEIGHT - GAP * 2;
        int room = Math.max(0, (bottom - y - GAP) / line - 2); // the heading and the note take two
        shownLines = info.summary().size() <= room ? info.summary().size() : Math.max(0, room - 1);
        int rows = shownLines + (shownLines < info.summary().size() ? 1 : 0) + 2;
        y = Math.min(y + rows * line + GAP, bottom);
        buttonsY = y;
        int half = (WIDTH - GAP) / 2;
        save = Button.builder(Component.literal("Save draft"), b -> send()).bounds(left(), y, half, BUTTON_HEIGHT).build();
        save.active = MapDraft.nameRefusal(name) == null;
        addRenderableWidget(save);
        addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose()).bounds(left() + half + GAP, y, half, BUTTON_HEIGHT).build());
    }

    private EditBox field(String label, int x, int y, int w, String value, int max, java.util.function.Consumer<String> set) {
        label(label, y);
        EditBox box = new EditBox(font, x, y, w, BUTTON_HEIGHT, Component.literal(label));
        box.setMaxLength(max);
        box.setValue(value);
        box.setResponder(set);
        addRenderableWidget(box);
        return box;
    }

    private void label(String text, int y) {
        labels.add(text);
        labelAt.add(new int[] {left(), y + (BUTTON_HEIGHT - font.lineHeight) / 2 + 1});
    }

    private String spawnLabel() {
        return spawnHere ? "Where I stand" : "Main start's reset point";
    }

    private void send() {
        if (MapDraft.nameRefusal(name) != null) return;
        Platform.toServer(new SurfNet.DraftSave(name, author, description, spawnHere));
        onClose();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        g.fill(left() - GAP * 2, 0, left() + WIDTH + GAP * 2, Math.min(height, buttonsY + BUTTON_HEIGHT + GAP), PANEL_COLOUR);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        g.text(font, title.getString(), left(), GAP * 2, TEXT_COLOUR);
        for (int i = 0; i < labels.size(); i++) g.text(font, labels.get(i), labelAt.get(i)[0], labelAt.get(i)[1], TEXT_COLOUR);
        int y = linesY;
        g.text(font, "What goes in", left(), y, TEXT_COLOUR);
        List<String> summary = info.summary();
        for (int i = 0; i < shownLines; i++) {
            String line = summary.get(i);
            y += font.lineHeight + 2;
            g.text(font, line, left() + GAP * 2, y, line.contains("left out") || line.contains("Left out") ? WARN_COLOUR : NOTE_COLOUR);
        }
        if (shownLines < summary.size()) {
            y += font.lineHeight + 2;
            g.text(font, "... and " + (summary.size() - shownLines) + " more lines (a taller window shows them)", left() + GAP * 2, y, NOTE_COLOUR);
        }
        y += font.lineHeight + 2;
        String refusal = MapDraft.nameRefusal(name);
        String note = refusal != null ? "Name: " + refusal
            : info.drafts().contains(name) ? "Replaces your draft " + name + " (same id, a new version)" : "A new draft: an admin publishes it";
        g.text(font, note, left(), y, refusal != null ? WARN_COLOUR : GOOD_COLOUR);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
