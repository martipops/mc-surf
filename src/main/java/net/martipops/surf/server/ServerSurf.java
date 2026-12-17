package net.martipops.surf.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.martipops.surf.SurfMod;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.Brush;
import net.martipops.surf.core.BrushSet;
import net.martipops.surf.core.Decor;
import net.martipops.surf.core.Leaderboard;
import net.martipops.surf.core.MapFolder;
import net.martipops.surf.core.Physics;
import net.martipops.surf.core.RunCheck;
import net.martipops.surf.core.RunTimer;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.Tracks;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.Zone;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.net.SurfNet;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.martipops.surf.Platform;

/** The server's surf state: brushes per dimension (saved with the world), players' modes and selections. */
public final class ServerSurf {
    private static final LevelResource DIR = new LevelResource(SurfMod.ID);
    /** Brushes per sync packet: keeps each packet well under the size limit. */
    private static final int BRUSHES_PER_PACKET = 1500;
    /** Bytes of brush data per packet at most: under the payload cap (MAX_PACKET_BYTES), with room to spare. */
    private static final int PACKET_BUDGET = SurfMod.MAX_PACKET_BYTES * 3 / 4;
    private static final int UNDO_DEPTH = 64;
    /**
     * A .loaded line: group, map name, the placement's origin x, y, z and scale, the importer version, the map file's
     * SHA-1, then its quarter turns. Older lines stop after the name (2 fields), the scale (6) or the SHA-1 (8).
     */
    private static final int LOADED_FIELDS = 9, LOADED_FIELDS_NO_TURNS = 8, LOADED_FIELDS_NO_VERSION = 6, LOADED_FIELDS_NAME_ONLY = 2;
    /** A .placements line: x, y, z, then r and the quarter turns (left out before rotation), then the map's file name. */
    private static final int PLACEMENT_FIELDS = 4;
    private static final String TURNS_MARK = "r";
    /** In loadedPlace: {origin x, y, z, scale, turns}. */
    public static final int PLACE_TURNS = 4;

    private static MinecraftServer server;
    private static final Map<ResourceKey<Level>, BrushSet> brushes = new HashMap<>();
    /** Each dimension's map decor (static props drawn as a mesh), one Decor per map group. */
    private static final Map<ResourceKey<Level>, List<Decor>> decor = new HashMap<>();
    /** Decor triangles per packet piece (a triangle encodes to 64 bytes, so well under a packet's cap). */
    private static final int DECOR_PER_PACKET = 8000;
    private static final Map<ResourceKey<Level>, double[]> spawns = new HashMap<>();
    private static final Map<ResourceKey<Level>, List<Zone>> zones = new HashMap<>();
    /** The map loaded with /surf load (or the menu) per dimension, and its brush group, so the next load replaces it. */
    private static final Map<ResourceKey<Level>, String> loadedMap = new HashMap<>();
    private static final Map<ResourceKey<Level>, Integer> loadedGroup = new HashMap<>();
    /** Where the loaded map sits: {origin x, y, z, scale} (BspImport.Result.place), for replays. */
    private static final Map<ResourceKey<Level>, double[]> loadedPlace = new HashMap<>();
    /** The importer version (BspImport.VERSION) and map file SHA-1 the loaded map was imported from (0, "": unknown). */
    private static final Map<ResourceKey<Level>, Integer> loadedVersion = new HashMap<>();
    private static final Map<ResourceKey<Level>, String> loadedSha = new HashMap<>();
    /**
     * What the loaded map is (core/LoadedCourse): its group and file, and a saved map's course (name~r<revision>). On
     * disk in .course, written before .loaded; a marker that doesn't match the loaded map is UNKNOWN, played as practice.
     */
    private static final Map<ResourceKey<Level>, net.martipops.surf.core.LoadedCourse> loadedCourse = new HashMap<>();
    /** No group kept (a map loaded before groups were): the marker's group then. */
    private static final int NO_GROUP = -1;
    private static final String COURSE_FILE = ".course";
    /** Each map's fixed anchor per dimension (map file name, lower case -> spawn x, y, z in blocks). */
    private static final Map<ResourceKey<Level>, Map<String, double[]>> placements = new HashMap<>();
    /** Accepted tick rates for a finish, steps per second (a client's /surfc tickrate). */
    private static final double MIN_TICK_RATE = 10, MAX_TICK_RATE = 1000;
    private static final Set<ResourceKey<Level>> dirty = new HashSet<>();
    /**
     * Each dimension's course edits (any brush or zone added, removed or changed): how many this session, and when the
     * last was (clock()). A built course's revision is worked out again after one (Runs.course); a run that was going
     * when one came isn't counted (record). Read by the singleplayer self-test off the server thread, so concurrent.
     */
    private static final Map<ResourceKey<Level>, Long> edits = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Double> editedAt = new java.util.concurrent.ConcurrentHashMap<>();
    /** Dimensions whose course changed since their players were last sent its board (sent once a tick, observeRuns). */
    private static final Set<ResourceKey<Level>> boardsStale = new HashSet<>();
    private static final Map<UUID, SurfMode> modes = new HashMap<>();
    private static final Map<UUID, Selection> selections = new HashMap<>();
    private static final Map<UUID, Deque<long[]>> undo = new HashMap<>();
    private static long nextId = 1;
    private static int nextGroup = 1;

    /** A player's building selection. */
    public static final class Selection {
        public static final double DEFAULT_SPLINE_WIDTH = 8, DEFAULT_SPLINE_HEIGHT = 6;
        public BlockPos pos1, pos2;
        public List<BlockPos> spline;
        public double splineWidth = DEFAULT_SPLINE_WIDTH, splineHeight = DEFAULT_SPLINE_HEIGHT;
    }

    private ServerSurf() {}

    // --- lifecycle ---

    public static void start(MinecraftServer s) {
        server = s;
        net.martipops.surf.Platform.refusePlacesForSelfTest = false; // a self-test stopped part way may have left it on
        DatapackMaps.clear(); // this server's datapacks are copied in afresh (mapsDir syncs them)
        MapSeed.seed(s);
        ServerRules.start(s);
        brushes.clear();
        decor.clear();
        spawns.clear();
        zones.clear();
        // The isolated worlds, their counts and the runs' pins are the old server's.
        timedWorlds.clear();
        eligible.clear();
        pins.clear();
        pinnedAt.clear();
        Times.clear();
        Signs.clear();
        styles.clear();
        physics.clear();
        Placing.clear();
        loadedMap.clear();
        loadedGroup.clear();
        loadedPlace.clear();
        loadedVersion.clear();
        loadedSha.clear();
        loadedCourse.clear();
        placements.clear();
        Ghosts.clear();
        Runs.clear();
        dirty.clear();
        edits.clear();
        editedAt.clear();
        boardsStale.clear();
        courseBlocks.clear();
        geometryEdits.clear();
        coverStale.clear();
        modes.clear();
        selections.clear();
        undo.clear();
        nextId = 1;
        nextGroup = 1;
        SelfTestHooks.clear();
        Generators.clearAll();
        GenCommands.clear();
        Builder.clear();
        for (ServerLevel level : s.getAllLevels()) load(level.dimension());
        for (ServerLevel level : s.getAllLevels()) Generators.load(level);
        // Map signs taken away before a stop that came before their chunks were saved: put right before anyone joins.
        for (ServerLevel level : s.getAllLevels()) Signs.recover(level);
        for (ServerLevel level : s.getAllLevels()) refreshStale(level);
    }

    /**
     * The world keeps its loaded map as imported (brushes, zones, spawn). If that was by an older importer, or the
     * .bsp has changed since, the saved copy is out of date (an old import of surf_utopia had no walls and the old
     * teleport boxes): import the map again from its file, at the same place, before anyone joins.
     */
    private static void refreshStale(ServerLevel level) {
        ResourceKey<Level> dim = level.dimension();
        String map = loadedMap.get(dim);
        if (map == null) return;
        Path file = startupFile(dim, map);
        byte[] bytes = file == null ? null : bounded(file);
        String sha = bytes == null ? "" : SurfCommands.sha1(bytes);
        if (loadedKind(dim) == net.martipops.surf.core.LoadedCourse.Kind.UNKNOWN) knowAgain(dim, map, bytes, sha);
        if (bytes == null) return; // the file is gone, ambiguous or unreadable: keep the saved copy
        int version = loadedVersion.getOrDefault(dim, 0);
        if (version == BspImport.VERSION && sha.equalsIgnoreCase(loadedSha.getOrDefault(dim, ""))) return;
        V3 anchor = placement(dim, map);
        double[] sp = spawns.get(dim);
        if (anchor == null && sp != null) anchor = new V3(sp[0], sp[1], sp[2]); // loaded before placements were kept
        if (anchor == null) {
            SurfMod.LOG.warn("{} in {} was imported by an older version and has no placement: /surf load it again", map, dim.identifier());
            return;
        }
        double[] pl = loadedPlace.get(dim);
        double scale = pl != null ? pl[3] : 1.0 / SurfCommands.DEFAULT_UNITS_PER_BLOCK;
        int turns = pl != null ? (int) pl[PLACE_TURNS] : placementTurns(dim, map);
        String why = version != BspImport.VERSION ? "imported by an older version (" + version + ", now " + BspImport.VERSION + ")" : "the map file changed";
        try {
            int n = SurfCommands.reimport(level, file, scale, anchor, turns);
            SurfMod.LOG.info("Imported {} again in {}: {}; {} brushes", map, dim.identifier(), why, n);
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.error("Could not import {} again in {} ({}): kept the saved copy", map, dim.identifier(), e.toString());
        }
    }

    /**
     * The loaded map's file at a server start, resolved as a manual load does (MapLibrary.installed: one file per
     * name) and only if it's the very file that was loaded (its name, any case): a same-named .json put beside a loaded
     * .bsp, or a second case, while the server was down, isn't taken for it. Null: gone, ambiguous, or another file.
     */
    private static Path startupFile(ResourceKey<Level> dim, String map) {
        Path dir = SurfCommands.mapsDir(server);
        try {
            Path f = net.martipops.surf.core.MapLibrary.installed(dir, MapFolder.shortName(map));
            if (f != null && f.getFileName().toString().equalsIgnoreCase(map)) return f;
            if (f != null) SurfMod.LOG.warn("{} in {}: the maps folder now has {} under its name instead: kept the saved copy", map, dim.identifier(), f.getFileName());
        } catch (IllegalArgumentException | IOException e) {
            SurfMod.LOG.warn("{} in {}: {}: kept the saved copy", map, dim.identifier(), e.getMessage());
        }
        return null;
    }

    /** The file's bytes, read once (an mc-surf map's only up to its stored cap, checked first), or null. */
    private static byte[] bounded(Path f) {
        try {
            if (MapFolder.isSurfMap(f.getFileName().toString()) && Files.size(f) > net.martipops.surf.core.SurfMap.MAX_STORED_BYTES) return null;
            return Files.readAllBytes(f);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * The loaded map's marker didn't match it (a stop between writing the two, or a world from before markers): work
     * it out from the file, if it's the very file the map was loaded from (its SHA-1). Else it stays unknown, and its
     * runs are practice until it's loaded again.
     */
    private static void knowAgain(ResourceKey<Level> dim, String map, byte[] bytes, String fileSha) {
        int group = loadedGroup.getOrDefault(dim, NO_GROUP);
        var marker = net.martipops.surf.core.LoadedCourse.fromFile(group, map, bytes, loadedSha.get(dim), fileSha);
        if (marker == null) {
            SurfMod.LOG.warn("Can't tell what {} in {} is (its file is gone or changed since it was loaded): its runs are practice until "
                + "it's loaded again", map, dim.identifier());
            return;
        }
        loadedCourse.put(dim, marker);
        dirty.add(dim);
        SurfMod.LOG.info("{} in {} is {} again, from its file", map, dim.identifier(), marker.isSaved() ? marker.course() : "a map of its own course");
    }

    public static void stop() {
        saveAll();
        SelfTestHooks.clear();
        server = null;
    }

    public static boolean running() {
        return server != null;
    }

    /** Whether anything of a map's group is in the dimension (brushes, zones or decor). */
    static boolean hasGroup(ResourceKey<Level> dim, int group) {
        return brushes(dim).all().stream().anyMatch(b -> b.group == group) || zones(dim).stream().anyMatch(z -> z.group() == group)
            || decor(dim).stream().anyMatch(d -> d.group == group);
    }

    // --- modes ---

    public static SurfMode mode(ServerPlayer p) {
        return modes.getOrDefault(p.getUUID(), SurfMode.VANILLA);
    }

    /** Whether the server lets this player move by their own physics (the movement checks are off). */
    public static boolean surfing(ServerPlayer p) {
        return mode(p).active();
    }

    public static void setMode(ServerPlayer p, SurfMode m, boolean tellClient) {
        String board = board(p);
        modes.put(p.getUUID(), m);
        if (m.active()) {
            p.resetFallDistance();
        }
        if (!board(p).equals(board)) Times.send(p); // surf and bhop mode compare different air accelerations
        if (tellClient) Platform.toPlayer(p, new SurfNet.Mode(m.ordinal(), "", ""));
    }

    private static final Map<UUID, Style> styles = new HashMap<>();

    /** The run style the player's client says it's in (ghosts and boards follow it). */
    public static Style style(ServerPlayer p) {
        return styles.getOrDefault(p.getUUID(), Style.NORMAL);
    }

    /** The player's style isn't allowed here (ServerRules): back to Normal, their client told. */
    public static void refuseStyle(ServerPlayer p) {
        p.sendSystemMessage(net.minecraft.network.chat.Component.literal("This server allows these styles: "
            + ServerRules.get().styleList() + ". Back to Normal."));
        setStyle(p, Style.NORMAL);
        Platform.toPlayer(p, new SurfNet.Mode(mode(p).ordinal(), Style.NORMAL.id, ""));
    }

    /** The physics tag each player's client says it runs with (Physics.tag; missing: the server's standard). */
    private static final Map<UUID, String> physics = new HashMap<>();

    /** The board the player's times go on and are shown: "" for the main one, else their physics tag. */
    public static String board(ServerPlayer p) {
        String tag = physics.get(p.getUUID());
        return tag == null ? "" : ServerRules.get().board(tag, mode(p) == SurfMode.BHOP);
    }

    /** The client's physics tag (a bad one counts as the standard); their board follows. */
    public static void setPhysics(ServerPlayer p, String tag) {
        String before = board(p);
        if (Physics.isTag(tag)) physics.put(p.getUUID(), tag);
        else physics.remove(p.getUUID());
        if (!board(p).equals(before)) Times.send(p);
    }

    public static void setStyle(ServerPlayer p, Style s) {
        if (styles.put(p.getUUID(), s) != s) {
            Ghosts.styleChanged(p);
            Times.send(p);
        }
    }

    public static void forget(ServerPlayer p) {
        modes.remove(p.getUUID());
        styles.remove(p.getUUID());
        physics.remove(p.getUUID());
        Placing.forget(p);
        selections.remove(p.getUUID());
        runChecks.remove(p.getUUID());
        pendingFinishes.remove(p.getUUID());
    }

    // --- brushes ---

    public static BrushSet brushes(ResourceKey<Level> dim) {
        return brushes.computeIfAbsent(dim, d -> new BrushSet());
    }

    public static long newId() {
        return nextId++;
    }

    // --- course edits ---

    /** Something a run in the dimension can meet changed (a brush, a zone, a block near a built course): see edits. */
    private static void courseEdited(ResourceKey<Level> dim) {
        edits.merge(dim, 1L, Long::sum);
        editedAt.put(dim, clock());
        boardsStale.add(dim);
    }

    /** A brush or zone changed: a course edit, a new layout, and the course's blocks may be others (courseBlocks). */
    private static void geometryEdited(ResourceKey<Level> dim) {
        courseEdited(dim);
        geometryEdits.merge(dim, 1L, Long::sum);
        coverStale.add(dim);
    }

    /** How many brush and zone edits the dimension has had this session: its layout's (Runs.builtKey) cache. */
    public static long geometryEdits(ResourceKey<Level> dim) {
        return geometryEdits.getOrDefault(dim, 0L);
    }

    // --- world blocks near built courses ---

    /** Where a dimension's course blocks are kept (CourseBlocks.encode), beside its .zones: a restart keeps them. */
    private static final String BLOCKS_FILE = ".courseblocks";
    /** A box's values: min x, y, z, max x, y, z. */
    private static final int BOX_VALUES = 6;
    /** Per dimension: the world's blocks its built course is made of (CourseBlocks; saved). */
    private static final Map<ResourceKey<Level>, net.martipops.surf.core.CourseBlocks> courseBlocks = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<ResourceKey<Level>, Long> geometryEdits = new java.util.concurrent.ConcurrentHashMap<>();
    /** Dimensions whose built zones or ramps changed since their course blocks' sections were worked out. */
    private static final Set<ResourceKey<Level>> coverStale = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static net.martipops.surf.core.CourseBlocks blocks(ResourceKey<Level> dim) {
        return courseBlocks.computeIfAbsent(dim, d -> new net.martipops.surf.core.CourseBlocks());
    }

    /**
     * The dimension's course blocks' part of its revision (CourseBlocks.value), its sections brought up to date first
     * (server thread): a layout built again over sections that came back is in a new epoch before its board is chosen.
     */
    public static long courseBlocks(ResourceKey<Level> dim) {
        return cover(dim).value();
    }

    /**
     * A block's state changed in the level (Level.setBlock, BlockChangeMixin; server thread). In a section near the
     * built course (CourseBlocks) and with other collision, it's in the course's blocks, and a course edit. Elsewhere,
     * a set lookup and nothing more.
     */
    public static void blockChanged(ServerLevel level, BlockPos pos, BlockState old, BlockState now) {
        Signs.blockChanged(level, pos, now);
        ResourceKey<Level> dim = level.dimension();
        // Inside a saved map's play volume: a block gaining or losing collision moves its count of solids inside by one.
        Map<Integer, Eligible> counted = eligible.get(dim);
        if (counted != null) {
            Integer delta = null;
            for (Map.Entry<Integer, Eligible> en : counted.entrySet()) {
                Eligible e = en.getValue();
                if (!e.world().inVolume(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1)) continue;
                // Worked out only for a block inside a volume (the hook runs for every block change).
                if (delta == null) delta = (solid(level, pos, now) ? 1 : 0) - (solid(level, pos, old) ? 1 : 0);
                if (delta == 0) break;
                net.martipops.surf.core.Eligibility c = e.count();
                en.setValue(new Eligible(e.world(), new net.martipops.surf.core.Eligibility(Math.max(0, c.blocks() + delta), c.brushes(), c.zones())));
            }
        }
        net.martipops.surf.core.CourseBlocks b = cover(dim);
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boolean covered = b.covers(x, y, z);
        // A section the course left is still watched: changed now, the course built over it again starts a new epoch.
        if (!covered && !b.watchesLeft(x, y, z)) return;
        long change = cell(level, pos, old) ^ cell(level, pos, now);
        if (change == 0) return;
        dirty.add(dim);
        if (!covered) {
            b.changedWhileLeft(x, y, z);
            return;
        }
        b.changed(change);
        courseEdited(dim);
    }

    /** The dimension's course blocks, their sections worked out again first if its zones or ramps changed. */
    private static net.martipops.surf.core.CourseBlocks cover(ResourceKey<Level> dim) {
        net.martipops.surf.core.CourseBlocks b = blocks(dim);
        if (!coverStale.remove(dim)) return b;
        List<double[]> boxes = new ArrayList<>();
        boolean any = false;
        for (Zone z : zones(dim)) {
            if (z.group() != net.martipops.surf.core.Tracks.BUILT) continue;
            any = true;
            boxes.add(new double[] {z.minX(), z.minY(), z.minZ(), z.maxX(), z.maxY(), z.maxZ()});
        }
        // No built zone: no built course, so no blocks are one's. Ramps count beside zones: hand-built (0) and
        // generated (Generators.GROUP, below it); an import's are its own group, above.
        if (any) {
            for (Brush br : brushes(dim).all()) {
                if (br.group <= net.martipops.surf.core.Tracks.BUILT) boxes.add(new double[] {br.minX, br.minY, br.minZ, br.maxX, br.maxY, br.maxZ});
            }
        }
        if (b.cover(net.martipops.surf.core.CourseBlocks.cover(boxes))) {
            SurfMod.LOG.info("Built course blocks in {}: sections watched before came back, so its revisions start again (epoch {})",
                dim.identifier(), b.epoch());
        }
        dirty.add(dim);
        return b;
    }

    private static long cell(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir()) return 0;
        List<net.minecraft.world.phys.AABB> boxes = state.getCollisionShape(level, pos).toAabbs();
        double[] v = new double[boxes.size() * BOX_VALUES];
        int i = 0;
        for (net.minecraft.world.phys.AABB b : boxes) {
            v[i++] = b.minX; v[i++] = b.minY; v[i++] = b.minZ; v[i++] = b.maxX; v[i++] = b.maxY; v[i++] = b.maxZ;
        }
        return net.martipops.surf.core.CourseRevision.cell(pos.asLong(), v);
    }

    /** How many course edits the dimension has had this session (0 before the first). */
    public static long edits(ResourceKey<Level> dim) {
        return edits.getOrDefault(dim, 0L);
    }

    /** When the dimension's course last changed (clock()), or negative infinity (not this session). */
    public static double editedAt(ResourceKey<Level> dim) {
        return editedAt.getOrDefault(dim, Double.NEGATIVE_INFINITY);
    }

    /** The brush group of the map loaded here (/surf load), or null. */
    public static Integer loadedGroup(ResourceKey<Level> dim) {
        return loadedGroup.get(dim);
    }

    /** Whether this is the server thread (or no server runs): the singleplayer self-test reads from the client's. */
    public static boolean onServerThread() {
        MinecraftServer s = server;
        return s == null || s.isSameThread();
    }

    // --- decor ---

    public static List<Decor> decor(ResourceKey<Level> dim) {
        return decor.computeIfAbsent(dim, d -> new ArrayList<>());
    }

    /** The decor of the groups this accepts goes (a map removed or unloaded, or everything cleared). */
    private static void removeDecor(ServerLevel level, java.util.function.IntPredicate groups) {
        if (!decor(level.dimension()).removeIf(d -> groups.test(d.group))) return;
        dirty.add(level.dimension());
        for (ServerPlayer p : level.players()) sendDecor(p);
    }

    /** The dimension's decor, from scratch (reset first), in pieces a packet each. */
    private static void sendDecor(ServerPlayer p) {
        List<Decor> pieces = Decor.pieces(decor(p.level().dimension()), DECOR_PER_PACKET);
        if (pieces.isEmpty()) {
            Platform.toPlayer(p, new SurfNet.DecorMesh(true, Decor.encode(List.of())));
            return;
        }
        boolean first = true;
        for (Decor piece : pieces) {
            Platform.toPlayer(p, new SurfNet.DecorMesh(first, Decor.encode(List.of(piece))));
            first = false;
        }
    }

    public static int newGroup() {
        // Never round into the negative groups (generated ramps' and the built course's) or past them.
        if (nextGroup == Integer.MAX_VALUE) throw new IllegalStateException("No map group numbers are left in this world");
        return nextGroup++;
    }

    /**
     * Whether a group still holds anything in memory (a brush, zone or decor of any dimension, or a loaded record): a
     * placement into it would share it, and either map going would take the other's content too. The restart
     * reservation in load keeps this from happening; a placement checks it all the same and refuses.
     */
    static boolean groupInUse(int g) {
        for (ResourceKey<Level> dim : dimsWithContent()) {
            if (brushes(dim).all().stream().anyMatch(b -> b.group == g) || zones(dim).stream().anyMatch(z -> z.group() == g)
                || decor(dim).stream().anyMatch(d -> d.group == g) || Integer.valueOf(g).equals(loadedGroup.get(dim))) {
                return true;
            }
        }
        return false;
    }

    /** Every dimension with any surf content in memory. */
    private static java.util.Set<ResourceKey<Level>> dimsWithContent() {
        java.util.Set<ResourceKey<Level>> d = new java.util.HashSet<>(brushes.keySet());
        d.addAll(zones.keySet());
        d.addAll(decor.keySet());
        d.addAll(loadedGroup.keySet());
        if (server != null) for (ServerLevel level : server.getAllLevels()) d.add(level.dimension());
        return d;
    }

    /** Adds brushes (fresh ids are given), tells everyone in the dimension, and remembers them for undo. */
    public static List<Brush> add(ServerLevel level, ServerPlayer by, Collection<Brush> list, int group) {
        BrushSet set = brushes(level.dimension());
        List<Brush> added = new ArrayList<>();
        for (Brush b : list) {
            Brush n = b.withId(newId(), group);
            set.add(n);
            added.add(n);
        }
        dirty.add(level.dimension());
        if (!added.isEmpty()) geometryEdited(level.dimension());
        broadcast(level, added);
        rememberUndo(by, added);
        return added;
    }

    /** These brushes are by's last addition (one undo step), if by is a player and there are any. */
    public static void rememberUndo(ServerPlayer by, List<Brush> added) {
        if (by == null || added.isEmpty()) return;
        long[] ids = added.stream().mapToLong(b -> b.id).toArray();
        Deque<long[]> d = undo.computeIfAbsent(by.getUUID(), u -> new ArrayDeque<>());
        d.push(ids);
        while (d.size() > UNDO_DEPTH) d.removeLast();
    }

    /** What the dimension holds against PlacementBudget: saved brushes (not generated ramps), zones, signs, decor. */
    public static net.martipops.surf.core.PlacementBudget.Count placed(ResourceKey<Level> dim) {
        long b = brushes(dim).all().stream().filter(x -> x.group != Generators.GROUP).count();
        long t = decor(dim).stream().mapToLong(Decor::triangles).sum();
        return new net.martipops.surf.core.PlacementBudget.Count(b, zones(dim).size(), Signs.count(dim), t);
    }

    public static int remove(ServerLevel level, long[] ids) {
        BrushSet set = brushes(level.dimension());
        List<Long> gone = new ArrayList<>();
        for (long id : ids) if (set.remove(id) != null) gone.add(id);
        if (!gone.isEmpty()) {
            dirty.add(level.dimension());
            geometryEdited(level.dimension());
            broadcastRemoved(level, gone.stream().mapToLong(Long::longValue).toArray());
        }
        return gone.size();
    }

    /** Tells the dimension these brushes went, in packets within the budget (a big pipe's ids alone can pass one). */
    private static void broadcastRemoved(ServerLevel level, long[] all) {
        for (int i = 0; i < all.length; i += REMOVE_IDS_PER_PACKET) {
            Platform.toLevel(level, new SurfNet.Remove(java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + REMOVE_IDS_PER_PACKET))));
        }
    }

    /** Brush ids per removal packet: 8 bytes each, within PACKET_BUDGET with room for the length. */
    private static final int REMOVE_IDS_PER_PACKET = PACKET_BUDGET / Long.BYTES - 1;

    /** Takes back the player's last build. */
    public static int undo(ServerLevel level, ServerPlayer by) {
        Deque<long[]> d = undo.get(by.getUUID());
        if (d == null || d.isEmpty()) return 0;
        return remove(level, d.pop());
    }

    // --- teleport zones ---

    public static List<Zone> zones(ResourceKey<Level> dim) {
        return zones.computeIfAbsent(dim, d -> new ArrayList<>());
    }

    public static void addZones(ServerLevel level, List<Zone> list) {
        if (list.isEmpty()) return;
        zones(level.dimension()).addAll(list);
        zonesChanged(level);
    }

    /** Removes the zones that match; the count removed. */
    public static int removeZones(ServerLevel level, java.util.function.Predicate<Zone> which) {
        List<Zone> list = zones(level.dimension());
        int before = list.size();
        list.removeIf(which);
        if (list.size() != before) zonesChanged(level);
        return before - list.size();
    }

    private static void zonesChanged(ServerLevel level) {
        dirty.add(level.dimension());
        geometryEdited(level.dimension());
        for (SurfNet.Zones piece : zonePackets(level.dimension())) Platform.toLevel(level, piece);
        Times.sendLevel(level);
        Ghosts.zonesChanged(level);
    }

    /**
     * Replaces the timer zones of this kind and track (and index, for checkpoints) with this one, a map's too (/surf
     * zone). On a track a saved map times, that makes the whole track a local edit (Zone.LOCAL_EDIT): the new zone
     * joins the map's group, and the map's timer zones there and it carry the map's course as a local edit's, so the
     * track's runs go on this world's own board, never the map's. The course it was, or null if it wasn't a saved map's.
     */
    public static String setTimerZone(ServerLevel level, Zone z) {
        List<Zone> list = zones(level.dimension());
        if (Tracks.savedCourse(list, z.track()).isEmpty()) {
            setTimerZone(level, z, false);
            return null;
        }
        String was = Tracks.setLocalEdit(list, z);
        zonesChanged(level);
        return was;
    }

    /**
     * As setTimerZone; ownGroup: only zones of z's own group are replaced (the builder's items: a map's zones aren't
     * theirs to change, ZoneBuilder).
     */
    public static void setTimerZone(ServerLevel level, Zone z, boolean ownGroup) {
        zones(level.dimension()).removeIf(q -> q.kind() == z.kind() && q.track() == z.track() && (!ownGroup || q.group() == z.group())
            && (z.kind() != Zone.Kind.CHECKPOINT || q.index() == z.index()));
        zones(level.dimension()).add(z);
        zonesChanged(level);
    }

    public static int clearTimerZones(ServerLevel level) {
        List<Zone> list = zones(level.dimension());
        int before = list.size();
        list.removeIf(Zone::timer);
        if (list.size() != before) zonesChanged(level);
        return before - list.size();
    }

    // --- loaded map ---

    // --- placing a map: one change ---

    /**
     * A map to put in a level as one change (SurfCommands.apply): its content as converted for this placement (decor
     * already in its group), and, with replace, its loaded record (course: a saved map's, or null).
     */
    public record Placement(String fileName, int group, List<Brush> brushes, Decor decor, List<Zone> zones, List<net.martipops.surf.core.SurfMap.Sign> signs,
                            V3 spawn, float spawnYaw, boolean replace, V3 origin, double scale, int turns, String sha, String course,
                            net.martipops.surf.core.CourseRules rules, V3 anchor) {}

    /**
     * Where a placement is made to fail, for the self-test only (SelfTestHooks): refused for room, failing at a step,
     * or (reuse) handed the loaded map's own group, as a restart that kept no record of it would.
     */
    public enum Fault { NONE, FULL, ADDING, REMOVING, SIGNS, REUSE }

    /** What a placement did: the brushes added and the signs it couldn't put in, or (refusal not null) why nothing changed. */
    public record Placed(List<Brush> added, int signsSkipped, String refusal) {}

    /** The loaded record of a dimension, kept to be put back (a placement's rollback). */
    private record LoadedRecord(String map, Integer group, double[] place, Integer version, String sha,
                                net.martipops.surf.core.LoadedCourse course) {
        static LoadedRecord of(ResourceKey<Level> dim) {
            return new LoadedRecord(loadedMap.get(dim), loadedGroup.get(dim), loadedPlace.get(dim), loadedVersion.get(dim), loadedSha.get(dim),
                loadedCourse.get(dim));
        }

        void restore(ResourceKey<Level> dim) {
            putOrRemove(loadedMap, dim, map);
            putOrRemove(loadedGroup, dim, group);
            putOrRemove(loadedPlace, dim, place);
            putOrRemove(loadedVersion, dim, version);
            putOrRemove(loadedSha, dim, sha);
            putOrRemove(loadedCourse, dim, course);
        }
    }

    private static <V> void putOrRemove(Map<ResourceKey<Level>, V> m, ResourceKey<Level> dim, V v) {
        if (v == null) m.remove(dim);
        else m.put(dim, v);
    }

    /**
     * Puts a map in the level as one change (main thread).
     * <ol>
     * <li>Checked first, nothing changed if refused: the room (PlacementBudget, what's there plus the whole new map),
     * each zone small enough to send, and a group nothing else holds.</li>
     * <li>Then made in memory, told to no one: the new brushes, zones and decor in; with replace the map before out,
     * and the loaded record, spawn and placement set. A failure at any of it puts everything back as it was, from
     * what was kept first, still told to no one, and counts as no edit (a run in flight goes on).</li>
     * <li>Committed: everyone in the dimension is told once, and it's one course edit.</li>
     * <li>The signs last, best effort: they're world blocks, and the map stands whether or not they all go in (the
     * old map's come out first, so the new ones can take the same spots).</li>
     * </ol>
     */
    public static Placed place(ServerLevel level, ServerPlayer by, Placement m, Fault fault) {
        ResourceKey<Level> dim = level.dimension();
        var adding = new net.martipops.surf.core.PlacementBudget.Count(m.brushes().size(), m.zones().size(), m.signs().size(), m.decor().triangles());
        String why = net.martipops.surf.core.PlacementBudget.refusal(placed(dim), adding);
        if (why == null && fault == Fault.FULL) why = "Too much here (self-test: the budget taken as full). Nothing was changed";
        if (why == null) why = zoneTooBig(m.zones());
        if (why == null && groupInUse(m.group())) why = "Group " + m.group() + " still holds a map's content: nothing was changed (load it again)";
        if (why != null) return new Placed(List.of(), 0, why);

        Integer old = m.replace() ? loadedGroup.get(dim) : null;
        BrushSet set = brushes(dim);
        List<Zone> zoneList = zones(dim);
        List<Decor> decorList = decor(dim);
        List<Brush> oldBrushes = old == null ? List.of() : set.all().stream().filter(b -> b.group == old).toList();
        List<Zone> zonesBefore = new ArrayList<>(zoneList);
        List<Decor> decorBefore = new ArrayList<>(decorList);
        LoadedRecord recordBefore = LoadedRecord.of(dim);
        double[] spawnBefore = spawns.get(dim);
        String placementKey = m.fileName().toLowerCase(Locale.ROOT);
        double[] placementBefore = placements.getOrDefault(dim, Map.of()).get(placementKey);
        List<Brush> added = new ArrayList<>(m.brushes().size());
        try {
            for (Brush b : m.brushes()) {
                Brush n = b.withId(newId(), m.group());
                set.add(n);
                added.add(n);
            }
            if (m.decor().triangles() > 0) decorList.add(m.decor());
            zoneList.addAll(m.zones());
            if (fault == Fault.ADDING) throw new IllegalStateException("self-test: the placement failing as it goes in");
            if (old != null) {
                for (Brush b : oldBrushes) set.remove(b.id);
                zoneList.removeIf(z -> z.group() == old);
                decorList.removeIf(d -> d.group == old);
            }
            if (fault == Fault.REMOVING) throw new IllegalStateException("self-test: the placement failing once the map before is out");
            if (m.replace()) {
                forgetLoaded(dim);
                loadedCourse.put(dim, m.course() == null ? net.martipops.surf.core.LoadedCourse.legacy(m.group(), m.fileName())
                    : net.martipops.surf.core.LoadedCourse.saved(m.group(), m.fileName(), m.course(), m.rules()));
                loadedMap.put(dim, m.fileName());
                loadedGroup.put(dim, m.group());
                loadedPlace.put(dim, new double[] {m.origin().x, m.origin().y, m.origin().z, m.scale(), m.turns()});
                loadedVersion.put(dim, BspImport.VERSION);
                loadedSha.put(dim, m.sha());
                placements.computeIfAbsent(dim, d -> new HashMap<>()).put(placementKey,
                    new double[] {m.anchor().x, m.anchor().y, m.anchor().z, Math.floorMod(m.turns(), Brush.QUARTERS)});
            }
            spawns.put(dim, new double[] {m.spawn().x, m.spawn().y, m.spawn().z, m.spawnYaw()});
        } catch (RuntimeException e) {
            for (Brush b : added) set.remove(b.id);
            for (Brush b : oldBrushes) set.add(b);
            zoneList.clear();
            zoneList.addAll(zonesBefore);
            decorList.clear();
            decorList.addAll(decorBefore);
            recordBefore.restore(dim);
            putOrRemove(spawns, dim, spawnBefore);
            if (placementBefore != null) placements.computeIfAbsent(dim, d -> new HashMap<>()).put(placementKey, placementBefore);
            else if (placements.containsKey(dim)) placements.get(dim).remove(placementKey);
            SurfMod.LOG.warn("Placing {} failed part way: put back as it was", m.fileName(), e);
            return new Placed(List.of(), 0, "Placing " + m.fileName() + " failed part way (" + e.getMessage() + "): nothing was changed"
                + (m.replace() ? ", the map before is as it was" : ""));
        }

        dirty.add(dim);
        geometryEdited(dim);
        if (old != null) {
            Ghosts.stop(level);
            broadcastRemoved(level, oldBrushes.stream().mapToLong(b -> b.id).toArray());
        }
        broadcast(level, added);
        for (SurfNet.Zones piece : zonePackets(dim)) Platform.toLevel(level, piece);
        for (ServerPlayer p : level.players()) sendDecor(p);
        Times.sendLevel(level);
        Ghosts.zonesChanged(level);
        rememberUndo(by, added);

        int skipped = 0;
        try {
            if (old != null) Signs.remove(level, g -> g == old);
            if (fault == Fault.SIGNS) throw new IllegalStateException("self-test: the signs failing");
            Signs.place(level, m.group(), m.signs());
        } catch (RuntimeException e) {
            skipped = m.signs().size();
            SurfMod.LOG.warn("The signs of {} weren't all placed (the map is): {}", m.fileName(), e.toString());
        }
        return new Placed(added, skipped, null);
    }

    public static void removeLoadedMaps(ServerLevel level) {
        Integer g = loadedGroup.remove(level.dimension());
        forgetLoaded(level.dimension());
        Ghosts.stop(level);
        if (g != null) removeGroup(level, g);
        dirty.add(level.dimension());
        Times.sendLevel(level);
    }

    /** The loaded map's name, placement, importer version and file hash go (its brushes stay: callers remove them). */
    private static void forgetLoaded(ResourceKey<Level> dim) {
        loadedMap.remove(dim);
        loadedPlace.remove(dim);
        loadedVersion.remove(dim);
        loadedSha.remove(dim);
        loadedCourse.remove(dim);
    }

    /**
     * Where a map's spawn goes in this dimension (blocks), fixed by its first load (or /surf load here) and saved, so
     * every load puts the map, its zones, spawn, teleports and ghosts at the same place. Null if never placed.
     */
    public static V3 placement(ResourceKey<Level> dim, String map) {
        double[] v = placements.getOrDefault(dim, Map.of()).get(map.toLowerCase(Locale.ROOT));
        return v == null ? null : new V3(v[0], v[1], v[2]);
    }

    /** The quarter turns a map was placed with here (0 if never placed or never turned). */
    public static int placementTurns(ResourceKey<Level> dim, String map) {
        double[] v = placements.getOrDefault(dim, Map.of()).get(map.toLowerCase(Locale.ROOT));
        return v == null ? 0 : (int) v[3];
    }

    /** Where the loaded map sits ({origin x, y, z, scale, turns}), or null (none, or loaded before placements were kept). */
    public static double[] loadedPlace(ResourceKey<Level> dim) {
        return loadedPlace.get(dim);
    }

    /** The map loaded here, or "". */
    public static String loadedMap(ResourceKey<Level> dim) {
        return loadedMap.getOrDefault(dim, "");
    }

    /** What the loaded map is: SAVED, LEGACY (a .bsp or format 1 map), or UNKNOWN (played as practice). */
    public static net.martipops.surf.core.LoadedCourse.Kind loadedKind(ResourceKey<Level> dim) {
        return net.martipops.surf.core.LoadedCourse.kind(loadedCourse.get(dim), loadedGroup.getOrDefault(dim, NO_GROUP), loadedMap(dim));
    }

    /** The world's record of what the loaded map is, or null. */
    public static net.martipops.surf.core.LoadedCourse loadedMarker(ResourceKey<Level> dim) {
        return loadedCourse.get(dim);
    }

    /** The loaded saved map's course (name~r<revision>), if loadedKind is SAVED. */
    public static String savedCourse(ResourceKey<Level> dim) {
        var m = loadedCourse.get(dim);
        return m == null ? "" : m.course();
    }

    // --- times ---

    /** A client finished a run (trusted, like the positions it sends): announce it and keep the best. */
    public static void finished(ServerPlayer p, long ticks, double tickRate, Style style, String physicsTag, List<RunTimer.Split> splits,
                                int track) {
        if (ticks <= 0 || !(tickRate >= MIN_TICK_RATE && tickRate <= MAX_TICK_RATE) || !Physics.isTag(physicsTag)) return;
        ResourceKey<Level> dim = p.level().dimension();
        // A bonus finish needs that bonus here: its start and end.
        boolean hasTrack = zones(dim).stream().anyMatch(z -> z.kind() == Zone.Kind.START && z.track() == track)
            && zones(dim).stream().anyMatch(z -> z.kind() == Zone.Kind.END && z.track() == track);
        if (track != Zone.MAIN && !hasTrack) return;
        // Older movement code (an old Fabric client: only NeoForge checks the mod protocol on joining) sets no times
        // here, checked or not: its times would sit on boards with this code's.
        int movement = Physics.movement(physicsTag);
        if (movement != Physics.MOVEMENT) {
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time " + RunTimer.format(ticks / tickRate)
                + " wasn't counted: your mc-surf moves with other movement code (version " + movement + ", this server's is "
                + Physics.MOVEMENT + "). Update it to set times here."));
            return;
        }
        double now = clock(), from = runFrom(p, now, ticks / tickRate);
        // Unchecked, the server's view of the start isn't relied on: no pin (one left from an earlier run isn't this one's).
        if (!ServerRules.get().checkRuns()) {
            record(p, ticks, tickRate, style, physicsTag, splits, track, true, from, null);
            return;
        }
        judge(p, new PendingFinish(ticks, tickRate, style, physicsTag, List.copyOf(splits), track, now, from), now);
    }

    /**
     * A course edit stops a run counting if it came after the run began: when a run reported now, seconds long, began
     * (clock()). When the server saw the start left (RunCheck): an edit and that are on one clock, so a zone placed just
     * before the run doesn't count against it. Else (no check seen) what the run's time says.
     */
    private static double runFrom(ServerPlayer p, double now, double seconds) {
        RunCheck c = runChecks.get(p.getUUID());
        double left = c == null ? Double.NaN : c.leftStart();
        return Double.isNaN(left) ? now - seconds : left;
    }

    public static final String SAVED_MAP_PRACTICE = "practice, saved maps have no boards in this version";

    /**
     * Why a run under this physics and style couldn't count on the saved map's course here (core/CourseRules: its
     * scale, required physics and styles), or null if it could. Only the loaded map's record, for exactly this course,
     * says what they are: rules not known (a record from before they were kept, or another course) count as not met.
     */
    public static String savedRulesRefusal(ResourceKey<Level> dim, String course, String physicsTag, Style style) {
        var marker = loadedCourse.get(dim);
        if (marker == null || !marker.isSaved() || !marker.course().equals(course) || marker.rules() == null) {
            return "this map's scale, physics and styles aren't known here: load it again";
        }
        return marker.rules().refusal(physicsTag, style);
    }
    public static final String EDITED_DURING_RUN ="the course was changed during your run (built, edited or loaded): run it again";

    /**
     * Each saved map's isolated world, by dimension and group (CourseWorld.Cache; server thread only): one cache a
     * placement, so two maps in a dimension don't make each other's world again every tick.
     */
    private static final Map<ResourceKey<Level>, Map<Integer, net.martipops.surf.core.CourseWorld.Cache>> timedWorlds = new HashMap<>();

    /** The isolated world of group g here, kept until its brushes or the zones change. */
    private static net.martipops.surf.core.CourseWorld isolatedWorld(ResourceKey<Level> dim, int g) {
        return timedWorlds.computeIfAbsent(dim, k -> new HashMap<>()).computeIfAbsent(g, k -> new net.martipops.surf.core.CourseWorld.Cache())
            .isolated(brushes(dim), zones(dim), g);
    }

    /**
     * The zones a timed run on track here sees (core CourseWorld.timedZones), as the client's timer: on a saved map's
     * track its placement's own and nothing else inside its play volume; all of them on any other track.
     */
    private static List<Zone> timedZones(ResourceKey<Level> dim, int track) {
        List<Zone> zones = zones(dim);
        int g = net.martipops.surf.core.CourseWorld.isolatedGroup(zones, track);
        return g == net.martipops.surf.core.CourseWorld.OPEN ? zones : isolatedWorld(dim, g).timedZones(zones);
    }

    /** A saved map's count of what else is inside its play volume, for the isolated world it was counted for. */
    private record Eligible(net.martipops.surf.core.CourseWorld world, net.martipops.surf.core.Eligibility count) {}
    /** By dimension and group. */
    private static final Map<ResourceKey<Level>, Map<Integer, Eligible>> eligible = new HashMap<>();
    /** Solid blocks counted at most: past this the count says "at least" this many (a huge volume in solid ground). */
    static final int MAX_COUNTED_BLOCKS = 1_000_000;
    /** Blocks looked at in one count at most (in sections that aren't all air), so a count never stalls the server. */
    static final long MAX_SCANNED_BLOCKS = 16_000_000;

    /**
     * What else is inside the play volume of the saved map that times track here (core/Eligibility, plan I1): world
     * blocks with collision in loaded chunks, other brushes, other zones. Counted once and kept until a brush or zone
     * changes (the isolated world is then a new one); a block changing inside moves the count by one (blockChanged).
     * Null on an open track.
     */
    static net.martipops.surf.core.Eligibility eligibility(ServerLevel level, int track) {
        int g = net.martipops.surf.core.CourseWorld.isolatedGroup(zones(level.dimension()), track);
        return g == net.martipops.surf.core.CourseWorld.OPEN ? null : eligibilityOf(level, g);
    }

    /** The same for the saved map placed as group g (the placement's own message: whichever map owns main). */
    static net.martipops.surf.core.Eligibility eligibilityOf(ServerLevel level, int g) {
        ResourceKey<Level> dim = level.dimension();
        List<Zone> zones = zones(dim);
        net.martipops.surf.core.CourseWorld world = isolatedWorld(dim, g);
        Map<Integer, Eligible> here = eligible.computeIfAbsent(dim, k -> new HashMap<>());
        Eligible e = here.get(g);
        if (e != null && e.world() == world) return e.count();
        long started = System.nanoTime();
        net.martipops.surf.core.Eligibility count = world.foreign(brushes(dim).all(), zones, solidBlocks(level, world.volume()));
        SurfMod.LOG.info("Saved map group {} in {}: {} ({} ms)", g, dim.identifier(), count.note(), (System.nanoTime() - started) / 1_000_000);
        here.put(g, new Eligible(world, count));
        return count;
    }

    /** Whether a block in this state at pos has collision (counts as a solid inside a play volume). */
    private static boolean solid(ServerLevel level, BlockPos pos, BlockState st) {
        return !st.isAir() && !st.getCollisionShape(level, pos).isEmpty();
    }

    /**
     * Blocks with collision inside the volume (blocks), in loaded chunks; sections of only air are skipped whole. At
     * most MAX_COUNTED_BLOCKS solids, or MAX_SCANNED_BLOCKS looked at: past either the count is what it had reached,
     * a floor (a volume that big in solid ground has plenty inside either way).
     */
    private static int solidBlocks(ServerLevel level, double[] v) {
        if (v == null) return 0;
        int x0 = (int) Math.floor(v[0]), y0 = (int) Math.floor(v[1]), z0 = (int) Math.floor(v[2]);
        int x1 = (int) Math.ceil(v[3]) - 1, y1 = (int) Math.ceil(v[4]) - 1, z1 = (int) Math.ceil(v[5]) - 1;
        int count = 0;
        long scanned = 0;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
            for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    if (sections[i].hasOnlyAir()) continue;
                    int by = chunk.getSectionYFromSectionIndex(i) << 4;
                    int ly0 = Math.max(y0, by), ly1 = Math.min(y1, by + 15);
                    if (ly0 > ly1) continue;
                    int lx0 = Math.max(x0, cx << 4), lx1 = Math.min(x1, (cx << 4) + 15);
                    int lz0 = Math.max(z0, cz << 4), lz1 = Math.min(z1, (cz << 4) + 15);
                    for (int y = ly0; y <= ly1; y++) {
                        for (int x = lx0; x <= lx1; x++) {
                            for (int z = lz0; z <= lz1; z++) {
                                if (++scanned > MAX_SCANNED_BLOCKS) return count;
                                if (!solid(level, m.set(x, y, z), sections[i].getBlockState(x & 15, y & 15, z & 15))) continue;
                                if (++count >= MAX_COUNTED_BLOCKS) return count;
                            }
                        }
                    }
                }
            }
        }
        return count;
    }

    /** The server's own view of each surfer's run (RunCheck), and finishes waiting on it. */
    private static final Map<UUID, RunCheck> runChecks = new HashMap<>();
    /** from: how early the run may have begun (runFrom). */
    private record PendingFinish(long ticks, double tickRate, Style style, String physicsTag, List<RunTimer.Split> splits, int track,
                                 double firstAsked, double from) {}
    private static final Map<UUID, PendingFinish> pendingFinishes = new HashMap<>();
    /** Why the last finish was refused, or null (for the singleplayer self-test). */
    public static volatile String lastRefusal;

    /** The clock runs are checked by, seconds. */
    private static double clock() {
        return System.nanoTime() / NANOS_PER_SECOND;
    }

    private static final double NANOS_PER_SECOND = 1e9;

    /** Each server tick: where every surfer is, for their run check; then the finishes waiting on it. */
    public static void observeRuns(MinecraftServer server) {
        double now = clock();
        // Zones or ramps changed: which sections are the course's is worked out here, once, not in the block hook.
        for (ResourceKey<Level> dim : List.copyOf(coverStale)) cover(dim);
        // A changed course may be another built revision (Runs.course): its players get its board, once a tick.
        for (ResourceKey<Level> dim : boardsStale) {
            ServerLevel level = server.getLevel(dim);
            if (level != null) Times.sendLevel(level);
        }
        boardsStale.clear();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            RunCheck c = runChecks.computeIfAbsent(p.getUUID(), k -> new RunCheck());
            if (!surfing(p)) {
                c.reset();
                pendingFinishes.remove(p.getUUID());
                pins.remove(p.getUUID());
                pinnedAt.remove(p.getUUID());
                continue;
            }
            ResourceKey<Level> dim = p.level().dimension();
            c.observe(zones(dim), t -> timedZones(dim, t), now, p.getX(), p.getY(), p.getZ());
            pinRun(p, dim, c);
            PendingFinish f = pendingFinishes.get(p.getUUID());
            if (f != null) judge(p, f, now);
        }
    }

    /** A new world for the player (joined, changed dimension): their run starts over. */
    public static void resetRunCheck(ServerPlayer p) {
        RunCheck c = runChecks.get(p.getUUID());
        if (c != null) c.reset();
        pendingFinishes.remove(p.getUUID());
        pins.remove(p.getUUID());
    }

    /** Each surfer's run as it was when the server saw it leave its start (core/RunPin, plan I3). */
    private static final Map<UUID, net.martipops.surf.core.RunPin> pins = new HashMap<>();
    private static final Map<UUID, Double> pinnedAt = new HashMap<>();

    /**
     * After the run check's tick: a run that has just left its start is pinned (its course, placement, the world it's
     * verified against and the rules in force); one that hasn't begun has no pin. A finish is checked against it
     * (record), and verified against its world (Runs).
     */
    private static void pinRun(ServerPlayer p, ResourceKey<Level> dim, RunCheck c) {
        UUID id = p.getUUID();
        double left = c.leftStart();
        if (Double.isNaN(left)) {
            pins.remove(id);
            pinnedAt.remove(id);
            return;
        }
        Double at = pinnedAt.get(id);
        if (at != null && at == left) return;
        pinnedAt.put(id, left);
        int track = c.track();
        Runs.Course course = Runs.course(dim, track);
        if (course == null) {
            pins.remove(id);
            return;
        }
        List<Zone> zones = zones(dim);
        int g = net.martipops.surf.core.CourseWorld.isolatedGroup(zones, track);
        // A saved map's isolated world is made new on any change, so this one stays as it was; an open world reads the
        // live dimension, and any edit since the start voids the run anyway (record's editedAt).
        net.martipops.surf.core.CourseWorld world = g == net.martipops.surf.core.CourseWorld.OPEN ? null
            : isolatedWorld(dim, g);
        // What else is inside its play volume, checked again at each run start (plan I1; kept until something there changes).
        net.martipops.surf.core.Eligibility count = world == null ? null : eligibility(p.level(), track);
        pins.put(id, new net.martipops.surf.core.RunPin(track, course.key(), course.origin(), course.scale(), course.turns(), world,
            ServerRules.get(), count));
    }

    /** The player's pinned run (pinRun), or null: what Runs verifies a finish against. */
    static net.martipops.surf.core.RunPin pin(ServerPlayer p) {
        return pins.get(p.getUUID());
    }

    private static void judge(ServerPlayer p, PendingFinish f, double now) {
        RunCheck c = runChecks.computeIfAbsent(p.getUUID(), k -> new RunCheck());
        List<Integer> cps = f.splits().stream().map(RunTimer.Split::index).toList();
        // Only the pushes this run can feel (an isolated run: its placement's own).
        ResourceKey<Level> dim = p.level().dimension();
        double top = RunCheck.topSpeed(f.physicsTag(), c.zones(zones(dim), t -> timedZones(dim, t)));
        RunCheck.Verdict v = c.finish(now, f.firstAsked(), f.track(), f.ticks() / f.tickRate(), cps, top);
        switch (v.outcome()) {
            case WAIT -> pendingFinishes.put(p.getUUID(), f);
            case REFUSED -> {
                pendingFinishes.remove(p.getUUID());
                Runs.refused(p);
                if (Bots.is(p)) Bots.refused(p, v.reason());
                lastRefusal = v.reason();
                String time = RunTimer.format(f.ticks() / f.tickRate());
                SurfMod.LOG.info("Finish refused: {} {} on track {}: {}", p.getName().getString(), time, f.track(), v.reason());
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time " + time + " wasn't counted: " + v.reason() + ".")
                    .withStyle(net.minecraft.ChatFormatting.RED));
            }
            case OK -> {
                pendingFinishes.remove(p.getUUID());
                // A run (main course or a bonus, standard or custom physics) goes on the board only once its
                // recording reproduces under the physics it was set with (Runs, RunVerify).
                // The run's pin, taken now: OK means the run check saw this run leave its start, and pinRun pinned it on
                // that tick (before this judge). Taken when the finish came, it could still be the run before's (the
                // leaving and the finish arriving together after a hitch).
                net.martipops.surf.core.RunPin pin = pins.get(p.getUUID());
                boolean recorded = Runs.finished(p, f.ticks(), f.tickRate(), f.style(), f.track(), f.physicsTag(), pin,
                        () -> record(p, f.ticks(), f.tickRate(), f.style(), f.physicsTag(), f.splits(), f.track(), false, f.from(), pin));
                if (!recorded) record(p, f.ticks(), f.tickRate(), f.style(), f.physicsTag(), f.splits(), f.track(), true, f.from(), pin);
            }
        }
    }

    /**
     * A finish that passed (or wasn't checked): boards, ghosts, the announcement. keepRecording: ask Runs to keep its
     * recording (false when Runs already has it, having verified it before calling this). from: how early the run may
     * have begun (runFrom). False if the finish isn't counted after all, or its board refused it (then no recording is
     * kept either: no ghost without a ranked time). pin: the run as it left its start (pinRun), or null if the server
     * saw no start: a finish whose course, placement or physics is no longer the pin's isn't counted.
     */
    private static boolean record(ServerPlayer p, long ticks, double tickRate, Style style, String physicsTag, List<RunTimer.Split> splits,
                                  int track, boolean keepRecording, double from, net.martipops.surf.core.RunPin pin) {
        ResourceKey<Level> dim = p.level().dimension();
        double seconds = ticks / tickRate;
        // A load test bot's finish (Bots): counted there, never on a board, kept or announced.
        if (Bots.is(p)) {
            Bots.verified(p, seconds);
            return true;
        }
        // A run is of the course as it was when it began: an edit since (a ramp, a zone, a map) and it isn't counted,
        // up to the moment it would go on the board (a verified one waited for its recording).
        if (editedAt(dim) >= from) {
            lastRefusal = EDITED_DURING_RUN;
            SurfMod.LOG.info("Finish not counted: {} {} on track {}: {}", p.getName().getString(), RunTimer.format(seconds), track, EDITED_DURING_RUN);
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time " + RunTimer.format(seconds) + " wasn't counted: "
                + EDITED_DURING_RUN + ".").withStyle(net.minecraft.ChatFormatting.RED));
            return false;
        }
        // Times set with other physics than the server's standard go on a board of their own, and keep no ghost.
        // Bonus runs keep no ghost yet either: ghosts race from the main start.
        String board = ServerRules.get().board(physicsTag, mode(p) == SurfMode.BHOP);
        String name = p.getName().getString();
        // The track's own course: a bonus built beside a loaded map is the built course's, not the map's.
        Runs.Course course = Runs.course(dim, track);
        // The run is of what it was pinned to at its start (plan I3): another course or placement here now (a map loaded,
        // unloaded or placed again), or other physics (a rules reload), and it isn't counted.
        if (pin != null) {
            String changed = course == null ? net.martipops.surf.core.RunPin.COURSE_CHANGED
                : pin.voidReason(track, course.key(), course.origin(), course.scale(), course.turns(), ServerRules.get(), physicsTag, mode(p) == SurfMode.BHOP);
            if (changed != null) {
                lastRefusal = changed;
                SurfMod.LOG.info("Finish not counted: {} {} on track {}: {}", name, RunTimer.format(seconds), track, changed);
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time " + RunTimer.format(seconds) + " wasn't counted: "
                    + changed + ".").withStyle(net.minecraft.ChatFormatting.RED));
                return false;
            }
        }
        // A saved map's runs are practice in this version: they'd collide with the world around the map too, so a board
        // keyed by the file alone would rank what the file doesn't hold (plan I1). Verified all the same; no board.
        if (course != null && course.practice()) {
            lastRefusal = SAVED_MAP_PRACTICE;
            // What its board will hold the run to, once saved maps rank: said now, so a player knows.
            String rules = savedRulesRefusal(dim, course.key(), physicsTag, style);
            // What else was inside its play volume at the run's start (plan I1): passable, or, isolatedSolids=refuse, why
            // it wouldn't rank.
            net.martipops.surf.core.Eligibility inside = pin == null ? null : pin.eligibility();
            String solids = inside == null ? null : inside.refusal(pin.rules());
            String isolated = inside == null || inside.total() == 0 ? "" : " Isolated: " + inside.note() + ".";
            if (solids != null) rules = rules == null ? solids : rules + "; " + solids;
            SurfMod.LOG.info("{} finished {} in {} (practice: a saved map{})", p.getName().getString(), course.key(), RunTimer.format(seconds),
                rules == null ? "" : "; " + rules);
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("You finished in " + RunTimer.format(seconds) + ": "
                + SAVED_MAP_PRACTICE + (rules == null ? "" : " (and " + rules + ")") + "." + (solids == null ? isolated : ""))
                .withStyle(net.minecraft.ChatFormatting.GRAY));
            return false;
        }
        String note = "";
        Leaderboard.Result r = null;
        net.martipops.surf.core.BoardStore.Submitted sub = course == null ? null
            : Times.submit(server, Times.boardKey(Times.trackKey(course.key(), track), board), style,
                new Leaderboard.Entry(p.getUUID(), name, ticks, tickRate, System.currentTimeMillis(), List.copyOf(splits)));
        // No ghost without a ranked time: a refused finish (a board that can't be saved) keeps no recording, here nor in
        // Runs.complete, which keeps a verified run's only if this returns true.
        boolean ranked = sub == null || sub.refused() == null;
        if (ranked && keepRecording && board.isEmpty() && track == Zone.MAIN) Runs.finished(p, ticks, tickRate, style, Zone.MAIN, null, null, null);
        if (!ranked) {
            // The board can't be saved (core/BoardStore): nothing ranks, and the player hears why.
            note = " (not saved)";
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("Your time can't be saved: " + sub.refused()));
        } else if (sub != null) {
            r = sub.result();
            String rank = " #" + r.rank() + "/" + r.of();
            if (r.record()) {
                String what = track == Zone.MAIN ? "map record!" : "bonus record!";
                note = r.recordBefore() == null ? " (" + what + ")"
                    : " (" + what + " -" + RunTimer.format(r.recordBefore().seconds() - seconds) + ")";
            } else if (r.personalBest()) {
                note = r.previous() == null ? " (first finish," + rank + ")"
                    : " (personal best, -" + RunTimer.format(r.previous().seconds() - seconds) + "," + rank + ")";
            } else {
                note = " (best " + RunTimer.format(r.previous().seconds()) + "," + rank + ")";
            }
            if (r.personalBest() && track == Zone.MAIN) Times.sendLevel(p.level());
        }
        String tag = (track == Zone.MAIN ? "" : " [" + Zone.trackName(track) + "]")
            + (style == Style.NORMAL ? "" : " [" + style.label + "]") + (board.isEmpty() ? "" : " [custom physics]");
        net.minecraft.network.chat.Component msg = net.minecraft.network.chat.Component.literal(
            name + " finished in " + RunTimer.format(seconds) + tag + note);
        // In chat once for the finisher; for the others here only a record (every finish of every player was a lot of
        // chat on a busy server, and the board shows them).
        boolean everyone = r != null && r.record();
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other == p || everyone && other.level().dimension() == dim) other.sendSystemMessage(msg);
        }
        RunHooks.finished(p, seconds, r);
        net.martipops.surf.api.SurfApi.fireFinish(new net.martipops.surf.api.SurfApi.Finish(p, seconds, style.id,
            course == null ? "" : course.key(), r == null ? 0 : r.rank(), r != null && r.personalBest(), r != null && r.record(), track));
        SurfMod.LOG.info("{} finished in {} ({} steps at {} Hz, {}, {})", name, RunTimer.format(seconds), ticks, tickRate, style.id,
            physicsTag);
        return ranked;
    }

    /** "rank name time" lines for the course here, fastest first (at most n). */
    public static List<String> times(ResourceKey<Level> dim, Style style, int n) {
        List<String> out = new ArrayList<>();
        Runs.Course course = Runs.course(dim);
        if (course == null) return out;
        int i = 0;
        for (Leaderboard.Entry e : Times.view(server, course.key()).top(style, n)) {
            out.add(String.format(Locale.ROOT, "#%d %s %s", ++i, e.name(), RunTimer.format(e.seconds())));
        }
        return out;
    }

    public static int removeGroup(ServerLevel level, int group) {
        Signs.remove(level, g -> g == group);
        removeDecor(level, g -> g == group);
        if (zones(level.dimension()).removeIf(z -> z.group() == group)) zonesChanged(level);
        long[] ids = brushes(level.dimension()).all().stream().filter(b -> b.group == group).mapToLong(b -> b.id).toArray();
        return remove(level, ids);
    }

    /**
     * Removes every imported map (groups from 1 up) and its zones; hand-built ramps (0) and generated ones
     * (Generators.GROUP) stay. The brush count removed.
     */
    public static int unloadAll(ServerLevel level) {
        loadedGroup.remove(level.dimension());
        forgetLoaded(level.dimension());
        Ghosts.stop(level);
        dirty.add(level.dimension());
        Signs.remove(level, g -> g > 0);
        removeDecor(level, g -> g > 0);
        if (zones(level.dimension()).removeIf(z -> z.group() > 0)) zonesChanged(level);
        else Times.sendLevel(level);
        long[] ids = brushes(level.dimension()).all().stream().filter(b -> b.group > 0).mapToLong(b -> b.id).toArray();
        return remove(level, ids);
    }

    /**
     * A clean slate for this dimension (a debug reset): every brush and zone, the loaded map, the surf spawn, and the
     * players' selections and undo history go; the players here go back to vanilla movement. Best times stay.
     */
    public static int wipe(ServerLevel level) {
        int n = clear(level);
        loadedGroup.remove(level.dimension());
        forgetLoaded(level.dimension());
        placements.remove(level.dimension());
        Ghosts.stop(level);
        spawns.remove(level.dimension());
        dirty.add(level.dimension());
        for (ServerPlayer p : level.players()) {
            selections.remove(p.getUUID());
            undo.remove(p.getUUID());
            sendSelection(p);
            setMode(p, SurfMode.VANILLA, true);
        }
        return n;
    }

    public static int clear(ServerLevel level) {
        return clear(level, true);
    }

    /**
     * Everything in the dimension gone. runsToo: its built courses' saved runs and times with it (/surf clear); the
     * self-test's ramps clear without (they're built again just as before, and the load test's bots replay a run kept
     * on one: its course comes back the same).
     */
    public static int clear(ServerLevel level, boolean runsToo) {
        if (runsToo) Runs.courseCleared(level);
        Generators.clear(level, true); // its brushes go with the rest below
        Signs.remove(level, g -> true);
        removeDecor(level, g -> true);
        // The loaded map's brushes and zones go too: it's no longer loaded, or a course built next would be taken
        // for it (its board, runs and ghosts).
        loadedGroup.remove(level.dimension());
        forgetLoaded(level.dimension());
        Ghosts.stop(level);
        if (!zones(level.dimension()).isEmpty()) {
            zones(level.dimension()).clear();
            zonesChanged(level);
        }
        long[] ids = brushes(level.dimension()).all().stream().mapToLong(b -> b.id).toArray();
        int n = remove(level, ids);
        // A course built next starts from the blocks as they are: every built revision's board and runs went above
        // (Runs.courseCleared), so none can come back, and the ledger, epoch and sections left start again.
        courseBlocks.remove(level.dimension());
        dirty.add(level.dimension());
        Times.sendLevel(level);
        return n;
    }

    // --- spawn ---

    public static void setSpawn(ServerLevel level, Vec3 at, float yaw) {
        spawns.put(level.dimension(), new double[] {at.x, at.y, at.z, yaw});
        dirty.add(level.dimension());
    }

    /** x, y, z, yaw, or null. */
    public static double[] spawn(ResourceKey<Level> dim) {
        return spawns.get(dim);
    }

    // --- selections ---

    public static Selection selection(ServerPlayer p) {
        return selections.computeIfAbsent(p.getUUID(), u -> new Selection());
    }

    public static void sendSelection(ServerPlayer p) {
        Selection s = selection(p);
        long[] pts = s.spline == null ? new long[0] : s.spline.stream().mapToLong(BlockPos::asLong).toArray();
        Platform.toPlayer(p, new SurfNet.Selection(
            s.pos1 == null ? Long.MIN_VALUE : s.pos1.asLong(), s.pos2 == null ? Long.MIN_VALUE : s.pos2.asLong(), pts,
            s.splineWidth, s.splineHeight));
    }

    // --- sync ---

    /**
     * The dimension's zones as packets (each within PACKET_BUDGET; first and last marked): any number of zones syncs,
     * as long as each zone alone fits, which a placement checks first (zoneTooBig).
     */
    private static List<SurfNet.Zones> zonePackets(ResourceKey<Level> dim) {
        List<byte[]> pieces = Zone.encodeChunks(zones(dim), PACKET_BUDGET);
        List<SurfNet.Zones> out = new ArrayList<>(pieces.size());
        for (int i = 0; i < pieces.size(); i++) out.add(new SurfNet.Zones(i == 0, i == pieces.size() - 1, pieces.get(i)));
        return out;
    }

    /** Null if every zone can be sent (each alone within a packet), else why not. */
    public static String zoneTooBig(List<Zone> list) {
        for (Zone z : list) {
            if (!z.fits(PACKET_BUDGET)) return "A zone of the map is too big to send to players (its shapes): nothing was changed";
        }
        return null;
    }

    /** Everything in the player's dimension, from scratch (on join and on changing dimension). */
    public static void syncAll(ServerPlayer p) {
        ServerRules.send(p);
        for (SurfNet.Zones piece : zonePackets(p.level().dimension())) Platform.toPlayer(p, piece);
        Times.send(p);
        Placing.drop(p);
        sendDecor(p);
        List<Brush> all = new ArrayList<>(brushes(p.level().dimension()).all());
        if (all.isEmpty()) {
            Platform.toPlayer(p, new SurfNet.Brushes(true, BrushSet.encode(List.of())));
            return;
        }
        boolean first = true;
        for (int i = 0; i < all.size(); i += BRUSHES_PER_PACKET) {
            List<Brush> chunk = all.subList(i, Math.min(all.size(), i + BRUSHES_PER_PACKET));
            for (byte[] data : BrushSet.encodeChunks(chunk, PACKET_BUDGET)) {
                Platform.toPlayer(p, new SurfNet.Brushes(first, data));
                first = false;
            }
        }
    }

    private static void broadcast(ServerLevel level, List<Brush> added) {
        for (int i = 0; i < added.size(); i += BRUSHES_PER_PACKET) {
            List<Brush> chunk = added.subList(i, Math.min(added.size(), i + BRUSHES_PER_PACKET));
            for (byte[] data : BrushSet.encodeChunks(chunk, PACKET_BUDGET)) Platform.toLevel(level, new SurfNet.Brushes(false, data));
        }
    }

    // --- saving ---

    static Path file(ResourceKey<Level> dim, String ext) {
        Path dir = server.getWorldPath(DIR);
        String name = dim.identifier().getNamespace() + "_" + dim.identifier().getPath().replace('/', '_');
        return dir.resolve(name + ext);
    }

    private static void load(ResourceKey<Level> dim) {
        Path f = file(dim, ".brushes");
        BrushSet set = brushes(dim);
        try {
            if (Files.isRegularFile(f)) {
                for (Brush b : BrushSet.decode(Files.readAllBytes(f))) set.add(b);
                nextId = Math.max(nextId, set.maxId() + 1);
                nextGroup = Math.max(nextGroup, set.maxGroup() + 1);
                SurfMod.LOG.info("Loaded {} surf brushes for {}", set.size(), dim.identifier());
            }
            Path zf = file(dim, ".zones");
            boolean modernZones = false;
            if (Files.isRegularFile(zf)) {
                byte[] zb = Files.readAllBytes(zf);
                modernZones = Zone.tagsSaved(zb);
                zones(dim).addAll(Zone.decode(zb));
            }
            Path df = file(dim, ".decor");
            if (Files.isRegularFile(df)) decor(dim).addAll(Decor.decode(Files.readAllBytes(df)));
            // A map's group can have no brushes (a saved map of zones over world blocks): its zones, decor and signs
            // keep its number taken too, or the next load after a restart would share it (and delgroup take both).
            for (Zone z : zones(dim)) nextGroup = Math.max(nextGroup, z.group() + 1);
            for (Decor d : decor(dim)) nextGroup = Math.max(nextGroup, d.group + 1);
            nextGroup = Math.max(nextGroup, Signs.maxGroup(dim) + 1);
            Path bf = file(dim, BLOCKS_FILE);
            if (Files.isRegularFile(bf)) courseBlocks.put(dim, net.martipops.surf.core.CourseBlocks.decode(Files.readString(bf, StandardCharsets.UTF_8)));
            // Which sections are the course's is worked out from the zones and ramps just read, on first use.
            coverStale.add(dim);
            Path lf = file(dim, ".loaded");
            if (Files.isRegularFile(lf)) {
                String[] parts = Files.readString(lf, StandardCharsets.UTF_8).trim().split("\\s+");
                int n = parts.length;
                if (n == LOADED_FIELDS_NAME_ONLY || n == LOADED_FIELDS_NO_VERSION || n == LOADED_FIELDS_NO_TURNS || n == LOADED_FIELDS) {
                    loadedGroup.put(dim, Integer.parseInt(parts[0]));
                    nextGroup = Math.max(nextGroup, loadedGroup.get(dim) + 1);
                    loadedMap.put(dim, parts[1]);
                }
                if (n >= LOADED_FIELDS_NO_VERSION) {
                    double[] v = new double[PLACE_TURNS + 1];
                    for (int i = 0; i < PLACE_TURNS; i++) v[i] = Double.parseDouble(parts[2 + i]);
                    if (n == LOADED_FIELDS) v[PLACE_TURNS] = Integer.parseInt(parts[8]);
                    loadedPlace.put(dim, v);
                }
                if (n >= LOADED_FIELDS_NO_TURNS) {
                    loadedVersion.put(dim, Integer.parseInt(parts[6]));
                    loadedSha.put(dim, parts[7]);
                }
            }
            Path cf = file(dim, COURSE_FILE);
            if (Files.isRegularFile(cf)) {
                // Checked against the loaded map where it's used (loadedKind): one that doesn't match is unknown.
                var marker = net.martipops.surf.core.LoadedCourse.parse(Files.readString(cf, StandardCharsets.UTF_8));
                if (marker != null) loadedCourse.put(dim, marker);
            } else if (loadedMap.containsKey(dim) && !modernZones) {
                // No marker, and zones from before saved maps' zones were tagged: the whole world is from a build before
                // markers, which loaded no saved maps. Its map keeps its own course and boards, as it always had. (With
                // modern zones and no marker, nothing is assumed: it stays unknown, so practice, until worked out.)
                loadedCourse.put(dim, net.martipops.surf.core.LoadedCourse.legacy(loadedGroup.getOrDefault(dim, NO_GROUP), loadedMap.get(dim)));
            }
            Path sp = file(dim, ".spawn");
            if (Files.isRegularFile(sp)) {
                String[] parts = Files.readString(sp, StandardCharsets.UTF_8).trim().split("\\s+");
                if (parts.length >= 4) {
                    double[] v = new double[4];
                    for (int i = 0; i < 4; i++) v[i] = Double.parseDouble(parts[i]);
                    spawns.put(dim, v);
                }
            }
            Path pf = file(dim, ".placements");
            if (Files.isRegularFile(pf)) {
                for (String line : Files.readAllLines(pf, StandardCharsets.UTF_8)) {
                    // x y z [r<turns>] map-name (the name last: it may hold spaces)
                    String[] parts = line.trim().split("\\s+", PLACEMENT_FIELDS);
                    if (parts.length < PLACEMENT_FIELDS) continue;
                    String rest = parts[3];
                    int turns = 0;
                    String[] t = rest.split("\\s+", 2);
                    if (t.length == 2 && t[0].matches(TURNS_MARK + "[0-3]")) {
                        turns = t[0].charAt(1) - '0';
                        rest = t[1];
                    }
                    placements.computeIfAbsent(dim, d -> new HashMap<>()).put(rest.toLowerCase(Locale.ROOT),
                        new double[] {Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), turns});
                }
            }
            migrateTimes(dim);
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.error("Could not read surf brushes for {} ({}): left as they are on disk", dim.identifier(), e.toString());
        }
    }

    /** Old saves kept one best time per player per dimension, in seconds; written into these as milliseconds. */
    private static final double LEGACY_TICK_RATE = 1000;
    private static final String MIGRATED = ".migrated";

    /**
     * Before per-map boards, best times were kept per dimension ({@code <dim>.times}: uuid seconds name). If the
     * dimension has a course, they join the Normal board of its first movement's archive (Times.legacyKey: they were
     * set with movement 1) once, with no splits, and the old file is renamed only after that board is saved.
     */
    private static void migrateTimes(ResourceKey<Level> dim) throws IOException {
        Path tf = file(dim, ".times");
        Runs.Course course = Runs.course(dim);
        if (!Files.isRegularFile(tf) || course == null) return;
        // A practice course (a saved map, or one it can't tell) has no board: the old times aren't its, and they stay
        // in their file for a later start with a course that ranks.
        if (course.practice()) return;
        String board = Times.legacyKey(course.key());
        List<Leaderboard.Entry> old = new ArrayList<>();
        for (String line : Files.readAllLines(tf, StandardCharsets.UTF_8)) {
            String[] parts = line.trim().split("\\s+", 3);
            if (parts.length < 3) continue;
            long ms = Math.round(Double.parseDouble(parts[1]) * LEGACY_TICK_RATE);
            old.add(new Leaderboard.Entry(UUID.fromString(parts[0]), parts[2], ms, LEGACY_TICK_RATE, 0, List.of()));
        }
        int n = old.size();
        // Onto a copy, written first: a board that can't be saved shows none of them (nothing a restart would lose).
        if (!Times.submitAll(server, board, Style.NORMAL, old)) {
            SurfMod.LOG.error("Old best times for {} not moved: the {} board couldn't be saved (tried again next start)", dim.identifier(), board);
            return;
        }
        Files.move(tf, tf.resolveSibling(tf.getFileName() + MIGRATED), StandardCopyOption.REPLACE_EXISTING);
        SurfMod.LOG.info("Moved {} old best time(s) for {} onto the {} board (older movement code)", n, dim.identifier(), board);
    }

    public static void saveAll() {
        if (server == null) return;
        Signs.worldSaved(server);
        for (ResourceKey<Level> dim : new ArrayList<>(dirty)) {
            try {
                // Generated ramps are made again from the graph on load, so only the graph is saved for them.
                write(file(dim, ".brushes"), BrushSet.encode(brushes(dim).all().stream().filter(b -> b.group != Generators.GROUP).toList()));
                write(file(dim, ".zones"), Zone.encode(zones(dim)));
                write(file(dim, ".decor"), Decor.encode(decor(dim)));
                write(file(dim, BLOCKS_FILE), cover(dim).encode().getBytes(StandardCharsets.UTF_8));
                String lm = loadedMap.get(dim);
                double[] pl = loadedPlace.get(dim);
                // Without a placement the line stops at the name; the version and hash need the placement before them.
                String sha = loadedSha.getOrDefault(dim, "");
                String place = pl == null ? "" : String.format(Locale.ROOT, " %s %s %s %s %d %s %d", pl[0], pl[1], pl[2], pl[3],
                    loadedVersion.getOrDefault(dim, 0), sha.isEmpty() ? "-" : sha, (int) pl[PLACE_TURNS]);
                // What the loaded map is, in a file of its own (an older build reads .loaded as before), written first: a
                // stop between the two leaves them disagreeing, which reads as unknown, so practice (LoadedCourse).
                var marker = lm == null ? null : loadedCourse.get(dim);
                write(file(dim, COURSE_FILE), (marker == null ? "" : marker.encode()).getBytes(StandardCharsets.UTF_8));
                write(file(dim, ".loaded"), (lm == null ? "" : loadedGroup.get(dim) + " " + lm + place + "\n").getBytes(StandardCharsets.UTF_8));
                double[] sp = spawns.get(dim);
                if (sp != null) {
                    // Each number as Java writes a double (it reads back exactly): a saved map's spawn is exact.
                    write(file(dim, ".spawn"), (sp[0] + " " + sp[1] + " " + sp[2] + " " + sp[3] + "\n").getBytes(StandardCharsets.UTF_8));
                }
                StringBuilder anchors = new StringBuilder();
                for (Map.Entry<String, double[]> e : placements.getOrDefault(dim, Map.of()).entrySet()) {
                    double[] v = e.getValue();
                    anchors.append(v[0]).append(' ').append(v[1]).append(' ').append(v[2]).append(' ').append(TURNS_MARK).append((int) v[3])
                        .append(' ').append(e.getKey()).append('\n');
                }
                write(file(dim, ".placements"), anchors.toString().getBytes(StandardCharsets.UTF_8));
                dirty.remove(dim);
            } catch (IOException e) {
                SurfMod.LOG.error("Could not save surf brushes for {}: {}", dim.identifier(), e.toString());
            }
        }
        Generators.saveAll();
    }

    /** Written next to the target, then renamed over it, so a crash never leaves half a file. */
    static void write(Path target, byte[] data) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".partial");
        Files.write(tmp, data);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
