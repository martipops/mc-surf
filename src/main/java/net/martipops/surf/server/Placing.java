package net.martipops.surf.server;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.net.SurfNet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Placing a map before loading it (/surf place): the map is read once, and its outline (its bounds, its spawn and its
 * largest brushes) is shown where it would go, green above the ground and red where it would cut into it. The player
 * moves it (nudge, here) and confirms; the load then puts it exactly there and keeps that as the map's placement.
 */
public final class Placing {
    /**
     * A preview: the map file, where its spawn goes now, its boxes relative to that spot (unturned) and the quarter
     * turns it's turned by about it (Brush.turn).
     */
    private record Plan(String name, String fileName, V3 anchor, float[] boxes, int turns) {
        Plan at(V3 a) { return new Plan(name, fileName, a, boxes, turns); }
        Plan turn(int q) { return new Plan(name, fileName, anchor, boxes, Math.floorMod(turns + q, Brush.QUARTERS)); }

        /** The boxes as shown: turned about the anchor (each box's corners turned, then made axis-aligned again). */
        float[] shown() {
            if (turns == 0) return boxes;
            float[] out = new float[boxes.length];
            for (int i = 0; i + SurfNet.BOX_FLOATS <= boxes.length; i += SurfNet.BOX_FLOATS) {
                V3 a = Brush.turnDir(new V3(boxes[i], boxes[i + 1], boxes[i + 2]), turns);
                V3 b = Brush.turnDir(new V3(boxes[i + 3], boxes[i + 4], boxes[i + 5]), turns);
                out[i] = (float) Math.min(a.x, b.x); out[i + 1] = boxes[i + 1]; out[i + 2] = (float) Math.min(a.z, b.z);
                out[i + 3] = (float) Math.max(a.x, b.x); out[i + 4] = boxes[i + 4]; out[i + 5] = (float) Math.max(a.z, b.z);
            }
            return out;
        }
    }

    private static final Map<UUID, Plan> plans = new HashMap<>();
    /** The spawn marker's half size (blocks). */
    private static final float SPAWN_HALF = 0.5f;

    private Placing() {}

    /** Reads the map and shows it at its saved placement, or above the player (raised clear of the ground). */
    public static int start(CommandSourceStack src, String name) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Path dir = SurfCommands.mapsDir(src);
        Optional<Path> found = MapFolder.find(dir, name);
        if (found.isEmpty()) {
            src.sendFailure(Component.literal("No map \"" + name + "\" in " + dir + "."));
            return 0;
        }
        Path file = found.get();
        String fileName = file.getFileName().toString();
        V3 saved = ServerSurf.placement(p.level().dimension(), fileName);
        V3 anchor = saved != null ? saved : new V3(p.getX(), p.getY(), p.getZ());
        int turns = saved != null ? ServerSurf.placementTurns(p.level().dimension(), fileName) : 0;
        double scale = 1.0 / SurfCommands.DEFAULT_UNITS_PER_BLOCK;
        var server = src.getServer();
        src.sendSuccess(() -> Component.literal("Reading " + name + " to place it..."), false);
        CompletableFuture.supplyAsync(() -> {
            try {
                return boxes(SurfCommands.convert(file, scale, anchor, SurfCommands.DEFAULT_FILTER, 0, new String[1]), anchor);
            } catch (IOException e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }).whenComplete((boxes, err) -> server.execute(() -> {
            if (err != null) {
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                src.sendFailure(Component.literal("Can't read " + name + ": " + cause.getMessage()));
                return;
            }
            Plan plan = new Plan(name, fileName, anchor, boxes, turns);
            if (saved == null) plan = plan.at(anchor.add(new V3(0, lift(p, plan), 0)));
            plans.put(p.getUUID(), plan);
            send(p, plan);
            src.sendSuccess(() -> Component.literal((saved != null ? "Showing " + name + " where it was placed before. " : "Showing " + name + " above you. ")
                + "Move it with /surf place nudge <x> <y> <z>, /surf place here or /surf place rotate [left|right], then /surf place confirm "
                + "(or cancel)."), false);
        }));
        return 1;
    }

    /** Moves the preview by whole blocks. */
    public static int nudge(CommandSourceStack src, double dx, double dy, double dz) throws CommandSyntaxException {
        return move(src, plan -> plan.anchor.add(new V3(dx, dy, dz)));
    }

    /** Moves the preview's spawn to the player (raised clear of the ground). */
    public static int here(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        return move(src, plan -> {
            Plan at = plan.at(new V3(p.getX(), p.getY(), p.getZ()));
            return at.anchor.add(new V3(0, lift(p, at), 0));
        });
    }

    /** Turns the preview a quarter turn about its spawn: right (clockwise seen from above), or left. */
    public static int rotate(CommandSourceStack src, boolean right) throws CommandSyntaxException {
        return change(src, plan -> plan.turn(right ? 1 : -1));
    }

    private static int move(CommandSourceStack src, java.util.function.Function<Plan, V3> to) throws CommandSyntaxException {
        return change(src, plan -> plan.at(to.apply(plan)));
    }

    private static int change(CommandSourceStack src, java.util.function.UnaryOperator<Plan> how) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Plan plan = plans.get(p.getUUID());
        if (plan == null) return none(src);
        Plan moved = how.apply(plan);
        plans.put(p.getUUID(), moved);
        boolean clear = send(p, moved);
        src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%s's spawn at %.0f %.0f %.0f, turned %d degrees%s", moved.name,
            moved.anchor.x, moved.anchor.y, moved.anchor.z, moved.turns * QUARTER_TURN_DEGREES, clear ? "" : " (cuts into the ground: move it up)")),
            false);
        return 1;
    }

    /** Loads the map where the preview is, and keeps that placement. */
    public static int confirm(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Plan plan = plans.remove(p.getUUID());
        if (plan == null) return none(src);
        Platform.toPlayer(p, end());
        return SurfCommands.importMap(src, plan.fileName, SurfCommands.DEFAULT_UNITS_PER_BLOCK, SurfCommands.DEFAULT_FILTER, true, false, plan.anchor,
            plan.turns);
    }

    public static int cancel(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        if (plans.remove(p.getUUID()) == null) return none(src);
        Platform.toPlayer(p, end());
        src.sendSuccess(() -> Component.literal("Placement cancelled."), false);
        return 1;
    }

    /** The player changed dimension: their preview goes, on their screen too. */
    public static void drop(ServerPlayer p) {
        if (plans.remove(p.getUUID()) != null) Platform.toPlayer(p, end());
    }

    /** The player left: their preview goes. */
    public static void forget(ServerPlayer p) {
        plans.remove(p.getUUID());
    }

    public static void clear() {
        plans.clear();
    }

    private static int none(CommandSourceStack src) {
        src.sendFailure(Component.literal("Nothing being placed: /surf place <map> first."));
        return 0;
    }

    private static SurfNet.Preview end() {
        return new SurfNet.Preview("", 0, 0, 0, new float[0], true);
    }

    /** Sends the preview; whether the map is clear of the ground there. */
    private static boolean send(ServerPlayer p, Plan plan) {
        boolean clear = lift(p, plan) <= 0;
        Platform.toPlayer(p, new SurfNet.Preview(MapFolder.shortName(plan.fileName), plan.anchor.x, plan.anchor.y, plan.anchor.z, plan.shown(), clear));
        return clear;
    }

    private static final int QUARTER_TURN_DEGREES = 90;

    /** How far the plan must go up to clear the terrain under it. */
    private static double lift(ServerPlayer p, Plan plan) {
        float[] b = plan.shown();
        V3 a = plan.anchor;
        return SurfCommands.liftAboveTerrain(p.level(), a.x + b[0], a.z + b[2], a.x + b[3], a.z + b[5], a.y + b[1]);
    }

    /** The bounds, the spawn and the largest brushes, relative to the anchor. */
    private static float[] boxes(BspImport.Result r, V3 anchor) {
        List<Brush> brushes = new ArrayList<>(r.brushes());
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE;
        double x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
        for (Brush b : brushes) {
            x0 = Math.min(x0, b.minX); y0 = Math.min(y0, b.minY); z0 = Math.min(z0, b.minZ);
            x1 = Math.max(x1, b.maxX); y1 = Math.max(y1, b.maxY); z1 = Math.max(z1, b.maxZ);
        }
        if (brushes.isEmpty()) x0 = y0 = z0 = x1 = y1 = z1 = 0;
        brushes.sort(Comparator.comparingDouble((Brush b) -> (b.maxX - b.minX) * (b.maxY - b.minY) * (b.maxZ - b.minZ)).reversed());
        int n = Math.min(brushes.size(), SurfNet.MAX_PREVIEW_BOXES - 2);
        float[] out = new float[(n + 2) * SurfNet.BOX_FLOATS];
        put(out, 0, x0 - anchor.x, y0 - anchor.y, z0 - anchor.z, x1 - anchor.x, y1 - anchor.y, z1 - anchor.z);
        V3 s = r.spawn().sub(anchor);
        put(out, 1, s.x - SPAWN_HALF, s.y, s.z - SPAWN_HALF, s.x + SPAWN_HALF, s.y + 2 * SPAWN_HALF, s.z + SPAWN_HALF);
        for (int i = 0; i < n; i++) {
            Brush b = brushes.get(i);
            put(out, i + 2, b.minX - anchor.x, b.minY - anchor.y, b.minZ - anchor.z, b.maxX - anchor.x, b.maxY - anchor.y, b.maxZ - anchor.z);
        }
        SurfMod.LOG.info("Placement preview: {} brushes, {} shown", brushes.size(), n);
        return out;
    }

    private static void put(float[] out, int box, double... v) {
        for (int k = 0; k < SurfNet.BOX_FLOATS; k++) out[box * SurfNet.BOX_FLOATS + k] = (float) v[k];
    }
}
