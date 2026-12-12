package org.hammer.audio.signalmodel.doppler;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/** Reproducible, explicitly synthetic pass-by data for demonstrations and verification. */
public final class DopplerDemo {
  public static final double DURATION_SECONDS = 4;
  public static final double SAMPLE_RATE_HZ = 8_000;

  private DopplerDemo() {
    // Static demonstration factory.
  }

  /** A 72 km/h source passing at five metres, two seconds into a four-second recording. */
  public static DopplerPassByModel standardModel() {
    return new DopplerPassByModel(20, 5, 2, 500, 343);
  }

  /**
   * Synthetic ridge measurements, optionally with seeded Gaussian noise. These are not measurements
   * extracted from the demo waveform and must be identified as synthetic by consumers.
   */
  public static List<FrequencyObservation> observations(
      DopplerPassByModel model,
      double startSeconds,
      double stepSeconds,
      int count,
      double noiseStandardDeviationHz,
      long seed) {
    Objects.requireNonNull(model, "model");
    if (!Double.isFinite(startSeconds)
        || !Double.isFinite(stepSeconds)
        || stepSeconds <= 0
        || count < 0
        || count > DopplerSpeedEstimator.MAX_OBSERVATIONS
        || !Double.isFinite(noiseStandardDeviationHz)
        || noiseStandardDeviationHz < 0) {
      throw new IllegalArgumentException("Invalid synthetic ridge settings");
    }
    Random random = new Random(seed);
    List<FrequencyObservation> observations = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      double time = startSeconds + i * stepSeconds;
      double frequency = model.frequencyHz(time) + noiseStandardDeviationHz * random.nextGaussian();
      observations.add(new FrequencyObservation(time, frequency));
    }
    return List.copyOf(observations);
  }
}
