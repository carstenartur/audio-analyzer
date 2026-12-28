# Audio Analyzer

[![Java CI with Maven](https://github.com/carstenartur/audio-analyzer/actions/workflows/maven.yml/badge.svg?branch=master)](https://github.com/carstenartur/audio-analyzer/actions/workflows/maven.yml)
[![Collaboration E2E](https://github.com/carstenartur/audio-analyzer/actions/workflows/collaboration-e2e.yml/badge.svg?branch=master)](https://github.com/carstenartur/audio-analyzer/actions/workflows/collaboration-e2e.yml)
[![Tests](https://img.shields.io/endpoint?url=https://carstenartur.github.io/audio-analyzer/tests/badge.json)](https://carstenartur.github.io/audio-analyzer/tests/surefire-report.html)
[![Coverage](https://img.shields.io/endpoint?url=https://carstenartur.github.io/audio-analyzer/coverage/badge.json)](https://carstenartur.github.io/audio-analyzer/coverage/)
[![CodeQL](https://github.com/carstenartur/audio-analyzer/actions/workflows/codeql.yml/badge.svg?branch=master)](https://github.com/carstenartur/audio-analyzer/actions/workflows/codeql.yml)
[![License](https://img.shields.io/github/license/carstenartur/audio-analyzer)](LICENSE)
[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.20880130.svg)](https://doi.org/10.5281/zenodo.20880130)
[![RRID:SCR_029479](https://img.shields.io/badge/RRID-SCR__029479-blue)](https://scicrunch.org/resolver/SCR_029479)
[![SBOM](https://img.shields.io/badge/SBOM-CycloneDX-informational?logo=owasp)](https://github.com/carstenartur/audio-analyzer/dependency-graph/sbom)

**Reproducible audio experimentation and versioned DSP workflow engineering in Java.**

Audio Analyzer combines a desktop signal workbench with a collaborative browser-based workflow workbench. It is intended for people who want to inspect audio, compare processing results, build repeatable experiments or collaborate on a signal-processing graph while retaining deterministic Java models, semantic operations and auditable history.

The project provides stable DSP and measurement foundations, recording and replay, evidence export, server-authoritative workflow collaboration and an experimental acoustic-localization plugin. It is a research and engineering workbench—not a validated species detector, safety system or turnkey digital audio workstation.

> **Project status:** Active development. Signal analysis, recording/replay, deterministic workflow models, collaboration and versioned checkpoints form the stable platform. Acoustic localization remains explicitly experimental and requires measured geometry, hardware calibration and validation before real-world use.

## Why Audio Analyzer?

Many audio tools can visualize signals or execute processing chains. Audio Analyzer also treats the experiment and processing graph as reproducible engineering artifacts: inputs, workflow topology, accepted edits, checkpoints, recordings and evidence can be inspected, replayed, compared and audited.

The desktop and web workbenches share deterministic Java domain models rather than maintaining separate browser-local truths. This connects immediate signal inspection with collaborative workflow engineering and semantic version history.

## What you can do

|             Goal              |                                          Current support                                           |
|-------------------------------|----------------------------------------------------------------------------------------------------|
| Reproduce an experiment       | Deterministic demo sources, recording/replay, A/B reports and versioned workflow checkpoints       |
| Build a workflow visually     | Typed React Flow nodes and ports backed by immutable Java workflow models                          |
| Collaborate on a workflow     | Shared sessions, ordered SSE updates, presence, revision conflicts and canonical reload            |
| Undo safely                   | Personal or explicit shared semantic undo/redo with previews, blockers and durable history         |
| Merge workflow versions       | Exact base/local/remote checkpoints, typed conflicts and validated merge commits                   |
| Inspect a signal              | Waveform, phase, spectrum, spectrogram, RMS/peak measurements and diagnostic findings              |
| Explain a tonal signal        | Live Regelsuche formula, stable parameters, aligned original/model/residual plots and listening    |
| Preserve evidence             | Verified `.aarec` recordings, CSV/PNG exports, evidence bundles and versioned workflow checkpoints |
| Exchange an experiment setup  | Versioned `.audioexp` documents with plugin sections, migrations and explicit local bindings       |
| Explore localization research | Simulated microphone arrays, TDOA, beamforming, tracking and HumBugDB-oriented experiments         |

## Two workbenches, one reproducible model

### Desktop signal workbench

Use the Swing application when the signal itself is the focus: live or deterministic input, waveform and spectrum inspection, recording, replay and evidence export.

![Generated illustration of waveform, spectrum and measurements](docs/images/screenshot.png)

This is a deterministic analysis illustration generated by `DocImageRenderer`, not a capture of the
current Swing window. It explains the plotted quantities; follow the [desktop walkthrough](docs/getting-started.md#explore-a-signal-in-the-desktop-workbench)
for the actual controls. The image inventory records [provenance and visual review](docs/qa/documentation-visual-review-2026-11-20.md).

### Web workflow workbench

Use the packaged web application when the processing graph, collaboration or version history is the focus. The browser is a rendering and input client; accepted workflow state remains server-owned.

![React Flow workbench with a live server-owned collaboration session](docs/assets/screenshots/workbench/collaboration-session.png)

The web workbench supports three immutable collaboration modes:

- **Private workspace** — one actor with personal undo and redo.
- **Shared session with personal undo** — everyone sees accepted changes, while an actor can undo only their own current operation.
- **Shared session with shared undo** — an explicitly selected shared operation can be undone only after a fresh server preview and confirmation.

See [Collaborative workflows](docs/features/collaborative-workflows.md) for the user workflow and generated screenshots.

## First run

Requirements:

- Java 25 or newer;
- the included Maven Wrapper;
- Docker only for optional Testcontainers/Playwright integration scenarios.

Build the project:

```bash
./mvnw clean package
```

Run the desktop workbench:

```bash
DESKTOP_JAR=$(find audio-app/target -maxdepth 1 -type f \
  -name 'audio-app-*.jar' ! -name '*-workbench.jar' -print -quit)
java -jar "$DESKTOP_JAR"
```

The same desktop jar supports [headless microphone layout search and acoustic event markers](docs/measurement-design.md).

Run the web workflow workbench:

```bash
java -jar audio-app/target/audio-app-*-workbench.jar
```

Then open the local URL printed by the application. The initial graph is a read-only orientation example; create or join a collaboration session before editing.

Windows users should use `mvnw.cmd` and launch the unclassified `audio-app-<version>.jar` for the desktop or the `audio-app-<version>-workbench.jar` for the web application.

For a guided first experiment, continue with [Getting started](docs/getting-started.md).

## A practical first experiment

A useful introduction requires no microphone:

1. Start the desktop application, select **Demo mode**, select **Sine**, then choose **File > Start/Stop**.
2. Inspect the repeating waveform and its dominant spectral peak.
3. Enable averaging or peak hold to compare steady and transient behavior.
4. Record a short `.aarec` session, stop and finalize it, then replay it through the same analysis path.
5. Start the web workbench and create a workflow session.
6. Add a signal generator and a gain stage.
7. Open the semantic history preview before undoing the latest operation.

Follow [Getting started](docs/getting-started.md) for the exact recording controls and a complete
generator-to-gain browser example with parameters, connection, execution and expected output.
For a complete localization experiment with recording and evidence, use the
[microphone workflow](docs/features/microphone-experiments.md).

## Collaboration is semantic, not browser-local

Workflow edits are typed operations such as creating a node, connecting ports or changing a property. The server validates the actor, collaboration mode and expected revision before appending a new canonical operation.

Undo and redo are also new audited semantic operations. They do not erase accepted history, rewrite Git commits or depend on a browser-local/Yjs undo stack. A full reload obtains the graph and current undo/redo capabilities from the server.

![Personal semantic undo preview showing operation impact](docs/assets/screenshots/workbench/collaboration-personal-undo-preview.png)

The production-packaged client is exercised with two isolated Chromium contexts. The test proves live convergence, stale-revision rejection, presence separation, reconnect/replay, full reload and personal/shared undo/redo without fixed-delay sleeps.

## Stable foundations and experimental research

### Stable foundations

- immutable audio blocks, format descriptors and deterministic generators;
- bounded buffering and reproducible DSP pipelines;
- sample decoding, FFT, spectrum, spectrogram and measurement snapshots;
- microphone-array calibration profiles with explicit timing offsets, drift and error budgets;
- recording/replay and evidence-oriented exports;
- immutable workflow models and deterministic serialization;
- packaged React Flow client with server-authoritative collaboration;
- semantic checkpoint comparison and validated three-way merge;
- Hibernate-backed session history, transactional outbox and migration validation;
- JGit-backed workflow checkpoints through the shared storage library;
- architecture tests, static analysis, coverage, CodeQL and reproducible screenshots.

### Experimental areas

The acoustic-localization plugin contains research-grade simulation, calibration-event estimation, TDOA correction, beamforming, tracking, wingbeat features and dataset-oriented classification baselines. It exposes synchronization mode, trust status and timing-error evidence in snapshots and exports. Real microphone-array localization still requires measured geometry and validated calibration; automatic beacon detection, cycle-slip repair and continuous resampling are not claimed.

The bundled signal-model plugin fits locally stationary tones through Regelsuche,
shows a stable formula and compares the original, model and residual by plotting
and listening. Its Doppler pass-by example includes a complete synthetic PCM
experiment and conditional single-microphone speed fitting. It requires a stable
emitted tone and suitable passage coverage; it is not a validated roadside
speed instrument. See the [signal-model walkthrough](docs/features/signal-model.md).

The project deliberately keeps experimental claims separate from stable platform guarantees.

## Documentation

Start with the task that matches your goal:

- [Documentation home](docs/README.md) — guides organized for users, researchers, operators and contributors.
- [Getting started](docs/getting-started.md) — build, launch and first signal/workflow experiment.
- [Feature guides](docs/features/README.md) — signal inspection, recording, comparison and collaborative workflows.
- [Microphone experiments](docs/features/microphone-experiments.md) — simulation, live setup, replay, recovery and evidence export.
- [Live signal formula](docs/features/signal-model.md) — stable formula, waveform residuals, fair listening comparison and Doppler example.
- [Experiment readiness and runtime health](docs/features/experiment-health.md) — exact configuration checks, warnings and complete/incomplete results.
- [Portable experiment documents](docs/features/portable-experiment-documents.md) — desktop and browser open/save procedures and their supported scopes.
- [Collaborative workflows](docs/features/collaborative-workflows.md) — sessions, revision safety and semantic undo/redo.
- [Semantic workflow merge](docs/architecture/semantic-workflow-merge.md) — exact checkpoints, conflict types, resolution and audit guarantees.
- [Experimental acoustic localization](docs/plugins/acoustic-localization.md) — capabilities, evidence and limitations.
- [Architecture](ARCHITECTURE.md) — audio, workflow, collaboration, persistence and module boundaries.
- [Persistent workbench operation](docs/workbench-hibernate-persistence.md) — Hibernate/JGit mode, migrations and outbox operation.
- [Development](docs/development.md) — build, tests, quality gates and generated documentation.
- [Plugin development](docs/development/plugin-development.md) — stable API, ServiceLoader registration and contribution design.
- [Roadmap](ROADMAP.md) — current open product and research work.

## Modules

```text
audio-core                  immutable audio and workflow domain contracts
audio-geometry              reusable 2D geometry and localization constraints
audio-acquisition           microphone metadata, arrays, sources and calibration evidence
audio-dsp                   decoding, DSP, analysis, diagnosis and recording
audio-plugin-api            stable host-facing plugin contracts
audio-experiment-document   portable setup format, validation, migrations and CLI
audio-experimental-acoustic optional localization and dataset research plugin
audio-signal-model          optional Regelsuche signal formula and Doppler research plugin
audio-web-editor            React Flow source and reproducible production assets
audio-app                   Swing UI, Spring Boot workbench, persistence and plugin host
```

The optional `workbench-screenshot-tests` profile exercises the packaged application with Testcontainers and Java Playwright. It is not part of the default Docker-free Maven reactor.

## Quality and reproducibility

Before a contribution is merged, the repository expects:

```bash
./mvnw clean verify
```

This includes tests, formatting, architecture checks, coverage and static analysis. Browser collaboration and documentation screenshots use dedicated opt-in workflows because they require Docker and Chromium.

Web screenshots are executable documentation: the integration test establishes the documented state
and asserts its semantics before capture. The three microphone runtime fixtures are explicitly
labelled as fixed example data. The nine Java2D illustrations have a separate renderer and layout
tests; they are not evidence of an interactive Swing session. Every image also requires visual review.
See the [complete image inventory and dated QA record](docs/qa/documentation-visual-review-2026-11-20.md).

## AI-use disclosure

The development history includes documented AI-assisted contributions from GitHub Copilot,
including [Spring Boot and HTTP workbench integration (PR #250)](https://github.com/carstenartur/audio-analyzer/pull/250)
([merged source](https://github.com/carstenartur/audio-analyzer/commit/200973fa074ea22d3745a42085acfa3a9078f311)).
This record does not establish a contribution percentage, artifact-specific attribution
where it is undocumented, or AI-assisted mathematical derivation. Automated
verification is not independent human review.

## Citation and license

SciCrunch-approved resource citation: **Audio Analyzer, RRID:SCR_029479** ([resource resolver](https://scicrunch.org/resolver/SCR_029479)). Include the RRID alongside the DOI of the exact software release used. The RRID identifies the resource across versions and does not imply scientific validation.

Use the [Audio Analyzer project DOI](https://doi.org/10.5281/zenodo.20880130) for the software across releases. Cite the exact version for an experiment.

The current source uses [Regelsuche 0.5.5](https://doi.org/10.5281/zenodo.25141550) from Maven Central. The signal model fits waveforms with the Discovery SDK. The experimental acoustic module uses the Optimization SDK for measurement design.

[Audio Analyzer 0.1.0](https://doi.org/10.5281/zenodo.25135591) used [0.5.5-preview.3](https://github.com/carstenartur/Regelsuche/tree/9138b62f93bc3d7d07f7c9f567021cccb3f15186/maven). Use that pinned build when reproducing experiments from this release. See [citation guidance](CITATION.md).

Audio Analyzer is licensed under the [MIT License](LICENSE).

### Offline reference effects

Use `ReferenceEffects.identify(dry, wet, checkDry, checkWet, sampleRate)` in audio-dsp
with two independent, aligned mono probe pairs. Include low tones, transients,
quiet sections and a tail. Compare validationMse to bypassValidationMse before
reusing settings. Call settings.render on new samples or edit the four values.
The 320-point search assumes a fixed shelf, instantaneous compressor, tanh drive
and a single feedback comb as a simple reverb model. It cannot infer arbitrary
plugin order, compensate latency or prove a unique physical chain. Use short clips.

In the desktop app select **File → Identify reference effects**. Supply UTF-8 CSV
without a header, one sample per row in the order dry, processed, validation dry,
validation processed. Use decimal points and the same rate for both pairs.
Use an integer rate from 8,000 to 384,000 Hz. Each column must have a
nonzero sample and only finite values. Keep at least 100 ms and at most
96,000 rows. Edit the four parameters and recalculate validation error.
Repeated tuning on this pair requires a fresh holdout before reporting a final
score. ReferenceEffectsDialogTest uses a noisy synthetic probe between grid
points and a second independent signal.
