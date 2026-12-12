package org.hammer.audio.signalmodel.doppler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import org.hammer.audio.signalmodel.SignalFrame;
import org.hammer.audio.signalmodel.SignalModelSettings;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.TonalModelFitter;
import org.hammer.audio.signalmodel.ToneEstimate;

/**
 * Bounded PCM-to-ridge-to-Doppler experiment using the same tonal fitter as live signal analysis.
 *
 * <p>The synthetic demo supplies only PCM to the estimator. Its known generating parameters are
 * never passed to the frequency extractor, speed fit, or waveform reconstruction. Run this work
 * outside audio callbacks and outside Swing's event dispatch thread.
 */
public final class DopplerAudioExperiment {
  public static final double DEMO_SAMPLE_RATE_HZ = 16_000;
  public static final int WINDOW_SAMPLES = 1_024;
  public static final int HOP_SAMPLES = 512;
  public static final double MAXIMUM_WINDOW_RELATIVE_ERROR = 0.35;
  private static final int MAXIMUM_PCM_SAMPLES = 1_000_000;

  /**
   * Full-recording reconstruction from the fitted Doppler phase and fitted linear coefficients.
   *
   * @param model reconstructed PCM with fitted offset, amplitude and phase
   * @param residual original minus reconstructed PCM, with the same scale and length
   * @param relativeError full-recording RMS residual divided by original RMS
   */
  public record Reconstruction(double[] model, double[] residual, double relativeError) {
    public Reconstruction {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(residual, "residual");
      if (model.length != residual.length || !Double.isFinite(relativeError) || relativeError < 0) {
        throw new IllegalArgumentException("Expected aligned, finite reconstruction diagnostics");
      }
      model = model.clone();
      residual = residual.clone();
    }

    @Override
    public double[] model() {
      return model.clone();
    }

    @Override
    public double[] residual() {
      return residual.clone();
    }
  }

  /**
   * Immutable experiment result; rejected speed fits expose no reconstructed Doppler waveform.
   *
   * @param sampleRateHz original PCM sampling rate
   * @param observations ridge points measured from short PCM windows
   * @param estimate conditional speed estimate or explicit rejection
   * @param original copied input PCM for aligned comparison and playback
   * @param reconstruction optional model and residual inferred from the PCM
   * @param rejectedWindows number of windows withheld by the tonal quality or tracking gate
   */
  public record Result(
      double sampleRateHz,
      List<FrequencyObservation> observations,
      DopplerSpeedEstimator.Result estimate,
      double[] original,
      Optional<Reconstruction> reconstruction,
      int rejectedWindows) {
    public Result {
      Objects.requireNonNull(estimate, "estimate");
      Objects.requireNonNull(reconstruction, "reconstruction");
      observations = List.copyOf(observations);
      original = original.clone();
      if (rejectedWindows < 0 || !Double.isFinite(sampleRateHz) || sampleRateHz <= 0) {
        throw new IllegalArgumentException("Invalid experiment diagnostics");
      }
      if (estimate.model().isEmpty() && reconstruction.isPresent()) {
        throw new IllegalArgumentException("Rejected Doppler fits cannot expose a reconstruction");
      }
    }

    @Override
    public double[] original() {
      return original.clone();
    }
  }

  /** Analyze copied, mono PCM at its original sampling rate; time zero is the first sample. */
  public Result analyze(double[] pcm, double sampleRateHz) {
    return analyze(pcm, sampleRateHz, DopplerSpeedEstimator.Options.defaults());
  }

  /**
   * Extract a single tracked ridge in 100–2000 Hz, then fit a conditional constant-source model. At
   * most one million finite PCM samples are accepted. No resampling or prior truth is used.
   */
  public Result analyze(double[] pcm, double sampleRateHz, DopplerSpeedEstimator.Options options) {
    Objects.requireNonNull(pcm, "pcm");
    Objects.requireNonNull(options, "options");
    if (!Double.isFinite(sampleRateHz)
        || sampleRateHz < 8_000
        || sampleRateHz > 192_000
        || pcm.length > MAXIMUM_PCM_SAMPLES) {
      throw new IllegalArgumentException("Expected 8–192 kHz PCM with at most one million samples");
    }
    double[] original = pcm.clone();
    for (double value : original) {
      if (!Double.isFinite(value)) {
        throw new IllegalArgumentException("PCM samples must be finite");
      }
    }
    SignalModelSettings settings =
        new SignalModelSettings(WINDOW_SAMPLES, HOP_SAMPLES, 1, 100, 2_000, 0);
    TonalModelFitter fitter = new TonalModelFitter(settings);
    List<FrequencyObservation> observations = new ArrayList<>();
    SignalModelSnapshot previous = null;
    int trackedId = -1;
    int rejected = 0;
    for (int first = 0;
        first + WINDOW_SAMPLES <= original.length && !Thread.currentThread().isInterrupted();
        first += HOP_SAMPLES) {
      SignalFrame frame = new SignalFrame(0, first, sampleRateHz, 0, 0);
      SignalModelSnapshot snapshot =
          fitter.fit(frame, Arrays.copyOfRange(original, first, first + WINDOW_SAMPLES), previous);
      Optional<ToneEstimate> tone =
          snapshot.tones().stream().max(Comparator.comparingDouble(ToneEstimate::amplitude));
      if (tone.isPresent()
          && snapshot.relativeError() <= MAXIMUM_WINDOW_RELATIVE_ERROR
          && snapshot.residualRms()
              <= MAXIMUM_WINDOW_RELATIVE_ERROR * tone.orElseThrow().amplitude() / Math.sqrt(2)
          && (trackedId < 0 || tone.orElseThrow().id() == trackedId)) {
        trackedId = tone.orElseThrow().id();
        double midpoint = (first + (WINDOW_SAMPLES - 1) * 0.5) / sampleRateHz;
        observations.add(new FrequencyObservation(midpoint, tone.orElseThrow().frequencyHz()));
      } else {
        rejected++;
      }
      previous = snapshot;
    }
    DopplerSpeedEstimator.Result estimate =
        Thread.currentThread().isInterrupted()
            ? cancelled(observations.size())
            : new DopplerSpeedEstimator().estimate(observations, options);
    Optional<Reconstruction> reconstruction =
        estimate.model().flatMap(model -> reconstruct(original, sampleRateHz, model));
    if (Thread.currentThread().isInterrupted()) {
      estimate = cancelled(observations.size());
      reconstruction = Optional.empty();
    }
    return new Result(sampleRateHz, observations, estimate, original, reconstruction, rejected);
  }

  /** Four seconds of a 72 km/h, five-metre pass-by, analyzed from generated PCM only. */
  public Result syntheticDemo() {
    return syntheticDemo(0, 71_827);
  }

  /** Adds seeded PCM Gaussian noise before invoking precisely the same user-PCM analysis path. */
  public Result syntheticDemo(double noiseStandardDeviation, long seed) {
    if (!Double.isFinite(noiseStandardDeviation) || noiseStandardDeviation < 0) {
      throw new IllegalArgumentException("PCM noise deviation must be finite and nonnegative");
    }
    int sampleCount = (int) (DEMO_SAMPLE_RATE_HZ * DopplerDemo.DURATION_SECONDS);
    double[] pcm = DopplerDemo.standardModel().samples(0, sampleCount, DEMO_SAMPLE_RATE_HZ, 0.37);
    Random random = new Random(seed);
    for (int i = 0; i < pcm.length; i++) {
      pcm[i] += noiseStandardDeviation * random.nextGaussian();
    }
    return analyze(pcm, DEMO_SAMPLE_RATE_HZ);
  }

  private static Optional<Reconstruction> reconstruct(
      double[] original, double sampleRateHz, DopplerPassByModel model) {
    double[] cosine = new double[original.length];
    double[] sine = new double[original.length];
    double meanOriginal = 0;
    double meanCosine = 0;
    double meanSine = 0;
    for (int i = 0; i < original.length; i++) {
      if (i % WINDOW_SAMPLES == 0 && Thread.currentThread().isInterrupted()) {
        return Optional.empty();
      }
      cosine[i] = model.sample(i / sampleRateHz, 0);
      sine[i] = model.sample(i / sampleRateHz, -Math.PI * 0.5);
      meanOriginal += (original[i] - meanOriginal) / (i + 1);
      meanCosine += (cosine[i] - meanCosine) / (i + 1);
      meanSine += (sine[i] - meanSine) / (i + 1);
    }
    double cosineSquare = 0;
    double sineSquare = 0;
    double cosineSine = 0;
    double cosineSignal = 0;
    double sineSignal = 0;
    for (int i = 0; i < original.length; i++) {
      double dc = cosine[i] - meanCosine;
      double ds = sine[i] - meanSine;
      double dy = original[i] - meanOriginal;
      cosineSquare += dc * dc;
      sineSquare += ds * ds;
      cosineSine += dc * ds;
      cosineSignal += dc * dy;
      sineSignal += ds * dy;
    }
    double determinant = cosineSquare * sineSquare - cosineSine * cosineSine;
    if (!Double.isFinite(determinant) || determinant <= 1e-10 * cosineSquare * sineSquare) {
      return Optional.empty();
    }
    double cosineCoefficient = (cosineSignal * sineSquare - sineSignal * cosineSine) / determinant;
    double sineCoefficient = (sineSignal * cosineSquare - cosineSignal * cosineSine) / determinant;
    double offset = meanOriginal - cosineCoefficient * meanCosine - sineCoefficient * meanSine;
    double[] reconstructed = new double[original.length];
    double[] residual = new double[original.length];
    double energy = 0;
    double error = 0;
    for (int i = 0; i < original.length; i++) {
      reconstructed[i] = offset + cosineCoefficient * cosine[i] + sineCoefficient * sine[i];
      residual[i] = original[i] - reconstructed[i];
      energy += original[i] * original[i];
      error += residual[i] * residual[i];
    }
    return Optional.of(
        new Reconstruction(reconstructed, residual, Math.sqrt(error / Math.max(energy, 1e-20))));
  }

  private static DopplerSpeedEstimator.Result cancelled(int count) {
    return new DopplerSpeedEstimator.Result(
        DopplerSpeedEstimator.Status.CANCELLED,
        Optional.empty(),
        new DopplerSpeedEstimator.Diagnostics(count, Double.NaN, 0, 0, Optional.empty(), 0));
  }
}
