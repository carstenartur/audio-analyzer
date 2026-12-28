# Stereo development benchmark for DCASE 2026 Task 2

This opt-in experiment runs outside the Maven reactor and the live audio path.
It reads the [seven development archives](https://zenodo.org/records/19336329)
locally. No audio, model checkpoints or previous predictions are included.

## Run on Linux

Use JDK 25, Python 3.12 in a virtual environment, curl and sha256sum.
Use the [merged Regelsuche changes](https://github.com/carstenartur/Regelsuche/pull/1812)
at commit 4f068e2ffdce2e28e01dffb3bca37bee8274627b for the three math sources.
Set ROOT to the directory containing the seven dev_*.zip files (including
dev_ToyCar_r2.zip). Run from scripts/dcase2026.

```bash
export ROOT=/absolute/path/to/archives
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
python -m pip install -r requirements.txt
bash build.sh /absolute/path/to/Regelsuche
cd main
python -m unittest discover -s ../src -p 'test_*.py'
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
  profiles.py computes 4 ms second moments, estimates the dominant modulation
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
* Rules.java selects candidate equations through the public SparseEquationSearch
  API. Profiles.java calls PeriodicStatistics for folding and correlation and
  JointPower for covariance-based separation. These three classes must be
  present in the Regelsuche source checkout supplied to build.sh. They are
  compiled against the pinned dependencies until a release includes them.
  The adapters live in the benchmark package and never access package-private
  classes directly. No changes to the runtime SDK are required.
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

## Matching normal recordings

The second experiment retrieves normal recordings by the mean and standard
deviation of the far microphone's 32 log-power bands. It uses 12 neighbors
from the 990 source normals and three from the ten target normals. Each
detector adds 0.2 times its mean squared standardized descriptor distance
to the mean squared standardized far-channel distance. For temporal models
the descriptor summarizes prediction errors. Other models use predictions
and residuals. The unconditioned control omits descriptor distance.

For each reference domain the runner predicts the mean and deviation of
the near and near-minus-far log powers from these neighbors. Normalized
residual energy mixes all 32 bands (60%) and the largest four (40%).
Self matches are excluded. The smaller of the two calibrated domain scores
is retained. In replay, unconditioned, direct_* and conditioned add 0.015
times their score in log space while keeping the previous contribution.
The conditioned score is the mean of the six direct_* values. Compare
against unconditioned to isolate the contribution of the symbolic descriptors.

## Simulated fault experiment

[DCASE 2026 Task 2 rules](https://dcase.community/challenge2026/task-first-shot-unsupervised-anomalous-sound-detection-for-machine-condition-monitoring)
exclude test recordings from training and permit simulated anomalies. This
experiment uses only normal training clips from the 2026 development archives,
no external sound, no pretrained weights and no earlier DCASE datasets.

After building as above, run these commands inside main/ with ROOT and the
thread settings exported. The reference argument is optional. Without it
the runner writes detectors.csv and simulation.csv and skips the historical
comparison. With it, scores.csv is overwritten in the current directory.

```bash
python ../src/test_simulation.py
python ../src/simulate.py
python ../src/fault_search.py /absolute/path/to/reference.csv
python ../src/fault_uncertainty.py
```

The simulator modifies stereo band powers (64 ms frames, 125 Hz bands).
It creates a narrow resonance, a harmonic series, a periodic impact train,
amplitude modulation, high-frequency friction and a short attenuation.
A shared perturbation is weaker on the far microphone. These are proxies
for changes in machine sound. No physical fault labels are inferred.

Per machine each of 1,000 normal recordings has six transformed versions.
Each recording stays in one split together with all its variants. There
are 700 original recordings for fitting, 150 for equation selection and
normal calibration, and 150 for an independent synthetic audit. A fixed
normal dictionary provides 12 neighbors based on far-channel power.
Each training query excludes its own original. Six Regelsuche equations
per machine predict -1 for normal and +1 for perturbed features, using
only fit rows to generate candidates. Synthetic audit AUC measures the
ability to recognize the simulator. The development metric uses only the
1,400 real test clips. The fixed mean of the six calibrated scores adds
0.015 times its value to the frozen log reference. Single-branch results
are exploratory. The bootstrap keeps models fixed and resamples within
machine, domain and label. Repeated development comparisons cannot establish
performance on unseen evaluation machines.

The historical CPU comparison charges 1,004.142711949 CPU seconds for
the frozen comparator. It adds measured audio processing, simulation,
training (including JVM CPU), prediction and fusion. Reading and decoding,
archive verification, reporting and separate tests are outside the budget.
The 1,139.137514 second ceiling is checked after the comparison.

## Dynamic stereo fault experiment

The following runs a separate experiment in the same main/ directory.
Archive any previous scores first as the CSV names are shared.

```bash
python ../src/test_dynamics.py
python ../src/tracks.py
python ../src/dynamics.py /absolute/path/to/reference.csv
python ../src/fault_uncertainty.py
```

The optional reference.csv contains frozen scores as described above.
Omit it for training and raw prediction only. The uncertainty calculation
requires the comparison scores. Use the same ROOT and thread limits.

1. For each clip, choose one carrier from the shared stereo spectrum with
   a bonus for its octave. This is a proxy for a tonal component, with no
   assumption that the peak measures shaft speed. For each complete 128 ms
   frame, translate seven complex FFT bins around each component to bins
   1 through 7 on a 16-sample grid. The original phase at frame start is
   preserved. Each band's centre is bin 4 plus the sub-bin frequency offset
   multiplied by its harmonic order.
2. Fit each channel and component with Regelsuche ConditionedWaveform.
   Each stored trajectory in *-tracks.npz contains amplitude, local phase
   in radians and residual RMS. The underlying physical model for order h
   in a frame is A cos(2 pi h f t + phase) with t local to that frame.
   The final incomplete frame is discarded. This is a batch narrow-band
   model, separate from the live display.
3. On training recordings only, add phase-locked second harmonic energy,
   slip the octave phase, vary interchannel delay, integrate a sinusoidal
   speed fluctuation, add a decaying periodic excitation or apply a
   temporary load change with integrated slowdown. Phase and amplitude
   are changed at the fitted-component level. The residual is held fixed.
   These are hypotheses, not a calibrated physical machine simulator.
4. Calculate changes between adjacent circular phase means, harmonic
   locking, channel coherence and amplitude and frequency dynamics.
   Train six Regelsuche equations per machine on original/synthetic pairs.
   The protocol uses the same splits, log-score weight and historical CPU
   accounting as the band-power experiment. As before, zero in a formula
   log is a validation fallback. The combined score includes all six terms
   with fixed weights. Synthetic audit AUC is separate from the real
   development metric. Do not select deployment settings from test labels.

## Multiple carriers and stereo residuals

Use the same archive directory, build and thread settings. Run in main/.
The reference for this stage is the previous dynamics experiment's
scores.csv, including the plus_phase_slip column. Copy that CSV to a
separate location first. Each experiment writes its own scores.csv.

```bash
python ../src/test_multitone.py
python ../src/multitone.py
python ../src/multi_search.py /absolute/path/to/previous/scores.csv
python ../src/fault_uncertainty.py
```

The optional comparison charges the entire prior dynamics pipeline
(1057.06651854 CPU seconds) toward the unchanged 1139.137514 second limit.
Without a reference the script emits the six detector scores and six raw
controls. No prior predictions enter fitting. The archive checks and PCM
decoding are outside the timed portion, as in the earlier experiments.

* Select three carrier candidates using local spectral contrast and suppress
  overlapping harmonic families. These are possible tones, not labeled shafts.
* Track each local ridge over complete 128 ms frames within four bins of
  its initial position. A three-frame average and parabolic interpolation
  reduce jitter. This offline smoother uses future frames of the same clip.
* Assign orders one through four by nearby peaks. Measure relative levels,
  phase locking and deviations from integer multiples.
* Weight phase and gain estimates by local spectral concentration on the
  weaker channel. A loud signal on only one microphone cannot dominate.
* Subtract confirmed sinusoidal components by orthogonal projection onto
  integer FFT bins in rectangular frames. Model residual band energies
  and their time variation across 32 frequency regions.
* Estimate one propagation lag with GCC-PHAT within 32 samples and fit
  positive band gains after alignment. This is a direct-path approximation.

For each group, three normal-only Regelsuche equations predict related
measurements. The first 550 source normals fit the equations, the next 150
select against a zero predictor. The detector combines the normal-neighbor
score of the group (65%) with that of its signed and absolute prediction
errors (35%). A control uses only the original group. Both use the same
source and target normal reference sets. The six-way mean and each
individual score add 0.015 times their value to the frozen log reference.
The bootstrap compares the fixed mixtures with the reference and the
corresponding controls. Single additions are exploratory.

## Normal-only state selection

Keep a separate copy of the preceding multi_search scores.csv. In a clean
main directory with the same archive configuration and compiled classes run

```bash
python ../src/multitone.py
python ../src/state_selection.py /absolute/path/to/previous/scores.csv
python ../src/fault_uncertainty.py
```

Four acoustic clusters per machine approximate operating states. They use
log carrier frequency, residual level, spectral tilt and tonality from the
first 700 shuffled source normals and ten target normals. They are not
ground-truth speed or load labels. The six previous detectors stay fixed.
On 180 further source normals, Regelsuche predicts each detector's bounded
upper-tail loss from the four context variables. Another 60 normals validate
the equations. For each cluster, average predicted loss and observed loss
with equal weights, shrinking the latter toward the pooled loss with 12
pseudo-observations. Choose the minimum before scoring test examples.
The last 50 source normals per machine audit the proxy independently.

The selected term replaces tracking with its original log weight 0.015.
Baseline and uniform scores must reproduce the prior tracking and mean
variants. Guarded switching requires 12 observations and an improvement
over tracking exceeding one standard error. Empirical selection drops the
risk equations. Global selection pools all states per machine. Inspect
*-policy.json, *-risk.txt, normal_audit.csv, routes.csv and contrasts.csv.
Low normal loss does not guarantee separation from actual anomalies.
Budget accounting charges the frozen upstream pipeline once, plus stereo
features, detector and selector fitting, routing and fusion. Archive I/O
and post-hoc metric and uncertainty calculations remain outside the budget.

