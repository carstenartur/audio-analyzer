"""Run in scripts/dcase2026/main after build.sh. No archived predictions."""

import csv
import json
import os
import subprocess
import sys
import time
from pathlib import Path

import numpy as np
from scipy.stats import hmean

from fault_search import LIMIT, cpu
from score import metrics
from stereo_data import entries, EVAL, fetch, wavs
from stereo_features import FAULTS, describe, perturb
from stereo_model import PRIMARY, fit


def infer(machine):
    rng = np.random.default_rng(42)
    original, synthetic, names = [], [], []
    extraction, simulation = 0., 0.
    for i, (filename, x) in enumerate(wavs(machine)):
        start = time.process_time()
        original.append(describe(x))
        extraction += time.process_time() - start
        if 700 <= i < 988:
            start = time.process_time()
            synthetic.append(describe(perturb(x, (i - 700) % len(FAULTS), rng)))
            simulation += time.process_time() - start
        if i >= 1000:
            names.append(filename)
    start = cpu()
    values, cutoffs, info = fit(original + synthetic, machine + "-equations")
    timing = [extraction, simulation, cpu() - start]
    print("FIT", machine, "cpu", timing, json.dumps(info), flush=True)
    return names, values, cutoffs, timing


def ground_truth(root, machine, field, keys):
    path = root / ("ground_truth_" + field) / f"ground_truth_{machine}_section_00_test.csv"
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.reader(stream))
    data = {row[0]: int(row[1]) for row in rows}
    if len(rows) != 200 or set(data) != set(keys) or set(data.values()) != {0, 1}:
        raise ValueError(f"{machine} incomplete {field}")
    return np.array([data[k] for k in keys], dtype=bool)


def export(root, machine, keys, scores, cutoff):
    directory = root / "teams" / "audio" / "stereo"
    directory.mkdir(exist_ok=True, parents=True)
    for prefix, rows in (("anomaly_score", scores), ("decision_result", (scores > cutoff).astype(int))):
        with (directory / f"{prefix}_{machine}_section_00_test.csv").open("w", newline="") as f:
            csv.writer(f).writerows(zip(keys, rows, strict=True))


def check_official(root, expected):
    result = root / "teams_result" / "stereo_result.csv"
    result.unlink(missing_ok=True)
    subprocess.run([sys.executable, "dcase2026_task2_evaluator.py", "--teams_root_dir",
                    "./teams", "--dir_depth", "2", "--result_dir", "./teams_result",
                    "--out_all", "False"], cwd=root, check=True)
    with result.open(newline="") as f:
        scores = [100 * float(row[2]) for row in csv.reader(f) if row and row[0] == "official score"]
    if len(scores) != 1:
        raise ValueError("Missing or repeated official score")
    np.testing.assert_allclose(scores[0], expected, atol=1e-7, rtol=0)
    print("VERIFIED official evaluator", scores[0], flush=True)


def summarize(data, official=None):
    results = {}
    for machine, (names, scores, cutoffs, _) in data.items():
        if official:
            y = ground_truth(official, machine, "data", names)
            src = ~ground_truth(official, machine, "domain", names)
        else:
            y = np.array(["_anomaly_" in k for k in names])
            src = np.array(["_source_" in k for k in names])
        if not all((a & b).sum() == 50 for a in (src, ~src) for b in (y, ~y)):
            raise ValueError("Unexpected class/domain balance")
        for key in ([PRIMARY] if official else scores):
            m = np.array(metrics(y, src, scores[key])) * 100
            results.setdefault(key, []).extend(m)
            print("MACHINE", machine, key, *m, "harmonic", hmean(m))
    totals = {k: float(hmean(m)) for k, m in results.items()}
    for key, value in totals.items():
        print("TOTAL", "evaluation" if official else "development", key, value, flush=True)
    return totals[PRIMARY]


def experiment(machines, official=None):
    data = {}
    # Wait for the integrity-checked downloads in the independent I/O process.
    for machine in sorted(machines):
        if os.environ.get("PREFETCH") == "1":
            root = Path(os.environ["ROOT"])
            for _ in range(2400):
                if (root / (machine + ".ready")).exists():
                    break
                if (root / "failed").exists():
                    raise RuntimeError("Dataset download failed")
                time.sleep(1)
            else:
                raise TimeoutError(machine)
        else:
            fetch(machine)
        data[machine] = infer(machine)
    spent = sum(sum(row[3]) for row in data.values())
    cap = LIMIT * len(machines) / 7
    print("BUDGET", len(data) * 1200, "stereo", spent, "limit", cap, flush=True)
    if official:
        for machine, (names, values, thresholds, _) in data.items():
            export(official, machine, names, values[PRIMARY], thresholds[PRIMARY])
    score = summarize(data, official)
    if official:
        check_official(official, score)
    if spent > cap:
        raise RuntimeError("CPU ceiling exceeded")
    return score


if __name__ == "__main__":
    if sys.argv[1] == "development":
        experiment(entries)
    elif sys.argv[1] == "evaluation":
        experiment(EVAL, Path(sys.argv[2]).resolve())
    else:
        raise ValueError("Select development or evaluation")
