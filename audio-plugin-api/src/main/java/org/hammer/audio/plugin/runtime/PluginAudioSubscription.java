package org.hammer.audio.plugin.runtime;

/** Cancellable connection to the host's currently selected audio source. */
public interface PluginAudioSubscription extends AutoCloseable {

  /**
   * Unsubscribe and prevent further dispatch without waiting for plugin work. A callback already
   * dispatched by the host may still arrive or finish; listeners should guard their closed state.
   */
  @Override
  void close();

  /** Whether this subscription has been closed. */
  boolean isClosed();
}
