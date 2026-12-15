<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/banner-dark.png">
  <source media="(prefers-color-scheme: light)" srcset="docs/assets/banner-light.png">
  <img alt="mc-surf" src="docs/assets/banner-dark.png" width="820">
</picture>

<p>
  <a href="https://github.com/martipops/mc-surf/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/martipops/mc-surf/ci.yml?branch=main&label=CI"></a>
  <a href="https://github.com/martipops/mc-surf/releases"><img alt="Release" src="https://img.shields.io/github/v/release/martipops/mc-surf?include_prereleases&label=release"></a>
  <img alt="Status: alpha" src="https://img.shields.io/badge/status-alpha-f0a020">
  <img alt="Minecraft 26.1.2 to 26.4" src="https://img.shields.io/badge/Minecraft-26.1.2%20%E2%80%93%2026.4-5fa83a">
  <img alt="NeoForge and Fabric" src="https://img.shields.io/badge/loaders-NeoForge%20%C2%B7%20Fabric-2a3a5c">
  <a href="LICENSE"><img alt="License: GPL-3.0-only" src="https://img.shields.io/badge/license-GPL--3.0--only-blue"></a>
  <!-- Modrinth, once the project exists:
  <a href="https://modrinth.com/mod/mc-surf"><img alt="Modrinth" src="https://img.shields.io/modrinth/dt/mc-surf?label=Modrinth"></a>
  -->
</p>

<p>
  <a href="#install">Install</a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#keys">Keys</a> ·
  <a href="docs/import-maps.md">Your own CS:S maps</a> ·
  <a href="docs/building.md">Building ramps</a> ·
  <a href="docs/server.md">Servers</a> ·
  <a href="docs/faq.md">FAQ</a>
</p>

</div>

mc-surf brings Counter-Strike: Source surf and bunny-hop movement into Minecraft. The movement runs at Source's tick
rate with Source's numbers (air acceleration, friction, ramp clipping, stamina) and was checked tick by tick against
a real CS:S server. Load a CS:S map you have, build your own ramps with blocks, and race your friends' times.

> [!WARNING]
> **Alpha.** It works and people surf on it, but expect bugs, rough edges and changes between versions. Saved
> worlds and times may not carry over between alpha builds. Players should run the same mc-surf version as the
> server (a client with a different network protocol is turned away).

<p align="center">
  <img src="https://github.com/user-attachments/assets/d892c6b1-1753-4ab4-87bf-194f7ba576e6" width="80%" alt="Surfing a course built with the ramp builder">
  <br><sub>Surfing a course built with the ramp builder. <a href="#gallery">The full run and more pictures</a></sub>
</p>

## Features

- **Source movement.** Surf and bhop modes at CS:S's 66.67 tick (or any rate you set), presets for CS:S,
  Momentum-style and KSF-style physics, and a vanilla mode one key away. Movement is an engine-free Java library (`core/`) with its physics
  written up in [docs/physics.md](docs/physics.md).
- **Rampbug fixes**, on by default (a server can turn CS:S behaviour back on; those runs get their own board).
- **Your own CS:S maps.** Drop a `.bsp` from your CS:S install into the maps folder and load it: ramps, walls,
  floors, map teleports, timer zones and boosters come in. No maps are included; see
  [docs/import-maps.md](docs/import-maps.md).
- **A ramp builder.** Place line, arc and spline ramp nodes (in the air too), link them, and ramps form between
  them: curved ramps, banked turns, tubes and half-pipes. Craftable in survival. See [docs/building.md](docs/building.md).
- **Timer and leaderboards.** Start, checkpoint and end zones, splits against your best, per-map boards per style
  (sideways, half-sideways, W-only, A/D-only, backwards).
- **Ghosts and replays.** Your best run and the map record race you from the start zone. Every attempt is saved
  locally, with a replay viewer that flags rampbugs.
- **Practice tools.** Pause in place, fly off to build, resume at the same speed; checkpoints with `/saveloc`
  style keys.
- **Multiplayer.** Dedicated servers with roles, rules and admin commands ([docs/server.md](docs/server.md)).
- **Map makers.** mc-surf's own JSON map format, datapack maps and a small API
  ([docs/maps.md](docs/maps.md), [docs/datapacks.md](docs/datapacks.md), [docs/api.md](docs/api.md)).

## Gallery

The full run from the clip above:

https://github.com/user-attachments/assets/011f970a-d1b8-4f80-b863-1d81e6fb036b

<table>
  <tr>
    <td width="50%"><img src="https://github.com/user-attachments/assets/48871f48-feaf-4036-b51a-4755c2303b9d" width="100%" alt="Surfing a ramp"><br><sub>Surfing a ramp</sub></td>
    <td width="50%"><img src="https://github.com/user-attachments/assets/01a3e015-d2c6-4c2a-b6c6-349566b56628" width="100%" alt="A curving ramp ahead"><br><sub>A curving ramp ahead</sub></td>
  </tr>
  <tr>
    <td colspan="2"><img src="https://github.com/user-attachments/assets/71cbaf53-fa4a-40e7-b674-37dcb79a7eb8" width="100%" alt="surf_utopia by Panzer, imported from CS:S, with a replay ghost"><br><sub>surf_utopia by Panzer</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="https://github.com/user-attachments/assets/84083ca9-96bb-4e3d-b030-20f2e4e84491" width="100%" alt="A course built in a vanilla world"><br><sub>A course built in a vanilla world</sub></td>
    <td width="50%"><img src="https://github.com/user-attachments/assets/88589623-6dfa-4d26-abdb-5834488e160a" width="100%" alt="The ramp builder: nodes with the Ramp Tool"><br><sub>The ramp builder: nodes with the Ramp Tool</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="https://github.com/user-attachments/assets/13590dc9-dc7a-4aab-9231-3dab18b7f0d9" width="100%" alt="A node's settings"><br><sub>A node's settings (N)</sub></td>
    <td width="50%"><img src="https://github.com/user-attachments/assets/322cc34f-80d3-45cb-8b41-916918910d09" width="100%" alt="A tube and a half-pipe"><br><sub>A tube and a half-pipe</sub></td>
  </tr>
  <tr>
    <td colspan="2"><img src="https://github.com/user-attachments/assets/8d1848db-8e9f-4185-a8d8-d587eb13b50a" width="100%" alt="The built-in tutorial, racing your PB ghost"><br><sub>The built-in tutorial, racing your PB ghost</sub></td>
  </tr>
</table>

## Supported versions

| Minecraft | NeoForge | Fabric |
|---|:---:|:---:|
| 26.4 | (not yet) | ✓ |
| 26.3 | ✓ | ✓ |
| 26.1.2 | ✓ | ✓ |

Java 25. Fabric needs [Fabric API](https://modrinth.com/mod/fabric-api); [Mod Menu](https://modrinth.com/mod/modmenu)
is optional (it adds a Configure button). Tested with Sodium, Iris and shaders: [docs/compatibility.md](docs/compatibility.md).

## Install

1. Install NeoForge or Fabric (with Fabric API) for your Minecraft version.
2. Download the jar that matches **both** from [Releases](https://github.com/martipops/mc-surf/releases), named
   `mc-surf-<version>+<minecraft>-<loader>.jar`.
3. Put it in the `mods/` folder of your game (and of the server, for multiplayer).

More detail, building from source and server setup: [docs/install.md](docs/install.md).

## Quick start

1. Join a world in creative and press **V** until the mode above your hotbar says **Surf**.
2. Press **M** for the map menu and load **surf_tutorial**, a short course with signs that teach the basics.
3. On a ramp, hold the strafe key that pushes you **into** the ramp (A or D), steer with the mouse, and don't
   hold W in the air. **R** puts you back at the start.
4. Got CS:S? Copy a surf map's `.bsp` into `mcsurf/maps/` in your game folder and it shows up in the map menu
   ([docs/import-maps.md](docs/import-maps.md)).
5. To build: take a Line Ramp Node from the creative tab (end of Functional Blocks), right-click twice, and a ramp
   forms between the two points ([docs/building.md](docs/building.md)).

`/surf help` lists every command you may use.

## Keys

Defaults; change them in Options > Controls > Surf.

| Key | What |
|---|---|
| V | Movement mode: vanilla, surf, bhop |
| R | Back to the start |
| M | Map menu |
| K | Practice: save a checkpoint |
| [ / ] | Practice: previous / next checkpoint |
| B | Pause in place, and resume (practice, or a run paused to build) |
| O | Practice: fly off and build while paused |
| H | Run history and replay viewer |
| N | Settings of the ramp node you look at |
| U | Builder quick menu |
| Z / Y | Builder undo / redo (while holding a builder item) |
| (unbound) | Straight to a mode: Surf, Bhop, Vanilla, or Creative/Build (pauses a run where you are) |
| (unbound) | Show the leaderboard while held; go to the current checkpoint |

## FAQ

**Does it come with surf maps?** No. CS:S maps belong to their authors, so mc-surf ships only its own tutorial
course. Load maps from your own CS:S install, or build your own. See [docs/import-maps.md](docs/import-maps.md).

**Do I need CS:S?** No, not to surf or build. With CS:S installed, imported maps show their real textures (read
from your game files on your computer, never copied or uploaded); without it they use flat colours.

**Does it feel like CS:S?** That's the point: the same constants, tick rate and ramp maths, checked against a real
CS:S server (results in [docs/physics.md](docs/physics.md#19-validation-against-real-css-ground-truth)).

**Can I join a server with a different mc-surf version?** Only if both speak the same network protocol; the
server turns other clients away. Use the server's version to be safe.

More in [docs/faq.md](docs/faq.md).

## Documentation

| For | Read |
|---|---|
| Players | [Install](docs/install.md) · [Your own CS:S maps](docs/import-maps.md) · [Building ramps](docs/building.md) · [FAQ](docs/faq.md) |
| Server owners | [Running a server](docs/server.md) · [Compatibility](docs/compatibility.md) |
| Map makers | [Map format](docs/maps.md) · [Datapacks](docs/datapacks.md) · [API](docs/api.md) · [Ramp generators](docs/generators.md) |
| Developers | [Physics](docs/physics.md) · [Porting the engine](docs/porting.md) · [Replays](docs/replays.md) · [Contributing](CONTRIBUTING.md) |

## Contributing

Bug reports, map import problems and pull requests are welcome; read [CONTRIBUTING.md](CONTRIBUTING.md) first.
Security issues: [SECURITY.md](SECURITY.md).

## License

Copyright (C) 2026 martipops. mc-surf is free software under the GNU General Public License, version 3 only
(GPL-3.0-only, see [LICENSE](LICENSE)): you may use, share and change it, and anything you distribute that's built
from it must be under the same license, with its source. mc-surf is not affiliated with Valve, Mojang, Microsoft or Momentum Mod. Counter-Strike:
Source and its maps belong to their owners and authors; none of them are included here.

<img width="1920" height="1080" alt="utopia" src="https://github.com/user-attachments/assets/745c5289-52ca-4cc5-8128-9af02611a0c9" />
<img width="3072" height="1728" alt="tutorial" src="https://github.com/user-attachments/assets/c3371fcf-16c3-4b86-ac9f-b733ffe69f1d" />
<img width="1920" height="1080" alt="surf" src="https://github.com/user-attachments/assets/1ef48b53-658f-454f-b2d2-98d2ea33d629" />
<img width="3072" height="1728" alt="settings" src="https://github.com/user-attachments/assets/874b665d-5df7-4eda-8d24-d5e97d8bc4e2" />
<img width="3072" height="1728" alt="pipes" src="https://github.com/user-attachments/assets/f1193299-82a7-45b4-bb75-61b6e038a49c" />
<img width="1920" height="1080" alt="curve" src="https://github.com/user-attachments/assets/21616270-1704-4e55-acc8-de856ba53d20" />
<img width="1920" height="1080" alt="course" src="https://github.com/user-attachments/assets/44353939-c95f-484a-9409-608419eedd72" />


https://github.com/user-attachments/assets/6de6ead4-a088-4d5e-9a7d-5cb6fe0213ea

<img width="720" height="405" alt="clip" src="https://github.com/user-attachments/assets/4cd1f0df-5ea8-48d9-8a23-569b931241fe" />
<img width="3072" height="1728" alt="builder" src="https://github.com/user-attachments/assets/6b54e83d-da8f-4038-9bc0-74e7c5a51219" />

