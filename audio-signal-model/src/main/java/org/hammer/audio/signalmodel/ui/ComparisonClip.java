package org.hammer.audio.signalmodel.ui;

import java.util.Objects;

/** Time-aligned original, model and residual samples sharing one playback gain. */
public final class ComparisonClip {

  private static final double HEADROOM = 0.9;
  private static final int MAXIMUM_FRAMES = 2_000_000;
  private static final double FADE_SECONDS = 0.005;

  /** The three signals available for a matched listening comparison. */
  public enum Track {
    ORIGINAL("Original"),
    MODEL("Modell"),
    RESIDUAL("Differenz");

    private final String displayLabel;

    Track(String label) {
      displayLabel = label;
    }

    /** Returns the German label used by the playback controls. */
    public String label() {
      return displayLabel;
    }
  }

  private final double samplingRate;
  private final double[][] signals;
  private final double playbackGain;

  /** Copies an aligned comparison and computes attenuation from all three signals together. */
  public ComparisonClip(
      double sampleRate, double[] original, double[] reconstructed, double[] residual) {
    if (!Double.isFinite(sampleRate) || sampleRate < 1 || sampleRate > 384_000) {
      throw new IllegalArgumentException("Invalid playback sample rate");
    }
    Objects.requireNonNull(original, "original");
    Objects.requireNonNull(reconstructed, "reconstructed");
    Objects.requireNonNull(residual, "residual");
    if (original.length == 0
        || original.length > MAXIMUM_FRAMES
        || reconstructed.length != original.length
        || residual.length != original.length) {
      throw new IllegalArgumentException("Comparison signals must have the same nonzero length");
    }
    samplingRate = sampleRate;
    signals = new double[][] {original.clone(), reconstructed.clone(), residual.clone()};
    double peak = 0;
    for (double[] signal : signals) {
      for (double sample : signal) {
        if (!Double.isFinite(sample)) {
          throw new IllegalArgumentException("Comparison samples must be finite");
        }
        peak = Math.max(peak, Math.abs(sample));
      }
    }
    playbackGain = peak > HEADROOM ? HEADROOM / peak : 1;
  }

  /** Returns the original sampling rate; playback does not resample or change pitch. */
  public double sampleRate() {
    return samplingRate;
  }

  /** Returns the shared attenuation before the common user volume is applied. */
  public double commonGain() {
    return playbackGain;
  }

  /** Returns the number of frames in every comparison signal. */
  public int frames() {
    return signals[0].length;
  }

  /**
   * Encodes mono signed little-endian PCM16 with shared gain and identical short edge fades.
   * Neither the residual nor the reconstruction is normalized independently.
   */
  public byte[] pcm16(Track track, double volume) {
    Objects.requireNonNull(track, "track");
    if (!Double.isFinite(volume) || volume < 0 || volume > 1) {
      throw new IllegalArgumentException("Volume must be between zero and one");
    }
    double[] samples = signals[track.ordinal()];
    byte[] encoded = new byte[samples.length * 2];
    int fadeFrames =
        Math.max(1, Math.min(samples.length / 2, Math.max(1, (int) (samplingRate * FADE_SECONDS))));
    double gain = playbackGain * volume * Short.MAX_VALUE;
    for (int frame = 0; frame < samples.length; frame++) {
      double fade = Math.min(1, Math.min(frame, samples.length - 1 - frame) / (double) fadeFrames);
      int value = (int) Math.round(samples[frame] * gain * fade);
      encoded[frame * 2] = (byte) value;
      encoded[frame * 2 + 1] = (byte) (value >> 8);
    }
    return encoded;
  }
}
