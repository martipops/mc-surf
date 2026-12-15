# Run history, replay viewer and practice: the plan

The ask (12-14): rampbugs are hard to reproduce, so save the last runs automatically, so that anyone can see
exactly what went wrong and where. Also a pause/checkpoint system that helps building:
freeze in the air with a key, fly off and build, save checkpoints, and resume.

Mockups: `docs/mockups/practice-paused-hud.png`, `practice-history-screen.png`, `practice-replay-viewer.png`.

## Decisions

1. **History lives on the client.** The client runs the physics, so it has the full state every step: velocity,
   contact plane, duck, the rampbug marks. Saving there works the same in single player, on any server and with
   rules on, and nothing new crosses the network. The server's PB recordings, run verification and leaderboard
   don't change.
2. **Every attempt is saved**, as `.mcsr` format version 2, in `<game dir>/mcsurf/history/<course>/`. A file is
   named `<yyyyMMdd-HHmmss>-<result>.mcsr`, and the result is `finished`, `abandoned`, `practice` or `free`.
   - An attempt starts when the timer starts, with 1 s of run-up before it, as the PB recording has. It ends at the
     finish, or when it's dropped: back into the start, R, mode off, a teleport, a style or physics change, or
     leaving the world.
   - With no timer zones (free surfing, or building in the builder) it's a `free` attempt from entering a mode
     until one of those ends. Practice (after a pause or a tele) records as `practice`, split at each tele and
     resume.
   - An attempt shorter than 1 s, or one that hardly moved (under 2 blocks), isn't saved.
   - An attempt longer than 15 min keeps its last 15 min (a ring buffer).
   - The course is the server's course name when it sent a board, otherwise `free-<dimension>`.
   - Files are written on a background thread, as `.partial` and then renamed.
3. **Pruning:** the newest `historyKeep` per course (default 50, set in the config screen and with
   `/surfc history keep <n>`, 0 turns history off). **Keep** (K in the viewer, the history screen's button, or
   `/surfc history keep-last`) moves a file to `history/<course>/kept/`, which is never pruned.
4. **Format v2** is v1 with three additions. Version 1 files (the server's PBs) still read, and the server keeps
   writing v1.
   - The header adds `space`: 0 means the map's Source units (as in v1); 1 means Minecraft world units, which
     history files use. It also adds the blocks per unit, the result, the course, and a frame-extras flag.
   - Each frame adds velocity (3 × f32), on-ground and duck state, `marks` (i32, `core/Marks`), and the contact
     normals touched in that step (u8 count, then 3 × f32 each).
   - In history, x, y and z are world units with y up, and yaw and pitch are Minecraft degrees, so a position is
     `pos × blocksPerUnit` blocks in the world.
5. **Marks.** `core/Marks` holds the bits of a per-step `MoveState.marks`, which Tick.step clears:
   - RAMPBUG_FIX: the existing unbug counter went up this step.
   - SPEED_LOSS: horizontal speed fell by over 30% and over 200 u/s in one airborne step.
   - DETECTOR (4) and the cause bits from 8 up belong to the in-game rampbug detector (agreed 12-14).
   - TELEPORT, PAUSE_RESUME: these say where the trace jumps.
6. **Replay viewer**, a screen that doesn't pause the game.
   - The world stays live, the movement freezes, and the camera comes loose. A Camera mixin places it, so the
     player never moves and no flying permission is needed.
   - Controls: Space plays and pauses, ←/→ step one tick, Shift steps a second, keys 1-5 set the speed (0.1× to
     4×), clicking the timeline scrubs, and N/P jump to the next or previous flagged step.
   - F switches between the free camera (WASD, E up, Q down, Ctrl faster, right-drag to look) and following the
     run.
   - Drawn: the hull, the path coloured by speed, velocity (green), wish direction (yellow), contact normals
     (red), flags (orange), and a speed graph on the timeline.
   - A readout shows the tick, the time, speed before and after, keys, yaw and pitch, the normal and the flag.
7. **History screen** (H, or `/surfc history`): the course's attempts, newest first, with filters for all,
   flagged, finished and kept. The selected attempt's flags are listed. Buttons: Watch, Keep, Copy file path.
8. **For agents:** `scripts/mcsr.py` uses only the Python standard library.
   - `info` gives a file's header and flags.
   - `events` lists the flagged ticks.
   - `around <file> --event k|--tick t [--window n]` prints one line per tick with pos, vel, speed, keys,
     yaw/pitch, ground, normals and marks.
   - `list <dir>` gives a table of a history folder.
   Anyone can debug a rampbug from the file and the text alone.
9. **Practice.**
   - **Pause (B)** freezes position, velocity and view in the air; the physics doesn't step while paused.
   - **B again** resumes from exactly the frozen state.
   - **Save checkpoint (K)** is `/saveloc` (the same list). **[** and **]** go to the previous and next checkpoint,
     and `/tele` still works.
   - **O while paused** is build mode: Minecraft's own flight, in creative or wherever the player may fly. Without
     that, it switches to `/gamemode creative` when the player may use the command, and back again on resume.
     Resume puts the player back at the frozen spot with the frozen velocity.
   - All of these mark the run as practice: the timer is off until R, so it can't reach the leaderboard. The
     server's run verification stays as it is (a paused run wouldn't re-simulate either).
   - **Creative/Build mid-run** (its mode key, or switching to creative any other way: a command, F3+N, the
     server) pauses the *run* instead (`ClientPhysics.buildPause`). The player stops dead at that spot and flies
     from there, and the run is held: the position, velocity, view, timer and recording freeze as they are, and
     nothing steps. B, or the run's own mode key, goes on from exactly the frozen state and timer. R drops the run
     (back to the start), as does another mode. A run you built during still times and finishes, but its finish is
     never sent: no board, no PB recording, shown as "not ranked (built during)". The map may have changed under
     it, and the server's clock saw the pause anyway. Not mid-run, the key is a practice pause plus build mode; in
     vanilla movement, it's creative.
   - Where flight needs creative, build mode asks for it and the player stays held at the paused spot until the
     server grants it: nobody falls. Refused or unanswered for 3 s (`CREATIVE_WAIT_SECONDS`), it stays paused,
     and B goes on as before. Game modes asked for here are told apart from someone else's switch, so a creative
     that lands after B is undone, not taken for a new pause. A server mode change, a new player object (a
     dimension change, a respawn) or anything that resets the timer (a style or physics change, a saved location,
     the replay viewer) drops the hold: what's left is at most a practice pause.
10. **Keys** are rebindable (Controls → Surf). Defaults: B pause, K checkpoint, [ and ] cycle, O build, H history.
    V cycles the movement modes; Mode: Surf, Mode: Bhop, Mode: Vanilla and Mode: Creative/Build each pick one, and
    are unbound until set. A mode's own key while in it changes nothing (the run keeps going), or goes on from a pause.
    None of these are vanilla bindings (P would clash with Social Interactions). The old saveloc key becomes K, and the old tele key (go to the current
    checkpoint) stays unbound.

## Build order (each step its own commits, self-tests green)

1. Format v2, `core/Marks`, the attempt recorder, and history storage and pruning, with core unit tests (v1 still
   reads, v2 round-trips, segmentation, pruning), plus `scripts/mcsr.py` and its self-check.
2. Practice: pause and resume, checkpoint cycling, build mode, the paused HUD, and the keys.
3. The history screen and the replay viewer (screen, Camera mixin, vectors and graph).
4. Self-test legs:
   - history: the timed push is saved as `finished` with extras and marks readable, and pruning keeps N.
   - viewer: opens on that file, steps and jumps, and the camera is placed.
   - pause: position and velocity stay exactly the same over 20 ticks, resume restores them, and the timer is off.
   - checkpoints: cycling lands on each saved state.
   Then RESULT entries, play.sh SELFTEST_PASS, a playtest checklist and `/surf help`.

## Not now

- Uploading history to the server, or sharing runs between players.
- Rendering other players' attempts.
- Editing a run (TAS).
- Replaying a history run's inputs through the engine to check parity. The data is there.

## Known limits

These are known and accepted for now, from the review of the replay tools.

- **R in build mode doesn't end practice.** After R, practice ends when the server says its reset is done
  (RunControl RESET_DONE): the client starts over from where the server put the player, standing still, however
  near. While building, that's ignored, so practice stays on until an R after leaving build mode.
- **The placement check is a heuristic.** Compare and race refuse runs whose starts are over 16 blocks apart. A
  course moved a few blocks, or turned about its start, still passes. Where the two placements' paths cross, a frame
  can match the other run's line.
- **Upload memory is bounded per upload, not overall.** Each run upload is capped at an hour of steps, unfinished
  uploads are dropped after 30 s, unclaimed recordings after 10 s, and at most 8 decodes wait at once. Partial uploads
  and recordings waiting for a busy server thread still grow with the number of players uploading at the same time.
  Re-simulating a run (RunVerify) and saving a PB still run on the server thread. Each costs about one run's length of
  steps.
