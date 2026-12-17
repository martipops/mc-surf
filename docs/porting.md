# Porting the movement engine

`core/` is the whole movement engine, with no Minecraft or loader types: inputs, a hull, brushes and planes, a
trace, one tick in and the state out. It's meant to be lifted into another host, first a standalone Rust + wgpu
surf game. This page says what a host must provide and how a port proves it behaves the same. The physics itself
(constants, the tick order, why each step is there) is in [physics.md](physics.md); its section 16 is the short
checklist.

**Rule for this repo:** nothing in `core/` may import Minecraft, NeoForge or Fabric. Game code lives in `src/`.

## The API

```
Movement.step(MoveState s, MoveInput in, MoveConfig c, Tracer t)    // one tick: reads and updates s
Movement.teleported(MoveState s, MoveConfig c, Tracer t)            // after the host moves the player itself
```

| Type | What it holds |
|---|---|
| `MoveInput` | forwardMove, sideMove (u/s, ±400 for keys; sideMove > 0 is right), yaw, pitch (degrees, Minecraft convention below), jump, duck |
| `MoveState` | pos (feet, centre of the hull's bottom face), vel (u/s), onGround, ducked, jumpHeld, lastPlane (the last surface touched this tick, or null), stamina, rampbugFixes (a counter) |
| `MoveConfig` | tickRate, gravity 800, friction 4, stopSpeed 75, accelerate 5, airAccelerate 150, maxSpeed 250, maxVelocity 3500, airSpeedCap 30, jumpSpeed, stepSize 18, standableNormal 0.7, nonJumpVelocity 140, duckSpeed, autoBhop, stamina, cssRampbugs (false). `surf()` and `bhop()` give the presets |
| `Tracer` | sweeps the hull through the world: `trace(start, end, mins, maxs)` gives fraction, end, normal, startSolid, allSolid |
| `BrushSet` / `Brush` | the world: convex brushes, each the intersection of half-spaces `n·p ≤ d` (`Brush.fromPlanes`) |

## Units and axes

- **Inside the step everything is Hammer units** (1 u = 1/16 ft; the hull is 32 × 62, ducked 32 × 45) and seconds.
- **Axes are Minecraft's:** x east, **y up**, z south. Source's (x, y, z up) maps to (x, z, −y), a rotation, so
  slopes and handedness survive. Planes map the same way: n' = (n.x, n.z, −n.y), d unchanged at scale 1.
- **Yaw** is Minecraft's: 0 faces +z (south), 90 faces −x. Source yaw a (0 = +x, counter-clockwise) is
  Minecraft yaw −90 − a. Pitch has the same sign in both (down is positive).
- **The tracer has a scale** (blocks per unit, 1/40 in the game) because the host's world is in blocks. A port
  whose world is in Hammer units uses scale 1. Brushes are stored at that scale; the step converts.

## What the host must provide

1. **A fixed-rate loop.** Call `step` at `tickRate` (66.67 by default, as CS:S) with an accumulator, and
   interpolate between the last two states for rendering. Never step at the frame rate or the host's own tick.
2. **The world as convex brushes.** Planes in, `Brush.fromPlanes` builds vertices and faces. Imported maps give
   brushes straight from the BSP (physics.md section 13). The game adds Minecraft blocks through
   `Tracer.BlockBoxes`, a callback asked for the solid boxes in a region; a port without blocks passes none.
3. **The trace semantics** (physics.md section 10): the hull's sweep becomes a point sweep against each brush with
   every plane pushed out by the hull's support corner, clipped slab by slab, stopping ε = 1/32 u short of the
   surface, with a parallel tolerance so sliding along a plane isn't a hit. Brushes add bevel planes (section 11:
   the three axes, and each edge crossed with each axis) so the sweep hits exactly brush ⊕ box and slanted edges
   don't grow invisible lips. `startSolid`/`allSolid` as in Source.
4. **Teleports and resets:** after moving the player (a trigger, a respawn), call `teleported` so the ground
   check runs. Source does the same (`m_bGameCodeMovedPlayer`).
5. **Input:** forward/side from keys (±400) or analog, yaw/pitch from the camera, jump and duck held states.
   `autoBhop` jumps while jump is held; without it, a jump needs a fresh press.

## Invariants a port must keep

- The tick order of physics.md section 3: unstick, duck, stamina, the first gravity half, jump, ground stamina
  slowdown, friction, wish direction, accelerate or air accelerate, walk or slide move, categorize (no snap), the
  second gravity half, clamp to maxVelocity.
- ClipVelocity with overbounce 1, the STOP_EPSILON cleanup and the "never back into the plane" fix-up.
- Air acceleration caps the wish speed at airSpeedCap (30) but accelerates with the full wish speed.
- One plane in the air: slide along it. Two: follow the crease. More, or reversing: stop. A plane within ~5.7° of
  one already hit replaces it rather than counting as another. (`slideMove`.)
- The rampbug fixes (physics.md section 10 and 15, "Rampbugs") are ours, not Source's: the trace's hit plane is the
  one really crossed (ties to a real side, and between brushes to the one really met first), and the seam nudge
  (`unbug`) slips past seams and lips under 2 u, only on a seam piece of the ridden ramp and only along a swept,
  clear path. Keep them, or a port will stop dead at seams and bends where we don't. `MoveConfig.cssRampbugs` turns
  them off to reproduce CS:S. The nudge's plane comes from the step's start position (`Movement.restingPlane`),
  not from the step before, so a run re-simulates from positions alone. `SplitRampTest` is the port's check.
- Doubles everywhere. CS:S uses floats; the test vectors' tolerances absorb the difference.

## Test vectors

A test vector is a language-neutral JSON file: a CS:S dedicated server run of a scripted bot (physics.md
section 19) with the geometry it touched. A port loads it, replays the inputs and compares tick by tick.
`TestVectors.replay` does it for the Java engine. The vectors the engine was checked with aren't in this
repository, because their geometry comes from a third-party map. Make your own (below) on a map you're free to
use.

```
{
  "name": "css_surf",
  "source": "...where the expected trace came from...",
  "units": "Source (Hammer) units and axes, z up; angles in degrees, yaw 0 = +x counter-clockwise",
  "config": {"tickrate": 66.66666666666667, "gravity": 800, "friction": 4, "stopspeed": 75, "accelerate": 5,
             "airaccelerate": 150, "maxspeed": 250, "maxvelocity": 3500, "jumpspeed": ..., "stamina": true},
  "hull": {"mins": [-16, -16, 0], "maxs": [16, 16, 62], "duckedMaxs": [16, 16, 45]},
  "start": {"pos": [x, y, z], "vel": [vx, vy, vz]},
  "inputs": [[forwardmove, sidemove, yaw, pitch, buttons], ...],     // one per tick; IN_JUMP 2, IN_DUCK 4
  "brushes": [[[nx, ny, nz, d], ...], ...],                          // convex, solid where n.p <= d for all
  "expected": [[tick, x, y, z, vx, vy, vz, onground], ...],          // tick 0 = the start, before any move
  "tolerance": {"pos": 0.15, "vel": 0.5}
}
```

How to replay one (what `TestVectors.replay` does):

1. Build the brushes from the planes (convert to your axes if they aren't Source's).
2. State: pos and vel from `start`; then `teleported` (the ground check, with no move).
3. For each input: forwardmove and sidemove as given (Source sidemove > 0 is right, as ours); Source yaw a →
   Minecraft yaw −90 − a; jump and duck from the button bits; `autoBhop` off (the script presses jump itself);
   one `step`.
4. After each step compare position, velocity and onground with the next `expected` row (row 0 is the start).
   Every component within `tolerance` and onground equal, on every tick.

What the engine's private vectors cover (one surf map's geometry, CS:S build 25338318, 66.67 tick):

| Vector | Checks | Our worst error |
|---|---|---|
| css_fall | gravity halves, landing | 0 |
| css_airstrafe | air acceleration with the 30 u/s cap | 0.002 u, 0.05 u/s |
| css_airduck | the in-air duck's 8.5 u shift, hull change | 0 |
| css_stamina | jump stamina, ground slowdown after landing | 0 |
| css_bhop, css_bhoppress | jumping on landing (held / fresh press), friction ticks | 0.08 u, 0.34 u/s |
| css_walkjump | walking to speed, jump from a run | 0.08 u, 0.34 u/s |
| css_surf, css_surfslide, css_surfsteer | a real ramp: sliding, holding into it, steering; ends before the map's teleport | 0.04 u, 0.05 u/s |

Make one with `TestVectors` (usage in its javadoc) from a script, a map and a CS:S trace of that script.
`CssReferenceTest` pins single numbers (jump speed, stamina, landing speed) for quick checks; the vectors are the
full traces.

## Generator vectors

The ramp generator (`core/gen`: a graph of nodes and links to convex brushes) has its own language-neutral files,
so a port of it (first the standalone editor, `~/Developer/surf-editor`) can prove it builds the same ramps.

- `testdata/gen/cases/*.graph.json`: graphs in the saved graph format (`Graph.encode`), each covering a feature:
  lines, arcs, mitred corners, smooth splines with tension, a branch and a merge, a bend tighter than the ramp is
  wide (pinched), closed and open pipes, a texture, and (format 6) a 3-point arc node and arcs turning `"auto"`.
- `testdata/gen/<case>.json`: the graph again, and per link in the graph's order its brushes, each with its colour,
  material (if textured), planes `[nx, ny, nz, d]` (solid where n·p ≤ d) and corners, plus a `tolerance` (blocks).

A port reads each graph, generates every link, and needs the same number of brushes per link, in the same order,
each with the same colour and material and the same planes and corners as sets (any order), every number within
the tolerance. Ports must keep the generator's own steps: `Brush.hull`'s plane search (it merges faces closer than
its epsilons, so a twisted quad becomes two planes or one), the pinch, the mitres and the pipe prisms and wedges.

`GenVectorTest` writes every case's vector to `core/build/gen-vectors/` and holds the generator to the committed
ones. A generator change that moves a brush fails it until the vectors are made again on purpose: copy the new
files over and say why in the commit. A new case is a new graph in `cases/`, and its first run says where to copy
its vector from.
