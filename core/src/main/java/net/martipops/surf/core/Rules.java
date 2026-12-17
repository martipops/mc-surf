package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A server's rules: physics values it fixes for everyone (null: the player's own), the run styles it allows, who
 * may load maps and who may build (Access; listed: ops and Roles' lists), whether surf movement works in survival,
 * whether finishes are checked, whether admins may run the bot load test, and whether a saved map with anything
 * else inside its play volume ranks (isolatedSolids: pass, the default, or refuse; core/Eligibility). Read from a
 * {@code key=value} file (# comments, blank values mean "players choose" or the default); the same text, with only
 * what's set, goes to clients.
 */
public record Rules(Double tickRate, Double surfAirAccelerate, Double bhopAirAccelerate, Double gravity, Double maxVelocity,
                    Boolean autoBhop, Set<Style> styles, Access loadMaps, Access build, boolean survival, boolean checkRuns,
                    boolean loadTest, Access saveDrafts, boolean refuseIsolatedSolids) {
    public static final String PRESET = "preset", TICK_RATE = "tickRate", SURF_AIR_ACCELERATE = "surfAirAccelerate",
        BHOP_AIR_ACCELERATE = "bhopAirAccelerate", GRAVITY = "gravity", MAX_VELOCITY = "maxVelocity", AUTO_BHOP = "autoBhop",
        STYLES = "styles", LOAD_MAPS = "loadMaps", BUILD = "build", SURVIVAL = "survival", CHECK_RUNS = "checkRuns", LOAD_TEST = "loadTest",
        SAVE_DRAFTS = "saveDrafts", ISOLATED_SOLIDS = "isolatedSolids";
    /** isolatedSolids' values: a saved map's run passes through what's inside (the default), or the map doesn't rank. */
    public static final String SOLIDS_PASS = "pass", SOLIDS_REFUSE = "refuse";
    /** Who saves what they built as map drafts when the file doesn't say: ops (a save writes files on the server). */
    public static final Access DEFAULT_SAVE_DRAFTS = Access.OPS;
    /** The ranges a fixed value must lie in (the client settings' own). */
    public static final double MIN_TICK_RATE = 20, MAX_TICK_RATE = 1000, MAX_AIR_ACCELERATE = 100000, MAX_GRAVITY = 10000,
        MIN_MAX_VELOCITY = 100, MAX_MAX_VELOCITY = 100000;
    /** Who loads maps and who builds when the file doesn't say: ops, and everyone (points are placed with items). */
    public static final Access DEFAULT_LOAD_MAPS = Access.OPS, DEFAULT_BUILD = Access.EVERYONE;

    /**
     * Nothing fixed, every style, ops load maps, everyone builds, surf in survival allowed, finishes checked
     * (RunCheck), no load test.
     */
    public static final Rules FREE = new Rules(null, null, null, null, null, null, EnumSet.allOf(Style.class), DEFAULT_LOAD_MAPS,
        DEFAULT_BUILD, true, true, false, DEFAULT_SAVE_DRAFTS, false);

    /**
     * When the rules file can't be read and nothing was read before: FREE, but only ops build, load maps and save
     * drafts (the server fails closed: an unreadable file must not open what the file may have shut).
     */
    public static final Rules LOCKED = FREE.withGates(Access.OPS, Access.OPS, false, Access.OPS);

    /** The rules to go by when the file can't be read: the ones read before stay, else LOCKED (never FREE). */
    public static Rules afterReadError(Rules current, boolean readBefore) {
        return readBefore ? current : LOCKED;
    }

    /**
     * The rules to go by after reading a file that had problems (any line that didn't parse: a bad value, a missing
     * '=', a misspelt key, which may have been meant as build=). The gates (who loads maps, who builds, the load
     * test) don't move on a broken file: they stay as before (a reload), or are shut (ops, ops, off: the first read).
     * The rest of what parsed applies. A file without problems applies as it is, blanks meaning the defaults.
     */
    public static Rules afterProblems(Rules parsed, List<String> problems, Rules current, boolean readBefore) {
        if (problems.isEmpty()) return parsed;
        Rules gates = readBefore ? current : LOCKED;
        return parsed.withGates(gates.loadMaps, gates.build, gates.loadTest, gates.saveDrafts);
    }

    /** These rules with other gates: who loads maps, who builds, and whether the load test may run. */
    public Rules withGates(Access loadMaps, Access build, boolean loadTest) {
        return withGates(loadMaps, build, loadTest, saveDrafts);
    }

    /** The same, and who saves map drafts. */
    public Rules withGates(Access loadMaps, Access build, boolean loadTest, Access saveDrafts) {
        return new Rules(tickRate, surfAirAccelerate, bhopAirAccelerate, gravity, maxVelocity, autoBhop, styles, loadMaps, build,
            survival, checkRuns, loadTest, saveDrafts, refuseIsolatedSolids);
    }

    public Rules {
        styles = styles.isEmpty() ? EnumSet.allOf(Style.class) : EnumSet.copyOf(styles);
    }

    /** Whether anyone at all may load maps (the map menu shows to all). */
    public boolean everyoneLoadsMaps() {
        return loadMaps == Access.EVERYONE;
    }

    /** The player's settings with what the server fixes put over them. */
    public Physics over(Physics p) {
        return new Physics(or(tickRate, p.tickRate()), or(surfAirAccelerate, p.surfAirAccelerate()),
            or(bhopAirAccelerate, p.bhopAirAccelerate()), or(gravity, p.gravity()), or(maxVelocity, p.maxVelocity()),
            autoBhop != null ? autoBhop : p.autoBhop());
    }

    private static double or(Double fixed, double own) {
        return fixed != null ? fixed : own;
    }

    /** Whether the server fixes any physics value. */
    public boolean fixesPhysics() {
        return tickRate != null || surfAirAccelerate != null || bhopAirAccelerate != null || gravity != null || maxVelocity != null
            || autoBhop != null;
    }

    /** The value the server fixes for a numeric key (TICK_RATE ... MAX_VELOCITY), or null. */
    public Double fixed(String key) {
        return switch (key) {
            case TICK_RATE -> tickRate;
            case SURF_AIR_ACCELERATE -> surfAirAccelerate;
            case BHOP_AIR_ACCELERATE -> bhopAirAccelerate;
            case GRAVITY -> gravity;
            case MAX_VELOCITY -> maxVelocity;
            default -> null;
        };
    }

    /** The physics this server's main boards are for: what it fixes, over CS:S's defaults. */
    public Physics standard() {
        return over(Preset.CSS.physics);
    }

    /**
     * Which board a time set with this physics tag (Physics.tag) goes on: "" for the main one (the server's standard
     * physics), else the tag (its own board, so times only meet times set alike).
     */
    public String board(String tag, boolean bhop) {
        return tag.equals(standard().tag(bhop)) ? "" : tag;
    }

    public boolean allows(Style s) {
        return styles.contains(s);
    }

    /** The allowed style ids, comma-separated. */
    public String styleList() {
        return String.join(", ", styles.stream().map(s -> s.id).toList());
    }

    /**
     * The rules in the text. A preset sets every physics value; a key after it changes one. Unknown keys and bad
     * values are left out, each with a line in problems.
     */
    public static Rules parse(String text, List<String> problems) {
        Double[] v = new Double[5];
        Boolean auto = null;
        Set<Style> styles = EnumSet.noneOf(Style.class);
        Access loadMaps = DEFAULT_LOAD_MAPS, build = DEFAULT_BUILD, saveDrafts = DEFAULT_SAVE_DRAFTS;
        boolean survival = true, checkRuns = true, loadTest = false, refuseSolids = false;
        int lineNo = 0;
        for (String raw : text.split("\n")) {
            lineNo++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq < 0) {
                problems.add("line " + lineNo + ": no '=' in \"" + line + "\"");
                continue;
            }
            String key = line.substring(0, eq).strip(), value = line.substring(eq + 1).strip();
            if (value.isEmpty()) continue;
            String low = value.toLowerCase(Locale.ROOT);
            switch (key) {
                case PRESET -> {
                    Preset p = Preset.byId(value);
                    if (p == null) {
                        problems.add("line " + lineNo + ": no preset \"" + value + "\" (css, momentum, ksf, fun)");
                    } else {
                        Physics s = p.physics;
                        v[0] = s.tickRate(); v[1] = s.surfAirAccelerate(); v[2] = s.bhopAirAccelerate(); v[3] = s.gravity(); v[4] = s.maxVelocity();
                        auto = s.autoBhop();
                    }
                }
                case TICK_RATE -> v[0] = number(value, MIN_TICK_RATE, MAX_TICK_RATE, key, lineNo, problems, v[0]);
                case SURF_AIR_ACCELERATE -> v[1] = number(value, 0, MAX_AIR_ACCELERATE, key, lineNo, problems, v[1]);
                case BHOP_AIR_ACCELERATE -> v[2] = number(value, 0, MAX_AIR_ACCELERATE, key, lineNo, problems, v[2]);
                case GRAVITY -> v[3] = number(value, 0, MAX_GRAVITY, key, lineNo, problems, v[3]);
                case MAX_VELOCITY -> v[4] = number(value, MIN_MAX_VELOCITY, MAX_MAX_VELOCITY, key, lineNo, problems, v[4]);
                case AUTO_BHOP -> {
                    Boolean b = bool(low);
                    if (b == null) problems.add("line " + lineNo + ": " + key + " is true or false, not \"" + value + "\"");
                    else auto = b;
                }
                case STYLES -> {
                    for (String id : value.split("[,\\s]+")) {
                        Style st = Style.byId(id);
                        if (st == null) problems.add("line " + lineNo + ": no style \"" + id + "\" (normal, sw, hsw, w, ad, bw)");
                        else styles.add(st);
                    }
                }
                case LOAD_MAPS, BUILD, SAVE_DRAFTS -> {
                    Access a = Access.byId(low);
                    if (a == null) {
                        // Fails closed: a typo must never open building, map loading or saving to everyone.
                        problems.add("line " + lineNo + ": " + key + " is " + Access.ids() + ", not \"" + value + "\": ops only until it's fixed");
                        a = Access.OPS;
                    }
                    if (key.equals(LOAD_MAPS)) loadMaps = a;
                    else if (key.equals(BUILD)) build = a;
                    else saveDrafts = a;
                }
                case LOAD_TEST -> {
                    Boolean b = bool(low);
                    if (b == null) problems.add("line " + lineNo + ": " + key + " is true or false, not \"" + value + "\"");
                    else loadTest = b;
                }
                case SURVIVAL -> {
                    Boolean b = bool(low);
                    if (b == null) problems.add("line " + lineNo + ": " + key + " is true or false, not \"" + value + "\"");
                    else survival = b;
                }
                case CHECK_RUNS -> {
                    Boolean b = bool(low);
                    if (b == null) problems.add("line " + lineNo + ": " + key + " is true or false, not \"" + value + "\"");
                    else checkRuns = b;
                }
                case ISOLATED_SOLIDS -> {
                    if (low.equals(SOLIDS_PASS)) refuseSolids = false;
                    else if (low.equals(SOLIDS_REFUSE)) refuseSolids = true;
                    else problems.add("line " + lineNo + ": " + key + " is " + SOLIDS_PASS + " or " + SOLIDS_REFUSE + ", not \"" + value + "\"");
                }
                default -> problems.add("line " + lineNo + ": unknown setting \"" + key + "\"");
            }
        }
        return new Rules(v[0], v[1], v[2], v[3], v[4], auto, styles, loadMaps, build, survival, checkRuns, loadTest, saveDrafts, refuseSolids);
    }

    private static Double number(String value, double min, double max, String key, int lineNo, List<String> problems, Double old) {
        try {
            double d = Double.parseDouble(value);
            if (Double.isFinite(d) && d >= min && d <= max) return d;
        } catch (NumberFormatException ignored) {
            // reported below
        }
        problems.add("line " + lineNo + ": " + key + " must be a number from " + Physics.num(min) + " to " + Physics.num(max) + ", not \"" + value + "\"");
        return old;
    }

    private static Boolean bool(String low) {
        return low.equals("true") ? Boolean.TRUE : low.equals("false") ? Boolean.FALSE : null;
    }

    /** Only what's set, in parse's format: parse(encode()) gives these rules back. */
    public String encode() {
        List<String> out = new ArrayList<>();
        String[] keys = {TICK_RATE, SURF_AIR_ACCELERATE, BHOP_AIR_ACCELERATE, GRAVITY, MAX_VELOCITY};
        for (String k : keys) if (fixed(k) != null) out.add(k + "=" + fixed(k));
        if (autoBhop != null) out.add(AUTO_BHOP + "=" + autoBhop);
        if (styles.size() < Style.values().length) out.add(STYLES + "=" + String.join(",", styles.stream().map(s -> s.id).toList()));
        if (loadMaps != DEFAULT_LOAD_MAPS) out.add(LOAD_MAPS + "=" + loadMaps.id);
        if (build != DEFAULT_BUILD) out.add(BUILD + "=" + build.id);
        if (!survival) out.add(SURVIVAL + "=false");
        if (!checkRuns) out.add(CHECK_RUNS + "=false");
        if (loadTest) out.add(LOAD_TEST + "=true");
        if (saveDrafts != DEFAULT_SAVE_DRAFTS) out.add(SAVE_DRAFTS + "=" + saveDrafts.id);
        if (refuseIsolatedSolids) out.add(ISOLATED_SOLIDS + "=" + SOLIDS_REFUSE);
        return String.join("\n", out);
    }

    /** What players are told: "physics fixed: 100 tick, ...; styles normal, sw" or "no rules". */
    public String describe() {
        List<String> parts = new ArrayList<>();
        if (fixesPhysics()) {
            List<String> f = new ArrayList<>();
            if (tickRate != null) f.add(Physics.num(tickRate) + " tick");
            if (surfAirAccelerate != null) f.add("surf airaccelerate " + Physics.num(surfAirAccelerate));
            if (bhopAirAccelerate != null) f.add("bhop airaccelerate " + Physics.num(bhopAirAccelerate));
            if (gravity != null) f.add("gravity " + Physics.num(gravity));
            if (maxVelocity != null) f.add("speed cap " + Physics.num(maxVelocity));
            if (autoBhop != null) f.add(autoBhop ? "auto bhop" : "manual bhop");
            parts.add("physics fixed: " + String.join(", ", f));
        }
        if (styles.size() < Style.values().length) parts.add("styles: " + styleList());
        if (loadMaps == Access.EVERYONE) parts.add("anyone may load maps");
        if (loadMaps == Access.LISTED) parts.add("listed map loaders load maps");
        if (build == Access.OPS) parts.add("only ops build");
        if (build == Access.LISTED) parts.add("only listed builders build");
        if (loadTest) parts.add("load test allowed");
        if (saveDrafts == Access.EVERYONE) parts.add("builders save map drafts");
        if (saveDrafts == Access.LISTED) parts.add("listed map savers save map drafts");
        if (!survival) parts.add("no surf in survival");
        if (!checkRuns) parts.add("finishes not checked");
        if (refuseIsolatedSolids) parts.add("saved maps with anything else inside don't rank");
        return parts.isEmpty() ? "no rules (players choose)" : String.join("; ", parts);
    }
}
