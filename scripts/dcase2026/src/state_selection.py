"""Normal-only choice of a stereo detector in each acoustic operating regime."""

import csv
import json
from pathlib import Path

import numpy as np
from scipy.stats import hmean
from sklearn.cluster import KMeans

from download import entries
from fault_search import LIMIT, cpu, write
from methods import search
from multi_search import PRIOR, score_groups
from multitone import NAMES
from score import metrics

TRACK = NAMES.index("tracking")
CONTEXT = ["log_carrier", "log_level", "spectral_tilt", "tonality"]


def context(groups):
    carrier, _, _, quality, residual, _ = groups
    bands = 0.5 * (residual[:, :32] + residual[:, 32:64])
    return np.column_stack(
        [
            np.log(carrier[:, 0]),
            bands.mean(1),
            bands[:, :8].mean(1) - bands[:, 24:].mean(1),
            quality[:, [0, 4, 8]].mean(1),
        ]
    )


def assign(x, centres):
    return ((x[:, None, :] - centres[None, :, :]) ** 2).sum(2).argmin(1)


def normal_loss(scores, centre, scale):
    # Compare upper-tail risk at a common robust scale, with a bounded loss.
    z = ((scores - centre) / scale).clip(-4, 4)
    return np.maximum(z, 0) + np.maximum(z - 1.5, 0) ** 2


def learn(x, scores, stem):
    if x.shape != (1000, 4) or scores.shape != (1000, 6):
        raise ValueError("Expected only normal training rows")
    # 700 source and 10 target normals already support the fixed detectors.
    support = np.r_[0:700, 990:1000]
    loc = x[support].mean(0)
    std = x[support].std(0).clip(1e-6)
    z = ((x - loc) / std).clip(-5, 5)
    centres = (
        KMeans(n_clusters=4, n_init=5, random_state=42).fit(z[support]).cluster_centers_
    )
    centres = centres[np.argsort(centres[:, 0])]
    # 180 independent source normals fit risk. 60 select equations, 50 audit.
    tx = z[700:940]
    s = scores[700:940]
    median = np.median(s[:180], 0)
    scale = (1.4826 * np.median(abs(s[:180] - median), 0)).clip(0.15)
    risk = normal_loss(s, median, scale)
    mu = risk[:180].mean(0)
    sigma = risk[:180].std(0).clip(0.05)
    y = (risk - mu) / sigma
    pred = search([(tx, y[:, j]) for j in range(len(NAMES))], 180, 240, stem + "-risk")
    pred = np.clip(mu + sigma * pred, 0, 10.25)
    group = assign(tx, centres)
    pooled = risk.mean(0)
    choices = []
    for i in range(len(centres)):
        mask = group == i
        n = int(mask.sum())
        empirical = (risk[mask].sum(0) + 12 * pooled) / (n + 12)
        expected = pred[mask].mean(0) if n else pooled
        loss = (empirical + expected) * 0.5
        winner = int(loss.argmin())
        # Fixed conservative alternative, switch only on evidence against tracking.
        diff = risk[mask, TRACK] - risk[mask, winner]
        safe = (
            winner if n >= 12 and diff.mean() > diff.std(ddof=1) / np.sqrt(n) else TRACK
        )
        choices.append(
            {
                "count": n,
                "method": NAMES[winner],
                "guarded": NAMES[safe],
                "empirical": NAMES[empirical.argmin()],
                "loss": loss.tolist(),
            }
        )
    return {
        "location": loc.tolist(),
        "scale": std.tolist(),
        "centres": centres.tolist(),
        "choices": choices,
        "global_method": NAMES[pooled.argmin()],
        "score_median": median.tolist(),
        "score_scale": scale.tolist(),
    }


def apply(policy, x, scores):
    z = ((x - np.array(policy["location"])) / np.array(policy["scale"])).clip(-5, 5)
    state = assign(z, np.array(policy["centres"]))
    options = policy["choices"]
    methods = np.array(
        [
            [NAMES.index(row[k]) for k in ("method", "guarded", "empirical")]
            for row in options
        ]
    )[state]
    selected = scores[np.arange(len(scores))[:, None], methods]
    return (
        state,
        methods,
        np.column_stack(
            [
                scores[:, TRACK],
                selected,
                scores[:, NAMES.index(policy["global_method"])],
                scores.mean(1),
            ]
        ),
    )


def run(previous=None):
    records = []
    decisions = []
    costs = []
    audits = []
    for stem in sorted(entries):
        with np.load(stem + "-multi.npz") as data:
            ids = data["ids"]
            if (
                len(set(ids)) != 1200
                or not all("_source_train_normal_" in k for k in ids[:990])
                or not all("_target_train_normal_" in k for k in ids[990:1000])
                or not all("/test/" in k for k in ids[1000:])
            ):
                raise ValueError("Unexpected partition")
            groups = [data[k] for k in NAMES]
            start = cpu()
            scores, _ = score_groups(groups, stem)
            detector_time = cpu() - start
            start = cpu()
            x = context(groups)
            policy = learn(x[:1000], scores[:1000], stem)
            frozen = json.dumps(policy, allow_nan=False, indent=2)
            elapsed = cpu() - start
            Path(stem + "-policy.json").write_text(frozen + "\n")
            start = cpu()
            states, methods, values = apply(json.loads(frozen), x[1000:], scores[1000:])
            elapsed += cpu() - start
            costs.append([stem, float(data["cpu"]), detector_time, elapsed])
            print(costs[-1], flush=True)
            # Audit only after freezing. These examples cannot influence selection.
            r = normal_loss(
                scores[940:990],
                np.array(policy["score_median"]),
                np.array(policy["score_scale"]),
            )
            _, _, audit = apply(policy, x[940:990], r)
            audits.append([stem, *audit.mean(0)])
            for key, st, ix, row in zip(
                ids[1000:], states, methods, values, strict=True
            ):
                decisions.append([key, st, *[NAMES[j] for j in ix]])
                records.append([key, *row])
    names = ["baseline", "adaptive", "guarded", "empirical", "global", "uniform"]
    write("normal_audit", ["machine", *names], audits)
    write("cpu", ["machine", "features", "detectors", "selection"], costs)
    write("routes", ["id", "state", "adaptive", "guarded", "empirical"], decisions)
    write("detectors", ["id", *names], records)
    if previous is None:
        return
    with Path(previous).open() as stream:
        rows = list(csv.DictReader(stream))
    ref = {row["id"]: row for row in rows}
    keys = np.array([r[0] for r in records])
    if len(rows) != 1400 or len(ref) != 1400 or set(keys) != set(ref):
        raise ValueError("Mismatched reference")
    start = cpu()
    base = np.array([float(ref[key]["baseline"]) for key in keys])
    bank = np.array([r[1:] for r in records])
    out = base[:, None] * np.exp(0.015 * bank)
    extra = cpu() - start
    np.testing.assert_allclose(
        out[:, 0], [float(ref[key]["plus_tracking"]) for key in keys], rtol=1e-8, atol=0
    )
    np.testing.assert_allclose(
        out[:, -1], [float(ref[key]["adaptive"]) for key in keys], rtol=1e-8, atol=0
    )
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
    cost = PRIOR + sum(a + b + c for _, a, b, c in costs) + extra
    write(
        "budget", ["prior", "fusion", "total", "limit"], [[PRIOR, extra, cost, LIMIT]]
    )
    print("CPU", cost)
    if cost > LIMIT:
        raise RuntimeError("CPU budget exceeded")


if __name__ == "__main__":
    import sys

    run(*sys.argv[1:])
