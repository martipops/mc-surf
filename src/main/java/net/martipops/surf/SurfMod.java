package net.martipops.surf;

import java.util.List;
import java.util.function.Supplier;
import net.martipops.surf.net.SurfNet;
import net.martipops.surf.server.Ghosts;
import net.martipops.surf.server.Runs;
import net.martipops.surf.server.ServerSurf;
import net.martipops.surf.server.SurfCommands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The mod, loader-neutral: what each loader's entry point (src/neoforge/java, src/fabric/java) wires to its events and
 * packet registry, so both loaders run the same code.
 */
public final class SurfMod {
    public static final String ID = "mcsurf";
    public static final Logger LOG = LoggerFactory.getLogger("mc-surf");
    /** The largest brush packet accepted. */
    public static final int MAX_PACKET_BYTES = 1 << 20;
    public static final String RAMP_TOOL_NAME = "ramp_tool";
    /**
     * The packet protocol version both sides must share. 27: Zones come in pieces (first, last); 26: Board says whether
     * the course ranks; 25: 3-point arcs (a kind ordinal older builds don't have)
     * and auto arcs (a NaN curvature or bend), BuildView carries each point's kind and whether a link has its own
     * segment; 24: Zones carry each zone's saved course (zone format 5); 23: the save dialog (DraftDialog, DraftSave,
     * DraftResult); 22: movement 3 (Physics.MOVEMENT: the tracer's leave fix);
     * 21: ProfileInfo carries a drawn profile's section; 19: movement 2 (the rampbug fixes; Physics.MOVEMENT), so a
     * client with the old movement code can't join a server judging runs with the new; 16: zone screen packets (ZoneQuery,
     * ZoneInfo, ZoneEdit); 15: joints in NodeInfo, NodeEdit
     * and BuildView; 14: BuildView carries each link's curve, bend
     * and pieces; 13: NodeInfo/NodeEdit carry place, bank, bias and
     * segments, SegmentEdit; 12: BuildView, Build, NodeQuery by id; 10: push zones; 9: Finish carries the track; 8: NodeQuery, NodeInfo, NodeEdit (the node panel); 7: RunControl; 6: Mode, Finish and Board carry the physics
     * tag; 5: Rules; 4: Preview; 3: Board; 2: Mode and Finish carry the style.
     */
    public static final String PROTOCOL = "27";
    /** Game masters' commands (26.4 dropped Commands.LEVEL_GAMEMASTERS; stonecutter.gradle.kts swaps this in). */
    public static final net.minecraft.server.permissions.PermissionCheck GAMEMASTERS =
        new net.minecraft.server.permissions.PermissionCheck.Require(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);

    /** The Ramp Tool, set by the loader's registration. */
    public static Supplier<Item> RAMP_TOOL = () -> null;
    /** The ramp node items by kind (each loader sets this when it registers them). */
    public static java.util.function.Function<net.martipops.surf.core.gen.Node.Kind, Item> NODE_ITEMS = k -> null;

    public static Item nodeItem(net.martipops.surf.core.gen.Node.Kind k) {
        return NODE_ITEMS.apply(k);
    }

    /** The zone items by kind (each loader sets this when it registers them). */
    public static java.util.function.Function<ZoneBlock.Kind, Item> ZONE_ITEMS = k -> null;

    public static Item zoneItem(ZoneBlock.Kind k) {
        return ZONE_ITEMS.apply(k);
    }
    /** The replay ghost's entity type, set by the loader's registration (under GhostEntity.KEY). */
    public static Supplier<net.minecraft.world.entity.EntityType<net.martipops.surf.server.GhostEntity>> GHOST = () -> null;

    private SurfMod() {}

    // --- server events ---

    public static void serverStarted(MinecraftServer server) {
        net.martipops.surf.server.Times.archiveOldMovement(server);
        ServerSurf.start(server);
        net.martipops.surf.server.DraftSaves.start(server);
    }

    public static void serverStopping() {
        net.martipops.surf.server.Bots.shutdown();
        net.martipops.surf.server.DraftSaves.stop();
        ServerSurf.stop();
    }

    public static void levelSaved() {
        ServerSurf.saveAll();
    }

    /** Logged in, or changed dimension: send that dimension's brushes, zones and mode. */
    public static void playerArrived(ServerPlayer p) {
        ServerSurf.syncAll(p);
        ServerSurf.resetRunCheck(p);
        net.martipops.surf.server.Builder.arrived(p);
    }

    public static void playerLeft(ServerPlayer p) {
        ServerSurf.forget(p);
        net.martipops.surf.server.Builder.forget(p);
    }

    public static void serverTick(MinecraftServer server) {
        net.martipops.surf.server.Builder.tick(server);
        Ghosts.tick(server);
        ServerSurf.observeRuns(server);
        net.martipops.surf.server.Runs.tick(server);
        net.martipops.surf.server.Bots.tick(server);
    }

    /** Whether an entity must not join the world (a ghost mannequin loaded back from disk). */
    public static boolean refuseEntity(Entity e) {
        return Ghosts.stale(e);
    }

    /** In a mode the player's own physics decides landings: no fall damage. */
    public static boolean noFallDamage(Entity e) {
        return e instanceof ServerPlayer p && ServerSurf.surfing(p);
    }

    // --- packets from clients ---

    public static void onMode(ServerPlayer p, SurfNet.Mode m) {
        net.martipops.surf.core.Style style = net.martipops.surf.core.Style.orNormal(m.style());
        SurfMode mode = SurfMode.byId(m.mode());
        // The server's rules: a style it doesn't allow goes back to Normal; no surf in survival if it says so.
        if (mode.active() && !net.martipops.surf.server.ServerRules.maySurf(p)) {
            p.sendSystemMessage(net.minecraft.network.chat.Component.literal("This server allows surf and bhop only in creative."));
            ServerSurf.setMode(p, SurfMode.VANILLA, true);
            return;
        }
        if (!net.martipops.surf.server.ServerRules.get().allows(style)) {
            ServerSurf.setMode(p, mode, false);
            ServerSurf.refuseStyle(p);
            return;
        }
        ServerSurf.setMode(p, mode, false);
        ServerSurf.setPhysics(p, m.physics());
        ServerSurf.setStyle(p, style);
    }

    public static void onFinish(ServerPlayer p, SurfNet.Finish f) {
        List<net.martipops.surf.core.RunTimer.Split> splits = new java.util.ArrayList<>();
        for (int i = 0; i + 1 < f.splits().length; i += 2) splits.add(new net.martipops.surf.core.RunTimer.Split((int) f.splits()[i], f.splits()[i + 1]));
        ServerSurf.finished(p, f.ticks(), f.tickRate(), net.martipops.surf.core.Style.orNormal(f.style()), f.physics(), splits, f.track());
    }

    public static void onRunUpload(ServerPlayer p, SurfNet.RunUpload u) {
        Runs.received(p, u);
    }

    public static void onRequestMaps(ServerPlayer p) {
        MinecraftServer server = p.level().getServer();
        Platform.toPlayer(p, new SurfNet.MapList(SurfCommands.mapFiles(server), ServerSurf.loadedMap(p.level().dimension()),
            net.martipops.surf.server.ServerRules.mayLoadMaps(p), SurfCommands.mapsDir(server).toString()));
    }

    /** R: to the start of the track the player last stood in the start of; with no such start, the surf spawn. */
    public static void onReset(ServerPlayer p, SurfNet.Reset r) {
        int track = Math.max(net.martipops.surf.core.Zone.MAIN, Math.min(net.martipops.surf.core.Zone.MAX_TRACK, r.track()));
        if (!net.martipops.surf.server.RunHooks.toZone(p, net.martipops.surf.core.Zone.Kind.START, 0, track)) SurfCommands.reset(p);
        // Their ghost race starts again with them, however soon they leave the start.
        net.martipops.surf.server.Ghosts.reset(p);
        // After the teleport (packets arrive in order): the reset is done, so the client's practice can end.
        Platform.toPlayer(p, new SurfNet.RunControl(SurfNet.RunControl.RESET_DONE, r.id()));
    }

    /** Packets to clients, handled there (the class is loaded lazily, only on a client). */
    public static final class Client {
        private Client() {}

        public static void onMode(SurfNet.Mode p) { net.martipops.surf.client.SurfClient.onMode(p); }
        public static void onBrushes(SurfNet.Brushes p) { net.martipops.surf.client.SurfClient.onBrushes(p); }
        public static void onDecor(SurfNet.DecorMesh p) { net.martipops.surf.client.SurfClient.onDecor(p); }
        public static void onRemove(SurfNet.Remove p) { net.martipops.surf.client.SurfClient.onRemove(p); }
        public static void onZones(SurfNet.Zones p) { net.martipops.surf.client.SurfClient.onZones(p); }
        public static void onMapList(SurfNet.MapList p) { net.martipops.surf.client.MapScreen.open(p); }
        public static void onSelection(SurfNet.Selection p) { net.martipops.surf.client.SurfClient.onSelection(p); }
        public static void onBoard(SurfNet.Board p) { net.martipops.surf.client.SurfClient.onBoard(p); }
        public static void onPreview(SurfNet.Preview p) { net.martipops.surf.client.SurfClient.onPreview(p); }
        public static void onRules(SurfNet.Rules p) { net.martipops.surf.client.SurfClient.onRules(p); }
        public static void onRunControl(SurfNet.RunControl p) { net.martipops.surf.client.SurfClient.onRunControl(p); }
        public static void onNodeInfo(SurfNet.NodeInfo p) { net.martipops.surf.client.NodeScreen.onInfo(p); }
        public static void onBuildView(SurfNet.BuildView p) { net.martipops.surf.client.BuildView.onView(p); }
        public static void onZoneInfo(SurfNet.ZoneInfo p) { net.martipops.surf.client.ZoneScreen.onInfo(p); }
        public static void onDraftDialog(SurfNet.DraftDialog p) { net.martipops.surf.client.SaveScreen.open(p); }
        public static void onDraftResult(SurfNet.DraftResult p) { net.martipops.surf.client.SaveScreen.onResult(p); }
    }
}
