package org.hammer.audio.signalmodel.doppler;

import java.util.Locale;

/**
 * Exact receive-time Doppler model for a constant tone moving on a straight line in still air.
 *
 * <p>The distance is the perpendicular three-dimensional source-to-microphone distance. The model
 * describes a conditional hypothesis, not a verified vehicle speed or direction. See {@code
 * docs/features/doppler-pass-by.md} for assumptions and the retarded-time derivation.
 *
 * @param speedMetresPerSecond constant subsonic speed magnitude
 * @param closestDistanceMetres perpendicular three-dimensional distance to the microphone
 * @param closestPassageTimeSeconds time of the source's physical closest passage
 * @param sourceFrequencyHz constant emitted tone frequency
 * @param soundSpeedMetresPerSecond assumed propagation speed in still air
 */
public record DopplerPassByModel(
    double speedMetresPerSecond,
    double closestDistanceMetres,
    double closestPassageTimeSeconds,
    double sourceFrequencyHz,
    double soundSpeedMetresPerSecond) {

  private static final int MAX_GENERATED_SAMPLES = 1_000_000;

  public DopplerPassByModel {
    requirePositive(speedMetresPerSecond, "speed");
    requirePositive(closestDistanceMetres, "distance");
    requirePositive(sourceFrequencyHz, "source frequency");
    requirePositive(soundSpeedMetresPerSecond, "sound speed");
    requireFinite(closestPassageTimeSeconds, "closest passage time");
    if (speedMetresPerSecond >= soundSpeedMetresPerSecond) {
      throw new IllegalArgumentException("The pass-by model requires subsonic motion");
    }
  }

  /** Speed magnitude in kilometres per hour, without a travel-direction inference. */
  public double speedKilometresPerHour() {
    return 3.6 * speedMetresPerSecond;
  }

  /** Time width of the receive-frequency transition. */
  public double transitionWidthSeconds() {
    double beta = speedMetresPerSecond / soundSpeedMetresPerSecond;
    return closestDistanceMetres / speedMetresPerSecond * Math.sqrt(1 - beta * beta);
  }

  /** Frequency in Hz at a microphone receive time, including propagation delay. */
  public double frequencyHz(double receiveTimeSeconds) {
    requireFinite(receiveTimeSeconds, "receive time");
    double beta = speedMetresPerSecond / soundSpeedMetresPerSecond;
    double z = receiveTimeSeconds - closestPassageTimeSeconds;
    double middle = sourceFrequencyHz / (1 - beta * beta);
    return middle * (1 - beta * z / Math.hypot(z, transitionWidthSeconds()));
  }

  /** Absolute emission time of the sound arriving at the specified receive time. */
  public double emissionTimeSeconds(double receiveTimeSeconds) {
    return closestPassageTimeSeconds + emissionOffsetSeconds(receiveTimeSeconds);
  }

  /**
   * Unit-amplitude demonstration tone. Its phase is retarded; no particular physical radiation
   * amplitude or directivity of an engine is assumed.
   */
  public double sample(double receiveTimeSeconds, double phaseRadians) {
    requireFinite(phaseRadians, "phase");
    double phase = 2 * Math.PI * sourceFrequencyHz * emissionOffsetSeconds(receiveTimeSeconds);
    requireFinite(phase, "generated phase");
    return Math.cos(phase + phaseRadians);
  }

  /**
   * Generates at most one million unit-amplitude samples. The sample rate must exceed twice the
   * largest approaching-tone frequency; the caller owns playback, gain and optional noise.
   */
  public double[] samples(
      double startSeconds, int sampleCount, double sampleRateHz, double phaseRadians) {
    requireFinite(startSeconds, "start time");
    requireFinite(phaseRadians, "phase");
    requirePositive(sampleRateHz, "sample rate");
    if (sampleCount < 0 || sampleCount > MAX_GENERATED_SAMPLES) {
      throw new IllegalArgumentException("Sample count must be between zero and one million");
    }
    double beta = speedMetresPerSecond / soundSpeedMetresPerSecond;
    if (sampleRateHz <= 2 * sourceFrequencyHz / (1 - beta)) {
      throw new IllegalArgumentException("Sample rate would alias the approaching tone");
    }
    double[] samples = new double[sampleCount];
    for (int i = 0; i < samples.length; i++) {
      samples[i] = sample(startSeconds + i / sampleRateHz, phaseRadians);
    }
    return samples;
  }

  /** Human-readable receive-frequency expression; t denotes seconds on the recorded clock. */
  public String frequencyExpression() {
    double beta = speedMetresPerSecond / soundSpeedMetresPerSecond;
    double middle = sourceFrequencyHz / (1 - beta * beta);
    return String.format(
        Locale.ROOT,
        "f(t) = %.8g - %.8g * (t - %.8g) / sqrt((t - %.8g)^2 + %.8g^2) Hz",
        middle,
        middle * beta,
        closestPassageTimeSeconds,
        closestPassageTimeSeconds,
        transitionWidthSeconds());
  }

  private double emissionOffsetSeconds(double receiveTimeSeconds) {
    requireFinite(receiveTimeSeconds, "receive time");
    double beta = speedMetresPerSecond / soundSpeedMetresPerSecond;
    double a = closestDistanceMetres / soundSpeedMetresPerSecond;
    double z = receiveTimeSeconds - closestPassageTimeSeconds;
    double root = Math.hypot(beta * z, Math.sqrt(1 - beta * beta) * a);
    // Rationalize near the arrival of the closest-point emission to avoid cancellation.
    return z > 0 ? (z - a) * (z + a) / (z + root) : (z - root) / (1 - beta * beta);
  }

  private static void requirePositive(double value, String name) {
    if (!Double.isFinite(value) || value <= 0) {
      throw new IllegalArgumentException(name + " must be finite and positive");
    }
  }

  private static void requireFinite(double value, String name) {
    if (!Double.isFinite(value)) {
      throw new IllegalArgumentException(name + " must be finite");
    }
  }
}
