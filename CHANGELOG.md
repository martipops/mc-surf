# Changelog

Notable changes per release. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow [semantic versioning](https://semver.org/), and before 1.0 any release may change saved data (each says so). The release workflow copies a version's section into its GitHub release, so keep each bullet on one line.

## [Unreleased]

## [0.2.0] - alpha

Second alpha. Build a course, save it as a map, and share it; race your own ghost; and see every surf item in its own art.

**Upgrading:** client and server must both run 0.2.0 (the network protocol changed, and a mismatched join is refused). Your 0.1.0 worlds, maps and replays carry over, and so do best times on imported and datapack maps. A course you built in 0.1.0 starts a fresh board, because built courses are now ranked by their layout. Saved data written by 0.2.0 (saved maps, boards, zones, and ramps that use the new arcs) can't be read by 0.1.0, so back up a world before trying it.

### Added
- Saved maps: `/surf map save` (or the save dialog) turns what you built into a map draft; `/surf map publish`, `/surf map remove` and `/surf map trust` put it in the server's maps folder, take it out or accept a hand-copied one. Drafts have quotas per player. Who may save a draft is a server rule (`saveDrafts=`, the `mapsaver` role); publishing needs an admin or the `publisher` role, and only an admin can trust a copied map.
- A saved map loads as its own course: its runs collide only with its own ramps, ignore anyone else's start zones, and are checked against the map as it was when the run started. Its scale, physics and styles hold for every run on it. Runs on saved maps are practice for now (the HUD says so); ranked saved maps come later.
- Ghost races: every player races their own ghost, which only they see. R restarts the race from the start zone, also on maps built from blocks.
- The section screen: on a drawn point, the Ramp tab's Section row opens a grid editor for its cross-section. Start from a circle, box, drop or V, move, add and remove corners with snapping and mirroring, open or close the ends, and see each face coloured by what it is to a surfer (surf, floor, wall or ceiling). An edit the section rules would refuse says why and keeps the last good shape.
- 3-point arcs, and arcs set by how far they turn, with an Auto default; a run of auto arcs settles together.
- New art for every surf item and block, in one colour language.
- Keys for each movement mode (Surf, Bhop, Vanilla, Creative/Build), unbound until you set them in Controls. V still cycles the modes.
- Switching to Creative/Build in the middle of a run pauses it where you are: fly and build, then B (or the run's mode key) carries on from exactly that spot, speed and time. A run you built during still finishes but isn't ranked, and run history files it as practice.
- The mod icon shows in the Mods screen on NeoForge and Fabric.

### Changed
- A course you build has its own leaderboard, tied to its layout: rebuilding or extending it starts a new board, and times on a course built next to a loaded map no longer count for the map.
- Quieter chat (the `quietChat` setting, on by default): others' finishes show only when they're a map or bonus record, server rules are told once a session, "Replay saved" once a server run, and Ramp Tool echoes go to the action bar. Errors, refusals and command replies stay in chat.
- The run HUD sits above the action bar, with hints under it.
- A Start, Finish or reset zone on a track belongs to that track: builder edits keep to its zones, and placing a map's zones never touches another track's.
- Map signs only replace grass, water, snow and other replaceable blocks, never a solid world block. What stood there comes back when the map is removed, even after a crash, and a block a player placed is left alone.

### Fixed
- Placing a Start or Finish zone no longer moves the one already there (for example the main route's, when you meant to start a bonus).
- A run can't start in one course's start zone and finish in another's.
- Auto ghosts arm only at the main course's start, not at a bonus start.
- A personal best is ranked only once it's saved, so a failed save can't announce a place and then lose it.
- A run stops counting when surf movement lets go mid-run (spectator, a vehicle, death and respawn, a dimension change), so a detour can no longer finish or rank a run.
- Placing a map is all or nothing: a placement that fails or is refused leaves the world and the saved map as they were.
- Surf scaffold placed in the air goes through the same checks as placing a block (protected areas, entities in the way, world bounds), on both loaders.
- Old best times never move onto a practice course, and a restart keeps every map's group number taken, so two maps can't share one.

### Known issues
- Times on saved maps aren't ranked yet.
- No NeoForge build for 26.4 yet (it waits on a stable NeoForge for 26.4).

## [0.1.0] - alpha

First public alpha.

### Added
- Surf and bhop movement modes, Source physics at 66.67 tick (configurable), presets for CS:S, Momentum-style and KSF-style physics; rampbug fixes on by default, CS:S behaviour as an option with its own boards.
- CS:S map import (BSP 19-21 and 25): ramps, walls, floors, props, teleports, boosters, displacements, timer zones from `mod_zone_*` triggers or Momentum zone files; real textures from a local CS:S install.
- Ramp builder: line, arc and spline nodes placed in the air or on blocks, bends, banking, tubes, half-pipes, quarter-pipes and drawn cross-sections; start, checkpoint, finish and reset zones; surf scaffold; survival recipes.
- Timer with splits, per-map leaderboards per style, ghosts of your best run and the map record, run history with a replay viewer, and practice tools (pause, fly and build, checkpoints).
- Tutorial course, mc-surf JSON maps and datapack maps, a small API for map makers.
- Dedicated server support: rules, roles, admin commands, run verification.
- Minecraft 26.1.2 (NeoForge, Fabric), 26.3 (NeoForge, Fabric), 26.4 (Fabric).

[Unreleased]: https://github.com/martipops/mc-surf/compare/v0.2.0...HEAD
[0.2.0]: https://github.com/martipops/mc-surf/releases/tag/v0.2.0
[0.1.0]: https://github.com/martipops/mc-surf/releases/tag/v0.1.0
