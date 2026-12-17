package net.martipops.surf.core;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * The server's own view of one player's run, to check a finish the client reports (movement is client-owned, so
 * the client's timer could lie). Fed each server tick with where the player is, it follows the same zones the client
 * timer does (Tracks): when they left the timed track's start, the checkpoints they passed, when they reached its
 * end. A finish is plausible if that start was left, the end was reached, every checkpoint in the splits was seen,
 * and the reported time is within a tolerance of the real time between the two. Too long means the game ran fast (a
 * speed hack: more physics steps a second); too short, an edited timer.
 *
 * <p>The box: the server doesn't know a player's scale, so it uses the standard hull (32 by 62 units at 40 units a
 * block) widened by MARGIN on every side. Checkpoints and the end use the box swept since the last tick (fast players
 * cross a zone between two ticks), unless the player jumped further than TELEPORT (a teleport). The start uses the
 * box where the player is, so a teleport can't seem to cross it. A tick gap longer than HITCH (a paused singleplayer
 * game, a frozen server) makes the run's real time unknown: its time isn't compared, only its zones.
 */
public final class RunCheck {
    /** The standard hull in blocks (Movement's at 40 units a block) and the margin added round it. */
    public static final double HULL_HALF = 16.0 / 40, HULL_HEIGHT = 62.0 / 40, MARGIN = 0.5;
    /** A move longer than this in one tick is a teleport, blocks. */
    public static final double TELEPORT = 64;
    /** Allowed difference between the reported and the observed time: this many seconds plus this share of it. */
    public static final double ABS_TOLERANCE = 0.5, REL_TOLERANCE = 0.02;
    /** A gap between observations longer than this, seconds, makes the run's real time unknown. */
    public static final double HITCH = 1;
    /** How long a finish may wait for the end to be seen (its packet can come before the position), seconds. */
    public static final double FINISH_WAIT = 1;
    /**
     * Movement: the path over each WINDOW seconds may not beat the physics' top speed (the speed cap on all three
     * axes plus the strongest push) by more than SPEED_SLACK, plus PATH_SLACK blocks (positions come in bursts).
     */
    public static final double WINDOW = 1, SPEED_SLACK = 1.25, PATH_SLACK = 2;
    /** A move of at least JUMP_MIN blocks ending within DEST_REACH of a teleport or reset destination is a teleport. */
    public static final double JUMP_MIN = 2, DEST_REACH = 1.5;
    private static final double AXES = Math.sqrt(3);

    /** A finish's verdict: OK, REFUSED with why, or WAIT (ask again next tick). */
    public enum Outcome { OK, REFUSED, WAIT }

    public record Verdict(Outcome outcome, String reason) {
        static final Verdict OK = new Verdict(Outcome.OK, ""), WAIT = new Verdict(Outcome.WAIT, "");

        static Verdict refused(String why) {
            return new Verdict(Outcome.REFUSED, why);
        }
    }

    private int track = Zone.MAIN;
    private boolean inStart, running, clockKnown;
    private double lastInStart = Double.NaN, leftStart = Double.NaN, endSeen = Double.NaN, endStep, prevNow = Double.NaN;
    private final Set<Integer> checkpoints = new HashSet<>();
    private double[] prevBox;
    private double prevX, prevY, prevZ;
    /** This run's moves in the last WINDOW seconds: {time, length}; their total; the fastest window; the longest jump. */
    private final java.util.ArrayDeque<double[]> window = new java.util.ArrayDeque<>();
    private double windowPath, peakSpeed, worstJump;

    /** Forgets everything (a new world, a death, a mode change). */
    public void reset() {
        track = Zone.MAIN;
        inStart = running = false;
        lastInStart = leftStart = endSeen = prevNow = Double.NaN;
        checkpoints.clear();
        prevBox = null;
        clearMovement();
    }

    private void clearMovement() {
        window.clear();
        windowPath = peakSpeed = worstJump = 0;
    }

    /** Whether (x, y, z) is where a teleport or a reset puts a player. */
    private static boolean atDestination(List<Zone> zones, double x, double y, double z) {
        for (Zone zn : zones) {
            if (zn.kind() == Zone.Kind.PUSH) continue;
            double dx = x - zn.destX(), dy = y - zn.destY(), dz = z - zn.destZ();
            if (dx * dx + dy * dy + dz * dz <= DEST_REACH * DEST_REACH) return true;
        }
        return false;
    }

    /** The top speed physics allows, blocks a second: its cap on all three axes plus the strongest push. */
    public static double topSpeed(String physicsTag, List<Zone> zones) {
        double push = 0;
        for (Zone zn : zones) if (zn.kind() == Zone.Kind.PUSH) push = Math.max(push, zn.pushVelocity().length());
        return (Physics.maxVelocity(physicsTag) * AXES + push) / Physics.unitsPerBlock(physicsTag);
    }

    /** The checked box for a player whose feet are at (x, y, z), blocks: {x0, y0, z0, x1, y1, z1}. */
    public static double[] box(double x, double y, double z) {
        double h = HULL_HALF + MARGIN;
        return new double[] {x - h, y - MARGIN, z - h, x + h, y + HULL_HEIGHT + MARGIN, z + h};
    }

    /**
     * The zones this run sees: while in its track's start or running, timed(track) (the track's CourseWorld's
     * timedZones: on a saved map's track its placement's own, and nothing else inside its play volume); otherwise
     * all of them, so any start is found. The client's timer does the same.
     */
    public List<Zone> zones(List<Zone> all, IntFunction<List<Zone>> timed) {
        return inStart || running ? timed.apply(track) : all;
    }

    /** One server tick, every zone seen as it is (no saved map's run isolated): the time (seconds, any origin) and the player's feet. */
    public void observe(List<Zone> all, double now, double x, double y, double z) {
        observe(all, t -> all, now, x, y, z);
    }

    /** One server tick: the time (seconds, any origin) and the player's feet; timed: as zones(all, timed). */
    public void observe(List<Zone> all, IntFunction<List<Zone>> timed, double now, double x, double y, double z) {
        List<Zone> zones = zones(all, timed);
        double[] b = box(x, y, z);
        double[] swept = b;
        // What kind of move: none yet, an ordinary one (swept, counted for speed), a teleport, or a jump nothing explains.
        double moved = 0;
        boolean ordinary = false, jump = false;
        if (prevBox != null) {
            double dx = x - prevX, dy = y - prevY, dz = z - prevZ;
            moved = Math.sqrt(dx * dx + dy * dy + dz * dz);
            boolean teleported = moved >= JUMP_MIN && atDestination(zones, x, y, z);
            jump = !teleported && moved > TELEPORT;
            ordinary = !teleported && !jump;
            if (ordinary) {
                swept = new double[] {Math.min(b[0], prevBox[0]), Math.min(b[1], prevBox[1]), Math.min(b[2], prevBox[2]),
                    Math.max(b[3], prevBox[3]), Math.max(b[4], prevBox[4]), Math.max(b[5], prevBox[5])};
            }
        }
        double step = Double.isNaN(prevNow) ? 0 : now - prevNow;
        if (step > HITCH) clockKnown = false;
        prevBox = b;
        prevX = x;
        prevY = y;
        prevZ = z;
        prevNow = now;
        Tracks.Touch here = Tracks.touch(zones, all, track, b[0], b[1], b[2], b[3], b[4], b[5]);
        if (here.start() != Tracks.NONE && here.start() != track) track = here.start();
        if (here.start() == track) {
            inStart = true;
            running = false;
            lastInStart = now;
            checkpoints.clear();
            endSeen = Double.NaN;
            return;
        }
        if (inStart) {
            inStart = false;
            running = true;
            clockKnown = true;
            leftStart = now;
            clearMovement();
        }
        if (!running) return;
        if (jump) worstJump = Math.max(worstJump, moved);
        if (step > HITCH) {
            // A pause or a hitch bunches moves up: the clock can't tell their speed. Count afresh from here.
            window.clear();
            windowPath = 0;
        } else if (ordinary) {
            window.addLast(new double[] {now, moved});
            windowPath += moved;
            while (!window.isEmpty() && window.peekFirst()[0] <= now - WINDOW) windowPath -= window.removeFirst()[1];
            peakSpeed = Math.max(peakSpeed, windowPath / WINDOW);
        }
        Tracks.Touch t = Tracks.touch(zones, all, track, swept[0], swept[1], swept[2], swept[3], swept[4], swept[5]);
        checkpoints.addAll(t.checkpoints());
        if (t.end() && Double.isNaN(endSeen)) {
            endSeen = now;
            endStep = step;
        }
    }

    /**
     * A reported finish on track, arrived at now (first asked at firstAsked): seconds the client's timer gives, the
     * checkpoints its splits name, and the top speed its physics allow (topSpeed, blocks a second). OK ends the run
     * (the same finish can't be sent twice).
     */
    public Verdict finish(double now, double firstAsked, int track, double seconds, Collection<Integer> splitCheckpoints, double topSpeed) {
        if (track != this.track || !running) return Verdict.refused("the server didn't see you leave the start");
        if (Double.isNaN(endSeen)) {
            return now - firstAsked < FINISH_WAIT ? Verdict.WAIT : Verdict.refused("the server didn't see you reach the end");
        }
        for (int cp : splitCheckpoints) {
            if (!checkpoints.contains(cp)) return Verdict.refused("the server didn't see you pass checkpoint " + cp);
        }
        if (worstJump > 0) {
            return Verdict.refused(String.format("you moved %.0f blocks at once, and not to a teleport's destination", worstJump));
        }
        double allowed = topSpeed * SPEED_SLACK + PATH_SLACK / WINDOW;
        if (peakSpeed > allowed) {
            return Verdict.refused(String.format("you covered %.0f blocks in a second; your physics allow about %.0f", peakSpeed, topSpeed));
        }
        if (clockKnown) {
            // The run began between the last tick in the start and the first out of it, and ended between the tick
            // before the end was seen and that tick.
            double shortest = endSeen - endStep - leftStart, longest = endSeen - lastInStart;
            double tolerance = ABS_TOLERANCE + REL_TOLERANCE * seconds;
            if (seconds < shortest - tolerance) {
                return Verdict.refused(String.format("%.2f s is shorter than the %.2f s the server saw", seconds, shortest));
            }
            if (seconds > longest + tolerance) {
                return Verdict.refused(String.format("%.2f s is longer than the %.2f s the server saw (is the game running fast?)",
                    seconds, longest));
            }
        }
        running = false;
        return Verdict.OK;
    }

    /** When the start was last left (the clock observe was given), or NaN (not since the last reset). */
    public double leftStart() {
        return leftStart;
    }

    /** The track the run is on (main or a bonus). */
    public int track() {
        return track;
    }

    /** Whether the run's real time is known (no hitch since the start was left). */
    public boolean clockKnown() {
        return clockKnown;
    }
}
