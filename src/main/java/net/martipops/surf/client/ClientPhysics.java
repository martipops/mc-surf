package net.martipops.surf.client;

import java.util.List;

import net.martipops.surf.SurfMode;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.CourseWorld;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.Tick;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.RampbugDetector;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.StrafeSync;
import net.martipops.surf.core.Tracer;
import net.martipops.surf.core.Tracks;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.replay.RunRecorder;
import net.martipops.surf.core.replay.RunReplay;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Runs the player's movement at its own fixed rate (66.67 or 100 steps a second), every rendered frame, decoupled
 * from Minecraft's 20 ticks. The player entity is placed at the interpolated result each frame; Minecraft's own
 * movement is switched off (PlayerTravelMixin) while a mode is on, and its tick sends the position to the server.
 *
 * <p>AGENTS / PORTERS: see docs/physics.md section 12 (fixed-rate loop, interpolation, teleports).
 */
public final class ClientPhysics {
    /** Never more than this many steps in one frame (after a hitch the simulation slows instead of spiralling). */
    private static final int MAX_STEPS_PER_FRAME = 20;
    /** A frame gap longer than this (seconds) is a pause, not time to simulate. */
    private static final double MAX_FRAME_GAP = 0.25;
    /** The entity moved this far (blocks) from where we put it: a teleport, so start over from there. */
    private static final double TELEPORT_DISTANCE = 1.0;
    /**
     * The server said the awaited R is done (RunControl.RESET_DONE with its id), or Practice.NO_RESET: the next step
     * starts over from where the entity is, standing still, however near (a reset under TELEPORT_DISTANCE isn't seen
     * as a teleport), and practice ends.
     */
    private static int resetAck = Practice.NO_RESET;
    /** How far the last server reset taken moved the player (blocks; NaN if unknown), and how many were taken. */
    private static double lastResetMove = Double.NaN;
    private static int resetsTaken;

    /**
     * The server carried out R number id: kept for the next step if it's the R still awaited; any other (an R from
     * before a checkpoint was restored, say) is stale and dropped here. In build mode it's dropped at the next step
     * (practice stays on while building).
     */
    static void resetDone(int id) {
        if (Practice.awaits(id)) resetAck = id;
    }

    /** Practice re-entered: a done already received no longer counts. */
    static void dropResetAck() {
        resetAck = Practice.NO_RESET;
    }

    /** Whether a reset's done is waiting for the next step (the self-test). */
    static boolean resetAckPending() {
        return resetAck != Practice.NO_RESET;
    }

    static double lastResetMove() {
        return lastResetMove;
    }

    static int resetsTaken() {
        return resetsTaken;
    }
    /** Blocks queried per trace above this are skipped (a bad position, not a real move). */

    private static MoveState state;
    private static MoveState prev;
    private static double accumulator;
    private static long lastNanos;
    private static LocalPlayer owner;
    private static Vec3 written;
    private static double lastSpeed;
    /** Physics steps run since the game started (the self-test measures in simulated time). */
    static long totalSteps;

    private ClientPhysics() {}

    /** The player's speed in units per second, horizontal (for the HUD). */
    public static double speed() {
        return lastSpeed;
    }

    public static boolean surfingRamp() {
        return state != null && !state.onGround && state.lastPlane != null && state.lastPlane.y > 0.05 && state.lastPlane.y < 0.7;
    }

    /** The simulated velocity in units per second, or zero. */
    static V3 velocity() {
        return state == null ? V3.ZERO : state.vel;
    }

    /** Sets the simulated velocity (the self-test's push onto the ramp). */
    static void kick(V3 vel) {
        if (state != null) state.vel = vel;
    }

    /** The input of the last physics step (after the style's filter), for the HUD's keys line. */
    private static MoveInput lastInput = MoveInput.NONE;

    public static MoveInput lastInput() {
        return lastInput;
    }

    /** The run timer's state (for the API). */
    public static RunTimer.State timerState() {
        return timer.state();
    }

    /** The run timer's steps so far (for the API). */
    public static long timerTicks() {
        return timer.ticks();
    }

    public static boolean controlling() {
        return state != null && owner != null && !building;
    }

    // --- practice pause (docs/practice-plan.md): freeze in place, optionally fly off to build, resume exactly ---

    /** The state frozen by a pause (null: not paused) and the view then. */
    private static MoveState paused;
    private static float pausedYaw, pausedPitch;
    /** While paused: Minecraft moves the player (creative flight) instead of us. */
    private static boolean building;
    /** Build mode switched the game mode to creative: back to this on resume (null: it didn't). */
    private static net.minecraft.world.level.GameType buildFrom;
    /**
     * Build mode asked for creative and waits for it: the player stays held at the paused spot (never falls), and
     * flies once the server grants flight, or stays paused if it doesn't by buildWaitUntil (System.nanoTime).
     */
    private static boolean buildWaiting;
    private static long buildWaitUntil;
    /** How long build mode waits for the server to grant creative before giving up, seconds. */
    static final double CREATIVE_WAIT_SECONDS = 3;
    /**
     * The game modes this client asked the server for and hasn't seen arrive yet (until askedUntil), so a change it
     * asked for is never taken for someone else's switch to creative.
     */
    private static final java.util.ArrayDeque<net.minecraft.world.level.GameType> asked = new java.util.ArrayDeque<>();
    private static long askedUntil;
    /** Build mode ended while its creative was still on the way: the game mode to go back to once it lands. */
    private static net.minecraft.world.level.GameType restoreTo;
    /** The self-test's stand-in for a server that refuses /gamemode: asks are recorded but never sent. */
    static boolean refuseGameModeForTest;
    /** The first step after a resume is marked (core/Marks.RESUMED) in run history. */
    private static boolean resumedPending;
    /**
     * The pause holds a run (a build pause: the Creative/Build key, or creative mid-run): its timer and recording are
     * kept as they froze, and go on from there on resume. False for a practice pause, which drops the run.
     */
    private static boolean runHeld;
    /**
     * The run went on after a build pause: it still times and finishes, but never goes to the boards (the map may
     * have changed under it, and the server's clock saw the pause). Cleared when the next run starts.
     */
    private static boolean builtDuringRun;
    /** The game mode last seen while a movement mode ran (a switch to creative mid-run is seen by its change). */
    private static net.minecraft.world.level.GameType lastGameMode;

    static boolean paused() {
        return paused != null;
    }

    static boolean building() {
        return building;
    }

    /** The frozen state (the HUD's speed and the self-test), or null. */
    static MoveState pausedState() {
        return paused;
    }

    /** Freezes the player where they are, velocity and view kept; false outside a movement mode. */
    static boolean pause() {
        if (state == null || owner == null || paused != null) return false;
        ClientHistory.end();
        paused = state.copy();
        pausedYaw = owner.getYRot();
        pausedPitch = owner.getXRot();
        timer.reset();
        recorder.reset();
        return true;
    }

    /** Resumes from the frozen state (wherever building took the player), the view as it was; false if not paused. */
    static boolean resume() {
        if (paused == null || owner == null) return false;
        endBuild();
        state = paused.copy();
        prev = state.copy();
        accumulator = 0;
        lastNanos = System.nanoTime();
        owner.setYRot(pausedYaw);
        owner.yRotO = pausedYaw;
        owner.setXRot(pausedPitch);
        owner.xRotO = pausedPitch;
        paused = null;
        resumedPending = true;
        // A held run goes on from its frozen timer and recording, but no longer counts for the boards.
        if (runHeld()) builtDuringRun = true;
        runHeld = false;
        place(owner, state.pos.mul(ClientConfig.blocksPerUnit()), state, ClientConfig.blocksPerUnit());
        return true;
    }

    /** Ends a pause without going back (R, a mode change, leaving): nothing restored, a held run dropped. */
    static void dropPause() {
        endBuild();
        if (runHeld) {
            timer.reset();
            recorder.reset();
        }
        runHeld = false;
        paused = null;
    }

    /**
     * Whether the pause holds a run, frozen to go on from (a build pause). Only while its timer still runs and
     * practice is off: anything that reset the timer meanwhile (a style or physics change, a saved location, the
     * server stopping the run, the replay viewer) leaves a practice pause, not a run to resume.
     */
    static boolean runHeld() {
        return runHeld && timer.state() == RunTimer.State.RUNNING && !Practice.active();
    }

    /** Whether the pause held a run that has since ended (its timer reset meanwhile): nothing to go on with. */
    static boolean heldRunLost() {
        return runHeld && !runHeld();
    }

    /** Whether this run went on after a build pause: it won't count for the boards. */
    static boolean builtDuringRun() {
        return builtDuringRun;
    }

    /** The last finish kept off the boards for a build pause, in steps (-1: none yet), for the self-test. */
    static long lastBuiltFinish = -1;

    /**
     * Creative/Build: mid-run, the run stops where it is (position, velocity, view, timer and recording kept, nothing
     * steps) and the player flies from that spot to build; the pause key or the run's mode key goes on with it
     * exactly, R drops it. Not mid-run: a practice pause and build mode. from: the game mode to go back to on resume
     * when the player already switched to creative (null: build mode switches, and back, itself). The message to
     * show, or null outside a movement mode.
     */
    static String buildPause(net.minecraft.world.level.GameType from) {
        if (state == null || owner == null) return null;
        if (building || buildWaiting) return "Already building: " + SurfClient.key(SurfClient.PAUSE_KEY) + " goes on from where you paused";
        boolean run = paused == null && timer.state() == RunTimer.State.RUNNING && !Practice.active();
        if (run) {
            ClientHistory.end();
            paused = state.copy();
            pausedYaw = owner.getYRot();
            pausedPitch = owner.getXRot();
            runHeld = true;
        } else if (paused == null) {
            String msg = Practice.togglePause();
            if (paused == null) return msg;
        }
        // A full stop at the exact frozen spot (place lands the player there; build mode takes off from it, standing
        // still, none of the run's speed carried into the flight).
        double s = ClientConfig.blocksPerUnit();
        place(owner, paused.pos.mul(s), paused, s);
        String build = toggleBuild();
        if (from != null && buildFrom == null && from != net.minecraft.world.level.GameType.CREATIVE) buildFrom = from;
        return runHeld ? "Run paused at " + RunTimer.format(timer.ticks() / ClientConfig.effectivePhysics().tickRate()) + ". " + build
            + ". " + SurfClient.key(SurfClient.PAUSE_KEY) + " goes on from here, R drops it (a run you built during isn't ranked)"
            : "Paused (practice). " + build;
    }

    /**
     * While paused: hands movement to Minecraft (flying, switching to creative where the game mode doesn't allow it
     * and the player may), or takes it back to the frozen spot. Returns the message to show.
     */
    static String toggleBuild() {
        if (paused == null || owner == null) return "Build mode works while paused";
        if (building || buildWaiting) {
            endBuild();
            place(owner, paused.pos.mul(ClientConfig.blocksPerUnit()), paused, ClientConfig.blocksPerUnit());
            return "Back at the paused spot (still paused)";
        }
        if (owner.getAbilities().mayfly) {
            takeOff(owner);
            return "Building: fly and build; the pause key puts you back where you paused";
        }
        // Creative first: held at the paused spot until the server grants it (frame), so nobody falls meanwhile.
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode == null) return "Can't build here: no game mode";
        buildFrom = mc.gameMode.getPlayerMode();
        askGameMode(net.minecraft.world.level.GameType.CREATIVE);
        buildWaiting = true;
        buildWaitUntil = System.nanoTime() + (long) (CREATIVE_WAIT_SECONDS * 1e9);
        return "Asking for creative to build: held here until it comes";
    }

    /** Build mode starts: Minecraft's flight from where the player is held, standing still. */
    private static void takeOff(LocalPlayer p) {
        building = true;
        buildWaiting = false;
        written = null;
        p.setDeltaMovement(Vec3.ZERO);
        // Minecraft ends flight for a player on the ground: paused mid-stride, they take off from where they stand.
        p.setOnGround(false);
        p.getAbilities().flying = true;
    }

    /** Sends /gamemode, remembering it was asked for here (or only remembers it, for the self-test's refusal). */
    private static void askGameMode(net.minecraft.world.level.GameType m) {
        asked.add(m);
        askedUntil = System.nanoTime() + (long) (CREATIVE_WAIT_SECONDS * 1e9);
        if (owner != null && !refuseGameModeForTest) owner.connection.sendCommand("gamemode " + m.getName());
    }

    /**
     * Build mode ends (or its wait): back to the game mode it left, now if creative arrived, or once the creative
     * still on the way lands (restoreTo). A refused creative leaves nothing to undo.
     */
    private static void endBuild() {
        if (!building && !buildWaiting) return;
        if (owner != null && building) owner.getAbilities().flying = false;
        Minecraft mc = Minecraft.getInstance();
        var gm = mc.gameMode == null ? null : mc.gameMode.getPlayerMode();
        if (buildFrom != null) {
            // Still on the way: undone once it lands (watchGameMode). Landed: undone now.
            if (asked.contains(net.minecraft.world.level.GameType.CREATIVE) && gm != net.minecraft.world.level.GameType.CREATIVE) restoreTo = buildFrom;
            else if (gm != buildFrom) askGameMode(buildFrom);
        }
        building = false;
        buildWaiting = false;
        buildFrom = null;
    }

    /**
     * Each frame: a change of game mode is either one asked for here (taken off the list; a creative that lands
     * after build mode ended is undone) or someone else's, and a switch to creative mid-run holds the run (as the
     * Creative/Build key). Asks the server never answered are forgotten after CREATIVE_WAIT_SECONDS.
     */
    private static void watchGameMode(Minecraft mc, LocalPlayer p) {
        net.minecraft.world.level.GameType gm = mc.gameMode == null ? null : mc.gameMode.getPlayerMode();
        if (gm != lastGameMode && gm != null) {
            boolean ours = asked.remove(gm);
            if (ours && gm == net.minecraft.world.level.GameType.CREATIVE && restoreTo != null && !building) {
                askGameMode(restoreTo);
                restoreTo = null;
            } else if (!ours && gm == net.minecraft.world.level.GameType.CREATIVE && lastGameMode != null && !building && !buildWaiting
                && paused == null && timer.state() == RunTimer.State.RUNNING && !Practice.active()) {
                String msg = buildPause(lastGameMode);
                if (msg != null) p.sendOverlayMessage(net.minecraft.network.chat.Component.literal(msg));
            }
        }
        lastGameMode = gm;
        if (!asked.isEmpty() && System.nanoTime() > askedUntil) {
            asked.clear();
            restoreTo = null;
        }
    }

    /** The movement state itself, read only (Media's autopilot reads it each step), or null outside a movement mode. */
    static MoveState stateNow() {
        return controlling() ? state : null;
    }

    /** A copy of the movement state (saveloc), or null outside a movement mode. */
    static MoveState snapshot() {
        return controlling() ? state.copy() : null;
    }

    /** Puts the player back in a saved state, looking where they looked (tele); false outside a movement mode. */
    static boolean restore(MoveState saved, float yaw, float pitch) {
        if (state == null || owner == null) return false;
        ClientHistory.end();
        if (paused != null) {
            // Paused: the checkpoint becomes the frozen spot (a look before resuming from it).
            endBuild();
            paused = saved.copy();
            pausedYaw = yaw;
            pausedPitch = pitch;
        }
        state = saved.copy();
        prev = state.copy();
        accumulator = 0;
        owner.setYRot(yaw);
        owner.yRotO = yaw;
        owner.setXRot(pitch);
        owner.xRotO = pitch;
        timer.reset();
        recorder.reset();
        place(owner, state.pos.mul(ClientConfig.blocksPerUnit()), state, ClientConfig.blocksPerUnit());
        return true;
    }

    /** Called each frame before the world is drawn. */
    public static void frame(Minecraft mc) {
        LocalPlayer p = mc.player;
        SurfMode mode = SurfClient.mode();
        if (p == null || mc.level == null || !mode.active() || p.isSpectator() || p.isPassenger() || p.isDeadOrDying()) {
            if (state != null) exit(p);
            return;
        }
        long now = System.nanoTime();
        double s = ClientConfig.blocksPerUnit();
        if (state == null || owner != p) enter(p, s);
        watchGameMode(mc, p);
        if (mc.isPaused() || paused != null || ReplayView.active()) {
            lastNanos = now;
            accumulator = 0;
            // Practice pause (and the replay viewer): held exactly where it froze, velocity kept, nothing steps;
            // building lets Minecraft move.
            if ((paused != null || ReplayView.active()) && !building) place(p, state.pos.mul(s), state, s);
            if (building) {
                written = null;
                resetAck = Practice.NO_RESET; // R while building: practice stays on (it ends with an R after building)
            }
            // Waiting for creative, held at the paused spot: take off once flight is granted, or stay paused.
            if (buildWaiting) {
                if (p.getAbilities().mayfly) {
                    takeOff(p);
                    p.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Creative: fly and build; "
                        + SurfClient.key(SurfClient.PAUSE_KEY) + " goes back to where you paused"));
                } else if (now > buildWaitUntil) {
                    buildWaiting = false;
                    buildFrom = null;
                    p.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Creative wasn't granted: still paused here; "
                        + SurfClient.key(SurfClient.PAUSE_KEY) + " goes on"));
                }
            }
            return;
        }
        // Someone else moved the player (a teleport, a respawn, /surf reset): carry on from there, standing still.
        Vec3 cur = p.position();
        int ack = resetAck;
        resetAck = Practice.NO_RESET;
        // R's reset, done by the server (and still the one awaited): the player is where it put them, so practice
        // ends and runs count again (the timer still needs the start zone).
        boolean reset = ack != Practice.NO_RESET && Practice.takeReset(ack);
        if (reset) {
            lastResetMove = written == null ? Double.NaN : cur.distanceTo(written);
            resetsTaken++;
        }
        if (reset || written != null && cur.distanceToSqr(written) > TELEPORT_DISTANCE * TELEPORT_DISTANCE) {
            if (SelfTest.ON) SelfTest.log("%s: %s -> %s", reset ? "server reset" : "teleport seen", written, cur);
            ClientHistory.end();
            state = new MoveState();
            state.pos = new V3(cur.x / s, cur.y / s, cur.z / s);
            prev = state.copy();
            accumulator = 0;
        }

        MoveConfig cfg = ClientConfig.config(mode);
        double interval = cfg.tickInterval();
        double gap = Math.min((now - lastNanos) / 1e9, MAX_FRAME_GAP);
        lastNanos = now;
        accumulator += gap;
        CourseWorld world = world(mc);
        Tracer tracer = world.tracer(s);
        RampbugDetector detector = new RampbugDetector(cfg, s);
        int steps = 0;
        while (accumulator >= interval && steps < MAX_STEPS_PER_FRAME) {
            prev = state.copy();
            MoveInput in = input(mc, p, cfg);
            lastInput = in;
            // A step can start or end a saved map's run: the world it collides with follows (the cache keeps it).
            CourseWorld here = world(mc);
            if (here != world) {
                world = here;
                tracer = world.tracer(s);
            }
            // The step the server's run verification replays too (core/Tick): pushes, the move, trigger_teleports.
            Zone teleported = Tick.step(state, in, cfg, tracer, world.zones, s, lastCheckpointZone(), detector, totalSteps);
            rampbug(detector.last(), s);
            if ((state.marks & net.martipops.surf.core.Marks.DETECTOR) != 0) markedSteps++;
            if (resumedPending) {
                state.marks |= net.martipops.surf.core.Marks.RESUMED;
                resumedPending = false;
            }
            sync.step(!state.onGround && state.lastPlane == null, in.yaw(), in.sideMove());
            if (teleported != null) {
                // A map's trigger_teleport sent us to its destination, facing its yaw: no interpolation across it.
                p.setYRot(teleported.yaw());
                p.yRotO = teleported.yaw();
                prev = state.copy();
            }
            timerStep(s, in, cfg);
            if (tap != null) {
                tap.add(frame(s, in));
                tapConfig = cfg;
                tapScale = s;
            }
            accumulator -= interval;
            steps++;
            totalSteps++;
        }
        if (steps == MAX_STEPS_PER_FRAME) accumulator = 0;
        double a = Math.min(1, accumulator / interval);
        V3 pos = prev.pos.add(state.pos.sub(prev.pos).mul(a)).mul(s);
        place(p, pos, state, s);
        lastSpeed = state.vel.horizontalLength();
    }


    /** Rampbug detector events this session: bugs (seams, bevels, stops) and real geometry (walls, landings...). */
    static int rampbugs, rampbugGeometry;
    /** Steps whose marks (run history) carry Marks.DETECTOR. */
    static long markedSteps;
    /** The last bug event, or null. */
    static RampbugDetector.Event lastRampbug;

    /**
     * A step the rampbug detector flagged (core/RampbugDetector; the step's marks carry it into run history): bugs go
     * to the log with the tick, position, normals and speeds; real geometry is only counted (and logged in self-test).
     */
    private static void rampbug(RampbugDetector.Event e, double scale) {
        if (e == null) return;
        V3 at = e.pos().mul(scale);
        String where = String.format(java.util.Locale.ROOT, "%s (block %.1f %.1f %.1f, %s)", e.describe(), at.x, at.y, at.z,
            ClientConfig.cssRampbugs ? "CS:S rampbugs on" : "fixes on");
        if (e.cause().bug) {
            rampbugs++;
            lastRampbug = e;
            net.martipops.surf.SurfMod.LOG.info("Rampbug detector: {}", where);
        } else {
            rampbugGeometry++;
            if (SelfTest.ON) SelfTest.log("rampbug detector (real geometry): %s", where);
        }
    }

    /** The checkpoint zone the running run touched last (where a checkpoint reset sends you), or null. */
    static Zone lastCheckpointZone() {
        int cp = timer.lastCheckpoint();
        if (cp == RunTimer.NO_CHECKPOINT) return null;
        for (Zone z : timedZones()) if (z.kind() == Zone.Kind.CHECKPOINT && z.track() == timerTrack && z.index() == cp) return z;
        return null;
    }

    /**
     * The zones the timer sees (core CourseWorld.timedZones, as the server's RunCheck): while it stands in or runs a
     * saved map's track that placement's own, and nothing else inside its play volume, so a start of someone else's
     * crossing the course can't switch the run; otherwise all of them, so any start can be found.
     */
    private static List<Zone> timedZones() {
        List<Zone> zones = SurfClient.zones();
        RunTimer.State st = timer.state();
        return st == RunTimer.State.IN_START || st == RunTimer.State.RUNNING ? isolated.timedZones(SurfClient.brushes(), zones, timerTrack) : zones;
    }

    /** The saved map's own world while a run on its track is timed (plan I1), kept between steps. */
    private static final CourseWorld.Cache isolated = new CourseWorld.Cache();
    private static CourseWorld open;

    /**
     * What the next step collides with and fires (core/CourseWorld): while the timer stands in or runs a saved map's
     * track, only that map's brushes and zones, as the server verifies the run; otherwise everything here, the
     * world's blocks too. The run-up before the start isn't replayed by the server, so it stays open.
     */
    static CourseWorld world(Minecraft mc) {
        List<Zone> zones = SurfClient.zones();
        RunTimer.State st = timer.state();
        if (st == RunTimer.State.IN_START || st == RunTimer.State.RUNNING) {
            int g = CourseWorld.isolatedGroup(zones, timerTrack);
            if (g != CourseWorld.OPEN) return isolated.isolated(SurfClient.brushes(), zones, g);
        }
        BrushSet all = SurfClient.brushes();
        if (open == null || open.brushes != all || open.zones != zones || openLevel != mc.level) {
            open = CourseWorld.open(all, blocks(mc.level), zones);
            openLevel = mc.level;
        }
        return open;
    }

    private static Level openLevel;

    /** The run timer, advanced once per physics step (docs/physics.md section 17). */
    static final RunTimer timer = new RunTimer();
    /** Strafe sync per jump (docs/physics.md section 18). */
    static final StrafeSync sync = new StrafeSync();
    private static final List<Integer> touchedCheckpoints = new java.util.ArrayList<>();
    /** The track the timer runs: main, or bonus N (core/Tracks). */
    private static int timerTrack = Zone.MAIN;

    /** The timed track (main or bonus N). */
    public static int timerTrack() {
        return timerTrack;
    }

    /**
     * For the self-test: while not null, every step's frame as a run's recording has it (the upload's, which the
     * server verifies), with the config and scale it was stepped with.
     */
    static List<RunReplay.Frame> tap;
    static MoveConfig tapConfig;
    static double tapScale;

    /** Times the seam fix slipped a seam since the state began (the self-test). */
    static long rampbugFixes() {
        return state == null ? 0 : state.rampbugFixes;
    }

    /** Steps kept from before leaving the start zone: one second at 66.67 steps/s. */
    private static final int RUN_UP_STEPS = 67;
    /** The run being recorded (docs/replays.md), uploaded to the server after a finish. */
    static final RunRecorder recorder = new RunRecorder(RUN_UP_STEPS);

    private static void timerStep(double s, MoveInput in, MoveConfig cfg) {
        List<Zone> zones = timedZones();
        boolean any = false;
        for (Zone z : zones) any |= z.timer();
        if (!any) {
            ClientHistory.step(state, in, timer, null, false, Practice.active());
            return;
        }
        V3 maxs = state.ducked ? Movement.DUCK_MAXS : Movement.HULL_MAXS;
        V3 lo = state.pos.add(Movement.HULL_MINS).mul(s), hi = state.pos.add(maxs).mul(s);
        // Standing in a track's start times that track (another track's run is dropped); only its own checkpoints
        // and end count.
        // Which group times each track: from all the zones, as the server's RunCheck (seeing some doesn't change it).
        Tracks.Touch touch = Tracks.touch(zones, SurfClient.zones(), timerTrack, lo.x, lo.y, lo.z, hi.x, hi.y, hi.z);
        if (touch.start() != Tracks.NONE && touch.start() != timerTrack) {
            timerTrack = touch.start();
            timer.reset();
            recorder.reset();
        }
        boolean inStart = touch.start() == timerTrack, inEnd = touch.end();
        touchedCheckpoints.clear();
        touchedCheckpoints.addAll(touch.checkpoints());
        if (Practice.active()) {
            // A saved location was used: no run counts until a reset (R).
            timer.reset();
            recorder.reset();
            ClientHistory.step(state, in, timer, null, true, true);
            HistoryGhost.step(state.pos.x * s, state.pos.y * s, state.pos.z * s, timer, cfg.tickRate);
            return;
        }
        RunTimer.Event e = timer.step(inStart, inEnd, touchedCheckpoints);
        // A new run (back in the start, or the timer reset): it counts again.
        if (timer.state() == RunTimer.State.IN_START || timer.state() == RunTimer.State.IDLE) builtDuringRun = false;
        if (e != null) {
            if (builtDuringRun && e.type() == RunTimer.EventType.FINISHED) {
                // Built during: the time is shown, but no finish goes to the server (no board, no PB recording).
                lastBuiltFinish = e.ticks();
                if (owner != null) {
                    owner.sendOverlayMessage(net.minecraft.network.chat.Component.literal("Finished " + RunTimer.format(e.ticks() / cfg.tickRate)
                        + ": not ranked (you built during this run)"));
                }
                if (SelfTest.ON) SelfTest.log("finish kept off the boards (built during the run): %d steps", e.ticks());
            } else {
                SurfClient.onTimerEvent(e);
                // Not for a finish kept off the boards: to other mods, a finish is one that counted.
                net.martipops.surf.api.SurfClientApi.fireRun(e);
            }
        }
        ClientHistory.step(state, in, timer, e, true, builtDuringRun);
        HistoryGhost.step(state.pos.x * s, state.pos.y * s, state.pos.z * s, timer, cfg.tickRate);
        recorder.step(frame(s, in), timer, e, cfg.tickRate);
        RunRecorder.Run run = recorder.takeFinished();
        if (run != null && !builtDuringRun) upload(run, cfg);
    }

    /** This step as a replay frame, in Minecraft blocks and degrees (the server turns it into the map's units). */
    private static RunReplay.Frame frame(double s, MoveInput in) {
        V3 at = state.pos.mul(s);
        int b = (in.forwardMove() > 0 ? RunReplay.Frame.FORWARD : 0) | (in.forwardMove() < 0 ? RunReplay.Frame.BACK : 0)
            | (in.sideMove() < 0 ? RunReplay.Frame.LEFT : 0) | (in.sideMove() > 0 ? RunReplay.Frame.RIGHT : 0)
            | (in.jump() ? RunReplay.Frame.JUMP : 0) | (in.duck() ? RunReplay.Frame.DUCK : 0)
            | (state.onGround ? RunReplay.Frame.ON_GROUND : 0);
        return new RunReplay.Frame((float) at.x, (float) at.y, (float) at.z, (float) in.yaw(), (float) in.pitch(), b);
    }

    /** Sends a finished run's recording (after its Finish), in parts. The server keeps it if it's a personal best. */
    private static void upload(RunRecorder.Run run, MoveConfig cfg) {
        RunReplay.Header h = new RunReplay.Header("", "", "", new java.util.UUID(0, 0), System.currentTimeMillis(),
            SurfClient.mode().label(), SurfClient.style().id, cfg.tickRate, cfg.airAccelerate, run.ticks(), run.startFrame());
        byte[] data;
        try {
            data = new RunReplay(h, run.frames(), run.splits()).encode();
        } catch (java.io.IOException e) {
            return;
        }
        int part = SurfNet.RunUpload.PART_BYTES;
        int parts = (data.length + part - 1) / part;
        if (parts > SurfNet.RunUpload.MAX_PARTS) return;
        for (int i = 0; i < parts; i++) {
            byte[] chunk = java.util.Arrays.copyOfRange(data, i * part, Math.min(data.length, (i + 1) * part));
            Platform.toServer(new SurfNet.RunUpload(i, parts, chunk));
        }
        if (SelfTest.ON) SelfTest.log("run uploaded: %d frames, %d steps, %d bytes in %d parts", run.frames().size(), run.ticks(), data.length, parts);
    }

    private static void enter(LocalPlayer p, double s) {
        // A new player object (a dimension change, a respawn): a pause, and any run it held or was timing, belonged
        // to the old one.
        if (owner != null && owner != p) {
            dropPause();
            timer.reset();
            recorder.reset();
        }
        state = new MoveState();
        Vec3 pos = p.position();
        Vec3 v = p.getDeltaMovement();
        state.pos = new V3(pos.x / s, pos.y / s, pos.z / s);
        // Minecraft's velocity is blocks per tick.
        state.vel = new V3(v.x * 20 / s, v.y * 20 / s, v.z * 20 / s);
        state.onGround = p.onGround();
        prev = state.copy();
        owner = p;
        written = null;
        accumulator = 0;
        lastNanos = System.nanoTime();
        p.getAbilities().flying = false;
    }

    private static void exit(LocalPlayer p) {
        ClientHistory.end();
        dropPause();
        // Surf movement let go (spectator, a vehicle, death, the world gone): the run so far doesn't count, as with a
        // mode change. Kept, it went on timing from where it froze, recording through the detour, and could finish.
        timer.reset();
        recorder.reset();
        lastGameMode = null;
        if (p != null && p == owner) {
            // Keep the momentum into vanilla movement.
            double s = ClientConfig.blocksPerUnit();
            p.setDeltaMovement(state.vel.x * s / 20, state.vel.y * s / 20, state.vel.z * s / 20);
        }
        state = null;
        prev = null;
        owner = null;
        written = null;
        lastSpeed = 0;
    }

    private static void place(LocalPlayer p, V3 pos, MoveState st, double s) {
        p.setPos(pos.x, pos.y, pos.z);
        // No interpolation of our own: the frame shows exactly this position.
        p.xo = pos.x;
        p.yo = pos.y;
        p.zo = pos.z;
        p.xOld = pos.x;
        p.yOld = pos.y;
        p.zOld = pos.z;
        p.setDeltaMovement(st.vel.x * s / 20, st.vel.y * s / 20, st.vel.z * s / 20);
        p.setOnGround(st.onGround);
        p.resetFallDistance();
        p.getAbilities().flying = false;
        written = new Vec3(pos.x, pos.y, pos.z);
    }

    /** This step's input, with the keys the run style forbids taken out. */
    private static MoveInput input(Minecraft mc, LocalPlayer p, MoveConfig cfg) {
        return SurfClient.style().filter(rawInput(mc, p, cfg));
    }

    private static MoveInput rawInput(Minecraft mc, LocalPlayer p, MoveConfig cfg) {
        MoveInput scripted = SelfTest.override(p);
        if (scripted != null) {
            p.setYRot((float) scripted.yaw());
            return scripted;
        }
        if (mc.screen != null) return new MoveInput(0, 0, p.getYRot(), p.getXRot(), false, false);
        Options o = mc.options;
        double fwd = (o.keyUp.isDown() ? 1 : 0) - (o.keyDown.isDown() ? 1 : 0);
        double side = (o.keyRight.isDown() ? 1 : 0) - (o.keyLeft.isDown() ? 1 : 0);
        return new MoveInput(fwd * cfg.keySpeed, side * cfg.keySpeed, p.getYRot(), p.getXRot(), o.keyJump.isDown(), o.keyShift.isDown());
    }

    /** The level's block collision boxes, for the tracer (shared with the server's run verification). */
    static Tracer.BlockBoxes blocks(Level level) {
        return net.martipops.surf.LevelBlocks.of(level);
    }
}
