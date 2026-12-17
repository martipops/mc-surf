package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.SurfMod;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.V3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

/**
 * A scripted check with -Dmcsurf.selftest=true (the selftest run): joins, surfs a ramp the server builds, bhops on
 * the ground, logs what happened as SELFTEST lines, takes screenshots and quits. Nothing runs without the property.
 */
final class SelfTest {
    static final boolean ON = Boolean.getBoolean("mcsurf.selftest");
    /** A map file in the server's mcsurf/maps to import first (-Dmcsurf.selftest.map=surf_beginner.bsp), or empty. */
    private static final String MAP = System.getProperty("mcsurf.selftest.map", "");
    /** A watcher client (-Dmcsurf.watch=SurfDev) only logs how it sees that player move, for the multiplayer check. */
    private static final String WATCH = System.getProperty("mcsurf.watch", "");
    /** The longest watch (the surfer's whole self-test, scenario legs included); it ends sooner once they leave. */
    private static final int WATCH_TICKS = 20 * 60 * 30;
    private static final double TICKS_PER_SECOND = 20;
    private static final int IMPORT_WAIT = 120;
    /**
     * The main flow's start: the spline, gen, builder and zone checks come before it, then the tool (from START - 30),
     * so it follows the zone check's end by this lead (a leg that grows pushes everything after it along).
     */
    private static final int TOOL_LEAD = 40;
    /** Surf Scaffold at the sky (after the zone leg): given, used, checked. */
    /** Zone undo: Z brings the last removed zone back, Y takes it away again. */
    private static final int ZONE_UNDO = SelfTest.ZONE_GONE + 2, ZONE_UNDONE = ZONE_UNDO + 5, ZONE_REDONE = ZONE_UNDONE + 5;
    private static final int SCAFFOLD_AT = ZONE_REDONE + 2, SCAFFOLD_USE = SCAFFOLD_AT + 3, SCAFFOLD_CHECK = SCAFFOLD_USE + 4;
    /** Survival's items through place, remove, undo and redo (builder plan D11), after the scaffold. */
    private static final int COST_AT = SCAFFOLD_CHECK + 2, COST_PLACE = COST_AT + 4, COST_PLACED = COST_PLACE + 4, COST_REMOVED = COST_PLACED + 4,
        COST_UNDONE = COST_REMOVED + 4, COST_REDONE = COST_UNDONE + 4, COST_CLEARED = COST_REDONE + 2, COST_REFUSED = COST_CLEARED + 4;
    /** The ramp surface's cost: a ramp with no smooth stone refused, with a stack built, its removal refunded. */
    private static final int SURF_AT = COST_REFUSED + 1, SURF_FIRST = SURF_AT + 3, SURF_SECOND = SURF_FIRST + 4, SURF_REFUSED = SURF_SECOND + 4,
        SURF_PAID_USE = SURF_REFUSED + 3, SURF_PAID = SURF_PAID_USE + 4, SURF_REFUNDED = SURF_PAID + 4;
    /** Smooth stone given for the paid ramp: plenty (a few blocks' ramp costs dozens). */
    private static final int STONE_STACK = 256;
    private static final float SURF_TURN = 90;
    private static final int START = SURF_REFUNDED + TOOL_LEAD;
    private static int surfStonePaid;
    private static boolean costOk = true;
    private static long costPoint = net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE;
    private static final java.util.Set<Long> costBefore = new java.util.HashSet<>();
    private static boolean scaffoldOk;
    private static double quickWidth = Double.NaN, quickHeight = Double.NaN;
    /** Sizes from a scale (a float factor, doubles on the wire) match this closely. */
    private static final double SCALE_SAME = 1e-4;
    private static net.minecraft.core.BlockPos scaffoldAt;
    /** Ticks to wait for a respawn to take before asking again. */
    private static final int RESPAWN_WAIT = 40;
    private static int deadTicks;
    private static final int SURF_FROM = START + 30;
    private static final int SURF_TO = SURF_FROM + 80;
    private static final int GROUND_AT = SURF_TO + 10;
    private static final int GROUND_FROM = GROUND_AT + 30;
    private static final int GROUND_TO = GROUND_FROM + 80;
    /*
     * Bonus tracks: on the ground in surf movement, a bonus 1 start around the player and its end 8 blocks ahead;
     * walking forward through them must finish a bonus run on the client (timed track 1). In single player the
     * server's finish listener must hear track 1 with a rank; in multiplayer that half prints a skip reason.
     */
    private static final int BONUS_AT = GROUND_TO + 22, BONUS_ZONES = BONUS_AT + 4, BONUS_GO = BONUS_ZONES + 6, BONUS_WALK = 50,
        BONUS_CHECK = BONUS_GO + BONUS_WALK + 5, BONUS_RESET = BONUS_CHECK + 2, BONUS_SERVER = BONUS_CHECK + 10;
    /** R lands at the start's destination: within this many blocks of it, horizontally. */
    private static final double BONUS_RESET_REACH = 1;
    private static final double BONUS_KEY = 400;
    /*
     * trigger_push: in surf movement, touching nothing but jump, a push +X at 600 u/s round the player (4 blocks long)
     * must carry them out of it and leave them with about its speed (Source turns the base velocity into velocity on
     * leaving). Hopping keeps them in the air, where nothing slows them.
     */
    private static final int PUSH_AT = BONUS_SERVER + 4, PUSH_GO = PUSH_AT + 4, PUSH_WATCH = 30, PUSH_CHECK = PUSH_GO + PUSH_WATCH;
    /** The exit speed must reach this share of the push's, and the player be carried at least the push's length. */
    private static final double PUSH_SPEED_SHARE = 0.95;
    /*
     * The server's finish check (core/RunCheck): a forged finish (a 50 s main-course run the player never made) must
     * be refused, the board not hear it. The honest bonus finish above passing the same check covers the other side.
     * And the timer leg's recording must have re-simulated on the server with no step off (core/replay/RunVerify).
     */
    private static final int CHEAT_AT = PUSH_CHECK + 4, CHEAT_CHECK = CHEAT_AT + 25;
    private static final long CHEAT_TICKS = 5000;
    private static final double CHEAT_RATE = 100;
    /*
     * Run history, the replay viewer, the practice pause and checkpoint cycling (docs/practice-plan.md), after the
     * check leg: the timed push must be in the history as a finished format 2 file; the viewer opens it, plays, steps,
     * places the camera and jumps to a flag; a pause freezes position and velocity exactly, build mode hands movement
     * to Minecraft, resume restores the frozen state; [ and ] land on each checkpoint exactly.
     */
    private static final int HIST_CHECK = CHEAT_CHECK + 2, VIEW_OPEN = HIST_CHECK + 2, VIEW_PLAY = VIEW_OPEN + 2,
        VIEW_PLAYED = VIEW_PLAY + 10, VIEW_FLAG = VIEW_PLAYED + 2, VIEW_COMPARE = VIEW_FLAG + 2, VIEW_COMPARE_SHOT = VIEW_COMPARE + 3,
        VIEW_CLOSE = VIEW_COMPARE_SHOT + 2, VIEW_GHOST = VIEW_CLOSE + 1;
    /** The compare check: the slow copy stands still this many frames after its start, and is looked at this far on. */
    private static final int COMPARE_LOST = 10, COMPARE_AT = 20;
    private static final int PAUSE_UP = VIEW_CLOSE + 2, PAUSE_GO = PAUSE_UP + 8, PAUSE_HELD = PAUSE_GO + 20, BUILD_ON = PAUSE_HELD + 1,
        BUILD_MOVE = BUILD_ON + 2, BUILD_CHECK = BUILD_MOVE + 3, RESUME = BUILD_CHECK + 1, CP_B = RESUME + 6, CP_CYCLE = CP_B + 2,
        CP_CYCLE2 = CP_CYCLE + 2, PRACTICE_OFF = CP_CYCLE2 + 2, RESET_AWAY = PRACTICE_OFF + 30, RESET_STALE = RESET_AWAY + 20,
        RESET_TP = RESET_STALE + 6, RESET_LANDED = RESET_TP + 20;
    /** The start the /tp check went to, and the server resets taken before the near-reset check. */
    private static net.martipops.surf.core.Zone tpStart;
    private static int resetsBefore;
    /** The /tp must have put the player this close to the start's destination, horizontally (blocks). */
    private static final double TP_LANDED = 1.5;
    /** Where the player was when the self-test pressed R (the reset must move them). */
    private static net.minecraft.world.phys.Vec3 resetFrom;
    /** Blocks above the player the pause leg starts falling from, and how far build mode moves them. */
    private static final double PAUSE_HEIGHT = 12, BUILD_SHIFT = 3;
    /** The synthetic flag the viewer must jump to: this many frames into the run. */
    private static final int VIEW_FLAG_AT = 20;
    private static boolean historyOk, viewerOk, pauseOk, checkpointsOk;
    private static java.nio.file.Path historyFile;
    private static int viewStart;
    private static net.martipops.surf.core.MoveState pauseFrozen, cpA, cpB;
    private static net.minecraft.world.phys.Vec3 pauseAt;
    /*
     * Rampbugs (docs/physics.md section 15): a ramp in 2-block pieces, every other one 0.8 u higher, surfed twice at
     * RB_SPEED. With the fixes on, the in-game detector must log no bug and the surfer keep RB_KEEP of the speed;
     * with "CS:S rampbugs" on, the lips must catch and the detector log and mark it (the whole chain, in game).
     */
    /*
     * And a third surf, on a ramp with gaps wider than the hull and a lip after every other one (review recheck,
     * 2026-12-14): its recording, as the client uploads it, must re-simulate (core/replay/RunVerify) from every frame
     * with no step off, frames over a gap included. The server's verifier rebuilds the state from a frame at its start
     * and after a miss; the seam fix once used a plane remembered from the step before, which no frame carries.
     */
    private static final int RB_FIXED = RESET_LANDED + 4, RB_CSS = RB_FIXED + 50, RB_GAP = RB_CSS + 50, RB_BUILD = 0,
        RB_SURF = RB_BUILD + 25, RB_KICK = RB_SURF + 1, RB_WATCH = 20;
    private static final double RB_SPEED = 1500, RB_KEEP = 0.9;
    /*
     * The build pause (Creative/Build mid-run), the last leg before the scenarios (it ends wherever the Nether trip brings the player
     * back): on the bonus course, a run is held a few ticks out of the start; frozen (state, timer) while the
     * player flies off, then the run's mode key goes on from exactly the frozen state and timer; the run finishes,
     * and its finish never reaches the server.
     */
    private static final int BP_AT = RB_GAP + RB_KICK + RB_WATCH + 4, BP_ZONES = BP_AT + 4, BP_GO = BP_ZONES + 6, BP_HOLD = BP_GO + 12,
        BP_MOVE = BP_HOLD + 3, BP_CHECK = BP_MOVE + 10, BP_RESUME = BP_CHECK + 1, BP_FINISH = BP_RESUME + 50, BP_AGAIN = BP_FINISH + 2,
        BP_GO2 = BP_AGAIN + 20, BP_CREATIVE = BP_GO2 + 12, BP_HELD = BP_CREATIVE + 6, BP_DROPPED = BP_HELD + 20,
        // Refused creative (survival, the asks never sent): held, never falling, still paused after the wait.
        BP_REFUSE = BP_DROPPED + 4, BP_GO3 = BP_REFUSE + 20, BP_ASK = BP_GO3 + 12, BP_WAITING = BP_ASK + 10,
        BP_GAVE_UP = BP_ASK + (int) Math.ceil(ClientPhysics.CREATIVE_WAIT_SECONDS * 20) + 10, BP_GO_ON = BP_GAVE_UP + 1,
        // Late creative: asked, then B at once; when it lands, it's undone and the run isn't paused again.
        BP_LATE = BP_GO_ON + 4, BP_LATE_LANDED = BP_LATE + 30,
        // A server mode change while held: the hold is dropped. Then a dimension change while held: dropped too.
        BP_SERVER = BP_LATE_LANDED + 4, BP_SERVER_SEEN = BP_SERVER + 10, BP_DIM = BP_SERVER_SEEN + 20, BP_DIM_GO = BP_DIM + 12,
        BP_DIM_SEEN = BP_DIM_GO + 30, BP_TIDY = BP_DIM_SEEN + 60, BP_SETTLED = BP_TIDY + 20;
    /** The trip home from the Nether: asked every this many ticks, and done this long before the check. */
    private static final int BP_HOME_EVERY = 10, BP_HOME_SETTLE = 15;
    /** The survival part's protection: Resistance V (no damage at all), for longer than the leg runs. */
    private static final int BP_SAFE_SECONDS = 60, FULL_RESISTANCE = 4;
    /** Blocks the refused-creative check allows the held player to drift (none: they mustn't fall). */
    private static final double BP_HELD_DRIFT = 1e-6;
    private static boolean buildPauseOk;
    private static net.martipops.surf.core.MoveState bpFrozen;
    private static long bpTicks;
    private static net.minecraft.world.phys.Vec3 bpAt, bpHome;
    /** The player object before the dimension change (it must be replaced). */
    private static LocalPlayer bpPlayer;
    /**
     * Then the scenario review's legs (ScenarioTest, 2026-12-14), after the build pause (they build over wherever it
     * leaves the player): the schedule holds at SCENARIOS while they run, each step waiting for what it asked for.
     */
    private static final int SCENARIOS = BP_SETTLED + 4;
    /** Then the map drafts leg (DraftTest, maps plan M1): the schedule holds at DRAFTS while it runs. */
    private static final int DRAFTS = SCENARIOS + 1;
    /** Then the map signs leg (SignsTest, bug hunt 2): the schedule holds at SIGNS while it runs. */
    private static final int SIGNS = DRAFTS + 1;
    /** Then the claims leg (ClaimsTest, bug hunt 2): the schedule holds at CLAIMS while it runs. */
    private static final int CLAIMS = SIGNS + 1;
    private static final int END = CLAIMS + 1;
    private static boolean rbFixedOk, rbCssOk, rbGapOk;
    private static long rbFixesFrom;
    private static int rbEventsFrom;
    private static long rbMarkedFrom;
    private static double rbLowest;
    private static boolean bonusOk, pushOk, cheatOk;
    private static double pushStartX, pushTopSpeed;

    /** Degrees between the velocity and the wished direction while strafing. */
    private static final double OPTIMAL_STRAFE_ANGLE = 89.5;
    /** The push along the ramp, units per second. */
    private static final double SURF_ENTRY_SPEED = 800;

    private static boolean toolOk, timerOk, splineOk;
    private static final int SPLINE_AT = 2, SPLINE_POINTS = 4, SPLINE_MIN_PIECES = 4;
    private static int waitingTicks;
    /** Client ticks (20 a second, menus included) to wait for the join. */
    private static final int JOIN_TIMEOUT_TICKS = 20 * 90;
    private static int ticks = -1;
    private static int surfTicks, surfOnRamp;
    private static double surfMinY = Double.MAX_VALUE, surfMaxSpeed, groundMaxSpeed;
    private static double surfStartX, surfDistance, surfAlong;
    private static long surfStartSteps;

    private SelfTest() {}

    /** The scripted input, or null to read the keys. */
    static MoveInput override(LocalPlayer p) {
        if (!ON) return null;
        if (Media.ON) return Media.override(p);
        if (!PERSIST.isEmpty()) {
            if (!PERSIST_CHECK.equals(PERSIST) || ticks < PERSIST_SURF || ticks >= PERSIST_SURF_END) return null;
            // Along +X on the ramp's +Z slope: hold A (into the ramp) while sliding down it, as in the main surf check.
            return new MoveInput(0, ClientPhysics.velocity().z > 0 ? -400 : 0, -90, 0, false, false);
        }
        if (!BOARDS.isEmpty()) return ScenarioTest.input();
        // Nothing scripted while the import phase runs: its spawn check needs the player standing still (ticks counts
        // through it, so the surf and bunnyhop windows below would otherwise walk the player off the start).
        if (!MAP.isEmpty() && importTicks != -2) return null;
        // The scenario legs walk while they say so (the schedule holds a tick under SCENARIOS between its ticks).
        MoveInput scenario = ScenarioTest.input();
        if (scenario != null) return scenario;
        // The drafts leg's run on the published map: the surf leg's input, while it says so.
        MoveInput drafts = DraftTest.input();
        if (drafts != null) return drafts;
        if (ticks >= SURF_FROM && ticks < SURF_TO) {
            // Facing +X along the ramp; its ridge is on the left. Hold A (into the ramp) while sliding down it,
            // let go while climbing: what a surfer does to stay at one height.
            boolean slidingDown = ClientPhysics.velocity().z > 0;
            return new MoveInput(0, slidingDown ? -400 : 0, -90, 0, false, false);
        }
        if (ticks >= GROUND_FROM && ticks < GROUND_FROM + 20) {
            // Walk up to speed.
            return new MoveInput(400, 0, 0, 0, false, false);
        }
        if (ticks >= GROUND_FROM + 20 && ticks < GROUND_TO) {
            // Bunnyhop like a strafe bot: hold jump and D, keeping the wished direction just under 90 degrees
            // ahead of the velocity (the turn that gains the most speed).
            net.martipops.surf.core.V3 v = ClientPhysics.velocity();
            double velAngle = Math.toDegrees(Math.atan2(v.z, v.x));
            double yaw = velAngle + OPTIMAL_STRAFE_ANGLE - 180;
            return new MoveInput(0, 400, yaw, 0, true, false);
        }
        // Walk forward (+X) out of the bonus start and into its end (the build pause leg's run too, paused or not).
        if (ticks >= BONUS_GO && ticks < BONUS_GO + BONUS_WALK) return new MoveInput(BONUS_KEY, 0, -90, 0, false, false);
        if (ticks >= BP_GO && ticks < BP_FINISH || ticks >= BP_GO2 && ticks < BP_HELD || ticks >= BP_GO3 && ticks < BP_ASK
            || ticks >= BP_DIM && ticks < BP_DIM_GO) {
            return new MoveInput(BONUS_KEY, 0, -90, 0, false, false);
        }
        // Hold jump only (auto bunnyhop) through the push: airborne, ground friction doesn't eat the exit speed.
        if (ticks >= PUSH_GO && ticks < PUSH_CHECK) return new MoveInput(0, 0, -90, 0, true, false);
        // The rampbug leg's surfs: as the surf leg, hold A (into the ramp) only while sliding down it.
        for (int leg : new int[] {RB_FIXED, RB_CSS, RB_GAP}) {
            if (ticks >= leg + RB_KICK && ticks < leg + RB_KICK + RB_WATCH) {
                return new MoveInput(0, ClientPhysics.velocity().z > 0 ? -400 : 0, -90, 0, false, false);
            }
        }
        return null;
    }

    /** How long the game gets to close after the result before the test ends the process itself. */
    private static final long QUIT_GRACE_MS = 30_000;

    /** Closes the game; single player has been seen to hang while closing, so a backstop ends the process. */
    static void quit(Minecraft mc) {
        Thread backstop = new Thread(() -> {
            try {
                Thread.sleep(QUIT_GRACE_MS);
            } catch (InterruptedException e) {
                return;
            }
            log("game didn't close in %d s: ending the process", QUIT_GRACE_MS / 1000);
            Runtime.getRuntime().halt(0);
        }, "mcsurf-selftest-quit");
        backstop.setDaemon(true);
        backstop.start();
        mc.stop();
    }

    /**
     * Before there's a world: a test world from an older version asks whether to back it up first (26.4 opening the
     * 26.1.2 copy). The self-test's world is a throwaway copy: load it without a backup.
     */
    static void beforeWorld(Minecraft mc) {
        if (!ON) return;
        // Each screen the client waits on before the world (a run that never gets in says where it stopped).
        String screen = mc.screen == null ? "none" : mc.screen.getClass().getName();
        if (!screen.equals(lastScreen)) {
            lastScreen = screen;
            log("before the world: screen " + screen + (mc.screen == null ? "" : " (" + mc.screen.getTitle().getString() + ")"));
        }
        // A game folder used for the first time (a new worktree) opens on the accessibility welcome first, and quick
        // play waits behind it: close it as "done", as its Continue button does.
        // It fades out over a few ticks after closing: close it once.
        if (mc.screen instanceof net.minecraft.client.gui.screens.AccessibilityOnboardingScreen a) {
            if (a != welcomeClosed) {
                welcomeClosed = a;
                log("first start in this game folder: closing the accessibility welcome");
                a.onClose();
            }
            return;
        }
        // 26.4 then says the upgrade is done and asks whether to join now: yes (only that screen, by its title's key).
        if (mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen c
            && c.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t && UPGRADE_DONE.equals(t.getKey())) {
            try {
                var f = net.minecraft.client.gui.screens.ConfirmScreen.class.getDeclaredField("callback");
                f.setAccessible(true);
                log("the test world is upgraded: joining it");
                ((it.unimi.dsi.fastutil.booleans.BooleanConsumer) f.get(c)).accept(true);
            } catch (ReflectiveOperationException e) {
                log("RESULT could not answer the upgrade-done screen: " + e);
            }
            return;
        }
        if (!(mc.screen instanceof net.minecraft.client.gui.screens.BackupConfirmScreen s)) return;
        try {
            var f = net.minecraft.client.gui.screens.BackupConfirmScreen.class.getDeclaredField("onProceed");
            f.setAccessible(true);
            log("the test world is from an older version: loading it without a backup");
            ((net.minecraft.client.gui.screens.BackupConfirmScreen.Listener) f.get(s)).proceed(false, false);
        } catch (ReflectiveOperationException e) {
            log("RESULT could not answer the backup screen: " + e);
        }
    }

    private static String lastScreen = "";
    private static net.minecraft.client.gui.screens.Screen welcomeClosed;
    /** The title key of 26.4's "upgrading world completed, join now?" screen. */
    private static final String UPGRADE_DONE = "upgradeWorld.done";

    static void tick(Minecraft mc) {
        if (!ON) return;
        // Single player stops ticking whenever the window loses focus (someone using the desktop): the scripted
        // inputs would then move nobody. Only this run's in-memory option changes; options.txt is left alone.
        mc.options.pauseOnLostFocus = false;
        // Nobody touches a self-test client, so "afk" throttling would drop it to a few frames a second and the
        // scripted steps would outrun the game; only a minimized window is throttled.
        if (mc.options.inactivityFpsLimit().get() != net.minecraft.client.InactivityFpsLimit.MINIMIZED) {
            mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        }
        if (mc.player == null || mc.level == null) {
            // Never joined (no dev server?): say so and quit rather than wait on the menu forever.
            if (++waitingTicks == JOIN_TIMEOUT_TICKS) {
                log("RESULT could not join the dev server");
                quit(mc);
            }
            return;
        }
        LocalPlayer p = mc.player;
        // A player who left dead joins dead (on the dev server, after a run that died): respawn before anything, or
        // every teleport and check acts on a corpse.
        if (p.isDeadOrDying()) {
            if (++deadTicks == 1) {
                log("joined dead: respawning");
                p.respawn();
            }
            if (deadTicks > RESPAWN_WAIT) deadTicks = 0;
            return;
        }
        ticks++;
        if (!WATCH.isEmpty()) {
            watch(mc);
            return;
        }
        if (!GHOST.isEmpty()) {
            ghostVideo(mc);
            return;
        }
        if (Media.ON) {
            Media.tick(mc, ticks);
            return;
        }
        // Creative first: the ghost video leaves SurfDev a spectator in the dev server's world, and a spectator's
        // movement is never ours (every movement check then reads zero).
        if (ticks == 1) p.connection.sendCommand("gamemode creative");
        if (ticks == 1 && !apiListening) {
            apiListening = true;
            net.martipops.surf.api.SurfClientApi.onRun(e -> apiRuns.add(e));
            net.martipops.surf.api.SurfApi.onFinish(f -> apiFinish = f);
        }
        if (!PERSIST.isEmpty()) {
            // Its own schedule, with holds as the main one (the draft's save is waited on).
            if (!held(mc)) persistPhase(mc, p);
            return;
        }
        if (!BOARDS.isEmpty()) {
            if (ticks >= PERSIST_READY && !ScenarioTest.boards(mc, p, BOARDS)) {
                log("RESULT boards-%s %s", BOARDS, ScenarioTest.boardsOk ? "PASS" : "FAIL");
                SurfClient.setMode(SurfMode.VANILLA);
                quit(mc);
            }
            return;
        }
        if (!MAP.isEmpty() && importPhase(mc, p)) return;
        if (held(mc)) return;
        apiCheck(mc, p);
        keysCheck();
        // A spline drawn with the tool in the air while turning: preview, then build.
        if (ticks == SPLINE_AT) p.connection.sendCommand("item replace entity @s hotbar.0 with mcsurf:ramp_tool");
        if (ticks == SPLINE_AT + 5) {
            p.connection.sendCommand("surf clear");
            p.connection.sendCommand("surf spline start");
        }
        for (int i = 0; i < SPLINE_POINTS; i++) {
            if (ticks == SPLINE_AT + 10 + i * 5) {
                p.getInventory().setSelectedSlot(0);
                p.setYRot(-150f + i * 40f);
                p.setXRot(-15f);
                mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
            }
        }
        if (ticks == SPLINE_AT + 10 + SPLINE_POINTS * 5 + 3) {
            p.setYRot(-90f);
            p.setXRot(10f);
        }
        if (ticks == SPLINE_AT + 10 + SPLINE_POINTS * 5 + 6) {
            SurfClient.SelectionView sel = SurfClient.selection();
            log("spline: %d points previewed", sel == null ? 0 : sel.spline().size());
            shot(mc, "spline");
        }
        if (ticks == SPLINE_AT + 10 + SPLINE_POINTS * 5 + 8) p.connection.sendCommand("surf spline build");
        if (ticks == SPLINE_AT + 10 + SPLINE_POINTS * 5 + 16) {
            splineOk = SurfClient.brushes().size() > SPLINE_MIN_PIECES;
            log("spline: built %d pieces (%s)", SurfClient.brushes().size(), splineOk ? "ok" : "WRONG");
            shot(mc, "spline-built");
        }
        genCheck(p);
        blockCheck(mc, p);
        defaultsCheck(mc, p);
        zoneCheck(mc, p);
        zoneUndoCheck();
        scaffoldCheck(mc, p);
        costCheck(p);
        // The Ramp Tool, right-clicked at the sky: the server must answer with corner 1 a few blocks ahead.
        if (ticks == START - 30) p.connection.sendCommand("item replace entity @s hotbar.0 with mcsurf:ramp_tool");
        if (ticks == START - 20) {
            p.getInventory().setSelectedSlot(0);
            p.setXRot(-60f);
            var r = mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
            log("tool: holding %s, use gave %s", p.getMainHandItem(), r);
        }
        if (ticks == START - 8) {
            SurfClient.SelectionView sel = SurfClient.selection();
            toolOk = sel != null && sel.pos1() != null && sel.pos1().getY() > p.getY() + 2;
            log("tool: right-click at the sky gave corner 1 at %s, player at %s (%s)",
                sel == null || sel.pos1() == null ? "nothing" : sel.pos1().toShortString(), pos(p), toolOk ? "ok" : "WRONG");
            p.setXRot(0f);
        }
        if (ticks == START) {
            log("joined as %s, server brushes %d", p.getName().getString(), SurfClient.brushes().size());
            // Hover (creative flight) until the push, so how long the player waits on the ramp doesn't depend on
            // the frame rate: on a surf ramp you always slide down.
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            surfRampAt = p.position();
            p.connection.sendCommand("surf selftest ramp");
        }
        if (ticks == SURF_FROM - 1) {
            SurfClient.setMode(SurfMode.SURF);
            // The replay leg ends with automatic ghosts off, which lasts until the server restarts: on a dev server
            // that stays up, the next self-test would get no PB ghost. On again for this run's.
            p.connection.sendCommand("surf autoghost on");
        }
        if (ticks == SURF_FROM) {
            log("surf start at %s", pos(p));
            surfStartX = p.getX();
            ClientPhysics.kick(new net.martipops.surf.core.V3(SURF_ENTRY_SPEED, 0, 0));
            surfStartSteps = ClientPhysics.totalSteps;
        }
        if (ticks > SURF_FROM && ticks <= SURF_TO) {
            surfTicks++;
            if (ClientPhysics.surfingRamp()) surfOnRamp++;
            surfMinY = Math.min(surfMinY, p.getY());
            surfMaxSpeed = Math.max(surfMaxSpeed, ClientPhysics.speed());
        }
        if (ticks == SURF_FROM + 40) shot(mc, "surf");
        if (ticks == SURF_TO) {
            surfDistance = p.getX() - surfStartX;
            RunTimer t = ClientPhysics.timer;
            timerOk = t.state() == RunTimer.State.FINISHED;
            log("timer: %s, %d steps = %s", t.state(), t.ticks(), RunTimer.format(t.ticks() / ClientConfig.tickRate));
            double simSeconds = (ClientPhysics.totalSteps - surfStartSteps) / ClientConfig.tickRate;
            surfAlong = simSeconds > 0 ? surfDistance * ClientConfig.unitsPerBlock / simSeconds : 0;
            log("surf: on the ramp %d of %d ticks, lowest y %.2f, top speed %.0f u/s, moved %.1f blocks along it (%.0f u/s simulated), now %s, %d fps",
                surfOnRamp, surfTicks, surfMinY, surfMaxSpeed, surfDistance, surfAlong, pos(p), mc.getFps());
            p.connection.sendCommand("surf selftest where");
        }
        replayCheck(mc, p);
        if (ticks == GROUND_AT) {
            SurfClient.setMode(SurfMode.BHOP);
            p.connection.sendCommand("surf selftest ground");
        }
        if (ticks > GROUND_FROM && ticks <= GROUND_TO) groundMaxSpeed = Math.max(groundMaxSpeed, ClientPhysics.speed());
        if (ticks == GROUND_FROM + 50) shot(mc, "bhop");
        if (ticks == GROUND_TO) {
            log("bhop: top speed %.0f u/s, now %s, %d fps", groundMaxSpeed, pos(p), mc.getFps());
            p.connection.sendCommand("surf selftest where");
        }
        practiceCheck(p);
        styleCheck(mc, p);
        bonusCheck(mc, p);
        historyCheck(mc, p);
        viewerCheck(mc, p);
        pauseCheck(mc, p);
        buildPauseCheck(mc, p);
        rampbugCheck(mc, p, RB_FIXED, false);
        rampbugCheck(mc, p, RB_CSS, true);
        gapCheck(mc, p);
        // Not in the load test: the scenario legs start with /surf clear, which takes the built course's saved runs
        // with it, and the bots replay the surf leg's (selftest-mp-26.3 runs the legs on that node).
        if (ticks == SCENARIOS && LOADTEST) log("scenarios: not run in the load test (they'd clear the run the bots replay)");
        if (ticks == SCENARIOS && !LOADTEST && ScenarioTest.tick(mc, p)) {
            ticks--;
            return;
        }
        // Not in the load test either: the drafts leg loads its published map with /surf clear first, which takes the
        // surf leg's saved run (the one the bots replay) with the built course.
        if (ticks == DRAFTS && LOADTEST) log("drafts: not run in the load test (its /surf clear takes the run the bots replay)");
        if (ticks == DRAFTS && !LOADTEST && DraftTest.tick(mc, p, MAP)) {
            ticks--;
            return;
        }
        if (ticks == SIGNS && SignsTest.tick(mc, p)) {
            ticks--;
            return;
        }
        if (ticks == CLAIMS && ClaimsTest.tick(mc, p)) {
            ticks--;
            return;
        }
        if (ticks == END) {
            boolean surfOk = surfOnRamp > surfTicks * 0.8 && surfAlong > SURF_ENTRY_SPEED * 0.85;
            boolean bhopOk = groundMaxSpeed > 280;
            String maps = MAP.isEmpty() ? "" : ", maps " + (mapsListed > 0 && mapBrushes > 0 && spawnAgrees && reloadAgrees && placeOk && ghostLoadOk ? "PASS" : "FAIL");
            log("RESULT surf %s, bhop %s, tool %s, timer %s, spline %s, replay %s, practice %s, styles %s, gen %s, blocks %s, panel %s, zones %s, scaffold %s, cost %s, api %s, keys %s, bonus %s, push %s, check %s, history %s, viewer %s, pause %s, checkpoints %s, defaults %s, rampbug %s, pipes %s, buildpause %s, scenarios %s, drafts %s, signs %s, claims %s%s",
                surfOk ? "PASS" : "FAIL",
                bhopOk ? "PASS" : "FAIL", toolOk ? "PASS" : "FAIL", timerOk ? "PASS" : "FAIL", splineOk ? "PASS" : "FAIL", replayOk ? "PASS" : "FAIL",
                practiceOk ? "PASS" : "FAIL", boardOk && styleOk && rulesOk ? "PASS" : "FAIL", genOk ? "PASS" : "FAIL", blockOk ? "PASS" : "FAIL",
                panelOk ? "PASS" : "FAIL", zoneOk ? "PASS" : "FAIL", scaffoldOk ? "PASS" : "FAIL", costOk && costPoint != net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE ? "PASS" : "FAIL", apiOk ? "PASS" : "FAIL", keysOk ? "PASS" : "FAIL", bonusOk ? "PASS" : "FAIL", pushOk ? "PASS" : "FAIL", cheatOk ? "PASS" : "FAIL",
                historyOk ? "PASS" : "FAIL", viewerOk ? "PASS" : "FAIL", pauseOk ? "PASS" : "FAIL", checkpointsOk ? "PASS" : "FAIL",
                defaultsOk && defaultsBefore != null ? "PASS" : "FAIL", rbFixedOk && rbCssOk && rbGapOk ? "PASS" : "FAIL",
                pipesOk && defaultsBefore != null ? "PASS" : "FAIL", buildPauseOk ? "PASS" : "FAIL", ScenarioTest.ok() ? "PASS" : "FAIL", DraftTest.ok ? "PASS" : "FAIL",
                SignsTest.ok ? "PASS" : "FAIL", ClaimsTest.ok ? "PASS" : "FAIL", maps);
            SurfClient.setMode(SurfMode.VANILLA);
            // The load test leg (play.sh loadtest-26.3) runs after the result, on a dev server only.
            if (!LOADTEST || mc.getSingleplayerServer() != null) quit(mc);
        }
        loadTestLeg(mc, p);
    }

    /*
     * The bot load test (scripts/play.sh loadtest-26.3, docs/server.md): after the result, on the dev server, this
     * client builds the test ramp again where the surf leg did, then asks for LOAD_BOTS[0] bots for LOAD_SECONDS, then
     * LOAD_BOTS[1], then a start set to fail half way (it counts the bots left after), and quits. The bots replay the
     * surf leg's run; the server logs its reports, which play.sh checks.
     */
    static final boolean LOADTEST = Boolean.getBoolean("mcsurf.selftest.loadtest");
    private static final int[] LOAD_BOTS = {10, 20};
    private static final int LOAD_SECONDS = 30, LOAD_SETTLE_SECONDS = 8;
    private static final int LOAD_STEP_TICKS = (int) ((LOAD_SECONDS + LOAD_SETTLE_SECONDS) * TICKS_PER_SECOND);

    /*
     * Before the bots: the test ramp built again where the surf leg built it, so the run that leg saved starts in a
     * start zone that's there (later legs build theirs elsewhere; a bot's finish needs the server to see it leave).
     */
    private static net.minecraft.world.phys.Vec3 surfRampAt;
    private static final int LOAD_BACK = END + 1, LOAD_BACK_TICKS = 20, LOAD_RAMP = LOAD_BACK + LOAD_BACK_TICKS;
    private static final int LOAD_RAMP_TICKS = 40, LOAD_BOTS_FROM = LOAD_RAMP + LOAD_RAMP_TICKS;

    private static void loadTestLeg(Minecraft mc, LocalPlayer p) {
        if (!LOADTEST || ticks <= END || mc.getSingleplayerServer() != null) return;
        // Back where the surf leg built its ramp (the later legs leave the player high over theirs).
        if (ticks == LOAD_BACK && surfRampAt != null) {
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f", surfRampAt.x, surfRampAt.y, surfRampAt.z));
        }
        if (ticks == LOAD_RAMP) p.connection.sendCommand("surf selftest ramp");
        if (ticks < LOAD_BOTS_FROM) return;
        int k = (ticks - LOAD_BOTS_FROM) / LOAD_STEP_TICKS, at = (ticks - LOAD_BOTS_FROM) % LOAD_STEP_TICKS;
        if (k < LOAD_BOTS.length) {
            if (at == 0) {
                p.connection.sendCommand("surf loadtest start " + LOAD_BOTS[k] + " " + LOAD_SECONDS);
                log("loadtest: asked for %d bots for %d s, %d fps", LOAD_BOTS[k], LOAD_SECONDS, mc.getFps());
            }
            return;
        }
        // Then a start that fails half way (the server's bot LOAD_FAIL_AT fails just after joining, a test-only
        // property play.sh sets): every bot that joined must be gone again.
        int after = ticks - LOAD_BOTS_FROM - LOAD_BOTS.length * LOAD_STEP_TICKS;
        int f = after / LOAD_FAIL_STEP_TICKS, fat = after % LOAD_FAIL_STEP_TICKS;
        if (f >= LOAD_FAILS.length) {
            log("loadtest: done, %d fps", mc.getFps());
            quit(mc);
            return;
        }
        if (fat == 0) {
            p.connection.sendCommand("surf loadtest start " + LOAD_FAILS[f] + " " + LOAD_SECONDS);
            log("loadtest: asked for %d bots, the last one set to fail (%s)", LOAD_FAILS[f], LOAD_FAIL_HOW[f]);
        }
        if (fat == LOAD_FAIL_SETTLE_TICKS) {
            long left = p.connection.getOnlinePlayers().stream().filter(i -> i.getProfile().name().startsWith(BOT_PREFIX)).count();
            log("loadtest: after the failed start (%s), %d bots in the game", LOAD_FAIL_HOW[f], left);
        }
    }

    /*
     * The starts set to fail (play.sh sets the server's mcsurf.loadtest.fail to match): past the bot counts asked
     * before, so only these fail. 23: its last bot fails after its join returned; 24: inside the join, once the
     * server registered it.
     */
    private static final int[] LOAD_FAILS = {23, 24};
    private static final String[] LOAD_FAIL_HOW = {"after the join", "inside the join"};
    private static final int LOAD_FAIL_SETTLE_TICKS = 60, LOAD_FAIL_STEP_TICKS = LOAD_FAIL_SETTLE_TICKS + 20;
    private static final String BOT_PREFIX = "SurfBot";

    /** Removing a zone is an undo step: Z brings the leg's last removed zone back, Y removes it again. */
    private static void zoneUndoCheck() {
        if (ticks == ZONE_UNDO) build(net.martipops.surf.net.SurfNet.Build.UNDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
        if (ticks != ZONE_UNDONE && ticks != ZONE_REDONE || zoneRefs.isEmpty()) return;
        var last = zoneRefs.get(zoneRefs.size() - 1);
        boolean back = SurfClient.zones().stream().anyMatch(last::matches);
        boolean ok = ticks == ZONE_UNDONE ? back : !back;
        zoneOk &= ok;
        log("zones: %s the last removed zone is %s (%s)", ticks == ZONE_UNDONE ? "Z:" : "Y:", back ? "back" : "gone", ok ? "ok" : "WRONG");
        if (ticks == ZONE_UNDONE) build(net.martipops.surf.net.SurfNet.Build.REDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
    }

    /** Surf Scaffold used at the sky goes in the air at the build distance, and breaks at once. */
    private static void scaffoldCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == SCAFFOLD_AT) p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:" + net.martipops.surf.ScaffoldItem.NAME);
        if (ticks == SCAFFOLD_USE) {
            p.getInventory().setSelectedSlot(1);
            p.setXRot(ZONE_AIR_PITCH);
            var l = p.getLookAngle();
            scaffoldAt = net.martipops.surf.ScaffoldItem.airTarget(new V3(p.getX(), p.getEyeY(), p.getZ()), new V3(l.x, l.y, l.z), BuildView.distance());
            mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        if (ticks == SCAFFOLD_CHECK && scaffoldAt != null) {
            var state = mc.level.getBlockState(scaffoldAt);
            boolean placed = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().equals(net.martipops.surf.ScaffoldItem.NAME);
            boolean instant = placed && state.getDestroySpeed(mc.level, scaffoldAt) == 0;
            scaffoldOk = placed && instant;
            log("scaffold: used at the sky, it's at %s, %s above the player: %s, breaks at once %s (%s)", scaffoldAt.toShortString(),
                trimmed(scaffoldAt.getY() - p.getY()), placed ? "placed" : "NOT THERE (" + state + ")", instant ? "yes" : "NO", scaffoldOk ? "ok" : "WRONG");
            p.setXRot(0);
            p.connection.sendCommand(String.format(Locale.ROOT, "setblock %d %d %d air", scaffoldAt.getX(), scaffoldAt.getY(), scaffoldAt.getZ()));
        }
    }

    /**
     * In survival a point costs its item and gives it back, through undo and redo too: place (0 left), remove (1),
     * Z (point back, 0), Y (gone, 1), then with no item Z is refused (point stays gone).
     */
    /** Whether the point the cost check placed is in the client's view. */
    private static boolean costPointThere() {
        for (var pt : BuildView.points()) if (pt.id() == costPoint) return true;
        return false;
    }

    private static void costCheck(LocalPlayer p) {
        var item = net.martipops.surf.SurfMod.nodeItem(net.martipops.surf.core.gen.Node.Kind.LINE);
        if (ticks == COST_AT) {
            p.connection.sendCommand("effect give @s minecraft:resistance " + SURVIVAL_GUARD_SECONDS + " 4 true");
            p.connection.sendCommand("gamemode survival");
            // One line node in the whole inventory (countItem counts every slot), whatever an earlier leg or run left.
            p.connection.sendCommand("clear @s " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item));
            p.connection.sendCommand("item replace entity @s hotbar.1 with " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item));
            costBefore.clear();
            for (var pt : BuildView.points()) costBefore.add(pt.id());
        }
        if (ticks == COST_PLACE) {
            p.getInventory().setSelectedSlot(1);
            p.setXRot(ZONE_AIR_PITCH);
            mc().gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        // Each step waits (a hold) for the client to show what it asked for, so one late update on a loaded
        // multiplayer run can't put every later step one behind; the step's check is then as strict as ever.
        if (ticks == COST_PLACED - 1) {
            holdUntil("the survival point in view", () -> BuildView.points().stream().anyMatch(pt -> !costBefore.contains(pt.id()))
                && p.getInventory().countItem(item) == 0);
        }
        if (ticks == COST_REMOVED - 1) holdUntil("the point removed", () -> !costPointThere() && p.getInventory().countItem(item) == 1);
        if (ticks == COST_UNDONE - 1) holdUntil("the point back", () -> costPointThere() && p.getInventory().countItem(item) == 0);
        if (ticks == COST_REDONE - 1) holdUntil("the point gone again", () -> !costPointThere() && p.getInventory().countItem(item) == 1);
        boolean[] there = {false};
        if (ticks >= COST_PLACED) there[0] = costPointThere();
        int have = p.getInventory().countItem(item);
        if (ticks == COST_PLACED) {
            costPoint = BuildView.points().stream().map(BuildView.Point::id).filter(id -> !costBefore.contains(id)).findFirst()
                .orElse(net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
            costStep(costPoint != net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, have, 0, "placed in survival");
            build(net.martipops.surf.net.SurfNet.Build.REMOVE, costPoint);
        }
        if (ticks == COST_REMOVED) {
            costStep(!there[0], have, 1, "removed");
            build(net.martipops.surf.net.SurfNet.Build.UNDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
        }
        if (ticks == COST_UNDONE) {
            costStep(there[0], have, 0, "Z brought it back");
            build(net.martipops.surf.net.SurfNet.Build.REDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
        }
        if (ticks == COST_REDONE) {
            costStep(!there[0], have, 1, "Y took it away");
            p.connection.sendCommand("clear @s " + net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item));
        }
        if (ticks == COST_CLEARED) build(net.martipops.surf.net.SurfNet.Build.UNDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE);
        if (ticks == COST_REFUSED) costStep(!there[0], have, 0, "Z with no item was refused");
        // The ramp between two points costs smooth stone (the default block): none, refused; a stack, built; removed, refunded.
        var stone = net.minecraft.world.item.Items.SMOOTH_STONE;
        String stoneId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stone).toString();
        String lineId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item).toString();
        if (ticks == SURF_AT) {
            p.connection.sendCommand("item replace entity @s hotbar.1 with " + lineId + " 2");
            p.connection.sendCommand("clear @s " + stoneId);
            costBefore.clear();
            for (var pt : BuildView.points()) costBefore.add(pt.id());
        }
        // Turned a few ticks before the second point, so the server has the new look for both of its tries.
        if (ticks == SURF_FIRST + 1) p.setYRot(p.getYRot() + SURF_TURN);
        if (ticks == SURF_FIRST || ticks == SURF_SECOND || ticks == SURF_PAID_USE) mc().gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        java.util.List<Long> added = BuildView.points().stream().map(BuildView.Point::id).filter(id -> !costBefore.contains(id)).toList();
        int stoneHave = p.getInventory().countItem(stone);
        // The checks below read what the server sent back: wait for it (the second point and the stone paid; then the
        // stone refunded) rather than a fixed few ticks.
        if (ticks == SURF_PAID - 1) {
            holdUntil("the paid ramp in view", () -> BuildView.points().stream().filter(pt -> !costBefore.contains(pt.id())).count() == 2
                && p.getInventory().countItem(stone) < STONE_STACK);
        }
        if (ticks == SURF_REFUNDED - 1) holdUntil("the refund in view", () -> p.getInventory().countItem(stone) == STONE_STACK);
        if (ticks == SURF_REFUSED) {
            boolean ok = added.size() == 1 && have == 1;
            costOk &= ok;
            log("cost: a ramp with no smooth stone: %d new point(s) (1 wanted), %d line node item(s) (1 wanted) (%s)", added.size(), have, ok ? "ok" : "WRONG");
            p.connection.sendCommand("give @s " + stoneId + " " + STONE_STACK);
        }
        if (ticks == SURF_PAID) {
            surfStonePaid = STONE_STACK - stoneHave;
            boolean ok = added.size() == 2 && have == 0 && surfStonePaid > 0 && BuildView.links().length > 0;
            costOk &= ok;
            log("cost: with a stack the ramp is built: %d new points, %d line node item(s), %d smooth stone paid (%s)", added.size(), have,
                surfStonePaid, ok ? "ok" : "WRONG");
            if (added.size() == 2) build(net.martipops.surf.net.SurfNet.Build.REMOVE, Math.max(added.get(0), added.get(1)));
        }
        if (ticks == SURF_REFUNDED) {
            boolean ok = stoneHave == STONE_STACK && surfStonePaid > 0;
            costOk &= ok;
            log("cost: removing the point refunded the ramp: %d smooth stone (%d wanted) (%s)", stoneHave, STONE_STACK, ok ? "ok" : "WRONG");
            for (long id : added) build(net.martipops.surf.net.SurfNet.Build.REMOVE, id);
            // Removed in survival, the points give their line nodes back: cleared too (after the removes: the server
            // handles one connection's packets in order), or the next run on a dev server starts with them.
            p.connection.sendCommand("clear @s " + stoneId);
            p.connection.sendCommand("clear @s " + lineId);
            p.setXRot(0);
            p.connection.sendCommand("gamemode creative");
        }
    }

    /*
     * A hold: the whole schedule (every leg) waits before its next tick until the client has caught up with what a
     * step asked of the server, at most HOLD_MAX ticks; then the step's own check runs as it always did (and fails if
     * the thing never came). On a loaded multiplayer run a fixed few ticks weren't always enough.
     */
    private static final int HOLD_MAX = 20 * 5;
    private static java.util.function.BooleanSupplier holdReady;
    private static String holdWhat;
    private static int holdTicks;

    /** From the next tick on, the schedule waits until ready (or HOLD_MAX ticks). */
    private static void holdUntil(String what, java.util.function.BooleanSupplier ready) {
        holdReady = ready;
        holdWhat = what;
        holdTicks = 0;
    }

    /** Whether this tick is spent waiting on a hold (ticks then doesn't move on). */
    private static boolean held(Minecraft mc) {
        if (holdReady == null) return false;
        boolean ready = holdReady.getAsBoolean();
        if (ready || ++holdTicks >= HOLD_MAX) {
            if (holdTicks > 0) log("hold: %s after %d extra tick(s)%s", holdWhat, holdTicks, ready ? "" : " (gave up waiting)");
            holdReady = null;
            return false;
        }
        ticks--;
        return true;
    }

    private static void costStep(boolean pointOk, int have, int want, String what) {
        boolean ok = pointOk && have == want;
        costOk &= ok;
        log("cost: %s: point %s, %d line node item(s), wanted %d (%s)", what, pointOk ? "as wanted" : "WRONG", have, want, ok ? "ok" : "WRONG");
    }

    private static void build(int op, long id) {
        net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(op, id, 0));
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    private static void bonusCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == BONUS_AT) {
            mc.setScreen(null);
            SurfClient.setMode(SurfMode.SURF);
            p.getAbilities().flying = false;
            p.connection.sendCommand("surf selftest ground");
        }
        if (ticks == BONUS_ZONES) {
            apiFinish = null;
            net.martipops.surf.server.Runs.lastVerify = null;
            p.connection.sendCommand("surf selftest bonus");
        }
        if (ticks == BONUS_CHECK) {
            RunTimer t = ClientPhysics.timer;
            bonusOk = t.state() == RunTimer.State.FINISHED && ClientPhysics.timerTrack() == 1;
            log("bonus: timer %s on track %d, %s (%s)", t.state(), ClientPhysics.timerTrack(),
                RunTimer.format(t.ticks() / ClientConfig.effectivePhysics().tickRate()), bonusOk ? "ok" : "WRONG");
            shot(mc, "bonus");
        }
        // R after the bonus run: back to the bonus start (the start last stood in), not the main one.
        if (ticks == BONUS_RESET) {
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Reset(ClientPhysics.timerTrack()));
        }
        if (ticks == BONUS_SERVER) {
            var start = SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.START && z.track() == 1).findFirst().orElse(null);
            double off = start == null ? Double.NaN : Math.hypot(p.getX() - start.destX(), p.getZ() - start.destZ());
            boolean back = start != null && off < BONUS_RESET_REACH;
            bonusOk &= back;
            log("bonus: R put you %s (%s)", start == null ? "somewhere: NO bonus start" : String.format(Locale.ROOT, "%.1f blocks from the bonus start", off),
                back ? "ok" : "WRONG");
        }
        if (ticks == BONUS_SERVER) {
            if (mc.getSingleplayerServer() == null) {
                log("bonus: server board not checked (multiplayer: the client can't see the server's listeners)");
            } else {
                var f = apiFinish;
                boolean heard = f != null && f.track() == 1 && f.rank() > 0;
                bonusOk &= heard;
                log("bonus: server %s (%s)", f == null ? "heard NO finish" : String.format(Locale.ROOT, "took a track %d finish, rank %d, %.3f s",
                    f.track(), f.rank(), f.seconds()), heard ? "ok" : "WRONG");
                // The bonus time went on the board only after its recording reproduced under the server's physics.
                var v = net.martipops.surf.server.Runs.lastVerify;
                boolean verified = v != null && v.ok() && v.misses() == 0;
                bonusOk &= verified;
                log("bonus: recording re-simulated %s (%s)", v == null ? "NEVER" : String.format(Locale.ROOT, "%d steps, %d off, worst %.3f u",
                    v.steps(), v.misses(), v.worst()), verified ? "ok" : "WRONG");
            }
            p.connection.sendCommand("surf selftest bonus clear");
        }
        if (ticks == PUSH_AT) {
            SurfClient.setMode(SurfMode.SURF);
            p.connection.sendCommand("surf selftest ground");
        }
        if (ticks == PUSH_GO) {
            pushStartX = p.getX();
            pushTopSpeed = 0;
            p.connection.sendCommand("surf selftest push");
        }
        if (ticks > PUSH_GO && ticks <= PUSH_CHECK) pushTopSpeed = Math.max(pushTopSpeed, ClientPhysics.speed());
        if (ticks == PUSH_CHECK) {
            double moved = p.getX() - pushStartX;
            double want = net.martipops.surf.server.SurfCommands.SELFTEST_PUSH_SPEED * PUSH_SPEED_SHARE;
            pushOk = moved > net.martipops.surf.server.SurfCommands.SELFTEST_PUSH_LENGTH && pushTopSpeed >= want;
            log("push: carried %.1f blocks +X (at least %.0f), left at %.0f u/s (at least %.0f) (%s)", moved,
                net.martipops.surf.server.SurfCommands.SELFTEST_PUSH_LENGTH, pushTopSpeed, want, pushOk ? "ok" : "WRONG");
            p.connection.sendCommand("surf selftest push clear");
        }
        if (ticks == CHEAT_AT) {
            apiFinish = null;
            net.martipops.surf.server.ServerSurf.lastRefusal = null;
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Finish(CHEAT_TICKS, CHEAT_RATE, net.martipops.surf.core.Style.NORMAL.id,
                SurfClient.physicsTag(), new long[0], net.martipops.surf.core.Zone.MAIN));
        }
        if (ticks == CHEAT_CHECK) {
            if (mc.getSingleplayerServer() == null) {
                cheatOk = true;
                log("check: not checked (multiplayer: the client can't see the server's verdict)");
            } else {
                String why = net.martipops.surf.server.ServerSurf.lastRefusal;
                cheatOk = apiFinish == null && why != null;
                log("check: a forged finish was %s (%s)", why != null ? "refused: " + why : apiFinish != null ? "COUNTED" : "not judged",
                    cheatOk ? "ok" : "WRONG");
                // The timer leg's main-course run: its recording must have re-simulated on the server step for step.
                var v = net.martipops.surf.server.Runs.lastVerify;
                boolean reproduced = v != null && v.ok() && v.misses() == 0;
                cheatOk &= reproduced;
                log("check: the timer run's recording %s (%s)", v == null ? "was NOT verified"
                    : String.format(Locale.ROOT, "re-simulated on the server: %d steps, %d off, worst %.3f u", v.steps(), v.misses(), v.worst()),
                    reproduced ? "ok" : "WRONG");
            }
        }
    }

    /**
     * Run history: the timer leg's push is saved on this computer as a finished format 3 file in world units, its
     * steps the timer's, its track the main one, with velocity and the ramp's contact plane recorded; the server's PB
     * file stays format 1.
     */
    private static void historyCheck(Minecraft mc, LocalPlayer p) {
        if (ticks != HIST_CHECK) return;
        ClientHistory.flush();
        var h = ClientHistory.history();
        net.martipops.surf.core.replay.History.Entry newest = null;
        try {
            for (String c : h.courses()) {
                for (var e : h.list(c)) {
                    if (e.result().equals(net.martipops.surf.core.replay.AttemptRecorder.FINISHED)
                        && (newest == null || e.stamp().compareTo(newest.stamp()) > 0)) newest = e;
                }
            }
            if (newest == null) {
                log("history: NO finished run saved (%d file(s) saved this session) (FAILED)", ClientHistory.savedCount());
                return;
            }
            var r = net.martipops.surf.core.replay.RunReplay.decode(java.nio.file.Files.readAllBytes(newest.file()));
            historyFile = newest.file();
            boolean world = r.info() != null && r.info().space() == net.martipops.surf.core.replay.RunReplay.SPACE_WORLD
                && r.extras().size() == r.frames().size();
            boolean steps = r.header().ticks() == boardTicks;
            int touching = 0;
            double top = 0;
            for (var x : r.extras()) {
                if (x.contactCount() > 0) touching++;
                top = Math.max(top, x.horizontalSpeed(false));
            }
            boolean physics = touching > 0 && top > 0;
            String pb = "not readable here (multiplayer)";
            boolean pbOne = true;
            var server = mc.getSingleplayerServer();
            var course = server == null ? null : net.martipops.surf.server.Runs.course(p.level().dimension());
            var best = course == null ? null : net.martipops.surf.server.Runs.best(server, course.key(), p.getUUID());
            if (best != null) {
                pbOne = best.info() == null;
                pb = pbOne ? "format 1" : "FORMAT 2";
            }
            // Format 3: it names its track (the timer leg's push is on the main one) and nothing was clipped.
            boolean track = r.info() != null && r.info().placed() && r.info().track() == net.martipops.surf.core.Zone.MAIN
                && r.info().clipped() == 0;
            historyOk = world && steps && physics && pbOne && track;
            log("history: %s in %s, %d frames, %d steps (timer %d), %d touching a plane, top %.0f u/s, track %s, %d file(s) saved; server PB %s (%s)",
                newest.file().getFileName(), newest.file().getParent().getFileName(), r.frames().size(), r.header().ticks(), boardTicks,
                touching, top, r.info() == null ? "NONE" : r.info().placed() ? String.valueOf(r.info().track()) : "UNKNOWN",
                ClientHistory.savedCount(), pb, historyOk ? "ok" : "FAILED");
        } catch (java.io.IOException | RuntimeException e) {
            log("history: could not read it: %s (FAILED)", e);
        }
    }

    /**
     * The replay viewer on the history file: opens at the run's start, plays on, steps a tick either way, puts the
     * game's camera where it says (ReplayCameraMixin), and on a copy with one flagged step jumps straight to it.
     */
    private static void viewerCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == VIEW_OPEN) {
            // A timed run in progress (started here by hand: out of the start zone, timer stepped) must stop counting
            // when the viewer holds the player still.
            boolean wasPractice = Practice.active();
            if (!wasPractice && ClientPhysics.timer.state() != RunTimer.State.RUNNING) {
                ClientPhysics.timer.step(true, false, java.util.List.of());
                ClientPhysics.timer.step(false, false, java.util.List.of());
            }
            boolean running = ClientPhysics.timer.state() == RunTimer.State.RUNNING;
            String why = historyFile == null ? "no history file" : ReplayView.open(historyFile);
            if (why == null) mc.setScreen(new ReplayScreen());
            viewStart = ReplayView.active() ? ReplayView.tick() : -1;
            boolean stopped = wasPractice || running && Practice.active();
            viewerOk = why == null && viewStart == ReplayView.run().header().startFrame() && stopped;
            log("viewer: %s, at frame %d; the run in progress %s (%s)", why == null ? "opened " + historyFile.getFileName() : "NOT opened: " + why,
                viewStart, wasPractice ? "was practice already" : stopped ? "stopped counting (practice)" : "STILL COUNTS", viewerOk ? "ok" : "FAILED");
        }
        if (!ReplayView.active() && ticks > VIEW_OPEN && ticks < VIEW_CLOSE) return;
        if (ticks == VIEW_PLAY) ReplayView.togglePlay();
        if (ticks == VIEW_PLAYED) {
            int played = ReplayView.tick();
            ReplayView.togglePlay();
            net.minecraft.world.phys.Vec3 cam = mc.gameRenderer.getMainCamera().position(), want = ReplayView.cameraPos();
            boolean placed = cam.distanceTo(want) < 1e-6 && mc.gameRenderer.getMainCamera().isDetached();
            int t = ReplayView.tick();
            ReplayView.step(1);
            boolean fwd = ReplayView.tick() == t + 1;
            ReplayView.step(-1);
            boolean back = ReplayView.tick() == t;
            boolean ok = played > viewStart && placed && fwd && back && !ReplayView.playing();
            viewerOk &= ok;
            log("viewer: played to frame %d from %d, camera %s, step +1 %s, step -1 %s (%s)", played, viewStart,
                placed ? "placed" : String.format(Locale.ROOT, "NOT placed (%s, wanted %s)", cam, want), fwd ? "ok" : "WRONG", back ? "ok" : "WRONG",
                ok ? "ok" : "FAILED");
            shot(mc, "viewer");
        }
        if (ticks == VIEW_FLAG) {
            try {
                var r = net.martipops.surf.core.replay.RunReplay.decode(java.nio.file.Files.readAllBytes(historyFile));
                int at = Math.min(r.frames().size() - 1, r.header().startFrame() + VIEW_FLAG_AT);
                var xs = new java.util.ArrayList<>(r.extras());
                var x = xs.get(at);
                xs.set(at, new net.martipops.surf.core.replay.RunReplay.Extra(x.vx(), x.vy(), x.vz(), x.state(),
                    x.marks() | net.martipops.surf.core.Marks.RAMPBUG_FIX, x.contacts()));
                var flagged = new net.martipops.surf.core.replay.RunReplay(r.header(), r.frames(), r.splits(),
                    new net.martipops.surf.core.replay.RunReplay.Info(r.info().space(), r.info().blocksPerUnit(), "selftest", "selftest-flagged"), xs);
                var f = ClientHistory.history().save("selftest-flagged", flagged, ClientConfig.historyKeep);
                String why = ReplayView.open(f);
                ReplayView.seek(0);
                boolean jumped = why == null && ReplayView.jumpFlag(1) && ReplayView.tick() == at;
                boolean noneBefore = !ReplayView.jumpFlag(-1);
                boolean ok = jumped && noneBefore && ReplayView.flagHere() == 1;
                viewerOk &= ok;
                log("viewer: flag at frame %d, next flag went to %d, none before it %s (%s)", at, ReplayView.tick(), noneBefore ? "ok" : "WRONG",
                    ok ? "ok" : "FAILED");
            } catch (java.io.IOException | RuntimeException e) {
                viewerOk = false;
                log("viewer: flagged copy failed: %s (FAILED)", e);
            }
        }
        if (ticks == VIEW_COMPARE) compareCheck();
        if (ticks == VIEW_GHOST) ghostCheck();
        if (ticks == VIEW_COMPARE_SHOT) shot(mc, "compare");
        if (ticks == VIEW_CLOSE) {
            mc.setScreen(null);
            boolean closed = !ReplayView.active();
            viewerOk &= closed;
            log("viewer: closed %s (%s)", closed ? "" : "but STILL ACTIVE", viewerOk ? "ok" : "FAILED");
        }
    }

    /**
     * Compare: a copy of the history run that stands still COMPARE_LOST frames just after its start, held against the
     * run itself, is exactly that many frames behind further on, at the same place; dropping the compare keeps the
     * run open. Both are saved under their own course (selftest-compare) so the real course's list isn't touched.
     */
    private static void compareCheck() {
        try {
            var r = net.martipops.surf.core.replay.RunReplay.decode(java.nio.file.Files.readAllBytes(historyFile));
            int start = r.header().startFrame();
            var info = new net.martipops.surf.core.replay.RunReplay.Info(r.info().space(), r.info().blocksPerUnit(), "selftest",
                "selftest-compare");
            var fs = new java.util.ArrayList<>(r.frames());
            var xs = new java.util.ArrayList<>(r.extras());
            for (int k = 0; k < COMPARE_LOST; k++) {
                fs.add(start, r.frames().get(start));
                xs.add(start, r.extras().get(start));
            }
            var slow = new net.martipops.surf.core.replay.RunReplay(r.header(), fs, r.splits(), info, xs);
            var base = new net.martipops.surf.core.replay.RunReplay(r.header(), r.frames(), r.splits(), info, r.extras());
            var fSlow = ClientHistory.history().save("selftest-compare", slow, ClientConfig.historyKeep);
            var fBase = ClientHistory.history().save("selftest-compare", base, ClientConfig.historyKeep);
            String why = ReplayView.open(fSlow);
            if (why == null) why = ReplayView.compare(fBase);
            int at = Math.min(fs.size() - 1, start + COMPARE_LOST + COMPARE_AT);
            boolean ok = why == null && ReplayView.comparing();
            double gap = Double.NaN;
            int there = -1;
            if (ok) {
                ReplayView.seek(at);
                gap = ReplayView.gap();
                there = ReplayView.otherTick(at);
                ok = Math.abs(gap - COMPARE_LOST / r.header().tickRate()) < 1e-6 && there == at - COMPARE_LOST;
                ReplayView.uncompare();
                boolean kept = ReplayView.active() && !ReplayView.comparing();
                ok &= kept;
                ReplayView.compare(fBase);
            }
            viewerOk &= ok;
            log("viewer: compare %s, at frame %d %.4f s behind (wanted %.4f), the other run's frame %d (wanted %d) (%s)",
                why == null ? "opened" : "NOT opened: " + why, at, gap, COMPARE_LOST / r.header().tickRate(), there, at - COMPARE_LOST,
                ok ? "ok" : "FAILED");
        } catch (java.io.IOException | RuntimeException e) {
            viewerOk = false;
            log("viewer: compare failed: %s (FAILED)", e);
        }
    }

    /**
     * The history ghost (History's Race) on the finished history run: it waits at its start out of a run, and on a run
     * (a timer of its own here, stepped by hand) the HUD's gap is by place: positions held COMPARE_LOST steps behind
     * the ghost's own path are exactly that far behind. A run that isn't finished can't be raced.
     */
    private static void ghostCheck() {
        try {
            String why = HistoryGhost.set(historyFile);
            var r = ClientHistory.read(historyFile);
            int start = r.header().startFrame();
            double rate = r.header().tickRate();
            boolean ok = why == null && HistoryGhost.active() && Double.isNaN(HistoryGhost.gap()) && HistoryGhost.hudLine() != null;
            RunTimer t = new RunTimer();
            t.step(true, false, java.util.List.of());
            int steps = COMPARE_LOST + COMPARE_AT;
            for (int k = 1; k <= steps && ok; k++) {
                t.step(false, false, java.util.List.of());
                // At timer step k the ghost was at frame start + k - 1; the player is COMPARE_LOST steps behind it.
                var f = r.frames().get(Math.max(start, start + k - 1 - COMPARE_LOST));
                double s = r.info().blocksPerUnit();
                HistoryGhost.step(f.x() * s, f.y() * s, f.z() * s, t, rate);
            }
            double gap = HistoryGhost.gap(), want = COMPARE_LOST / rate;
            ok &= Math.abs(gap - want) < 1e-6;
            HistoryGhost.clear();
            String notFinished = null;
            for (var e : ClientHistory.history().list(ClientHistory.course())) {
                if (!e.result().equals(net.martipops.surf.core.replay.AttemptRecorder.FINISHED)) {
                    notFinished = HistoryGhost.set(e.file());
                    break;
                }
            }
            boolean refused = notFinished != null && !HistoryGhost.active();
            ok &= refused;
            HistoryGhost.clear();
            viewerOk &= ok;
            log("viewer: ghost %s, %.4f s behind after %d steps (wanted %.4f); an unfinished run %s (%s)",
                why == null ? "set" : "NOT set: " + why, gap, steps, want, refused ? "refused: " + notFinished : "NOT REFUSED", ok ? "ok" : "FAILED");
        } catch (java.io.IOException | RuntimeException e) {
            viewerOk = false;
            HistoryGhost.clear();
            log("viewer: ghost failed: %s (FAILED)", e);
        }
    }

    private static boolean same(net.martipops.surf.core.MoveState a, net.martipops.surf.core.MoveState b) {
        return a != null && b != null && a.pos.x == b.pos.x && a.pos.y == b.pos.y && a.pos.z == b.pos.z
            && a.vel.x == b.vel.x && a.vel.y == b.vel.y && a.vel.z == b.vel.z;
    }

    /**
     * The practice pause, falling through the air: frozen exactly (position, velocity, the player held still) with the
     * timer off; build mode lets Minecraft move the player; resume puts back exactly the frozen state and the fall
     * carries on. Then [ and ] land exactly on the checkpoints saved paused and after.
     */
    private static void pauseCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == PAUSE_UP) {
            mc.setScreen(null);
            SurfClient.setMode(SurfMode.SURF);
            p.getAbilities().flying = false;
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s ~ ~%.1f ~", PAUSE_HEIGHT));
        }
        if (ticks == PAUSE_GO) {
            String msg = Practice.togglePause();
            pauseFrozen = ClientPhysics.pausedState() == null ? null : ClientPhysics.pausedState().copy();
            // Held at the frozen physics position (not the frame's in-between one the player was drawn at).
            pauseAt = pauseFrozen == null ? p.position() : new net.minecraft.world.phys.Vec3(pauseFrozen.pos.x, pauseFrozen.pos.y, pauseFrozen.pos.z)
                .scale(ClientConfig.blocksPerUnit());
            log("pause: %s, frozen at %s falling %.0f u/s", msg, pos(p), pauseFrozen == null ? Double.NaN : pauseFrozen.vel.y);
            log("pause: %s", Practice.save());
            cpA = ClientPhysics.snapshot();
        }
        if (ticks == PAUSE_HELD) {
            boolean frozen = same(ClientPhysics.snapshot(), pauseFrozen) && pauseFrozen.vel.y < 0;
            boolean still = p.position().distanceTo(pauseAt) < 1e-9;
            boolean off = Practice.active() && ClientPhysics.timer.state() == RunTimer.State.IDLE;
            pauseOk = ClientPhysics.paused() && frozen && still && off;
            log("pause: after %d ticks the state is %s, the player %s, timer %s (%s)", PAUSE_HELD - PAUSE_GO, frozen ? "unchanged" : "CHANGED",
                still ? "held" : "MOVED to " + pos(p), off ? "off (practice)" : "ON", pauseOk ? "ok" : "FAILED");
            shot(mc, "paused");
        }
        if (ticks == BUILD_ON) log("pause: %s", ClientPhysics.toggleBuild());
        if (ticks == BUILD_MOVE) p.setPos(p.getX() + BUILD_SHIFT, p.getY(), p.getZ());
        if (ticks == BUILD_CHECK) {
            boolean moved = p.getX() - pauseAt.x > BUILD_SHIFT * 0.9;
            boolean ok = ClientPhysics.building() && moved && p.getAbilities().flying;
            pauseOk &= ok;
            log("pause: build mode %s, flying %s, moved %.2f blocks (%s)", ClientPhysics.building() ? "on" : "OFF", p.getAbilities().flying,
                p.getX() - pauseAt.x, ok ? "ok" : "FAILED");
        }
        if (ticks == RESUME) {
            String msg = Practice.togglePause();
            boolean restored = same(ClientPhysics.snapshot(), pauseFrozen) && p.position().distanceTo(pauseAt) < 1e-9;
            boolean ok = restored && !ClientPhysics.paused() && !ClientPhysics.building() && !p.getAbilities().flying;
            pauseOk &= ok;
            log("pause: %s; position and velocity %s (%s)", msg, restored ? "restored" : "DIFFER", ok ? "ok" : "FAILED");
        }
        if (ticks == CP_B) {
            var now = ClientPhysics.snapshot();
            boolean fell = now != null && pauseFrozen != null && now.pos.y < pauseFrozen.pos.y;
            pauseOk &= fell;
            log("pause: carried on falling after resume: %s (%s)", fell ? "yes" : "NO", fell ? "ok" : "FAILED");
            log("checkpoints: %s", Practice.save());
            cpB = ClientPhysics.snapshot();
        }
        if (ticks == CP_CYCLE) {
            String msg = Practice.cycle(-1);
            checkpointsOk = same(ClientPhysics.snapshot(), cpA);
            log("checkpoints: [ : %s, state %s (%s)", msg, checkpointsOk ? "the paused checkpoint's" : "DIFFERS", checkpointsOk ? "ok" : "FAILED");
        }
        if (ticks == CP_CYCLE2) {
            String msg = Practice.cycle(1);
            boolean ok = same(ClientPhysics.snapshot(), cpB);
            checkpointsOk &= ok;
            log("checkpoints: ] : %s, state %s (%s)", msg, ok ? "the second checkpoint's" : "DIFFERS", ok ? "ok" : "FAILED");
        }
        if (ticks == PRACTICE_OFF) {
            // R in practice: the latch holds until the server says its reset is done (RunControl.RESET_DONE).
            resetFrom = p.position();
            SurfClient.resetRun();
            boolean held = Practice.active() && Practice.resetPending();
            checkpointsOk &= held;
            log("checkpoints: R pressed, practice %s until the reset is done (%s)", held ? "still on" : "ENDED AT ONCE", held ? "ok" : "FAILED");
        }
        if (ticks == RESET_AWAY) {
            // The reset moved the player (here to the surf spawn: R was for the bonus track, whose zones are gone) and
            // the server said so: practice is over, wherever it put them.
            boolean moved = resetFrom != null && p.position().distanceTo(resetFrom) > 1;
            boolean ok = moved && !Practice.active();
            checkpointsOk &= ok;
            log("checkpoints: reset moved the player to %s, practice %s (%s)", pos(p), Practice.active() ? "STILL ON" : "over", ok ? "ok" : "FAILED");
            // A stale done: R (A) in practice, a checkpoint restored, R again (B), then A's done arrives while B is
            // still out. It must be dropped (B's own done, a little later, ends practice).
            Practice.tele(0);
            SurfClient.resetRun();
            int a = Practice.awaitedReset();
            Practice.tele(0);
            SurfClient.resetRun();
            int b = Practice.awaitedReset();
            SurfClient.onRunControl(new net.martipops.surf.net.SurfNet.RunControl(net.martipops.surf.net.SurfNet.RunControl.RESET_DONE, a));
            boolean dropped = a != b && !ClientPhysics.resetAckPending() && Practice.active() && Practice.resetPending() && Practice.awaitedReset() == b;
            checkpointsOk &= dropped;
            log("checkpoints: R #%d's done, arriving after a restore and R #%d, %s (%s)", a, b, dropped ? "was dropped" : "WAS TAKEN",
                dropped ? "ok" : "FAILED");
        }
        if (ticks == RESET_STALE) {
            boolean ended = !Practice.active() && Practice.awaitedReset() == Practice.NO_RESET;
            checkpointsOk &= ended;
            log("checkpoints: the second R's own done ended practice: %s (%s)", ended ? "yes" : "NO", ended ? "ok" : "FAILED");
            // Practice again, then a server teleport into the start that isn't R's reset: it mustn't end practice.
            Practice.tele(0);
            tpStart = SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.START).findFirst().orElse(null);
            if (tpStart != null) {
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f", tpStart.destX(), tpStart.destY(), tpStart.destZ()));
            }
        }
        if (ticks == RESET_TP) {
            // The /tp found a start and landed there (horizontally: the player may settle a little), and practice is on.
            double off = tpStart == null ? Double.NaN : Math.hypot(p.getX() - tpStart.destX(), p.getZ() - tpStart.destZ());
            boolean ok = off < TP_LANDED && Practice.active();
            checkpointsOk &= ok;
            log("checkpoints: a /tp into the start (not R) landed %s from it, practice %s (%s)",
                tpStart == null ? "nowhere: NO START" : String.format(Locale.ROOT, "%.2f blocks", off), Practice.active() ? "on" : "OFF", ok ? "ok" : "FAILED");
            // Now R where the player already is (the start's destination): the reset hardly moves them, so it isn't
            // seen as a teleport; the server's word ends practice all the same.
            resetsBefore = ClientPhysics.resetsTaken();
            SurfClient.resetRun();
        }
        if (ticks == RESET_LANDED) {
            // The server's reset was taken, it moved the player less than a teleport is seen at, and practice is over,
            // so the timer counts again (in the start, or off down the ramp).
            RunTimer.State st = ClientPhysics.timer.state();
            double moved = ClientPhysics.lastResetMove();
            boolean taken = ClientPhysics.resetsTaken() > resetsBefore && moved < 1;
            boolean ended = taken && !Practice.active() && (st == RunTimer.State.IN_START || st == RunTimer.State.RUNNING);
            checkpointsOk &= ended;
            log("checkpoints: R at the start was %s, moving the player %.2f blocks; practice %s, timer %s (%s)",
                ClientPhysics.resetsTaken() > resetsBefore ? "taken" : "NOT TAKEN", moved, Practice.active() ? "STILL ON" : "over", st,
                ended ? "ok" : "FAILED");
            Practice.endPractice();
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
        }
    }

    /**
     * The build pause leg's waits on the server (a busy one answers late): before each walk out of the start, the
     * player standing in it with a run to time (an R landed, practice over); before each hold, the run going; after
     * a /gamemode creative, the run held. On fixed ticks, a late R left practice on, and the hold froze no run (MP,
     * load average 11: "refused creative ... NOT HELD", passed on a rerun). A wait that never ends still fails its
     * check.
     */
    private static void buildPauseWaits() {
        java.util.function.BooleanSupplier inStart = () -> ClientPhysics.timer.state() == RunTimer.State.IN_START && !Practice.active()
            && !Practice.resetPending();
        java.util.function.BooleanSupplier running = () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING;
        for (int go : new int[] {BP_GO, BP_GO2, BP_GO3}) if (ticks == go - 1) holdUntil("in the start, a run to time", inStart);
        for (int freeze : new int[] {BP_HOLD, BP_CREATIVE, BP_ASK}) if (ticks == freeze - 1) holdUntil("the run going", running);
        if (ticks == BP_HELD - 1) holdUntil("the run held by /gamemode creative", ClientPhysics::runHeld);
    }

    /** The build pause leg (see BP_AT): hold a run, fly off, go on from exactly where it froze, finish unranked. */
    private static void buildPauseCheck(Minecraft mc, LocalPlayer p) {
        buildPauseWaits();
        if (ticks == BP_AT) {
            mc.setScreen(null);
            SurfClient.setMode(SurfMode.SURF);
            p.getAbilities().flying = false;
            p.connection.sendCommand("surf selftest ground");
        }
        if (ticks == BP_ZONES) {
            apiFinish = null;
            net.martipops.surf.server.ServerSurf.lastRefusal = null;
            ClientPhysics.lastBuiltFinish = -1;
            p.connection.sendCommand("surf selftest bonus");
        }
        if (ticks == BP_HOLD) {
            RunTimer.State before = ClientPhysics.timer.state();
            String msg = SurfClient.buildMode(mc);
            bpFrozen = ClientPhysics.pausedState() == null ? null : ClientPhysics.pausedState().copy();
            bpTicks = ClientPhysics.timer.ticks();
            bpAt = bpFrozen == null ? p.position() : new net.minecraft.world.phys.Vec3(bpFrozen.pos.x, bpFrozen.pos.y, bpFrozen.pos.z)
                .scale(ClientConfig.blocksPerUnit());
            buildPauseOk = before == RunTimer.State.RUNNING && ClientPhysics.runHeld() && ClientPhysics.building() && bpTicks > 0;
            boolean still = p.getDeltaMovement().lengthSqr() == 0 && p.position().distanceTo(bpAt) < 1e-9;
            buildPauseOk &= still;
            log("buildpause: %s; timer was %s at %d steps, run %s, %s (%s)", msg, before, bpTicks, ClientPhysics.runHeld() ? "held" : "NOT HELD",
                still ? "stopped at the frozen spot" : "NOT STOPPED at " + pos(p), buildPauseOk ? "ok" : "WRONG");
        }
        if (ticks == BP_MOVE) p.setPos(p.getX(), p.getY() + BUILD_SHIFT, p.getZ());
        if (ticks == BP_CHECK) {
            boolean frozen = ClientPhysics.timer.ticks() == bpTicks && ClientPhysics.timer.state() == RunTimer.State.RUNNING;
            boolean flew = p.getY() - bpAt.y > BUILD_SHIFT * 0.9 && p.getAbilities().flying && ClientPhysics.building();
            boolean ok = frozen && flew && same(ClientPhysics.pausedState(), bpFrozen);
            buildPauseOk &= ok;
            log("buildpause: after %d ticks the timer is %s (%d steps), flying %s, %.2f blocks up (%s)", BP_CHECK - BP_HOLD,
                frozen ? "frozen" : "MOVED", ClientPhysics.timer.ticks(), p.getAbilities().flying, p.getY() - bpAt.y, ok ? "ok" : "WRONG");
        }
        if (ticks == BP_RESUME) {
            String msg = SurfClient.pickMode(SurfMode.SURF);
            boolean restored = same(ClientPhysics.snapshot(), bpFrozen) && p.position().distanceTo(bpAt) < 1e-9
                && ClientPhysics.timer.ticks() == bpTicks && ClientPhysics.timer.state() == RunTimer.State.RUNNING;
            boolean ok = restored && !ClientPhysics.paused() && !ClientPhysics.building() && !p.getAbilities().flying && ClientPhysics.builtDuringRun();
            buildPauseOk &= ok;
            log("buildpause: %s; position, velocity and timer %s (%s)", msg, restored ? "restored" : "DIFFER", ok ? "ok" : "WRONG");
        }
        if (ticks == BP_FINISH) {
            RunTimer t = ClientPhysics.timer;
            boolean finished = t.state() == RunTimer.State.FINISHED && ClientPhysics.lastBuiltFinish == t.ticks() && t.ticks() > bpTicks;
            // Singleplayer: the server must have heard no finish at all (none counted, none refused).
            boolean sp = mc.getSingleplayerServer() != null;
            boolean unsent = !sp || apiFinish == null && net.martipops.surf.server.ServerSurf.lastRefusal == null;
            boolean ok = finished && unsent;
            buildPauseOk &= ok;
            log("buildpause: timer %s at %d steps, kept off the boards %s, server %s (%s)", t.state(), t.ticks(),
                ClientPhysics.lastBuiltFinish == t.ticks() ? "yes" : "NO", !sp ? "not checked (multiplayer)" : unsent ? "heard nothing" : "HEARD A FINISH",
                ok ? "ok" : "WRONG");
        }
        // Again in survival, back from the bonus start: /gamemode creative mid-run holds the run as the key does, and
        // R drops it (the run over, the game mode as it was).
        if (ticks == BP_AGAIN) {
            // Survival in the flat test world has slimes: nothing may hurt the player while the leg holds them still.
            p.connection.sendCommand(String.format(Locale.ROOT, "effect give @s minecraft:resistance %d %d true", BP_SAFE_SECONDS, FULL_RESISTANCE));
            p.connection.sendCommand("gamemode survival");
            SurfClient.resetRun();
        }
        if (ticks == BP_CREATIVE) p.connection.sendCommand("gamemode creative");
        if (ticks == BP_HELD) {
            boolean ok = ClientPhysics.runHeld() && ClientPhysics.building() && p.getAbilities().flying;
            buildPauseOk &= ok;
            log("buildpause: /gamemode creative mid-run: run %s, building %s, flying %s (%s)", ClientPhysics.runHeld() ? "held" : "NOT HELD",
                ClientPhysics.building(), p.getAbilities().flying, ok ? "ok" : "WRONG");
            SurfClient.resetRun();
        }
        if (ticks == BP_DROPPED) {
            var gm = mc.gameMode == null ? null : mc.gameMode.getPlayerMode();
            boolean ok = !ClientPhysics.paused() && !ClientPhysics.runHeld() && !ClientPhysics.building()
                && ClientPhysics.timer.state() != RunTimer.State.FINISHED && gm == net.minecraft.world.level.GameType.SURVIVAL;
            buildPauseOk &= ok;
            log("buildpause: R dropped the held run: paused %s, timer %s, game mode %s (%s)", ClientPhysics.paused(), ClientPhysics.timer.state(), gm,
                ok ? "ok" : "WRONG");
        }
        refusedCreativeCheck(mc, p);
        lateAndDroppedCheck(mc, p);
        if (ticks == BP_TIDY) {
            ClientPhysics.refuseGameModeForTest = false;
            p.connection.sendCommand("effect clear @s minecraft:resistance");
            p.connection.sendCommand("surf selftest bonus clear");
            p.connection.sendCommand("gamemode creative");
            SurfClient.setMode(SurfMode.VANILLA);
        }
        if (ticks == BP_TIDY + 2) p.getAbilities().flying = true;
        if (ticks == BP_SETTLED) {
            // Back in the overworld for whatever runs after the result (the load test); where on the course doesn't
            // matter, as this leg is the last.
            boolean home = p.level().dimension() == net.minecraft.world.level.Level.OVERWORLD;
            buildPauseOk &= home;
            log("buildpause: back in %s at %s, %.1f blocks from where it left (%s)", p.level().dimension().identifier(), pos(p),
                p.position().distanceTo(bpHome), home ? "ok" : "WRONG");
        }
    }

    /** Whether the held run is exactly as it froze: the state, the player at its spot, the timer. */
    private static boolean heldAsFrozen(LocalPlayer p) {
        return same(ClientPhysics.pausedState(), bpFrozen) && p.position().distanceTo(bpAt) < BP_HELD_DRIFT
            && ClientPhysics.timer.ticks() == bpTicks && ClientPhysics.runHeld();
    }

    /** Freezes the run as the Creative/Build key does, keeping what it froze for the checks. */
    private static String holdRun(Minecraft mc, LocalPlayer p) {
        String msg = SurfClient.buildMode(mc);
        bpFrozen = ClientPhysics.pausedState() == null ? null : ClientPhysics.pausedState().copy();
        bpTicks = ClientPhysics.timer.ticks();
        bpAt = bpFrozen == null ? p.position() : new net.minecraft.world.phys.Vec3(bpFrozen.pos.x, bpFrozen.pos.y, bpFrozen.pos.z)
            .scale(ClientConfig.blocksPerUnit());
        return msg;
    }

    /** The server refuses creative (in survival): the run is held where it froze, never falls, and goes on exactly. */
    private static void refusedCreativeCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == BP_REFUSE) {
            ClientPhysics.refuseGameModeForTest = true;
            SurfClient.resetRun();
        }
        if (ticks == BP_ASK) log("buildpause: refused creative: %s", holdRun(mc, p));
        if (ticks == BP_WAITING || ticks == BP_GAVE_UP) {
            boolean ok = heldAsFrozen(p) && !ClientPhysics.building() && !p.getAbilities().flying;
            buildPauseOk &= ok;
            log("buildpause: refused creative, %s: run %s, building %s, %s (%s)", ticks == BP_WAITING ? "waiting" : "after the wait",
                ClientPhysics.runHeld() ? "held" : "NOT HELD", ClientPhysics.building(),
                p.position().distanceTo(bpAt) < BP_HELD_DRIFT ? "held at the frozen spot" : "MOVED to " + pos(p), ok ? "ok" : "WRONG");
        }
        if (ticks == BP_GO_ON) {
            ClientPhysics.refuseGameModeForTest = false;
            String msg = Practice.togglePause();
            boolean ok = same(ClientPhysics.snapshot(), bpFrozen) && ClientPhysics.timer.ticks() == bpTicks
                && ClientPhysics.timer.state() == RunTimer.State.RUNNING && !ClientPhysics.paused();
            buildPauseOk &= ok;
            log("buildpause: %s; state and timer %s (%s)", msg, ok ? "as they froze" : "DIFFER", ok ? "ok" : "WRONG");
        }
    }

    /**
     * Creative asked for, then B before it lands: when it does, it's undone and the run isn't paused again. Then a
     * server mode change, and a dimension change (a new player object), each drop a held run.
     */
    private static void lateAndDroppedCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == BP_LATE) {
            String held = holdRun(mc, p);
            String msg = Practice.togglePause();
            log("buildpause: late creative: %s, then %s", held, msg);
        }
        if (ticks == BP_LATE_LANDED) {
            var gm = mc.gameMode == null ? null : mc.gameMode.getPlayerMode();
            boolean ok = !ClientPhysics.paused() && !ClientPhysics.building() && ClientPhysics.timer.state() == RunTimer.State.RUNNING
                && gm == net.minecraft.world.level.GameType.SURVIVAL;
            buildPauseOk &= ok;
            log("buildpause: after the late creative: paused %s, timer %s, game mode %s (%s)", ClientPhysics.paused(), ClientPhysics.timer.state(),
                gm, ok ? "ok" : "WRONG");
        }
        if (ticks == BP_SERVER) {
            ClientPhysics.refuseGameModeForTest = true;
            log("buildpause: server mode change: %s", holdRun(mc, p));
            p.connection.sendCommand("surf mode bhop");
        }
        if (ticks == BP_SERVER_SEEN) {
            boolean ok = SurfClient.mode() == SurfMode.BHOP && !ClientPhysics.paused() && !ClientPhysics.runHeld()
                && ClientPhysics.timer.state() != RunTimer.State.RUNNING;
            buildPauseOk &= ok;
            log("buildpause: the server made it %s: paused %s, timer %s (%s)", SurfClient.mode().label(), ClientPhysics.paused(),
                ClientPhysics.timer.state(), ok ? "ok" : "WRONG");
            SurfClient.setMode(SurfMode.SURF);
            SurfClient.resetRun();
        }
        if (ticks == BP_DIM_GO) {
            log("buildpause: dimension change: %s", holdRun(mc, p));
            bpHome = p.position();
            bpPlayer = p;
            p.connection.sendCommand("execute in minecraft:the_nether run tp @s ~ 120 ~");
        }
        if (ticks == BP_DIM_SEEN) {
            boolean replaced = p != bpPlayer;
            boolean ok = replaced && !ClientPhysics.paused() && !ClientPhysics.runHeld() && !ClientPhysics.building();
            buildPauseOk &= ok;
            log("buildpause: in %s, the player %s: paused %s, run held %s (%s)", p.level().dimension().identifier(),
                replaced ? "replaced" : "NOT REPLACED", ClientPhysics.paused(), ClientPhysics.runHeld(), ok ? "ok" : "WRONG");
            bpPlayer = null;
        }
        // Home again, asked again until it's done (a command sent while the new dimension still loads can be lost).
        if (ticks >= BP_DIM_SEEN && ticks < BP_TIDY - BP_HOME_SETTLE && (ticks - BP_DIM_SEEN) % BP_HOME_EVERY == 0
            && p.level().dimension() != net.minecraft.world.level.Level.OVERWORLD) {
            p.connection.sendCommand(String.format(Locale.ROOT, "execute in minecraft:overworld run tp @s %.3f %.3f %.3f", bpHome.x, bpHome.y, bpHome.z));
        }
    }

    /** One surf of the rampbug leg from tick leg: the seam ramp, a kick along it, the detector's events and marks. */
    private static void rampbugCheck(Minecraft mc, LocalPlayer p, int leg, boolean css) {
        int t = ticks - leg;
        if (t == RB_BUILD) {
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            p.connection.sendCommand("surf selftest ramp seams");
        }
        if (t == RB_SURF) {
            ClientConfig.cssRampbugs = css; // not saved: only this leg
            SurfClient.setMode(SurfMode.SURF);
        }
        if (t == RB_KICK) {
            ClientPhysics.kick(new net.martipops.surf.core.V3(RB_SPEED, 0, 0));
            rbEventsFrom = ClientPhysics.rampbugs;
            rbMarkedFrom = ClientPhysics.markedSteps;
            rbLowest = Double.MAX_VALUE;
        }
        if (t > RB_KICK && t <= RB_KICK + RB_WATCH) rbLowest = Math.min(rbLowest, ClientPhysics.speed());
        if (t == RB_KICK + RB_WATCH / 2) shot(mc, css ? "rampbug-css" : "rampbug");
        if (t != RB_KICK + RB_WATCH) return;
        int events = ClientPhysics.rampbugs - rbEventsFrom;
        long rbMarked = ClientPhysics.markedSteps - rbMarkedFrom;
        var last = ClientPhysics.lastRampbug;
        if (css) {
            rbCssOk = events > 0 && rbMarked > 0;
            log("rampbug: CS:S rampbugs on: %d bug events, %d steps marked, lowest %.0f u/s, last: %s (%s)", events, rbMarked, rbLowest,
                last == null ? "none" : last.describe(), rbCssOk ? "ok" : "WRONG");
            ClientConfig.cssRampbugs = false;
        } else {
            rbFixedOk = events == 0 && rbMarked == 0 && rbLowest > RB_SPEED * RB_KEEP && ClientPhysics.surfingRamp();
            log("rampbug: fixes on: %d bug events, %d steps marked, lowest %.0f u/s (at least %.0f), %s (%s)", events, rbMarked, rbLowest,
                RB_SPEED * RB_KEEP, ClientPhysics.surfingRamp() ? "still on the ramp" : "OFF the ramp", rbFixedOk ? "ok" : "WRONG");
        }
        SurfClient.setMode(SurfMode.VANILLA);
    }

    /**
     * The rampbug leg's third surf (RB_GAP): the gap ramp with the fixes on, the client's recording of it tapped, then
     * re-simulated from every frame as the server would after a miss there.
     */
    private static void gapCheck(Minecraft mc, LocalPlayer p) {
        int t = ticks - RB_GAP;
        if (t == RB_BUILD) {
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            p.connection.sendCommand("surf selftest ramp gaps");
        }
        if (t == RB_SURF) {
            ClientConfig.cssRampbugs = false;
            SurfClient.setMode(SurfMode.SURF);
        }
        if (t == RB_KICK) {
            ClientPhysics.kick(new net.martipops.surf.core.V3(RB_SPEED, 0, 0));
            ClientPhysics.tap = new java.util.ArrayList<>();
            rbFixesFrom = ClientPhysics.rampbugFixes();
        }
        if (t == RB_KICK + RB_WATCH / 2) shot(mc, "rampbug-gaps");
        if (t != RB_KICK + RB_WATCH) return;
        var frames = ClientPhysics.tap;
        ClientPhysics.tap = null;
        long fixes = ClientPhysics.rampbugFixes() - rbFixesFrom;
        SurfClient.setMode(SurfMode.VANILLA);
        var cfg = ClientPhysics.tapConfig;
        double s = ClientPhysics.tapScale;
        if (frames == null || frames.size() < 4 || cfg == null) {
            log("rampbug: gap ramp: no recording tapped (WRONG)");
            return;
        }
        var tracer = new net.martipops.surf.core.Tracer(SurfClient.brushes(), ClientPhysics.blocks(mc.level), s);
        // Frames in the air with nothing under them: over a gap, where only a remembered plane could say what was ridden.
        int overGap = 0;
        for (var f : frames) {
            var at = new net.martipops.surf.core.MoveState();
            at.pos = new net.martipops.surf.core.V3(f.x() / s, f.y() / s, f.z() / s);
            if ((f.buttons() & net.martipops.surf.core.replay.RunReplay.Frame.ON_GROUND) == 0
                && net.martipops.surf.core.Movement.restingPlane(at, cfg, tracer) == null) overGap++;
        }
        int starts = 0, off = 0;
        double worst = 0;
        for (int from = 2; from < frames.size() - 1; from++) {
            var v = net.martipops.surf.core.replay.RunVerify.verify(frames, from, frames.size() - 1, cfg, tracer, SurfClient.zones(), s);
            starts++;
            if (v.misses() > 0) off++;
            worst = Math.max(worst, v.worst());
        }
        rbGapOk = off == 0 && overGap > 0;
        log("rampbug: gap ramp recording (%d frames, %d over a gap, %d seams slipped) re-simulated from each of %d frames: %d with a step off,"
            + " worst %.3f u (%s)", frames.size(), overGap, fixes, starts, off, worst, rbGapOk ? "ok" : "WRONG");
    }

    /** The practice check (after GROUND_TO, before END): save while sliding, slide on, teleport back. */
    private static final int PRACTICE_SAVE = GROUND_TO + 2, PRACTICE_TELE = GROUND_TO + 10, PRACTICE_DONE = GROUND_TO + 12;
    /** Blocks the player must have slid between save and teleport, so the teleport is seen to move them. */
    private static final double PRACTICE_SLIDE = 0.05;
    private static boolean practiceOk;
    private static net.martipops.surf.core.MoveState practiceSaved;

    /**
     * /saveloc while still sliding from the bhop run, let friction carry the player on, /tele: the position and the
     * velocity must be exactly the saved ones, the timer off (practice); R's reset then ends practice.
     */
    private static void practiceCheck(LocalPlayer p) {
        if (ticks == PRACTICE_SAVE) {
            log("practice: %s", Practice.save());
            practiceSaved = ClientPhysics.snapshot();
        }
        if (ticks == PRACTICE_TELE && practiceSaved != null) {
            net.martipops.surf.core.MoveState before = ClientPhysics.snapshot();
            double slid = before == null ? 0 : before.pos.sub(practiceSaved.pos).length() * ClientConfig.blocksPerUnit();
            String msg = Practice.tele(0);
            net.martipops.surf.core.MoveState after = ClientPhysics.snapshot();
            boolean same = after != null && after.pos.sub(practiceSaved.pos).length() == 0 && after.vel.sub(practiceSaved.vel).length() == 0;
            boolean off = Practice.active() && ClientPhysics.timer.state() == RunTimer.State.IDLE;
            practiceOk = slid > PRACTICE_SLIDE && same && off && practiceSaved.vel.horizontalLength() > 0;
            log("practice: slid %.2f blocks, saved %.0f u/s; tele: %s; position and velocity %s, timer %s (%s)", slid,
                practiceSaved.vel.horizontalLength(), msg, same ? "restored" : "DIFFER", off ? "off" : "STILL ON", practiceOk ? "ok" : "FAILED");
        }
        if (ticks == PRACTICE_DONE) Practice.endPractice();
    }

    /** The styles check (after practice, before END): the board kept the timed run, then W-only filters and resets. */
    private static final int STYLE_SET = GROUND_TO + 14, STYLE_CHECK = GROUND_TO + 16, STYLE_DONE = GROUND_TO + 17;
    private static final int SETTINGS_OPEN = GROUND_TO + 17, SETTINGS_SHOT = GROUND_TO + 19;
    private static final double STYLE_KEY = 450;
    private static boolean boardOk, styleOk;
    /** The timed run's steps, read before the teleport back to the start resets the timer. */
    private static long boardTicks;

    /**
     * The timed push is on the course's Normal board with the timer's steps and its splits list, and the server sent it
     * to the client as its PB; /style w then resets the timer, drops A/D and S from the input, and the server knows the
     * player's style; back to Normal after.
     */
    private static void styleCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == REPLAY_READ) {
            var server = mc.getSingleplayerServer();
            var course = server == null ? null : net.martipops.surf.server.Runs.course(p.level().dimension());
            var e = course == null ? null : net.martipops.surf.server.Times.board(server, course.key()).best(Style.NORMAL, p.getUUID());
            boardTicks = ClientPhysics.timer.ticks();
            if (server == null) {
                // Multiplayer: the server's board isn't readable from here; the board it sends is checked below.
                boardOk = true;
                log("board: multiplayer, the server's own board can't be read here: checked by the board it sends");
                return;
            }
            boardOk = e != null && e.ticks() == boardTicks;
            log("board: %s", e == null ? "NO entry" : String.format(Locale.ROOT, "%s %d steps, %d split(s), rank %d (%s)", e.name(),
                e.ticks(), e.splits().size(), net.martipops.surf.server.Times.board(server, course.key()).rank(Style.NORMAL, p.getUUID()),
                boardOk ? "ok" : "DIFFERS"));
        }
        if (ticks == REPLAY_GHOST) {
            var b = SurfClient.board();
            var mine = b == null ? null : b.best(Style.NORMAL, p.getUUID());
            boolean sent = mine != null && mine.ticks() == boardTicks;
            boardOk &= sent;
            log("board: client has %s (%s)", b == null ? "NO board" : mine == null ? "a board without this run" : "this run as PB", sent ? "ok" : "MISSING");
        }
        if (ticks == STYLE_SET) SurfClient.setStyle(Style.W_ONLY);
        if (ticks == STYLE_CHECK) {
            var in = Style.W_ONLY.filter(new net.martipops.surf.core.MoveInput(-STYLE_KEY, STYLE_KEY, 0, 0, false, false));
            var server = mc.getSingleplayerServer();
            var sp = server == null ? null : server.getPlayerList().getPlayer(p.getUUID());
            boolean filtered = in.forwardMove() == 0 && in.sideMove() == 0;
            boolean reset = ClientPhysics.timer.state() == RunTimer.State.IDLE;
            // Single player reads the server's own record; multiplayer can't, so it goes by the board the server sent
            // back for the change (its style is the one the server has for this player).
            boolean known = server != null ? sp != null && net.martipops.surf.server.ServerSurf.style(sp) == Style.W_ONLY
                : SurfClient.boardStyle() == Style.W_ONLY;
            styleOk = SurfClient.style() == Style.W_ONLY && filtered && reset && known;
            log("style: %s, S+D filtered %s, timer %s, server %s%s (%s)", SurfClient.style().label, filtered ? "out" : "THROUGH",
                reset ? "reset" : "RUNNING", known ? "knows" : "DOESN'T KNOW", server == null ? " (by the board it sent back)" : "",
                styleOk ? "ok" : "FAILED");
        }
        if (ticks == STYLE_DONE) {
            SurfClient.setStyle(Style.NORMAL);
            // Server rules as a server would send them: the fixed tick rate is what the physics use (the player's own
            // setting untouched), and a style they leave out is refused. Kept through the settings picture (shown locked).
            double own = ClientConfig.tickRate;
            SurfClient.onRules(new net.martipops.surf.net.SurfNet.Rules(RULES_TEXT));
            boolean physics = ClientConfig.config(SurfMode.SURF).tickRate == RULES_TICK_RATE && ClientConfig.tickRate == own;
            boolean styles = !ClientConfig.serverRules.allows(Style.W_ONLY) && ClientConfig.serverRules.allows(Style.SIDEWAYS);
            rulesOk = physics && styles;
            log("rules: physics at %.2f tick (own %.2f), W-only %s (%s)", ClientConfig.config(SurfMode.SURF).tickRate, own,
                styles ? "refused" : "ALLOWED", rulesOk ? "ok" : "FAILED");
        }
        // A picture of the settings screen (Mod Menu's Configure on Fabric): looked at, not checked.
        if (ticks == SETTINGS_OPEN) mc.setScreen(new SettingsScreen(null));
        if (ticks == SETTINGS_SHOT) shot(mc, "settings");
        if (ticks == RULES_CLEAR) {
            SurfClient.onRules(new net.martipops.surf.net.SurfNet.Rules(""));
            boolean back = ClientConfig.config(SurfMode.SURF).tickRate == ClientConfig.tickRate;
            rulesOk &= back;
            log("rules: cleared, physics back to the player's %.2f tick (%s)", ClientConfig.tickRate, back ? "ok" : "STUCK");
        }
    }

    /** The rules the style check applies on the client: a fixed tick rate and two styles. */
    private static final double RULES_TICK_RATE = 100;
    private static final String RULES_TEXT = "tickRate=" + RULES_TICK_RATE + "\nstyles=normal,sw";
    private static final int RULES_CLEAR = SETTINGS_SHOT + 1;
    private static boolean rulesOk;

    /** The replay check (ticks after SURF_TO, before GROUND_AT): saved run read, back to the start zone, ghost seen. */
    private static final int REPLAY_READ = SURF_TO + 2, REPLAY_BACK = SURF_TO + 3, REPLAY_GHOST = SURF_TO + 9;
    private static boolean replaySaved, replayOk;
    /** Blocks above a ghost's feet to aim the ghost picture at (its middle). */
    private static final double GHOST_AIM_UP = 0.9;

    /**
     * The timed push above is a finished run: the server must have saved its recording as this player's best on the
     * built course (the same steps as the timer, the run inside its frames), and standing in the start zone again
     * must bring it back as a "PB" ghost.
     */
    /** The "PB ..." ghosts the client has. */
    private static List<net.martipops.surf.server.GhostEntity> pbGhosts(Minecraft mc) {
        List<net.martipops.surf.server.GhostEntity> out = new ArrayList<>();
        for (var e : mc.level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity m && m.getCustomName() != null
                && m.getCustomName().getString().startsWith("PB ")) {
                out.add(m);
            }
        }
        return out;
    }

    private static void replayCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == REPLAY_READ) {
            var server = mc.getSingleplayerServer();
            var course = server == null ? null : net.martipops.surf.server.Runs.course(p.level().dimension());
            var run = course == null ? null : net.martipops.surf.server.Runs.best(server, course.key(), p.getUUID());
            long steps = ClientPhysics.timer.ticks();
            if (server == null) {
                // Multiplayer: the saved file is on the server, not readable here. The PB ghost below is made from it,
                // so seeing that ghost is the check.
                replaySaved = true;
                log("replay: multiplayer, the server's saved run can't be read here: checked by its PB ghost");
                return;
            }
            replaySaved = run != null && run.header().ticks() == steps && run.problem() == null;
            log("replay: %s", run == null ? "NOT saved (" + (server == null ? "not singleplayer" : course == null ? "no course" : "no file") + ")"
                : String.format(Locale.ROOT, "saved, %d frames, run %d steps from frame %d (timer %d), %s", run.frames().size(),
                    run.header().ticks(), run.header().startFrame(), steps, replaySaved ? "matches" : "DIFFERS"));
        }
        if (ticks == REPLAY_BACK) {
            SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.START).findFirst()
                .ifPresent(z -> p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f", z.destX(), z.destY(), z.destZ())));
        }
        // A run that ties the saved best isn't saved again (a multiplayer server keeps its runs between self-tests),
        // so no new race is built: the last one's PB ghost, played out at the course's end, comes back to the start
        // only when that race re-arms (Ghosts.REARM_TICKS standing in the start zone). Wait for it, as for a new one.
        if (ticks == REPLAY_GHOST - 1) holdUntil("a PB ghost at the start", () -> !pbGhosts(mc).isEmpty());
        if (ticks == REPLAY_GHOST) {
            List<net.martipops.surf.server.GhostEntity> found = pbGhosts(mc);
            long ghosts = found.size();
            net.martipops.surf.server.GhostEntity pb = found.isEmpty() ? null : found.get(found.size() - 1);
            replayOk = replaySaved && ghosts > 0;
            log("replay: back in the start zone, %d PB ghost(s) (%s)", ghosts, replayOk ? "ok" : "MISSING");
            // A picture of the ghost (its look, name tag and glow): face it. The stop below reaches the server after
            // this tick's frame, so the ghost is still drawn in the shot.
            if (pb != null) {
                p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, pb.position().add(0, GHOST_AIM_UP, 0));
                shot(mc, "ghost");
            }
            p.connection.sendCommand("surf ghost stop");
            p.connection.sendCommand("surf autoghost off");
        }
    }

    private static int importTicks = -1;
    private static int mapsListed, mapBrushes;
    private static net.minecraft.world.phys.Vec3 loadedAt;
    private static boolean loadedInSurf, spawnAgrees, reloadAgrees;
    /** Where R put us after the first load, to compare with R after a reload from somewhere else. */
    private static net.minecraft.world.phys.Vec3 firstR;
    /** Placement must be exact: the same R spot to this many blocks after a reload. */
    private static final double RELOAD_SAME = 0.01;
    /** Ticks from R to where the first R is measured (the reset at look 110, measured at 210): both are read alike. */
    private static final int R_SETTLE = 100;
    /** The reload phase (look ticks): walk away, load again, R, check; then the teleport check. */
    private static final int RELOAD_AWAY = 212, RELOAD_LOAD = 216, RELOAD_R = RELOAD_LOAD + IMPORT_WAIT, RELOAD_CHECK = RELOAD_R + R_SETTLE,
        TELEPORT_AT = RELOAD_CHECK + 5, TELEPORT_CHECK = TELEPORT_AT + 13;
    /**
     * The placement phase (look ticks): /surf place shows the map where it's placed, a nudge moves the outline, cancel
     * ends it; place again and confirm without moving loads it at the same spot (R lands where the first R did).
     */
    /*
     * Rotation: rotate turns the outline a quarter turn about the spawn (its bounds come back turned exactly); the
     * second placement is turned before confirm, so the map loads turned: R still lands where the first R did (the
     * spawn is the pivot) and the centre of the zone farthest from the spawn has turned about it.
     */
    private static final int PLACE_START = TELEPORT_AT + 15, PLACE_SEEN = PLACE_START + 60, PLACE_NUDGE = PLACE_SEEN + 1,
        PLACE_MOVED = PLACE_NUDGE + 5, PLACE_ROTATE = PLACE_MOVED + 1, PLACE_TURNED = PLACE_ROTATE + 5, PLACE_CANCEL = PLACE_TURNED + 1,
        PLACE_GONE = PLACE_CANCEL + 5, PLACE_AGAIN = PLACE_GONE + 1, PLACE_ROTATE_AGAIN = PLACE_AGAIN + 60,
        PLACE_CONFIRM = PLACE_ROTATE_AGAIN + 5, PLACE_R = PLACE_CONFIRM + IMPORT_WAIT, PLACE_CHECK = PLACE_R + R_SETTLE,
        DECOR_GO = PLACE_CHECK + 2, DECOR_SHOT = DECOR_GO + 20, DECOR_HIDE = DECOR_SHOT + 1, DECOR_HIDDEN_SHOT = DECOR_HIDE + 3,
        DECOR_BACK = DECOR_HIDDEN_SHOT + 1, IMPORT_DONE = DECOR_BACK + 2;
    /** The decor shot looks at the map's first prop triangle from this far in front of it (blocks). */
    private static final double DECOR_VIEW = 6;
    /** Front clearances closer than this to the triangle (blocks) don't count: the ray starts just off its face. */
    private static final double DECOR_FACE_GAP = 0.05;

    /**
     * {centre, front normal} of the biggest decor triangle with nothing (no brush) between its front and the spot
     * DECOR_VIEW in front of it, so the shot sees it rather than a wall; null if none is clear.
     */
    private static V3[] decorView() {
        V3[] best = null;
        double bestArea = 0;
        for (var d : SurfClient.decor()) {
            for (int i = 0; i < d.triangles(); i++) {
                V3 a = d.corner(i, 0), b = d.corner(i, 1), c = d.corner(i, 2);
                V3 cross = b.sub(a).cross(c.sub(a)); // its front (corners counter-clockwise from there)
                double area = cross.length() / 2;
                if (area <= bestArea) continue;
                V3 n = cross.mul(1 / cross.length()), mid = a.add(b).add(c).mul(1.0 / 3);
                if (SurfClient.brushes().raycastDistance(mid.add(n.mul(DECOR_FACE_GAP)), n, DECOR_VIEW) >= 0) continue;
                best = new V3[] {mid, n};
                bestArea = area;
            }
        }
        return best;
    }

    /** The client's decor while the shot without it is taken. */
    private static List<net.martipops.surf.core.Decor> decorShown;
    /** The outline's bounds before the turn, and the start zone's centre and the spawn before the turned load. */
    private static float[] placeBounds;
    private static double[] startCentre, placeSpawn;
    /** The index (in the zone list) of the zone farthest from the spawn before the turned load. */
    private static int farZone = -1;
    /** Turned points must match to this many blocks (the turn itself is exact; this is float and rounding room). */
    private static final double TURN_SAME = 1e-3;
    /** Blocks the placement self-test moves the outline up. */
    private static final int PLACE_UP = 7;
    private static boolean placeOk;

    /**
     * /surf ghost with a good replay and a missing one (single player, on the loaded map): the load fails, and no
     * ghost body may stay behind (one was spawned for the first before the second failed). Between the place steps.
     */
    private static final int GHOST_FAIL_AT = PLACE_START + 5, GHOST_FAIL_SEEN = GHOST_FAIL_AT + 20;
    private static final String NO_SUCH_REPLAY = "mcsurf_selftest_no_such_replay", GHOST_FAIL_RUN = "mcsurf_selftest_ghost_load";
    /** Frames in the ghost load's own replay (a short line along x, from frame 0). */
    private static final int GHOST_FAIL_FRAMES = 20;
    private static boolean ghostLoadOk = true;
    private static String ghostLoadRun;

    private static void ghostLoadCheck(Minecraft mc, LocalPlayer p, int look) {
        if (mc.getSingleplayerServer() == null) return;
        if (look == GHOST_FAIL_AT) {
            // No run is saved yet this early: a small one of our own, written to the replays folder (and removed after).
            java.nio.file.Path dir = net.martipops.surf.server.Ghosts.dir(mc.getSingleplayerServer());
            ghostLoadRun = GHOST_FAIL_RUN + net.martipops.surf.core.replay.RunReplay.EXTENSION;
            try {
                var h = new net.martipops.surf.core.replay.RunReplay.Header(MAP, "", "SelfTest", p.getUUID(), System.currentTimeMillis(), "surf",
                    "normal", TICKS_PER_SECOND, 0, GHOST_FAIL_FRAMES - 1, 0);
                List<net.martipops.surf.core.replay.RunReplay.Frame> frames = new java.util.ArrayList<>();
                for (int i = 0; i < GHOST_FAIL_FRAMES; i++) frames.add(new net.martipops.surf.core.replay.RunReplay.Frame(i, 0, 0, 0, 0, 0));
                java.nio.file.Files.createDirectories(dir);
                java.nio.file.Files.write(dir.resolve(ghostLoadRun), new net.martipops.surf.core.replay.RunReplay(h, frames, List.of()).encode());
            } catch (java.io.IOException | RuntimeException e) {
                log("maps: couldn't write the ghost load's replay: %s", e);
                ghostLoadRun = null;
            }
            p.connection.sendCommand("surf ghost stop");
            if (ghostLoadRun != null) p.connection.sendCommand("surf ghost " + ghostLoadRun + " " + NO_SUCH_REPLAY);
        }
        if (look == GHOST_FAIL_SEEN) {
            int bodies = 0;
            for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof net.martipops.surf.server.GhostEntity) bodies++;
            }
            ghostLoadOk = ghostLoadRun != null && bodies == 0;
            if (ghostLoadRun != null) {
                try {
                    java.nio.file.Files.deleteIfExists(net.martipops.surf.server.Ghosts.dir(mc.getSingleplayerServer()).resolve(ghostLoadRun));
                } catch (java.io.IOException e) {
                    log("maps: couldn't remove %s: %s", ghostLoadRun, e);
                }
            }
            log("maps: /surf ghost with %s and a missing replay: %d ghost bodies left (%s)", ghostLoadRun == null ? "NO saved run" : "a saved run",
                bodies, ghostLoadOk ? "ok" : "WRONG");
        }
    }
    private static double placeY = Double.NaN;
    /** Blocks walked away before the reload (the old code placed a load where the player stood). */
    private static final int RELOAD_WALK = 60;
    /** Blocks the load's spawn and R's may differ by (the drop onto the floor). */
    private static final double SPAWN_AGREE = 3;
    /** Ticks the map menu may take to open after asking for it (the server sends the list). */
    private static final int MAP_MENU_WAIT = 20 * 10;
    private static int mapMenuWait;
    /** After the load, wait (at most SETTLE_WAIT ticks) until the height holds to SETTLE_SAME blocks from tick to tick. */
    private static final int SETTLE_WAIT = 20 * 10;
    private static final double SETTLE_SAME = 1e-4;
    private static int settleWait;
    private static double settleY = Double.NaN;
    /** Where the player stood when the import began; the import ends back there. */
    private static net.minecraft.world.phys.Vec3 importFrom;

    /** Imports the map where the player stands, looks at it, and logs what arrived; true while it runs. */
    private static boolean importPhase(Minecraft mc, LocalPlayer p) {
        if (importTicks == -2) return false;
        importTicks++;
        int t = importTicks;
        if (t == 60) {
            importFrom = p.position();
            p.connection.sendCommand("surf clear");
            p.connection.sendCommand("tp @s ~ 120 ~");
        }
        // The map menu (what M does), then a load through it.
        if (t == 62) net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.RequestMaps());
        // The list comes from the server, sometimes later than 6 ticks in a fresh folder: hold here until the menu
        // opens (or MAP_MENU_WAIT runs out), so a late menu can't open over the steps after this one.
        if (t == 68 && !(mc.screen instanceof MapScreen) && ++mapMenuWait < MAP_MENU_WAIT) {
            importTicks--;
            return true;
        }
        if (t == 68) {
            mapsListed = mc.screen instanceof MapScreen ms ? ms.mapCount() : 0;
            log("maps: menu %s after %d extra ticks, %d maps listed", mc.screen instanceof MapScreen ? "open" : "NOT open (" + mc.screen + ")",
                mapMenuWait, mapsListed);
            shot(mc, "maps");
        }
        if (t == 70) {
            mc.setScreen(null);
            // Load from vanilla movement (as after /surf wipe): the load must switch to surf and stand us on the start.
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = false;
            p.connection.sendCommand("surf load " + MAP);
        }
        // Look at the map from above and behind the spawn, four ways round.
        int look = t - 70 - IMPORT_WAIT;
        // Where the load put us is read once we've stopped moving: a big map can take longer than IMPORT_WAIT, and a
        // spawn a little above the start drops us onto it (surf_guitar_hi once was 6 blocks up and still falling).
        if (look == 0) {
            boolean moving = !(Math.abs(p.getY() - settleY) <= SETTLE_SAME); // the first tick (NaN) counts as moving
            settleY = p.getY();
            if (moving && ++settleWait < SETTLE_WAIT) {
                importTicks--;
                return true;
            }
        }
        if (look == 0) {
            mapBrushes = SurfClient.brushes().size();
            loadedAt = p.position();
            loadedInSurf = SurfClient.mode().active();
            log("import: client has %d brushes; after the load in %s movement at %s", mapBrushes, SurfClient.mode(), loadedAt);
            p.getAbilities().flying = true;
            p.connection.sendCommand("tp @s ~ ~40 ~");
        }
        for (int i = 0; i < 4; i++) {
            if (look == 20 + i * 20) {
                p.setYRot(i * 90f);
                p.setXRot(35f);
            }
            if (look == 30 + i * 20) shot(mc, "import-" + i);
        }
        // Then surf mode and the reset key: the player must land on the start area and stay up.
        if (look == 110) {
            SurfClient.setMode(SurfMode.SURF);
            p.connection.sendCommand("surf reset");
        }
        if (look >= 130 && look < 210) {
            importMinY = Math.min(importMinY, p.getY());
            importSpawnY = look == 130 ? p.getY() : importSpawnY;
        }
        if (look == 210) {
            double apart = loadedAt == null ? Double.MAX_VALUE : loadedAt.distanceTo(p.position());
            spawnAgrees = loadedInSurf && apart < SPAWN_AGREE;
            log("import: after the reset stood at %.2f, lowest %.2f (start area %s); %.2f blocks from where the load put us, "
                + "load %s surf movement (%s)", importSpawnY, importMinY, importSpawnY - importMinY < 5 ? "holds" : "MISSING", apart,
                loadedInSurf ? "switched to" : "did NOT switch to", spawnAgrees ? "spawn and R agree" : "spawn and R DIFFER");
            shot(mc, "import-spawn");
            firstR = p.position();
        }
        // Placement is fixed: walk away, load the map again, R: the same spot, in the start zone.
        if (look == RELOAD_AWAY) p.connection.sendCommand("tp @s ~" + RELOAD_WALK + " ~ ~" + RELOAD_WALK);
        if (look == RELOAD_LOAD) p.connection.sendCommand("surf load " + MAP);
        if (look == RELOAD_R) p.connection.sendCommand("surf reset");
        if (look == RELOAD_CHECK) {
            double apart = firstR == null ? Double.MAX_VALUE : firstR.distanceTo(p.position());
            V3 lo = new V3(p.getX(), p.getY(), p.getZ()).add(Movement.HULL_MINS.mul(1 / ClientConfig.unitsPerBlock));
            V3 hi = new V3(p.getX(), p.getY(), p.getZ()).add(Movement.HULL_MAXS.mul(1 / ClientConfig.unitsPerBlock));
            boolean inStart = SurfClient.zones().stream().anyMatch(z -> z.kind() == net.martipops.surf.core.Zone.Kind.START
                && z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z));
            reloadAgrees = apart < RELOAD_SAME && inStart;
            log("reload: R after loading again from %d blocks away lands %.4f blocks from the first R (%s -> %s), %s the start zone (%s)",
                RELOAD_WALK, apart, firstR, p.position(), inStart ? "in" : "OUTSIDE", reloadAgrees ? "placement holds" : "placement MOVED");
        }
        // A trigger_teleport: stand in the first zone, and the next physics step must move us to its destination.
        if (look == TELEPORT_AT) {
            // A teleport that fires on anyone, entered at a point inside its trigger's own shape (a slanted trigger's
            // box centre can be outside it).
            net.martipops.surf.core.Zone z = SurfClient.zones().stream()
                .filter(q -> q.kind() == net.martipops.surf.core.Zone.Kind.TELEPORT && q.acts(false) && !q.shapes().isEmpty()).findFirst().orElse(null);
            net.martipops.surf.core.Brush piece = z == null ? null : net.martipops.surf.core.Brush.fromPlanes(0, 0, 0, z.shapes().get(0));
            if (piece == null) {
                log("import: no teleport zones");
            } else {
                V3 c = V3.ZERO;
                for (V3 v : piece.vertices()) c = c.add(v);
                c = c.mul(1.0 / piece.vertices().size());
                importZone = z;
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f", c.x, c.y, c.z));
            }
        }
        if (look == TELEPORT_CHECK && importZone != null) {
            double d = Math.sqrt(Math.pow(p.getX() - importZone.destX(), 2) + Math.pow(p.getZ() - importZone.destZ(), 2));
            log("import: %d teleport zones; after entering one, %.2f blocks across from its destination (%s)",
                SurfClient.zones().size(), d, d < 2 ? "teleported" : "NOT teleported");
        }
        ghostLoadCheck(mc, p, look);
        if (look == PLACE_START || look == PLACE_AGAIN) p.connection.sendCommand("surf place " + MAP);
        if (look == PLACE_SEEN) {
            var pv = SurfClient.preview();
            placeY = pv == null ? Double.NaN : pv.y();
            log("place: %s", pv == null ? "NO preview" : String.format(Locale.ROOT, "%s outlined, %d boxes, spawn at %.1f %.1f %.1f, %s",
                pv.map(), pv.boxes().length / net.martipops.surf.net.SurfNet.BOX_FLOATS, pv.x(), pv.y(), pv.z(), pv.clear() ? "clear" : "in the ground"));
            p.setXRot(60f);
            shot(mc, "place");
        }
        if (look == PLACE_NUDGE) p.connection.sendCommand("surf place nudge 0 " + PLACE_UP + " 0");
        if (look == PLACE_MOVED) {
            var pv = SurfClient.preview();
            placeOk = pv != null && pv.y() == placeY + PLACE_UP;
            log("place: nudged up %d: outline at %s (%s)", PLACE_UP, pv == null ? "nothing" : String.format(Locale.ROOT, "%.1f", pv.y()), placeOk ? "moved" : "NOT moved");
            placeBounds = pv == null ? null : java.util.Arrays.copyOf(pv.boxes(), net.martipops.surf.net.SurfNet.BOX_FLOATS);
        }
        if (look == PLACE_ROTATE) p.connection.sendCommand("surf place rotate");
        if (look == PLACE_TURNED) {
            // A quarter turn takes (x, z) to (-z, x) about the spawn: bounds x0..x1, z0..z1 become -z1..-z0, x0..x1.
            var pv = SurfClient.preview();
            float[] b = pv == null ? null : pv.boxes(), a = placeBounds;
            boolean turned = a != null && b != null && Math.abs(b[0] + a[5]) < TURN_SAME && Math.abs(b[3] + a[2]) < TURN_SAME
                && Math.abs(b[2] - a[0]) < TURN_SAME && Math.abs(b[5] - a[3]) < TURN_SAME && b[1] == a[1] && b[4] == a[4];
            placeOk &= turned;
            log("place: rotate %s the outline (bounds x %.1f..%.1f z %.1f..%.1f -> x %s z %s)", turned ? "turned" : "did NOT turn",
                a == null ? 0 : a[0], a == null ? 0 : a[3], a == null ? 0 : a[2], a == null ? 0 : a[5],
                b == null ? "-" : String.format(Locale.ROOT, "%.1f..%.1f", b[0], b[3]), b == null ? "-" : String.format(Locale.ROOT, "%.1f..%.1f", b[2], b[5]));
        }
        if (look == PLACE_CANCEL) p.connection.sendCommand("surf place cancel");
        if (look == PLACE_GONE) {
            placeOk &= SurfClient.preview() == null;
            log("place: cancel %s the outline", SurfClient.preview() == null ? "removed" : "did NOT remove");
        }
        if (look == PLACE_ROTATE_AGAIN) {
            // The zone farthest from the spawn (a start zone is often centred on it, which a turn leaves in place).
            var pv = SurfClient.preview();
            placeSpawn = pv == null ? null : new double[] {pv.x(), pv.y(), pv.z()};
            List<net.martipops.surf.core.Zone> zs = SurfClient.zones();
            farZone = -1;
            double far = -1;
            for (int i = 0; placeSpawn != null && i < zs.size(); i++) {
                var z = zs.get(i);
                double d = Math.hypot((z.minX() + z.maxX()) / 2 - placeSpawn[0], (z.minZ() + z.maxZ()) / 2 - placeSpawn[2]);
                if (d > far) { far = d; farZone = i; }
            }
            startCentre = farZone < 0 ? null
                : new double[] {(zs.get(farZone).minX() + zs.get(farZone).maxX()) / 2, (zs.get(farZone).minZ() + zs.get(farZone).maxZ()) / 2};
            p.connection.sendCommand("surf place rotate");
        }
        if (look == PLACE_CONFIRM) p.connection.sendCommand("surf place confirm");
        if (look == PLACE_R) p.connection.sendCommand("surf reset");
        if (look == PLACE_CHECK) {
            double apart = firstR == null ? Double.MAX_VALUE : firstR.distanceTo(p.position());
            boolean same = apart < RELOAD_SAME && SurfClient.preview() == null;
            placeOk &= same;
            log("place: confirmed turned a quarter, R lands %.4f blocks from the first R (%s)", apart, same ? "same spot" : "MOVED");
            // That zone's centre turned about the spawn: (x, z) - s to (-(z - sz), x - sx).
            List<net.martipops.surf.core.Zone> zs = SurfClient.zones();
            boolean zoneTurned = false;
            if (farZone >= 0 && farZone < zs.size() && startCentre != null && placeSpawn != null) {
                var z = zs.get(farZone);
                double wantX = placeSpawn[0] - (startCentre[1] - placeSpawn[2]), wantZ = placeSpawn[2] + (startCentre[0] - placeSpawn[0]);
                double cx = (z.minX() + z.maxX()) / 2, cz = (z.minZ() + z.maxZ()) / 2;
                zoneTurned = Math.abs(cx - wantX) < TURN_SAME && Math.abs(cz - wantZ) < TURN_SAME;
                log("place: the %s zone farthest from the spawn went from %.2f %.2f to %.2f %.2f (want %.2f %.2f: %s)",
                    z.kind().name().toLowerCase(Locale.ROOT), startCentre[0], startCentre[1], cx, cz, wantX, wantZ, zoneTurned ? "turned" : "NOT turned");
            } else {
                log("place: no zone to check the turn by");
            }
            placeOk &= zoneTurned;
        }
        // The map's props (decor, drawn as a mesh): how many triangles came, and a look at the first one from in front.
        if (look == DECOR_GO) {
            int triangles = SurfClient.decor().stream().mapToInt(net.martipops.surf.core.Decor::triangles).sum();
            log("import: client has %d decor triangle(s) in %d piece(s)", triangles, SurfClient.decor().size());
            V3[] view = decorView();
            if (view != null) {
                V3 n = view[1], eye = view[0].add(n.mul(DECOR_VIEW));
                p.getAbilities().flying = true;
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f %.2f %.2f", eye.x, eye.y - p.getEyeHeight(), eye.z,
                    (float) Math.toDegrees(Math.atan2(n.x, -n.z)), (float) Math.toDegrees(Math.asin(n.y))));
            }
        }
        // The same view without the decor (the client's copy emptied a moment, then put back): what differs is props.
        if (look == DECOR_SHOT && !SurfClient.decor().isEmpty()) {
            shot(mc, "decor");
            decorShown = SurfClient.decor();
        }
        if (look == DECOR_HIDE && decorShown != null) {
            SurfClient.onDecor(new net.martipops.surf.net.SurfNet.DecorMesh(true, net.martipops.surf.core.Decor.encode(List.of())));
        }
        if (look == DECOR_HIDDEN_SHOT && decorShown != null) shot(mc, "decor-hidden");
        if (look == DECOR_BACK && decorShown != null) {
            SurfClient.onDecor(new net.martipops.surf.net.SurfNet.DecorMesh(true, net.martipops.surf.core.Decor.encode(decorShown)));
            decorShown = null;
        }
        if (look == IMPORT_DONE) {
            p.connection.sendCommand("surf clear");
            SurfClient.setMode(SurfMode.VANILLA);
            // Back where the import started: a tall map (surf_utopia_v3 is raised to y 527) leaves us above the build
            // limit, where the legs after this can't place their blocks and zones.
            if (importFrom != null) {
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f", importFrom.x, importFrom.y, importFrom.z));
            }
            importTicks = -2;
            ticks = 0; // then the spline, the tool and the rest from the start
        }
        return true;
    }

    /*
     * The generator (/surf gen): three arc nodes placed 20 blocks apart round a corner make two ramps (many pieces,
     * in the generated group); changing the last node's width makes both again (new ids: the joint moves too);
     * removing it leaves the first ramp only. Fits between the spline and the tool checks.
     */
    private static final int GEN_AT = SPLINE_AT + 10 + SPLINE_POINTS * 5 + 18, GEN_MADE = GEN_AT + 8, GEN_SET = GEN_MADE + 1,
        GEN_RESET = GEN_SET + 4, GEN_REMOVE = GEN_RESET + 1, GEN_GONE = GEN_REMOVE + 4;
    /** Each arc ramp is about one piece a block: fewer than this for two 20-block arcs is wrong. */
    private static final int GEN_MIN_PIECES = 20;
    private static boolean genOk;
    /*
     * A ramp shape from the Java API (SurfApi.registerNodeShape), singleplayer only (a dedicated server doesn't have
     * the test's shape): the first node follows a valley dipping GEN_VALLEY blocks mid-link (GEN_VALLEY sin(pi t) below
     * the straight line). Over the link's middle (t from GEN_MID_FROM to 1 - GEN_MID_FROM), every piece's ridge on
     * the line must be within GEN_RIDGE_TOLERANCE of that.
     */
    private static final String GEN_SHAPE = "mcsurf_selftest:valley";
    private static final double GEN_VALLEY = 3, GEN_MID_FROM = 0.25, GEN_ON_LINE = 0.5, GEN_RIDGE_TOLERANCE = 0.01;
    private static java.util.Set<Long> genIds = java.util.Set.of();

    private static java.util.Set<Long> generated() {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (net.martipops.surf.core.Brush b : SurfClient.brushes().all()) if (b.group == net.martipops.surf.server.Generators.GROUP) ids.add(b.id);
        return ids;
    }

    private static void genCheck(LocalPlayer p) {
        boolean sp = Minecraft.getInstance().getSingleplayerServer() != null;
        if (ticks == GEN_AT) {
            if (sp) {
                net.martipops.surf.api.SurfApi.registerNodeShape(GEN_SHAPE, (a, b, before, after, t) ->
                    a.at().add(b.at().sub(a.at()).mul(t)).sub(new net.martipops.surf.core.V3(0, GEN_VALLEY * Math.sin(Math.PI * t), 0)));
            }
            p.connection.sendCommand("surf gen node arc");
        }
        if (ticks == GEN_AT + 1 && sp) p.connection.sendCommand("surf gen set shape " + GEN_SHAPE);
        if (ticks == GEN_AT + 2) p.connection.sendCommand("tp @s ~20 ~ ~");
        if (ticks == GEN_AT + 3) p.connection.sendCommand("surf gen node");
        if (ticks == GEN_AT + 5) p.connection.sendCommand("tp @s ~ ~ ~20");
        if (ticks == GEN_AT + 6) p.connection.sendCommand("surf gen node");
        if (ticks == GEN_MADE) {
            genIds = generated();
            genOk = genIds.size() >= GEN_MIN_PIECES;
            log("gen: three arc nodes made %d ramp pieces (%s)", genIds.size(), genOk ? "ok" : "WRONG");
            if (sp) {
                // The shaped node and the next, as the server's graph has them; each piece's top is the ridge there.
                // Over the middle of that link the ridge must follow the valley: the straight line's height less
                // GEN_VALLEY sin(pi t).
                var g = net.martipops.surf.server.Generators.graph(p.level().dimension());
                net.martipops.surf.core.gen.Node a = g.nodes().stream().filter(n -> GEN_SHAPE.equals(n.shape())).findFirst().orElse(null);
                List<net.martipops.surf.core.gen.Graph.Link> out = a == null ? List.of() : g.outOf(a.id());
                int seen = 0;
                double worst = 0;
                if (!out.isEmpty()) {
                    net.martipops.surf.core.V3 from = a.at(), to = g.node(out.get(0).to()).at(), along = to.sub(from).withY(0);
                    double len2 = along.lengthSq();
                    for (net.martipops.surf.core.Brush b : SurfClient.brushes().all()) {
                        if (b.group != net.martipops.surf.server.Generators.GROUP) continue;
                        net.martipops.surf.core.V3 top = null;
                        for (net.martipops.surf.core.V3 v : b.vertices()) if (top == null || v.y > top.y) top = v;
                        double t = top.sub(from).withY(0).dot(along) / len2;
                        net.martipops.surf.core.V3 onLine = from.add(to.sub(from).mul(t));
                        if (t < GEN_MID_FROM || t > 1 - GEN_MID_FROM || top.sub(onLine).withY(0).length() > GEN_ON_LINE) continue;
                        double want = onLine.y - GEN_VALLEY * Math.sin(Math.PI * t);
                        worst = Math.max(worst, Math.abs(top.y - want));
                        seen++;
                    }
                }
                boolean shaped = seen > 0 && worst < GEN_RIDGE_TOLERANCE;
                genOk &= shaped;
                log("gen: the API shape %s: %d ridge points over the link's middle, worst %.3f blocks off the valley (%s)", GEN_SHAPE, seen, worst,
                    shaped ? "ok" : "WRONG");
            } else {
                log("gen: API shape not checked (multiplayer: the dedicated server doesn't have the test's shape)");
            }
        }
        if (ticks == GEN_SET) p.connection.sendCommand("surf gen set width 12");
        if (ticks == GEN_RESET) {
            java.util.Set<Long> now = generated();
            boolean remade = !now.isEmpty() && java.util.Collections.disjoint(now, genIds);
            genOk &= remade;
            log("gen: width 12 on the last node: %d pieces, %s", now.size(), remade ? "both ramps made again" : "NOT remade");
            genIds = now;
        }
        if (ticks == GEN_REMOVE) p.connection.sendCommand("surf gen remove");
        if (ticks == GEN_GONE) {
            int left = generated().size();
            boolean halved = left > 0 && left < genIds.size();
            genOk &= halved;
            log("gen: removing the last node left %d of %d pieces (%s)", left, genIds.size(), halved ? "one ramp" : "WRONG");
            p.connection.sendCommand("surf clear");
        }
    }

    /*
     * Restart persistence (scripts/play.sh selftest-persist, on the dedicated dev server). "build": four nodes make
     * three generated ramps (an arc, an arc round a corner, a 70-block line); their shape is fingerprinted into
     * mcsurf-persist.txt in the game folder and the client quits. play.sh stops the server cleanly and starts it
     * again. "check": the ramps that come back must have the same fingerprint (every piece's corners), and the line
     * must surf: on the ramp most of the time and carried along at speed.
     */
    private static final String PERSIST = System.getProperty("mcsurf.selftest.persist", "");
    /** Boards that can't be saved, across a restart (play.sh selftest-boards): "build" or "check" (ScenarioTest.boards). */
    private static final String BOARDS = System.getProperty("mcsurf.selftest.boards", "");
    private static final String PERSIST_BUILD = "build", PERSIST_CHECK = "check", PERSIST_FILE = "mcsurf-persist.txt";
    /** The persist test's map draft (saved in both runs: the check's must come out unchanged). */
    private static final String PERSIST_DRAFT = "selftest_persist", PERSIST_SAVE_AT = "40 160 40";
    /** The bundled map the group check loads, and where (far from the ramps, so its zones never meet the surf). */
    private static final String PERSIST_MAP = "surf_tutorial", PERSIST_FAR = "4000 150 4000";
    /** Where that tp puts the player: whole numbers go to the block's centre. */
    private static final net.minecraft.world.phys.Vec3 PERSIST_SAVE_SPOT = new net.minecraft.world.phys.Vec3(40.5, 160, 40.5);
    /** Blocks from the spot, and degrees of yaw, that count as there (the player flies, still). */
    private static final double PERSIST_AT = 0.1;
    private static String persistPrint;
    private static net.martipops.surf.net.SurfNet.DraftResult persistDraft;
    private static final int PERSIST_READY = 5, PERSIST_GROUP_LOAD = PERSIST_READY + 1, PERSIST_GROUP_UNDO = PERSIST_GROUP_LOAD + 1,
        PERSIST_NODES = PERSIST_GROUP_UNDO + 3, PERSIST_MEASURE = 40, PERSIST_SAVED = 41, PERSIST_PLACE = 42,
        PERSIST_SURF = PERSIST_PLACE + 40, PERSIST_SURF_END = PERSIST_SURF + 30, PERSIST_GROUPS = PERSIST_SURF_END + 2,
        PERSIST_END = PERSIST_GROUPS + 5;
    /** The last ramp's ridge: along +X at this height and z, from x 25 to 95; the surf starts at x 40. */
    private static final double PERSIST_RIDGE_Y = 146, PERSIST_RIDGE_Z = 25, PERSIST_SURF_X = 40;
    /** Where on the ramp's +Z slope the surf starts, blocks from the ridge (the gen default: 8 wide, 5 high). */
    private static final double PERSIST_SIDE = 2, PERSIST_SLOPE = 5.0 / 4, HULL_HALF = 16.0 / 40, PERSIST_LIFT = 0.05;
    /** Corners are compared to this many decimals (the planes come back bit for bit; this is only print room). */
    private static final double PERSIST_GRID = 1e4;
    private static boolean persistOk;
    /** The group the build run loaded its draft as (the check run reads it back), 0 if none. */
    private static int persistGroup;
    private static int persistTicks, persistOnRamp;
    private static double persistStartX;
    private static long persistSteps;

    /** The highest map group (above the builder's 0) a brush the client has is in, or 0 for none. */
    private static int mapGroup() {
        int g = 0;
        for (net.martipops.surf.core.Brush b : SurfClient.brushes().all()) g = Math.max(g, b.group);
        return g;
    }

    /** Every generated piece's corners, rounded and sorted, so the same ramps give the same text whatever their ids. */
    private static String genFingerprint() {
        List<String> pieces = new java.util.ArrayList<>();
        for (net.martipops.surf.core.Brush b : SurfClient.brushes().all()) {
            if (b.group != net.martipops.surf.server.Generators.GROUP) continue;
            List<String> corners = new java.util.ArrayList<>();
            for (net.martipops.surf.core.V3 v : b.vertices()) {
                corners.add(Math.round(v.x * PERSIST_GRID) + "," + Math.round(v.y * PERSIST_GRID) + "," + Math.round(v.z * PERSIST_GRID));
            }
            java.util.Collections.sort(corners);
            pieces.add(String.join(" ", corners));
        }
        java.util.Collections.sort(pieces);
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-1").digest(String.join("\n", pieces).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return pieces.size() + " " + java.util.HexFormat.of().formatHex(h);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void persistPhase(Minecraft mc, LocalPlayer p) {
        java.nio.file.Path file = mc.gameDirectory.toPath().resolve(PERSIST_FILE);
        boolean build = PERSIST_BUILD.equals(PERSIST);
        if (ticks == PERSIST_READY) {
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            if (build) p.connection.sendCommand("surf clear");
        }
        // A bundled map loaded far off (its zones away from the ramps), then its brushes undone: the loaded group
        // keeps no brush across the restart (a restart that counted brushes alone would hand its number out again).
        // Before the draft is saved, so both runs save it with the same world around it.
        if (build && ticks == PERSIST_GROUP_LOAD) {
            p.connection.sendCommand("tp @s " + PERSIST_FAR);
            p.connection.sendCommand("surf load " + PERSIST_MAP + " here");
            holdUntil("the map loaded", () -> mapGroup() > 0);
        }
        if (build && ticks == PERSIST_GROUP_UNDO) {
            persistGroup = mapGroup();
            p.connection.sendCommand("surf undo");
            holdUntil("the map's brushes undone", () -> mapGroup() == 0);
        }
        if (build && ticks == PERSIST_GROUP_UNDO + 1) {
            log("persist: loaded %s as group %d, its brushes undone: no brush holds the group now (%s)", PERSIST_MAP, persistGroup,
                persistGroup > 0 ? "ok" : "WRONG");
            // The load put the player in surf movement at its spawn: back to flying for the nodes.
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
        }
        if (build && ticks == PERSIST_NODES) {
            // Each teleport and its node in one go: the server runs them in order, so the node is exactly there.
            p.connection.sendCommand("tp @s 0 150 0");
            p.connection.sendCommand("surf gen node arc");
            p.connection.sendCommand("tp @s 25 148 0");
            p.connection.sendCommand("surf gen node");
            p.connection.sendCommand("tp @s 25 " + (int) PERSIST_RIDGE_Y + " " + (int) PERSIST_RIDGE_Z);
            p.connection.sendCommand("surf gen node line");
            p.connection.sendCommand("tp @s 95 " + (int) PERSIST_RIDGE_Y + " " + (int) PERSIST_RIDGE_Z);
            p.connection.sendCommand("surf gen node");
            p.connection.sendCommand("tp @s 40 160 40");
        }
        // Both runs save their draft from one spot and facing: a build with no start spawns where the saver stands.
        if (ticks == PERSIST_NODES + 1) p.connection.sendCommand("tp @s " + PERSIST_SAVE_AT + " 0 0");
        if (ticks == PERSIST_MEASURE - 1) {
            holdUntil("standing at the draft's spot", () -> p.position().distanceTo(PERSIST_SAVE_SPOT) < PERSIST_AT
                && Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot())) < PERSIST_AT);
        }
        if (ticks == PERSIST_MEASURE) log("persist: saving the draft at %s, yaw %.3f", pos(p), p.getYRot());
        if (ticks == PERSIST_MEASURE) {
            persistPrint = genFingerprint();
            // The same build saves the same draft, a restart between (its generated pieces come back from the graph in
            // another order): saved here in both runs, the check's must be unchanged, at the build's revision.
            SaveScreen.takeResult();
            persistDraft = null;
            p.connection.sendCommand("surf map save " + PERSIST_DRAFT);
        }
        if (ticks == PERSIST_SAVED - 1) holdUntil("the draft's save", () -> (persistDraft = persistDraft != null ? persistDraft : SaveScreen.takeResult()) != null);
        if (ticks == PERSIST_SAVED) {
            String now = persistPrint, revision = persistDraft == null || !persistDraft.ok() ? "" : persistDraft.revision();
            log("persist: draft %s: %s", PERSIST_DRAFT, persistDraft == null ? "NO answer" : persistDraft.message());
            if (build) {
                try {
                    java.nio.file.Files.writeString(file, now + "\n" + revision + "\n" + persistGroup + "\n");
                    persistOk = !now.startsWith("0 ") && !revision.isEmpty() && persistGroup > 0;
                } catch (java.io.IOException e) {
                    log("persist: could not write %s: %s", file, e);
                }
                log("persist: built generated ramps, fingerprint %s, draft revision %s (%s)", now, revision, persistOk ? "ok" : "WRONG");
                log("RESULT persist-build %s", persistOk ? "PASS" : "FAIL");
                quit(mc);
                return;
            }
            String before = "", revisionBefore = "";
            try {
                List<String> lines = java.nio.file.Files.readAllLines(file);
                before = lines.isEmpty() ? "" : lines.get(0).trim();
                revisionBefore = lines.size() < 2 ? "" : lines.get(1).trim();
                persistGroup = lines.size() < 3 ? 0 : Integer.parseInt(lines.get(2).trim());
            } catch (java.io.IOException | NumberFormatException e) {
                log("persist: no %s from the build run", file);
            }
            persistOk = !before.isEmpty() && !now.startsWith("0 ") && now.equals(before);
            log("persist: after the restart the ramps are %s (before %s, now %s)", persistOk ? "identical" : "NOT the same", before, now);
            boolean same = !revisionBefore.isEmpty() && revision.equals(revisionBefore) && persistDraft != null && !persistDraft.written();
            persistOk &= same;
            log("persist: saved again after the restart: draft %s, revision %s (before %s) (%s)", persistDraft != null && persistDraft.written()
                ? "WRITTEN AGAIN" : "unchanged", revision, revisionBefore, same ? "ok" : "WRONG");
        }
        if (ticks == PERSIST_PLACE) {
            double y = PERSIST_RIDGE_Y - PERSIST_SLOPE * (PERSIST_SIDE - HULL_HALF) + PERSIST_LIFT;
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.3f %.1f -90 10", PERSIST_SURF_X, y, PERSIST_RIDGE_Z + PERSIST_SIDE));
        }
        if (ticks == PERSIST_SURF - 1) SurfClient.setMode(SurfMode.SURF);
        if (ticks == PERSIST_SURF) {
            persistStartX = p.getX();
            log("persist: surf from %s, mode %s", pos(p), SurfClient.mode());
            persistSteps = ClientPhysics.totalSteps;
            ClientPhysics.kick(new net.martipops.surf.core.V3(SURF_ENTRY_SPEED, 0, 0));
        }
        if (ticks > PERSIST_SURF && ticks <= PERSIST_SURF_END) {
            persistTicks++;
            if (ClientPhysics.surfingRamp()) persistOnRamp++;
        }
        if (ticks == PERSIST_SURF_END) {
            log("persist: surf ended at %s, %d physics steps, speed %.0f", pos(p), ClientPhysics.totalSteps - persistSteps, ClientPhysics.speed());
            double moved = p.getX() - persistStartX, want = SURF_ENTRY_SPEED / ClientConfig.unitsPerBlock * persistTicks / TICKS_PER_SECOND;
            boolean surfed = persistOnRamp > persistTicks * 0.8 && moved > want * 0.85;
            persistOk &= surfed;
            log("persist: surfed the restored ramp %d of %d ticks, moved %.1f blocks (at least %.1f) (%s)", persistOnRamp, persistTicks, moved,
                want * 0.85, surfed ? "surfable" : "NOT surfable");
            // The group with no brush, after the restart: a placement failing part way keeps it as it was, and a
            // new map gets a number of its own, not that one.
            persistDraft = null;
            SaveScreen.takeResult();
            p.connection.sendCommand("tp @s " + PERSIST_FAR);
            p.connection.sendCommand("surf selftest placement adding");
            p.connection.sendCommand("surf load " + PERSIST_MAP);
        }
        if (ticks == PERSIST_GROUPS - 1) holdUntil("the failing load's answer", () -> (persistDraft = persistDraft != null ? persistDraft : SaveScreen.takeResult()) != null);
        if (ticks == PERSIST_GROUPS) {
            boolean refused = persistDraft != null && !persistDraft.ok() && persistDraft.message().contains("failed part way") && mapGroup() == 0;
            persistOk &= refused;
            log("persist: a load failing part way after the restart: %s (%s)", persistDraft == null ? "NO answer" : persistDraft.message(),
                refused ? "ok" : "WRONG");
            p.connection.sendCommand("surf import " + PERSIST_MAP);
        }
        if (ticks == PERSIST_GROUPS + 1) holdUntil("the draft imported", () -> mapGroup() > 0);
        if (ticks == PERSIST_GROUPS + 2) {
            int g = mapGroup();
            boolean own = persistGroup > 0 && g > persistGroup;
            persistOk &= own;
            log("persist: imported after the restart as group %d, the brushless loaded map's %d (%s)", g, persistGroup, own ? "ok" : "SHARED");
        }
        if (ticks == PERSIST_END) {
            log("RESULT persist %s", persistOk ? "PASS" : "FAIL");
            SurfClient.setMode(SurfMode.VANILLA);
            quit(mc);
        }
    }

    /*
     * The ramp builder (docs/builder-plan.md step 1): three points placed in the air with a Line Ramp Node item,
     * 24 blocks apart along +X at the build distance, as a player does (right-click at nothing). Each lands where
     * Placement puts it, no block appears there, and the chain forms two ramps. Left-click on the middle point (the
     * attack key, aimed at it) removes it and its neighbours join up; undo puts it back with both links, redo takes it
     * away again; removing with a gap and then the last point leaves no ramp. Between the gen check and the zones.
     */
    /**
     * The bend handle drag: the player stands this far west of the handle of the segment from point 2 to 3, looking
     * at it, holds right-click and turns right (toward south, the segment's right) by this much over this many ticks.
     * At that distance the handle lands about 2 blocks south of the 24-block chord: a bend near 0.08.
     */
    private static final int DRAG_BACK = 4, DRAG_TURN_TICKS = 6;
    private static final float DRAG_TURN_DEGREES = 30, FACING_EAST = -90;
    private static final double DRAG_MIN_BEND = 0.05;
    /** The segment into a smooth point next to that arc bends by about a third of a block at its middle: at least this. */
    private static final double DRAG_JOINT_MIN_OFF = 0.05;
    /* The third point comes after the panel legs (they check every piece takes the first point's new texture). */
    private static final int BLOCK_AT = GEN_GONE + 4, BLOCK_PLACE_1 = BLOCK_AT + 4, BLOCK_MOVE = BLOCK_PLACE_1 + 2,
        BLOCK_PLACE_2 = BLOCK_MOVE + 4, BLOCK_FORMED = BLOCK_PLACE_2 + 6, PANEL_TP = BLOCK_FORMED + 1, PANEL_OPEN = PANEL_TP + 3,
        PANEL_SHOWN = PANEL_OPEN + 4, PANEL_APPLIED = PANEL_SHOWN + 5, PANEL_BANK = PANEL_APPLIED + 1, PANEL_BANKED = PANEL_BANK + 5,
        PANEL_SEGMENT = PANEL_BANKED + 5, PANEL_UNDONE = PANEL_SEGMENT + 5, PANEL_CAPPED = PANEL_UNDONE + 5, PANEL_UNCAPPED = PANEL_CAPPED + 5,
        QUICK_OPEN = PANEL_UNCAPPED + 1, QUICK_CLICKED = QUICK_OPEN + 3, QUICK_READ = QUICK_CLICKED + 4, QUICK_UNDO = QUICK_READ + 4,
        QUICK_UNDO_READ = QUICK_UNDO + 4, QUICK_UNDONE = QUICK_UNDO_READ + 4,
        PANEL_SURV = QUICK_UNDONE + 1, PANEL_SURV_OPEN = PANEL_SURV + 3,
        PANEL_SURV_SHOWN = PANEL_SURV_OPEN + 4, PANEL_SURV_KEPT = PANEL_SURV_SHOWN + 4, BLOCK_MOVE_3 = PANEL_SURV_KEPT + 2,
        BLOCK_PLACE_3 = BLOCK_MOVE_3 + 4, BLOCK_CHAIN = BLOCK_PLACE_3 + 6, DRAG_AIM = BLOCK_CHAIN + 1, DRAG_PRESS = DRAG_AIM + 4,
        DRAG_RELEASE = DRAG_PRESS + DRAG_TURN_TICKS + 2, DRAG_CHECK = DRAG_RELEASE + 6, DRAG_UNDONE = DRAG_CHECK + 6, PANEL_BACK = DRAG_UNDONE + 1,
        BLOCK_BREAK = PANEL_BACK + 4, BLOCK_JOINED = BLOCK_BREAK + 6, BLOCK_UNDONE = BLOCK_JOINED + 6,
        BLOCK_REDONE = BLOCK_UNDONE + 6, BLOCK_GONE = BLOCK_REDONE + 6;
    /*
     * The node panel: opened on the first point as the node key does, it shows the node (a Line, smooth stone, kind
     * free in creative); a change (stone bricks, 10 wide) applies at once: every piece of its ramps is textured stone
     * bricks, the client has that texture, and the panel shows the new width.
     */
    private static final String PANEL_TEXTURE = "minecraft:block/stone_bricks";
    private static final double PANEL_WIDTH = 10;
    private static boolean panelOk;
    /** The settings screen leg: a bank, a nudge up (blocks) and a segment's arc bend; the y before the nudge. */
    private static final double PANEL_BANK_DEGREES = 20, NUDGE = 0.5, PANEL_BEND = 0.3;
    private static double yBeforeNudge;
    /** Damage resistance during the survival panel leg (seconds); cleared at its end. */
    private static final int SURVIVAL_GUARD_SECONDS = 10;
    /** The first point this high above the player; points this far apart along +X; the build distance used. */
    private static final int BLOCK_UP = 20, BLOCK_APART = 24, BUILD_DISTANCE = 6;
    /** A point must land this close to where Placement says (the eye height the server uses may differ a little). */
    private static final double POINT_NEAR = 0.75;
    /** The player's eye above their feet while flying upright. */
    private static final double EYE = 1.62;
    /** Line Ramp Nodes given for the leg. */
    private static final int NODES_GIVEN = 8;
    private static boolean blockOk;
    /** The first-point builder hint check (blocks leg, before the first point), folded into blockOk when it's set. */
    private static boolean hintsOk;
    /** A stone block to stand on west of the first point (the survival leg; the zone supports are laid out from it). */
    private static net.minecraft.core.BlockPos support1;
    /** Where the player's eye is for each placement, and the points that landed (ids, in order). */
    private static net.martipops.surf.core.V3 eye1;
    private static final long[] placed = new long[3];

    /** How many Line Ramp Nodes the player holds. */
    private static int held(LocalPlayer p) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var st = inv.getItem(i);
            if (st.getItem() instanceof net.martipops.surf.NodeItem ni && ni.kind() == net.martipops.surf.core.gen.Node.Kind.LINE) n += st.getCount();
        }
        return n;
    }

    private static String trimmed(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    /** Where the i-th point should land: the build distance east of that placement's eye, snapped. */
    private static net.martipops.surf.core.V3 expected(int i) {
        var eye = eye1.add(new net.martipops.surf.core.V3(i * BLOCK_APART, 0, 0));
        return net.martipops.surf.core.gen.Placement.snapToGrid(eye.add(new net.martipops.surf.core.V3(BUILD_DISTANCE, 0, 0)));
    }

    /** The point build view has nearest to where the i-th should be, or null. */
    private static BuildView.Point pointNear(int i) {
        BuildView.Point best = null;
        for (BuildView.Point pt : BuildView.points()) {
            if (pt.at().sub(expected(i)).length() < POINT_NEAR) best = pt;
        }
        return best;
    }

    /** How far a ridge's middle sample is from its chord, in plan (blocks). */
    private static double offChord(List<V3> ridge) {
        if (ridge.size() < 3) return 0;
        V3 a = ridge.get(0).withY(0), b = ridge.get(ridge.size() - 1).withY(0), m = ridge.get(ridge.size() / 2).withY(0);
        V3 dir = b.sub(a).normalized();
        V3 rel = m.sub(a);
        return rel.sub(dir.mul(rel.dot(dir))).length();
    }

    /** Build view's segment from one point to another, or null. */
    private static BuildView.Segment segmentBetween(long from, long to) {
        for (BuildView.Segment s : BuildView.segments()) if (s.from() == from && s.to() == to) return s;
        return null;
    }

    private static boolean linkedInView(long a, long b) {
        long[] l = BuildView.links();
        for (int i = 0; i + 1 < l.length; i += 2) if (l[i] == a && l[i + 1] == b) return true;
        return false;
    }

    /** Stands the player (flying) so their eye is at the i-th placement spot, looking east along +X. */
    private static void standFor(LocalPlayer p, int i) {
        var e = eye1.add(new net.martipops.surf.core.V3(i * BLOCK_APART, 0, 0));
        p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f -90 0", e.x, e.y - EYE, e.z));
    }

    /** Whether hotbar slot 1 holds our item of this name (the server's item replace has arrived). */
    private static boolean holding(LocalPlayer p, String name) {
        var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.getInventory().getItem(1).getItem());
        return id.getNamespace().equals(net.martipops.surf.SurfMod.ID) && id.getPath().equals(name);
    }

    /** Whether the player stands over this support (the server's tp to it has arrived). */
    private static boolean near(LocalPlayer p, net.minecraft.core.BlockPos support) {
        return p.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(support)) < NEAR_SUPPORT;
    }

    /** Blocks from a support's centre that count as standing at it (the tp puts the player 1.5 away). */
    private static final double NEAR_SUPPORT = 3;

    /** Right-click the top of a block with what's in hotbar slot 1 (the zone blocks are still blocks). */
    private static void clickTop(Minecraft mc, LocalPlayer p, net.minecraft.core.BlockPos support) {
        p.getInventory().setSelectedSlot(1);
        var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(support).add(0, 0.5, 0),
            net.minecraft.core.Direction.UP, support, false);
        var r = mc.gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
        log("blocks: placed on %s: %s", support.toShortString(), r);
    }

    /** Right-click with the node item at nothing (as a player places a point in the air). */
    private static void placeInAir(Minecraft mc, LocalPlayer p, int i) {
        p.getInventory().setSelectedSlot(1);
        var r = mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        log("blocks: point %d placed in the air: %s", i + 1, r);
    }

    /**
     * The builder leg's waits on the server (a busy one answers late): each point is placed with the node items in
     * hand at its spot (the server's item replace and tp arrived), the second once the first is in view, and the check
     * once both are, linked, with the ramp's pieces. On fixed ticks, under load, "1 of 2 points" and no ramp. A wait
     * that never ends still fails its check.
     */
    private static void blockWaits(LocalPlayer p) {
        if (ticks == BLOCK_PLACE_1 - 1) holdUntil("line nodes in hand at the first spot", () -> holding(p, LINE_NODE) && atStand(p, 0));
        if (ticks == BLOCK_PLACE_2 - 1) holdUntil("the first point, and the second spot", () -> pointNear(0) != null && atStand(p, 1));
        if (ticks == BLOCK_FORMED - 1) {
            holdUntil("both points linked, with the ramp", () -> {
                BuildView.Point a = pointNear(0), b = pointNear(1);
                return a != null && b != null && linkedInView(a.id(), b.id()) && !generated().isEmpty();
            });
        }
    }

    /** The line node item's name. */
    private static final String LINE_NODE = "line_node";

    /** Whether the player stands where standFor(p, i) sends them (its tp arrived). */
    private static boolean atStand(LocalPlayer p, int i) {
        var e = eye1.add(new net.martipops.surf.core.V3(i * BLOCK_APART, 0, 0));
        return p.position().distanceTo(new net.minecraft.world.phys.Vec3(e.x, e.y - EYE, e.z)) < AT_STAND;
    }

    /** Blocks from a standFor spot that count as there. */
    private static final double AT_STAND = 0.5;

    private static void blockCheck(Minecraft mc, LocalPlayer p) {
        blockWaits(p);
        if (ticks == BLOCK_AT) {
            log("schedule: builder leg %d to %d, zones to %d, tool from %d, main flow at %d", BLOCK_AT, BLOCK_GONE, ZONE_GONE, START - 30, START);
            var base = p.blockPosition().above(BLOCK_UP);
            // Eye on a block's middle and half-way up it, so the snapped points are clear of the grid's edges.
            eye1 = new net.martipops.surf.core.V3(base.getX() + 0.5, base.getY() + 0.5, base.getZ() + 0.5);
            support1 = base.west(BUILD_DISTANCE).below(2);
            p.getAbilities().flying = true;
            p.connection.sendCommand("setblock " + support1.getX() + " " + support1.getY() + " " + support1.getZ() + " stone");
            // Exactly NODES_GIVEN line nodes in the whole inventory (held() counts every slot): a dev server's world keeps
            // the player's inventory between runs, with whatever an earlier run left in other slots.
            p.connection.sendCommand("clear @s mcsurf:line_node");
            p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:line_node " + NODES_GIVEN);
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.DISTANCE,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, BUILD_DISTANCE));
            standFor(p, 0);
        }
        if (ticks == BLOCK_PLACE_1) {
            // A line node in hand, before the first point: the first-use hint says how to place one (or, with a point
            // already in view, how to form a ramp; the crosshair isn't on anything yet). The node goes in hand first,
            // as placeInAir does.
            p.getInventory().setSelectedSlot(1);
            var hint = Hints.buildHint(mc);
            var want = BuildView.points().isEmpty() ? Hints.Hint.FIRST_POINT : Hints.Hint.SECOND_POINT;
            boolean hintOk = BuildView.points().size() > 1 || hint == want;
            hintsOk = hintOk;
            log("blocks: holding a line node with %d point(s) in view, the builder hint is %s (%s wanted) (%s)", BuildView.points().size(),
                hint, want, hintOk ? "ok" : "WRONG");
            placeInAir(mc, p, 0);
        }
        if (ticks == BLOCK_MOVE) standFor(p, 1);
        if (ticks == BLOCK_PLACE_2) placeInAir(mc, p, 1);
        if (ticks == BLOCK_FORMED) {
            int pieces = generated().size();
            int landed = 0;
            boolean noBlocks = true;
            for (int i = 0; i < 2; i++) {
                BuildView.Point pt = pointNear(i);
                placed[i] = pt == null ? net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE : pt.id();
                if (pt == null) continue;
                landed++;
                noBlocks &= mc.level.getBlockState(net.minecraft.core.BlockPos.containing(pt.at().x, pt.at().y, pt.at().z)).isAir();
            }
            boolean linked = landed == 2 && linkedInView(placed[0], placed[1]);
            boolean kept = held(p) == NODES_GIVEN;
            blockOk = linked && noBlocks && kept && pieces > 0 && hintsOk;
            log("blocks: %d of 2 points where placed (in the air, %d blocks ahead), linked %s, no blocks there %s, creative kept its %d items %s,"
                + " %d ramp piece(s) (%s)", landed, BUILD_DISTANCE, linked ? "yes" : "NO", noBlocks ? "yes" : "NO", NODES_GIVEN,
                kept ? "yes" : "NO", pieces, blockOk ? "ok" : "WRONG");
            // The three recipes are loaded (single player reads the server's recipe manager; multiplayer can't, says so).
            var server = mc.getSingleplayerServer();
            if (server != null) {
                long recipes = java.util.Arrays.stream(net.martipops.surf.core.gen.Node.Kind.values()).filter(k -> server.getRecipeManager().byKey(
                    net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
                        net.minecraft.resources.Identifier.fromNamespaceAndPath(net.martipops.surf.SurfMod.ID, net.martipops.surf.NodeBlock.name(k))))
                    .isPresent()).count();
                boolean all = recipes == net.martipops.surf.core.gen.Node.Kind.values().length;
                blockOk &= all;
                log("blocks: %d of %d node recipes loaded (%s)", recipes, net.martipops.surf.core.gen.Node.Kind.values().length, all ? "ok" : "MISSING");
            } else {
                log("blocks: multiplayer, the server's recipes can't be read here: recipes checked in single player");
            }
        }
        if (ticks == PANEL_TP) standFor(p, 0);
        if (ticks == PANEL_OPEN) NodeScreen.query(placed[0]);
        if (ticks == PANEL_SHOWN) {
            var i = NodeScreen.shown();
            panelOk = i != null && i.kind() == net.martipops.surf.core.gen.Node.Kind.LINE.ordinal()
                && net.martipops.surf.core.gen.Palette.DEFAULT_BLOCK.equals(i.texture()) && !i.kindLocked();
            log("panel: %s", i == null ? "NOT open" : String.format(Locale.ROOT, "open on node %d, kind %d, %s wide, %s, kind %s (%s)", i.id(), i.kind(),
                i.width(), i.texture(), i.kindLocked() ? "locked" : "free", panelOk ? "ok" : "WRONG"));
            // Singleplayer: the gen leg registered a ramp shape, so the panel offers it, and it's picked with the rest.
            boolean sp = mc.getSingleplayerServer() != null;
            if (sp) {
                boolean offered = i != null && i.shapes().contains(GEN_SHAPE);
                panelOk &= offered;
                log("panel: shapes offered %s (%s)", i == null ? "-" : i.shapes(), offered ? "ok" : "WRONG");
            }
            if (i != null) {
                NodeScreen.send(new net.martipops.surf.net.SurfNet.NodeInfo(i.id(), i.kind(), PANEL_WIDTH, i.height(), i.curvature(), i.sides(),
                    PANEL_TEXTURE, i.kindLocked(), "", sp ? GEN_SHAPE : i.shape(), i.shapes(), i.x(), i.y(), i.z(), i.bank(), i.bias(), i.segments(),
                    i.joint(), i.throughOptions(), i.carriesOn(), i.end(), i.profile()));
            }
        }
        if (ticks == PANEL_APPLIED) {
            String material = net.martipops.surf.core.gen.Palette.material(PANEL_TEXTURE);
            int pieces = 0, textured = 0;
            for (net.martipops.surf.core.Brush b : SurfClient.brushes().all()) {
                if (b.group != net.martipops.surf.server.Generators.GROUP) continue;
                pieces++;
                boolean all = b.textured();
                for (int s = 0; all && s < b.sides.length / 4; s++) all = material.equals(b.sideTexture(s).material());
                if (all) textured++;
            }
            var i = NodeScreen.shown();
            boolean loaded = MapTextures.texture(material) != null;
            boolean applied = pieces > 0 && textured == pieces && loaded && i != null && i.width() == PANEL_WIDTH;
            panelOk &= applied;
            log("panel: stone bricks, %s wide: %d of %d pieces textured, texture %s, panel shows %s wide (%s)", trimmed(PANEL_WIDTH), textured, pieces,
                loaded ? "loaded" : "NOT loaded", i == null ? "-" : trimmed(i.width()), applied ? "ok" : "WRONG");
            if (mc.getSingleplayerServer() != null) {
                // The shaped LINE is cut into about a piece a block (a plain line is one).
                boolean shaped = i != null && GEN_SHAPE.equals(i.shape()) && pieces > 1;
                panelOk &= shaped;
                log("panel: shape %s, %d pieces (%s)", i == null ? "-" : i.shape(), pieces, shaped ? "ok" : "WRONG");
            }
            shot(mc, "panel");
        }
        // The settings screen's Point and Segment tabs: bank and a half-block nudge up in one edit (the shape back to
        // the kind's, so the link is a plain line again), then the link given its own arc, then undone with Z.
        if (ticks == PANEL_BANK) {
            NodeScreen.showTab(NodeScreen.Tab.POINT);
            var i = NodeScreen.shown();
            if (i != null) {
                yBeforeNudge = i.y();
                NodeScreen.send(new net.martipops.surf.net.SurfNet.NodeInfo(i.id(), i.kind(), i.width(), i.height(), i.curvature(), i.sides(), i.texture(),
                    i.kindLocked(), "", "", i.shapes(), i.x(), i.y() + NUDGE, i.z(), PANEL_BANK_DEGREES, i.bias(), i.segments(),
                    i.joint(), i.throughOptions(), i.carriesOn(), i.end(), i.profile()));
            }
        }
        if (ticks == PANEL_BANKED) {
            var i = NodeScreen.shown();
            var pt = BuildView.point(placed[0]);
            int pieces = generated().size();
            boolean ok = i != null && i.bank() == PANEL_BANK_DEGREES && Math.abs(i.y() - (yBeforeNudge + NUDGE)) < 1e-9 && pt != null
                && Math.abs(pt.at().y - (yBeforeNudge + NUDGE)) < 1e-4 && pieces == 1;
            panelOk &= ok;
            log("panel: bank %s and nudged up %s: screen shows bank %s at y %s, build view y %s, %d ramp piece(s) (%s)", trimmed(PANEL_BANK_DEGREES),
                trimmed(NUDGE), i == null ? "-" : trimmed(i.bank()), i == null ? "-" : trimmed(i.y()), pt == null ? "-" : trimmed(pt.at().y), pieces,
                ok ? "ok" : "WRONG");
            shot(mc, "panel-point");
            NodeScreen.showTab(NodeScreen.Tab.SEGMENT);
            NodeScreen.sendSegment(placed[0], new net.martipops.surf.net.SurfNet.SegmentInfo(placed[1], true,
                net.martipops.surf.core.gen.Node.Kind.ARC.ordinal(), PANEL_BEND, 0));
        }
        if (ticks == PANEL_SEGMENT) {
            var i = NodeScreen.shown();
            var s = i == null || i.segments().isEmpty() ? null : i.segments().get(0);
            int pieces = generated().size();
            boolean ok = s != null && s.to() == placed[1] && s.own() && s.curve() == net.martipops.surf.core.gen.Node.Kind.ARC.ordinal()
                && s.bend() == PANEL_BEND && pieces > 1;
            panelOk &= ok;
            log("panel: the segment to point %d given its own arc (bend %s): screen shows %s, %d ramp pieces (%s)", placed[1], trimmed(PANEL_BEND),
                s == null ? "no segment" : (s.own() ? "own " : "following ") + s.curve() + " " + trimmed(s.bend()), pieces, ok ? "ok" : "WRONG");
            shot(mc, "panel-segment");
            NodeScreen.showTab(NodeScreen.Tab.RAMP);
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.UNDO,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == PANEL_UNDONE) {
            int pieces = generated().size();
            boolean ok = pieces == 1;
            panelOk &= ok;
            log("panel: Z undid the segment's arc: %d ramp piece(s) (%s)", pieces, ok ? "ok" : "WRONG");
            // Joints (builder step 4): a point placed with a node item starts smooth; point 1 ends the chain, so a
            // pointed cap there adds its nose.
            var i = NodeScreen.shown();
            boolean smooth = i != null && i.joint().smooth() && i.end();
            panelOk &= smooth;
            log("panel: point 1 placed with a node item has a smooth joint and ends the chain: %s (%s)",
                i == null ? "no screen" : (i.joint().smooth() ? "smooth" : "CORNER") + (i.end() ? ", end" : ", NOT AN END"), smooth ? "ok" : "WRONG");
            if (i != null) {
                var j = i.joint();
                NodeScreen.showTab(NodeScreen.Tab.POINT);
                net.martipops.surf.Platform.toServer(i.edit().withJoint(new net.martipops.surf.net.SurfNet.JointInfo(j.smooth(), j.tension(), j.through(),
                    net.martipops.surf.core.gen.Node.Joint.Cap.POINTED.ordinal())));
            }
        }
        if (ticks == PANEL_CAPPED) {
            var i = NodeScreen.shown();
            int pieces = generated().size();
            boolean ok = i != null && i.joint().cap() == net.martipops.surf.core.gen.Node.Joint.Cap.POINTED.ordinal() && pieces == 2;
            panelOk &= ok;
            log("panel: a pointed cap on point 1: screen shows %s, %d ramp pieces (the ramp and its nose) (%s)",
                i == null ? "-" : net.martipops.surf.core.gen.Node.Joint.Cap.values()[i.joint().cap()], pieces, ok ? "ok" : "WRONG");
            shot(mc, "panel-joint");
            NodeScreen.showTab(NodeScreen.Tab.RAMP);
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.UNDO,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == PANEL_UNCAPPED) {
            int pieces = generated().size();
            boolean ok = pieces == 1;
            panelOk &= ok;
            log("panel: Z took the cap off: %d ramp piece(s) (%s)", pieces, ok ? "ok" : "WRONG");
        }
        // The radial quick menu on the first point: "Bigger" twice scales width and height together (the angle kept),
        // and one Z takes both back.
        if (ticks == QUICK_OPEN) {
            var i = NodeScreen.shown();
            quickWidth = i == null ? Double.NaN : i.width();
            quickHeight = i == null ? Double.NaN : i.height();
            QuickMenu.open(placed[0]);
        }
        if (ticks == QUICK_OPEN + 1) {
            boolean open = QuickMenu.shownOn() == placed[0];
            panelOk &= open;
            log("panel: quick menu open on the point: %s (%s)", open ? "yes" : "NO", open ? "ok" : "WRONG");
            shot(mc, "quick-menu");
            for (int k = 0; k < 2; k++) QuickMenu.choose(placed[0], net.martipops.surf.net.SurfNet.Build.SCALE, QuickMenu.SCALE_STEP);
        }
        if (ticks == QUICK_CLICKED) mc.setScreen(null);
        if (ticks == QUICK_READ || ticks == QUICK_UNDO_READ) NodeScreen.query(placed[0]);
        if (ticks == QUICK_UNDO) {
            var i = NodeScreen.shown();
            double f = (double) QuickMenu.SCALE_STEP * QuickMenu.SCALE_STEP;
            double want = quickWidth * f, wantH = quickHeight * f;
            boolean ok = i != null && Math.abs(i.width() - want) < SCALE_SAME && Math.abs(i.height() - wantH) < SCALE_SAME;
            panelOk &= ok;
            log("panel: quick menu \"Bigger\" twice: %s x %s, wanted %s x %s, the same angle (%s)", i == null ? "?" : trimmed(i.width()),
                i == null ? "?" : trimmed(i.height()), trimmed(want), trimmed(wantH), ok ? "ok" : "WRONG");
            mc.setScreen(null);
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.UNDO, net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == QUICK_UNDONE) {
            var i = NodeScreen.shown();
            boolean ok = i != null && Math.abs(i.width() - quickWidth) < SCALE_SAME && Math.abs(i.height() - quickHeight) < SCALE_SAME;
            panelOk &= ok;
            log("panel: one Z took both quick clicks back: %s x %s, wanted %s x %s (%s)", i == null ? "?" : trimmed(i.width()),
                i == null ? "?" : trimmed(i.height()), trimmed(quickWidth), trimmed(quickHeight), ok ? "ok" : "WRONG");
        }
        // In survival the same panel opens on the point, but its kind is the item it was placed with: a change is refused.
        if (ticks == PANEL_SURV) {
            mc.setScreen(null);
            // Onto the stone block first, then survival (20 blocks up: switched first, a fall could kill the player and
            // every later check with it); resistance for the leg in case the client falls a little before the teleport.
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f", support1.getX() + 0.5, support1.getY() + 1, support1.getZ() + 0.5));
            p.connection.sendCommand("effect give @s minecraft:resistance " + SURVIVAL_GUARD_SECONDS + " 4 true");
            p.connection.sendCommand("gamemode survival");
        }
        if (ticks == PANEL_SURV_OPEN) NodeScreen.query(placed[0]);
        if (ticks == PANEL_SURV_SHOWN) {
            var i = NodeScreen.shown();
            boolean locked = i != null && i.kindLocked();
            panelOk &= locked;
            log("panel: in survival %s (%s)", i == null ? "NOT open" : locked ? "open, kind locked to the item" : "open, kind NOT locked", locked ? "ok" : "WRONG");
            if (i != null) {
                NodeScreen.send(new net.martipops.surf.net.SurfNet.NodeInfo(i.id(), net.martipops.surf.core.gen.Node.Kind.ARC.ordinal(), i.width(),
                    i.height(), i.curvature(), i.sides(), i.texture(), i.kindLocked(), "", i.shape(), i.shapes(), i.x(), i.y(), i.z(), i.bank(),
                    i.bias(), i.segments(), i.joint(), i.throughOptions(), i.carriesOn(), i.end(), i.profile()));
            }
        }
        if (ticks == PANEL_SURV_KEPT) {
            var i = NodeScreen.shown();
            boolean kept = i != null && i.kind() == net.martipops.surf.core.gen.Node.Kind.LINE.ordinal();
            panelOk &= kept;
            log("panel: a survival kind change to arc %s (%s)", kept ? "was refused, still a line" : "WENT THROUGH", kept ? "ok" : "WRONG");
            mc.setScreen(null);
            p.connection.sendCommand("gamemode creative");
            p.connection.sendCommand("effect clear @s minecraft:resistance");
        }
        // The third point carries the chain on from the second (still the selected point).
        if (ticks == BLOCK_MOVE_3) {
            p.getAbilities().flying = true;
            standFor(p, 2);
        }
        if (ticks == BLOCK_PLACE_3 - 1) holdUntil("the third spot", () -> atStand(p, 2));
        if (ticks == BLOCK_PLACE_3) placeInAir(mc, p, 2);
        if (ticks == BLOCK_CHAIN) {
            BuildView.Point third = pointNear(2);
            placed[2] = third == null ? net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE : third.id();
            boolean ok = third != null && linkedInView(placed[1], placed[2]);
            blockOk &= ok;
            log("blocks: a third point carries the chain on from the selected one (%s)", ok ? "ok" : "WRONG");
        }
        if (ticks == DRAG_AIM) {
            var s = segmentBetween(placed[1], placed[2]);
            if (s != null) {
                V3 h = s.handle();
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f %.0f 0", h.x - DRAG_BACK, h.y - EYE, h.z, FACING_EAST));
            }
        }
        if (ticks == DRAG_PRESS) {
            int picked = BuildView.pickedHandle();
            var s = segmentBetween(placed[1], placed[2]);
            boolean onIt = picked >= 0 && s != null && BuildView.segments().get(picked) == s;
            log("blocks: crosshair on %s", onIt ? "the bend handle of the segment from point 2 to 3" : picked < 0 ? "NO handle" : "another handle");
            // The first-use hint for here is the bend one (before the drag starts, which retires it).
            var hint = Hints.buildHint(mc);
            boolean hintOk = !onIt || hint == Hints.Hint.BEND;
            blockOk &= hintOk;
            log("blocks: on the handle the builder hint is %s (BEND wanted) (%s)", hint, hintOk ? "ok" : "WRONG");
            var use = com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyUse.saveString());
            net.minecraft.client.KeyMapping.set(use, true);
            net.minecraft.client.KeyMapping.click(use);
        }
        if (ticks > DRAG_PRESS && ticks <= DRAG_PRESS + DRAG_TURN_TICKS) {
            p.setYRot(FACING_EAST + DRAG_TURN_DEGREES * (ticks - DRAG_PRESS) / DRAG_TURN_TICKS);
        }
        // Held as a player holds it: the game re-reads keys from the real mouse, so the self-test keeps it down.
        if (ticks > DRAG_PRESS && ticks < DRAG_RELEASE) {
            net.minecraft.client.KeyMapping.set(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyUse.saveString()), true);
        }
        if (ticks == DRAG_RELEASE) net.minecraft.client.KeyMapping.set(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyUse.saveString()), false);
        if (ticks == DRAG_CHECK) {
            var s = segmentBetween(placed[1], placed[2]);
            boolean noScreen = mc.screen == null;
            boolean ok = s != null && s.curve() == net.martipops.surf.core.gen.Node.Kind.ARC && s.bend() > DRAG_MIN_BEND && BuildView.dragging() < 0 && noScreen;
            blockOk &= ok;
            log("blocks: dragging the handle right bent the segment: %s, %s (%s)", s == null ? "no segment" : s.curve() + " " + trimmed(s.bend()),
                noScreen ? "no screen opened" : "a SCREEN OPENED (" + mc.screen + ")", ok ? "ok" : "WRONG");
            // Point 2 is smooth (placed from point 1), so the segment into it bends too, to meet the arc's direction.
            var before = segmentBetween(placed[0], placed[1]);
            double off = before == null ? 0 : offChord(before.ridge());
            boolean bent = off > DRAG_JOINT_MIN_OFF;
            blockOk &= bent;
            log("blocks: the smooth joint at point 2 bent the segment from point 1 to meet it: its middle %s off its chord (%s)", trimmed(off),
                bent ? "ok" : "WRONG");
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.UNDO,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == DRAG_UNDONE) {
            var s = segmentBetween(placed[1], placed[2]);
            boolean ok = s != null && s.curve() == net.martipops.surf.core.gen.Node.Kind.LINE;
            blockOk &= ok;
            log("blocks: one Z took the whole drag back: %s (%s)", s == null ? "no segment" : s.curve() + " " + trimmed(s.bend()), ok ? "ok" : "WRONG");
        }
        if (ticks == PANEL_BACK) {
            p.getAbilities().flying = true;
            p.getInventory().setSelectedSlot(1);
            // Four blocks west of the middle point, eye level with it, looking east: the crosshair is on it.
            var mid = BuildView.point(placed[1]);
            if (mid != null) {
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f -90 0", mid.at().x - 4, mid.at().y - EYE, mid.at().z));
            }
        }
        if (ticks == BLOCK_BREAK - 1) shot(mc, "textured-ramp");
        // Left-click (the attack key) on the middle point.
        if (ticks == BLOCK_BREAK) {
            var picked = BuildView.picked();
            log("blocks: crosshair on %s", picked == null ? "NO point" : picked.id() == placed[1] ? "the middle point" : "point " + picked.id());
            log("blocks: before the click: use key %s, using an item %s, build view %s, drag %d, screen %s", mc.options.keyUse.isDown() ? "DOWN" : "up",
                p.isUsingItem() ? "YES" : "no", BuildView.active() ? "on" : "OFF", BuildView.dragging(), mc.screen);
            net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyAttack.saveString()));
        }
        if (ticks == BLOCK_JOINED) {
            boolean gone = BuildView.point(placed[1]) == null;
            boolean joined = linkedInView(placed[0], placed[2]);
            boolean ok = gone && joined && generated().size() > 0;
            blockOk &= ok;
            log("blocks: left-click removed the middle point %s, its neighbours joined up %s (%s)", gone ? "yes" : "NO", joined ? "yes" : "NO", ok ? "ok" : "WRONG");
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.UNDO,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == BLOCK_UNDONE) {
            BuildView.Point back = pointNear(1);
            boolean ok = back != null && linkedInView(placed[0], back.id()) && linkedInView(back.id(), placed[2]) && !linkedInView(placed[0], placed[2]);
            blockOk &= ok;
            log("blocks: undo put the middle point back with both links (%s)", ok ? "ok" : "WRONG");
            if (back != null) placed[1] = back.id();
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.REDO,
                net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE, 0));
        }
        if (ticks == BLOCK_REDONE) {
            boolean ok = pointNear(1) == null && linkedInView(placed[0], placed[2]);
            blockOk &= ok;
            log("blocks: redo took it away again (%s)", ok ? "ok" : "WRONG");
            // The last point with a gap, then the first: nothing left.
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.REMOVE_GAP, placed[2], 0));
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.REMOVE, placed[0], 0));
        }
        if (ticks == BLOCK_GONE) {
            int pieces = generated().size();
            boolean gone = BuildView.points().isEmpty() && pieces == 0;
            blockOk &= gone;
            log("blocks: removed the rest: %d point(s), %d ramp piece(s) left (%s)", BuildView.points().size(), pieces, gone ? "ok" : "WRONG");
            p.connection.sendCommand("setblock " + support1.getX() + " " + support1.getY() + " " + support1.getZ() + " air");
            p.connection.sendCommand("surf clear");
        }
    }

    /*
     * Defaults for new ramps (the builder's sticky settings), after the builder leg leaves no points: the node key's
     * screen with nothing under the crosshair shows the defaults; set to 12 x 9, bank 10, stone bricks, then the quick
     * menu on them scales them (Bigger: 15 x 11.25, angles kept) and flips them (bank -10), and the HUD says so. A
     * point that starts a ramp takes them and the next one linked on copies it. Then the quick menu's ops on the
     * second point: Smaller, Next block, Flip (12 x 9, bank 10, the next block), Copy prev (back to the first's), the
     * whole ramp Bigger (both points 18.75 wide), Defaults (back to 15). The defaults go back as they were.
     */
    /** The ring stays open this many ticks after it opens, so its screenshot shows it. */
    private static final int DEF_SHOT_TICKS = 2;
    private static final int DEF_OPEN = BLOCK_GONE + 2, DEF_SHOWN = DEF_OPEN + 4, DEF_QUICK = DEF_SHOWN + 4, DEF_HUD = DEF_QUICK + DEF_SHOT_TICKS + 4,
        DEF_MOVE = DEF_HUD + 1, DEF_PLACE_1 = DEF_MOVE + 4, DEF_MOVE_2 = DEF_PLACE_1 + 2, DEF_PLACE_2 = DEF_MOVE_2 + 4, DEF_PLACED = DEF_PLACE_2 + 6,
        DEF_FIRST = DEF_PLACED + 4, DEF_SECOND = DEF_FIRST + 4, DEF_OPS = DEF_SECOND + 4, DEF_COPIED = DEF_OPS + 4, DEF_RAMP = DEF_COPIED + 4,
        DEF_APPLIED = DEF_RAMP + 4, PIPE_TUBE = DEF_APPLIED + 4, PIPE_TUBED = PIPE_TUBE + 6, PIPE_SHOT = PIPE_TUBED + 4, PIPE_REOPEN = PIPE_SHOT + 1,
        PIPE_HALF = PIPE_REOPEN + 4, PIPE_HALVED = PIPE_HALF + 4, PIPE_FINE = PIPE_HALVED + DEF_SHOT_TICKS, PIPE_REFUSED = PIPE_FINE + 5,
        PIPE_DRAWN = PIPE_REFUSED + 1, PIPE_DRAW = PIPE_DRAWN + 4, PIPE_V = PIPE_DRAW + 2, PIPE_V_SHOT = PIPE_V + DEF_SHOT_TICKS,
        PIPE_V_DONE = PIPE_V_SHOT + 1, PIPE_V_BUILT = PIPE_V_DONE + 4, DEF_TIDY = PIPE_V_BUILT + 1, DEF_END = DEF_TIDY + 4;
    private static final double DEF_WIDTH = 12, DEF_HEIGHT = 9, DEF_BANK = 10;
    /** How far a test flick moves from the ring's middle (GUI pixels): well past the dead zone. */
    private static final double SLICE_FLICK = 40;
    /** How far down (a share of SLICE_FLICK) a flick right goes to point at Flip side, 120 degrees round the ring. */
    private static final double FLIP_DOWN = 0.4;
    private static final String DEF_TEXTURE = "minecraft:block/stone_bricks";
    private static boolean defaultsOk = true;
    /** The defaults as the leg found them (put back at the end), the HUD's defaults line before, and the leg's two points. */
    private static net.martipops.surf.net.SurfNet.NodeInfo defaultsBefore;
    private static String defaultsLineBefore = "";
    private static final long[] defPoints = new long[2];

    /** These settings with another size, bank and block (the rest kept). */
    private static net.martipops.surf.net.SurfNet.NodeInfo resized(net.martipops.surf.net.SurfNet.NodeInfo i, double w, double h, double bank, String texture) {
        return new net.martipops.surf.net.SurfNet.NodeInfo(i.id(), i.kind(), w, h, i.curvature(), i.sides(), texture, i.kindLocked(), "", i.shape(),
            i.shapes(), i.x(), i.y(), i.z(), bank, i.bias(), i.segments(), i.joint(), i.throughOptions(), i.carriesOn(), i.end(), i.profile());
    }

    /** Whether the shown settings are this size, bank and block; logged as what. */
    private static boolean defShows(String what, double w, double h, double bank, String texture) {
        var i = NodeScreen.shown();
        boolean ok = i != null && Math.abs(i.width() - w) < SCALE_SAME && Math.abs(i.height() - h) < SCALE_SAME && Math.abs(i.bank() - bank) < SCALE_SAME
            && texture.equals(i.texture());
        defaultsOk &= ok;
        log("defaults: %s: %s, wanted %s x %s, bank %s, %s (%s)", what, i == null ? "NOT shown" : String.format(Locale.ROOT, "point %d %s x %s, bank %s, %s",
            i.id(), trimmed(i.width()), trimmed(i.height()), trimmed(i.bank()), i.texture()), trimmed(w), trimmed(h), trimmed(bank), texture, ok ? "ok" : "WRONG");
        return ok;
    }

    /**
     * Single player: the defaults saved in the world (read back from the file, as after a restart) have this width
     * and bank. Multiplayer can't see the server's files: said so, not checked.
     */
    private static void savedDefaults(Minecraft mc, LocalPlayer p, double width, double bank) {
        var server = mc.getSingleplayerServer();
        if (server == null) {
            log("defaults: multiplayer, the saved file is the server's: checked in single player");
            return;
        }
        var f = net.martipops.surf.server.Builder.defaultsFile(server, p.getUUID());
        var d = net.martipops.surf.server.Builder.loadDefaults(f);
        boolean ok = java.nio.file.Files.isRegularFile(f) && Math.abs(d.width() - width) < SCALE_SAME && Math.abs(d.bank() - bank) < SCALE_SAME;
        defaultsOk &= ok;
        log("defaults: saved in the world: %s wide, bank %s, wanted %s, %s (%s)", trimmed(d.width()), trimmed(d.bank()), trimmed(width), trimmed(bank),
            ok ? "ok" : "WRONG");
    }

    private static void defaultsCheck(Minecraft mc, LocalPlayer p) {
        if (ticks < DEF_OPEN || ticks > DEF_END || eye1 == null) return;
        long defs = net.martipops.surf.net.SurfNet.NodeInfo.DEFAULTS;
        int build = net.martipops.surf.net.SurfNet.Build.SCALE;
        double big = QuickMenu.SCALE_STEP, w2 = DEF_WIDTH * big, h2 = DEF_HEIGHT * big;
        String next = net.martipops.surf.core.gen.Palette.step(DEF_TEXTURE, 1);
        if (ticks == DEF_OPEN) {
            // Nothing under the crosshair, a node item in hand: the node key opens the defaults (as request() does).
            p.getInventory().setSelectedSlot(1);
            p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:line_node " + NODES_GIVEN);
            defaultsLineBefore = BuildView.defaults();
            NodeScreen.query(defs);
        }
        if (ticks == DEF_SHOWN) {
            var i = NodeScreen.shown();
            boolean ok = i != null && i.id() == defs && i.kindLocked() && i.segments().isEmpty();
            defaultsOk &= ok;
            log("defaults: the node key with no point shows the defaults %s (%s)", i == null ? "NOT open" : i.id() == defs ? "yes" : "NO, point " + i.id(),
                ok ? "ok" : "WRONG");
            defaultsBefore = i;
            if (i != null) NodeScreen.send(resized(i, DEF_WIDTH, DEF_HEIGHT, DEF_BANK, DEF_TEXTURE));
        }
        if (ticks == DEF_QUICK) {
            mc.setScreen(null);
            QuickMenu.open(defs);
            boolean open = QuickMenu.shownOn() == defs;
            defaultsOk &= open;
            log("defaults: the quick menu opens on them %s (%s)", open ? "yes" : "NO", open ? "ok" : "WRONG");
        }
        // The screenshot grabs the frame already drawn: a tick after the ring opens it's on screen.
        if (ticks == DEF_QUICK + 1) shot(mc, "quick-menu-defaults");
        if (ticks == DEF_QUICK + DEF_SHOT_TICKS) {
            // The radial pick is by direction (twelve slices): up is Bigger (0), down Smaller (6), right and a little
            // down Flip side (4); near the middle nothing. On the defaults a flick right at Copy prev (3, needs a
            // point) does nothing and the ring stays; a flick up applies Bigger and closes it, as letting go of the
            // key there does.
            boolean slices = QuickMenu.sliceAt(0, -SLICE_FLICK) == 0 && QuickMenu.sliceAt(0, SLICE_FLICK) == 6
                && QuickMenu.sliceAt(SLICE_FLICK, SLICE_FLICK * FLIP_DOWN) == 4 && QuickMenu.sliceAt(1, 1) == -1;
            boolean refused = !QuickMenu.flick(SLICE_FLICK, 0) && QuickMenu.shownOn() == defs;
            boolean flicked = QuickMenu.flick(0, -SLICE_FLICK) && QuickMenu.shownOn() == net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE;
            boolean ok = slices && refused && flicked;
            defaultsOk &= ok;
            log("defaults: slices by direction %s, a flick at a point-only slice refused %s, a flick up applied and closed %s (%s)",
                slices ? "yes" : "NO", refused ? "yes" : "NO", flicked ? "yes" : "NO", ok ? "ok" : "WRONG");
            QuickMenu.choose(defs, net.martipops.surf.net.SurfNet.Build.FLIP, 0);
        }
        if (ticks == DEF_HUD) {
            mc.setScreen(null);
            String line = BuildView.defaults();
            boolean shown = BuildView.hudLines().stream().anyMatch(l -> l.contains(line));
            boolean ok = !line.equals(defaultsLineBefore) && line.startsWith(trimmed(w2) + " x ") && line.contains("bank -10") && shown;
            defaultsOk &= ok;
            log("defaults: after Bigger and Flip the HUD says \"%s\" (was \"%s\"), on screen %s (%s)", line, defaultsLineBefore, shown ? "yes" : "NO",
                ok ? "ok" : "WRONG");
            savedDefaults(mc, p, w2, -DEF_BANK);
        }
        if (ticks == DEF_MOVE) standFor(p, 0);
        if (ticks == DEF_PLACE_1 - 1) holdUntil("the defaults leg's first spot", () -> atStand(p, 0));
        if (ticks == DEF_PLACE_1) placeInAir(mc, p, 0);
        if (ticks == DEF_MOVE_2) standFor(p, 1);
        if (ticks == DEF_PLACE_2 - 1) holdUntil("the defaults leg's second spot", () -> atStand(p, 1));
        if (ticks == DEF_PLACE_2) placeInAir(mc, p, 1);
        if (ticks == DEF_PLACED) {
            for (int k = 0; k < 2; k++) {
                BuildView.Point pt = pointNear(k);
                defPoints[k] = pt == null ? net.martipops.surf.net.SurfNet.NodeInfo.NO_NODE : pt.id();
            }
            boolean linked = linkedInView(defPoints[0], defPoints[1]);
            defaultsOk &= linked;
            log("defaults: two points placed, linked %s (%s)", linked ? "yes" : "NO", linked ? "ok" : "WRONG");
            NodeScreen.query(defPoints[0]);
        }
        if (ticks == DEF_FIRST) {
            defShows("the point that starts the ramp takes the defaults", w2, h2, -DEF_BANK, DEF_TEXTURE);
            NodeScreen.query(defPoints[1]);
        }
        if (ticks == DEF_SECOND) {
            defShows("the next point copies the one before", w2, h2, -DEF_BANK, DEF_TEXTURE);
            mc.setScreen(null);
            QuickMenu.choose(defPoints[1], build, 1 / QuickMenu.SCALE_STEP);
            QuickMenu.choose(defPoints[1], net.martipops.surf.net.SurfNet.Build.BLOCK, 1);
            QuickMenu.choose(defPoints[1], net.martipops.surf.net.SurfNet.Build.FLIP, 0);
            NodeScreen.query(defPoints[1]);
        }
        if (ticks == DEF_OPS) {
            defShows("quick Smaller, Next block, Flip side", DEF_WIDTH, DEF_HEIGHT, DEF_BANK, next);
            mc.setScreen(null);
            QuickMenu.choose(defPoints[1], net.martipops.surf.net.SurfNet.Build.COPY_PREVIOUS, 0);
            NodeScreen.query(defPoints[1]);
        }
        if (ticks == DEF_COPIED) {
            defShows("quick Copy prev", w2, h2, -DEF_BANK, DEF_TEXTURE);
            mc.setScreen(null);
            QuickMenu.choose(defPoints[1], net.martipops.surf.net.SurfNet.Build.SCALE_RAMP, QuickMenu.SCALE_STEP);
            NodeScreen.query(defPoints[0]);
        }
        if (ticks == DEF_RAMP) {
            defShows("the whole ramp Bigger (the other point too)", w2 * big, h2 * big, -DEF_BANK, DEF_TEXTURE);
            mc.setScreen(null);
            QuickMenu.choose(defPoints[0], net.martipops.surf.net.SurfNet.Build.APPLY_DEFAULTS, 0);
            NodeScreen.query(defPoints[0]);
        }
        if (ticks == DEF_APPLIED) {
            defShows("quick Defaults", w2, h2, -DEF_BANK, DEF_TEXTURE);
            mc.setScreen(null);
        }
        pipeCheck(mc, p);
        if (ticks == DEF_TIDY) {
            mc.setScreen(null);
            // Tidy up: the points go, and the defaults are put back for the legs after.
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.REMOVE_GAP, defPoints[1], 0));
            net.martipops.surf.Platform.toServer(new net.martipops.surf.net.SurfNet.Build(net.martipops.surf.net.SurfNet.Build.REMOVE, defPoints[0], 0));
            if (defaultsBefore != null) NodeScreen.send(defaultsBefore);
        }
        if (ticks == DEF_END) {
            boolean gone = BuildView.points().isEmpty(), back = BuildView.defaults().equals(defaultsLineBefore);
            defaultsOk &= gone && back;
            log("defaults: points removed %s, defaults back to \"%s\" %s (%s)", gone ? "yes" : "NO", BuildView.defaults(), back ? "yes" : "NO",
                gone && back ? "ok" : "WRONG");
            if (defaultsBefore != null) savedDefaults(mc, p, defaultsBefore.width(), defaultsBefore.bank());
        }
    }

    /*
     * Pipes (docs/shapes-plan.md), on the defaults leg's two points: the quick menu's Profile makes the first a tube.
     * The settings screen must show a tube, the client must get its panels, and its inside must be open round the
     * axis with walls above and below it (a picture from inside). Then the settings screen makes it a half-pipe with
     * a 2-block wall, which the screen must show back.
     */
    private static boolean pipesOk = true;
    private static int pipeBrushesBefore;
    /**
     * The half-pipe's wall (blocks); how near the tube's walls must be to half its height above and below the axis
     * (the panels' chords sit about 0.05 inside the ellipse, the -10 degree turn moves the ray's hit about 0.05).
     */
    private static final double PIPE_WALL = 2, PIPE_NEAR = 0.25;

    private static void pipeCheck(Minecraft mc, LocalPlayer p) {
        if (ticks < PIPE_TUBE || ticks >= DEF_TIDY) return;
        var tube = net.martipops.surf.core.gen.Profile.Type.TUBE;
        if (ticks == PIPE_TUBE) {
            pipeBrushesBefore = SurfClient.brushes().size();
            QuickMenu.choose(defPoints[0], net.martipops.surf.net.SurfNet.Build.PROFILE, 0);
            NodeScreen.query(defPoints[0]);
        }
        if (ticks == PIPE_TUBED) {
            var i = NodeScreen.shown();
            boolean isTube = i != null && i.id() == defPoints[0] && i.profile().profile().type() == tube;
            int added = SurfClient.brushes().size() - pipeBrushesBefore;
            boolean panels = added >= 2 * net.martipops.surf.core.gen.Profile.DEFAULT_PANELS;
            // The axis halfway along: open, with the roof and the floor half the tube's height away.
            BuildView.Point a = null, b = null;
            for (BuildView.Point pt : BuildView.points()) {
                if (pt.id() == defPoints[0]) a = pt;
                if (pt.id() == defPoints[1]) b = pt;
            }
            // Halfway along, the height is halfway between the two points': the first has the defaults back (h2),
            // the second is still a whole-ramp Bigger up (h2 x SCALE_STEP).
            double h2 = DEF_HEIGHT * QuickMenu.SCALE_STEP, half = (h2 + h2 * QuickMenu.SCALE_STEP) / 2 / 2;
            double up = -1, down = -1;
            if (a != null && b != null) {
                net.martipops.surf.core.V3 mid = a.at().add(b.at()).mul(0.5);
                up = SurfClient.brushes().raycastDistance(mid, new net.martipops.surf.core.V3(0, 1, 0), 2 * half + PIPE_WALL);
                down = SurfClient.brushes().raycastDistance(mid, new net.martipops.surf.core.V3(0, -1, 0), 2 * half + PIPE_WALL);
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f -90 0", mid.x, mid.y - EYE, mid.z));
            }
            // The screen closed, so the picture is of the tube from inside.
            mc.setScreen(null);
            boolean inside = Math.abs(up - half) < PIPE_NEAR && Math.abs(down - half) < PIPE_NEAR;
            boolean ok = isTube && panels && inside;
            pipesOk &= ok;
            log("pipes: quick Profile made a tube %s, %d brushes added (at least %d), from the axis the roof %.2f and floor %.2f away (half the"
                + " height %.2f) (%s)", isTube ? "yes" : "NO", added, 2 * net.martipops.surf.core.gen.Profile.DEFAULT_PANELS, up, down, half,
                ok ? "ok" : "WRONG");
        }
        if (ticks == PIPE_SHOT) shot(mc, "tube-inside");
        if (ticks == PIPE_REOPEN) NodeScreen.query(defPoints[0]);
        // The server's answers wait to arrive (a slow machine, software GL), not a fixed number of ticks.
        if (ticks == PIPE_HALF - 1) holdUntil("the reopened settings screen", () -> NodeScreen.shown() != null);
        if (ticks == PIPE_HALVED - 1) {
            holdUntil("the half-pipe on the settings screen", () -> {
                var i = NodeScreen.shown();
                return i != null && i.profile().profile().type() == net.martipops.surf.core.gen.Profile.Type.HALF_PIPE;
            });
        }
        if (ticks == PIPE_HALF) {
            var i = NodeScreen.shown();
            if (i != null) {
                var half = net.martipops.surf.core.gen.Profile.RAMP.withType(net.martipops.surf.core.gen.Profile.Type.HALF_PIPE).withWall(PIPE_WALL);
                NodeScreen.send(i.withProfile(net.martipops.surf.net.SurfNet.ProfileInfo.of(half)));
            }
        }
        if (ticks == PIPE_HALVED) {
            var i = NodeScreen.shown();
            var prof = i == null ? null : i.profile().profile();
            boolean ok = prof != null && prof.type() == net.martipops.surf.core.gen.Profile.Type.HALF_PIPE && Math.abs(prof.wall() - PIPE_WALL) < SCALE_SAME;
            pipesOk &= ok;
            log("pipes: the settings screen made it %s (a half-pipe, wall %s wanted) (%s)", prof == null ? "NOTHING" : prof.typeName() + ", wall "
                + trimmed(prof.wall()), trimmed(PIPE_WALL), ok ? "ok" : "WRONG");
        }
        // The screen with the half-pipe's rows and picture, a tick after it's drawn.
        if (ticks == PIPE_HALVED + 1) shot(mc, "half-pipe-settings");
        // Past the budget (the shapes review): the half-pipe's link cut into the most pieces a segment takes is more
        // brushes than a link may have. The server must refuse it before making anything, and the screen must show the
        // link as it still is (its pieces unchanged) with the reason.
        if (ticks == PIPE_FINE) {
            var i = NodeScreen.shown();
            var s = i == null || i.segments().isEmpty() ? null : i.segments().get(0);
            pipeBrushesBefore = SurfClient.brushes().size();
            pipePiecesBefore = s == null ? -1 : s.pieces();
            if (s != null) NodeScreen.sendSegment(i.id(), new net.martipops.surf.net.SurfNet.SegmentInfo(s.to(), true, s.curve(), s.bend(),
                net.martipops.surf.core.gen.Node.MAX_SEGMENTS));
        }
        if (ticks == PIPE_REFUSED) {
            var i = NodeScreen.shown();
            var s = i == null || i.segments().isEmpty() ? null : i.segments().get(0);
            String note = i == null ? "" : i.note();
            boolean kept = s != null && s.pieces() == pipePiecesBefore, told = note.startsWith(PIPE_TOO_FINE);
            boolean same = SurfClient.brushes().size() == pipeBrushesBefore;
            boolean ok = kept && told && same;
            pipesOk &= ok;
            log("pipes: %d pieces on the half-pipe's link %s, the screen shows %s pieces (%d before) with \"%s\", brushes %d -> %d (%s)",
                net.martipops.surf.core.gen.Node.MAX_SEGMENTS, told ? "was refused" : "was NOT refused", s == null ? "?" : s.pieces(),
                pipePiecesBefore, note, pipeBrushesBefore, SurfClient.brushes().size(), ok ? "ok" : "WRONG");
        }
        drawnSectionCheck();
    }

    /*
     * The section screen: the half-pipe made drawn (a circle to start), its Section row opens the screen, the V preset
     * and Done: the server must keep the V as the point's section (one change), and the screen goes back to the
     * point's. A picture of the screen with the V.
     */
    private static void drawnSectionCheck() {
        var drawn = net.martipops.surf.core.gen.Profile.Type.DRAWN;
        var v = net.martipops.surf.core.gen.SectionDraft.Preset.V.section();
        if (ticks == PIPE_DRAWN) {
            var i = NodeScreen.shown();
            if (i != null) NodeScreen.send(i.withProfile(net.martipops.surf.net.SurfNet.ProfileInfo.of(i.profile().profile().withType(drawn))));
        }
        if (ticks == PIPE_DRAW - 1) {
            holdUntil("the drawn point on the settings screen", () -> {
                var i = NodeScreen.shown();
                return i != null && i.profile().profile().type() == drawn;
            });
        }
        if (ticks == PIPE_DRAW) NodeScreen.drawSection();
        if (ticks == PIPE_V) {
            boolean opened = SectionScreen.shown() != null;
            SectionScreen.preset(net.martipops.surf.core.gen.SectionDraft.Preset.V);
            boolean taken = v.equals(SectionScreen.shown());
            pipesOk &= opened && taken;
            log("pipes: the Section row opened the section screen %s, the V preset taken %s (%s)", opened ? "yes" : "NO", taken ? "yes" : "NO",
                opened && taken ? "ok" : "WRONG");
        }
        if (ticks == PIPE_V_SHOT) shot(Minecraft.getInstance(), "section-screen");
        if (ticks == PIPE_V_DONE) SectionScreen.finish();
        if (ticks == PIPE_V_BUILT - 1) {
            holdUntil("the V on the settings screen", () -> {
                var i = NodeScreen.shown();
                return i != null && v.equals(i.profile().profile().section());
            });
        }
        if (ticks == PIPE_V_BUILT) {
            var i = NodeScreen.shown();
            var prof = i == null ? null : i.profile().profile();
            boolean back = i != null, kept = prof != null && v.equals(prof.section()), quiet = i != null && i.note().isEmpty();
            boolean ok = back && kept && quiet;
            pipesOk &= ok;
            log("pipes: Done went back to the point's screen %s, its section the V %s, no refusal %s (\"%s\") (%s)", back ? "yes" : "NO",
                kept ? "yes" : "NO: " + (prof == null ? "nothing" : prof.section()), quiet ? "yes" : "NO", i == null ? "" : i.note(), ok ? "ok" : "WRONG");
        }
    }

    /** The link's pieces before the over-budget edit; how its refusal starts (Generators.overBudget). */
    private static int pipePiecesBefore;
    private static final String PIPE_TOO_FINE = "Too fine";

    /*
     * Zone blocks: a Start, a Checkpoint, a Finish and a Reset Zone placed by right-clicking supports (as a player
     * does) must each make their zone over the block: a start, the next checkpoint number, an end, and a teleport that
     * sends you to the start. Breaking them must take every one away. After the blocks check, before the tool check.
     */
    private static final net.martipops.surf.ZoneBlock.Kind[] ZONE_ORDER = {net.martipops.surf.ZoneBlock.Kind.START,
        net.martipops.surf.ZoneBlock.Kind.CHECKPOINT, net.martipops.surf.ZoneBlock.Kind.FINISH, net.martipops.surf.ZoneBlock.Kind.RESET};
    private static final net.martipops.surf.core.Zone.Kind[] ZONE_KINDS = {net.martipops.surf.core.Zone.Kind.START,
        net.martipops.surf.core.Zone.Kind.CHECKPOINT, net.martipops.surf.core.Zone.Kind.END, net.martipops.surf.core.Zone.Kind.TELEPORT};
    /** Supports this far south of the first node support, this far apart along +X (zone boxes don't touch). */
    /* A click waits ZONE_CLICK ticks after the teleport, so the server has the player in reach. */
    private static final int ZONE_SOUTH = 12, ZONE_APART = 8, ZONE_STEP = 6, ZONE_CLICK = 4, ZONE_SETTLE = 4;
    /** How many zone blocks the leg places (ZONE_ORDER's length, as a constant: START is worked out from these ticks). */
    private static final int ZONE_COUNT = 4;
    private static final int ZONE_AT = DEF_END + 2, ZONE_FIRST = ZONE_AT + 2, ZONE_CHECK = ZONE_FIRST + ZONE_COUNT * ZONE_STEP + ZONE_SETTLE,
        ZONE_OPEN = ZONE_CHECK + 1, ZONE_SHOWN = ZONE_OPEN + 4, ZONE_EDITED = ZONE_SHOWN + 5, ZONE_AIR = ZONE_EDITED + 3,
        ZONE_AIR_CHECK = ZONE_AIR + 5, ZONE_AIM = ZONE_AIR_CHECK + 1, ZONE_REMOVE_CLICK = ZONE_AIM + 4, ZONE_BREAK = ZONE_REMOVE_CLICK + 4,
        ZONE_GONE = ZONE_BREAK + 5;
    /** The zone screen leg gives the checkpoint this box (x, height, z), a number this far past its own, and this facing. */
    private static final double ZONE_EDIT_X = 3, ZONE_EDIT_HEIGHT = 6;
    private static final int ZONE_EDIT_RENUMBER = 5;
    private static final float ZONE_EDIT_YAW = 90;
    /** Placing in the air: looking this far up (degrees), the zone lands at least this far above the player. */
    private static final float ZONE_AIR_PITCH = -60;
    private static final double ZONE_AIR_ABOVE = 2;
    /** The zones the leg made, to remove and count at the end. */
    private static final List<net.martipops.surf.net.SurfNet.ZoneRef> zoneRefs = new java.util.ArrayList<>();
    private static final double ZONE_SAME = 1e-6;
    private static boolean zoneOk;
    private static int checkpointsBefore;

    private static net.minecraft.core.BlockPos zoneSupport(int i) {
        return support1.south(ZONE_SOUTH).east(i * ZONE_APART);
    }

    /** The zone over this block, of this kind, as the client has it. */
    private static net.martipops.surf.core.Zone zoneOver(net.minecraft.core.BlockPos block, net.martipops.surf.core.Zone.Kind kind) {
        double[] b = net.martipops.surf.server.ZoneBlocks.box(block);
        for (net.martipops.surf.core.Zone z : SurfClient.zones()) {
            if (z.kind() == kind && Math.abs(z.minX() - b[0]) < ZONE_SAME && Math.abs(z.minY() - b[1]) < ZONE_SAME && Math.abs(z.minZ() - b[2]) < ZONE_SAME
                && Math.abs(z.maxX() - b[3]) < ZONE_SAME && Math.abs(z.maxY() - b[4]) < ZONE_SAME && Math.abs(z.maxZ() - b[5]) < ZONE_SAME) return z;
        }
        return null;
    }

    private static boolean sameDest(net.martipops.surf.core.Zone a, net.martipops.surf.core.Zone b) {
        return Math.abs(a.destX() - b.destX()) < ZONE_SAME && Math.abs(a.destY() - b.destY()) < ZONE_SAME && Math.abs(a.destZ() - b.destZ()) < ZONE_SAME;
    }

    private static void zoneCheck(Minecraft mc, LocalPlayer p) {
        if (ticks < ZONE_AT || ticks > ZONE_GONE || support1 == null) return;
        if (ticks == ZONE_AT) {
            for (int i = 0; i < ZONE_ORDER.length; i++) {
                var s = zoneSupport(i);
                p.connection.sendCommand("setblock " + s.getX() + " " + s.getY() + " " + s.getZ() + " stone");
            }
            checkpointsBefore = SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.CHECKPOINT)
                .mapToInt(net.martipops.surf.core.Zone::index).max().orElse(0);
        }
        for (int i = 0; i < ZONE_ORDER.length; i++) {
            var s = zoneSupport(i);
            if (ticks == ZONE_FIRST + i * ZONE_STEP) {
                p.getAbilities().flying = true;
                p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:" + net.martipops.surf.ZoneBlock.name(ZONE_ORDER[i]));
                p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %.1f", s.getX() - 1, s.getY() + 1, s.getZ() + 0.5));
            }
            // The click waits for the server's item swap and teleport (a busy server answers late: the click went out
            // with the last zone's item in hand, or from the last spot, and the zone wasn't made).
            int click = ZONE_FIRST + i * ZONE_STEP + ZONE_CLICK;
            if (ticks == click - 1) {
                String want = net.martipops.surf.ZoneBlock.name(ZONE_ORDER[i]);
                holdUntil("zone item " + want + " in hand at its support", () -> holding(p, want) && near(p, s));
            }
            if (ticks == click) clickTop(mc, p, s);
        }
        // The zones the clicks made come back from the server: the check waits for them all.
        if (ticks == ZONE_CHECK - 1) {
            holdUntil("the four zones", () -> {
                for (int i = 0; i < ZONE_ORDER.length; i++) if (zoneOver(zoneSupport(i), ZONE_KINDS[i]) == null) return false;
                return true;
            });
        }
        // Zone items place zones, not blocks: clicking a support's top puts the zone's box on it.
        if (ticks == ZONE_CHECK) {
            var start = zoneOver(zoneSupport(0), ZONE_KINDS[0]);
            var cp = zoneOver(zoneSupport(1), ZONE_KINDS[1]);
            var end = zoneOver(zoneSupport(2), ZONE_KINDS[2]);
            var reset = zoneOver(zoneSupport(3), ZONE_KINDS[3]);
            boolean cpNumbered = cp != null && cp.index() == checkpointsBefore + 1;
            boolean aimed = start != null && reset != null && sameDest(reset, start);
            int blocks = 0;
            for (int i = 0; i < ZONE_ORDER.length; i++) {
                if (mc.level.getBlockState(zoneSupport(i).above()).getBlock() instanceof net.martipops.surf.ZoneBlock) blocks++;
            }
            zoneOk = start != null && end != null && cpNumbered && aimed && blocks == 0;
            zoneRefs.clear();
            for (var z : new net.martipops.surf.core.Zone[] {start, cp, end, reset}) if (z != null) zoneRefs.add(net.martipops.surf.net.SurfNet.ZoneRef.of(z));
            log("zones: %d zone blocks in the world (zones are placed as data: none wanted) (%s)", blocks, blocks == 0 ? "ok" : "WRONG");
            log("zones: start %s, checkpoint %s, finish %s, reset %s (%s)", start != null ? "made" : "MISSING",
                cp == null ? "MISSING" : "number " + cp.index() + (cpNumbered ? "" : " (WANTED " + (checkpointsBefore + 1) + ")"),
                end != null ? "made" : "MISSING", reset == null ? "MISSING" : aimed ? "sends you to the start" : "AIMED ELSEWHERE", zoneOk ? "ok" : "WRONG");
        }
        // The zone screen on the checkpoint: resized, renumbered and turned in one edit.
        if (ticks == ZONE_OPEN && zoneRefs.size() > 1) ZoneScreen.query(zoneRefs.get(1));
        if (ticks == ZONE_SHOWN) {
            var i = ZoneScreen.shown();
            boolean shown = i != null && i.ref().equals(zoneRefs.size() > 1 ? zoneRefs.get(1) : null) && i.index() == checkpointsBefore + 1;
            zoneOk &= shown;
            log("zones: the zone screen opens on the checkpoint (as a right-click on its marker asks): %s (%s)", i == null ? "NO SCREEN" : "checkpoint " + i.index(),
                shown ? "ok" : "WRONG");
            if (i != null) {
                double sz = i.ref().maxZ() - i.ref().minZ();
                ZoneScreen.send(new net.martipops.surf.net.SurfNet.ZoneEdit(i.ref(), false, i.track(), i.index() + ZONE_EDIT_RENUMBER, ZONE_EDIT_X,
                    ZONE_EDIT_HEIGHT, sz, ZONE_EDIT_YAW, i.sendsTo()));
            }
        }
        if (ticks == ZONE_EDITED) {
            var support = zoneSupport(1);
            double cx = support.getX() + 0.5, cz = support.getZ() + 0.5, y = support.getY() + 1;
            int want = checkpointsBefore + 1 + ZONE_EDIT_RENUMBER;
            net.martipops.surf.core.Zone edited = SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.CHECKPOINT
                && z.index() == want && Math.abs((z.minX() + z.maxX()) / 2 - cx) < ZONE_SAME && Math.abs(z.minY() - y) < ZONE_SAME
                && Math.abs((z.minZ() + z.maxZ()) / 2 - cz) < ZONE_SAME).findFirst().orElse(null);
            boolean ok = edited != null && Math.abs(edited.maxX() - edited.minX() - ZONE_EDIT_X) < ZONE_SAME
                && Math.abs(edited.maxY() - edited.minY() - ZONE_EDIT_HEIGHT) < ZONE_SAME && Math.abs(edited.yaw() - ZONE_EDIT_YAW) < ZONE_SAME
                && ZoneScreen.shown() != null && ZoneScreen.shown().index() == want;
            zoneOk &= ok;
            log("zones: the screen made the checkpoint %s wide, %s high, number %d, facing %s: %s (%s)", trimmed(ZONE_EDIT_X), trimmed(ZONE_EDIT_HEIGHT),
                want, trimmed(ZONE_EDIT_YAW), edited == null ? "NOT FOUND (same bottom centre, that number)"
                    : String.format(Locale.ROOT, "%s x %s, number %d, facing %s", trimmed(edited.maxX() - edited.minX()), trimmed(edited.maxY() - edited.minY()),
                        edited.index(), trimmed(edited.yaw())), ok ? "ok" : "WRONG");
            shot(mc, "zone-screen");
            if (edited != null && zoneRefs.size() > 1) zoneRefs.set(1, net.martipops.surf.net.SurfNet.ZoneRef.of(edited));
            mc.setScreen(null);
            p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:" + net.martipops.surf.ZoneBlock.name(net.martipops.surf.ZoneBlock.Kind.CHECKPOINT));
            // The reset: "In a run: to your last checkpoint" (the physics of it is core's TickTest).
            if (zoneRefs.size() > 3) {
                var r = zoneRefs.get(3);
                ZoneScreen.send(new net.martipops.surf.net.SurfNet.ZoneEdit(r, false, net.martipops.surf.core.Zone.MAIN,
                    net.martipops.surf.core.Zone.TO_CHECKPOINT, r.maxX() - r.minX(), r.maxY() - r.minY(), r.maxZ() - r.minZ(), 0,
                    net.martipops.surf.core.Zone.MAIN));
            }
        }
        // A zone item used at the sky: the zone goes in the air at the build distance.
        if (ticks == ZONE_AIR) {
            p.getInventory().setSelectedSlot(1);
            p.setXRot(ZONE_AIR_PITCH);
            mc.gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        if (ticks == ZONE_AIR_CHECK) {
            double above = p.getY() + ZONE_AIR_ABOVE;
            net.martipops.surf.core.Zone air = SurfClient.zones().stream().filter(z -> z.kind() == net.martipops.surf.core.Zone.Kind.CHECKPOINT
                && z.group() == 0 && z.minY() > above && zoneRefs.stream().noneMatch(r -> r.matches(z))).findFirst().orElse(null);
            boolean ok = air != null;
            zoneOk &= ok;
            log("zones: a checkpoint placed at the sky is in the air: %s (%s)", air == null ? "NONE" : "bottom at y " + trimmed(air.minY())
                + ", player at " + trimmed(p.getY()), ok ? "ok" : "WRONG");
            if (air != null) zoneRefs.add(net.martipops.surf.net.SurfNet.ZoneRef.of(air));
            p.setXRot(0);
            var start = zoneOver(zoneSupport(0), ZONE_KINDS[0]);
            net.martipops.surf.core.Zone reset = zoneRefs.size() > 3 ? SurfClient.zones().stream().filter(zoneRefs.get(3)::matches).findFirst().orElse(null) : null;
            boolean toCp = reset != null && reset.toCheckpoint() && start != null && sameDest(reset, start);
            zoneOk &= toCp;
            log("zones: the reset set to \"to your last checkpoint\": %s (%s)", reset == null ? "GONE"
                : (reset.toCheckpoint() ? "checkpoint first" : "NOT checkpoint first") + (start != null && sameDest(reset, start) ? ", else the start" : ", NOT aimed at the start"),
                toCp ? "ok" : "WRONG");
        }
        // Left-click on the start's marker removes it: four blocks west of the marker, eye level, looking east.
        if (ticks == ZONE_AIM) {
            var s = zoneSupport(0);
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f -90 0", s.getX() + 0.5 - 4, s.getY() + 1 - EYE, s.getZ() + 0.5));
        }
        // The click waits until the teleport has arrived and the crosshair is on the start's marker; the check after
        // it, until the client has the start gone (each at most HOLD_MAX ticks).
        if (ticks == ZONE_REMOVE_CLICK - 1) {
            holdUntil("the crosshair on the start's marker", () -> {
                var zm = BuildView.pickedZone();
                return zm != null && zm.zone().kind() == ZONE_KINDS[0];
            });
        }
        if (ticks == ZONE_BREAK - 1) holdUntil("the start zone gone", () -> zoneOver(zoneSupport(0), ZONE_KINDS[0]) == null);
        if (ticks == ZONE_REMOVE_CLICK) {
            var zm = BuildView.pickedZone();
            log("zones: crosshair on %s", zm == null ? "NO zone marker" : BuildView.zoneName(zm.zone()) + "'s marker");
            net.minecraft.client.KeyMapping.click(com.mojang.blaze3d.platform.InputConstants.getKey(mc.options.keyAttack.saveString()));
        }
        if (ticks == ZONE_BREAK) {
            boolean startGone = zoneOver(zoneSupport(0), ZONE_KINDS[0]) == null;
            zoneOk &= startGone;
            log("zones: left-click removed the start zone: %s (%s)", startGone ? "yes" : "NO", startGone ? "ok" : "WRONG");
            for (int i = 1; i < zoneRefs.size(); i++) ZoneScreen.send(net.martipops.surf.net.SurfNet.ZoneEdit.removing(zoneRefs.get(i)));
        }
        if (ticks == ZONE_GONE) {
            long left = SurfClient.zones().stream().filter(z -> zoneRefs.stream().anyMatch(r -> r.matches(z))).count();
            zoneOk &= left == 0;
            log("zones: removed the rest: %d of the leg's %d zones left (%s)", left, zoneRefs.size(), left == 0 ? "ok" : "WRONG");
            for (int i = 0; i < ZONE_ORDER.length; i++) {
                var s = zoneSupport(i);
                p.connection.sendCommand("setblock " + s.getX() + " " + s.getY() + " " + s.getZ() + " air");
            }
            p.connection.sendCommand("kill @e[type=item,distance=..64]");
        }
    }

    /*
     * The API (net.martipops.surf.api): over the timed push, a client run listener must hear a start and then a
     * finish whose time is the timer's, and the API's run state must say finished. In single player the server's
     * finish listener must hear the same run (same seconds, a rank on the course); in multiplayer the client can't
     * see the server's listeners, so that half prints a skip reason.
     */
    private static final int API_SERVER_WAIT = 20;
    private static final double API_SAME_SECONDS = 1e-6;
    private static boolean apiListening, apiOk, apiClientOk;
    private static final List<net.martipops.surf.api.SurfClientApi.RunEvent> apiRuns = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile net.martipops.surf.api.SurfApi.Finish apiFinish;
    private static double apiSeconds;

    /*
     * The HUD's keys line shows what the movement got: while the bunnyhop check walks (forward) it reads "W _ _ _",
     * while it hops (D and jump) "_ _ _ D  jump".
     */
    private static final int KEYS_WALK = GROUND_FROM + 10, KEYS_HOP = GROUND_FROM + 40;
    private static final String KEYS_WALKING = "W _ _ _", KEYS_HOPPING = "_ _ _ D  jump";
    private static boolean keysOk;
    private static String keysWalk = "";

    private static void keysCheck() {
        if (ticks == KEYS_WALK) keysWalk = SurfClient.keysLine();
        if (ticks == KEYS_HOP) {
            String hop = SurfClient.keysLine();
            keysOk = KEYS_WALKING.equals(keysWalk) && KEYS_HOPPING.equals(hop);
            log("keys: walking \"%s\" (want \"%s\"), hopping \"%s\" (want \"%s\") (%s)", keysWalk, KEYS_WALKING, hop, KEYS_HOPPING, keysOk ? "ok" : "WRONG");
        }
    }

    private static void apiCheck(Minecraft mc, LocalPlayer p) {
        if (ticks == SURF_FROM - 1) {
            apiRuns.clear();
            apiFinish = null;
        }
        if (ticks == SURF_TO) {
            List<net.martipops.surf.api.SurfClientApi.RunEvent.Type> types = apiRuns.stream().map(net.martipops.surf.api.SurfClientApi.RunEvent::type).toList();
            var last = apiRuns.isEmpty() ? null : apiRuns.get(apiRuns.size() - 1);
            apiSeconds = net.martipops.surf.api.SurfClientApi.runSeconds();
            boolean order = types.size() >= 2 && types.get(0) == net.martipops.surf.api.SurfClientApi.RunEvent.Type.STARTED
                && last.type() == net.martipops.surf.api.SurfClientApi.RunEvent.Type.FINISHED;
            boolean time = last != null && Math.abs(last.seconds() - apiSeconds) < API_SAME_SECONDS && apiSeconds > 0;
            boolean state = net.martipops.surf.api.SurfClientApi.runState() == RunTimer.State.FINISHED;
            apiClientOk = order && time && state;
            log("api: client run events %s, finish at %s s, run state %s, timer %s s (%s)", types, last == null ? "-" : String.format(Locale.ROOT, "%.3f", last.seconds()),
                net.martipops.surf.api.SurfClientApi.runState(), String.format(Locale.ROOT, "%.3f", apiSeconds), apiClientOk ? "ok" : "WRONG");
        }
        if (ticks == SURF_TO + API_SERVER_WAIT) {
            if (mc.getSingleplayerServer() == null) {
                apiOk = apiClientOk;
                log("api: server finish listener not checked (multiplayer: the client can't see the server's listeners)");
                return;
            }
            var f = apiFinish;
            boolean heard = f != null && Math.abs(f.seconds() - apiSeconds) < API_SAME_SECONDS && f.rank() > 0
                && f.player().getUUID().equals(p.getUUID()) && !f.course().isEmpty();
            apiOk = apiClientOk && heard;
            log("api: server finish listener %s (%s)", f == null ? "heard NOTHING" : String.format(Locale.ROOT, "heard %s, %.3f s, %s, rank %d on %s",
                f.player().getName().getString(), f.seconds(), f.style(), f.rank(), f.course()), heard ? "ok" : "WRONG");
        }
    }

    private static double importMinY = Double.MAX_VALUE, importSpawnY;
    private static net.martipops.surf.core.Zone importZone;

    private static net.minecraft.world.phys.Vec3 watchLast;
    private static double watchMaxSpeed;
    private static int watchSeen, watchMoves, watchGhosts, watchGone;
    /** The surfer out of sight this long after being seen: they've left (or their self-test ended), the watch ends. */
    private static final int WATCH_GONE_TICKS = 20 * 20;

    /** Logs the watched player's position each second and its fastest speed as this client sees it. */
    private static void watch(Minecraft mc) {
        // Stay near the surfer (entity tracking range), out of the way as a spectator.
        if (ticks == 20) mc.player.connection.sendCommand("gamemode spectator");
        if (ticks % 40 == 0) mc.player.connection.sendCommand("execute as @s at " + WATCH + " run tp @s ~ ~12 ~-12");
        net.minecraft.world.entity.player.Player other = null;
        for (net.minecraft.world.entity.player.Player pl : mc.level.players()) {
            if (pl.getName().getString().equals(WATCH)) other = pl;
        }
        // Ghosts are each player's own: none of the surfer's may ever reach this client.
        int ghosts = 0;
        for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity) ghosts++;
        }
        if (ghosts > 0 && watchGhosts == 0) log("watch: %d ghost(s) sent to this client (WRONG: they're the surfer's)", ghosts);
        watchGhosts = Math.max(watchGhosts, ghosts);
        if (other == null && watchSeen > 0) watchGone++;
        if (other != null) {
            watchGone = 0;
            net.minecraft.world.phys.Vec3 at = other.position();
            watchSeen++;
            if (watchLast != null && at.distanceTo(watchLast) > 0) {
                watchMoves++;
                // Blocks per tick to Hammer units per second, horizontal only, ignoring teleports.
                double d = Math.hypot(at.x - watchLast.x, at.z - watchLast.z);
                double ups = d * TICKS_PER_SECOND * ClientConfig.unitsPerBlock;
                if (d < 10) watchMaxSpeed = Math.max(watchMaxSpeed, ups);
            }
            watchLast = at;
            if (ticks % 20 == 0) log("watch: %s at (%.2f, %.2f, %.2f)", WATCH, at.x, at.y, at.z);
        }
        // Until the surfer has left (their self-test over), so their scenario legs' ghost races happen while watched.
        if (ticks == WATCH_TICKS || watchGone == WATCH_GONE_TICKS) {
            log("RESULT watch %s: seen %d ticks, moving in %d, fastest %.0f u/s, most ghosts sent here %d (%s)", WATCH, watchSeen, watchMoves,
                watchMaxSpeed, watchGhosts, watchGhosts == 0 ? "ok" : "WRONG");
            quit(mc);
        }
    }

    /** Ghost video mode: the replays to race (mcsurf.selftest.ghost), on mcsurf.selftest.map (surf_utopia by default). */
    private static final String GHOST = System.getProperty("mcsurf.selftest.ghost", "");
    private static final int GHOST_LOAD_AT = 40, GHOST_AFTER_LOAD = 60, GHOST_CHASE_AFTER = 80;
    /** Frames recorded (one per client tick, 20 a second): the whole run and a little after. */
    private static final int GHOST_FRAMES = 20 * 62;
    /** The camera: behind and above the chased ghost (blocks). */
    private static final double CHASE_BACK = 6, CHASE_UP = 3;
    /** Share of the way the camera's yaw turns toward the ghost's each tick (smooths the ghost's heading). */
    private static final double CHASE_TURN = 0.15;
    private static int ghostLoaded = -1, ghostFrames, ghostBrushes, ghostSteady;
    /** A real map has this many brushes at least, and the load is over when the count holds this many ticks. */
    private static final int GHOST_MIN_BRUSHES = 200, GHOST_STEADY = 40;
    private static double chaseYaw = Double.NaN;

    /**
     * Records a ghost race for people who can't play it: loads the map, starts /surf ghost, then as a spectator flies
     * a chase camera behind the last ghost named (the first ones run ahead in view) and grabs the game's framebuffer
     * every tick into screenshots/ghost-NNNN.png (scripts make the mp4). Leaving the start zone starts the race.
     */
    private static void ghostVideo(Minecraft mc) {
        LocalPlayer p = mc.player;
        String map = MAP.isEmpty() ? "surf_utopia" : MAP;
        if (ticks == GHOST_LOAD_AT) p.connection.sendCommand("surf load " + map);
        // Loaded: many brushes (zones and brushes left from before don't count), and the count has settled.
        int count = SurfClient.brushes().size();
        if (count != ghostBrushes) {
            ghostBrushes = count;
            ghostSteady = 0;
        } else {
            ghostSteady++;
        }
        if (ghostLoaded < 0 && ticks > GHOST_LOAD_AT + GHOST_AFTER_LOAD && count >= GHOST_MIN_BRUSHES && ghostSteady >= GHOST_STEADY
                && SurfClient.zones().stream().anyMatch(z -> z.kind() == net.martipops.surf.core.Zone.Kind.START)) {
            ghostLoaded = ticks;
            log("ghost: map loaded, %d brushes", SurfClient.brushes().size());
            p.connection.sendCommand("surf ghost " + GHOST);
        }
        if (ghostLoaded < 0 || ticks < ghostLoaded + GHOST_CHASE_AFTER) return;
        if (ticks == ghostLoaded + GHOST_CHASE_AFTER) {
            SurfClient.setMode(SurfMode.VANILLA);
            p.connection.sendCommand("gamemode spectator");
            // The camera flies through the start zone; start the race by hand so it can't re-arm it.
            p.connection.sendCommand("surf ghost go");
        }
        List<net.martipops.surf.server.GhostEntity> ghosts = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity m) ghosts.add(m);
        }
        if (ghosts.isEmpty()) return;
        ghosts.sort(java.util.Comparator.comparingInt(net.minecraft.world.entity.Entity::getId));
        net.martipops.surf.server.GhostEntity target = ghosts.get(ghosts.size() - 1);
        double yaw = target.getYRot();
        if (Double.isNaN(chaseYaw)) chaseYaw = yaw;
        chaseYaw += net.minecraft.util.Mth.wrapDegrees(yaw - chaseYaw) * CHASE_TURN;
        double r = Math.toRadians(chaseYaw);
        double dx = -Math.sin(r), dz = Math.cos(r);
        p.setPos(target.getX() - dx * CHASE_BACK, target.getY() + CHASE_UP, target.getZ() - dz * CHASE_BACK);
        p.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        p.setYRot((float) chaseYaw);
        p.setXRot((float) Math.toDegrees(Math.atan2(CHASE_UP, CHASE_BACK)));
        if (ghostFrames == 0) log("ghost: recording, chasing %s among %d ghosts", target.getName().getString(), ghosts.size());
        shot(mc, String.format(Locale.ROOT, "ghost-%04d", ghostFrames));
        if (++ghostFrames >= GHOST_FRAMES) {
            log("RESULT ghost video: %d frames", ghostFrames);
            quit(mc);
        }
    }

    private static String pos(LocalPlayer p) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", p.getX(), p.getY(), p.getZ());
    }

    static void shot(Minecraft mc, String name) {
        Screenshot.grab(mc.gameDirectory, "mcsurf-selftest-" + name + ".png", mc.getMainRenderTarget(), 1,
            msg -> log("screenshot %s: %s", name, msg.getString()));
    }

    static void log(String fmt, Object... args) {
        SurfMod.LOG.info("SELFTEST " + String.format(Locale.ROOT, fmt, args));
    }
}
