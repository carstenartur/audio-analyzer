package org.hammer.audio.pluginhost;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JComponent;
import org.hammer.audio.plugin.LiveAnalysisContribution;
import org.hammer.audio.plugin.runtime.PluginAnalysisSession;

/** Host-owned scope that releases a live view's resources even when its plugin fails. */
final class HostedAnalysisSession implements AutoCloseable {

  private static final Logger LOGGER = Logger.getLogger(HostedAnalysisSession.class.getName());

  private final DesktopPluginRuntimeContext context;
  private final PluginAnalysisSession pluginSession;
  private final JComponent viewComponent;
  private final AtomicBoolean closed = new AtomicBoolean(false);

  private HostedAnalysisSession(
      DesktopPluginRuntimeContext context,
      PluginAnalysisSession pluginSession,
      JComponent component) {
    this.context = context;
    this.pluginSession = pluginSession;
    this.viewComponent = component;
  }

  static HostedAnalysisSession open(LiveAnalysisContribution contribution) {
    DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext();
    PluginAnalysisSession session = null;
    try {
      session = Objects.requireNonNull(contribution.open(context), "analysis session");
      JComponent component = Objects.requireNonNull(session.component(), "analysis component");
      return new HostedAnalysisSession(context, session, component);
    } catch (RuntimeException exception) {
      if (session != null) {
        try {
          session.close();
        } catch (RuntimeException closeFailure) {
          exception.addSuppressed(closeFailure);
        }
      }
      context.close();
      throw exception;
    }
  }

  JComponent component() {
    return viewComponent;
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    try (context) {
      pluginSession.close();
    } catch (RuntimeException exception) {
      LOGGER.log(Level.WARNING, "Plugin analysis session failed while closing", exception);
    }
  }
}
