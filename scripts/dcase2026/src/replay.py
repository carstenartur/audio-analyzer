"""Recombine a frozen external comparator with standalone detector scores."""

import csv
import sys

import numpy as np
from scipy.stats import hmean

from methods import NAMES
from score import metrics


def read(path):
    with open(path) as stream:
        rows = list(csv.DictReader(stream))
    data = {r["id"]: r for r in rows}
    if len(rows) != 1400 or len(data) != 1400:
        raise ValueError("Expected 1400 unique held-out recordings")
    return data


def blend(base, previous, proposed):
    return base * np.exp(0.0075 * (proposed - previous))


def run(path):
    reference, new = read(path), read("standalone.csv")
    if reference.keys() != new.keys():
        raise ValueError("Mismatched test sets")
    extra = ["unconditioned", *["direct_" + k for k in NAMES], "conditioned"]
    totals = {k: [] for k in ["baseline", *NAMES, "mean", *extra]}
    machines = sorted({k.split("/")[0] for k in reference})
    if len(machines) != 7:
        raise ValueError("Expected seven machine types")
    for machine in machines:
        ids = [k for k in reference if k.startswith(machine + "/")]
        y = np.array(["_anomaly_" in k for k in ids])
        source = np.array(["_source_" in k for k in ids])
        if any(sum(a & b) != 50 for a in [y, ~y] for b in [source, ~source]):
            raise ValueError("Unexpected label distribution")
        base = np.array([float(reference[k]["baseline"]) for k in ids])
        cf = np.array([float(reference[k]["counterfactual"]) for k in ids])
        totals["baseline"].extend(metrics(y, source, base))
        for name in [*NAMES, "mean", *extra]:
            z = np.array([float(new[k][name]) for k in ids])
            score = base * np.exp(0.015 * z) if name in extra else blend(base, cf, z)
            totals[name].extend(metrics(y, source, score))
    for k, v in totals.items():
        print(k, 100 * hmean(v))


if __name__ == "__main__":
    run(sys.argv[1])
