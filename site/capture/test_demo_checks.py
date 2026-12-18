import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import demo_checks  # noqa: E402


class DemoChecksTest(unittest.TestCase):

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.demos = Path(temporary.name)
        for clip in demo_checks.CLIPS:
            for suffix, _ in demo_checks.FORMATS:
                (self.demos / f"{clip}.{suffix}").write_bytes(b"clip")

    def test_a_complete_set_under_the_budget_has_no_problem(self):
        self.assertEqual([], demo_checks.check(self.demos))

    def test_a_missing_clip_is_reported(self):
        (self.demos / "review.webm").unlink()

        self.assertEqual(["review.webm is missing"], demo_checks.check(self.demos))

    def test_an_empty_clip_is_reported(self):
        (self.demos / "editor.gif").write_bytes(b"")

        self.assertEqual(["editor.gif is empty"], demo_checks.check(self.demos))

    def test_an_oversized_clip_is_reported(self):
        budget = dict(demo_checks.FORMATS)["webm"]
        (self.demos / "startup.webm").write_bytes(b"x" * (budget + 1))

        self.assertEqual([f"startup.webm is {budget + 1} bytes, the budget is {budget}"],
                         demo_checks.check(self.demos))

    def test_the_command_fails_on_a_missing_clip_and_passes_on_a_complete_set(self):
        complete = demo_checks.main(["demo_checks.py", str(self.demos)])
        (self.demos / "search.png").unlink()
        incomplete = demo_checks.main(["demo_checks.py", str(self.demos)])

        self.assertEqual(0, complete)
        self.assertEqual(1, incomplete)
