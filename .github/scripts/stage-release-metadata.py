#!/usr/bin/env python3
"""Stage the four metadata files for the Maven Git provider's next commit."""

from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

METADATA = ("CITATION.cff", "CITATION.md", ".zenodo.json", "codemeta.json")


def main() -> None:
    root = Path.cwd().resolve()
    git_root = subprocess.check_output(
        ["git", "rev-parse", "--show-toplevel"], text=True, cwd=root
    ).strip()
    if Path(git_root).resolve() != root:
        raise SystemExit("Release metadata must be staged from the repository root")
    version = ET.parse(root / "pom.xml").findtext(
        "{http://maven.apache.org/POM/4.0.0}version", ""
    ).strip()
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-SNAPSHOT)?", version):
        raise SystemExit(f"Unsupported root POM version: {version!r}")
    command = [sys.executable, str(Path(__file__).with_name("update-release-metadata.py")), version]
    if not version.endswith("-SNAPSHOT"):
        command.append("--release")
    subprocess.run(command, cwd=root, check=True)
    # gitexe commits its index after adding the reactor POMs. Do not create a
    # separate commit: the metadata must belong to Maven's release/dev commits.
    subprocess.run(["git", "add", "--", *METADATA], cwd=root, check=True)


if __name__ == "__main__":
    main()
