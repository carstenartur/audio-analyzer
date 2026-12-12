package org.hammer.audio.signalmodel;

/**
 * Exact source identity and sample clock with monotonic acquisition and finish times.
 *
 * @param sourceGeneration identity changed whenever a source starts or seeks
 * @param firstFrameIndex first sample index in this source
 * @param sampleRate samples per second
 * @param capturedAtNanos monotonic host arrival time of the block completing this window
 * @param analysedAtNanos monotonic analysis completion time
 */
public record SignalFrame(
    long sourceGeneration,
    long firstFrameIndex,
    double sampleRate,
    long capturedAtNanos,
    long analysedAtNanos) {
  public SignalFrame {
    if (sourceGeneration < 0
        || firstFrameIndex < 0
        || !Double.isFinite(sampleRate)
        || sampleRate <= 0) {
      throw new IllegalArgumentException("Invalid source identity or sample rate");
    }
  }
}
