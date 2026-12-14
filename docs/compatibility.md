# Compatibility: other mods and shaders

This page covers how the compatibility matrix is run and what it found.

## How to test an instance

An instance is a game folder under the gitignored `test-instances/<name>/`, with its own `mods/`, `shaderpacks/`
and `config/`. Download mods, packs and shaders only from Modrinth or the official sites, and check each file
against Modrinth's SHA-512. Then run:

```
scripts/play.sh compat <name>      # default neoforge-iris
```

This runs the single-player self-test in that folder (the `compat` run), with the same checks and the same RESULT
line as `selftest-sp`. Screenshots land in `test-instances/<name>/screenshots/`. The script copies the test world
and `options.txt` in, because a new folder opens on the first-launch accessibility screen, which holds up quick play.

## How we draw (and why that suits Sodium and Iris)

- Brushes (ramps, walls, floors) are drawn with `SubmitCustomGeometryEvent` and
  `submitCustomGeometry(..., RenderTypes.entitySolid(...))`, i.e. as entity geometry. There are no direct GL calls
  and no mixins into the renderer. Iris shades it in its entity pass, and Sodium doesn't touch it, because
  Sodium replaces terrain chunks, not entities.
- Ghosts are our own entity type (`mcsurf:ghost`, a plain `Entity`, never saved) drawn by our own
  `GhostRenderer` with a player-shaped model built in code: translucent and full-bright, plus the name tag and
  the glowing tag's outline. Not a `LivingEntity`, `Avatar` or `HumanoidModel`, so other mods' player hooks
  never see it (see Cyberware Port below).
- The HUD is drawn through NeoForge's GUI layers.
- Our mixins only touch movement and the server's movement checks (`PlayerTravelMixin`,
  `ServerMoveChecksMixin`, `BelowWorldMixin`), never rendering.

## Results

| Instance | Date | Mods | Result |
|---|---|---|---|
| vanilla (`run/selftest-sp`) | 2026-12-13 | none | all checks pass |
| Fabric vanilla (`scripts/play.sh selftest-fabric`) | 2026-12-13 | Fabric Loader 0.20.1, Fabric API 0.155.4 modules | all checks pass; same look as NeoForge |
| Fabric 26.3 vanilla (`selftest-26.3`, `selftest-mp-26.3`) | 2026-12-14 | Minecraft 26.3, Fabric Loader 0.20.1, Fabric API 0.169.4+26.3 modules | all checks pass in single player and on a dedicated server; the 26.1.2 test world upgrades on load |
| NeoForge 26.3 vanilla (`selftest-neo-26.3`) | 2026-12-14 | Minecraft 26.3, NeoForge 26.3.0.119 | all checks pass in single player |
| Fabric 26.4 vanilla (`selftest-26.4`, `selftest-mp-26.4`) | 2026-12-14 | Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.4+26.4 modules | all checks pass in single player and on a dedicated server; the 26.1.2 test world upgrades on load |
| `fabric-fo` | 2026-12-13 | Fabulously Optimized 13.6.0 (48 mods: Sodium, Iris, Lithium, ModernFix, Entity Culling, ImmediatelyFast, Controlify, ...), Complementary Reimagined r5.10.1 on | all checks pass; brushes draw shaded; no warnings from or about our mixins (FO's own Lithium/ModernFix overlap only); FO's Fabric API 0.155.3 beside ours is fine |
| `neoforge-iris` | 2026-12-13 | Sodium 0.9.2, Iris 1.11.4 (NeoForge, 26.1.2), Complementary Reimagined r5.10.1 on | all checks pass; walls, floors, ramps, zone outlines and HUD draw with shading and correct depth; no mixin clashes |
| `fabric-fo` (rerun after the builder) | 2026-12-14 | as above, Complementary on | all checks pass, builder legs included (zones, scaffold, cost, panel...); headless output |
| `neoforge-te` (rerun after the builder) | 2026-12-14 | as below, 125 mods | all checks pass, builder legs included; headless output |
| `neoforge-iris` (rerun after the builder) | 2026-12-14 | as above | shaders off: all checks pass. Complementary on: crashes 5 s into the world ("Missing sampler Sampler1", in the main pass's batch flush), on a real display too. Not from our code: d1d40fa, the commit that passed this on 12-13, crashes the same today, as it does with a new player, no terrain or entities, in daytime and 470 blocks up; same mod jars, NeoForge, Java and driver as then. Narrowed down: a stripped world (level.dat, world-gen settings, game rules) loads fine, twice, and the self-test then runs until the cost leg's `/give` in survival, where it crashes the moment the items are picked up. So the likely trigger is the item pickup animation under Iris + Complementary (vanilla's, not ours): the old test world has items lying where the player joins, and the 12-13 run started 468 blocks up, before the cost leg existed. Not yet shown without mc-surf, and not reported upstream |
| `neoforge-te` | 2026-12-13 | Technical Electrical 26.1.12 (125 client mods: AE2, Mekanism, Ender IO, Curios, Jade, EMI, Sodium, Lithium, C2ME, FancyMenu, ...), Neruina set aside (below) | all checks pass with 124 mods, Cyberware Port included (since our own ghost entity); no warnings from or about our mixins |

Found in the big NeoForge pack:

- **Cyberware Port 1.7.0 crashed on ghosts (fixed on our side).** When ghosts were vanilla Mannequins, its
  `HumanoidModel` mixin cast every rendered avatar to `Player` and the client crashed the moment a ghost appeared.
  Ghosts are now our own entity with our own renderer, so its hook never runs for them; the pack passes with it.
  Not reported upstream yet; a note to file is under "Upstream bug notes".
- **Neruina 3.3.5 set aside for the test only.** It ships a test mixin that throws on every farmland random
  tick, switched on only in a development launch (`FMLLoader.isProduction()` false), which is what our compat
  run is. Not a problem in a real install, so not ours.
- **Load-warnings screen:** the pack's own mods raise 10 NeoForge load warnings (EMI's `@OnlyIn`, deprecated
  translation keys), and NeoForge's warnings screen waits for a click, blocking quick play. The instance sets
  `showLoadWarnings = false` in `config/neoforge-client.toml`. None of the warnings are about us.

Found under Iris:

- **Ghost glow:** the first time any glowing entity draws, Iris logs once that `minecraft:pipeline/outline_no_cull`
  and `minecraft:entity_outline/0..3` are missing from its override list ("likely an Iris bug"). It comes from
  vanilla's outline pass, which every glowing entity uses, so we can't route around it while keeping the glow.
  With our own ghost renderer the outline does draw under Complementary (screenshot checked), and the ghost no
  longer depends on it: its body is translucent and full-bright, so it reads clearly with or without the outline.
  What's left is one log line from Iris.
- **Not yet checked by eye:** whether brushes cast shadows in the shader's shadow pass (custom entity geometry
  may be left out of it), and how translucent things look (zone outlines, spline previews). These are on the
  checklist for the user.

## Upstream bug notes

Not filed; here in case the user wants to.

**Cyberware Port (NeoForge, 26.1.2-1.7.0): ClassCastException rendering a Mannequin**

> With Cyberware Port installed, any `minecraft:mannequin` crashes the client as soon as it's drawn
> (`/summon minecraft:mannequin` is enough). The `HumanoidModel.setupAnim` mixin `hideCyberLimbs` casts the
> rendered avatar to `Player`, but since 1.21.9 avatars also include `ClientMannequin`, which isn't a `Player`:
>
> `java.lang.ClassCastException: class net.minecraft.client.entity.ClientMannequin cannot be cast to class
> net.minecraft.world.entity.player.Player`, at `HumanoidModel.handler$...$cyber_ware_port$cyberware$hideCyberLimbs`
> from `PlayerModel.setupAnim` ← `AvatarRenderer.submit`.
>
> Suggested fix: check `instanceof Player` (or work on `AvatarRenderState`) and skip non-players.
> Seen in Technical Electrical 26.1.12 on NeoForge 26.1.2.130.

## Two loaders, one game side

`src/main` is loader-neutral, reaching the loader only through `Platform` (packets, config folder) and the hooks
the entry points call. Each loader's entry points are plain Java in `src/neoforge/java` and `src/fabric/java`,
added by its build script. Differences worth knowing:

- **Settings:** NeoForge keeps them in its client config with the Mods-list config screen. Fabric keeps them in
  `config/mcsurf-client.properties`: Mod Menu's Configure button opens the same settings screen (`SurfModMenu`);
  without Mod Menu, `/surfc` changes them.
- **The frame hook:** Fabric has no event before the camera is set up, so `FrameMixin` (Fabric only) calls
  `SurfClient.frame()` at the head of `GameRenderer.extract`.
- **Brushes:** NeoForge uses `SubmitCustomGeometryEvent`, Fabric `LevelRenderEvents.COLLECT_SUBMITS`. Both pass
  the same `SubmitNodeCollector`.
- **Mixins:** NeoForge patches `handleMovePlayer`'s `Abilities.mayfly` read into `mayFly()`, so
  `ServerMoveChecksMixin` carries both forms with `require = 0`.
- **Fabric dependencies:** individual Fabric API modules, `fabric-registry-sync-v0` among them (without it the
  registries are frozen before the Ramp Tool registers).

A pack from Modrinth (`.mrpack`) goes into an instance with a small installer: client files from its
`modrinth.index.json`, each checked against its SHA-512, plus the pack's `overrides/`. For a `fabric-*` instance,
`play.sh compat` runs the Fabric node's `compat` run.