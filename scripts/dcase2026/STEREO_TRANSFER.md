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

## Results on 28 December 2026

[Run 52386965782](https://github.com/carstenartur/audio-analyzer/actions/runs/52386965782)
at [9210f4c](https://github.com/carstenartur/audio-analyzer/commit/9210f4c807c43fa4bfd57f38e11cc390d10fdccf)
passed 30 standalone tests. All 17 archive digests matched.
The primary score fell 6.24 points short of the historical 62.86 development
reference. The original system depended on stored development predictions,
so this comparison does not isolate a change to any one component.

| Development variant | Score |
|---|---:|
| Global stereo control with equations | 56.1918 |
| Independent bands | 55.9222 |
| Bands with relative deviation pooling | 55.8431 |
| Bands with relative deviation pooling without the rule term | 55.7439 |
| Fixed 15% neural contribution | 56.6721 |
| Predeclared joint model | 56.6206 |

| Dataset | Machine | Source AUC | Target AUC | pAUC | Harmonic |
|---|---|---:|---:|---:|---:|
| Development | ToyCarEmu | 45.980 | 75.460 | 50.421 | 54.711 |
| Development | ToyCar_r2 | 47.680 | 77.600 | 54.105 | 57.315 |
| Development | bearingEmu | 56.880 | 58.560 | 53.947 | 56.397 |
| Development | fan | 48.660 | 59.200 | 53.316 | 53.382 |
| Development | gearboxEmu | 51.760 | 56.360 | 49.947 | 52.554 |
| Development | sliderEmu | 60.520 | 68.700 | 55.053 | 60.921 |
| Development | valveEmu | 59.520 | 82.280 | 52.526 | 62.509 |
| Evaluation | BlowerDustCollector | 69.580 | 85.740 | 63.684 | 71.878 |
| Evaluation | Sander | 59.020 | 55.480 | 54.263 | 56.183 |
| Evaluation | SewingMachine | 60.960 | 63.200 | 58.737 | 60.911 |
| Evaluation | ToothBrush | 57.680 | 63.120 | 55.737 | 58.684 |
| Evaluation | ToyDrone | 56.500 | 57.580 | 51.263 | 54.972 |

The unmodified evaluator returned **59.98055006864041** on 1,000 evaluation
queries from the five new machine types. This equals the independent harmonic
mean over all 15 metrics. The published MSE and Mahalanobis baselines achieved
59.8029 and 54.7628 on that split. The new result falls between published
system positions 65 and 66. The difference from MSE is small and has not
been established as statistically significant. This retrospective comparison
confers no competition rank. See the [official results](https://dcase.community/challenge2026/task-first-shot-unsupervised-anomalous-sound-detection-for-machine-condition-monitoring-results).

| Charged CPU seconds | Development | Evaluation |
|---|---:|---:|
| WAV features | 31.860 | 20.899 |
| Simulation and simulated features | 21.251 | 13.982 |
| Fitting, selection and prediction | 27.261 | 18.508 |
| Total | 80.373 | 53.388 |
| Ceiling | 1139.138 | 813.670 |

The fitting stage retained 112/112 development equations and 74/80 evaluation
equations. Synthetic audit AUC averaged 83.01% and 75.89% respectively.
Every network reached the 90-iteration cap with a convergence warning.
Each selected blend retained the maximum 16% neural contribution. The
synthetic criterion failed to improve on the fixed 15% blend on development.
The test cases are disjoint from training, but repeated development studies
limit generalization claims. The evaluation set has now also been inspected.
Treat future tuning against it as exploratory.

