package org.hammer.audio.signalmodel.ui;

import java.util.Locale;
import org.hammer.audio.signalmodel.doppler.DopplerPassByModel;
import org.hammer.audio.signalmodel.doppler.DopplerSpeedEstimator;

/** Conditional estimates and rejection reasons, without implying statistical confidence. */
final class DopplerResultPresenter {
  private DopplerResultPresenter() {
    // Static presentation helper.
  }

  record ResultText(
      String summary, String parameters, String quality, String sensitivity, String formula) {
    // Display strings are immutable and contain no inferred result for rejected fits.
  }

  static ResultText present(DopplerSpeedEstimator.Result result) {
    DopplerSpeedEstimator.Diagnostics diagnostics = result.diagnostics();
    String quality =
        Double.isFinite(diagnostics.rmsErrorHz())
            ? String.format(
                Locale.GERMAN,
                "%d Messpunkte · Frequenz-RMS-Fehler %.3f Hz · Abdeckung davor/danach %.1f / %.1f"
                    + " Übergangsbreiten",
                diagnostics.observationCount(),
                diagnostics.rmsErrorHz(),
                diagnostics.approachCoverageWidths(),
                diagnostics.departureCoverageWidths())
            : diagnostics.observationCount() + " Messpunkte · kein auswertbarer Frequenzverlauf";
    if (result.model().isEmpty()) {
      return new ResultText(
          "Keine Geschwindigkeit: " + rejection(result.status()),
          "Die Messdaten rechtfertigen unter diesen Annahmen keine Geschwindigkeitsangabe.",
          quality,
          "Zeitblock-Auslassung: keine stabile Sensitivitätsauswertung verfügbar",
          "f(t) = …");
    }
    String sensitivity =
        diagnostics
            .sensitivityRange()
            .map(
                range ->
                    String.format(
                        Locale.GERMAN,
                        "Zeitblock-Auslassung: %.1f–%.1f km/h · Sensitivitätsbereich, kein"
                            + " Konfidenzintervall",
                        range.minimumMetresPerSecond() * 3.6,
                        range.maximumMetresPerSecond() * 3.6))
            .orElse("Zeitblock-Auslassung: keine stabile Sensitivitätsauswertung verfügbar");
    DopplerPassByModel model = result.model().orElseThrow();
    return new ResultText(
        String.format(
            Locale.GERMAN, "%.1f km/h · bedingte Modellschätzung", model.speedKilometresPerHour()),
        String.format(
            Locale.GERMAN,
            "Kleinster Abstand %.2f m · geschätzter konstanter Quellton %.1f Hz ·"
                + " Schallgeschwindigkeit %.1f m/s",
            model.closestDistanceMetres(),
            model.sourceFrequencyHz(),
            model.soundSpeedMetresPerSecond()),
        quality,
        sensitivity,
        model.frequencyExpression());
  }

  private static String rejection(DopplerSpeedEstimator.Status status) {
    return switch (status) {
      case CONDITIONAL_ESTIMATE -> "Modell nicht verfügbar";
      case INSUFFICIENT_OBSERVATIONS -> "mindestens 24 geeignete Messpunkte erforderlich";
      case OBSERVATION_LIMIT -> "zu viele Messpunkte";
      case INSUFFICIENT_PASSAGE_COVERAGE -> "Annäherung und Entfernung nicht ausreichend erfasst";
      case UNRESOLVED_FREQUENCY_SHIFT -> "Frequenzverschiebung nicht auflösbar";
      case ILL_CONDITIONED_PARAMETERS -> "Parameter oder Auslassungstests nicht stabil";
      case MODEL_MISMATCH -> "Frequenzverlauf passt nicht ausreichend zum Modell";
      case PARAMETER_AT_SEARCH_BOUNDARY -> "Parameter liegen an der Suchgrenze";
      case CANCELLED -> "Auswertung abgebrochen";
    };
  }
}
