package org.hammer.audio.signalmodel;

import java.util.List;
import java.util.Objects;

/** Immutable, sample-aligned original/model/residual triplet; display rounding never changes it. */
public final class SignalModelSnapshot {
  private final SignalFrame frame;
  private final double[] originalSamples;
  private final double[] modelSamples;
  private final double[] residualSamples;
  private final List<ToneEstimate> components;
  private final double dcOffset;
  private final double inputRms;
  private final double errorRms;
  private final double normalizedError;
  private final String modelStatus;
  private final double nextDataError;

  public SignalModelSnapshot(
      SignalFrame frame,
      double[] original,
      double[] reconstructed,
      List<ToneEstimate> tones,
      double offset,
      String status,
      double predictionError) {
    this.frame = Objects.requireNonNull(frame, "frame");
    Objects.requireNonNull(original, "original");
    Objects.requireNonNull(reconstructed, "reconstructed");
    if (original.length == 0
        || original.length != reconstructed.length
        || !Double.isFinite(offset)
        || (!Double.isNaN(predictionError)
            && (!Double.isFinite(predictionError) || predictionError < 0))) {
      throw new IllegalArgumentException(
          "Expected aligned, nonempty signals and finite model values");
    }
    this.originalSamples = original.clone();
    this.modelSamples = reconstructed.clone();
    this.residualSamples = new double[original.length];
    double signalEnergy = 0;
    double errorEnergy = 0;
    for (int i = 0; i < original.length; i++) {
      if (!Double.isFinite(original[i]) || !Double.isFinite(reconstructed[i])) {
        throw new IllegalArgumentException("Signal samples must be finite");
      }
      residualSamples[i] = original[i] - reconstructed[i];
      signalEnergy += original[i] * original[i];
      errorEnergy += residualSamples[i] * residualSamples[i];
    }
    inputRms = Math.sqrt(signalEnergy / original.length);
    errorRms = Math.sqrt(errorEnergy / original.length);
    normalizedError = errorRms / Math.max(inputRms, 1e-12);
    this.components = List.copyOf(tones);
    this.dcOffset = offset;
    this.modelStatus = Objects.requireNonNull(status, "status");
    this.nextDataError = predictionError;
  }

  public long sourceGeneration() {
    return frame.sourceGeneration();
  }

  public long firstFrameIndex() {
    return frame.firstFrameIndex();
  }

  public double sampleRate() {
    return frame.sampleRate();
  }

  public long capturedAtNanos() {
    return frame.capturedAtNanos();
  }

  public long analysedAtNanos() {
    return frame.analysedAtNanos();
  }

  public double[] original() {
    return originalSamples.clone();
  }

  public double[] reconstructed() {
    return modelSamples.clone();
  }

  public double[] residual() {
    return residualSamples.clone();
  }

  public List<ToneEstimate> tones() {
    return components;
  }

  public double offset() {
    return dcOffset;
  }

  public double signalRms() {
    return inputRms;
  }

  public double residualRms() {
    return errorRms;
  }

  public double relativeError() {
    return normalizedError;
  }

  public String status() {
    return modelStatus;
  }

  public double predictionError() {
    return nextDataError;
  }

  public int sampleCount() {
    return originalSamples.length;
  }

  /** Evaluate the unrounded model at a time relative to its first sample. */
  public double predict(double seconds) {
    double value = dcOffset;
    for (ToneEstimate tone : components) {
      value += tone.valueAt(seconds);
    }
    return value;
  }
}
