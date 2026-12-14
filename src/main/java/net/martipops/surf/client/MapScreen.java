package net.martipops.surf.client;

import java.util.List;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The map menu (M): the server's .bsp maps; clicking one loads it here, replacing the map loaded before. */
public final class MapScreen extends Screen {
    private static final int BUTTON_WIDTH = 220, BUTTON_HEIGHT = 20, GAP = 4, TOP = 48, BOTTOM_SPACE = 56;
    private static final int TEXT_COLOUR = 0xFFFFFFFF, NOTE_COLOUR = 0xFFA0A0A0;

    private final List<String> maps;
    private final String loaded;
    private final boolean canLoad;
    private final String folder;
    private int page;

    private MapScreen(SurfNet.MapList list) {
        super(Component.literal("Surf maps"));
        this.maps = list.maps();
        this.loaded = list.loaded();
        this.canLoad = list.canLoad();
        this.folder = list.folder();
    }

    /** How many maps the menu lists (for the self-test). */
    public int mapCount() {
        return maps.size();
    }

    /** The server's answer to the M key. */
    public static void open(SurfNet.MapList list) {
        Minecraft.getInstance().setScreen(new MapScreen(list));
    }

    private int perPage() {
        return Math.max(1, (height - TOP - BOTTOM_SPACE) / (BUTTON_HEIGHT + GAP));
    }

    private int pages() {
        return Math.max(1, (maps.size() + perPage() - 1) / perPage());
    }

    @Override
    protected void init() {
        page = Math.min(page, pages() - 1);
        int x = (width - BUTTON_WIDTH) / 2;
        int from = page * perPage();
        for (int i = from; i < Math.min(maps.size(), from + perPage()); i++) {
            String file = maps.get(i);
            String label = net.martipops.surf.core.MapFolder.shortName(file);
            if (file.equals(loaded)) label += "  (loaded)";
            Button b = Button.builder(Component.literal(label), btn -> load(file))
                .bounds(x, TOP + (i - from) * (BUTTON_HEIGHT + GAP), BUTTON_WIDTH, BUTTON_HEIGHT).build();
            b.active = canLoad;
            addRenderableWidget(b);
        }
        int y = height - BOTTOM_SPACE + GAP * 2;
        int third = (BUTTON_WIDTH - 2 * GAP) / 3;
        Button prev = Button.builder(Component.literal("<"), btn -> turn(-1)).bounds(x, y, third, BUTTON_HEIGHT).build();
        Button next = Button.builder(Component.literal(">"), btn -> turn(1)).bounds(x + 2 * (third + GAP), y, third, BUTTON_HEIGHT).build();
        prev.active = page > 0;
        next.active = page < pages() - 1;
        addRenderableWidget(prev);
        addRenderableWidget(next);
        addRenderableWidget(Button.builder(Component.literal("Close"), btn -> onClose()).bounds(x + third + GAP, y, third, BUTTON_HEIGHT).build());
    }

    private void turn(int by) {
        page = Math.max(0, Math.min(pages() - 1, page + by));
        rebuildWidgets();
    }

    private void load(String file) {
        Minecraft mc = Minecraft.getInstance();
        onClose();
        if (mc.player == null) return;
        // Into surf mode, so the player lands on the start area instead of falling through it.
        if (!SurfClient.mode().active()) SurfClient.setMode(net.martipops.surf.SurfMode.SURF);
        mc.player.connection.sendCommand("surf load \"" + file.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        g.centeredText(font, title, width / 2, 14, TEXT_COLOUR);
        String note = maps.isEmpty() ? "No maps: put .bsp files in " + folder
            : !canLoad ? "Loading a map needs operator rights."
            : "A map's first load puts its start above you; later loads go to the same spot. Page " + (page + 1) + " of " + pages();
        g.centeredText(font, Component.literal(note), width / 2, 28, NOTE_COLOUR);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
