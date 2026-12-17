package net.martipops.surf.client;

import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The first-run card: shown once, on the first world joined with the mod (the config's "first-run card seen" turns
 * it back on). The keys shown are the player's own bindings.
 */
public final class WelcomeScreen extends Screen {
    private static final int BUTTON_WIDTH = 160, BUTTON_HEIGHT = 20, LINE_GAP = 4, TOP = 30;
    private static final int TITLE_COLOUR = 0xFFFFE070, TEXT_COLOUR = 0xFFFFFFFF, NOTE_COLOUR = 0xFFA0A0A0;

    public WelcomeScreen() {
        super(Component.literal("Welcome to mc-surf"));
    }

    /** Opens the card if it hasn't been seen (not during the scripted self-test). */
    static void showIfNew(Minecraft mc) {
        if (ClientConfig.onboarded || SelfTest.ON || ZFightShots.ON || PerfRun.ON || mc.screen != null) return;
        mc.setScreen(new WelcomeScreen());
    }

    private static String key(KeyMapping k) {
        return k.getTranslatedKeyMessage().getString();
    }

    private List<String[]> lines() {
        // {text, kind}: kind "h" a heading, "" plain, "n" a note.
        return List.of(
            new String[] {"Surf and bhop like in Counter-Strike, in Minecraft.", ""},
            new String[] {"", ""},
            new String[] {"Keys", "h"},
            new String[] {key(SurfClient.MODE_KEY) + ": movement mode (Vanilla, Surf, Bhop)", ""},
            new String[] {key(SurfClient.MAPS_KEY) + ": map menu (new? load surf_tutorial)", ""},
            new String[] {key(SurfClient.RESET_KEY) + ": back to the start", ""},
            new String[] {"", ""},
            new String[] {"How to surf", "h"},
            new String[] {"Jump onto a slanted ramp and hold A or D toward it.", ""},
            new String[] {"Don't hold W on a ramp: it slows you down.", ""},
            new String[] {"In the air, turn the mouse with the strafe key you hold.", ""},
            new String[] {"Leave the green start zone to start the timer.", ""},
            new String[] {"", ""},
            new String[] {"Settings: Mods > mc-surf > Config. Keys: Options > Controls.", "n"});
    }

    @Override
    protected void init() {
        int y = TOP + (lines().size() + 2) * (font.lineHeight + LINE_GAP);
        addRenderableWidget(Button.builder(Component.literal("Let's go"), b -> onClose())
            .bounds((width - BUTTON_WIDTH) / 2, Math.min(y, height - BUTTON_HEIGHT - LINE_GAP), BUTTON_WIDTH, BUTTON_HEIGHT).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
        super.extractRenderState(g, mouseX, mouseY, a);
        g.centeredText(font, title, width / 2, TOP - font.lineHeight - LINE_GAP * 2, TITLE_COLOUR);
        int y = TOP + font.lineHeight;
        for (String[] l : lines()) {
            int colour = l[1].equals("h") ? TITLE_COLOUR : l[1].equals("n") ? NOTE_COLOUR : TEXT_COLOUR;
            if (!l[0].isEmpty()) g.centeredText(font, Component.literal(l[0]), width / 2, y, colour);
            y += font.lineHeight + LINE_GAP;
        }
    }

    @Override
    public void onClose() {
        ClientConfig.onboarded = true;
        ClientConfig.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
