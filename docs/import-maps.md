# Your own CS:S maps

mc-surf doesn't ship any Counter-Strike: Source maps: they belong to their authors. It loads the ones you have.

## Load a map

1. **Find the `.bsp`.** Maps you've played in CS:S are in its folder, under `cstrike/maps/` (on Steam:
   right-click Counter-Strike: Source > Manage > Browse local files). You can also use maps their authors let you
   download.
2. **Copy it** into `mcsurf/maps/` in your Minecraft game folder. On a server, that's `<server>/mcsurf/maps/`.
3. **Load it.** Press **M** for the map menu and click the map, or type `/surf load <map>` (Tab completes; the
   `.bsp` and capitals don't matter). The map appears around you, with its start where you stand.

**R** takes you back to the start. A map remembers where it went, so loading it again puts it back in the same
spot. `/surf load <map> here` moves it to where you stand. `/surf place <map>` shows an outline first: nudge it,
then `/surf place confirm`.

## What comes in

- **Ramps, walls, floors and ceilings**, in the colours of the map's textures. With CS:S installed on the same
  computer, faces show the real textures. They're read from your game files and the map, kept in memory, and
  never copied, uploaded or sent to other players.
- **Map teleports** (fall off a stage and you're sent back), **boosters** (`trigger_push`) and **sculpted
  ground** (displacements).
- **Timer zones.** Triggers named in the usual surf-timer way (`mod_zone_start`, `mod_zone_end`,
  `mod_zone_checkpoint_N`, `mod_zone_stage_N`, and `mod_zone_bonus_...`) become the start, end, checkpoints,
  stages and bonuses. A map with none gets a start zone around its spawn. You can set zones yourself with
  `/surf zone` (ops).
- **Static props** packed in the map (models used as ramps or decoration).

`/surf import <map>` adds a map without removing the one already loaded. `/surf import <map> 40 all` loads every
solid brush at 40 Source units per block (the default scale).

## Supported files

- CS:S-era maps, BSP version 19 to 21, and version 25 maps (Momentum Mod, Strata Source), compressed lumps
  included.
- A Momentum Mod zone file (`<map>.json` from its `maps/zones/online/` folder) can sit in `mcsurf/maps/zones/`. It
  only matches the build of the map it was made for, so put that map's SHA-1 next to it as `zones/<map>.sha1`
  (`sha1sum <map>.bsp > zones/<map>.sha1`).

Not imported: moving parts that need the map's logic (doors, rotating platforms, trains), filtered triggers whose
filters need the map's own scripting, water and ladders.

## When a map doesn't load right

Open a [map import issue](https://github.com/martipops/mc-surf/issues/new?template=map_import.yml) with the map's
name, where you got it (a link if it's public), what you expected and what you saw. Please don't attach the
`.bsp` unless its author allows sharing it.

## Sharing courses

To share something you can pass around freely, build it with mc-surf's ramp builder ([building.md](building.md))
or write a map in mc-surf's own format ([maps.md](maps.md)). Those can go in a datapack ([datapacks.md](datapacks.md)).
