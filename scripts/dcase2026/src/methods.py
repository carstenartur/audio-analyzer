"""Normal-only symbolic detectors. Inputs are ordered by the protocol in README."""

import struct
import subprocess

import numpy as np

NAMES = ["phase", "cyclic", "state", "blind", "bidirectional", "hierarchy"]


def search(tasks, fit, end, name):
    payload = [struct.pack(">I", len(tasks))]
    for x, y in tasks:
        payload.append(struct.pack(">IIII", len(x), x.shape[1], fit, end))
        payload.append(np.c_[x, y].astype(">f8").tobytes())
    proc = subprocess.run(
        [
            "java",
            "-XX:-UsePerfData",
            "-Xlog:all=warning:stderr",
            "-XX:ActiveProcessorCount=2",
            "-XX:+UseSerialGC",
            "-Xmx192m",
            "-cp",
            "../classes:../libs/*",
            "benchmark.Rules",
            name + ".txt",
        ],
        input=b"".join(payload),
        stdout=subprocess.PIPE,
        check=True,
    )
    return (
        np.frombuffer(proc.stdout, dtype=">f8").astype(float).reshape(len(tasks), -1).T
    )


def norm(x, n=700):
    return ((x - x[:n].mean(0)) / x[:n].std(0).clip(1e-6)).clip(-7, 7)


def distance(x):
    a = norm(x).astype("f")
    v = a[:700].mean(0) - a[990:1000].mean(0)
    v /= max(np.linalg.norm(v), 1e-8)
    a -= 0.9 * np.outer(a @ v, v)
    scores = []
    for idx in [np.arange(700), np.arange(990, 1000)]:
        b = a[idx]
        d = (a * a).sum(1)[:, None] + (b * b).sum(1) - 2 * (a @ b.T)
        d[idx, np.arange(len(b))] = np.inf
        near = np.argpartition(d, 2, axis=1)[:, :3]
        l = 0.5 * np.log(np.take_along_axis(d, near, axis=1).mean(1).clip(1e-6))
        local = l[idx][near].mean(1)
        s = l - 0.65 * local
        scores.append((s - np.median(s[idx])) / s[idx].std().clip(0.06, 0.45))
    return np.minimum(*scores).clip(-5, 5)


def latent(seq):
    # Joint PCA of both microphones on source normals only.
    x = seq.transpose(0, 2, 1, 3).reshape(len(seq), 32, 64)
    x = x - x[:700].mean((0, 1))
    train = x[:700].reshape(-1, 64)
    basis = np.linalg.eigh(train.T @ train)[1][:, -4:]
    z = x @ basis
    return (z / z[:700].std((0, 1)).clip(1e-6)).clip(-6, 6)


def transition(z, j, masked):
    y = z[:, 2:-2, j]
    left = z[:, 1:-3, j]
    if masked:
        x = [left, z[:, :-4, j], z[:, 3:-1, j], z[:, 4:, j]]
    else:
        other = z[:, 1:-3, (j + 1) % 4]
        x = [left, z[:, :-4, j], other, left * other]
    # One transition per training clip precedes all dense prediction rows.
    ix = np.arange(len(z))
    t = ix % y.shape[1]

    def pack(a):
        return np.r_[a[ix, t], a.ravel()]

    return np.column_stack([pack(a) for a in x]), pack(y)


def detect(seq, audio, name):
    phase, cyc, blind = [norm(audio[k]) for k in ("phase", "cyclic", "separated")]
    z = latent(seq)
    tasks = []
    for j in range(4):
        k = 1 + 4 * j
        tasks.append((phase[:, [0, k, k + 1, k + 2]], phase[:, k + 16]))
    for j in range(4):
        tasks.append((cyc[:, [j, j + 8, j + 12, j + 16]], cyc[:, j + 24]))
    tasks.extend(transition(z, j, False) for j in range(4))
    for j in range(4):
        tasks.append((blind[:, [j, j + 4, j + 8, j + 12]], blind[:, j + 16]))
    tasks.extend(transition(z, j, True) for j in range(4))
    # First level cues, then four joint hypotheses about their dependence.
    cues = norm(
        np.column_stack(
            [
                phase[:, 17:].max(1),
                cyc.max(1),
                blind[:, 4:8].max(1),
                np.abs(np.diff(z, axis=1)).mean((1, 2)),
                phase[:, 1:17].std(1),
                cyc.std(1),
                blind[:, 12:16].mean(1),
                np.abs(z[:, -1] - z[:, 0]).mean(1),
            ]
        )
    )
    for j in range(4):
        tasks.append((cues[:, [j, (j + 1) % 4, (j + 2) % 4]], cues[:, j + 4]))
    descriptors = []
    scores = []
    for i, raw in enumerate([phase, cyc, None, blind, None, cues]):
        group = tasks[4 * i : 4 * i + 4]
        pred = search(group, 550, 700, name + "-" + NAMES[i])
        err = np.column_stack([y for x, y in group]) - pred
        if raw is None:
            e = err[len(z) :].reshape(len(z), -1, 4)
            score = distance(
                np.c_[e.mean(1), e.std(1), abs(e).max(1), np.mean(e**4, axis=1)]
            )
        else:
            score = 0.65 * distance(raw) + 0.35 * distance(np.c_[err, abs(err)])
        scores.append(score)
        if raw is None:
            descriptors.append(np.c_[e.mean(1), e.std(1), abs(e).max(1)])
        else:
            descriptors.append(np.c_[err, pred])
    return np.column_stack(scores), conditional_scores(seq, descriptors)


def conditional_scores(seq, descriptors):
    """Match operating context first, then score deviations in stereo band ratios."""
    near, far = seq[:, 0], seq[:, 1]
    diff = near - far
    context = norm(np.c_[far.mean(1), far.std(1)]).astype("f")
    response = norm(np.c_[diff.mean(1), diff.std(1), near.mean(1), near.std(1)]).astype(
        "f"
    )

    def squared(x, idx):
        y = x[idx]
        return ((x * x).sum(1)[:, None] + (y * y).sum(1) - 2 * (x @ y.T)).clip(
            0
        ) / x.shape[1]

    # Sum across both normal reference domains after nearest-context matching.
    result = []
    for idx, count in [(np.arange(990), 12), (np.arange(990, 1000), 3)]:
        common = squared(context, idx)
        common[idx, np.arange(len(idx))] = np.inf
        scores = []
        for descriptor in [None, *descriptors]:
            d = (
                common
                if descriptor is None
                else common + 0.2 * squared(norm(descriptor).astype("f"), idx)
            )
            neighbors = idx[np.argpartition(d, count, axis=1)[:, :count]]
            residual = response - response[neighbors].mean(1)
            # Normalize each frequency band using normal leave-one-out residuals.
            z = residual / residual[idx].std(0).clip(0.35)
            energy = (z * z).reshape(len(z), 4, 32)
            local = np.partition(energy, 28, axis=2)[:, :, 28:].mean((1, 2))
            value = np.log(0.6 * energy.mean((1, 2)) + 0.4 * local + 1e-6)
            scores.append(
                ((value - np.median(value[idx])) / value[idx].std().clip(0.15)).clip(
                    -5, 5
                )
            )
        result.append(np.column_stack(scores))
    return np.minimum(*result)
