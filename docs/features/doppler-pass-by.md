# Conditional Doppler pass-by experiment

The optional `audio-signal-model` module extracts a tonal frequency ridge from
mono PCM and fits it to a straight, constant-speed pass-by model. It also accepts
externally measured ridges and generates a reproducible synthetic tone with the
correct propagation delay. This is a research/demo capability, not a validated
roadside speed instrument.

A result remains conditional on a constant emitted tone, straight constant-speed
motion, a stationary microphone, still air and a useful direct acoustic path.
An arbitrary intrinsic pitch change can produce exactly the same observed frequency
curve. Good residuals, several matching harmonics and a narrow parameter-sensitivity
range do not independently verify the constant-source assumption.

![Real Swing session after the synthetic Doppler PCM demonstration](../assets/screenshots/signal-model/signal-model-doppler.png)

This 1000 × 700 headless rendering shows the real plugin session after its PCM
demo has completed. The frequency residual and the full-recording waveform error
are separate diagnostics. No native desktop, microphone or speaker hardware is
used for this capture. See the [session capture instructions](signal-model.md#regenerate-the-documented-session-views)
to regenerate the image through the existing integration test.

## Public API and reproducible demonstration

The complete demonstration generates PCM, fits its short audio windows through
`TonalModelFitter` and the public Regelsuche waveform API, extracts measured
frequencies, and only then estimates the Doppler parameters:

```java
import org.hammer.audio.signalmodel.doppler.DopplerAudioExperiment;

var experiment = new DopplerAudioExperiment();
var demo = experiment.syntheticDemo(0.035, 71827); // seeded noise added to PCM
var measured = experiment.analyze(myMonoPcm, mySampleRate);

System.out.println(demo.estimate().status());
demo.estimate().model().ifPresent(model -> {
    System.out.println(model.frequencyExpression());
    System.out.println(model.speedKilometresPerHour());
});
double[] original = demo.original();
demo.reconstruction().ifPresent(waveform -> {
    double[] reconstructed = waveform.model();
    double[] difference = waveform.residual();
    System.out.println(waveform.relativeError());
});
```

`syntheticDemo()` analyzes four seconds at 16 kHz: 72 km/h, five metres, a constant
500 Hz source and geometric passage at two seconds. The estimator receives only
the PCM. The known generating speed, distance, source frequency and passage time
are never passed to the frequency extractor, numerical Doppler fit or waveform
reconstruction. `analyze(...)` runs the same path for supplied PCM.

The bounded extraction profile uses 1,024 samples per window, a 512-sample hop,
one tonal component and a 100–2,000 Hz frequency range. At 16 kHz those are 64 ms
windows spaced by 32 ms. A frequency is retained at the window midpoint only when
the relative waveform RMS error is at most 0.35 and the tracked component ID
matches. Residual RMS must also stay below 0.35 times the fitted tone's RMS, so a
large DC offset cannot hide an unreliable tone. These settings are demonstration
choices. A frequency inferred from a
finite window is a local approximation, not an instantaneous measurement. Rapid
frequency change, weak tones, competing sources, harmonic switching and noise can
prevent a usable ridge. Input is limited to one million samples at 8–192 kHz.

After a conditional speed fit, the complete waveform is reconstructed from that
fit's retarded phase. Offset and the cosine/sine coefficients (amplitude and phase)
are fitted to the same PCM. No original generating phase is supplied. The result
includes the original, reconstructed and difference arrays on the same scale.
The full-recording waveform error is separate from the frequency-curve error;
small frequency biases can accumulate into audible phase differences. This is an
in-sample reconstruction, not an independent future-data validation. Rejected
speed fits expose no reconstructed Doppler waveform.

For focused numerical tests, a separate utility supplies an analytic synthetic
ridge directly:

```java
import org.hammer.audio.signalmodel.doppler.DopplerDemo;
import org.hammer.audio.signalmodel.doppler.DopplerSpeedEstimator;

var source = DopplerDemo.standardModel(); // 72 km/h, 5 m, 500 Hz; closest passage at 2 s
double[] waveform = source.samples(0, 32_000, 8_000, 0);
var syntheticRidge = DopplerDemo.observations(source, 0, 0.02, 201, 0.3, 71827);
var result = new DopplerSpeedEstimator().estimate(syntheticRidge);
result.model().ifPresent(model -> {
    System.out.println(model.frequencyExpression());
    System.out.println(model.speedKilometresPerHour());
});
System.out.println(result.status());
System.out.println(result.diagnostics());
```

Here the waveform and ridge are distinct synthetic outputs. `DopplerDemo.observations`
evaluates the frequency model directly and optionally adds seeded Gaussian error;
it does **not** extract frequencies from `waveform`. This lower-level utility
qualifies the numerical model on a synthetic ridge. The PCM experiment above
additionally exercises frequency extraction; neither establishes microphone
capture quality or real-vehicle measurement accuracy.

For measured data, supply `List<FrequencyObservation>` with strictly increasing
receive times in seconds and positive frequencies in Hz. A ridge must track the
same tonal component throughout the passage. A change to another harmonic or
another vehicle is not a continuation of that ridge. Run the estimator on an
analysis worker; it is not an audio-callback operation.

`DopplerPassByModel.sample(receiveTime, phase)` and `samples(...)` generate a
unit-amplitude tone. This deliberately does not prescribe an engine's radiation
pattern, distance attenuation, reflections or microphone gain. `samples(...)`
rejects an aliasing sample rate and limits the allocation to one million samples.

## Emission time and receive time

Let `c` be sound speed, `v` the positive subsonic source speed, `d` the shortest
three-dimensional source-to-microphone distance, and `tc` the geometric passage
time. Let `q = te - tc` denote the emission time relative to that passage. Then:

$$
R(q)=\sqrt{d^2+v^2q^2},\qquad
t=t_c+q+R(q)/c.
$$

The received tone has phase `2*pi*f0*q(t) + phase`, where `f0` is the constant
emitted frequency. The exact receive-frequency relation is

$$
f(t)=\frac{f_0}{1+v^2q(t)/(cR(q(t)))}.
$$

Using the receiver's time directly in the source-position expression would omit
propagation delay. The implementation solves that delay explicitly. With
`z=t-tc`, `beta=v/c`, `a=d/c`:

$$
q(t)=\frac{z-\sqrt{\beta^2z^2+(1-\beta^2)a^2}}{1-\beta^2}.
$$

For positive `z`, the equivalent rationalized expression
`(z-a)*(z+a)/(z+sqrt(beta*beta*z*z+(1-beta*beta)*a*a))` avoids subtractive
cancellation near the arrival of the closest-point emission.

The sound emitted at the closest point arrives at `tc+d/c`, when the observed
frequency equals `f0`. At the geometric passage time `tc`, the observed frequency
is instead `f0/(1-beta*beta)`. Tests check this distinction against independently
forward-propagated emission periods.

## Bounded fitting

The same receive-frequency curve can be written as

$$
f(t)=F-G\frac{t-t_c}{\sqrt{(t-t_c)^2+w^2}},
$$

where

$$
\beta=G/F,\quad v=c\beta,\quad
f_0=F(1-\beta^2),\quad
d=\frac{vw}{\sqrt{1-\beta^2}}.
$$

Only `tc` and `log(w)` require nonlinear search. For each pair, centered linear
least squares determines `F` and `G`. The search evaluates a fixed 25 by 25 grid,
then at most 80 eight-neighbor refinement rounds. Four further searches omit
consecutive quarters of the observations to measure parameter sensitivity. At
most 6,325 candidate profiles are evaluated, each over at most 4,096 observations.
Interruption is checked cooperatively without clearing the thread interrupt flag.

The finite search is not a global-optimum proof and not a hard wall-clock deadline.
The numerical fitting is independent of the general Regelsuche search profile;
the pass-by geometry is an explicit application model. Regelsuche's general signal
models can supply or compete with signal interpretations, but an unconstrained
formula fit alone does not establish a vehicle's speed.

## Result and rejection

`Result.model()` is present only for `CONDITIONAL_ESTIMATE`. Rejected numerical
fits do not expose a speed model through that API. The diagnostics retain the RMS
frequency error, coverage before and after the passage, work count and, when
available, a speed-sensitivity range.

The default settings are demonstration choices, not field-calibrated tolerances:

|                  Setting                  |                          Default |
|-------------------------------------------|---------------------------------:|
| Sound speed                               | 343 m/s, explicitly configurable |
| Speed search range                        |                        1–100 m/s |
| Maximum frequency RMS error               |                           1.5 Hz |
| Minimum coverage on each side             |            1.5 transition widths |
| Maximum relative block-refit speed spread |                              15% |
| Observation count                         |                         24–4,096 |

The model must also show a resolved frequency shift, improve over an affine pitch
ramp and avoid the speed or minimum-width search boundary. One-sided recordings,
unresolved shifts, large errors and unstable refits produce a reasoned rejection.
Do not treat the absence of an estimate as a speed of zero.

`Diagnostics.sensitivityRange()` spans the full fit and the four block-omission
refits. It is **not a confidence interval**. Overlapping audio windows generally
have correlated frequency errors. A statistically justified confidence interval
would require an appropriate measurement-error model and independent field
validation. Every accepted result still assumes source stability.

The bounds and residual checks can reject many inappropriate tracks. They cannot
reject a stationary synthesizer whose pitch is chosen to imitate the Doppler
curve exactly. A regression test preserves that counterexample and the conditional
result label.

## Identifiability and practical limits

With a stable tone, known sound speed and enough passage curvature, the source
frequency, speed, distance and passage time can be estimated jointly. A known
distance is useful additional information but is not mathematically mandatory
for this ideal tonal model. At distant approach and departure,

$$
\beta=\frac{f_{\mathrm{approach}}-f_{\mathrm{departure}}}
{f_{\mathrm{approach}}+f_{\mathrm{departure}}}.
$$

Short, nearly affine segments do not sufficiently distinguish frequency shift
from transition width. A complete conditional estimate normally needs data from
both before and after the passage, so it cannot promise an immediate speed from
the first approaching sound. An unknown harmonic order changes the inferred source
tone but not the ideal Doppler speed ratio.

The distance is not necessarily the distance to the road edge: source height,
microphone height and the source's position inside the vehicle matter. A single
omnidirectional microphone does not resolve left-versus-right travel direction.
Changing engine pitch, acceleration, wind, reflections, multiple sources and
changing directivity can violate the model. The configured sound speed scales both
the inferred speed and distance. No weather or lane calibration is inferred by
this implementation.

## Verification

From the repository root, using Java 25 and the project's Maven cache:

```sh
mvn -B -pl audio-signal-model -am \
  -Dtest=DopplerPassByModelTest,DopplerSpeedEstimatorTest,DopplerAudioExperimentTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

The tests cover independent propagation-time solving, frequency from forward
emission periods, propagation delay at closest passage, continuous waveform
blocks, noise-free and noisy parameter recovery, another harmonic, shifted
recording clocks, one-sided data, pitch ramps, inconsistent ridges, input limits
and cancellation. The PCM test independently solves the forward propagation
equation by bisection, adds deterministic sample noise, and estimates speed only
from its audio. It also checks the demo's identity with the public PCM analysis
path, aligned reconstruction, silence and stationary-tone rejection. The target
synthetic speed tolerance is three km/h; this is a deterministic regression
tolerance and does not constitute measured roadside accuracy.

## Scientific references

- H. Timlelt, Y. Remram and A. Belouchrani (2017), *Closed-form solution to motion
  parameter estimation of an acoustic source exploiting Doppler effect*, Digital
  Signal Processing 63, 35–43.
  [DOI: 10.1016/j.dsp.2016.12.010](https://doi.org/10.1016/j.dsp.2016.12.010).
  Studies motion, distance and unknown tonal frequency under a suitable moving-source
  model. Its experiments do not establish this implementation's roadside accuracy.
- C. Couvreur and Y. Bresler (1997), *Doppler-Based Motion Estimation for Wide-Band
  Sources From Single Passive Sensor Measurements*.
  [Proceedings paper](https://www2.spsc.tugraz.at/people/franklyn/ICASSP97/pdf/author/ic973537.pdf).
  Uses a stationary ARMA-source assumption for a different broadband formulation;
  it does not remove the need for source assumptions.
- *Estimation of Average Speed of Road Vehicles by Sound Intensity Analysis*
  (Sensors, 2021).
  [Primary article](https://pmc.ncbi.nlm.nih.gov/articles/PMC8398890/).
  Documents the practical effects of multiple and apparently moving acoustic
  sources within vehicles. Its multi-microphone sensor is different from this
  single-ridge experiment.

