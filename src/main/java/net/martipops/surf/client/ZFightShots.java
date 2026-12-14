package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.FaceCull;
import net.martipops.surf.core.V3;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

/**
 * Screenshots for z-fighting (scripts/play.sh shots, -Dmcsurf.shots=map,map,...; "course" is a built course): for
 * each map, the faces FaceCull leaves out most of (inside or pressed against a brush) are looked at from a grazing
 * angle, near and far, with textures on and off, each with that leaving-out off (before) and on (after). Files in the
 * instance's screenshots/ as zfight-&lt;map&gt;-&lt;spot&gt;-&lt;distance&gt;-&lt;tex|flat&gt;-&lt;before|after&gt;.png; quits at the end.
 */
final class ZFightShots {
    private static final String LIST = System.getProperty("mcsurf.shots", "");
    static final boolean ON = !LIST.isEmpty();

    /** Spots per map, the camera's distances (blocks) and its angle above the face (degrees). */
    private static final int SPOTS = 3;
    private static final double[] DISTANCES = {40, 120};
    private static final double GRAZE_DEGREES = 10;
    /** Ticks: after joining, the most a map gets to arrive, how long its count must hold, and after each move. */
    private static final int SETTLE = 60, ARRIVE_MAX = 2400, STILL = 60, AFTER_MOVE = 30;
    /** Points of the built course. */
    private static final int COURSE_POINTS = 16;
    private static final String COURSE = "course";

    private record Shot(String name, V3 eye, V3 target, boolean textures, boolean hide) {}

    private static final List<String> maps = new ArrayList<>(List.of(LIST.split(",")));
    private static final List<Shot> queue = new ArrayList<>();
    private static int ticks, wait, lastCount = -1, still, loadTicks;
    private static String map;
    private static boolean loading;

    private ZFightShots() {}

    static void tick(Minecraft mc) {
        if (!ON) return;
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return;
        mc.options.pauseOnLostFocus = false;
        //? if >=26.3 {
        /*if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
        *///?} else {
        mc.options.hideGui = true;
        //?}
        // Any screen would cover the shots (the welcome card doesn't open for them).
        if (mc.screen != null) mc.setScreen(null);
        p.getAbilities().flying = true;
        p.setDeltaMovement(0, 0, 0);
        // Held at the shot's pose every tick: before and after must be the same picture but for the mesh.
        if (pending != null) {
            p.setPos(pending.eye().x, pending.eye().y - p.getEyeHeight(), pending.eye().z);
            p.setYRot(pendingYaw);
            p.setXRot(pendingPitch);
            p.yRotO = pendingYaw;
            p.xRotO = pendingPitch;
        }
        if (++ticks < SETTLE) return;
        if (ticks == SETTLE) p.connection.sendCommand("gamemode creative");
        if (wait > 0) {
            wait--;
            return;
        }
        if (loading) {
            int count = SurfClient.brushes().size();
            still = count == lastCount ? still + 1 : 0;
            lastCount = count;
            if (++loadTicks < ARRIVE_MAX && (count == 0 || still < STILL)) return;
            loading = false;
            log("%s: %d brushes", map, count);
            plan();
            return;
        }
        if (!queue.isEmpty()) {
            Shot s = queue.remove(0);
            take(mc, p, s);
            return;
        }
        if (maps.isEmpty()) {
            log("done");
            mc.stop();
            return;
        }
        map = maps.remove(0).trim();
        p.connection.sendCommand("surf unload");
        if (map.equals(COURSE)) p.connection.sendCommand("surf selftest perfcourse " + COURSE_POINTS);
        else p.connection.sendCommand("surf load " + map);
        loading = true;
        loadTicks = 0;
        lastCount = -1;
        still = 0;
        wait = AFTER_MOVE;
    }

    /** A shot: the settings it wants, then the camera there, then (next tick, after the wait) the picture. */
    private static Shot pending;
    private static float pendingYaw, pendingPitch;

    private static void take(Minecraft mc, LocalPlayer p, Shot s) {
        if (pending != s) {
            ClientConfig.mapTextures = s.textures();
            BrushRenderer.hideCovered = s.hide();
            V3 d = s.target().sub(s.eye());
            double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
            float yaw = (float) Math.toDegrees(Math.atan2(-d.x, d.z));
            float pitch = (float) -Math.toDegrees(Math.atan2(d.y, horiz));
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.3f %.3f %.3f %.2f %.2f", s.eye().x, s.eye().y - p.getEyeHeight(),
                s.eye().z, yaw, pitch));
            pending = s;
            pendingYaw = yaw;
            pendingPitch = pitch;
            queue.add(0, s);
            wait = AFTER_MOVE;
            return;
        }
        pending = null;
        Screenshot.grab(mc.gameDirectory, "zfight-" + s.name() + ".png", mc.getMainRenderTarget(), 1,
            msg -> log("shot %s: %s", s.name(), msg.getString()));
    }

    /** The spots: the faces with the most area left out, each looked along from a grazing angle. */
    private static void plan() {
        List<Brush> all = new ArrayList<>(SurfClient.brushes().all());
        Map<String, Double> before = areas(FaceCull.visible(all, FaceCull.PLANE_EPS, f -> false));
        Map<String, Double> after = areas(FaceCull.visible(all, FaceCull.PLANE_EPS, f -> true));
        Map<String, Brush.Face> faces = new HashMap<>();
        Map<String, Brush> owner = new HashMap<>();
        for (Brush b : all) for (Brush.Face f : b.faces()) {
            faces.put(key(b, f), f);
            owner.put(key(b, f), b);
        }
        List<String> keys = new ArrayList<>(before.keySet());
        keys.sort((a, b) -> Double.compare(before.get(b) - after.getOrDefault(b, 0.0), before.get(a) - after.getOrDefault(a, 0.0)));
        String mapName = map.replace('/', '_');
        int i = 0;
        for (String key : keys) {
            if (i >= SPOTS) break;
            Brush.Face f = faces.get(key);
            if (f == null) continue;
            V3 c = V3.ZERO;
            for (V3 q : f.points()) c = c.add(q);
            c = c.mul(1.0 / f.points().size());
            V3 n = f.normal();
            // Along the face: the horizontal direction in its plane (or x for a flat one), tipped up GRAZE_DEGREES.
            V3 along = Math.abs(n.y) > 0.99 ? new V3(1, 0, 0) : V3.UP.cross(n).normalized();
            List<V3> eyes = new ArrayList<>();
            for (double dist : DISTANCES) {
                eyes.add(c.sub(along.mul(dist * Math.cos(Math.toRadians(GRAZE_DEGREES)))).add(n.mul(dist * Math.sin(Math.toRadians(GRAZE_DEGREES)))));
            }
            // A camera inside a solid brush sees past its back faces, onto what it rightly hides: no player sees that.
            if (eyes.stream().anyMatch(e -> all.stream().anyMatch(b -> b.solid && b.contains(e, 0)))) continue;
            log("%s spot %d: %.1f of %.1f square blocks left out now, brush %d, normal %s", mapName, i,
                before.get(key) - after.getOrDefault(key, 0.0), before.get(key), owner.get(key).id, f.normal());
            for (int k = 0; k < DISTANCES.length; k++) {
                double dist = DISTANCES[k];
                V3 eye = eyes.get(k);
                for (boolean tex : new boolean[] {true, false}) {
                    for (boolean hide : new boolean[] {false, true}) {
                        String name = String.format(Locale.ROOT, "%s-%d-%.0f-%s-%s", mapName, i, dist, tex ? "tex" : "flat", hide ? "after" : "before");
                        queue.add(new Shot(name, eye, c, tex, hide));
                    }
                }
            }
            i++;
        }
        // A static prop ramp (faces wearing a model's material), seen whole from in front and above.
        Brush.Face prop = null;
        double biggest = 0;
        for (Brush b : all) for (Brush.Face f : b.faces()) {
            if (f.texture() == null || !f.texture().material().startsWith(PROP_MATERIALS)) continue;
            if (f.normal().y < RAMP_MIN_UP || f.normal().y > RAMP_MAX_UP) continue; // a surf slope, not a wall

            double a = FaceCull.area(f.points(), f.normal());
            if (a > biggest) {
                biggest = a;
                prop = f;
            }
        }
        if (prop != null) {
            V3 c = V3.ZERO;
            for (V3 q : prop.points()) c = c.add(q);
            c = c.mul(1.0 / prop.points().size());
            V3 eye = c.add(prop.normal().mul(PROP_DISTANCE)).add(V3.UP.mul(PROP_DISTANCE * PROP_RISE));
            log("%s prop face %s, %.0f square blocks, at %s", mapName, prop.texture().material(), biggest, c);
            for (boolean tex : new boolean[] {true, false}) {
                queue.add(new Shot(mapName + "-prop-" + (tex ? "tex" : "flat"), eye, c, tex, true));
            }
        }
    }

    /** Static prop faces wear materials under this path; seen from this far along the face's normal, raised this much of it. */
    private static final String PROP_MATERIALS = "models/";
    private static final double PROP_DISTANCE = 90, PROP_RISE = 0.4;
    /** A surf slope's normal: this much up, at least and at most. */
    private static final double RAMP_MIN_UP = 0.3, RAMP_MAX_UP = 0.8;

    private static Map<String, Double> areas(List<FaceCull.Piece> pieces) {
        Map<String, Double> out = new HashMap<>();
        for (FaceCull.Piece p : pieces) out.merge(key(p.brush(), p.face()), FaceCull.area(p.points(), p.face().normal()), Double::sum);
        return out;
    }

    private static String key(Brush b, Brush.Face f) {
        return System.identityHashCode(b) + "/" + f.normal();
    }

    private static void log(String fmt, Object... args) {
        SurfMod.LOG.info("ZFIGHT " + String.format(Locale.ROOT, fmt, args));
    }
}
