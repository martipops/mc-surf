package net.martipops.surf.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Flags steps where a surfer's speed or direction changes in a way a frictionless ramp can't produce, and says which
 * surface did it. One definition shared by the rampbug finder (core tests, RampbugFuzzTest) and the game (the client
 * logs and marks each event for the replay tools). docs/physics.md section 15.
 *
 * <p>Use: {@link #begin} before a step, pass this as the step's {@link Movement.Probe}, then {@link #end} after it.
 *
 * <p>The test: the step started airborne on a surf-steep plane (riding a ramp), nothing teleported or pushed it, and
 * its speed ended more than {@link #LOSS_MIN} u/s (and {@link #LOSS_SHARE} of it) below what gravity alone leaves,
 * {@code sqrt(v0² − 2·g·Δy)}; or more than {@link #GAIN_MAX} above (air acceleration adds at most 30 u/s along the
 * wished direction). A clip along the ramp you ride takes almost nothing off: v·n is near 0.
 */
public final class RampbugDetector implements Movement.Probe {
    /** A loss smaller than this (u/s) is never flagged: air acceleration and rounding live below it. */
    public static final double LOSS_MIN = 50;
    /** Nor one under this share of the expected speed. */
    public static final double LOSS_SHARE = 0.05;
    /** A gain above what gravity explains by more than this (u/s) is flagged too: a clip can't add speed. */
    public static final double GAIN_MAX = 40;
    /** Surf-steep: an up component between these (Movement's own test; 0.7 is the standable limit). */
    static final double SURF_MIN_UP = 0.05;
    /** Moving into the ridden plane harder than this (cos of the angle between −v̂ and n) is landing on it. */
    static final double LANDING = 0.3;
    /** Below this speed (u/s) a surfer isn't going anywhere worth checking. */
    static final double MIN_SPEED = 200;

    /** What caused a flagged step. The first group are bugs; KINK, WALL, FLOOR and BLOCK are real geometry. */
    public enum Cause {
        /** The swept hull started and ended inside a solid: velocity zeroed (float error left it inside a piece). */
        ALL_SOLID(true),
        /** The hull started inside a solid and was pushed out (unstick). */
        STUCK(true),
        /** Three or more planes at once with no way along them: velocity zeroed. */
        CORNER(true),
        /** Five planes in one move: velocity zeroed. */
        TOO_MANY_PLANES(true),
        /** A clip turned the velocity against its start direction: zeroed. */
        TURNED_BACK(true),
        /** A bevel plane (axial or edge), which isn't a surface of the map: an invisible lip at a brush edge. */
        BEVEL(true),
        /** A real side of a ramp piece facing against the motion: the next piece's end face at a seam. */
        END_FACE(true),
        /** Speed lost or gained with no contact to explain it. */
        UNEXPLAINED(true),
        /** A real surf-steep side at an angle to the ridden plane: a kinked joint, real geometry. */
        KINK(false),
        /** A real near-vertical side of a brush with no surf face: a wall. */
        WALL(false),
        /** A real downward-facing side: the underside of something overhead. */
        CEILING(false),
        /** A real standable side: landing on a floor. */
        FLOOR(false),
        /** A Minecraft block box. */
        BLOCK(false);

        public final boolean bug;

        Cause(boolean bug) { this.bug = bug; }
    }

    /** One flagged step: where, what it touched, the speeds. Normals in Minecraft axes. */
    public record Event(long tick, V3 pos, V3 velBefore, V3 velAfter, double expected, Cause cause, V3 ridden, V3 hit,
                        long brush, boolean fixedBySeamNudge) {
        public double speedBefore() { return velBefore.length(); }
        public double speedAfter() { return velAfter.length(); }

        /** One log line: tick, position, normals, speeds. */
        public String describe() {
            return String.format(Locale.ROOT, "rampbug %s tick %d at (%.2f, %.2f, %.2f) u: %.0f -> %.0f u/s (expected %.0f), ridden %s, hit %s, brush %d%s",
                cause, tick, pos.x, pos.y, pos.z, speedBefore(), speedAfter(), expected, fmt(ridden), fmt(hit), brush,
                fixedBySeamNudge ? ", seam nudge used" : "");
        }

        private static String fmt(V3 n) {
            return n == null ? "-" : String.format(Locale.ROOT, "(%.3f, %.3f, %.3f)", n.x, n.y, n.z);
        }
    }

    private record Contact(Tracer.Result tr, V3 before, V3 after) {}

    private final MoveConfig config;
    /** The world's blocks per unit (Tracer.scale), to measure brushes against the hull. */
    private final double scale;
    private final List<Contact> contacts = new ArrayList<>();
    private Movement.Stop stop;
    private boolean unstuck, nudged;
    private V3 pos0, vel0, ridden;
    private boolean armed;

    /** config: the movement settings; scale: the world's blocks per unit (Tracer.scale()). */
    public RampbugDetector(MoveConfig config, double scale) {
        this.config = config;
        this.scale = scale;
    }

    /** Call before the step with the state it starts from. */
    public void begin(MoveState s) {
        contacts.clear();
        stop = null;
        unstuck = false;
        nudged = false;
        pos0 = s.pos;
        vel0 = s.vel;
        ridden = s.lastPlane;
        double speed = s.vel.length();
        // Riding: moving along the ramp, not falling onto it (a landing loses its speed into the ramp, as it should).
        armed = !s.onGround && ridden != null && surfSteep(ridden) && s.baseVel.lengthSq() == 0 && !s.pushed
            && speed >= MIN_SPEED && -s.vel.dot(ridden) < LANDING * speed;
    }

    /** Call after the step. teleported: a zone moved the player (never flagged). Returns the event, or null. */
    public Event end(MoveState s, long tick, boolean teleported) {
        last = judge(s, tick, teleported);
        return last;
    }

    /** The last step's event (from end), or null if it wasn't flagged. */
    public Event last() {
        return last;
    }

    private Event last;

    private Event judge(MoveState s, long tick, boolean teleported) {
        if (!armed || teleported || s.pushed) return null;
        double dy = s.pos.y - pos0.y;
        double sq = vel0.lengthSq() - 2 * config.gravity * dy;
        if (sq <= 0) return null;
        double expected = Math.sqrt(sq), speed = s.vel.length();
        boolean lost = expected - speed > Math.max(LOSS_MIN, LOSS_SHARE * expected);
        boolean gained = speed - expected > GAIN_MAX;
        if (!lost && !gained) return null;
        Contact worst = null;
        // The contact that took the most speed, not counting re-clips on the ridden plane itself (in a crease the
        // ramp takes back what a wall's clip turned into it: the wall is the cause). Only these: the ramp then.
        double worstLoss = Double.NEGATIVE_INFINITY;
        for (int pass = 0; pass < 2 && worst == null; pass++) {
            for (Contact c : contacts) {
                if (pass == 0 && ridingPlane(c.tr)) continue;
                double loss = c.before.length() - c.after.length();
                if (loss > worstLoss) {
                    worstLoss = loss;
                    worst = c;
                }
            }
        }
        Cause cause = classify(worst);
        // Ending on the ground with nothing worse: a landing, which takes the vertical speed (Source does too).
        if (s.onGround && (cause == Cause.UNEXPLAINED || cause == Cause.KINK)) cause = Cause.FLOOR;
        V3 hit = worst == null ? null : worst.tr.normal;
        long brush = worst == null || worst.tr.brush == null ? -1 : worst.tr.brush.id;
        return new Event(tick, pos0, vel0, s.vel, expected, cause, ridden, hit, brush, nudged);
    }

    private Cause classify(Contact worst) {
        if (stop == Movement.Stop.ALL_SOLID) return Cause.ALL_SOLID;
        if (unstuck) return Cause.STUCK;
        if (stop != null) {
            // A stop against real geometry (a crease running into a wall) is that geometry; otherwise the stop. The
            // ridden ramp's own re-clip in that crease doesn't count: the last other surface met is the cause.
            Contact lastOther = null;
            for (int i = contacts.size() - 1; i >= 0 && lastOther == null; i--) {
                if (!ridingPlane(contacts.get(i).tr)) lastOther = contacts.get(i);
            }
            if (lastOther == null && !contacts.isEmpty()) lastOther = contacts.get(contacts.size() - 1);
            Cause last = lastOther == null ? Cause.UNEXPLAINED : surface(lastOther);
            if (!last.bug) return last;
            return switch (stop) {
                case CORNER -> Cause.CORNER;
                case TOO_MANY_PLANES -> Cause.TOO_MANY_PLANES;
                default -> Cause.TURNED_BACK;
            };
        }
        if (worst == null || worst.tr.normal == null) return Cause.UNEXPLAINED;
        return surface(worst);
    }

    /** What kind of surface a contact was. */
    private Cause surface(Contact worst) {
        Tracer.Result tr = worst.tr;
        V3 n = tr.normal;
        if (n == null) return Cause.UNEXPLAINED;
        if (tr.brush == null) return Cause.BLOCK;
        if (tr.bevel) {
            // Bevels here are exact faces of brush + box (unlike Source's), so a bevel hit is a real edge of the
            // brush. It's a seam bug only on a piece of the ramp being ridden, and even there not if the real side
            // nearest it would have taken about as much speed (a sharp joint). Elsewhere judge that nearest side.
            V3 side = nearestSide(tr.brush, n);
            if (side == null) return Cause.BEVEL;
            if (continues(tr.brush, ridden) && standsOut(tr, side) <= SEAM_REACH) {
                double lossBevel = worst.before.length() - worst.after.length();
                double lossSide = worst.before.length() - Movement.clip(worst.before, side, 1).length();
                if (lossSide < REAL_SHARE * lossBevel) return Cause.BEVEL;
            }
            n = side;
        }
        if (n.y >= config.standableNormal) return Cause.FLOOR;
        if (n.y < -SURF_MIN_UP) return Cause.CEILING;
        // A surf-steep side is a ramp surface, even met head-on (a sharp corner or the far leg of a hairpin). But one
        // within a few degrees of the ridden plane takes well under 1% of the speed (1 − cos of the angle between
        // them, about 0.5% at 5.7°): a flagged loss on it is no kink, it's unexplained.
        if (surfSteep(n)) return ridden != null && n.dot(ridden) > COPLANAR_COS ? Cause.UNEXPLAINED : Cause.KINK;
        // A steep side of a brush whose own slope carries on the one ridden is that ramp's next piece: the face a
        // seam exposes, if it stands no taller out of the ridden slope than the seam fix reaches. Anything else
        // steep is a wall (the back of another ramp, the crotch of a fork met from behind, a tall lip).
        return continues(tr.brush, ridden) && standsOut(tr, n) <= SEAM_REACH ? Cause.END_FACE : Cause.WALL;
    }

    /** A ramp side this close to the ridden plane (cos; about 5.7 degrees) is the same surface, not a kink. */
    static final double COPLANAR_COS = 0.995;

    /** Whether a contact is a real side lying in the ridden plane (the ramp being ridden, or its next piece). */
    private boolean ridingPlane(Tracer.Result tr) {
        return ridden != null && tr.normal != null && !tr.bevel && tr.normal.dot(ridden) > COPLANAR_COS;
    }

    /** A bevel hit counts as its nearest real side when that side alone would take at least this share of the loss. */
    static final double REAL_SHARE = 0.75;

    /** The brush's own side whose normal is closest to n, or null. */
    private static V3 nearestSide(Brush b, V3 n) {
        V3 best = null;
        double bestDot = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < b.sides.length; i += 4) {
            V3 s = new V3(b.sides[i], b.sides[i + 1], b.sides[i + 2]);
            double d = s.dot(n);
            if (d > bestDot) {
                bestDot = d;
                best = s;
            }
        }
        return best;
    }

    static boolean surfSteep(V3 n) {
        return n.y > SURF_MIN_UP && n.y < 0.7;
    }

    /**
     * How far (units) a face may stand out of the ridden slope and still be a seam: the seam fix's largest nudge
     * (Movement's 2 units) and a little. A taller face is a lip or wall that's really there.
     */
    static final double SEAM_REACH = 2.5;

    /**
     * How far (units) the hit side stands out of the ridden plane, measured from the plane through the hull's lowest
     * corner along it at the contact: its highest corner's height above that plane.
     */
    private double standsOut(Tracer.Result tr, V3 n) {
        V3 r = ridden, mins = Movement.HULL_MINS, maxs = Movement.HULL_MAXS;
        V3 corner = new V3(r.x >= 0 ? mins.x : maxs.x, r.y >= 0 ? mins.y : maxs.y, r.z >= 0 ? mins.z : maxs.z);
        double base = r.dot(tr.end.add(corner));
        double top = Double.NEGATIVE_INFINITY;
        for (Brush.Face f : tr.brush.faces()) {
            if (f.normal().dot(n) < SAME_SIDE_COS) continue;
            for (V3 p : f.points()) top = Math.max(top, r.dot(p.mul(1 / scale)));
        }
        return top - base;
    }

    /** The side a contact's normal names (cos between normals). */
    private static final double SAME_SIDE_COS = 0.9999;

    /** A side this close to the ridden plane (cos) makes the brush part of the same ramp. */
    static final double CONTINUES_COS = Math.cos(Math.toRadians(15));

    /** Whether the brush has a surf-steep side close to the ridden plane: a piece of the same ramp. */
    private static boolean continues(Brush b, V3 ridden) {
        for (int i = 0; i < b.sides.length; i += 4) {
            V3 side = new V3(b.sides[i], b.sides[i + 1], b.sides[i + 2]);
            if (surfSteep(side) && side.dot(ridden) > CONTINUES_COS) return true;
        }
        return false;
    }

    @Override
    public void contact(Tracer.Result tr, V3 before, V3 after, boolean grounded) {
        if (!grounded) contacts.add(new Contact(tr, before, after));
    }

    @Override
    public void unbugged(double nudge) {
        nudged = true;
    }

    @Override
    public void stopped(Movement.Stop why) {
        if (stop == null) stop = why;
    }

    @Override
    public void unstuck(V3 from, V3 to) {
        unstuck = true;
    }
}
