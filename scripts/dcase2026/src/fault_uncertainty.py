"""Paired bootstrap conditional on fitted models, stratified by machine/domain/class."""

import csv

import numpy as np
from scipy.stats import hmean

from score import metrics


def auc(normal, anomaly):
    delta = anomaly[:, :, None] - normal[:, None, :]
    return np.mean(delta > 0, axis=(1, 2)) + 0.5 * np.mean(delta == 0, axis=(1, 2))


def batch(groups):
    normal = np.concatenate(groups[:2], axis=1)
    anomaly = np.concatenate(groups[2:], axis=1)
    raw = auc(np.sort(normal, axis=1)[:, -10:], anomaly)
    return [
        auc(groups[0], anomaly),
        auc(groups[1], anomaly),
        0.5 + 0.5 * (raw - 0.05) / 0.95,
    ]


def run():
    rng = np.random.default_rng(20261227)
    with open("scores.csv") as f:
        rows = list(csv.DictReader(f))
    result = {k: [] for k in rows[0] if k != "id"}
    for machine in sorted({r["id"].split("/")[0] for r in rows}):
        sub = [r for r in rows if r["id"].startswith(machine + "/")]
        y = np.array(["_anomaly_" in r["id"] for r in sub])
        source = np.array(["_source_" in r["id"] for r in sub])
        idx = [np.where(a & b)[0] for a in (~y, y) for b in (source, ~source)]
        draws = [np.vstack([i, rng.choice(i, (1000, len(i)))]) for i in idx]
        for k, values in result.items():
            s = np.array([float(r[k]) for r in sub])
            m = batch([s[d] for d in draws])
            np.testing.assert_allclose(np.array(m)[:, 0], metrics(y, source, s))
            values.extend(m)
    scores = {k: hmean(v, axis=0) * 100 for k, v in result.items()}
    with open("paired.csv", "w") as f:
        w = csv.writer(f)
        w.writerow(
            [
                "method",
                "estimate",
                "low95",
                "high95",
                "adaptive_minus_method",
                "delta_low95",
                "delta_high95",
            ]
        )
        for k, s in scores.items():
            d = scores["adaptive"] - s
            w.writerow(
                [
                    k,
                    s[0],
                    *np.percentile(s[1:], [2.5, 97.5]),
                    d[0],
                    *np.percentile(d[1:], [2.5, 97.5]),
                ]
            )
    with open("contrasts.csv", "w") as f:
        w = csv.writer(f)
        w.writerow(["left", "right", "delta", "low95", "high95"])
        for a, b in [
            (k, "baseline") for k in scores if k.startswith("plus_") or k == "adaptive"
        ] + (
            [("adaptive", "control")]
            + [(k, k.replace("plus_", "raw_")) for k in scores if k.startswith("plus_")]
            if "control" in scores
            else (
                [("adaptive", k) for k in ("guarded", "empirical", "global", "uniform")]
                + [
                    (k, "baseline")
                    for k in ("guarded", "empirical", "global", "uniform")
                ]
                if "guarded" in scores
                else []
            )
        ):
            d = scores[a] - scores[b]
            w.writerow([a, b, d[0], *np.percentile(d[1:], [2.5, 97.5])])


if __name__ == "__main__":
    run()
