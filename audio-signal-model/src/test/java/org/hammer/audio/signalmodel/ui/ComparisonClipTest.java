package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class ComparisonClipTest {

  @Test
  void preservesRelativeLevelsInsteadOfNormalizingEachSignal() {
    ComparisonClip clip = new ComparisonClip(1000, constant(0.5), constant(0.4), constant(0.1));
    assertEquals(1, clip.commonGain());
    int original = value(clip.pcm16(ComparisonClip.Track.ORIGINAL, 1), 32);
    int model = value(clip.pcm16(ComparisonClip.Track.MODEL, 1), 32);
    int residual = value(clip.pcm16(ComparisonClip.Track.RESIDUAL, 1), 32);
    assertEquals(0.5 * Short.MAX_VALUE, original, 1);
    assertEquals(0.4 * Short.MAX_VALUE, model, 1);
    assertEquals(0.1 * Short.MAX_VALUE, residual, 1);
    assertEquals(original, model + residual, 1);
  }

  @Test
  void allSignalsShareAttenuationWhenResidualHasLargestPeak() {
    ComparisonClip clip = new ComparisonClip(1000, constant(2), constant(-1), constant(3));
    assertEquals(0.3, clip.commonGain(), 1e-12);
    int original = value(clip.pcm16(ComparisonClip.Track.ORIGINAL, 0.5), 32);
    int model = value(clip.pcm16(ComparisonClip.Track.MODEL, 0.5), 32);
    int residual = value(clip.pcm16(ComparisonClip.Track.RESIDUAL, 0.5), 32);
    assertEquals(0.3 * Short.MAX_VALUE, original, 1);
    assertEquals(-0.15 * Short.MAX_VALUE, model, 1);
    assertEquals(0.45 * Short.MAX_VALUE, residual, 1);
    assertEquals(original, model + residual, 1);
  }

  @Test
  void fadesEdgesIdenticallyAndCopiesInputs() {
    double[] original = constant(0.5);
    ComparisonClip clip = new ComparisonClip(1000, original, original, constant(0));
    Arrays.fill(original, 1);
    byte[] encoded = clip.pcm16(ComparisonClip.Track.ORIGINAL, 1);
    assertEquals(0, value(encoded, 0));
    assertEquals(0, value(encoded, clip.frames() - 1));
    assertTrue(value(encoded, 1) < value(encoded, 5));
    assertEquals(0.5 * Short.MAX_VALUE, value(encoded, 32), 1);
    assertEquals(value(encoded, 2), value(clip.pcm16(ComparisonClip.Track.MODEL, 1), 2));
  }

  @Test
  void rejectsUnalignedNonfiniteOrInvalidPlaybackData() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ComparisonClip(0, constant(0), constant(0), constant(0)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ComparisonClip(1000, new double[0], new double[0], new double[0]));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ComparisonClip(1000, constant(0), new double[4], constant(0)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new ComparisonClip(1000, constant(Double.NaN), constant(0), constant(0)));
    ComparisonClip clip = new ComparisonClip(1000, constant(0), constant(0), constant(0));
    assertThrows(
        IllegalArgumentException.class, () -> clip.pcm16(ComparisonClip.Track.ORIGINAL, 1.01));
  }

  private static double[] constant(double value) {
    double[] samples = new double[64];
    Arrays.fill(samples, value);
    return samples;
  }

  private static int value(byte[] pcm, int frame) {
    return (short) ((pcm[2 * frame] & 0xff) | (pcm[2 * frame + 1] & 0xff) << 8);
  }
}
