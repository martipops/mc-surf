package net.martipops.surf.server;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.martipops.surf.Suggest;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.Roles;
import net.martipops.surf.core.Style;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Admin commands (game masters, op level 2): /surf role (who builds and loads maps: roles.txt) and /surf admin
 * (courses, times, the loaded map, the server's state). docs/server.md.
 */
public final class AdminCommands {
    /** A board clear must be asked twice within this long, seconds. */
    static final double CONFIRM_SECONDS = 30;
    private static final double NANOS_PER_SECOND = 1e9, NANOS_PER_MS = 1e6;
    /** Who asked to clear which board, and when (System.nanoTime). */
    private static final Map<String, Long> clearAsked = new HashMap<>();

    private AdminCommands() {}

    /** Suggests what the server lists (boards, names) starting with what's typed. */
    private static com.mojang.brigadier.suggestion.SuggestionProvider<CommandSourceStack> listed(java.util.function.Function<MinecraftServer, List<String>> f) {
        return Suggest.server((server, b) -> {
            String typed = b.getRemaining().toLowerCase(Locale.ROOT);
            for (String s : f.apply(server)) if (s.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(StringArgumentType.escapeIfRequired(s));
            return b.buildFuture();
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> gm(String name) {
        return Commands.literal(name).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
    }

    /** /surf role ... */
    static LiteralArgumentBuilder<CommandSourceStack> roleTree() {
        LiteralArgumentBuilder<CommandSourceStack> role = gm("role");
        role.then(Commands.literal("list").executes(AdminCommands::listRoles));
        for (Roles.Role r : Roles.Role.values()) {
            role.then(Commands.literal("add").then(Commands.literal(r.id).then(Commands.argument("player", EntityArgument.player())
                .executes(c -> addRole(c, r, EntityArgument.getPlayer(c, "player"))))));
            role.then(Commands.literal("remove").then(Commands.literal(r.id).then(Commands.argument("name", StringArgumentType.word())
                .suggests(listed(server -> ServerRules.roles().names(r)))
                .executes(c -> removeRole(c, r, StringArgumentType.getString(c, "name"))))));
        }
        return role;
    }

    private static int listRoles(CommandContext<CommandSourceStack> c) {
        StringBuilder b = new StringBuilder();
        for (Roles.Role r : Roles.Role.values()) {
            List<String> names = ServerRules.roles().names(r);
            b.append(b.isEmpty() ? "" : "\n").append(r.id).append("s: ").append(names.isEmpty() ? "none" : String.join(", ", names));
        }
        b.append("\nbuild=").append(ServerRules.get().build().id).append(", loadMaps=").append(ServerRules.get().loadMaps().id)
            .append(" (").append(SurfMod.ID).append('/').append(ServerRules.FILE).append("; listed: ops and the lists)");
        c.getSource().sendSuccess(() -> Component.literal(b.toString()), false);
        return 1;
    }

    private static int addRole(CommandContext<CommandSourceStack> c, Roles.Role r, ServerPlayer p) {
        String name = p.getName().getString();
        if (!ServerRules.roles().add(r, p.getUUID(), name)) return fail(c, name + " is a " + r.id + " already.");
        if (!ServerRules.saveRoles()) {
            // Fails closed: a role that isn't saved isn't given (memory and roles.txt agree).
            ServerRules.roles().remove(r, p.getUUID());
            return fail(c, "Couldn't save " + ServerRules.ROLES_FILE + " (see the log): " + name + " isn't a " + r.id + ".");
        }
        changed(c.getSource().getServer(), p);
        c.getSource().sendSuccess(() -> Component.literal(name + " is now a " + r.id + "."), true);
        return 1;
    }

    private static int removeRole(CommandContext<CommandSourceStack> c, Roles.Role r, String name) {
        UUID id = ServerRules.roles().byName(r, name);
        if (id == null) return fail(c, "No " + r.id + " called " + name + ".");
        ServerRules.roles().remove(r, id);
        ServerPlayer p = c.getSource().getServer().getPlayerList().getPlayer(id);
        if (p != null) changed(c.getSource().getServer(), p);
        // Fails closed the other way: taken away now even if roles.txt can't be written (it'd be back after a restart).
        if (!ServerRules.saveRoles()) {
            return fail(c, "Couldn't save " + ServerRules.ROLES_FILE + " (see the log): " + name + " is no longer a " + r.id
                + " until the server restarts. Fix the file, or they're one again after that.");
        }
        c.getSource().sendSuccess(() -> Component.literal(name + " is no longer a " + r.id + "."), true);
        return 1;
    }

    /** A player's roles changed: their commands (who may /surf load) follow at once. */
    private static void changed(MinecraftServer server, ServerPlayer p) {
        server.getCommands().sendCommands(p);
    }

    /** /surf loadtest start <bots> [seconds] | stop (and loadTest=true in rules.properties). */
    static LiteralArgumentBuilder<CommandSourceStack> loadTestTree() {
        return gm("loadtest")
            .then(Commands.literal("start").then(Commands.argument("bots", IntegerArgumentType.integer(1, Bots.MAX_BOTS))
                .executes(c -> startLoadTest(c, Bots.DEFAULT_SECONDS))
                .then(Commands.argument("seconds", IntegerArgumentType.integer(1, Bots.MAX_SECONDS))
                    .executes(c -> startLoadTest(c, IntegerArgumentType.getInteger(c, "seconds"))))))
            .then(Commands.literal("stop").executes(c -> {
                if (!Bots.running()) return fail(c, "No load test is running.");
                Bots.stop(c.getSource().getServer(), "stopped by " + c.getSource().getTextName());
                return 1;
            }));
    }

    private static int startLoadTest(CommandContext<CommandSourceStack> c, int seconds) {
        CommandSourceStack src = c.getSource();
        String why = Bots.start(src.getLevel(), IntegerArgumentType.getInteger(c, "bots"), seconds,
            line -> src.sendSuccess(() -> Component.literal(line), false));
        return why == null ? 1 : fail(c, why + ".");
    }

    /** /surf admin ... */
    static LiteralArgumentBuilder<CommandSourceStack> adminTree() {
        return gm("admin")
            .then(Commands.literal("info").executes(AdminCommands::info))
            .then(Commands.literal("courses").executes(AdminCommands::courses))
            .then(Commands.literal("times")
                .then(Commands.literal("remove").then(Commands.argument("board", StringArgumentType.string())
                    .suggests(listed(Times::boards))
                    .then(Commands.argument("player", StringArgumentType.word())
                        .executes(c -> removeTime(c, null))
                        .then(Commands.argument("style", StringArgumentType.word())
                            .suggests(Suggest.of(java.util.Arrays.stream(Style.values()).map(s -> s.id).toList()))
                            .executes(c -> {
                                Style s = Style.byId(StringArgumentType.getString(c, "style"));
                                return s == null ? fail(c, "No style " + StringArgumentType.getString(c, "style") + ".") : removeTime(c, s);
                            })))))
                .then(Commands.literal("clear").then(Commands.argument("board", StringArgumentType.string())
                    .suggests(listed(Times::boards))
                    .executes(AdminCommands::clearBoard))))
            .then(Commands.literal("map").then(Commands.literal("unload").executes(AdminCommands::unloadMap)));
    }

    /** One line a dimension: surfers, map, brushes, zones, ramp budget, held ramps; then the tick time. */
    private static int info(CommandContext<CommandSourceStack> c) {
        MinecraftServer server = c.getSource().getServer();
        List<String> lines = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            var dim = level.dimension();
            int surfers = 0;
            for (ServerPlayer p : level.players()) if (ServerSurf.surfing(p)) surfers++;
            int brushes = ServerSurf.brushes(dim).all().size(), zones = ServerSurf.zones(dim).size();
            if (brushes == 0 && zones == 0 && level.players().isEmpty()) continue;
            String map = ServerSurf.loadedMap(dim);
            String held = Generators.heldNote(dim);
            lines.add(String.format(Locale.ROOT, "%s: %d players (%d surfing), %s, %d brushes (ramps %d of %d), %d zones%s", dim.identifier(),
                level.players().size(), surfers, map.isEmpty() ? "no map loaded" : "map " + map, brushes, Generators.madeCount(dim),
                net.martipops.surf.core.gen.Generator.MAX_BRUSHES_PER_WORLD, zones, held == null ? "" : "; " + held));
        }
        long[] ticks = server.getTickTimesNanos();
        long worst = 0;
        for (long t : ticks) worst = Math.max(worst, t);
        lines.add(String.format(Locale.ROOT, "tick %.1f ms mean, %.1f ms worst of the last %d; %d players online; rules: %s",
            server.getAverageTickTimeNanos() / NANOS_PER_MS, worst / NANOS_PER_MS, ticks.length, server.getPlayerList().getPlayerCount(),
            ServerRules.get().describe()));
        c.getSource().sendSuccess(() -> Component.literal(String.join("\n", lines)), false);
        return 1;
    }

    /** Every board: its times per style. */
    private static int courses(CommandContext<CommandSourceStack> c) {
        MinecraftServer server = c.getSource().getServer();
        List<String> lines = new ArrayList<>();
        for (String board : Times.boards(server)) {
            Leaderboard b = Times.board(server, board);
            List<String> per = new ArrayList<>();
            for (Style s : Style.values()) if (b.size(s) > 0) per.add(s.id + " " + b.size(s));
            lines.add(board + ": " + (per.isEmpty() ? "no times" : String.join(", ", per)));
        }
        String out = lines.isEmpty() ? "No boards yet." : String.join("\n", lines);
        c.getSource().sendSuccess(() -> Component.literal(out), false);
        return lines.size();
    }

    private static int removeTime(CommandContext<CommandSourceStack> c, Style style) {
        MinecraftServer server = c.getSource().getServer();
        String board = StringArgumentType.getString(c, "board"), name = StringArgumentType.getString(c, "player");
        if (!Times.boards(server).contains(board)) return fail(c, "No board " + board + " (/surf admin courses lists them).");
        UUID id = Times.board(server, board).playerNamed(name);
        if (id == null) return fail(c, "No time by " + name + " on " + board + ".");
        var r = Times.removeTime(server, board, id, style);
        int n = r.removed();
        if (n == 0) return fail(c, name + " has no " + (style == null ? "" : style.id + " ") + "time on " + board + ".");
        if (!r.saved()) return fail(c, "Couldn't save " + board + ": nothing was taken off (see the server log).");
        SurfMod.LOG.info("{} took {} time(s) of {} off {}", c.getSource().getTextName(), n, name, board);
        for (ServerLevel level : server.getAllLevels()) Times.sendLevel(level);
        String taken = n + " time" + (n == 1 ? "" : "s") + " of " + name + " taken off " + board;
        if (!r.done()) {
            // Off the board, but a kept run stayed: say so (its ghost would still race), never a plain success.
            c.getSource().sendFailure(Component.literal(taken + ", but: " + String.join("; ", r.problems())));
            return n;
        }
        c.getSource().sendSuccess(() -> Component.literal(taken + ". Their kept runs are set aside (" + net.martipops.surf.core.TimeRemoval.REMOVED
            + "<time>)."), true);
        return n;
    }

    private static int clearBoard(CommandContext<CommandSourceStack> c) {
        MinecraftServer server = c.getSource().getServer();
        String board = StringArgumentType.getString(c, "board");
        if (!Times.boards(server).contains(board)) return fail(c, "No board " + board + " (/surf admin courses lists them).");
        // The asker: a player by UUID (two sources with one name never share it), else the console or a command
        // block by name; on this server only (a server that started since doesn't count an old ask).
        var entity = c.getSource().getEntity();
        String who = System.identityHashCode(server) + "|" + (entity != null ? entity.getUUID().toString() : "source:" + c.getSource().getTextName())
            + "|" + board;
        long now = System.nanoTime();
        clearAsked.values().removeIf(t -> (now - t) / NANOS_PER_SECOND > CONFIRM_SECONDS);
        Long asked = clearAsked.remove(who);
        if (asked == null || (now - asked) / NANOS_PER_SECOND > CONFIRM_SECONDS) {
            clearAsked.put(who, now);
            int n = Times.board(server, board).size();
            c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "That clears %d time%s on %s (the file is kept as"
                + " .cleared). Run it again within %.0f s to clear it.", n, n == 1 ? "" : "s", board, CONFIRM_SECONDS)), false);
            return 0;
        }
        if (!Times.clearBoard(server, board)) return fail(c, "Couldn't clear " + board + " (see the log).");
        SurfMod.LOG.info("{} cleared the board {}", c.getSource().getTextName(), board);
        for (ServerLevel level : server.getAllLevels()) Times.sendLevel(level);
        c.getSource().sendSuccess(() -> Component.literal(board + " cleared."), true);
        return 1;
    }

    private static int unloadMap(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerLevel level = c.getSource().getLevel();
        String map = ServerSurf.loadedMap(level.dimension());
        if (map.isEmpty()) return fail(c, "No map is loaded in " + level.dimension().identifier() + ".");
        ServerSurf.removeLoadedMaps(level);
        SurfMod.LOG.info("{} unloaded {} from {}", c.getSource().getTextName(), map, level.dimension().identifier());
        c.getSource().sendSuccess(() -> Component.literal(map + " unloaded (its times and runs are kept)."), true);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> c, String why) {
        c.getSource().sendFailure(Component.literal(why));
        return 0;
    }
}
