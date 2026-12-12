package org.hammer.audio.signalmodel.doppler;

/**
 * One measured frequency-ridge point; time is the microphone's receive time, in seconds.
 *
 * @param timeSeconds receive time on the recording clock
 * @param frequencyHz positive measured frequency
 */
public record FrequencyObservation(double timeSeconds, double frequencyHz) {
  public FrequencyObservation {
    if (!Double.isFinite(timeSeconds) || !Double.isFinite(frequencyHz) || frequencyHz <= 0) {
      throw new IllegalArgumentException(
          "A frequency observation needs finite time and positive Hz");
    }
  }
}
