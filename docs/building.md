# Building ramps

You build surf courses from **ramp nodes**: points on a ramp's ridge. Place two and a ramp forms between them;
keep placing and the ramp follows. This page gets you started; [generators.md](generators.md) has every detail.

## Your first ramp

1. In creative, open the Functional Blocks tab and scroll to the end: the mc-surf items are there. In survival,
   craft them (recipes in [generators.md](generators.md)).
2. Hold a **Line Ramp Node**. The build view turns on: you see points, links and a ghost where the next point goes.
3. Right-click a block, or the air (sneak + scroll sets how far), to place a point. Right-click again somewhere
   else: a ramp forms between the two points.
4. Keep placing to extend it. **Z** undoes, **Y** redoes.

## Shaping it

- **Arc** and **Spline** nodes make curved ramps: an arc turns to one side, and a spline curves smoothly through
  its neighbours. A new arc starts on **Auto**, turning as far as keeps the ramp straight into the next one; set
  its turn in degrees in its settings (the Turn row) to bend it yourself.
- A **3-point Arc Ramp Node** (a Line Ramp Node and a gold ingot) bends the ramps on both sides of it onto one
  circle, so the ridge has no corner there.
- Hold right-click on the handle in the middle of a link and move the mouse to bend that piece.
- **N** on a point opens its settings: width, height, each face's slope, banking, profile (ramp, tube, half-pipe,
  quarter-pipe, or a cross-section you draw), and presets. **U** opens a quick menu.
- For a drawn cross-section, the Ramp tab's **Section** row opens the section screen: start from a circle, box,
  drop or V, then move, add or remove corners on a grid (with snap and mirror), and open or close the ends. Each
  edge is coloured by what it is to a surfer: blue surf, green floor, red wall or ceiling. An edit the server
  would refuse says why and keeps the last good shape; **Done** sends it.
- Right-click a point to select it and branch from it. Sneak + right-click links or unlinks two points.
  Left-click removes a point and joins its neighbours.

## Make it a course

Place a **Start Zone**, then **Checkpoint Zones**, then a **Finish Zone** (and **Reset Zones** under the ramps, so a
fall sends you back). Now runs on your course are timed, saved on a leaderboard, and race your best as a ghost.
**Surf Scaffold** gives you something to stand on high up, and breaks in one hit.

## Save it as a map

`/surf map save <name>` (or `/surf map save` alone, for the save dialog) saves what you built as a map draft;
`/surf map drafts` lists yours. On a server, someone allowed to publish runs `/surf map publish <name>`, and the
map shows up in the map menu for everyone. A saved map plays as its own course: its runs only touch its own
ramps and zones. Times on saved maps are practice for now. Details in [maps.md](maps.md).

## Limits

A server caps how much one link and one dimension may build, so a huge build can't lag it. On a server, who may
build is set in its rules ([server.md](server.md)).
