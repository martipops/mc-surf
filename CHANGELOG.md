# Changelog

Notable changes per release. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions follow [semantic versioning](https://semver.org/), and before 1.0 any release may change saved data (each says so). The release workflow copies a version's section into its GitHub release, so keep each bullet on one line.

## [Unreleased]

### Added
- Keys for each movement mode (Surf, Bhop, Vanilla, Creative/Build), unbound until you set them in Controls. V still cycles the modes.
- Switching to Creative/Build in the middle of a run pauses it where you are: fly and build, then B (or the run's mode key) carries on from exactly that spot, speed and time. A run you built during still finishes but isn't ranked, and run history files it as practice.
- The mod icon shows in the Mods screen on NeoForge and Fabric.

### Changed
- A course you build has its own leaderboard, tied to its layout: rebuilding or extending it starts a new board, and times on a course built next to a loaded map no longer count for the map.

### Fixed
- Placing a Start or Finish zone no longer moves the one already there (for example the main route's, when you meant to start a bonus).
- A run can't start in one course's start zone and finish in another's.
- Auto ghosts arm only at the main course's start, not at a bonus start.
- A personal best is ranked only once it's saved, so a failed save can't announce a place and then lose it.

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

[Unreleased]: https://github.com/martipops/mc-surf/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/martipops/mc-surf/releases/tag/v0.1.0
