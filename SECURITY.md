# Security

## Reporting a vulnerability

Please don't open a public issue for a security problem. Report it privately through GitHub:
**Security > Report a vulnerability** on this repository (a private security advisory). You'll get an answer as
soon as the maintainer can; this is a hobby project, so give it a few days.

Useful to include: the mc-surf version, loader and Minecraft version, what an attacker can do, and how to
reproduce it.

## What counts

mc-surf runs on servers and accepts packets and files from players, so these matter most:

- a client crashing, freezing or lagging a server with crafted packets (brushes, ramps, replays, zones);
- a player getting around the server's rules: roles, map loading, building, or the run checks for leaderboard
  times;
- file paths: anything that reads or writes outside the `mcsurf/` folders (map, replay and datapack names);
- a crafted map, replay or datapack that crashes or takes over a client or server.

Out of scope: movement exploits that CS:S has too (they're features), and bugs that need a modified server.

## Supported versions

Only the latest release gets fixes during the alpha.
