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
        DatapackMaps.clear(); // this server's datapacks are copied in afresh (mapsDir syncs them)
        MapSeed.seed(s);
        ServerRules.start(s);
        brushes.clear();
        decor.clear();
        spawns.clear();
        zones.clear();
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
        Generators.clearAll();
        GenCommands.clear();
        Builder.clear();
        for (ServerLevel level : s.getAllLevels()) load(level.dimension());
        for (ServerLevel level : s.getAllLevels()) Generators.load(level);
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
        java.util.Optional<Path> file = MapFolder.find(SurfCommands.mapsDir(server), map);
        if (file.isEmpty()) return; // the file is gone: keep the saved copy
        String sha = SurfCommands.sha1(file.get());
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
            int n = SurfCommands.reimport(level, file.get(), scale, anchor, turns, sha);
            SurfMod.LOG.info("Imported {} again in {}: {}; {} brushes", map, dim.identifier(), why, n);
        } catch (IOException | RuntimeException e) {
            SurfMod.LOG.error("Could not import {} again in {} ({}): kept the saved copy", map, dim.identifier(), e.toString());
        }
    }

    public static void stop() {
        saveAll();
        server = null;
    }

    public static boolean running() {
        return server != null;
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
        ResourceKey<Level> dim = level.dimension();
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

    /** A map's decor (its group's: any it had before is replaced); everyone in the dimension is sent the decor. */
    public static void addDecor(ServerLevel level, Decor d) {
        List<Decor> list = decor(level.dimension());
        boolean had = list.removeIf(x -> x.group == d.group);
        if (d.triangles() == 0 && !had) return;
        if (d.triangles() > 0) list.add(d);
        dirty.add(level.dimension());
        for (ServerPlayer p : level.players()) sendDecor(p);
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
        return nextGroup++;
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
        if (by != null && !added.isEmpty()) {
            long[] ids = added.stream().mapToLong(b -> b.id).toArray();
            Deque<long[]> d = undo.computeIfAbsent(by.getUUID(), u -> new ArrayDeque<>());
            d.push(ids);
            while (d.size() > UNDO_DEPTH) d.removeLast();
        }
        return added;
    }

    public static int remove(ServerLevel level, long[] ids) {
        BrushSet set = brushes(level.dimension());
        List<Long> gone = new ArrayList<>();
        for (long id : ids) if (set.remove(id) != null) gone.add(id);
        if (!gone.isEmpty()) {
            dirty.add(level.dimension());
            geometryEdited(level.dimension());
            long[] all = gone.stream().mapToLong(Long::longValue).toArray();
            // In packets within the budget, as additions are: a big pipe's ids alone can pass a packet's limit.
            for (int i = 0; i < all.length; i += REMOVE_IDS_PER_PACKET) {
                Platform.toLevel(level, new SurfNet.Remove(java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + REMOVE_IDS_PER_PACKET))));
            }
        }
        return gone.size();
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
        Platform.toLevel(level, new SurfNet.Zones(Zone.encode(zones(level.dimension()))));
        Times.sendLevel(level);
    }

    /** Replaces the timer zones of this kind and track (and index, for checkpoints) with this one, a map's too (/surf zone). */
    public static void setTimerZone(ServerLevel level, Zone z) {
        setTimerZone(level, z, false);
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
    }

    /** A map was loaded (by this importer version, from a file with this SHA-1) as this group. */
    public static void mapLoaded(ServerLevel level, String name, int group, V3 origin, double scale, int turns, String sha) {
        loadedMap.put(level.dimension(), name);
        loadedGroup.put(level.dimension(), group);
        loadedPlace.put(level.dimension(), new double[] {origin.x, origin.y, origin.z, scale, turns});
        loadedVersion.put(level.dimension(), BspImport.VERSION);
        loadedSha.put(level.dimension(), sha);
        dirty.add(level.dimension());
        Times.sendLevel(level);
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

    public static void setPlacement(ResourceKey<Level> dim, String map, V3 anchor, int turns) {
        placements.computeIfAbsent(dim, d -> new HashMap<>()).put(map.toLowerCase(Locale.ROOT),
            new double[] {anchor.x, anchor.y, anchor.z, Math.floorMod(turns, Brush.QUARTERS)});
        dirty.add(dim);
    }

    /** Where the loaded map sits ({origin x, y, z, scale, turns}), or null (none, or loaded before placements were kept). */
    public static double[] loadedPlace(ResourceKey<Level> dim) {
        return loadedPlace.get(dim);
    }

    /** The map loaded here, or "". */
    public static String loadedMap(ResourceKey<Level> dim) {
        return loadedMap.getOrDefault(dim, "");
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
        if (!ServerRules.get().checkRuns()) {
            record(p, ticks, tickRate, style, physicsTag, splits, track, true, from);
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

    public static final String EDITED_DURING_RUN = "the course was changed during your run (built, edited or loaded): run it again";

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
                continue;
            }
            c.observe(zones(p.level().dimension()), now, p.getX(), p.getY(), p.getZ());
            PendingFinish f = pendingFinishes.get(p.getUUID());
            if (f != null) judge(p, f, now);
        }
    }

    /** A new world for the player (joined, changed dimension): their run starts over. */
    public static void resetRunCheck(ServerPlayer p) {
        RunCheck c = runChecks.get(p.getUUID());
        if (c != null) c.reset();
        pendingFinishes.remove(p.getUUID());
    }

    private static void judge(ServerPlayer p, PendingFinish f, double now) {
        RunCheck c = runChecks.computeIfAbsent(p.getUUID(), k -> new RunCheck());
        List<Integer> cps = f.splits().stream().map(RunTimer.Split::index).toList();
        double top = RunCheck.topSpeed(f.physicsTag(), zones(p.level().dimension()));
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
                boolean recorded = Runs.finished(p, f.ticks(), f.tickRate(), f.style(), f.track(), f.physicsTag(),
                        () -> record(p, f.ticks(), f.tickRate(), f.style(), f.physicsTag(), f.splits(), f.track(), false, f.from()));
                if (!recorded) record(p, f.ticks(), f.tickRate(), f.style(), f.physicsTag(), f.splits(), f.track(), true, f.from());
            }
        }
    }

    /**
     * A finish that passed (or wasn't checked): boards, ghosts, the announcement. keepRecording: ask Runs to keep its
     * recording (false when Runs already has it, having verified it before calling this). from: how early the run may
     * have begun (runFrom). False if the finish isn't counted after all, or its board refused it (then no recording is
     * kept either: no ghost without a ranked time).
     */
    private static boolean record(ServerPlayer p, long ticks, double tickRate, Style style, String physicsTag, List<RunTimer.Split> splits,
                                  int track, boolean keepRecording, double from) {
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
        String note = "";
        Leaderboard.Result r = null;
        net.martipops.surf.core.BoardStore.Submitted sub = course == null ? null
            : Times.submit(server, Times.boardKey(Times.trackKey(course.key(), track), board), style,
                new Leaderboard.Entry(p.getUUID(), name, ticks, tickRate, System.currentTimeMillis(), List.copyOf(splits)));
        // No ghost without a ranked time: a refused finish (a board that can't be saved) keeps no recording, here nor in
        // Runs.complete, which keeps a verified run's only if this returns true.
        boolean ranked = sub == null || sub.refused() == null;
        if (ranked && keepRecording && board.isEmpty() && track == Zone.MAIN) Runs.finished(p, ticks, tickRate, style, Zone.MAIN, null, null);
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
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other.level().dimension() == dim) other.sendSystemMessage(msg);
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
        Runs.courseCleared(level);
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

    /** Everything in the player's dimension, from scratch (on join and on changing dimension). */
    public static void syncAll(ServerPlayer p) {
        ServerRules.send(p);
        Platform.toPlayer(p, new SurfNet.Zones(Zone.encode(zones(p.level().dimension()))));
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
            if (Files.isRegularFile(zf)) zones(dim).addAll(Zone.decode(Files.readAllBytes(zf)));
            Path df = file(dim, ".decor");
            if (Files.isRegularFile(df)) decor(dim).addAll(Decor.decode(Files.readAllBytes(df)));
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
        String board = Times.legacyKey(course.key());
        int n = 0;
        for (String line : Files.readAllLines(tf, StandardCharsets.UTF_8)) {
            String[] parts = line.trim().split("\\s+", 3);
            if (parts.length < 3) continue;
            long ms = Math.round(Double.parseDouble(parts[1]) * LEGACY_TICK_RATE);
            Times.board(server, board).submit(Style.NORMAL,
                new Leaderboard.Entry(UUID.fromString(parts[0]), parts[2], ms, LEGACY_TICK_RATE, 0, List.of()));
            n++;
        }
        if (!Times.save(server, board)) {
            SurfMod.LOG.error("Old best times for {} not moved: the {} board couldn't be saved (tried again next start)", dim.identifier(), board);
            return;
        }
        Files.move(tf, tf.resolveSibling(tf.getFileName() + MIGRATED), StandardCopyOption.REPLACE_EXISTING);
        SurfMod.LOG.info("Moved {} old best time(s) for {} onto the {} board (older movement code)", n, dim.identifier(), board);
    }

    public static void saveAll() {
        if (server == null) return;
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
                write(file(dim, ".loaded"), (lm == null ? "" : loadedGroup.get(dim) + " " + lm + place + "\n").getBytes(StandardCharsets.UTF_8));
                double[] sp = spawns.get(dim);
                if (sp != null) {
                    write(file(dim, ".spawn"), String.format(Locale.ROOT, "%f %f %f %f%n", sp[0], sp[1], sp[2], sp[3]).getBytes(StandardCharsets.UTF_8));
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
