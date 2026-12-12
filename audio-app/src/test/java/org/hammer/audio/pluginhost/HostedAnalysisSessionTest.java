package org.hammer.audio.pluginhost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.hammer.audio.plugin.LiveAnalysisContribution;
import org.hammer.audio.plugin.runtime.PluginAnalysisSession;
import org.hammer.audio.plugin.runtime.PluginAudioSubscription;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;
import org.junit.jupiter.api.Test;

class HostedAnalysisSessionTest {

  @Test
  void closingViewStopsItsSubscriptionEvenWhenPluginCleanupFails() {
    AtomicReference<PluginAudioSubscription> subscription = new AtomicReference<>();
    AtomicInteger closeCalls = new AtomicInteger();
    HostedAnalysisSession hosted =
        HostedAnalysisSession.open(
            contribution(
                context -> {
                  subscription.set(context.subscribeAudio(block -> {}));
                  return new PluginAnalysisSession() {
                    @Override
                    public JComponent component() {
                      return new JPanel();
                    }

                    @Override
                    public void close() {
                      closeCalls.incrementAndGet();
                      throw new IllegalStateException("deliberate cleanup failure");
                    }
                  };
                }));
    hosted.close();
    hosted.close();
    assertEquals(1, closeCalls.get());
    assertTrue(subscription.get().isClosed());
  }

  @Test
  void factoryFailureClosesSubscriptionsCreatedBeforeFailure() {
    AtomicReference<PluginAudioSubscription> subscription = new AtomicReference<>();
    LiveAnalysisContribution failing =
        contribution(
            context -> {
              subscription.set(context.subscribeAudio(block -> {}));
              throw new IllegalArgumentException("deliberate factory failure");
            });
    assertThrows(IllegalArgumentException.class, () -> HostedAnalysisSession.open(failing));
    assertTrue(subscription.get().isClosed());
  }

  private static LiveAnalysisContribution contribution(
      Function<PluginRuntimeContext, PluginAnalysisSession> factory) {
    return new LiveAnalysisContribution() {
      @Override
      public String id() {
        return "test-analysis";
      }

      @Override
      public String title() {
        return "Test analysis";
      }

      @Override
      public PluginAnalysisSession open(PluginRuntimeContext context) {
        return factory.apply(context);
      }
    };
  }
}
