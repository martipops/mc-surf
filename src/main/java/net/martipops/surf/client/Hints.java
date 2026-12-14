package net.martipops.surf.client;

import java.util.EnumMap;
import java.util.Map;
import net.martipops.surf.NodeItem;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.RunTimer;
import net.minecraft.client.Minecraft;

/**
 * Short key hints under the HUD for what to do next. A hint shows while its situation holds and retires for the
 * session once the player has done what it says a few times. Off in the config (HUD and hints, Key hints).
 */
final class Hints {
    /** A hint stops after the player has followed it this many times. */
    private static final int RETIRE_AFTER = 3;
    /** Ticks a situation must hold before its hint shows (no flicker on brief passes). */
    private static final int SHOW_AFTER_TICKS = 20;

    enum Hint {
        SURF_MODE, LOAD_MAP, LEAVE_START, LET_GO_OF_W,
        // Build view (a builder item in hand), first use: what to try next. The HUD lines below say what a click does.
        FIRST_POINT, SECOND_POINT, POINT_KEYS, BEND, SCAFFOLD, ZONE;
    }

    private static final Map<Hint, Integer> followed = new EnumMap<>(Hint.class);
    private static Hint showing, pending;
    private static int heldTicks;
    private static String text;

    private Hints() {}

    static void tick(Minecraft mc, SurfMode mode) {
        Hint now = situation(mc, mode);
        // Leaving a situation by doing what the hint said counts toward retiring it.
        if (showing != null && now != showing) followed.merge(showing, 1, Integer::sum);
        if (now != pending) {
            pending = now;
            heldTicks = 0;
        } else if (heldTicks < SHOW_AFTER_TICKS) {
            heldTicks++;
        }
        boolean show = now != null && heldTicks >= SHOW_AFTER_TICKS && followed.getOrDefault(now, 0) < RETIRE_AFTER
            && ClientConfig.showHints && mc.screen == null;
        showing = show ? now : null;
        text = show ? text(now) : null;
    }

    /** The hint to draw, or null. */
    static String current() {
        return text;
    }

    /** The player did what a hint says (pressed its key, started its drag): it retires at once. */
    static void did(Hint h) {
        followed.put(h, RETIRE_AFTER);
    }

    private static Hint situation(Minecraft mc, SurfMode mode) {
        if (BuildView.active()) return buildSituation(mc);
        boolean mapHere = SurfClient.brushes().size() > 0;
        if (!mode.active()) return mapHere ? Hint.SURF_MODE : null;
        if (!mapHere) return Hint.LOAD_MAP;
        if (ClientPhysics.timer.state() == RunTimer.State.IN_START) return Hint.LEAVE_START;
        if (ClientPhysics.surfingRamp() && mc.options.keyUp.isDown()) return Hint.LET_GO_OF_W;
        return null;
    }

    /** The builder hint for what's in hand and under the crosshair now (no show delay or retiring), or null. */
    static Hint buildHint(Minecraft mc) {
        return BuildView.active() ? buildSituation(mc) : null;
    }

    /** Build view: the first thing to try with what's in hand, by where the crosshair is and how far the course has come. */
    private static Hint buildSituation(Minecraft mc) {
        if (BuildView.dragging() >= 0) return null;
        if (BuildView.holdingScaffold()) return Hint.SCAFFOLD;
        if (BuildView.holdingZoneItem()) return Hint.ZONE;
        var p = mc.player;
        if (p == null || !(p.getMainHandItem().getItem() instanceof NodeItem || p.getOffhandItem().getItem() instanceof NodeItem)) return null;
        if (BuildView.pickedHandle() >= 0) return Hint.BEND;
        if (BuildView.picked() != null) return Hint.POINT_KEYS;
        int points = BuildView.points().size();
        if (points == 0) return Hint.FIRST_POINT;
        if (points == 1) return Hint.SECOND_POINT;
        return null;
    }

    private static String key(net.minecraft.client.KeyMapping k) {
        return k.getTranslatedKeyMessage().getString();
    }

    private static String text(Hint h) {
        return switch (h) {
            case FIRST_POINT -> "Right-click places a point where the outline is, even in the air (sneak + scroll: nearer, farther)";
            case SECOND_POINT -> "Place a second point: a ramp forms between the two";
            case POINT_KEYS -> key(SurfClient.QUICK_KEY) + " on a point: quick changes; " + key(SurfClient.NODE_KEY) + ": all its settings";
            case BEND -> "Hold right-click on the handle and move to bend the ramp";
            case SCAFFOLD -> "Scaffold goes where the outline is, even in the air, and breaks in one hit: platforms to build from";
            case ZONE -> "Right-click places the zone; right-click its marker later for its settings";
            case SURF_MODE -> "Press " + SurfClient.MODE_KEY.getTranslatedKeyMessage().getString() + " for surf mode";
            case LOAD_MAP -> "Press " + SurfClient.MAPS_KEY.getTranslatedKeyMessage().getString() + " to load a map";
            case LEAVE_START -> "Leave the start zone to start the timer";
            case LET_GO_OF_W -> "Let go of W on ramps: hold A or D into the ramp";
        };
    }
}
