package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.hammer.audio.signalmodel.SignalFrame;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.ToneEstimate;
import org.junit.jupiter.api.Test;

class DopplerObservationCollectorTest {

  @Test
  void retainsToneIdentityWhenAnotherHarmonicBecomesStronger() {
    DopplerObservationCollector collector = new DopplerObservationCollector();
    collector.start();
    collector.accept(snapshot(1, 0, List.of(tone(4, 0.8, 500), tone(9, 0.3, 1000)), 0, 0));
    collector.accept(snapshot(1, 512, List.of(tone(9, 0.9, 980), tone(4, 0.6, 490)), 0, 0));

    DopplerObservationCollector.State state = collector.state();
    assertEquals(4, state.toneId());
    assertEquals(2, state.observations().size());
    assertEquals(490, state.observations().getLast().frequencyHz());
    assertEquals(0, state.observations().getFirst().timeSeconds());
    assertEquals(0.032, state.observations().getLast().timeSeconds(), 1e-12);
    assertTrue(state.collecting());
  }

  @Test
  void sourceChangeClearsAllPointsAndRequiresExplicitRestart() {
    DopplerObservationCollector collector = collectingOnePoint();
    collector.accept(snapshot(2, 512, List.of(tone(4, 0.8, 500)), 0, 0));

    assertTrue(collector.state().invalid());
    assertTrue(collector.state().observations().isEmpty());
    assertFalse(collector.state().collecting());
    collector.accept(snapshot(2, 1024, List.of(tone(4, 0.8, 500)), 0, 0));
    assertTrue(collector.state().observations().isEmpty());
    collector.start();
    collector.accept(snapshot(2, 2048, List.of(tone(8, 0.8, 500)), 0, 0));
    assertFalse(collector.state().invalid());
    assertEquals(8, collector.state().toneId());
  }

  @Test
  void lossOfSelectedToneDoesNotSwitchToAnotherHarmonic() {
    DopplerObservationCollector collector = collectingOnePoint();
    collector.accept(snapshot(1, 512, List.of(tone(9, 0.8, 1000)), 0, 0));

    assertTrue(collector.state().invalid());
    assertTrue(collector.state().observations().isEmpty());
    assertTrue(collector.state().message().contains("Ton verloren"));
  }

  @Test
  void rejectsBadTonalFitEvenIfDcOffsetHidesRelativeError() {
    DopplerObservationCollector collector = new DopplerObservationCollector();
    collector.start();
    SignalModelSnapshot weakTone = snapshot(1, 0, List.of(tone(4, 0.01, 500)), 10, 0.03);
    assertTrue(weakTone.relativeError() < 0.35);
    collector.accept(weakTone);

    assertEquals(1, collector.state().rejected());
    assertTrue(collector.state().observations().isEmpty());
    collector.accept(snapshot(1, 512, List.of(tone(4, 0.8, 500)), 0, 0.6));
    assertEquals(2, collector.state().rejected());
    assertTrue(collector.state().observations().isEmpty());
  }

  @Test
  void ignoresDuplicatesButRejectsRecordingClockGaps() {
    DopplerObservationCollector collector = collectingOnePoint();
    collector.accept(snapshot(1, 0, List.of(tone(4, 0.8, 500)), 0, 0));
    assertEquals(1, collector.state().observations().size());
    collector.accept(snapshot(1, 8192, List.of(tone(4, 0.8, 500)), 0, 0));
    assertTrue(collector.state().invalid());
    assertTrue(collector.state().observations().isEmpty());
  }

  private static DopplerObservationCollector collectingOnePoint() {
    DopplerObservationCollector collector = new DopplerObservationCollector();
    collector.start();
    collector.accept(snapshot(1, 0, List.of(tone(4, 0.8, 500)), 0, 0));
    return collector;
  }

  private static ToneEstimate tone(int id, double amplitude, double frequency) {
    return new ToneEstimate(id, amplitude, frequency, 0);
  }

  private static SignalModelSnapshot snapshot(
      long generation,
      long firstFrame,
      List<ToneEstimate> tones,
      double offset,
      double noiseAmplitude) {
    double[] original = new double[1024];
    double[] model = new double[1024];
    for (int i = 0; i < original.length; i++) {
      model[i] = offset;
      for (ToneEstimate tone : tones) {
        model[i] += tone.valueAt(i / 16_000.0);
      }
      original[i] = model[i] + noiseAmplitude * Math.sin(2 * Math.PI * 73 * i / 16_000.0);
    }
    return new SignalModelSnapshot(
        new SignalFrame(generation, firstFrame, 16_000, 0, 0),
        original,
        model,
        tones,
        offset,
        "Test",
        Double.NaN);
  }
}
