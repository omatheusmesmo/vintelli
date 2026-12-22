#!/usr/bin/env bash
# Records the animated demos of the project site from the real application.
# Usage: demos.sh <quarkus-run.jar | native runner> [output-dir]
# Every clip is a VHS tape that drives the TUI at 120x36 cells with the project's Nerd Font, in its own throwaway copy
# of HEAD that is a git repository whose working tree carries the changes an agent would leave behind, so the diff
# gutter and the rollback of a change are the real ones. No clip sees the tabs, layout or files another one left.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEMOS_DIR="$SCRIPT_DIR/demos"
RUNNER_ARGUMENT="${1:-}"
OUTPUT_DIR="${2:-$SCRIPT_DIR/../public/demos}"
FONT_FAMILY="${VINTELLI_DEMO_FONT:-JetBrainsMonoNL Nerd Font Mono}"
FONT_SIZE=14
WIDTH=1110
ROWS=36
MAX_SECONDS=15
mapfile -t CLIPS < "$DEMOS_DIR/clips.txt"
THEME='{ "name": "Vintelli Dark", "background": "#1E1F22", "foreground": "#BCBEC4", "black": "#1E1F22", "red": "#E06C75", "green": "#98C379", "yellow": "#E5C07B", "blue": "#61AFEF", "magenta": "#C678DD", "cyan": "#56B6C2", "white": "#BCBEC4", "brightBlack": "#6B7280", "brightRed": "#FF7B86", "brightGreen": "#B5E890", "brightYellow": "#FFD68A", "brightBlue": "#8AC8FF", "brightMagenta": "#DDA5F0", "brightWhite": "#FFFFFF", "selection": "#2F65CA", "cursor": "#BCBEC4" }'

die() {
  echo "demos: $*" >&2
  exit 1
}

[ -n "$RUNNER_ARGUMENT" ] || die "usage: demos.sh <quarkus-run.jar | native runner> [output-dir]"
for tool in vhs git python3 ffprobe; do
  command -v "$tool" >/dev/null || die "$tool is required"
done
case "$RUNNER_ARGUMENT" in
  *.jar)
    [ -f "$RUNNER_ARGUMENT" ] || die "runner jar not found: $RUNNER_ARGUMENT"
    RUNNER="$(cd "$(dirname "$RUNNER_ARGUMENT")" && pwd)/$(basename "$RUNNER_ARGUMENT")"
    LAUNCH_PREFIX="java --enable-native-access=ALL-UNNAMED"
    LAUNCH_SUFFIX="-jar $RUNNER"
    BUILD="JVM"
    ;;
  *)
    [ -x "$RUNNER_ARGUMENT" ] || die "native runner not found or not executable: $RUNNER_ARGUMENT"
    RUNNER="$(cd "$(dirname "$RUNNER_ARGUMENT")" && pwd)/$(basename "$RUNNER_ARGUMENT")"
    LAUNCH_PREFIX="$RUNNER"
    LAUNCH_SUFFIX=""
    BUILD="native"
    ;;
esac

REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/vintelli-demos.XXXXXX")"
cleanup() {
  if [ -z "${VINTELLI_DEMOS_KEEP_WORK:-}" ]; then
    rm -rf "$WORK"
  else
    echo "demos: work directory kept at $WORK" >&2
  fi
}
trap cleanup EXIT

prepare_clip() {
  local clip="$1" home="$WORK/$1" wrapper="app.sh"
  local project="$home/vintelli"
  mkdir -p "$project" "$home/bin" "$home/config" "$home/state"
  git -C "$REPO_ROOT" archive HEAD | tar -x -C "$project"
  git -C "$project" init -q -b main
  git -C "$project" add -A
  git -C "$project" -c user.name="Vintelli demos" -c user.email="demos@vintelli.invalid" commit -qm "HEAD"
  git -C "$project" apply "$DEMOS_DIR/agent.patch" || die "the agent patch does not apply to HEAD"
  [ "$clip" != startup ] || wrapper="startup.sh"
  fill "$clip" "$DEMOS_DIR/$wrapper" > "$home/bin/vintelli"
  chmod +x "$home/bin/vintelli"
}

fill() {
  sed -e "s|@WORK@|$WORK/$1|g" -e "s|@LAUNCH_PREFIX@|$LAUNCH_PREFIX|g" -e "s|@LAUNCH_SUFFIX@|$LAUNCH_SUFFIX|g" \
      -e "s|@BUILD@|$BUILD|g" -e "s|@CLIP@|$1|g" -e "s|@FONT@|$FONT_FAMILY|g" "$2"
}

case "$(basename "$OUTPUT_DIR")" in
  demos) ;;
  *) die "output directory must be named demos: $OUTPUT_DIR" ;;
esac
mkdir -p "$OUTPUT_DIR"
OUTPUT_REAL="$(cd "$OUTPUT_DIR" && pwd -P)"
rm -f "$OUTPUT_REAL"/*.webm "$OUTPUT_REAL"/*.gif "$OUTPUT_REAL"/*.png

settings() {
  cat <<EOF
Output $1.webm
Output $1.gif
Set Shell "bash"
Set FontFamily "$FONT_FAMILY"
Set FontSize $FONT_SIZE
Set Width $WIDTH
Set Rows $ROWS
Set Padding 0
Set Margin 0
Set Theme $THEME
Set TypingSpeed 40ms
Set WaitTimeout 90s
Set Framerate 30
EOF
}

# The recorded terminal must be the fixed 120x36 of the issue, so the size is probed with the settings of the clips.
settings probe > "$WORK/probe.tape"
cat >> "$WORK/probe.tape" <<EOF
Type "tput cols > $WORK/size.txt; tput lines >> $WORK/size.txt"
Enter
Sleep 1s
EOF
(cd "$WORK" && vhs probe.tape > "$WORK/probe.log" 2>&1) || die "the size probe failed: $(tail -3 "$WORK/probe.log")"
[ -s "$WORK/size.txt" ] || die "the size probe wrote no size"
cols="$(head -n 1 "$WORK/size.txt")"
lines="$(tail -n 1 "$WORK/size.txt")"
[ "$cols" = "120" ] && [ "$lines" = "36" ] || die "the terminal is ${cols}x${lines} cells, expected 120x36"

for clip in "${CLIPS[@]}"; do
  prepare_clip "$clip"
  settings "$clip" > "$WORK/$clip.tape"
  fill "$clip" "$DEMOS_DIR/$clip.tape" >> "$WORK/$clip.tape"
  (cd "$OUTPUT_REAL" && PATH="$WORK/$clip/bin:$PATH" vhs "$WORK/$clip.tape" > "$WORK/$clip.log" 2>&1) \
    || die "clip $clip failed: $(tail -3 "$WORK/$clip.log")"
  for ext in webm gif png; do
    [ -s "$OUTPUT_REAL/$clip.$ext" ] || die "clip $clip produced no $ext"
  done
  if ! duration="$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$OUTPUT_REAL/$clip.webm" 2>/dev/null)"; then
    die "ffprobe failed to read the duration of $clip.webm"
  fi
  [[ "$duration" =~ ^[0-9]+(\.[0-9]+)?$ ]] || die "invalid duration from ffprobe: $duration"
  awk -v d="$duration" -v max="$MAX_SECONDS" 'BEGIN { exit (d <= max ? 0 : 1) }' \
    || die "clip $clip lasts ${duration}s, the budget is ${MAX_SECONDS}s"
  echo "demos: $clip ${duration}s, webm $(wc -c < "$OUTPUT_REAL/$clip.webm") bytes," \
    "gif $(wc -c < "$OUTPUT_REAL/$clip.gif") bytes, poster $(wc -c < "$OUTPUT_REAL/$clip.png") bytes"
done
echo "demos: wrote ${#CLIPS[@]} clips to $OUTPUT_REAL"
