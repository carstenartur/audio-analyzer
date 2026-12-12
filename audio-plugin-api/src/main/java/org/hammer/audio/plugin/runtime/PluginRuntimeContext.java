package org.hammer.audio.plugin.runtime;

/** Narrow runtime access shared by executable analysis plugins, independent of host internals. */
@FunctionalInterface
public interface PluginRuntimeContext {

  /**
   * Observe the active audio source and its blocks. Callbacks are serialized on a dedicated host
   * worker, never on capture or Swing threads. Delivery is bounded: an overloaded consumer may miss
   * blocks and must detect discontinuities from generation and frame indices. The caller owns the
   * returned subscription. Block timestamps mark arrival on the current host's monotonic clock,
   * including file replay; they are suitable for measuring queued delivery age.
   */
  PluginAudioSubscription subscribeAudio(PluginAudioListener listener);
}
