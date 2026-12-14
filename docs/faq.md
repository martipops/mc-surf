# FAQ

**Is it finished?**
No, it's an alpha. The movement is solid; the builder, menus and server tools are still changing. Saved data
may change between alpha versions, and the [changelog](../CHANGELOG.md) says when.

**Does it come with surf maps?**
Only its own tutorial course. CS:S maps belong to their authors, so you load them from your own CS:S install
([import-maps.md](import-maps.md)) or build your own ([building.md](building.md)).

**Do I need Counter-Strike: Source?**
No. Without it you can surf the tutorial, build and race. With it you can load its maps and see their real
textures, read on your computer only.

**Does it feel like CS:S?**
It's meant to. The movement uses Source's constants, tick rate and collision maths, and it was compared tick by
tick with a real CS:S server: position errors of hundredths of a unit ([physics.md](physics.md), section 19).
Rampbugs are fixed by default; a server can turn the CS:S behaviour back on.

**Why do I go so slow / stop on ramps?**
Don't hold W in the air. Hold the strafe key that pushes you into the ramp (A or D), and turn the mouse smoothly
the same way to gain speed in the air. The tutorial's signs walk you through it.

**Which tick rate?**
66.67 (CS:S) by default. You can set another (100 and 128 are common) in the settings (`/surfc`, or Mods >
mc-surf > Config). A server can fix the physics for everyone in its rules.

**Does it work with Sodium, Iris, shaders, modpacks?**
Yes, as far as we've tested: [compatibility.md](compatibility.md). If something breaks with another mod, open an
issue with both mods' versions.

**Can I use it on my server?**
Yes: [server.md](server.md). Players should run the same mc-surf version as the server; one with a different
network protocol is turned away.

**Does vanilla movement still work?**
Yes. **V** cycles vanilla, surf and bhop. The other modes only change your movement while they're on.

**Can I make maps for others?**
Yes. Build with the ramp builder, or write mc-surf's JSON map format and ship it in a datapack
([maps.md](maps.md), [datapacks.md](datapacks.md)).

**Is there a standalone version?**
Not yet. The movement engine (`core/`) has no Minecraft code, so it can be ported ([porting.md](porting.md)).
