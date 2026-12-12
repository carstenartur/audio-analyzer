package org.hammer.audio.plugin;

import org.hammer.audio.plugin.runtime.PluginAnalysisSession;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;

/** An executable, lazily opened desktop analysis connected through the public host context. */
public interface LiveAnalysisContribution {

  /** Stable identifier within the plugin. */
  String id();

  /** User-visible title for the view. */
  String title();

  /**
   * Create a fresh session on the Swing event thread. Subscribe or start a bounded worker here;
   * actual signal analysis must run off the event thread. The host owns the returned session.
   */
  PluginAnalysisSession open(PluginRuntimeContext context);
}
