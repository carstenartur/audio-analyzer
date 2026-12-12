package org.hammer.audio.signalmodel;

import java.util.List;
import org.hammer.audio.plugin.AudioAnalyzerPlugin;
import org.hammer.audio.plugin.LiveAnalysisContribution;
import org.hammer.audio.plugin.PluginDescriptor;
import org.hammer.audio.plugin.runtime.PluginAnalysisSession;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;

/** Bundled, opt-in Regelsuche signal analysis with a host-owned live-audio lifecycle. */
public final class SignalModelPlugin implements AudioAnalyzerPlugin {
  private static final PluginDescriptor PLUGIN_INFORMATION =
      new PluginDescriptor(
          "signal-model",
          "Signalmodell mit Regelsuche",
          "1.0.0",
          "Formel, Rekonstruktion, Hörvergleich und experimentelle Doppler-Auswertung.",
          "docs/features/signal-model.md",
          true);

  @Override
  public PluginDescriptor descriptor() {
    return PLUGIN_INFORMATION;
  }

  @Override
  public List<LiveAnalysisContribution> liveAnalysisContributions() {
    return List.of(
        new LiveAnalysisContribution() {
          @Override
          public String id() {
            return "signal-model";
          }

          @Override
          public String title() {
            return "Signalmodell und Hörvergleich";
          }

          @Override
          public PluginAnalysisSession open(PluginRuntimeContext context) {
            return new SignalModelSession(context);
          }
        });
  }
}
