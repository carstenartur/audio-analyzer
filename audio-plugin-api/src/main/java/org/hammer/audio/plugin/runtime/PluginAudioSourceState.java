package org.hammer.audio.plugin.runtime;

/**
 * Identity and activity state of one source generation within an audio subscription.
 *
 * @param sourceGeneration positive source identity, increasing on source transitions
 * @param running whether the source is currently producing audio
 */
public record PluginAudioSourceState(long sourceGeneration, boolean running) {

  public PluginAudioSourceState {
    if (sourceGeneration < 1) {
      throw new IllegalArgumentException("sourceGeneration must be positive");
    }
  }
}
