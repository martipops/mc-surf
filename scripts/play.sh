#!/usr/bin/env bash
# mc-surf: start the game to try it.
#   scripts/play.sh            single player (dev client "Surfer", game folder run/client)
#   scripts/play.sh fresh      single player in a clean copy of the test world (nothing left from earlier tries)
#   scripts/play.sh mp         dev server on 25587 (SURF_PORT=... for another) + a client that joins it
#   scripts/play.sh mp2        a second client ("Surfer2") joining the running dev server
#   scripts/play.sh server     just the dev server
#   scripts/play.sh selftest   the scripted check against the dev server (start it first); prints PASS/FAIL
#   scripts/play.sh selftest-sp the same check in single player, in a fresh game folder (run/selftest-sp)
#   scripts/play.sh selftest-26.4 the single-player check on the 26.4 Fabric node (run/fabric264-selftest-sp)
#   scripts/play.sh selftest-mp-26.4 the check against a fresh 26.4 Fabric dev server on 25588 (stopped at the end)
#   scripts/play.sh selftest-26.3, selftest-mp-26.3 (25589), selftest-neo-26.3: the same on 26.3 (Fabric; NeoForge SP)
#   scripts/play.sh loadtest-26.3 the multiplayer check, then 10 and 20 bot surfers on the 26.3 dev server (docs/server.md)
#   scripts/play.sh mpcheck    the self-test while a second client watches it (multiplayer relay check)
#   scripts/play.sh perf [instance] frame, tick and packet times on a big map and a big built course (test-instances/perf)
#   scripts/play.sh shots [instance] z-fighting screenshots, before and after (test-instances/perf/screenshots)
#   scripts/play.sh selftest-persist generated ramps across a dev server restart (stops the dev server at the end)
#   scripts/play.sh selftest-boards finishes on boards that can't be saved, across a dev server restart (stops it too)
#   scripts/play.sh stop       stops this repo's dev server
set -euo pipefail
cd "$(dirname "$0")/.."
NODE=":26.1.2-neoforge"
LOGS=run/logs
# The dev server's port; SURF_PORT=... runs a second one beside it (another worktree's tests while someone plays).
PORT="${SURF_PORT:-25587}"
export SURF_PORT="$PORT"
# The 26.4 dev server's port (selftest-mp-26.4), apart from the 26.1.2 one.
PORT_264=25588
# The 26.3 dev server's port (selftest-mp-26.3).
PORT_263=25589
# Optional memory scopes for the multiplayer modes' dev server and test client, each its own, so one can't starve
# the other: a command prefix such as SURF_SERVER_SCOPE="systemd-run --user --scope -q -p MemoryMax=4G" and
# SURF_CLIENT_SCOPE="systemd-run --user --scope -q -p MemoryMax=3G". Unset: no prefix.
read -r -a SERVER_SCOPE <<< "${SURF_SERVER_SCOPE:-}"
read -r -a CLIENT_SCOPE <<< "${SURF_CLIENT_SCOPE:-}"
# Seconds a dev server gets to come up.
SERVER_WAIT=180
# The self-test quits by itself; this is the backstop if the game hangs.
SELFTEST_TIMEOUT=600
# mpcheck's watcher: seconds on top of that (it starts 40 s before the surfer and waits 20 s after they leave).
WATCHER_EXTRA=120
# The load test runs the self-test and then two 30 s bot tests: its backstop; the mean tick time each must stay under
# (ms: 50 is the whole of a 20 Hz tick).
LOADTEST_TIMEOUT=900
LOAD_TICK_MS=50
# The test players' offline-mode uuids (fresh_server's ops.json): any other player file after the load test is a bot's.
SURFDEV_UUID=2200cafb-ca84-3427-b585-2ddd718f0c71
SURFER_UUID=217bf74e-82bf-3a95-b227-324dea5274a9
# This script builds jars for this machine only, so they carry the maps/ folder's .bsp files (the self-tests check
# seeding them); a release or CI build never does (build.*.gradle.kts). SURF_BUNDLE_MAPS=0 leaves them out here too.
export SURF_BUNDLE_MAPS="${SURF_BUNDLE_MAPS-1}"
# The map the self-tests load (typed without .bsp, as players do); SURF_SELFTEST_MAP= skips the map part, as does a
# checkout without it in maps/ (the maps aren't in the repo).
DEFAULT_SELFTEST_MAP=surf_beginner
[ -f "maps/$DEFAULT_SELFTEST_MAP.bsp" ] || DEFAULT_SELFTEST_MAP=
export SURF_SELFTEST_MAP="${SURF_SELFTEST_MAP-$DEFAULT_SELFTEST_MAP}"
SELFTEST_PASS="RESULT surf PASS, bhop PASS, tool PASS, timer PASS, spline PASS, replay PASS, practice PASS, styles PASS, gen PASS, blocks PASS, panel PASS, zones PASS, scaffold PASS, cost PASS, api PASS, keys PASS, bonus PASS, push PASS, check PASS, history PASS, viewer PASS, pause PASS, checkpoints PASS, defaults PASS, rampbug PASS, pipes PASS, buildpause PASS, scenarios PASS, drafts PASS, signs PASS, claims PASS"
[ -n "$SURF_SELFTEST_MAP" ] && SELFTEST_PASS="$SELFTEST_PASS, maps PASS"
mkdir -p "$LOGS"

# A self-test world in game folder $1: a copy of run/client's world (the one `sp` plays) without the mc-surf
# state played into it (ramps, loaded maps, zones), which every check would otherwise trip over.
test_world() {
  rm -rf "$1/saves/surf" "$1/mcsurf"
  mkdir -p "$1/saves"
  cp -r run/client/saves/surf "$1/saves/surf"
  rm -f "$1"/saves/surf/mcsurf/*.graph.json "$1"/saves/surf/mcsurf/*.brushes "$1"/saves/surf/mcsurf/*.zones \
    "$1"/saves/surf/mcsurf/*.placements "$1"/saves/surf/mcsurf/*.loaded "$1"/saves/surf/mcsurf/*.course
}

# The dev server's self-test world: a fresh copy of the same world, as $SERVER_TEST_WORLD under run/server, each run.
# The world people play on the dev server (run/server/world) is left alone. A world kept from run to run drifted:
# the player's spot moved on each run, and creepers (the server is on easy) blew holes in the ground the legs ride
# over. A dev server already running here would be joined instead, so the self-test refuses until it's stopped.
SERVER_TEST_WORLD=selftest-world
server_test_world() {
  if [ -n "$(server_pid)" ]; then
    echo "this folder's dev server is running: scripts/play.sh stop first (the self-test needs its own fresh world)" >&2
    exit 1
  fi
  local w="run/server/$SERVER_TEST_WORLD"
  rm -rf "$w"
  mkdir -p run/server
  # A new worktree's server folder has no ops: the self-test's commands are refused and count as chat spam (kicked).
  # Seed the dev players then; a folder with SurfDev already an op keeps its own list.
  grep -qs SurfDev run/server/ops.json || dev_ops run/server
  cp -r run/client/saves/surf "$w"
  rm -f "$w"/session.lock "$w"/mcsurf/*.graph.json "$w"/mcsurf/*.brushes "$w"/mcsurf/*.zones "$w"/mcsurf/*.placements \
    "$w"/mcsurf/*.loaded "$w"/mcsurf/*.course
  export SURF_SERVER_WORLD="$SERVER_TEST_WORLD"
  # A self-test's server: its test-only commands (/surf selftest refuseplace) and self-test hooks
  # (server/SelfTestHooks) exist only on it, never on one people play on.
  export SURF_SELFTEST_SERVER=true
}

# More maps for a self-test in game folder $1 (SURF_SELFTEST_EXTRA: private .bsp paths, space-separated; with
# SURF_SELFTEST_MAP one of them, e.g. maps/momentum/surf_guitar_hi.bsp), each with its Momentum zone file if a
# zones/ folder beside it has one. The maps folder then isn't empty, so the mod doesn't fill it from its
# datapack: the repo's maps/ go in too.
extra_maps() {
  [ -n "${SURF_SELFTEST_EXTRA:-}" ] || return 0
  mkdir -p "$1/mcsurf/maps/zones"
  for f in maps/*.bsp $SURF_SELFTEST_EXTRA; do cp -n "$f" "$1/mcsurf/maps/"; done
  for f in $SURF_SELFTEST_EXTRA; do
    z="$(dirname "$f")/zones/$(basename "$f" .bsp)"
    for e in json sha1; do [ -f "$z.$e" ] && cp -n "$z.$e" "$1/mcsurf/maps/zones/"; done
  done
  return 0
}

# A dev server folder $1 on port $2, made fresh: the test world as its world (cleaned as test_world does), offline,
# creative, and the dev players as ops (the self-test runs game-master commands).
fresh_server() {
  export SURF_SELFTEST_SERVER=true # a self-test's server (see server_test_world)
  rm -rf "$1/world" "$1/mcsurf"
  mkdir -p "$1"
  test_world "$1/tmp"
  add_datapacks "$1/tmp"
  mv "$1/tmp/saves/surf" "$1/world"
  rm -rf "$1/tmp"
  echo "eula=true" > "$1/eula.txt"
  printf '%s\n' "server-port=$2" "online-mode=false" "enforce-secure-profile=false" "gamemode=creative" \
    "spawn-protection=0" "level-name=world" "motd=mc-surf dev server" > "$1/server.properties"
  dev_ops "$1"
}

# The dev players as the only ops of server folder $1. Offline-mode UUIDs: a name's is fixed (UUID v3 of
# "OfflinePlayer:<name>"). SurfWatch is mpcheck's watcher, which follows the surfer with /execute ... tp: without op
# it never got near them (and saw them only by chance).
dev_ops() {
  printf '%s\n' '[{"uuid": "2200cafb-ca84-3427-b585-2ddd718f0c71", "name": "SurfDev", "level": 4, "bypassesPlayerLimit": false},' \
    ' {"uuid": "217bf74e-82bf-3a95-b227-324dea5274a9", "name": "Surfer", "level": 4, "bypassesPlayerLimit": false},' \
    ' {"uuid": "870db711-cd0d-3afc-a304-77740bc44720", "name": "SurfWatch", "level": 4, "bypassesPlayerLimit": false}]' > "$1/ops.json"
}

# The java pid running in game folder $1 (this repo's), if any.
folder_pid() {
  for p in $(pgrep -u "$USER" java || true); do
    case "$(readlink "/proc/$p/cwd" 2>/dev/null)" in "$PWD/$1") echo "$p";; esac
  done
}

# The test datapacks (testdata/datapacks: an example map in a datapack) into a fresh test world in game folder $1.
add_datapacks() {
  mkdir -p "$1/saves/surf/datapacks"
  cp -r testdata/datapacks/. "$1/saves/surf/datapacks/"
}

server_pid() {
  for p in $(pgrep -u "$USER" java || true); do
    case "$(readlink "/proc/$p/cwd" 2>/dev/null)" in *"$PWD/run/server") echo "$p";; esac
  done
}

start_server() {
  if [ -n "$(server_pid)" ]; then echo "dev server already running"; return; fi
  # Someone else's server on the port (another checkout's dev server): our clients would join it. Never share one.
  if ss -ltn | grep -q ":$PORT "; then
    echo "port $PORT is taken by another server (not this folder's): SURF_PORT=<port> scripts/play.sh ... picks another" >&2
    exit 1
  fi
  echo "starting dev server on $PORT (log $LOGS/server.log)"
  : > "$LOGS/server.log"
  nohup "${SERVER_SCOPE[@]}" ./gradlew "$NODE:runServer" --console=plain >> "$LOGS/server.log" 2>&1 < /dev/null &
  for _ in $(seq 1 "$SERVER_WAIT"); do
    if grep -q "Done (" "$LOGS/server.log" 2>/dev/null && ss -ltn | grep -q ":$PORT "; then
      echo "dev server up"
      return
    fi
    sleep 1
  done
  echo "dev server didn't come up in 3 minutes: see $LOGS/server.log" >&2
  exit 1
}

# Test clients make no sound: they run unattended (often while someone plays or shares their screen nearby), and
# were heard. OpenAL's null output for every client this script starts, a new game folder's included; and in each
# test game folder there already, master volume 0 (as if set in the game), in case a client opens a real device.
# The clients people play (sp, fresh, mp, mp2) keep their sound.
MUTED_MASTER="soundCategory_master:0.0"
mute_test_clients() {
  export ALSOFT_DRIVERS=null
  local d f tmp
  for d in run/selftest* run/*-selftest* run/watcher run/ghostvideo test-instances/*; do
    f="$d/options.txt"
    [ -f "$f" ] || continue
    grep -qx "$MUTED_MASTER" "$f" && continue
    tmp="$f.partial"
    { grep -v '^soundCategory_master:' "$f" || true; echo "$MUTED_MASTER"; } > "$tmp"
    mv "$tmp" "$f"
  done
}
# Test clients never touch the desktop: a test mode runs this whole script again inside its own Xvfb (xvfb-run picks
# a free display and stops it when the script ends, failure included), with the desktop's Wayland and Hyprland
# unset, so every client it starts draws there with GLFW on X11 (Mesa's software GL: slower, enough). Windows on the
# desktop's outputs, moved away after they'd shown, were seen. The clients people play keep the desktop.
# WAYLAND_DISPLAY is set to a socket that doesn't exist rather than only unset: a Gradle daemon started earlier
# passes on its own environment (the desktop's WAYLAND_DISPLAY reached a client), but it does take ours over it.
TEST_SCREEN="1280x720x24"
NO_WAYLAND="mcsurf-test-no-wayland"
case "${1:-sp}" in
  sp|fresh|mp|mp2|server|stop) ;;
  *)
    if [ -z "${SURF_OWN_DISPLAY:-}" ]; then
      command -v xvfb-run > /dev/null || { echo "play.sh: test modes need xvfb-run (xorg-server-xvfb)" >&2; exit 1; }
      exec env -u HYPRLAND_INSTANCE_SIGNATURE WAYLAND_DISPLAY="$NO_WAYLAND" XDG_SESSION_TYPE=x11 SURF_OWN_DISPLAY=1 \
        xvfb-run -a -s "-screen 0 $TEST_SCREEN -nolisten tcp" "$PWD/scripts/play.sh" "$@"
    fi
    mute_test_clients
    ;;
esac

case "${1:-sp}" in
  sp) exec ./gradlew "$NODE:runClient" --console=plain ;;
  fresh)
    # A clean copy of the test world (its settings and datapacks, no terrain, players or mc-surf data), so old
    # test leftovers never show up. run/client/saves/surf itself is left alone (the self-tests copy it).
    rm -rf run/client/saves/fresh
    mkdir -p run/client/saves/fresh/data/minecraft
    cp run/client/saves/surf/level.dat run/client/saves/fresh/
    # The flat world's generator and the game rules (26.x keeps them out of level.dat).
    cp run/client/saves/surf/data/minecraft/world_gen_settings.dat run/client/saves/surf/data/minecraft/game_rules.dat \
      run/client/saves/fresh/data/minecraft/
    cp -r run/client/saves/surf/datapacks run/client/saves/fresh/ 2>/dev/null || true
    SURF_WORLD=fresh exec ./gradlew "$NODE:runClient" --console=plain ;;
  mp) start_server; exec ./gradlew "$NODE:runClientMp" --console=plain ;;
  mp2) exec ./gradlew "$NODE:runClient2" --console=plain ;;
  server) start_server ;;
  selftest)
    server_test_world
    start_server
    timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew "$NODE:runSelftest" --console=plain > "$LOGS/selftest.log" 2>&1 < /dev/null || true
    grep "SELFTEST" "$LOGS/selftest.log" || { echo "no SELFTEST lines: see $LOGS/selftest.log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$LOGS/selftest.log"
    ;;
  selftest-sp)
    # A fresh game folder with no maps: the mod must find its folder (the integrated server's is ".") and copy
    # the bundled maps into it. The world is a copy of run/client's test world.
    test_world run/selftest-sp
    add_datapacks run/selftest-sp
    extra_maps run/selftest-sp
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$NODE:runSelftestSp" --console=plain > "$LOGS/selftest-sp.log" 2>&1 < /dev/null || true
    grep "SELFTEST\|Maps folder" "$LOGS/selftest-sp.log" | cut -c1-240 || { echo "no SELFTEST lines: see $LOGS/selftest-sp.log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$LOGS/selftest-sp.log"
    ;;
  selftest-26.3|selftest-26.4|selftest-neo-26.3)
    # The single-player self-test on a newer node: Fabric 26.3 or 26.4 (run/fabric263-selftest-sp, ...), or NeoForge
    # 26.3 (run/selftest-sp-26.3). Its world is the 26.1.2 test world: the self-test answers the newer game's "back
    # it up first?" screen itself (load without a backup).
    ver="${1##*-}"
    case "$1" in
      selftest-neo-*) node=":$ver-neoforge"; dir="run/selftest-sp-$ver" ;;
      *) node=":$ver-fabric"; dir="run/fabric${ver//./}-selftest-sp" ;;
    esac
    log="$LOGS/$1.log"
    test_world "$dir"
    add_datapacks "$dir"
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$node:runSelftestSp" --console=plain > "$log" 2>&1 < /dev/null || true
    grep "SELFTEST\|Maps folder" "$log" | cut -c1-240 || { echo "no SELFTEST lines: see $log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$log"
    ;;
  loadtest-26.3)
    # The bot load test (docs/server.md): a fresh 26.3 dev server with loadTest=true and mc-surf's payloads counted,
    # the multiplayer self-test (which saves a run), then 10 and 20 bots replaying it for 30 s each. Passes if each
    # test's tick time stays under LOAD_TICK_MS on average and no bot's finish was refused. Reports in the server log.
    dir=run/fabric263-server
    if [ -n "$(folder_pid "$dir")" ]; then echo "a 26.3 dev server is already running in $dir" >&2; exit 1; fi
    fresh_server "$dir" "$PORT_263"
    mkdir -p "$dir/mcsurf"
    echo "loadTest=true" > "$dir/mcsurf/rules.properties"
    echo "starting the 26.3 dev server on $PORT_263 (log $LOGS/server-loadtest.log)"
    # SURF_LOADTEST_FAIL: the leg's last two starts fail at their last bot, 23 after its join and 24 inside it.
    SURF_PERF=true SURF_LOADTEST_FAIL=23=after,24=join nohup "${SERVER_SCOPE[@]}" ./gradlew ":26.3-fabric:runServer" --console=plain > "$LOGS/server-loadtest.log" 2>&1 < /dev/null &
    up=
    for _ in $(seq 1 "$SERVER_WAIT"); do
      if grep -q "Done (" "$LOGS/server-loadtest.log" 2>/dev/null && ss -ltn | grep -q ":$PORT_263 "; then up=1; break; fi
      sleep 1
    done
    if [ -n "$up" ]; then
      SURF_PORT="$PORT_263" SURF_SELFTEST_LOADTEST=true timeout "$LOADTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew ":26.3-fabric:runSelftest" --console=plain \
        > "$LOGS/loadtest.log" 2>&1 < /dev/null || true
    else
      echo "the 26.3 dev server didn't come up: see $LOGS/server-loadtest.log" >&2
    fi
    p="$(folder_pid "$dir")"
    [ -n "$p" ] && kill "$p"
    [ -n "$up" ] || exit 1
    grep "SELFTEST loadtest\|SELFTEST RESULT" "$LOGS/loadtest.log" | cut -c1-240
    grep "Load test" "$LOGS/server-loadtest.log" | sed 's/^.*Load test/Load test/' | cut -c1-400
    totals="$(grep -c "Load test total" "$LOGS/server-loadtest.log" || true)"
    [ "$totals" = 2 ] || { echo "expected 2 load test totals, got $totals" >&2; exit 1; }
    # Each total: "tick <mean> ms mean", "(<n> verified, <m> refused)".
    grep "Load test total" "$LOGS/server-loadtest.log" | while read -r line; do
      mean="$(echo "$line" | grep -o 'tick [0-9.]* ms mean' | grep -o '[0-9.]*' | head -1)"
      refused="$(echo "$line" | grep -o '[0-9]* refused' | grep -o '[0-9]*')"
      awk -v m="$mean" -v lim="$LOAD_TICK_MS" 'BEGIN { exit !(m < lim) }' || { echo "tick $mean ms mean, over $LOAD_TICK_MS" >&2; exit 1; }
      [ "$refused" = 0 ] || { echo "$refused bot finishes refused" >&2; exit 1; }
    done
    # The starts that failed half way (after the join, inside it) left no bot in the game, as the client and the
    # server see it, and no bot's player file (only the test players').
    for how in "after the join" "inside the join"; do
      grep -q "loadtest: after the failed start ($how), 0 bots in the game" "$LOGS/loadtest.log" \
        || { echo "a start failing $how left bots in the game (or never ran): see $LOGS/loadtest.log" >&2; exit 1; }
    done
    bad="$(grep "Load test: [0-9]* bots left in the game" "$LOGS/server-loadtest.log" | grep -vc "Load test: 0 bots left" || true)"
    [ "$bad" = 0 ] || { echo "the server still had bots after a stop: see $LOGS/server-loadtest.log" >&2; exit 1; }
    # (The test world's two players are SurfDev and Surfer: the uuids in fresh_server's ops.json.)
    left="$(find "$dir/world/players" -type f ! -name "$SURFDEV_UUID.*" ! -name "$SURFER_UUID.*" 2>/dev/null | wc -l)"
    [ "$left" = 0 ] || { echo "$left bot player files left in $dir/world/players" >&2; exit 1; }
    ;;
  selftest-mp-26.3|selftest-mp-26.4)
    # The multiplayer self-test on a newer Fabric node: a fresh dev server of that version (run/fabric263-server or
    # fabric264-server, on its own port, never the 26.1.2 one's) and a client joining it. Stopped at the end.
    ver="${1##*-}"
    port="$PORT_264"
    [ "$ver" = 26.3 ] && port="$PORT_263"
    dir="run/fabric${ver//./}-server"
    if [ -n "$(folder_pid "$dir")" ]; then echo "a $ver dev server is already running in $dir" >&2; exit 1; fi
    fresh_server "$dir" "$port"
    echo "starting the $ver dev server on $port (log $LOGS/server-$ver.log)"
    SURF_SELFTEST_SERVER=true nohup "${SERVER_SCOPE[@]}" ./gradlew ":$ver-fabric:runServer" --console=plain > "$LOGS/server-$ver.log" 2>&1 < /dev/null &
    up=
    for _ in $(seq 1 "$SERVER_WAIT"); do
      if grep -q "Done (" "$LOGS/server-$ver.log" 2>/dev/null && ss -ltn | grep -q ":$port "; then up=1; break; fi
      sleep 1
    done
    if [ -n "$up" ]; then
      SURF_PORT="$port" timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew ":$ver-fabric:runSelftest" --console=plain \
        > "$LOGS/selftest-mp-$ver.log" 2>&1 < /dev/null || true
    else
      echo "the $ver dev server didn't come up: see $LOGS/server-$ver.log" >&2
    fi
    p="$(folder_pid "$dir")"
    [ -n "$p" ] && kill "$p"
    [ -n "$up" ] || exit 1
    grep "SELFTEST" "$LOGS/selftest-mp-$ver.log" | cut -c1-240 || { echo "no SELFTEST lines: see $LOGS/selftest-mp-$ver.log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$LOGS/selftest-mp-$ver.log"
    ;;
  selftest-fabric)
    # The single-player self-test on the Fabric node, in its own fresh folder (run/fabric-selftest-sp).
    dir=run/fabric-selftest-sp
    test_world "$dir"
    add_datapacks "$dir"
    [ -f "$dir/options.txt" ] || cp run/selftest-sp/options.txt "$dir/options.txt"
    timeout "$SELFTEST_TIMEOUT" ./gradlew ":26.1.2-fabric:runSelftestSp" --console=plain > "$LOGS/selftest-fabric.log" 2>&1 < /dev/null || true
    grep "SELFTEST\|Maps folder" "$LOGS/selftest-fabric.log" | cut -c1-240 || { echo "no SELFTEST lines: see $LOGS/selftest-fabric.log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$LOGS/selftest-fabric.log"
    ;;
  compat)
    # The single-player self-test in a compatibility instance: test-instances/<name> (default neoforge-iris), its
    # mods/ and shaderpacks/ filled from Modrinth (docs/compatibility.md). Screenshots land in its screenshots/.
    export SURF_COMPAT="${2:-neoforge-iris}"
    dir="test-instances/$SURF_COMPAT"
    [ -d "$dir/mods" ] || { echo "no $dir/mods: set the instance up first (docs/compatibility.md)" >&2; exit 1; }
    test_world "$dir"
    # A new folder would open on the first-launch accessibility screen, which holds quick play.
    [ -f "$dir/options.txt" ] || cp run/selftest-sp/options.txt "$dir/options.txt"
    # fabric-* instances run on the Fabric node, the rest on NeoForge.
    node="$NODE"
    case "$SURF_COMPAT" in fabric-*) node=":26.1.2-fabric";; esac
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$node:runCompat" --console=plain > "$LOGS/compat-$SURF_COMPAT.log" 2>&1 < /dev/null || true
    grep "SELFTEST" "$LOGS/compat-$SURF_COMPAT.log" | cut -c1-240 || { echo "no SELFTEST lines: see $LOGS/compat-$SURF_COMPAT.log" >&2; exit 1; }
    grep -q "$SELFTEST_PASS" "$LOGS/compat-$SURF_COMPAT.log"
    ;;
  perf)
    # The perf pass in test-instances/<name> (default perf; its mods/ may hold spark, which then profiles to files in
    # its spark/ folder, nothing uploaded): SURF_PERF_MAP (default surf_utopia_v3), then a course of SURF_PERF_POINTS
    # (default 300) built points, each timed while the view turns once round. Prints the PERF lines.
    export SURF_PERF_INSTANCE="${2:-perf}"
    dir="test-instances/$SURF_PERF_INSTANCE"
    mkdir -p "$dir/mods" "$dir/config/spark"
    # spark must keep everything here: no background profiler, and its upload addresses at a closed local port.
    printf '%s\n' '{' '  "backgroundProfiler": false,' '  "bytebinUrl": "http://127.0.0.1:9/",' '  "viewerUrl": "http://127.0.0.1:9/"' '}' \
      > "$dir/config/spark/config.json"
    test_world "$dir"
    [ -f "$dir/options.txt" ] || cp run/selftest-sp/options.txt "$dir/options.txt" 2>/dev/null || true
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$NODE:runPerf" --console=plain > "$LOGS/perf.log" 2>&1 < /dev/null || true
    grep -E "PERF|\[CHAT\].*(TPS|MSPT|CPU|Memory|tick|saved|Profiler)" "$LOGS/perf.log" | cut -c1-260
    grep -q "PERF done" "$LOGS/perf.log"
    ;;
  shots)
    # Z-fighting screenshots in test-instances/<name> (default perf): for each of SURF_SHOTS (maps, and "course" for
    # a built one), grazing views of the faces now left out, before and after, into its screenshots/.
    export SURF_SHOTS_INSTANCE="${2:-perf}"
    dir="test-instances/$SURF_SHOTS_INSTANCE"
    mkdir -p "$dir"
    test_world "$dir"
    # More maps (private .bsp files, space-separated paths) to shoot besides the mod's own. The maps folder then isn't
    # empty, so the mod doesn't fill it from its datapack: the repo's maps/ go in too.
    if [ -n "${SURF_SHOTS_EXTRA:-}" ]; then
      mkdir -p "$dir/mcsurf/maps"
      for f in maps/*.bsp $SURF_SHOTS_EXTRA; do cp -n "$f" "$dir/mcsurf/maps/"; done
    fi
    [ -f "$dir/options.txt" ] || cp run/selftest-sp/options.txt "$dir/options.txt" 2>/dev/null || true
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$NODE:runShots" --console=plain > "$LOGS/shots.log" 2>&1 < /dev/null || true
    grep -E "ZFIGHT" "$LOGS/shots.log" | grep -v " shot " | cut -c1-260
    echo "$(grep -c "ZFIGHT shot" "$LOGS/shots.log") screenshots in $dir/screenshots"
    grep -q "ZFIGHT done" "$LOGS/shots.log"
    ;;
  selftest-persist)
    # Generated ramps survive a restart: build them on the dev server, stop it cleanly, start it again, then check
    # they came back the same (the client's fingerprint, and the saved graph file unchanged) and surf one.
    # One fresh world for both halves: the second must find what the first left in it.
    server_test_world
    graph="run/server/$SERVER_TEST_WORLD/mcsurf/minecraft_overworld.graph.json"
    start_server
    SURF_SELFTEST_PERSIST=build SURF_SELFTEST_MAP= timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew "$NODE:runSelftest" --console=plain \
      > "$LOGS/selftest-persist-build.log" 2>&1 < /dev/null || true
    grep "SELFTEST" "$LOGS/selftest-persist-build.log" | cut -c1-240
    "$0" stop
    before="$(sha1sum < "$graph")"
    start_server
    grep "Generator graph" "$LOGS/server.log" | cut -c1-200
    SURF_SELFTEST_PERSIST=check SURF_SELFTEST_MAP= timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew "$NODE:runSelftest" --console=plain \
      > "$LOGS/selftest-persist-check.log" 2>&1 < /dev/null || true
    grep "SELFTEST" "$LOGS/selftest-persist-check.log" | cut -c1-240
    "$0" stop
    after="$(sha1sum < "$graph")"
    if [ "$before" = "$after" ]; then echo "graph file unchanged across the restart"; else echo "graph file CHANGED across the restart"; fi
    grep -q "RESULT persist-build PASS" "$LOGS/selftest-persist-build.log"
    grep -q "RESULT persist PASS" "$LOGS/selftest-persist-check.log"
    [ "$before" = "$after" ]
    ;;
  selftest-boards)
    # Boards that can't be saved, across a restart (ScenarioTest.boards): runs on a course whose board can't be
    # written, then can't be read, are refused (no rank, no announced place) and keep no run; after the server stops
    # cleanly and starts again, none of it is there. The server's "SELFTEST kept" lines come back in the chat log.
    # The example datapack as it is now (the world keeps the copy it was made with): its finish line must say "not
    # ranked" for these refused runs, never the last finish's rank. This folder's dev server stops first (it's
    # restarted below anyway): a running one keeps the datapack it loaded. Then the fresh test world gets it.
    "$0" stop
    server_test_world
    rm -rf "run/server/$SERVER_TEST_WORLD/datapacks"
    mkdir -p "run/server/$SERVER_TEST_WORLD/datapacks"
    cp -r testdata/datapacks/. "run/server/$SERVER_TEST_WORLD/datapacks/"
    start_server
    SURF_SELFTEST_BOARDS=build SURF_SELFTEST_MAP= timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew "$NODE:runSelftest" --console=plain \
      > "$LOGS/selftest-boards-build.log" 2>&1 < /dev/null || true
    grep "SELFTEST\|finished in\|Example datapack" "$LOGS/selftest-boards-build.log" | cut -c1-240
    if grep -q "Example datapack: .*, rank " "$LOGS/selftest-boards-build.log"; then
      echo "SELFTEST boards: the example datapack showed a rank for a refused finish (WRONG)"
    elif grep -q "Example datapack: .*not ranked" "$LOGS/selftest-boards-build.log"; then
      echo "SELFTEST boards: the example datapack said not ranked for the refused finishes (ok)"
    else
      echo "SELFTEST boards: no example datapack line (WRONG: is the datapack on the server?)"
    fi
    "$0" stop
    start_server
    SURF_SELFTEST_BOARDS=check SURF_SELFTEST_MAP= timeout "$SELFTEST_TIMEOUT" "${CLIENT_SCOPE[@]}" ./gradlew "$NODE:runSelftest" --console=plain \
      > "$LOGS/selftest-boards-check.log" 2>&1 < /dev/null || true
    grep "SELFTEST" "$LOGS/selftest-boards-check.log" | cut -c1-240
    "$0" stop
    refused="$(grep -c '\[CHAT\] SurfDev finished in .* (not saved)' "$LOGS/selftest-boards-build.log" || true)"
    ranked="$(grep -c '\[CHAT\] SurfDev finished in .*#' "$LOGS/selftest-boards-build.log" || true)"
    kept="$(grep -h '\[CHAT\] SELFTEST kept' "$LOGS/selftest-boards-build.log" "$LOGS/selftest-boards-check.log" | grep -vc 'kept none' || true)"
    nones="$(grep -h '\[CHAT\] SELFTEST kept none' "$LOGS/selftest-boards-build.log" "$LOGS/selftest-boards-check.log" | wc -l)"
    echo "boards: $refused finishes not saved (want 2), $ranked ranked (want 0), $nones 'kept none' (want 3), $kept kept (want 0)"
    grep -q "RESULT boards-build PASS" "$LOGS/selftest-boards-build.log"
    grep -q "RESULT boards-check PASS" "$LOGS/selftest-boards-check.log"
    [ "$refused" = 2 ] && [ "$ranked" = 0 ] && [ "$nones" = 3 ] && [ "$kept" = 0 ]
    ;;
  mpcheck)
    export SURF_SELFTEST_SERVER=true # a self-test's server (see server_test_world), if this starts it
    # The watcher must be an op (read when the server starts): a dev server made before it was gets the dev ops.
    if ! grep -qs SurfWatch run/server/ops.json && [ -z "$(server_pid)" ]; then
      mkdir -p run/server
      dev_ops run/server
    fi
    start_server
    # The watcher stays until the surfer has left: its own start before theirs, and the wait after, on top.
    timeout "$((SELFTEST_TIMEOUT + WATCHER_EXTRA))" ./gradlew "$NODE:runWatcher" --console=plain > "$LOGS/watcher.log" 2>&1 < /dev/null &
    watcher=$!
    sleep 40
    timeout "$SELFTEST_TIMEOUT" ./gradlew "$NODE:runSelftest" --console=plain > "$LOGS/selftest.log" 2>&1 < /dev/null || true
    wait "$watcher" || true
    grep "RESULT" "$LOGS/selftest.log" "$LOGS/watcher.log"
    ;;
  stop)
    p="$(server_pid)"
    if [ -z "$p" ]; then echo "not running"; exit 0; fi
    kill "$p"
    for _ in $(seq 1 30); do kill -0 "$p" 2>/dev/null || break; sleep 1; done
    echo "stopped $p"
    ;;
  *) sed -n "2,10p" "$0"; exit 2 ;;
esac
