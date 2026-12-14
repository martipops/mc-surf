package net.martipops.surf.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.martipops.surf.SurfMod;
import net.martipops.surf.net.NetStats;
import net.martipops.surf.server.PerfCourse;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * The perf pass (scripts/play.sh perf, -Dmcsurf.perf=true): in single player, load a big map, then build a big course
 * (/surf selftest perfcourse), and for each a fixed stretch looking all the way round, measuring frame times (average,
 * 1% low, worst), the integrated server's tick times, memory, and our packets (NetStats). spark, when installed,
 * profiles each stretch to a local file (--save-to-file) and prints tps; nothing that uploads ("spark health" does).
 * PERF lines in the log; quits at the end.
 */
final class PerfRun {
    static final boolean ON = NetStats.ON;
    private static final String MAP = System.getProperty("mcsurf.perf.map", "surf_utopia_v3");
    private static final int COURSE_POINTS = Integer.getInteger("mcsurf.perf.points", 300);

    /** Ticks (20 a second): settle after joining, the most a map or course gets to arrive, and how long it must hold still. */
    private static final int SETTLE = 60, ARRIVE_MAX = 2400, STILL = 60;
    /** Ticks given to spark to write its last profile before quitting. */
    private static final int SPARK_SAVE = 200;
    /** Stretches on the course: the first visit there also makes its chunks; the second is the course alone. */
    private static final int COURSE_STRETCHES = 2;
    private static int courseStretches;
    /**
     * Each measured stretch: ticks after a warm-up (the teleport there and its chunks settle first), and the camera's
     * height above where it stands and pitch while it turns once round.
     */
    private static final int WARMUP = 100, STRETCH = 600, TICKS_PER_SECOND = 20;
    private static final double LOOK_UP = 12;
    private static final float PITCH = 15;
    /** Server tick times are read in blocks of the server's own history (100 ticks). */
    private static final int TICK_HISTORY = 100;
    /** The share of slowest frames whose average is the "1% low". */
    private static final double LOW_SHARE = 0.01;
    private static final long NANOS_PER_MS = 1_000_000;
    private static final long BYTES_PER_MB = 1024 * 1024;
    /** Packet lines printed per stretch (the biggest by bytes). */
    private static final int PACKET_LINES = 12;

    private enum Step { SETTLE, LOAD, MAP, BUILD, COURSE, DONE }

    private static Step step = Step.SETTLE;
    private static int ticks, stepTicks, stillTicks, lastCount = -1;
    private static long stepStarted;
    private static double standX, standY, standZ;
    private static float startYaw;
    private static long lastFrame;
    private static boolean measuring;
    private static final List<Long> frames = new ArrayList<>();
    private static final List<Long> serverTicks = new ArrayList<>();
    private static int serverTickMark;

    private PerfRun() {}

    /** Each frame: its length, while a stretch is measured. */
    static void frame() {
        if (!ON) return;
        long now = System.nanoTime();
        if (measuring && lastFrame != 0) frames.add(now - lastFrame);
        lastFrame = now;
    }

    static void tick(Minecraft mc) {
        if (!ON) return;
        mc.options.pauseOnLostFocus = false;
        if (mc.options.inactivityFpsLimit().get() != net.minecraft.client.InactivityFpsLimit.MINIMIZED) {
            mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        }
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return;
        ticks++;
        stepTicks++;
        switch (step) {
            case SETTLE -> {
                if (stepTicks == 1) {
                    p.connection.sendCommand("gamemode creative");
                    p.getAbilities().flying = true;
                }
                if (stepTicks >= SETTLE) {
                    log("loading %s", MAP);
                    p.connection.sendCommand("surf load " + MAP);
                    next(Step.LOAD);
                }
            }
            case LOAD -> {
                if (arrived(SurfClient.brushes().size())) {
                    log("map %s: %d brushes arrived in %.1f s", MAP, SurfClient.brushes().size(), seconds(stepStarted));
                    packets("loading " + MAP, seconds(stepStarted));
                    stand(p);
                    next(Step.MAP);
                }
            }
            case MAP, COURSE -> {
                look(p);
                if (stepTicks == WARMUP) startMeasuring();
                if (stepTicks >= WARMUP + STRETCH) {
                    report(mc, step == Step.MAP ? "map " + MAP
                        : "course of " + COURSE_POINTS + " points (with the map), pass " + (courseStretches + 1));
                    if (step == Step.MAP) {
                        p.connection.sendCommand("surf selftest perfcourse " + COURSE_POINTS);
                        next(Step.BUILD);
                    } else if (++courseStretches < COURSE_STRETCHES) {
                        // Again on the same spot: its chunks are made by now, so this pass is the course alone.
                        next(Step.COURSE);
                    } else {
                        next(Step.DONE);
                    }
                }
            }
            case BUILD -> {
                if (arrived(SurfClient.brushes().size())) {
                    log("course: %d brushes in all (map and course) %.1f s after asking", SurfClient.brushes().size(), seconds(stepStarted));
                    packets("building the course", seconds(stepStarted));
                    // Above the course's middle (as PerfCourse lays it out), where all of it is in view; look() goes there.
                    standX = Math.floor(standX) + PerfCourse.AHEAD + COURSE_POINTS * PerfCourse.STEP / 2;
                    // (Built from where the player hovered while asking: LOOK_UP above where it stood.)
                    standY = Math.floor(standY + LOOK_UP) + PerfCourse.ABOVE;
                    next(Step.COURSE);
                }
            }
            case DONE -> {
                // spark writes its last profile first.
                if (stepTicks == SPARK_SAVE) {
                    log("done");
                    mc.stop();
                }
            }
        }
    }

    /** Whether a count has arrived: above zero and unchanged for STILL ticks (or ARRIVE_MAX ran out). */
    private static boolean arrived(int count) {
        if (count != lastCount) {
            lastCount = count;
            stillTicks = 0;
        } else {
            stillTicks++;
        }
        if (stepTicks >= ARRIVE_MAX) {
            log("gave up waiting after %.0f s with %d brushes", seconds(stepStarted), count);
            return true;
        }
        return count > 0 && stillTicks >= STILL;
    }

    private static void stand(LocalPlayer p) {
        standX = p.getX();
        standY = p.getY();
        standZ = p.getZ();
        startYaw = p.getYRot();
    }

    /** Hovering LOOK_UP above where it stood, turning once round over the stretch. */
    private static void look(LocalPlayer p) {
        if (stepTicks == 1) {
            p.connection.sendCommand(String.format(Locale.ROOT, "tp @s %.2f %.2f %.2f", standX, standY + LOOK_UP, standZ));
        }
        p.setYRot(startYaw + 360f * Math.max(0, stepTicks - WARMUP) / STRETCH);
        p.setXRot(PITCH);
        p.setDeltaMovement(0, 0, 0);
        if (measuring) sampleServer();
    }

    private static void next(Step s) {
        step = s;
        stepTicks = 0;
        stillTicks = 0;
        lastCount = -1;
        stepStarted = System.nanoTime();
        measuring = false;
        // Loading and building: their packets.
        NetStats.reset();
    }

    /** A stretch's measuring starts (after its warm-up): frames, server ticks, packets, and spark's profile. */
    private static void startMeasuring() {
        frames.clear();
        serverTicks.clear();
        serverTickMark = -1;
        lastFrame = 0;
        NetStats.reset();
        measuring = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.connection.sendCommand("spark profiler start --thread *");
    }

    /** The integrated server's tick times since the last read (its history holds the last TICK_HISTORY). */
    private static void sampleServer() {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return;
        int now = server.getTickCount();
        if (serverTickMark < 0) {
            serverTickMark = now;
            return;
        }
        if (now - serverTickMark < TICK_HISTORY / 2) return;
        long[] times = server.getTickTimesNanos();
        for (int t = serverTickMark; t < now; t++) serverTicks.add(times[t % times.length]);
        serverTickMark = now;
    }

    private static void report(Minecraft mc, String what) {
        long[] f = frames.stream().mapToLong(Long::longValue).sorted().toArray();
        if (f.length > 0) {
            double avg = Arrays.stream(f).average().orElse(0) / NANOS_PER_MS;
            int lowN = Math.max(1, (int) Math.round(f.length * LOW_SHARE));
            double low = Arrays.stream(f, f.length - lowN, f.length).average().orElse(0) / NANOS_PER_MS;
            log("%s: %d frames, average %.2f ms (%.0f fps), 1%% low %.2f ms (%.0f fps), worst %.2f ms", what, f.length, avg,
                1000 / avg, low, 1000 / low, f[f.length - 1] / (double) NANOS_PER_MS);
        }
        long[] t = serverTicks.stream().mapToLong(Long::longValue).sorted().toArray();
        if (t.length > 0) {
            log("%s: server ticks %d, average %.2f ms, slowest %.2f ms (50 ms is the budget)", what, t.length,
                Arrays.stream(t).average().orElse(0) / NANOS_PER_MS, t[t.length - 1] / (double) NANOS_PER_MS);
        }
        // The test world's own mobs tick too (a village by the course costs more than all of the mod: spark, 12-14).
        var server = mc.getSingleplayerServer();
        if (server != null) {
            long entities = 0;
            for (var level : server.getAllLevels()) for (var e : level.getAllEntities()) entities++;
            log("%s: %d entities ticking on the server (vanilla's, in the server tick above)", what, entities);
        }
        Runtime rt = Runtime.getRuntime();
        log("%s: memory %d MB used of %d MB", what, (rt.totalMemory() - rt.freeMemory()) / BYTES_PER_MB, rt.maxMemory() / BYTES_PER_MB);
        packets(what, STRETCH / (double) TICKS_PER_SECOND);
        LocalPlayer p = mc.player;
        if (p != null) {
            // Local only: the profile to a file, tps printed. Never "spark health" or a plain "profiler stop": they upload
            // to spark's paste service (the perf instance's spark config also points uploads at a closed local port).
            p.connection.sendCommand("spark profiler stop --save-to-file");
            p.connection.sendCommand("spark tps");
        }
    }

    /** Our packets since the last reset, over that many seconds (largest by bytes first). */
    private static void packets(String what, double secs) {
        Map<String, NetStats.Line> net = NetStats.snapshot();
        long all = net.values().stream().mapToLong(l -> l.bytes).sum();
        log("%s: our packets %d bytes in %d (%.1f KB/s)", what, all, net.values().stream().mapToLong(l -> l.count).sum(),
            all / 1024.0 / Math.max(secs, 1e-3));
        net.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().bytes, a.getValue().bytes)).limit(PACKET_LINES)
            .forEach(e -> log("%s:   %s: %d, %d bytes, largest %d", what, e.getKey(), e.getValue().count, e.getValue().bytes, e.getValue().largest));
    }

    private static double seconds(long since) {
        return (System.nanoTime() - since) / 1e9;
    }

    private static void log(String fmt, Object... args) {
        SurfMod.LOG.info("PERF " + String.format(Locale.ROOT, fmt, args));
    }
}
