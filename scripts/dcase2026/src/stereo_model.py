"""Fixed learning recipe. All indices used for fitting precede the 200 queries."""

from pathlib import Path

import numpy as np
from sklearn.metrics import roc_auc_score
from sklearn.neural_network import MLPClassifier

from methods import distance, norm, search

# Ordered source normals, target normals, queries, synthetic training counterparts.
SYN = np.arange(1200, 1488)
ORIG = np.arange(700, 988)
TRAIN = slice(0, 144)
VALID = slice(144, 228)
AUDIT = slice(228, 288)
PRIMARY = "joint"


def standard(s):
    cal = s[ORIG[TRAIN]]
    return ((s - cal.mean(0)) / cal.std(0).clip(.05)).clip(-6, 8)


def compare(x):
    """Combine the existing domain-adjusted detector with local angular distance."""
    a = norm(x).astype("f")
    a /= np.linalg.norm(a, axis=1, keepdims=True).clip(1e-5)
    ds = []
    for idx, k in [(np.arange(700), 3), (np.arange(990, 1000), 1)]:
        d = (1 - a @ a[idx].T).clip(1e-6)
        d[idx, np.arange(len(idx))] = np.inf
        near = np.argpartition(d, k, axis=1)[:, :k]
        l = np.log(np.take_along_axis(d, near, axis=1).mean(1))
        adjusted = l - .5 * l[idx][near].mean(1)
        ds.append((adjusted - np.median(adjusted[idx])) / adjusted[idx].std().clip(.13))
    return standard(.55 * standard(distance(x)) + .45 * standard(np.minimum(*ds)))


def group_band(x):
    return standard(np.stack([compare(x[:, j]) for j in range(x.shape[1])], axis=1))


def equations(context, name):
    """One sparse equation per band for the expected level at the near sensor."""
    z = norm(context)
    tasks = []
    for j in range(16):
        # Far mean/spread, far dynamics and a second far-band level.
        inputs = np.column_stack((z[:, j, [1, 3, 5]], z[:, j ^ 1, 1]))
        tasks.append((inputs, z[:, j, 0]))
    pred = search(tasks, 550, 700, name)
    e = z[:, :, 0] - pred
    return np.column_stack((e, abs(e), pred, z[:, :, 4]))


def criterion(scores, use):
    """Reward sensitivity across fault families, penalize false alarms and tail spread."""
    clean = scores[ORIG[use]]
    faults = scores[SYN[use]]
    # Each contiguous six-tuple contains all six kinds.
    rate = (faults > np.quantile(scores[ORIG[TRAIN]], .90)).reshape(-1, 6).mean(0)
    auc = roc_auc_score(np.repeat([0, 1], len(clean)), np.r_[clean, faults])
    false_alarm = (clean > np.quantile(scores[ORIG[TRAIN]], .90)).mean()
    return .60 * auc + .25 * rate.mean() + .15 * rate.min() - .35 * false_alarm


def fit(rows, name):
    if len(rows) != 1488:
        raise ValueError("Expected 1200 stereo examples and 288 training perturbations")
    features = {k: np.stack([r[k] for r in rows]) for k in rows[0]}
    if not all(np.isfinite(arr).all() for arr in features.values()):
        raise ValueError("Invalid features")
    eq = equations(features["context"], name)
    formula = compare(eq)
    broad = np.column_stack([compare(features[k]) for k in
                             ("near", "ratio", "transfer", "detail", "envelope")])
    global_score = compare(features["mean"].reshape(len(rows), -1))
    mean_bands = group_band(features["mean"])
    rdp_bands = group_band(features["rdp"])
    base = standard(.38 * broad[:, 0] + .24 * broad[:, 1] + .08 * broad[:, 2]
                    + .08 * broad[:, 3] + .22 * broad[:, 4])
    # Matched changes in aggregation at a fixed total log-score weight.
    def mix(local):
        return standard(.62 * base + .26 * standard(local) + .12 * formula)

    ref = mix(global_score)
    beam = mix(mean_bands.mean(1))
    rdp = mix(rdp_bands.mean(1))
    no_eq = standard(.70 * base + .30 * standard(rdp_bands.mean(1)))
    # Small nonlinear classifier on formula errors, detector responses and band cues.
    net_input = np.column_stack((broad, mean_bands, rdp_bands, formula, norm(eq)))
    indices = np.r_[ORIG[TRAIN], SYN[TRAIN]]
    labels = np.repeat([0, 1], len(indices) // 2)
    net = MLPClassifier(hidden_layer_sizes=(16,), activation="tanh",
                        solver="adam", learning_rate_init=.004, alpha=.1,
                        max_iter=90, n_iter_no_change=10, tol=.001, random_state=42)
    net.fit(net_input[indices], labels)
    prob = net.predict_proba(net_input)[:, 1].clip(.01, .99)
    neural = standard(np.log(prob / (1 - prob)))
    # Select one conservative score blend using only reserved normal pairs.
    # No wall-clock or machine-name decision can affect the search.
    options = []
    focus = standard(np.sort(rdp_bands, axis=1)[:, -4:].mean(1))
    for i, detector in enumerate((rdp, beam, ref)):
        for weight in (0., .08, .16):
            for tail in (0., .10):
                candidate = (1 - weight - tail) * detector + weight * neural + tail * focus
                objective = criterion(candidate, VALID) - .025 * (weight + tail)
                options.append((objective, (i, weight, tail), candidate))
    _, config, selected = max(options, key=lambda a: a[0])
    outputs = {"global": ref, "beam": beam, "rdp": rdp, "no_rules": no_eq,
               "network": .85 * rdp + .15 * neural, PRIMARY: selected}
    thresholds = {k: float(np.quantile(s[ORIG[AUDIT]], .90)) for k, s in outputs.items()}
    active = sum(row.split("\t")[3] != "0" for row in
                 Path(name + ".txt").read_text().splitlines())
    info = {"rules": active, "configuration": config,
            "synthetic_auc": float(roc_auc_score(np.repeat([0, 1], 60),
                np.r_[selected[ORIG[AUDIT]], selected[SYN[AUDIT]]]))}
    queries = {k: v[1000:1200].astype(float) for k, v in outputs.items()}
    if not all(np.isfinite(v).all() and len(v) == 200 for v in queries.values()):
        raise ArithmeticError("Invalid query results")
    return queries, thresholds, info
