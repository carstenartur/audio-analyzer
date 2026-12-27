"""Fit stereo narrow-band fundamental and octave trajectories, independently per recording."""

import hashlib
import os
import struct
import subprocess
import zipfile
from pathlib import Path

import numpy as np
from scipy.fft import irfft, rfft

from benchmark import order
from download import entries
from envelopes import read_pcm
from fault_search import cpu

FRAME = 2048
RATE = 16000
DT = FRAME / RATE


def translate(data):
    x = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
    if x.shape[1] < RATE or np.array_equal(*x) or min(x[0] @ x[0], x[1] @ x[1]) == 0:
        raise ValueError("Two distinct active channels required")
    n = x.shape[1] // FRAME
    # Retain all complete non-overlapping frames. A bin shift preserves relative phase.
    f = rfft(x[:, : n * FRAME].reshape(2, n, FRAME), axis=-1)
    power = (f.real * f.real + f.imag * f.imag).mean(1)
    shared = np.sqrt(power[0] * power[1] + 1)
    k = np.arange(8, 501)
    strength = shared[k] + 0.25 * shared[2 * k]
    peak = k[np.argmax(strength)]
    a, b, c = np.log(shared[peak - 1 : peak + 2])
    frac = float(np.clip(0.5 * (a - c) / min(-1e-8, float(a - 2 * b + c)), -0.5, 0.5))
    # Shift seven bins to bins 1..7 of a 16-sample real waveform.
    spectra = np.zeros((2, 2, n, 9), dtype="complex64")
    for h in (1, 2):
        spectra[h - 1, :, :, 1:8] = f[:, :, h * peak - 3 : h * peak + 4]
    samples = irfft(spectra, 16, axis=-1) * (16 / FRAME / 32768)
    return (
        (peak + frac) / DT,
        n,
        struct.pack(">id", n, frac) + samples.astype(">f4").tobytes(),
    )


def fit(batch):
    result = subprocess.run(
        [
            "java",
            "-XX:-UsePerfData",
            "-Xlog:all=warning:stderr",
            "-XX:ActiveProcessorCount=2",
            "-XX:+UseSerialGC",
            "-Xmx192m",
            "-cp",
            "../classes:../libs/*",
            "benchmark.TrackFit",
        ],
        input=struct.pack(">i", len(batch)) + b"".join(b[2] for b in batch),
        stdout=subprocess.PIPE,
        check=True,
    )
    data = np.frombuffer(result.stdout, dtype=">f8").astype(float)
    if not np.isfinite(data).all() or len(data) != sum(12 * b[1] for b in batch):
        raise ValueError("Invalid fitted trajectory")
    out = np.zeros((len(batch), 2, 2, max(b[1] for b in batch), 3))
    pos = 0
    for i, (_, n, _) in enumerate(batch):
        out[i, :, :, :n, :] = data[pos : pos + n * 12].reshape(2, 2, n, 3)
        pos += n * 12
    return out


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
        batch = []
        cost = 0
        for key in ids:
            data = read_pcm(ar, lookup[key])
            start = cpu()
            batch.append(translate(data))
            cost += cpu() - start
        start = cpu()
        params = fit(batch)
        cost += cpu() - start
        np.savez(
            stem + "-tracks.npz",
            ids=ids,
            tracks=params,
            hz=[b[0] for b in batch],
            length=[b[1] for b in batch],
            cpu=cost,
        )
        print(stem, cost, flush=True)


if __name__ == "__main__":
    for stem in sorted(entries):
        extract(stem)
