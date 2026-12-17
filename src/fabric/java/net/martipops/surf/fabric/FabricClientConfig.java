package net.martipops.surf.fabric;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import net.martipops.surf.SurfMod;
import net.martipops.surf.client.ClientConfig;

/**
 * ClientConfig's store on Fabric: config/mcsurf-client.properties, changed with /surfc (no config screen on Fabric
 * yet). Values out of range are left at their defaults.
 */
final class FabricClientConfig {
    private static final String TEMP = ".partial";

    private FabricClientConfig() {}

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(SurfMod.ID + "-client.properties");
    }

    static void load() {
        Path f = file();
        if (!Files.isRegularFile(f)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            SurfMod.LOG.warn("Could not read {}: defaults used ({})", f, e.toString());
            return;
        }
        ClientConfig.unitsPerBlock = number(p, "unitsPerBlock", ClientConfig.unitsPerBlock, ClientConfig.MIN_UNITS_PER_BLOCK, ClientConfig.MAX_UNITS_PER_BLOCK);
        ClientConfig.tickRate = number(p, "tickRate", ClientConfig.tickRate, ClientConfig.MIN_TICK_RATE, ClientConfig.MAX_TICK_RATE);
        ClientConfig.surfAirAccelerate = number(p, "surfAirAccelerate", ClientConfig.surfAirAccelerate, 0, ClientConfig.MAX_AIR_ACCELERATE);
        ClientConfig.bhopAirAccelerate = number(p, "bhopAirAccelerate", ClientConfig.bhopAirAccelerate, 0, ClientConfig.MAX_AIR_ACCELERATE);
        ClientConfig.gravity = number(p, "gravity", ClientConfig.gravity, 0, ClientConfig.MAX_GRAVITY);
        ClientConfig.maxVelocity = number(p, "maxVelocity", ClientConfig.maxVelocity, ClientConfig.MIN_MAX_VELOCITY, ClientConfig.MAX_MAX_VELOCITY);
        ClientConfig.autoBhop = flag(p, "autoBhop", ClientConfig.autoBhop);
        ClientConfig.cssRampbugs = flag(p, "cssRampbugs", ClientConfig.cssRampbugs);
        ClientConfig.showHud = flag(p, "showHud", ClientConfig.showHud);
        ClientConfig.showSync = flag(p, "showSync", ClientConfig.showSync);
        ClientConfig.showKeys = flag(p, "showKeys", ClientConfig.showKeys);
        ClientConfig.showTimer = flag(p, "showTimer", ClientConfig.showTimer);
        ClientConfig.showHints = flag(p, "showHints", ClientConfig.showHints);
        ClientConfig.quietChat = flag(p, "quietChat", ClientConfig.quietChat);
        ClientConfig.mapTextures = flag(p, "mapTextures", ClientConfig.mapTextures);
        ClientConfig.onboarded = flag(p, "onboarded", ClientConfig.onboarded);
        ClientConfig.historyKeep = (int) Math.round(number(p, "historyKeep", ClientConfig.historyKeep, 0, ClientConfig.MAX_HISTORY_KEEP));
    }

    /** ClientConfig.saver: the fields into the file (written beside it, then moved over it). */
    static void save() {
        Properties p = new Properties();
        p.setProperty("unitsPerBlock", Double.toString(ClientConfig.unitsPerBlock));
        p.setProperty("tickRate", Double.toString(ClientConfig.tickRate));
        p.setProperty("surfAirAccelerate", Double.toString(ClientConfig.surfAirAccelerate));
        p.setProperty("bhopAirAccelerate", Double.toString(ClientConfig.bhopAirAccelerate));
        p.setProperty("gravity", Double.toString(ClientConfig.gravity));
        p.setProperty("maxVelocity", Double.toString(ClientConfig.maxVelocity));
        p.setProperty("autoBhop", Boolean.toString(ClientConfig.autoBhop));
        p.setProperty("cssRampbugs", Boolean.toString(ClientConfig.cssRampbugs));
        p.setProperty("showHud", Boolean.toString(ClientConfig.showHud));
        p.setProperty("showSync", Boolean.toString(ClientConfig.showSync));
        p.setProperty("showKeys", Boolean.toString(ClientConfig.showKeys));
        p.setProperty("showTimer", Boolean.toString(ClientConfig.showTimer));
        p.setProperty("showHints", Boolean.toString(ClientConfig.showHints));
        p.setProperty("quietChat", Boolean.toString(ClientConfig.quietChat));
        p.setProperty("mapTextures", Boolean.toString(ClientConfig.mapTextures));
        p.setProperty("onboarded", Boolean.toString(ClientConfig.onboarded));
        p.setProperty("historyKeep", Integer.toString(ClientConfig.historyKeep));
        Path f = file(), tmp = f.resolveSibling(f.getFileName() + TEMP);
        try {
            Files.createDirectories(f.getParent());
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                p.store(w, "mc-surf client settings (also /surfc)");
            }
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            SurfMod.LOG.warn("Could not save {}: {}", f, e.toString());
        }
    }

    private static double number(Properties p, String key, double fallback, double min, double max) {
        String s = p.getProperty(key);
        if (s == null) return fallback;
        try {
            double d = Double.parseDouble(s.trim());
            return Double.isFinite(d) && d >= min && d <= max ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean flag(Properties p, String key, boolean fallback) {
        String s = p.getProperty(key);
        return s == null ? fallback : Boolean.parseBoolean(s.trim());
    }
}
