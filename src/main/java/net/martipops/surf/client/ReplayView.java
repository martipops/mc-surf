package net.martipops.surf.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.core.Marks;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.replay.RunCompare;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * The replay viewer's state (docs/practice-plan.md): a history run, where its playhead is, how fast it plays, and the
 * loose camera (following the run, or flown freely) that ReplayCameraMixin puts the game's camera at. Draws the
 * run's path coloured by speed, the hull at the playhead, its velocity, wish direction and contact normals, and the
 * flagged steps. The player doesn't move while it's open; ReplayScreen is its controls.
 */
public final class ReplayView {
    /** Playback speeds (keys 1-6). */
    static final double[] SPEEDS = {0.1, 0.25, 0.5, 1, 2, 4};
    static final int NORMAL_SPEED = 3;
    /** Free camera speed in blocks a second, and the factor with Ctrl held. */
    private static final double FLY_SPEED = 10, FLY_FAST = 4;
    /** Follow camera: this far behind the run (blocks, along its velocity or view) and above it. */
    private static final double FOLLOW_BACK = 4, FOLLOW_UP = 1.5;
    /** The path drawn: this many seconds either side of the playhead, one segment every PATH_STEP frames. */
    private static final double PATH_SECONDS = 8;
    private static final int PATH_STEP = 2;
    /** Vector lengths: velocity in blocks per (u/s), wish direction and normals in blocks. */
    private static final double VELOCITY_SCALE = 1.0 / 400, WISH_LENGTH = 1.5, NORMAL_LENGTH = 1.2, FLAG_SIZE = 0.12;
    static final int VELOCITY_COLOUR = 0xFF60FF60, WISH_COLOUR = 0xFFFFD34D, NORMAL_COLOUR = 0xFFFF5050, FLAG_COLOUR = 0xFFFF8A3D;
    private static final int HULL_COLOUR = 0xFFFFFFFF, SLOW_COLOUR = 0xFF3DDC84, FAST_COLOUR = 0xFFFF5050, MID_COLOUR = 0xFFF0C040;
    /** Eye height above the feet in units (CS:S standing view). */
    private static final double EYE_UNITS = 64;

    private static RunReplay run;
    private static Path file;
    private static double cursor;
    private static boolean playing;
    private static int speed = NORMAL_SPEED;
    private static boolean free;
    private static Vec3 camPos = Vec3.ZERO;
    private static float camYaw, camPitch;
    private static long lastNanos;
    private static List<Integer> flags = List.of();
    private static double topSpeed = 1;
    /** The run compared against (drawn alongside at the same place), its file, and how the two line up; or null. */
    private static RunReplay other;
    private static Path otherFile;
    private static RunCompare compare;
    static final int OTHER_COLOUR = 0xFF4DD2FF;
    private static boolean stoppedRun;

    private ReplayView() {}

    public static boolean active() {
        return run != null;
    }

    /** The run compared with, or null. */
    static RunReplay other() {
        return other;
    }

    static RunReplay run() {
        return run;
    }

    static Path file() {
        return file;
    }

    /**
     * What the viewer opens: a run, and maybe one to compare it with, lined up. Made by prepare, which only reads files
     * and works (no viewer state), so the history screen runs it off the render thread.
     */
    record Prepared(Path file, RunReplay run, Path otherFile, RunReplay other, RunCompare compare) {}

    /** Reads f (and other, if not null, lined up against it); throws with the reason it can't. */
    static Prepared prepare(Path f, Path otherPath) throws IOException {
        RunReplay r = read(f);
        if (otherPath == null) return new Prepared(f, r, null, null, null);
        RunReplay o = read(otherPath);
        if (!o.info().course().equals(r.info().course())) {
            throw new IOException(otherPath.getFileName() + " is from " + o.info().course() + ", not " + r.info().course());
        }
        String why = RunCompare.problem(r, o);
        if (why != null) throw new IOException("Can't compare: " + why);
        return new Prepared(f, r, otherPath, o, RunCompare.of(r, o));
    }

    /** Loads a history file to view (on this thread); the reason it can't, or null. */
    static String open(Path f) {
        try {
            open(prepare(f, null));
            return null;
        } catch (IOException e) {
            return e.getMessage();
        }
    }

    /** Opens a prepared run (and its compare) in the viewer. */
    static void open(Prepared p) {
        RunReplay r = p.run();
        close();
        // The player is held still while the viewer is up: a timed run can't carry on across that.
        stoppedRun = Practice.stopRun();
        run = r;
        file = p.file();
        List<Integer> fl = new ArrayList<>();
        double top = 1;
        for (int i = 0; i < r.frames().size(); i++) {
            if ((r.extras().get(i).marks() & Marks.FLAGGED) != 0) fl.add(i);
            top = Math.max(top, speedAt(i));
        }
        flags = List.copyOf(fl);
        topSpeed = top;
        cursor = Math.min(r.header().startFrame(), r.frames().size() - 1);
        playing = false;
        speed = NORMAL_SPEED;
        free = false;
        lastNanos = System.nanoTime();
        follow();
        if (p.other() != null) setOther(p.otherFile(), p.other(), p.compare());
    }

    /** A history file that can be viewed: world units, with frames; else an IOException saying why not. */
    private static RunReplay read(Path f) throws IOException {
        RunReplay r;
        try {
            r = ClientHistory.read(f);
        } catch (IOException | RuntimeException e) {
            throw new IOException("Can't read " + f.getFileName() + ": " + e.getMessage(), e);
        }
        if (r.info() == null || r.info().space() != RunReplay.SPACE_WORLD) {
            throw new IOException(f.getFileName() + " is a server recording (map units): race it with /surf ghost");
        }
        if (r.frames().isEmpty()) throw new IOException(f.getFileName() + " has no frames");
        return r;
    }

    /** Compares the open run with another history file (on this thread; the self-test); the reason it can't, or null. */
    static String compare(Path f) {
        if (run == null) return "Open a run first";
        try {
            Prepared p = prepare(file, f);
            setOther(p.otherFile(), p.other(), p.compare());
            return null;
        } catch (IOException e) {
            return e.getMessage();
        }
    }

    private static void setOther(Path f, RunReplay r, RunCompare c) {
        other = r;
        otherFile = f;
        compare = c;
        for (int i = 0; i < r.frames().size(); i++) topSpeed = Math.max(topSpeed, r.extras().get(i).horizontalSpeed(false));
    }

    /** Whether opening the viewer stopped a timed run (once: the screen says so). */
    static boolean takeStoppedRun() {
        boolean s = stoppedRun;
        stoppedRun = false;
        return s;
    }

    static boolean comparing() {
        return other != null;
    }

    static Path otherFile() {
        return otherFile;
    }

    /** Stops comparing (the open run stays). */
    static void uncompare() {
        other = null;
        otherFile = null;
        compare = null;
        topSpeed = 1;
        for (int i = 0; run != null && i < frames(); i++) topSpeed = Math.max(topSpeed, speedAt(i));
    }

    /** Seconds the open run is behind the compared one at the playhead (negative: ahead). */
    static double gap() {
        return compare.gap(tick());
    }

    /** The compared run's frame at the same place as the open run's frame i. */
    static int otherTick(int i) {
        return (int) Math.floor(Math.max(0, Math.min(other.frames().size() - 1, compare.match(i))));
    }

    /** The compared run's horizontal speed where the open run is at its frame i (u/s). */
    static double otherSpeedAt(int i) {
        return other.extras().get(otherTick(i)).horizontalSpeed(false);
    }

    static void close() {
        run = null;
        file = null;
        flags = List.of();
        other = null;
        otherFile = null;
        compare = null;
    }

    static void file(Path moved) {
        file = moved;
    }

    // --- playhead ---

    static int tick() {
        return (int) Math.floor(cursor);
    }

    static int frames() {
        return run.frames().size();
    }

    static boolean playing() {
        return playing;
    }

    static void togglePlay() {
        if (!playing && tick() >= frames() - 1) cursor = 0;
        playing = !playing;
        lastNanos = System.nanoTime();
    }

    static double speed() {
        return SPEEDS[speed];
    }

    static void setSpeed(int i) {
        speed = Math.max(0, Math.min(SPEEDS.length - 1, i));
    }

    /** Moves the playhead by n frames (and stops). */
    static void step(int n) {
        playing = false;
        seek(tick() + n);
    }

    static void seek(double frame) {
        cursor = Math.max(0, Math.min(frames() - 1, frame));
    }

    static List<Integer> flags() {
        return flags;
    }

    /** Jumps to the next (dir 1) or previous (-1) flagged step; false if there's none that way. */
    static boolean jumpFlag(int dir) {
        int t = tick();
        Integer best = null;
        for (int f : flags) {
            if (dir > 0 && f > t && (best == null || f < best)) best = f;
            if (dir < 0 && f < t && (best == null || f > best)) best = f;
        }
        if (best == null) return false;
        playing = false;
        cursor = best;
        return true;
    }

    /** The flag at the playhead's frame, 1-based among the flags, or 0. */
    static int flagHere() {
        return flags.indexOf(tick()) + 1;
    }

    /** Horizontal speed after frame i (u/s). */
    static double speedAt(int i) {
        RunReplay.Extra x = run.extras().get(i);
        return x.horizontalSpeed(false);
    }

    static double topSpeed() {
        return topSpeed;
    }

    // --- camera ---

    static boolean freeCamera() {
        return free;
    }

    /** Switches between following the run and a free camera (which starts where the follow camera is). */
    static void toggleCamera() {
        free = !free;
    }

    /** Turns the free camera (degrees). */
    static void look(double dyaw, double dpitch) {
        if (!free) {
            free = true;
        }
        camYaw += (float) dyaw;
        camPitch = (float) Math.max(-90, Math.min(90, camPitch + dpitch));
    }

    public static Vec3 cameraPos() {
        return camPos;
    }

    public static float cameraYaw() {
        return camYaw;
    }

    public static float cameraPitch() {
        return camPitch;
    }

    /**
     * Each frame, from ReplayCameraMixin as the camera is set up: plays on, and moves the camera (follows, or flies
     * with the movement keys while the viewer is up).
     */
    public static void frame(Minecraft mc) {
        if (run == null) return;
        long now = System.nanoTime();
        double dt = Math.min((now - lastNanos) / 1e9, 0.25);
        lastNanos = now;
        if (playing) {
            cursor += dt * run.header().tickRate() * speed();
            if (cursor >= frames() - 1) {
                cursor = frames() - 1;
                playing = false;
            }
        }
        if (!free) {
            follow();
            return;
        }
        if (!(mc.screen instanceof ReplayScreen)) return;
        double fwd = (down(mc, InputConstants.KEY_W) ? 1 : 0) - (down(mc, InputConstants.KEY_S) ? 1 : 0);
        double side = (down(mc, InputConstants.KEY_D) ? 1 : 0) - (down(mc, InputConstants.KEY_A) ? 1 : 0);
        // Space plays and pauses, so up and down are E and Q (as camera mods have them).
        double up = (down(mc, InputConstants.KEY_E) ? 1 : 0) - (down(mc, InputConstants.KEY_Q) ? 1 : 0);
        double v = FLY_SPEED * (down(mc, InputConstants.KEY_LCONTROL) ? FLY_FAST : 1) * dt;
        double yaw = Math.toRadians(camYaw);
        // Minecraft yaw: 0 faces +z, and +x is to the left.
        Vec3 f = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)), r = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        camPos = camPos.add(f.scale(fwd * v)).add(r.scale(side * v)).add(0, up * v, 0);
    }

    /** Whether a key is held (read from the window: a screen is open, so key mappings don't update). */
    private static boolean down(Minecraft mc, int key) {
        //? if >=26.3 {
        /*return InputConstants.isKeyDown(key);
        *///?} else {
        return InputConstants.isKeyDown(mc.getWindow(), key);
        //?}
    }

    /** The follow camera: behind the run along its velocity (its view when slow), a little above, looking at it. */
    private static void follow() {
        Vec3 at = position(cursor);
        double s = blocksPerUnit();
        RunReplay.Extra x = run.extras().get(tick());
        Vec3 dir = new Vec3(x.vx(), 0, x.vz());
        if (dir.lengthSqr() < 1) {
            double yaw = Math.toRadians(run.frames().get(tick()).yaw());
            dir = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        dir = dir.normalize();
        Vec3 target = at.add(0, EYE_UNITS * s * 0.5, 0);
        camPos = target.subtract(dir.scale(FOLLOW_BACK)).add(0, FOLLOW_UP, 0);
        Vec3 d = target.subtract(camPos);
        camYaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
        camPitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
    }

    private static double blocksPerUnit() {
        return run.info().blocksPerUnit();
    }

    /** The feet at a fractional frame, in blocks. */
    static Vec3 position(double c) {
        return position(run, c);
    }

    /** A run's feet at a fractional frame, in blocks. */
    private static Vec3 position(RunReplay r, double c) {
        int n = r.frames().size();
        c = Math.max(0, Math.min(n - 1, c));
        int i = (int) Math.floor(c);
        int j = Math.min(i + 1, n - 1);
        double a = c - i;
        RunReplay.Frame f = r.frames().get(i), g = r.frames().get(j);
        // Across a teleport the run jumps: no sliding between the two spots.
        if ((r.extras().get(j).marks() & Marks.TELEPORT) != 0) a = 0;
        double s = r.info().blocksPerUnit();
        return new Vec3((f.x() + (g.x() - f.x()) * a) * s, (f.y() + (g.y() - f.y()) * a) * s, (f.z() + (g.z() - f.z()) * a) * s);
    }

    // --- drawing (BrushRenderer calls this in its custom geometry pass) ---

    static void draw(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam) {
        if (run == null) return;
        double s = blocksPerUnit();
        int n = frames(), here = tick();
        int span = (int) Math.ceil(PATH_SECONDS * run.header().tickRate());
        int from = Math.max(0, here - span), to = Math.min(n - 1, here + span);
        for (int i = from; i + PATH_STEP <= to; i += PATH_STEP) {
            int j = i + PATH_STEP;
            boolean jump = false;
            for (int k = i + 1; k <= j; k++) jump |= (run.extras().get(k).marks() & Marks.TELEPORT) != 0;
            if (jump) continue;
            BrushRenderer.line(pose, buf, cam, v(i, s), v(j, s), speedColour(speedAt(i) / topSpeed));
        }
        for (int f : flags) {
            if (f < from || f > to) continue;
            V3 p = v(f, s);
            BrushRenderer.cube(pose, buf, cam, p.x, p.y + 0.3, p.z, FLAG_SIZE, FLAG_COLOUR);
        }
        Vec3 at = position(cursor);
        RunReplay.Extra x = run.extras().get(here);
        RunReplay.Frame fr = run.frames().get(here);
        boolean ducked = (x.state() & RunReplay.Extra.DUCKED) != 0;
        V3 lo = Movement.HULL_MINS.mul(s), hi = (ducked ? Movement.DUCK_MAXS : Movement.HULL_MAXS).mul(s);
        BrushRenderer.outline(pose, buf, cam, at.x + lo.x, at.y + lo.y, at.z + lo.z, at.x + hi.x, at.y + hi.y, at.z + hi.z, HULL_COLOUR);
        V3 mid = new V3(at.x, at.y + (hi.y + lo.y) / 2, at.z);
        V3 vel = new V3(x.vx(), x.vy(), x.vz()).mul(VELOCITY_SCALE);
        BrushRenderer.line(pose, buf, cam, mid, mid.add(vel), VELOCITY_COLOUR);
        V3 wish = wish(fr);
        if (wish.lengthSq() > 0) BrushRenderer.line(pose, buf, cam, mid, mid.add(wish.normalized().mul(WISH_LENGTH)), WISH_COLOUR);
        V3 feet = new V3(at.x, at.y, at.z);
        for (int c = 0; c < x.contactCount(); c++) {
            V3 nrm = new V3(x.contacts()[c * 3], x.contacts()[c * 3 + 1], x.contacts()[c * 3 + 2]);
            BrushRenderer.line(pose, buf, cam, feet, feet.add(nrm.mul(NORMAL_LENGTH)), NORMAL_COLOUR);
        }
        if (other != null) drawOther(pose, buf, cam, span);
    }

    /** The compared run: its path near where the open run is, and its hull at the same place's moment. */
    private static void drawOther(PoseStack.Pose pose, VertexConsumer buf, Vec3 cam, int span) {
        double s = other.info().blocksPerUnit();
        int n = other.frames().size(), here = otherTick(tick());
        int from = Math.max(0, here - span), to = Math.min(n - 1, here + span);
        for (int i = from; i + PATH_STEP <= to; i += PATH_STEP) {
            int j = i + PATH_STEP;
            boolean jump = false;
            for (int k = i + 1; k <= j; k++) jump |= (other.extras().get(k).marks() & Marks.TELEPORT) != 0;
            if (jump) continue;
            BrushRenderer.line(pose, buf, cam, v(other, i, s), v(other, j, s), OTHER_COLOUR);
        }
        // Where the other run was at the same time into its run: ahead of or behind the open one's hull.
        double rateRatio = other.header().tickRate() / run.header().tickRate();
        double then = other.header().startFrame() + (cursor - run.header().startFrame()) * rateRatio;
        Vec3 at = position(other, then);
        RunReplay.Extra x = other.extras().get((int) Math.max(0, Math.min(n - 1, Math.floor(then))));
        boolean ducked = (x.state() & RunReplay.Extra.DUCKED) != 0;
        V3 lo = Movement.HULL_MINS.mul(s), hi = (ducked ? Movement.DUCK_MAXS : Movement.HULL_MAXS).mul(s);
        BrushRenderer.outline(pose, buf, cam, at.x + lo.x, at.y + lo.y, at.z + lo.z, at.x + hi.x, at.y + hi.y, at.z + hi.z, OTHER_COLOUR);
    }

    /** The wished direction of a frame's keys and yaw (Minecraft axes), not normalized; zero with no keys. */
    static V3 wish(RunReplay.Frame f) {
        int b = f.buttons();
        double fwd = ((b & RunReplay.Frame.FORWARD) != 0 ? 1 : 0) - ((b & RunReplay.Frame.BACK) != 0 ? 1 : 0);
        double side = ((b & RunReplay.Frame.RIGHT) != 0 ? 1 : 0) - ((b & RunReplay.Frame.LEFT) != 0 ? 1 : 0);
        double yaw = Math.toRadians(f.yaw());
        return new V3(-Math.sin(yaw) * fwd - Math.cos(yaw) * side, 0, Math.cos(yaw) * fwd - Math.sin(yaw) * side);
    }

    private static V3 v(int i, double s) {
        return v(run, i, s);
    }

    private static V3 v(RunReplay r, int i, double s) {
        RunReplay.Frame f = r.frames().get(i);
        return new V3(f.x() * s, f.y() * s + 0.05, f.z() * s);
    }

    /** Green when slow, yellow, red at the run's top speed. */
    static int speedColour(double share) {
        double t = Math.max(0, Math.min(1, share));
        return t < 0.5 ? mix(SLOW_COLOUR, MID_COLOUR, t * 2) : mix(MID_COLOUR, FAST_COLOUR, (t - 0.5) * 2);
    }

    private static int mix(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t);
        int g = (int) Math.round(((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t);
        int bl = (int) Math.round((a & 0xFF) * (1 - t) + (b & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
