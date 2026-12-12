package org.hammer.audio.signalmodel;

/**
 * One tracked cosine component, with phase relative to the first sample of its model window.
 *
 * @param id stable component identity within a continuous source
 * @param amplitude unrounded linear peak amplitude
 * @param frequencyHz unrounded frequency in hertz
 * @param phaseRadians cosine phase at the first sample, in radians
 */
public record ToneEstimate(int id, double amplitude, double frequencyHz, double phaseRadians) {
  public ToneEstimate {
    if (id < 1
        || !Double.isFinite(amplitude)
        || amplitude < 0
        || !Double.isFinite(frequencyHz)
        || frequencyHz <= 0
        || !Double.isFinite(phaseRadians)) {
      throw new IllegalArgumentException(
          "Expected a positive component id and finite tone parameters");
    }
  }

  /** Evaluate using seconds relative to the model window's first sample. */
  public double valueAt(double seconds) {
    return amplitude * Math.cos(2 * Math.PI * frequencyHz * seconds + phaseRadians);
  }
}
