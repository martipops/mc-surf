# mc-surf maps (.json)

mc-surf loads two kinds of map from `<game or server>/mcsurf/maps/`: Source `.bsp` files (converted on load,
see physics.md) and its own maps, `.json` files in this format. Both show in the map menu (M) and load with
`/surf load <name>` and `/surf place <name>`. The tutorial (`surf_tutorial.json`) is one, written into every maps
folder by the mod (`core/Tutorial.java` builds it).

A map is in Minecraft blocks and axes: y is up, yaw is Minecraft's (0 faces +z, -90 faces +x). Loading puts the
map's spawn where the player chose (moved by whole blocks, so the map stays on the block grid); everything keeps
its offset from the spawn. Reader: `core/SurfMap.java`, tests in `SurfMapTest`.

A placement is all or nothing. The dimension's room is checked first (`core/PlacementBudget`): what's there plus the
whole new map must fit in what the world's files read back (1,000,000 saved brushes, 65,536 zones, 4,096 signs,
1,600,000 decor triangles), or the load is refused and nothing changes. So is a map with a zone too big to send to
players alone (its shapes past a packet), and a placement into a group something still holds. The change is then
made in memory without telling anyone: the new map in, the map it replaces out, and the loaded record, spawn and
placement set (`ServerSurf.place`). If any of it fails, everything is put back from what was kept first, and it
counts as no edit, so a run in flight keeps its finish. Only once it's all made are players told, once, and it's one
course edit. The signs come last and are best effort: they're world blocks, and the map stands whether or not they
all go in. A hint sign goes only into air or a block a placed block would replace (grass, snow): never over the
world's own blocks.

The self-test makes placements fail on purpose with `/surf selftest placement full|adding|removing|signs|reuse`.
That command exists only when the game runs as a self-test (`-Dmcsurf.selftest`: the self-test client, or the dev
server `scripts/play.sh` starts for one), never on a normal server. A fault is the asking player's, for their next placement in
that dimension, and none outlives the server.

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
| `format` | 1, or 2 for a saved map (below). A newer number than the mod reads is refused, with a message. |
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
andesite block is put there for it to stand on. A sign goes only into air or a block a placed block replaces (grass,
snow, water), never over the world's own blocks. They go when the map does (`/surf delgroup`, `/surf unload`, or a
new load), and what stood in their spots comes back. A spot someone changed since (the sign broken, a block built
there) is left as it is now.

## Saved maps (format 2)

A map saved from what you built is format 2: everything above, plus what's below. The plan behind it is
[maps-scale-export-plan.md](maps-scale-export-plan.md). Format 1 maps keep reading and writing exactly as they always
have. A mod that reads only format 1 refuses a format 2 file, with a message. `/surf load`, `/surf place` and a
reimport read format 2 as itself (its own course, exact destinations, practice for now: see publishing below);
datapack maps are format 1 only, and a format 2 file there is refused, never played as if it were format 1.

A run on a saved map's track collides only with that placement's own brushes and fires only its zones
(`core/CourseWorld`): no world blocks, no other map, nothing built beside it. The client steps it so while its timer
stands in or runs the track, and the server verifies the recording against the same isolated world. The timers see
only its zones inside its play volume (its brushes' and zones' bounds, grown by 4 hulls), the client's and the
server's run check alike (`CourseWorld.timedZones`): a start of anything else crossing the course doesn't switch the
run to another track. A zone wholly out past the volume still counts, so a player who walks off the map mid-run can
start another course out there; standing nowhere timed, every start is found. Every other track is open, as before.
Isolation makes whatever else is inside the play volume harmless, but walking through a block you can see is
confusing, so the server counts it (`core/Eligibility`): world blocks with collision in loaded chunks, other brushes
and other zones. The placement says how many are passable on its runs, the count is taken again at each run start
(kept until a brush, a zone or a block inside changes), and a finish says it. A server with `isolatedSolids=refuse`
(docs/server.md) doesn't rank such a map while anything is inside, and its finishes say so.
Each run is pinned when the server sees it leave its start (`core/RunPin`): its track, the course key, the
placement (origin, scale, turns), the isolated world on a saved map's track, and the server's rules. Its recording
is verified against that world and those rules, not what the dimension holds by the time the recording arrives. A
finish whose course or placement is no longer the pin's (a map loaded, unloaded or placed again), on another track,
or under other physics (a rules reload that changes the standard, or the board its tag goes on) isn't counted, and
the finish message says which. An edit to the dimension during the run voids it too, as it always has. An operator changing a timer zone of a saved map's track with `/surf zone` makes that
track a local edit: the zones stay the map's (its group, never saved into a draft, gone when it's unloaded), but the
track is no longer its course. Its runs go on this world's own board, keyed by everything here as a built course's
is, never the map's, and the world around it counts (not isolated). The map's other tracks stay its own. Loading
the map again brings its own zones back. Until the physics runs in the file's own coordinates, a run is checked in world
coordinates, and a recording's float positions limit how far out that works (`RunVerify.preciseRange`): 32,768
blocks from the world's centre at 1:1, a quarter of that at 1:4. A run past it is refused, and the message gives both
distances.

Format 2 is strict where format 1 is lenient:

- every field is on the list below, and any other field refuses the file. So does a key given twice in one object,
  or JSON nested more than 64 deep;
- a zone has only the fields its kind uses: a push zone has `push` and no `to`, `yaw`, `index` or `track`, and other
  zones have no `push`. `filter` is `standing` or `any`;
- counts and versions (`index`, `track`, `tier`, `movement`, `revisionVersion`, `format`) are whole numbers, and a
  yaw must fit a float;
- `graph` is exactly as the generator writes it: a field it doesn't know, or a default spelt out, refuses the file.
  Its points count towards the span;
- brushes are `planes` only, each normal of unit length (to 1e-9), with no plane that carries no face, and at most 64
  planes;
- a brush's `block` must be a palette block. A map's own material names (from a BSP) are never written;
- names, authors and `made` fields are at most 64 characters, and the description at most 1024;
- everything spans at most 30,000 blocks on any axis;
- a file is at most 16 MiB as stored and 64 MiB once expanded. `.json.gz` is read too, and the expansion stops at the
  cap.

| Field | What |
|---|---|
| `format` | 2 |
| `id` | a lower-case UUID from the first save. Later saves of the same map keep it |
| `revisionVersion` | 1, the version of what the revision hashes |
| `revision` | the content's SHA-256 (below). A file whose stated revision doesn't match is played under the computed one, and that's logged |
| `unitsPerBlock` | the map's own scale: Hammer units per block of this file (1 to 1024, 40 by default) |
| `made` | `mod`, `movement`, `at` (ISO-8601), `builtRevision`: the build it was saved from |
| `bounds` | the box around everything. A hint for the map library, recomputed before any placement |
| `physics` | a physics tag the map requires (a-z, 0-9, `.`, `-`), or absent |
| `styles` | the style ids the map's boards take, or absent for all |
| `tier` | 1 to 10, or absent |
| `brushes[].block`, `brushes[].from` | the palette block the brush is drawn with; `graph` (a generated ramp) or `shape` |
| `zones[].shapes` | the trigger's real volume when it isn't its box: convex pieces, each a list of planes (4 numbers each, at most 64), at most 1024 pieces |
| `graph` | the generator graph the ramps came from, as `<dim>.graph.json` has it |
| `thumbnail` | a PNG, base64, at most 256 KiB decoded |
| `showcase` | a ghost to watch, an `.mcsr` recording, base64, at most 1 MiB decoded |

**The revision** (`core/MapRevision`) is SHA-256 over what play reads, exactly as decoded, in the file's own blocks:

- `unitsPerBlock`;
- the spawn and its yaw;
- every brush in file order: its solidity and its planes;
- every zone in file order: kind, track, index, filter, box, destination or push, yaw and any trigger shape.

Order counts, because the first of tied hits wins and zones are handled in turn. Only −0 is taken as 0. Names, author,
description, colours, blocks, signs, the graph, the thumbnail and the showcase aren't in it. Placing, turning or
scaling a map never changes it. A board is keyed by the first 12 hex digits, and the full digest is kept beside it.

**The publish index** (`core/MapIndex`, `mcsurf/maps/.published`) has one line per published or trusted saved map:

```
<sha256 of the file's bytes>	<published|trusted>	<name>	<id>	<owner uuid, or ->
```

A saved map is shared, exported or ranked only if its exact bytes hash to its name's entry. So a file replaced under
the same name is refused until it's published or trusted again. Names compare without case. An index with a name
(in any case) or an id on two lines is refused whole, and names starting `built-` can't be in it.

**Where content comes from:** only content players built (graph ramps, Ramp Tool shapes, builder zones) is ever saved
into a format 2 file. Anything a BSP import brought (brushes, zones, destinations, decor, materials) never is.

**Saving a draft:** `/surf map save <name>` (or the save dialog, `/surf map save` with no name) writes what's built in
your dimension to `<server>/mcsurf/drafts/<your uuid>/<name>.json`, never into the maps folder: a draft doesn't load
until it's published (`/surf map publish <name>`, below). The server decides what's built by who
made it, never by anything in a file: generated ramps and Ramp Tool shapes go in, with the builder's zones. A finish
or checkpoint on a track with no start is left out, and so is a reset that isn't aimed at a start the draft has (one
aimed at a loaded map's start), and everything from a loaded map. The shapes go first, in the order they were built,
then the generated pieces in a fixed order, so a restart (which makes the pieces again) saves the same bytes.
Everything moves by whole blocks so the spawn (the main start's reset point, or exactly where you stand with `here`)
is near 0, 0, 0. Saving the
same build again keeps the same bytes: the id and `made.at` stay, and nothing is written. A change keeps the id and
stamps a new `made.at`. Who may save, and the limits, are in [server.md](server.md).

**Publishing and loading:** a published draft is `mcsurf/maps/<name>.json`, byte for byte, with its entry in the
index; who may publish, replace, take out and trust is in [server.md](server.md). A saved map loads and places like
any map (`/surf load`, `/surf place`, the menu), but its zones' destinations and its spawn stay exactly as saved,
where a format 1 map's are dropped onto the floor under them. Its course is `<name>~r<revision's 12 hex digits>`, so
each revision is a course of its own wherever it's placed. In this version its runs are practice, on no board.
Its `unitsPerBlock`, `physics` and `styles` are what its board will hold every run to (`core/CourseRules`): a run
at another scale (the player's physics tag's units per block), under other physics than one the map requires, or in a
style its boards don't take never counts on it. They're kept with the loaded map's record (`<dim>.course`, version
2; a version 1 record reads with them unknown, which counts as not met until the map is loaded again), the load
says what the map asks for, and a finish on it says what it would miss.
A load reads the file once, for its geometry, its revision and how the index stands on it alike. The world keeps
what the loaded map is (`<dim>.course`, written before `.loaded`); when the two disagree after a stop, the server
works it out from the file if it's the very one that was loaded, and otherwise plays it as practice. A saved map's
zones also carry its course themselves (zone format 5), so a track they time is that map's and practice even when
the world's other records of it are missing or another map's; a world with no `.course` counts as from before saved
maps only if its zones are in an older format too. At a start, the loaded map's file is found as a load finds it
(one file per name), and only if it's the very file that was loaded.
Datapacks still carry format 1 maps only.

**Scales:** with U the file's `unitsPerBlock`, a placement at 1:k shows the map k times smaller. The physics still
runs in the file's own blocks, at U units per block. Replays keep frames in units (file blocks × U). A format 1 map's
coordinates are blocks already: its placement and replay scale is 1, and its movement runs at the standard 1/40.

## In a datapack

Put maps in a datapack at `data/<namespace>/mcsurf/maps/<name>.json`. The server copies each into its maps folder
as `<namespace>.<name>.json` when its datapacks load (start, `/reload`), so it shows in the menu and loads like
any map; when the datapack goes, so does the copy. A map that doesn't read is left out, with a line in the server
log saying why. A copy only ever replaces or deletes a file that is still exactly what a datapack put there (the
record, `.datapack-maps`, keeps a digest of the bytes it wrote), and never one that's published or trusted: if the
folder has a map of that name some other way (put in by hand, a copy changed or replaced by hand since, or trusted
under the dotted name), it stays as it is and the datapack's map isn't used, with a line in the log. A record from
before the digests can't vouch for its files, so they're never replaced or deleted (one already holding the datapack's
text exactly is taken on). The copying runs under the maps
folder's lock, as publishing and trusting do. `testdata/datapacks/mcsurf_example` is a working example (the self-tests load it).

## Making one

Write it by hand, or in code: build a `core/SurfMap` and call `encode()` (Tutorial does). Drop the file in the maps
folder; no restart is needed. A changed file is loaded again at the next server start, where it was placed.
