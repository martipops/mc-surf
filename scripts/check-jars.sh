#!/usr/bin/env bash
# Checks the built jars: exactly one readable jar per version node, and none holding third-party game assets (maps,
# textures, models, replays). CI and the release workflow run it after the build; the release then copies exactly
# the jars this checks (the same JARS_GLOB).
#   scripts/check-jars.sh [expected node count]
set -euo pipefail
cd "$(dirname "$0")/.."
EXPECTED="${1:-}"
# The one list of jars: the release workflow uses this same glob.
JARS_GLOB='versions/*/build/libs/*.jar'
BAD_EXT='\.(bsp|vpk|vtf|vmt|mdl|phy|vvd|vtx|dem|mtv|nav)$'
shopt -s nullglob
# shellcheck disable=SC2206
jars=($JARS_GLOB)
[ ${#jars[@]} -gt 0 ] || { echo "no jars match $JARS_GLOB" >&2; exit 1; }
fail=0
declare -A per_node=()
for j in "${jars[@]}"; do
  node=$(basename "$(dirname "$(dirname "$(dirname "$j")")")")
  per_node[$node]=$(( ${per_node[$node]:-0} + 1 ))
  if ! unzip -tq "$j" >/dev/null 2>&1; then echo "FAIL $j isn't a readable archive"; fail=1; continue; fi
  listing=$(unzip -Z1 "$j") || { echo "FAIL $j can't be listed"; fail=1; continue; }
  bad=$(grep -i -E "$BAD_EXT" <<<"$listing" || true)
  if [ -n "$bad" ]; then echo "FAIL $j holds game assets: $(tr '\n' ' ' <<<"$bad")"; fail=1; else echo "ok   $j"; fi
done
for node in "${!per_node[@]}"; do
  [ "${per_node[$node]}" -eq 1 ] || { echo "FAIL $node has ${per_node[$node]} jars, expected exactly 1"; fail=1; }
done
if [ -n "$EXPECTED" ] && [ ${#per_node[@]} -ne "$EXPECTED" ]; then
  echo "FAIL expected $EXPECTED nodes with a jar, found ${#per_node[@]}"; fail=1
fi
exit $fail
