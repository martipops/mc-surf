package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMode;
import net.martipops.surf.ZoneBlock;
import net.martipops.surf.core.CourseRevision;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.Zone;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

/**
 * The scenario review's legs (docs/scenarios.md, 2026-12-14), run by the self-test after its own (SelfTest holds its
 * schedule meanwhile), in single player and on the dev server; each reads only what a client sees (zones, the board
 * the server sends and its course, points and links, brushes, inventory), plus the server's own state in single
 * player where it says so:
 *
 * 1. Rebuild: a short course, a time on it; the same course rebuilt longer is a course of its own (another board, its
 *    own first time, a ghost of the new run); built short again, the old time is back.
 * 2. Live edit: the course edited while a run is going (as a second builder would): the run isn't counted.
 * 3. Bonus after Main: zone items place a main Start and Finish, then a second pair, which goes on Bonus 1 with the
 *    main route untouched; a reset aimed at the bonus start goes with it when it's removed, and comes back with Z.
 * 4. Import beside a built route: with the self-test's map loaded, Start and Finish items beside it go on a track the
 *    map doesn't use, leave the map's zones alone, and time a built course of their own; unloading the map leaves them.
 * 5. Budget refusals in survival: an edit past the brush budget, and a point whose ramp would be, change nothing they
 *    shouldn't (points, links, brushes, items), and Z and Y move only the isolated point and its item.
 * 6. Ghosts and detours: R mid-run and straight out of the start starts our ghost race again, and at half the server's
 *    tick rate the race keeps real time (single player); a run
 *    with a trip to spectator and back no longer counts; a build pause whose run a style change ended resumes without
 *    a practice note.
 *
 * Each step runs once, then waits (at most its ticks) until what it asked for has come; checks log "ok" or "WRONG".
 */
final class ScenarioTest {
    private ScenarioTest() {}

    /** A step: what it does once, and until when it waits (given the ticks waited so far), at most max ticks. */
    private record Step(String what, Runnable act, IntPredicate until, int max) {}

    private static List<Step> steps;
    private static int at, waited;
    private static boolean started, walking;
    static boolean rebuildOk = true, editOk = true, bonusOk = true, importOk = true, budgetOk = true, detourOk = true;

    /** Every leg passed. */
    static boolean ok() {
        return rebuildOk && editOk && bonusOk && importOk && budgetOk && detourOk;
    }

    /** One tick of the legs; false once they're all done. */
    static boolean tick(Minecraft mc, LocalPlayer p) {
        if (steps == null) {
            // Where the legs build, before their steps are made (they're made with it): over the player, clear of the ground.
            x0 = (int) Math.floor(p.getX());
            y0 = (int) Math.floor(p.getY()) + UP;
            z0 = (int) Math.floor(p.getZ());
            bx = x0;
            by = y0;
            bz = z0 + BUDGET_ROW;
            steps = legs(mc);
        }
        if (at >= steps.size()) return false;
        Step s = steps.get(at);
        if (!started) {
            s.act().run();
            started = true;
            waited = 0;
            return true;
        }
        boolean ready = s.until().test(waited);
        if (ready || ++waited >= s.max()) {
            if (!ready) SelfTest.log("scenarios: waited %d ticks for %s, in vain", waited, s.what());
            at++;
            started = false;
        }
        return true;
    }

    /** The scripted input while a leg walks (forward, +X), else null. */
    static MoveInput input() {
        return walking ? new MoveInput(WALK_KEY, 0, -90, 0, false, false) : null;
    }

    // --- steps ---

    /**
     * Ticks: a command's, at most for what's asked to show, a board after a finish (its recording verified first), a
     * walk, a map load; the verdict on a run the client can't read it for (multiplayer), long past its verification.
     */
    private static final int CMD_TICKS = 3, SETTLE = 40, BOARD_WAIT = 20 * 15, WALK_MAX = 20 * 8, LOAD_WAIT = 20 * 60, VERDICT_WAIT = 20 * 5;
    private static final double WALK_KEY = 400;
    /** Ticks into a run before the live edit leg's edit (the short course's run takes about 17). */
    private static final int INTO_RUN = 5;

    private static Step cmd(String command) {
        return new Step(command, () -> player().connection.sendCommand(command), w -> w >= CMD_TICKS, CMD_TICKS + 1);
    }

    /** A command worked out when its step runs (from where an earlier step found things, e.g. beside a map). */
    private static Step cmd(String what, java.util.function.Supplier<String> command) {
        return new Step(what, () -> player().connection.sendCommand(command.get()), w -> w >= CMD_TICKS, CMD_TICKS + 1);
    }

    private static Step act(String what, Runnable r) {
        return new Step(what, r, w -> w >= CMD_TICKS, CMD_TICKS + 1);
    }

    private static Step waitFor(String what, BooleanSupplier ready, int max) {
        return new Step(what, () -> { }, w -> ready.getAsBoolean(), max);
    }

    private static Step doThen(String what, Runnable r, BooleanSupplier ready, int max) {
        return new Step(what, r, w -> ready.getAsBoolean(), max);
    }

    /** n ticks for what's been asked to settle (nothing to wait on that would show it). */
    private static Step pause(int n) {
        return new Step("a pause", () -> { }, w -> w >= n, n + 1);
    }

    /** A check: logged with ok or WRONG; a wrong one fails the leg (which). */
    private static Step check(String what, BooleanSupplier ok, Runnable failLeg) {
        return act(what, () -> {
            boolean good = ok.getAsBoolean();
            if (!good) failLeg.run();
            SelfTest.log("scenarios: %s (%s)", what, good ? "ok" : "WRONG");
        });
    }

    private static LocalPlayer player() {
        return Minecraft.getInstance().player;
    }

    private static boolean singleplayer() {
        return Minecraft.getInstance().getSingleplayerServer() != null;
    }

    private static net.minecraft.server.MinecraftServer server() {
        return Minecraft.getInstance().getSingleplayerServer();
    }

    // --- what a client sees ---

    /** The player's time on the board shown now (any style the board is for), or null. */
    private static Leaderboard.Entry mine() {
        Leaderboard b = SurfClient.board();
        if (b == null) return null;
        for (Style s : Style.values()) {
            Leaderboard.Entry e = b.best(s, player().getUUID());
            if (e != null) return e;
        }
        return null;
    }

    /** The player's rank on the board shown now (in the style they have a time in), or 0. */
    private static int mineRank() {
        Leaderboard b = SurfClient.board();
        if (b == null) return 0;
        for (Style s : Style.values()) if (b.best(s, player().getUUID()) != null) return b.rank(s, player().getUUID());
        return 0;
    }

    /** Whether the client has the chunk at x, z (then the server has it loaded too, for /fill). */
    private static boolean loaded(int x, int z) {
        var level = Minecraft.getInstance().level;
        return level != null && level.getChunkSource().hasChunk(x >> 4, z >> 4);
    }

    private static boolean built(String course) {
        return course.startsWith("built-");
    }

    /** The zone of this kind whose bottom centre is the top of block. */
    private static Zone over(BlockPos block, Zone.Kind kind) {
        double cx = block.getX() + 0.5, y = block.getY() + 1, cz = block.getZ() + 0.5;
        for (Zone z : SurfClient.zones()) {
            if (z.kind() == kind && Math.abs((z.minX() + z.maxX()) / 2 - cx) < SAME && Math.abs(z.minY() - y) < SAME
                && Math.abs((z.minZ() + z.maxZ()) / 2 - cz) < SAME) {
                return z;
            }
        }
        return null;
    }

    private static final double SAME = 1e-3;

    private static boolean sameDest(Zone a, Zone b) {
        return a != null && b != null && Math.abs(a.destX() - b.destX()) < SAME && Math.abs(a.destY() - b.destY()) < SAME
            && Math.abs(a.destZ() - b.destZ()) < SAME;
    }

    /** Right-click the top of a block with hotbar slot 1's item. */
    private static void clickTop(BlockPos support) {
        LocalPlayer p = player();
        p.getInventory().setSelectedSlot(1);
        var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(support).add(0, 0.5, 0),
            net.minecraft.core.Direction.UP, support, false);
        Minecraft.getInstance().gameMode.useItemOn(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
    }

    private static void build(int op, long id) {
        Platform.toServer(new SurfNet.Build(op, id, 0));
    }

    /** A zone item in hotbar slot 1, the player flying beside block's top (west of it), ready to click it. */
    private static List<Step> place(ZoneBlock.Kind kind, BlockPos support, Zone.Kind zk) {
        return place(kind, () -> support, zk);
    }

    /** As place, the block worked out when the step runs. */
    private static List<Step> place(ZoneBlock.Kind kind, java.util.function.Supplier<BlockPos> at, Zone.Kind zk) {
        return List.of(act("hold a " + kind + " zone", () -> {
            BlockPos support = at.get();
            LocalPlayer p = player();
            // Vanilla movement while building: surf movement leaves no creative flight.
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = true;
            p.connection.sendCommand("item replace entity @s hotbar.1 with mcsurf:" + ZoneBlock.name(kind));
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %.1f", support.getX() - 1, support.getY() + 1, support.getZ() + 0.5));
        }), doThen("the " + kind + " zone placed", () -> clickTop(at.get()), () -> over(at.get(), zk) != null, SETTLE));
    }

    /** Stands the player in the start (surf movement, on their feet) and walks them through the run to its end. */
    private static List<Step> run(String what, int track) {
        return List.of(act("surf movement for " + what, () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
            // A leg before may leave practice on (the build pause, resumed with no run held, as in multiplayer): the
            // timer is off until a reset, so R, as a player would (the server puts them in this course's start).
            if (Practice.active()) SurfClient.resetRun();
        }), waitFor("standing in the start for " + what, () -> ClientPhysics.timer.state() == RunTimer.State.IN_START
            && ClientPhysics.timerTrack() == track, SETTLE),
            doThen(what, () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.FINISHED, WALK_MAX),
            act("stop", () -> walking = false));
    }

    // --- the legs ---

    /** Where the legs build: over the player when they start, clear of the ground. */
    private static int x0, y0, z0;
    private static final int UP = 20, BONUS_ROW = 12, BUDGET_ROW = -14, SHORT = 8, LONG = 16, FLOOR_PAST = 12;

    private static List<Step> legs(Minecraft mc) {
        List<Step> s = new ArrayList<>();
        s.add(act("start: everything cleared", () -> {
            mc.setScreen(null);
            LocalPlayer p = player();
            SurfClient.setMode(SurfMode.VANILLA);
            p.connection.sendCommand("surf clear");
            p.getAbilities().flying = true;
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", x0, y0 + 2, z0));
        }));
        s.add(waitFor("the cleared dimension", () -> SurfClient.zones().isEmpty() && SurfClient.course().isEmpty(), SETTLE));
        // The floors are laid with /fill, which needs the chunks there loaded (the player came from far away).
        s.add(waitFor("the chunks here", () -> loaded(x0 - 3, z0 + BUDGET_ROW - 2) && loaded(x0 + 4 * BONUS_APART + 3, z0 + BONUS_ROW + 3)
            && loaded(x0 + LONG + FLOOR_PAST, z0 - 3), LOAD_WAIT));
        s.add(pause(SETTLE / 2));
        rebuild(s);
        liveEdit(s);
        bonusAfterMain(s);
        importBeside(s);
        budget(s);
        detours(s);
        s.add(act("end", () -> {
            walking = false;
            mc.setScreen(null);
            player().connection.sendCommand("surf selftest course clear");
            SurfClient.setMode(SurfMode.VANILLA);
            SelfTest.log("scenarios: rebuild %s, live edit %s, bonus after main %s, import beside %s, budget %s, detours %s", pass(rebuildOk),
                pass(editOk), pass(bonusOk), pass(importOk), pass(budgetOk), pass(detourOk));
        }));
        return s;
    }

    private static String pass(boolean ok) {
        return ok ? "PASS" : "FAIL";
    }

    // --- boards that can't be saved, across a restart (play.sh selftest-boards, on the dev server) ---

    /**
     * Scenario second pass (2026-12-15). "build": a course whose board can't be written (a folder where its partial
     * file goes), a run: refused, so no time of ours shows and no run of ours is kept (a ghost with no ranked time);
     * then its board made unreadable, another run, the same. The course's name goes to mcsurf-boards.txt and the
     * client quits; play.sh restarts the server. "check": the same course, still no time of ours and no run kept; the
     * board fixed and the course cleared. play.sh reads the server's "SELFTEST kept" lines in the client's chat log.
     */
    static final String BOARDS_BUILD = "build", BOARDS_CHECK = "check", BOARDS_FILE = "mcsurf-boards.txt";
    static boolean boardsOk = true;

    /** One tick of the boards phase; false once it's done (boardsOk then says how it went). */
    static boolean boards(Minecraft mc, LocalPlayer p, String phase) {
        if (steps == null) {
            x0 = (int) Math.floor(p.getX());
            y0 = (int) Math.floor(p.getY()) + UP;
            z0 = (int) Math.floor(p.getZ());
            steps = BOARDS_BUILD.equals(phase) ? boardsBuild(mc) : boardsCheck(mc);
        }
        return tick(mc, p);
    }

    private static List<Step> boardsBuild(Minecraft mc) {
        Runnable fail = () -> boardsOk = false;
        java.nio.file.Path saved = mc.gameDirectory.toPath().resolve(BOARDS_FILE);
        List<Step> s = new ArrayList<>();
        s.add(act("start: everything cleared", () -> {
            mc.setScreen(null);
            SurfClient.setMode(SurfMode.VANILLA);
            player().connection.sendCommand("surf clear");
            player().getAbilities().flying = true;
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", x0, y0 + 2, z0));
        }));
        s.add(waitFor("the cleared dimension", () -> SurfClient.zones().isEmpty() && SurfClient.course().isEmpty(), SETTLE));
        s.add(waitFor("the chunks here", () -> loaded(x0 - 3, z0 - 3) && loaded(x0 + SHORT + FLOOR_PAST, z0 + 3), LOAD_WAIT));
        s.add(cmd(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x0 - 3, y0 - 1, z0 - 3, x0 + SHORT + FLOOR_PAST, y0 - 1, z0 + 3)));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("the course's board", () -> built(SurfClient.course()), SETTLE));
        s.add(act("the course's name", () -> k1 = SurfClient.course()));
        for (String how : List.of(net.martipops.surf.server.Times.BROKEN_UNWRITABLE, net.martipops.surf.server.Times.BROKEN_UNREADABLE)) {
            if (how.equals(net.martipops.surf.server.Times.BROKEN_UNREADABLE)) s.add(cmd("surf selftest course board " + net.martipops.surf.server.Times.BROKEN_FIX));
            s.add(cmd("surf selftest course board " + how));
            s.addAll(run("a run with the board " + how, Zone.MAIN));
            s.add(pause(VERDICT_WAIT));
            s.add(check("board " + how + ": the run isn't on the board shown", () -> SurfClient.course().equals(k1) && mine() == null, fail));
            s.add(cmd("surf selftest course kept"));
            s.add(cmd(course(SHORT)));
        }
        s.add(act("end", () -> {
            walking = false;
            SurfClient.setMode(SurfMode.VANILLA);
            try {
                java.nio.file.Files.writeString(saved, k1 + " " + x0 + " " + y0 + " " + z0 + "\n");
            } catch (java.io.IOException e) {
                boardsOk = false;
                SelfTest.log("boards: could not write %s: %s", saved, e);
            }
            SelfTest.log("boards: built %s, both runs refused by its board", k1);
        }));
        return s;
    }

    private static List<Step> boardsCheck(Minecraft mc) {
        Runnable fail = () -> boardsOk = false;
        java.nio.file.Path saved = mc.gameDirectory.toPath().resolve(BOARDS_FILE);
        List<Step> s = new ArrayList<>();
        s.add(act("back at the course", () -> {
            mc.setScreen(null);
            try {
                String[] w = java.nio.file.Files.readString(saved).trim().split(" ");
                k1 = w[0];
                x0 = Integer.parseInt(w[1]);
                y0 = Integer.parseInt(w[2]);
                z0 = Integer.parseInt(w[3]);
            } catch (java.io.IOException | RuntimeException e) {
                boardsOk = false;
                SelfTest.log("boards: could not read %s: %s", saved, e);
            }
            SurfClient.setMode(SurfMode.VANILLA);
            player().getAbilities().flying = true;
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", x0, y0 + 2, z0));
        }));
        s.add(waitFor("the course after the restart", () -> SurfClient.course().equals(k1), LOAD_WAIT));
        s.add(pause(SETTLE));
        s.add(check("after the restart: the same course, and no time of ours on it", () -> SurfClient.course().equals(k1) && mine() == null, fail));
        s.add(cmd("surf selftest course kept"));
        s.add(cmd("surf selftest course board " + net.martipops.surf.server.Times.BROKEN_FIX));
        s.add(cmd("surf selftest course clear"));
        s.add(act("end", () -> SelfTest.log("boards: after the restart %s", boardsOk ? "as before" : "WRONG")));
        return s;
    }

    private static String course(int length) {
        return String.format(Locale.ROOT, "surf selftest course %d %d %d %d", x0, y0, z0, length);
    }

    private static String k1 = "", k2 = "";
    private static double t1, t2;

    /** 1: a course rebuilt longer is another course; built as it was, the old one again. */
    private static void rebuild(List<Step> s) {
        Runnable fail = () -> rebuildOk = false;
        s.add(cmd(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x0 - 3, y0 - 1, z0 - 3, x0 + LONG + FLOOR_PAST, y0 - 1, z0 + 3)));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("the short course's board", () -> built(SurfClient.course()), SETTLE));
        s.add(act("the short course's name", () -> k1 = SurfClient.course()));
        s.addAll(run("a run of the short course", Zone.MAIN));
        s.add(waitFor("the time on the short course's board", () -> mine() != null && SurfClient.course().equals(k1), BOARD_WAIT));
        s.add(check("the short course's board has the run as its only time", () -> {
            Leaderboard.Entry e = mine();
            t1 = e == null ? Double.NaN : e.seconds();
            SelfTest.log("scenarios: short course %s, %s", k1, e == null ? "NO time" : RunTimer.format(t1));
            return e != null && mineRank() == 1;
        }, fail));
        s.add(cmd(course(LONG)));
        s.add(waitFor("the long course's board", () -> built(SurfClient.course()) && !SurfClient.course().equals(k1), SETTLE));
        s.add(act("the long course's name", () -> k2 = SurfClient.course()));
        s.add(check("rebuilt longer, the course is another one with no time of ours yet", () -> {
            SelfTest.log("scenarios: long course %s, %s", k2, mine() == null ? "no time" : "a time of " + RunTimer.format(mine().seconds()));
            return !k2.equals(k1) && mine() == null;
        }, fail));
        s.addAll(run("a run of the long course", Zone.MAIN));
        s.add(waitFor("the time on the long course's board", () -> mine() != null && SurfClient.course().equals(k2), BOARD_WAIT));
        s.add(check("the long course's best is the new run, slower than the short one", () -> {
            Leaderboard.Entry e = mine();
            t2 = e == null ? Double.NaN : e.seconds();
            SelfTest.log("scenarios: long course time %s (short %s)", e == null ? "NONE" : RunTimer.format(t2), RunTimer.format(t1));
            return e != null && t2 > t1;
        }, fail));
        s.add(waitFor("the long run kept (single player)", () -> !singleplayer() || keptRun(k2) != null, BOARD_WAIT));
        s.add(check("the long course's ghost is the new run, from the start as it is", () -> {
            if (!singleplayer()) {
                SelfTest.log("scenarios: kept run not read (multiplayer: the server's files aren't the client's)");
                return true;
            }
            var r = keptRun(k2);
            var c = net.martipops.surf.server.Runs.course(player().level().dimension());
            boolean here = r != null && c != null && net.martipops.surf.server.Runs.startsHere(r, c,
                net.martipops.surf.server.ServerSurf.zones(player().level().dimension()));
            SelfTest.log("scenarios: kept run on %s: %s", k2, r == null ? "NONE" : String.format(Locale.ROOT, "%.3f s, %s", r.header().runTime(),
                here ? "from the start" : "NOT from the start"));
            return r != null && here && Math.abs(r.header().runTime() - t2) < RUN_KEPT;
        }, fail));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("the short course again", () -> SurfClient.course().equals(k1) && mine() != null, SETTLE));
        s.add(check("built short again, it's the first course with its time", () -> {
            Leaderboard.Entry e = mine();
            SelfTest.log("scenarios: back on %s, %s", SurfClient.course(), e == null ? "NO time" : RunTimer.format(e.seconds()));
            return SurfClient.course().equals(k1) && e != null && Math.abs(e.seconds() - t1) < RUN_SAME;
        }, fail));
    }

    /** A board time read back is the time set; a kept run's time (from its frames) within a step of it. */
    private static final double RUN_SAME = 1e-6, RUN_KEPT = 0.05;

    private static net.martipops.surf.core.replay.RunReplay keptRun(String course) {
        return net.martipops.surf.server.Runs.best(server(), course, player().getUUID());
    }

    private static String k3 = "";

    /** 2: the course changed while a run goes: not counted. */
    private static void liveEdit(List<Step> s) {
        Runnable fail = () -> editOk = false;
        s.add(act("no refusal yet", () -> net.martipops.surf.server.ServerSurf.lastRefusal = null));
        s.add(act("surf movement for the edited run", () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
        }));
        s.add(waitFor("standing in the start for the edited run", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START, SETTLE));
        s.add(doThen("out of the start", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
        // Into the run, so the server has seen the start left before the edit comes (in the same tick, the edit is first).
        s.add(pause(INTO_RUN));
        s.add(cmd("surf selftest course edit"));
        s.add(waitFor("the edited run's end", () -> ClientPhysics.timer.state() == RunTimer.State.FINISHED, WALK_MAX));
        s.add(act("stop", () -> walking = false));
        s.add(act("the edited course's name", () -> k3 = SurfClient.course()));
        // The verdict comes after the recording (single player: the refusal is read; multiplayer: a fixed wait).
        s.add(new Step("the verdict", () -> { }, w -> singleplayer() ? net.martipops.surf.server.ServerSurf.lastRefusal != null : w >= VERDICT_WAIT,
            VERDICT_WAIT + 1));
        s.add(check("the run that met an edit isn't counted", () -> {
            String why = net.martipops.surf.server.ServerSurf.lastRefusal;
            boolean refused = !singleplayer() || net.martipops.surf.server.ServerSurf.EDITED_DURING_RUN.equals(why);
            SelfTest.log("scenarios: edited course %s, %s; server: %s", k3, mine() == null ? "no time of ours" : "a time of ours",
                singleplayer() ? why : "not read (multiplayer)");
            return !k3.equals(k1) && built(k3) && mine() == null && refused;
        }, fail));
        s.add(cmd("surf selftest course edit clear"));
        s.add(waitFor("the course as it was", () -> SurfClient.course().equals(k1), SETTLE));
        s.add(check("with the edit gone, the first course's time is still the first run's", () -> {
            Leaderboard.Entry e = mine();
            return SurfClient.course().equals(k1) && e != null && Math.abs(e.seconds() - t1) < RUN_SAME;
        }, fail));
        // The world's own blocks by the route are the course too (review recheck: a block placed on a built route
        // changed neither its revision nor the run going on).
        s.add(cmd(stone("minecraft:stone")));
        s.add(waitFor("the course with a stone by it", () -> built(SurfClient.course()) && !SurfClient.course().equals(k1), SETTLE));
        s.add(act("the stoned course's name", () -> k4 = SurfClient.course()));
        s.add(check("a stone placed by the route is another course, with no time of ours", () -> {
            SelfTest.log("scenarios: with a stone by the route %s, %s", k4, mine() == null ? "no time" : "a time of ours");
            return !k4.equals(k1) && mine() == null;
        }, fail));
        s.add(cmd(stone("minecraft:air")));
        s.add(waitFor("the course without the stone", () -> SurfClient.course().equals(k1), SETTLE));
        s.add(check("broken again, the first course with its time", () -> {
            Leaderboard.Entry e = mine();
            return SurfClient.course().equals(k1) && e != null && Math.abs(e.seconds() - t1) < RUN_SAME;
        }, fail));
        // Back to the start (the same layout again: the same course).
        s.add(cmd(course(SHORT)));
        s.add(act("no refusal yet", () -> net.martipops.surf.server.ServerSurf.lastRefusal = null));
        s.add(waitFor("standing in the start for the stoned run", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START
            && SurfClient.course().equals(k1), SETTLE));
        s.add(doThen("out of the start again", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
        s.add(pause(INTO_RUN));
        s.add(cmd(stone("minecraft:stone")));
        s.add(waitFor("the stoned run's end", () -> ClientPhysics.timer.state() == RunTimer.State.FINISHED, WALK_MAX));
        s.add(act("stop", () -> walking = false));
        s.add(new Step("the verdict on the stoned run", () -> { },
            w -> singleplayer() ? net.martipops.surf.server.ServerSurf.lastRefusal != null : w >= VERDICT_WAIT, VERDICT_WAIT + 1));
        s.add(check("a stone placed during a run voids it", () -> {
            String why = net.martipops.surf.server.ServerSurf.lastRefusal;
            boolean refused = !singleplayer() || net.martipops.surf.server.ServerSurf.EDITED_DURING_RUN.equals(why);
            SelfTest.log("scenarios: stone placed mid-run, course %s, %s; server: %s", SurfClient.course(),
                mine() == null ? "no time of ours" : "a time of ours", singleplayer() ? why : "not read (multiplayer)");
            return SurfClient.course().equals(k4) && mine() == null && refused;
        }, fail));
        s.add(cmd(stone("minecraft:air")));
        s.add(waitFor("the course without the stone again", () -> SurfClient.course().equals(k1), SETTLE));
        distantEdit(s, fail);
        unwatchedEdit(s, fail);
        s.add(cmd("surf selftest course clear"));
    }

    /** How far off the distant brush goes, and where between it and the course the stone goes (covered by neither). */
    private static final int FAR_AWAY = 96, MIDWAY = 48;
    private static String kFar = "";
    private static long editsBefore;

    /**
     * Review recheck 2: two builds far apart are each their own neighbourhood: a block placed between them is no
     * course's (the course-wide box counted it, and voided runs for it).
     */
    private static void distantEdit(List<Step> s, Runnable fail) {
        s.add(act("far off", () -> {
            SurfClient.setMode(SurfMode.VANILLA);
            player().getAbilities().flying = true;
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", x0 + FAR_AWAY, y0, z0));
        }));
        s.add(waitFor("there", () -> Math.abs(player().getX() - (x0 + FAR_AWAY)) < 2 && loaded(x0 + MIDWAY, z0), SETTLE));
        s.add(cmd("surf selftest course edit"));
        s.add(waitFor("the course with a far brush", () -> built(SurfClient.course()) && !SurfClient.course().equals(k1), SETTLE));
        s.add(act("the far course's name", () -> {
            kFar = SurfClient.course();
            editsBefore = singleplayer() ? net.martipops.surf.server.ServerSurf.edits(player().level().dimension()) : -1;
        }));
        s.add(cmd(String.format(Locale.ROOT, "setblock %d %d %d minecraft:stone", x0 + MIDWAY, y0, z0)));
        s.add(pause(SETTLE / 2));
        s.add(check("a stone midway between the course and a far brush is neither's", () -> {
            long edits = singleplayer() ? net.martipops.surf.server.ServerSurf.edits(player().level().dimension()) : -1;
            SelfTest.log("scenarios: far course %s, after the midway stone %s; edits %d -> %d", kFar, SurfClient.course(), editsBefore, edits);
            return SurfClient.course().equals(kFar) && edits == editsBefore;
        }, fail));
        s.add(cmd(String.format(Locale.ROOT, "setblock %d %d %d minecraft:air", x0 + MIDWAY, y0, z0)));
        s.add(cmd("surf selftest course edit clear"));
        s.add(waitFor("the course without the far brush", () -> SurfClient.course().equals(k1), SETTLE));
    }

    /**
     * Review recheck 2: the course removed, a block by its route changed while nothing watched it, the course built
     * again: not the old course (its old time would stand for a route that's another now).
     */
    private static void unwatchedEdit(List<Step> s, Runnable fail) {
        s.add(cmd("surf selftest course clear"));
        s.add(waitFor("no course", () -> SurfClient.course().isEmpty() || !built(SurfClient.course()), SETTLE));
        s.add(cmd(stone("minecraft:stone")));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("the course built again", () -> built(SurfClient.course()), SETTLE));
        s.add(check("built again over a block changed unwatched, it's a new course with no old time", () -> {
            SelfTest.log("scenarios: built again after an unwatched stone %s (first %s), %s", SurfClient.course(), k1,
                mine() == null ? "no time" : "a time of ours");
            return !SurfClient.course().equals(k1) && mine() == null;
        }, fail));
        s.add(cmd(stone("minecraft:air")));
    }

    private static String k4 = "";
    /** Where the live edit leg's stone goes: by the walking line (it walks at the start's middle), not on it. */
    private static final int STONE_DX = 4, STONE_DZ = 2;

    private static String stone(String block) {
        return String.format(Locale.ROOT, "setblock %d %d %d %s", x0 + STONE_DX, y0, z0 + STONE_DZ, block);
    }

    private static BlockPos bonusSupport(int i) {
        return new BlockPos(x0 + i * BONUS_APART, y0 - 1, z0 + BONUS_ROW);
    }

    private static final int BONUS_APART = 8;

    /** 3: a second Start and Finish go on Bonus 1, leaving the main route; a removed start takes its reset. */
    private static void bonusAfterMain(List<Step> s) {
        Runnable fail = () -> bonusOk = false;
        s.add(cmd(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x0 - 3, y0 - 1, z0 + BONUS_ROW - 3,
            x0 + 4 * BONUS_APART + 3, y0 - 1, z0 + BONUS_ROW + 3)));
        s.addAll(place(ZoneBlock.Kind.START, bonusSupport(0), Zone.Kind.START));
        s.addAll(place(ZoneBlock.Kind.FINISH, bonusSupport(1), Zone.Kind.END));
        s.add(act("the main route", () -> {
            Zone s1 = over(bonusSupport(0), Zone.Kind.START), f1 = over(bonusSupport(1), Zone.Kind.END);
            mainRoute = s1 == null || f1 == null ? new byte[0] : Zone.encode(List.of(s1, f1));
        }));
        s.addAll(place(ZoneBlock.Kind.START, bonusSupport(2), Zone.Kind.START));
        s.addAll(place(ZoneBlock.Kind.FINISH, bonusSupport(3), Zone.Kind.END));
        s.addAll(place(ZoneBlock.Kind.RESET, bonusSupport(4), Zone.Kind.TELEPORT));
        s.add(check("main Start and Finish untouched, the second pair on Bonus 1, the reset sends you to the main start", () -> {
            Zone s1 = over(bonusSupport(0), Zone.Kind.START), f1 = over(bonusSupport(1), Zone.Kind.END);
            Zone s2 = over(bonusSupport(2), Zone.Kind.START), f2 = over(bonusSupport(3), Zone.Kind.END), r = over(bonusSupport(4), Zone.Kind.TELEPORT);
            boolean main = s1 != null && f1 != null && Arrays.equals(mainRoute, Zone.encode(List.of(s1, f1))) && s1.track() == Zone.MAIN && f1.track() == Zone.MAIN;
            boolean bonus = s2 != null && f2 != null && s2.track() == 1 && f2.track() == 1;
            long starts = SurfClient.zones().stream().filter(z -> z.kind() == Zone.Kind.START).count();
            SelfTest.log("scenarios: main %s, second pair on tracks %s and %s, %d starts, reset %s", main ? "as placed" : "CHANGED",
                s2 == null ? "-" : s2.track(), f2 == null ? "-" : f2.track(), starts, sameDest(r, s1) ? "to the main start" : "ELSEWHERE");
            return main && bonus && starts == 2 && sameDest(r, s1);
        }, fail));
        s.add(check("both tracks are the one built course's", () -> {
            if (!singleplayer()) return built(SurfClient.course());
            var dim = player().level().dimension();
            var c0 = net.martipops.surf.server.Runs.course(dim, Zone.MAIN);
            var c1 = net.martipops.surf.server.Runs.course(dim, 1);
            SelfTest.log("scenarios: main %s, bonus 1 %s", c0 == null ? "-" : c0.key(), c1 == null ? "-" : c1.key());
            return c0 != null && c1 != null && c0.built() && c0.key().equals(c1.key()) && c0.key().equals(SurfClient.course());
        }, fail));
        s.add(act("aim the reset at Bonus 1", () -> {
            Zone r = over(bonusSupport(4), Zone.Kind.TELEPORT);
            BlockPos b = bonusSupport(4);
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %.1f", b.getX() - 1, b.getY() + 1, b.getZ() + 0.5));
            if (r != null) {
                net.martipops.surf.client.ZoneScreen.send(new SurfNet.ZoneEdit(SurfNet.ZoneRef.of(r), false, Zone.MAIN, r.index(),
                    r.maxX() - r.minX(), r.maxY() - r.minY(), r.maxZ() - r.minZ(), r.yaw(), 1));
            }
        }));
        s.add(waitFor("the reset aimed at Bonus 1", () -> sameDest(over(bonusSupport(4), Zone.Kind.TELEPORT), over(bonusSupport(2), Zone.Kind.START)), SETTLE));
        s.add(act("remove the bonus start", () -> {
            Zone s2 = over(bonusSupport(2), Zone.Kind.START);
            BlockPos b = bonusSupport(2);
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %.1f", b.getX() - 1, b.getY() + 1, b.getZ() + 0.5));
            if (s2 != null) Platform.toServer(SurfNet.ZoneEdit.removing(SurfNet.ZoneRef.of(s2)));
        }));
        s.add(waitFor("the bonus start gone", () -> over(bonusSupport(2), Zone.Kind.START) == null, SETTLE));
        s.add(check("its reset went with it, the main route stayed", () -> {
            Zone r = over(bonusSupport(4), Zone.Kind.TELEPORT);
            Zone s1 = over(bonusSupport(0), Zone.Kind.START), f1 = over(bonusSupport(1), Zone.Kind.END);
            SelfTest.log("scenarios: after removing the bonus start the reset is %s", r == null ? "gone" : "STILL THERE, to " + r.destX() + " " + r.destZ());
            return r == null && s1 != null && f1 != null && Arrays.equals(mainRoute, Zone.encode(List.of(s1, f1)));
        }, fail));
        s.add(doThen("Z", () -> {
            player().getInventory().setSelectedSlot(1);
            build(SurfNet.Build.UNDO, SurfNet.NodeInfo.NO_NODE);
        }, () -> over(bonusSupport(2), Zone.Kind.START) != null, SETTLE));
        s.add(check("Z brought the bonus start back with its reset aimed at it", () -> {
            Zone s2 = over(bonusSupport(2), Zone.Kind.START), r = over(bonusSupport(4), Zone.Kind.TELEPORT);
            return s2 != null && s2.track() == 1 && sameDest(r, s2);
        }, fail));
        s.add(cmd("surf selftest course clear"));
        s.add(cmd(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:air", x0 - 3, y0 - 1, z0 + BONUS_ROW - 3,
            x0 + 4 * BONUS_APART + 3, y0 - 1, z0 + BONUS_ROW + 3)));
    }

    private static byte[] mainRoute = new byte[0];

    // 4: beside a loaded map.
    private static final String MAP = System.getProperty("mcsurf.selftest.map", "");
    private static int fx, fy, fz, builtTrack;
    private static byte[] mapZones = new byte[0];
    private static java.util.Set<Integer> mapTracks = java.util.Set.of();
    private static int mapTimes = -1;
    private static final int MAP_GAP = 30, MAP_RUN = 10;

    private static List<Zone> mapZones() {
        return SurfClient.zones().stream().filter(z -> z.group() > 0).toList();
    }

    private static BlockPos mapSupport(int i) {
        return new BlockPos(fx + i * MAP_RUN, fy - 1, fz);
    }

    /** 4: a route built beside a loaded map: a track of its own, the map's zones untouched, a course of its own. */
    private static void importBeside(List<Step> s) {
        Runnable fail = () -> importOk = false;
        if (MAP.isEmpty()) {
            s.add(act("import beside", () -> SelfTest.log("scenarios: import beside not run (no self-test map)")));
            return;
        }
        s.add(cmd("surf load " + MAP));
        s.add(waitFor("the map loaded", () -> !mapZones().isEmpty() && !SurfClient.course().isEmpty() && !built(SurfClient.course()), LOAD_WAIT));
        s.add(act("beside the map", () -> {
            double maxX = Double.NEGATIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, minZ = Double.POSITIVE_INFINITY,
                maxZ = Double.NEGATIVE_INFINITY;
            for (var b : SurfClient.brushes().all()) {
                if (b.group <= 0) continue;
                maxX = Math.max(maxX, b.maxX);
                minY = Math.min(minY, b.minY);
                maxY = Math.max(maxY, b.maxY);
                minZ = Math.min(minZ, b.minZ);
                maxZ = Math.max(maxZ, b.maxZ);
            }
            fx = (int) Math.ceil(maxX) + MAP_GAP;
            fy = Math.max(MAP_MIN_Y, Math.min(MAP_MAX_Y, (int) Math.floor((minY + maxY) / 2)));
            fz = (int) Math.floor((minZ + maxZ) / 2);
            mapZones = Zone.encode(mapZones());
            mapTracks = new java.util.HashSet<>();
            for (Zone z : mapZones()) if (z.timer()) mapTracks.add(z.track());
            mapTimes = singleplayer() ? mapBoardSize() : -1;
            LocalPlayer p = player();
            p.getAbilities().flying = true;
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", fx, fy + 2, fz));
            SelfTest.log("scenarios: %s loaded, timer tracks %s; building at %d %d %d", MAP, mapTracks, fx, fy, fz);
        }));
        s.add(waitFor("the chunks there", () -> Math.abs(player().getX() - fx) < 2 && Minecraft.getInstance().level.hasChunkAt(new BlockPos(fx, fy, fz)), SETTLE));
        s.add(cmd("the floor beside the map", () -> mapFloor("minecraft:stone")));
        builtMainBeforeLoad(s, fail);
        s.addAll(place(ZoneBlock.Kind.START, () -> mapSupport(0), Zone.Kind.START));
        s.addAll(place(ZoneBlock.Kind.FINISH, () -> mapSupport(1), Zone.Kind.END));
        s.add(check("the Start and Finish went on a track of their own, the map's zones untouched", () -> {
            Zone st = over(mapSupport(0), Zone.Kind.START), en = over(mapSupport(1), Zone.Kind.END);
            builtTrack = st == null ? -1 : st.track();
            boolean own = st != null && en != null && en.track() == builtTrack && !mapTracks.contains(builtTrack);
            boolean untouched = Arrays.equals(mapZones, Zone.encode(mapZones()));
            SelfTest.log("scenarios: built Start on track %d, Finish on %s; the map's zones %s", builtTrack, en == null ? "-" : en.track(),
                untouched ? "as loaded" : "CHANGED");
            return own && untouched;
        }, fail));
        s.add(check("the map is the main course, the built track a built course", () -> {
            if (!singleplayer()) return !built(SurfClient.course());
            var dim = player().level().dimension();
            var main = net.martipops.surf.server.Runs.course(dim);
            var mine = net.martipops.surf.server.Runs.course(dim, builtTrack);
            SelfTest.log("scenarios: main %s, track %d %s", main == null ? "-" : main.key(), builtTrack, mine == null ? "-" : mine.key());
            return main != null && !main.built() && mine != null && mine.built() && built(mine.key());
        }, fail));
        s.add(act("into the built start", () -> player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f -90 0",
            fx + 0.5, fy, fz + 0.5))));
        s.addAll(runTrack());
        s.add(waitFor("the built track's time (single player)", () -> !singleplayer() || builtTrackTime() != null, BOARD_WAIT));
        s.add(check("the built track's time went on the built course's board, not the map's", () -> {
            if (!singleplayer()) {
                SelfTest.log("scenarios: boards not read (multiplayer: the bonus board isn't sent)");
                return true;
            }
            Leaderboard.Entry e = builtTrackTime();
            SelfTest.log("scenarios: built track %s; the map's board %d -> %d time(s)", e == null ? "NO time" : RunTimer.format(e.seconds()), mapTimes,
                mapBoardSize());
            return e != null && mapBoardSize() == mapTimes;
        }, fail));
        s.add(act("the built track's course with the map", () -> builtWithMap = builtTrackKey()));
        s.add(cmd("surf unload"));
        s.add(waitFor("the map gone", () -> mapZones().isEmpty(), SETTLE));
        s.add(check("unloading the map left the built Start and Finish, now the main course's", () -> {
            Zone st = over(mapSupport(0), Zone.Kind.START), en = over(mapSupport(1), Zone.Kind.END);
            return st != null && en != null && built(SurfClient.course());
        }, fail));
        // Review recheck: the map's ramps are part of what a built track beside it can ride, so they're in its revision.
        s.add(check("with the map's ramps gone, the built track is another course", () -> {
            if (!singleplayer()) return true;
            String now = builtTrackKey();
            SelfTest.log("scenarios: built track with the map %s, without %s", builtWithMap, now);
            return builtWithMap != null && now != null && built(now) && !now.equals(builtWithMap);
        }, fail));
        s.add(cmd("surf selftest course clear"));
        s.add(cmd("the floor beside the map gone", () -> mapFloor("minecraft:air")));
    }

    private static String mapFloor(String block) {
        return String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", fx - 3, fy - 1, fz - 3, fx + 2 * MAP_RUN + FLOOR_PAST, fy - 1,
            fz + PRE_ROW + 3, block);
    }

    /** The built Main's row, beside the bonus one: start, checkpoint, finish. */
    private static BlockPos preSupport(int i) {
        return new BlockPos(fx + i * MAP_RUN, fy - 1, fz + PRE_ROW);
    }

    /** The built Main's row; where along it the map's own main checkpoint goes (past the walk), and its number. */
    private static final int PRE_ROW = 8, MAP_CP_AT = 4, MAP_CP = 2;
    private static boolean preTimed;

    /**
     * Review recheck: a Main built with no map, then the map loaded over it. Its start and finish don't time on the
     * map's Main (it's the map's track), and renumbering its checkpoint never renumbers the map's.
     */
    private static void builtMainBeforeLoad(List<Step> s, Runnable fail) {
        s.add(cmd("surf unload"));
        s.add(waitFor("the map gone for the built main", () -> mapZones().isEmpty(), SETTLE));
        s.addAll(place(ZoneBlock.Kind.START, () -> preSupport(0), Zone.Kind.START));
        s.addAll(place(ZoneBlock.Kind.CHECKPOINT, () -> preSupport(1), Zone.Kind.CHECKPOINT));
        s.addAll(place(ZoneBlock.Kind.FINISH, () -> preSupport(2), Zone.Kind.END));
        s.add(check("with no map, the built Start, Checkpoint and Finish are Main", () -> {
            Zone st = over(preSupport(0), Zone.Kind.START), cp = over(preSupport(1), Zone.Kind.CHECKPOINT), en = over(preSupport(2), Zone.Kind.END);
            return st != null && cp != null && en != null && st.track() == Zone.MAIN && cp.track() == Zone.MAIN && en.track() == Zone.MAIN;
        }, fail));
        s.add(cmd("surf load " + MAP));
        s.add(waitFor("the map loaded over the built main", () -> !mapZones().isEmpty() && !built(SurfClient.course()), LOAD_WAIT));
        s.add(act("the map's zones as loaded again", () -> {
            mapZones = Zone.encode(mapZones());
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %d", fx, fy + 2, fz));
        }));
        s.add(waitFor("the chunks there again", () -> Math.abs(player().getX() - fx) < 2 && Minecraft.getInstance().level.hasChunkAt(new BlockPos(fx, fy, fz)),
            SETTLE));
        // The self-test map has no main checkpoint: one of its own group, numbered past the built one, for the swap.
        s.add(cmd("a main checkpoint of the map's", () -> String.format(Locale.ROOT, "surf selftest course mapcheckpoint %d %d %d %d",
            preSupport(MAP_CP_AT).getX(), preSupport(MAP_CP_AT).getY(), preSupport(MAP_CP_AT).getZ(), MAP_CP)));
        s.add(waitFor("the map's main checkpoint", () -> mapZones().stream().anyMatch(z -> z.kind() == Zone.Kind.CHECKPOINT && z.track() == Zone.MAIN
            && z.index() == MAP_CP), SETTLE));
        s.add(act("the map's zones with it", () -> mapZones = Zone.encode(mapZones())));
        s.add(check("the map's Main is the main course, not the built one under it", () -> {
            if (!singleplayer()) return !built(SurfClient.course());
            var main = net.martipops.surf.server.Runs.course(player().level().dimension());
            SelfTest.log("scenarios: with a built Main from before the load, main is %s", main == null ? "-" : main.key());
            return main != null && !main.built();
        }, fail));
        s.add(act("into the built main's start", () -> {
            preTimed = false;
            BlockPos b = preSupport(0);
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f -90 0", b.getX() + 0.5, b.getY() + 1, b.getZ() + 0.5));
        }));
        s.add(waitFor("standing in the built main's start", () -> Math.abs(player().getX() - (preSupport(0).getX() + 0.5)) < 1, SETTLE));
        s.add(act("surf movement there", () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
        }));
        s.add(pause(SETTLE / 2));
        s.add(doThen("through the built main", () -> walking = true, () -> {
            var st = ClientPhysics.timer.state();
            preTimed |= st == RunTimer.State.IN_START || st == RunTimer.State.RUNNING;
            return player().getX() > preSupport(2).getX() + MAP_RUN / 2.0;
        }, WALK_MAX));
        s.add(act("stop", () -> walking = false));
        s.add(check("the built Start and Finish under the map's Main don't time", () -> {
            SelfTest.log("scenarios: through the built main the timer %s (%s)", preTimed ? "RAN" : "stayed off", ClientPhysics.timer.state());
            return !preTimed && mapBoardSize() == mapTimes;
        }, fail));
        s.add(act("renumber the built checkpoint onto the map's", () -> {
            Zone cp = over(preSupport(1), Zone.Kind.CHECKPOINT);
            int target = mapZones().stream().filter(z -> z.kind() == Zone.Kind.CHECKPOINT && z.track() == Zone.MAIN).mapToInt(Zone::index).max()
                .orElse(-1);
            if (cp == null) return;
            if (target < 0 || target == cp.index()) {
                SelfTest.log("scenarios: the map has no other main checkpoint (%d): renumbering is checked against its zones alone", target);
                target = cp.index() + 1;
            }
            renumbered = target;
            BlockPos b = preSupport(1);
            player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %d %d %.1f", b.getX() - 1, b.getY() + 1, b.getZ() + 0.5));
            net.martipops.surf.client.ZoneScreen.send(new SurfNet.ZoneEdit(SurfNet.ZoneRef.of(cp), false, Zone.MAIN, target,
                cp.maxX() - cp.minX(), cp.maxY() - cp.minY(), cp.maxZ() - cp.minZ(), cp.yaw(), Zone.MAIN));
        }));
        s.add(waitFor("the built checkpoint renumbered", () -> {
            Zone cp = over(preSupport(1), Zone.Kind.CHECKPOINT);
            return cp != null && cp.index() == renumbered;
        }, SETTLE));
        s.add(check("renumbering the built checkpoint left the map's checkpoints as they were", () -> {
            Zone cp = over(preSupport(1), Zone.Kind.CHECKPOINT);
            boolean untouched = Arrays.equals(mapZones, Zone.encode(mapZones()));
            SelfTest.log("scenarios: built checkpoint now %s; the map's zones %s", cp == null ? "GONE" : cp.index(), untouched ? "as loaded" : "CHANGED");
            return cp != null && cp.index() == renumbered && untouched;
        }, fail));
    }

    private static int renumbered = -1;
    private static String builtWithMap;

    /** Single player: the server's course for the built track (null in multiplayer, or none). */
    private static String builtTrackKey() {
        if (!singleplayer()) return null;
        var c = net.martipops.surf.server.Runs.course(player().level().dimension(), builtTrack);
        return c == null ? null : c.key();
    }

    private static final int MAP_MIN_Y = 0, MAP_MAX_Y = 250;

    private static List<Step> runTrack() {
        List<Step> r = new ArrayList<>();
        r.add(act("surf movement for the built track", () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
        }));
        r.add(waitFor("standing in the built start", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START
            && ClientPhysics.timerTrack() == builtTrack, SETTLE));
        r.add(doThen("a run of the built track", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.FINISHED, WALK_MAX));
        r.add(act("stop", () -> walking = false));
        return r;
    }

    private static Leaderboard.Entry builtTrackTime() {
        var c = net.martipops.surf.server.Runs.course(player().level().dimension(), builtTrack);
        if (c == null || !c.built()) return null;
        Leaderboard b = net.martipops.surf.server.Times.board(server(), net.martipops.surf.server.Times.trackKey(c.key(), builtTrack));
        for (Style st : Style.values()) {
            Leaderboard.Entry e = b.best(st, player().getUUID());
            if (e != null) return e;
        }
        return null;
    }

    private static int mapBoardSize() {
        var c = net.martipops.surf.server.Runs.course(player().level().dimension());
        return c == null ? -1 : net.martipops.surf.server.Times.board(server(), c.key()).size();
    }

    // 5: past the brush budget in survival.
    /**
     * The budget leg's points: 2 BUDGET_STEP along and BUDGET_SIDE across from 1; 3 BUDGET_AWAY along (past the link
     * reach in survival, Builder.LINK_REACH: a ramp of its own); 4 BUDGET_NEAR along and across from 3.
     */
    private static final int BUDGET_AWAY = 80, BUDGET_STEP = 4, BUDGET_NEAR = 4, BUDGET_SIDE = 3, NODES = 6, STONE = 1024;
    private static final net.minecraft.world.item.Item LINE = net.martipops.surf.SurfMod.nodeItem(net.martipops.surf.core.gen.Node.Kind.LINE);
    private static final net.minecraft.world.item.Item SMOOTH_STONE = net.minecraft.world.item.Items.SMOOTH_STONE;

    /** What the budget leg compares: points, links, the brushes (a fingerprint), line nodes and smooth stone held. */
    private record Snap(int points, int links, String brushes, int nodes, int stone) {
        static Snap now() {
            LocalPlayer p = player();
            return new Snap(BuildView.points().size(), BuildView.links().length / 2, CourseRevision.of(SurfClient.brushes().all(), List.of()),
                p.getInventory().countItem(LINE), p.getInventory().countItem(SMOOTH_STONE));
        }
    }

    private static Snap ramp, halfPipe, beforeIsolated, isolated;
    private static final List<Long> known = new ArrayList<>(), budgetPoints = new ArrayList<>();
    private static int bx, by, bz;

    private static String item(net.minecraft.world.item.Item i) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(i).toString();
    }

    /**
     * Stands the player on a platform, dx along and dz across, facing +X. Each point is placed beside the last (dz),
     * so the last isn't in the crosshair (a click on a point picks it rather than placing one).
     */
    private static void standAt(int dx, int dz) {
        player().connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %d %.1f -90 0", bx + dx + 0.5, by, bz + dz + 0.5));
    }

    /** Right-click the node item at nothing: a point in the air, at the build distance ahead. */
    private static void placePoint() {
        LocalPlayer p = player();
        p.getInventory().setSelectedSlot(1);
        p.setXRot(0);
        Minecraft.getInstance().gameMode.useItem(p, net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    private static long newPoint() {
        return BuildView.points().stream().map(BuildView.Point::id).filter(id -> !known.contains(id)).findFirst().orElse(SurfNet.NodeInfo.NO_NODE);
    }

    private static Step addPoint(String what, BooleanSupplier ready) {
        return doThen(what, ScenarioTest::placePoint, ready, SETTLE);
    }

    private static Step remember(String what) {
        return act(what, () -> {
            long id = newPoint();
            if (id != SurfNet.NodeInfo.NO_NODE) {
                known.add(id);
                budgetPoints.add(id);
            }
        });
    }

    /** 5: a refused in-place edit and a point placed only on its own change nothing else; Z and Y agree. */
    private static long resetAt;

    /**
     * 6: ghosts and detours (bug hunt, 2026-12-15). With a run of ours saved, our ghost race is armed in the start; R
     * mid-run and out of the start at once: the ghosts start again with us (they waited for 10 ticks standing there;
     * single player, where the race can be read). Then a run with a trip to spectator and back: it no longer counts
     * (the timer went on from where it froze, and could finish).
     */
    private static void detours(List<Step> s) {
        Runnable fail = () -> detourOk = false;
        s.add(cmd("gamemode creative"));
        // Its own floor: the budget leg's tidy-up takes the rebuild leg's away.
        s.add(cmd(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:stone", x0 - 3, y0 - 1, z0 - 3, x0 + LONG + FLOOR_PAST, y0 - 1, z0 + 3)));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("the short course again", () -> built(SurfClient.course()), SETTLE));
        s.addAll(run("a run to race", Zone.MAIN));
        s.add(pause(VERDICT_WAIT));
        if (singleplayer()) {
            // The replay leg turns our automatic ghosts off.
            s.add(cmd("surf autoghost on"));
            s.add(cmd(course(SHORT)));
            s.add(act("surf movement in the start", () -> {
                SurfClient.setMode(SurfMode.SURF);
                player().getAbilities().flying = false;
            }));
            s.add(pause(SETTLE));
            s.add(doThen("out of the start into a raced run", () -> walking = true,
                () -> net.martipops.surf.server.Ghosts.raceStart(player().getUUID()) >= 0, SETTLE));
            s.add(pause(INTO_RUN));
            s.add(act("R mid-run", () -> {
                walking = false;
                resetAt = server().getTickCount();
                SurfClient.resetRun();
            }));
            s.add(waitFor("back in the start", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START, SETTLE));
            s.add(doThen("straight out again", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
            s.add(pause(INTO_RUN));
            s.add(check("R and straight out: the ghosts started again with us", () -> {
                long started = net.martipops.surf.server.Ghosts.raceStart(player().getUUID());
                SelfTest.log("scenarios: ghost race started at tick %d, R at %d", started, resetAt);
                return started > resetAt;
            }, fail));
            // A lagging server (half its tick rate): the ghosts keep real time, as the run does, not server ticks.
            s.add(cmd("tick rate " + SLOW_TPS));
            s.add(act("the race clock and the wall clock", () -> {
                lagClock = net.martipops.surf.server.Ghosts.raceClock(player().getUUID());
                lagNanos = System.nanoTime();
            }));
            s.add(pause(LAG_TICKS));
            s.add(check("a lagging server: the ghosts keep real time", () -> {
                double race = net.martipops.surf.server.Ghosts.raceClock(player().getUUID()) - lagClock;
                double wall = (System.nanoTime() - lagNanos) / 1e9;
                SelfTest.log("scenarios: at %d ticks a second, the race clock moved %.2f s in %.2f s", SLOW_TPS, race, wall);
                return lagClock >= 0 && Math.abs(race - wall) <= wall * LAG_SLACK;
            }, fail));
            s.add(cmd("tick rate " + NORMAL_TPS));
            // A best saved mid-race (the race outdated, rebuilt once not running), then R and straight out: the new
            // race must be built and armed with the R, not dropped a tick later with the player already gone.
            s.add(cmd("surf selftest course outdated"));
            s.add(act("R mid-run, the race outdated", () -> {
                walking = false;
                resetAt = server().getTickCount();
                SurfClient.resetRun();
            }));
            s.add(waitFor("back in the start", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START, SETTLE));
            s.add(doThen("straight out again", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
            s.add(pause(INTO_RUN));
            s.add(check("a best, R and straight out: a new race started with us", () -> {
                long started = net.martipops.surf.server.Ghosts.raceStart(player().getUUID());
                SelfTest.log("scenarios: outdated race, R at %d: new race started at tick %d", resetAt, started);
                return started > resetAt;
            }, fail));
            s.add(act("stop", () -> walking = false));
            // Armed in the start, then a detour (spectator) that ends outside it: back as a surfer is no exit from the
            // start, so the race mustn't start (the arm went with the detour).
            s.add(act("R, to stand armed in the start", () -> SurfClient.resetRun()));
            s.add(waitFor("our race armed", () -> net.martipops.surf.server.Ghosts.raceArmed(player().getUUID()), SETTLE));
            s.add(cmd("gamemode spectator"));
            s.add(waitFor("spectator in the start", () -> player().isSpectator(), SETTLE));
            s.add(cmd(String.format(Locale.ROOT, "tp @s %d %d %d", x0 + SHORT / 2, y0, z0)));
            s.add(pause(CMD_TICKS));
            s.add(cmd("gamemode creative"));
            s.add(waitFor("back from spectator", () -> !player().isSpectator(), SETTLE));
            s.add(act("surf movement outside the start", () -> {
                SurfClient.setMode(SurfMode.SURF);
                player().getAbilities().flying = false;
                player().onUpdateAbilities();
            }));
            s.add(pause(SETTLE));
            s.add(check("a detour out of the start: the race didn't start", () -> {
                long started = net.martipops.surf.server.Ghosts.raceStart(player().getUUID());
                SelfTest.log("scenarios: after a spectator detour out of the armed start, race %s",
                    started < 0 ? "not running (ok)" : "STARTED at tick " + started);
                return started < 0;
            }, fail));
        } else {
            // Multiplayer: our ghosts reach our client (mpcheck's watcher, near us, must get none of them).
            s.add(cmd("surf autoghost on"));
            s.add(cmd(course(SHORT)));
            s.add(act("surf movement in the start", () -> {
                SurfClient.setMode(SurfMode.SURF);
                player().getAbilities().flying = false;
                if (Practice.active()) SurfClient.resetRun();
            }));
            s.add(waitFor("our ghost here", () -> ghostsHere() > 0, VERDICT_WAIT));
            s.add(check("our ghosts reach our client", () -> {
                SelfTest.log("scenarios: %d ghost(s) of ours on this client", ghostsHere());
                return ghostsHere() > 0;
            }, fail));
            s.add(doThen("out of the start into a raced run", () -> walking = true,
                () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
            s.add(pause(INTO_RUN));
            s.add(act("stop", () -> walking = false));
        }
        s.add(cmd(course(SHORT)));
        s.add(act("surf movement for the detour", () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
            if (Practice.active()) SurfClient.resetRun();
        }));
        s.add(waitFor("standing in the start for the detour", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START, SETTLE));
        s.add(doThen("out of the start", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
        s.add(pause(INTO_RUN));
        s.add(act("to spectator mid-run", () -> {
            walking = false;
            player().connection.sendCommand("gamemode spectator");
        }));
        s.add(waitFor("spectator", () -> player().isSpectator(), SETTLE));
        s.add(cmd("gamemode creative"));
        s.add(waitFor("back from spectator", () -> !player().isSpectator(), SETTLE));
        s.add(pause(CMD_TICKS));
        s.add(check("a run with a spectator trip no longer counts", () -> {
            SelfTest.log("scenarios: after the trip, timer %s at %d steps", ClientPhysics.timer.state(), ClientPhysics.timer.ticks());
            return ClientPhysics.timer.state() != RunTimer.State.RUNNING;
        }, fail));
        // A build pause whose run a style change ended: resuming is no practice (it said so, practice being off).
        s.add(act("surf movement for the paused run", () -> {
            SurfClient.setMode(SurfMode.SURF);
            player().getAbilities().flying = false;
        }));
        s.add(cmd(course(SHORT)));
        s.add(waitFor("standing in the start for the paused run", () -> ClientPhysics.timer.state() == RunTimer.State.IN_START
            && !Practice.active(), SETTLE));
        s.add(doThen("out of the start", () -> walking = true, () -> ClientPhysics.timer.state() == RunTimer.State.RUNNING, SETTLE));
        s.add(pause(INTO_RUN));
        s.add(act("build pause, then another style", () -> {
            walking = false;
            SurfClient.buildMode(Minecraft.getInstance());
            pausedStyle = SurfClient.style();
            SurfClient.setStyle(pausedStyle == Style.NORMAL ? Style.SIDEWAYS : Style.NORMAL);
        }));
        s.add(pause(CMD_TICKS));
        s.add(check("resuming after the style change says no practice", () -> {
            boolean held = ClientPhysics.paused();
            String msg = Practice.togglePause();
            SurfClient.setStyle(pausedStyle);
            SelfTest.log("scenarios: resumed after a style change: \"%s\", practice %s", msg, Practice.active());
            return held && !Practice.active() && !msg.contains("practice");
        }, fail));
    }

    /** Ghost bodies this client was sent (its own race's only). */
    private static int ghostsHere() {
        int n = 0;
        for (net.minecraft.world.entity.Entity e : Minecraft.getInstance().level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity) n++;
        }
        return n;
    }

    /** The lag check: half the server's tick rate, for this many ticks; the race clock within this share of the wall's. */
    private static final int SLOW_TPS = 10, NORMAL_TPS = 20, LAG_TICKS = 20;
    private static final double LAG_SLACK = 0.2;
    private static double lagClock;
    private static long lagNanos;

    /** The style before the paused-run check changed it, put back after. */
    private static Style pausedStyle = Style.NORMAL;

    private static void budget(List<Step> s) {
        Runnable fail = () -> budgetOk = false;
        String line = item(LINE), stone = item(SMOOTH_STONE);
        s.add(act("survival, on a platform", () -> {
            LocalPlayer p = player();
            SurfClient.setMode(SurfMode.VANILLA);
            p.getAbilities().flying = false;
            p.connection.sendCommand(platform("minecraft:stone"));
            p.connection.sendCommand("effect give @s minecraft:resistance 120 4 true");
            p.connection.sendCommand("gamemode survival");
            p.connection.sendCommand("clear @s " + line);
            p.connection.sendCommand("clear @s " + stone);
            p.connection.sendCommand("item replace entity @s hotbar.1 with " + line + " " + NODES);
            p.connection.sendCommand("give @s " + stone + " " + STONE);
            standAt(0, 0);
            known.clear();
            budgetPoints.clear();
            for (var pt : BuildView.points()) known.add(pt.id());
        }));
        s.add(waitFor("the items", () -> player().getInventory().countItem(LINE) == NODES && player().getInventory().countItem(SMOOTH_STONE) == STONE, SETTLE));
        s.add(addPoint("point 1", () -> newPoint() != SurfNet.NodeInfo.NO_NODE));
        s.add(remember("point 1's id"));
        s.add(act("along to point 2", () -> standAt(BUDGET_STEP, BUDGET_SIDE)));
        s.add(addPoint("point 2, a ramp from point 1", () -> newPoint() != SurfNet.NodeInfo.NO_NODE && BuildView.links().length > 0
            && player().getInventory().countItem(SMOOTH_STONE) < STONE));
        s.add(remember("point 2's id"));
        s.add(act("the ramp", () -> ramp = Snap.now()));
        s.add(doThen("point 1's settings", () -> NodeScreen.query(budgetPoints.get(0)), () -> NodeScreen.shown() != null, SETTLE));
        s.add(doThen("point 1 a half-pipe", () -> {
            var i = NodeScreen.shown();
            var half = net.martipops.surf.core.gen.Profile.RAMP.withType(net.martipops.surf.core.gen.Profile.Type.HALF_PIPE).withWall(HALF_WALL);
            NodeScreen.send(i.withProfile(SurfNet.ProfileInfo.of(half)));
        }, () -> !Snap.now().brushes().equals(ramp.brushes()), SETTLE));
        s.add(waitFor("the half-pipe settled", () -> NodeScreen.shown() != null
            && NodeScreen.shown().profile().profile().type() == net.martipops.surf.core.gen.Profile.Type.HALF_PIPE, SETTLE));
        s.add(act("the half-pipe", () -> halfPipe = Snap.now()));
        s.add(doThen("its ramp cut past the budget", () -> {
            var i = NodeScreen.shown();
            var seg = i.segments().get(0);
            NodeScreen.sendSegment(i.id(), new SurfNet.SegmentInfo(seg.to(), true, seg.curve(), seg.bend(), net.martipops.surf.core.gen.Node.MAX_SEGMENTS));
        }, () -> NodeScreen.shown() != null && NodeScreen.shown().note().startsWith(TOO_FINE), SETTLE));
        s.add(pause(CMD_TICKS * 2));
        s.add(check("the edit past the budget was refused and changed nothing", () -> {
            Snap n = Snap.now();
            SelfTest.log("scenarios: after the refused edit %s (before %s), note \"%s\"", n, halfPipe, NodeScreen.shown() == null ? "" : NodeScreen.shown().note());
            return n.equals(halfPipe);
        }, fail));
        s.add(doThen("Z", () -> {
            Minecraft.getInstance().setScreen(null);
            player().getInventory().setSelectedSlot(1);
            build(SurfNet.Build.UNDO, SurfNet.NodeInfo.NO_NODE);
        }, () -> Snap.now().equals(ramp), SETTLE));
        s.add(check("Z took back the half-pipe (the refused edit was no step): the ramp as it was, its stone back", () -> Snap.now().equals(ramp), fail));
        s.add(doThen("Y", () -> build(SurfNet.Build.REDO, SurfNet.NodeInfo.NO_NODE), () -> Snap.now().equals(halfPipe), SETTLE));
        s.add(check("Y made the half-pipe again", () -> Snap.now().equals(halfPipe), fail));
        // A point on its own (too far to link), a half-pipe cut past the budget; the next point's ramp would be too.
        s.add(act("far along", () -> standAt(BUDGET_AWAY, 0)));
        s.add(waitFor("the chunks far along", () -> loaded(bx + BUDGET_AWAY - 2, bz - 2) && loaded(bx + BUDGET_AWAY + BUDGET_NEAR + 2, bz + BUDGET_SIDE + 2),
            LOAD_WAIT));
        s.add(cmd(farPlatform("minecraft:stone")));
        s.add(act("on the far platform", () -> standAt(BUDGET_AWAY, 0)));
        s.add(pause(CMD_TICKS * 2));
        s.add(addPoint("point 3, on its own", () -> newPoint() != SurfNet.NodeInfo.NO_NODE));
        s.add(remember("point 3's id"));
        s.add(doThen("point 3's settings", () -> NodeScreen.query(budgetPoints.get(2)), () -> NodeScreen.shown() != null
            && NodeScreen.shown().id() == budgetPoints.get(2), SETTLE));
        s.add(doThen("point 3 a half-pipe", () -> {
            var i = NodeScreen.shown();
            var half = net.martipops.surf.core.gen.Profile.RAMP.withType(net.martipops.surf.core.gen.Profile.Type.HALF_PIPE).withWall(HALF_WALL);
            NodeScreen.send(i.withProfile(SurfNet.ProfileInfo.of(half)));
        }, () -> NodeScreen.shown() != null && NodeScreen.shown().profile().profile().type() == net.martipops.surf.core.gen.Profile.Type.HALF_PIPE, SETTLE));
        s.add(act("close", () -> Minecraft.getInstance().setScreen(null)));
        s.add(cmd("surf gen select"));
        s.add(cmd("surf gen set segments " + net.martipops.surf.core.gen.Node.MAX_SEGMENTS));
        s.add(act("near point 3", () -> standAt(BUDGET_AWAY + BUDGET_NEAR, BUDGET_SIDE)));
        s.add(pause(CMD_TICKS * 2));
        s.add(act("before point 4", () -> beforeIsolated = Snap.now()));
        s.add(addPoint("point 4, its ramp past the budget", () -> newPoint() != SurfNet.NodeInfo.NO_NODE
            && player().getInventory().countItem(LINE) == beforeIsolated.nodes() - 1));
        s.add(remember("point 4's id"));
        s.add(pause(CMD_TICKS * 2));
        s.add(check("point 4 is placed on its own: no ramp, no stone, one line node", () -> {
            isolated = Snap.now();
            Snap b = beforeIsolated;
            SelfTest.log("scenarios: before point 4 %s, after %s", b, isolated);
            return isolated.points() == b.points() + 1 && isolated.links() == b.links() && isolated.brushes().equals(b.brushes())
                && isolated.stone() == b.stone() && isolated.nodes() == b.nodes() - 1;
        }, fail));
        s.add(doThen("Z", () -> build(SurfNet.Build.UNDO, SurfNet.NodeInfo.NO_NODE), () -> Snap.now().equals(beforeIsolated), SETTLE));
        s.add(check("Z took point 4 away and gave its line node back", () -> Snap.now().equals(beforeIsolated), fail));
        s.add(doThen("Y", () -> build(SurfNet.Build.REDO, SurfNet.NodeInfo.NO_NODE), () -> Snap.now().equals(isolated), SETTLE));
        s.add(check("Y put point 4 back on its own and took the node again", () -> Snap.now().equals(isolated), fail));
        // Tidied in creative: the points are out of reach from one place, and /surf clear takes them all.
        s.add(act("creative again", () -> {
            LocalPlayer p = player();
            p.connection.sendCommand("clear @s " + line);
            p.connection.sendCommand("clear @s " + stone);
            p.connection.sendCommand("gamemode creative");
            p.connection.sendCommand("surf clear");
            p.connection.sendCommand(platform("minecraft:air"));
            p.connection.sendCommand(farPlatform("minecraft:air"));
            p.connection.sendCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d minecraft:air", x0 - 3, y0 - 1, z0 - 3, x0 + LONG + FLOOR_PAST, y0 - 1, z0 + 3));
        }));
    }

    /** The budget leg's platforms: under points 1 and 2, and under 3 and 4 (a block wider each way than they stand). */
    private static String platform(String block) {
        return String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", bx - 2, by - 1, bz - 2, bx + BUDGET_STEP + 2, by - 1, bz + BUDGET_SIDE + 2, block);
    }

    private static String farPlatform(String block) {
        return String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s", bx + BUDGET_AWAY - 2, by - 1, bz - 2, bx + BUDGET_AWAY + BUDGET_NEAR + 2, by - 1,
            bz + BUDGET_SIDE + 2, block);
    }

    private static final double HALF_WALL = 2;
    /** How the server's refusal of a ramp past the budget starts (Generators.overBudget). */
    private static final String TOO_FINE = "Too fine";
}
