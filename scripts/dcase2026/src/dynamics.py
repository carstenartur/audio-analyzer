"""Interventions on two fitted sinusoidal components of both microphones."""

import numpy as np

from tracks import DT

FAULTS = (
    "harmonic_growth",
    "phase_slip",
    "delay_drift",
    "speed_ripple",
    "ringdown",
    "load_cycle",
)


def perturb(params, hz, kind, rng):
    # Axes: recording, harmonic, microphone, window, (amplitude, phase, residual).
    out = params.copy()
    amp = out[..., 0]
    phase = out[..., 1]
    n = len(out)
    t = np.arange(out.shape[3]) * DT
    start = rng.uniform(0.15, 0.55, (n, 1)) * t[-1]
    tau = t - start
    ramp = 0.5 + 0.5 * np.tanh(tau / 0.2)
    amount = rng.uniform(0.6, 1.4, (n, 1))
    harmonic = np.array([1.0, 2.0])[None, :, None, None]
    if kind == "harmonic_growth":
        # Nonlinear distortion adds a phase-locked term at twice the carrier.
        gain = 0.45 * amount * ramp
        lag = rng.uniform(-np.pi, np.pi, (n, 1, 1))
        z = amp[:, 1] * np.exp(1j * phase[:, 1]) + gain[:, None] * amp[:, 0] * np.exp(
            1j * (2 * phase[:, 0] + lag)
        )
        amp[:, 1] = abs(z)
        phase[:, 1] = np.angle(z)
    elif kind == "phase_slip":
        # One torsional slip in the octave, shared by both microphones.
        phase[:, 1] += ((np.pi * 0.65) * amount * ramp)[:, None]
    elif kind == "delay_drift":
        # Path change at microphone 2, up to 140 microseconds.
        delay = amount * 1e-4 * ramp
        phase[:, :, 1] -= (
            2 * np.pi * harmonic[:, :, 0] * hz[:, None, None] * delay[:, None]
        )
    elif kind == "speed_ripple":
        # Integral of a sinusoidal frequency deviation, expressed in radians.
        rate = rng.uniform(0.4, 1.6, (n, 1))
        theta = amount * 0.75 * (1 - np.cos(2 * np.pi * rate * t)) / rate
        phase += harmonic * theta[:, None, None]
    elif kind == "ringdown":
        # Periodic excitation with a decaying, slightly detuned complex component.
        elapsed = tau % rng.uniform(0.65, 1.55, (n, 1))
        impulse = amount * np.exp(-elapsed / 0.23) * (tau >= 0)
        base = np.sqrt(np.mean(amp**2, axis=3, keepdims=True))
        z = amp * np.exp(1j * phase) + base * impulse[:, None, None] * np.exp(
            1j * (phase + 2 * np.pi * elapsed[:, None, None])
        )
        amp[:] = abs(z)
        phase[:] = np.angle(z)
    elif kind == "load_cycle":
        # Temporary gain loss and slowdown with continuous accumulated phase.
        sag = (ramp - (0.5 + 0.5 * np.tanh((tau - 1.6) / 0.3))) * amount
        amp *= np.exp(-0.65 * sag[:, None, None])
        phase -= (
            harmonic * (2 * np.pi * 0.6 * DT * np.cumsum(sag, axis=1))[:, None, None]
        )
    else:
        raise ValueError(kind)
    return out


def describe(p, hz):
    a = p[..., 0]
    phi = p[..., 1]
    loga = np.log(a + 1e-9)
    h = np.array([1.0, 2.0])[None, :, None, None]
    # Remove nominal carrier advance between consecutive frame starts.
    delta = np.diff(phi, axis=-1) - 2 * np.pi * DT * hz[:, None, None, None] * h
    step = np.angle(np.exp(1j * delta))
    path = phi[:, :, 1] - phi[:, :, 0]
    lock = phi[:, 1] - 2 * phi[:, 0]
    ratio = loga[:, 1] - loga[:, 0]
    level = loga[:, 0]
    confidence = np.log((a + 1e-9) / (p[..., 2] + 1e-9))

    def coherence(x):
        return abs(np.exp(1j * x).mean(-1)).mean(1)

    def jump(x):
        return abs(np.angle(np.exp(1j * np.diff(x, axis=-1)))).mean((1, 2))

    def diff(x):
        return np.abs(np.diff(x, axis=-1)).mean((1, 2))

    def swing(x):
        return (x[:, :, -8:].mean(2) - x[:, :, :8].mean(2)).mean(1)

    def change(angle, weight):
        # Compare adjacent eight-frame circular means with reliability weights.
        z = weight * np.exp(1j * angle)

        def window(x):
            cs = np.cumsum(x, axis=-1)
            return cs[:, :, 8:] - cs[:, :, :-8]

        centre = window(z) / (window(weight) + 1e-8)
        return abs(centre[:, :, 8:] - centre[:, :, :-8]).mean(1).max(1)

    reliability = a / (a + p[..., 2] + 1e-9)
    lock_change = change(lock, reliability[:, 0] * reliability[:, 1])
    path_change = change(path, reliability[:, :, 0] * reliability[:, :, 1])
    ripple = (
        abs(np.fft.rfft(np.sin(delta[:, 0]).mean(1), axis=1))[:, 4:17].max(1)
        / delta.shape[-1]
    )
    return np.column_stack(
        [
            ratio.mean((1, 2)),
            coherence(lock),
            swing(ratio),
            confidence[:, 1].mean((1, 2)),
            jump(lock),
            lock_change,
            coherence(path),
            jump(path),
            path_change,
            np.cos(path).mean((1, 2)),
            step.std(-1).mean((1, 2)),
            np.abs(np.diff(step, axis=-1)).mean((1, 2, 3)),
            coherence(delta[:, 0]),
            ripple,
            diff(level),
            level.std(2).mean(1),
            a[:, 0].max(2).mean(1) / (a[:, 0].mean((1, 2)) + 1e-9),
            confidence[:, 0].std(2).mean(1),
            swing(level),
            (step[:, 0].mean(1) * np.diff(level.mean(1), axis=1)).mean(1),
        ]
    )


def features(tracks, hz, length):
    clean = np.empty((1200, 20))
    fake = np.empty((1000, len(FAULTS), 20))
    rng = np.random.default_rng(20261227)
    for count in np.unique(length):
        ix = np.flatnonzero(length == count)
        clean[ix] = describe(tracks[ix, :, :, :count], hz[ix])
        train = ix[ix < 1000]
        if len(train):
            for j, kind in enumerate(FAULTS):
                changed = perturb(tracks[train, :, :, :count], hz[train], kind, rng)
                fake[train, j] = describe(changed, hz[train])
    return clean, fake


def model(tracks, hz, length, stem):
    from fault_search import fit_pairs, split_order

    clean, fake = features(tracks, hz, length)
    # 7, 2 and 1 target normals respectively, grouped with the same original in every branch.
    ix = split_order()
    columns = [
        [0, 1, 2, 3],
        [1, 4, 5, 12],
        [6, 7, 8, 9],
        [10, 11, 12, 13],
        [14, 15, 16, 17],
        [10, 15, 18, 19],
    ]
    return fit_pairs(
        clean[ix], fake[ix[:1000]].transpose(1, 0, 2), columns, stem + "-dynamic"
    )


if __name__ == "__main__":
    import sys

    from fault_search import run

    run(*sys.argv[1:], track_model=model, faults=FAULTS)
