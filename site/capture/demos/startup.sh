#!/usr/bin/env bash
# Runs the application in the foreground while a watcher measures the time from the command to the first frame and
# writes it to a file, which is printed once the application exits. Installed as `vintelli` on the PATH of the
# startup clip; the placeholders are filled by demos.sh.
cd "@WORK@/vintelli" || exit 1
export XDG_STATE_HOME="@WORK@/state"
trap ':' INT
LOG="@WORK@/vintelli.log"
FIRST="@WORK@/first-frame.txt"
EXITED="@WORK@/app-exited"
rm -f "$LOG" "$FIRST" "$EXITED"
(
  started=$(python3 -c 'import time; print(time.monotonic_ns())')
  while ! grep -q "First frame drawn" "$LOG" 2>/dev/null; do
    if [ -e "$EXITED" ]; then
      echo "first frame not detected, the application exited" > "$FIRST"
      exit 0
    fi
    sleep 0.02
  done
  elapsed=$(( ($(python3 -c 'import time; print(time.monotonic_ns())') - started) / 1000000 ))
  echo "first frame after ${elapsed} ms (@BUILD@ build)" > "$FIRST"
) &
watcher=$!
@LAUNCH_PREFIX@ -Dvintelli.config.dir="@WORK@/config" -Dvintelli.tui.theme=dark -Dvintelli.icons=nerd \
  -Dquarkus.log.file.enabled=true -Dquarkus.log.file.level=INFO -Dquarkus.log.file.path="$LOG" \
  @LAUNCH_SUFFIX@ --tui
: > "$EXITED"
wait "$watcher"
clear
cat "$FIRST"
