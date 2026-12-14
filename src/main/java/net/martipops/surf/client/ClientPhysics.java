package net.martipops.surf.client;

import java.util.List;

import net.martipops.surf.SurfMode;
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
    /** Build mode asked for creative: fly as soon as the server grants it. */
    private static boolean buildFlyPending;
    /** The first step after a resume is marked (core/Marks.RESUMED) in run history. */
    private static boolean resumedPending;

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
        place(owner, state.pos.mul(ClientConfig.blocksPerUnit()), state, ClientConfig.blocksPerUnit());
        return true;
    }

    /** Ends a pause without going back (R, a mode change, leaving): nothing restored. */
    static void dropPause() {
        endBuild();
        paused = null;
    }

    /**
     * While paused: hands movement to Minecraft (flying, switching to creative where the game mode doesn't allow it
     * and the player may), or takes it back to the frozen spot. Returns the message to show.
     */
    static String toggleBuild() {
        if (paused == null || owner == null) return "Build mode works while paused";
        if (building) {
            endBuild();
            place(owner, state.pos.mul(ClientConfig.blocksPerUnit()), state, ClientConfig.blocksPerUnit());
            return "Back at the paused spot (still paused)";
        }
        building = true;
        written = null;
        Minecraft mc = Minecraft.getInstance();
        if (!owner.getAbilities().mayfly && mc.gameMode != null) {
            buildFrom = mc.gameMode.getPlayerMode();
            owner.connection.sendCommand("gamemode creative");
        }
        // Flying once the game mode allows it (now, or when the server's switch to creative arrives: see frame).
        owner.getAbilities().flying = owner.getAbilities().mayfly;
        buildFlyPending = !owner.getAbilities().mayfly;
        return buildFrom == null ? "Building: fly and build; the pause key puts you back where you paused"
            : "Building: switching to creative (if you may); the pause key puts you back where you paused";
    }

    private static void endBuild() {
        if (!building) return;
        building = false;
        buildFlyPending = false;
        if (owner != null) {
            owner.getAbilities().flying = false;
            if (buildFrom != null) owner.connection.sendCommand("gamemode " + buildFrom.getName());
        }
        buildFrom = null;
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
        if (mc.isPaused() || paused != null || ReplayView.active()) {
            lastNanos = now;
            accumulator = 0;
            // Practice pause (and the replay viewer): held exactly where it froze, velocity kept, nothing steps;
            // building lets Minecraft move.
            if ((paused != null || ReplayView.active()) && !building) place(p, state.pos.mul(s), state, s);
            if (building) {
                written = null;
                resetAck = Practice.NO_RESET; // R while building: practice stays on (it ends with an R after building)
                // The switch to creative for build mode arrived: take off.
                if (buildFlyPending && p.getAbilities().mayfly) {
                    p.getAbilities().flying = true;
                    buildFlyPending = false;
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
        Tracer tracer = new Tracer(SurfClient.brushes(), blocks(mc.level), s);
        RampbugDetector detector = new RampbugDetector(cfg, s);
        int steps = 0;
        while (accumulator >= interval && steps < MAX_STEPS_PER_FRAME) {
            prev = state.copy();
            MoveInput in = input(mc, p, cfg);
            lastInput = in;
            // The step the server's run verification replays too (core/Tick): pushes, the move, trigger_teleports.
            Zone teleported = Tick.step(state, in, cfg, tracer, SurfClient.zones(), s, lastCheckpointZone(), detector, totalSteps);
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
        for (Zone z : SurfClient.zones()) if (z.kind() == Zone.Kind.CHECKPOINT && z.track() == timerTrack && z.index() == cp) return z;
        return null;
    }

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
        List<Zone> zones = SurfClient.zones();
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
        Tracks.Touch touch = Tracks.touch(zones, timerTrack, lo.x, lo.y, lo.z, hi.x, hi.y, hi.z);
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
        if (e != null) {
            SurfClient.onTimerEvent(e);
            net.martipops.surf.api.SurfClientApi.fireRun(e);
        }
        ClientHistory.step(state, in, timer, e, true, false);
        HistoryGhost.step(state.pos.x * s, state.pos.y * s, state.pos.z * s, timer, cfg.tickRate);
        recorder.step(frame(s, in), timer, e, cfg.tickRate);
        RunRecorder.Run run = recorder.takeFinished();
        if (run != null) upload(run, cfg);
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
