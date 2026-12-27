"""Synthetic faults on paired microphone power spectra, training split only."""

import hashlib
import os
import time
import zipfile
from pathlib import Path

import numpy as np
from scipy.fft import rfft

from benchmark import order
from download import entries
from envelopes import read_pcm

FAULTS = ("resonance", "harmonics", "impact", "modulation", "friction", "dropout")
WINDOW = np.hanning(1024).astype("f")


def bands(data):
    x = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
    if len(x[0]) < 16000 or np.array_equal(*x) or min(x[0] @ x[0], x[1] @ x[1]) == 0:
        raise ValueError("Two distinct active channels required")
    n = x.shape[1] // 1024
    f = rfft(x[:, : 1024 * n].reshape(2, n, 1024) * WINDOW, axis=2)[:, :, 1:]
    return (f.real**2 + f.imag**2).reshape(2, n, 64, 8).mean(3) + 1e-8


def simulate(power, kind, rng):
    # A change in log power at the machine reaches the far microphone more weakly.
    n = power.shape[1]
    lo = rng.integers(1, 55)
    depth = rng.uniform(0.45, 1.65)
    factor = np.array([depth, depth * rng.uniform(0.08, 0.55)], dtype="f")
    gain = np.zeros((n, 64), dtype="f")
    t = np.arange(n)
    if kind == "resonance":
        gain[:, lo : lo + 2] = 1
    elif kind == "harmonics":
        step = rng.integers(2, 15)
        gain[:, step : 5 * step : step] = [1, 0.85, 0.7, 0.55]
    elif kind == "impact":
        period = rng.integers(4, 17)
        gain[:, lo : lo + 9] = 2 * np.exp(
            -((t + rng.integers(period)) % period)[:, None]
        )
    elif kind == "modulation":
        gain[:, lo : lo + 7] = np.sin(
            t[:, None] * rng.uniform(0.4, 2.7) + rng.uniform(0, 6.28)
        )
    elif kind == "friction":
        start = rng.integers(n // 2)
        gain[start : start + n // 2, 32:] = rng.uniform(0.35, 1, (n // 2, 32))
    elif kind == "dropout":
        start = rng.integers(n // 2)
        gain[start : start + n // 3, lo : lo + 8] = -1
    else:
        raise ValueError(kind)
    return power * np.exp(factor[:, None, None] * gain)


def describe(power):
    a, b = np.log(power)
    ratio = a - b
    return np.stack(
        [
            a.mean(0),
            b.mean(0),
            ratio.mean(0),
            a.std(0),
            ratio.std(0),
            ratio.max(0) - ratio.mean(0),
            ratio.mean(0) - ratio.min(0),
            np.abs(np.diff(ratio, axis=0)).mean(0),
        ]
    )


def extract(stem):
    path = Path(os.environ["ROOT"]) / ("dev_" + stem + ".zip")
    with path.open("rb") as f:
        if hashlib.file_digest(f, "md5").hexdigest() != entries[stem]:
            raise ValueError(path)
    with zipfile.ZipFile(path) as ar:
        files = [k for k in ar.namelist() if k.endswith(".wav")]
        lookup = {"/".join(k.split("/")[-3:]): k for k in files}
        ids = order(lookup)
        if len(files) != 1200 or not all(
            "/train/" in k and "_normal_" in k for k in ids[:1000]
        ):
            raise ValueError("Invalid split")
        original = []
        synthetic = []
        elapsed = 0
        rng = np.random.default_rng(20261227)
        for i, key in enumerate(ids):
            data = read_pcm(ar, lookup[key])
            start = time.process_time()
            p = bands(data)
            original.append(describe(p))
            if i < 1000:
                synthetic.append([describe(simulate(p, kind, rng)) for kind in FAULTS])
            elapsed += time.process_time() - start
        np.savez(
            stem + ".npz", ids=ids, original=original, synthetic=synthetic, cpu=elapsed
        )
        print(stem, elapsed, flush=True)


if __name__ == "__main__":
    for stem in sorted(entries):
        extract(stem)
