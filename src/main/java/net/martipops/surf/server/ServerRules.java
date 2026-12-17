package net.martipops.surf.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Rules;
import net.martipops.surf.net.SurfNet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The server's rules (core/Rules) from {@code <server>/mcsurf/rules.properties}, written with every setting blank
 * (players choose) on first start. Read at start and by /surf rules reload; sent to each player on join and after a
 * reload, where fixed values override the player's own and show locked in the settings screen.
 */
public final class ServerRules {
    public static final String FILE = "rules.properties";
    private static final String TEMPLATE = """
        # mc-surf server rules. A blank value means players choose. /surf rules reload reads this again.
        #
        # Physics everyone surfs with (overrides each player's own settings; their times then compare fairly).
        # preset: css, momentum, ksf or fun sets all of them; a value below it changes one.
        preset=
        # Steps a second (66.67 CS:S, 100 Momentum, 128).
        tickRate=
        # sv_airaccelerate in surf and in bhop mode (150 and 1000 on most servers).
        surfAirAccelerate=
        bhopAirAccelerate=
        # sv_gravity (800) and sv_maxvelocity, the per-axis speed cap (3500).
        gravity=
        maxVelocity=
        # Hold jump to bunnyhop: true or false.
        autoBhop=
        #
        # Run styles allowed, comma-separated (normal, sw, hsw, w, ad, bw). Blank: all.
        styles=
        # Who may load maps (/surf load, /surf place, the map menu): ops, everyone, or listed (ops and the map
        # loaders in roles.txt: /surf role add maploader <player>). Blank: ops.
        loadMaps=
        # Who may build (place, tune and remove ramp points and zones): ops, everyone, or listed (ops and the
        # builders in roles.txt: /surf role add builder <player>). Blank: everyone. A value that isn't one of these
        # (for loadMaps too) means ops only, until it's fixed.
        build=
        # Whether surf and bhop movement work in survival and adventure mode: true or false. Blank: true.
        survival=
        # Check each finish against what the server saw (start left, checkpoints, end reached, the time against the
        # real time taken) and refuse implausible ones: true or false. Blank: true.
        checkRuns=
        # Let admins run the bot load test (/surf loadtest): true or false. Blank: false. For a test server only:
        # the bots are real players on the server while it runs. Turned off and reloaded, a running test stops.
        loadTest=
        # Who may save what they built as a map draft (/surf map save), besides being allowed to build: ops,
        # everyone, or listed (ops and the map savers in roles.txt: /surf role add mapsaver <player>). Blank: ops.
        # Drafts go to mcsurf/drafts/<player>/, never straight into the maps folder.
        saveDrafts=
        # A saved map's runs are isolated: they pass through world blocks, other brushes and other zones inside its
        # play volume. pass: such a map still ranks (it says how many are inside), or refuse: it ranks only with
        # nothing else inside. Blank: pass.
        isolatedSolids=
        """;
    public static final String ROLES_FILE = "roles.txt";

    private static Rules rules = Rules.FREE;
    /** Whether the rules file has been read since the server started (a later read error keeps those rules). */
    private static boolean readOnce;
    private static net.martipops.surf.core.Roles roles = new net.martipops.surf.core.Roles();
    private static Path rolesFile;

    private ServerRules() {}

    public static Rules get() {
        return rules;
    }

    private static Path file(MinecraftServer server) {
        return server.getServerDirectory().resolve(SurfMod.ID).resolve(FILE);
    }

    /** A server starts: nothing read yet (a single player world opened after another starts over), then load. */
    public static List<String> start(MinecraftServer server) {
        readOnce = false;
        return load(server);
    }

    /** Reads the file (writing the blank one first if there is none). The problems found, one line each. */
    public static List<String> load(MinecraftServer server) {
        Path f = file(server);
        List<String> problems = new ArrayList<>();
        try {
            if (!Files.isRegularFile(f)) {
                Files.createDirectories(f.getParent());
                Files.writeString(f, TEMPLATE, StandardCharsets.UTF_8);
            }
            Rules parsed = Rules.parse(Files.readString(f, StandardCharsets.UTF_8), problems);
            // A file with problems never moves the gates (who builds, who loads maps, the load test): fails closed.
            rules = Rules.afterProblems(parsed, problems, rules, readOnce);
            if (!problems.isEmpty()) {
                problems.add(readOnce ? "until the file is fixed, who builds and loads maps and the load test stay as they were"
                    : "until the file is fixed, only ops build and load maps, and the load test is off");
            }
            readOnce = true;
        } catch (IOException e) {
            // Fails closed: the rules read last stay (a reload), or ops only (nothing read yet), never free for all.
            problems.add("can't read " + f + ": " + e.getMessage() + (readOnce ? ": the rules read before stay" : ": only ops build and load maps"));
            rules = Rules.afterReadError(rules, readOnce);
        }
        // A reload that turns the load test off ends a running one.
        if (!rules.loadTest()) Bots.stop(server, "loadTest is off in " + FILE);
        for (String p : problems) SurfMod.LOG.warn("{}: {}", f, p);
        SurfMod.LOG.info("Server rules: {}", rules.describe());
        problems.addAll(loadRoles(server));
        return problems;
    }

    /** Reads roles.txt (none: empty lists). The problems found, one line each. */
    private static List<String> loadRoles(MinecraftServer server) {
        rolesFile = server.getServerDirectory().resolve(SurfMod.ID).resolve(ROLES_FILE);
        List<String> problems = new ArrayList<>();
        try {
            roles = Files.isRegularFile(rolesFile)
                ? net.martipops.surf.core.Roles.parse(Files.readString(rolesFile, StandardCharsets.UTF_8), problems)
                : new net.martipops.surf.core.Roles();
        } catch (IOException e) {
            problems.add("can't read " + rolesFile + ": " + e.getMessage());
        }
        for (String p : problems) SurfMod.LOG.warn("{}: {}", rolesFile, p);
        return problems;
    }

    public static net.martipops.surf.core.Roles roles() {
        return roles;
    }

    /** Writes roles.txt after a change (/surf role); false (logged) if it couldn't. */
    public static boolean saveRoles() {
        try {
            ServerSurf.write(rolesFile, roles.encode().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            SurfMod.LOG.error("Could not save {}: {}", rolesFile, e.toString());
            return false;
        }
    }

    /** Whether the player is an admin: a game master (op level 2). */
    public static boolean isAdmin(ServerPlayer p) {
        return p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    /** Whether the player may build (rules build=; listed: roles.txt's builders). */
    public static boolean mayBuild(ServerPlayer p) {
        return rules.build().allows(isAdmin(p), roles.has(net.martipops.surf.core.Roles.Role.BUILDER, p.getUUID()));
    }

    /** Whether the player may save map drafts: they may build, and the rules saveDrafts= let them (listed: map savers). */
    public static boolean maySaveDrafts(ServerPlayer p) {
        return mayBuild(p)
            && rules.saveDrafts().allows(isAdmin(p), roles.has(net.martipops.surf.core.Roles.Role.MAP_SAVER, p.getUUID()));
    }

    /** Whether the player may publish drafts into the maps folder: admins and publishers (no rule: a publish is live). */
    public static boolean mayPublish(ServerPlayer p) {
        return isAdmin(p) || roles.has(net.martipops.surf.core.Roles.Role.PUBLISHER, p.getUUID());
    }

    /** What a player who may not build is told. */
    public static final String NO_BUILD = "Building is for builders on this server (ask an admin: /surf role add builder <you>)";

    /** mayBuild, telling the player (on the action bar) if not. */
    public static boolean checkBuild(ServerPlayer p) {
        if (mayBuild(p)) return true;
        p.sendOverlayMessage(net.minecraft.network.chat.Component.literal(NO_BUILD));
        return false;
    }

    /** Tells a player's client the rules. */
    public static void send(ServerPlayer p) {
        Platform.toPlayer(p, new SurfNet.Rules(rules.encode()));
    }

    /** After a reload: everyone's client hears the rules, and anyone in a style no longer allowed goes back to Normal. */
    public static void sendAll(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            send(p);
            server.getCommands().sendCommands(p); // who may /surf load may have changed
            if (!rules.allows(ServerSurf.style(p))) ServerSurf.refuseStyle(p);
            Times.send(p); // the standard physics, so which board is theirs, may have changed
        }
    }

    /** Whether this command source may load maps: an op, or anyone if the rules say so. */
    public static boolean mayLoadMaps(CommandSourceStack src) {
        if (src.getEntity() instanceof ServerPlayer p) return mayLoadMaps(p);
        return rules.everyoneLoadsMaps() || Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(src);
    }

    /** The same for a player (the map menu); listed: roles.txt's map loaders too. */
    public static boolean mayLoadMaps(ServerPlayer p) {
        return rules.loadMaps().allows(isAdmin(p), roles.has(net.martipops.surf.core.Roles.Role.MAP_LOADER, p.getUUID()));
    }

    /** Whether the player may use surf or bhop movement in their game mode. */
    public static boolean maySurf(ServerPlayer p) {
        if (rules.survival()) return true;
        return p.isCreative() || p.isSpectator();
    }
}
