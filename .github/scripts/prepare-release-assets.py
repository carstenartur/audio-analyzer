#!/usr/bin/env python3
"""Validate and stage the desktop bundle and executable Workbench release assets."""

from __future__ import annotations

import argparse
import hashlib
from pathlib import Path
import re
import shutil
import tempfile
from urllib.parse import unquote, urlsplit
import zipfile


DESKTOP_MAIN = "org.hammer.ExperimentWorkbenchLauncher"
BOOT_MAIN = "org.springframework.boot.loader.launch.JarLauncher"
WORKBENCH_MAIN = "org.hammer.audio.app.WorkbenchApplication"
MANIFEST = "META-INF/MANIFEST.MF"


def read_manifest(data: bytes) -> dict[str, str]:
    """Read only the main section, unfolding bytes before decoding UTF-8 values."""
    lines: list[bytes] = []
    for line in data.replace(b"\r\n", b"\n").replace(b"\r", b"\n").split(b"\n"):
        if not line:
            break
        if line.startswith(b" "):
            if not lines:
                raise ValueError("Manifest continuation without an attribute")
            lines[-1] += line[1:]
        else:
            lines.append(line)
    attributes: dict[str, str] = {}
    for line in lines:
        name, separator, value = line.partition(b": ")
        if not separator or not re.fullmatch(rb"[A-Za-z0-9][A-Za-z0-9_-]*", name):
            raise ValueError("Invalid manifest attribute")
        key = name.decode("ascii").lower()
        if key in attributes:
            raise ValueError(f"Duplicate manifest attribute: {key}")
        attributes[key] = value.decode("utf-8")
    if attributes.get("manifest-version") != "1.0":
        raise ValueError("Manifest-Version: 1.0 is required")
    return attributes


def validate_jar(
    path: Path, main_class: str | None = None, start_class: str | None = None
) -> dict[str, str]:
    """Check ZIP integrity and the launch manifest/layout of executable JARs."""
    if not path.is_file():
        raise ValueError(f"Required JAR is missing: {path}")
    try:
        with zipfile.ZipFile(path) as archive:
            bad_entry = archive.testzip()
            if bad_entry is not None:
                raise ValueError(f"Corrupt JAR entry in {path}: {bad_entry}")
            names = archive.namelist()
            # A library JAR may legitimately omit its manifest; executable JARs may not.
            if MANIFEST not in names and main_class is None:
                return {}
            if names.count(MANIFEST) != 1:
                raise ValueError(f"JAR must contain exactly one {MANIFEST}: {path}")
            attributes = read_manifest(archive.read(MANIFEST))
            if main_class is not None:
                if attributes.get("main-class") != main_class:
                    raise ValueError(f"{path} must declare Main-Class: {main_class}")
                require_class(archive, main_class, "", path)
            if start_class is not None:
                if attributes.get("start-class") != start_class:
                    raise ValueError(f"{path} must declare Start-Class: {start_class}")
                require_class(archive, start_class, "BOOT-INF/classes/", path)
                libraries = [entry for entry in archive.infolist()
                             if entry.filename.startswith("BOOT-INF/lib/") and entry.filename.endswith(".jar")]
                if not libraries:
                    raise ValueError(f"Workbench JAR has no embedded BOOT-INF/lib dependencies: {path}")
                for library in libraries:
                    try:
                        with archive.open(library) as incoming, zipfile.ZipFile(incoming) as embedded:
                            bad_entry = embedded.testzip()
                            if bad_entry is not None:
                                raise ValueError(
                                    f"Corrupt embedded JAR entry in {path}!/{library.filename}: {bad_entry}"
                                )
                    except (zipfile.BadZipFile, UnicodeError, RuntimeError, NotImplementedError) as error:
                        raise ValueError(
                            f"Invalid embedded JAR in {path}!/{library.filename}: {error}"
                        ) from error
            return attributes
    except (zipfile.BadZipFile, UnicodeError, RuntimeError, NotImplementedError) as error:
        raise ValueError(f"Invalid JAR {path}: {error}") from error


def require_class(archive: zipfile.ZipFile, class_name: str, prefix: str, path: Path) -> None:
    name = prefix + class_name.replace(".", "/") + ".class"
    try:
        entry = archive.getinfo(name)
    except KeyError as error:
        raise ValueError(f"Launch class is missing from {path}: {name}") from error
    if entry.is_dir() or entry.file_size == 0:
        raise ValueError(f"Launch class is empty in {path}: {name}")


def check_classpath(attributes: dict[str, str], libraries: list[Path]) -> None:
    entries = attributes.get("class-path", "").split()
    if not entries:
        raise ValueError("Desktop manifest has no Class-Path for its runtime libraries")
    included = {f"lib/{path.name}" for path in libraries}
    for entry in entries:
        url = urlsplit(entry)
        decoded = unquote(url.path, encoding="utf-8", errors="strict")
        if (url.scheme or url.netloc or url.query or url.fragment
                or not re.fullmatch(r"lib/[^/\\]+\.jar", decoded)):
            raise ValueError(f"Desktop Class-Path must refer to bundled lib/*.jar files: {entry}")
        if decoded not in included:
            raise ValueError(f"Missing desktop manifest dependency: {entry}")


def zip_entry(name: str) -> zipfile.ZipInfo:
    entry = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
    entry.create_system = 3
    entry.external_attr = 0o100644 << 16
    entry.compress_type = zipfile.ZIP_DEFLATED
    return entry


def desktop_readme(version: str) -> str:
    return f"""Audio Analyzer {version} - Desktop

Requires Java 25 and a graphical desktop session.

Extract the entire ZIP. Open a terminal in this directory and run:

    java -jar audio-app-{version}.jar

Keep the lib directory beside the application JAR. Do not copy only the JAR.
All bundled application and library JARs are unchanged build outputs.

The separate web/server asset is audio-analyzer-workbench-{version}.jar:

    java -jar audio-analyzer-workbench-{version}.jar

For Workbench server configuration, see docs/getting-started.md in the source
repository. SHA256SUMS in the release verifies the ZIP and Workbench JAR.
"""


def prepare_assets(build_root: Path, version: str, output_dir: Path) -> list[Path]:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]*", version):
        raise ValueError("Version must be a nonempty, portable filename component")
    output_dir = output_dir.resolve()
    if output_dir.exists() and (not output_dir.is_dir() or any(output_dir.iterdir())):
        raise ValueError(f"Output directory must be absent or empty: {output_dir}")

    target = build_root.resolve() / "audio-app" / "target"
    desktop = target / f"audio-app-{version}.jar"
    workbench = target / f"audio-app-{version}-workbench.jar"
    attributes = validate_jar(desktop, DESKTOP_MAIN)
    validate_jar(workbench, BOOT_MAIN, WORKBENCH_MAIN)
    libraries = sorted((target / "lib").glob("*.jar"))
    if not libraries:
        raise ValueError(f"Desktop runtime lib directory contains no JARs: {target / 'lib'}")
    check_classpath(attributes, libraries)
    for library in libraries:
        validate_jar(library)

    bundle_name = f"audio-analyzer-desktop-{version}"
    asset_names = [f"{bundle_name}.zip", f"audio-analyzer-workbench-{version}.jar"]
    output_dir.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".release-assets-", dir=output_dir.parent) as temporary:
        staging = Path(temporary) / "assets"
        staging.mkdir()
        with zipfile.ZipFile(staging / asset_names[0], "w") as archive:
            files = [(desktop, desktop.name)] + [(path, f"lib/{path.name}") for path in libraries]
            for source, relative in files:
                with source.open("rb") as incoming, archive.open(zip_entry(f"{bundle_name}/{relative}"), "w") as outgoing:
                    shutil.copyfileobj(incoming, outgoing)
            archive.writestr(zip_entry(f"{bundle_name}/README.txt"), desktop_readme(version).encode("utf-8"))
        shutil.copyfile(workbench, staging / asset_names[1])
        checksums = []
        for name in asset_names:
            with (staging / name).open("rb") as artifact:
                checksums.append(f"{hashlib.file_digest(artifact, 'sha256').hexdigest()}  {name}\n")
        (staging / "SHA256SUMS").write_text("".join(checksums), encoding="ascii")
        if output_dir.exists():
            output_dir.rmdir()
        staging.rename(output_dir)
    return [output_dir / name for name in [*asset_names, "SHA256SUMS"]]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--build-root", type=Path, required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    arguments = parser.parse_args()
    try:
        assets = prepare_assets(arguments.build_root, arguments.version, arguments.output_dir)
    except (ValueError, OSError) as error:
        parser.exit(1, f"Release assets not prepared: {error}\n")
    for asset in assets:
        print(asset)


if __name__ == "__main__":
    main()
