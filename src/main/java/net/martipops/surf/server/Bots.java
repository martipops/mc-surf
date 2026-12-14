package net.martipops.surf.server;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.martipops.surf.SurfMod;
import net.martipops.surf.SurfMode;
import net.martipops.surf.core.Style;
import net.martipops.surf.core.V3;
import net.martipops.surf.core.bsp.BspImport;
import net.martipops.surf.core.replay.RunReplay;
import net.martipops.surf.net.SurfNet;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;

/**
 * The bot load test (/surf loadtest, docs/server.md): bot surfers that are real players on the server, on an
 * in-memory connection. Vanilla tracks them and sends them to everyone like anyone. Each one replays a saved run of
 * the course here through the real movement handler (so RunCheck follows it) and, at the end, sends its finish and
 * recording through the real server handlers (so RunVerify checks it). Their times never go on a board. Every
 * REPORT_SECONDS the tick time, the verify time and the packet rates go to the log and to whoever started it.
 * <p>Limits: packets to bots aren't encoded (the real players' connections are, and are measured); bots move by
 * their recordings (no physics of their own, as a real client's runs on the client).
 */
public final class Bots {
    /** At most this many bots; a test runs at most this long, seconds. */
    public static final int MAX_BOTS = 64, MAX_SECONDS = 1800, DEFAULT_SECONDS = 60;
    static final String NAME_PREFIX = "SurfBot";
    private static final double SERVER_TPS = 20, REPORT_SECONDS = 5, NANOS_PER_MS = 1e6;
    private static final int REPORT_TICKS = (int) (REPORT_SECONDS * SERVER_TPS);
    /** A bot's chunk batch answer: chunks a tick it can take (a client's usual, at most). */
    private static final float CHUNKS_PER_TICK = 25;
    /** Bots set off one after another this far apart, as a share of a lap: spread over the course. */
    private static final double SPREAD = 1;
    /** Ticks a bot stays in the end zone after its finish (the server judges it there), then its next lap. */
    private static final int FINISH_HOLD_TICKS = 10;
    /** Ticks after the joins before tick times count (2 s: the bots' chunks load and go out). */
    private static final int SETTLE_TICKS = 40;

    private static final class Bot {
        final ServerPlayer player;
        final Listener listener;
        /** Where each frame is in the world, and the facing. */
        final List<V3> path = new ArrayList<>();
        final List<float[]> look = new ArrayList<>();
        final RunReplay run;
        /** Server ticks to wait in the start before setting off; then the lap's time so far, seconds. */
        int wait;
        double lapSeconds;
        boolean finishSent;
        /** Ticks left in the end zone after the finish. */
        int hold;

        Bot(ServerPlayer player, Listener listener, RunReplay run) {
            this.player = player;
            this.listener = listener;
            this.run = run;
        }
    }

    private static final List<Bot> bots = new ArrayList<>();
    private static final Map<UUID, Bot> byId = new HashMap<>();
    private static Consumer<String> report = s -> {};
    private static int ticks, endTick, lastReportTick;
    private static long tickNanosMax, tickNanosSum;
    private static int tickSamples;
    private static int verified, refused, finishes;
    private static long packetsToBots, packetsAtReport, payloadBytesAtReport;
    private static final List<String> summary = new ArrayList<>();

    private Bots() {}

    public static boolean is(ServerPlayer p) {
        return byId.containsKey(p.getUUID());
    }

    /** A test is on: some bot is in the game (a start that failed half way counts until stop takes them out). */
    public static boolean running() {
        return !joined.isEmpty();
    }

    /**
     * Starts n bots in the level, for seconds; reports go to out. Null if it started, else why not. They replay the
     * saved runs of the course here (the main course's, Normal style), each picked in turn.
     */
    public static String start(ServerLevel level, int n, int seconds, Consumer<String> out) {
        if (!ServerRules.get().loadTest()) return "The load test is off: loadTest=true in " + SurfMod.ID + "/" + ServerRules.FILE + ", then /surf rules reload";
        if (running()) return "A load test is running: /surf loadtest stop first";
        MinecraftServer server = level.getServer();
        Runs.Course course = Runs.course(level.dimension());
        if (course == null) return "No course here: load a map or build one with a start and an end";
        List<RunReplay> runs = savedRuns(level, course);
        if (runs.isEmpty()) return "No saved run of " + course.key() + " to replay: finish it once first";
        report = out;
        ticks = 0;
        endTick = (int) (seconds * SERVER_TPS);
        lastReportTick = 0;
        verified = refused = finishes = 0;
        packetsToBots = packetsAtReport = 0;
        payloadBytesAtReport = payloadBytes();
        resetTickStats();
        resetTotals();
        summary.clear();
        Runs.verifyStats(true);
        double lap = runs.get(0).frames().size() / runs.get(0).header().tickRate();
        long joinStart = System.nanoTime();
        for (int i = 0; i < n; i++) {
            RunReplay run = runs.get(i % runs.size());
            Bot b = spawn(level, i, n, run, course);
            if (b == null) {
                stop(server, "a bot couldn't join (see the log)", false);
                return "Bot " + (i + 1) + " couldn't join (see the log)";
            }
            b.wait = (int) (i * SPREAD * lap * SERVER_TPS / n);
        }
        out.accept(String.format(Locale.ROOT, "Load test: %d bots replaying %d saved run%s of %s for %d s (laps of %.1f s); they joined in %.0f ms."
                + " Tick times from %.0f s on", n, runs.size(), runs.size() == 1 ? "" : "s", course.key(), seconds, lap,
            (System.nanoTime() - joinStart) / NANOS_PER_MS, SETTLE_TICKS / SERVER_TPS));
        SurfMod.LOG.info("Load test started: {} bots on {} for {} s; they joined in {} ms", n, course.key(), seconds,
            String.format(Locale.ROOT, "%.0f", (System.nanoTime() - joinStart) / NANOS_PER_MS));
        return null;
    }

    /** The course's saved main-course Normal runs that start in today's start zone. */
    private static List<RunReplay> savedRuns(ServerLevel level, Runs.Course course) {
        List<RunReplay> out = new ArrayList<>();
        Path dir = Runs.dir(level.getServer(), course.key(), Style.NORMAL);
        if (!Files.isDirectory(dir)) return out;
        try (var s = Files.list(dir)) {
            for (Path f : s.filter(x -> x.getFileName().toString().endsWith(RunReplay.EXTENSION)).sorted().toList()) {
                RunReplay r = Runs.read(f);
                // One saved before the start zone moved would never be seen leaving it (as for ghosts).
                if (r != null && r.frames().size() > 1 && Runs.startsHere(r, course, ServerSurf.zones(level.dimension()))) out.add(r);
            }
        } catch (IOException e) {
            SurfMod.LOG.warn("Can't list the saved runs in {}: {}", dir, e.toString());
        }
        return out;
    }

    /** Bot i of the start's n joins: null (logged) if it couldn't; the caller's stop then takes out what joined. */
    private static Bot spawn(ServerLevel level, int i, int n, RunReplay run, Runs.Course course) {
        MinecraftServer server = level.getServer();
        String name = NAME_PREFIX + (i + 1);
        GameProfile profile = new GameProfile(UUID.nameUUIDFromBytes((SurfMod.ID + ":bot:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8)), name);
        try {
            ServerPlayer p = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
            String fail = i == n - 1 ? FAIL.get(n) : null;
            BotConnection conn = new BotConnection(server, p, FAIL_IN_JOIN.equals(fail));
            CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
            // Known before it joins, so the join's own hooks (ServerSurf, Builder) can tell it's a bot. Tracked
            // before the join too: the join registers the player part way through, and anything after can throw.
            byId.put(profile.id(), null);
            joined.add(p);
            server.getPlayerList().placeNewPlayer(conn, p, cookie);
            if (FAIL_AFTER_JOIN.equals(fail)) throw new IllegalStateException("test: fails after joining (mcsurf.loadtest.fail)");
            Listener l = new Listener(server, conn, p, cookie);
            Bot b = new Bot(p, l, run);
            float turn = course.turns() * QUARTER_TURN_DEGREES;
            for (RunReplay.Frame f : run.frames()) {
                b.path.add(BspImport.Result.place(course.origin(), course.scale(), course.turns(), f.x(), f.y(), f.z()));
                b.look.add(new float[] {BspImport.Result.mcYaw(f.yaw()) + turn, f.pitch()});
            }
            bots.add(b);
            byId.put(profile.id(), b);
            p.setGameMode(GameType.CREATIVE);
            ServerSurf.setMode(p, modeOf(run), false);
            l.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            toStart(b);
            return b;
        } catch (RuntimeException e) {
            SurfMod.LOG.error("Load test: bot {} couldn't join", name, e);
            // The caller's stop takes every joined player out, this one too (it may be in the game, not yet a Bot).
            return null;
        }
    }

    /*
     * Test only (scripts/play.sh loadtest-26.3): -Dmcsurf.loadtest.fail=23=after,24=join makes a start of 23 bots
     * fail at its last bot just after it joined, and a start of 24 fail at its last bot inside the join, after the
     * server registered it (its connection throws on the first packet then). The check sees no player left behind.
     */
    private static final String FAIL_AFTER_JOIN = "after", FAIL_IN_JOIN = "join";
    private static final Map<Integer, String> FAIL = failSpec(System.getProperty("mcsurf.loadtest.fail", ""));

    private static Map<Integer, String> failSpec(String spec) {
        Map<Integer, String> out = new HashMap<>();
        for (String part : spec.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            try {
                out.put(Integer.parseInt(part.substring(0, eq).strip()), part.substring(eq + 1).strip());
            } catch (NumberFormatException e) {
                SurfMod.LOG.warn("mcsurf.loadtest.fail: no bot count in \"{}\"", part);
            }
        }
        return out;
    }

    /** Every bot player that entered the game, tracked or not yet: stop takes each of them out. */
    private static final List<ServerPlayer> joined = new ArrayList<>();

    /** Back to the run's first frame (as R does), the lap not started. */
    private static void toStart(Bot b) {
        V3 at = b.path.get(0);
        float[] lk = b.look.get(0);
        b.listener.teleport(at.x, at.y, at.z, lk[0], lk[1]);
        b.lapSeconds = 0;
        b.finishSent = false;
    }

    /** Each server tick (after the game's own): every bot moves on, answers what a client answers; reports. */
    public static void tick(MinecraftServer server) {
        if (!running()) return;
        ticks++;
        // The joins (chunks loaded and sent for each bot) are timed apart: tick times start once they've settled.
        if (ticks > SETTLE_TICKS) {
            long[] t = server.getTickTimesNanos();
            long last = t[(server.getTickCount() + t.length - 1) % t.length];
            tickNanosMax = Math.max(tickNanosMax, last);
            tickNanosSum += last;
            tickSamples++;
        }
        for (Bot b : List.copyOf(bots)) step(b);
        if (ticks - lastReportTick >= REPORT_TICKS) report(server, false);
        if (ticks >= endTick) stop(server, "time's up");
    }

    private static void step(Bot b) {
        b.listener.tick();
        if (b.wait > 0) {
            b.wait--;
            return;
        }
        int last = b.path.size() - 1;
        if (b.finishSent) {
            // In the end zone while the server judges the finish, as a client would be; then the next lap.
            move(b, last);
            if (--b.hold <= 0) toStart(b);
            return;
        }
        b.lapSeconds += 1 / SERVER_TPS;
        int frame = (int) (b.lapSeconds * b.run.header().tickRate());
        if (frame >= last) {
            // The last frame always (a tick covers several frames: the one in the end zone mustn't be skipped).
            move(b, last);
            finish(b);
            b.hold = FINISH_HOLD_TICKS;
            return;
        }
        move(b, frame);
    }

    /** The bot's client sends the frame's position and ends its tick (vanilla takes one position a client tick). */
    private static void move(Bot b, int frame) {
        V3 at = b.path.get(frame);
        float[] lk = b.look.get(frame);
        b.listener.handleMovePlayer(new ServerboundMovePlayerPacket.PosRot(at.x, at.y, at.z, lk[0], lk[1], false, false));
        b.listener.handleClientTickEnd(ServerboundClientTickEndPacket.INSTANCE);
    }

    /** The finish and its recording, as a client sends them at the end zone (world positions, Minecraft facing). */
    private static void finish(Bot b) {
        b.finishSent = true;
        finishes++;
        RunReplay.Header h = b.run.header();
        long[] splits = new long[2 * b.run.splits().size()];
        for (int i = 0; i < b.run.splits().size(); i++) {
            splits[2 * i] = b.run.splits().get(i).index();
            splits[2 * i + 1] = b.run.splits().get(i).ticks();
        }
        boolean bhop = modeOf(b.run) == SurfMode.BHOP;
        String physics = ServerRules.get().standard().tag(bhop);
        SurfMod.onFinish(b.player, new SurfNet.Finish(h.ticks(), h.tickRate(), Style.NORMAL.id, physics, splits, net.martipops.surf.core.Zone.MAIN));
        List<RunReplay.Frame> frames = new ArrayList<>(b.path.size());
        for (int i = 0; i < b.path.size(); i++) {
            V3 at = b.path.get(i);
            RunReplay.Frame f = b.run.frames().get(i);
            frames.add(new RunReplay.Frame((float) at.x, (float) at.y, (float) at.z, b.look.get(i)[0], f.pitch(), f.buttons()));
        }
        RunReplay.Header up = new RunReplay.Header("", "", "", new UUID(0, 0), System.currentTimeMillis(), h.mode(), Style.NORMAL.id,
            h.tickRate(), h.airAccelerate(), h.ticks(), h.startFrame());
        byte[] data;
        try {
            data = new RunReplay(up, frames, b.run.splits()).encode();
        } catch (IOException e) {
            return;
        }
        int part = SurfNet.RunUpload.PART_BYTES, parts = (data.length + part - 1) / part;
        for (int i = 0; i < parts; i++) {
            SurfMod.onRunUpload(b.player, new SurfNet.RunUpload(i, parts, java.util.Arrays.copyOfRange(data, i * part, Math.min(data.length, (i + 1) * part))));
        }
    }

    /** A bot's finish was verified (ServerSurf.record): counted, never on a board. */
    static void verified(ServerPlayer p, double seconds) {
        verified++;
    }

    /** A bot's finish was refused: counted, and logged (a bot replays a real run: this is worth a look). */
    static void refused(ServerPlayer p, String why) {
        refused++;
        SurfMod.LOG.warn("Load test: {}'s finish refused: {}", p.getName().getString(), why);
    }

    /** mc-surf payload bytes sent to clients so far (NetStats; 0 when it isn't counting). */
    private static long payloadBytes() {
        long bytes = 0;
        for (var e : net.martipops.surf.net.NetStats.snapshot().entrySet()) if (e.getKey().startsWith("to client")) bytes += e.getValue().bytes;
        return bytes;
    }

    private static void resetTickStats() {
        tickNanosMax = tickNanosSum = 0;
        tickSamples = 0;
    }

    /** The whole test so far (each report's span is folded in): tick and verify times. */
    private static long totalTickNanosSum, totalTickNanosMax;
    private static int totalTickSamples, totalVerifies;
    private static double totalVerifyMs, totalVerifyWorstMs;
    private static long payloadBytesAtStart;

    private static void resetTotals() {
        totalTickNanosSum = totalTickNanosMax = 0;
        totalTickSamples = totalVerifies = 0;
        totalVerifyMs = totalVerifyWorstMs = 0;
        payloadBytesAtStart = payloadBytes();
    }

    /**
     * A report: the span since the last one, or (last) the whole test. Every span is folded into the totals first,
     * so the total counts the whole test, not only what came after the last report.
     */
    private static void report(MinecraftServer server, boolean last) {
        int span = ticks - lastReportTick;
        lastReportTick = ticks;
        Runs.VerifyStats spanVerify = Runs.verifyStats(true);
        totalTickNanosSum += tickNanosSum;
        totalTickNanosMax = Math.max(totalTickNanosMax, tickNanosMax);
        totalTickSamples += tickSamples;
        totalVerifies += spanVerify.count();
        totalVerifyMs += spanVerify.count() * spanVerify.meanMs();
        totalVerifyWorstMs = Math.max(totalVerifyWorstMs, spanVerify.worstMs());
        Runs.VerifyStats v = spanVerify;
        if (last) {
            span = ticks;
            tickNanosSum = totalTickNanosSum;
            tickNanosMax = totalTickNanosMax;
            tickSamples = totalTickSamples;
            v = new Runs.VerifyStats(totalVerifies, totalVerifies == 0 ? 0 : totalVerifyMs / totalVerifies, totalVerifyWorstMs);
            packetsAtReport = 0;
            payloadBytesAtReport = payloadBytesAtStart;
        }
        double seconds = Math.max(span, 1) / SERVER_TPS;
        // Real players' connections (bots' aren't the server's): vanilla's own sent-packet average.
        List<String> real = new ArrayList<>();
        for (Connection c : List.copyOf(server.getConnection().getConnections())) {
            if (c.getPacketListener() instanceof ServerGamePacketListenerImpl l && !is(l.player)) {
                real.add(String.format(Locale.ROOT, "%s %.0f", l.player.getName().getString(), c.getAverageSentPackets()));
            }
        }
        String line = String.format(Locale.ROOT, "Load test %s: %d bots, tick %.2f ms mean %.2f ms worst; verify %d runs %.1f ms mean %.1f ms worst;"
                + " finishes %d (%d verified, %d refused); packets a second to each bot %.0f, to players: %s",
            last ? "total" : "at " + (int) (ticks / SERVER_TPS) + " s", bots.size(), tickSamples == 0 ? 0 : tickNanosSum / (double) tickSamples / NANOS_PER_MS,
            tickNanosMax / NANOS_PER_MS, v.count(), v.meanMs(), v.worstMs(), finishes, verified, refused,
            bots.isEmpty() ? 0 : (packetsToBots - packetsAtReport) / seconds / bots.size(), real.isEmpty() ? "none" : String.join(", ", real));
        packetsAtReport = packetsToBots;
        // mc-surf's own payloads (NetStats, with -Dmcsurf.perf=true): bytes a second to each player, bots and real.
        if (net.martipops.surf.net.NetStats.ON) {
            long bytes = payloadBytes();
            int players = Math.max(1, server.getPlayerList().getPlayerCount());
            line += String.format(Locale.ROOT, "; mc-surf payloads %.0f bytes a second to each player", (bytes - payloadBytesAtReport) / seconds / players);
            payloadBytesAtReport = bytes;
        }
        if (!last) resetTickStats();
        SurfMod.LOG.info(line);
        report.accept(line);
    }

    /** Whether the server has this player in its list (a join can fail before or after it registers them). */
    private static boolean registered(MinecraftServer server, ServerPlayer p) {
        return server.getPlayerList().getPlayer(p.getUUID()) == p || server.getPlayerList().getPlayers().contains(p);
    }

    /** The server is stopping: a running test ends first (the bots leave before the world saves). */
    public static void shutdown() {
        if (running()) stop(joined.get(0).level().getServer(), "the server is stopping");
    }

    /** Ends the test: a last report, every bot leaves and its player file goes. */
    public static void stop(MinecraftServer server, String why) {
        stop(server, why, true);
    }

    /** Ends the test; with no total when it never ran (a start that failed: nothing was measured). */
    private static void stop(MinecraftServer server, String why, boolean total) {
        if (!running()) return;
        if (total) report(server, true);
        Path data = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
        Path advancements = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_ADVANCEMENTS_DIR);
        Path stats = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_STATS_DIR);
        // Every bot player tracked, whether its join finished, failed half way, or never registered it; each on its
        // own, so one that fails can't keep the rest in. One still in the game after stays tracked for a retry.
        List<ServerPlayer> stuck = new ArrayList<>();
        for (ServerPlayer p : List.copyOf(joined)) {
            String name = p.getName().getString(), id = p.getUUID().toString();
            if (registered(server, p)) {
                try {
                    server.getPlayerList().remove(p);
                } catch (RuntimeException e) {
                    SurfMod.LOG.error("Load test: {} couldn't be taken out of the game", name, e);
                }
            }
            if (registered(server, p)) {
                stuck.add(p);
                continue;
            }
            // What leaving saved: the player file (and its backup), advancements and statistics.
            for (Path f : List.of(data.resolve(id + ".dat"), data.resolve(id + ".dat_old"), advancements.resolve(id + ".json"), stats.resolve(id + ".json"))) {
                try {
                    Files.deleteIfExists(f);
                } catch (IOException e) {
                    SurfMod.LOG.warn("Load test: {}'s file {} stays: {}", name, f, e.toString());
                }
            }
        }
        joined.clear();
        joined.addAll(stuck);
        bots.clear();
        byId.keySet().removeIf(id -> stuck.stream().noneMatch(p -> p.getUUID().equals(id)));
        long left = server.getPlayerList().getPlayers().stream().filter(p -> p.getName().getString().startsWith(NAME_PREFIX)).count();
        SurfMod.LOG.info("Load test: {} bots left in the game", left);
        if (!stuck.isEmpty()) {
            report.accept(stuck.size() + " bot(s) couldn't be taken out (see the log): /surf loadtest stop tries again");
        }
        Runs.verifyStats(true);
        report.accept("Load test stopped: " + why);
        SurfMod.LOG.info("Load test stopped: {}", why);
        report = s -> {};
    }

    /** A connection with no socket: no protocol to set up, nothing to close. */
    private static final class BotConnection extends Connection {
        private final MinecraftServer server;
        private final ServerPlayer player;
        /** Test only (mcsurf.loadtest.fail): the first packet once the server has registered the player throws. */
        private boolean failOnceRegistered;

        BotConnection(MinecraftServer server, ServerPlayer player, boolean failOnceRegistered) {
            super(PacketFlow.SERVERBOUND);
            this.server = server;
            this.player = player;
            this.failOnceRegistered = failOnceRegistered;
        }

        @Override
        public void send(Packet<?> packet, io.netty.channel.ChannelFutureListener listener, boolean flush) {
            if (failOnceRegistered && server.getPlayerList().getPlayer(player.getUUID()) == player) {
                failOnceRegistered = false;
                throw new IllegalStateException("test: fails inside the join, the player registered (mcsurf.loadtest.fail)");
            }
            // Nothing to send it on: the bot's own listener answers what it must (Listener.send).
        }

        @Override
        public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> info, T listener) {}

        @Override
        public void setupOutboundProtocol(ProtocolInfo<?> info) {}

        @Override
        public void setReadOnly() {}

        @Override
        public void handleDisconnection() {}
    }

    /**
     * The bot's side of the game connection: what goes to it is counted and dropped, and what a client answers
     * (keep alive, chunk batches, teleports) is answered at once.
     */
    private static final class Listener extends ServerGamePacketListenerImpl {
        Listener(MinecraftServer server, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
            super(server, connection, player, cookie);
        }

        @Override
        public void send(Packet<?> packet) {
            send(packet, null);
        }

        @Override
        public void send(Packet<?> packet, io.netty.channel.ChannelFutureListener listener) {
            packetsToBots++;
            if (packet instanceof ClientboundKeepAlivePacket k) {
                handleKeepAlive(new ServerboundKeepAlivePacket(k.getId()));
            } else if (packet instanceof ClientboundChunkBatchFinishedPacket) {
                handleChunkBatchReceived(new ServerboundChunkBatchReceivedPacket(CHUNKS_PER_TICK));
            } else if (packet instanceof ClientboundPlayerPositionPacket pos) {
                //? if >=26.3 {
                /*handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(pos.id(), player.getX(), player.getY(), player.getZ(),
                    player.getYRot(), player.getXRot()));
                *///?} else {
                handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(pos.id()));
                //?}
            }
        }
    }

    /** The mode a run was set in (its header's label: Surf, Bhop), surf if it doesn't say. */
    private static SurfMode modeOf(RunReplay r) {
        SurfMode m = SurfMode.byName(r.header().mode());
        return m == null || !m.active() ? SurfMode.SURF : m;
    }

    /** A quarter turn of a placed map, in degrees of yaw (Runs keeps runs turned back by this). */
    private static final float QUARTER_TURN_DEGREES = 90;
}
