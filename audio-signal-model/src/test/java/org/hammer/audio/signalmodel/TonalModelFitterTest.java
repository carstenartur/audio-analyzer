package org.hammer.audio.signalmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class TonalModelFitterTest {
  private static final int SIZE = 2048;
  private static final double RATE = 16000;

  @Test
  void recoversOffBinToneOffsetAndPhaseThroughPublicSdk() {
    TonalModelFitter fitter = new TonalModelFitter(SignalModelSettings.defaults());
    SignalModelSnapshot result = fitter.fit(frame(0), signal(0, 437.25, .6, .4), null);
    assertEquals(1, result.tones().size());
    ToneEstimate tone = result.tones().getFirst();
    assertEquals(437.25, tone.frequencyHz(), .001);
    assertEquals(.6, tone.amplitude(), 1e-5);
    assertEquals(.4, tone.phaseRadians(), 1e-5);
    assertEquals(.03, result.offset(), 1e-5);
    assertTrue(result.relativeError() < 1e-5);
    assertTrue(Double.isNaN(result.predictionError()));
  }

  @Test
  void jointlyRefinesSeparatedNonIntegerTones() {
    double[] samples = signal(0, 440.2, .5, .2);
    for (int i = 0; i < samples.length; i++) {
      samples[i] += .2 * Math.cos(2 * Math.PI * 697.3 * i / RATE - .7);
    }
    SignalModelSnapshot result =
        new TonalModelFitter(SignalModelSettings.defaults()).fit(frame(0), samples, null);
    assertEquals(2, result.tones().size());
    assertEquals(440.2, result.tones().getFirst().frequencyHz(), .02);
    assertEquals(697.3, result.tones().getLast().frequencyHz(), .02);
    assertTrue(
        result.relativeError() < .003, "finite-window component cross-talk must be refitted");
  }

  @Test
  void retainsOriginalSamplingRateForHighFrequencyComponents() {
    SignalModelSettings settings = new SignalModelSettings(SIZE, 1024, 2, 40, 7500, 0);
    SignalModelSnapshot result =
        new TonalModelFitter(settings).fit(frame(0), signal(0, 6500.4, .4, -.6), null);
    assertEquals(6500.4, result.tones().getFirst().frequencyHz(), .005);
    assertTrue(result.relativeError() < .001);
  }

  @Test
  void preservesIdentityAndTestsOnlyNewNonoverlappingSamples() {
    TonalModelFitter fitter = new TonalModelFitter(SignalModelSettings.defaults());
    SignalModelSnapshot first = fitter.fit(frame(0), signal(0, 437.25, .6, .4), null);
    SignalModelSnapshot second = fitter.fit(frame(1024), signal(1024, 437.25, .6, .4), first);
    assertEquals(first.tones().getFirst().id(), second.tones().getFirst().id());
    assertTrue(second.predictionError() < 1e-4);
    assertEquals("Tonmodell bestätigt", second.status());
  }

  @Test
  void goodNewFitDoesNotHideFailureOfPreviousPrediction() {
    TonalModelFitter fitter = new TonalModelFitter(SignalModelSettings.defaults());
    SignalModelSnapshot first = fitter.fit(frame(0), signal(0, 440, .6, .4), null);
    SignalModelSnapshot changed = fitter.fit(frame(SIZE), signal(SIZE, 550, .6, .4), first);
    assertTrue(changed.relativeError() < .001);
    assertTrue(changed.predictionError() > .5);
    assertEquals("Signal verändert – Modell neu angepasst", changed.status());
  }

  @Test
  void doesNotInventCoherentTonesForNoiseOrSilence() {
    Random random = new Random(813);
    double[] noise = new double[SIZE];
    for (int i = 0; i < noise.length; i++) {
      noise[i] = random.nextGaussian() * .1;
    }
    TonalModelFitter fitter = new TonalModelFitter(SignalModelSettings.defaults());
    SignalModelSnapshot noisy = fitter.fit(frame(0), noise, null);
    assertTrue(noisy.tones().isEmpty());
    assertTrue(noisy.relativeError() > .99);
    SignalModelSnapshot silent = fitter.fit(frame(0), new double[SIZE], null);
    assertTrue(silent.tones().isEmpty());
    assertEquals(0, silent.relativeError());
    assertEquals("Stille / Gleichanteil", silent.status());
  }

  @Test
  void largeDcOffsetCannotHideAnUnmodelledToneOrChangedPrediction() {
    SignalModelSettings settings = new SignalModelSettings(SIZE, 1024, 1, 40, 7500, 0);
    TonalModelFitter fitter = new TonalModelFitter(settings);
    double[] samples = signal(0, 437.25, .06, .4);
    for (int i = 0; i < samples.length; i++) {
      samples[i] += .77 + .04 * Math.cos(2 * Math.PI * 877.7 * i / RATE);
    }
    SignalModelSnapshot incomplete = fitter.fit(frame(0), samples, null);
    assertTrue(incomplete.relativeError() < .05, "DC dominates the full-signal denominator");
    assertEquals("Kein ausreichend gutes Tonmodell", incomplete.status());
    double[] first = signal(0, 440, .006, .4);
    double[] changed = signal(SIZE, 550, .006, .4);
    for (int i = 0; i < first.length; i++) {
      first[i] += .77;
      changed[i] += .77;
    }
    SignalModelSnapshot prior = fitter.fit(frame(0), first, null);
    SignalModelSnapshot next = fitter.fit(frame(SIZE), changed, prior);
    assertTrue(next.predictionError() > .5);
    assertEquals("Signal verändert – Modell neu angepasst", next.status());
  }

  @Test
  void snapshotOwnsArraysAndReportsExactAlignedResidual() {
    double[] original = {.1, -.4, .7};
    double[] model = {.1, -.3, .5};
    SignalModelSnapshot snapshot =
        new SignalModelSnapshot(
            frame(0), original, model, java.util.List.of(), 0, "Test", Double.NaN);
    original[1] = 1;
    model[1] = 1;
    double[] residual = snapshot.residual();
    assertEquals(-.1, residual[1], 1e-12);
    residual[1] = 5;
    assertEquals(-.1, snapshot.residual()[1], 1e-12);
    assertFalse(Double.isNaN(snapshot.residualRms()));
  }

  private static SignalFrame frame(long index) {
    return new SignalFrame(1, index, RATE, System.nanoTime(), System.nanoTime());
  }

  private static double[] signal(long first, double frequency, double amplitude, double phase) {
    double[] samples = new double[SIZE];
    for (int i = 0; i < samples.length; i++) {
      samples[i] = .03 + amplitude * Math.cos(2 * Math.PI * frequency * (first + i) / RATE + phase);
    }
    return samples;
  }
}
