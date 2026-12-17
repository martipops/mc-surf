# Ramp generators

Build surf ramps from nodes: a node is a point on a ramp's ridge, and a ramp forms between linked nodes. The graph
lives in `core/gen` (engine-free); the world saves it as `mcsurf/<dimension>.graph.json` and rebuilds the ramps
from it on load. Loading or unloading a map leaves generated ramps alone; `/surf clear` removes them.

## Building with node items

| Item | Recipe | Ramp to the next node |
|---|---|---|
| Line Ramp Node | 4 smooth stone, 4 iron ingots, 1 redstone (shaped, makes 4) | straight |
| Arc Ramp Node | a Line Ramp Node and a copper ingot | a circular arc turning by its Turn (Auto: carrying on from the ramp before it) |
| Spline Ramp Node | a Line Ramp Node and an amethyst shard | a smooth curve through its neighbours |
| 3-point Arc Ramp Node | a Line Ramp Node and a gold ingot | the ramps in and out of it are one circle through it and its two neighbours |

**Arcs by turn.** An arc's Turn is how far its ridge changes direction from one point to the next (degrees,
right or left; 180 is a half circle). **Auto**, what a new Arc Ramp Node starts on, turns just as far as keeps the
ridge's direction from the ramp before it (at a chain's start: into the ramp after it), so a line into an auto
arc has no corner, and a run of auto arcs flows on from one to the next. Saved, a turn is still the arc's bend
(`curvature`, or a segment's `bend`: the bulge over the distance, so turn = 4 atan(2 bend), a bulge to the right
turning left), and Auto is `"auto"`.

**3-point arcs.** Place one between two others: the two ramps through it lie on the one circle through all three
points, so it bends smoothly through the middle one and you choose the curve by where you put the points. With
the three in a line its ramps are straight. At a chain's end (no neighbour on one side) it makes no circle: the
ramp out of it is straight, and one into it keeps the curve of the point before. A link with its own segment
keeps its own curve, unless that curve is 3-point too.

A node item places a point (a node), not a block, so nothing is ever in the way (`docs/builder-plan.md` D1-D3,
D9). Holding one (or the Ramp Tool) shows the build view: points, links with a direction mark, your selected
point, the point under the crosshair and a ghost where the next one goes.

- Right-click a block: a point on it. Right-click at nothing: a point in the air at the build distance (sneak +
  scroll, 2 to 32). Points snap to a half-block grid, or level with the selected point within 0.75 blocks.
- A new point links from your selected point and becomes the selected one (up to 64 blocks, 256 in creative); it
  takes that point's size (8 wide, 5 high by default: 51 degrees, surfable). Corners are mitred. Sneak while
  placing for an unlinked point.
- Right-click a point to select it (carry on or branch from it); sneak + right-click links or unlinks it with
  the selected point.
- Left-click a point removes it and joins its neighbours; sneak + left-click leaves a gap. Survival gets the item
  back; placing uses one up (not in creative).
- Each link is drawn along its real ridge (its curve, bend and pieces) with a handle at the middle. Hold
  right-click on a handle and move: the segment gets its own arc whose middle follows the crosshair (on the
  handle's level when you look down or up steeply, else at the distance you grabbed it). Bends are clamped to
  +-0.5.
- Z / Y undo and redo your own changes (50 steps), refused if the graph changed since your last change. Edits to
  the same point or segment within a second count as one step, so a drag or a run of clicks undoes at once.

Node blocks placed by older builds stay registered so worlds load, but they're invisible with no collision;
removing their point removes them.

## Timing your course: zone items

Four zone items make a built course a timed one. Each places a zone (5 by 5, 4 tall to start with), not a block,
on the block face you aim at or in the air at the build distance (`docs/builder-plan.md` D8):

| Item | Crafted from (shapeless, makes 2) | Zone |
|---|---|---|
| Start Zone (lime top) | 2 smooth stone, redstone, lime dye | the timer starts when you leave it; R brings you back, facing the way you placed it |
| Checkpoint Zone (yellow) | ... yellow dye | a split; numbered in the order you place them |
| Finish Zone (red) | ... red dye | the run ends |
| Reset Zone (purple) | ... purple dye | falling in sends you to a start (place the start first) |

One start and one finish per track, and a zone you place never replaces one: a second Start (or Finish) goes on
the next track with none, Bonus 1 beside a main route, so the route keeps working, and its screen moves it to
another track. Beside a loaded map, zones go on tracks the map doesn't use; the map's zones are never changed, and
a track built there is a built course of its own (its own board), not the map's. Zones you built on a track that a
map loaded later uses time nothing until the map is unloaded (docs/replays.md: whose a track is). Blocks within 16
of each of your zones and ramps (rounded out to whole chunk sections) are part of the course: placing or breaking one
there is a course edit. Removing a start removes the
resets that sent you to it too (Z brings them all back). Build view (any builder item) shows each zone's
marker at its bottom centre and a line for its facing; reset boxes show too. Right-click or N on a marker opens
the zone screen; left-click removes the zone (survival gets the item back). Runs on your course keep times and
PB ghosts like a map. Zones of loaded maps aren't shown or changed.

**The zone screen:** track (main or bonus 1-99) or, for a reset, which track's start it sends you to; a
checkpoint's number (taking a number in use swaps the two); width, depth and height in half blocks (0.5 to 64,
keeping the bottom centre); facing in 45 degree steps or "Face my way"; Remove. A start that moves takes the resets
aimed at it along. A reset's "In a run" picks where falling in sends you while a run is going: the start, or the
last checkpoint you touched (the timer keeps running; with none touched yet, the start).

**Undo:** placing a zone, a change on its screen and removing one are steps on the same Z/Y history as points (a
run of clicks on one zone is one step). Zone undo is refused if someone else changed the zones since your last
zone change.

**R** sends you to the start you last stood in (main or a bonus), facing its way; with no start, the spawn.

**Older worlds:** zone blocks placed before step 5 stay registered, invisible and without collision; their zones
work as before. Removing such a zone (or changing it on the screen) takes its block away.

## Scaffold, the quick menu, survival

**Surf Scaffold** (bamboo + stick, shapeless, makes 4) breaks at once and drops itself: for platforms, start areas
and stairs up to where the ramps are. On a block it places like any block; aimed at the air it goes in the cell at
the build distance (a ghost cube in build view).

**Quick menu (U, rebindable; not G, vanilla's quick actions):** on a point in build view, a ring around the
crosshair, each choice opposite its pair: Bigger/Smaller (width and height times 1.25 or divided by it, so every
angle stays), Bank right/left (5 degrees), Next/Prev block (the palette, colour included), Copy prev (the point
before it in its ramp) / Defaults (your defaults for new ramps), Flip side (mirrored: a one-sided ramp's slope
goes to the other side, bank and bias swap) / Settings (the N screen), Profile (ramp, tube, half-pipe, quarter-pipe
in turn) / Next kind (line, arc, spline). Each click applies at once, clamped to the
point's ranges; a run of clicks of one kind is one undo step. It's a radial menu: hold U, move the mouse toward a
slice (the one it points at lights once past a small dead zone round the middle; the direction picks, not the
label's box) and let go to apply it. A quick tap leaves it open to click instead (anywhere in a slice's wedge).
U again, Esc or a click in the middle closes it.

**Defaults for new ramps:** with a node item in hand and no point under the crosshair, N and U open on your
defaults instead of a point (the same screen and ring, without place, kind or segments). A point that starts a
ramp (nothing selected, or sneak) takes them; one linked on from the selected point copies that point, so a whole
chain keeps one setup. They start as smooth stone, 8 x 5, smooth joints; they're per player and per world, saved
in `<world>/mcsurf/builder-defaults/<player uuid>.json` (a one-point graph), so they last through restarts. The HUD's last line says what the next point gets. On a point's Ramp tab, Defaults: "Use them" or
"Set from this".

**Scale:** the Ramp tab's Scale row scales a point's (or the defaults') width and height together by 1.25, so the
angles stay; Whole ramp does the same to every point linked to it, by one factor kept within what every point can
take.

**Survival (builder plan D11):** node, zone and scaffold items are crafted and used up; removing a point or zone
gives its item back. Undo and redo do the same: a point brought back costs its item, one taken away refunds it,
and an undo you lack the items for is refused. Zones the same. The ramp surface costs blocks of its texture: one
per 4 square blocks of surface (not the underside), so a ramp in stone bricks costs stone bricks; a change that
adds surface takes the blocks (refused, with how many you need, if you lack them), one that removes surface gives
them back. Colour-only ramps, and textures with no block of their own, are free.

## The block a ramp is built with

Each node picks a block texture from a palette (stone, smooth stone, stone bricks, andesite, deepslate, quartz,
sandstone, prismarine, planks, concretes, glass, packed ice, copper, gold) or none (its colour). The ramp from a
node to the next takes that node's texture, laid on each face in its own plane, one repeat per block, read from the
game's resources (resource packs change it too). Ramps from node items start as smooth stone.

## The settings screen (N)

Press N looking at a point (or near one). Every click applies at once and is one undo step; the game keeps
running, and the panel sits on the left so the ramp stays in view. The same screen in creative and survival; in
survival a point's kind is the item it was placed with (craft an Arc node for an arc). Anyone may tune a point
within reach.

| Tab | Settings |
|---|---|
| Point | X, Y, Z nudges (half a block, at most one block per edit); bank (-45 to 45 degrees); joint (corner or smooth); spline tension; which link carries on (at a branch or merge); end cap (on a chain's end) |
| Segment | the point's kind, arc curve and shape (for segments that follow it); each segment out of it: follow the point, or its own Line / Arc (bend) / Spline and pieces |
| Ramp | profile (Ramp, Tube, Half, Quarter); a pipe's wall, panels and a tube's slot; width, height, a ramp's left and right slope (moving that side's base corner: width and bias follow), sides (a quarter-pipe's side), presets, copy and paste |
| Block | the palette |

**Bank and bias** (`Node.bank`, `Node.bias`): bank rolls the profile about the ridge, positive putting the right
side down, so the right face gets steeper by the bank and the left shallower. Bias moves the ridge across the
width: the right half is width/2 x (1 + bias). Both blend from one point to the next along a segment. The screen
warns when a face is standable (45.57 degrees or less) or leans past upright.

**Segments** (`Graph.Segment`): a link without its own segment follows its first point's kind, curvature and
segments, as before. A link with its own is saved as `{"from", "to", "curve", "bend", "pieces"}` in the graph
file, which is then format 2 (older builds refuse it rather than lose the curves). A graph with a 3-point arc
or an Auto turn is format 6; one without is written exactly as before.

**Joints** (`Node.Joint`, builder plan D6): where two ramps meet at a point they end on one shared section.
- **Corner:** they meet at an angle on a mitred section (every point saved before joints, and `/surf gen`
  points). **Smooth:** both ramps bend near the point so the ridge keeps one direction through it. The ridge still
  passes the point, so a sharp smooth corner swings slightly wide just before it (about a tenth of the link for a
  right angle). Points placed with node items start smooth.
- **Tension** (-1 to 1) tightens (toward 1) or loosens a spline at that point; 0 is the plain curve.
- **Branches and merges:** at a point with one link on one side and several on the other, the single link
  joins the one that carries on (the straightest, or the one "Carries on" picks); the others start ramps of their
  own from the point. Points with several links on both sides join nothing.
- **End cap:** a chain's end is Flat or Pointed (a nose as long as the ridge is high, so there's no flat face to
  hit).
- Not built: D6's "blend". Width, height, bank and bias already blend over each whole segment, so a profile never
  changes all at once at a point.
- A graph with any non-corner joint is saved as format 3.

**Pipes** (`Profile`, docs/shapes-plan.md): a point's profile makes the ramp out of it a tube, a half-pipe or a
quarter-pipe instead of a ridge. The point is the pipe's axis and width x height its inside (a tube's ellipse; a
half-pipe's is the bottom half of one twice as tall, a quarter-pipe the bottom quarter on its side). Wall: 0.25 to
8 blocks thick, outward. Panels: 12 to 48 round the full ring, in steps of 4. Slot (tubes): 0 to 180 degrees open
along the bottom, in 15s. A pipe's bank turns it about its axis, up to 180 either way (the quick menu's Bank and the
Point tab, which steps 15). Bigger and Smaller scale the wall too. Each panel is two flat triangles pushed out
along their own normals, with a wedge filling the outside of each crease, so neighbours share their inside edges
exactly (the rampbug fuzzer checks pipes too: `PipeRampbugTest`). Saved as format 4.

- **Turning along a link:** bank changes the short way round (-170 to 170 turns 20 degrees, not 340), and the link
  gets more pieces so no section turns more than half a panel's angle (`MAX_TWIST_PER_PANEL`). A 180-degree turn
  on 24 panels takes 24 pieces. The bore stays open.
- **One ring per pipe:** a joined run of pipe links is built on its first point's ring (type, panels, slot, a
  quarter-pipe's side; `Generator.ringNode`). Setting any of these on one point, or linking a pipe onto another,
  sets them on every pipe point of that ramp, so links meet with no lip inside. The wall stays each link's own. At
  a joint each ring edge gets a wedge out to the joint plane, run on past the corners by the bend there, so the
  outside wall has no notch.
- **Budget:** a link may make at most `MAX_BRUSHES_PER_LINK` (8192) brushes and a dimension
  `MAX_BRUSHES_PER_WORLD` (131072), kept by `core/gen/Budget`. `Generator.brushBound` works out a link's most
  without making it. The server refuses any edit, link, unlink, removal or new point past either before making
  anything ("Too fine: ..." / "Too much here: ...") and puts the graph back. The screen gets the point as it still
  is, with that reason. Ramps are only ever made through `Budget.build`: a save or an undo past the budget keeps
  its graph, makes what fits in the graph's order and holds the rest (logged, and builders are told in chat).
  Held ramps are made as soon as there's room. A link saved with more pieces than its budget is cut down to fit.
- **Survival price:** an approximation. Within one link, faces two brushes share exactly (inside a pipe) are
  not counted, so cutting a straight pipe finer costs the same. The end faces where two links meet are still
  counted, and so are faces that only partly overlap at curved joints, so a pipe in many links or with tight joints
  costs a little more than its outside.

**Presets:** Classic (8 x 5), Steep (6 x 6), Wide (14 x 8), Transfer (12 x 7, right side only), Bhop pad (4 x
0.5, standable on purpose). A preset sets width, height, bias, bank and sides; the place, curve and block stay.

## Creative and commands: `/surf gen` (game masters)

| Command | Does |
|---|---|
| `/surf gen node [line\|arc\|spline]` | a node at your feet, linked from your current node |
| `/surf gen end` | the next node starts a new ramp |
| `/surf gen select` | the nearest node (within 8 blocks) becomes current |
| `/surf gen move` | moves the current node to you; its ramps follow |
| `/surf gen link` / `unlink` | links (or unlinks) the current node and the nearest other |
| `/surf gen remove` | removes the current node and its ramps |
| `/surf gen set kind\|sides\|width\|height\|curvature\|segments ...` | tunes the current node (kinds: `line`, `arc`, `spline`, `arc3`) |
| `/surf gen set turn <degrees>\|auto` | an arc's turn (positive: right), or Auto |
| `/surf gen set texture <block>` | the block its ramp is built with (palette names, or `colour`) |
| `/surf gen info` | counts, and the current node |

Sides steeper than 45.57 degrees are surfable (height over half the width above 1.02); the messages warn when a node
is too flat.
