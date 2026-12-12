package org.hammer.audio.signalmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ServiceLoader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JComboBox;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import org.hammer.audio.plugin.AudioAnalyzerPlugin;
import org.hammer.audio.plugin.runtime.PluginAnalysisSession;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;
import org.hammer.audio.plugin.runtime.PluginAudioListener;
import org.hammer.audio.plugin.runtime.PluginAudioSourceState;
import org.hammer.audio.plugin.runtime.PluginAudioSubscription;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;
import org.junit.jupiter.api.Test;

class SignalModelPluginTest {
  @Test
  void serviceLoadedSessionAnalysesLiveAudioAndClearsItOnSourceStop() throws Exception {
    AudioAnalyzerPlugin plugin = registeredPlugin();
    FakeRuntime runtime = new FakeRuntime();
    AtomicReference<PluginAnalysisSession> session = new AtomicReference<>();
    CountDownLatch fitted = new CountDownLatch(1);
    CountDownLatch cleared = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          session.set(plugin.liveAnalysisContributions().getFirst().open(runtime));
          JTable parameters = (JTable) named(session.get().component(), "signal-model-parameters");
          parameters
              .getModel()
              .addTableModelListener(
                  event -> {
                    if (parameters.getRowCount() == 2) {
                      fitted.countDown();
                    } else if (fitted.getCount() == 0 && parameters.getRowCount() == 0) {
                      cleared.countDown();
                    }
                  });
        });
    try (PluginAnalysisSession view = session.get()) {
      assertNotNull(view.component());
      float[][] samples = new float[1][2048];
      for (int i = 0; i < samples[0].length; i++) {
        samples[0][i] = (float) (.6 * Math.cos(2 * Math.PI * 437.25 * i / 16000 + .4));
      }
      runtime.listener.get().onSourceChanged(new PluginAudioSourceState(1, true));
      runtime
          .listener
          .get()
          .onAudioBlock(new PluginAudioBlock(1, 16000, samples, 0, System.nanoTime()));
      assertTrue(
          fitted.await(10, TimeUnit.SECONDS), "real plugin binding must publish a fitted tone");
      runtime.listener.get().onSourceChanged(new PluginAudioSourceState(2, false));
      assertTrue(cleared.await(10, TimeUnit.SECONDS), "stopped source must clear the old formula");
    }
    session.get().close();
    assertEquals(1, runtime.closes.get(), "session cleanup is idempotent");
  }

  @Test
  void bundledTwoToneDemoRunsThroughTheRealSessionWithoutAudioHardware() throws Exception {
    FakeRuntime runtime = new FakeRuntime();
    AtomicReference<PluginAnalysisSession> session = new AtomicReference<>();
    CountDownLatch fitted = new CountDownLatch(1);
    SwingUtilities.invokeAndWait(
        () -> {
          session.set(registeredPlugin().liveAnalysisContributions().getFirst().open(runtime));
          JTable parameters = (JTable) named(session.get().component(), "signal-model-parameters");
          parameters
              .getModel()
              .addTableModelListener(
                  event -> {
                    if (parameters.getRowCount() == 3) {
                      fitted.countDown();
                    }
                  });
          ((JComboBox<?>) named(session.get().component(), "signal-model-source"))
              .setSelectedIndex(1);
        });
    try (PluginAnalysisSession view = session.get()) {
      assertNotNull(view.component());
      assertTrue(
          fitted.await(10, TimeUnit.SECONDS), "two-tone demo must reach the visible model table");
      SignalModelSessionScreenshots.captureIfRequested(view.component());
    }
    assertEquals(1, runtime.closes.get());
  }

  private static AudioAnalyzerPlugin registeredPlugin() {
    return ServiceLoader.load(AudioAnalyzerPlugin.class).stream()
        .map(ServiceLoader.Provider::get)
        .filter(plugin -> "signal-model".equals(plugin.descriptor().id()))
        .findFirst()
        .orElseThrow();
  }

  private static Component named(Component component, String name) {
    if (name.equals(component.getName())) {
      return component;
    }
    if (component instanceof Container container) {
      for (Component child : container.getComponents()) {
        Component found = named(child, name);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private static final class FakeRuntime implements PluginRuntimeContext {
    private final AtomicReference<PluginAudioListener> listener = new AtomicReference<>();
    private final AtomicInteger closes = new AtomicInteger();

    @Override
    public PluginAudioSubscription subscribeAudio(PluginAudioListener observed) {
      listener.set(observed);
      return new PluginAudioSubscription() {
        @Override
        public void close() {
          closes.incrementAndGet();
        }

        @Override
        public boolean isClosed() {
          return closes.get() > 0;
        }
      };
    }
  }
}
