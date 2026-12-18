#!/usr/bin/env python3
"""Checks the animated demos of the site: every clip exists, is not empty and stays under its size budget.

Usage: demo_checks.py <demos-dir>
"""
import sys
from pathlib import Path

CLIPS_FILE = Path(__file__).parent / "demos" / "clips.txt"
CLIPS = tuple(line.strip() for line in CLIPS_FILE.read_text().splitlines() if line.strip())
FORMATS = (("webm", 2_000_000), ("gif", 4_000_000), ("png", 400_000))


def check(demos_dir):
    """The problems of a demos directory, one sentence each; an empty list means the set is complete."""
    problems = []
    for clip in CLIPS:
        for suffix, budget in FORMATS:
            path = demos_dir / f"{clip}.{suffix}"
            if not path.is_file():
                problems.append(f"{path.name} is missing")
                continue
            size = path.stat().st_size
            if size == 0:
                problems.append(f"{path.name} is empty")
            elif size > budget:
                problems.append(f"{path.name} is {size} bytes, the budget is {budget}")
    return problems


def main(argv):
    if len(argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    problems = check(Path(argv[1]))
    for problem in problems:
        print(f"demo check: {problem}", file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
