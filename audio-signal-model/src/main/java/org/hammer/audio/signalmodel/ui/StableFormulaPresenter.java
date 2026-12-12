package org.hammer.audio.signalmodel.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.ToneEstimate;

/** Display-only quantization; neither fitted parameters nor reconstructed samples are modified. */
final class StableFormulaPresenter {

  // A presenter is confined to the Swing EDT (or one test thread), with no shared map access.
  @SuppressWarnings("PMD.UseConcurrentHashMap")
  private final Map<Integer, DisplayTone> tones = new HashMap<>();

  private final DisplayNumber offset = new DisplayNumber();
  private long generation = Long.MIN_VALUE;
  private double originSeconds;

  record ParameterRow(String component, String amplitude, String frequency, String phase) {
    // Immutable formatted display values only.
  }

  record Presentation(String formula, List<ParameterRow> rows, double originSeconds) {
    Presentation {
      rows = List.copyOf(rows);
    }
  }

  Presentation present(SignalModelSnapshot snapshot) {
    if (generation != snapshot.sourceGeneration()) {
      tones.clear();
      offset.reset();
      generation = snapshot.sourceGeneration();
      originSeconds = snapshot.firstFrameIndex() / snapshot.sampleRate();
    }
    List<ToneEstimate> ordered =
        snapshot.tones().stream().sorted(Comparator.comparingInt(ToneEstimate::id)).toList();
    List<ParameterRow> rows = new ArrayList<>();
    rows.add(new ParameterRow("c", amplitude(offset.observe(snapshot.offset(), 0.001)), "—", "—"));
    StringBuilder formula = new StringBuilder(32 + ordered.size() * 64).append("x̂(τ) = c");
    for (ToneEstimate tone : ordered) {
      DisplayTone previous = tones.computeIfAbsent(tone.id(), unused -> new DisplayTone());
      String id = subscript(tone.id());
      formula
          .append(" + A")
          .append(id)
          .append(" cos(2π f")
          .append(id)
          .append(" τ + φ")
          .append(id)
          .append(')');
      rows.add(
          new ParameterRow(
              "Anteil " + tone.id(),
              amplitude(previous.amplitude.observe(tone.amplitude(), 0.001)),
              String.format(
                  Locale.GERMAN, "%9.1f", previous.frequency.observe(tone.frequencyHz(), 0.1)),
              String.format(
                  Locale.GERMAN, "%8.2f", previous.phase.observe(anchoredPhase(snapshot, tone)))));
    }
    tones.keySet().removeIf(id -> ordered.stream().noneMatch(tone -> tone.id() == id));
    return new Presentation(formula.toString(), rows, originSeconds);
  }

  void reset() {
    generation = Long.MIN_VALUE;
    tones.clear();
    offset.reset();
  }

  private double anchoredPhase(SignalModelSnapshot snapshot, ToneEstimate tone) {
    double elapsed = snapshot.firstFrameIndex() / snapshot.sampleRate() - originSeconds;
    double turns = Math.IEEEremainder(tone.frequencyHz() * elapsed, 1);
    return wrappedPhase(tone.phaseRadians() - 2 * Math.PI * turns);
  }

  private static String amplitude(double value) {
    return String.format(Locale.GERMAN, "%9.3f", value == 0 ? 0 : value);
  }

  private static double wrappedPhase(double phase) {
    return Math.atan2(Math.sin(phase), Math.cos(phase));
  }

  private static String subscript(int id) {
    String digits = Integer.toString(id);
    StringBuilder result = new StringBuilder(digits.length());
    for (int i = 0; i < digits.length(); i++) {
      result.append((char) ('₀' + digits.charAt(i) - '0'));
    }
    return result.toString();
  }

  private static final class DisplayTone {
    private final DisplayNumber amplitude = new DisplayNumber();
    private final DisplayNumber frequency = new DisplayNumber();
    private final DisplayAngle phase = new DisplayAngle();
  }

  private static final class DisplayAngle {
    private double displayed;
    private boolean initialized;

    private double observe(double phase) {
      if (!initialized || Math.abs(wrappedPhase(phase - displayed)) >= 0.0075) {
        displayed = Math.rint(phase / 0.01) * 0.01;
        initialized = true;
      }
      return displayed;
    }
  }

  private static final class DisplayNumber {
    private double displayed;
    private boolean initialized;

    private double observe(double value, double step) {
      if (!initialized || Math.abs(value - displayed) >= 0.75 * step) {
        displayed = Math.rint(value / step) * step;
        initialized = true;
      }
      return displayed;
    }

    private void reset() {
      initialized = false;
    }
  }
}
