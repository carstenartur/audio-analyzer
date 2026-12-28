"""Stereo features, frequency-local relative deviation pooling and paired faults."""

import numpy as np
from scipy.fft import rfft
from scipy.ndimage import uniform_filter1d
from scipy.signal import lfilter

RATE = 16000
WINDOW = {n: np.hanning(n).astype("f") for n in (1024, 4096)}
EPS = 1e-12
FAULTS = ("imbalance", "bearing", "gear", "friction", "resonance", "speed")


def spectrum(x, n):
    frames = x[:, :x.shape[1] // n * n].reshape(2, -1, n)
    return rfft(frames * WINDOW[n], axis=-1)[..., 1:]


def pool(z, gamma):
    # Compute each band's weights within the current recording only.
    centre = z.mean(0)
    if not gamma:
        return centre
    deviation = np.sqrt(np.mean((z - centre) ** 2, axis=-1))
    weight = (1 + deviation / (deviation.mean(0) + 1e-5)) ** gamma
    weight /= weight.sum(0)
    return (weight[..., None] * z).sum(0)


def describe(x):
    f = spectrum(x, 1024)
    power = f.real**2 + f.imag**2
    cross = f[0] * f[1].conj()
    # Complex transfer coefficient and coherent and incoherent near-channel power.
    p, q = power.mean(1)
    c = cross.mean(0)
    coh = c / np.sqrt(p * q + EPS)
    lp, lq = np.log(p + EPS), np.log(q + EPS)
    diff = lp - lq
    carrier = spectrum(x, 4096)
    long = np.log((carrier.real**2 + carrier.imag**2).mean(1) + EPS)
    peaks = long - uniform_filter1d(long, 25, axis=-1)
    detail = np.r_[peaks[0].reshape(512, 4).max(1),
                   (peaks[0] - peaks[1]).reshape(512, 4).max(1)]
    # 16 contiguous bands, four fine subbands each, one frame per 64 ms.
    a, b = np.log(power.reshape(2, -1, 16, 4, 8).mean(4) + EPS)
    u, v = a.mean(2), b.mean(2)
    d = a - b
    change = np.diff(a, axis=0, prepend=a[:1])
    local = np.concatenate((a, d, abs(change), a - u[..., None]), axis=2)
    mean = pool(local, 0)
    weighted = pool(local, 4)
    dynamic = np.concatenate((a.std(0), d.std(0), a.max(0) - a.mean(0)), axis=1)
    # Modulation features keep short events that disappear in steady spectra.
    env = np.log(power.reshape(2, -1, 32, 16).mean(-1) + EPS)
    env = np.concatenate([env[0], env[0] - env[1]], axis=1)
    mod = np.abs(rfft(env - env.mean(0), axis=0)[1:])
    modulation = np.log(np.vstack([m.mean(0) for m in np.array_split(mod, 6)]) + 1e-5)
    spread = np.log(power + EPS).std(1)
    transfer = np.stack((diff, coh.real, coh.imag, abs(coh)), axis=1)
    # Groups are retained separately for the ablations.
    return {
        "near": np.r_[lp, spread[0]],
        "ratio": np.r_[diff, spread[0] - spread[1]],
        "transfer": transfer.reshape(-1),
        "detail": detail,
        "envelope": np.r_[modulation.ravel(), env.std(0)],
        "mean": np.column_stack((mean, dynamic)),
        "rdp": np.column_stack((weighted, dynamic)),
        "context": np.stack((u.mean(0), v.mean(0), u.std(0), v.std(0),
                             (u - v).std(0), np.abs(np.diff(v, axis=0)).mean(0)), axis=1),
    }


def perturb(x, kind, rng):
    """Change one inferred oscillator or excite its resonator, preserving stereo timing."""
    n = x.shape[1]
    t = np.arange(n) / RATE
    # Fit a per-record sinusoid on a joint spectral peak with a channel phase lag.
    spec = spectrum(x[:, :RATE * 2], 4096)
    near = spec[0].mean(0)
    energy = (abs(spec) ** 2).mean(1)
    direction = (energy[0] + EPS) / (energy[1] + EPS)
    j = int(np.argmax((energy[0] * np.sqrt(direction.clip(.1, 10)))[6:512])) + 6
    hz = (j + 1) * RATE / 4096
    phase = np.angle(near[j])
    shift = np.angle((spec[1, :, j] * spec[0, :, j].conj()).mean())
    dt = np.clip(-shift / (2 * np.pi * hz), -.002, .002)
    carrier = 2 * np.pi * hz * t + phase
    spin = hz / max(1, round(hz / rng.uniform(12, 42)))
    theta = 2 * np.pi * spin * t
    if kind == 0:
        delta = np.cos(theta + phase) + .25 * np.sin(2 * theta)
    elif kind == 1:
        impacts = np.diff(np.floor(3.57 * spin * t + .025 * np.sin(theta)), prepend=0)
        r = np.exp(-1 / (RATE * .0018))
        delta = lfilter([1], [1, -2 * r * np.cos(2 * np.pi * (1800 + hz) / RATE),
                            r**2], impacts)
    elif kind == 2:
        delta = np.cos(carrier) * np.sin(theta) + .35 * np.cos(carrier + 2 * theta)
    elif kind == 3:
        noise = rng.normal(size=n)
        delta = np.diff(noise, prepend=0) * np.maximum(np.cos(theta * .33), 0) ** 8
    elif kind == 4:
        freq = min(6800, hz * rng.uniform(1.3, 3.8))
        r = .994
        delta = lfilter([1], [1, -2 * r * np.cos(2 * np.pi * freq / RATE), r**2], x[0])
    elif kind == 5:
        delta = np.sin(carrier + 1.4 * np.sin(2 * np.pi * 1.7 * t)) - np.sin(carrier)
    else:
        raise ValueError(kind)
    gain = rng.uniform(.07, .27) * x[0].std() / max(delta.std(), 1e-10)
    ratio = np.sqrt((energy[1, j] + EPS) / (energy[0, j] + EPS)).clip(.08, .85)
    delayed = np.interp(t - dt, t, delta, left=0, right=0)
    return x + (gain * np.stack((delta, ratio * delayed))).astype("f")
