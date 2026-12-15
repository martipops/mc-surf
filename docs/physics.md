# mc-surf movement physics: the canonical write-up

This is the reference for anyone, human or agent, who ports this movement to another engine (Fabric,
another Minecraft version, Horizon, Godot or anything else). The code lives in `core/` (pure Java 17, no
Minecraft) and follows this document. If they disagree, fix one so they agree again, and say which in the
commit.

- `core/src/main/java/net/martipops/surf/core/Movement.java`: one tick of movement (sections 3 to 9)
- `core/.../Tracer.java`: the swept-box trace (section 10)
- `core/.../Brush.java`, `BrushSet.java`: convex brushes, bevels, the grid index (section 11)
- `core/.../MoveConfig.java`: every constant (section 2)
- `src/main/java/.../client/ClientPhysics.java`: the fixed-rate loop inside Minecraft (section 12)
- `core/.../bsp/`: Source map import (section 13)

Provenance: the model was written clean-room from public descriptions of Quake/Source player movement: the
Valve Developer Community wiki, community write-ups of air strafing and surfing, and general knowledge of the
Quake slide-move. No Valve, Quake or Momentum Mod code was copied. Momentum Mod's game repository is under
Valve's Source 1 SDK License (free distribution only), so it wasn't used. Keep it that way in any port.

## 1. Units and axes

- The engine works in **Hammer units** (u) and seconds. All constants are Source's, unchanged.
- Axes are **Minecraft's**: Y up, X east, Z south. Source is Z-up, so the BSP importer converts (section 13);
  the engine never sees Source axes.
- The player's origin is the **centre of the feet** (Minecraft's entity position). Hull:
  - standing: mins (-16, 0, -16), maxs (16, 62, 16)
  - ducked: maxs y = 45
  - **Measured on a CS:S server** (`m_vecMaxs`, section 19). 72 / 54 are Half-Life 2's, and this engine used them
    until 2026-12-13. CS:S's eye is at 64 u standing and 47 u ducked.
- **Scale** `s` is blocks per unit. The default is 1/40 (`ClientConfig.unitsPerBlock = 40`), so the CS:S eye
  height of 64 u is 1.6 blocks (Minecraft's is 1.62) and the 62 u hull is 1.55 blocks. World brushes are stored
  in **blocks**, and the tracer converts at the
  boundary: HU position × s gives blocks. Changing the scale therefore never moves a ramp; it changes how big
  the player is relative to it. An imported map plays exactly like the original only when its import scale
  equals the player scale.
- Velocity crosses to Minecraft as blocks per tick: `v_mc = v_hu * s / 20`.

## 2. Constants (MoveConfig)

| Name | Value | Source cvar / meaning |
|---|---|---|
| gravity | 800 u/s² | sv_gravity |
| accelerate | 5 | sv_accelerate (ground) |
| airAccelerate | 150 surf, 1000 bhop | sv_airaccelerate (CS:S default 10; community servers use these) |
| friction | 4 | sv_friction |
| stopSpeed | 75 u/s | sv_stopspeed |
| maxSpeed | 250 u/s | knife-out max speed |
| maxVelocity | 3500 u/s per axis | sv_maxvelocity |
| airSpeedCap | 30 u/s | the hard-coded air wish-speed cap |
| jumpSpeed | √(2·800·57) ≈ 301.993 u/s | a 57-unit jump |
| stepSize | 18 u | sv_stepsize |
| standableNormal | 0.7 | ground if normal.y ≥ 0.7 (slopes up to ~45.57°) |
| nonJumpVelocity | 140 u/s | moving up faster than this is never ground |
| keySpeed | 400 | cl_forwardspeed / cl_sidespeed |
| duckSpeed | 0.34 | ducked ground speed factor |
| tickRate | 66.67 (15 ms) | CS:S default tickrate; 100 and 128 selectable |
| cssRampbugs | false | "CS:S rampbugs": true reproduces CS:S's own rampbugs for parity work (section 15) |
| DIST_EPSILON | 0.03125 u | traces stop this far from a surface |
| STOP_EPSILON | 0.1 u/s | ClipVelocity zeroes smaller components |
| MAX_BUMPS | 4 | slide-move iterations |
| MAX_CLIP_PLANES | 5 | planes remembered in one slide-move |
| GROUND_PROBE | 2 u | how far down to look for ground |

Note the 45° trap: a 45° slope has normal.y = 0.7071, so it counts as **ground**. A surf ramp must be steeper
than ~45.57°. The ramp builders and the self-test use slopes of about 51° to 53°.

## 3. One tick, in order (`Movement.step`)

`dt = 1 / tickRate`. The input is forwardMove, sideMove (±400 from keys), yaw and pitch (Minecraft degrees:
yaw 0 faces +Z and increases clockwise seen from above; pitch down is positive), jump and duck.

1. Sanitise: a non-finite position or velocity zeroes the velocity.
2. **Unstick** (section 8): if the hull starts inside a solid, push it out.
3. **Duck** (section 7).
4. **Stamina** runs down (ReduceTimers): `stamina = max(0, stamina − dt·1000)` (section 19).
5. **First half of gravity** (StartGravity), **on the ground too**: `v.y -= g·dt/2`. The ground zeroes it
   later, as in Source.
6. **Jump**: `wantJump = jump && (autoBhop || !jumpHeldLastTick)`. If on the ground and wantJump:
   - The jump speed is **added**: `up = v.y + jumpSpeed`. It's set outright (`up = jumpSpeed`) only when ducked.
   - With stamina left: `up *= r`, where `r = (100 − stamina/1000·19)/100`. Then `stamina = 25·1000/19 = 1315.79`.
   - FinishGravity: `v.y = up − g·dt/2`. onGround becomes false.
   With the end-of-tick half, a standing jump leaves its tick at 301.99 − 18 = **283.99 u/s**, as measured in
   CS:S. The peak is 57 u less one tick of gravity's worth (`MovementTest.jumpReachesFiftySevenUnits`, ±1.5).
7. **Landing slowdown**, if on the ground with stamina left (CS:S WalkMove):
   `v.xz *= r^(dt·70)`, with r as above. The power is Goldsrc's 70 fps tuning, kept by CS:S.
8. **Friction**, only if still on the ground (so the tick you jump skips friction: this is what makes bhop
   keep speed). See section 4.
9. **Wish direction**: forward = (−sin yaw, 0, cos yaw), right = (−cos yaw, 0, −sin yaw);
   `wish = forward·fmove + right·smove`; `wishSpeed = |wish|`, capped at maxSpeed (× duckSpeed when ducked
   on the ground); `wishDir = wish / |wish|`. The pitch never enters it: the wished direction is flat.
10. On the ground: `v.y = 0`, **Accelerate**(accelerate), `v.y = 0`, **WalkMove** (section 6).
    In the air: **AirAccelerate** (section 5), then **SlideMove** (section 6).
11. **Categorize** (section 9): ground or air. It does **not** move the player onto the ground. Measured in
    CS:S: a landing tick ends up to 2 u above the floor, and a player standing still stays there. WalkMove's
    StayOnGround brings a moving player down.
12. **Second half of gravity** if in the air, else `v.y = 0`.
13. Clamp each velocity axis to ±maxVelocity.

After game code moves the player (a teleport, a reset, a script's start), `Movement.teleported` categorizes
once before the next move, as Source does when `m_bGameCodeMovedPlayer` is set. Measured: CS:S treats a player
put 1 u above a floor as on the ground on the very first tick.

## 4. Friction

```
speed = |v|; if speed < 0.1: return
control = max(speed, stopSpeed)
drop = control · friction · dt
v *= max(0, speed − drop) / speed
```

## 5. Acceleration: why strafing gains speed

Ground (`accelerate`):
```
add = wishSpeed − v·wishDir;   if add <= 0: return
gain = min(accel · dt · wishSpeed, add)
v += wishDir · gain
```
Air (`airAccelerate`), identical except that the target speed along wishDir is capped while the gain still
scales with the uncapped wishSpeed:
```
capped = min(wishSpeed, airSpeedCap)            // 30
add = capped − v·wishDir;  if add <= 0: return
gain = min(airAccel · wishSpeed · dt, add)      // 150·250·0.015 = 562 >> 30: the cap decides
v += wishDir · gain
```
Holding only W in the air gains nothing once v·wishDir ≥ 30 (`holdingForwardInTheAirGainsNothing`). Strafing
works because wishDir is kept almost perpendicular to v: v·wishDir stays near 0, so each tick adds up to 30
u/s sideways and |v| grows by about √(v² + 30²) − v. The best angle between velocity and wishDir is just
under 90°. The self-test's strafe bot uses 89.5°, and at bhop settings it climbs 250 → 340 u/s in about 2.5
s (offline) and to 351 u/s in game.

## 6. Moving: SlideMove (air) and WalkMove (ground)

**ClipVelocity**(v, n, overbounce):
```
back = (v·n) · overbounce
out = v − n·back
zero any component with |c| < STOP_EPSILON
adjust = out·n; if adjust < 0: out −= n·adjust     // never left moving into the plane
```
Overbounce is always 1.0 here. That is what makes surfing work: velocity into a ramp is removed, velocity
along it is kept.

**SlideMove** (Quake-style, up to 4 bumps, `timeLeft = dt`):
```
primal = v; original = v; planes = []
repeat MAX_BUMPS:
  if v == 0: break
  tr = trace(pos, pos + v·timeLeft)
  if tr.allSolid: v = 0; return
  if tr.fraction > 0: pos = tr.end; original = v; planes = []
  if tr.fraction == 1: break
  timeLeft −= timeLeft · tr.fraction
  if |planes| >= MAX_CLIP_PLANES: v = 0; break
  planes += tr.normal
  if |planes| == 1 and in the air:               // the surf case: one ramp
     v = clip(original, n, 1); original = v
  else:
     find i with v = clip(original, planes[i], 1) and v·planes[j] >= 0 for all j != i
     if none: if |planes| != 2: v = 0; break
              dir = normalize(planes[0] × planes[1]); v = dir · (dir·v)   // run along the crease
  if v·primal <= 0: v = 0; break                 // never turn back against the original motion
```
**WalkMove** (on the ground): try the straight move; if it's clear, take it and StayOnGround. Otherwise compare
(a) a plain SlideMove and (b) a step: trace up stepSize, SlideMove, trace down stepSize. Take (b) only if it
landed on standable ground and went further horizontally; then keep (a)'s vertical velocity. StayOnGround
afterwards: trace up 2 u, then down to pos − stepSize, and snap if it hits standable ground with
0 < fraction < 1 and didn't start solid. The test is `stairsAreSteppedUp` (a 16 u step).

## 7. Ducking

Instant. **Known difference:** CS:S takes 0.4 s to duck on the ground (the hull changes at the end of it) and
0.2 s to stand up. In the air it is instant there too, and that's the case that matters for surf.
- Pressing duck: ducked = true. **In the air the origin moves up by 8.5 u**, half of 62 − 45: the hull's
  centre stays put.
- Releasing: un-duck only if the standing hull fits. On the ground the origin stays; in the air it moves down
  8.5 u.
- Both shifts and their instant timing were **measured in CS:S** (`airduck` script, section 19). The old
  "18 u, head stays put" was HL2's model.
- CS **bots** crouch on every jump by themselves (a jump-crouch in CCSBot): the reference runs use a plain fake
  client, never a bot (section 19).

## 8. Unstick

If a zero-length trace at pos starts solid (for example a brush built around the player), try pos + d·step
for d in (up, ±x, ±z, down) and step in (1, 2, 4, 8, 16, 24, 36) u, taking the first free spot. If none is
free, the tick runs anyway: the trace's allSolid stops movement, and the next tick tries again.

## 9. Categorize (ground or air)

```
if v.y > nonJumpVelocity (140): air; return
tr = trace(pos, pos − (0, 2, 0))
if tr hit and tr.normal.y >= 0.7 and !allSolid: ground   (no snap: pos stays where it is)
else: air (remember tr.normal as lastPlane: the HUD's "surfing" flag)
```
A ramp steeper than 45.57° is never ground, so on it the player is in the air, AirAccelerate applies, and
SlideMove clips against the ramp every tick. That is all surfing is.

## 10. The swept-box trace (Tracer)

The world is convex brushes (planes n·p ≤ d inside, n unit length) plus Minecraft block boxes. A box sweep
against a convex brush becomes a point sweep against the brush with every plane pushed out by the box's
support:
```
corner = (n.x >= 0 ? mins.x : maxs.x, n.y >= 0 ? mins.y : maxs.y, n.z >= 0 ? mins.z : maxs.z)
dist = d − n·corner
d1 = n·start − dist;  d2 = n·end − dist
```
Per brush (slab clipping, the standard Quake brush-clip idea):
```
enter = −1, leave = 1, startOut = endOut = false
for each plane:
  if d2 > 0: endOut = true;  if d1 > 0: startOut = true
  if d1 > 0 and (d2 >= ε or d2 >= d1 − PARALLEL_EPS): no hit from this brush
  if d1 <= 0 and d2 <= 0: continue
  if d1 > d2: f = max(0, (d1 − ε)/(d1 − d2)); if f > enter: enter = f, hitPlane = this
  else:       f = min(1, (d1 + ε)/(d1 − d2)); leave = min(leave, f)
if !startOut: startSolid (and allSolid if !endOut); return
if enter < leave and enter > −1 and enter < best: best = max(0, enter), normal = hitPlane.n
```
ε = DIST_EPSILON (0.03125 u, converted to blocks by s). The end position is start + best·(end − start).

**PARALLEL_EPS (1e-9 blocks): a real bug fixed here.** After ClipVelocity the velocity is parallel to the ramp
only up to rounding: d2 can come out 1e-16 below d1. The textbook test `d2 >= d1` then fails, the brush counts
as entered at fraction (d1 − ε)/(d1 − d2), a huge negative number clamped to 0, and the player sticks to the
ramp every bump. That reproduced as "stuck after 3 ticks" in `surfingKeepsSpeedAlongTheRamp`. Comparing with
a tolerance fixed it. A port must keep the tolerance, or use exact parallel detection.

**Which plane is the hit: the one really crossed last (a second real bug, CS:S's own).** The textbook loop above
takes the hit plane as the last one entered *after* every plane is pushed out by ε. A hull riding a ramp sits
within ε of it (every trace stops ε short). At a seam, a lip or a bend, the next piece's slope is then already
"entered" at fraction 0, and the next piece's front edge (an end face, or a bevel along that edge) is entered later
and becomes the hit: the clip against it kills speed or turns the surfer. That is the classic Source rampbug
(section 15). The fix: choose the hit plane by its real crossing, `d1 / (d1 − d2)` with no ε, and still stop ε short
of it, `enter = max(0, (d1 − ε)/(d1 − d2))` for that plane:
```
  if d1 > d2:
     f = max(0, (d1 − ε)/(d1 − d2)); real = d1/(d1 − d2)
     if real > realEnter: realEnter = real; enter = f; hitPlane = this      // ours (default)
     (CS:S: if f > enter: enter = f; hitPlane = this)                        // MoveConfig.cssRampbugs
```
`Tracer.cssEntry(true)` (set from `MoveConfig.cssRampbugs` by every step) gives CS:S's choice back. Every CS:S test
vector still matches with the fix on (the ramps there behave). `Tracer.Result` also names the brush hit and whether
the plane was one of its bevels (section 11): the rampbug finder and detector use it.

Block boxes are fed through the same routine as six axial planes, so blocks and ramps interleave seamlessly.
The game adapter (`ClientPhysics.blocks`) collects `getCollisionShape(...).toAabbs()` for every loaded block
in the swept region (unloaded chunks count as air). It skips regions over 32768 blocks.

## 11. Brushes, bevels, faces

- `Brush.fromPlanes` computes vertices (every triple of planes, kept if inside all the others within
  5e-4·max(1, |d|·1e-3)). It keeps as **sides** only planes with at least 3 vertices on them (so the BSP's
  bevel planes and redundant planes drop out of what's saved and drawn), and rejects shapes with fewer than 4
  vertices or sides.
- **Collision planes = sides + bevels.** A box swept against a convex brush hits exactly the Minkowski sum
  brush ⊕ box. Its face normals are (1) the brush's sides, (2) the three axes (the box's faces), and (3) each
  brush edge direction crossed with each axis. With the sides alone, the pushed-out planes reach past slanted
  edges: an invisible wall or lip, one cause of "rampbugs" on curved or diagonal ramps. `Brush` adds (2) as the
  AABB planes and (3) for every edge (two sides sharing two or more vertices), both signs, with
  d = max over vertices of n·v. Any support plane is safe to add (it can never cut into brush ⊕ box), so a
  port can be generous. `TracerTest.solidTestMatchesTheExactBrushPlusBoxShape` checks the trace's solid test against
  the exact hull of (brush vertices − box corners) on a diagonal tetrahedron. It fails if the edge bevels are
  removed. Source's own BSP bevel planes are dropped on import because they carry fewer than 3 vertices; ours
  replace them.
- `Brush.hull(points)`: a convex hull by brute force over point triples (fine for ≤ 12 points: spline pieces
  and wedges are 6).
- Faces for drawing: vertices on each side, sorted by angle in the plane's (u, w) basis with u = up × n
  (or x × n for horizontal planes) and w = n × u, which gives counter-clockwise order seen from outside
  (`facesWindCounterClockwiseFromOutside`).
- `BrushSet` indexes brush AABBs in a 16-block grid. A brush spanning more than 64 cells per axis goes on a
  "big" list that every query checks.

## 12. The fixed-rate loop inside Minecraft (ClientPhysics)

Minecraft ticks at 20 Hz. The surf physics runs at 66.67 (or 100 or 128) Hz, **every rendered frame**,
decoupled from the tick:
```
each frame (RenderFrameEvent.Pre):
  if no mode / paused / spectator / riding / dead: leave the mode's state, keeping momentum (v·s/20 into MC)
  if the player entity is > 1 block from where we last put it: a teleport → restart from there, v = 0
  acc += min(frameGap, 0.25 s)
  while acc >= dt and steps < 20: prev = state; step(state, input()); acc −= dt
  (after 20 steps acc = 0: slow down rather than spiral)
  pos = lerp(prev.pos, state.pos, acc/dt) · s      // render interpolation between physics states
  entity.setPos(pos); xo = xOld = pos (no vanilla interpolation on top); deltaMovement = v·s/20;
  onGround; fallDistance = 0; flying = false
```
- Input is read **every step**: keys from `Options.keyUp/keyDown/keyLeft/keyRight/keyJump/keyShift`
  (`isDown`), yaw and pitch from the entity, which the mouse turns every frame.
- `PlayerTravelMixin` cancels `Player.travel` for the local player while a mode is on, so vanilla movement
  never runs on top. The vanilla tick still runs `sendPosition()`, which sends the position the frame loop
  wrote, at 20 Hz.
- At very low frame rates (under 4 fps) simulated time runs slower than real time (the 0.25 s gap cap).
  The self-test window, unfocused on another workspace, ran at 1 fps, so the self-test measures in
  simulated time (`ClientPhysics.totalSteps`).

## 13. Source map import (bsp/)

- VBSP v19 to 21 (CS:S era) and v25 (Momentum Mod, Strata Source). Header: "VBSP", version, 64 lump entries
  {offset, length, lump version, uncompressed size}. Any lump may be a Source LZMA block ("LZMA", actual size,
  compressed size, 5 property bytes, raw stream), decoded by `bsp/Lzma.java`.
- Lumps used: 0 entities (text), 1 planes (normal f32×3, dist f32, type i32: 20 B), 2 texdata (32 B; name id
  at +12), 6 texinfo (72 B; flags at +64, texdata at +68), 18 brushes (first side, count, contents: 12 B),
  19 brushsides (plane u16, texinfo i16, dispinfo i16, bevel i16: 8 B; v25 lump version 1: plane u32, texinfo
  i32, dispinfo i32, bevel u8, thin u8, pad: 16 B), 43/44 texture name strings, and for brush ownership 5 nodes
  (32 B, children i32 at +4/+8; v25: 48 B), 10 leaves (32 B, first leaf brush u16 at +24, count u16; lump
  version 0: 56 B; v25 lump version 2: 56 B, u32 first/count at +44), 17 leaf brushes (u16; v25: u32), and the
  models' head node (+36).
- **The map's look.** `/surf load` imports the whole map (filter ALL): every brush a player collides with
  (solid, window, grate or player clip, not ladder), visible or not. Each side carries a colour (brush format 2:
  a flag byte, then 0xAARRGGBB per side). Visible faces get their texture's average colour, from the texdata
  reflectivity (three linear floats at +0, shown through gamma 2.2: utopia's concrete b8aea3, its computer wall
  b04018). Nodraw, sky, trigger and other tool faces get alpha 0: solid, not drawn. A brush with no visible face
  is an invisible wall, as in the game (surf_utopia has 235; before importer version 5 they were left out and
  could be walked through), unless it's a ramp: then it's drawn whole in a palette colour, so you see what you
  surf, except where a func_illusionary face lies on its slope (within 2 u, either facing): then the illusion
  shows it and the clip brush is hidden (both drawn would flicker). "ramps" (the old default) keeps only the
  slopes and the start area. surf_beginner: 648 brushes instead of 107, still 60 fps in the self-test.
- **func_illusionary** (unrotated) is imported drawn but **not solid** (brush format 4: a solid flag per brush;
  traces skip non-solid brushes). Surf maps show walls, windows and ramp faces with it over clip collision:
  Momentum's surf_utopia has 106 such brushes, surf_utopia_v3 469; before importer version 5 they were missing,
  which left holes in utopia's walls.
- **Drawing overlaps once** (`core/FaceCull`, client mesh only; collision is untouched). Surf maps overlap
  brushes, so drawn faces of different brushes often lie in one plane, facing the same way (surf_utopia_v3:
  ~2050 overlapping pairs, kitsune ~470, Momentum's utopia ~220). Both drawn at the same depth flicker
  (z-fighting). Like vbsp, each overlap is drawn once: a later face is cut by an earlier one's edges (convex
  polygon subtraction in the plane; planes within 0.01 block and normals within 1e-3 count as one), so it keeps
  only its uncovered part, with no holes. Non-solid brushes (func_illusionary skins) win, then brush order.
  Outlines are first made convex and clean (hull in the plane, corners within 0.001 block welded, collinear
  corners dropped): a face lists every three-plane corner, some a thousandth apart, and edges that short point
  any way. Cutting edges under 0.01 block are skipped, slivers under 1e-4 square blocks dropped.
  `FaceCullTest` checks no overlap is left on the three maps.
- **Importer version** (`BspImport.VERSION`, now 5). A world keeps its loaded map as imported (brushes, zones,
  spawn) in `<world>/mcsurf/<dim>.loaded` with the version and the .bsp's SHA-1. At server start a map imported
  by an older version, or from a changed file, is imported again at the same place. Raise the version whenever
  the import's output changes for the same map.
- **Brush ownership.** The brush lump holds the world's brushes and every brush entity's, the latter **relative to
  the entity's origin**. Walking each model's tree (head node → nodes → leaves → leaf brushes) says which model a
  brush is in. World brushes are imported as they are; static brush entities (func_brush, func_wall,
  func_wall_toggle; enabled, solid, unrotated) are shifted to their `origin`; func_illusionary too, as non-solid
  (its brushes keep their original contents in the lump, so contents can't tell); everything else is left out:
  movers (func_rotating, doors, func_physbox, buttons, trains) and triggers. Before this, utopia's fans and crates stood as
  invisible walls round the map's origin, and fail-teleport volumes under ramps were solid floors.
- **Axes**: Source (x, y, z) → Minecraft (x, z, −y), a rotation that keeps handedness and slopes. A plane
  (n, d) becomes n' = (n.x, n.z, −n.y), d' = d·s + n'·o, where o places the map so its spawn lands on the
  anchor (the importing player's feet). Yaw: mcYaw = −90 − sourceYaw.
- **Ramps only** (the default filter): contents has SOLID, WINDOW, GRATE or PLAYERCLIP and not LADDER, and the
  brush has a side (not a bevel) whose Source normal z lies in (0.05, 0.7): a surfable slope, **whatever its
  texture**. Surf maps often collide on invisible player-clip or nodraw brushes under a non-solid
  func_illusionary (surf_utopia_v3 lost 223 ramps to an older "visible steep face" rule). It also keeps every
  solid visible brush within 768 u of the spawn (`START_AREA_RADIUS`), the start platform, so a reset lands on
  something. `all` keeps every player-solid brush with a visible side, plus clip and ramps.
- Spawn: the map's `start` info_teleport_destination if it has one (where its own triggers send players to
  start), else the first info_player_counterterrorist, then terrorist, then start or deathmatch; origin and
  angles[1]. With Momentum zones (section 17), the start zone's destination.
- Measured on real maps (`./gradlew :core:run --args="bsp <file.bsp>"`), ramps after the ownership fix:
  surf_beginner 107, surf_kitsune 860, surf_utopia_v3 1304, Momentum's surf_utopia 1037 and surf_kitsune 838
  (0 unusable). At 40 u/block utopia_v3 spans 758 × 641 × 787 blocks.
- **Map versions differ.** Momentum's surf_utopia isn't surf_utopia_v3: a tilted peak ramp at Source
  (8108, −300, 8389) exists only in Momentum's (brush 2966).
- **trigger_teleport → Zone.** The volume is the brush entity's model bounds (lump 14 models, 48 B: mins,
  maxs, origin f32×3 each, then headnode, firstface, numfaces), **relative to the entity's `origin` key**. Its
  `target` names an entity (usually info_teleport_destination) by `targetname`, **case-insensitively**. The
  zone stores the AABB and the destination in blocks plus the yaw (−90 − source yaw). `StartDisabled 1` ones are
  skipped. The client checks the hull's AABB against every zone after each physics step. On touch: position
  = destination, velocity = 0 (unverified against Source, which may keep velocity for some flags; surf maps
  rely on stopping), yaw turned. Counts: surf_beginner 40, kitsune 20, utopia_v3 54 (75 of utopia's targets
  name nothing in the map itself).
- Not imported yet: moving brush entities (left out, see ownership), filters and disabled triggers turned on by
  map logic, static-prop collision, one-shot and filtered trigger_pushes, displacements in Momentum's version 25
  maps (their face and dispinfo records differ; Momentum's surf_utopia and surf_kitsune have an empty dispinfo
  lump, so nothing is lost on them).
- Displacements (sculpted terrain, versions 19-21; core/bsp/Displacements): dispinfo (176 bytes) gives start,
  power, the first CDispVert (20 bytes: offset vector, distance, alpha), contents and the base face. The face's
  4 corners come through surfedges, edges and vertexes. The grid is CCoreDispInfo's: corners from the one nearest
  the start, row v from c0 + v(c1 - c0) to c3 + v(c2 - c3), diagonals alternating by cell index parity. Source
  traces hulls against its triangles. Here each triangle is a convex prism 4 units deep (its top textured, its
  other sides nodraw), with coplanar cells merged and a flat displacement as one prism, and Brush.fromPlanes adds
  the bevels. A difference: a prism also stops a hull coming from below, where Source's triangles may not (not
  measured). The base brush isn't in a compiled map's brush lump (checked on surf_beginner: no brush spans its
  displacement box), so only the surface collides, as in CS:S. minTess with its top bit set carries the flags,
  and 0x4 (no hull collision, from memory, unverified) skips one. surf_beginner has 6 (one sculpted box, 178
  prisms, the same from Momentum's LZMA-compressed version 20 build); kitsune and utopia_v3 have none; CS:S's own maps have tens to hundreds (cs_militia 707).
- trigger_push (boosters): a player push (spawnflags 1, not 128 once, no filter, not disabled) becomes a push zone
  with velocity speed × pushdir turned by the entity's angles (VectorRotate), see section 15's base velocity.
  utopia_v3 has 3, all in the jail; kitsune has 2 sideways boosters (1750 and 2000 u/s).

## 14. What was measured, and how

| Check | How | Result |
|---|---|---|
| Walk speed | `MovementTest.walkingReachesMaxSpeed`, 3 s of W on a floor brush | 250 ± 1 u/s |
| Jump height | `jumpReachesFiftySevenUnits` | 57 ± 1.5 u |
| Air strafe gains | `airStrafingGainsSpeed` (1.5°/tick turn, D held, no gravity) | 300 → > 330 u/s in 1 s |
| W in the air | `holdingForwardInTheAirGainsNothing` | exactly 300 |
| Surf keeps speed | `surfingKeepsSpeedAlongTheRamp`: 53° prism, 800 u/s along it, A held | > 750 u/s after 1 s, never ground, ≥ 50/67 ticks on the ramp |
| Walls, stairs, blocks | `wallsStopThePlayer`, `stairsAreSteppedUp`, `blockBoxesCollideToo` | pass |
| In game, dedicated server | `scripts/play.sh selftest` (SelfTest.java): an 800 u/s push along a 51° ramp 30 blocks up, hold A only while sliding down | 80/80 ticks on the ramp, 793 to 795 u/s along it; server position = client position; no move warnings |
| Bhop in game | strafe bot at 89.5° after walking to 250 | 351 to 490 u/s in 3 s |

**Not yet measured against Source itself.** The plan is to run recorded inputs
through both and compare traces:
1. A shavit-bhoptimer replay (CS:S; format v6+ holds per-tick origin, angles, buttons, and packed
   forwardmove/sidemove, plus the tickrate in the header). Feed the inputs into `Movement.step` on the imported
   map and compare origins tick by tick.
2. Better: a Source "oracle". Run srcds (CS:S dedicated server, anonymous steamcmd app 232330) with a small
   SourceMod plugin that drives a bot with the same inputs through `OnPlayerRunCmd` and logs origin and velocity
   every tick. That gives a three-way comparison (recording, real Source, ours) with no unknown server plugins.
Expect divergence over time (floats, and Source does movement in float32 while we use doubles). Measure ticks
until 1 u of error, and K-tick re-seeded prediction error.

## 15. Known gaps, ramp bugs, edge cases

- **Rampbugs: found by a fuzzer, fixed in core, CS:S's kept behind a setting.** See "Rampbugs" below.
- **Stops at the bottom of a ramp (playtest).** Searched three ways:
  - Synthetic: `RampBottomTest` slides off a 51° ramp onto a brush floor, a Minecraft block floor, a ramp sunk
    into the floor, and ramps cut into 1-block pieces on either floor, at 300 to 3000 u/s, holding into the ramp
    or not. No run loses speed: the ramp-to-floor crease is a normal two-plane clip (velocity follows the crease
    or lands), in CS:S too.
  - Real maps: every large surf face of beginner, kitsune and both utopias, surfed both ways at 1200 u/s while
    holding into it (a scratch sweep). The stops it found near ramp bottoms were **phantom geometry from the
    importer**: brush-entity brushes placed at the map origin (utopia's func_rotating fans and doors), and
    func_illusionary and trigger brushes imported as solid (fail-teleport volumes sit under ramp bottoms). Fixed
    by brush ownership (section 13). What's left is real: a solid trim wall on one utopia_v3 ramp's bottom edge,
    which stops you in CS:S as well.
  - CS:S itself: the bottom-of-ramp stop players know in CS:S is the same seam/end-face mechanism as above,
    plus maps with a floor brush whose top pokes above the ramp plane near its base. Source has no fix for
    either; we fix the seam case (`unbug`) and import what the map really has.
- **Landing on a ramp at speed** goes through the normal clip: velocity into the plane is lost and the rest is
  kept. Landing on a flat floor kills the vertical part. There is no fall damage in a mode (the server cancels
  LivingFallEvent).
- **Ducking in the air** lifts the legs 18 u, which can let the hull clear a ramp lip.
- **Velocity cap**: ±3500 u/s per axis. At s = 1/40 that is 4.4 blocks per tick, under vanilla's 10-block
  "moved too quickly" threshold anyway, but the server check is off for surfers regardless.
- **Water, ladders, slime, soul sand, ice, cobwebs** are ignored in a mode: every block is a box.
- **Other entities** don't collide with the surfer's physics (boats, other players).
- **Base velocity** comes from trigger_push only (core/Pushes; no conveyors). As in CS:S: after each move the
  pushes the hull touches set the base velocity (summed; an upward one on the ground lifts the player 1 unit
  and ungrounds them). The next move adds its vertical part to velocity times the frametime in StartGravity,
  and carries the horizontal part through the walk or air move, taking it off after. The first tick
  touching none turns it into velocity × (1 + frametime / 2). A trigger_teleport clears it (our choice).
  Measured in game: a 600 u/s push leaves a hopping player at 605 u/s (600 × 1.0075 = 604.5).

### Rampbugs

A rampbug: while surfing, at a ramp's edge, at a seam between brushes (or builder pieces) or somewhere along a curve,
the surfer's speed dies or they're thrown another way, although a frictionless ramp can't do that. Hard to
reproduce by hand, so it's hunted by a fuzzer (below).

#### What the community did (research, 2026-12-14)

Public sources only: READMEs, write-ups, changelogs, issue and PR titles. No code was copied: rngfix and MomSurfFix
are GPL-3.0, and Momentum Mod's game code is under a custom Source SDK-based licence. Everything below is described
in our own words and was re-derived.

| Fix | Where | What it changes | Why |
|---|---|---|---|
| **rngfix** (jason-e; GPL-3.0; CS:S and CS:GO, needs DHooks) | [repo](https://github.com/jason-e/rngfix), [tech.md](https://github.com/jason-e/rngfix/blob/master/tech.md) | Six cvars, all on by default. *downhill*: a landing within the 2 u ground check that never touched the slope gets the velocity a clip on it would give, if that's faster. *uphill*: predicts a collision with a landable incline this tick and stops the move just short of it, so the landing keeps its speed. *edge*: the same "just don't collide" shift when the tick would hit ground and then end with nothing under it (you can jump off the edge). *triggerjump*: fires triggers in the ≤ 2 u gap under a landing. *telehop*: a teleport that fires in the same tick as a collision gets the uncollided velocity back. *stairs* (surf_ maps only): a hit on a vertical face with a step within 18 u is stepped up, velocity kept. | Movement "RNG": the 2 u ground snap and tick timing make landings, edges and teleports come out differently each time. It **makes no rampbug claim**: [issue #3](https://github.com/jason-e/rngfix/issues/3) ("stuck on surf ramp") is open. It replaces the older *slopefix* (downhill landing speed). |
| **MomSurfFix / momsurffix2** (GAMMACASE; GPL-3.0; CS:GO and CS:S) | [repo](https://github.com/GAMMACASE/MomSurfFix) | Replaces `CGameMovement::TryPlayerMove` with a port of Momentum's. Bump loop of 8 instead of 4 (`momsurffix_ramp_bumpcount`). A bump counts as **stuck** when its end point would be inside something (a zero-length hull trace there starts solid), or in the air when the trace is start-solid, has fraction ≈ 0 or a garbage normal. Stuck: reuse the last good plane, else the newest stored clip plane; failing that, a "rescue" of 12 hull traces from origins offset by ±k on the axes (k = 2 × bump × `ramp_initial_retrace_length`, 0.2), whose valid hit normals are averaged into one plane. Clip against it, push the origin out along it by the retrace length, trace again. Velocity is clipped, not restored; Valve's zeroing paths stay. Added 2026-10: *bevel_fix* (an exactly axis-aligned normal in the air is retraced with a hull 0.1 smaller to find the real face) and *disp_fix* (the same for displacement triangle edges). *noclip workaround*: skip the rescue when falling slower than 6.25 u/s ([issue #1](https://github.com/GAMMACASE/MomSurfFix/issues/1)). | Rampbugs proper: float error leaves the hull inside or touching the ramp, the next trace starts solid or returns fraction 0, and TryPlayerMove zeroes the velocity; and at grazing angles a bevel through the same edge wins the "last plane entered" tie and is reported instead of the face. |
| **Momentum Mod** (its own engine) | [0.7.2 changelog](https://blog.momentum-mod.org/post/171766429274/072-changelog), [docs: mom_mv_fix_ramp_bugs](https://docs.momentum-mod.org/var/mom_mv_fix_ramp_bugs/) | 0.7.2 "potentially fixed all rampbugs" by reworking the tracing in gamemovement (checked at 1000 tick). Cvars now: `mom_mv_fix_ramp_bugs` 1 ("fixes some movement trace errors that incorrectly stop the player"), `mom_mv_ramp_bumpcount` 8, `mom_mv_ramp_initial_retrace_length` 0.2; once named `sv_ramp_fix` ([#1581](https://github.com/momentum-mod/game/issues/1581)). Also its rngfix-like `mom_mv_fix_uphill_slopes`, `_downhill_slopes`, `_edges`, `_trigger_jumping`. No prose write-up of the algorithm exists publicly; MomSurfFix's README says it ports it, so the row above is the best public stand-in. | The 2015 diagnosis ([#16](https://github.com/momentum-mod/game/issues/16)): removing some of TryPlayerMove's velocity-zeroing branches fixed "random" ramp glitches; suspected trace precision; worse at higher tick. Brush seams are **still open** there ([#2247](https://github.com/momentum-mod/game/issues/2247)). |
| **What CS:GO surf servers ran** | [SurfTimer README](https://github.com/surftimer/SurfTimer) | SurfTimer (the reference timer, GPL-3.0) leaves movement to plugins and recommends MomSurfFix ("ramp glitches"), RNGFix, HeadBugFix, PushFixDE (trigger_push prediction), crouchboostfix, Movement Unlocker. ckSurf lists none. KSF, SurfHeaven, Velocity, Surfline: **unverified**, no public plugin list found; likely the SurfTimer set. | |
| **groundfix** (nullprop; Unlicense; deprecated) | [repo](https://github.com/nullprop/groundfix) | First landing on a slope (stop dead in TF2, a boost in CS:S); consistent edgebug heights. Says it does *not* fix random bugs while already sliding on a ramp. | |
| **CS2** | [zer0k-z: cs2-movement-issues](https://github.com/zer0k-z/cs2-movement-issues), [rampbug gist](https://gist.github.com/zer0k-z/2eb0c230c8f2c62b5c46d36353cf8d8d), [CS2KZ](https://github.com/KZGlobalTeam/cs2kz-metamod), [CS2Fixes-RampbugFix](https://github.com/rcnoob/CS2Fixes-RampbugFix), [STFixes](https://github.com/SharpTimer/STFixes-metamod) | CS2KZ's fix (ported to surf by CS2Fixes-RampbugFix, inherited by STFixes, unverified): nudge the player along the previous valid plane's normal in TryPlayerMove and CategorizePosition. Valve: "fixed several cases where a player would get stuck on map geometry while surfing" (2025-07-28) and an air-acceleration clamp while surfing (2025-11-05). | Different cause: hulls compiled with hull physics can be invalid or a unit thick, and since 2023-06 traces hit mesh vertices, leaving tiny (≤ 0.06 u) invisible slopes at triangle edges; the player isn't stuck inside anything. |

Garry's Mod has a copy of Momentum's fix too ([gmsv_surffix](https://github.com/wrldspawn/gmsv_surffix)). In CS:GO
`sv_standable_normal` / `sv_walkable_normal` set the standable slope ([wiki](https://developer.valvesoftware.com/wiki/Sv_walkable_normal));
no CS:GO engine patch for rampbugs was found.

#### What causes them here, and what we picked

The fuzzer (below) found four causes in our engine. Each fix is ours, re-derived from the mechanism; the "like"
column says which community fix does something comparable.

| Cause | Fix in core | Like |
|---|---|---|
| **Epsilon hit-plane order.** Riding within DIST_EPSILON of a ramp, the hull is already inside the next piece's ε shell at a seam, lip or bend, so the next piece's front edge (end face or bevel) is the last plane "entered" (section 10). Most bugs on builder curves and diagonal seams. | `Tracer`: hit plane = the plane really crossed last; still stop ε short. Ties (within 1e-9 of the move) go to the plane listed first, a real side before a bevel; and two brushes stopping the hull at the same fraction (two pieces under it at once, both at 0) are told apart by which is really met first, where the first listed used to win. Found by `SplitRampTest`: standing on a cut ramp's ridge across a seam, a piece's edge bevel stood in for the top and ungrounded the player. | MomSurfFix's bevel_fix (it can't tell a bevel, so it retraces smaller); ours knows exactly. |
| **End faces, sliver sides and lips.** The next piece really sticks out a little: a misaligned brush (a 0.8 u lip), a sliver side a few thousandths wide (Momentum's surf_utopia has some), the inside of a bend. | `Movement.unbug`, widened: while riding a surf plane (moving along it, −v̂·n < 0.3, not landing), a hit on a bevel or a costly hit (−v̂·n > 0.3, about 5% of the speed) on a face that isn't a ramp surface is retried from the start nudged 0.25, 0.5, 1, then 2 u along the surf plane's normal; the first retry that isn't start-solid, goes further and isn't such a hit wins. A real wall or a lip over 2 u doesn't clear. (Until 2026-12-14 only head-on hits, −v̂·n > 0.7, were tried.) Two guards (review, 2026-12-14): the brush hit must be a **seam piece**, one with a surf-steep side within 15° of the ridden plane that the hull's deepest corner is within 2.5 u of (anything else is a real obstacle and is never slipped past); and the nudge itself is **swept**, a hull trace from where the player is to the nudged start, so it can't jump through a brush beside the ramp (`RampSeamTest.theSeamNudgeIsSweptAndStopsAtABrushInTheWay`, `theSeamFixNeverSlipsPastARealObstacleOrThroughAnotherBrush`). | MomSurfFix's offset retraces; CS2KZ's nudge along the last valid plane. |
| **A seam piece counted as a new plane.** Sliding up a valley between two ramps, the next piece of one of them (a degree off) became a third plane, and three planes zero the velocity (CORNER). | `Movement.slideMove`: a plane within ~5.7° (cos 0.995) of one already clipped replaces it instead of adding one. | Quake 3's slide move does the same with a plane it already hit. |
| **The leave epsilon lets the hull sink into a wall.** A leave is counted ε early (section 10: `(d1 + ε)/(d1 − d2)`), so a hull starting a hair inside one plane of a brush (a bevel about a degree off the side it rests on) and creeping out of it while moving into that side is called clear of the brush. It sinks under the surface, and the next trace starts inside (ALL_SOLID, velocity zeroed) or meets the next piece's end from below the surface (END_FACE). Wedged between two walls (drawn sections' V and star creases) the slide does that whenever it clips against the other wall. | `Tracer`: a brush the hull really overlaps during the sweep (no ε: really in past every entered plane before really out of any left one) is a hit whatever the ε says, stopping ε short as any hit. Only traces that used to let the hull into solid change. `TracerTest.aSweepIntoTheSideItRestsOnIsAHitThoughItLeavesABevel`. | MomSurfFix's stuck check (a zero-length trace at the end point starting solid); ours never lets the hull in. |
| **Builder bends folding over.** On the inside of a bend tighter than the ramp is wide, a section's base corner landed behind the last one's; the pieces crossed and their slanted ends stuck out of the slope. | `Generator.pinch` (at the source): such a corner stays where the last section had it, so the inside of a tight bend is a fan. Joint sections never move, so neighbouring links still meet flush. | none: map geometry in Source comes from a mapper. |

Not taken: velocity restoring (rngfix's telehop/downhill are landing and teleport RNG, not rampbugs; our landings
and teleports are deterministic per tick already); MomSurfFix's 12-trace averaged rescue (our planes are exact, and
averaging normals makes up a surface that isn't there); a bigger bump count (no run in the fuzzer ran out of bumps:
TOO_MANY_PLANES never fired).

**"CS:S rampbugs"** (`MoveConfig.cssRampbugs`, off by default) turns all three engine fixes off: CS:S's ε hit-plane
choice, no seam nudge, no plane merging. The generator's pinch stays (it's geometry, not physics). The parity
vectors match either way; `RampbugFuzzTest.cssRampbugsStillCatchOnPerfectlyAlignedSeams` checks the setting still
reproduces CS:S's catch on perfectly aligned seams.

**Movement version and boards.** These fixes change times, so they're a movement version: 2 for the rampbug fixes,
3 for the tracer's leave fix (about 5% of fuzzed builder runs take a slightly different path). Physics tags end in
`-m3` (`Physics.MOVEMENT`, `Physics.movement(tag)`; a tag without `-m` is version 1). On every start, before any
board is read, the server runs `BoardArchive.archiveOldMovement` (logged):
- the times folder is made if missing and marked with the movement (file `movement`), so a new server's first
  boards are known to be the current movement's and are never taken for old ones;
- on a folder marked older (or not at all: 1), each main and bonus board (`<course>.times`) moves to
  `<course>@m<old>.times` (`@m2` for a movement-2 server, `@m1` for an unmarked one), and the saved personal best
  runs the ghosts race (`replays/runs`) to `runs@m<old>`. A name already taken gets a number
  (`<course>@m2.2.times`): nothing is overwritten and nothing old stays behind;
- the marker is written last. If anything can't be moved, the main boards stay closed for the session (read as
  empty, never saved, no runs kept) rather than mix old and new times. A finish on a closed board is refused, not
  ranked: the player is told it can't be saved, and why (`core/BoardStore`; a board whose file couldn't be read is
  refused the same way), so no time is announced that a restart would lose.

Since `@` ends a course's name in its board files, map files with `@` in their name aren't loaded (`MapFolder.list`
leaves them out; the server warns at start, naming them): `surf_x@m1.bsp`'s board would be `surf_x`'s archive.
Renamed, they load. Times from before per-map boards (per dimension, `<dim>.times`) are imported onto `<course>@m1`, and the old file
renamed only once that board is saved. The mod protocol went to 19 for movement 2 and 22 for movement 3, so old
NeoForge clients are turned away. Fabric
doesn't check the protocol on joining, so the server refuses a finish whose tag names another movement version
(checked runs or not), with a message to update.

**Server re-sim.** `RunVerify` rebuilds the state from a frame (at the start and after a miss), and frames carry
positions, not the plane touched last. So the seam fix takes the plane it rides from where the step starts: the
surface a 2 u hull probe down meets, if it isn't standable (`Movement.restingPlane`; a bevel met there, the edge of
a next piece standing a little proud, counts as that piece's nearest real side), never a plane remembered from the
step before. When that probe meets nothing, a longer one (50 u down) takes a surf wall the hull is at most 2.5 u from
across its plane, the most a nudge leaves: going down nears a near-vertical wall only n.y units per unit, so a
surfer nudged a unit off one (n.y 0.138, drawn sections) was out of the short probe's reach and lost the seam fix
on the next step (movement 3; `SteepWallSeamTest`). Further off, a floor or what lies below a gap is still nothing. Until the recheck of 2026-12-14 it remembered, and a run leaving a ramp over a gap wider than the hull
slipped the next piece's lip on the client while the server, rebuilding from the frame over the gap, hit it (21 u
apart). The price: such a lip after a real gap now catches, as in CS:S. Tests: `SplitRampTest.stepsDependOnlyOnWhatARecordingCarries`
(every step of 300 seeded runs over gapped, lipped ramps, taken again with the remembered plane wiped, is the same to
the bit), `RampSeamTest.aRunLeavingARampOverAGapReproducesOnTheServerFromAnyFrame` (the reviewer's fixture), and the
self-test's gap ramp: the real client's recording re-simulated from every frame.

Two traps from the first seam fix are still worth knowing: `lastPlane` is cleared at the start of each step (capture
the previous tick's plane first), and a test of the **outside** of a bend is no test (the ramp curves away there,
in CS:S too; curved ramps are ridden on the side facing the bend's centre).

#### The rampbug finder

`core/RampbugDetector` decides, per step, whether a frictionless ramp could have done it:
- **Armed** when the step starts in the air on a surf-steep plane (0.05 < n.y < 0.7), riding it (−v̂·n < 0.3), at
  ≥ 200 u/s, with no push.
- **Flagged** when the step ends more than max(50 u/s, 5%) below `√(v0² − 2·g·Δy)` (what gravity alone leaves), or
  more than 40 u/s above it, without a teleport.
- **Cause**, from the step's contacts (a `Movement.Probe`): ALL_SOLID, STUCK, CORNER, TOO_MANY_PLANES, TURNED_BACK,
  BEVEL (on a piece of the ridden ramp), END_FACE (a steep side of a piece of the ridden ramp standing ≤ 2.5 u out
  of the slope), UNEXPLAINED are **bugs**; KINK (a ramp face at an angle: a corner joint), WALL, CEILING, FLOOR
  (landing), BLOCK are real geometry. Our bevels are exact faces of brush ⊕ box (section 11), so a bevel elsewhere
  is a real edge, judged by its nearest real side. A surf-steep face within ~5.7° (cos 0.995) of the ridden plane
  is the ramp itself, not a KINK: a big loss there is UNEXPLAINED. In a crease the ridden plane's own re-clip isn't
  blamed: the worst (or, for a stop, the last) other contact is.

The detector only arms at 200 u/s while already riding, so `SplitRampTest` checks without it: a straight ramp at a
random yaw, whole and cut into aligned pieces, surfed from seeded starts at 50 to 3000 u/s, riding or falling onto
it (no plane yet), hands off or holding in; every step is taken on both from the same state and must come out the
same to 1e-6 u and 1e-4 u/s. With CS:S rampbugs on it must differ (the control).

`RampbugFuzzTest` surfs seeded runs from random points on surf faces, along the face both ways at 500 to 3000 u/s,
hands off, holding into the ramp when drifting off it, or holding into it always, for up to 200 steps:
- imported maps: surf_beginner, surf_kitsune, surf_utopia_v3 (CS:S) and Momentum's surf_utopia (gitignored maps/,
  skipped without them);
- 40 random builder courses: LINE, ARC and SPLINE nodes, corner and smooth joints, tension, flat and pointed caps,
  bank, branches;
- 24 straight ramps at random yaws cut into random-length pieces, aligned, 1e-4 or 0.02 blocks out of line.

Each event prints its world and seed. `-Drampfuzz.replay="<world>|<seed>"` replays one run tick by tick with every
contact and the brushes hit, `-Drampfuzz.runs=N` scales it (default 400 per map, 50 per generated world),
`-Drampfuzz.css=true` measures CS:S. Measured 2026-12-14 at `-Drampfuzz.runs=2000`:

| | Runs | Steps riding | Bug events, CS:S rampbugs on | Bug events, fixed |
|---|---|---|---|---|
| Maps | 4,028 | 162k | 74 (END_FACE 69, BEVEL 5) | **0** (40 nudges) |
| Builder | 8,355 | 235k | 1,462 (END_FACE 942, BEVEL 493, UNEXPLAINED 24, TURNED_BACK 3) | **0** (1,221 nudges) |
| Seams | 4,247 | 234k | 931 (END_FACE 564, BEVEL 367) | **0** (2,812 nudges) |

(Measured again after the review fixes. The 24 UNEXPLAINED are coplanar losses the detector used to call KINK.)

Before this work (main at 290d85c: the old head-on nudge only, a first version of the detector, 200 runs): 136 bug
events in 1,654 runs (BEVEL 122, END_FACE 13, TURNED_BACK 1). The real-geometry events left (WALL 159 on maps,
KINK 333 on builder corners, FLOOR, CEILING) were spot-checked by replay: walls at ramp ends, the back of the next
ridge, a fork's crotch met from behind, corner joints, landings.

`RampSeamTest.aLipUnderTwoUnitsIsSlippedOver` and `GeneratorTest.aBendTighterThanTheRampIsWideDoesNotFoldOverItself`
pin two of the fixes in small tests.

## 16. Porting checklist

1. Copy section 2's constants and keep units in Hammer units inside the step function.
2. Get ClipVelocity, AirAccelerate and the gravity halving exactly right. They decide 90% of the feel.
3. Implement the trace with ε = 1/32 u and a parallel tolerance (section 10), choosing the hit plane by its real
   crossing. Then port the seam nudge and the same-plane merge (section 15, "Rampbugs") and run the rampbug
   finder's worlds through your port: it should find nothing.
4. Use 0.7 for standable ground and 140 u/s for "moving up means air".
5. Run the step at a fixed rate with an accumulator and render interpolation, never at the host's tick rate.
6. Port `MovementTest` first: it's engine-free and catches most mistakes.

## 17. Run timer and zones

- **Zones** (`core/Zone.java`) are AABBs in blocks with a kind: TELEPORT (section 13), START, END, CHECKPOINT
  (with an index). A timer zone's destination is where a reset to it lands. The format is 2, which adds the kind
  and index; format 1 files (teleports only) still load.
- **Timing is in physics steps**, as a Source timer plugin counts server ticks: seconds = steps / tickRate.
  That makes it exact and independent of frame rate. `RunTimer.step(inStart, inEnd, checkpoints)` runs once after
  every movement step (after any teleport) with what the hull's AABB touches:
  - in the start zone: armed (IN_START), time 0, splits cleared;
  - the first step outside: RUNNING, at step 1 (leaving the zone starts the run, KSF/Momentum style);
  - each checkpoint index is recorded once, in any order;
  - touching the end: FINISHED, final steps = time. The finish goes to the server, which announces it and keeps
    the best time per player per dimension (`<world>/mcsurf/<dim>.times`). It's trusted like positions are.
  - R, a mode change or leaving the server resets it. Map teleports don't reset it: falling and being sent back
    costs time, as in surf.
- **Where zones come from:**
  - On import: triggers named in the shavit/KZ convention (targetname `mod_zone_start`, `mod_zone_end`,
    `mod_zone_checkpoint_N`, `mod_zone_stage_N`), using the model bounds from section 13. If the map has no
    start, one is made around the spawn: ±128 u across, 8 u below to 128 u above. None of the three test maps
    names zones (KSF keeps zones in the server's database), so their end is placed by hand.
  - By hand: the Ramp Tool's selection box, then `/surf zone start|end|checkpoint <n>`; `/surf zone clear`.
- **Trigger shapes and filters (format 3):** a map trigger fires when the hull overlaps its brushes, not the
  model's bounding box. A zone keeps the trigger's convex brushes (planes n·p ≤ d in blocks, bevels included) and
  fires when the hull's AABB overlaps one of them: for every plane, the box's lowest point along n is below d. A
  slanted trigger under a ramp has a box that reaches up over the ramp, so box-only zones teleported players in
  the middle of runs. A trigger whose
  filter is `filter_momentum_surface_collision` fires only on the ground (STANDING: jails you fly through).
  Triggers with filters we can't evaluate (`filter_activator_name`, `filter_multi`, others) are left out, not
  made to fire on everyone.
- **The start point (R):** if the spawn stands in a teleport, the spawn is its destination, as the game moves you
  there on the first tick (surf_guitar_hi's player spawn stands in one to the map start). Up to 4 hops. Then R is
  set down on the floor under that point (within 64 u): mappers put spawns a unit or so up, and standing still
  inside the 2 u ground check you hover there while arriving with speed drops you, so R landed 0.9 u apart
  depending on how you got there. The map is still placed by the spawn point (`Result.anchor`).
- **Placement is fixed per map:** the first `/surf load` of a map in a dimension places its spawn above the
  player (raised clear of the ground) and saves that anchor (`<world>/mcsurf/<dim>.placements`). Every later load,
  and loads after a restart, use the saved anchor, so brushes, zones, spawn, R, teleport destinations and ghosts
  (all through `BspImport.Result.place`) land on the same blocks. `/surf load <map> here` moves it; `/surf wipe`
  forgets it. `PlacementTest` checks every map with zones: two loads agree to 0.01 block, R is the anchor, R is
  in a start zone and in no teleport.
- **Momentum zone files are tied to a map build:** `zones/<map>.sha1` next to `zones/<map>.json` holds the SHA-1
  of the BSP they're for. A load of another build with the same name
  (surf_kitsune, surf_beginner and surf_utopia_v3 from CS:S) uses the map's own triggers instead, and says so.
- Checked in game: the self-test's ramp has a start zone at the push and an end gate 40 blocks along. The run
  timed 126 steps = 1.890 s, against about 1.86 s expected (37.2 blocks between the zones at 800 u/s).
- A port needs: zone AABBs, one `RunTimer.step` per physics step, and seconds = steps / tickRate.

## 18. Strafe sync (HUD)

`core/StrafeSync.java`, one call per physics step. Of the steps that are airborne and off ramps (not on ground,
`lastPlane == null`), and where the player both turns and holds a strafe key, it counts the share where the turn
matches the key. Minecraft yaw grows turning right, and sideMove > 0 is D (right). The yaw difference wraps
across ±180°. The count is per jump: landing closes it and keeps the figure until the next jump starts. The HUD
shows `sync N%`. Ramp time is excluded, because on a ramp you hold into it without turning.

## 19. Validation against real CS:S (ground truth)

The engine has been compared **tick by tick against a real CS:S server** (2026-12-13), with identical inputs on
the same map. **Result:** after the fixes below, 10 scripts match. The worst error is 0.08 u in position and
0.34 u/s in velocity, and the ground state agrees on every tick. The scripts:
- fall, air strafe, mid-air duck, walk, jump, stamina, bhop held, bhop pressed;
- three surfs on a real surf_beginner ramp (fast holding into it, sliding down from standstill, steering).

| Script | Worst position | Worst velocity | What it covers |
|---|---|---|---|
| fall | 0.000 u | 0.000 u/s | gravity halves, landing, standing still |
| airstrafe | 0.003 | 0.058 | AirAccelerate with D held and yaw turning 2°/tick, then landing and friction |
| airduck | 0.000 | 0.000 | the in-air duck and unduck shifts |
| walkjump / bhop / bhoppress | 0.076 | 0.342 | ground acceleration, the jump, stamina on landing and on re-jumps |
| stamina | 0.000 | 0.000 | a standing jump and landing |
| surf | 0.042 | 0.049 | 1200 u/s along a real ramp holding into it (85 ticks, until a trigger_teleport) |
| surfslide | 0.001 | 0.031 | sliding down the slope from standstill (54 ticks, until a trigger_teleport) |
| surfsteer | 0.038 | 0.048 | into the ramp while turning towards it, 80 ticks |

The surf traces end at the map's own trigger_teleport, which CS:S fires and TraceRun doesn't run.

**Fixed because of it** (each change and its measurement is pinned in `CssReferenceTest`):
1. **Hull 62 / 45**, not 72 / 54 (section 1). The in-air duck shift is **8.5 u** (section 7).
2. **The jump adds to the vertical speed** after StartGravity, which now runs on the ground too. A standing jump
   leaves its tick at 283.99 u/s; ours had 289.99 (section 3).
3. **Jump stamina**, which was missing (section 3, steps 4, 6 and 7):
   - A jump sets m_flStamina to 1315.79, and each tick takes 15 off.
   - With stamina left, a re-jump is scaled by r: measured 252.17 and 247.11 u/s.
   - On ground ticks that don't jump, the horizontal speed is scaled by r^(dt·70): 250 → 226.60 on the tick
     after landing.
   - It's `MoveConfig.stamina`, on by default.
4. **Categorize doesn't snap** onto the ground, and a teleport categorizes before the next move (section 3).

**Gotchas found on the way:**
- A CS **bot** isn't a neutral test body:
  - It crouches on every jump by itself, even with bot_zombie 1 (it showed as an 8.5 u jump in z).
  - Its AI can leave it crouched before a run.
  - The plugin drives a plain fake client (`mcsurf_ref_addfake`, a bare CCSPlayer) instead.
- With no weapon in hand, CS:S's max speed is **260**. The plugin gives the fake client a knife, so 250.
- `sv_enablebunnyhopping` exists in this build (default 0) and the reference config sets it to 1.
- `+map` on srcds's command line ends up on de_dust. `ref.sh` sends `changelevel` once the server is up.
- srcds writes its console to the terminal, not to a pipe, so the log comes from `tmux pipe-pane`.
- `bot_zombie` is a cheat cvar. The reference server runs sv_cheats 1, which is harmless: it's isolated and LAN
  only.

**How it was run.** A separate CS:S dedicated server (SteamCMD, app 232330) on the local network only, with
Metamod:Source and SourceMod and a small plugin. The plugin drives a plain fake client: it teleports the client
to the start origin with the start velocity, replaces its usercmd each tick with one line of an input script
(forwardmove, sidemove, yaw, pitch, jump and duck), and writes origin, velocity and ground state to a CSV.
`core`'s `TraceRun` CLI steps `Movement` through the same script on the same BSP at 1 unit per block and writes
the same columns, and a script compares the two files. The traces and the harness aren't in this repository,
because the surf runs are on a third-party map. `TestVectors` turns a trace of your own into a language-neutral
vector (docs/porting.md).

**Still to compare:** landing on a ramp from above, ramp seams on curved and imported ramps, bhop with
autobhop-style held jump (a server plugin, not CS:S itself), 100 and 128 tick, and ducking on the ground (CS:S
takes 0.4 s; ours is instant).

**Known reasons traces may differ:**
- CS:S runs player movement at 66.67 ticks a second (interval 0.015 s).
- Origins are networked and stored as floats, while ours are doubles.
- CS:S applies a ladder and water check, and the CCSGameMovement additions: the bhop speed cap (off with the
  cvar), duck timing (section 7) and stamina from jumping (`m_flStamina`, which slows walking after a jump).
  Stamina was a real gap in our model; it's measured and modelled now (above).
- The start velocity has to be set the same way: the bot is teleported with velocity, then one tick passes
  before the first scripted command.
