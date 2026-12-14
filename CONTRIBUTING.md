# Contributing to mc-surf

Thanks for helping. mc-surf is in alpha, so bug reports from real play are the most useful thing right now.

## Reporting bugs

Use the [issue templates](https://github.com/martipops/mc-surf/issues/new/choose): bug, feature idea, or map
import problem. Please include:

- the mc-surf version, Minecraft version and loader (NeoForge or Fabric), and other mods if any;
- single player or a server;
- what you did, what you expected and what happened;
- the log (`logs/latest.log`) if something crashed or errored.

**Rampbugs:** every attempt is saved in `mcsurf/history/` in your game folder (press **H** in game). Star the run,
and attach its `.mcsr` file: it holds the exact path and inputs, so the bug can be replayed step by step.

**Maps:** don't attach a CS:S map's `.bsp` unless its author allows sharing it. A name and a public download link
are enough.

## Pull requests

1. Open an issue first for anything bigger than a small fix, so we can agree on the approach.
2. Fork, branch from `main`, keep one logical change per commit, and write short commit subjects (under 72
   characters) with a body for the details.
3. Run the tests: `./gradlew :core:test` for the engine, and `./gradlew build` to check every version and loader
   still builds. CI runs both on every pull request.
4. Open the pull request against `main` and fill in the template.

### Ground rules for the code

- **`core/` has no Minecraft code.** It's the movement engine and the ramp generators, plain Java, so it can be
  ported and tested alone. Game code goes in `src/main` (shared), `src/neoforge` or `src/fabric`.
- **Physics changes need numbers.** Movement must keep matching CS:S. Say what you measured, and keep or extend
  the tests (`CssReferenceTest`, the rampbug fuzzer). [docs/physics.md](docs/physics.md) is the reference; update
  it with the change.
- **No third-party assets.** Never commit CS:S or other games' maps, textures, models or replays, or data cut
  from them (geometry, traces). Test against maps you're free to share, or skip cleanly when a local file is
  missing (`assumeTrue`).
- **Named constants** over magic numbers, and comments that say why.
- **Protocol:** a change to the packets bumps `SurfMod.PROTOCOL`.

## Code of conduct

Be decent: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

## License

By contributing you agree that your contribution is licensed under GPL-3.0-only, this repository's
[LICENSE](LICENSE). Code copied from elsewhere must have a license compatible with it; say where it came from in the
pull request.
