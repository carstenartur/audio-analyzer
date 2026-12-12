# Live signal formula and listening comparison

The bundled `audio-signal-model` plugin fits a compact tonal formula to recent
audio, reconstructs the same samples from that formula, and displays and plays
the aligned original, model and difference. It uses the public Regelsuche
Discovery SDK for numerical waveform fitting. Analysis runs on a separate worker;
the capture callback does not perform formula search.

## Open and try it

1. Build with Java 25 and `./mvnw clean verify`, then start the desktop workbench
   as described in [Getting started](../getting-started.md).
2. Open **Plugins > Signalmodell mit Regelsuche (experimental) >
   Open: Signalmodell und Hörvergleich**.
3. In **Quelle**, select **Demo: Zwei Töne**. This produces two non-bin-centred
   tones at 437.25 and 877.7 Hz with an offset. No microphone is required.
4. Inspect the formula, parameter table, waveform comparison and difference.
   With a stable signal the previous formula is also tested against the next
   samples, after excluding samples already used for fitting.
5. Press **Original**, **Modell** or **Differenz**. Listening automatically fixes
   the displayed window, so all three buttons refer to the same data. The
   **Wiederholen** checkbox repeats this short window; **Stopp** stops playback.
6. Press **Live fortsetzen** to resume following the newest analysed window.
7. Try **Demo: Tonwechsel** and **Demo: Rauschen**. A changed tone should first
   invalidate the old prediction. Broadband noise should retain a large residual
   and should not receive a convincing-looking tonal explanation.

For live or recorded audio, choose **Aktuelle Audioquelle / Datei** and start the
desired source in the main window. The plugin follows that active source,
including replay. **Kanal (ab 0)** selects a zero-based channel; an unavailable
channel produces a clear idle message. Use headphones when listening alongside a
microphone so the comparison output is not recorded again.

![Signal formula, parameters and aligned comparison in the real Swing session](../assets/screenshots/signal-model/signal-model-comparison.png)

The documented view is a 1000 × 700 headless rendering of the real
`SignalModelSession`, opened through the plugin service loader. The built-in
two-tone source ran through the actual fitter before the window was fixed.
This is a software/UI capture using a fake host runtime; it does not demonstrate
native desktop rendering, microphone capture or physical audio playback.

## Formula and stable presentation

The current bounded profile is

$$
\hat{x}(\tau)=c+\sum_{k=1}^{K} A_k\cos(2\pi f_k\tau+\phi_k),
\qquad 0\le K\le6.
$$

The structural expression contains stable component IDs. Numeric values appear in
fixed columns, are rounded with hysteresis and update at most twice per second.
The displayed phase uses a fixed time origin for the current run. Advancing the
analysis window therefore does not itself rotate the displayed phase of a
stationary tone. A source change, discontinuity or settings change starts a new
run. The window timestamp remains visible separately.

The numerical model keeps its full precision and its exact local phase. Display
rounding and display timing never change the reconstructed samples, the residual,
the prediction test or playback. Fixing a window immediately shows that window's
formula and parameters.

The table associates components by nearby frequency. This preserves order when
amplitudes fluctuate, but it does not prove that a component corresponds to the
same physical source. Crossing tones, disappearing components and overlapping
sources can change or confuse identities.

## Read the comparison correctly

|          Display          |                                                           Meaning                                                           |
|---------------------------|-----------------------------------------------------------------------------------------------------------------------------|
| Original and model curves | The measured and reconstructed samples at identical sample times                                                            |
| Difference curve          | `original[i] - reconstructed[i]`, without timing realignment or independent gain fitting                                    |
| Signal RMS                | Total signal level, including any DC offset                                                                                 |
| Difference RMS            | Absolute reconstruction error on the current fitted window                                                                  |
| Relative RMS error        | Difference RMS divided by total signal RMS; DC can make this percentage look small                                          |
| Error on new data         | Prediction from the preceding model on previously unseen samples, normalized by their mean-removed signal level             |
| Model status              | Tonal acceptance also uses the mean-removed signal level, so DC cannot conceal a poor explanation                           |
| Data age                  | Time since host arrival of the block completing this window, distinct from fitting time and historical recording timestamps |

The current-window fit is an in-sample approximation. The next-data error is a
separate check of short-term persistence. Neither is a probability that the
formula is a physical law. A model may fit one short segment well and fail at the
next transition. A missing prediction value means that enough fresh data have
not yet arrived.

The three listening choices share the same sample rate, start/end points, volume
and common attenuation if needed to avoid clipping. The difference is not
independently amplified. All clips receive identical short edge fades. The
**Differenzkurve vergrößern** option changes only the plot scale and displays the
scale change. It does not change the audio or the error metrics.

Listening is a repeated, fixed analysis window, not a continuous low-latency
audio effect. The default 2,048 samples span 128 ms at 16 kHz. A larger window
provides a longer listening excerpt and more frequency evidence while increasing
the observation time and potentially averaging over changes. Loop boundaries
and fades can be audible even for a good model.

## Doppler pass-by example

Open the **Doppler-Vorbeifahrt** tab. Its synthetic PCM demonstration generates a
four-second pass-by, extracts frequencies from the audio through the same
Regelsuche tonal fitter and estimates the Doppler parameters from those measured
frequencies. The estimator does not receive the generating speed or distance.
The original PCM, the fitted Doppler reconstruction and their difference can
also be compared by listening.

The live experiment records the strongest initially usable tonal component and
retains its ID. Start before the approaching source, retain both sides of the
passage, then finish the recording and fit. The view displays measured frequency
points, the fitted curve, frequency residuals, fit diagnostics and a conditional
speed estimate when the evidence passes the checks. A source change, missing
track or excessive gap invalidates that recording.

The model assumes a constant emitted tone, straight constant-speed motion and
known sound speed. A changing engine pitch can imitate Doppler shift. A single
microphone cannot establish those assumptions from a good curve fit alone.
Rejected fits do not display a speed as if it were a valid measurement. The
reported block-refit sensitivity range is not a statistical confidence interval.
See [Doppler equations, tests and scientific references](doppler-pass-by.md) for
the full model, reproducible PCM API, rejection rules and limits.

![Conditional Doppler PCM result with frequency residuals and listening controls](../assets/screenshots/signal-model/signal-model-doppler.png)

This second capture uses the same real session and its **PCM-Demo: Vorbeifahrt**
button. The frequency points, conditional estimate and reconstruction diagnostics
come from the executed PCM experiment. Both host control rows remain visible.
The listening buttons are enabled after reconstruction; the capture does not
activate a sound device.

## Runtime and integration boundaries

- The host supplies source generations, monotonic frame indices, sample rate,
  host-arrival timestamps and channel samples through the generic
  `LiveAnalysisContribution` runtime API.
- The host dispatches through a bounded queue. The fitter retains only the
  newest pending complete window, rather than accumulating stale analysis jobs.
- A gap, source switch, invalid sample or settings change invalidates pending
  work and clears the old display. A late result cannot repopulate a reset view.
- Closing the view releases its subscription, numerical worker, demo source,
  playback line and Swing timers. The host also owns a defensive subscription
  scope for failed plugin initialization or cleanup.
- The application has a runtime-only dependency on this plugin. Stable audio
  modules and the plugin API do not depend on Regelsuche or this implementation.

The first profile uses a full-rate Hann FFT to propose frequency intervals, then
the public `RegelsucheDiscovery.fitWaveform` API to fit frequency, amplitude,
phase and offset. Two bounded coordinate passes reduce finite-window cross-talk
between components. The FFT uses the original sampling rate; it does not
subsample raw audio into a general-purpose formula-search input.

This profile models locally stationary tones. General speech, arbitrary AM/FM,
transients and broadband noise are not promised compact exact formulas. The
Doppler use case adds a separate explicit physical model after tonal extraction.
Work is bounded by the selected window and component count, but there is no hard
wall-clock deadline. Capture latency, window duration and fitting time jointly
determine when the first model is available. Machine-specific real-time claims
require measurement on the target audio setup.

## Verification

Both Regelsuche SDK dependencies are aligned on `0.5.5-preview.3`. The Maven
repository is pinned to publication commit
[`9138b62f93bc3d7d07f7c9f567021cccb3f15186`](https://github.com/carstenartur/Regelsuche/tree/9138b62f93bc3d7d07f7c9f567021cccb3f15186/preview/0.5.5-preview.3),
whose source is the separately qualified Regelsuche commit
`e7e4c9290e29f85a254eea6948124c87cdccc4f5`. This is a preview repository with
artifact hashes, source provenance and a standalone Java 25 consumer, not a
Maven Central release or an unversioned snapshot. Checksum failures are fatal.

The normal repository gate includes this module:

```sh
mvn -B clean verify --file pom.xml
```

Focused numerical/UI tests may be run without audio hardware:

```sh
mvn -B -pl audio-signal-model -am test
```

Tests cover off-bin and high-frequency tones, multi-tone residuals, component
identity, fresh-data prediction, DC contamination, noise, source discontinuities,
worker separation, stable formula phases, common PCM scaling, playback cleanup,
headless Swing rendering and the complete synthetic Doppler PCM path. Hardware
audio output and real roadside recordings remain distinct integration checks.

### Regenerate the documented session views

The existing real-session test has an optional capture mode. With Java 25, run
this command from the repository root; the absolute output path keeps images
in the documentation directory when Maven enters the individual modules:

```sh
./mvnw -B -pl audio-signal-model -am \
  '-Dtest=SignalModelPluginTest#bundledTwoToneDemoRunsThroughTheRealSessionWithoutAudioHardware' \
  -Dsurefire.failIfNoSpecifiedTests=false \
  "-DsignalModel.sessionScreenshotDir=${PWD}/docs/assets/screenshots/signal-model" \
  test
```

`SignalModelSessionScreenshots` extends that integration-test scenario only when
the property is set; it does not introduce another image-only test. It opens no
native window and uses no physical audio hardware. The test first asserts the
two-tone table, fresh-data check, fixed window and available model comparison.
It then runs the real Doppler demo button and asserts a conditional result,
the sensitivity qualification and all three listening choices. The renderer
checks that the real session's second controls row is visible at 1000 × 700,
then writes:

- `docs/assets/screenshots/signal-model/signal-model-comparison.png`
- `docs/assets/screenshots/signal-model/signal-model-doppler.png`

Inspect both images after generation: all three waveform rows and their time
axis, the frequency residual and its time axis, full parameter/diagnostic text,
source controls and listening controls should be readable without clipping.
Font rasterization and the displayed data age can vary between runs. Fix the
UI or capture scenario and regenerate; do not retouch the PNGs. These checks
cover the session view in headless mode. Packaged-application desktop checks
and actual microphone/headphone checks remain separate QA steps.

Settings and comparison windows belong to the open analysis session. This view
does not yet persist its results in `.audioexp` documents or export speed evidence.
