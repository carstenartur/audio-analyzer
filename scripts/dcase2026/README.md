# Stereo development benchmark for DCASE 2026 Task 2

This opt-in experiment runs outside the Maven reactor and the live audio path.
It reads the [seven development archives](https://zenodo.org/records/19336329)
locally. No audio, model checkpoints or previous predictions are included.

## Run on Linux

Use JDK 25, Python 3.12 in a virtual environment, curl and sha256sum.
Set ROOT to the directory containing the seven dev_*.zip files (including
dev_ToyCar_r2.zip). Run from scripts/dcase2026.

```bash
export ROOT=/absolute/path/to/archives
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
python -m pip install -r requirements.txt
bash build.sh
cd main
python ../src/test_benchmark.py
python ../src/benchmark.py
# Optional, with externally supplied frozen comparator scores
python ../src/replay.py /absolute/path/to/reference.csv
```

The build pins Regelsuche 0.5.5 and checks jar digests before compilation.
Archive MD5 values identify the dataset version. The runner validates stereo
PCM, unique recording IDs and split counts. It writes standalone.csv and
one formula log per detector and machine. Each line contains the task index,
candidate count, penalized validation loss and selected expression. Zero
denotes fallback to the standardized training mean.

## Boundaries and limitations

* benchmark.py owns inventory, ordering, stereo band extraction and evaluation.
  envelopes.py computes 4 ms second moments, estimates the dominant modulation
  in the near/far log power ratio, folds it into 16 phase bins and measures
  normalized spectral correlation at the first two cyclic orders.
  The period is an acoustic proxy for shaft rotation. Separation uses
  whitening and a two-channel rotation that minimizes local cross-power.
  Symbolic relations score the resulting components. Their physical identity
  is unknown.
* methods.py fits four relations per detector. In addition to phase, cyclic
  and separated-source features, it models a four-dimensional PCA state with
  nonlinear transitions, reconstructs masked samples from two past and two
  future frames, and predicts second-level cues from related first-level
  measurements. These hypotheses measure inconsistency, not causal fault
  diagnoses. The bidirectional path requires future context.
* Rules.java is a temporary classpath adapter in the Regelsuche package
  because SparseAdditiveSearch is package-private in 0.5.5. Keep equation
  generation in Regelsuche. A public fitting API would remove this split
  package. Keep PCM, machine IDs, evaluation and validation policy here.
  No changes to the runtime SDK are required.
* Per machine the first 990 source training normals are shuffled with seed
  42, followed by 10 target normals and 200 queries. Normalization and PCA
  use 700 source normals. The first 550 train the equations, the following
  150 select against zero with a complexity penalty. Temporal tasks use
  one training transition per recording and predict all interior steps.
  Scores use source and target three-neighbor distances with self-exclusion.
  Test labels enter only the metrics. The score is the harmonic mean of
  21 percentages (source AUC, target AUC and standardized pAUC at 0.1 per
  machine). Both domain AUCs use all anomalies.

## Comparing against an earlier pipeline

The standalone mean measures only the six new detectors. The optional replay
needs a CSV with id,baseline,counterfactual for all 1,400 test IDs.
The positive baseline score already includes 0.015 times the earlier
counterfactual detector in log space. Replay replaces half that contribution
with each new score or their fixed arithmetic mean. It does not retrain the
earlier pipeline. No labels are used to choose weights. Repeated exploration
of the development set does not establish hidden evaluation performance.
