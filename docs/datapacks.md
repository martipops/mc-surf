# Datapacks and mc-surf

What a datapack can do with mc-surf, without Java. `testdata/datapacks/mcsurf_example` uses all of it (the
self-tests load it into their world).

## Maps

`data/<namespace>/mcsurf/maps/<name>.json`: mc-surf maps (format in docs/maps.md). They show in the map menu as
`<namespace>.<name>` and load with `/surf load <namespace>.<name>`.

## Commands

All need permission level 2 (functions have it).

| Command | What |
|---|---|
| `/surf zone tp <players> start` | To the start zone of the map they're in, where R puts them. Their timer starts when they leave it. |
| `/surf zone tp <players> checkpoint <n>` | To checkpoint n. Their run stops (a teleport mustn't make a time). |
| `/surf zone tp <players> end` | To the end zone. Their run stops. |
| `/surf run start <players>` | The same as `zone tp ... start`. |
| `/surf run stop <players>` | Ends their run without a time; it starts again from the start zone. |
| `/surf mode surf\|bhop\|vanilla <players>` | Their movement (zone teleports switch to surf first: brushes only collide in it). |
| `/surf load <map>` | Loads a map in the dimension (run it `as` a player: the map is placed at them the first time). |

## Finishes

When a player finishes a run, before anything else reacts:

| Score | Value |
|---|---|
| `mcsurf.time` | This run, milliseconds. |
| `mcsurf.best` | Their best on this board (map or its bonus, style, physics), milliseconds, this run counted. |
| `mcsurf.rank` | Their rank on that board, 1 = the record; 0 when this finish ranks nowhere. |
| `mcsurf.finishes` | Runs they've finished on this server, any map. |

The objectives are made the first time they're needed (dummy, so nothing else changes them). `mcsurf.best` is set
only for a finish that ranks on a board. A finish that ranks nowhere sets `mcsurf.rank` to 0, so the last finish's
rank never shows for this one. That covers a map with no board and a board the server couldn't save (the player is
told their time wasn't saved). Test `execute if score @s mcsurf.rank matches 1..` before printing a rank.

Then the function tag `#mcsurf:finish` runs, as the player, at their position:
`data/mcsurf/tags/function/finish.json` with `{"values": ["yourpack:your_function"]}`. For example:

```mcfunction
# yourpack:your_function
execute if score @s mcsurf.time matches ..60000 run give @s minecraft:diamond
tellraw @s [{"text":"Time: "},{"score":{"name":"@s","objective":"mcsurf.time"}},{"text":" ms"}]
```

Times are measured by the player's client in physics steps (see physics.md), like every time on the boards.
