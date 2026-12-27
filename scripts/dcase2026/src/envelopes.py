"""Stereo 4 ms block statistics. All transformations are recording-local."""

import io
import wave

import numpy as np
from scipy.fft import rfft


def blocks(data):
    x, y = np.frombuffer(data, "<i2").reshape(-1, 2).T.astype("f", order="C")
    if len(x) < 16000 or np.array_equal(x, y) or min(x @ x, y @ y) == 0:
        raise ValueError("Expected two distinct active channels")
    n = len(x) // 64

    def power(v):
        return v[: 64 * n].reshape(n, 64).mean(1)

    a, b, c = power(x * x), power(y * y), power(x * y)
    # Whiten the stereo covariance, then jointly approximate diagonalization
    # of the local power matrices by minimizing off-diagonal energy.
    scale = np.sqrt(a.mean() * b.mean())
    c /= scale
    a /= a.mean()
    b /= b.mean()
    rho = c.mean()
    var = max(1 - rho * rho, 1e-6)
    d = (b - 2 * rho * c + rho * rho * a) / var
    off = (c - rho * a) / np.sqrt(var)
    gap = (a - d) * 0.5
    angle = 0.25 * np.arctan2(2 * (gap @ off), gap @ gap - off @ off)
    delta = gap * np.cos(2 * angle) + off * np.sin(2 * angle)
    mid = 0.5 * (a + d)
    return np.log(np.stack([a, b, mid + delta, mid - delta]).clip(1e-7))


def describe(z):
    z = z - z.mean(1, keepdims=True)
    env = z[0] - z[1]
    n = len(env)
    spectrum = rfft(env)
    k = np.arange(round(0.012 * n), round(0.24 * n))
    peak = k[np.argmax(abs(spectrum[k]) + 0.4 * abs(spectrum[2 * k]))]
    t = np.arange(n)
    phase = (t * peak / n + np.angle(spectrum[peak]) / (2 * np.pi)) % 1
    bins = (phase * 16).astype(int)
    count = np.bincount(bins, minlength=16).clip(1)
    mean = np.bincount(bins, env, minlength=16) / count
    spread = np.sqrt(
        (np.bincount(bins, env * env, minlength=16) / count - mean**2).clip(0)
    )
    # Cyclic spectral correlation of envelope FFT bins spaced by alpha.
    f = rfft(z[:2], axis=1)
    m = (f.shape[1] - 2 * peak - 1) // 8 * 8
    low = f[:, 1 : 1 + m].reshape(2, 8, -1)
    cyclic = []
    for shift in (peak, 2 * peak):
        high = f[:, 1 + shift : 1 + shift + m].reshape(low.shape)
        weight = np.sqrt((abs(low) ** 2).sum(2) * (abs(high) ** 2).sum(2))
        cyclic.extend((abs((low.conj() * high).sum(2)) / (weight + 1e-9)).ravel())
    u, v = z[2:]
    sources = np.stack([u, v, u - v, u + v])
    separated = np.concatenate(
        [
            sources.std(1),
            sources.max(1),
            sources.min(1),
            np.diff(sources).std(1),
            (sources**4).mean(1),
        ]
    )
    return np.r_[peak * 250 / n, mean, spread], cyclic, separated


def read_pcm(archive, path):
    with wave.open(io.BytesIO(archive.read(path))) as stream:
        if (stream.getframerate(), stream.getsampwidth(), stream.getnchannels()) != (
            16000,
            2,
            2,
        ):
            raise ValueError(path)
        data = stream.readframes(stream.getnframes())
        if len(data) != 4 * stream.getnframes():
            raise ValueError("Incomplete WAV")
        return data
