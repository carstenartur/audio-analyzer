package org.hammer.audio.plugin.runtime;

/** Receives serialized source changes and audio blocks on a host-owned analysis worker. */
@FunctionalInterface
public interface PluginAudioListener {

  /** Process a block or hand it to a bounded analysis queue; the samples must not be modified. */
  void onAudioBlock(PluginAudioBlock block);

  /**
   * Reset source-dependent state. The current state is reported before blocks from its generation.
   * Rapid source changes may be coalesced; a changed generation always invalidates old history.
   */
  default void onSourceChanged(PluginAudioSourceState state) {
    // Consumers without history do not need a reset callback.
  }
}
