# Animated demos of the site

The home page shows four short clips of the real application: the startup, Go to File and Search Everywhere, the
review of an agent's changes with one rollback, and the editor with the diff gutter. They are recorded by the `Site`
workflow, in the same job that takes the still captures, so they are refreshed by the same path filter.

## How a clip is recorded

`site/capture/demos.sh <quarkus-run.jar | native runner>` runs one VHS tape per clip:

- The application runs at 120x36 cells with the project's Nerd Font (`JetBrainsMonoNL Nerd Font Mono`) and the dark
  theme, so the frames match the still captures. The script probes the terminal size with the same settings and stops
  when it is not 120x36.
- Each clip gets its own throwaway `git archive` copy of `HEAD` in a directory named `vintelli`, made a git
  repository, with `site/capture/demos/agent.patch` applied to the working tree. The patch stands in for the files an
  agent wrote, so the diff gutter, the change navigation and the rollback are the real ones.
- Each clip also gets an empty `vintelli.config.dir` (editor tabs, unsaved text, layout, breakpoints, run
  selection) and `XDG_STATE_HOME` (instance registry), so it never shows what another clip or your own sessions left.
- The command on screen is `vintelli`: the clip's wrapper is put on `PATH` under that name. The startup clip types
  it on camera; the other clips stay hidden until the project tree is drawn.
- Every clip is written as WebM and as a GIF fallback, with a PNG poster frame, to `site/public/demos/`. A clip that
  lasts more than 15 seconds fails the script.
- The startup clip measures the time from the command to the first frame with a watcher that reads the application's
  log, and prints it after the application exits. The number is never scripted.

The tapes are in `site/capture/demos/`: `startup.tape`, `search.tape`, `review.tape` and `editor.tape`. `app.sh` and
`startup.sh` are the wrappers installed as `vintelli`, with `@WORK@`, `@LAUNCH_PREFIX@`, `@LAUNCH_SUFFIX@` and `@BUILD@` filled by
the script.

## Re-record a clip locally

You need VHS 2.x, `ffprobe`, git, python3, a Chromium or Chrome for VHS, and the pinned Nerd Font installed for
fontconfig:

```bash
bash site/fonts/build_fonts.sh --install
./mvnw -pl vintelli-app -am package -DskipTests
bash site/capture/demos.sh vintelli-app/target/quarkus-app/quarkus-run.jar
bash site/check.sh
```

Environment variables:

- `VINTELLI_DEMO_FONT`: the font family the clips render with, `JetBrainsMonoNL Nerd Font Mono` by default.
- `VINTELLI_DEMOS_KEEP_WORK`: when set, the script keeps its work directory and prints its path.
- `VINTELLI_FONT_INSTALL_DIR`: where `build_fonts.sh --install` puts the font files, `~/.local/share/fonts` by default.

A native runner works the same way: `bash site/capture/demos.sh vintelli-app/target/vintelli-1.0.0-SNAPSHOT-runner`.
The startup clip then prints `native build`.

`site/check.sh` fails when a clip is missing, empty or over its size budget
(`site/capture/demo_checks.py`, 2 MB for a WebM, 4 MB for a GIF, 400 KB for a poster).

## Add a clip

1. Write `site/capture/demos/<name>.tape` with the keys of the clip. `Wait+Screen@<timeout> /<regexp>/` waits for
   text on the screen, `Hide` before `Type "vintelli"` and `Show` after the wait for the application keep the shell
   out of the picture, and `Screenshot <name>.png` takes the poster. `test_demo_recording.py` checks this.
2. Add `<name>` to `site/capture/demos/clips.txt`, the one list `demos.sh` and `demo_checks.py` read.
3. Add the figure to `site/content/index.html`. A clip that shows a number must take it from the run.
