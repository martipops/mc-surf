package net.martipops.surf.client;

import net.martipops.surf.SurfMode;
import net.martipops.surf.core.MoveConfig;
import net.martipops.surf.core.Physics;
import net.martipops.surf.core.Preset;
import net.martipops.surf.core.Rules;

/**
 * The player's own settings. The physics loop reads these fields; /surfc and the game change them and call save().
 * Where they live is the loader's: NeoForge's client config with its config screen (NeoForgeClientConfig), a
 * properties file on Fabric (FabricClientConfig). Each sets saver and copies its stored values in on load.
 */
public final class ClientConfig {
    public static final double DEFAULT_UNITS_PER_BLOCK = 40;
    public static final double TICK_66 = 1000.0 / 15.0;
    public static final double MIN_TICK_RATE = 20, MAX_TICK_RATE = 1000;
    public static final double MIN_UNITS_PER_BLOCK = 1, MAX_UNITS_PER_BLOCK = 1024;
    public static final double MAX_AIR_ACCELERATE = 100000;
    public static final double DEFAULT_SURF_AIR_ACCELERATE = 150, DEFAULT_BHOP_AIR_ACCELERATE = 1000;
    /** CS:S sv_gravity and sv_maxvelocity. */
    public static final double DEFAULT_GRAVITY = 800, DEFAULT_MAX_VELOCITY = 3500;
    public static final double MAX_GRAVITY = 10000, MIN_MAX_VELOCITY = 100, MAX_MAX_VELOCITY = 100000;

    /**
     * Hammer units per block: at 40 the CS:S eye height (64 u) is 1.6 blocks, Minecraft's 1.62, and the 62 u hull
     * is 1.55 blocks (docs/physics.md section 1).
     */
    public static double unitsPerBlock = DEFAULT_UNITS_PER_BLOCK;
    public static double tickRate = TICK_66;
    public static double surfAirAccelerate = DEFAULT_SURF_AIR_ACCELERATE;
    public static double bhopAirAccelerate = DEFAULT_BHOP_AIR_ACCELERATE;
    public static double gravity = DEFAULT_GRAVITY;
    public static double maxVelocity = DEFAULT_MAX_VELOCITY;
    public static boolean autoBhop = true;
    /**
     * "CS:S rampbugs": reproduce CS:S's own rampbugs (seams and lips that catch the surfer), for comparing with CS:S.
     * Off: the engine's fixes (docs/physics.md section 15).
     */
    public static boolean cssRampbugs = false;
    public static boolean showHud = true;
    public static boolean showSync = true;
    /** The keys line under the speed (W A S D, jump, duck). */
    public static boolean showKeys = true;
    public static boolean showTimer = true;
    public static boolean showHints = true;
    /**
     * Routine notices off chat: a checkpoint's split only on the run HUD while it shows the timer, and the server's
     * rules told once a game session (again when they change). Off: on the action bar and in chat each time.
     */
    public static boolean quietChat = true;
    /** Draw imported maps with their own textures where this computer has the game files (off: colours and grid). */
    public static boolean mapTextures = true;
    /** The first-run card was seen (it shows once). */
    public static boolean onboarded = false;
    /** Run history: attempts kept per course, the oldest pruned (kept/ never is); 0 saves none. */
    public static final int DEFAULT_HISTORY_KEEP = 50, MAX_HISTORY_KEEP = 10000;
    public static int historyKeep = DEFAULT_HISTORY_KEEP;

    /** Writes the fields to the loader's store. */
    public static Runnable saver = () -> { };

    private ClientConfig() {}

    /** Kept for callers: the loader's store loads the fields by itself. */
    public static void ensureLoaded() {}

    /** Writes the fields (changed by /surfc or the game) to the loader's store. */
    public static void save() {
        saver.run();
    }

    /** The rules of the server we're on (Rules.FREE in single player or with none): fixed values win. */
    public static Rules serverRules = Rules.FREE;

    /** The movement settings for a mode: the player's, with what the server fixes over them. */
    public static MoveConfig config(SurfMode mode) {
        MoveConfig c = effectivePhysics().apply(mode.defaults(), mode == SurfMode.BHOP);
        c.cssRampbugs = cssRampbugs;
        return c;
    }

    /** The physics in use: the player's own, with the server's fixed values over them. */
    public static Physics effectivePhysics() {
        return serverRules.over(physics());
    }

    /** The player's physics settings. */
    public static Physics physics() {
        return new Physics(tickRate, surfAirAccelerate, bhopAirAccelerate, gravity, maxVelocity, autoBhop);
    }

    /** Takes a preset's settings (not saved: call save()). */
    public static void apply(Preset p) {
        Physics s = p.physics;
        tickRate = s.tickRate();
        surfAirAccelerate = s.surfAirAccelerate();
        bhopAirAccelerate = s.bhopAirAccelerate();
        gravity = s.gravity();
        maxVelocity = s.maxVelocity();
        autoBhop = s.autoBhop();
    }

    public static double blocksPerUnit() {
        return 1.0 / unitsPerBlock;
    }
}
