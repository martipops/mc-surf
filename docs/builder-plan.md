# The ramp builder: a plan from how a player builds

Playtest 12-13: the first builder (node blocks that link to the last one placed, the N panel) works as a
prototype, but building with it isn't intuitive. What was wrong:

- **The node is a solid block, so it's in the way.** It sits under the ridge, blocks you and gets hit by
  accident, and you can't put one where there's nothing to place it against (in the air, which is where ramps go).
- **Linking is invisible and fixed.** The next node always links from the last one you placed. You can't
  continue from an older node, branch, join two ramps, or see what's linked to what.
- **Breaking and placing don't do what you expect.** Breaking a node in the middle of a ramp cuts it in two;
  there's no undo except `/surf undo`.
- **Curves aren't controllable.** The kind (line/arc/spline) is per node, the bend direction follows from the
  neighbours, and there's no way to say "bend this way, this much" or which side of a curve is the fast one.
- **Not much to configure.** Width, height, block and kind; no banking, no separate left/right slopes, no
  control over how two ramps join, and the start/zone blocks have no settings at all.
- **The test world carries old leftovers** from many self-test runs, which look like errors.

This plan starts from what a player does, then lists what has to change underneath. Mockups:
`docs/mockups/builder-*.svg` (PNG copies alongside).

## What building should feel like

1. Pick up the **Ramp Tool** (or any node item). The world switches to **build view**: nodes show as small
   glowing posts, links as lines, the selected node is outlined, and there's a faint grid around your aim.
   Put it away and only the ramps are left (play view).
2. **Right-click to place a point.** If you're aiming at a block within reach, the point goes on that block's
   face. If you're aiming at the air, it goes in the air at your **build distance**, shown as a ghost post
   with a line from your hand. Sneak + scroll changes the distance (2 to 32 blocks). Points snap to a half-block
   grid and to "level with" / "straight on from" the selected node, with a hint saying which snap is active.
3. **The new point links from the selected node**, and becomes the selected node. So you place a chain by
   just clicking along. To continue from somewhere else, **click an existing node** to select it, then keep
   placing: that makes a branch. Sneak + right-click places a point with no link (a new ramp).
4. **Link or unlink two nodes** you already have: select one, then sneak + click the other.
5. **Break a node** (left-click with the tool): only that point goes; its neighbours join up (A–B–C without B
   becomes A–C). Sneak + left-click removes it and leaves a gap instead. Ramps aren't blocks: a hand or pickaxe
   doesn't break them. **Undo / redo**: Z and Y while holding the tool (50 steps per player); `/surf undo`
   still works.
6. **Configure anything by right-clicking it with an empty hand** (or looking at it and pressing N): a node, a
   ramp segment, or a zone block opens its settings screen, like a command block, with a live preview.
7. Zones are placed the same way (also in the air) and have their own settings (track, checkpoint number,
   box size, facing).

## Words used below

- **Point (node):** a place the ridge passes through. Has a position and per-point settings.
- **Segment:** the ramp between two linked points. Has its own curve settings.
- **Ramp:** a chain of segments sharing one profile (cross-section). A ramp ends where a chain ends or splits.
- **Profile:** the cross-section: width, height, left slope, right slope, sides, thickness, block.

## Decisions (with what I recommend)

**D1. Nodes become markers, not solid blocks.** A placed point has no collision and draws only in build view
(a small post with a glow, its colour = its ramp's colour). In survival you still craft node items; placing one
uses it up, breaking it gives it back. This alone fixes "a block in the way" and makes air placement natural.
*Recommended.* The alternative (keep solid blocks, hide them under the ridge) keeps every current problem with
breaking and collisions.

**D2. Placing in the air:** node items and zone items place at your build distance when you aim at nothing
(D1 makes this safe). On top of that, a **Surf Scaffold** block: cheap, placeable in the air the same way,
breaks instantly, for building anything else up there (platforms, start areas). *Both*, as you suggested.

**D3. Linking by selection, not by "last placed".** Any node can have any number of links: branches and
merges
come for free (the generator graph already allows it). Links show as lines in build view, with an arrow for the
direction they were made in.

**D4. Curves belong to the segment, not the node.** Each segment is Straight, Arc or Spline:
- **Arc:** a bend amount and side. In build view an arc has a **bend handle** at its middle: drag it (hold
  right-click on it with the tool) to bend the segment that way, more or less.
- **Spline:** passes smoothly through its neighbours; a **tension** setting per point (tight to loose).
- Today's per-node kind becomes the kind of that node's outgoing segments, so old worlds load the same.

**D5. Inside and outside of a curve: banking and per-side slopes.** On a curve the inside face pushes you
round and the outside face falls away (as in CS:S). To control which face is the fast one and how hard it
pushes:
- **Bank** per point (−45° to 45°): rolls the profile around the ridge, so one face gets steeper and the
  other shallower. Bank is blended along the segment, so a ramp can twist into a curve.
- **Left and right slope** set separately (today both sides share one slope from width and height).
- **Sides:** both, left only, right only (one-sided wall ramps).
The settings screen warns when a face gets standable (45.57° or less) anywhere along the ramp.

**D6. Joints: how segments and ramps connect.** Set per point:
- **Smooth** (default): the ridge keeps its direction through the point, so there's no seam.
- **Corner:** a sharp turn.
- **Blend:** when the two sides have different profiles (width, slopes, block), the change is spread over a
  length you choose instead of happening at the point.
- At a point with 3+ links (a branch or merge), each extra link starts its own ramp from that point, and
  you choose which one carries on smoothly.
- **End caps** for a chain's ends: open, flat, or pointed.

**D7. Settings screens like a command block.** Full screen, live preview in the world behind it, three tabs:
- **Point:** nudge the position (±0.5, ±1 per axis), bank, joint type, tension, profile override.
- **Segment:** curve type, bend amount and side, smoothness (pieces).
- **Ramp:** the profile (width, height, left/right slope, sides, thickness, block from the palette), colour,
  end caps, presets (Classic, Steep, Wide, Transfer, Bhop pad), copy and paste.
A radial quick menu (hold a key, flick to pick: width ±, height ±, bank ±, curve type, undo) comes later, once
the screen settles what's worth putting on it. *Recommended: screen first, radial second.*

**D8. Zone settings.** Right-click a zone block: track (main or bonus 1–n), stage/checkpoint number, zone box
size (numbers, shown as a box in build view), facing for starts, and where a reset sends you (track start, last
checkpoint). Zone blocks also stop being solid in play view, like nodes.

**D9. Build view and play view.** Build view while holding a builder item (Ramp Tool, node, zone, scaffold) or
when toggled with a key; play view otherwise. Gizmos never draw in play view, so building leaves nothing ugly
behind.

**D10. A clean world for every playtest.** `scripts/play.sh fresh` starts from a clean copy of the test world,
so test leftovers never look like bugs. The self-tests already use their own copies.

**D11. Survival costs:** creative first. Survival keeps the craftable node, zone and scaffold items; the ramp
surface itself is free for now (a cost per area in the chosen block can come later).

## What changes underneath

- **Model (core/gen, engine-free):** Point gets `bank`, `joint`, `tension`, an optional profile override.
  Link gets `curve` (straight/arc/spline), `bend` (signed amount) and `pieces`. A ramp's profile gets
  `leftSlope`, `rightSlope`, `thickness`, `capStart`, `capEnd`. The graph file gets a version number and
  loads today's files (node kind → its outgoing links' curve; one slope → both sides).
- **Generator:** banked profiles, separate slopes, joints (smooth tangents, corners, blends), branch starts, end
  caps. Each is a GeneratorTest case first, as now.
- **Blocks and items:** node and zone blocks lose collision and their block model (they become marker blocks with
  a block entity holding the point id, drawn by a renderer only in build view). Air placement through the item's
  use-in-air path, with the distance kept per player.
- **Client:** build view rendering (posts, lines, arrows, bend handles, grid, snap hints, the placement ghost),
  the three settings screens, undo/redo keys.
- **Network:** point/segment/ramp edit packets (today's NodeEdit grows into these), undo/redo, selection.
- **Self-test:** each step below adds its checks; the existing gen/blocks/panel/zones checks change with it and
  every changed check is listed in its commit and report.

## Order of work

Each step ends with tests passing, a playtest checklist for it, and a report. No playtest is needed between
steps.

1. **Foundation:** marker nodes (D1), build view (D9), air placement with distance and snapping (D2),
   selection linking (D3), break and undo/redo (step 5 above), `play.sh fresh` (D10).
2. **Settings screens** (D7) with today's settings plus left/right slopes and bank (D5); presets, copy and paste.
3. **Curves on segments** (D4) with the bend handle, and the graph file migration.
4. **Joints, branches, end caps** (D6).
5. **Zone settings and zone boxes** (D8), zones placeable in the air.
6. **Surf Scaffold** (D2), radial quick menu (D7), survival costs (D11).

All six steps are built (2026-12), and since then resets to the last checkpoint (D8), undo for zone edits and a
cost per area for ramp surfaces (D11). D6's blend is left out: profiles already blend over each segment.

## Questions for you

1. D1: nodes as markers that only show in build view, instead of solid blocks? (Recommended: yes.)
2. D7: a full settings screen first and the radial menu later? (Recommended: yes.)
3. Anything a ramp needs to do that isn't here? (For example: ramps that follow terrain, mirrored copies,
   arrays of evenly spaced ramps, importing a ramp from a CS:S map to edit.)
