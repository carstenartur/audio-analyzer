#!/usr/bin/env python3
"""Exercise the actual Maven release/SCM plugins in an isolated local Git fixture."""

from __future__ import annotations

import argparse
import copy
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
NS = "{http://maven.apache.org/POM/4.0.0}"
METADATA = ("CITATION.cff", "CITATION.md", ".zenodo.json", "codemeta.json")
POMS = ("pom.xml", "ordinary/pom.xml", "profile-only/pom.xml")
RELEASE_PLUGIN = "org.apache.maven.plugins:maven-release-plugin:3.3.1"


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def git(root: Path, *arguments: str) -> str:
    return subprocess.check_output(["git", *arguments], cwd=root, text=True).strip()


def check_git_ancestry_regression() -> None:
    with tempfile.TemporaryDirectory(prefix="audio-release-ancestry-") as directory:
        root = Path(directory)
        git(root, "init", "-b", "ancestry")
        git(root, "config", "user.name", "Release Rehearsal")
        git(root, "config", "user.email", "release-rehearsal@example.invalid")
        git(root, "config", "commit.gpgsign", "false")
        git(root, "config", "tag.gpgsign", "false")
        commits = []
        for label in ("Selected source", "Release", "Next development"):
            git(root, "commit", "--allow-empty", "-m", label)
            commits.append(git(root, "rev-parse", "HEAD"))
        source, release, development = commits
        git(root, "tag", "-a", "v0.1.0", release, "-m", "Release 0.1.0")
        newer_source = git(root, "commit-tree", source + "^{tree}", "-p", source, "-m", "Newer source")
        merge_release = git(
            root, "commit-tree", release + "^{tree}", "-p", source, "-p", newer_source, "-m", "Merge release"
        )
        merge_development = git(
            root, "commit-tree", development + "^{tree}", "-p", release, "-p", newer_source, "-m", "Merge development"
        )
        cases = (
            (source, "v0.1.0", development, None),
            (newer_source, "v0.1.0", development, "Release commit"),
            (source, merge_release, development, "Release commit"),
            (source, "v0.1.0", merge_development, "Next-development commit"),
        )
        for selected, tagged, next_commit, rejected in cases:
            result = subprocess.run(
                [sys.executable, str(ROOT / ".github/scripts/check-release-ancestry.py"), selected, tagged, next_commit],
                cwd=root, text=True, capture_output=True,
            )
            if rejected is None:
                check(result.returncode == 0, f"Matching release source was rejected: {result.stderr}")
            else:
                check(result.returncode != 0 and rejected in result.stderr, f"Invalid ancestry was not rejected: {result.stderr}")
        print("Git ancestry regression passed: exact source accepted; stale tag and merge parents rejected.")


def element(parent: ET.Element, name: str, text: str | None = None) -> ET.Element:
    child = ET.SubElement(parent, NS + name)
    child.text = text
    return child


def create_fixture(root: Path, command: list[str], legacy_goals: bool = False) -> None:
    ET.register_namespace("", NS[1:-1])
    source = ET.parse(ROOT / "pom.xml").getroot()
    pom = ET.Element(NS + "project")
    for name, value in (
        ("modelVersion", "4.0.0"),
        ("groupId", "audioin"),
        ("artifactId", "audioin-parent"),
        ("version", "0.1.0-SNAPSHOT"),
        ("packaging", "pom"),
    ):
        element(pom, name, value)
    scm = element(pom, "scm")
    for name in ("connection", "developerConnection"):
        element(scm, name, "scm:git:" + root.as_uri())
    element(scm, "tag", "HEAD")
    properties = element(pom, "properties")
    element(properties, "project.build.outputTimestamp", "2026-01-01T00:00:00Z")
    element(
        properties, "spotless-maven-plugin.version",
        source.findtext(f"{NS}properties/{NS}spotless-maven-plugin.version"),
    )
    element(element(pom, "modules"), "module", "ordinary")
    plugins = element(element(pom, "build"), "plugins")
    release = next(
        plugin for plugin in source.findall(f"{NS}build/{NS}plugins/{NS}plugin")
        if plugin.findtext(NS + "artifactId") == "maven-release-plugin"
    )
    fixture_release = copy.deepcopy(release)
    # Replace only the application lifecycle with validate. Preserve production
    # formatting goals and check the actual rewritten files before each commit.
    preparation = fixture_release.find(f"{NS}configuration/{NS}preparationGoals")
    preparation.text = preparation.text.replace("clean verify", "validate spotless:check")
    completion = fixture_release.find(f"{NS}configuration/{NS}completionGoals")
    completion.text = completion.text.replace("validate", "validate spotless:check")
    if legacy_goals:
        preparation.text = preparation.text.replace("spotless:apply ", "")
        completion.text = completion.text.replace("spotless:apply ", "")
    plugins.append(fixture_release)
    spotless = next(
        plugin for plugin in source.findall(f"{NS}build/{NS}plugins/{NS}plugin")
        if plugin.findtext(NS + "artifactId") == "spotless-maven-plugin"
    )
    plugins.append(copy.deepcopy(spotless))
    profiles = element(pom, "profiles")
    metadata_profile = next(
        profile for profile in source.findall(f"{NS}profiles/{NS}profile")
        if profile.findtext(NS + "id") == "release-metadata"
    )
    profiles.append(copy.deepcopy(metadata_profile))
    screenshot = element(profiles, "profile")
    element(screenshot, "id", "screenshot-tests")
    element(element(screenshot, "modules"), "module", "profile-only")
    ET.indent(pom)
    ET.ElementTree(pom).write(root / "pom.xml", encoding="utf-8", xml_declaration=True)
    for module in ("ordinary", "profile-only"):
        directory = root / module
        directory.mkdir()
        (directory / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
            '<parent><groupId>audioin</groupId><artifactId>audioin-parent</artifactId>'
            '<version>0.1.0-SNAPSHOT</version></parent>'
            f'<artifactId>{module}</artifactId><packaging>pom</packaging></project>\n'
        )
    for name in METADATA:
        shutil.copy2(ROOT / name, root / name)
    scripts = root / ".github/scripts"
    scripts.mkdir(parents=True)
    for name in ("stage-release-metadata.py", "update-release-metadata.py"):
        shutil.copy2(ROOT / ".github/scripts" / name, scripts / name)
    (root / ".gitignore").write_text("target/\nrelease.properties\n*.releaseBackup\n")
    git(root, "init", "-b", "rehearsal")
    git(root, "config", "user.name", "Release Rehearsal")
    git(root, "config", "user.email", "release-rehearsal@example.invalid")
    git(root, "config", "commit.gpgsign", "false")
    git(root, "config", "tag.gpgsign", "false")
    git(root, "remote", "add", "origin", root.as_uri())
    # Start from a genuinely formatter-clean source so the legacy failure proves
    # that Maven's POM rewriting, rather than fixture construction, causes it.
    subprocess.run(command + ["spotless:apply", "spotless:check"], cwd=root, check=True)
    git(root, "add", ".")
    git(root, "commit", "-m", "Initial release fixture")


def check_commit(root: Path, ref: str, version: str, released: bool) -> None:
    changed = set(git(root, "diff-tree", "--no-commit-id", "--name-only", "-r", ref).splitlines())
    check(changed == set(POMS + METADATA), f"{ref}: unexpected commit files: {changed}")
    for path in POMS:
        pom = ET.fromstring(git(root, "show", f"{ref}:{path}"))
        field = NS + "version" if path == "pom.xml" else f"{NS}parent/{NS}version"
        check(pom.findtext(field) == version, f"{ref}: wrong version in {path}")
    cff = git(root, "show", f"{ref}:CITATION.cff")
    check(f'version: "{version}"' in cff, f"{ref}: wrong CFF version")
    check(("date-released:" in cff) == released, f"{ref}: wrong CFF date state")
    citation = git(root, "show", f"{ref}:CITATION.md")
    check(f"Version {version}." in citation, f"{ref}: wrong preferred citation")
    check(f"{{{version}}}" in citation, f"{ref}: wrong BibTeX version")
    check(("  date " in citation) == released, f"{ref}: wrong BibTeX date state")
    for path, date_field in ((".zenodo.json", "publication_date"), ("codemeta.json", "datePublished")):
        data = json.loads(git(root, "show", f"{ref}:{path}"))
        check(data["version"] == version, f"{ref}: wrong version in {path}")
        check((date_field in data) == released, f"{ref}: wrong date state in {path}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--maven", type=Path, default=ROOT / "mvnw")
    parser.add_argument("--local-repository", type=Path)
    args = parser.parse_args()
    check_git_ancestry_regression()
    command = [str(args.maven.resolve()), "-B", "-ntp", "-Pscreenshot-tests"]
    if args.local_repository:
        command.append(f"-Dmaven.repo.local={args.local_repository.resolve()}")
    prepare = command + [
        RELEASE_PLUGIN + ":prepare",
        "-Dresume=false", "-DpushChanges=false", "-DautoVersionSubmodules=true",
        "-DreleaseVersion=0.1.0", "-DdevelopmentVersion=0.1.1-SNAPSHOT", "-Dtag=v0.1.0",
    ]
    with tempfile.TemporaryDirectory(prefix="audio-release-legacy-") as directory:
        root = Path(directory)
        create_fixture(root, command, legacy_goals=True)
        legacy = subprocess.run(prepare, cwd=root, text=True, capture_output=True)
        output = legacy.stdout + legacy.stderr
        check(
            legacy.returncode != 0 and "format violations" in output
            and "pom.xml" in output and "<importOrder" in output,
            "Expected Maven's legacy POM-formatting failure:\n" + output[-12000:],
        )
        check(git(root, "rev-list", "--count", "HEAD") == "1", "Legacy failure created a release commit")
        check(not git(root, "tag", "--list"), "Legacy failure created a tag")
        print("Legacy regression reproduced: Maven rewrote clean empty XML elements; Spotless rejected the POM.")
        for line in output.splitlines():
            if any(marker in line for marker in ("format violations", "<importOrder", "<removeUnusedImports", "<flexmark")):
                print(line)
    with tempfile.TemporaryDirectory(prefix="audio-release-rehearsal-") as directory:
        root = Path(directory)
        create_fixture(root, command)
        source_commit = git(root, "rev-parse", "HEAD")
        print(f"Rehearsing actual Maven release commits in {root}", flush=True)
        subprocess.run(prepare, cwd=root, check=True)
        check(git(root, "rev-list", "--count", "HEAD") == "3", "Hooks must not create extra commits")
        check(git(root, "cat-file", "-t", "refs/tags/v0.1.0") == "tag", "Maven tag is not annotated")
        release_commit = git(root, "rev-parse", "v0.1.0^{commit}")
        subprocess.run(
            [sys.executable, str(ROOT / ".github/scripts/check-release-ancestry.py"), source_commit, release_commit, "HEAD"],
            cwd=root, check=True,
        )
        check_commit(root, "v0.1.0", "0.1.0", True)
        check_commit(root, "HEAD", "0.1.1-SNAPSHOT", False)
        subprocess.run(command + ["spotless:check"], cwd=root, check=True)
        check(not git(root, "status", "--porcelain", "--untracked-files=no"), "Tracked checkout is dirty")
        perform = command + [RELEASE_PLUGIN + ":perform", "-DlocalCheckout=true", "-Dgoals=validate spotless:check"]
        subprocess.run(perform, cwd=root, check=True)
        checkout = root / "target/checkout"
        check(git(checkout, "rev-parse", "HEAD") == release_commit, "perform checked out the wrong tag")
        check(
            ET.parse(checkout / "pom.xml").findtext(NS + "version") == "0.1.0",
            "perform built a development version",
        )
        # Exercise the fresh-run descriptor used by release.sh, without pretending
        # that preparation ran in the new process.
        shutil.rmtree(checkout)
        (root / "release.properties").write_text(
            f"scm.url=scm:git:{root.as_uri()}\nscm.tag=v0.1.0\n"
        )
        subprocess.run(perform, cwd=root, check=True)
        check(git(checkout, "rev-parse", "HEAD") == release_commit, "Recovery selected the wrong tag")
        print("Release rehearsal passed: both Maven commits are formatter-clean; profile module, metadata and tag recovery checked.")


if __name__ == "__main__":
    main()
