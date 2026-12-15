# Replays recorded in Minecraft (`.mcsr`)

Every finished run is recorded. The server keeps each player's personal best per course, and it races them as a
ghost from the start zone automatically.

## How it flows

1. The client records one frame per physics step (`core/.../replay/RunRecorder.java`). It keeps one second
   before leaving the start zone (the run-up), then every step of the run. Going back into the start zone, or
   leaving the course, drops the recording, because the timer starts over.
2. On touching the end, the client sends `Finish` (the time, as before), then the recording in parts
   (`SurfNet.RunUpload`, 30 000 bytes each, because a serverbound payload is capped at 32 KiB). Its positions are in
   Minecraft blocks.
3. With the server's checks on (`checkRuns`, the default), a finish that passes RunCheck (main course or a bonus,
   any physics) waits for that recording before going on the board. Only a standard-physics main-course recording
   is then kept (step 4); the others are checked and dropped, since ghosts race from the main start. The server re-simulates it
   (`core/.../replay/RunVerify.java`). Each recorded step's keys, yaw and pitch go through the same step the client
   runs (`core/Tick`) with the server's standard physics, on its own brushes, blocks and zones, from the recorded
   position. The step must land within 0.5 units of the next recorded position. Velocity, ground, duck and the rest
   are the simulation's own; stamina comes back from the last jump in the frames. More than 1% of steps off (at
   least 3) refuses the finish, and so does no recording within 10 s. Other physics, another scale, a speed or
   position hack, or edited frames all land elsewhere, step after step. One odd step (a lag correction) counts once,
   since the velocity is taken from the frames again after a miss. Measured: the self-test's run reproduces with no
   step off, worst 0.005 u in singleplayer and 0.000 u on a dedicated server; its bonus run, 62 steps with none off.
   A custom-physics time (its own board) is re-simulated with the physics its tag names (`Physics.parse`: tick
   rate, air acceleration, gravity, speed cap, auto bhop, scale), the tick rate taken from the run once it agrees
   with the tag's two decimals. A tag that doesn't parse or doesn't match refuses the finish. Its recording isn't
   kept: ghosts race with the standard physics.
4. The server (`server/Runs.java`) checks that the recording has the finish's steps and tick rate and that the course
   hasn't changed. It turns positions into the course's Source units and fills in the map, its SHA-1, the player and
   the time. It writes the file only if the run beats the player's saved one (`.partial`, then an atomic rename).
5. A surfing player who stands in the start zone with no race running gets a race (`Ghosts.autoRaces`). Their
   best is labelled "PB", and the course's fastest run is labelled "Record <name>" if someone else holds it.
   A new best replaces the race the next time they stand in the start zone. `/surf autoghost off` turns this
   off for the player until the server restarts. `/surf ghost <file>.mcsr` races any saved file.

## Where files go

`<server>/mcsurf/replays/runs/<course>/<player uuid>.mcsr`, with one file per player (their best).

- **A loaded map:** the course is the map file's name without `.bsp`. Positions are the map's Source units, so a
  replay survives `/surf load <map> here` and plays at any placement or scale.
- **A course built in the world** (a start and an end zone of its own on a track no map's zones are on, beside a
  loaded map or not) is `built-<dimension>~r<revision>`, e.g. `built-minecraft_overworld~r3f09c1a2b4d7`. The
  revision (`core/CourseRevision`) fingerprints everything a run in the dimension can meet: every brush and zone,
  a loaded map's too (a built bonus may ride the map's ramps), and the world's own blocks near the built zones and
  ramps (`core/CourseBlocks`: the chunk sections within 16 blocks of each one, so two builds far apart never make
  the gap between them the course's; each collision change there is kept, saved in `<dimension>.courseblocks`
  beside the zones). So a course rebuilt or extended, a block placed on its route, or another map loaded beside it
  is a new course: a board, runs and ghosts of its own, never a personal best set on the old layout. Build the old
  layout again (or undo back to it, or break the block again) and its board is back, unless a block changed where
  the course wasn't meanwhile: a section that stopped being near any built zone or ramp (its zone removed) is still
  watched, and if a block there changed, the course built over it again starts its revisions again (a new epoch, in
  the log), and old boards stay with the old epoch. Changes while the server is off aren't seen. Blocks farther out aren't the course's. Positions are Source units at 40 per block from
  the world origin.
  `/surf clear` deletes every revision's runs and times (those names exactly, `core/CourseNames`), and forgets the
  loaded map.
- **Whose a track is:** one course per track. If a map's zones time a track (any of its starts, checkpoints or
  ends there), the track is the map's, and built zones on it time nothing, on the client, in the server's check and
  in the verifier alike (`core/Tracks.owner`): a Main built before a map with its own Main was loaded waits until
  the map is unloaded. Zone items never put a zone on a map's track, and editing a built zone never changes the
  map's (a checkpoint's new number swaps with a built checkpoint only).
- **Map names:** a map file whose name holds `@` or `~`, or starts `built-`, isn't loaded (the log says why):
  those mark a course's physics tag, bonus or revision in board names, or a built course, and the map would share
  their times and runs.
- **Times from before revisions:** boards and runs kept as plain `built-<dimension>` (and its `~bonusN` and `@tag`
  boards) match no course, and are never cleared; the log names them at start. To give one to a course, rename it
  (in `mcsurf/times/` and `mcsurf/replays/runs/`) to the course's name, `built-<dimension>~r<revision>` (once a
  time is set there, `/surf admin courses` lists it), with the server stopped.
- **A run during an edit:** a run is of the course as it was when it began. If any brush or zone in the dimension,
  or a block near the built course, changes after the server saw it leave the start, until its time would go on the
  board (after its recording is verified), the finish isn't counted and the player is told why
  (`ServerSurf.record`). A zone placed just before leaving the start doesn't count against the run.

Replays are players' own data: never commit them (`replays/` is gitignored).

## Format, version 1

A gzip stream of big-endian values (Java `DataOutputStream`; `UTF` is a u16 byte length, then modified UTF-8).

| Type | Field |
|---|---|
| i32 | magic `0x4D435352` ("MCSR") |
| u16 | format version (1) |
| UTF | map name (`surf_utopia_v3`, or `built-<dimension>`) |
| UTF | map SHA-1, 40 lowercase hex characters (empty for a built course) |
| UTF | player name |
| i64, i64 | player UUID (most, then least significant bits) |
| i64 | when it was run, ms since 1970 |
| UTF | movement mode (`surf`, `bhop`) |
| UTF | style id: `normal`, `sw`, `hsw`, `w`, `ad`, `bw` (a style's runs are kept in `runs/<map>/<style>/`, Normal in `runs/<map>/`) |
| f64 | tick rate, physics steps per second (66.67) |
| f64 | sv_airaccelerate the run used |
| i64 | run length in steps (`ticks`): the time is ticks / tick rate |
| i32 | start frame: the frame of the first step outside the start zone (timer step 1) |
| i32 | split count, then per split: i32 checkpoint index, i64 timer steps when reached |
| i32 | frame count, then per frame (21 bytes): |
| f32 ×3 | feet position x, y, z after the step, Source units (z up) |
| f32 | yaw, Source degrees (0 = +x, counter-clockwise) |
| f32 | pitch, degrees (positive looks down) |
| u8 | buttons: 1 forward, 2 back, 4 left, 8 right, 16 jump, 32 duck, 64 on the ground after the step |

The run is frames `start .. start + ticks - 1`. The last of these touched the end zone. A reader refuses a file
whose run doesn't fit in its frames (`RunReplay.problem`). A one-minute run is about 4000 frames, around 50 KB
gzipped.

## Format, version 2 (run history)

Run history (docs/practice-plan.md) saves every attempt on the client, in `<game dir>/mcsurf/history/<course>/`.
Files are named `<yyyyMMdd-HHmmss-SSS>-<result>.mcsr`. The newest `historyKeep` per course are kept, and files in
`kept/` never go. Version 2 is version 1 plus a trailer after the frames. Version 3 (history from 2026-12-14) adds
the run's track and clip to the trailer, so checkpoint splits can be matched across runs; a version 2 file reads
with both unknown, and the viewer then shows no split deltas. The server's PB recordings are still written as
version 1. Readers: `RunReplay.decode`, `scripts/mcsr.py`.

| Type | Field |
|---|---|
| u8 | space: 0 = the map's Source units (z up, Source angles), 1 = Minecraft world units (y up, Minecraft yaw and pitch; a position × blocks per unit = blocks) |
| f64 | blocks per unit |
| UTF | result: `finished`, `abandoned`, `practice` or `free` |
| UTF | course |
| i32 | version 3 only: the track the run's timer was on (0 the main one, 1 and up bonuses) |
| i64 | version 3 only: steps a long attempt lost from its start (its splits are that much less than the timer's) |
| per frame | f32 ×3 velocity (u/s, the space's axes), u8 state (1 on the ground, 2 ducked), i32 marks, u8 contact count n, then n × f32 ×3 contact normals |

In history files the header's `startFrame` is where the attempt starts after its run-up, and `ticks` is the
attempt's length. Marks are `core/Marks`:
- 1: the rampbug fix fired.
- 2: a sharp airborne speed loss.
- 4 and 8 up to 1<<15: the rampbug detector and its causes.
- 1<<16: a teleport.
- 1<<17: resumed from a pause.

A teleport in a ghost still slides from the teleport to its destination for one frame (1/66 s). The frame's
TELEPORT mark could make it cut instead, once the server's recordings carry it too.
