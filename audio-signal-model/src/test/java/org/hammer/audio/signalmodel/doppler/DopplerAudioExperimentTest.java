package org.hammer.audio.signalmodel.doppler;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class DopplerAudioExperimentTest {
  private static final double SAMPLE_RATE = 16_000;

  @Test
  void recoversSpeedFromIndependentForwardPropagationPcmWithNoise() {
    double[] pcm = independentPcm(0.035);
    DopplerAudioExperiment.Result result = new DopplerAudioExperiment().analyze(pcm, SAMPLE_RATE);
    assertEquals(
        DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE,
        result.estimate().status(),
        result.estimate().toString());
    DopplerPassByModel fitted = result.estimate().model().orElseThrow();
    assertEquals(72, fitted.speedKilometresPerHour(), 3);
    assertEquals(5, fitted.closestDistanceMetres(), 0.6);
    assertEquals(500, fitted.sourceFrequencyHz(), 0.5);
    assertTrue(result.observations().size() >= 110);
    assertTrue(result.estimate().diagnostics().rmsErrorHz() < 0.5);
    DopplerAudioExperiment.Reconstruction waveform = result.reconstruction().orElseThrow();
    assertEquals(pcm.length, waveform.model().length);
    assertTrue(waveform.relativeError() < 0.3);
    double[] reconstructed = waveform.model();
    double[] residual = waveform.residual();
    for (int i = 0; i < pcm.length; i++) {
      assertEquals(pcm[i], reconstructed[i] + residual[i], 1e-14);
    }
  }

  @Test
  void demoUsesThePublicPcmAnalysisPathWithoutTruthRidge() {
    DopplerAudioExperiment experiment = new DopplerAudioExperiment();
    DopplerAudioExperiment.Result demo = experiment.syntheticDemo();
    DopplerAudioExperiment.Result repeated =
        experiment.analyze(demo.original(), demo.sampleRateHz());
    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, demo.estimate().status());
    assertEquals(72, demo.estimate().model().orElseThrow().speedKilometresPerHour(), 3);
    assertEquals(demo.observations(), repeated.observations());
    assertEquals(demo.estimate(), repeated.estimate());
    double expectedFirstMidpoint = 511.5 / SAMPLE_RATE;
    assertEquals(expectedFirstMidpoint, demo.observations().getFirst().timeSeconds(), 1e-15);
    assertFalse(
        demo.observations().stream()
            .allMatch(
                point ->
                    point.frequencyHz()
                        == DopplerDemo.standardModel().frequencyHz(point.timeSeconds())));
  }

  @Test
  void silenceAndStationaryToneDoNotProduceVehicleSpeed() {
    DopplerAudioExperiment experiment = new DopplerAudioExperiment();
    DopplerAudioExperiment.Result silence = experiment.analyze(new double[32_000], SAMPLE_RATE);
    assertTrue(silence.observations().isEmpty());
    assertTrue(silence.estimate().model().isEmpty());
    assertTrue(silence.reconstruction().isEmpty());
    double[] constantTone = new double[32_000];
    for (int i = 0; i < constantTone.length; i++) {
      constantTone[i] = Math.cos(2 * Math.PI * 500 * i / SAMPLE_RATE);
    }
    DopplerAudioExperiment.Result stationary = experiment.analyze(constantTone, SAMPLE_RATE);
    assertTrue(stationary.estimate().model().isEmpty());
    assertTrue(stationary.reconstruction().isEmpty());
  }

  @Test
  void defensiveCopiesAndInputLimitsProtectExperimentResults() {
    double[] pcm = {0.1, 0.2};
    DopplerAudioExperiment experiment = new DopplerAudioExperiment();
    DopplerAudioExperiment.Result result = experiment.analyze(pcm, SAMPLE_RATE);
    pcm[0] = 9;
    result.original()[1] = 9;
    assertArrayEquals(new double[] {0.1, 0.2}, result.original());
    assertThrows(
        IllegalArgumentException.class,
        () -> experiment.analyze(new double[] {Double.NaN}, SAMPLE_RATE));
    assertThrows(IllegalArgumentException.class, () -> experiment.analyze(new double[1], 4_000));
    assertThrows(
        IllegalArgumentException.class,
        () -> experiment.analyze(new double[1_000_001], SAMPLE_RATE));
  }

  @Test
  void cancellationDoesNotEmitPartialSpeedOrClearTheInterrupt() {
    try {
      Thread.currentThread().interrupt();
      DopplerAudioExperiment.Result result =
          new DopplerAudioExperiment().analyze(new double[16_000], SAMPLE_RATE);
      assertEquals(DopplerSpeedEstimator.Status.CANCELLED, result.estimate().status());
      assertTrue(result.estimate().model().isEmpty());
      assertTrue(Thread.currentThread().isInterrupted());
    } finally {
      Thread.interrupted();
    }
  }

  private static double[] independentPcm(double noiseDeviation) {
    // Independently invert t_receive = t_emit + distance(t_emit)/c by bisection. This helper
    // deliberately does not call the production generator, receive-frequency curve or fitter.
    double[] pcm = new double[64_000];
    Random random = new Random(918_271);
    for (int i = 0; i < pcm.length; i++) {
      double receiveOffset = i / SAMPLE_RATE - 2;
      double low = receiveOffset - 1;
      double high = receiveOffset;
      for (int iteration = 0; iteration < 45; iteration++) {
        double emissionOffset = (low + high) * 0.5;
        double distance = Math.sqrt(25 + 400 * emissionOffset * emissionOffset);
        if (emissionOffset + distance / 343 > receiveOffset) {
          high = emissionOffset;
        } else {
          low = emissionOffset;
        }
      }
      double phase = 2 * Math.PI * 500 * (low + high) * 0.5 + 0.47;
      pcm[i] = 0.1 + 0.65 * Math.cos(phase) + noiseDeviation * random.nextGaussian();
    }
    return pcm;
  }
}
