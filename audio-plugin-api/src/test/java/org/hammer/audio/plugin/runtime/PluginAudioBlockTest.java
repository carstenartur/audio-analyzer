package org.hammer.audio.plugin.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PluginAudioBlockTest {

  @Test
  void preservesTimeAndSourceIdentityWithoutSharingOwnedInputArrays() {
    float[][] samples = {{0.2f, -0.3f}, {0.4f, -0.5f}};
    PluginAudioBlock block = new PluginAudioBlock(3, 48000, samples, 96, 1234);
    samples[0][0] = 9f;
    float[][] extracted = block.samples();
    extracted[1][0] = 9f;

    assertArrayEquals(new float[] {0.2f, -0.3f}, block.channelView(0));
    assertArrayEquals(new float[] {0.4f, -0.5f}, block.channelView(1));
    assertEquals(3, block.sourceGeneration());
    assertEquals(48000, block.sampleRate());
    assertEquals(96, block.firstFrameIndex());
    assertEquals(1234, block.timestampNanos());
    assertEquals(2, block.channels());
    assertEquals(2, block.frameCount());
  }

  @Test
  void rejectsInvalidClocksAndRaggedChannelsBeforeAnalysis() {
    float[][] samples = {{0.1f}};
    assertThrows(
        IllegalArgumentException.class, () -> new PluginAudioBlock(0, 48000, samples, 0, 0));
    assertThrows(
        IllegalArgumentException.class, () -> new PluginAudioBlock(1, Double.NaN, samples, 0, 0));
    assertThrows(IllegalArgumentException.class, () -> new PluginAudioBlock(1, 0, samples, 0, 0));
    assertThrows(
        IllegalArgumentException.class, () -> new PluginAudioBlock(1, 48000, samples, -1, 0));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PluginAudioBlock(1, 48000, new float[][] {{0.1f}, {}}, 0, 0));
    assertThrows(
        IllegalArgumentException.class, () -> new PluginAudioBlock(1, 48000, new float[0][], 0, 0));
    assertThrows(IllegalArgumentException.class, () -> new PluginAudioSourceState(0, true));
  }
}
