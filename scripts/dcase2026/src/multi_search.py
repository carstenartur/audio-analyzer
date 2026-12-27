"""Normal-only symbolic scoring with a frozen oscillator benchmark."""

import csv
from pathlib import Path

import numpy as np
from scipy.stats import hmean

from download import entries
from fault_search import LIMIT, cpu, write
from methods import distance, norm, search
from multitone import NAMES
from score import metrics

PRIOR = 1057.0665185400003


def relations(groups):
    tones, motion, family, quality, residual, spatial = groups
    tasks = []
    for j in range(3):
        tasks.append((tones[:, [j, 6 + j, 9 + j, 12 + j]], tones[:, 3 + j]))
    for j in range(3):
        tasks.append((motion[:, [j, 6 + j, 9 + j, 12 + j]], motion[:, 3 + j]))
    for j in (0, 3, 6):
        tasks.append((family[:, [j, j + 9, 27 + j, 36 + j]], family[:, 18 + j]))
    for j in (0, 4, 8):
        tasks.append(
            (quality[:, [j, j + 1, j + 12, j + 24]], quality[:, 36 + 3 * (j // 4)])
        )
    # Three broad spectral regions, computed before prediction for both channels.
    for band in np.array_split(np.arange(32), 3):

        def pool(offset, band=band):
            return residual[:, band + offset].mean(1)

        tasks.append((np.column_stack([pool(i) for i in (32, 96, 128, 160)]), pool(0)))
    for band in np.array_split(np.arange(32), 3):

        def region(offset, band=band):
            return spatial[:, band + offset].mean(1)

        tasks.append(
            (
                np.column_stack([spatial[:, 1], region(2), region(34), region(66)]),
                region(98),
            )
        )
    return tasks


def score_groups(groups, stem):
    tasks = relations([norm(x, 550) for x in groups])
    pred = search(tasks, 550, 700, stem + "-relations")
    residual = np.column_stack([y for _, y in tasks]) - pred
    raw = np.column_stack([distance(x) for x in groups])
    scores = []
    for j in range(len(groups)):
        err = residual[:, 3 * j : 3 * j + 3]
        scores.append(0.65 * raw[:, j] + 0.35 * distance(np.c_[err, abs(err)]))
    return np.column_stack(scores), raw


def run(reference=None):
    records = []
    costs = []
    stats = []
    for stem in sorted(entries):
        with np.load(stem + "-multi.npz") as ar:
            ids = ar["ids"]
            if (
                len(set(ids)) != 1200
                or not all("_source_train_normal_" in k for k in ids[:990])
                or not all("_target_train_normal_" in k for k in ids[990:1000])
                or not all("/test/" in k for k in ids[1000:])
            ):
                raise ValueError("Unexpected partition")
            groups = [ar[k] for k in NAMES]
            start = cpu()
            scores, raw = score_groups(groups, stem)
            if not np.isfinite(scores).all():
                raise ValueError(stem)
            mean = scores.mean(1)
            control = raw.mean(1)
            costs.append([stem, float(ar["cpu"]), cpu() - start])
            print(costs[-1], flush=True)
            stats.append([stem, *ar["stats"].sum(0)])
            records.extend(
                zip(
                    ids[1000:],
                    mean[1000:],
                    *scores[1000:].T,
                    control[1000:],
                    *raw[1000:].T,
                    strict=True,
                )
            )
    write("tracking_stats", ["machine", "frames", "retained", "dominant"], stats)
    write("cpu", ["machine", "features", "models"], costs)
    write(
        "detectors",
        ["id", "mean", *NAMES, "control", *["raw_" + k for k in NAMES]],
        records,
    )
    if reference is None:
        return
    with Path(reference).open() as stream:
        rows = list(csv.DictReader(stream))
    baseline = {row["id"]: float(row["plus_phase_slip"]) for row in rows}
    if (
        len(rows) != 1400
        or len(baseline) != 1400
        or set(baseline) != {r[0] for r in records}
    ):
        raise ValueError("Reference mismatch")
    start = cpu()
    base = np.array([baseline[r[0]] for r in records])
    bank = np.array([r[1:] for r in records])
    out = np.column_stack([base, bank[:, 0], base[:, None] * np.exp(0.015 * bank)])
    extra = cpu() - start
    names = [
        "baseline",
        "standalone",
        "adaptive",
        *["plus_" + k for k in NAMES],
        "control",
        *["raw_" + k for k in NAMES],
    ]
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
