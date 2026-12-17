package net.martipops.surf.neoforge;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import net.martipops.surf.SurfMod;
import net.martipops.surf.client.ClientConfig;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * ClientConfig's store on NeoForge: the client config (config/mcsurf-client.toml), changed in game from the Mods
 * list's Config button or with /surfc. The fields follow the config whenever it loads or the screen saves. An older
 * config/mcsurf-client.properties is imported once.
 */
final class NeoForgeClientConfig {
    static final ModConfigSpec SPEC;
    private static final ModConfigSpec.DoubleValue UNITS_PER_BLOCK, TICK_RATE, SURF_AIR_ACCELERATE, BHOP_AIR_ACCELERATE, GRAVITY, MAX_VELOCITY;
    private static final ModConfigSpec.BooleanValue AUTO_BHOP, CSS_RAMPBUGS, SHOW_HUD, SHOW_SYNC, SHOW_KEYS, SHOW_TIMER, SHOW_HINTS, QUIET_CHAT, MAP_TEXTURES,
        ONBOARDED;
    private static final ModConfigSpec.IntValue HISTORY_KEEP;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.translation(key("physics")).push("physics");
        TICK_RATE = b.comment("Physics steps a second: 66.67 (CS:S), 100 or 128 (Momentum, KZ).")
            .translation(key("tickRate")).defineInRange("tickRate", ClientConfig.TICK_66, ClientConfig.MIN_TICK_RATE, ClientConfig.MAX_TICK_RATE);
        SURF_AIR_ACCELERATE = b.comment("sv_airaccelerate in surf mode (CS:S surf servers: 150).")
            .translation(key("surfAirAccelerate")).defineInRange("surfAirAccelerate", ClientConfig.DEFAULT_SURF_AIR_ACCELERATE, 0, ClientConfig.MAX_AIR_ACCELERATE);
        BHOP_AIR_ACCELERATE = b.comment("sv_airaccelerate in bhop mode (bhop servers: 1000).")
            .translation(key("bhopAirAccelerate")).defineInRange("bhopAirAccelerate", ClientConfig.DEFAULT_BHOP_AIR_ACCELERATE, 0, ClientConfig.MAX_AIR_ACCELERATE);
        GRAVITY = b.comment("sv_gravity in units/s² (CS:S: 800).")
            .translation(key("gravity")).defineInRange("gravity", ClientConfig.DEFAULT_GRAVITY, 0, ClientConfig.MAX_GRAVITY);
        MAX_VELOCITY = b.comment("sv_maxvelocity: the speed cap on each axis, units/s (CS:S: 3500).")
            .translation(key("maxVelocity")).defineInRange("maxVelocity", ClientConfig.DEFAULT_MAX_VELOCITY, ClientConfig.MIN_MAX_VELOCITY, ClientConfig.MAX_MAX_VELOCITY);
        AUTO_BHOP = b.comment("Hold jump to bunnyhop (off: time each jump).").translation(key("autoBhop")).define("autoBhop", true);
        CSS_RAMPBUGS = b.comment("Reproduce CS:S's own rampbugs, to compare with CS:S (off: seams and small lips don't catch you).")
            .translation(key("cssRampbugs")).define("cssRampbugs", false);
        UNITS_PER_BLOCK = b.comment("Hammer units per block: the size of the world to the physics (40: CS:S player height).")
            .translation(key("unitsPerBlock")).defineInRange("unitsPerBlock", ClientConfig.DEFAULT_UNITS_PER_BLOCK, ClientConfig.MIN_UNITS_PER_BLOCK, ClientConfig.MAX_UNITS_PER_BLOCK);
        b.pop();
        b.translation(key("hud")).push("hud");
        SHOW_HUD = b.comment("The speed line under the crosshair.").translation(key("showHud")).define("showHud", true);
        SHOW_SYNC = b.comment("Strafe sync on the speed line.").translation(key("showSync")).define("showSync", true);
        SHOW_KEYS = b.comment("The keys line under the speed: W A S D, jump, duck.").translation(key("showKeys")).define("showKeys", true);
        SHOW_TIMER = b.comment("The run timer line.").translation(key("showTimer")).define("showTimer", true);
        SHOW_HINTS = b.comment("Key hints for what to do next (in a start zone, on a ramp...).").translation(key("showHints")).define("showHints", true);
        QUIET_CHAT = b.comment("Routine notices off chat: checkpoint splits only on the run HUD, the server's rules once a session.")
            .translation(key("quietChat")).define("quietChat", true);
        MAP_TEXTURES = b.comment("Draw imported maps with their own textures, where this computer has the CS:S files (off: colours and a grid).")
            .translation(key("mapTextures")).define("mapTextures", true);
        ONBOARDED = b.comment("The first-run card was seen; false shows it again.").translation(key("onboarded")).define("onboarded", false);
        b.pop();
        b.translation(key("history")).push("history");
        HISTORY_KEEP = b.comment("Run history: attempts kept per course in mcsurf/history (the oldest go; kept/ never does). 0 saves none.")
            .translation(key("historyKeep")).defineInRange("historyKeep", ClientConfig.DEFAULT_HISTORY_KEEP, 0, ClientConfig.MAX_HISTORY_KEEP);
        b.pop();
        SPEC = b.build();
    }

    private NeoForgeClientConfig() {}

    private static String key(String name) {
        return SurfMod.ID + ".configuration." + name;
    }

    /** Set while apply() runs: a save inside it fires the reload event again. */
    private static boolean applying;

    /** Copies the loaded config into the fields (on load, on the screen's save); imports the old file once. */
    static void apply() {
        if (!SPEC.isLoaded() || applying) return;
        applying = true;
        try {
            importOldFile();
            ClientConfig.unitsPerBlock = UNITS_PER_BLOCK.get();
            ClientConfig.tickRate = TICK_RATE.get();
            ClientConfig.surfAirAccelerate = SURF_AIR_ACCELERATE.get();
            ClientConfig.bhopAirAccelerate = BHOP_AIR_ACCELERATE.get();
            ClientConfig.gravity = GRAVITY.get();
            ClientConfig.maxVelocity = MAX_VELOCITY.get();
            ClientConfig.autoBhop = AUTO_BHOP.get();
            ClientConfig.cssRampbugs = CSS_RAMPBUGS.get();
            ClientConfig.showHud = SHOW_HUD.get();
            ClientConfig.showSync = SHOW_SYNC.get();
            ClientConfig.showKeys = SHOW_KEYS.get();
            ClientConfig.showTimer = SHOW_TIMER.get();
            ClientConfig.showHints = SHOW_HINTS.get();
            ClientConfig.quietChat = QUIET_CHAT.get();
            ClientConfig.mapTextures = MAP_TEXTURES.get();
            ClientConfig.onboarded = ONBOARDED.get();
            ClientConfig.historyKeep = HISTORY_KEEP.get();
        } finally {
            applying = false;
        }
    }

    /** ClientConfig.saver: the fields into the config file. */
    static void save() {
        if (!SPEC.isLoaded()) return;
        UNITS_PER_BLOCK.set(ClientConfig.unitsPerBlock);
        TICK_RATE.set(ClientConfig.tickRate);
        SURF_AIR_ACCELERATE.set(ClientConfig.surfAirAccelerate);
        BHOP_AIR_ACCELERATE.set(ClientConfig.bhopAirAccelerate);
        GRAVITY.set(ClientConfig.gravity);
        MAX_VELOCITY.set(ClientConfig.maxVelocity);
        AUTO_BHOP.set(ClientConfig.autoBhop);
        CSS_RAMPBUGS.set(ClientConfig.cssRampbugs);
        SHOW_HUD.set(ClientConfig.showHud);
        SHOW_SYNC.set(ClientConfig.showSync);
        SHOW_KEYS.set(ClientConfig.showKeys);
        SHOW_TIMER.set(ClientConfig.showTimer);
        SHOW_HINTS.set(ClientConfig.showHints);
        QUIET_CHAT.set(ClientConfig.quietChat);
        MAP_TEXTURES.set(ClientConfig.mapTextures);
        ONBOARDED.set(ClientConfig.onboarded);
        HISTORY_KEEP.set(ClientConfig.historyKeep);
        SPEC.save();
    }

    /** config/mcsurf-client.properties from before the config screen: its values once, then renamed .imported. */
    private static void importOldFile() {
        Path f = FMLPaths.CONFIGDIR.get().resolve(SurfMod.ID + "-client.properties");
        if (!Files.isRegularFile(f)) return;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            SurfMod.LOG.warn("Could not read {}: not imported ({})", f, e.toString());
            return;
        }
        set(UNITS_PER_BLOCK, p, "unitsPerBlock", ClientConfig.MIN_UNITS_PER_BLOCK, ClientConfig.MAX_UNITS_PER_BLOCK);
        set(TICK_RATE, p, "tickRate", ClientConfig.MIN_TICK_RATE, ClientConfig.MAX_TICK_RATE);
        set(SURF_AIR_ACCELERATE, p, "surfAirAccelerate", 0, ClientConfig.MAX_AIR_ACCELERATE);
        set(BHOP_AIR_ACCELERATE, p, "bhopAirAccelerate", 0, ClientConfig.MAX_AIR_ACCELERATE);
        if (p.containsKey("autoBhop")) AUTO_BHOP.set(Boolean.parseBoolean(p.getProperty("autoBhop")));
        if (p.containsKey("showHud")) SHOW_HUD.set(Boolean.parseBoolean(p.getProperty("showHud")));
        // Out of the way before saving: a save fires the reload event, which calls apply() and would import again.
        try {
            Files.move(f, f.resolveSibling(f.getFileName() + ".imported"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            SurfMod.LOG.warn("Could not rename {}: not imported ({})", f, e.toString());
            return;
        }
        SPEC.save();
        SurfMod.LOG.info("Imported {} into the client config", f);
    }

    private static void set(ModConfigSpec.DoubleValue v, Properties p, String key, double min, double max) {
        String s = p.getProperty(key);
        if (s == null) return;
        try {
            double d = Double.parseDouble(s.trim());
            if (Double.isFinite(d) && d >= min && d <= max) v.set(d);
        } catch (NumberFormatException ignored) {
            // left at the default
        }
    }
}
