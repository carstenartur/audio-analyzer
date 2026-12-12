#!/usr/bin/env python3
"""Exercise release asset validation and packaging without Maven or large binaries."""

from __future__ import annotations

import hashlib
import importlib.util
import io
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
import zipfile


SCRIPT = Path(__file__).with_name("prepare-release-assets.py")
SPEC = importlib.util.spec_from_file_location("prepare_release_assets", SCRIPT)
if SPEC is None or SPEC.loader is None:
    raise RuntimeError(f"Cannot load {SCRIPT}")
PACKAGER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PACKAGER)


def jar_bytes(manifest: bytes | None, entries: dict[str, bytes]) -> bytes:
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        if manifest is not None:
            archive.writestr("META-INF/MANIFEST.MF", manifest)
        for name, content in entries.items():
            archive.writestr(name, content)
    return buffer.getvalue()


class PrepareReleaseAssetsTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.build = self.root / "checkout"
        self.version = "2.3.4"
        self.target = self.build / "audio-app" / "target"
        self.lib = self.target / "lib"
        self.lib.mkdir(parents=True)
        self.output = self.root / "release-assets"
        self.desktop = self.target / f"audio-app-{self.version}.jar"
        self.workbench = self.target / f"audio-app-{self.version}-workbench.jar"
        self.library = jar_bytes(b"Manifest-Version: 1.0\r\n\r\n", {"runtime.class": b"library"})
        (self.lib / "alpha.jar").write_bytes(self.library)
        # JAR manifests are optional for ordinary classpath libraries.
        (self.lib / "beta.jar").write_bytes(jar_bytes(None, {"other.class": b"other library"}))
        (self.lib / "debug.log").write_text("not a release asset", encoding="utf-8")
        self.write_desktop()
        self.write_workbench()

    def write_desktop(self, classpath: str = "lib/alpha.ja\r\n r lib/beta.jar") -> None:
        manifest = (
            "Manifest-Version: 1.0\r\n"
            f"Main-Class: {PACKAGER.DESKTOP_MAIN}\r\n"
            f"Class-Path: {classpath}\r\n\r\n"
        ).encode("utf-8")
        entry = PACKAGER.DESKTOP_MAIN.replace(".", "/") + ".class"
        self.desktop.write_bytes(jar_bytes(manifest, {entry: b"desktop launcher"}))

    def write_workbench(self, include_libraries: bool = True) -> None:
        manifest = (
            "Manifest-Version: 1.0\r\n"
            f"Main-Class: {PACKAGER.BOOT_MAIN}\r\n"
            f"Start-Class: {PACKAGER.WORKBENCH_MAIN}\r\n\r\n"
        ).encode("utf-8")
        entries = {
            PACKAGER.BOOT_MAIN.replace(".", "/") + ".class": b"boot launcher",
            "BOOT-INF/classes/" + PACKAGER.WORKBENCH_MAIN.replace(".", "/") + ".class": b"workbench",
        }
        if include_libraries:
            entries["BOOT-INF/lib/alpha.jar"] = self.library
            entries["BOOT-INF/lib/beta.jar"] = jar_bytes(None, {"other.class": b"other library"})
        self.workbench.write_bytes(jar_bytes(manifest, entries))

    def prepare(self) -> list[Path]:
        return PACKAGER.prepare_assets(self.build, self.version, self.output)

    def test_complete_bundle_preserves_all_jar_bytes_and_excludes_loose_assets(self) -> None:
        assets = self.prepare()
        self.assertEqual(
            {"audio-analyzer-desktop-2.3.4.zip", "audio-analyzer-workbench-2.3.4.jar", "SHA256SUMS"},
            {path.name for path in assets},
        )
        self.assertEqual({path.name for path in assets}, {path.name for path in self.output.iterdir()})
        prefix = "audio-analyzer-desktop-2.3.4/"
        with zipfile.ZipFile(assets[0]) as bundle:
            self.assertEqual(
                {prefix + name for name in (self.desktop.name, "lib/alpha.jar", "lib/beta.jar", "README.txt")},
                set(bundle.namelist()),
            )
            self.assertEqual(self.desktop.read_bytes(), bundle.read(prefix + self.desktop.name))
            for name in ("alpha.jar", "beta.jar"):
                self.assertEqual((self.lib / name).read_bytes(), bundle.read(prefix + "lib/" + name))
            readme = bundle.read(prefix + "README.txt").decode("utf-8")
            self.assertIn("Java 25", readme)
            self.assertIn("java -jar audio-app-2.3.4.jar", readme)
            self.assertIn("java -jar audio-analyzer-workbench-2.3.4.jar", readme)
        self.assertEqual(self.workbench.read_bytes(), assets[1].read_bytes())

    def test_sha256sums_covers_every_payload_asset(self) -> None:
        assets = self.prepare()
        sums = {}
        for line in (self.output / "SHA256SUMS").read_text(encoding="ascii").splitlines():
            digest, name = line.split("  ", 1)
            sums[name] = digest
        self.assertEqual({path.name for path in assets if path.name != "SHA256SUMS"}, set(sums))
        for name, digest in sums.items():
            self.assertEqual(hashlib.sha256((self.output / name).read_bytes()).hexdigest(), digest)

    def test_cli_fails_before_output_for_a_missing_manifest_dependency(self) -> None:
        (self.lib / "alpha.jar").unlink()
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--build-root", str(self.build), "--version", self.version,
             "--output-dir", str(self.output)],
            capture_output=True, text=True, check=False,
        )
        self.assertNotEqual(0, result.returncode)
        self.assertIn("Missing desktop manifest dependency: lib/alpha.jar", result.stderr)
        self.assertFalse(self.output.exists())

    def test_missing_desktop_or_workbench_jar_prevents_all_output(self) -> None:
        for path in (self.desktop, self.workbench):
            with self.subTest(path=path.name):
                original = path.read_bytes()
                path.unlink()
                with self.assertRaisesRegex(ValueError, "Required JAR is missing"):
                    self.prepare()
                self.assertFalse(self.output.exists())
                path.write_bytes(original)

    def test_nonempty_runtime_library_set_is_required(self) -> None:
        for path in self.lib.glob("*.jar"):
            path.unlink()
        with self.assertRaisesRegex(ValueError, "contains no JARs"):
            self.prepare()
        self.assertFalse(self.output.exists())

    def test_invalid_library_jar_prevents_output(self) -> None:
        (self.lib / "alpha.jar").write_bytes(b"not a JAR")
        with self.assertRaisesRegex(ValueError, "Invalid JAR"):
            self.prepare()
        self.assertFalse(self.output.exists())

    def test_classpath_cannot_rely_on_external_or_parent_paths(self) -> None:
        for reference in ("https://example.test/alpha.jar", "../alpha.jar", "lib/../alpha.jar"):
            with self.subTest(reference=reference):
                self.write_desktop(reference)
                with self.assertRaisesRegex(ValueError, "must refer to bundled"):
                    self.prepare()
                self.assertFalse(self.output.exists())

    def test_workbench_must_have_embedded_runtime_libraries(self) -> None:
        self.write_workbench(include_libraries=False)
        with self.assertRaisesRegex(ValueError, "no embedded BOOT-INF/lib"):
            self.prepare()
        self.assertFalse(self.output.exists())

    def test_text_bytes_in_an_embedded_jar_prevent_all_output(self) -> None:
        with zipfile.ZipFile(self.workbench, "a") as archive:
            archive.writestr("BOOT-INF/lib/broken.jar", b"not a valid JAR")
        with zipfile.ZipFile(self.workbench) as archive:
            self.assertIsNone(archive.testzip())

        with self.assertRaisesRegex(ValueError, "Invalid embedded JAR.*broken.jar"):
            self.prepare()
        self.assertFalse(self.output.exists())
        self.assertFalse(list(self.root.glob(".release-assets-*")))

    def test_inner_crc_corruption_in_an_intact_outer_jar_prevents_all_output(self) -> None:
        buffer = io.BytesIO()
        payload = b"runtime payload"
        with zipfile.ZipFile(buffer, "w", compression=zipfile.ZIP_STORED) as archive:
            archive.writestr("runtime.class", payload)
        corrupted = bytearray(buffer.getvalue())
        corrupted[corrupted.index(payload)] ^= 1
        with zipfile.ZipFile(io.BytesIO(corrupted)) as archive:
            self.assertEqual("runtime.class", archive.testzip())
        with zipfile.ZipFile(self.workbench, "a") as archive:
            archive.writestr("BOOT-INF/lib/corrupt.jar", corrupted)
        with zipfile.ZipFile(self.workbench) as archive:
            self.assertIsNone(archive.testzip())

        with self.assertRaisesRegex(ValueError, "Corrupt embedded JAR entry.*corrupt.jar.*runtime.class"):
            self.prepare()
        self.assertFalse(self.output.exists())
        self.assertFalse(list(self.root.glob(".release-assets-*")))

    def test_executable_jar_requires_a_valid_main_manifest_and_launch_class(self) -> None:
        cases = (
            (b"Manifest-Version: 1.0\nMain-Class: wrong.Launcher\n\n", {}),
            (b"Manifest-Version: 1.0\nMain-Class: " + PACKAGER.DESKTOP_MAIN.encode() + b"\n\n", {}),
            (b" not-an-attribute\n", {}),
        )
        for manifest, entries in cases:
            with self.subTest(manifest=manifest):
                self.desktop.write_bytes(jar_bytes(manifest, entries))
                with self.assertRaises(ValueError):
                    self.prepare()
                self.assertFalse(self.output.exists())

    def test_failed_staging_copy_does_not_expose_a_partial_bundle(self) -> None:
        with mock.patch.object(PACKAGER.shutil, "copyfile", side_effect=OSError("simulated full disk")):
            with self.assertRaisesRegex(OSError, "simulated full disk"):
                self.prepare()
        self.assertFalse(self.output.exists())
        self.assertFalse(list(self.root.glob(".release-assets-*")))

    def test_nonempty_output_directory_is_not_mixed_with_stale_assets(self) -> None:
        self.output.mkdir()
        old = self.output / "old.jar"
        old.write_bytes(b"previous result")
        with self.assertRaisesRegex(ValueError, "absent or empty"):
            self.prepare()
        self.assertEqual([old], list(self.output.iterdir()))
        self.assertEqual(b"previous result", old.read_bytes())


if __name__ == "__main__":
    unittest.main()
