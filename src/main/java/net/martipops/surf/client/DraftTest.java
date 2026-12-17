package net.martipops.surf.client;

import java.util.List;
import java.util.function.IntPredicate;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * The map drafts leg (maps plan M1), run by the self-test after the scenarios (SelfTest holds its schedule meanwhile),
 * in single player and on the dev server. It reads only what a client hears (the save dialog and each save's
 * DraftResult), so it means the same in both:
 *
 * 1. /surf map save with no name opens the save dialog, with what would go in as the server counted it.
 * 2. Save through the dialog (its packet): saved, with a revision.
 * 3. The same build saved again by the command: nothing changed, so the draft is unchanged, with the same revision.
 * 4. A name that isn't one (upper case, a dot) is refused; so is a map the server has already (the self-test's map).
 * 5. (M2) The draft published, then loaded: its course is a saved map's, name~r<revision>. Then unloaded and taken out
 *    (kept aside in the maps folder), so the next run publishes it afresh; the kept-aside copies are deleted
 *    (/surf selftest drafts clean, the self-test draft's only), at the end and at the start.
 *
 * Each step runs once, then waits (at most its ticks) until what it asked for has come; checks log "ok" or "WRONG".
 */
final class DraftTest {
    private DraftTest() {}

    private record Step(String what, Runnable act, IntPredicate until, int max) {}

    /** The draft's name: the self-test's own, so it can be told apart from a player's. */
    static final String NAME = "selftest_draft";
    private static final String BAD_NAME = "Bad.Name";
    /** Ticks: standing still before the first save, the dialog's answer, and a save's (written off the server thread). */
    private static final int BUILD_WAIT = 20, DIALOG_WAIT = 20 * 10, SAVE_WAIT = 20 * 30;
    /** The run on the published map: the surf leg's kick (u/s), its ticks to finish, and the server's verdict's. */
    private static final double RUN_SPEED = 800;
    private static final int RUN_WAIT = 20 * 8, VERDICT_WAIT = 20 * 10;
    /** Blocks: the reset's teleport has landed once the player is this far from where they were sliding. */
    private static final double MOVED = 0.5;
    /** Ticks between the run's logged positions. */
    private static final int TRACE_EVERY = 10;
    /** Ticks after the reset's teleport lands before the kick. */
    private static final int AFTER_TELEPORT = 2;
    private static net.minecraft.world.phys.Vec3 before = net.minecraft.world.phys.Vec3.ZERO;

    /** While the run on the published map goes: hold A into the ramp sliding down it, as the surf leg does. */
    private static boolean surfing;
    /** The strafe key's value (MoveInput's units), as the surf leg holds it. */
    private static final double STRAFE_KEY = -400;
    private static final float FACING_X = -90;

    /** The scripted input while the leg's run goes, else null. */
    static net.martipops.surf.core.MoveInput input() {
        if (!surfing) return null;
        return new net.martipops.surf.core.MoveInput(0, ClientPhysics.velocity().z > 0 ? STRAFE_KEY : 0, FACING_X, 0, false, false);
    }

    private static boolean singleplayer() {
        return Minecraft.getInstance().getSingleplayerServer() != null;
    }
    /** What the self-test's ramp saves as: its one shape and its start and end. */
    private static final String SAVED_COUNTS = "1 brushes, 2 zones", MAIN_TRACK = "Main: start, end";

    private static List<Step> steps;
    private static int at, waited;
    private static boolean started;
    private static SurfNet.DraftResult result;
    private static String firstRevision = "";
    static boolean ok = true;

    /** One tick of the leg; false once it's done. */
    static boolean tick(Minecraft mc, LocalPlayer p, String map) {
        if (steps == null) steps = steps(mc, p, map);
        if (at >= steps.size()) return false;
        Step s = steps.get(at);
        if (!started) {
            s.act().run();
            started = true;
            waited = 0;
            return true;
        }
        if (result == null) result = SaveScreen.takeResult();
        boolean ready = s.until().test(waited);
        if (ready || ++waited >= s.max()) {
            if (!ready) {
                SelfTest.log("drafts: waited %d ticks for %s, in vain (WRONG)", waited, s.what());
                ok = false;
            }
            at++;
            started = false;
        }
        return true;
    }

    private static boolean heard() {
        return result != null;
    }

    private static List<Step> steps(Minecraft mc, LocalPlayer p, String map) {
        return List.of(
            // A build to save: the self-test's ramp (a Ramp Tool shape) with a main start and end (the builder's zones).
            // The spawn is the start's reset point, so where the player slides to doesn't move it.
            new Step("a build to save", () -> {
                p.connection.sendCommand("surf selftest drafts clean"); // a run stopped part way may have left one
                p.connection.sendCommand("surf selftest ramp");
            }, w -> w >= BUILD_WAIT, BUILD_WAIT + 1),
            new Step("the save dialog", () -> {
                SaveScreen.takeResult();
                result = null;
                p.connection.sendCommand("surf map save");
            }, w -> SaveScreen.shown() != null, DIALOG_WAIT),
            new Step("a save through the dialog", () -> {
                SaveScreen dialog = SaveScreen.shown();
                List<String> summary = dialog == null ? List.of() : dialog.info().summary();
                boolean shown = dialog != null && dialog.info().hasStart() && summary.contains(MAIN_TRACK);
                check(shown, "dialog: %s; %s", dialog == null ? "NOT open" : "open, main start " + (dialog.info().hasStart() ? "there" : "MISSING"),
                    String.join(" | ", summary));
                result = null;
                boolean clicked = dialog != null && dialog.saveAs(NAME, "");
                check(clicked, "dialog: Save %s", clicked ? "active and on screen" : "NOT clickable");
            }, w -> heard(), SAVE_WAIT),
            new Step("the same save again", () -> {
                check(result != null && result.ok() && result.revision().length() == 64 && result.message().contains(SAVED_COUNTS), "dialog save: %s", said());
                firstRevision = result == null ? "" : result.revision();
                result = null;
                p.connection.sendCommand("surf selftest drafts");
                p.connection.sendCommand("surf map save " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("a bad name refused", () -> {
                check(result != null && result.ok() && !result.written() && result.revision().equals(firstRevision),
                    "saved again: %s (the same bytes, so unchanged, same revision)", said());
                result = null;
                p.connection.sendCommand("surf map save " + BAD_NAME);
            }, w -> heard(), DIALOG_WAIT),
            new Step("a map's name refused", () -> {
                check(result != null && !result.ok(), "bad name: %s", said());
                result = null;
                // The unchanged save counted against the minute, and the name is checked after the budget.
                p.connection.sendCommand("surf selftest drafts");
                if (!map.isEmpty()) p.connection.sendCommand("surf map save " + map);
            }, w -> map.isEmpty() || heard(), DIALOG_WAIT),
            new Step("the draft published", () -> {
                if (map.isEmpty()) SelfTest.log("drafts: a map's name: no self-test map, not checked");
                else check(result != null && !result.ok() && result.message().contains("has a map called"), "a map's name: %s", said());
                // M2: into the maps folder; its result comes as a save's does.
                result = null;
                p.connection.sendCommand("surf map publish " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("the published map loaded", () -> {
                check(result != null && result.ok() && result.message().startsWith("Published " + NAME), "publish: %s", said());
                // The build it came from goes first: its start and end would time the main track instead of the map's.
                p.connection.sendCommand("surf clear");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> SurfClient.course().equals(savedCourse()), SAVE_WAIT),
            // The load put the player at its spawn, the start's reset point: the surf leg's run again, on the saved map.
            // The load left the player sliding from its spawn: back to it (R), and the kick the tick the teleport lands,
            // so the run starts where the surf leg's does on the ramp it was saved from.
            new Step("settled", () -> {
                check(SurfClient.course().equals(savedCourse()), "published and loaded: course %s (a saved map's: its name and revision)",
                    SurfClient.course());
                SurfClient.setMode(net.martipops.surf.SurfMode.SURF);
            }, w -> w >= BUILD_WAIT, BUILD_WAIT + 1),
            // Placement is atomic: refused for room (the budget taken as full), or failing part way through, a load
            // leaves the loaded map as it was: the same brushes (their ids), zones and course.
            new Step("a placement refused for room", () -> {
                placedBefore = placedNow();
                idsBefore = brushIds();
                courseBefore = SurfClient.course();
                result = null;
                p.connection.sendCommand("surf selftest placement full");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("a placement failing as it goes in", () -> {
                check(result != null && !result.ok() && result.message().startsWith("Too much here"), "placement refused for room: %s", said());
                checkAsItWas("the refused placement");
                result = null;
                p.connection.sendCommand("surf selftest placement adding");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("a placement failing once the map before is out", () -> {
                checkFailedPartWay("as it goes in");
                result = null;
                p.connection.sendCommand("surf selftest placement removing");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> heard(), SAVE_WAIT),
            // The group a restart that kept no record of it would hand out again: refused, both maps kept.
            new Step("a placement into a group in use", () -> {
                checkFailedPartWay("once the map before is out");
                result = null;
                p.connection.sendCommand("surf selftest placement reuse");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> heard(), SAVE_WAIT),
            // Signs failing: the map is in all the same (new brush ids), with its zones and course.
            new Step("a placement whose signs fail", () -> {
                check(result != null && !result.ok() && result.message().contains("still holds"), "placement into a group in use: %s", said());
                checkAsItWas("the placement into a group in use");
                zonesBefore = SurfClient.zones().size();
                p.connection.sendCommand("surf selftest placement signs");
                p.connection.sendCommand("surf load " + NAME);
            }, w -> !java.util.Arrays.equals(brushIds(), idsBefore), SAVE_WAIT),
            new Step("the map in, signs or not", () -> {
                check(SurfClient.zones().size() == zonesBefore, "after the placement whose signs failed: %d zones, %d before", SurfClient.zones().size(), zonesBefore);
                check(SurfClient.course().equals(courseBefore), "after the placement whose signs failed: course %s, %s before", SurfClient.course(), courseBefore);
            }, w -> true, 1),
            new Step("back at its spawn", () -> {
                before = p.position();
                p.connection.sendCommand("surf reset");
            }, w -> p.position().distanceTo(before) > MOVED, DIALOG_WAIT),
            // The teleport's own step clears the velocity: the kick after it.
            new Step("the teleport done", () -> { }, w -> w >= AFTER_TELEPORT, AFTER_TELEPORT + 1),
            new Step("its finish", () -> {
                SelfTest.log("drafts: the run starts at %.2f %.2f %.2f, yaw %.0f", p.getX(), p.getY(), p.getZ(), p.getYRot());
                if (singleplayer()) net.martipops.surf.server.ServerSurf.lastRefusal = null;
                surfing = true;
                ClientPhysics.kick(new net.martipops.surf.core.V3(RUN_SPEED, 0, 0));
            }, w -> {
                if (w % TRACE_EVERY == 0) {
                    SelfTest.log("drafts: run tick %d at %.2f %.2f %.2f, %.0f u/s, on a ramp %s, timer %s", w, p.getX(), p.getY(), p.getZ(),
                        ClientPhysics.speed(), ClientPhysics.surfingRamp(), ClientPhysics.timer.state());
                }
                return ClientPhysics.timer.state() == net.martipops.surf.core.RunTimer.State.FINISHED;
            }, RUN_WAIT),
            new Step("its verdict", () -> surfing = false, w -> true, 1),
            new Step("its verdict heard", () -> check(ClientPhysics.timer.state() == net.martipops.surf.core.RunTimer.State.FINISHED, "run on the saved map: %s, at %.1f %.1f %.1f",
                ClientPhysics.timer.state(), p.getX(), p.getY(), p.getZ()), w -> singleplayer() ? net.martipops.surf.server.ServerSurf.lastRefusal != null : w >= VERDICT_WAIT,
                VERDICT_WAIT + 1),
            new Step("the published map taken out", () -> {
                // Practice: on no board (single player hears the server's reason; on a server, the board stays empty).
                if (singleplayer()) {
                    String why = net.martipops.surf.server.ServerSurf.lastRefusal;
                    check(net.martipops.surf.server.ServerSurf.SAVED_MAP_PRACTICE.equals(why), "its finish: %s", why);
                    // Nor kept as a run: the verdict above is given in the same call that would save it.
                    var server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
                    java.nio.file.Path kept = net.martipops.surf.server.Runs.dir(server, savedCourse())
                        .resolve(p.getUUID() + net.martipops.surf.core.replay.RunReplay.EXTENSION);
                    check(!java.nio.file.Files.exists(kept), "its run kept: %s (practice: none)", java.nio.file.Files.exists(kept));
                }
                // The board the server sent is the saved course's (not none, nor another's), and empty.
                var board = SurfClient.board();
                boolean ours = board != null && SurfClient.course().equals(savedCourse());
                int times = board == null ? -1 : board.size(net.martipops.surf.core.Style.NORMAL);
                check(ours && times == 0, "its board: %s, %d times (practice: none)", ours ? "the saved course's" : "not the saved course's", times);
                p.connection.sendCommand("surf unload");
                result = null;
                p.connection.sendCommand("surf map remove " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("taken out twice", () -> {
                check(result != null && result.ok() && result.message().startsWith("Took " + NAME), "take out: %s", said());
                // Gone from the library: a second time finds no saved map of that name.
                result = null;
                p.connection.sendCommand("surf map remove " + NAME);
            }, w -> heard(), SAVE_WAIT),
            new Step("the kept-aside copy cleared", () -> {
                check(result != null && !result.ok() && result.message().contains("no saved map called " + NAME), "take out again: %s", said());
                check(!SurfClient.course().equals(savedCourse()), "unloaded: course now \"%s\"", SurfClient.course());
                // Taking out keeps the file aside; the self-test's own go, so runs don't pile them up.
                p.connection.sendCommand("surf selftest drafts clean");
            }, w -> w >= BUILD_WAIT, BUILD_WAIT + 1),
            new Step("the end", () -> {}, w -> true, 1));
    }

    /** The course the published draft loads as: its name, then its revision's short key. */
    private static String savedCourse() {
        return firstRevision.isEmpty() ? "(no revision)" : net.martipops.surf.core.CourseNames.saved(NAME, firstRevision);
    }

    /**
     * What's placed, as the client has it, and the whole zone lists it has been sent (a placement that changed nothing
     * sends none); in single player also the server's loaded group and course edits (a failed placement is no edit,
     * so a run in flight keeps its finish): equal means unchanged and untold.
     */
    private static String placedNow() {
        long[] ids = brushIds();
        var mc = net.minecraft.client.Minecraft.getInstance();
        boolean sp = singleplayer() && mc.player != null;
        Object group = sp ? net.martipops.surf.server.ServerSurf.loadedGroup(mc.player.level().dimension()) : "-";
        Object edits = sp ? net.martipops.surf.server.ServerSurf.edits(mc.player.level().dimension()) : "-";
        return java.util.Arrays.hashCode(ids) + "/" + ids.length + " brushes, " + SurfClient.zones().size() + " zones, course "
            + SurfClient.course() + ", group " + group + ", " + SurfClient.zoneLists() + " zone lists sent, " + edits + " edits";
    }

    private static long[] brushIds() {
        return SurfClient.brushes().all().stream().mapToLong(b -> b.id).sorted().toArray();
    }

    private static String placedBefore = "";
    private static long[] idsBefore = new long[0];
    private static String courseBefore = "";
    private static int zonesBefore;

    private static void checkAsItWas(String after) {
        String now = placedNow();
        check(now.equals(placedBefore), "after %s: the map as it was (%s; before %s)", after, now, placedBefore);
    }

    private static void checkFailedPartWay(String where) {
        check(result != null && !result.ok() && result.message().contains("failed part way") && result.message().contains("as it was"),
            "placement failing %s: %s", where, said());
        checkAsItWas("the placement failing " + where);
    }

    private static String said() {
        return result == null ? "nothing heard" : (result.ok() ? (result.written() ? "written" : "unchanged") : "refused") + ", \"" + result.message() + "\"";
    }

    private static void check(boolean good, String fmt, Object... args) {
        ok &= good;
        SelfTest.log("drafts: " + fmt + " (" + (good ? "ok" : "WRONG") + ")", args);
    }
}
