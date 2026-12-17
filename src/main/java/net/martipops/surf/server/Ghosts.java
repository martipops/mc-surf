package net.martipops.surf.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.Movement;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.replay.RunReplay;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.Level;

/**
 * Replay ghosts, driven by the server (/surf ghost): each saved run (.mcsr, core RunReplay) placed on the loaded map
 * and played by a glowing GhostEntity. The race is the player's: ghosts wait at their start-zone exit and set off
 * when the player leaves the start zone; entering it again puts them back.
 */
public final class Ghosts {
    /** Tags the ghosts, so a stale one never joins the world (the type isn't saved anyway; belt and braces). */
    public static final String TAG = SurfMod.ID + "_ghost";
    /** The replays folder, next to the maps: {@code <server>/mcsurf/replays}. */
    public static final String DIR = "replays";
    public static final String EXTENSION = RunReplay.EXTENSION;
    /**
     * The most real time one server tick moves a race's clock, in seconds: a lagging server (ticks further apart)
     * keeps the ghosts on time, as the player's run is; a stall beyond this (the game paused in single player, a
     * hang) doesn't throw them ahead.
     */
    private static final double MAX_TICK_SECONDS = 0.25;
    /** Server ticks in the start zone that arm the race (and put the ghosts back). */
    private static final int REARM_TICKS = 10;
    /** Seconds the "Ghost race" line stays up after the last ghost finished (then the action bar is the player's). */
    private static final double RACE_LINE_AFTER = 2;
    /**
     * Blocks per Hammer unit for the player's hull: the movement's own scale, whatever the course's placement scale
     * (1 for a map built in blocks, which would make the hull 16 blocks wide).
     */
    private static final double HULL_SCALE = 1 / net.martipops.surf.core.Physics.STANDARD_UNITS_PER_BLOCK;

    private record Ghost(String label, List<V3> path, int exit, int end, double runTime, GhostEntity body) {}

    /** A player's race, in one dimension: its ghosts are sent to that player only (GhostEntity.viewer). */
    private static final class Race {
        final UUID owner;
        final ResourceKey<Level> dim;
        final List<Ghost> ghosts = new ArrayList<>();
        final double scale;
        boolean ownerInStart, running;
        /** Started by /surf ghost go: the start zone no longer arms or starts it. */
        boolean manual;
        /** Made by autoRaces from saved runs (not /surf ghost): replaced when a better run is saved. */
        boolean auto;
        /** An automatic race a newer saved run has outdated: rebuilt once it isn't running (never mid-run). */
        boolean stale;
        int inStartTicks;
        long startTick;
        /** Seconds since the race started, in real time (the player's run is timed so), and when it last moved on. */
        double clock;
        long clockNanos;

        void start(long tick) {
            running = true;
            startTick = tick;
            clock = 0;
            clockNanos = System.nanoTime();
            java.util.Arrays.fill(announced, false);
        }

        /** The clock moved on to now: the real time since the last tick, at most MAX_TICK_SECONDS. */
        double advance() {
            long n = System.nanoTime();
            if (running) clock += Math.min((n - clockNanos) / 1e9, MAX_TICK_SECONDS);
            clockNanos = n;
            return running ? clock : 0;
        }
        final boolean[] announced;

        /** An automatic race's course as it was placed when the race was built (its ghosts' paths are placed by it). */
        Runs.Course course;

        Race(ServerPlayer owner, double scale, int count) {
            this.owner = owner.getUUID();
            this.dim = owner.level().dimension();
            this.scale = scale;
            this.announced = new boolean[count];
        }

        /** Running, and past the last ghost's finish by RACE_LINE_AFTER: nothing left to race. */
        boolean over() {
            return running && clock > ghosts.stream().mapToDouble(Ghost::runTime).max().orElse(0) + RACE_LINE_AFTER;
        }
    }

    /** Each player's race (one at a time), by player. */
    private static final Map<UUID, Race> races = new HashMap<>();
    /** The entities playing ghosts now (identity). */
    private static final Set<Entity> live = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    private Ghosts() {}

    public static Path dir(MinecraftServer server) {
        return SurfCommands.mapsDir(server).getParent().resolve(DIR);
    }

    /** The replay files in the folder, by name. */
    public static List<String> files(MinecraftServer server) {
        try (var s = Files.list(dir(server))) {
            return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(EXTENSION)).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** Starts a race for p against these replays on the loaded map; a message for the player. */
    public static Component play(ServerPlayer p, List<String> names) throws IOException {
        ServerLevel level = p.level();
        double[] place = ServerSurf.loadedPlace(level.dimension());
        if (place == null) return Component.literal("Load the replay's map first (/surf load <map>), so the ghost knows where it is.").withStyle(ChatFormatting.RED);
        V3 origin = new V3(place[0], place[1], place[2]);
        double scale = place[3];
        int turns = (int) place[ServerSurf.PLACE_TURNS];
        List<Zone> zones = ServerSurf.zones(level.dimension());
        stop(p.getUUID());
        Race race = new Race(p, scale, names.size());
        StringBuilder msg = new StringBuilder();
        try {
            loadAll(level, race, names, origin, scale, turns, zones, msg);
        } catch (IOException | RuntimeException e) {
            // All or nothing: the bodies spawned for the replays before the one that failed go too (no race holds
            // them, so nothing else would ever remove them).
            discard(race);
            throw e;
        }
        races.put(p.getUUID(), race);
        return Component.literal("Ghosts ready: " + msg + ". They go when you leave the start zone. /surf ghost stop removes them.");
    }

    /** Reads each replay and spawns its ghost into race (play's work; on a failure, the ghosts so far are in race). */
    private static void loadAll(ServerLevel level, Race race, List<String> names, V3 origin, double scale, int turns, List<Zone> zones,
        StringBuilder msg) throws IOException {
        UUID viewer = race.owner;
        for (String name : names) {
            Path f = dir(level.getServer()).resolve(name.endsWith(EXTENSION) ? name : name + EXTENSION).normalize();
            if (!f.startsWith(dir(level.getServer())) || !Files.isRegularFile(f)) throw new IOException("no replay " + name + " in " + dir(level.getServer()));
            RunReplay run = RunReplay.decode(Files.readAllBytes(f));
            Ghost g = ghost(level, viewer, run, run.header().playerName() + " " + RunTimer.format(run.header().runTime()), origin, scale, turns);
            race.ghosts.add(g);
            msg.insert(0, (msg.isEmpty() ? "" : ", ") + g.label);
        }
    }

    /** A ghost playing one of our own runs: one frame per physics step, so its exit and end are exact. */
    private static Ghost ghost(ServerLevel level, UUID viewer, RunReplay run, String label, V3 origin, double scale, int turns) {
        List<V3> path = new ArrayList<>(run.frames().size());
        for (RunReplay.Frame f : run.frames()) path.add(BspImport.Result.place(origin, scale, turns, f.x(), f.y(), f.z()));
        int exit = run.header().startFrame(), end = run.endFrame();
        return new Ghost(label, path, exit, end, run.header().runTime(), spawn(level, viewer, label, path.get(exit)));
    }

    // --- automatic races against saved runs ---

    /** Players who turned the automatic race off (/surf ghost auto off), until the server restarts. */
    private static final Set<UUID> autoOff = new java.util.HashSet<>();
    /** Dimension and map checked for this player with nothing to race (so the disk isn't read every tick). */
    private static final Map<UUID, String> nothingFor = new HashMap<>();

    public static void setAuto(ServerPlayer p, boolean on) {
        if (on) autoOff.remove(p.getUUID());
        else {
            autoOff.add(p.getUUID());
            Race race = races.get(p.getUUID());
            if (race != null && race.auto) stop(p.getUUID());
        }
    }

    /** The player changed style: their automatic race (another style's runs) goes, and the next one uses the new. */
    static void styleChanged(ServerPlayer p) {
        Race race = races.get(p.getUUID());
        if (race != null && race.auto) stop(p.getUUID());
        nothingFor.remove(p.getUUID());
    }

    /**
     * A run was saved here: the automatic races in this dimension rebuild with it next time their player stands in the
     * start zone. Not mid-run: a best saved as its ghosts play on would pull them out of a race being run, so a running
     * race is only marked, and goes once it's over or stopped (tick), or on R (reset).
     */
    static void runSaved(ServerLevel level) {
        for (Race race : List.copyOf(races.values())) {
            if (!race.auto || race.dim != level.dimension()) continue;
            if (race.running && !race.over()) race.stale = true;
            else stop(race.owner);
        }
        nothingFor.clear();
    }

    /**
     * The dimension's zones changed (placed, moved, removed): which saved runs start here changes with them. "Nothing
     * to race" verdicts are forgotten (a run from the moved start now counts), and the automatic races here rebuild
     * as after a saved run (their ghosts may wait at a start that's gone).
     */
    static void zonesChanged(ServerLevel level) {
        runSaved(level);
    }

    /**
     * R (SurfMod.onReset): the player is back at a start. Their race is armed at once, so leaving the start straight
     * away (a bhop start) starts the ghosts again, as standing there a moment would. An outdated automatic race (a
     * best saved since) is rebuilt here and now and armed with it: left to the next tick, it would go, and the player
     * be out of the start before a new one was built.
     */
    public static void reset(ServerPlayer p) {
        Race race = races.get(p.getUUID());
        if (race != null && race.manual) return;
        if (race == null || race.auto && race.stale) {
            // None yet (or outdated, or gone when its run was saved): built now, armed below. autoRace checks the start.
            if (race != null) stop(p.getUUID());
            race = autoOff.contains(p.getUUID()) || !ServerSurf.surfing(p) ? null : autoRace(p);
            if (race == null) return;
        }
        // Ghosts race the main course: R to a bonus start (or the spawn) leaves the race as it was.
        if (!touching(ServerSurf.zones(p.level().dimension()), new V3(p.getX(), p.getY(), p.getZ()), Zone.Kind.START)) return;
        arm(race);
    }

    private static void arm(Race race) {
        race.running = false;
        race.ownerInStart = true;
        race.inStartTicks = REARM_TICKS;
    }

    /**
     * Whether the player is racing as a surfer now: in a surf movement mode, and not watching (spectator), riding,
     * dead or flying (a build pause). The race goes on meanwhile, but neither the start zone nor the race line
     * count it, and the slot is the player's own anyway (one race a player).
     */
    static boolean racing(ServerPlayer p) {
        return ServerSurf.surfing(p) && !p.isSpectator() && !p.isPassenger() && p.isAlive() && !p.getAbilities().flying;
    }

    /**
     * A surfing player in the start zone of a loaded map, with no race of their own, races their best run on this map
     * and the map's fastest (if someone else's), as soon as they're saved.
     */
    private static void autoRaces(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (races.containsKey(p.getUUID()) || autoOff.contains(p.getUUID()) || !racing(p)) continue;
            autoRace(p);
        }
    }

    /** Builds p's automatic race if they're in the start zone with runs to race; null if not. */
    private static Race autoRace(ServerPlayer p) {
        ServerLevel level = p.level();
        MinecraftServer server = level.getServer();
        Runs.Course course = Runs.course(level.dimension());
        if (course == null) return null;
        Style style = ServerSurf.style(p);
        String key = level.dimension().identifier() + " " + course.key() + " " + style.id;
        if (key.equals(nothingFor.get(p.getUUID()))) return null;
        double scale = course.scale();
        if (!touching(ServerSurf.zones(level.dimension()), new V3(p.getX(), p.getY(), p.getZ()), Zone.Kind.START)) return null;
        RunReplay mine = Runs.best(server, course.key(), p.getUUID(), style), top = Runs.fastest(server, course.key(), style);
        // Runs from a start zone that has since moved would wait at the old start, out of sight: not raced.
        List<Zone> zones = ServerSurf.zones(level.dimension());
        if (mine != null && !Runs.startsHere(mine, course, zones)) mine = null;
        if (top != null && !Runs.startsHere(top, course, zones)) top = null;
        if (mine == null && top == null) {
            nothingFor.put(p.getUUID(), key);
            return null;
        }
        V3 origin = course.origin();
        Race race = new Race(p, scale, 2);
        race.auto = true;
        race.course = course;
        int turns = course.turns();
        UUID me = p.getUUID();
        if (mine != null) race.ghosts.add(ghost(level, me, mine, "PB " + RunTimer.format(mine.header().runTime()), origin, scale, turns));
        if (top != null && !top.header().player().equals(me)) {
            race.ghosts.add(ghost(level, me, top, "Record " + top.header().playerName() + " " + RunTimer.format(top.header().runTime()), origin,
                scale, turns));
        }
        races.put(me, race);
        SurfMod.LOG.info("Ghost race built for {}: {}", p.getName().getString(), race.ghosts.stream()
            .map(g -> g.label + " at " + str(g.path.get(g.exit))).toList());
        return race;
    }

    /** Whether two courses are the same one placed the same way (null, no course, only matches null). */
    private static boolean samePlace(Runs.Course a, Runs.Course b) {
        if (a == null || b == null) return a == b;
        return a.key().equals(b.key()) && a.origin().x == b.origin().x && a.origin().y == b.origin().y && a.origin().z == b.origin().z
            && a.scale() == b.scale() && a.turns() == b.turns();
    }

    /** A ghost body sent to viewer only (each player sees their own race). */
    private static GhostEntity spawn(ServerLevel level, UUID viewer, String label, V3 at) {
        GhostEntity m = SurfMod.GHOST.get().create(level, EntitySpawnReason.COMMAND);
        if (m == null) throw new IllegalStateException("can't make a ghost");
        m.viewer = viewer;
        m.addTag(TAG);
        m.setGlowingTag(true);
        m.setCustomName(Component.literal(label));
        m.setCustomNameVisible(true);
        m.snapTo(at.x, at.y, at.z, 0, 0);
        live.add(m);
        level.addFreshEntity(m);
        return m;
    }

    /**
     * Whether the hull at feet touches a zone of this kind timing the main track (Tracks.timing: its owner's): ghosts
     * race the main course, so a bonus start, or a built start on a map's Main (inert there), neither arms one nor
     * marks a run's start.
     */
    static boolean touching(List<Zone> zones, V3 feet, Zone.Kind kind) {
        V3 lo = feet.add(Movement.HULL_MINS.mul(HULL_SCALE)), hi = feet.add(Movement.HULL_MAXS.mul(HULL_SCALE));
        for (Zone z : net.martipops.surf.core.Tracks.timed(zones, Zone.MAIN)) {
            if (z.kind() == kind && z.touches(lo.x, lo.y, lo.z, hi.x, hi.y, hi.z)) return true;
        }
        return false;
    }

    /** Once per server tick. */
    public static void tick(MinecraftServer server) {
        autoRaces(server);
        if (races.isEmpty()) return;
        long now = server.getTickCount();
        for (Race race : List.copyOf(races.values())) {
            ServerPlayer owner = server.getPlayerList().getPlayer(race.owner);
            if (owner == null || owner.level().dimension() != race.dim) {
                stop(race.owner);
                continue;
            }
            ServerLevel level = owner.level();
            // An automatic race goes when its owner leaves surf movement or turns them off; and, if outdated, once it
            // isn't running or is over (rebuilt in the start, as on R).
            if (race.auto && (!ServerSurf.surfing(owner) || autoOff.contains(race.owner) || race.stale && (!race.running || race.over()))) {
                stop(race.owner);
                continue;
            }
            // A ghost's body is never saved: its chunk unloading drops it, and a race would go on with nothing to
            // show (armed and started, but no ghost). An automatic one is stopped, so the next visit to the start
            // zone builds it again with new bodies.
            if (race.auto && race.ghosts.stream().anyMatch(gh -> gh.body.isRemoved())) {
                SurfMod.LOG.info("Ghost race dropped: a ghost was unloaded; it's rebuilt in the start zone");
                stop(race.owner);
                continue;
            }
            // Its ghosts run where the course was when it was built: a map loaded again elsewhere (or another course)
            // would leave them racing at the old place, out of sight. Dropped, so the start zone builds it again here.
            if (race.auto && !samePlace(race.course, Runs.course(level.dimension()))) {
                SurfMod.LOG.info("Ghost race dropped: the course moved or changed; it's rebuilt in the start zone");
                stop(race.owner);
                continue;
            }
            V3 feet = new V3(owner.getX(), owner.getY(), owner.getZ());
            // Only a surfer's start counts: a spectator's camera or a build pause's flight through the start neither
            // arms nor starts the race.
            boolean surfer = racing(owner);
            // A detour (spectator, riding, dead, flying) takes the arm away: back as a surfer outside the start, that's
            // no exit from it (the run's timer was reset meanwhile), and the race only starts after the next arming.
            if (!surfer && race.ownerInStart) {
                race.ownerInStart = false;
                SurfMod.LOG.info("Ghost race disarmed: {} left surf movement in the start zone", owner.getName().getString());
            }
            boolean inStart = !race.manual && surfer && touching(ServerSurf.zones(level.dimension()), feet, Zone.Kind.START);
            race.inStartTicks = inStart ? race.inStartTicks + 1 : 0;
            // Armed by standing in the start zone a moment (a graze mid-race doesn't wipe it); off on leaving.
            if (race.inStartTicks == REARM_TICKS) {
                race.running = false;
                race.ownerInStart = true;
                SurfMod.LOG.info("Ghost race armed: {} in the start zone at {}", owner.getName().getString(), str(feet));
            } else if (!inStart && race.ownerInStart && surfer) {
                race.ownerInStart = false;
                race.start(now);
                SurfMod.LOG.info("Ghost race started: {} left the start zone at {}", owner.getName().getString(), str(feet));
            }
            double t = race.advance();
            for (int i = 0; i < race.ghosts.size(); i++) {
                Ghost g = race.ghosts.get(i);
                // Paced over [exit, end] to take runTime; after the end it plays on at the same rate, then stays.
                double rate = (g.end - g.exit) / Math.max(g.runTime, 1e-3);
                double f = Math.min(g.exit + t * rate, g.path.size() - 1);
                int a = (int) Math.floor(f);
                int b = Math.min(a + 1, g.path.size() - 1);
                V3 pa = g.path.get(a), pb = g.path.get(b);
                double k = f - a;
                V3 at = pa.add(pb.sub(pa).mul(k));
                V3 look = g.path.get(Math.min(a + 2, g.path.size() - 1)).sub(g.path.get(Math.max(a - 2, 0)));
                float yaw = look.x * look.x + look.z * look.z > 1e-8 ? (float) Math.toDegrees(Math.atan2(-look.x, look.z)) : g.body.getYRot();
                if (g.body.isRemoved()) continue;
                g.body.snapTo(at.x, at.y, at.z, yaw, 0);
                if (race.running && !race.announced[i] && t >= g.runTime) {
                    race.announced[i] = true;
                    // Not told in chat any more: the ghost is in sight, and its time is on the board and its tag.
                    SurfMod.LOG.debug("Ghost {} finished for {}", g.label, owner.getName().getString());
                }
            }
            // The race line while there's a ghost to race (and a moment after the last finished), only: sent each tick,
            // it would otherwise hold the action bar (checkpoint splits, practice and pause notes) for good.
            double last = race.ghosts.stream().mapToDouble(Ghost::runTime).max().orElse(0);
            if (race.running && t <= last + RACE_LINE_AFTER && (race.manual || surfer)) {
                owner.sendOverlayMessage(Component.literal("Ghost race " + RunTimer.format(t)));
            }
        }
    }

    /**
     * Starts p's ghosts now, whatever the start zone says (to watch or film them: a spectator's camera would arm and
     * start the race wherever it flies). False if they have none.
     */
    public static boolean go(ServerPlayer p) {
        Race race = races.get(p.getUUID());
        if (race == null) return false;
        race.manual = true;
        race.ownerInStart = false;
        race.start(p.level().getServer().getTickCount());
        return true;
    }

    /** For the self-test: seconds on this player's race clock, or -1 (no race, or not running). */
    public static double raceClock(UUID player) {
        Race race = races.get(player);
        return race == null || !race.running ? -1 : race.clock;
    }

    private static String str(V3 v) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    /** For the self-test: whether this player's race is armed (waiting for them to leave the start). */
    public static boolean raceArmed(UUID player) {
        Race race = races.get(player);
        return race != null && race.ownerInStart;
    }

    /** For the self-test: the server tick this player's race last started at, or -1 (no race, or not running). */
    public static long raceStart(UUID player) {
        Race race = races.get(player);
        return race == null || !race.running ? -1 : race.startTick;
    }

    /** Removes every race in this dimension (the course went: cleared, unloaded, another loaded). */
    public static void stop(ServerLevel level) {
        for (Race race : List.copyOf(races.values())) if (race.dim == level.dimension()) stop(race.owner);
    }

    /** Removes this player's race. */
    public static void stop(UUID player) {
        Race race = races.remove(player);
        if (race != null) discard(race);
    }

    /** Removes a race's ghost bodies from the world. */
    private static void discard(Race race) {
        for (Ghost g : race.ghosts) {
            live.remove(g.body);
            g.body.discard();
        }
    }

    public static void clear() {
        races.clear();
        live.clear();
        nothingFor.clear();
    }

    /** A tagged ghost that isn't a live ghost (loaded back from disk) doesn't join the world. */
    public static boolean stale(Entity e) {
        return e.entityTags().contains(TAG) && !live.contains(e);
    }
}
