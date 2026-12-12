package org.hammer.audio.plugin.runtime;

import java.util.Objects;

/**
 * Audio data crossing the plugin boundary without JavaSound or host-domain dependencies.
 *
 * <p>Time within a source is {@code firstFrameIndex / sampleRate}; timestamps mark arrival at the
 * host on its current monotonic nanosecond clock, before the delivery queue. During file replay
 * this is playback arrival, not a stored timestamp from the original recording. Samples are
 * normalized, non-interleaved channel arrays. Construction and {@link #samples()} copy arrays;
 * {@link #channelView(int)} is read-only by contract.
 */
public final class PluginAudioBlock {

  private final long generationId;
  private final double samplesPerSecond;
  private final float[][] channelSamples;
  private final long startingFrame;
  private final long captureNanos;
  private final int framesPerChannel;

  /** Create a block with source position, host-arrival time and defensively copied samples. */
  public PluginAudioBlock(
      long sourceGeneration,
      double sampleRate,
      float[][] samples,
      long firstFrameIndex,
      long timestampNanos) {
    if (sourceGeneration < 1 || firstFrameIndex < 0) {
      throw new IllegalArgumentException("source generation must be positive and frame index >= 0");
    }
    if (!Double.isFinite(sampleRate) || sampleRate <= 0) {
      throw new IllegalArgumentException("sampleRate must be finite and positive");
    }
    Objects.requireNonNull(samples, "samples");
    if (samples.length == 0) {
      throw new IllegalArgumentException("at least one channel is required");
    }
    framesPerChannel = Objects.requireNonNull(samples[0], "channel").length;
    this.channelSamples = new float[samples.length][];
    for (int channel = 0; channel < samples.length; channel++) {
      float[] input = Objects.requireNonNull(samples[channel], "channel");
      if (input.length != framesPerChannel) {
        throw new IllegalArgumentException("channels must have the same frame count");
      }
      this.channelSamples[channel] = input.clone();
    }
    this.generationId = sourceGeneration;
    this.samplesPerSecond = sampleRate;
    this.startingFrame = firstFrameIndex;
    this.captureNanos = timestampNanos;
  }

  /** Identity of the source generation; a change invalidates phase and other tracking history. */
  public long sourceGeneration() {
    return generationId;
  }

  /** Samples per second per channel. */
  public double sampleRate() {
    return samplesPerSecond;
  }

  /** First sample frame's zero-based index in this source generation. */
  public long firstFrameIndex() {
    return startingFrame;
  }

  /**
   * Current-host monotonic arrival time before queued delivery. Use this with {@code
   * System.nanoTime()} for delivery age; the value is not the original recording's capture clock.
   */
  public long timestampNanos() {
    return captureNanos;
  }

  /** Number of sample frames in every channel. */
  public int frameCount() {
    return framesPerChannel;
  }

  /** Number of audio channels. */
  public int channels() {
    return channelSamples.length;
  }

  /** Defensive copy of all samples. */
  public float[][] samples() {
    float[][] copy = new float[channelSamples.length][];
    for (int channel = 0; channel < channelSamples.length; channel++) {
      copy[channel] = channelSamples[channel].clone();
    }
    return copy;
  }

  /** Read-only view for allocation-sensitive analysis; callers must never modify this array. */
  public float[] channelView(int channel) {
    return channelSamples[channel];
  }
}
