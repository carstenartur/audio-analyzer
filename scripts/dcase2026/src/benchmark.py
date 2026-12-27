"""Run from main/ with the seven development archives under ROOT."""

import csv
import hashlib
import os
import zipfile
from pathlib import Path

import numpy as np
from scipy.fft import rfft
from scipy.stats import hmean

from download import entries
from envelopes import read_pcm
from methods import NAMES, detect
from profiles import encode, profiles
from score import metrics


def order(keys):
    source = sorted(k for k in keys if "_source_train_normal_" in k)
    target = sorted(k for k in keys if "_target_train_normal_" in k)
    test = sorted(k for k in keys if "/test/" in k)
    if (len(source), len(target), len(test), len(set(keys))) != (990, 10, 200, 1200):
        raise ValueError("Unexpected development split")
    np.random.default_rng(42).shuffle(source)
    return source + target + test


def sequence(data):
    x = np.frombuffer(data, "<i2").reshape(-1, 2).astype("f") / 32768
    n = len(x) // 2048
    f = rfft(
        x[: n * 2048].T.reshape(2, n, 2048) * np.hanning(2048).astype("f"), axis=-1
    )[:, :, 1:]
    e = f.real**2 + f.imag**2
    return np.stack(
        [
            np.log(
                e[ch, : n // 32 * 32].reshape(32, n // 32, 32, 32).mean((1, 3)) + 1e-10
            )
            for ch in range(2)
        ]
    )


def prepare(stem):
    path = Path(os.environ["ROOT"]) / ("dev_" + stem + ".zip")
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "md5").hexdigest() != entries[stem]:
            raise ValueError(path)
    with zipfile.ZipFile(path) as archive:
        files = [k for k in archive.namelist() if k.endswith(".wav")]
        lookup = {"/".join(k.split("/")[-3:]): k for k in files}
        if len(lookup) != len(files):
            raise ValueError("Duplicate recording")
        ids = order(lookup)
        batch = []
        seq = []
        for key in ids:
            data = read_pcm(archive, lookup[key])
            seq.append(sequence(data))
            batch.append(encode(data))
    return ids, np.stack(seq), profiles(batch)


def run():
    totals = {
        k: []
        for k in [
            *NAMES,
            "mean",
            "unconditioned",
            *["direct_" + k for k in NAMES],
            "conditioned",
        ]
    }
    with open("standalone.csv", "w", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(["id", *totals])
        for stem in sorted(entries):
            ids, seq, audio = prepare(stem)
            bank, matched = detect(seq, audio, stem)
            bank, matched = bank[1000:], matched[1000:]
            if not np.isfinite(bank).all():
                raise ValueError("Non-finite score")
            test = ids[1000:]
            scores = np.c_[bank, bank.mean(1), matched, matched[:, 1:].mean(1)]
            if not np.isfinite(scores).all():
                raise ValueError("Non-finite matched scores")
            writer.writerows([[k, *row] for k, row in zip(test, scores, strict=True)])
            y = np.array(["_anomaly_" in k for k in test])
            source = np.array(["_source_" in k for k in test])
            for method, values in zip(totals, scores.T, strict=True):
                totals[method].extend(metrics(y, source, values))
    for key, values in totals.items():
        print(key, 100 * hmean(values))


if __name__ == "__main__":
    run()
