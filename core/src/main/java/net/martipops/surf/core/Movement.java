package net.martipops.surf.core;

/**
 * One fixed tick of Source-style player movement, written from the public descriptions of the Quake/Source model:
 * ground friction, acceleration toward the wished direction, air acceleration with a capped wished speed (what makes
 * strafing and surfing work), and a sliding move that clips velocity along whatever it hits. A ramp steeper than
 * the standable slope is never ground, so the player slides on it in the air: that is surfing.
 *
 * <p>AGENTS / PORTERS: the canonical write-up is docs/physics.md. The tick order is section 3, accelerate and
 * air-accelerate section 5, ClipVelocity / SlideMove / WalkMove section 6, duck 7, unstick 8, categorize 9.
 * Change this file and that document together.
 */
public final class Movement {
    /**
     * CS:S's player hull, measured on a CS:S server (m_vecMaxs, docs/physics.md section 19): 32 x 62 standing,
     * 32 x 45 ducked. (72 / 54 are Half-Life 2's, which CS:S doesn't use.)
     */
    public static final V3 HULL_MINS = new V3(-16, 0, -16);
    public static final V3 HULL_MAXS = new V3(16, 62, 16);
    public static final V3 DUCK_MAXS = new V3(16, 45, 16);
    /** Ducking or standing in the air moves the origin by half the height difference: 8.5 u, measured in CS:S. */
    static final double AIR_DUCK_SHIFT = (HULL_MAXS.y - DUCK_MAXS.y) / 2;
    /**
     * CS:S jump stamina, measured on a CS:S server (docs/physics.md section 19): a jump sets m_flStamina to
     * 25 * 1000 / 19 = 1315.79 and each tick takes its milliseconds off. While it's above 0 the speed is scaled by
     * (100 - stamina / 1000 * 19) / 100.
     */
    static final double STAMINA_MAX = 100, STAMINA_RECOVER_RATE = 19, STAMINA_JUMP_COST = 25;
    static final double MS_PER_SECOND = 1000;
    static final double STAMINA_JUMP = STAMINA_JUMP_COST * MS_PER_SECOND / STAMINA_RECOVER_RATE;

    /** The stamina left this long after a jump (a jump sets it, each step runs it down by its milliseconds). */
    public static double staminaAfterJump(double seconds) {
        return Math.max(0, STAMINA_JUMP - seconds * MS_PER_SECOND);
    }
    /** Goldsrc's frame time the landing slowdown was tuned at. */
    static final double STAMINA_REFERENCE_FRAMETIME = 1.0 / 70;

    static double staminaRatio(double stamina) {
        return (STAMINA_MAX - stamina / MS_PER_SECOND * STAMINA_RECOVER_RATE) / STAMINA_MAX;
    }

    /** How far down to look for ground. */
    private static final double GROUND_PROBE = 2;
    private static final int MAX_BUMPS = 4;
    private static final int MAX_CLIP_PLANES = 5;
    private static final double STOP_EPSILON = 0.1;
    /** How far a stuck player is pushed looking for free space, in units. */
    private static final double[] UNSTICK_STEPS = {1, 2, 4, 8, 16, 24, 36};

    private Movement() {}

    public static V3 maxs(MoveState s) {
        return s.ducked ? DUCK_MAXS : HULL_MAXS;
    }

    /**
     * After game code moves the player (a teleport, a reset, a script's start): checks the ground before the next
     * move, as Source does when m_bGameCodeMovedPlayer is set. Measured: CS:S treats a player put 1 u above a floor
     * as on the ground for that first tick (docs/physics.md section 19).
     */
    public static void teleported(MoveState s, MoveConfig c, Tracer t) {
        t.cssEntry(c.cssRampbugs);
        categorize(s, c, t);
    }

    /** Why a slide-move stopped the player outright. */
    public enum Stop { ALL_SOLID, CORNER, TOO_MANY_PLANES, TURNED_BACK }

    /**
     * Watches one step from inside: every surface a move touched and every outright stop. The rampbug finder (core
     * tests) and the in-game detector (RampbugDetector) use it; null costs nothing. docs/physics.md section 15.
     */
    public interface Probe {
        /** A trace of the air or ground move hit something: the velocity before and after its clip. */
        default void contact(Tracer.Result tr, V3 before, V3 after, boolean grounded) {}
        /** The seam fix moved the start this far off the surf plane to slip past a seam. */
        default void unbugged(double nudge) {}
        /** The move zeroed the velocity. */
        default void stopped(Stop why) {}
        /** The hull started inside a solid and was pushed out. */
        default void unstuck(V3 from, V3 to) {}
    }

    /** Advances the state by one tick of the config's interval. */
    public static void step(MoveState s, MoveInput in, MoveConfig c, Tracer t) {
        step(s, in, c, t, null);
    }

    /** As above, reporting what the move touched to the probe (or null). */
    public static void step(MoveState s, MoveInput in, MoveConfig c, Tracer t, Probe probe) {
        double dt = c.tickInterval();
        t.cssEntry(c.cssRampbugs);
        if (!s.pos.isFinite() || !s.vel.isFinite()) s.vel = V3.ZERO;
        unstick(s, t, probe);
        duck(s, in, t);

        // ReduceTimers: stamina runs down by the tick's milliseconds.
        if (c.stamina) s.stamina = Math.max(0, s.stamina - dt * MS_PER_SECOND);

        // StartGravity: the first half of the tick's gravity, on the ground too (Source does; the ground zeroes it).
        double halfGravity = c.gravity * 0.5 * dt;
        s.vel = s.vel.withY(s.vel.y - halfGravity);
        // A push's vertical base velocity goes in as an acceleration (times the frametime) and is spent (Source).
        if (s.baseVel.y != 0) {
            s.vel = s.vel.withY(s.vel.y + s.baseVel.y * dt);
            s.baseVel = s.baseVel.withY(0);
        }

        boolean wantJump = in.jump() && (c.autoBhop || !s.jumpHeld);
        s.jumpHeld = in.jump();
        if (s.onGround && wantJump) {
            // CheckJumpButton, measured against CS:S (docs/physics.md section 19): the jump speed is ADDED to the
            // vertical speed (set outright only when ducked), then FinishGravity takes another half. With the end
            // of the tick's half, a standing jump leaves the tick at 301.99 - 18 = 283.99 u/s, as in CS:S.
            double up = s.ducked ? c.jumpSpeed : s.vel.y + c.jumpSpeed;
            // A jump with stamina left is weaker (no frame-time power here), then stamina is full again.
            if (c.stamina && s.stamina > 0) up *= staminaRatio(s.stamina);
            if (c.stamina) s.stamina = STAMINA_JUMP;
            s.vel = s.vel.withY(up - halfGravity);
            s.onGround = false;
        }

        if (s.onGround && c.stamina && s.stamina > 0) {
            // The landing slowdown (CS:S WalkMove), as Goldsrc tuned it at 70 fps: the ratio to the power dt * 70.
            double k = Math.pow(staminaRatio(s.stamina), dt / STAMINA_REFERENCE_FRAMETIME);
            s.vel = new V3(s.vel.x * k, s.vel.y, s.vel.z * k);
        }
        if (s.onGround) friction(s, c, dt);

        // The wished direction: flat, from the yaw.
        double yaw = Math.toRadians(in.yaw());
        V3 forward = new V3(-Math.sin(yaw), 0, Math.cos(yaw));
        V3 right = new V3(-Math.cos(yaw), 0, -Math.sin(yaw));
        V3 wish = forward.mul(in.forwardMove()).add(right.mul(in.sideMove()));
        double wishSpeed = wish.length();
        V3 wishDir = wish.normalized();
        double cap = c.maxSpeed * (s.ducked && s.onGround ? c.duckSpeed : 1);
        if (wishSpeed > cap) wishSpeed = cap;

        // The plane the seam fix rides: the surface just under the player as the step starts, never one remembered
        // from an earlier step. A run's recording carries positions, not planes, so the server re-simulating it
        // (RunVerify) must be able to work this out from a position alone, or it parts from the client where the
        // client remembered a ramp it had already left (review recheck, 2026-12-14: 21 u after a ramp's edge).
        V3 planeUnder = c.cssRampbugs || s.onGround ? null : restingPlane(s, c, t);
        s.lastPlane = null;
        // A push's horizontal base velocity carries the move and is taken off after (Source's WalkMove and AirMove).
        boolean based = s.baseVel.x != 0 || s.baseVel.z != 0;
        if (s.onGround) {
            s.vel = s.vel.withY(0);
            accelerate(s, wishDir, wishSpeed, c.accelerate, dt);
            s.vel = s.vel.withY(0);
            if (based) s.vel = s.vel.add(s.baseVel);
            walkMove(s, c, t, dt, probe);
        } else {
            airAccelerate(s, wishDir, wishSpeed, c, dt);
            if (based) s.vel = s.vel.add(s.baseVel);
            slideMove(s, t, dt, false, c, planeUnder, probe);
        }
        if (based) s.vel = s.vel.sub(s.baseVel);

        categorize(s, c, t);
        if (!s.onGround) s.vel = s.vel.withY(s.vel.y - halfGravity);
        else s.vel = s.vel.withY(0);
        clampVelocity(s, c);
    }

    private static void friction(MoveState s, MoveConfig c, double dt) {
        double speed = s.vel.length();
        if (speed < 0.1) return;
        double control = Math.max(speed, c.stopSpeed);
        double drop = control * c.friction * dt;
        double newSpeed = Math.max(0, speed - drop);
        s.vel = s.vel.mul(newSpeed / speed);
    }

    private static void accelerate(MoveState s, V3 wishDir, double wishSpeed, double accel, double dt) {
        double add = wishSpeed - s.vel.dot(wishDir);
        if (add <= 0) return;
        double gain = Math.min(accel * dt * wishSpeed, add);
        s.vel = s.vel.addScaled(wishDir, gain);
    }

    private static void airAccelerate(MoveState s, V3 wishDir, double wishSpeed, MoveConfig c, double dt) {
        double capped = Math.min(wishSpeed, c.airSpeedCap);
        double add = capped - s.vel.dot(wishDir);
        if (add <= 0) return;
        double gain = Math.min(c.airAccelerate * wishSpeed * dt, add);
        s.vel = s.vel.addScaled(wishDir, gain);
    }

    /** Removes the part of the velocity going into the plane (overbounce 1 slides exactly along it). */
    static V3 clip(V3 v, V3 n, double overbounce) {
        double back = v.dot(n) * overbounce;
        V3 out = v.sub(n.mul(back));
        double x = Math.abs(out.x) < STOP_EPSILON ? 0 : out.x;
        double y = Math.abs(out.y) < STOP_EPSILON ? 0 : out.y;
        double z = Math.abs(out.z) < STOP_EPSILON ? 0 : out.z;
        out = new V3(x, y, z);
        double adjust = out.dot(n);
        if (adjust < 0) out = out.sub(n.mul(adjust));
        return out;
    }

    /** Moves along the velocity for dt, sliding along up to a few surfaces. Returns true if it hit anything. */
    private static boolean slideMove(MoveState s, Tracer t, double dt, boolean grounded, MoveConfig c, V3 planeUnder, Probe probe) {
        V3 maxs = maxs(s);
        // The surf plane we're riding, for the rampbug fix: the one under the player at the step's start, or one hit
        // during this move.
        V3 surfPlane = !c.cssRampbugs && planeUnder != null && surfSteep(planeUnder, c) ? planeUnder : null;
        V3 primal = s.vel;
        V3 original = s.vel;
        V3[] planes = new V3[MAX_CLIP_PLANES];
        int numPlanes = 0;
        double timeLeft = dt;
        boolean blocked = false;
        for (int bump = 0; bump < MAX_BUMPS; bump++) {
            if (s.vel.lengthSq() == 0) break;
            V3 end = s.pos.addScaled(s.vel, timeLeft);
            Tracer.Result tr = t.trace(s.pos, end, HULL_MINS, maxs);
            if (tr.allSolid) {
                if (probe != null) probe.stopped(Stop.ALL_SOLID);
                s.vel = V3.ZERO;
                return true;
            }
            if (!grounded && surfPlane != null && tr.fraction < 1 && tr.normal != null && riding(s.vel, surfPlane)
                && blocking(s.vel, tr, c)) {
                tr = unbug(s, t, timeLeft, maxs, surfPlane, tr, probe, c);
            }
            V3 before = s.vel;
            if (!c.cssRampbugs && tr.normal != null && tr.fraction < 1 && surfSteep(tr.normal, c)) surfPlane = tr.normal;
            if (tr.fraction > 0) {
                s.pos = tr.end;
                original = s.vel;
                numPlanes = 0;
            }
            if (tr.fraction >= 1 || tr.normal == null) break;
            blocked = true;
            s.lastPlane = tr.normal;
            timeLeft -= timeLeft * tr.fraction;
            if (numPlanes >= MAX_CLIP_PLANES) {
                if (probe != null) probe.stopped(Stop.TOO_MANY_PLANES);
                s.vel = V3.ZERO;
                break;
            }
            s.touched(tr.normal); // run history's contact normals (Marks)
            int same = c.cssRampbugs ? -1 : samePlane(planes, numPlanes, tr.normal);
            if (same >= 0) {
                // The neighbouring piece of a surface already hit (a seam): one plane, not a new one. Three planes
                // would otherwise stop the player dead in a plain two-plane crease.
                planes[same] = tr.normal;
            } else {
                planes[numPlanes++] = tr.normal;
            }
            if (numPlanes == 1 && !grounded) {
                // In the air one surface: slide along it (a surf ramp).
                s.vel = clip(original, planes[0], 1.0);
                original = s.vel;
            } else {
                int i;
                for (i = 0; i < numPlanes; i++) {
                    s.vel = clip(original, planes[i], 1.0);
                    int j;
                    for (j = 0; j < numPlanes; j++) {
                        if (j != i && s.vel.dot(planes[j]) < 0) break;
                    }
                    if (j == numPlanes) break;
                }
                if (i == numPlanes) {
                    // Into a crease: follow it, or stop in a corner.
                    if (numPlanes != 2) {
                        if (probe != null) {
                            probe.contact(tr, before, V3.ZERO, grounded);
                            probe.stopped(Stop.CORNER);
                        }
                        s.vel = V3.ZERO;
                        break;
                    }
                    V3 dir = planes[0].cross(planes[1]).normalized();
                    s.vel = dir.mul(dir.dot(s.vel));
                }
            }
            if (probe != null) probe.contact(tr, before, s.vel, grounded);
            if (s.vel.dot(primal) <= 0) {
                if (probe != null) probe.stopped(Stop.TURNED_BACK);
                s.vel = V3.ZERO;
                break;
            }
        }
        return blocked;
    }

    /** Ground movement: a straight move if clear, else the better of sliding and stepping up a stair. */
    private static void walkMove(MoveState s, MoveConfig c, Tracer t, double dt, Probe probe) {
        if (s.vel.lengthSq() == 0) return;
        V3 maxs = maxs(s);
        V3 dest = s.pos.addScaled(s.vel, dt);
        Tracer.Result tr = t.trace(s.pos, dest, HULL_MINS, maxs);
        if (tr.fraction >= 1) {
            s.pos = tr.end;
            stayOnGround(s, c, t);
            return;
        }
        V3 startPos = s.pos, startVel = s.vel;
        // Plain slide.
        slideMove(s, t, dt, true, c, null, probe);
        V3 downPos = s.pos, downVel = s.vel;
        // Step: up, slide, down.
        s.pos = startPos;
        s.vel = startVel;
        Tracer.Result up = t.trace(s.pos, s.pos.add(new V3(0, c.stepSize, 0)), HULL_MINS, maxs);
        if (!up.startSolid && !up.allSolid) s.pos = up.end;
        slideMove(s, t, dt, true, c, null, null);
        Tracer.Result down = t.trace(s.pos, s.pos.sub(new V3(0, c.stepSize, 0)), HULL_MINS, maxs);
        if (!down.allSolid) s.pos = down.end;
        boolean steppedOntoGround = down.hit() && down.normal != null && down.normal.y >= c.standableNormal;
        double downDist = sq(downPos.x - startPos.x) + sq(downPos.z - startPos.z);
        double upDist = sq(s.pos.x - startPos.x) + sq(s.pos.z - startPos.z);
        if (!steppedOntoGround || downDist >= upDist) {
            s.pos = downPos;
            s.vel = downVel;
        } else {
            s.vel = new V3(s.vel.x, downVel.y, s.vel.z);
        }
        stayOnGround(s, c, t);
    }

    /** Keeps a walking player on the ground going down slopes and stairs. */
    private static void stayOnGround(MoveState s, MoveConfig c, Tracer t) {
        V3 maxs = maxs(s);
        Tracer.Result up = t.trace(s.pos, s.pos.add(new V3(0, 2, 0)), HULL_MINS, maxs);
        V3 start = up.end;
        Tracer.Result down = t.trace(start, s.pos.sub(new V3(0, c.stepSize, 0)), HULL_MINS, maxs);
        if (down.hit() && down.fraction > 0 && !down.startSolid && down.normal != null && down.normal.y >= c.standableNormal) {
            s.pos = down.end;
        }
    }

    /** The hull traced GROUND_PROBE units straight down from where it is. */
    private static Tracer.Result probeDown(MoveState s, Tracer t) {
        return t.trace(s.pos, s.pos.sub(new V3(0, GROUND_PROBE, 0)), HULL_MINS, maxs(s));
    }

    /**
     * The surface just under a player in the air (categorize's probe, GROUND_PROBE units down): the plane the seam fix
     * rides in a step starting here. A function of the position alone, so a host rebuilding a state from a run's
     * positions (RunVerify) gets what the client got. Null when the probe finds nothing or a floor.
     *
     * <p>Going straight down only nears a steep wall slowly (n.y units across its plane per unit down), so a player
     * the seam fix lifted a unit off a near-vertical surf wall is out of the 2-unit probe's reach, and the next step
     * had no plane to fix a seam on (drawn sections, 2026-12-14). When the short probe finds nothing, a longer one
     * looks for a surf wall within SEAM_PIECE_REACH across its plane, the most any nudge leaves; anything further, a
     * floor or what lies below a gap is still nothing.
     */
    public static V3 restingPlane(MoveState s, MoveConfig c, Tracer t) {
        Tracer.Result tr = probeDown(s, t);
        if (tr.allSolid) return null;
        if (!tr.hit()) return steepWallBeside(s, c, t);
        if (tr.normal == null) return null;
        V3 n = ridden(tr);
        return n.y < c.standableNormal ? n : null;
    }

    /** The surf wall within SEAM_PIECE_REACH across its plane that a long probe down meets, or null. */
    private static V3 steepWallBeside(MoveState s, MoveConfig c, Tracer t) {
        Tracer.Result tr = t.trace(s.pos, s.pos.sub(new V3(0, STEEP_PROBE, 0)), HULL_MINS, maxs(s));
        if (!tr.hit() || tr.normal == null || tr.allSolid || tr.startSolid) return null;
        V3 n = ridden(tr);
        // Going down d units nears the plane by d * n.y: that's how far across it the hull is.
        double across = tr.fraction * STEEP_PROBE * n.y;
        return surfSteep(n, c) && across <= SEAM_PIECE_REACH ? n : null;
    }

    /**
     * The surface a probe's hit stands for. A bevel is an edge, not a surface anyone rides: the next piece of a ramp
     * standing a little proud is met first by the probe, at its edge. What's ridden there is that piece's real side
     * nearest the bevel.
     */
    private static V3 ridden(Tracer.Result tr) {
        return tr.bevel && tr.brush != null ? nearestSide(tr.brush, tr.normal) : tr.normal;
    }

    /** The brush's real side (not a bevel) most like n. */
    private static V3 nearestSide(Brush b, V3 n) {
        V3 best = n;
        double most = Double.NEGATIVE_INFINITY;
        for (int i = 0; i + 3 < b.sides.length; i += 4) {
            double d = b.sides[i] * n.x + b.sides[i + 1] * n.y + b.sides[i + 2] * n.z;
            if (d > most) {
                most = d;
                best = new V3(b.sides[i], b.sides[i + 1], b.sides[i + 2]);
            }
        }
        return best;
    }

    /** Decides whether the player stands on ground, and snaps onto it. */
    private static void categorize(MoveState s, MoveConfig c, Tracer t) {
        if (s.vel.y > c.nonJumpVelocity) {
            s.onGround = false;
            return;
        }
        Tracer.Result tr = probeDown(s, t);
        if (tr.hit() && tr.normal != null && tr.normal.y >= c.standableNormal && !tr.allSolid) {
            // On the ground without being moved onto it: Source's CategorizePosition doesn't snap (measured in
            // CS:S: a landing tick ends up to 2 u above the floor, a player standing still stays there), and
            // WalkMove's StayOnGround brings a moving player down.
            s.onGround = true;
        } else {
            s.onGround = false;
            if (tr.hit() && tr.normal != null) s.lastPlane = tr.normal;
        }
    }

    /**
     * How hard a hit must oppose the motion for the seam fix to try slipping past it: cos of the angle between −v
     * and the normal. 0.3 is a clip that would take about 5% of the speed (1 − √(1 − 0.3²)); a ramp's own next
     * piece takes far less. (Until 2026-12-14 only head-on hits, 0.7, were tried: glancing sliver faces on
     * Momentum's surf_utopia still caught surfers.)
     */
    private static final double RAMPBUG_BLOCKING = 0.3;
    /** Units off the surf plane tried, in order, to slip past a seam. */
    private static final double[] RAMPBUG_NUDGES = {0.25, 0.5, 1, 2};
    /** Ramp slopes for the fix: steeper than this up-component's floor, too steep to stand on. */
    private static final double SURF_MIN_UP = 0.05;

    /**
     * Planes this close (cos of the angle between normals) are one surface split by a seam: Quake 3's slide move
     * treats a plane it already hit the same way (at 0.99). About 5.7 degrees: a curve's pieces turn less than that.
     */
    private static final double SAME_PLANE_COS = 0.995;

    /** The index of an already-clipped plane the normal is (nearly) the same as, or -1. */
    private static int samePlane(V3[] planes, int count, V3 n) {
        for (int i = 0; i < count; i++) if (planes[i].dot(n) > SAME_PLANE_COS) return i;
        return -1;
    }

    private static boolean surfSteep(V3 n, MoveConfig c) {
        return n.y > SURF_MIN_UP && n.y < c.standableNormal;
    }

    /** Whether the motion runs along the surf plane (riding it) rather than into it (landing on it). */
    private static boolean riding(V3 v, V3 surfPlane) {
        double len = v.length();
        return len > 0 && -v.dot(surfPlane) < RAMPBUG_BLOCKING * len;
    }

    /**
     * Whether a hit blocks the motion like a seam's obstacle: a bevel, or a costly clip on a face that isn't a ramp
     * surface itself. A ramp surface is never one: landing on a ramp opposes the fall (−v̂·n up to 0.7) and must
     * land, and a ramp's next piece rising at a bend is clipped against, as it should be.
     */
    private static boolean blocking(V3 v, Tracer.Result tr, MoveConfig c) {
        double len = v.length();
        if (tr.bevel) return true;
        return !surfSteep(tr.normal, c) && len > 0 && -v.dot(tr.normal) > RAMPBUG_BLOCKING * len;
    }

    /**
     * Rampbug fix (our own design; Momentum Mod fixes the same thing its own way). While surfing, the hull can
     * meet the end face of the next brush of a ramp (or a bevel at its edge) before its slope: a lip where pieces
     * don't line up, a sliver side, the inside of a bend. If moving the start a fraction of a unit off the surf plane
     * lets the move go further without such a hit, take that instead. A real wall doesn't clear with a 2-unit
     * nudge, so only seams and lips under 2 units are affected. docs/physics.md section 15.
     */
    private static Tracer.Result unbug(MoveState s, Tracer t, double timeLeft, V3 maxs, V3 surfPlane, Tracer.Result hit, Probe probe,
                                       MoveConfig c) {
        if (!seamPiece(hit.brush, surfPlane, s.pos, maxs, t.scale(), c)) return hit;
        for (double nudge : RAMPBUG_NUDGES) {
            V3 from = s.pos.addScaled(surfPlane, nudge);
            // The hull really moves there: nothing may be in the way (a bigger nudge crosses the same path, so stop).
            Tracer.Result way = t.trace(s.pos, from, HULL_MINS, maxs);
            if (way.startSolid || way.fraction < 1) break;
            Tracer.Result tr = t.trace(from, from.addScaled(s.vel, timeLeft), HULL_MINS, maxs);
            if (tr.startSolid || tr.allSolid) continue;
            boolean clear = tr.fraction >= 1 || tr.normal == null || !blocking(s.vel, tr, c);
            if (clear && tr.fraction > hit.fraction) {
                s.pos = from;
                s.rampbugFixes++;
                if (probe != null) probe.unbugged(nudge);
                return tr;
            }
        }
        return hit;
    }

    /** A side this close to the surf plane (cos of the angle) makes a brush a piece of the ramp being ridden. */
    static final double SEAM_PIECE_COS = Math.cos(Math.toRadians(15));
    /** How far (units) that side's plane may lie from the hull and still be the same ramp's: the largest nudge and a little. */
    static final double SEAM_PIECE_REACH = 2.5;
    /** How far down the steep-wall probe looks: a surf wall at the least slope, SEAM_PIECE_REACH across its plane. */
    private static final double STEEP_PROBE = SEAM_PIECE_REACH / SURF_MIN_UP;

    /**
     * Whether a brush is a piece of the ramp being ridden, so a hit on it can be a seam: it has a ramp side within
     * 15 degrees of the surf plane, and that side's plane passes within SEAM_PIECE_REACH of the hull's face on it
     * (a lip of a seam, not another ramp further off). Not a block, a wall or a freestanding box.
     */
    static boolean seamPiece(Brush b, V3 surfPlane, V3 pos, V3 maxs, double scale, MoveConfig c) {
        if (b == null) return false;
        for (int i = 0; i < b.sides.length; i += 4) {
            V3 m = new V3(b.sides[i], b.sides[i + 1], b.sides[i + 2]);
            if (!surfSteep(m, c) || m.dot(surfPlane) < SEAM_PIECE_COS) continue;
            // The hull's corner deepest along −m, and how far it is out of the side's plane (units; negative: under it).
            V3 corner = new V3(m.x >= 0 ? HULL_MINS.x : maxs.x, m.y >= 0 ? HULL_MINS.y : maxs.y, m.z >= 0 ? HULL_MINS.z : maxs.z);
            double off = m.dot(pos.add(corner)) - b.sides[i + 3] / scale;
            if (Math.abs(off) <= SEAM_PIECE_REACH) return true;
        }
        return false;
    }

    private static void duck(MoveState s, MoveInput in, Tracer t) {
        double diff = AIR_DUCK_SHIFT;
        if (in.duck() && !s.ducked) {
            s.ducked = true;
            // In the air the legs come up (the hull's centre stays put): +8.5 u, as measured in CS:S.
            if (!s.onGround) s.pos = s.pos.add(new V3(0, diff, 0));
        } else if (!in.duck() && s.ducked) {
            V3 target = s.onGround ? s.pos : s.pos.sub(new V3(0, diff, 0));
            Tracer.Result tr = t.trace(target, target, HULL_MINS, HULL_MAXS);
            if (!tr.startSolid) {
                s.ducked = false;
                s.pos = target;
            }
        }
    }

    /** A player inside a solid (a brush built around them) is pushed to the nearest free spot. */
    private static void unstick(MoveState s, Tracer t, Probe probe) {
        V3 maxs = maxs(s);
        if (!t.trace(s.pos, s.pos, HULL_MINS, maxs).startSolid) return;
        V3[] dirs = {V3.UP, new V3(1, 0, 0), new V3(-1, 0, 0), new V3(0, 0, 1), new V3(0, 0, -1), new V3(0, -1, 0)};
        for (double step : UNSTICK_STEPS) {
            for (V3 d : dirs) {
                V3 p = s.pos.addScaled(d, step);
                if (!t.trace(p, p, HULL_MINS, maxs).startSolid) {
                    if (probe != null) probe.unstuck(s.pos, p);
                    s.pos = p;
                    return;
                }
            }
        }
    }

    private static void clampVelocity(MoveState s, MoveConfig c) {
        double m = c.maxVelocity;
        s.vel = new V3(clampAbs(s.vel.x, m), clampAbs(s.vel.y, m), clampAbs(s.vel.z, m));
    }

    private static double clampAbs(double v, double m) {
        return v > m ? m : (v < -m ? -m : v);
    }

    private static double sq(double v) {
        return v * v;
    }
}
