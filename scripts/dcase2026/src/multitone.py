"""Three tracked carrier families and joint two-channel signal descriptors."""

import hashlib
import os
import time
import zipfile
from pathlib import Path

import numpy as np
from scipy.fft import irfft, rfft
from scipy.ndimage import uniform_filter1d

from benchmark import order
from download import entries
from envelopes import read_pcm
from tracks import FRAME, RATE

NAMES = ["carriers", "tracking", "families", "quality", "residual", "spatial"]
CANDIDATES = np.arange(8, 251)
ORDERS = np.arange(1, 5)
EPS = 1e-12


def roots(shared):
    # Local floor accounts for spectral colour. Suppress overlapping harmonic families.
    level = shared.mean(0)
    ratio = level / (uniform_filter1d(level, 17) + EPS)
    bins = CANDIDATES[:, None] * ORDERS
    peaks = np.maximum.reduce([ratio[bins + i] for i in (-1, 0, 1)])
    score = np.sqrt(np.minimum(1, level[CANDIDATES] / (level.max() * 0.003 + EPS))) * (
        ratio[CANDIDATES] + (peaks[:, 1:] @ np.array([0.65, 0.45, 0.3]))
    )
    chosen = []
    for _ in range(3):
        k = CANDIDATES[score.argmax()]
        chosen.append(k)
        clash = (abs(bins[:, :, None] - k * ORDERS) <= 3).any((1, 2))
        score[clash] = -np.inf
    return np.array(chosen)


def follow(shared, base):
    # Each candidate follows its own local ridge. Smooth the observations both ways.
    offsets = np.arange(-4, 5)
    region = shared[:, base[:, None] + offsets]
    local = uniform_filter1d(region, 3, axis=0, mode="nearest")
    j = (local / (1 + 0.08 * offsets**2)).argmax(2)
    k = base + j - 4
    t = np.arange(len(shared))[:, None]
    a, b, c = (np.log(shared[t, k + i] + EPS) for i in (-1, 0, 1))
    fraction = np.clip(0.5 * (a - c) / np.minimum(-1e-6, a - 2 * b + c), -0.5, 0.5)
    return uniform_filter1d(k + fraction, 3, axis=0, mode="nearest")


def spatial(f, power):
    # GCC-PHAT gives a common delay. Fit one positive gain per frequency band.
    cross = (f[0] * f[1].conj()).mean(0)
    gcc = irfft(cross / (np.abs(cross) + EPS), FRAME)
    lags = np.arange(-32, 33)
    lag = lags[gcc[lags].argmax()]
    aligned = cross * np.exp(2j * np.pi * lag * np.arange(len(cross)) / FRAME)

    def pool(a):
        return a[1:].reshape(32, -1).mean(1)

    a, b = map(pool, power.mean(1))
    ab = pool(aligned)
    gain = (ab.real / (b + EPS)).clip(0, 20)
    unexplained = (a - 2 * gain * ab.real + gain**2 * b).clip(0)
    coh = ab / np.sqrt((a + EPS) * (b + EPS))
    return np.r_[
        lag,
        gcc[lag],
        coh.real,
        coh.imag,
        np.log1p(gain),
        np.log((unexplained + EPS) / (a + EPS)),
    ]


def analyse(data):
    x = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
    if x.shape[1] < RATE or np.array_equal(*x) or min(x[0] @ x[0], x[1] @ x[1]) == 0:
        raise ValueError("Two distinct active channels required")
    n = x.shape[1] // FRAME
    f = rfft(x[:, : n * FRAME].reshape(2, n, FRAME), axis=-1)
    power = f.real**2 + f.imag**2
    shared = np.sqrt(power[0] * power[1])
    base = roots(shared)
    ridge = follow(shared, base)
    t = np.arange(n)[:, None, None]
    predicted = ridge[:, :, None] * ORDERS
    centre = np.rint(predicted).astype(int).clip(3, 1021)
    view = np.stack([shared[t, centre + i] for i in (-1, 0, 1)], axis=-1)
    k = centre + view.argmax(-1) - 1
    k[:, :, 0] = np.rint(ridge).astype(int)
    z = f[:, t, k]
    energy = power[:, t, k]
    side = sum(power[:, t, k + i] for i in (-2, -1, 1, 2))
    quality = energy / (energy + side + EPS)
    # Use the weaker microphone to limit influence from one-sided noise.
    q = quality.min(0)
    p = np.log(energy + EPS)
    gain = p[0] - p[1]
    weight = q / (q.sum(0) + EPS)
    angle = np.angle(z)

    def flat(*args):
        return np.concatenate([a.ravel() for a in args])

    carriers = flat(
        base * RATE / FRAME,
        p[:, :, :, 0].mean(1),
        p[:, :, :, 0].std(1),
        gain[:, :, 0].std(0),
    )
    speed = np.diff(ridge, axis=0)
    tracking = flat(
        ridge.std(0),
        abs(speed).mean(0),
        abs(np.diff(speed, axis=0)).mean(0),
        abs(speed).max(0),
        np.ptp(ridge, axis=0),
    )
    # Assign orders independently, measure phase coupling to their own carrier.
    relative = angle - angle[:, :, :, 0, None] * ORDERS
    locking = abs(np.exp(1j * relative).mean(1))
    family = flat(
        (p[:, :, :, 1:] - p[:, :, :, 0, None]).mean(1),
        locking[:, :, 1:],
        (abs(k - predicted)[:, :, 1:] < 0.75).mean(0),
    )
    weighted = flat(
        q.mean(0),
        (weight * gain).sum(0),
        abs((weight * np.exp(1j * (angle[0] - angle[1]))).sum(0)),
        abs((weight * np.exp(1j * relative)).sum(1))[:, :, 1:],
    )
    joint = spatial(f, power)
    # For rectangular windows, subtracting fitted sine/cosine pairs at integer
    # bins is an orthogonal projection. Keep weak, unconfirmed orders intact.
    retained = (q > 0.35) & (abs(k - predicted) < 1.25)
    original = power[:, :, 1:].sum(2)
    ti, root, order = np.nonzero(retained)
    power[:, ti, k[ti, root, order]] = 0
    rest = power[:, :, 1:].reshape(2, n, 32, 32).mean(3)
    level = np.log(rest + EPS)
    ratio = level[0] - level[1]
    residual = flat(
        level.mean(1),
        ratio.mean(0),
        ratio.std(0),
        level.std(1),
        (rest.sum(2) * 32 / (original + EPS)).mean(1),
    )
    return (carriers, tracking, family, weighted, residual, joint), np.array(
        [n, retained.sum(), (q > 0.5).sum()]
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
        records = []
        diagnostics = []
        cost = 0
        for key in ids:
            data = read_pcm(ar, lookup[key])
            start = time.process_time()
            features, stats = analyse(data)
            records.append(features)
            diagnostics.append(stats)
            cost += time.process_time() - start
        result = {k: np.stack(v) for k, v in zip(NAMES, zip(*records), strict=True)}
        if not all(np.isfinite(v).all() for v in result.values()):
            raise ValueError(stem)
        np.savez(stem + "-multi.npz", ids=ids, cpu=cost, stats=diagnostics, **result)
        print(stem, cost, flush=True)


if __name__ == "__main__":
    for stem in sorted(entries):
        extract(stem)
