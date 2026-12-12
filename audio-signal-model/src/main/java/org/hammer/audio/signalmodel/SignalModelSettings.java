package org.hammer.audio.signalmodel;

/**
 * Explicit work and bandwidth limits for the stationary-tone streaming profile.
 *
 * @param windowSamples power-of-two number of full-rate observations
 * @param hopSamples minimum new samples between analysis requests
 * @param maximumTones upper bound on stationary components
 * @param minimumFrequencyHz lower frequency search bound
 * @param maximumFrequencyHz upper bound, additionally limited by the actual sample rate
 * @param channel zero-based source channel
 */
public record SignalModelSettings(
    int windowSamples,
    int hopSamples,
    int maximumTones,
    double minimumFrequencyHz,
    double maximumFrequencyHz,
    int channel) {
  public SignalModelSettings {
    if (windowSamples < 256
        || windowSamples > 8192
        || Integer.bitCount(windowSamples) != 1
        || hopSamples < 1
        || hopSamples > windowSamples
        || maximumTones < 1
        || maximumTones > 6
        || !Double.isFinite(minimumFrequencyHz)
        || !Double.isFinite(maximumFrequencyHz)
        || minimumFrequencyHz <= 0
        || maximumFrequencyHz <= minimumFrequencyHz
        || channel < 0) {
      throw new IllegalArgumentException(
          "Invalid signal-model window, component or frequency limits");
    }
  }

  public static SignalModelSettings defaults() {
    return new SignalModelSettings(2048, 1024, 3, 40, 6000, 0);
  }
}
