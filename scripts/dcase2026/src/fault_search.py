"""Fit symbolic discriminants on paired original and perturbed training clips."""

import csv
import resource
import time
from pathlib import Path

import numpy as np
from scipy.stats import hmean
from sklearn.metrics import roc_auc_score

from download import entries
from methods import search
from score import metrics
from simulate import FAULTS

# Frozen prior cost and operating limit in process CPU seconds.
PRIOR = 1004.142711949
LIMIT = 1139.137514


def cpu():
    c = resource.getrusage(resource.RUSAGE_CHILDREN)
    return time.process_time() + c.ru_utime + c.ru_stime


def evidence(x, normal, origin):
    # Find the acoustic context in the far microphone and predict the two-channel descriptors.
    location = normal.mean(0)
    scale = normal.std(0).clip(0.01)
    ref = (normal - location) / scale
    z = ((x - location) / scale).clip(-12, 12)
    a = z[:, 1]
    b = ref[:, 1]
    d = (a * a).sum(1)[:, None] + (b * b).sum(1) - 2 * (a @ b.T)
    own = np.flatnonzero(origin < len(normal))
    d[own, origin[own]] = np.inf
    neighbors = np.argpartition(d, 11, axis=1)[:, :12]
    err = z - ref[neighbors].mean(1)
    # A local frequency excess, its harmonic stack, peak-to-mean and temporal changes.
    ratio = err[:, 2]
    peak = ratio.max(1)
    step = np.arange(2, 15)
    comb = ratio[:, step[:, None] * np.arange(1, 5)].mean(2).max(1)

    def top(m):
        return np.partition(m, -4, axis=1)[:, -4:].mean(1)

    return np.column_stack(
        [
            peak,
            comb,
            top(err[:, 5]),
            top(err[:, 4]),
            err[:, 0, 32:].mean(1),
            top(-ratio),
            top(err[:, 7]),
            top(err[:, 6]),
            top(err[:, 3]),
            top(err[:, 0]),
            top(ratio),
            top(abs(err[:, 1])),
        ]
    )


def split_order():
    # 700 fitting pairs, 150 selection pairs and 150 untouched synthetic audit pairs.
    # Keep a recording and every transformation of it in the same partition.
    return np.r_[0:693, 990:997, 693:841, 997:999, 841:990, 999, 1000:1200]


def model(original, synthetic, stem):
    ix = split_order()
    normal = original[ix[:700]]
    clean = evidence(original[ix], normal, np.arange(1200))
    sets = [
        [0, 10, 9, 11],
        [1, 0, 10, 11],
        [2, 6, 3, 11],
        [3, 8, 7, 11],
        [4, 9, 8, 11],
        [5, 7, 3, 11],
    ]
    fake = [
        evidence(synthetic[ix[:1000], j], normal, np.arange(1000))
        for j in range(len(sets))
    ]
    return fit_pairs(clean, fake, sets, stem + "-rules")


def fit_pairs(clean, transformed, columns, log):
    tasks = []
    for fake, cols in zip(transformed, columns, strict=True):
        paired = np.stack([clean[:1000, cols], fake[:, cols]], axis=1).reshape(2000, 4)
        x = np.vstack([paired, clean[1000:, cols]])
        x = ((x - paired[:1400].mean(0)) / paired[:1400].std(0).clip(0.01)).clip(-6, 6)
        tasks.append((x, np.r_[np.tile([-1.0, 1.0], 1000), np.zeros(200)]))
    predictions = search(tasks, 1400, 1700, log)
    if not np.isfinite(predictions).all():
        raise ValueError("Non-finite rule prediction")
    audit = predictions[1700:2000]
    # Calibration uses only original normal clips in the validation set.
    valid = predictions[1400:1700:2]
    scores = (
        (predictions[2000:] - np.median(valid, 0)) / valid.std(0).clip(0.15)
    ).clip(-4, 4)
    return scores, audit


def write(name, header, rows):
    with open(name + ".csv", "w", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(header)
        writer.writerows(rows)


def run(reference=None, *, track_model=None, faults=FAULTS):
    records = []
    costs = []
    checks = []
    for stem in sorted(entries):
        suffix = ".npz" if track_model is None else "-tracks.npz"
        with np.load(stem + suffix) as ar:
            ids = ar["ids"]
            if (
                len(set(ids)) != 1200
                or not all("_train_normal_" in k for k in ids[:1000])
                or not all("/test/" in k for k in ids[1000:])
            ):
                raise ValueError("Mixed partitions")
            if track_model is None:
                original, synthetic = ar["original"], ar["synthetic"]
                start = cpu()
                scores, audit = model(original, synthetic, stem)
            else:
                tracks, hz, length = ar["tracks"], ar["hz"], ar["length"]
                start = cpu()
                scores, audit = track_model(tracks, hz, length, stem)
            combined = scores.mean(1)
            costs.append([stem, float(ar["cpu"]), cpu() - start])
            print(costs[-1], flush=True)
            for k, v in zip(faults, audit.T, strict=True):
                checks.append([stem, k, roc_auc_score(np.tile([0, 1], 150), v)])
            records.extend(zip(ids[1000:], combined, *scores.T, strict=True))
    write("simulation", ["machine", "fault", "audit_auc"], checks)
    write("cpu", ["machine", "audio_and_simulation", "training_and_inference"], costs)
    write("detectors", ["id", "mean", *faults], records)
    if reference is None:
        return
    with Path(reference).open() as stream:
        rows = list(csv.DictReader(stream))
    baseline = {row["id"]: float(row["baseline"]) for row in rows}
    if (
        len(rows) != 1400
        or len(baseline) != 1400
        or set(baseline) != {r[0] for r in records}
    ):
        raise ValueError("Reference mismatch")
    start = cpu()
    base = np.array([baseline[r[0]] for r in records])
    bank = np.array([r[1:] for r in records])
    # Fixed additive weight from the preceding stereo experiment.
    out = np.column_stack([base, bank[:, 0], base[:, None] * np.exp(0.015 * bank)])
    extra = cpu() - start
    names = ["baseline", "standalone", "adaptive", *["plus_" + k for k in faults]]
    keys = np.array([r[0] for r in records])
    write("scores", ["id", *names], zip(keys, *out.T, strict=True))
    metrics_rows = []
    totals = {k: [] for k in names}
    for i in range(0, len(keys), 200):
        ids = keys[i : i + 200]
        y = np.array(["_anomaly_" in k for k in ids])
        source = np.array(["_source_" in k for k in ids])
        if not all((a & b).sum() == 50 for a in (y, ~y) for b in (source, ~source)):
            raise ValueError("Unexpected label distribution")
        for k, v in zip(names, out[i : i + 200].T, strict=True):
            values = 100 * np.array(metrics(y, source, v))
            totals[k].extend(values)
            metrics_rows.append([ids[0].split("/")[0], k, *values, hmean(values)])
    for k, v in totals.items():
        metrics_rows.append(["aggregate", k, *np.reshape(v, (-1, 3)).mean(0), hmean(v)])
        print(k, hmean(v))
    write(
        "metrics",
        ["machine", "method", "source_auc", "target_auc", "pauc10", "harmonic"],
        metrics_rows,
    )
    cost = PRIOR + sum(a + b for _, a, b in costs) + extra
    write(
        "budget", ["prior", "fusion", "total", "limit"], [[PRIOR, extra, cost, LIMIT]]
    )
    print("CPU", cost)
    if cost > LIMIT:
        raise RuntimeError("CPU budget exceeded")


if __name__ == "__main__":
    import sys

    run(*sys.argv[1:])
