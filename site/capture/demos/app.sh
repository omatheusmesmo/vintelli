#!/usr/bin/env bash
# Starts the application in the throwaway copy of the repository. The placeholders are filled by demos.sh.
cd "@WORK@/repo" || exit 1
exec @LAUNCH_PREFIX@ -Dvintelli.tui.theme=dark -Dvintelli.icons=nerd \
  -Dquarkus.log.file.enabled=true -Dquarkus.log.file.level=INFO -Dquarkus.log.file.path="@WORK@/vintelli.log" \
  @LAUNCH_SUFFIX@ --tui
