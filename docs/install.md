# Installing mc-surf

## Players

1. **Pick your Minecraft version and loader.** mc-surf runs on:

   | Minecraft | NeoForge | Fabric |
   |---|:---:|:---:|
   | 26.4 | (not yet) | ✓ |
   | 26.3 | ✓ | ✓ |
   | 26.1.2 | ✓ | ✓ |

2. **Install the loader** with your launcher (Prism, the official launcher with the NeoForge or Fabric
   installer, CurseForge, Modrinth App, ...). On Fabric, also add [Fabric API](https://modrinth.com/mod/fabric-api).
   [Mod Menu](https://modrinth.com/mod/modmenu) is optional and adds a Configure button for mc-surf.
3. **Download mc-surf** from [Releases](https://github.com/martipops/mc-surf/releases). Each release has one jar
   per Minecraft version and loader: `mc-surf-<version>+<minecraft>-<loader>.jar`. Take the one that matches both.
4. **Put the jar in `mods/`** in your game folder and start the game.

Minecraft 26.x needs Java 25; launchers that manage Java for you pick it themselves.

The first time you open a world (or start a server), mc-surf makes `mcsurf/maps/` in the game folder (the server's
folder) and writes the tutorial course into it. That's where your own maps go ([import-maps.md](import-maps.md)).

### Multiplayer

The server needs mc-surf too, and **players should run the same mc-surf version as the server**. What's
enforced is the network protocol: a client whose mc-surf speaks another protocol is turned away when it joins,
with a message saying so. Versions that share a protocol can join each other, but matching versions is the safe
rule during the alpha.
[server.md](server.md) covers a dedicated server: rules, roles, admin commands, backups.

### Updating

Replace the jar with the new one, on every client and on the server. mc-surf is in alpha: read the
[changelog](../CHANGELOG.md) first, because saved data can change between alpha versions. Back up your world and
the `mcsurf/` folder before you update.

## Building from source

You need JDK 25 and git. Gradle comes with the repository (the wrapper).

```sh
git clone https://github.com/martipops/mc-surf.git
cd mc-surf
./gradlew build                    # every version and loader
./gradlew :26.1.2-neoforge:build   # just one
./gradlew :core:test               # the movement engine's tests
```

The jars land in `versions/<minecraft>-<loader>/build/libs/`. The project uses
[Stonecutter](https://stonecutter.kikugie.dev/) for its version nodes. `core/` is the engine with no Minecraft code
(see [porting.md](porting.md)), and `src/main` holds the game code shared by both loaders, with
`src/neoforge` and `src/fabric` for each loader.

To try a change in a development client: `./gradlew :26.1.2-neoforge:runClient` (or `scripts/play.sh`, which also
runs the dev server and in-game self-tests; see the comments at its top).
