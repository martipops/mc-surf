# Spline shapes: tubes, half-pipes, quarter-pipes on the node graph

The builder sweeps one cross-section, a ramp's triangle, along each link's curve. This plan makes that cross-section a
choice, the **profile**, so the same points, links, arcs, splines, joints, defaults, scale and quick menu build tubes
(closed or with a slot along the bottom), half-pipes and quarter-pipes too. Mockups: `mockups/shapes-profiles.png`
(the profiles) and `mockups/shapes-settings.png` (the N screen and the radial menu).

## Decisions (what I recommend, and build)

1. **Profile is a node setting, like width or bank.** It's a new field on Node, with RAMP (today's ramp, the
   default), TUBE, HALF_PIPE and QUARTER_PIPE. A link takes its first node's profile, as it takes its block. Every
   point saved today loads as RAMP. Sticky defaults, "copy previous" and chain inheritance carry it with the rest.
   *Why not a new node item per profile:* the items pick the path (line, arc, spline). The profile is orthogonal, and
   making it a setting keeps the 3 items and every existing tool.
   *Why not NodeShapes:* those replace the path, not the cross-section, and other mods own them.

2. **The node is the profile's axis.** Width and height are the *inside* size, and the wall grows outward from it:
   - **Tube:** an ellipse width × height around the node.
   - **Half-pipe:** the lower half of an ellipse. Width is rim to rim and height is the depth, so the node sits in the
     middle of the rim line.
   - **Quarter-pipe:** one lower quadrant, width wide and height high. The node is the quadrant's centre, level with
     the lip. **Sides** picks the side (RIGHT or LEFT, BOTH counts as RIGHT), so **Flip side** swaps it.
   - **Bank** turns the whole profile about the node, which is how a slot moves to a side or the top.

3. **New settings** (stored only when not the default, so old files are untouched):
   - **wall:** thickness in blocks. Default 1, range 0.25 to 8.
   - **panels:** the number of steps round a *full* ellipse. 0 means auto: about one per block of the inside
     perimeter, clamped to 12–48. A half-pipe uses half of them and a quarter-pipe a quarter.
     The limits come from the rampbug finder. Above 48 the ring step falls under ~7°, near slideMove's 5.7°
     same-plane merge, where creases read as false bugs. Panels under about a block wide let one tick at 3000 u/s
     cross several creases and run out of bumps.
   - **slot:** degrees open along the tube's bottom (rotated by bank). 0 means closed, up to 180 in 15° steps.
     Tube only.
   - Slopes (face slope, bias) only shape a RAMP. They're greyed out for the others but kept, so switching back
     restores them.

4. **Geometry (rampbug-safe by construction).** Per link, as today:
   - Sections are taken along the curve, upright (horizontal tangent), with the same mitred or smooth joints.
   - A section is the ring of inside points.
   - Each panel (a ring step between two sections) is split into two triangles, along the diagonal that makes a
     valley seen from inside. Each triangle is a prism pushed out by `wall` along its own normal.
     *Why not one hull per panel (what I first built):* on a curve a panel's 4 inside corners aren't in one plane.
     Brush.hull merges nearly flat faces (normals within 1e-5) and moves corners by up to 3e-4 blocks, differently
     in neighbouring panels. In the unit test 3814 of 17534 corners didn't line up, and panels had 12 to 16
     corners: slivers. A prism's faces are exactly flat, so every inside corner is the same point in every brush
     that has it, which is what the tracer's seam fix handles.
   - Neighbouring prisms leave a V-shaped gap on the outside only (zero width at the inside). Where the ring bends
     (a crease of 2° or more), a wedge fills it. The wedge is a prism of the two prisms' sides, exactly flat too.
     Hairline creases under 2° stay open on the outside. Ring seams are concave creases inside, nothing to catch on.
   - About 3 brushes per panel per piece.
   - Tight bends are pinched as ramps are (Generator.pinch), so the inside of a bend fans instead of folding.
   - A panel that collapses below 0.5 units along the curve or round the ring is merged into its neighbour, never kept
     as a sliver.
   - Chain ends are open (a tube is for going through). A closed end cap is a later option.

5. **Builder UX, the same as ramps:**
   - **N screen, Ramp tab:** a Profile row (four buttons), plus Wall, Panels and Slot steppers. Slot shows for a tube
     only.
   - **Radial menu:** one new slice, "Profile", cycles the four. Bigger and Smaller scale tubes too, keeping the
     proportions (wall scales with them).
   - **HUD and defaults line:** "tube 8 x 6, wall 1, closed, smooth stone".
   - **Build view:** draws the link's path through the axis, as it draws a ramp's ridge now.

6. **Cost (survival):** a tube costs blocks the way a ramp does, by the area of its pieces' faces (RampCost, one
   item per 4 square blocks), with nothing new to price. Inside and outside both count, which is fair: both are
   built.

7. **Save and network:**
   - **Graph JSON:** FORMAT_PROFILES = 4, written only when a point has a non-ramp profile or a non-default wall,
     panels or slot. Older builds refuse a newer file, as they do now.
   - **SurfNet.NodeInfo** gains the four fields, and the protocol goes up by one.
   - **Node:** the old constructors stay, so mods built against the API still compile.

## Testing

- **Core unit tests:**
  - Every panel is convex and non-empty, and the panel count is right.
  - Neighbouring panels share their corners exactly.
  - The inside clears width × height, the slot is open where it should be, bank turns it, and flipping a quarter-pipe
    mirrors it.
  - Saving and loading keeps it, and an old file loads as RAMP.
- **Rampbug (with the rampbug work):**
  - **Fuzz worlds:** tube, slotted tube, half-pipe, quarter-pipe, straight and curved, seeded on the steep inside
    panels (RampbugFuzzTest). Counts reported for the fixed tracer and for CS:S mode.
  - **Split check:** the same tube cut twice as fine along its length must step identically (aligned seams are the
    same surface). CS:S mode is the control and should differ.
  - **Speed kept** round a tube, measured on its own. Concave creases cost real speed, which the detector rightly
    calls a KINK rather than a bug.
- **Self-test:** build a tube and a half-pipe with the node items through the defaults screen. Check their brushes,
  the profile in the N screen, the radial Profile slice, and a screenshot from inside the tube.
- **Playtest checklist:** surf a tube, slot it, turn the slot with bank, a half-pipe, a quarter-pipe and its flip.

## Order of work

1. Core: Node fields, the profile geometry in Generator, unit tests, and the Graph format.
2. Rampbug: fuzz worlds and the split check, numbers to the rampbug work.
3. Network and server: NodeInfo, NodePanel and Builder (the quick ops: Profile cycle, scale with wall).
4. Client: N screen rows, the radial slice, HUD and describe.
5. Self-test legs, docs/generators.md.
6. Then a review before the merge to main.

## Drawn sections (graph format 5)

A fifth profile, DRAWN: the ring's corners are points the builder draws (`Section`), as the standalone editor's
drawn sections. The format, its rules and their words are the editor's `docs/drawn-sections.md`, shared by both:
3 to 32 points closed or 2 to 32 open, each of x and y within -0.5..0.5 of the width and height, counter-clockwise
with each edge facing out from the centre, once round, and each edge spanning at least 3 degrees round the centre
and meeting each of its corners' radii at 3 degrees or more (`Section.MIN_EDGE_DEGREES`: no slivers, no edges
along a radius). A drawn ring's panels are its edges (the budget counts them); the pieces along a link still come
from `panels`, and more if the ring turns (bank) by over half its least room per piece (`Generator.twistRoom`).

Nothing of a drawn pipe may stand in its bore (the review's banked star had solids inside at every ring). The bore
of a section with an inward corner (a notch, which no made profile has) isn't inside every panel's plane, so:

- each panel's brushes keep to its own sector, between the planes through each of its corners' lengthwise edges and
  the axis point of the ring before and the ring after (`Generator.Cut`; exact on both rings when a step twists);
- they keep to their own link's side of each joint's shared ring, and their own step's stretch between two flat
  rings;
- all drawn brushes are pushed out across the pipe (`Generator.across`, the normal without its part along the
  axis), so a panel twisted to face along the pipe can't reach back over the steps before;
- a wedge between two faces keeps to the outside of both;
- a drawn pipe is pinched along its axis, not level (turning moves no corner back).

Two shapes are refused instead, with words to fix them (`Generator.shapeRefusal`, through `Budget.refusal`): a
section squashed past the 3 degree rule by its width and height ("Too squashed ... make the size squarer"), and a
pipe that folds over itself, pinched with a notch in its section or with a panel folding past a right angle as
built, at a sharp corner joint or a tight bend ("Folds over itself ... make the joint Smooth, or bend less"). A
convex section may be pinched (its bend's inside fans, as a tube's). A saved graph or an undo isn't refused: such
links are held, not built, and builders are told which and why (`Budget.build`, `heldNote`).

`SectionTest` probes every ring and inside triangle for solids (a probe behind a fold of the wall, not in the bore,
is skipped: at most 5%): the review's star (also the `drawn-banked-star` generator vector), the drawn vector cases,
and 60 random banked stars (`-Dbore.stars=300 -Dbore.seed=N` for a soak: 0 failures on seeds 777, 4242 and
20261214, about 18% refused as squashed or folding). Brushes are cut by planes (`Brush.fromPlanes`), not by
clipping corner lists, which grew too many corners to hull.

The rampbug fuzzer has drawn worlds of their own (`DrawnRampbugTest`): the presets circle, box, drop and V, random
star-shaped sections open and closed, straight and on splines, seeded on inside faces only (a sloped pipe's end
caps are stepped, a prism's cap per panel, real lips that aren't the surface under test). At five times the runs
the only events left are in acute creases inside the bore (a V's apex, a star's spike), where the hull wedged
between two faces meets a seam: the seam fix can't nudge off one face without going into the other.

### Drawing one in the game

A drawn point's Ramp tab has a Section row that opens the section screen (`SectionScreen`; its edits are
`SectionDraft` in core, tested in `SectionDraftTest`). The corners are drawn on a grid at the point's width and
height, each edge coloured by its inside face at the point's bank: surf, floor (standable) or wall and ceiling.
Drag a corner, click an edge to add one, right-click to take one away; corners snap to a step in blocks. With
Mirror on, a corner's mirror image across the middle (found by position, as in the standalone editor) moves, comes
and goes with it. Circle, Box, Drop and V are the standalone editor's presets, corner for corner. An edit that
breaks a section rule isn't taken and the screen says which rule; a section too squashed for the point's size is
told at once (`SectionDraft.sizeProblem`, the server's own check). The rest (a fold at a corner joint, the budget)
is the server's to say, after Done. Nothing is sent until Done: one change, one undo step.

## Later (not in this round)

Closed end caps, a tube that changes profile along a chain (tube to half-pipe), square and rounded-box profiles,
spiral tubes (bank changing along the link already does it), and loops.
