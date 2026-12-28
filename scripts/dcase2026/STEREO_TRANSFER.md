# DCASE 2026 Task 2 stereo transfer study

This is a new, standalone WAV-to-score experiment. It uses no earlier scores, clips,
parameters or checkpoints. The earlier 62.8573 development result is a historical
comparison only. The new global control is separate. Neither an official submission
nor a rerun of the older detector is performed.

## Protocol fixed before scoring

* Read all 7 development machines and then the 5 distinct evaluation machines.
  Use 990 shuffled source normals, 10 target normals and 200 queries per machine.
  Check archive MD5, WAV format, uniqueness and the two microphone signals.
* Extract spectral detail, modulation, relative power and complex interchannel
  coherence. Learn 16 sparse Regelsuche equations predicting near-channel band
  levels from the far channel. The first 550 source normals fit the equations
  and the next 150 select them against a constant. Keep target and source
  normal memories separate, with self-exclusion.
* Compare a joint representation with independent 16-band scoring (BEAM idea)
  and relative-deviation weighted time pooling (RDP, exponent 4).
  These are adaptations to stereo hand-engineered features. They do not use
  the neural frontends in [Fujimura et al., DCASE 2026, Table 2](https://dcase.community/documents/workshop2026/proceedings/DCASE2026Workshop_Fujimura_17.pdf).
* Estimate carrier, propagation lag and level ratio per normal clip. Inject
  one of six synthetic perturbations before feature extraction. They approximate
  imbalance, damped impacts, gear sidebands, gated friction noise, resonance
  and speed modulation. They are hypotheses, not physical fault diagnoses.
* Fit a 16-unit neural network on 144 reserved source normals and their
  perturbations. Use the next 84 pairs to choose one of 18 predeclared blends
  per machine by synthetic AUC, mean and worst-family sensitivity, clean false
  alarms and a penalty for extra contributions. Use the last 60 pairs for
  synthetic audit and set the decision cutoff at the clean 90th percentile.
  The remaining two source normals are processed but unused in fitting.
* The primary result is always **joint**. Its learning algorithm and
  hyperparameters are fixed for both splits. Only development reports
  ablations. The evaluator is loaded after development. All five evaluation
  machines are scored before reading any ground-truth labels. Join by filename
  and require agreement with the pinned official evaluator to 1e-7 points.
* Charge shared extraction once, plus every synthetic example, model, control,
  search, prediction and child JVM. Reuse spectral features across all variants.
  Per 8,400 recordings the limit is 1,139.137514 process CPU seconds.
  Apply the proportional ceiling to 6,000 evaluation recordings. As previously,
  archive I/O, decoding, integrity checks, separate tests and reporting are excluded.
  Runner hardware can differ from earlier experiments.

## Local reproduction

Use the JDK 25 and Python 3.12 environment from this directory's README and
the versions in the branch workflow. Put the checked WAV archives from
[development](https://zenodo.org/records/19336329),
[additional training](https://zenodo.org/records/20151556) and
[evaluation](https://zenodo.org/records/20437238) in ROOT. Set DOWNLOAD=1 for
automatic retrieval. Use an unmodified, clean checkout of the
[official evaluator](https://github.com/nttcslab/dcase2026_task2_evaluator/tree/f6a94a2b5e614a9626c9d1ccff6df0705e6aaa75).

```bash
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 MKL_NUM_THREADS=1 MPLBACKEND=Agg
export ROOT=/absolute/path/to/archives
python -m pip install -r requirements.txt 'setuptools<81' pandas==2.3.3 matplotlib seaborn librosa
bash build.sh /absolute/path/to/Regelsuche
cd main
python -m unittest discover -s ../src -p 'test_*.py'
python ../src/stereo_study.py development
python ../src/stereo_study.py evaluation /absolute/path/to/dcase2026_task2_evaluator
```

Local predictions stay in the evaluator checkout. Do not commit the data,
generated teams directory, fitted equations or raw predictions.

