package net.martipops.surf.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.replay.AttemptRecorder;
import net.martipops.surf.core.replay.History;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.client.Minecraft;

/**
 * Run history on this computer (docs/practice-plan.md): every attempt, timed or not, saved as an .mcsr (format 3,
 * world units, with velocity, contacts and marks per step, and the run's track) in &lt;game dir&gt;/mcsurf/history/&lt;course&gt;/, the
 * newest ClientConfig.historyKeep per course kept. Fed once per physics step by ClientPhysics; files are written on
 * a background thread.
 */
final class ClientHistory {
    /** Run-up kept before an attempt: one second at 66.67 steps/s. */
    private static final int RUN_UP = 67;
    /** The longest attempt kept (its last part): 15 minutes at 100 steps/s. */
    private static final int MAX_FRAMES = 15 * 60 * 100;
    /** Shorter attempts aren't saved: one second at 66.67 steps/s. */
    private static final int MIN_FRAMES = 67;
    /** Attempts that never got this far from their start aren't saved (world units: 2 blocks at 40 per block). */
    private static final double MIN_MOVE = 2 * ClientConfig.DEFAULT_UNITS_PER_BLOCK;
    static final String FOLDER = "mcsurf/history";

    private static final AttemptRecorder recorder = new AttemptRecorder(RUN_UP, MAX_FRAMES, MIN_FRAMES, MIN_MOVE);
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcsurf-history");
        t.setDaemon(true);
        return t;
    });
    /**
     * What an attempt's header says, taken when it opens: a style or physics change, or leaving (the mode goes back to
     * vanilla), mustn't relabel steps recorded before it.
     */
    private record Meta(String course, String player, java.util.UUID id, String mode, String style, double tickRate, double airAccelerate,
                        double blocksPerUnit) {
        static Meta now() {
            Minecraft mc = Minecraft.getInstance();
            var cfg = ClientConfig.config(SurfClient.mode().active() ? SurfClient.mode() : net.martipops.surf.SurfMode.SURF);
            return new Meta(ClientHistory.course(), mc.player == null ? "" : mc.player.getName().getString(),
                mc.player == null ? new java.util.UUID(0, 0) : mc.player.getUUID(), SurfClient.mode().label(), SurfClient.style().id,
                cfg.tickRate, cfg.airAccelerate, ClientConfig.blocksPerUnit());
        }
    }

    private static Meta meta;

    /** The last file saved (the "keep last" command's), or null. */
    private static volatile Path lastSaved;
    private static volatile int saved;

    private ClientHistory() {}

    /** Attempts waiting for the writer, and the most that may wait. */
    private static final java.util.concurrent.atomic.AtomicInteger queued = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_QUEUED = 8;

    /** Reading a history file: at most this many bytes on disk (about ten times what the longest attempt takes). */
    private static final long READ_MAX_BYTES = 32L << 20;

    /**
     * Reads a history file for the list or the viewer, within bounds: its size on disk, and no more frames than the
     * recorder ever writes (checked before any frame is decoded).
     */
    static RunReplay read(Path f) throws IOException {
        long size = Files.size(f);
        if (size > READ_MAX_BYTES) throw new IOException(f.getFileName() + " is too big to be a history file (" + (size >> 20) + " MB)");
        return RunReplay.decode(Files.readAllBytes(f), MAX_FRAMES);
    }

    static History history() {
        return new History(Minecraft.getInstance().gameDirectory.toPath().resolve(FOLDER));
    }

    /** The course runs here are filed under: the server's course name, or free-&lt;dimension&gt;. */
    static String course() {
        String c = SurfClient.course();
        if (!c.isEmpty()) return c;
        var level = Minecraft.getInstance().level;
        return "free-" + (level == null ? "world" : level.dimension().identifier().getPath());
    }

    static Path lastSaved() {
        return lastSaved;
    }

    /** Files saved since the game started (the self-test counts them). */
    static int savedCount() {
        return saved;
    }

    /**
     * One physics step: the state after it, its input, the timer's event (or null) and whether the timer could run
     * (timer zones here) and practice is on.
     */
    static void step(MoveState s, MoveInput in, RunTimer timer, RunTimer.Event e, boolean timerZones, boolean practice) {
        if (ClientConfig.historyKeep <= 0) {
            recorder.reset();
            return;
        }
        boolean started = e != null && e.type() == RunTimer.EventType.STARTED;
        boolean finished = e != null && e.type() == RunTimer.EventType.FINISHED;
        AttemptRecorder.Kind want = want(timer, timerZones, practice, started || finished);
        if (started || recorder.open() != want) {
            close(false, timer);
            if (want != null) {
                recorder.open(want);
                meta = Meta.now();
            }
        }
        recorder.step(frame(s, in), extra(s));
        if (finished && recorder.open() == AttemptRecorder.Kind.TIMED) close(true, timer);
    }

    /**
     * What this step belongs to: practice, a timed run (it started, runs or just finished), nothing while standing in
     * the start (the run-up rolls), or free surfing (no timer zones, or outside them with no run going).
     */
    private static AttemptRecorder.Kind want(RunTimer timer, boolean timerZones, boolean practice, boolean timedEvent) {
        if (practice) return AttemptRecorder.Kind.PRACTICE;
        if (!timerZones) return AttemptRecorder.Kind.FREE;
        if (timedEvent || timer.state() == RunTimer.State.RUNNING) return AttemptRecorder.Kind.TIMED;
        return timer.state() == RunTimer.State.IN_START ? null : AttemptRecorder.Kind.FREE;
    }

    /** The attempt ends here (mode off, a teleport, a tele, a pause, leaving the world): it's saved if worth it. */
    static void end() {
        close(false, null);
    }

    /** Leaving the world: the attempt so far is saved, then nothing carries over. */
    static void leave() {
        end();
        recorder.reset();
    }

    private static void close(boolean finished, RunTimer timer) {
        List<RunReplay.Split> splits = new java.util.ArrayList<>();
        if (timer != null && finished) for (RunTimer.Split sp : timer.splits()) splits.add(new RunReplay.Split(sp.index(), sp.ticks()));
        AttemptRecorder.Attempt a = recorder.close(finished, splits);
        Meta m = meta == null ? Meta.now() : meta;
        meta = null;
        if (a == null) return;
        String course = m.course();
        RunReplay.Header h = new RunReplay.Header(course, "", m.player(), m.id(), System.currentTimeMillis(), m.mode(), m.style(),
            m.tickRate(), m.airAccelerate(), a.ticks(), a.startFrame());
        // The timer's track at the close: a finished run's splits are that track's checkpoints.
        RunReplay r = new RunReplay(h, a.frames(), a.splits(),
            new RunReplay.Info(RunReplay.SPACE_WORLD, m.blocksPerUnit(), a.result(), course, ClientPhysics.timerTrack(), a.clipped()), a.extras());
        int keep = ClientConfig.historyKeep;
        History history = history();
        // Slow storage mustn't pile attempts up in memory: past a few waiting, this one isn't saved.
        if (queued.incrementAndGet() > MAX_QUEUED) {
            queued.decrementAndGet();
            SurfMod.LOG.warn("Run history: {} attempts still waiting to be written, this one ({}) is skipped", MAX_QUEUED, a.result());
            return;
        }
        writer.execute(() -> {
            queued.decrementAndGet();
            try {
                Path f = history.save(course, r, keep);
                lastSaved = f;
                saved++;
                if (SelfTest.ON) SelfTest.log("history: saved %s (%d frames, %s)", f.getFileName(), r.frames().size(), a.result());
            } catch (IOException ex) {
                SurfMod.LOG.warn("Could not save run history: {}", ex.toString());
            }
        });
    }

    /** Moves the last saved attempt into its course's kept/ folder; the message to show. */
    static String keepLast() {
        Path f = lastSaved;
        if (f == null) return "No run saved yet this session";
        try {
            Path k = history().keep(f);
            lastSaved = k;
            return "Kept " + k.getFileName() + " (never pruned)";
        } catch (IOException e) {
            return "Could not keep it: " + e.getMessage();
        }
    }

    /** Waits for queued writes (the self-test reads the files). */
    static void flush() {
        try {
            writer.submit(() -> { }).get();
        } catch (Exception e) {
            SurfMod.LOG.warn("History writer: {}", e.toString());
        }
    }

    /** The step as a history frame: world units, Minecraft yaw and pitch, the buttons the movement got. */
    private static RunReplay.Frame frame(MoveState s, MoveInput in) {
        int b = (in.forwardMove() > 0 ? RunReplay.Frame.FORWARD : 0) | (in.forwardMove() < 0 ? RunReplay.Frame.BACK : 0)
            | (in.sideMove() < 0 ? RunReplay.Frame.LEFT : 0) | (in.sideMove() > 0 ? RunReplay.Frame.RIGHT : 0)
            | (in.jump() ? RunReplay.Frame.JUMP : 0) | (in.duck() ? RunReplay.Frame.DUCK : 0)
            | (s.onGround ? RunReplay.Frame.ON_GROUND : 0);
        return new RunReplay.Frame((float) s.pos.x, (float) s.pos.y, (float) s.pos.z, (float) in.yaw(), (float) in.pitch(), b);
    }

    private static RunReplay.Extra extra(MoveState s) {
        float[] c = new float[s.contactCount * 3];
        for (int i = 0; i < s.contactCount; i++) {
            V3 n = s.contacts[i];
            c[i * 3] = (float) n.x;
            c[i * 3 + 1] = (float) n.y;
            c[i * 3 + 2] = (float) n.z;
        }
        int state = (s.onGround ? RunReplay.Extra.ON_GROUND : 0) | (s.ducked ? RunReplay.Extra.DUCKED : 0);
        return new RunReplay.Extra((float) s.vel.x, (float) s.vel.y, (float) s.vel.z, state, s.marks, c);
    }
}
