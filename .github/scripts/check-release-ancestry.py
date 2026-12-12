#!/usr/bin/env python3
"""Require the exact source -> release -> development chain created by Maven."""

import argparse
import subprocess


def git(*arguments: str) -> str:
    return subprocess.check_output(["git", *arguments], text=True).strip()


def require_parent(commit: str, parent: str, label: str) -> None:
    parents = git("show", "--no-patch", "--format=%P", commit).split()
    if parents != [parent]:
        raise SystemExit(
            f"{label} must have exactly one parent ({parent}); "
            f"found {', '.join(parents) or 'none'}"
        )


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source_commit")
    parser.add_argument("release_commit")
    parser.add_argument("next_commit")
    args = parser.parse_args()
    source, release, development = (
        git("rev-parse", "--verify", "--end-of-options", ref + "^{commit}")
        for ref in (args.source_commit, args.release_commit, args.next_commit)
    )
    require_parent(release, source, "Release commit")
    require_parent(development, release, "Next-development commit")


if __name__ == "__main__":
    main()
