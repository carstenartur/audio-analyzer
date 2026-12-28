"""Checked DCASE 2026 Task 2 WAV sources. Never extract ZIP paths to disk."""

import hashlib
import os
import subprocess
import time
import zipfile
from contextlib import ExitStack
from pathlib import Path

import numpy as np

from download import entries
from envelopes import read_pcm

EVAL = {
    "BlowerDustCollector": ("e79342948772cf51e50ff601cd9621f3", "ec90d56f189e84e6430fb2878c59cb84"),
    "Sander": ("6cbcfbc65a09c4f3d00b9a55c50502ec", "05f81c9a80e91c7b3cea15f8e8559b44"),
    "SewingMachine": ("74d08cacba3da88753badd69d19e577b", "f0a1a96b48006c301e8cec25e9214046"),
    "ToothBrush": ("6fa5f81796b5d37b3ed24bb8eff2ea25", "987395506fbb48c570d5d26babcab05e"),
    "ToyDrone": ("af3e4040ef7c67d7ee920608d0c38d82", "b36102371c188b630d201d443a00bab2"),
}


def inventory(name):
    if name in entries:
        return [(19336329, f"dev_{name}.zip", entries[name])]
    a, b = EVAL[name]
    return [
        (20151556, f"eval_data_{name}_train.zip", a),
        (20437238, f"eval_data_{name}_test.zip", b),
    ]


def verified(path, md5):
    if not path.is_file():
        return False
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "md5").hexdigest() == md5


def fetch(name):
    root = Path(os.environ["ROOT"])
    root.mkdir(exist_ok=True, parents=True)
    for record, filename, md5 in inventory(name):
        path = root / filename
        if verified(path, md5):
            continue
        if path.exists() or os.environ.get("DOWNLOAD") != "1":
            raise ValueError(f"{filename} missing or MD5 mismatch")
        partial = path.with_suffix(".part")
        for idx, url in enumerate([
            f"https://zenodo.org/records/{record}/files/{filename}?download=1",
            f"https://zenodo.org/api/records/{record}/files/{filename}/content",
            f"https://zenodo.org/records/{record}/files/{filename}",
        ]):
            if idx:
                time.sleep(20 * idx)
            print("DOWNLOADING", filename, idx + 1, flush=True)
            result = subprocess.run([
                "curl", "-fLsS", "--connect-timeout", "25", "--max-time", "480",
                "--speed-time", "60", "--speed-limit", "65536",
                "-A", "audio-analyzer-dcase2026/1.0 (+https://github.com/carstenartur/audio-analyzer)",
                "-o", str(partial), url,
            ], check=False)
            if result.returncode == 0 and verified(partial, md5):
                partial.rename(path)
                break
        else:
            raise OSError("Unverified Zenodo download " + filename)
        print("MD5 OK", filename, flush=True)


def partition(keys):
    source = sorted(k for k in keys if "_source_train_normal_" in k)
    target = sorted(k for k in keys if "_target_train_normal_" in k)
    training = set(source + target)
    test = sorted(k for k in keys if k not in training)
    if (len(source), len(target), len(test), len(set(keys))) != (990, 10, 200, 1200):
        raise ValueError("Invalid source, target or query count")
    if any("train" in k for k in test):
        raise ValueError("Unexpected query filename")
    np.random.default_rng(42).shuffle(source)
    return source + target + test


def wavs(name):
    with ExitStack() as stack:
        index = {}
        for _, filename, _ in inventory(name):
            path = Path(os.environ["ROOT"]) / filename
            archive = stack.enter_context(zipfile.ZipFile(path))
            for key in archive.namelist():
                base = Path(key).name
                if not base.lower().endswith(".wav") or base.startswith("._"):
                    continue
                if base in index:
                    raise ValueError("Duplicate recording")
                index[base] = (archive, key)
        for key in partition(index):
            data = read_pcm(*index[key])
            x = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
            if x.shape[1] < 16000 or np.array_equal(*x) or not np.all(x.any(axis=1)):
                raise ValueError("Missing or unusable stereo channel")
            yield key, x / 32768


if __name__ == "__main__":
    from concurrent.futures import ThreadPoolExecutor

    def prepare(key):
        fetch(key)
        (Path(os.environ["ROOT"]) / (key + ".ready")).touch()

    with ThreadPoolExecutor(max_workers=2) as pool:
        for group in (entries, EVAL):
            list(pool.map(prepare, sorted(group)))
