package org.hammer.audio.dsp;

/** Offline identification from two time-aligned mono probe pairs. */
public final class ReferenceEffects {
  private ReferenceEffects() {
    // Utility class.
  }

  /**
   * Editable effect chain.
   *
   * @param bass linear low shelf gain
   * @param ratio compression ratio above 0.4
   * @param drive soft distortion amount
   * @param feedback feedback at 31 ms
   */
  public record Settings(double bass, double ratio, double drive, double feedback) {
    public Settings {
      if (!(bass >= 0.25
          && bass <= 4
          && ratio >= 1
          && ratio <= 8
          && drive >= 0
          && drive <= 5
          && feedback >= 0
          && feedback <= 0.75)) {
        throw new IllegalArgumentException("Invalid settings");
      }
    }

    public double[] render(double[] dry, int rate) {
      validateRate(rate);
      int delay = (int) Math.round(rate * 0.031);
      double alpha = -Math.expm1(-2 * Math.PI * 250 / rate);
      double low = 0;
      double[] wet = new double[dry.length];
      for (int i = 0; i < dry.length; ++i) {
        low += alpha * (dry[i] - low);
        double sample = dry[i] + (bass - 1) * low;
        if (Math.abs(sample) > 0.4 && ratio > 1) {
          sample = Math.copySign(0.4 + (Math.abs(sample) - 0.4) / ratio, sample);
        }
        if (drive > 0) {
          sample = Math.tanh(drive * sample) / drive;
        }
        wet[i] = sample + (i >= delay ? feedback * wet[i - delay] : 0);
      }
      return wet;
    }
  }

  /**
   * Independent validation of a fitted chain.
   *
   * @param settings best training candidate
   * @param trainingMse mean square error on the training pair
   * @param validationMse mean square error on the second pair
   * @param bypassValidationMse error of the unprocessed second probe
   */
  public record Fit(
      Settings settings, double trainingMse, double validationMse, double bypassValidationMse) {
    // Immutable measurement.
  }

  private static double mse(double[] a, double[] b) {
    double sum = 0;
    for (int i = 0; i < a.length; i++) {
      double delta = a[i] - b[i];
      sum += delta * delta;
    }
    return sum / a.length;
  }

  private static void validateRate(int rate) {
    if (rate < 8000 || rate > 384000) {
      throw new IllegalArgumentException("Invalid sample rate");
    }
  }

  private static void validate(double[] dry, double[] wet, int rate) {
    if (dry.length != wet.length || 10L * dry.length < rate) {
      throw new IllegalArgumentException("Expected aligned probes of at least 100 ms");
    }
    boolean drySignal = false;
    boolean wetSignal = false;
    for (int i = 0; i < dry.length; i++) {
      if (!(Math.abs(dry[i]) <= 1 && Math.abs(wet[i]) <= 32)) {
        throw new IllegalArgumentException("Invalid amplitude");
      }
      drySignal |= dry[i] != 0;
      wetSignal |= wet[i] != 0;
    }
    if (!drySignal || !wetSignal) {
      throw new IllegalArgumentException("Silent probe");
    }
  }

  public static Fit identify(
      double[] dry, double[] wet, double[] checkDry, double[] checkWet, int rate) {
    validateRate(rate);
    validate(dry, wet, rate);
    validate(checkDry, checkWet, rate);
    Settings best = new Settings(1, 1, 0, 0);
    double error = mse(dry, wet);
    for (double bass : new double[] {1, 0.5, 1.5, 2}) {
      for (double ratio : new double[] {1, 2, 4, 8}) {
        for (double drive : new double[] {0, 0.5, 1, 2, 4}) {
          for (double feedback : new double[] {0, 0.15, 0.3, 0.5}) {
            Settings candidate = new Settings(bass, ratio, drive, feedback);
            double loss = mse(candidate.render(dry, rate), wet);
            if (loss < error) {
              error = loss;
              best = candidate;
            }
          }
        }
      }
    }
    return new Fit(
        best, error, mse(best.render(checkDry, rate), checkWet), mse(checkDry, checkWet));
  }
}
