package org.hammer.audio.plugin.runtime;

import javax.swing.JComponent;

/** Resources and view of one live analysis; closing the view also closes this session. */
public interface PluginAnalysisSession extends AutoCloseable {

  /** The session's Swing view, read and rendered only on the Swing event thread. */
  JComponent component();

  /**
   * Stop subscriptions and request cancellation of owned work. This operation is idempotent and
   * must return promptly because the host may call it on the Swing event thread.
   */
  @Override
  void close();
}
