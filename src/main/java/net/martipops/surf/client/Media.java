package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.MoveInput;
import net.martipops.surf.core.MoveState;
import net.martipops.surf.core.TutorialPilot;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.gen.Profile;
import net.martipops.surf.net.SurfNet;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * The README's pictures (scripts/media.sh, -Dmcsurf.media=true beside the self-test's switch): only the mod's own
 * tutorial and a course built by the generator, with no CS:S textures read (MapTextures.NO_GAME_TEXTURES). The
 * autopilot (core/TutorialPilot) runs the tutorial once for a PB, then again a little slower racing that PB's ghost,
 * filmed from behind a frame each tick into screenshots/mcsurf-selftest-clip-NNNN.png. Then a built course ahead: the
 * nodes with the ramp tool in hand, a node's settings (N), and a tube and a half-pipe, a screenshot each.
 */
final class Media {
    static final boolean ON = SelfTest.ON && Boolean.getBoolean("mcsurf.media");
    /** A replay (in the run's mcsurf/replays) to take stills of on MAP instead (ReplayShots); empty: the README set. */
    static final String REPLAY = System.getProperty("mcsurf.media.replay", ""), MAP = System.getProperty("mcsurf.media.map", "");

    private static final double TICKS_PER_SECOND = 20;
    private static final int SETUP_AT = 20, LOAD_AT = 40;
    /** Ticks for the map's brushes and zones to arrive, then to stand at the start before a run. */
    private static final int LOAD_TIMEOUT = 400, BEFORE_RUN = 40;
    /** A run's longest (ticks), and how long after the end zone it keeps filming. */
    private static final int RUN_TIMEOUT = 20 * 45, AFTER_END = 40;
    /** Ticks to wait for the PB ghost at the start, and once it's there. */
    private static final int GHOST_TIMEOUT = 300, GHOST_SETTLE = 20;
    /** The second run's floor speed cap (u/s): slower than the first, so its ghost leads (TutorialPilotTest checks it). */
    private static final double SLOWER_FLOOR = 480;
    /** The tutorial's start zone in its own blocks: x from -4, y from 0, z from -6 (core/Tutorial). */
    private static final double START_X0 = -4, START_Z0 = -6;
    /** The built course: this far from the tutorial (blocks, +z), its points, and ticks for it to generate. */
    private static final double COURSE_AWAY = 400, COURSE_UP = 10;
    private static final int COURSE_POINTS = 12, COURSE_BUILD = 80;
    /** The builder's view: from beside and above one point (counting along the course), looking at a later one. */
    private static final int VIEW_FROM_POINT = 0, VIEW_AT_POINT = 3;
    private static final V3 VIEW_EYE = new V3(-4, 7, -12);
    /** The pipe pair: the points (counting from 0 along the course) that become a tube and a half-pipe. */
    private static final int TUBE_POINT = 3, HALF_POINT = 5;
    private static final int SCREEN_WAIT = 20, SHOT_WAIT = 10;
    /** The camera's pitch while running (degrees down). */
    private static final float CLIP_PITCH = 18;

    private enum Phase { SETUP, LOAD, BEFORE1, RUN1, GHOST, RUN2, COURSE, NODES, SETTINGS, PIPES, PIPE_SHOT, DONE }

    private static Phase phase = Phase.SETUP;
    private static int since;
    private static V3 origin;
    private static TutorialPilot pilot;
    private static int frames, endTicks;
    private static V3 courseAt;
    private static List<BuildView.Point> course = List.of();

    private Media() {}

    /** The pilot's input this step while a run is on, else null (the keys). */
    static MoveInput override(LocalPlayer p) {
        if (pilot == null || origin == null) return null;
        MoveState s = ClientPhysics.stateNow();
        if (s == null) return null;
        // The pilot works in the tutorial's own blocks: the state moved back to the map's origin.
        double units = ClientConfig.unitsPerBlock;
        MoveState local = s.copy();
        local.pos = s.pos.sub(origin.mul(units));
        return pilot.next(local, MoveConfig.surf());
    }

    static void tick(Minecraft mc, int ticks) {
        if (!REPLAY.isEmpty()) {
            ReplayShots.tick(mc, ticks);
            return;
        }
        LocalPlayer p = mc.player;
        since++;
        // Nothing but the picture: no chat over it, no welcome card.
        mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN);
        if (mc.screen instanceof WelcomeScreen) mc.setScreen(null);
        // Looking a little down while running: the course ahead (and the ghost on it) above the HUD's lines. Only the
        // camera: the pilot's input looks level.
        if (pilot != null) p.setXRot(CLIP_PITCH);
        switch (phase) {
            case SETUP -> {
                if (ticks == SETUP_AT) {
                    p.connection.sendCommand("gamemode adventure");
                    p.connection.sendCommand("time set noon");
                    p.connection.sendCommand("weather clear");
                    p.connection.sendCommand("effect give @s minecraft:resistance 600 4 true");
                }
                if (ticks == LOAD_AT) {
                    p.connection.sendCommand("surf load " + net.martipops.surf.core.Tutorial.NAME);
                    next(Phase.LOAD);
                }
            }
            case LOAD -> {
                Zone start = zone(Zone.Kind.START), end = zone(Zone.Kind.END);
                if (start != null && end != null) {
                    origin = new V3(start.minX() - START_X0, start.minY(), start.minZ() - START_Z0);
                    log("tutorial loaded, its origin at %s, the end zone from x %.1f", origin, end.minX());
                    SurfClient.setMode(SurfMode.SURF);
                    // First person: the HUD clear, the PB ghost ahead in view.
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    SurfClient.resetRun();
                    next(Phase.BEFORE1);
                } else if (since > LOAD_TIMEOUT) {
                    fail("the tutorial never loaded");
                }
            }
            case BEFORE1 -> {
                if (since == BEFORE_RUN) {
                    pilot = new TutorialPilot(1 / ClientConfig.unitsPerBlock);
                    next(Phase.RUN1);
                }
            }
            case RUN1 -> {
                if (ran(mc)) {
                    log("run 1 done (%.1f s)", since / TICKS_PER_SECOND);
                    pilot = null;
                    SurfClient.resetRun();
                    next(Phase.GHOST);
                }
            }
            case GHOST -> {
                boolean ghost = pbGhost(mc);
                if (ghost && endTicks == 0) endTicks = since;
                if (endTicks > 0 && since >= endTicks + GHOST_SETTLE || since > GHOST_TIMEOUT) {
                    log(ghost ? "the PB ghost is at the start" : "no PB ghost came: filming without one");
                    endTicks = 0;
                    pilot = new TutorialPilot(1 / ClientConfig.unitsPerBlock, SLOWER_FLOOR);
                    next(Phase.RUN2);
                }
            }
            case RUN2 -> {
                SelfTest.shot(mc, String.format(Locale.ROOT, "clip-%04d", frames++));
                if (ran(mc)) {
                    log("run 2 filmed: %d frames", frames);
                    // The race's line off the HUD for the builder's pictures.
                    p.connection.sendCommand("surf ghost stop");
                    pilot = null;
                    next(Phase.COURSE);
                }
            }
            case COURSE -> {
                if (since == 1) {
                    SurfClient.setMode(SurfMode.VANILLA);
                    mc.options.setCameraType(CameraType.FIRST_PERSON);
                    p.connection.sendCommand("gamemode creative");
                    courseAt = new V3(Math.floor(origin.x), Math.floor(origin.y + COURSE_UP), Math.floor(origin.z + COURSE_AWAY));
                    p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f -90 0", courseAt.x, courseAt.y, courseAt.z));
                }
                if (since == SCREEN_WAIT) {
                    p.connection.sendCommand("surf selftest perfcourse " + COURSE_POINTS);
                    p.connection.sendCommand("clear @s");
                    p.connection.sendCommand("give @s " + net.martipops.surf.SurfMod.ID + ":" + net.martipops.surf.SurfMod.RAMP_TOOL_NAME);
                }
                if (since > SCREEN_WAIT) holdTool(p);
                if (since == SCREEN_WAIT + COURSE_BUILD) {
                    course = new ArrayList<>(BuildView.points());
                    course.sort(Comparator.comparingDouble(pt -> pt.at().x));
                    log("course built: %d points in view, %d brushes", course.size(), SurfClient.brushes().size());
                    if (course.size() > HALF_POINT) {
                        V3 from = course.get(VIEW_FROM_POINT).at().sub(courseAt), to = course.get(VIEW_AT_POINT).at().sub(courseAt);
                        look(p, from.add(VIEW_EYE), to);
                    }
                    next(Phase.NODES);
                }
            }
            case NODES -> {
                holdTool(p);
                if (since == SHOT_WAIT) SelfTest.shot(mc, "builder");
                if (since == SHOT_WAIT + 1 && course.size() > HALF_POINT) {
                    // The server answers for a point within reach of the eye: go up to it first.
                    near(p, course.get(TUBE_POINT));
                    next(Phase.SETTINGS);
                } else if (since == SHOT_WAIT + 1) {
                    fail("the course has " + course.size() + " points");
                }
            }
            case SETTINGS -> {
                holdTool(p);
                if (since == SHOT_WAIT) NodeScreen.query(course.get(settingsDone == 0 ? TUBE_POINT : HALF_POINT).id());
                // Each point's screen: once it's up, a picture of the first, then the profile changed and closed.
                SurfNet.NodeInfo i = NodeScreen.shown();
                if (i == null) {
                    if (since > SCREEN_TIMEOUT) fail("no settings screen came for point " + settingsDone);
                    return;
                }
                if (openedAt < 0) openedAt = since;
                if (since < openedAt + SHOT_WAIT) return;
                if (settingsDone == 0) {
                    SelfTest.shot(mc, "settings");
                    NodeScreen.send(i.withProfile(SurfNet.ProfileInfo.of(Profile.RAMP.withType(Profile.Type.TUBE))));
                    mc.setScreen(null);
                    settingsDone = 1;
                    openedAt = -1;
                    since = 0;
                    near(p, course.get(HALF_POINT));
                } else {
                    NodeScreen.send(i.withProfile(SurfNet.ProfileInfo.of(Profile.RAMP.withType(Profile.Type.HALF_PIPE))));
                    mc.setScreen(null);
                    log("a tube from point %d, a half-pipe from point %d", TUBE_POINT, HALF_POINT);
                    next(Phase.PIPES);
                }
            }
            case PIPES -> {
                holdTool(p);
                if (since == SCREEN_WAIT) {
                    // From beside and above the pipe pair, looking at its middle.
                    V3 a = course.get(TUBE_POINT).at(), b = course.get(HALF_POINT + 1).at();
                    V3 mid = a.add(b).mul(0.5);
                    V3 eye = mid.add(new V3(-PIPE_BACK, PIPE_UP, -PIPE_SIDE));
                    look(p, eye.sub(courseAt), mid.sub(courseAt));
                    next(Phase.PIPE_SHOT);
                }
            }
            case PIPE_SHOT -> {
                holdTool(p);
                if (since == SHOT_WAIT) {
                    SelfTest.shot(mc, "pipes");
                    log("RESULT media: %d clip frames, builder, settings and pipes shots", frames);
                    next(Phase.DONE);
                    SelfTest.quit(mc);
                }
            }
            case DONE -> { }
        }
    }

    /** Flying, the ramp tool in the selected slot (the build view shows the points only while it's held). */
    private static void holdTool(LocalPlayer p) {
        p.getAbilities().flying = true;
        p.getInventory().setSelectedSlot(0);
    }

    /** Ticks to wait for a settings screen; when the one up now opened, and how many points' screens are done. */
    private static final int SCREEN_TIMEOUT = 100;
    private static int openedAt = -1, settingsDone;

    /** The pipe shot's eye: back along the course, up and to the side of the pair's middle (blocks). */
    private static final double PIPE_BACK = 14, PIPE_UP = 8, PIPE_SIDE = 14;

    /** The run reached the end zone a while ago (or took too long). */
    private static boolean ran(Minecraft mc) {
        if (pilot.stage() == TutorialPilot.Stage.DONE) {
            if (endTicks == 0) endTicks = since;
            if (since - endTicks >= AFTER_END) {
                endTicks = 0;
                return true;
            }
        }
        if (since > RUN_TIMEOUT) {
            log("a run took too long, stopped in %s", pilot.stage());
            endTicks = 0;
            return true;
        }
        return false;
    }

    private static boolean pbGhost(Minecraft mc) {
        for (var e : mc.level.entitiesForRendering()) {
            if (e instanceof net.martipops.surf.server.GhostEntity g && g.getCustomName() != null && g.getCustomName().getString().startsWith("PB ")) return true;
        }
        return false;
    }

    /** Teleports to eye (blocks from the course's corner) looking at a point. */
    private static void look(LocalPlayer p, V3 eye, V3 at) {
        V3 from = courseAt.add(eye), to = courseAt.add(at);
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90, pitch = -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f %.1f %.1f", from.x, from.y - EYE, from.z, yaw, pitch));
    }

    /** Eye beside a point and looking at it, close enough for the server's pick (Placement.PICK_REACH). */
    private static void near(LocalPlayer p, BuildView.Point pt) {
        V3 at = pt.at().sub(courseAt);
        look(p, at.add(NEAR_EYE), at);
    }

    /** Where the eye goes for a point's settings: back, up and to the side of it (blocks), a few blocks off. */
    private static final V3 NEAR_EYE = new V3(-2.5, 1.5, -1.5);

    /** Eye height over the feet (blocks), for teleporting the eye somewhere. */
    private static final double EYE = 1.62;

    private static Zone zone(Zone.Kind kind) {
        for (Zone z : SurfClient.zones()) if (z.kind() == kind) return z;
        return null;
    }

    private static void next(Phase p) {
        phase = p;
        since = 0;
    }

    private static void fail(String why) {
        log("RESULT media FAILED: %s", why);
        next(Phase.DONE);
        SelfTest.quit(Minecraft.getInstance());
    }

    private static void log(String fmt, Object... args) {
        SelfTest.log("media: " + fmt, args);
    }
}
