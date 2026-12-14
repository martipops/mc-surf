# Running a dedicated mc-surf server

How to set up a dedicated server for friends or the public: install, config, who may do what, admin commands,
backups, upgrades, and what 10 to 20 surfers cost.

## Install

1. Pick a Minecraft version and loader. mc-surf builds for 26.1.2 (NeoForge and Fabric), 26.3 (NeoForge and Fabric)
   and 26.4 (Fabric). Fabric needs Fabric API on the server too.
2. Java 25.
3. Build the jars with `./gradlew build`, or take them from a release. Each node's jar is in
   `versions/<version>-<loader>/build/libs/`. Put it in the server's `mods/` folder.
4. **Clients need the same mc-surf** (the same protocol, `SurfMod.PROTOCOL`). NeoForge refuses a client with another
   one when it joins, and so does Fabric.
5. Start the server once. It writes `mcsurf/rules.properties`, with every setting blank.

Map files (`.bsp`, or mc-surf `.json`) go in `<server>/mcsurf/maps/`, or come in a datapack (docs/maps.md).

## Where things are kept

| Path | What |
|---|---|
| `<server>/mcsurf/rules.properties` | the rules: physics, styles, who builds and loads maps, run checks, the load test |
| `<server>/mcsurf/roles.txt` | builders and map loaders (written by `/surf role`) |
| `<server>/mcsurf/maps/` | map files |
| `<server>/mcsurf/times/<course>.times` | boards: one per course, plus `~bonusN` and `@<physics>` ones |
| `<server>/mcsurf/replays/runs/<course>/<uuid>.mcsr` | each player's best run on a course (ghosts, verification) |
| `<world>/mcsurf/` | per dimension: brushes, zones, the loaded map and its placement, the ramp graph (`.graph.json`), builder defaults |

**Backups:** stop the server, or run `/save-all`, then copy the world folder and `<server>/mcsurf/`. Those two are
everything mc-surf keeps. Each file is written as `.partial` and then moved into place, so a crash leaves the old file
whole.

## Rules (`mcsurf/rules.properties`)

The file explains every setting. Run `/surf rules reload` after editing it, and `/surf rules` to see what's in force.

| Setting | Values | Blank means |
|---|---|---|
| `preset`, `tickRate`, `surfAirAccelerate`, `bhopAirAccelerate`, `gravity`, `maxVelocity`, `autoBhop` | physics everyone surfs with | players choose (times then go on boards per physics) |
| `styles` | `normal, sw, hsw, w, ad, bw` | all |
| `loadMaps` | `ops`, `everyone`, `listed` | ops |
| `build` | `ops`, `everyone`, `listed` | everyone |
| `survival` | `true`, `false` (surf in survival and adventure) | true |
| `checkRuns` | `true`, `false` (the server's finish and replay checks) | true |
| `loadTest` | `true`, `false` (admins may run the bot load test; off and reloaded, a running test stops) | false |

The rules fail closed. If any line has a problem (a bad value, a missing `=`, a misspelt key), the gates don't
move: who builds, who loads maps and the load test stay as they were on a reload. When the server starts, only ops
build and load maps and the load test is off. The rest of the file applies, and the problems are logged and shown on
reload. The same goes for a file that can't be read. Blank values in a file with no problems mean the defaults.

## Who may do what

- **Admins** are ops with op level 2 or higher (`/op <name>`). They run every command here.
- **Builders** place, tune and remove ramp points and zones. With `build=everyone` that's anyone. With `build=ops`
  it's only admins. With `build=listed` it's admins and the builders in roles.txt. Anyone else is told so, and zone
  blocks don't break for them, not even with creative's instant break. Zone blocks also survive explosions and
  pistons, so only a builder or a command removes a zone.
- **Map loaders** use `/surf load`, `/surf place` and the map menu, on the same three choices (`loadMaps=`).
- `/surf role list`, `/surf role add builder|maploader <player>` (the player must be online), and
  `/surf role remove builder|maploader <name>`. A change takes effect at once and is saved straight away. If
  roles.txt can't be written, a new role isn't given. A removal still holds until the server restarts, and you're
  told to fix the file.
- Permission plugins (LuckPerms and the loaders' permission APIs) aren't read yet. Give such a group op level 2 for
  admins, or put its players on the lists.

## Admin commands

| Command | Does |
|---|---|
| `/surf admin info` | per dimension: players, who's surfing, the loaded map, brushes, the ramp budget used and any ramps held back; then the tick time and the rules |
| `/surf admin courses` | every board and its times per style |
| `/surf admin times remove <board> <player> [style]` | takes the player's time off (all styles, or one). The board is saved first: if that fails, nothing changes. Their kept runs then move aside as `<uuid>.mcsr.removed-<time>`, and any run that couldn't be moved is named |
| `/surf admin times clear <board>` | clears a board; run it twice within 30 s. The old file is kept as `.cleared-<time>` |
| `/surf admin map unload` | takes the loaded map out of this dimension. Its times and runs stay |
| `/surf rules`, `/surf rules reload` | the rules in force, and reading the file again |
| `/surf loadtest start <bots> [seconds]`, `/surf loadtest stop` | the bot load test (with `loadTest=true`, a test server only) |

## What many surfers cost (the load test)

`/surf loadtest start <bots> [seconds]` joins bot surfers. They are real players on an in-memory connection, so
vanilla sends them to everyone like anyone else. Each one replays a saved run of the course here through the server's
movement handler, so the server follows its run (RunCheck). At the end zone it sends its finish and recording, so the
server re-simulates it (RunVerify) as it does every player's. Bot times never go on a board. Every 5 s, and at the
end, the server reports the mean and worst tick time, verify times, finishes, and packets a second (to each bot, and
to each real player). With `-Dmcsurf.perf=true` it also reports mc-surf's payload bytes a second to each player.

`scripts/play.sh loadtest-26.3` runs it on the dev server. It does the multiplayer self-test first, which saves a run
to replay, then 10 bots for 30 s and 20 bots for 30 s, and checks that the mean tick time stays under 50 ms and that
no bot's finish was refused.

Measured on the dev machine (Ryzen 7 3700X), 26.3 Fabric, 2026-12-14. The bots replayed the self-test's 2.9 s run
on its test ramp (a surf_beginner map loaded too), plus one real player:

| Bots | Tick, mean / worst | Verify a run, mean / worst | Finishes | Packets a second to each bot / to the real player | mc-surf payload bytes a second each |
|---|---|---|---|---|---|
| 10 | 4.7 / 9.4 ms | 0.6 / 2.0 ms | 80, all verified | 559 / 673 | 17 |
| 20 | 5.1 / 12.6 ms | 0.4 / 5.6 ms | 160, all verified | 1021 / 1248 | 18 |

The worst tick varies from run to run with whatever else the machine does: a later 10-bot run had one 196 ms tick,
most likely a garbage collection, with the mean about the same. 10 bots joined in 88 ms and 20 in 109 ms (timed on their own; the tick times start 2 s after). A tick has 50 ms, so
20 surfers use about a tenth of it.

Packets grow with the square of the players: each player gets every other one's movement, about 50 packets a
second each. That's vanilla's entity tracking, not mc-surf's. mc-surf's own payloads stay at a few bytes a second
outside joins and loads. At 20 players a client takes about 1,250 packets a second, which is fine on a LAN or decent
broadband.

Limits: packets to bots aren't encoded, so encoding only costs on the real players' connections. Bots move by their
recordings and run no physics of their own, and a real client's physics runs on the client anyway. A short test
course is cheaper to check than a long map: verify time grows with run length.

## Upgrading

Stop the server, back up as above, and swap the jar. Clients update to the same version. When a release changes
the movement code, the boards set with the old code move aside on start (`<course>@m<N>.times`) and new boards
begin. The old ones are kept.

## Known limits

- No map rotation or vote yet: an admin loads maps (`/surf load`, `/surf place`).
- Permission plugins aren't read (see above).
- `/surf role add` needs the player online. Remove takes the name as last seen.
