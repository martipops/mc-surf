package net.martipops.surf.server;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.martipops.surf.Platform;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.DraftStore;
import net.martipops.surf.core.MapDraft;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.MapRevision;
import net.martipops.surf.core.Physics;
import net.martipops.surf.core.SaveBudget;
import net.martipops.surf.core.SurfMap;
import net.martipops.surf.core.Tracks;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.net.SurfNet;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * Saving what was built in a dimension as a map draft (M1): the one place /surf map save, the save dialog's packet
 * and the self-test all go through, so every check is the same. The rights, the name and the budget are checked and
 * the build is copied on the server thread (bounded by the caps before copying); the draft is made, hashed and
 * written off it (core/MapDraft, core/DraftStore); the player hears back on the server thread.
 * Plan: docs/maps-scale-export-plan.md, M1, V1 and V2.
 */
public final class DraftSaves {
    /** This server run's budget: a save captures it, so one finishing after a restart can't touch the next run's. */
    private static SaveBudget budget = new SaveBudget();
    /** How long a stopping server waits for saves being written: they finish, or leave only a .partial. */
    private static final long STOP_WAIT_SECONDS = 10;
    /** The dialog's summary: at most this many track lines, then a line saying how many more. */
    private static final int SUMMARY_TRACKS = 12;
    private static ExecutorService jobs;

    private DraftSaves() {}

    /** What a save copies on the server thread: the dimension's build, and who and where. */
    private record Snapshot(UUID owner, String playerName, String name, String author, String description, List<Brush> brushes,
                            List<Zone> zones, String graph, V3 spawn, float yaw, String builtRevision, ResourceKey<Level> dim,
                            int importedBrushes, int importedZones) {}

    /** Where a server keeps its drafts. */
    public static DraftStore store(MinecraftServer server) {
        return DraftStore.under(server.getServerDirectory(), SurfMod.ID);
    }

    /** Why the player may not save drafts, or null if they may. */
    static String rightRefusal(ServerPlayer p) {
        if (!ServerRules.mayBuild(p)) return ServerRules.NO_BUILD;
        if (!ServerRules.maySaveDrafts(p)) return "Saving map drafts is for map savers on this server (ask an admin: /surf role add mapsaver <you>)";
        return null;
    }

    /** Opens the save dialog for the player (/surf map save with no name), or says why not. */
    public static void openDialog(ServerPlayer p) {
        String refusal = rightRefusal(p);
        if (refusal != null) {
            refuse(p, "", refusal);
            return;
        }
        ResourceKey<Level> dim = p.level().dimension();
        List<String> drafts;
        try {
            drafts = store(p.level().getServer()).names(p.getUUID());
        } catch (IOException e) {
            drafts = List.of();
        }
        List<Zone> zones = ServerSurf.zones(dim);
        Platform.toPlayer(p, new SurfNet.DraftDialog("", p.getName().getString(), summary(dim), MapDraft.mainStart(zones) != null, drafts));
    }

    /** What would go in, a line each, for the dialog: counts from the server thread (the draft itself comes at Save). */
    static List<String> summary(ResourceKey<Level> dim) {
        int ramps = 0, shapes = 0, imported = 0;
        for (Brush b : ServerSurf.brushes(dim).all()) {
            if (b.group == MapDraft.GENERATED) ramps++;
            else if (b.group == Tracks.BUILT) shapes++;
            else imported++;
        }
        Map<Integer, int[]> tracks = new TreeMap<>(); // start, checkpoints, end
        int other = 0, importedZones = 0;
        for (Zone z : ServerSurf.zones(dim)) {
            if (z.group() != Tracks.BUILT) {
                importedZones++;
                continue;
            }
            int[] t = tracks.computeIfAbsent(z.track(), k -> new int[3]);
            switch (z.kind()) {
                case START -> t[0]++;
                case CHECKPOINT -> t[1]++;
                case END -> t[2]++;
                default -> other++;
            }
        }
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "%d ramp pieces from the generator, %d shapes", ramps, shapes));
        int shown = 0, more = 0;
        for (Map.Entry<Integer, int[]> e : tracks.entrySet()) {
            int[] t = e.getValue();
            if (t[0] + t[1] + t[2] == 0) continue;
            if (shown++ >= SUMMARY_TRACKS) {
                more++;
                continue;
            }
            String track = e.getKey() == Zone.MAIN ? "Main" : "Bonus " + e.getKey();
            String parts = (t[0] > 0 ? "start" : "no start") + (t[1] > 0 ? ", " + t[1] + " checkpoints" : "") + (t[2] > 0 ? ", end" : ", no end");
            out.add(track + ": " + parts + (t[0] == 0 ? " (left out: a track goes only with its start)" : ""));
        }
        if (more > 0) out.add("and " + more + " more bonus tracks");
        if (other > 0) out.add(other + " teleport and push zones (a reset goes only if its start does)");
        if (imported + importedZones > 0) out.add("Left out, from a loaded map: " + imported + " brushes, " + importedZones + " zones");
        return out;
    }

    /** /surf map drafts: the player's drafts, and where they are. */
    static int list(ServerPlayer p) {
        DraftStore store = store(p.level().getServer());
        try {
            List<String> names = store.names(p.getUUID());
            tell(p, names.isEmpty() ? "No map drafts yet: /surf map save <name>."
                : "Your map drafts (" + names.size() + " of " + DraftStore.MAX_PER_PLAYER + "): " + String.join(", ", names), false);
            return names.size();
        } catch (IOException e) {
            tell(p, "The drafts folder can't be read: " + e.getMessage(), true);
            return 0;
        }
    }

    /** The dialog's Save: the same as /surf map save. */
    public static void onPacket(ServerPlayer p, SurfNet.DraftSave s) {
        save(p, s.name(), s.author(), s.description(), s.spawnHere());
    }

    /**
     * Saves the player's dimension's build as their draft of that name (server thread). Refusals are told at once;
     * a save that starts says so, and its result follows when it's written. Returns whether it started.
     */
    public static boolean save(ServerPlayer p, String name, String author, String description, boolean spawnHere) {
        MinecraftServer server = p.level().getServer();
        // The cheap checks first (the right, the name, the text), then the budget, before anything scans folders.
        String refusal = quickRefusal(p, name, author, description);
        if (refusal != null) {
            refuse(p, name, refusal);
            return false;
        }
        SaveBudget mine = budget;
        String busy = mine.start(p.getUUID(), seconds());
        if (busy != null) {
            refuse(p, name, "Not saved: " + busy + ".");
            return false;
        }
        Snapshot snap;
        try {
            String taken = nameTaken(p, name, server);
            if (taken != null) throw new IllegalArgumentException(taken);
            snap = snapshot(p, name, author, description, spawnHere);
        } catch (IllegalArgumentException e) {
            mine.finish(p.getUUID(), false, seconds());
            refuse(p, name, "Not saved: " + e.getMessage() + ".");
            return false;
        }
        tell(p, "Saving " + name + "...", false);
        jobs().execute(() -> write(server, store(server), snap, mine));
        return true;
    }

    /** Why this save can't start, from what's at hand: the rights, the name, the text's caps; or null. */
    private static String quickRefusal(ServerPlayer p, String name, String author, String description) {
        String r = rightRefusal(p);
        if (r != null) return r;
        String bad = MapDraft.nameRefusal(name);
        if (bad != null) return "Not saved: " + bad + ".";
        if (author.length() > SurfMap.MAX_NAME) return "Not saved: the author is at most " + SurfMap.MAX_NAME + " characters.";
        if (description.length() > SurfMap.MAX_DESCRIPTION) return "Not saved: the description is at most " + SurfMap.MAX_DESCRIPTION + " characters.";
        return null;
    }

    /**
     * Whether the name is taken, in one namespace without case: any map file in the maps folder (.bsp, .json,
     * .json.gz, datapack copies too) and every other player's drafts (checked again as the draft is written).
     */
    private static String nameTaken(ServerPlayer p, String name, MinecraftServer server) {
        Path maps = MapFolder.under(server.getServerDirectory(), SurfMod.ID);
        try {
            // A map of that name is there, unless it's the player's own published map (a draft of it is how it changes).
            String installed = net.martipops.surf.core.MapLibrary.draftRefusal(maps, p.getUUID(), name);
            if (installed != null) return installed;
        } catch (IOException e) {
            return "the maps folder can't be read (" + e.getMessage() + ")";
        }
        try {
            if (store(server).otherOwner(p.getUUID(), name) != null) return "another player has a draft called " + name + ": pick another name";
        } catch (IOException e) {
            return "the drafts folder can't be read (" + e.getMessage() + ")";
        }
        return null;
    }

    /**
     * The copy taken on the server thread: only what's authored (an import's brushes and zones are counted, not
     * copied), and over a cap is refused before anything is copied.
     */
    private static Snapshot snapshot(ServerPlayer p, String name, String author, String description, boolean spawnHere) {
        ResourceKey<Level> dim = p.level().dimension();
        int brushes = 0, zones = 0, importedBrushes = 0, importedZones = 0;
        for (Brush b : ServerSurf.brushes(dim).all()) {
            if (MapDraft.authored(b.group)) brushes++;
            else importedBrushes++;
        }
        for (Zone z : ServerSurf.zones(dim)) {
            if (z.group() == Tracks.BUILT && !z.isSaved()) zones++;
            else importedZones++;
        }
        if (brushes > SurfMap.MAX_BRUSHES) throw new IllegalArgumentException("more than " + SurfMap.MAX_BRUSHES + " brushes built here");
        if (zones > SurfMap.MAX_ZONES) throw new IllegalArgumentException("more than " + SurfMap.MAX_ZONES + " zones built here");
        List<Brush> authoredBrushes = new ArrayList<>(brushes);
        for (Brush b : ServerSurf.brushes(dim).all()) if (MapDraft.authored(b.group)) authoredBrushes.add(b);
        List<Zone> authoredZones = new ArrayList<>(zones);
        for (Zone z : ServerSurf.zones(dim)) if (z.group() == Tracks.BUILT && !z.isSaved()) authoredZones.add(z);
        MapDraft.Spawn start = spawnHere ? null : MapDraft.mainStart(authoredZones);
        // Where the player stands: exactly their feet (on a narrow ramp, a rounded spot could be off it).
        V3 at = start != null ? start.at() : new V3(p.getX(), p.getY(), p.getZ());
        float yaw = start != null ? start.yaw() : p.getYRot();
        var graph = Generators.graph(dim);
        return new Snapshot(p.getUUID(), p.getName().getString(), name, author.isEmpty() ? p.getName().getString() : author, description,
            authoredBrushes, authoredZones, graph.nodes().isEmpty() ? "" : graph.encode(), at, yaw, Runs.builtKey(dim), dim,
            importedBrushes, importedZones);
    }

    /** Off the server thread: the draft made, hashed and written; the player told on the server thread. */
    private static void write(MinecraftServer server, DraftStore store, Snapshot s, SaveBudget mine) {
        String message, revision = "";
        boolean error, wrote = false;
        try {
            int[] left = new int[2];
            DraftStore.Saved saved = store.save(s.owner(), s.name(), (id, at) -> {
                MapDraft.Result r = MapDraft.build(s.name(), s.author(), s.description(), id,
                    new SurfMap.Made(Platform.get().modVersion(), Physics.MOVEMENT, at, s.builtRevision()), s.brushes(), s.zones(), s.graph(),
                    s.spawn(), s.yaw());
                left[0] = r.leftOutNoStart();
                left[1] = r.leftOutResets();
                return r.map();
            }, java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
            SurfMap m = saved.map();
            revision = m.revision();
            wrote = saved.outcome() == DraftStore.Outcome.WRITTEN;
            message = String.format(Locale.ROOT, "%s %s: %d brushes, %d zones, %.1f KiB, revision %s%s%s%s", wrote ? "Saved draft" : "Draft unchanged",
                s.name(), m.brushes.size(), m.zones.size(), saved.bytes() / 1024.0, MapRevision.shortKey(m.revision()),
                s.importedBrushes() + s.importedZones() > 0
                    ? "; left out from a loaded map: " + s.importedBrushes() + " brushes, " + s.importedZones() + " zones" : "",
                left[0] > 0 ? "; " + left[0] + " zones on a track with no start left out" : "",
                left[1] > 0 ? "; " + left[1] + " resets aimed at no start of the draft (a loaded map's) left out" : "");
            error = false;
            SurfMod.LOG.info("{} saved map draft {} ({}): {} brushes, {} zones, revision {}, {}", s.playerName(), s.name(), s.dim().identifier(),
                m.brushes.size(), m.zones.size(), m.revision(), saved.file());
        } catch (IllegalArgumentException e) {
            message = "Not saved: " + e.getMessage() + ".";
            error = true;
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.error("Could not save map draft {} for {}", s.name(), s.playerName(), e);
            message = "Not saved: " + e.getMessage() + " (the server log has more).";
            error = true;
        }
        // Every save that ran counts against the minute, written, unchanged or failed: each made a whole draft.
        mine.finish(s.owner(), true, seconds());
        SurfNet.DraftResult result = new SurfNet.DraftResult(!error, wrote, s.name(), revision, message);
        server.execute(() -> {
            ServerPlayer p = server.getPlayerList().getPlayer(s.owner());
            if (p == null) return;
            tell(p, result.message(), !result.ok());
            Platform.toPlayer(p, result);
        });
    }

    /** A save refused before it started: said in chat, and the dialog (or the self-test) hears it too. */
    private static void refuse(ServerPlayer p, String name, String message) {
        tell(p, message, true);
        Platform.toPlayer(p, new SurfNet.DraftResult(false, false, name.length() > SurfMap.MAX_NAME ? "" : name, "", message));
    }

    /** The self-test's: the player's minute starts over, so it can save twice in a row (/surf selftest drafts). */
    static void forgetBudget(ServerPlayer p) {
        budget.forget(p.getUUID());
    }

    private static synchronized ExecutorService jobs() {
        if (jobs == null) {
            jobs = Executors.newFixedThreadPool(SaveBudget.PER_SERVER, r -> {
                Thread t = new Thread(r, "mc-surf draft save");
                t.setDaemon(true);
                return t;
            });
        }
        return jobs;
    }

    /** A server starts: a .partial a crash left goes (no save runs yet). */
    public static void start(MinecraftServer server) {
        try {
            int n = store(server).reconcile();
            if (n > 0) SurfMod.LOG.info("Cleared {} unfinished map draft writes (.partial) from before", n);
        } catch (IOException e) {
            SurfMod.LOG.warn("Could not look for unfinished map draft writes: {}", e.toString());
        }
    }

    /**
     * The server stops: saves being written finish (a crash would leave only a .partial). Past the wait they carry on
     * with their own executor and budget; the next server run gets new ones, so they can't change its budget.
     */
    public static synchronized void stop() {
        if (jobs != null) {
            jobs.shutdown();
            try {
                if (!jobs.awaitTermination(STOP_WAIT_SECONDS, TimeUnit.SECONDS)) {
                    SurfMod.LOG.warn("Map draft saves still running at shutdown: {}", budget.running());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            jobs = null;
        }
        budget = new SaveBudget();
    }

    private static double seconds() {
        return System.nanoTime() / 1e9;
    }

    private static void tell(ServerPlayer p, String text, boolean refused) {
        p.sendSystemMessage(Component.literal(text).withStyle(refused ? ChatFormatting.RED : ChatFormatting.GRAY));
    }
}
