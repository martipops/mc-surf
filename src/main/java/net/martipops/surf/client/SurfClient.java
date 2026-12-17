package net.martipops.surf.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.Decor;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.Physics;
import net.martipops.surf.core.Preset;
import net.martipops.surf.core.Rules;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.Tracks;
import net.martipops.surf.core.Zone;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The client half, loader-neutral: keys, the mode, the brushes this client knows, drawing and the HUD. Each loader's
 * client entry point (src/neoforge/java, src/fabric/java) registers the keys, the HUD and /surfc and calls the
 * frame, tick, submit and loggedOut hooks from its events.
 */
public final class SurfClient {
    public static final KeyMapping.Category CATEGORY = new KeyMapping.Category(Identifier.fromNamespaceAndPath(SurfMod.ID, "surf"));
    static final KeyMapping MODE_KEY = new KeyMapping("key.mcsurf.mode", InputConstants.Type.KEYSYM, InputConstants.KEY_V, CATEGORY);
    static final KeyMapping RESET_KEY = new KeyMapping("key.mcsurf.reset", InputConstants.Type.KEYSYM, InputConstants.KEY_R, CATEGORY);
    static final KeyMapping MAPS_KEY = new KeyMapping("key.mcsurf.maps", InputConstants.Type.KEYSYM, InputConstants.KEY_M, CATEGORY);
    /**
     * Practice (docs/practice-plan.md): K saves a checkpoint (/saveloc), [ and ] go to the previous and next, B pauses
     * in place and resumes, O flies off to build while paused. None of these are vanilla bindings. Going to the
     * current checkpoint (/tele) and holding up the leaderboard are unbound by default.
     */
    static final KeyMapping SAVELOC_KEY = new KeyMapping("key.mcsurf.saveloc", InputConstants.Type.KEYSYM, InputConstants.KEY_K, CATEGORY);
    static final KeyMapping TELE_KEY = new KeyMapping("key.mcsurf.tele", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    static final KeyMapping CP_PREV_KEY = new KeyMapping("key.mcsurf.cpPrev", InputConstants.Type.KEYSYM, InputConstants.KEY_LBRACKET, CATEGORY);
    static final KeyMapping CP_NEXT_KEY = new KeyMapping("key.mcsurf.cpNext", InputConstants.Type.KEYSYM, InputConstants.KEY_RBRACKET, CATEGORY);
    static final KeyMapping PAUSE_KEY = new KeyMapping("key.mcsurf.pause", InputConstants.Type.KEYSYM, InputConstants.KEY_B, CATEGORY);
    static final KeyMapping BUILD_KEY = new KeyMapping("key.mcsurf.build", InputConstants.Type.KEYSYM, InputConstants.KEY_O, CATEGORY);
    /** The run history screen and its replay viewer. */
    static final KeyMapping HISTORY_KEY = new KeyMapping("key.mcsurf.history", InputConstants.Type.KEYSYM, InputConstants.KEY_H, CATEGORY);
    static final KeyMapping BOARD_KEY = new KeyMapping("key.mcsurf.board", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    /** The keys to register. */
    /** The quick-settings panel for the ramp node looked at (or the nearest). */
    static final KeyMapping NODE_KEY = new KeyMapping("key.mcsurf.node", InputConstants.Type.KEYSYM, InputConstants.KEY_N, CATEGORY);
    /** The builder's undo and redo (they only act while a builder item is held). */
    static final KeyMapping UNDO_KEY = new KeyMapping("key.mcsurf.undo", InputConstants.Type.KEYSYM, InputConstants.KEY_Z, CATEGORY);
    static final KeyMapping REDO_KEY = new KeyMapping("key.mcsurf.redo", InputConstants.Type.KEYSYM, InputConstants.KEY_Y, CATEGORY);
    /** The builder's radial quick menu on the point looked at. */
    static final KeyMapping QUICK_KEY = new KeyMapping("key.mcsurf.quick", InputConstants.Type.KEYSYM, InputConstants.KEY_U, CATEGORY); // not G: vanilla's quick actions
    /**
     * One key per mode, unbound until set in Controls (V stays the cycle). Creative/Build mid-run holds the run where
     * it is and flies from there (ClientPhysics.buildPause); the run's own mode key, like the pause key, goes on.
     */
    static final KeyMapping MODE_SURF_KEY = new KeyMapping("key.mcsurf.modeSurf", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    static final KeyMapping MODE_BHOP_KEY = new KeyMapping("key.mcsurf.modeBhop", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    static final KeyMapping MODE_VANILLA_KEY = new KeyMapping("key.mcsurf.modeVanilla", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    static final KeyMapping MODE_BUILD_KEY = new KeyMapping("key.mcsurf.modeBuild", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY);
    public static final List<KeyMapping> KEYS = List.of(MODE_KEY, MODE_SURF_KEY, MODE_BHOP_KEY, MODE_VANILLA_KEY, MODE_BUILD_KEY, RESET_KEY,
        MAPS_KEY, SAVELOC_KEY, TELE_KEY, BOARD_KEY, NODE_KEY, UNDO_KEY, REDO_KEY, QUICK_KEY, PAUSE_KEY, CP_PREV_KEY, CP_NEXT_KEY, BUILD_KEY,
        HISTORY_KEY);
    /** The HUD layer's id. */
    public static final Identifier HUD = Identifier.fromNamespaceAndPath(SurfMod.ID, "hud");

    private static SurfMode mode = SurfMode.VANILLA;
    private static final BrushSet brushes = new BrushSet();
    private static SelectionView selection;

    /** The building selection to draw. */
    public record SelectionView(BlockPos pos1, BlockPos pos2, List<BlockPos> spline, double width, double height) {}

    private SurfClient() {}

    // --- hooks for the loader's client events ---

    /** Each frame, before the camera is set up: the physics steps and places the player. */
    public static void frame() {
        PerfRun.frame();
        ClientPhysics.frame(Minecraft.getInstance());
    }

    /** After each client tick. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        PerfRun.tick(mc);
        ZFightShots.tick(mc);
        if (mc.player == null) {
            SelfTest.beforeWorld(mc);
            return;
        }
        SelfTest.tick(mc);
        WelcomeScreen.showIfNew(mc);
        Hints.tick(mc, mode);
        while (MODE_KEY.consumeClick()) setMode(mode.next());
        while (MODE_SURF_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(pickMode(SurfMode.SURF)));
        while (MODE_BHOP_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(pickMode(SurfMode.BHOP)));
        while (MODE_VANILLA_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(pickMode(SurfMode.VANILLA)));
        while (MODE_BUILD_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(buildMode(mc)));
        while (MAPS_KEY.consumeClick()) Platform.toServer(new SurfNet.RequestMaps());
        while (NODE_KEY.consumeClick()) {
            if (BuildView.picked() != null) Hints.did(Hints.Hint.POINT_KEYS);
            NodeScreen.request();
        }
        while (QUICK_KEY.consumeClick()) {
            if (BuildView.picked() != null) Hints.did(Hints.Hint.POINT_KEYS);
            QuickMenu.request();
        }
        while (UNDO_KEY.consumeClick()) BuildView.undo(false);
        while (REDO_KEY.consumeClick()) BuildView.undo(true);
        BuildView.tick(mc.options.keyUse.isDown());
        while (RESET_KEY.consumeClick()) resetRun();
        while (SAVELOC_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(Practice.save()));
        while (TELE_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(Practice.tele(0)));
        while (CP_PREV_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(Practice.cycle(-1)));
        while (CP_NEXT_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(Practice.cycle(1)));
        while (PAUSE_KEY.consumeClick()) mc.player.sendOverlayMessage(Component.literal(Practice.togglePause()));
        while (BUILD_KEY.consumeClick()) {
            if (ClientPhysics.paused()) mc.player.sendOverlayMessage(Component.literal(ClientPhysics.toggleBuild()));
        }
        while (HISTORY_KEY.consumeClick()) HistoryScreen.open(mc);
    }

    /** While the level's geometry is collected: the brushes, the selection and the timer zones. */
    public static void submit(SubmitNodeCollector collector, PoseStack poseStack) {
        BrushRenderer.submit(collector, poseStack);
    }

    /** Leaving a world or server: back to vanilla, nothing remembered. */
    public static void loggedOut() {
        mode = SurfMode.VANILLA;
        brushes.clear();
        decor = List.of();
        decorVersion++;
        BuildView.clear();
        zones = List.of();
        ClientPhysics.timer.reset();
        ClientHistory.leave();
        HistoryGhost.clear();
        Practice.clear();
        selection = null;
        board = null;
        course = "";
        boardPhysics = "";
        lastGap = Double.NaN;
        preview = null;
        ClientConfig.serverRules = Rules.FREE;
    }

    /** The server's rules: fixed physics take over (the run restarts if they change what we surf with). */
    public static void onRules(SurfNet.Rules p) {
        Physics before = ClientConfig.effectivePhysics();
        Rules r = Rules.parse(p.text(), new ArrayList<>());
        ClientConfig.serverRules = r;
        if (!ClientConfig.effectivePhysics().equals(before)) physicsChanged();
        if (!r.allows(style)) style = Style.NORMAL; // the server says so too (Mode)
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || r.equals(Rules.FREE)) return;
        // Quiet chat: told once a game session, and again when they change (not on every join or reload).
        String said = "Server rules: " + r.describe();
        if (ClientConfig.quietChat && said.equals(rulesTold)) return;
        rulesTold = said;
        mc.player.sendSystemMessage(Component.literal(said));
    }

    /** The last server rules told in chat (quiet chat tells the same ones once). */
    private static String rulesTold;

    /** The server stops the run (a datapack's /surf run stop): no time, the recording starts over. */
    public static void onRunControl(SurfNet.RunControl p) {
        if (p.action() == SurfNet.RunControl.RESET_DONE) {
            ClientPhysics.resetDone(p.value());
            return;
        }
        if (p.action() != SurfNet.RunControl.STOP) return;
        ClientPhysics.timer.reset();
        ClientPhysics.recorder.reset();
        lastGap = Double.NaN;
    }

    // --- a map placement being previewed (/surf place) ---

    private static SurfNet.Preview preview;

    public static void onPreview(SurfNet.Preview p) {
        preview = p.map().isEmpty() ? null : p;
    }

    /** The placement preview the renderer draws, or null. */
    public static SurfNet.Preview preview() {
        return preview;
    }

    // --- the map's leaderboard (the server sends it for the player's style) ---

    /** The board for the course here in the current style, or null (no course, or not sent yet). */
    private static Leaderboard board;
    private static int boardRank, boardOf;
    /** Whether the course here ranks: false on a practice course (a saved map in this version). */
    private static boolean boardRanked = true;
    /** The gap to the PB at the last checkpoint this run (seconds, negative: ahead), or NaN. */
    private static double lastGap = Double.NaN;

    /** The style of the last board the server sent: the style it has for this player (it sends the board on a change). */
    private static Style boardStyle;

    public static Style boardStyle() {
        return boardStyle;
    }

    /** The course here as the server names it (from its last board), or "" (run history files by it). */
    private static String course = "";

    public static String course() {
        return course;
    }

    public static void onBoard(SurfNet.Board p) {
        Style s = Style.byId(p.style());
        boardStyle = s;
        // Another course: the attempt so far belongs to the old one (saved under it).
        if (!p.course().equals(course)) {
            ClientHistory.end();
            HistoryGhost.clear();
        }
        course = p.course();
        board = p.course().isEmpty() || s != style ? null : Leaderboard.decode(p.entries());
        boardRank = p.rank();
        boardOf = p.of();
        boardRanked = p.ranked();
        boardPhysics = p.physics();
    }

    /** "" while the board shown is the server's main one, else the tag of the custom physics it's for. */
    private static String boardPhysics = "";

    public static String boardPhysics() {
        return boardPhysics;
    }

    /** The tag of the physics in use now (what times are set with), with the scale if it isn't the standard one. */
    static String physicsTag() {
        return net.martipops.surf.core.Physics.withCssRampbugs(
            net.martipops.surf.core.Physics.withScale(ClientConfig.effectivePhysics().tag(mode == SurfMode.BHOP), ClientConfig.unitsPerBlock),
            ClientConfig.cssRampbugs);
    }

    private static void sendMode() {
        Platform.toServer(new SurfNet.Mode(mode.ordinal(), style.id, physicsTag()));
    }

    /** The board as the HUD has it (tests read it), or null. */
    public static Leaderboard board() {
        return board;
    }

    private static Leaderboard.Entry myBest() {
        Minecraft mc = Minecraft.getInstance();
        return board == null || mc.player == null ? null : board.best(style, mc.player.getUUID());
    }

    public static SurfMode mode() {
        return mode;
    }

    private static List<Zone> zones = List.of();

    public static BrushSet brushes() {
        return brushes;
    }

    /** The dimension's map decor (static props drawn as a mesh), and a number that changes whenever it does. */
    private static List<Decor> decor = List.of();
    private static int decorVersion;

    public static List<Decor> decor() {
        return decor;
    }

    public static int decorVersion() {
        return decorVersion;
    }

    public static void onDecor(SurfNet.DecorMesh p) {
        List<Decor> next = new ArrayList<>(p.reset() ? List.of() : decor);
        try {
            next.addAll(Decor.decode(p.data()));
        } catch (IOException e) {
            SurfMod.LOG.warn("Bad decor packet: {}", e.toString());
            return;
        }
        decor = List.copyOf(next);
        decorVersion++;
    }

    public static SelectionView selection() {
        return selection;
    }

    /**
     * A mode's own key: another mode switches (a held run is dropped); this mode's goes on from a pause (a held run,
     * or practice), and otherwise changes nothing (the run so far keeps going). The message to show.
     */
    static String pickMode(SurfMode m) {
        if (m != mode) {
            setMode(m);
            return "Movement: " + m.label();
        }
        if (m.active() && ClientPhysics.paused()) return Practice.togglePause();
        return "Movement: " + m.label() + " (already)";
    }

    /**
     * The Creative/Build key: in surf or bhop, holds the run (or pauses, for practice) and flies from where you are
     * (ClientPhysics.buildPause); in vanilla movement, creative. The message to show.
     */
    static String buildMode(Minecraft mc) {
        String msg = ClientPhysics.buildPause(null);
        if (msg != null) return msg;
        if (mc.gameMode != null && mc.gameMode.getPlayerMode() == net.minecraft.world.level.GameType.CREATIVE) return "Creative (already)";
        mc.player.connection.sendCommand("gamemode creative");
        return "Creative (if you may)";
    }

    /** Switches mode here and tells the server, which then lets this player move by their own physics. */
    static void setMode(SurfMode m) {
        ClientConfig.ensureLoaded();
        // The history attempt so far was in the old mode: it ends here (its header says which); so does a pause.
        if (m != mode) {
            ClientHistory.end();
            ClientPhysics.dropPause();
        }
        mode = m;
        ClientPhysics.timer.reset();
        ClientPhysics.sync.reset();
        sendMode();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("Movement: " + m.label()));
    }

    private static Style style = Style.NORMAL;

    /** The run style: which keys count, and which board a finish goes on. */
    public static Style style() {
        return style;
    }

    /** Switches style: the run so far doesn't count, and the server's ghosts and boards follow. */
    /**
     * The physics settings changed (a preset, /surfc, the settings screen): a run so far doesn't count, so the timer
     * and the recording start over, and the server hears it (Mode).
     */
    /** R: back to the start of the track (the server moves the player); practice ends once that has landed. */
    static void resetRun() {
        if (!mode.active()) return;
        ClientPhysics.timer.reset();
        int id = Practice.resetRequested();
        Platform.toServer(new SurfNet.Reset(ClientPhysics.timerTrack(), id));
    }

    public static void physicsChanged() {
        ClientPhysics.timer.reset();
        ClientPhysics.recorder.reset();
        // Practice holds: only a reset (R, then at rest in the start) ends it, not a settings change.
        // The attempt so far ran under the old physics: it ends here (its header says which).
        ClientHistory.end();
        lastGap = Double.NaN;
        sendMode();
    }

    static void setStyle(Style s) {
        if (s != style) {
            board = null;
            ClientHistory.end(); // the attempt so far was in the old style
        }
        style = s;
        ClientPhysics.timer.reset();
        ClientPhysics.recorder.reset();
        sendMode();
    }

    // --- packets ---

    public static void onMode(SurfNet.Mode p) {
        ClientConfig.ensureLoaded();
        SurfMode m = SurfMode.byId(p.mode());
        if (m != mode) {
            ClientHistory.end(); // the attempt so far was in the old mode
            ClientPhysics.dropPause(); // so is a pause, and any run it held
        }
        mode = m;
        // The server names a style only to overrule ours (one its rules don't allow).
        Style s = Style.byId(p.style());
        if (s != null && s != style) {
            ClientHistory.end(); // the attempt so far was in the old style
            style = s;
            board = null;
            ClientPhysics.timer.reset();
            ClientPhysics.recorder.reset();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.sendOverlayMessage(Component.literal("Movement: " + mode.label()));
    }

    public static void onBrushes(SurfNet.Brushes p) {
        if (p.reset()) brushes.clear();
        try {
            for (Brush b : BrushSet.decode(p.data())) brushes.add(b);
        } catch (IOException e) {
            SurfMod.LOG.warn("Bad brush packet: {}", e.toString());
        }
    }

    /** The zone list coming in pieces (SurfNet.Zones), taken whole at its last; null outside one. */
    private static List<Zone> zonesComing;

    public static void onZones(SurfNet.Zones p) {
        if (p.first()) zonesComing = new java.util.ArrayList<>();
        if (zonesComing == null) return; // a piece of a list whose start was missed: wait for the next
        try {
            zonesComing.addAll(Zone.decode(p.data()));
        } catch (IOException e) {
            SurfMod.LOG.warn("Bad zone packet: {}", e.toString());
            zonesComing = null;
            return;
        }
        if (p.last()) {
            zones = List.copyOf(zonesComing);
            zonesComing = null;
            zoneLists++;
        }
    }

    /** Whole zone lists taken since the game started (the self-test: a placement that changed nothing sent none). */
    private static long zoneLists;

    public static long zoneLists() {
        return zoneLists;
    }

    /** The teleport zones of the current dimension. */
    public static List<Zone> zones() {
        return zones;
    }

    public static void onRemove(SurfNet.Remove p) {
        for (long id : p.ids()) brushes.remove(id);
    }

    public static void onSelection(SurfNet.Selection p) {
        List<BlockPos> pts = new ArrayList<>();
        for (long l : p.points()) pts.add(BlockPos.of(l));
        BlockPos a = p.pos1() == Long.MIN_VALUE ? null : BlockPos.of(p.pos1());
        BlockPos b = p.pos2() == Long.MIN_VALUE ? null : BlockPos.of(p.pos2());
        selection = a == null && b == null && pts.isEmpty() ? null : new SelectionView(a, b, pts, p.width(), p.height());
    }

    // --- HUD ---

    /** The HUD layer, drawn above the others. */
    public static void hud(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        if (preview != null) {
            String line = "Placing " + preview.map() + (preview.clear() ? "" : " (cuts into the ground)")
                + ": /surf place nudge <x> <y> <z>, here, confirm, cancel";
            g.text(mc.font, line, (g.guiWidth() - mc.font.width(line)) / 2, BOARD_MARGIN, preview.clear() ? PREVIEW_CLEAR : PREVIEW_BLOCKED, true);
        }
        // Build view: what the builder will do, low in the middle (above the hotbar).
        int by = g.guiHeight() - BUILD_HUD_BOTTOM;
        for (String l : BuildView.hudLines().reversed()) {
            if (l.isEmpty()) continue;
            g.text(mc.font, l, (g.guiWidth() - mc.font.width(l)) / 2, by, BUILD_HUD_COLOUR, true);
            by -= mc.font.lineHeight + 2;
        }
        int bottom = runHud(g, mc);
        // The hint goes under the run HUD's lines, however many there are (a ghost race adds two).
        String hint = Hints.current();
        if (hint != null) {
            int hy = Math.max(g.guiHeight() / 2 + HINT_OFFSET, bottom + HINT_GAP);
            g.text(mc.font, hint, (g.guiWidth() - mc.font.width(hint)) / 2, hy, HINT_COLOUR, true);
        }
    }

    /** The run HUD in the middle (speed, keys, timer, records, ghost); returns the y below its last line, or 0. */
    private static int runHud(GuiGraphicsExtractor g, Minecraft mc) {
        if (!mode.active()) return 0;
        ClientConfig.ensureLoaded();
        practicePanel(g, mc);
        if (!ClientConfig.showHud) return 0;
        int speed = (int) Math.round(ClientPhysics.speed());
        String line = String.format(Locale.ROOT, "%s  %d u/s", mode.label(), speed);
        if (ClientPhysics.surfingRamp()) line += "  surfing";
        double sync = ClientPhysics.sync.percent();
        if (sync >= 0 && ClientConfig.showSync) line += String.format(Locale.ROOT, "  sync %.0f%%", sync);
        // The lines first, then where they start: under the crosshair, but moved up as far as it takes to end above
        // the action bar (on a short screen, a long HUD would run into its messages).
        List<String> lines = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        lines.add(line);
        colours.add(0xFFFFFFFF);
        if (ClientConfig.showKeys) {
            lines.add(keysLine());
            colours.add(KEYS_COLOUR);
        }
        String timer = ClientConfig.showTimer ? timerLine() : null;
        if (timer != null) {
            lines.add(timer);
            colours.add(TIMER_COLOUR);
            String pb = recordLine(mc);
            if (pb != null) {
                lines.add(pb);
                colours.add(RECORD_COLOUR);
            }
            String ghost = HistoryGhost.hudLine();
            if (ghost != null) {
                lines.add(ghost);
                colours.add(HistoryGhost.COLOUR);
            }
        }
        int lh = mc.font.lineHeight + 2;
        int ty = Math.min(g.guiHeight() / 2 + HUD_BELOW_CROSSHAIR, g.guiHeight() - ACTION_BAR_TOP - lines.size() * lh);
        for (int i = 0; i < lines.size(); i++) {
            g.text(mc.font, lines.get(i), (g.guiWidth() - mc.font.width(lines.get(i))) / 2, ty, colours.get(i), true);
            ty += lh;
        }
        if (ClientConfig.showTimer && board != null && board.size(style) > 0 && ClientPhysics.timerTrack() == Zone.MAIN
            && (BOARD_KEY.isDown() || ClientPhysics.timer.state() == RunTimer.State.IN_START)) {
            boardPanel(g, mc);
        }
        return ty;
    }

    /** The paused banner (with its keys) at the top, and the saved checkpoints at the right while paused. */
    private static void practicePanel(GuiGraphicsExtractor g, Minecraft mc) {
        if (!ClientPhysics.paused()) return;
        boolean run = ClientPhysics.runHeld();
        String title = run ? (ClientPhysics.building() ? "RUN PAUSED: building" : "RUN PAUSED")
            : ClientPhysics.building() ? "PAUSED: building" : "PAUSED (practice)";
        String keys = run
            ? key(PAUSE_KEY) + " go on with the run from where it paused · " + key(RESET_KEY) + " drop it · " + key(BUILD_KEY)
                + (ClientPhysics.building() ? " back to the spot without going" : " build")
            : ClientPhysics.building()
            ? key(PAUSE_KEY) + " back to the paused spot and go · " + key(BUILD_KEY) + " back without going"
            : key(PAUSE_KEY) + " resume · " + key(SAVELOC_KEY) + " save checkpoint · " + key(CP_PREV_KEY) + " " + key(CP_NEXT_KEY)
                + " checkpoints · " + key(BUILD_KEY) + " build";
        int w = Math.max(mc.font.width(title), mc.font.width(keys));
        int lh = mc.font.lineHeight + 2;
        int top = BOARD_MARGIN + (preview != null ? lh : 0);
        g.fill((g.guiWidth() - w) / 2 - BOARD_PAD, top - BOARD_PAD, (g.guiWidth() + w) / 2 + BOARD_PAD, top + 2 * lh + BOARD_PAD, BOARD_BACK);
        g.text(mc.font, title, (g.guiWidth() - mc.font.width(title)) / 2, top, TIMER_COLOUR, true);
        g.text(mc.font, keys, (g.guiWidth() - mc.font.width(keys)) / 2, top + lh, BOARD_COLOUR, true);
        List<String> cps = Practice.hudLines();
        if (cps.isEmpty()) return;
        int cw = mc.font.width("Checkpoints");
        for (String l : cps) cw = Math.max(cw, mc.font.width(l));
        int x = g.guiWidth() - BOARD_MARGIN - cw, y = top + 3 * lh;
        g.fill(x - BOARD_PAD, y - BOARD_PAD, g.guiWidth() - BOARD_MARGIN + BOARD_PAD, y + (cps.size() + 1) * lh + BOARD_PAD, BOARD_BACK);
        g.text(mc.font, "Checkpoints", x, y, TIMER_COLOUR, true);
        for (int i = 0; i < cps.size(); i++) {
            g.text(mc.font, cps.get(i), x, y + (i + 1) * lh, i == Practice.current() ? BOARD_MINE_COLOUR : BOARD_COLOUR, true);
        }
    }

    /** A key's current binding as the player sees it ("B", "[", "Not bound"). */
    static String key(KeyMapping k) {
        return k.getTranslatedKeyMessage().getString();
    }

    /** The keys line: the keys the movement got this step (for the self-test too). */
    public static String keysLine() {
        return ClientPhysics.lastInput().keys();
    }

    private static final int KEYS_COLOUR = 0xFFA0D0FF;
    /** Build view's HUD lines: their colour, and how far up from the bottom the last one sits (clear of the hotbar). */
    private static final int BUILD_HUD_COLOUR = 0xFFFFE9A0, BUILD_HUD_BOTTOM = 72;
    private static final int TIMER_COLOUR = 0xFFFFE070;
    private static final int RECORD_COLOUR = 0xFFC8C8C8;
    /** The placement preview: drawn and named in green when clear of the ground, red when it cuts into it. */
    public static final int PREVIEW_CLEAR = 0xFF60FF60, PREVIEW_BLOCKED = 0xFFFF5050;
    private static final int BOARD_COLOUR = 0xFFE0E0E0;
    private static final int BOARD_MINE_COLOUR = 0xFF80FF80;
    private static final int BOARD_BACK = 0x80000000;
    /** The board panel's distance from the screen's top right corner and its padding (pixels). */
    private static final int BOARD_MARGIN = 6, BOARD_PAD = 3;
    /** Entries in the panel: the server sends this many and the player's own (Times.SENT). */
    private static final int BOARD_SHOWN = 10;
    private static final int HINT_COLOUR = 0xFFB0E0FF;
    /** Below the speed, keys, timer and record lines (pixels from the screen's middle). */
    private static final int HINT_OFFSET = 67;
    /**
     * The run HUD's first line this far under the middle; and the action bar's top, this far up from the bottom
     * (vanilla draws its messages 68 px up, a line high, with a little room), which the HUD ends above.
     */
    private static final int HUD_BELOW_CROSSHAIR = 18, ACTION_BAR_TOP = 72;
    /** Pixels between the run HUD's last line and a hint under it. */
    private static final int HINT_GAP = 4;

    /** The record line on a course whose runs go on no board. */
    private static final String PRACTICE_COURSE = "Practice map: times aren't ranked";

    /** "PB 1:23.456 #3/12   WR 1:20.000 name" under the timer, or null without a board. */
    private static String recordLine(Minecraft mc) {
        if (board == null || zones.isEmpty() || Practice.active() || ClientPhysics.timerTrack() != Zone.MAIN) return null;
        if (!boardRanked) return PRACTICE_COURSE;
        Leaderboard.Entry wr = board.record(style), mine = myBest();
        if (wr == null) return "No times yet: set the record";
        String pb = mine == null ? "PB none" : "PB " + RunTimer.format(mine.seconds()) + " #" + boardRank + "/" + boardOf;
        return pb + "   WR " + RunTimer.format(wr.seconds()) + " " + wr.name();
    }

    /** The top times (and the player's, if lower down) at the top right. */
    private static void boardPanel(GuiGraphicsExtractor g, Minecraft mc) {
        List<String> lines = new ArrayList<>();
        List<Integer> colours = new ArrayList<>();
        lines.add("Top times" + (style == Style.NORMAL ? "" : " (" + style.label + ")") + (boardPhysics.isEmpty() ? "" : " - custom physics"));
        colours.add(TIMER_COLOUR);
        java.util.UUID me = mc.player.getUUID();
        boolean shown = false;
        int i = 0;
        for (Leaderboard.Entry e : board.top(style, BOARD_SHOWN)) {
            boolean mine = e.player().equals(me);
            shown |= mine;
            lines.add(String.format(Locale.ROOT, "#%d %s %s", ++i, RunTimer.format(e.seconds()), e.name()));
            colours.add(mine ? BOARD_MINE_COLOUR : BOARD_COLOUR);
        }
        Leaderboard.Entry mine = myBest();
        if (!shown && mine != null) {
            lines.add(String.format(Locale.ROOT, "#%d %s %s", boardRank, RunTimer.format(mine.seconds()), mine.name()));
            colours.add(BOARD_MINE_COLOUR);
        }
        int w = 0;
        for (String l : lines) w = Math.max(w, mc.font.width(l));
        int lh = mc.font.lineHeight + 1;
        int x = g.guiWidth() - BOARD_MARGIN - w;
        g.fill(x - BOARD_PAD, BOARD_MARGIN - BOARD_PAD, g.guiWidth() - BOARD_MARGIN + BOARD_PAD, BOARD_MARGIN + lines.size() * lh + BOARD_PAD, BOARD_BACK);
        for (int k = 0; k < lines.size(); k++) g.text(mc.font, lines.get(k), x, BOARD_MARGIN + k * lh, colours.get(k), true);
    }

    /** The timer's HUD line, or null when the map has no timer zones. */
    private static String timerLine() {
        RunTimer t = ClientPhysics.timer;
        double rate = ClientConfig.effectivePhysics().tickRate();
        if (Practice.active() && !zones.isEmpty()) return "Practice (timer off, R to reset)";
        String line = timerState(t, rate);
        if (line == null) return null;
        if (ClientPhysics.runHeld()) line += "  (paused)";
        else if (ClientPhysics.builtDuringRun() && t.state() != RunTimer.State.IN_START) line += "  (not ranked: built during)";
        int track = ClientPhysics.timerTrack();
        if (style != Style.NORMAL) line = "[" + style.label + "] " + line;
        return track == Zone.MAIN ? line : "[" + Zone.trackName(track) + "] " + line;
    }

    private static String timerState(RunTimer t, double rate) {
        return switch (t.state()) {
            case IDLE -> null;
            case IN_START -> "In start zone";
            case RUNNING -> {
                String line = RunTimer.format(t.ticks() / rate);
                if (!t.splits().isEmpty()) {
                    RunTimer.Split last = t.splits().get(t.splits().size() - 1);
                    line += "   CP" + last.index() + " " + RunTimer.format(last.ticks() / rate);
                    if (!Double.isNaN(lastGap)) line += " (" + RunTimer.formatDelta(lastGap) + ")";
                }
                yield line;
            }
            case FINISHED -> "Finished " + RunTimer.format(t.ticks() / rate);
        };
    }

    /** A timer event from the physics: checkpoints show, a finish goes to the server to be announced. */
    static void onTimerEvent(RunTimer.Event e) {
        Minecraft mc = Minecraft.getInstance();
        double rate = ClientConfig.effectivePhysics().tickRate();
        switch (e.type()) {
            case STARTED -> lastGap = Double.NaN;
            case CHECKPOINT -> {
                // The board the client has is the main track's: a bonus run shows no PB gap.
                Leaderboard.Entry pb = ClientPhysics.timerTrack() == Zone.MAIN ? myBest() : null;
                lastGap = pb == null ? Double.NaN : pb.splitGap(e.index(), e.ticks(), rate);
                // Quiet chat: the run HUD's timer line already says the split and its gap to the PB.
                boolean onHud = ClientConfig.quietChat && mode.active() && ClientConfig.showHud && ClientConfig.showTimer;
                if (mc.player != null && !onHud) {
                    long[] stages = Tracks.stages(ClientPhysics.timer.splits(), 0);
                    long stage = stages.length == 0 ? e.ticks() : stages[stages.length - 1];
                    net.minecraft.network.chat.MutableComponent msg = Component.literal("Checkpoint " + e.index() + "  " + RunTimer.format(e.ticks() / rate)
                        + "  (stage " + RunTimer.format(stage / rate) + ")");
                    if (!Double.isNaN(lastGap)) {
                        msg.append(Component.literal("  " + RunTimer.formatDelta(lastGap) + " PB")
                            .withStyle(lastGap <= 0 ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.RED));
                    }
                    mc.player.sendOverlayMessage(msg);
                }
            }
            case FINISHED -> {
                List<RunTimer.Split> sp = ClientPhysics.timer.splits();
                long[] splits = new long[sp.size() * 2];
                for (int i = 0; i < sp.size(); i++) {
                    splits[i * 2] = sp.get(i).index();
                    splits[i * 2 + 1] = sp.get(i).ticks();
                }
                Platform.toServer(new SurfNet.Finish(e.ticks(), rate, style.id, physicsTag(), splits, ClientPhysics.timerTrack()));
            }
            default -> { }
        }
    }

    // --- /surfc: the player's own settings ---

    /**
     * The practice and style commands, CS:S style, for the loader to register beside /surfc: /saveloc, /tele [n],
     * /locs, /style [name].
     */
    public static <S> List<LiteralArgumentBuilder<S>> practiceCommands(BiConsumer<S, Component> reply) {
        return List.of(
            styleCommand(LiteralArgumentBuilder.<S>literal("style"), reply),
            LiteralArgumentBuilder.<S>literal("saveloc").executes(c -> ok(reply, c.getSource(), Practice.save())),
            LiteralArgumentBuilder.<S>literal("tele").executes(c -> ok(reply, c.getSource(), Practice.tele(0)))
                .then(RequiredArgumentBuilder.<S, Integer>argument("n", IntegerArgumentType.integer(1, Practice.MAX_LOCS))
                    .executes(c -> ok(reply, c.getSource(), Practice.tele(IntegerArgumentType.getInteger(c, "n"))))),
            LiteralArgumentBuilder.<S>literal("locs").executes(c -> ok(reply, c.getSource(), Practice.list())));
    }

    /** "style" with no argument shows the style, with one switches to it (the timer resets). */
    private static <S> LiteralArgumentBuilder<S> styleCommand(LiteralArgumentBuilder<S> node, BiConsumer<S, Component> reply) {
        return node.executes(c -> ok(reply, c.getSource(), "Style: " + style.label + " (/style normal, sw, hsw, w, ad, bw)"))
            .then(RequiredArgumentBuilder.<S, String>argument("style", StringArgumentType.word())
                .suggests(net.martipops.surf.Suggest.<S>of(java.util.Arrays.stream(Style.values()).map(s -> s.id).toList()))
                .executes(c -> {
                    Style s = Style.byId(StringArgumentType.getString(c, "style"));
                    if (s == null) return ok(reply, c.getSource(), "Styles: normal, sw, hsw, w, ad, bw");
                    if (!ClientConfig.serverRules.allows(s)) {
                        return ok(reply, c.getSource(), "This server allows these styles: " + ClientConfig.serverRules.styleList() + ".");
                    }
                    setStyle(s);
                    return ok(reply, c.getSource(), "Style: " + s.label + (s == Style.NORMAL ? "" : ", with its own times") + ". Timer reset.");
                }));
    }

    /**
     * /surfc for any loader's client command source S; reply shows a message to the player. The loader registers the
     * returned node with its client command dispatcher.
     */
    public static <S> LiteralArgumentBuilder<S> surfcCommand(BiConsumer<S, Component> reply) {
        return LiteralArgumentBuilder.<S>literal("surfc")
            .executes(c -> ok(reply, c.getSource(), String.format(Locale.ROOT,
                "mode %s, %.0f units per block, %.2f ticks/s, airaccelerate surf %.0f bhop %.0f, autobhop %s (%s)",
                mode.label(), ClientConfig.unitsPerBlock, ClientConfig.tickRate, ClientConfig.surfAirAccelerate,
                ClientConfig.bhopAirAccelerate, ClientConfig.autoBhop, presetName())))
            .then(LiteralArgumentBuilder.<S>literal("preset").executes(c -> ok(reply, c.getSource(), "Physics: " + presetName()
                    + ". Presets: " + String.join(", ", java.util.Arrays.stream(Preset.values()).map(p -> p.id).toList())))
                .then(RequiredArgumentBuilder.<S, String>argument("preset", StringArgumentType.word())
                    .suggests(net.martipops.surf.Suggest.<S>of(java.util.Arrays.stream(Preset.values()).map(p -> p.id).toList(),
                        id -> Preset.byId(id).label))
                    .executes(c -> {
                        Preset p = Preset.byId(StringArgumentType.getString(c, "preset"));
                        if (p == null) return ok(reply, c.getSource(), "Presets: " + String.join(", ", java.util.Arrays.stream(Preset.values()).map(x -> x.id).toList()));
                        return ok(reply, c.getSource(), usePreset(p));
                    })))
            .then(LiteralArgumentBuilder.<S>literal("mode").then(RequiredArgumentBuilder.<S, String>argument("mode", StringArgumentType.word())
                .suggests(net.martipops.surf.Suggest.<S>of(java.util.Arrays.stream(SurfMode.values()).map(m -> m.name().toLowerCase(Locale.ROOT)).toList()))
                .executes(c -> {
                    SurfMode m = SurfMode.byName(StringArgumentType.getString(c, "mode"));
                    if (m == null) return 0;
                    setMode(m);
                    return 1;
                })))
            .then(LiteralArgumentBuilder.<S>literal("scale").then(RequiredArgumentBuilder.<S, Double>argument("unitsPerBlock",
                DoubleArgumentType.doubleArg(1, 1024)).executes(c -> {
                    ClientConfig.unitsPerBlock = DoubleArgumentType.getDouble(c, "unitsPerBlock");
                    ClientConfig.save();
                    physicsChanged(); // the scale is part of the physics tag
                    return ok(reply, c.getSource(), "Scale: " + ClientConfig.unitsPerBlock + " units per block.");
                })))
            .then(LiteralArgumentBuilder.<S>literal("tickrate")
                .then(LiteralArgumentBuilder.<S>literal("66").executes(c -> tickRate(reply, c.getSource(), ClientConfig.TICK_66)))
                .then(LiteralArgumentBuilder.<S>literal("100").executes(c -> tickRate(reply, c.getSource(), 100)))
                .then(LiteralArgumentBuilder.<S>literal("128").executes(c -> tickRate(reply, c.getSource(), 128))))
            .then(LiteralArgumentBuilder.<S>literal("airaccelerate").then(RequiredArgumentBuilder.<S, Double>argument("value",
                DoubleArgumentType.doubleArg(0, 100000)).executes(c -> {
                    double v = DoubleArgumentType.getDouble(c, "value");
                    if (mode == SurfMode.BHOP) ClientConfig.bhopAirAccelerate = v;
                    else ClientConfig.surfAirAccelerate = v;
                    ClientConfig.save();
                    physicsChanged();
                    return ok(reply, c.getSource(), "Air acceleration for " + (mode == SurfMode.BHOP ? "bhop" : "surf") + ": " + v);
                })))
            .then(LiteralArgumentBuilder.<S>literal("autobhop")
                .then(LiteralArgumentBuilder.<S>literal("on").executes(c -> autoBhop(reply, c.getSource(), true)))
                .then(LiteralArgumentBuilder.<S>literal("off").executes(c -> autoBhop(reply, c.getSource(), false))))
            .then(LiteralArgumentBuilder.<S>literal("hud")
                .then(LiteralArgumentBuilder.<S>literal("on").executes(c -> hudOn(true)))
                .then(LiteralArgumentBuilder.<S>literal("off").executes(c -> hudOn(false))))
            .then(LiteralArgumentBuilder.<S>literal("textures")
                .then(LiteralArgumentBuilder.<S>literal("on").executes(c -> textures(reply, c.getSource(), true)))
                .then(LiteralArgumentBuilder.<S>literal("off").executes(c -> textures(reply, c.getSource(), false))));
    }

    /** The preset the player's settings are, or "your own settings". */
    public static String presetName() {
        Preset p = Preset.matching(ClientConfig.physics());
        String own = p == null ? "your own settings" : p.label + " preset";
        Rules r = ClientConfig.serverRules;
        return r.fixesPhysics() ? own + "; this server " + r.describe() : own;
    }

    /** Switches to a preset's physics (saved; the run resets, its times go on that physics' board). The reply. */
    public static String usePreset(Preset p) {
        ClientConfig.apply(p);
        ClientConfig.save();
        physicsChanged();
        return "Physics: " + p.label + " (" + p.physics.describe(mode == SurfMode.BHOP) + "). Timer reset.";
    }

    private static <S> int textures(BiConsumer<S, Component> reply, S src, boolean on) {
        ClientConfig.mapTextures = on;
        ClientConfig.save();
        return ok(reply, src, "Map textures " + (on ? "on (where this computer has the CS:S files)." : "off: colours and a grid."));
    }

    private static <S> int tickRate(BiConsumer<S, Component> reply, S src, double rate) {
        ClientConfig.tickRate = rate;
        ClientConfig.save();
        physicsChanged();
        return ok(reply, src, String.format(Locale.ROOT, "Physics at %.2f steps a second.", rate));
    }

    private static <S> int autoBhop(BiConsumer<S, Component> reply, S src, boolean on) {
        ClientConfig.autoBhop = on;
        ClientConfig.save();
        physicsChanged();
        return ok(reply, src, "Auto bunnyhop " + (on ? "on: hold jump." : "off: time each jump."));
    }

    private static int hudOn(boolean on) {
        ClientConfig.showHud = on;
        ClientConfig.save();
        return 1;
    }

    private static <S> int ok(BiConsumer<S, Component> reply, S src, String msg) {
        reply.accept(src, Component.literal(msg));
        return 1;
    }
}
