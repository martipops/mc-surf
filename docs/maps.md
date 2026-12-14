# mc-surf maps (.json)

mc-surf loads two kinds of map from `<game or server>/mcsurf/maps/`: Source `.bsp` files (converted on load,
see physics.md) and its own maps, `.json` files in this format. Both show in the map menu (M) and load with
`/surf load <name>` and `/surf place <name>`. The tutorial (`surf_tutorial.json`) is one, written into every maps
folder by the mod (`core/Tutorial.java` builds it).

A map is in Minecraft blocks and axes: y is up, yaw is Minecraft's (0 faces +z, -90 faces +x). Loading puts the
map's spawn where the player chose (moved by whole blocks, so the map stays on the block grid); everything keeps
its offset from the spawn. Reader: `core/SurfMap.java`, tests in `SurfMapTest`.

## Example

```json
{
  "format": 1,
  "name": "surf_small",
  "author": "you",
  "description": "One ramp.",
  "spawn": {"at": [0, 0, 0], "yaw": -90},
  "brushes": [
    {"box": [-4, -1, -6, 8, 0, 6], "color": "#6fb86f"},
    {"ramp": {"box": [12, -14, -2, 70, -6, 10], "along": "x"}, "color": "#5b8fd9"},
    {"box": [72, -20, -6, 84, -19, 6]}
  ],
  "zones": [
    {"kind": "start", "box": [-4, 0, -6, 4, 4, 6], "to": [0, 0, 0], "yaw": -90},
    {"kind": "end", "box": [74, -19, -6, 84, -15, 6], "to": [80, -19, 0], "yaw": -90},
    {"kind": "teleport", "box": [-40, -50, -40, 120, -35, 40], "to": [0, 0, 0], "yaw": -90}
  ],
  "signs": [
    {"at": [2, 1, -4], "yaw": -90, "lines": ["Hold A or D", "into the ramp"]}
  ]
}
```

## Fields

Everything but `spawn` may be left out.

| Field | What |
|---|---|
| `format` | 1. A newer number than the mod reads is refused, with a message. |
| `name`, `author`, `description` | Text. |
| `spawn` | `at` [x, y, z]: where players stand (feet), and `yaw`. R and a load bring players here. |
| `brushes` | Solid convex shapes, below. At most 131072. |
| `zones` | Timer and teleport zones, below. At most 4096. |
| `signs` | Hint signs, below. At most 1024. |

### Brushes

Each is one of these shapes:

- `box`: [x0, y0, z0, x1, y1, z1], any two opposite corners.
- `ramp`: `{"box": [...], "along": "x" | "z"}`: a surf ramp filling the box, its ridge along that axis on top in
  the middle, sloping down to both sides. Sides steeper than 45.57° (height over half the width above 1.02) are
  surfable; flatter ones can be walked on.
- `points`: [x, y, z, x, y, z, ...]: their convex hull.
- `planes`: [nx, ny, nz, d, ...]: the volume where n·p <= d for every plane (n points out). This is what a map
  written by the mod uses.

Options: `color` "#rrggbb" (default light grey); `sideColors`, one "#aarrggbb" per side in the order the brush
has them (alpha 00 hides a side); `drawn` false (an invisible wall: collided, not drawn); `solid` false
(decoration: drawn, players pass through).

A `.bsp`'s static props packed in the map (its pakfile, stored, deflated or LZMA) come in two ways: a prop with
a collision model becomes solid brushes (its hulls); one without is decor, its triangles drawn as a mesh in the
model's materials, never collided and never face-culled. Decor is saved beside the brushes
(`<dimension>.decor`), goes with its map's group, and is only imported with every brush (`all`, the default).

### Zones

`kind`: `start`, `end`, `checkpoint` (with `index` 1, 2, ...) or `teleport`. `box`: the zone's volume.
`to` [x, y, z] and `yaw`: for a teleport, where it sends a player; for a timer zone, where a reset to it puts you
(R to the start, practice to a checkpoint). `filter` "standing": a teleport that acts only on a player standing
on something (Momentum's surface filter). `track`: 0 (the main course, the default) or N for bonus N, on timer
zones: a bonus has its own start, checkpoints and end, and its own board (`/surf bonus N` goes there).

`push` (a booster, Source's trigger_push): `{"kind": "push", "box": [...], "push": [x, y, z]}`, the push velocity
in units per second (y up), and no `to`. While you touch it, it carries you at that speed on top of your own; an
upward push lifts you off the ground. When you leave, its speed becomes yours. Overlapping pushes add up.

From a BSP, bonuses come from the Momentum zone file's `bonuses`, or from triggers named
`mod_zone_bonus_start`/`_end`/`_checkpoint_N` (bonus 1) and `mod_zone_bonus_N_...` (bonus N).

A destination on (or a little above) a floor is settled onto it, as a BSP spawn is. One in the air stays there:
a drop onto a ramp.

Times start when you leave the start zone and stop in the end zone; checkpoints give splits. A map with a start
and an end zone has a leaderboard (per style, and per physics if a player changes it).

### Signs

`at` [x, y, z]: the block the sign stands in (rounded down to a block). `yaw`: the way a reader faces it (the
sign's text faces the other way, towards them). `lines`: up to 4, at most 64 characters each, though about 15 fit
on a sign. Signs are real waxed oak signs (no one can edit them); where nothing solid is under one, a polished
andesite block is put there for it to stand on. They go when the map does (`/surf delgroup`, `/surf unload`, or a
new load).

## In a datapack

Put maps in a datapack at `data/<namespace>/mcsurf/maps/<name>.json`. The server copies each into its maps folder
as `<namespace>.<name>.json` when its datapacks load (start, `/reload`), so it shows in the menu and loads like
any map; when the datapack goes, so does the copy. A map that doesn't read is left out, with a line in the server
log saying why. `testdata/datapacks/mcsurf_example` is a working example (the self-tests load it).

## Making one

Write it by hand, or in code: build a `core/SurfMap` and call `encode()` (Tutorial does). Drop the file in the maps
folder; no restart is needed. A changed file is loaded again at the next server start, where it was placed.
