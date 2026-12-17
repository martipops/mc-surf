package net.martipops.surf.server;

import java.util.List;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.Zone;
import net.martipops.surf.net.SurfNet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.functions.CommandFunction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * What datapacks can do with runs, without Java (docs/datapacks.md): send players to a map's zones, stop their run,
 * and react to finishes. A finish sets the player's scores (objectives made when first needed) and runs the
 * function tag {@code #mcsurf:finish} as the player, where they are.
 */
public final class RunHooks {
    /** Milliseconds of the player's last finish. */
    public static final String TIME = "mcsurf.time";
    /** Milliseconds of their best on that board (course, style and physics). */
    public static final String BEST = "mcsurf.best";
    /** Their rank on that board, 1 = the record; NOT_RANKED for a finish that ranks nowhere. */
    public static final String RANK = "mcsurf.rank";
    /** mcsurf.rank of a finish with no board, or whose board couldn't be saved (the last finish's rank would lie). */
    public static final int NOT_RANKED = 0;
    /** How many runs they've finished (on this server, any map). */
    public static final String FINISHES = "mcsurf.finishes";
    public static final Identifier FINISH_TAG = Identifier.fromNamespaceAndPath(SurfMod.ID, "finish");
    private static final double MS = 1000;

    private RunHooks() {}

    /** Stops the player's run: no time is set, the timer starts again from the start zone. */
    public static void stop(ServerPlayer p) {
        Platform.toPlayer(p, new SurfNet.RunControl(SurfNet.RunControl.STOP));
    }

    /**
     * Sends the player to a zone of the map they're in (where a reset to it puts you), or returns false if there's no
     * such zone. Anywhere but the start, the run stops: a teleport mustn't make a time.
     */
    public static boolean toZone(ServerPlayer p, Zone.Kind kind, int index) {
        return toZone(p, kind, index, Zone.MAIN);
    }

    /** As above, on a track (main, or bonus N). */
    public static boolean toZone(ServerPlayer p, Zone.Kind kind, int index, int track) {
        Zone z = ServerSurf.zones(p.level().dimension()).stream()
            .filter(q -> q.kind() == kind && q.track() == track && (kind != Zone.Kind.CHECKPOINT || q.index() == index)).findFirst().orElse(null);
        if (z == null) return false;
        if (kind != Zone.Kind.START) stop(p);
        p.teleportTo(p.level(), z.destX(), z.destY(), z.destZ(), java.util.Set.of(), z.yaw(), 0, true);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
        return true;
    }

    /**
     * A finish was accepted: the scores, then #mcsurf:finish as the player. r is null when it ranks nowhere (no course
     * board, or the board couldn't be saved): mcsurf.rank is then NOT_RANKED.
     */
    static void finished(ServerPlayer p, double seconds, Leaderboard.Result r) {
        MinecraftServer server = p.level().getServer();
        ServerScoreboard board = server.getScoreboard();
        board.getOrCreatePlayerScore(p, objective(board, TIME)).set((int) Math.round(seconds * MS));
        board.getOrCreatePlayerScore(p, objective(board, FINISHES)).add(1);
        if (r != null) {
            Leaderboard.Entry best = r.personalBest() || r.previous() == null ? null : r.previous();
            double bestSeconds = best == null ? seconds : best.seconds();
            board.getOrCreatePlayerScore(p, objective(board, BEST)).set((int) Math.round(bestSeconds * MS));
            board.getOrCreatePlayerScore(p, objective(board, RANK)).set(r.rank());
        } else {
            // No rank for this one (mcsurf.best stays the board's, untouched).
            board.getOrCreatePlayerScore(p, objective(board, RANK)).set(NOT_RANKED);
        }
        //? if >=26.4 {
        /*List<CommandFunction<CommandSourceStack>> fns = server.getFunctions().getTag(FINISH_TAG).orElse(List.of());
        *///?} else {
        List<CommandFunction<CommandSourceStack>> fns = server.getFunctions().getTag(FINISH_TAG);
        //?}
        if (fns.isEmpty()) return;
        CommandSourceStack src = server.getFunctions().getGameLoopSender().withEntity(p).withLevel(p.level())
            .withPosition(p.position()).withRotation(p.getRotationVector());
        for (CommandFunction<CommandSourceStack> fn : fns) server.getFunctions().execute(fn, src);
    }

    private static Objective objective(ServerScoreboard board, String name) {
        Objective o = board.getObjective(name);
        if (o != null) return o;
        return board.addObjective(name, ObjectiveCriteria.DUMMY, Component.literal(name), ObjectiveCriteria.DUMMY.getDefaultRenderType(),
            false, null);
    }
}
