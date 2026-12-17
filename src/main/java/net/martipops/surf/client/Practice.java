package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.core.MoveState;

/**
 * Practice, as CS:S surf servers have it (!saveloc, !tele): save where you are, how fast you're going and where
 * you look, and go back to it any time. Going back puts the timer in practice mode: it stops and no run counts
 * until the player resets (R) to the start, so a saved location can't carry speed into a timed run. Client-only:
 * the client runs the physics and owns position and velocity; the server takes the positions as they come.
 */
final class Practice {
    /** Saved locations kept per world at most (the oldest go first). */
    static final int MAX_LOCS = 100;

    /** A saved location: the full movement state (in the units of the scale it was saved at) and the view. */
    private record Loc(MoveState state, double blocksPerUnit, float yaw, float pitch) {}

    private static final List<Loc> locs = new ArrayList<>();
    /** The location /tele goes to with no number: the last saved or last teleported to. */
    private static int current = -1;
    private static boolean active;
    /** R was pressed in practice; it ends once the server says the reset is done. */
    private static boolean resetPending;
    /** No reset awaited (reset ids start at 1). */
    static final int NO_RESET = 0;
    /** The last R's id, and the R whose RESET_DONE still counts (NO_RESET: none; practice re-entered since). */
    private static int lastReset, awaitedReset = NO_RESET;

    private Practice() {}

    /** Whether the timer is off because the player used a saved location since their last reset. */
    static boolean active() {
        return active;
    }

    /** Saves the current state; returns the message to show. */
    static String save() {
        MoveState s = ClientPhysics.snapshot();
        var p = net.minecraft.client.Minecraft.getInstance().player;
        if (s == null || p == null) return "Saveloc works in surf or bhop movement (press V)";
        if (locs.size() == MAX_LOCS) {
            locs.remove(0);
            current = Math.max(0, current - 1);
        }
        locs.add(new Loc(s, ClientConfig.blocksPerUnit(), p.getYRot(), p.getXRot()));
        current = locs.size() - 1;
        return String.format(Locale.ROOT, "Saved location #%d (%.0f u/s). /tele to go back", current + 1, s.vel.horizontalLength());
    }

    /** Teleports to saved location n (1-based), or the current one if n is 0; returns the message to show. */
    static String tele(int n) {
        if (locs.isEmpty()) return "No saved locations: /saveloc first";
        int i = n == 0 ? current : n - 1;
        if (i < 0 || i >= locs.size()) return "No location #" + n + " (1-" + locs.size() + ")";
        Loc loc = locs.get(i);
        if (Math.abs(loc.blocksPerUnit - ClientConfig.blocksPerUnit()) > 1e-12) return "Location #" + (i + 1) + " was saved at another scale";
        if (!ClientPhysics.restore(loc.state, loc.yaw, loc.pitch)) return "Teleport works in surf or bhop movement (press V)";
        current = i;
        boolean was = active;
        active = true;
        forgetReset();
        return "Location #" + (i + 1) + (was ? "" : ". Practice mode: the timer is off until you reset (R)");
    }

    static String list() {
        if (locs.isEmpty()) return "No saved locations";
        return locs.size() + " saved location(s), current #" + (current + 1);
    }

    /** Goes to the next (dir 1) or previous (-1) checkpoint, wrapping round; the message to show. */
    static String cycle(int dir) {
        if (locs.isEmpty()) return "No checkpoints: save one first (" + SurfClient.SAVELOC_KEY.getTranslatedKeyMessage().getString() + ")";
        int i = current < 0 ? 0 : Math.floorMod(current + dir, locs.size());
        return tele(i + 1);
    }

    /** The pause key: freeze in place (practice), or resume from where it froze. The message to show. */
    static String togglePause() {
        if (ClientPhysics.paused()) {
            boolean run = ClientPhysics.runHeld(), lost = ClientPhysics.heldRunLost();
            ClientPhysics.resume();
            if (run) return "Run resumed where it paused (not ranked: you built during it)";
            // A build pause's run that ended meanwhile (a style or physics change, the server): no practice, the
            // timer simply starts again from a start.
            if (lost && !active) return "Resumed: the paused run ended meanwhile (a style or physics change); the timer starts again from a start";
            return "Resumed (practice: the timer is off until you reset)";
        }
        if (!ClientPhysics.pause()) return "Pause works in surf or bhop movement (press V)";
        active = true;
        forgetReset();
        return "Paused";
    }

    /** The saved checkpoints for the HUD: "#n speed u/s", the current one marked. */
    static List<String> hudLines() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < locs.size(); i++) {
            out.add(String.format(Locale.ROOT, "%s#%d  %.0f u/s", i == current ? "> " : "  ", i + 1, locs.get(i).state.vel.horizontalLength()));
        }
        return out;
    }

    static int current() {
        return current;
    }

    static int count() {
        return locs.size();
    }

    /**
     * R was pressed: a pause ends at once (the server's reset must be able to move the player), but practice holds
     * until the server says this reset is done (RunControl.RESET_DONE with its id, then ClientPhysics takes its
     * position). Ending it on the key alone would let a run start from wherever practice left the player. Returns the
     * id to send with the request.
     */
    static int resetRequested() {
        resetPending = active;
        lastReset = lastReset == Integer.MAX_VALUE ? 1 : lastReset + 1;
        awaitedReset = lastReset;
        ClientPhysics.dropPause();
        return lastReset;
    }

    /** The R whose done still counts, or NO_RESET. */
    static int awaitedReset() {
        return awaitedReset;
    }

    /** Whether a RESET_DONE with this id is for the reset still awaited. */
    static boolean awaits(int id) {
        return id != NO_RESET && id == awaitedReset;
    }

    /**
     * The reset id is done and the player is where the server put it: practice ends, if this is the reset still
     * awaited. Returns whether it was (anything else is stale and changes nothing).
     */
    static boolean takeReset(int id) {
        if (!awaits(id)) return false;
        awaitedReset = NO_RESET;
        if (resetPending) endPractice();
        return true;
    }

    /** Practice re-entered (or left the world): an R before it no longer counts, nor its done if already here. */
    private static void forgetReset() {
        resetPending = false;
        awaitedReset = NO_RESET;
        ClientPhysics.dropResetAck();
    }

    /** Whether R was pressed in practice and its reset hasn't landed yet. */
    static boolean resetPending() {
        return resetPending;
    }

    /** Ends practice: the timer counts again, and a pause ends where it is. */
    static void endPractice() {
        active = false;
        resetPending = false;
        ClientPhysics.dropPause();
    }

    /**
     * Something froze the movement mid-run that a run can't contain (the replay viewer): the run in progress stops
     * counting, as with a saved location. Returns whether there was one.
     */
    static boolean stopRun() {
        if (ClientPhysics.timer.state() != net.martipops.surf.core.RunTimer.State.RUNNING) return false;
        active = true;
        forgetReset();
        return true;
    }

    /** Leaving the world: locations belong to it. */
    static void clear() {
        locs.clear();
        current = -1;
        active = false;
        forgetReset();
        ClientPhysics.dropPause();
    }
}
