import unittest
from pathlib import Path

CAPTURE = Path(__file__).resolve().parent
DEMOS = CAPTURE / "demos"
CLIPS = [line.strip() for line in (DEMOS / "clips.txt").read_text().splitlines() if line.strip()]
APP_DRAWN = "Wait+Screen@90s /vintelli-tui/"


def commands(clip):
    return (DEMOS / f"{clip}.tape").read_text().splitlines()


class DemoRecordingTest(unittest.TestCase):

    def test_the_only_command_typed_into_the_shell_is_vintelli(self):
        for clip in CLIPS:
            with self.subTest(clip=clip):
                lines = commands(clip)
                launch = lines[:lines.index("Enter")]

                self.assertIn('Type "vintelli"', launch)
                self.assertNotIn("@WORK@", "\n".join(lines))

    def test_every_clip_but_the_startup_is_shown_only_once_the_application_is_drawn(self):
        for clip in CLIPS:
            if clip == "startup":
                continue
            with self.subTest(clip=clip):
                lines = commands(clip)

                self.assertEqual("Hide", lines[0])
                self.assertLess(lines.index(APP_DRAWN), lines.index("Show"))

    def test_the_recorded_project_is_named_vintelli_with_private_state(self):
        for wrapper in ("app.sh", "startup.sh"):
            with self.subTest(wrapper=wrapper):
                script = (DEMOS / wrapper).read_text()

                self.assertIn('cd "@WORK@/vintelli"', script)
                self.assertIn('-Dvintelli.config.dir="@WORK@/config"', script)
                self.assertIn('XDG_STATE_HOME="@WORK@/state"', script)

    def test_every_clip_is_prepared_on_its_own(self):
        script = (CAPTURE / "demos.sh").read_text()
        loop = script[script.index('for clip in "${CLIPS[@]}"; do'):]

        self.assertIn('prepare_clip "$clip"', loop)

    def test_the_still_captures_use_a_project_named_vintelli_with_private_state(self):
        script = (CAPTURE / "capture.sh").read_text()

        self.assertIn('PROJECT="$WORK/vintelli"', script)
        self.assertIn("-Dvintelli.config.dir='$WORK/config'", script)
        self.assertIn("XDG_STATE_HOME='$WORK/state'", script)

    def test_the_still_captures_run_in_a_git_repository(self):
        script = (CAPTURE / "capture.sh").read_text()

        self.assertIn('git -C "$PROJECT" init -q -b main', script)
        self.assertIn('commit -qm "HEAD"', script)
