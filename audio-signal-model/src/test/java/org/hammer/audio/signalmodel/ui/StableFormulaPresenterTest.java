package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.hammer.audio.signalmodel.SignalFrame;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.ToneEstimate;
import org.junit.jupiter.api.Test;

class StableFormulaPresenterTest {

  @Test
  void symbolicStructureAndRowsFollowStableIdsInsteadOfAmplitudeOrder() {
    StableFormulaPresenter presenter = new StableFormulaPresenter();
    ToneEstimate lower = new ToneEstimate(2, 0.5, 440, 0.3);
    ToneEstimate upper = new ToneEstimate(7, 0.2, 880, 0.1);
    StableFormulaPresenter.Presentation first =
        presenter.present(snapshot(1, List.of(upper, lower)));
    StableFormulaPresenter.Presentation second =
        presenter.present(snapshot(1, List.of(lower, upper)));
    assertEquals(first.formula(), second.formula());
    assertTrue(first.formula().contains("A₂ cos(2π f₂ τ + φ₂)"));
    assertEquals("Anteil 2", first.rows().get(1).component());
    assertEquals("Anteil 7", first.rows().get(2).component());
  }

  @Test
  void smallDisplayJitterIsHeldWithoutChangingTheNumericalModel() {
    StableFormulaPresenter presenter = new StableFormulaPresenter();
    StableFormulaPresenter.Presentation first =
        presenter.present(snapshot(1, List.of(new ToneEstimate(1, 0.5, 440, 0.3))));
    ToneEstimate changed = new ToneEstimate(1, 0.5002, 440.024, 0.304);
    SignalModelSnapshot raw = snapshot(1, List.of(changed));
    double prediction = raw.predict(0.003);
    StableFormulaPresenter.Presentation second = presenter.present(raw);
    assertEquals(first.rows(), second.rows());
    assertEquals(440.024, raw.tones().getFirst().frequencyHz());
    assertEquals(prediction, raw.predict(0.003));
  }

  @Test
  void realChangesAppearAndANewSourceResetsDisplayHysteresis() {
    StableFormulaPresenter presenter = new StableFormulaPresenter();
    presenter.present(snapshot(1, List.of(new ToneEstimate(1, 0.5, 440, 0.3))));
    StableFormulaPresenter.Presentation next =
        presenter.present(snapshot(2, List.of(new ToneEstimate(1, 0.5, 440.06, 0.3))));
    assertEquals("440,1", next.rows().get(1).frequency().trim());
    StableFormulaPresenter.Presentation changed =
        presenter.present(snapshot(2, List.of(new ToneEstimate(1, 0.5, 445, 0.3))));
    assertEquals("445,0", changed.rows().get(1).frequency().trim());
  }

  @Test
  void stationaryToneKeepsItsPhaseAtTheFixedDisplayOrigin() {
    StableFormulaPresenter presenter = new StableFormulaPresenter();
    long origin = 16_000;
    double frequency = 440.25;
    double phase = 0.4;
    StableFormulaPresenter.Presentation first =
        presenter.present(snapshot(1, origin, List.of(new ToneEstimate(1, 0.5, frequency, phase))));
    long later = origin + 12_345;
    double localPhase = phase + 2 * Math.PI * frequency * (later - origin) / 16_000.0;
    SignalModelSnapshot current =
        snapshot(1, later, List.of(new ToneEstimate(1, 0.5, frequency, localPhase)));
    StableFormulaPresenter.Presentation second = presenter.present(current);

    assertEquals(first.rows(), second.rows());
    assertEquals(1, first.originSeconds());
    assertEquals(first.originSeconds(), second.originSeconds());
    assertEquals(localPhase, current.tones().getFirst().phaseRadians());
  }

  @Test
  void phaseHysteresisAlsoHoldsAcrossTheWrappedAngleBoundary() {
    StableFormulaPresenter presenter = new StableFormulaPresenter();
    StableFormulaPresenter.Presentation first =
        presenter.present(snapshot(1, List.of(new ToneEstimate(1, 0.5, 440, Math.PI - 0.002))));
    StableFormulaPresenter.Presentation second =
        presenter.present(snapshot(1, List.of(new ToneEstimate(1, 0.5, 440, -Math.PI + 0.002))));
    assertEquals(first.rows().get(1).phase(), second.rows().get(1).phase());
  }

  private static SignalModelSnapshot snapshot(long generation, List<ToneEstimate> tones) {
    return snapshot(generation, 0, tones);
  }

  private static SignalModelSnapshot snapshot(
      long generation, long firstFrame, List<ToneEstimate> tones) {
    return new SignalModelSnapshot(
        new SignalFrame(generation, firstFrame, 16_000, System.nanoTime(), System.nanoTime()),
        new double[] {0.5, 0.2},
        new double[] {0.49, 0.19},
        tones,
        0,
        "Modell",
        Double.NaN);
  }
}
