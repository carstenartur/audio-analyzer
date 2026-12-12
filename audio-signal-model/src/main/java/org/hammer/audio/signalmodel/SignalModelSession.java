package org.hammer.audio.signalmodel;

import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import org.hammer.audio.plugin.runtime.PluginAnalysisSession;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;
import org.hammer.audio.plugin.runtime.PluginAudioListener;
import org.hammer.audio.plugin.runtime.PluginAudioSourceState;
import org.hammer.audio.plugin.runtime.PluginAudioSubscription;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;
import org.hammer.audio.signalmodel.ui.DopplerPanel;
import org.hammer.audio.signalmodel.ui.SignalModelPanel;

/** Owns one analysis binding, its optional deterministic demo and both comparison views. */
// This composition boundary wires the host lifecycle, numerical worker, demo source and controls.
@SuppressWarnings("PMD.CouplingBetweenObjects")
public final class SignalModelSession implements PluginAnalysisSession {
  private static final int DEMO_RATE = 16000;
  private static final int DEMO_BLOCK = 1024;
  private final SignalModelPanel panel = new SignalModelPanel();
  private final DopplerPanel doppler = new DopplerPanel();
  private final JComboBox<SourceChoice> sources = new JComboBox<>(SourceChoice.values());
  private final JComboBox<Integer> windows =
      new JComboBox<>(new Integer[] {1024, 2048, 4096, 8192});
  private final JSpinner components = new JSpinner(new SpinnerNumberModel(3, 1, 6, 1));
  private final JSpinner channel = new JSpinner(new SpinnerNumberModel(0, 0, 15, 1));
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicLong binding = new AtomicLong();
  private final ReentrantLock lifecycle = new ReentrantLock();
  private final ScheduledExecutorService demoWorker;
  private PluginAudioSubscription subscription;
  private StreamingSignalModel engine;
  private ScheduledFuture<?> demoTask;
  private volatile SourceChoice choice = SourceChoice.LIVE;
  private long demoFrame;
  private Random demoRandom = new Random(410);

  public SignalModelSession(PluginRuntimeContext context) {
    windows.setSelectedItem(2048);
    demoWorker =
        Executors.newSingleThreadScheduledExecutor(
            task -> {
              Thread thread = new Thread(task, "SignalModelDemo");
              thread.setDaemon(true);
              return thread;
            });
    panel.setControls(controls());
    panel.addCaseTab("Doppler-Vorbeifahrt", doppler);
    try {
      restart();
      subscription =
          Objects.requireNonNull(
              context.subscribeAudio(
                  new PluginAudioListener() {
                    @Override
                    public void onAudioBlock(PluginAudioBlock block) {
                      acceptLive(block);
                    }

                    @Override
                    public void onSourceChanged(PluginAudioSourceState state) {
                      liveState(state);
                    }
                  }),
              "audio subscription");
    } catch (RuntimeException exception) {
      close();
      throw new IllegalStateException("Cannot open the signal-model audio subscription", exception);
    }
    sources.setName("signal-model-source");
    windows.setName("signal-model-window");
    components.setName("signal-model-component-limit");
    channel.setName("signal-model-channel");
    sources.addActionListener(event -> restart());
    windows.addActionListener(event -> restart());
    components.addChangeListener(event -> restart());
    channel.addChangeListener(event -> restart());
  }

  private JComponent controls() {
    JPanel controls = new JPanel(new GridLayout(2, 1));
    JPanel sourceRow = new JPanel(new FlowLayout(FlowLayout.LEADING));
    sourceRow.add(new JLabel("Quelle:"));
    sourceRow.add(sources);
    sourceRow.add(new JLabel("Kanal (ab 0):"));
    sourceRow.add(channel);
    JPanel settingsRow = new JPanel(new FlowLayout(FlowLayout.LEADING));
    settingsRow.add(new JLabel("Fenster / Samples:"));
    settingsRow.add(windows);
    settingsRow.add(new JLabel("Max. Komponenten:"));
    settingsRow.add(components);
    settingsRow.add(new JLabel("Kopfhörer vermeiden Rückaufnahme des Hörvergleichs."));
    controls.add(sourceRow);
    controls.add(settingsRow);
    return controls;
  }

  private void restart() {
    lifecycle.lock();
    try {
      if (closed.get()) {
        return;
      }
      if (demoTask != null) {
        demoTask.cancel(false);
      }
      if (engine != null) {
        engine.close();
      }
      long currentBinding = binding.incrementAndGet();
      choice = (SourceChoice) sources.getSelectedItem();
      int window = (Integer) windows.getSelectedItem();
      SignalModelSettings settings =
          new SignalModelSettings(
              window,
              window / 2,
              (Integer) components.getValue(),
              40,
              7500,
              (Integer) channel.getValue());
      engine =
          new StreamingSignalModel(
              settings,
              snapshot -> publish(currentBinding, snapshot),
              message -> report(currentBinding, message));
      clear("Analyse gestartet – vollständiges Fenster wird gesammelt");
      if (choice == SourceChoice.LIVE) {
        panel.sourceStatus(
            "Aktuelle Audioquelle: Mikrofon, Demo oder Dateiwiedergabe im Hauptfenster starten.");
      } else {
        demoFrame = 0;
        demoRandom = new Random(410);
        demoTask = demoWorker.scheduleAtFixedRate(this::produceDemo, 0, 64, TimeUnit.MILLISECONDS);
      }

    } finally {
      lifecycle.unlock();
    }
  }

  private void acceptLive(PluginAudioBlock block) {
    lifecycle.lock();
    try {
      if (!closed.get() && choice == SourceChoice.LIVE) {
        engine.accept(block);
      }

    } finally {
      lifecycle.unlock();
    }
  }

  private void liveState(PluginAudioSourceState state) {
    lifecycle.lock();
    try {
      if (!closed.get() && choice == SourceChoice.LIVE) {
        String message =
            state.running()
                ? "Audioquelle gewechselt – neues Fenster wird gesammelt"
                : "Keine laufende Audioquelle – Aufnahme oder Wiedergabe im Hauptfenster starten";
        engine.reset(message);
        clear(message);
      }

    } finally {
      lifecycle.unlock();
    }
  }

  private void produceDemo() {
    lifecycle.lock();
    try {
      if (closed.get() || choice == SourceChoice.LIVE) {
        return;
      }
      float[][] samples = new float[1][DEMO_BLOCK];
      for (int i = 0; i < DEMO_BLOCK; i++) {
        double seconds = (demoFrame + i) / (double) DEMO_RATE;
        double value;
        if (choice == SourceChoice.NOISE) {
          value = .12 * demoRandom.nextGaussian();
        } else if (choice == SourceChoice.CHANGING_TONE) {
          double frequency = ((long) (seconds / 3) & 1) == 0 ? 440 : 550;
          value = .6 * Math.cos(2 * Math.PI * frequency * seconds + .3);
        } else {
          value =
              .03
                  + .56 * Math.cos(2 * Math.PI * 437.25 * seconds + .4)
                  + .18 * Math.cos(2 * Math.PI * 877.7 * seconds - .6);
        }
        samples[0][i] = (float) value;
      }
      engine.accept(
          new PluginAudioBlock(
              1_000_000 + binding.get(), DEMO_RATE, samples, demoFrame, System.nanoTime()));
      demoFrame += DEMO_BLOCK;

    } finally {
      lifecycle.unlock();
    }
  }

  private void publish(long currentBinding, SignalModelSnapshot snapshot) {
    if (!closed.get() && binding.get() == currentBinding) {
      panel.sourceStatus(
          choice == SourceChoice.LIVE
              ? choice.toString()
              : choice + " · synthetisches Audiosignal");
      panel.accept(snapshot);
      doppler.accept(snapshot);
    }
  }

  private void report(long currentBinding, String message) {
    if (!closed.get() && binding.get() == currentBinding) {
      clear(message);
    }
  }

  private void clear(String message) {
    panel.clear(message);
    doppler.clear(message);
  }

  @Override
  public JComponent component() {
    return panel;
  }

  @Override
  public void close() {
    lifecycle.lock();
    try {
      if (closed.compareAndSet(false, true)) {
        binding.incrementAndGet();
        try (PluginAudioSubscription ignoredSubscription = subscription) {
          if (demoTask != null) {
            demoTask.cancel(true);
          }
          demoWorker.shutdownNow();
          if (engine != null) {
            engine.close();
          }
          panel.close();
          doppler.close();
        }
      }

    } finally {
      lifecycle.unlock();
    }
  }

  private enum SourceChoice {
    LIVE("Aktuelle Audioquelle / Datei"),
    TWO_TONES("Demo: Zwei Töne"),
    CHANGING_TONE("Demo: Tonwechsel"),
    NOISE("Demo: Rauschen");

    private final String label;

    SourceChoice(String label) {
      this.label = label;
    }

    @Override
    public String toString() {
      return label;
    }
  }
}
