# Dedicated-server readiness (plan)

Roadmap phase 7. The aim is a dedicated server that a few admins can run for many players. Builders and map loaders
are chosen by the admins, and we know what 10 to 20 surfers cost. Existing pieces are reused:
`<server>/mcsurf/rules.properties` (core/Rules), RunCheck, RunVerify and the boards.

## 1. Who may do what (roles)

| Role | May | Default |
|---|---|---|
| admin | everything below, plus course and map management, roles, the load test | ops (game masters, level 2) |
| builder | place, tune and remove ramp points and zone blocks, use `/surf gen` and the zone commands | `build=` in rules.properties: `everyone` (today's behaviour, the default), `ops`, or `listed` (admins and the builders list) |
| map loader | `/surf load`, `/surf place`, the map menu | `loadMaps=`: `ops` (default), `everyone`, or `listed` (admins and the map loaders list) |

- The lists are in `<server>/mcsurf/roles.txt` (a line each: `builder <uuid> <name>`), with the last known names,
  managed in game with `/surf role list`, `add builder|maploader <player>` and `remove builder|maploader <name>`.
  Admins only, and a change takes effect at once.
- The parsing and the decisions go in core (`core/Roles`, RolesTest). The server only asks "may this player build".
- One check in one place: every build entry point asks `ServerRules.mayBuild` (Builder.use and action, NodePanel,
  the zone tool, zone blocks and the zone screen). A refusal says why. `/surf gen` and the zone commands stay
  admins only, as before.
- Later, not now: permission nodes through LuckPerms or the loader permission APIs. The doc says how ops and the
  lists map onto them.

## 2. Course and map management (admins)

`/surf admin ...`, each command answering in one line:
- `courses`: every course with its board size per style and its saved replays.
- `times remove <course> <player> [style]`: takes a time off a board, along with its replay and ghost.
- `times clear <course> [style]`: the whole board. It needs `confirm` within 30 s, and the file is kept as `.cleared`.
- `map unload`: takes the loaded map's brushes and zones away (a datapack or bsp map). The world itself stays.
- `info`: the players surfing, the loaded map, brushes, zones, the ramp budget used, any held ramps, and the tick time.

## 3. Load test with bots (dev server)

`/surf loadtest start <bots> [seconds]` (admins, and only when `loadTest=true` in rules.properties, which is off by
default) and `/surf loadtest stop`.
- **Bots** are real `ServerPlayer`s on an in-memory connection. Vanilla tracks them and sends them to everyone like
  any player. Each one replays a saved recording of the loaded course (a PB `.mcsr`, picked at random, starting at
  a random offset) through the real movement handler (`handleMovePlayer`), so RunCheck follows them. At the end
  zone they send their Finish and recording through the real server handlers, so RunVerify runs. Bot times never
  go on a board.
- **What's measured,** every 5 s and at the end, to the log and the admin:
  - the mean and worst tick time (ms) and the mean and worst verify time;
  - packets and bytes a second sent to each real player (vanilla and mc-surf payloads, NetStats);
  - the bot count, and finishes verified and refused.
- `scripts/play.sh loadtest-26.3` runs it on a fresh 26.3 dev server: the multiplayer self-test (which saves a run),
  then 10 and 20 bots for 30 s each. The client's log is `run/logs/loadtest.log` and the reports are in
  `run/logs/server-loadtest.log`. It checks that the mean tick time stays under 50 ms and that no finish is
  refused. The numbers go in docs/server.md.
- **Limits, written down:** bots skip packet encoding on their own connections (the real client's is measured),
  and bot inputs are their recordings (no client-side physics cost).

## 4. Server install doc

`docs/server.md`: which jar for which loader and version, Java, the folder layout under `<server>/mcsurf/`,
rules.properties and roles.txt, admin commands, backups (what to copy), upgrading (the protocol must match:
client and server jars), the load test numbers, and known limits.

## Order

1. Roles: core, wiring, tests, commands.
2. Admin commands.
3. Bots and the load test, with numbers.
4. docs/server.md.
5. Self-tests on all modes, a review, then merge.
