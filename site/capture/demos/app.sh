#!/usr/bin/env bash
# Starts the application in the throwaway copy of the repository, with the private state of its clip. Installed as
# `vintelli` on the PATH of the clip; the placeholders are filled by demos.sh.
cd "@WORK@/vintelli" || exit 1
export XDG_STATE_HOME="@WORK@/state"
exec @LAUNCH_PREFIX@ -Dvintelli.config.dir="@WORK@/config" -Dvintelli.tui.theme=dark -Dvintelli.icons=nerd \
  -Dquarkus.log.file.enabled=true -Dquarkus.log.file.level=INFO -Dquarkus.log.file.path="@WORK@/vintelli.log" \
  @LAUNCH_SUFFIX@ --tui
