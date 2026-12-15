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
    /** Server ticks per second. */
    private static final double SERVER_TPS = 20;
    /** Server ticks in the start zone that arm the race (and put the ghosts back). */
    private static final int REARM_TICKS = 10;

    private record Ghost(String label, List<V3> path, int exit, int end, double runTime, GhostEntity body) {}

    /** A race in one dimension, for one player. */
    private static final class Race {
        final UUID owner;
        final List<Ghost> ghosts = new ArrayList<>();
        final double scale;
        boolean ownerInStart, running;
        /** Started by /surf ghost go: the start zone no longer arms or starts it. */
        boolean manual;
        /** Made by autoRaces from saved runs (not /surf ghost): replaced when a better run is saved. */
        boolean auto;
        int inStartTicks;
        long startTick;
        final boolean[] announced;

        /** An automatic race's course as it was placed when the race was built (its ghosts' paths are placed by it). */
        Runs.Course course;

        Race(UUID owner, double scale, int count) {
            this.owner = owner;
            this.scale = scale;
            this.announced = new boolean[count];
        }
    }

    private static final Map<ResourceKey<Level>, Race> races = new HashMap<>();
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
        stop(level);
        Race race = new Race(p.getUUID(), scale, names.size());
        StringBuilder msg = new StringBuilder();
        for (String name : names) {
            Path f = dir(level.getServer()).resolve(name.endsWith(EXTENSION) ? name : name + EXTENSION).normalize();
            if (!f.startsWith(dir(level.getServer())) || !Files.isRegularFile(f)) throw new IOException("no replay " + name + " in " + dir(level.getServer()));
            RunReplay run = RunReplay.decode(Files.readAllBytes(f));
            Ghost g = ghost(level, run, run.header().playerName() + " " + RunTimer.format(run.header().runTime()), origin, scale, turns);
            race.ghosts.add(g);
            msg.insert(0, (msg.isEmpty() ? "" : ", ") + g.label);
        }
        races.put(level.dimension(), race);
        return Component.literal("Ghosts ready: " + msg + ". They go when you leave the start zone. /surf ghost stop removes them.");
    }

    /** A ghost playing one of our own runs: one frame per physics step, so its exit and end are exact. */
    private static Ghost ghost(ServerLevel level, RunReplay run, String label, V3 origin, double scale, int turns) {
        List<V3> path = new ArrayList<>(run.frames().size());
        for (RunReplay.Frame f : run.frames()) path.add(BspImport.Result.place(origin, scale, turns, f.x(), f.y(), f.z()));
        int exit = run.header().startFrame(), end = run.endFrame();
        return new Ghost(label, path, exit, end, run.header().runTime(), spawn(level, label, path.get(exit)));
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
            Race race = races.get(p.level().dimension());
            if (race != null && race.auto && race.owner.equals(p.getUUID())) stop(p.level());
        }
    }

    /** The player changed style: their automatic race (another style's runs) goes, and the next one uses the new. */
    static void styleChanged(ServerPlayer p) {
        Race race = races.get(p.level().dimension());
        if (race != null && race.auto && race.owner.equals(p.getUUID())) stop(p.level());
        nothingFor.remove(p.getUUID());
    }

    /** A run was saved here: an automatic race rebuilds with it next time someone stands in the start zone. */
    static void runSaved(ServerLevel level) {
        Race race = races.get(level.dimension());
        if (race != null && race.auto) stop(level);
        nothingFor.clear();
    }

    /**
     * A surfing player in the start zone of a loaded map, with no race here, races their best run on this map and the
     * map's fastest (if someone else's), as soon as they're saved.
     */
    private static void autoRaces(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            ServerLevel level = p.level();
            if (races.containsKey(level.dimension()) || autoOff.contains(p.getUUID()) || !ServerSurf.surfing(p)) continue;
            Runs.Course course = Runs.course(level.dimension());
            if (course == null) continue;
            Style style = ServerSurf.style(p);
            String key = level.dimension().identifier() + " " + course.key() + " " + style.id;
            if (key.equals(nothingFor.get(p.getUUID()))) continue;
            double scale = course.scale();
            if (!touching(ServerSurf.zones(level.dimension()), new V3(p.getX(), p.getY(), p.getZ()), scale, Zone.Kind.START)) continue;
            RunReplay mine = Runs.best(server, course.key(), p.getUUID(), style), top = Runs.fastest(server, course.key(), style);
            // Runs from a start zone that has since moved would wait at the old start, out of sight: not raced.
            List<Zone> zones = ServerSurf.zones(level.dimension());
            if (mine != null && !Runs.startsHere(mine, course, zones)) mine = null;
            if (top != null && !Runs.startsHere(top, course, zones)) top = null;
            if (mine == null && top == null) {
                nothingFor.put(p.getUUID(), key);
                continue;
            }
            V3 origin = course.origin();
            Race race = new Race(p.getUUID(), scale, 2);
            race.auto = true;
            race.course = course;
            int turns = course.turns();
            if (mine != null) race.ghosts.add(ghost(level, mine, "PB " + RunTimer.format(mine.header().runTime()), origin, scale, turns));
            if (top != null && !top.header().player().equals(p.getUUID())) {
                race.ghosts.add(ghost(level, top, "Record " + top.header().playerName() + " " + RunTimer.format(top.header().runTime()), origin, scale,
                    turns));
            }
            races.put(level.dimension(), race);
            SurfMod.LOG.info("Ghost race built for {}: {}", p.getName().getString(), race.ghosts.stream()
                .map(g -> g.label + " at " + str(g.path.get(g.exit))).toList());
        }
    }

    /** Whether two courses are the same one placed the same way (null, no course, only matches null). */
    private static boolean samePlace(Runs.Course a, Runs.Course b) {
        if (a == null || b == null) return a == b;
        return a.key().equals(b.key()) && a.origin().x == b.origin().x && a.origin().y == b.origin().y && a.origin().z == b.origin().z
            && a.scale() == b.scale() && a.turns() == b.turns();
    }

    private static GhostEntity spawn(ServerLevel level, String label, V3 at) {
        GhostEntity m = SurfMod.GHOST.get().create(level, EntitySpawnReason.COMMAND);
        if (m == null) throw new IllegalStateException("can't make a ghost");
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
    static boolean touching(List<Zone> zones, V3 feet, double scale, Zone.Kind kind) {
        V3 lo = feet.add(Movement.HULL_MINS.mul(scale)), hi = feet.add(Movement.HULL_MAXS.mul(scale));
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
        for (ServerLevel level : server.getAllLevels()) {
            Race race = races.get(level.dimension());
            if (race == null) continue;
            ServerPlayer owner = server.getPlayerList().getPlayer(race.owner);
            if (owner == null || owner.level() != level) {
                stop(level);
                continue;
            }
            // A ghost's body is never saved: its chunk unloading drops it, and a race would go on with nothing to
            // show (armed and started, but no ghost). An automatic one is stopped, so the next visit to the start
            // zone builds it again with new bodies.
            if (race.auto && race.ghosts.stream().anyMatch(gh -> gh.body.isRemoved())) {
                SurfMod.LOG.info("Ghost race dropped: a ghost was unloaded; it's rebuilt in the start zone");
                stop(level);
                continue;
            }
            // Its ghosts run where the course was when it was built: a map loaded again elsewhere (or another course)
            // would leave them racing at the old place, out of sight. Dropped, so the start zone builds it again here.
            if (race.auto && !samePlace(race.course, Runs.course(level.dimension()))) {
                SurfMod.LOG.info("Ghost race dropped: the course moved or changed; it's rebuilt in the start zone");
                stop(level);
                continue;
            }
            V3 feet = new V3(owner.getX(), owner.getY(), owner.getZ());
            boolean inStart = !race.manual && touching(ServerSurf.zones(level.dimension()), feet, race.scale, Zone.Kind.START);
            race.inStartTicks = inStart ? race.inStartTicks + 1 : 0;
            // Armed by standing in the start zone a moment (a graze mid-race doesn't wipe it); off on leaving.
            if (race.inStartTicks == REARM_TICKS) {
                race.running = false;
                race.ownerInStart = true;
                SurfMod.LOG.info("Ghost race armed: {} in the start zone at {}", owner.getName().getString(), str(feet));
            } else if (!inStart && race.ownerInStart) {
                race.ownerInStart = false;
                race.running = true;
                race.startTick = now;
                java.util.Arrays.fill(race.announced, false);
                SurfMod.LOG.info("Ghost race started: {} left the start zone at {}", owner.getName().getString(), str(feet));
            }
            double t = race.running ? (now - race.startTick) / SERVER_TPS : 0;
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
                    owner.sendSystemMessage(Component.literal("Ghost " + g.label + " finished").withStyle(ChatFormatting.GRAY));
                }
            }
            if (race.running) {
                owner.sendOverlayMessage(Component.literal("Ghost race " + RunTimer.format(t)));
            }
        }
    }

    /**
     * Starts this dimension's ghosts now, whatever the start zone says (to watch or film them: a spectator's camera
     * would arm and start the race wherever it flies). False if there are none.
     */
    public static boolean go(ServerLevel level) {
        Race race = races.get(level.dimension());
        if (race == null) return false;
        race.manual = true;
        race.ownerInStart = false;
        race.running = true;
        race.startTick = level.getServer().getTickCount();
        java.util.Arrays.fill(race.announced, false);
        return true;
    }

    private static String str(V3 v) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    /** Removes this dimension's ghosts. */
    public static void stop(ServerLevel level) {
        Race race = races.remove(level.dimension());
        if (race == null) return;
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
