# Java API for other mods

Two classes in `net.martipops.surf.api` are the supported way for another mod to use mc-surf. They stay
source-compatible within a major version; everything else in the mod may change. Datapacks have their own
commands and scores (docs/datapacks.md).

Movement belongs to the client: the server learns of a run only when it finishes. So run start, splits, speed and
"on a ramp" are client-side (`SurfClientApi`), and finishes are on both sides.

## Server: `SurfApi` (server thread)

| Call | What it does |
|---|---|
| `onFinish(Consumer<Finish>)` | called on every accepted finish, after it's saved and announced |
| `mode(player)`, `setMode(player, mode)` | the movement mode: vanilla, surf or bhop |
| `addRamp(level, brushes)` → group | adds surfable pieces as one ramp, saved and sent to players |
| `removeRamp(level, group)` | removes it |
| `zones(level)` | the dimension's zones (start, end, checkpoints, teleports), read-only |
| `toZone(player, kind, index)` | sends the player to a zone; anywhere but the start, the run stops |
| `stopRun(player)` | stops the run without a time |

`Finish`: `player`, `seconds`, `style` (its id: `normal`, `sideways`...), `course` (the map or built course, or
`""` with no board there), `rank` (1 is the record; 0 with no board), `personalBest`, `record`.

Ramps are convex brushes in blocks: `core.Brush.box` and `Brush.hull`, or the ramp generator in
`core.gen` (a `Graph` of `Node`s, built with `Generator`), as the node items use.

```java
SurfApi.onFinish(f -> {
    if (f.record()) f.player().sendSystemMessage(Component.literal("New record!"));
});
```

## Client: `SurfClientApi` (render thread)

| Call | What it gives |
|---|---|
| `onRun(Consumer<RunEvent>)` | each run start, checkpoint and finish of the local player |
| `mode()` | the movement mode |
| `speed()` | horizontal speed in Source units per second (what the HUD shows) |
| `onRamp()` | sliding on a ramp |
| `runState()` | idle, in the start zone, running or finished |
| `runSeconds()` | the run time so far, or the finished time |

`RunEvent`: `type` (STARTED, CHECKPOINT, FINISHED), `index` (the checkpoint's number), `seconds`.

A listener that throws is logged and skipped. The self-test's `api` check listens on both sides over a timed
run.

## Ramp shapes of your own

`SurfApi.registerNodeShape(id, shape)` adds a path for the ramp generator. A node set to it
(`/surf gen set shape <id>`, Tab lists them, `none` goes back; or the Shape button in the node panel, key N, which
steps through them) follows your path to the next node instead of its
kind's (line, arc, spline). Width, height, sides, texture and segments still come from the nodes.

```java
// A ramp that dips 3 blocks in the middle of each link.
SurfApi.registerNodeShape("mymod:valley", (a, b, before, after, t) ->
    a.at().add(b.at().sub(a.at()).mul(t)).sub(new V3(0, 3 * Math.sin(Math.PI * t), 0)));
```

- `id`: `"yourmodid:name"`, lowercase, at most 64 characters.
- The shape gets the two nodes (`a.at()` and `b.at()` in blocks; `a.curvature()` is yours to read too), the
  neighbouring nodes' positions when the chain has exactly one (`before`, `after`; else mirrored guesses), and
  `t` from 0 to 1. It returns the ridge point there. Start at `a.at()` and end at `b.at()` so ramps join.
- Register on the server when your mod starts, before levels load. A level saved with a shape whose mod is gone
  builds those links by their kind instead, and `/surf gen info` says so. A shape that throws or returns a point
  that isn't finite makes its link straight.
- A shaped LINE node gets about a piece a block (like a curve) unless its segments are set.
- The node keeps the shape id in the level's saved graph (`"shape"` in its JSON).

The self-test's `gen` check registers a valley shape in singleplayer and checks the ridge follows it; its `panel`
check picks that shape through the panel.
