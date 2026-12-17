package net.martipops.surf.client;

import java.util.ArrayDeque;
import java.util.Locale;
import net.martipops.surf.core.V3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Stills of a replay's ghost on a map (Media with -Dmcsurf.media.replay and -Dmcsurf.media.map; scripts/media.sh
 * replay): the map loaded, the replay raced and started at once, and a spectator's camera behind, above and beside the
 * ghost, a picture every few seconds into screenshots/mcsurf-selftest-replay-NNN.png. The GUI is hidden, which also
 * hides name tags: no player's name is in the picture.
 */
final class ReplayShots {
    private static final int SETUP_AT = 20, LOAD_AT = 40;
    /** Ticks for a big map's brushes and zones to arrive, then before the ghost and between loading it and its start. */
    private static final int LOAD_TIMEOUT = 2400, AFTER_LOAD = 100, GHOST_WAIT = 40;
    /** A picture this often (ticks) once the ghost runs, after a first wait, up to this many. */
    private static final int SHOT_EVERY = 40, FIRST_SHOT = 40, MAX_SHOTS = 60;
    /** Ticks without the ghost (it finished and went) before stopping. */
    private static final int GONE_TIMEOUT = 100;
    /** The camera: this far behind along the ghost's heading, above and to the side of it (blocks). */
    private static final double BACK = 7, UP = 3, SIDE = 4;
    /** The heading from where the ghost was this many ticks ago (smooths its turns). */
    private static final int HEADING_TICKS = 6;
    /** Aim at the ghost's middle, this far above its feet (blocks). */
    private static final double AIM_UP = 1;
    /** Below this movement over HEADING_TICKS (blocks), the heading isn't changed. */
    private static final double MIN_MOVE = 0.5;

    private enum Phase { SETUP, LOAD, GHOST, RUN, DONE }

    private static Phase phase = Phase.SETUP;
    private static int since, shots, gone, loadedAt = -1;
    private static final ArrayDeque<V3> trail = new ArrayDeque<>();
    private static double headX = 1, headZ;

    private ReplayShots() {}

    static void tick(Minecraft mc, int ticks) {
        LocalPlayer p = mc.player;
        since++;
        mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN);
        if (mc.screen != null) mc.setScreen(null);
        //? if >=26.3 {
        /*if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        *///?} else {
        mc.options.hideGui = true;
        //?}
        switch (phase) {
            case SETUP -> {
                if (ticks == SETUP_AT) {
                    p.connection.sendCommand("gamemode spectator");
                    p.connection.sendCommand("time set noon");
                    p.connection.sendCommand("weather clear");
                }
                if (ticks == LOAD_AT) {
                    p.connection.sendCommand("surf load " + Media.MAP);
                    next(Phase.LOAD);
                }
            }
            case LOAD -> {
                if (!SurfClient.zones().isEmpty() && SurfClient.brushes().size() > 0) {
                    if (loadedAt < 0) loadedAt = since;
                    if (since >= loadedAt + AFTER_LOAD) {
                        log("%s loaded: %d brushes", Media.MAP, SurfClient.brushes().size());
                        p.connection.sendCommand("surf ghost " + Media.REPLAY);
                        next(Phase.GHOST);
                    }
                } else if (since > LOAD_TIMEOUT) {
                    fail(Media.MAP + " never loaded");
                }
            }
            case GHOST -> {
                if (since == GHOST_WAIT) {
                    p.connection.sendCommand("surf ghost go");
                    next(Phase.RUN);
                }
            }
            case RUN -> {
                V3 g = ghost(mc);
                if (g == null) {
                    if (++gone > GONE_TIMEOUT) finish();
                    return;
                }
                gone = 0;
                follow(p, g);
                if (since >= FIRST_SHOT && (since - FIRST_SHOT) % SHOT_EVERY == 0) {
                    SelfTest.shot(mc, String.format(Locale.ROOT, "replay-%03d", shots++));
                    if (shots >= MAX_SHOTS) finish();
                }
            }
            case DONE -> { }
        }
    }

    /** The camera behind, above and beside the ghost, looking at it. */
    private static void follow(LocalPlayer p, V3 g) {
        trail.addLast(g);
        if (trail.size() > HEADING_TICKS) {
            V3 then = trail.removeFirst();
            double dx = g.x - then.x, dz = g.z - then.z, len = Math.hypot(dx, dz);
            if (len > MIN_MOVE) {
                headX = dx / len;
                headZ = dz / len;
            }
        }
        double ex = g.x - headX * BACK - headZ * SIDE, ey = g.y + UP, ez = g.z - headZ * BACK + headX * SIDE;
        double ax = g.x - ex, ay = g.y + AIM_UP - ey, az = g.z - ez;
        float yaw = (float) (Math.toDegrees(Math.atan2(az, ax)) - 90);
        float pitch = (float) -Math.toDegrees(Math.atan2(ay, Math.hypot(ax, az)));
        p.getAbilities().flying = true;
        p.setDeltaMovement(0, 0, 0);
        p.setPos(ex, ey - p.getEyeHeight(), ez);
        p.setYRot(yaw);
        p.setXRot(pitch);
        p.yRotO = yaw;
        p.xRotO = pitch;
    }

    private static V3 ghost(Minecraft mc) {
        for (var e : mc.level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity) return new V3(e.getX(), e.getY(), e.getZ());
        }
        return null;
    }

    private static void finish() {
        log("RESULT media replay: %d stills", shots);
        next(Phase.DONE);
        SelfTest.quit(Minecraft.getInstance());
    }

    private static void fail(String why) {
        log("RESULT media replay FAILED: %s", why);
        next(Phase.DONE);
        SelfTest.quit(Minecraft.getInstance());
    }

    private static void next(Phase p) {
        phase = p;
        since = 0;
    }

    private static void log(String fmt, Object... args) {
        SelfTest.log("media: " + fmt, args);
    }
}
