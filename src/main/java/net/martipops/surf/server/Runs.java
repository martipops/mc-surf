package net.martipops.surf.server;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import net.martipops.surf.SurfMode;
import java.util.Map;
import java.util.UUID;
import net.martipops.surf.SurfMod;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.replay.RunReplay;
import net.martipops.surf.net.SurfNet;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * Runs recorded in Minecraft (docs/replays.md): after a finish the client uploads its recording, and a personal best
 * is kept per player and map as {@code <server>/mcsurf/replays/runs/<map>/<player uuid>.mcsr}, in the map's Source
 * units. Ghosts races the player against it (and the map's fastest run) automatically.
 */
public final class Runs {
    public static final String RUNS_DIR = "runs";
    private static final String PARTIAL = ".partial";

    /**
     * Runs on a course built in the dimension are kept as built-<dimension>~r<revision> (core/CourseRevision: its
     * layout), so a course rebuilt is a course of its own: its board, runs and ghosts start afresh, and the old
     * layout's are there again if it's built again. '~' is in no dimension's name.
     */
    private static final String BUILT = net.martipops.surf.core.CourseNames.BUILT_PREFIX;
    /** A built course's positions are stored as Source units at this scale from the world origin (the import default). */
    private static final double BUILT_UNITS_PER_BLOCK = 40;

    /**
     * Where a dimension's runs are kept (key: the map file, or built-<dimension>) and how their Source-unit positions
     * map onto the world.
     */
    /**
     * A course: its key, where it sits, and whether it was built here. practice: a saved map's (format 2), whose runs
     * don't go on a board until they collide with the map alone (plan I1, M2b).
     */
    public record Course(String key, V3 origin, double scale, int turns, boolean built, boolean practice) {}

    private static final float QUARTER_TURN_DEGREES = 90;

    /** The main track's course here (course(dim, MAIN)): the one the HUD's board, ghosts and kept runs are of. */
    public static Course course(ResourceKey<Level> dim) {
        return course(dim, Zone.MAIN);
    }

    /**
     * The course a run on this track is of, by the group that times the track (Tracks.owner, as the client's timer and
     * the run check go by). The loaded map's, if the track is the map's; a built one (built-<dimension>~r<revision>) if
     * it's the builder's with a start and end of its own, beside a map or not, or an import's that isn't the loaded map;
     * else the loaded map's (a map with no zones of its own), else, on the main track, a course built here with a start
     * and an end on any track; else null.
     */
    public static Course course(ResourceKey<Level> dim, int track) {
        String map = ServerSurf.loadedMap(dim);
        // The decision is core/CourseRoute's (tested there, stops part way through a save included). A track timed by
        // a saved map's zones is that map's, practice, whatever the world's record of what's loaded says.
        var r = net.martipops.surf.core.CourseRoute.route(ServerSurf.zones(dim), track, map, ServerSurf.loadedGroup(dim), ServerSurf.loadedMarker(dim));
        return switch (r.kind()) {
            case SAVED -> {
                Course loaded = r.loaded() ? mapCourse(dim, map) : null;
                // The record doesn't agree: a course of the zones' own, placed nowhere (a run on it may not verify).
                yield loaded != null ? loaded : new Course(r.course(), V3.ZERO, 1, 0, false, true);
            }
            case MAP -> mapCourse(dim, map);
            case BUILT -> builtCourse(dim);
            case NONE -> null;
        };
    }

    private static Course builtCourse(ResourceKey<Level> dim) {
        return new Course(builtKey(dim), V3.ZERO, 1 / BUILT_UNITS_PER_BLOCK, 0, true, false);
    }

    private static Course mapCourse(ResourceKey<Level> dim, String map) {
        double[] place = ServerSurf.loadedPlace(dim);
        // A saved map's course is its name and revision; one that can't be told (UNKNOWN) keeps the file name, and like a
        // saved map is practice: it fails closed, never onto a board it may not belong on.
        var kind = ServerSurf.loadedKind(dim);
        String key = kind == net.martipops.surf.core.LoadedCourse.Kind.SAVED ? ServerSurf.savedCourse(dim) : map;
        return place == null ? null
            : new Course(key, new V3(place[0], place[1], place[2]), place[3], (int) place[ServerSurf.PLACE_TURNS], false,
                kind != net.martipops.surf.core.LoadedCourse.Kind.LEGACY);
    }

    /** The name every built course of the dimension starts with: built-<namespace>_<path>. */
    static String builtName(ResourceKey<Level> dim) {
        return BUILT + dim.identifier().getNamespace() + "_" + dim.identifier().getPath().replace('/', '_');
    }

    /** A built revision worked out: after this many course edits, with this map group loaded (null: none). */
    private record Revision(long edits, Integer mapGroup, String key) {}

    private static final Map<ResourceKey<Level>, Revision> revisions = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The built course's key here now: its name and the revision of everything a run in the dimension can meet: every
     * brush and zone, a loaded map's too (a built bonus may ride the map's ramps, and another map loaded changes them),
     * and the world's blocks near the built course (ServerSurf.courseBlocks). Worked out again after a course edit (on
     * the server thread; the singleplayer self-test, reading from the client's, gets the last one).
     */
    static String builtKey(ResourceKey<Level> dim) {
        long edits = ServerSurf.edits(dim);
        Integer group = ServerSurf.loadedGroup(dim);
        Revision r = revisions.get(dim);
        boolean current = r != null && r.edits() == edits && java.util.Objects.equals(r.mapGroup(), group);
        if (r != null && (current || !ServerSurf.onServerThread())) return r.key();
        // The brushes and zones' part only when one of them changed: a block changed by the course is one more mix.
        long geometry = ServerSurf.geometryEdits(dim);
        Layout l = layouts.get(dim);
        if (l == null || l.geometryEdits() != geometry) {
            l = new Layout(geometry, net.martipops.surf.core.CourseRevision.layout(ServerSurf.brushes(dim).all(), ServerSurf.zones(dim)));
            layouts.put(dim, l);
        }
        String key = net.martipops.surf.core.CourseNames.built(builtName(dim),
            net.martipops.surf.core.CourseRevision.name(l.hash(), ServerSurf.courseBlocks(dim)));
        revisions.put(dim, new Revision(edits, group, key));
        return key;
    }

    /** A layout's hash (CourseRevision.layout), after this many brush and zone edits. One per dimension. */
    private record Layout(long geometryEdits, long hash) {}

    private static final Map<ResourceKey<Level>, Layout> layouts = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Whether a board or runs folder name is one of this dimension's built courses' revisions: built-<dim>~r<revision>,
     * then a bonus (~bonusN) or physics tag (@tag) or nothing. Exactly that: a map can't be named so (MapFolder.
     * refusedName), and boards kept from before revisions (plain built-<dim>) are left alone, see legacy.
     */
    static boolean isBuilt(ResourceKey<Level> dim, String name) {
        return net.martipops.surf.core.CourseNames.isBuilt(builtName(dim), name);
    }

    /**
     * Whether a board or runs folder name is a built course's from before revisions (built-<dim>, its bonuses and
     * tags): the layout it was set on can't be told, so it's never any revision's; kept on disk, never cleared, and
     * named in the log at start (docs/replays.md: recovering it).
     */
    static boolean legacy(String name) {
        return net.martipops.surf.core.CourseNames.legacy(name);
    }

    /**
     * Whether a saved run left from the course's start zone as it is now: its last frame in the start zone or its
     * first out of it touches a start zone. One saved before the zone moved (an edited course, or the self-test's
     * ramp built somewhere else) didn't: racing its ghost would wait at the old start, out of sight.
     */
    public static boolean startsHere(RunReplay r, Course c, List<Zone> zones) {
        int n = r.frames().size(), exit = Math.min(r.header().startFrame(), n - 1);
        for (int i = Math.max(0, exit - 1); i <= exit && i >= 0; i++) {
            RunReplay.Frame fr = r.frames().get(i);
            if (Ghosts.touching(zones, BspImport.Result.place(c.origin(), c.scale(), c.turns(), fr.x(), fr.y(), fr.z()), Zone.Kind.START)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Everything in the dimension was cleared (/surf clear): its built courses' runs and times go with it, every
     * revision's (and those kept before revisions were).
     */
    public static void courseCleared(ServerLevel level) {
        MinecraftServer server = level.getServer();
        Path root = Ghosts.dir(server).resolve(RUNS_DIR);
        if (Files.isDirectory(root)) {
            try (var dirs = Files.list(root)) {
                for (Path d : dirs.filter(x -> isBuilt(level.dimension(), x.getFileName().toString())).toList()) {
                    try (var s = Files.walk(d)) {
                        for (Path f : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
                    }
                }
            } catch (IOException e) {
                SurfMod.LOG.warn("Can't remove the built course's runs in {}: {}", root, e.toString());
            }
        }
        Times.clearCourses(server, name -> isBuilt(level.dimension(), name));
    }

    /**
     * A finish the server accepted, waiting for its recording. onVerified: what to do once the recording reproduces
     * (RunVerify), false if the finish isn't counted after all (then its recording isn't kept), asked at askedAt
     * (seconds); null when no verification is wanted (the server's checks are off).
     * track: main or a bonus. physicsTag: what the run was set with; a tag other than the standard is verified with
     * the physics it names. Only a standard main-course recording is kept (ghosts race from the main start, with the
     * standard physics).
     */
    private record Finish(ResourceKey<Level> dim, Course course, long ticks, double tickRate, Style style, int track, String physicsTag,
                          java.util.function.BooleanSupplier onVerified, double askedAt, boolean bhop, net.martipops.surf.core.RunPin pin) {
        boolean standard() {
            return physicsTag == null || rules().board(physicsTag, bhop).isEmpty();
        }

        /** The rules the run is held to: those in force when it left its start (its pin), else the server's now. */
        net.martipops.surf.core.Rules rules() {
            return pin != null ? pin.rules() : ServerRules.get();
        }
    }

    /** How long a verified finish waits for its recording, seconds (the client sends it right after the finish). */
    public static final double RECORDING_WAIT = 10;
    private static final double NANOS_PER_SECOND = 1e9;

    private static final Map<UUID, Finish> finishes = new HashMap<>();
    private static final Map<UUID, ByteArrayOutputStream> uploads = new HashMap<>();
    private static final Map<UUID, Integer> nextPart = new HashMap<>();
    /** A whole recording that came before its finish was accepted (the server's check can take a tick or more). */
    private static final Map<UUID, Held> held = new HashMap<>();
    private record Held(RunReplay run, double at) {}
    /** Players told what a saved replay does (once a server run). */
    private static final java.util.Set<UUID> replayTold = new java.util.HashSet<>();
    /** A recording no finish claims is dropped after this long, seconds; so is an upload whose parts stop coming. */
    public static final double HELD_WAIT = RECORDING_WAIT, UPLOAD_WAIT = 30;
    /** When each player's upload in progress started (its first part). */
    private static final Map<UUID, Double> uploadStarted = new HashMap<>();
    /** Uploads are decoded here, one at a time, off the server thread; at most MAX_DECODES wait. */
    private static final java.util.concurrent.ExecutorService decoder = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcsurf-run-upload");
        t.setDaemon(true);
        return t;
    });
    private static final int MAX_DECODES = 8;
    private static final java.util.concurrent.atomic.AtomicInteger decodesWaiting = new java.util.concurrent.atomic.AtomicInteger();
    /** Each player's newest whole upload (older ones in the queue are skipped). */
    /** Which decode still counts for each player (a refusal, a timeout or a newer upload ends one's). */
    private static final net.martipops.surf.core.replay.UploadTickets tickets = new net.martipops.surf.core.replay.UploadTickets();
    /** Map file name to its SHA-1, read once. */
    private static final Map<String, String> mapSha1 = new HashMap<>();

    private Runs() {}

    /** The map's folder of runs ("surf_utopia_v3.bsp" keeps them in runs/surf_utopia_v3). */
    public static Path dir(MinecraftServer server, String mapFile) {
        return Ghosts.dir(server).resolve(RUNS_DIR).resolve(MapFolder.shortName(mapFile.toLowerCase(Locale.ROOT)));
    }

    /**
     * A finish was accepted (ServerSurf.finished) on track (main or a bonus) with physicsTag (null: the standard):
     * its recording comes next, kept if it's a standard main-course personal best. With onVerified, the recording
     * must first reproduce under the run's physics (RunVerify), and only then does onVerified run (the time goes on
     * the board). A recording that doesn't, or none within RECORDING_WAIT, refuses the finish. Returns false if
     * there's no course here to keep runs for. pin: the run as it left its start (ServerSurf.pinRun), or null: it's
     * verified against the pin's world and rules, not what the dimension holds by the time the recording arrives.
     */
    static boolean finished(ServerPlayer p, long ticks, double tickRate, Style style, int track, String physicsTag,
                            net.martipops.surf.core.RunPin pin, java.util.function.BooleanSupplier onVerified) {
        Course c = course(p.level().dimension(), track);
        if (c == null) return false;
        Finish f = new Finish(p.level().dimension(), c, ticks, tickRate, style, track, physicsTag, onVerified,
            System.nanoTime() / NANOS_PER_SECOND, ServerSurf.mode(p) == SurfMode.BHOP, pin);
        Held early = held.remove(p.getUUID());
        if (early != null && matches(early.run(), f)) {
            complete(p, f, early.run());
            return true;
        }
        finishes.put(p.getUUID(), f);
        return true;
    }

    /** A finish and its recording together: verified if asked, then kept if a personal best. */
    private static void complete(ServerPlayer p, Finish f, RunReplay run) {
        if (f.onVerified() != null) {
            long started = System.nanoTime();
            String why = verify(p, f, run);
            countVerify(System.nanoTime() - started);
            if (why != null) {
                refuse(p, f, why);
                return;
            }
            // Not counted after all (the course changed during the run): nor kept.
            if (!f.onVerified().getAsBoolean()) return;
        }
        // A load test bot's run is never kept (Bots).
        if (f.track() != Zone.MAIN || !f.standard() || Bots.is(p)) return;
        try {
            save(p, f, run);
        } catch (IOException e) {
            SurfMod.LOG.warn("Run recording from {} not kept: {}", p.getName().getString(), e.getMessage());
        }
    }

    /**
     * Why the recording doesn't reproduce under the run's physics (the server's standard, or what a custom tag
     * names, at its scale), or null if it does.
     */
    private static String verify(ServerPlayer p, Finish f, RunReplay run) {
        if (p.level().dimension() != f.dim()) return "you left the map before your recording arrived";
        // Older movement code moves differently over the same seams: never hold it to this code, nor pass it as this.
        int movement = net.martipops.surf.core.Physics.movement(f.physicsTag());
        if (movement != net.martipops.surf.core.Physics.MOVEMENT) {
            return "your mc-surf moves with other movement code (version " + movement + ", this server's is "
                + net.martipops.surf.core.Physics.MOVEMENT + "): update it to set times here";
        }
        long started = System.nanoTime();
        SurfMode mode = f.bhop() ? SurfMode.BHOP : SurfMode.SURF;
        net.martipops.surf.core.MoveConfig cfg;
        double scale;
        if (f.standard()) {
            cfg = f.rules().standard().apply(mode.defaults(), f.bhop());
            scale = 1 / net.martipops.surf.core.Physics.STANDARD_UNITS_PER_BLOCK;
        } else {
            net.martipops.surf.core.Physics named = net.martipops.surf.core.Physics.parse(f.physicsTag());
            if (named == null) return "your physics tag isn't one the server can read";
            // The tag rounds the tick rate to two decimals: the run's own is that, exactly.
            if (Math.abs(named.tickRate() - f.tickRate()) > net.martipops.surf.core.Physics.TAG_ROUNDING) {
                return "your physics tag doesn't match your run's tick rate";
            }
            cfg = named.apply(mode.defaults(), f.bhop());
            cfg.tickRate = f.tickRate();
            cfg.cssRampbugs = net.martipops.surf.core.Physics.cssRampbugs(f.physicsTag());
            scale = 1 / net.martipops.surf.core.Physics.unitsPerBlock(f.physicsTag());
        }
        // A saved map's track: the isolated world as the run's start found it (its pin), whatever the dimension holds now.
        net.martipops.surf.core.RunPin pin = f.pin();
        net.martipops.surf.core.CourseWorld world = pin != null && pin.world() != null && pin.track() == f.track() ? pin.world()
            : world(p, f.dim(), f.track());
        net.martipops.surf.core.replay.RunVerify.Result r;
        try {
            r = net.martipops.surf.core.replay.RunVerify.verify(run.frames(), run.header().startFrame(), run.endFrame(), cfg, world.tracer(scale),
                world.zones, scale);
        } catch (RuntimeException e) {
            // A recording the checks didn't foresee: refused, never counted unchecked (and the server thread goes on).
            SurfMod.LOG.warn("Run of {} couldn't be verified", p.getName().getString(), e);
            return "your recording couldn't be checked";
        }
        lastVerify = r;
        if (r.refused() != null) {
            SurfMod.LOG.info("Run of {} not verified: {}", p.getName().getString(), r.refused());
            return r.refused();
        }
        SurfMod.LOG.info("Run of {} verified in {} ms: {} steps, {} off by more than {} u (worst {} u at frame {}): {}", p.getName().getString(),
            (System.nanoTime() - started) / 1_000_000, r.steps(), r.misses(), net.martipops.surf.core.replay.RunVerify.STEP_TOLERANCE,
            String.format(Locale.ROOT, "%.3f", r.worst()), r.worstFrame(), r.ok() ? "ok" : "REFUSED");
        return r.ok() ? null : String.format(Locale.ROOT, "your recording doesn't follow the server's physics (%d of %d steps off, worst by %.1f units)",
            r.misses(), r.steps(), r.worst());
    }

    /**
     * What a run on this track is verified against (core/CourseWorld, plan I1): a saved map's track, only that map's
     * brushes and zones, no world blocks, as the client stepped it; any other track, everything in the dimension.
     */
    static net.martipops.surf.core.CourseWorld world(ServerPlayer p, ResourceKey<Level> dim, int track) {
        List<Zone> zones = ServerSurf.zones(dim);
        int g = net.martipops.surf.core.CourseWorld.isolatedGroup(zones, track);
        if (g != net.martipops.surf.core.CourseWorld.OPEN) return net.martipops.surf.core.CourseWorld.isolated(ServerSurf.brushes(dim).all(), zones, g);
        return net.martipops.surf.core.CourseWorld.open(ServerSurf.brushes(dim), net.martipops.surf.LevelBlocks.of(p.level()), zones);
    }

    /** The last verification's result (the singleplayer self-test reads it), or null. */
    public static volatile net.martipops.surf.core.replay.RunVerify.Result lastVerify;

    /** Verifications since the last verifyStats(true): how many, mean and worst time (ms). */
    public record VerifyStats(int count, double meanMs, double worstMs) {}

    private static int verifyCount;
    private static long verifyNanos, verifyWorstNanos;
    private static final double NANOS_PER_MS = 1e6;

    private static void countVerify(long nanos) {
        verifyCount++;
        verifyNanos += nanos;
        verifyWorstNanos = Math.max(verifyWorstNanos, nanos);
    }

    /** The verifications counted so far (each takes the server thread: the load test reports it); reset: start over. */
    public static VerifyStats verifyStats(boolean reset) {
        VerifyStats s = new VerifyStats(verifyCount, verifyCount == 0 ? 0 : verifyNanos / (double) verifyCount / NANOS_PER_MS,
            verifyWorstNanos / NANOS_PER_MS);
        if (reset) {
            verifyCount = 0;
            verifyNanos = verifyWorstNanos = 0;
        }
        return s;
    }

    private static void refuse(ServerPlayer p, Finish f, String why) {
        if (Bots.is(p)) Bots.refused(p, why);
        String time = net.martipops.surf.core.RunTimer.format(f.ticks() / f.tickRate());
        SurfMod.LOG.info("Finish refused: {} {}: {}", p.getName().getString(), time, why);
        ServerSurf.lastRefusal = why;
        p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time " + time + " wasn't counted: " + why + ".")
            .withStyle(net.minecraft.ChatFormatting.RED));
    }

    /**
     * Each server tick: a verified finish whose recording hasn't come in time is refused; a recording no finish
     * claimed, and an upload whose parts stopped coming (the player left, say), are dropped.
     */
    public static void tick(MinecraftServer server) {
        double now = now();
        held.values().removeIf(h -> now - h.at() > HELD_WAIT);
        java.util.Iterator<Map.Entry<UUID, Double>> up = uploadStarted.entrySet().iterator();
        while (up.hasNext()) {
            Map.Entry<UUID, Double> e = up.next();
            if (now - e.getValue() <= UPLOAD_WAIT) continue;
            up.remove();
            uploads.remove(e.getKey());
            nextPart.remove(e.getKey());
        }
        if (finishes.isEmpty()) return;
        java.util.Iterator<Map.Entry<UUID, Finish>> it = finishes.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Finish> e = it.next();
            Finish f = e.getValue();
            if (f.onVerified() == null || now - f.askedAt() < RECORDING_WAIT) continue;
            it.remove();
            // A decode still running for it would come back too late: it no longer counts (nor is it held).
            tickets.cancel(e.getKey());
            ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
            if (p != null) refuse(p, f, "no recording of the run arrived");
        }
    }

    /** A finish the server refused: its recording isn't kept. */
    static void refused(ServerPlayer p) {
        held.remove(p.getUUID());
        finishes.remove(p.getUUID());
        tickets.cancel(p.getUUID()); // a decode still running for it is moot: it won't come back as held
    }

    private static boolean matches(RunReplay r, Finish f) {
        RunReplay.Header s = r.header();
        return s.ticks() == f.ticks() && s.tickRate() == f.tickRate() && Style.orNormal(s.style()) == f.style();
    }

    /** A part of a recording. Parts come in order on the connection; anything else drops the upload. */
    public static void received(ServerPlayer p, SurfNet.RunUpload u) {
        UUID id = p.getUUID();
        // A first part always starts a new recording (an unfinished older one is dropped).
        if (u.part() == 0) {
            uploads.remove(id);
            nextPart.remove(id);
        }
        int expected = nextPart.getOrDefault(id, 0);
        if (u.part() != expected || u.parts() <= 0 || u.parts() > SurfNet.RunUpload.MAX_PARTS || u.part() >= u.parts()) {
            uploads.remove(id);
            nextPart.remove(id);
            return;
        }
        if (u.part() == 0) uploadStarted.put(id, now());
        ByteArrayOutputStream buf = uploads.computeIfAbsent(id, k -> new ByteArrayOutputStream());
        buf.writeBytes(u.data());
        if (u.part() + 1 < u.parts()) {
            nextPart.put(id, u.part() + 1);
            return;
        }
        uploads.remove(id);
        nextPart.remove(id);
        uploadStarted.remove(id);
        decode(p.level().getServer(), p, buf.toByteArray());
    }

    /**
     * Decodes a whole upload on the decoder thread (never the server thread), then hands it back to the server thread
     * to meet its finish. Only the player's newest upload counts; past MAX_DECODES waiting, an upload is dropped.
     */
    private static void decode(MinecraftServer server, ServerPlayer from, byte[] bytes) {
        UUID id = from.getUUID();
        String name = from.getName().getString();
        if (decodesWaiting.incrementAndGet() > MAX_DECODES) {
            decodesWaiting.decrementAndGet();
            SurfMod.LOG.warn("Run recording from {} not kept: {} recordings are already being read", name, MAX_DECODES);
            return;
        }
        long gen = tickets.start(id);
        decoder.execute(() -> {
            try {
                if (!tickets.wanted(id, gen)) return; // a newer one came, or its finish ended: this one is moot
                // Format 1 only, at most an hour of steps: the client sends its PB recorder's runs, never its history.
                RunReplay run = RunReplay.decodeUpload(bytes);
                server.execute(() -> decoded(server, from, gen, run));
            } catch (IOException | RuntimeException e) {
                tickets.drop(id, gen);
                SurfMod.LOG.warn("Run recording from {} not kept: {}", name, e.getMessage());
            } finally {
                decodesWaiting.decrementAndGet();
            }
        });
    }

    /** On the server thread: a decoded upload meets its finish, or waits (HELD_WAIT) for it to be accepted. */
    private static void decoded(MinecraftServer server, ServerPlayer from, long gen, RunReplay run) {
        UUID id = from.getUUID();
        if (!tickets.claim(id, gen)) return;
        // Only for the connection that sent it: a player who left and came back has a new one.
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != from) return;
        Finish f = finishes.remove(id);
        if (f == null) {
            held.put(id, new Held(run, now())); // its finish may still be being checked
            return;
        }
        if (!matches(run, f)) {
            finishes.put(id, f); // another run's recording: keep waiting for this finish's own
            return;
        }
        complete(p, f, run);
    }

    private static double now() {
        return System.nanoTime() / NANOS_PER_SECOND;
    }

    private static void save(ServerPlayer p, Finish f, RunReplay sent) throws IOException {
        RunReplay.Header s = sent.header();
        if (s.ticks() != f.ticks() || s.tickRate() != f.tickRate() || Style.orNormal(s.style()) != f.style()) {
            throw new IOException("recording doesn't match the finish");
        }
        Course c = f.course();
        Course now = course(f.dim());
        if (p.level().dimension() != f.dim() || now == null || !c.key().equals(now.key())) throw new IOException("the map changed");
        MinecraftServer server = p.level().getServer();
        // Saved runs from older movement code are moved aside with its boards; until that worked, none are kept.
        if (!Times.mainOpen()) throw new IOException("older movement code's runs couldn't be moved aside");
        Path file = dir(server, c.key(), f.style()).resolve(p.getUUID() + RunReplay.EXTENSION);
        RunReplay old = read(file);
        // A faster run from a start zone that has since moved was a run of an old layout: this one replaces it.
        boolean oldHere = old != null && startsHere(old, c, ServerSurf.zones(f.dim()));
        if (oldHere && old.header().runTime() <= s.ticks() / s.tickRate()) return;
        if (old != null && !oldHere) SurfMod.LOG.info("{}'s saved run on {} started outside today's start zone: replaced", p.getName().getString(), c.key());

        V3 origin = c.origin();
        double scale = c.scale();
        int turns = c.turns();
        // Runs are kept in the map's own space: a turned placement is turned back (a quarter turn is 90 degrees of yaw).
        float unturn = -turns * QUARTER_TURN_DEGREES;
        List<RunReplay.Frame> frames = new ArrayList<>(sent.frames().size());
        for (RunReplay.Frame fr : sent.frames()) {
            double[] src = BspImport.Result.unplace(origin, scale, turns, new V3(fr.x(), fr.y(), fr.z()));
            frames.add(new RunReplay.Frame((float) src[0], (float) src[1], (float) src[2],
                BspImport.Result.sourceYaw(fr.yaw() + unturn), fr.pitch(), fr.buttons()));
        }
        String mapName = MapFolder.shortName(c.key());
        String sha1 = c.built() ? "" : mapSha1.computeIfAbsent(c.key(), m -> SurfCommands.sha1(SurfCommands.mapsDir(server).resolve(m)));
        RunReplay.Header h = new RunReplay.Header(mapName, sha1, p.getName().getString(), p.getUUID(), System.currentTimeMillis(),
            s.mode(), f.style().id, s.tickRate(), s.airAccelerate(), s.ticks(), s.startFrame());
        byte[] data = new RunReplay(h, frames, sent.splits()).encode();
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + PARTIAL);
        Files.write(tmp, data);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        SurfMod.LOG.info("Saved {}'s run on {} ({} frames, {} s) to {}", h.playerName(), mapName, frames.size(), h.runTime(), file);
        // What a saved replay does, told once a server run (after that, each PB's finish line is enough).
        if (replayTold.add(p.getUUID())) {
            p.sendSystemMessage(Component.literal("Replay saved: your best run now races you as a ghost from the start zone.").withStyle(ChatFormatting.GRAY));
        }
        Ghosts.runSaved(p.level());
    }

    /** A saved run, or null (none, or unreadable). */
    public static RunReplay read(Path file) {
        if (!Files.isRegularFile(file)) return null;
        try {
            return RunReplay.decode(Files.readAllBytes(file));
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't read run {}: {}", file, e.getMessage());
            return null;
        }
    }

    /** A style's runs: Normal in the map's folder (as before styles), the others in a sub-folder named by id. */
    public static Path dir(MinecraftServer server, String mapFile, Style style) {
        return style == Style.NORMAL ? dir(server, mapFile) : dir(server, mapFile).resolve(style.id);
    }

    /** The player's best Normal run on this map, or null. */
    public static RunReplay best(MinecraftServer server, String mapFile, UUID player) {
        return best(server, mapFile, player, Style.NORMAL);
    }

    public static RunReplay best(MinecraftServer server, String mapFile, UUID player, Style style) {
        return read(dir(server, mapFile, style).resolve(player + RunReplay.EXTENSION));
    }

    /** The map's fastest saved run in the style by anyone, or null. */
    public static RunReplay fastest(MinecraftServer server, String mapFile, Style style) {
        RunReplay best = null;
        try (var s = Files.list(dir(server, mapFile, style))) {
            for (Path f : s.filter(x -> x.getFileName().toString().endsWith(RunReplay.EXTENSION)).toList()) {
                RunReplay r = read(f);
                if (r != null && (best == null || r.header().runTime() < best.header().runTime())) best = r;
            }
        } catch (IOException e) {
            return null;
        }
        return best;
    }

    public static void clear() {
        revisions.clear();
        layouts.clear();
        finishes.clear();
        uploads.clear();
        nextPart.clear();
        mapSha1.clear();
        replayTold.clear();
    }
}
