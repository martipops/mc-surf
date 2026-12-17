package net.martipops.surf.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.SurfMode;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.Suggest;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.Shapes;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.SurfMap;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.bsp.BspReader;
import net.martipops.surf.core.bsp.MomentumZones;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** /surf: modes, building ramps, importing maps. */
public final class SurfCommands {
    /** How far the player can point at a block or brush, in blocks. */
    private static final double REACH = 96;
    private static final int[] PALETTE = {0xC9D3DD, 0x8FB8E8, 0xE8B48F, 0x9FD8A8, 0xD8A0D0, 0xE8DC8F};
    static final double DEFAULT_UNITS_PER_BLOCK = 40;

    private SurfCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("surf");

        // Anyone: their own mode and going back to the start.
        root.then(Commands.literal("mode")
            .then(Commands.argument("mode", StringArgumentType.word())
                .suggests(Suggest.of(java.util.Arrays.stream(SurfMode.values()).map(m -> m.name().toLowerCase(Locale.ROOT)).toList()))
                .executes(c -> setMode(c, List.of(c.getSource().getPlayerOrException())))
                .then(Commands.argument("targets", EntityArgument.players())
                    .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                    .executes(c -> setMode(c, new ArrayList<>(EntityArgument.getPlayers(c, "targets")))))));
        root.then(Commands.literal("reset").executes(c -> {
            reset(c.getSource().getPlayerOrException());
            return 1;
        }));
        // Tracks: a bonus's start (its timer starts as you leave it), or a stage of the main course (practice: the
        // run stops).
        root.then(Commands.literal("bonus").executes(c -> bonus(c, 1))
            .then(Commands.argument("n", IntegerArgumentType.integer(1, Zone.MAX_TRACK)).executes(c -> bonus(c, IntegerArgumentType.getInteger(c, "n")))));
        root.then(Commands.literal("stage").then(Commands.argument("n", IntegerArgumentType.integer(1, MAX_STAGE))
            .executes(c -> stage(c, IntegerArgumentType.getInteger(c, "n")))));

        // Builders.
        LiteralArgumentBuilder<CommandSourceStack> build = Commands.literal("pos1").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .executes(c -> setPos(c, true));
        root.then(build);
        root.then(Commands.literal("pos2").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> setPos(c, false)));
        root.then(gm("wedge").then(Commands.argument("facing", StringArgumentType.word())
            .suggests(Suggest.of(java.util.Arrays.stream(Shapes.Facing.values()).map(f -> f.name().toLowerCase(Locale.ROOT)).toList()))
            .executes(SurfCommands::wedge)));
        root.then(gm("ramp")
            .then(Commands.literal("x").executes(c -> ramp(c, true)))
            .then(Commands.literal("z").executes(c -> ramp(c, false))));
        root.then(gm("box").executes(SurfCommands::box));
        root.then(gm("zone")
            .then(Commands.literal("start").executes(c -> zone(c, Zone.Kind.START, 0)))
            .then(Commands.literal("end").executes(c -> zone(c, Zone.Kind.END, 0)))
            .then(Commands.literal("checkpoint").then(Commands.argument("n", IntegerArgumentType.integer(1, 999))
                .executes(c -> zone(c, Zone.Kind.CHECKPOINT, IntegerArgumentType.getInteger(c, "n")))))
            .then(Commands.literal("clear").executes(c -> {
                int n = ServerSurf.clearTimerZones(c.getSource().getPlayerOrException().level());
                c.getSource().sendSuccess(() -> Component.literal("Removed " + n + " timer zone(s)."), true);
                return n;
            }))
            // For datapacks: send players to a zone of the map they're in (docs/datapacks.md).
            .then(Commands.literal("tp").then(Commands.argument("targets", EntityArgument.players())
                .then(Commands.literal("start").executes(c -> zoneTp(c, Zone.Kind.START, 0)))
                .then(Commands.literal("end").executes(c -> zoneTp(c, Zone.Kind.END, 0)))
                .then(Commands.literal("checkpoint").then(Commands.argument("n", IntegerArgumentType.integer(1, 999))
                    .executes(c -> zoneTp(c, Zone.Kind.CHECKPOINT, IntegerArgumentType.getInteger(c, "n"))))))));
        // For datapacks: runs. start sends players to the start zone (their timer starts as they leave it); stop
        // ends a run without a time.
        root.then(gm("run")
            .then(Commands.literal("start").then(Commands.argument("targets", EntityArgument.players())
                .executes(c -> zoneTp(c, Zone.Kind.START, 0))))
            .then(Commands.literal("stop").then(Commands.argument("targets", EntityArgument.players()).executes(c -> {
                var players = EntityArgument.getPlayers(c, "targets");
                for (ServerPlayer p : players) RunHooks.stop(p);
                c.getSource().sendSuccess(() -> Component.literal("Stopped the run of " + players.size() + " player(s)."), true);
                return players.size();
            }))));
        root.then(Commands.literal("times")
            .executes(c -> times(c.getSource(), ServerSurf.style(c.getSource().getPlayerOrException())))
            .then(Commands.argument("style", StringArgumentType.word())
                .suggests(Suggest.of(java.util.Arrays.stream(Style.values()).map(s -> s.id).toList()))
                .executes(c -> {
                    Style st = Style.byId(StringArgumentType.getString(c, "style"));
                    if (st == null) {
                        c.getSource().sendFailure(Component.literal("Styles: normal, sw, hsw, w, ad, bw"));
                        return 0;
                    }
                    return times(c.getSource(), st);
                })));
        root.then(gm("spline")
            .then(Commands.literal("start").executes(SurfCommands::splineStart))
            .then(Commands.literal("point").executes(SurfCommands::splinePoint))
            .then(Commands.literal("cancel").executes(SurfCommands::splineCancel))
            .then(Commands.literal("undo").executes(SurfCommands::splineUndo))
            .then(Commands.literal("size")
                .then(Commands.argument("width", DoubleArgumentType.doubleArg(1, 64))
                    .then(Commands.argument("height", DoubleArgumentType.doubleArg(0.5, 64))
                        .executes(c -> splineSize(c, DoubleArgumentType.getDouble(c, "width"), DoubleArgumentType.getDouble(c, "height"))))))
            .then(Commands.literal("build")
                .executes(c -> {
                    ServerSurf.Selection s = ServerSurf.selection(c.getSource().getPlayerOrException());
                    return splineBuild(c, s.splineWidth, s.splineHeight);
                })
                .then(Commands.argument("width", DoubleArgumentType.doubleArg(1, 64))
                    .then(Commands.argument("height", DoubleArgumentType.doubleArg(0.5, 64))
                        .executes(c -> splineBuild(c, DoubleArgumentType.getDouble(c, "width"), DoubleArgumentType.getDouble(c, "height")))))));
        root.then(gm("undo").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            int n = ServerSurf.undo(p.level(), p);
            c.getSource().sendSuccess(() -> Component.literal(n == 0 ? "Nothing to undo." : "Removed " + n + " brush(es)."), false);
            return n;
        }));
        root.then(gm("remove").executes(SurfCommands::removeLooked));
        root.then(gm("delgroup").then(Commands.argument("group", IntegerArgumentType.integer(1)).executes(c -> {
            ServerLevel level = c.getSource().getLevel();
            int n = ServerSurf.removeGroup(level, IntegerArgumentType.getInteger(c, "group"));
            c.getSource().sendSuccess(() -> Component.literal("Removed " + n + " brush(es)."), true);
            return n;
        })));
        root.then(gm("clear").executes(c -> {
            int n = ServerSurf.clear(c.getSource().getLevel());
            c.getSource().sendSuccess(() -> Component.literal("Removed all " + n + " brush(es) in this dimension."), true);
            return n;
        }));
        root.then(gm("unload").executes(c -> {
            int n = ServerSurf.unloadAll(c.getSource().getLevel());
            c.getSource().sendSuccess(() -> Component.literal("Unloaded every imported map (" + n + " brushes); hand-built ramps stay."), true);
            return n;
        }));
        root.then(gm("wipe").executes(c -> {
            int n = ServerSurf.wipe(c.getSource().getLevel());
            c.getSource().sendSuccess(() -> Component.literal("Wiped this dimension: " + n
                + " brushes, all zones, the loaded map and the surf spawn are gone, and everyone here is back to vanilla movement. Best times stay."), true);
            return n;
        }));
        root.then(gm("ghost")
            .then(Commands.literal("stop").executes(c -> {
                // A player's own race (each player races theirs); from the console, every race in the dimension.
                ServerPlayer p = c.getSource().getPlayer();
                if (p != null) Ghosts.stop(p.getUUID());
                else Ghosts.stop(c.getSource().getLevel());
                c.getSource().sendSuccess(() -> Component.literal(
                    "Ghosts removed. Saved runs come back at the start zone; /surf autoghost off stops that."), false);
                return 1;
            }))
            .then(Commands.literal("go").executes(c -> {
                boolean ok = Ghosts.go(c.getSource().getPlayerOrException());
                if (ok) c.getSource().sendSuccess(() -> Component.literal("Ghosts started (the start zone won't reset them now)."), false);
                else c.getSource().sendFailure(Component.literal("No ghosts here: /surf ghost <replays> first."));
                return ok ? 1 : 0;
            }))
            .then(Commands.argument("replays", StringArgumentType.greedyString())
                .suggests(Suggest.server(SurfCommands::suggestReplays))
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    List<String> names = List.of(StringArgumentType.getString(c, "replays").trim().split("\\s+"));
                    try {
                        Component msg = Ghosts.play(p, names);
                        c.getSource().sendSuccess(() -> msg, false);
                        return names.size();
                    } catch (IOException | RuntimeException e) {
                        c.getSource().sendFailure(Component.literal("Ghost failed: " + e.getMessage()));
                        SurfMod.LOG.warn("Ghost {} failed", names, e);
                        return 0;
                    }
                })));
        // Anyone: race your best run (and the map's fastest) automatically from the start zone, or not.
        root.then(Commands.literal("autoghost")
            .then(Commands.literal("on").executes(c -> autoGhost(c.getSource().getPlayerOrException(), true)))
            .then(Commands.literal("off").executes(c -> autoGhost(c.getSource().getPlayerOrException(), false))));
        root.then(Commands.literal("list").executes(SurfCommands::list));
        root.then(gm("setspawn").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            ServerSurf.setSpawn(p.level(), p.position(), p.getYRot());
            c.getSource().sendSuccess(() -> Component.literal("Surf spawn set here: the reset key and /surf reset bring players back."), false);
            return 1;
        }));
        root.then(gm("import").then(Commands.argument("file", StringArgumentType.string())
            .suggests(Suggest.server(SurfCommands::suggestMaps))
            .executes(c -> importMap(c, DEFAULT_UNITS_PER_BLOCK, DEFAULT_FILTER))
            .then(Commands.argument("unitsPerBlock", DoubleArgumentType.doubleArg(1, 1024))
                .executes(c -> importMap(c, DoubleArgumentType.getDouble(c, "unitsPerBlock"), DEFAULT_FILTER))
                .then(Commands.literal("ramps").executes(c -> importMap(c, DoubleArgumentType.getDouble(c, "unitsPerBlock"), BspImport.Filter.RAMPS)))
                .then(Commands.literal("all").executes(c -> importMap(c, DoubleArgumentType.getDouble(c, "unitsPerBlock"), BspImport.Filter.ALL))))));
        root.then(Commands.literal("rules")
            .executes(c -> {
                c.getSource().sendSuccess(() -> Component.literal("Server rules: " + ServerRules.get().describe()
                    + " (" + SurfMod.ID + "/" + ServerRules.FILE + ")"), false);
                return 1;
            })
            .then(Commands.literal("reload").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> {
                List<String> problems = ServerRules.load(c.getSource().getServer());
                ServerRules.sendAll(c.getSource().getServer());
                c.getSource().sendSuccess(() -> Component.literal("Server rules: " + ServerRules.get().describe()
                    + (problems.isEmpty() ? "" : "\nLeft out: " + String.join("; ", problems))), true);
                return problems.isEmpty() ? 1 : 0;
            })));
        // Ops, or anyone if the server rules say so (loadMaps=everyone).
        root.then(mapsOnly(Commands.literal("load")).then(Commands.argument("file", StringArgumentType.string())
            .suggests(Suggest.server(SurfCommands::suggestMaps))
            .executes(maps(c -> importMap(c, StringArgumentType.getString(c, "file"), DEFAULT_UNITS_PER_BLOCK, DEFAULT_FILTER, true)))
            // Moves the map: its spawn goes above where you stand (raised clear of the ground), and stays there.
            .then(Commands.literal("here").executes(maps(c -> importMap(c, StringArgumentType.getString(c, "file"), DEFAULT_UNITS_PER_BLOCK,
                DEFAULT_FILTER, true, true))))
            .then(Commands.argument("unitsPerBlock", DoubleArgumentType.doubleArg(1, 1024))
                .executes(maps(c -> importMap(c, StringArgumentType.getString(c, "file"), DoubleArgumentType.getDouble(c, "unitsPerBlock"),
                    DEFAULT_FILTER, true))))));
        root.then(mapsOnly(Commands.literal("place"))
            .then(Commands.literal("nudge").then(Commands.argument("x", DoubleArgumentType.doubleArg())
                .then(Commands.argument("y", DoubleArgumentType.doubleArg()).then(Commands.argument("z", DoubleArgumentType.doubleArg())
                    .executes(maps(c -> Placing.nudge(c.getSource(), DoubleArgumentType.getDouble(c, "x"), DoubleArgumentType.getDouble(c, "y"),
                        DoubleArgumentType.getDouble(c, "z"))))))))
            .then(Commands.literal("here").executes(maps(c -> Placing.here(c.getSource()))))
            .then(Commands.literal("rotate").executes(maps(c -> Placing.rotate(c.getSource(), true)))
                .then(Commands.literal("right").executes(maps(c -> Placing.rotate(c.getSource(), true))))
                .then(Commands.literal("left").executes(maps(c -> Placing.rotate(c.getSource(), false)))))
            .then(Commands.literal("confirm").executes(maps(c -> Placing.confirm(c.getSource()))))
            .then(Commands.literal("cancel").executes(maps(c -> Placing.cancel(c.getSource()))))
            .then(Commands.argument("file", StringArgumentType.string()).suggests(Suggest.server(SurfCommands::suggestMaps))
                .executes(maps(c -> Placing.start(c.getSource(), StringArgumentType.getString(c, "file"))))));
        // Builders the rules let save (saveDrafts=; DraftSaves checks, for the dialog's packet too): what was built here
        // as a map draft, in the server's drafts folder, never the maps folder. No name: the save dialog.
        root.then(Commands.literal("map")
            .then(Commands.literal("save")
                .executes(c -> {
                    DraftSaves.openDialog(c.getSource().getPlayerOrException());
                    return 1;
                })
                .then(Commands.argument("name", StringArgumentType.word())
                    .executes(c -> DraftSaves.save(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"), "", "", false) ? 1 : 0)
                    .then(Commands.literal("here")
                        .executes(c -> DraftSaves.save(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"), "", "", true) ? 1 : 0))))
            .then(Commands.literal("drafts").executes(c -> DraftSaves.list(c.getSource().getPlayerOrException())))
            // Admins and publishers (MapPublishing checks): drafts into the maps folder and out again.
            .then(Commands.literal("publish").then(Commands.argument("name", StringArgumentType.word())
                .executes(c -> MapPublishing.publish(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))))
            .then(Commands.literal("trust").then(Commands.argument("name", StringArgumentType.word())
                .executes(c -> MapPublishing.trust(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name")))))
            .then(Commands.literal("remove").then(Commands.argument("name", StringArgumentType.word())
                .executes(c -> MapPublishing.remove(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "name"))))));
        root.then(GenCommands.tree());
        // Self-test faults (SelfTestHooks): registered only when the game runs as a self-test, never on a normal
        // server, even for operators. The player's next placement here is refused for room (full), or fails as it
        // goes in (adding), once the map before is out (removing), or at its signs (signs): each must leave the world
        // consistent (ServerSurf.place).
        if (SelfTestHooks.ENABLED) {
            var placement = Commands.literal("placement");
            for (ServerSurf.Fault f : ServerSurf.Fault.values()) {
                if (f == ServerSurf.Fault.NONE) continue;
                placement.then(Commands.literal(f.name().toLowerCase(Locale.ROOT))
                    .executes(c -> selfTestPlacement(c.getSource().getPlayerOrException(), f)));
            }
            root.then(gm("selftest").then(placement));
        }
        root.then(AdminCommands.roleTree());
        root.then(AdminCommands.adminTree());
        root.then(AdminCommands.loadTestTree());
        root.then(gm("selftest")
            // The drafts leg saves twice in a row: the second within the minute would be refused.
            .then(Commands.literal("drafts").executes(c -> {
                DraftSaves.forgetBudget(c.getSource().getPlayerOrException());
                return 1;
            })
                // The leg's own published draft, taken out: its kept-aside copies go (only the self-test draft's).
                .then(Commands.literal("clean").executes(c -> selfTestClean(c.getSource()))))
            // The claims leg (client/ClaimsTest): a stand-in claim mod refusing every block players place.
            .then(Commands.literal("refuseplace")
                .then(Commands.literal("on").executes(c -> refusePlaces(c.getSource(), true)))
                .then(Commands.literal("off").executes(c -> refusePlaces(c.getSource(), false))))
            .then(Commands.literal("ramp").executes(c -> selfTestRamp(c.getSource().getPlayerOrException(), TestRamp.WHOLE))
                .then(Commands.literal("seams").executes(c -> selfTestRamp(c.getSource().getPlayerOrException(), TestRamp.SEAMS)))
                .then(Commands.literal("gaps").executes(c -> selfTestRamp(c.getSource().getPlayerOrException(), TestRamp.GAPS))))
            // The perf pass's big built course (scripts/play.sh perf).
            .then(Commands.literal("perfcourse").then(Commands.argument("points", IntegerArgumentType.integer(2, PERF_COURSE_MAX))
                .executes(c -> PerfCourse.build(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "points")))))
            .then(Commands.literal("push").executes(c -> selfTestPush(c.getSource().getPlayerOrException(), true))
                .then(Commands.literal("clear").executes(c -> selfTestPush(c.getSource().getPlayerOrException(), false))))
            .then(Commands.literal("bonus").executes(c -> selfTestBonus(c.getSource().getPlayerOrException(), true))
                .then(Commands.literal("clear").executes(c -> selfTestBonus(c.getSource().getPlayerOrException(), false))))
            // The scenario legs' courses (client/ScenarioTest): a main start and end at x y z, length blocks apart.
            .then(Commands.literal("course")
                .then(Commands.literal("clear").executes(c -> selfTestCourseClear(c.getSource().getPlayerOrException())))
                .then(Commands.literal("mapcheckpoint").then(Commands.argument("x", IntegerArgumentType.integer())
                    .then(Commands.argument("y", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                        .then(Commands.argument("index", IntegerArgumentType.integer(1))
                            .executes(c -> selfTestMapCheckpoint(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "x"),
                                IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z"),
                                IntegerArgumentType.getInteger(c, "index"))))))))
                // play.sh selftest-boards: the course's board broken (or fixed), and whether a run of the player's is kept.
                .then(Commands.literal("board").then(Commands.argument("how", StringArgumentType.word())
                    .executes(c -> selfTestBoard(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "how")))))
                .then(Commands.literal("kept").executes(c -> selfTestKept(c.getSource().getPlayerOrException())))
                // The scenario's fast R after a best: the dimension's races outdated, as a saved run makes them.
                .then(Commands.literal("outdated").executes(c -> {
                    Ghosts.runSaved(c.getSource().getLevel());
                    return 1;
                }))
                .then(Commands.literal("edit").executes(c -> selfTestCourseEdit(c.getSource().getPlayerOrException(), true))
                    .then(Commands.literal("clear").executes(c -> selfTestCourseEdit(c.getSource().getPlayerOrException(), false))))
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("y", IntegerArgumentType.integer())
                    .then(Commands.argument("z", IntegerArgumentType.integer())
                        .then(Commands.argument("length", IntegerArgumentType.integer(1, SELFTEST_COURSE_MAX))
                            .executes(c -> selfTestCourse(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "x"),
                                IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z"),
                                IntegerArgumentType.getInteger(c, "length"))))))))
            .then(Commands.literal("where").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                SurfMod.LOG.info("SELFTEST server sees {} at ({}, {}, {}), mode {}", p.getName().getString(),
                    String.format(Locale.ROOT, "%.2f", p.getX()), String.format(Locale.ROOT, "%.2f", p.getY()),
                    String.format(Locale.ROOT, "%.2f", p.getZ()), ServerSurf.mode(p));
                return 1;
            }))
            .then(Commands.literal("ground").executes(c -> {
                ServerPlayer p = c.getSource().getPlayerOrException();
                int y = p.level().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, p.getBlockX(), p.getBlockZ());
                p.teleportTo(p.level(), p.getX(), y, p.getZ(), java.util.Set.of(), 0, 0, true);
                return 1;
            })));
        root.then(Commands.literal("help").executes(c -> help(c.getSource())));
        root.executes(c -> help(c.getSource()));
        d.register(root);
    }

    private static int autoGhost(ServerPlayer p, boolean on) {
        Ghosts.setAuto(p, on);
        p.sendSystemMessage(Component.literal(on
            ? "Your best run (and the map's fastest) will race you from the start zone."
            : "No automatic ghosts for you until the server restarts (/surf autoghost on brings them back)."));
        return 1;
    }

    /** /surf help (and bare /surf): what each command does, only the ones the player may use. {usage, what, op only}. */
    private static final String[][] HELP = {
        {"/surf load <map> [here]", "load a map (Tab lists them); here: move it to where you stand", "load"},
        {"/surf place <map>", "show a map's outline where it would load; nudge <x> <y> <z>, here, confirm, cancel", "load"},
        {"/surf map save [name] [here]", "save what's built here as a map draft (no name: the save dialog); here: players start where you stand", "save"},
        {"/surf map drafts", "your map drafts", "save"},
        {"/surf map publish <name>", "put a draft in the maps folder, live (admins and publishers)", "publish"},
        {"/surf map remove <name>", "take a published map out (kept aside): its owner or an admin", "publish"},
        {"/surf map trust <name>", "trust a saved map put in the maps folder by hand, as it is now", "op"},
        {"/surf rules", "this server's rules (fixed physics, styles, who loads maps); ops: /surf rules reload", ""},
        {"/surf reset", "back to the map's start (the R key)", ""},
        {"/surf bonus [n]", "to a bonus's start; its time goes on the bonus's own board", ""},
        {"/surf stage <n>", "to a stage of the map to practise it (stage 1 is the start)", ""},
        {"/surf mode <vanilla|surf|bhop>", "your movement mode (the V key)", ""},
        {"/surf times [style]", "best times on this map (your style, or sw, hsw, w, ad, bw)", ""},
        {"/surf autoghost on|off", "race your best run and the map record from the start zone (on by default)", ""},
        {"/surf ghost <replays...> | stop | go", "race saved runs (.mcsr) as ghosts", "op"},
        {"/surf unload", "remove the loaded map", "op"},
        {"/surf import <map> [unitsPerBlock] [ramps|all]", "add a map without removing the last one", "op"},
        {"/surf setspawn", "make where you stand the start (R)", "op"},
        {"/surf zone start|end|checkpoint <n>|clear", "timer zones from the Ramp Tool's selection", "op"},
        {"/surf wedge|ramp|box, /surf spline ...", "build ramps (or use the Ramp Tool)", "op"},
        {"/surf undo | remove | clear", "undo the last build, remove the one you look at, remove all", "op"},
        {"/surf wipe", "remove everything mc-surf added to this dimension", "op"},
        {"/surfc", "your own settings (also Mods > mc-surf > Config)", ""},
    };

    /** The most points /surf selftest perfcourse builds. */
    private static final int PERF_COURSE_MAX = 5000;

    /** /surf help's builder part: the items, not commands (keys are the defaults; Options > Controls changes them). */
    private static final String[] BUILD_HELP = {
        "Building courses (items at the end of the Functional Blocks creative tab, or crafted in survival; holding one"
            + " shows build view):",
        "Line, Arc and Spline Ramp Nodes: right-click places a point where the outline is, even in the air;"
            + " a second point forms a ramp; sneak + scroll moves the outline nearer or farther",
        "On a point: right-click selects, sneak + right-click links, left-click removes; U quick menu, N all settings",
        "On a segment's handle (its middle): hold right-click and move to bend it",
        "Z undo, Y redo (while holding a builder item)",
        "Start, Finish, Checkpoint and Reset Zones: the run's zones; right-click a zone's marker for its settings",
        "Surf Scaffold: blocks to stand on up in the air, gone in one hit",
    };

    /** /surf help's practice and run history part (client keys, defaults; docs/practice-plan.md). */
    private static final String[] PRACTICE_HELP = {
        "Practice and run history (keys in Options > Controls > Surf):",
        "B pauses you in place (position, speed and view frozen); B again carries on from exactly there",
        "O while paused: fly off and build; B puts you back where you paused, at the same speed",
        "K saves a checkpoint (/saveloc), [ and ] go to the previous and next (/tele [n]); the timer stays off until R",
        "H: every attempt is saved on your computer (mcsurf/history, newest 50 per course); Watch replays one with"
            + " its speed, vectors and flagged steps (rampbugs); Keep stars it",
    };

    /** The top times on the map here in a style. */
    private static int times(CommandSourceStack src, Style style) throws CommandSyntaxException {
        List<String> lines = ServerSurf.times(src.getPlayerOrException().level().dimension(), style, TIMES_SHOWN);
        String head = style == Style.NORMAL ? "Best times:" : "Best times (" + style.label + "):";
        src.sendSuccess(() -> Component.literal(lines.isEmpty() ? "No finished runs here yet" + (style == Style.NORMAL ? "." : " in " + style.label + ".")
            : head + "\n" + String.join("\n", lines)), false);
        return lines.size();
    }

    private static int help(CommandSourceStack src) {
        boolean op = Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(src);
        StringBuilder sb = new StringBuilder("mc-surf commands:");
        for (String[] h : HELP) {
            if (h[2].equals("op") && !op || h[2].equals("load") && !ServerRules.mayLoadMaps(src)) continue;
            if (h[2].equals("save") && !(src.getEntity() instanceof ServerPlayer sp && ServerRules.maySaveDrafts(sp))) continue;
            if (h[2].equals("publish") && !(src.getEntity() instanceof ServerPlayer sp && ServerRules.mayPublish(sp))) continue;
            sb.append("\n").append(h[0]).append(": ").append(h[1]);
        }
        sb.append("\n");
        for (String l : BUILD_HELP) sb.append("\n").append(l);
        sb.append("\n");
        for (String l : PRACTICE_HELP) sb.append("\n").append(l);
        String text = sb.toString();
        src.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    /** For the scripted self-test: a long surf ramp in the air, the player placed on its slope facing along it. */
    /** Blocks along the self-test ramp to its end zone. */
    private static final double SELFTEST_END_GATE = 40;

    /** The self-test's seam ramp: pieces this long (blocks), every other one this much higher (0.8 u at the standard scale). */
    public static final double SELFTEST_SEAM_PIECE = 2, SELFTEST_SEAM_LIP = 0.02;
    private static final double SELFTEST_RAMP_BEHIND = 10, SELFTEST_RAMP_AHEAD = 190;

    /**
     * The gap ramp (the rampbug leg's recording check): gaps this wide (blocks; 40 u, wider than the 32 u hull, so the
     * hull is wholly over one now and then) between pieces, each piece after a gap this much higher (0.5 u).
     */
    public static final double SELFTEST_GAP = 1, SELFTEST_GAP_LIP = 0.0125;

    /** The self-test's ramps: one brush with timer zones, or (the rampbug leg) cut into pieces with lips, or gaps. */
    private enum TestRamp { WHOLE, SEAMS, GAPS }

    /**
     * The self-test's ramp along +X, the player on it facing along. SEAMS: cut into SELFTEST_SEAM_PIECE pieces with
     * SELFTEST_SEAM_LIP lips; GAPS: SELFTEST_GAP gaps between pieces, every other piece SELFTEST_GAP_LIP higher (the
     * rampbug leg, no timer zones); WHOLE: one brush with a start and an end zone.
     */
    private static int selfTestRamp(ServerPlayer p, TestRamp kind) {
        ServerLevel level = p.level();
        // The geometry only: saved runs stay (the load test's bots replay the one kept on this ramp, built again).
        ServerSurf.clear(level, false);
        double x = Math.floor(p.getX()), z = Math.floor(p.getZ()), base = Math.floor(p.getY()) + 30;
        double height = 8, half = 6;
        java.util.List<Brush> pieces = new java.util.ArrayList<>();
        boolean seams = kind != TestRamp.WHOLE;
        if (seams) {
            double step = SELFTEST_SEAM_PIECE + (kind == TestRamp.GAPS ? SELFTEST_GAP : 0);
            double lip = kind == TestRamp.GAPS ? SELFTEST_GAP_LIP : SELFTEST_SEAM_LIP;
            int n = (int) ((SELFTEST_RAMP_BEHIND + SELFTEST_RAMP_AHEAD) / step);
            for (int i = 0; i < n; i++) {
                double x0 = x - SELFTEST_RAMP_BEHIND + i * step, lift = i % 2 == 1 ? lip : 0;
                pieces.add(Shapes.surfRamp(x0, base + lift, z - half, x0 + SELFTEST_SEAM_PIECE, base + lift + height, z + half, true, 0x8FB8E8));
            }
        } else {
            pieces.add(Shapes.surfRamp(x - SELFTEST_RAMP_BEHIND, base, z - half, x + SELFTEST_RAMP_AHEAD, base + height, z + half, true, 0x8FB8E8));
        }
        ServerSurf.add(level, p, pieces, 0);
        double dz = 2.5, hullHalf = 16.0 / DEFAULT_UNITS_PER_BLOCK;
        double y = base + height - height / half * (dz - hullHalf) + 0.05 + (seams ? SELFTEST_SEAM_LIP : 0);
        p.teleportTo(level, x, y, z + dz, java.util.Set.of(), -90, 10, true);
        if (seams) {
            SurfMod.LOG.info("SELFTEST {} ramp built at x {} base y {}: {} pieces", kind == TestRamp.GAPS ? "gap" : "seam", x, base, pieces.size());
            return 1;
        }
        // A start zone around the player and an end gate across the ramp further along: the push runs the timer.
        ServerSurf.setTimerZone(level, new Zone(0, x - 2, base, z - half, x + 2, base + height + 4, z + half,
            x, y, z + dz, -90, Zone.Kind.START, 0));
        ServerSurf.setTimerZone(level, new Zone(0, x + SELFTEST_END_GATE, base, z - half, x + SELFTEST_END_GATE + 2, base + height + 4, z + half,
            x, y, z + dz, -90, Zone.Kind.END, 0));
        SurfMod.LOG.info("SELFTEST ramp built at x {} base y {}, player placed at y {}", x, base, String.format(Locale.ROOT, "%.2f", y));
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> gm(String name) {
        return Commands.literal(name).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));
    }

    /**
     * A map command (load, place): on 26.1.2 it shows only to whoever may load maps (ServerRules). 26.4 takes only
     * fixed permission checks there, and loadMaps=everyone is a rule, so it shows to all and maps() refuses on use.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> mapsOnly(LiteralArgumentBuilder<CommandSourceStack> b) {
        //? if >=26.4 {
        /*return b;
        *///?} else {
        return b.requires(ServerRules::mayLoadMaps);
        //?}
    }

    /** A map command's action, refused (as a failure message) unless the source may load maps. */
    private static com.mojang.brigadier.Command<CommandSourceStack> maps(com.mojang.brigadier.Command<CommandSourceStack> run) {
        return c -> {
            if (!ServerRules.mayLoadMaps(c.getSource())) {
                c.getSource().sendFailure(Component.literal("Only game masters load and place maps here (the server's loadMaps rule)."));
                return 0;
            }
            return run.run(c);
        };
    }

    // --- modes ---

    private static int setMode(CommandContext<CommandSourceStack> c, List<ServerPlayer> targets) {
        SurfMode m = SurfMode.byName(StringArgumentType.getString(c, "mode"));
        if (m == null) {
            c.getSource().sendFailure(Component.literal("Modes: vanilla, surf, bhop."));
            return 0;
        }
        List<ServerPlayer> allowed = targets.stream().filter(p -> !m.active() || ServerRules.maySurf(p)).toList();
        for (ServerPlayer p : allowed) ServerSurf.setMode(p, m, true);
        int refused = targets.size() - allowed.size();
        c.getSource().sendSuccess(() -> Component.literal("Mode " + m.label() + " for " + allowed.size() + " player(s)."
            + (refused > 0 ? " " + refused + " in survival left as they are (the server rules allow surf only in creative)." : "")), false);
        return allowed.size();
    }

    /** To the dimension's surf spawn (or the world spawn), standing still. */
    /** /surf zone tp and /surf run start: the players go to the zone (in surf movement); the count sent. */
    private static int zoneTp(CommandContext<CommandSourceStack> c, Zone.Kind kind, int index) throws CommandSyntaxException {
        int n = 0;
        for (ServerPlayer p : EntityArgument.getPlayers(c, "targets")) {
            if (!ServerSurf.mode(p).active()) ServerSurf.setMode(p, SurfMode.SURF, true); // brushes collide only in it
            if (RunHooks.toZone(p, kind, index)) n++;
        }
        String what = kind == Zone.Kind.CHECKPOINT ? "checkpoint " + index : kind.name().toLowerCase(Locale.ROOT);
        int sent = n;
        if (sent == 0) c.getSource().sendFailure(Component.literal("No " + what + " zone where they are."));
        else c.getSource().sendSuccess(() -> Component.literal("Sent " + sent + " player(s) to the " + what + "."), true);
        return sent;
    }

    /** The self-test's bonus: a start around the player and an end this far ahead along +X (blocks), on bonus 1. */
    private static final double SELFTEST_BONUS_HALF = 1.5, SELFTEST_BONUS_RUN = 8, SELFTEST_BONUS_DEPTH = 2, SELFTEST_BONUS_HIGH = 3;
    private static final int SELFTEST_BONUS = 1;

    private static int selfTestBonus(ServerPlayer p, boolean make) {
        ServerLevel level = p.level();
        if (!make) return ServerSurf.removeZones(level, z -> z.track() == SELFTEST_BONUS);
        double x = p.getX(), y = p.getY(), z = p.getZ(), h = SELFTEST_BONUS_HALF;
        ServerSurf.setTimerZone(level, new Zone(0, x - h, y - 1, z - h, x + h, y + SELFTEST_BONUS_HIGH, z + h, x, y, z, -90, Zone.Kind.START, 0)
            .withTrack(SELFTEST_BONUS));
        double ex = x + SELFTEST_BONUS_RUN;
        ServerSurf.setTimerZone(level, new Zone(0, ex, y - 1, z - h, ex + SELFTEST_BONUS_DEPTH, y + SELFTEST_BONUS_HIGH, z + h, ex, y, z, -90,
            Zone.Kind.END, 0).withTrack(SELFTEST_BONUS));
        return 1;
    }

    /**
     * The scenario legs' course (client/ScenarioTest): its main start round x y z (the player's feet, on the floor the
     * test lays), its end length blocks along +X; the same numbers always make the same course (its revision). Any
     * main start and end the builder had go first; the player stands in the start, facing +X.
     */
    private static int selfTestCourse(ServerPlayer p, int x, int y, int z, int length) {
        ServerLevel level = p.level();
        ServerSurf.removeZones(level, q -> q.group() == 0 && q.track() == Zone.MAIN && (q.kind() == Zone.Kind.START || q.kind() == Zone.Kind.END));
        double cx = x + CENTRE, cz = z + CENTRE, h = SELFTEST_COURSE_HALF;
        ServerSurf.setTimerZone(level, new Zone(0, cx - SELFTEST_COURSE_START, y, cz - h, cx + SELFTEST_COURSE_START, y + SELFTEST_COURSE_HIGH, cz + h,
            cx, y, cz, -90, Zone.Kind.START, 0));
        ServerSurf.setTimerZone(level, new Zone(0, cx + length, y, cz - h, cx + length + SELFTEST_BONUS_DEPTH, y + SELFTEST_COURSE_HIGH, cz + h,
            cx, y, cz, -90, Zone.Kind.END, 0));
        p.teleportTo(level, cx, y, cz, java.util.Set.of(), -90, 0, true);
        return 1;
    }

    /** The main course's board here broken or fixed (Times.selfTestBreak); its file in the log and the player's chat. */
    private static int selfTestBoard(ServerPlayer p, String how) {
        Runs.Course c = Runs.course(p.level().dimension());
        if (c == null) return selfTestSay(p, "SELFTEST board " + how + ": no course here");
        try {
            Path f = Times.selfTestBreak(p.level().getServer(), c.key(), how);
            return selfTestSay(p, "SELFTEST board " + how + ": " + (f == null ? "not done" : f));
        } catch (IOException e) {
            return selfTestSay(p, "SELFTEST board " + how + ": " + e);
        }
    }

    /** Whether a run of the player's is kept on the main course here (their ghost): "kept none" or "kept <file>". */
    private static int selfTestKept(ServerPlayer p) {
        Runs.Course c = Runs.course(p.level().dimension());
        if (c == null) return selfTestSay(p, "SELFTEST kept: no course here");
        Path f = Runs.dir(p.level().getServer(), c.key(), net.martipops.surf.core.Style.NORMAL)
            .resolve(p.getUUID() + net.martipops.surf.core.replay.RunReplay.EXTENSION);
        return selfTestSay(p, "SELFTEST kept " + (java.nio.file.Files.isRegularFile(f) ? f : "none") + " on " + c.key());
    }

    private static int selfTestSay(ServerPlayer p, String line) {
        SurfMod.LOG.info(line);
        p.sendSystemMessage(Component.literal(line));
        return 1;
    }

    /** The scenario legs' course edit: a block-sized brush over the player (make), gone again (not). */
    private static int selfTestCourseEdit(ServerPlayer p, boolean make) {
        ServerLevel level = p.level();
        if (!make) return ServerSurf.remove(level, selfTestEdit);
        double x = Math.floor(p.getX()), y = Math.floor(p.getY()) + SELFTEST_EDIT_UP, z = Math.floor(p.getZ());
        selfTestEdit = ServerSurf.add(level, null, List.of(Brush.box(0, 0, 0x808080, x, y, z, x + 1, y + 1, z + 1)), 0).stream()
            .mapToLong(b -> b.id).toArray();
        return 1;
    }

    /**
     * A main checkpoint of the loaded map's own group, numbered index, in a box over the block at x y z: for the self-test
     * map, which has none, so renumbering a built checkpoint onto a map's number can be tried. Unloading takes it.
     */
    private static int selfTestMapCheckpoint(ServerPlayer p, int x, int y, int z, int index) {
        Integer group = ServerSurf.loadedGroup(p.level().dimension());
        if (group == null) return 0;
        double cx = x + CENTRE, cz = z + CENTRE;
        ServerSurf.addZones(p.level(), List.of(new Zone(group, cx - SELFTEST_COURSE_START, y + 1, cz - SELFTEST_COURSE_START,
            cx + SELFTEST_COURSE_START, y + 1 + SELFTEST_COURSE_HIGH, cz + SELFTEST_COURSE_START, cx, y + 1, cz, 0, Zone.Kind.CHECKPOINT, index)));
        return 1;
    }

    /** The scenario legs' zones and edit gone: every zone the builder (group 0) has here. */
    private static int selfTestCourseClear(ServerPlayer p) {
        ServerSurf.remove(p.level(), selfTestEdit);
        selfTestEdit = new long[0];
        return ServerSurf.removeZones(p.level(), q -> q.group() == 0);
    }

    private static long[] selfTestEdit = new long[0];
    /** The scenario course: its start this far each way along X, both zones this far each way along Z and this tall. */
    private static final double SELFTEST_COURSE_START = 2, SELFTEST_COURSE_HALF = 3, SELFTEST_COURSE_HIGH = 4, CENTRE = 0.5;
    /** The longest scenario course; how far above the player the edit's brush goes. */
    private static final int SELFTEST_COURSE_MAX = 64, SELFTEST_EDIT_UP = 12;

    /** The self-test's push: +X at this speed (units/s), over a box this long ahead and this far each side (blocks). */
    public static final double SELFTEST_PUSH_SPEED = 600, SELFTEST_PUSH_LENGTH = 4, SELFTEST_PUSH_HALF = 1.5;

    private static int selfTestPush(ServerPlayer p, boolean make) {
        ServerLevel level = p.level();
        ServerSurf.removeZones(level, z -> z.kind() == Zone.Kind.PUSH && z.group() == 0);
        if (!make) return 1;
        double x = p.getX(), y = p.getY(), z = p.getZ(), h = SELFTEST_PUSH_HALF;
        ServerSurf.addZones(level, List.of(Zone.push(0, x - h, y - 1, z - h, x + SELFTEST_PUSH_LENGTH, y + SELFTEST_BONUS_HIGH, z + h,
            new net.martipops.surf.core.V3(SELFTEST_PUSH_SPEED, 0, 0), List.of(), Zone.Filter.ANY)));
        return 1;
    }

    /** Stage numbers /surf stage takes: stage 1 is the start, stage k checkpoint k - 1. */
    private static final int MAX_STAGE = 1000;

    private static int bonus(CommandContext<CommandSourceStack> c, int n) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!ServerSurf.mode(p).active()) ServerSurf.setMode(p, SurfMode.SURF, true);
        if (!RunHooks.toZone(p, Zone.Kind.START, 0, n)) {
            List<Integer> have = net.martipops.surf.core.Tracks.tracks(ServerSurf.zones(p.level().dimension()));
            String list = have.stream().filter(t -> t != Zone.MAIN).map(String::valueOf).collect(java.util.stream.Collectors.joining(", "));
            c.getSource().sendFailure(Component.literal("No bonus " + n + " here" + (list.isEmpty() ? " (this map has no bonuses)." : " (bonuses: " + list + ").")));
            return 0;
        }
        c.getSource().sendSuccess(() -> Component.literal("Bonus " + n + ": the timer starts as you leave the start."), false);
        return 1;
    }

    private static int stage(CommandContext<CommandSourceStack> c, int n) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (!ServerSurf.mode(p).active()) ServerSurf.setMode(p, SurfMode.SURF, true);
        boolean ok = n == 1 ? RunHooks.toZone(p, Zone.Kind.START, 0) : RunHooks.toZone(p, Zone.Kind.CHECKPOINT, n - 1);
        if (!ok) {
            c.getSource().sendFailure(Component.literal("No stage " + n + " here (stages start at the start and each checkpoint)."));
            return 0;
        }
        if (n > 1) c.getSource().sendSuccess(() -> Component.literal("Stage " + n + ": practice, no run is timed from here."), false);
        return 1;
    }

    public static void reset(ServerPlayer p) {
        double[] s = ServerSurf.spawn(p.level().dimension());
        if (s != null) {
            p.teleportTo(p.level(), s[0], s[1], s[2], java.util.Set.of(), (float) s[3], 0, true);
        } else {
            BlockPos sp = p.level().getRespawnData().pos();
            p.teleportTo(p.level(), sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5, java.util.Set.of(), p.getYRot(), p.getXRot(), true);
        }
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
    }

    // --- building ---

    /** The block the player points at, else the one under their feet. */
    static BlockPos target(ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        Vec3 end = eye.add(p.getLookAngle().scale(REACH));
        BlockHitResult hit = p.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.BLOCK) return hit.getBlockPos();
        return p.blockPosition().below();
    }

    /** Right-clicking air: how far ahead the point goes when nothing is hit, in blocks. */
    private static final double AIR_POINT_DISTANCE = 6;

    /**
     * Where the Ramp Tool points when no block is in reach: the nearer of a brush or a block along the look within
     * REACH, else a point AIR_POINT_DISTANCE ahead (for building in the sky above an imported map).
     */
    public static BlockPos airTarget(ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        double best = Double.MAX_VALUE;
        BlockHitResult hit = p.level().clip(new ClipContext(eye, eye.add(look.scale(REACH)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.BLOCK) best = hit.getLocation().distanceTo(eye);
        double brush = ServerSurf.brushes(p.level().dimension()).raycastDistance(new V3(eye.x, eye.y, eye.z), new V3(look.x, look.y, look.z), REACH);
        if (brush >= 0 && brush < best) {
            // Just outside the brush surface, so a corner sits on the ramp, not inside it.
            return BlockPos.containing(eye.add(look.scale(Math.max(0, brush - 0.01))));
        }
        if (best < Double.MAX_VALUE) return hit.getBlockPos().relative(hit.getDirection());
        return BlockPos.containing(eye.add(look.scale(AIR_POINT_DISTANCE)));
    }

    private static int setPos(CommandContext<CommandSourceStack> c, boolean first) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        BlockPos at = target(p);
        setPos(p, at, first);
        return 1;
    }

    public static void setPos(ServerPlayer p, BlockPos at, boolean first) {
        ServerSurf.Selection s = ServerSurf.selection(p);
        if (first) s.pos1 = at;
        else s.pos2 = at;
        ServerSurf.sendSelection(p);
        // On the action bar: a click's echo (the selection box shows it too), not worth a chat line each time.
        p.sendOverlayMessage(Component.literal((first ? "Corner 1" : "Corner 2") + " at " + at.toShortString() + boxSize(s)));
    }

    private static String boxSize(ServerSurf.Selection s) {
        if (s.pos1 == null || s.pos2 == null) return "";
        int dx = Math.abs(s.pos1.getX() - s.pos2.getX()) + 1, dy = Math.abs(s.pos1.getY() - s.pos2.getY()) + 1, dz = Math.abs(s.pos1.getZ() - s.pos2.getZ()) + 1;
        return " (box " + dx + " x " + dy + " x " + dz + ")";
    }

    /** The selection as a box [min, max+1], or null after telling the player what is missing. */
    private static double[] box(CommandContext<CommandSourceStack> c, ServerPlayer p) {
        ServerSurf.Selection s = ServerSurf.selection(p);
        if (s.pos1 == null || s.pos2 == null) {
            c.getSource().sendFailure(Component.literal("Select two corners first: right-click blocks with the Ramp Tool (sneak for corner 2), or /surf pos1 and /surf pos2."));
            return null;
        }
        return new double[] {
            Math.min(s.pos1.getX(), s.pos2.getX()), Math.min(s.pos1.getY(), s.pos2.getY()), Math.min(s.pos1.getZ(), s.pos2.getZ()),
            Math.max(s.pos1.getX(), s.pos2.getX()) + 1, Math.max(s.pos1.getY(), s.pos2.getY()) + 1, Math.max(s.pos1.getZ(), s.pos2.getZ()) + 1};
    }

    private static int colour(ServerPlayer p) {
        return PALETTE[(int) Math.floorMod(ServerSurf.brushes(p.level().dimension()).size(), PALETTE.length)];
    }

    private static int place(CommandContext<CommandSourceStack> c, ServerPlayer p, List<Brush> list, String what) {
        list = list.stream().filter(java.util.Objects::nonNull).toList();
        if (list.isEmpty()) {
            c.getSource().sendFailure(Component.literal("That shape has no volume: pick a bigger box."));
            return 0;
        }
        List<Brush> added = ServerSurf.add(p.level(), p, list, 0);
        c.getSource().sendSuccess(() -> Component.literal("Built " + what + " (" + added.size() + " brush" + (added.size() == 1 ? "" : "es") + "). /surf undo takes it back."), false);
        return added.size();
    }

    private static int wedge(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        double[] b = box(c, p);
        if (b == null) return 0;
        Shapes.Facing f;
        try {
            f = Shapes.Facing.valueOf(StringArgumentType.getString(c, "facing").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            c.getSource().sendFailure(Component.literal("Facing: north, south, east or west (the high side)."));
            return 0;
        }
        return place(c, p, java.util.Collections.singletonList(Shapes.wedge(b[0], b[1], b[2], b[3], b[4], b[5], f, colour(p))), "a wedge");
    }

    private static int ramp(CommandContext<CommandSourceStack> c, boolean alongX) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        double[] b = box(c, p);
        if (b == null) return 0;
        return place(c, p, java.util.Collections.singletonList(Shapes.surfRamp(b[0], b[1], b[2], b[3], b[4], b[5], alongX, colour(p))), "a surf ramp");
    }

    private static final int TIMES_SHOWN = 10;

    /** The selection box becomes the start, end or a checkpoint zone; a reset to it lands at its bottom centre. */
    private static int zone(CommandContext<CommandSourceStack> c, Zone.Kind kind, int index) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        double[] b = box(c, p);
        if (b == null) return 0;
        String was = ServerSurf.setTimerZone(p.level(), new Zone(0, b[0], b[1], b[2], b[3], b[4], b[5],
            (b[0] + b[3]) / 2, b[1], (b[2] + b[5]) / 2, p.getYRot(), kind, index));
        String what = kind == Zone.Kind.CHECKPOINT ? "Checkpoint " + index : kind == Zone.Kind.START ? "Start zone" : "End zone";
        c.getSource().sendSuccess(() -> Component.literal(what + " set to the selection."
            + (was == null ? "" : " The track was saved map " + was + "'s: it's a local edit now, its times go on this world's own"
                + " board (with everything around it counting), never the map's.")), true);
        return 1;
    }

    private static int box(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        double[] b = box(c, p);
        if (b == null) return 0;
        return place(c, p, java.util.Collections.singletonList(Brush.box(0, 0, colour(p), b[0], b[1], b[2], b[3], b[4], b[5])), "a box");
    }

    private static int splineStart(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerSurf.selection(p).spline = new ArrayList<>();
        ServerSurf.sendSelection(p);
        ServerSurf.Selection sel = ServerSurf.selection(p);
        c.getSource().sendSuccess(() -> Component.literal("Spline started: right-click with the Ramp Tool to add ridge points (cyan; the ramp's outline previews as you go), "
            + "/surf spline undo to take one back, /surf spline size <width> <height> to change it (now "
            + String.format(Locale.ROOT, "%.0f x %.0f, ", sel.splineWidth, sel.splineHeight) + angleNote(sel.splineWidth, sel.splineHeight)
            + "), then /surf spline build. Ride curved ramps on the side facing the bend."), false);
        return 1;
    }

    private static int splinePoint(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        return addSplinePoint(p, target(p)) ? 1 : 0;
    }

    /** Adds a ridge point on top of the block; false if no spline is being drawn. */
    public static boolean addSplinePoint(ServerPlayer p, BlockPos at) {
        return addSplinePointAt(p, at.above());
    }

    /** Adds a ridge point at exactly this position; false if no spline is being drawn. */
    public static boolean addSplinePointAt(ServerPlayer p, BlockPos point) {
        ServerSurf.Selection s = ServerSurf.selection(p);
        if (s.spline == null) return false;
        s.spline.add(point);
        ServerSurf.sendSelection(p);
        p.sendOverlayMessage(Component.literal("Spline point " + s.spline.size() + " at " + point.toShortString()
            + (s.spline.size() >= 2 ? ". /surf spline build when done, /surf spline undo to take it back." : "")));
        return true;
    }

    private static int splineCancel(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerSurf.selection(p).spline = null;
        ServerSurf.sendSelection(p);
        return 1;
    }

    /** Steeper than this many degrees, a slope can't be stood on (normal.y < 0.7): a surf ramp. */
    private static final double STANDABLE_ANGLE = Math.toDegrees(Math.acos(0.7));

    private static String angleNote(double width, double height) {
        double angle = Shapes.rampAngle(width, height);
        return String.format(Locale.ROOT, "%.0f°", angle) + (angle <= STANDABLE_ANGLE
            ? String.format(Locale.ROOT, " (too shallow: you'd stand on it; surf ramps need more than %.1f°, so make it taller or narrower)", STANDABLE_ANGLE)
            : "");
    }

    private static int splineSize(CommandContext<CommandSourceStack> c, double width, double height) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerSurf.Selection s = ServerSurf.selection(p);
        s.splineWidth = width;
        s.splineHeight = height;
        ServerSurf.sendSelection(p);
        c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Spline ramps: %.1f wide, %.1f high, sides at ", width, height)
            + angleNote(width, height)), false);
        return 1;
    }

    private static int splineUndo(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerSurf.Selection s = ServerSurf.selection(p);
        if (s.spline == null || s.spline.isEmpty()) {
            c.getSource().sendFailure(Component.literal("No spline points to take back."));
            return 0;
        }
        s.spline.remove(s.spline.size() - 1);
        ServerSurf.sendSelection(p);
        c.getSource().sendSuccess(() -> Component.literal("Removed the last point (" + s.spline.size() + " left)."), false);
        return 1;
    }

    private static int splineBuild(CommandContext<CommandSourceStack> c, double width, double height) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        ServerSurf.Selection s = ServerSurf.selection(p);
        s.splineWidth = width;
        s.splineHeight = height;
        if (Shapes.rampAngle(width, height) <= STANDABLE_ANGLE) {
            c.getSource().sendSystemMessage(Component.literal("Note: sides at " + angleNote(width, height)));
        }
        if (s.spline == null || s.spline.size() < 2) {
            c.getSource().sendFailure(Component.literal("A spline needs at least two points (/surf spline start, then add points)."));
            return 0;
        }
        List<V3> pts = s.spline.stream().map(b -> new V3(b.getX() + 0.5, b.getY(), b.getZ() + 0.5)).toList();
        int n = place(c, p, Shapes.spline(pts, width, height, colour(p)), "a spline ramp");
        if (n > 0) {
            s.spline = null;
            ServerSurf.sendSelection(p);
        }
        return n;
    }

    private static int removeLooked(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        Brush b = ServerSurf.brushes(p.level().dimension()).raycast(new V3(eye.x, eye.y, eye.z), new V3(look.x, look.y, look.z), REACH);
        if (b == null) {
            c.getSource().sendFailure(Component.literal("Not looking at a brush."));
            return 0;
        }
        ServerSurf.remove(p.level(), new long[] {b.id});
        c.getSource().sendSuccess(() -> Component.literal("Removed brush " + b.id + (b.group != 0 ? " (group " + b.group + ")" : "") + "."), false);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        Map<Integer, Integer> groups = new TreeMap<>();
        for (Brush b : ServerSurf.brushes(c.getSource().getLevel().dimension()).all()) groups.merge(b.group, 1, Integer::sum);
        StringBuilder sb = new StringBuilder("Surf brushes here: ");
        if (groups.isEmpty()) sb.append("none.");
        groups.forEach((g, n) -> sb.append(g == 0 ? "hand-built" : "import group " + g).append(": ").append(n).append("; "));
        c.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return groups.size();
    }

    // --- import ---

    /** The maps folder's subfolder of Momentum Mod zone files, one <map>.json per map (docs/maps.md). */
    static final String ZONES_DIR = "zones";
    /** The whole map: ramps, walls, floors and ceilings (hidden faces collide without drawing). "ramps" is lighter. */
    static final BspImport.Filter DEFAULT_FILTER = BspImport.Filter.ALL;
    /** Next to zones/<map>.json: the SHA-1 (hex) of the map build the zones are for. */
    private static final String ZONES_HASH_EXTENSION = ".sha1";

    /** The map hash a zone file is for (its .sha1 sidecar's first word), or null if it has none. */
    private static String zonesHash(Path zonesFile) {
        String n = zonesFile.getFileName().toString();
        Path side = zonesFile.resolveSibling(n.substring(0, n.length() - ".json".length()) + ZONES_HASH_EXTENSION);
        try {
            if (!Files.isRegularFile(side)) return null;
            String[] w = Files.readString(side).trim().split("\\s+");
            return w.length == 0 || w[0].isEmpty() ? null : w[0];
        } catch (IOException e) {
            return null;
        }
    }

    static String sha1(Path f) {
        try {
            return sha1(Files.readAllBytes(f));
        } catch (IOException e) {
            return "";
        }
    }

    static String sha1(byte[] b) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is part of every Java", e);
        }
    }

    /** Blocks of air kept between an imported map's lowest brush and the highest terrain under it. */
    private static final double PLACE_MARGIN = 4;
    /** Terrain is sampled every this many blocks under the map's footprint. */
    private static final int TERRAIN_SAMPLE_STEP = 4;

    /**
     * How far to raise a map so its lowest brush clears the highest terrain under its footprint by PLACE_MARGIN; 0 if
     * it already does. Only loaded chunks are sampled (nothing is generated); the rest count as no terrain.
     */
    static double liftAboveTerrain(ServerLevel level, List<Brush> brushes) {
        if (brushes.isEmpty()) return 0;
        double x0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE, low = Double.MAX_VALUE;
        for (Brush b : brushes) {
            x0 = Math.min(x0, b.minX); z0 = Math.min(z0, b.minZ);
            x1 = Math.max(x1, b.maxX); z1 = Math.max(z1, b.maxZ);
            low = Math.min(low, b.minY);
        }
        return liftAboveTerrain(level, x0, z0, x1, z1, low);
    }

    /**
     * The map's Momentum Mod zones (zones/<map>.json in the maps folder), or null to use its own; note[0] says which.
     * Momentum's zones fit Momentum's own build of a map: a CS:S build of the same name is different geometry, and its
     * zones would sit in the wrong places. A zones/<map>.sha1 next to the zones names the build they're for (the map
     * file's SHA-1).
     */
    static List<MomentumZones.SourceZone> momentumZones(String fileSha1, Path zonesFile, BspReader.BspMap map, String[] note) throws IOException {
        String wanted = zonesHash(zonesFile);
        String have = wanted == null ? null : fileSha1;
        if (Files.isRegularFile(zonesFile) && wanted != null && !wanted.equalsIgnoreCase(have)) {
            note[0] = " Momentum zones (" + ZONES_DIR + "/" + zonesFile.getFileName() + ") not used: they're for another build of this map.";
        } else if (Files.isRegularFile(zonesFile)) {
            try {
                List<MomentumZones.SourceZone> zones = MomentumZones.read(Files.readString(zonesFile), map);
                note[0] = " Timer zones from Momentum (" + ZONES_DIR + "/" + zonesFile.getFileName() + ").";
                return zones;
            } catch (RuntimeException e) {
                note[0] = " Momentum zones not used: " + e.getMessage() + ".";
            }
        }
        return null;
    }

    /**
     * Reads a map file and places it: a .bsp converted at this scale (with Momentum zones from zones/ if they fit,
     * note[0] says), or an mc-surf .json map (in blocks already: scale and filter don't apply).
     */
    static BspImport.Result convert(Path file, double scale, V3 anchor, BspImport.Filter filter, int group, String[] note) throws IOException {
        return convert(read(file), scale, anchor, filter, group, note);
    }

    /** The same from one read of the file: a lifted second placement reuses it, so both are the same version. */
    static BspImport.Result convert(MapRead r, double scale, V3 anchor, BspImport.Filter filter, int group, String[] note) throws IOException {
        if (r.map() != null) return r.map().place(anchor, group);
        String fileName = r.file().getFileName().toString();
        Path zonesFile = r.file().resolveSibling(ZONES_DIR).resolve(MapFolder.shortName(fileName) + ".json");
        List<MomentumZones.SourceZone> zones = momentumZones(r.sha1(), zonesFile, r.bsp(), note);
        return BspImport.convert(r.bsp(), scale, anchor, filter, group, zones);
    }

    /**
     * One read of a map file: its bytes, their SHA-1, and what they decode to (an mc-surf map, or a BSP); for a saved
     * map, its course and how the index stands on these very bytes. Everything a load records comes from this one
     * read, so a file replaced meanwhile can't pair one version's identity with another's geometry.
     */
    record MapRead(Path file, String sha1, SurfMap map, BspReader.BspMap bsp, Saved saved) {}

    /** A read for a load: an mc-surf map's under the drafts' lock, so a publish can't come between its bytes and its standing. */
    static MapRead read(net.minecraft.server.MinecraftServer server, Path file) throws IOException {
        if (!MapFolder.isSurfMap(file.getFileName().toString())) return read(file);
        return DraftSaves.store(server).locked(() -> read(file));
    }

    /** A read with no lock (the placement preview: it records nothing). */
    static MapRead read(Path file) throws IOException {
        String fileName = file.getFileName().toString();
        if (!MapFolder.isSurfMap(fileName)) {
            byte[] b = Files.readAllBytes(file);
            return new MapRead(file, sha1(b), null, BspReader.read(b), null);
        }
        // Bounded before anything is read: a saved map's stored size is capped.
        if (Files.size(file) > SurfMap.MAX_STORED_BYTES) throw new IOException(fileName + ": over " + (SurfMap.MAX_STORED_BYTES >> 20) + " MiB as stored");
        byte[] b = Files.readAllBytes(file);
        SurfMap m;
        try {
            m = SurfMap.read(b);
        } catch (IllegalArgumentException e) {
            throw new IOException(fileName + ": " + e.getMessage(), e);
        }
        Saved s = null;
        if (m.saved != null) {
            String name = MapFolder.shortName(fileName);
            s = new Saved(net.martipops.surf.core.CourseNames.saved(name, m.revision()), net.martipops.surf.core.MapLibrary.standing(file.getParent(), name, b),
                net.martipops.surf.core.CourseRules.of(m.saved));
        }
        return new MapRead(file, sha1(b), m, null, s);
    }

    /** The self-test draft's name (client/DraftTest.NAME): the only one whose kept-aside copies the self-test clears. */
    private static final String SELFTEST_DRAFT = "selftest_draft";

    /**
     * /surf selftest refuseplace on|off: only in a self-test run (Platform.SELFTEST_RUN; checked on use, since 26.4
     * takes no lambda in a command's requires). Anywhere else it changes nothing.
     */
    private static int refusePlaces(CommandSourceStack src, boolean on) {
        if (!net.martipops.surf.Platform.SELFTEST_RUN) {
            src.sendFailure(Component.literal("Only in a self-test run (the server started with -Dmcsurf.selftest=true)"));
            return 0;
        }
        net.martipops.surf.Platform.refusePlacesForSelfTest = on;
        src.sendSuccess(() -> Component.literal("Players' blocks are " + (on ? "refused, as a claim would" : "allowed again")), false);
        return 1;
    }

    /** /surf selftest drafts clean: deletes selftest_draft.json.removed-* from the maps folder; how many. */
    private static int selfTestClean(CommandSourceStack src) {
        String prefix = SELFTEST_DRAFT + SurfMap.EXTENSION + net.martipops.surf.core.MapLibrary.REMOVED;
        int n = 0;
        try (java.util.stream.Stream<Path> s = Files.list(mapsDir(src))) {
            for (Path f : s.toList()) if (f.getFileName().toString().startsWith(prefix) && Files.deleteIfExists(f)) n++;
        } catch (IOException e) {
            src.sendFailure(Component.literal("Can't clear the self-test's old maps: " + e.getMessage()));
            return 0;
        }
        int cleared = n;
        src.sendSuccess(() -> Component.literal("Cleared " + cleared + " kept-aside self-test drafts"), false);
        return Math.max(1, n);
    }

    /** A saved map's course (name~r<revision>) and whether the maps folder's index vouches for its bytes. */
    record Saved(String course, net.martipops.surf.core.MapLibrary.Standing standing, net.martipops.surf.core.CourseRules rules) {}

    /** What the load says about a saved map: its revision, how it stands, and that it's practice for now. */
    private static String savedNote(Saved s) {
        if (s == null) return "";
        String standing = switch (s.standing()) {
            case PUBLISHED -> "published";
            case TRUSTED -> "trusted";
            case UNTRUSTED -> "not published or trusted as it is now (/surf map trust)";
        };
        var r = s.rules();
        String asks = (r.unitsPerBlock() != net.martipops.surf.core.Physics.STANDARD_UNITS_PER_BLOCK
            ? String.format(Locale.ROOT, " It's made for %s units per block.", r.encode().split(",")[0]) : "")
            + (r.physics().isEmpty() ? "" : " It needs the physics " + r.physics() + ".")
            + (r.styles().isEmpty() ? "" : " Its boards take " + String.join(", ", r.styles()) + ".");
        return " Saved map " + s.course() + ", " + standing + "; its runs are practice (no board) in this version." + asks;
    }

    /** The same for a footprint (x0..x1, z0..z1) whose lowest point is low. */
    static double liftAboveTerrain(ServerLevel level, double x0, double z0, double x1, double z1, double low) {
        int top = level.getMinY();
        for (int x = (int) Math.floor(x0); x <= Math.ceil(x1); x += TERRAIN_SAMPLE_STEP) {
            for (int z = (int) Math.floor(z0); z <= Math.ceil(z1); z += TERRAIN_SAMPLE_STEP) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                top = Math.max(top, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z));
            }
        }
        return Math.max(0, top + PLACE_MARGIN - low);
    }

    /**
     * The server's maps folder, absolute ({@code <game or server folder>/mcsurf/maps}), created if missing, with the
     * datapacks' maps in it (DatapackMaps).
     */
    public static Path mapsDir(net.minecraft.server.MinecraftServer server) {
        Path dir = MapFolder.under(server.getServerDirectory(), SurfMod.ID);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't create the maps folder {}: {}", dir, e.toString());
        }
        DatapackMaps.sync(server, dir);
        return dir;
    }

    static Path mapsDir(CommandSourceStack src) {
        return mapsDir(src.getServer());
    }

    private static List<String> mapFiles(CommandSourceStack src) {
        return mapFiles(src.getServer());
    }

    /** The .bsp files in the server's maps folder, sorted. */
    public static List<String> mapFiles(net.minecraft.server.MinecraftServer server) {
        return MapFolder.list(mapsDir(server));
    }

    /** Tab completion of replay names (mcsurf/replays, without ".mcsr") for the last word typed. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestReplays(
            net.minecraft.server.MinecraftServer server, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        String all = b.getRemaining();
        int cut = all.lastIndexOf(' ') + 1;
        String typed = all.substring(cut).toLowerCase(Locale.ROOT);
        com.mojang.brigadier.suggestion.SuggestionsBuilder last = b.createOffset(b.getStart() + cut);
        for (String f : Ghosts.files(server)) {
            // A saved run without its extension (Ghosts.play adds it back).
            String n = f.endsWith(Ghosts.EXTENSION) ? f.substring(0, f.length() - Ghosts.EXTENSION.length()) : f;
            if (n.toLowerCase(Locale.ROOT).startsWith(typed)) last.suggest(n);
        }
        return last.buildFuture();
    }

    /** Tab completion of map names (without ".bsp"; either is accepted). */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestMaps(
            net.minecraft.server.MinecraftServer server, com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        String typed = b.getRemaining().toLowerCase(Locale.ROOT);
        for (String f : mapFiles(server)) {
            String n = MapFolder.shortName(f);
            if (n.toLowerCase(Locale.ROOT).startsWith(typed)) b.suggest(StringArgumentType.escapeIfRequired(n));
        }
        return b.buildFuture();
    }

    private static int importMap(CommandContext<CommandSourceStack> c, double unitsPerBlock, BspImport.Filter filter) throws CommandSyntaxException {
        return importMap(c, StringArgumentType.getString(c, "file"), unitsPerBlock, filter, false);
    }

    private static int importMap(CommandContext<CommandSourceStack> c, String name, double unitsPerBlock, BspImport.Filter filter, boolean replace) throws CommandSyntaxException {
        return importMap(c, name, unitsPerBlock, filter, replace, false);
    }

    /**
     * replace (/surf load): the maps loaded before are removed first, hand-built ramps stay, and the map goes where it
     * went the first time (its saved placement), so the map, zones, spawn, R, teleports and ghosts land on the same
     * spot on every load and across restarts. here, or a first load: placed above the player, raised clear of the
     * ground, and that placement saved. Import (not replace) always places at the player.
     */
    private static int importMap(CommandContext<CommandSourceStack> c, String name, double unitsPerBlock, BspImport.Filter filter,
                                 boolean replace, boolean here) throws CommandSyntaxException {
        return importMap(c.getSource(), name, unitsPerBlock, filter, replace, here, null, 0);
    }

    /**
     * As above; placed (from /surf place confirm): load exactly there, turned by placedTurns quarter turns, no lift,
     * and keep that as its placement. A load at the saved placement keeps its saved turns.
     */
    static int importMap(CommandSourceStack src, String name, double unitsPerBlock, BspImport.Filter filter,
                         boolean replace, boolean here, V3 placed, int placedTurns) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        Path dir = mapsDir(src);
        java.util.Optional<Path> found = MapFolder.find(dir, name);
        if (found.isEmpty()) {
            List<String> have = MapFolder.list(dir).stream().map(MapFolder::shortName).toList();
            src.sendFailure(Component.literal("No map \"" + name + "\" in " + dir
                + (have.isEmpty() ? " (the folder is empty: put .bsp files there)." : ". Maps there: " + String.join(", ", have) + ".")));
            return 0;
        }
        Path file = found.get();
        String fileName = file.getFileName().toString();
        try {
            // One name, one file, as the map library has it: surf_x.bsp beside surf_x.json leaves which one to chance.
            net.martipops.surf.core.MapLibrary.installed(dir, MapFolder.shortName(fileName));
        } catch (IllegalArgumentException | IOException e) {
            src.sendFailure(Component.literal("Not loaded: " + e.getMessage() + "."));
            return 0;
        }
        ServerLevel level = p.level();
        Vec3 at = p.position();
        V3 saved = placed != null ? placed : replace && !here ? ServerSurf.placement(level.dimension(), fileName) : null;
        V3 anchor = saved != null ? saved : new V3(at.x, at.y, at.z);
        int turns = placed != null ? placedTurns : saved != null ? ServerSurf.placementTurns(level.dimension(), fileName) : 0;
        double scale = 1.0 / unitsPerBlock;
        int group = ServerSurf.newGroup();
        String scaleNote = MapFolder.isSurfMap(fileName) ? "" : " at " + (int) unitsPerBlock + " units per block";
        src.sendSuccess(() -> Component.literal("Importing " + name + scaleNote + ", "
            + (placed != null ? "where you placed it..." : saved != null ? "where it was placed before (/surf place " + name + " moves it)..."
            : "its spawn above where you stand...")), false);
        net.minecraft.server.MinecraftServer server = src.getServer();
        // Read and convert off the main thread; measure the terrain under the map on it; convert again lifted if
        // the map would cut into the ground; then place it on the main thread.
        // Momentum Mod zones for the timer, if the maps folder has them (zones/<map>.json) and they fit this map.
        String[] zonesNote = {""};
        MapRead[] read = {null};
        CompletableFuture.supplyAsync(() -> {
            try {
                read[0] = read(server, file);
                // A saved map's identity is kept for the loaded map only: imported beside it, its tracks would be
                // taken for built ones and ranked. So a saved map loads (in place of the loaded map), never imports.
                if (!replace && read[0].saved() != null) {
                    throw new IOException(name + " is a saved map: /surf load it (it takes the loaded map's place); importing one beside "
                        + "another map isn't offered yet");
                }
                return convert(read[0], scale, anchor, filter, group, zonesNote).turned(turns);
            } catch (IOException e) {
                throw new RuntimeException(e.getMessage(), e);
            }
        }).thenComposeAsync(r0 -> {
            if (saved != null) return CompletableFuture.completedFuture(r0); // placed before: exactly there again
            double lift = liftAboveTerrain(level, r0.brushes());
            if (lift <= 0) return CompletableFuture.completedFuture(r0);
            V3 lifted = anchor.add(new V3(0, lift, 0));
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return convert(read[0], scale, lifted, filter, group, new String[1]).turned(turns);
                } catch (IOException e) {
                    throw new RuntimeException(e.getMessage(), e);
                }
            });
        }, server).whenComplete((r, err) -> server.execute(() -> {
            if (err != null) {
                Throwable cause = err.getCause() != null ? err.getCause() : err;
                src.sendFailure(Component.literal("Import failed: " + cause.getMessage()));
                SurfMod.LOG.warn("Import of {} failed", name, cause);
                return;
            }
            ServerSurf.Placed outcome = apply(level, p, fileName, group, r, replace, read[0].sha1(), read[0].saved());
            if (outcome.refusal() != null) {
                src.sendFailure(Component.literal(outcome.refusal()));
                // The maps' result packet too: a client (the map menu, the self-test) hears it without reading chat.
                if (p != null) Platform.toPlayer(p, new SurfNet.DraftResult(false, false, "", "", outcome.refusal()));
                return;
            }
            List<Brush> added = outcome.added();
            V3 spawn = r.spawn();
            // To the map's spawn (its start area), which may be well above where the command was typed. In surf
            // movement first: brushes only collide in it, so in vanilla the player would drop through the start
            // to the ground, and only R (surf movement only) would find it.
            if (!ServerSurf.mode(p).active()) ServerSurf.setMode(p, SurfMode.SURF, true);
            reset(p);
            long teleports = r.zones().stream().filter(z -> z.kind() == Zone.Kind.TELEPORT).count();
            long pushes = r.zones().stream().filter(z -> z.kind() == Zone.Kind.PUSH).count();
            long timers = r.zones().stream().filter(Zone::timer).count();
            double raised = spawn.y - at.y;
            src.sendSuccess(() -> Component.literal((replace ? "Loaded " + name + ": " : "Imported ") + added.size()
                + " brushes, " + teleports + " teleports" + (pushes > 0 ? ", " + pushes + " pushes" : "") + " and " + timers
                + " timer zone(s) as group " + group
                + (r.skipped() > 0 ? " (" + r.skipped() + " unusable skipped)" : "")
                + (outcome.signsSkipped() > 0 ? " (" + outcome.signsSkipped() + " signs couldn't be placed)" : "")
                + (saved == null && raised > 0 ? String.format(Locale.ROOT, ", raised %.0f blocks to clear the ground", raised) : "")
                + ". You're at its spawn (R comes back here). /surf delgroup " + group + " or /surf unload removes it." + zonesNote[0]
                + (replace ? savedNote(read[0].saved()) : "") + (saved == null ? "" : insideNote(level, group))), true);
        }));
        return 1;
    }

    /**
     * What else is inside the placed saved map's play volume (plan I1): runs on it pass through, and with
     * isolatedSolids=refuse it wouldn't rank. group: the placement's own (not whichever map owns the main track).
     */
    private static String insideNote(ServerLevel level, int group) {
        net.martipops.surf.core.Eligibility inside = ServerSurf.eligibilityOf(level, group);
        String refusal = inside.refusal(ServerRules.get());
        return " Runs on it are isolated: " + (refusal != null ? refusal : inside.note()) + ".";
    }

    private static int selfTestPlacement(ServerPlayer p, ServerSurf.Fault fault) {
        SelfTestHooks.arm(p, fault);
        p.sendSystemMessage(Component.literal("Your next placement here " + (fault == ServerSurf.Fault.FULL ? "is refused as past the budget"
            : "fails (" + fault.name().toLowerCase(Locale.ROOT) + ")") + " (self-test)."));
        return 1;
    }

    /**
     * Puts a converted map in the level (main thread) as one change: ServerSurf.place (checked first, made silently,
     * put back on a failure, told once). With replace it becomes the level's loaded map and keeps this placement.
     */
    private static ServerSurf.Placed apply(ServerLevel level, ServerPlayer by, String fileName, int group, BspImport.Result r,
                                           boolean replace, String sha, Saved saved) {
        // A saved map's zones carry its course in themselves: restored without the rest (a stop part way through
        // saving the world), they still say whose they are, and their tracks stay practice (Runs.course).
        List<Zone> zones = saved == null ? r.zones() : r.zones().stream().map(z -> z.withSaved(saved.course())).toList();
        ServerSurf.Fault fault = SelfTestHooks.take(by, level.dimension());
        // Self-test: the group a restart without the fix would hand out again, the loaded map's own.
        Integer loaded = ServerSurf.loadedGroup(level.dimension());
        int g = fault == ServerSurf.Fault.REUSE && loaded != null ? loaded : group;
        var m = new ServerSurf.Placement(fileName, g, r.brushes(), r.decor().withGroup(g), zones, r.signs(), r.spawn(), r.spawnYaw(),
            replace, r.origin(), r.scale(), r.turns(), sha, saved == null ? null : saved.course(), saved == null ? null : saved.rules(), r.anchor());
        return ServerSurf.place(level, by, m, fault);
    }

    /**
     * Imports the level's loaded map again from its file, exactly at anchor (no lift), on this thread: the world's
     * saved copy was made by an older importer or from another version of the file (ServerSurf.refreshStale, at
     * server start). The brush count.
     */
    static int reimport(ServerLevel level, Path file, double scale, V3 anchor, int turns) throws IOException {
        // One name, one file, as a manual load has it.
        try {
            net.martipops.surf.core.MapLibrary.installed(file.getParent(), MapFolder.shortName(file.getFileName().toString()));
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
        int group = ServerSurf.newGroup();
        // One read: the hash kept, the course and the geometry are all this version of the file.
        MapRead read = read(level.getServer(), file);
        BspImport.Result r = convert(read, scale, anchor, DEFAULT_FILTER, group, new String[] {""}).turned(turns);
        ServerSurf.Placed placed = apply(level, null, file.getFileName().toString(), group, r, true, read.sha1(), read.saved());
        if (placed.refusal() != null) throw new IOException(placed.refusal());
        return placed.added().size();
    }
}
