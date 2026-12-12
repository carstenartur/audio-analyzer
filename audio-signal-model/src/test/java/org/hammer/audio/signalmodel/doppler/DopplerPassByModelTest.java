package org.hammer.audio.signalmodel.doppler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DopplerPassByModelTest {
  private final DopplerPassByModel model = DopplerDemo.standardModel();

  @Test
  void emissionTimeSolvesThePropagationEquationIndependently() {
    for (double receive : new double[] {-2, 0, 1.9, 2, 2.01, 3, 5}) {
      double expected = solveEmissionByBisection(receive);
      assertEquals(expected, model.emissionTimeSeconds(receive), 1.0e-12);
    }
  }

  @Test
  void observedFrequencyMatchesForwardPropagationOfEmissionPeriods() {
    double step = 1.0e-5;
    for (double emission : new double[] {0, 1.7, 2, 2.3, 4}) {
      double receive = arrival(emission);
      double duration = arrival(emission + step) - arrival(emission - step);
      double measured = model.sourceFrequencyHz() * (2 * step) / duration;
      assertEquals(measured, model.frequencyHz(receive), 1.0e-6);
    }
  }

  @Test
  void closestEmissionArrivesLaterThanTheGeometricPassage() {
    double receivedClosest =
        model.closestPassageTimeSeconds()
            + model.closestDistanceMetres() / model.soundSpeedMetresPerSecond();
    assertEquals(
        model.closestPassageTimeSeconds(), model.emissionTimeSeconds(receivedClosest), 1e-14);
    assertEquals(model.sourceFrequencyHz(), model.frequencyHz(receivedClosest), 1e-12);
    assertNotEquals(
        model.sourceFrequencyHz(), model.frequencyHz(model.closestPassageTimeSeconds()), 1e-3);
    assertEquals(1, model.sample(receivedClosest, 0), 1e-12);
  }

  @Test
  void distantApproachAndDepartureHaveTheExpectedDopplerLimits() {
    double beta = model.speedMetresPerSecond() / model.soundSpeedMetresPerSecond();
    assertEquals(model.sourceFrequencyHz() / (1 - beta), model.frequencyHz(-1e6), 1e-8);
    assertEquals(model.sourceFrequencyHz() / (1 + beta), model.frequencyHz(1e6), 1e-8);
  }

  @Test
  void waveformSamplesUseContinuousRetardedPhaseAcrossBlocks() {
    double[] first = model.samples(0, 100, 8_000, 0.3);
    double[] next = model.samples(100.0 / 8_000, 100, 8_000, 0.3);
    double[] whole = model.samples(0, 200, 8_000, 0.3);
    for (int i = 0; i < first.length; i++) {
      assertEquals(whole[i], first[i], 1e-12);
      assertEquals(whole[i + 100], next[i], 1e-10);
      assertTrue(Math.abs(first[i]) <= 1);
    }
    assertThrows(IllegalArgumentException.class, () -> model.samples(0, 100, 1_000, 0));
    assertThrows(IllegalArgumentException.class, () -> model.samples(0, 1_000_001, 8_000, 0));
  }

  @Test
  void rejectsNonphysicalOrNonfiniteInputs() {
    assertThrows(IllegalArgumentException.class, () -> new DopplerPassByModel(343, 5, 0, 500, 343));
    assertThrows(IllegalArgumentException.class, () -> new DopplerPassByModel(20, 0, 0, 500, 343));
    assertThrows(
        IllegalArgumentException.class, () -> new DopplerPassByModel(20, 5, 0, 500, Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> model.frequencyHz(Double.NaN));
    assertThrows(IllegalArgumentException.class, () -> new FrequencyObservation(0, -1));
  }

  private double arrival(double emission) {
    double position = model.speedMetresPerSecond() * (emission - model.closestPassageTimeSeconds());
    return emission
        + Math.hypot(model.closestDistanceMetres(), position) / model.soundSpeedMetresPerSecond();
  }

  private double solveEmissionByBisection(double receive) {
    double lower = receive - 100;
    double upper = receive;
    for (int i = 0; i < 100; i++) {
      double middle = (lower + upper) / 2;
      if (arrival(middle) < receive) {
        lower = middle;
      } else {
        upper = middle;
      }
    }
    return (lower + upper) / 2;
  }
}
