package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.hammer.audio.signalmodel.doppler.DopplerPassByModel;
import org.hammer.audio.signalmodel.doppler.DopplerSpeedEstimator;
import org.junit.jupiter.api.Test;

class DopplerResultPresenterTest {
  @Test
  void acceptedEstimateAlwaysNamesAssumptionsAndNonStatisticalSensitivity() {
    DopplerPassByModel model = new DopplerPassByModel(20, 5, 2, 500, 343);
    DopplerSpeedEstimator.Diagnostics diagnostics =
        new DopplerSpeedEstimator.Diagnostics(
            100, 0.08, 4, 5, Optional.of(new DopplerSpeedEstimator.SpeedRange(19.9, 20.1)), 40);
    DopplerSpeedEstimator.Result result =
        new DopplerSpeedEstimator.Result(
            DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE, Optional.of(model), diagnostics);

    DopplerResultPresenter.ResultText text = DopplerResultPresenter.present(result);
    assertTrue(text.summary().contains("72,0 km/h"));
    assertTrue(text.summary().contains("bedingte Modellschätzung"));
    assertTrue(text.sensitivity().contains("kein Konfidenzintervall"));
    assertTrue(text.sensitivity().contains("Zeitblock-Auslassung"));
    assertTrue(text.quality().contains("Frequenz-RMS-Fehler"));
  }

  @Test
  void insufficientCoverageNeverDisplaysASpeed() {
    DopplerSpeedEstimator.Result result =
        new DopplerSpeedEstimator.Result(
            DopplerSpeedEstimator.Status.INSUFFICIENT_PASSAGE_COVERAGE,
            Optional.empty(),
            new DopplerSpeedEstimator.Diagnostics(40, 0.1, 0.3, 4, Optional.empty(), 12));
    DopplerResultPresenter.ResultText text = DopplerResultPresenter.present(result);

    assertTrue(text.summary().startsWith("Keine Geschwindigkeit:"));
    assertTrue(text.summary().contains("Annäherung und Entfernung"));
    assertFalse(text.summary().contains("km/h"));
    assertFalse(text.parameters().contains("km/h"));
    assertTrue(text.formula().endsWith("…"));
  }
}
