package org.hammer.audio.signalmodel.doppler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DopplerSpeedEstimatorTest {
  private final DopplerSpeedEstimator estimator = new DopplerSpeedEstimator();

  @Test
  void recoversSpeedDistanceAndUnknownToneFromACompletePassage() {
    DopplerPassByModel source = DopplerDemo.standardModel();
    List<FrequencyObservation> observations = independentObservations(source, 0);
    DopplerSpeedEstimator.Result result = estimator.estimate(observations);

    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, result.status());
    DopplerPassByModel found = result.model().orElseThrow();
    assertEquals(72, found.speedKilometresPerHour(), 1e-5);
    assertEquals(5, found.closestDistanceMetres(), 1e-5);
    assertEquals(2, found.closestPassageTimeSeconds(), 1e-6);
    assertEquals(500, found.sourceFrequencyHz(), 1e-5);
    assertTrue(result.diagnostics().sensitivityRange().isPresent());
    assertTrue(result.diagnostics().evaluatedCandidates() <= 6_325);
  }

  @Test
  void acceptsReproducibleSmallFrequencyErrors() {
    List<FrequencyObservation> observations =
        DopplerDemo.observations(DopplerDemo.standardModel(), 0, 0.02, 201, 0.3, 71_827);
    DopplerSpeedEstimator.Result result = estimator.estimate(observations);

    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, result.status());
    assertEquals(20, result.model().orElseThrow().speedMetresPerSecond(), 0.2);
    assertEquals(5, result.model().orElseThrow().closestDistanceMetres(), 0.2);
    assertTrue(result.diagnostics().rmsErrorHz() < 0.4);
  }

  @Test
  void harmonicNumberDoesNotChangeTheEstimatedSpeed() {
    DopplerPassByModel thirdHarmonic = new DopplerPassByModel(20, 5, 2, 1_500, 343);
    DopplerSpeedEstimator.Result result =
        estimator.estimate(independentObservations(thirdHarmonic, 0));
    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, result.status());
    assertEquals(20, result.model().orElseThrow().speedMetresPerSecond(), 1e-6);
  }

  @Test
  void retainsUnitsAndSpeedWithALargeRecordingClockOffset() {
    List<FrequencyObservation> observations =
        independentObservations(DopplerDemo.standardModel(), 1e6);
    DopplerSpeedEstimator.Result result = estimator.estimate(observations);
    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, result.status());
    assertEquals(20, result.model().orElseThrow().speedMetresPerSecond(), 1e-5);
    assertEquals(1_000_002, result.model().orElseThrow().closestPassageTimeSeconds(), 1e-5);
  }

  @Test
  void withholdsSpeedForAnApproachOnlyRecording() {
    List<FrequencyObservation> approach =
        DopplerDemo.observations(DopplerDemo.standardModel(), 0, 0.01, 151, 0, 1);
    DopplerSpeedEstimator.Result result = estimator.estimate(approach);
    assertFalse(result.model().isPresent());
    assertEquals(DopplerSpeedEstimator.Status.INSUFFICIENT_PASSAGE_COVERAGE, result.status());
  }

  @Test
  void withholdsSpeedForConstantTonesAndPitchRamps() {
    List<FrequencyObservation> constant = new ArrayList<>();
    List<FrequencyObservation> ramp = new ArrayList<>();
    for (int i = 0; i <= 200; i++) {
      double time = i * 0.02;
      constant.add(new FrequencyObservation(time, 500));
      ramp.add(new FrequencyObservation(time, 540 - 20 * time));
    }
    assertFalse(estimator.estimate(constant).model().isPresent());
    assertFalse(estimator.estimate(ramp).model().isPresent());
  }

  @Test
  void rejectsAnUnexplainedFrequencyExcursion() {
    List<FrequencyObservation> mixed = new ArrayList<>();
    for (FrequencyObservation point : independentObservations(DopplerDemo.standardModel(), 0)) {
      double excursion = point.timeSeconds() > 1.2 && point.timeSeconds() < 2.8 ? 12 : 0;
      mixed.add(new FrequencyObservation(point.timeSeconds(), point.frequencyHz() + excursion));
    }
    DopplerSpeedEstimator.Result result = estimator.estimate(mixed);
    assertFalse(result.model().isPresent());
    assertEquals(DopplerSpeedEstimator.Status.MODEL_MISMATCH, result.status());
  }

  @Test
  void doesNotClaimToDistinguishAStationarySourceImitatingTheSamePitchCurve() {
    // A stationary synthesizer can emit precisely this ridge. The numerical fit cannot tell;
    // success must therefore retain the CONDITIONAL label, with no verified-vehicle status.
    DopplerSpeedEstimator.Result result =
        estimator.estimate(
            DopplerDemo.observations(DopplerDemo.standardModel(), 0, 0.02, 201, 0, 1));
    assertEquals(DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, result.status());
  }

  @Test
  void enforcesInputLimitsAndTimeOrder() {
    assertEquals(
        DopplerSpeedEstimator.Status.INSUFFICIENT_OBSERVATIONS,
        estimator.estimate(List.of(new FrequencyObservation(0, 500))).status());
    List<FrequencyObservation> tooMany = new ArrayList<>();
    for (int i = 0; i <= DopplerSpeedEstimator.MAX_OBSERVATIONS; i++) {
      tooMany.add(new FrequencyObservation(i, 500));
    }
    assertEquals(
        DopplerSpeedEstimator.Status.OBSERVATION_LIMIT, estimator.estimate(tooMany).status());
    List<FrequencyObservation> unordered =
        new ArrayList<>(independentObservations(DopplerDemo.standardModel(), 0));
    unordered.set(5, unordered.get(4));
    assertThrows(IllegalArgumentException.class, () -> estimator.estimate(unordered));
  }

  @Test
  void cancellationPreservesTheInterruptFlag() {
    Thread.currentThread().interrupt();
    try {
      DopplerSpeedEstimator.Result result =
          estimator.estimate(independentObservations(DopplerDemo.standardModel(), 0));
      assertEquals(DopplerSpeedEstimator.Status.CANCELLED, result.status());
      assertTrue(Thread.currentThread().isInterrupted());
      assertFalse(result.model().isPresent());
    } finally {
      Thread.interrupted();
    }
  }

  private static List<FrequencyObservation> independentObservations(
      DopplerPassByModel source, double clockOffset) {
    List<FrequencyObservation> observations = new ArrayList<>();
    // Generate on the emission clock and propagate forward, independently of frequencyHz(t).
    for (int i = 0; i <= 200; i++) {
      double emission = i * 0.02;
      double offset = emission - source.closestPassageTimeSeconds();
      double position = source.speedMetresPerSecond() * offset;
      double range = Math.hypot(source.closestDistanceMetres(), position);
      double receive = emission + range / source.soundSpeedMetresPerSecond();
      double rangeRate = source.speedMetresPerSecond() * position / range;
      double frequency =
          source.sourceFrequencyHz() / (1 + rangeRate / source.soundSpeedMetresPerSecond());
      observations.add(new FrequencyObservation(receive + clockOffset, frequency));
    }
    return List.copyOf(observations);
  }
}
