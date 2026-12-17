#!/usr/bin/env bash
# The README's generated pictures (client/Media): scripts/media.sh [frame]. Records in single player in run/media
# (the mod's own tutorial and a built course, no CS:S textures read, no maps bundled), then writes to the gitignored
# run/media/out: screenshot-tutorial.png (clip frame [frame], default 70% of the way in), screenshot-builder.png,
# screenshot-settings.png, screenshot-pipes.png, and the tutorial clip (tutorial.mp4 and tutorial.gif, under 8 MB
# each). The pictures aren't kept in the repo: they're put on the README by hand.
set -euo pipefail
cd "$(dirname "$0")/.."
NODE=":26.1.2-neoforge"
DIR=run/media
FRAMES="$DIR/screenshots"
OUT="$DIR/out"
CLIP="$OUT"
FPS=20
TIMEOUT=900
# Size caps: 8 MB for each of the clip files, aiming under them.
MAX_BYTES=$((8 * 1000 * 1000))
SAFETY=90  # percent of the cap to aim at
# The surf screenshot's default frame, as a share of the clip: on the pads, the PB ghost a hop ahead.
SURF_FRAME_PERCENT=70
# GIF sizes to try, widest first, until one fits (frames per second, width).
GIF_TRIES=("15 720" "12 640" "10 560" "10 480")

# A fresh copy of the test world, without anything a self-test built in it, and the self-test's settings.
rm -rf "$DIR/saves/surf" "$DIR/mcsurf" "$FRAMES"
mkdir -p "$DIR/saves" "$OUT" "$CLIP"
cp -r run/client/saves/surf "$DIR/saves/surf"
rm -f "$DIR"/saves/surf/mcsurf/*.graph.json "$DIR"/saves/surf/mcsurf/*.brushes "$DIR"/saves/surf/mcsurf/*.zones \
  "$DIR"/saves/surf/mcsurf/*.placements "$DIR"/saves/surf/mcsurf/*.loaded
[ -f "$DIR/options.txt" ] || cp run/selftest-sp/options.txt "$DIR/options.txt"
# Silent: OpenAL Soft's null output (a new game folder too) and the master volume at 0.
export ALSOFT_DRIVERS=null
grep -v "^soundCategory_master:" "$DIR/options.txt" > "$DIR/options.txt.partial"
echo "soundCategory_master:0.0" >> "$DIR/options.txt.partial"
mv "$DIR/options.txt.partial" "$DIR/options.txt"

# No maps in the jar's datapack: the maps folder then gets only the tutorial.
SURF_BUNDLE_MAPS=0 timeout "$TIMEOUT" ./gradlew "$NODE:runMedia" --console=plain > "$DIR/media.log" 2>&1 < /dev/null || true
grep "SELFTEST media" "$DIR/media.log" || { echo "no media lines: see $DIR/media.log" >&2; exit 1; }
grep -q "RESULT media:" "$DIR/media.log" || { echo "the recording didn't finish: see $DIR/media.log" >&2; exit 1; }
# Nothing private was on screen: no map files in its maps folder, no CS:S textures read.
if ls "$DIR"/mcsurf/maps/*.bsp > /dev/null 2>&1; then echo "a .bsp is in $DIR/mcsurf/maps: not using these pictures" >&2; exit 1; fi
grep -q "Map textures: off" "$DIR/media.log" || ! grep -q "Map textures:" "$DIR/media.log" \
  || { echo "map textures were read: not using these pictures" >&2; exit 1; }

n=$(ls "$FRAMES"/mcsurf-selftest-clip-*.png 2>/dev/null | wc -l)
[ "$n" -gt 0 ] || { echo "no clip frames in $FRAMES" >&2; exit 1; }
seconds=$(( (n + FPS - 1) / FPS ))
kbps=$(( MAX_BYTES * 8 / 1000 * SAFETY / 100 / seconds ))
ffmpeg -y -loglevel error -framerate "$FPS" -pattern_type glob -i "$FRAMES/mcsurf-selftest-clip-*.png" \
  -c:v libx264 -preset slow -b:v "${kbps}k" -maxrate "${kbps}k" -bufsize "$((kbps * 2))k" -pix_fmt yuv420p \
  -movflags +faststart "$CLIP/tutorial.mp4"
for t in "${GIF_TRIES[@]}"; do
  read -r fps width <<< "$t"
  ffmpeg -y -loglevel error -framerate "$FPS" -pattern_type glob -i "$FRAMES/mcsurf-selftest-clip-*.png" \
    -vf "fps=$fps,scale=$width:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=128:stats_mode=diff[p];[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle" \
    "$CLIP/tutorial.gif"
  [ "$(stat -c %s "$CLIP/tutorial.gif")" -le "$MAX_BYTES" ] && break
done
[ "$(stat -c %s "$CLIP/tutorial.gif")" -le "$MAX_BYTES" ] || { echo "tutorial.gif is over 8 MB at every size tried" >&2; exit 1; }

frame=$(printf "%04d" "${1:-$((n * SURF_FRAME_PERCENT / 100))}")
cp "$FRAMES/mcsurf-selftest-clip-$frame.png" "$OUT/screenshot-tutorial.png"
for s in builder settings pipes; do cp "$FRAMES/mcsurf-selftest-$s.png" "$OUT/screenshot-$s.png"; done
echo "$n frames; $(du -h "$CLIP/tutorial.mp4" | cut -f1) tutorial.mp4, $(du -h "$CLIP/tutorial.gif" | cut -f1) tutorial.gif in $CLIP"
ls -la "$OUT"/screenshot-*.png
