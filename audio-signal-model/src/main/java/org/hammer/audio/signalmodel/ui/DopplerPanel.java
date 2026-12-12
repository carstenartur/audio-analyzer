package org.hammer.audio.signalmodel.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.HierarchyEvent;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextArea;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.doppler.DopplerAudioExperiment;
import org.hammer.audio.signalmodel.doppler.DopplerSpeedEstimator;
import org.hammer.audio.signalmodel.doppler.FrequencyObservation;

/** An explicitly conditional single-microphone Doppler experiment with a PCM demonstration. */
@SuppressWarnings("PMD.CouplingBetweenObjects")
public final class DopplerPanel extends JPanel implements AutoCloseable {
  private static final long serialVersionUID = 1L;
  private static final Color MUTED = new Color(90, 102, 117);
  private final transient DopplerObservationCollector collector = new DopplerObservationCollector();
  private final transient ExecutorService worker =
      Executors.newSingleThreadExecutor(
          action -> {
            Thread thread = new Thread(action, "DopplerExperiment");
            thread.setDaemon(true);
            return thread;
          });
  private final transient AtomicReference<Future<?>> work = new AtomicReference<>();
  private final transient AtomicLong operation = new AtomicLong();
  private final transient AtomicBoolean closed = new AtomicBoolean();
  private final transient AtomicReference<String> clearRequested = new AtomicReference<>();
  private final transient ComparisonPlayback playback = new ComparisonPlayback();
  private final DopplerTracePlot plot = new DopplerTracePlot();
  private final JLabel collectionLine =
      new JLabel("Aufnahme starten oder die synthetische PCM-Demo auswerten.");
  private final JTextArea summary = note("Noch keine Geschwindigkeitsschätzung", 2);
  private final JTextArea parameters =
      note("Ein einzelnes Mikrofon benötigt einen zeitlich konstanten Quellton.", 3);
  private final JTextArea quality =
      note("Frequenzfehler und zeitliche Abdeckung werden nach der Auswertung angezeigt.", 3);
  private final JTextArea sensitivity =
      note("Sensitivitätsbereich aus Zeitblock-Auslassung; kein Konfidenzintervall.", 3);
  private final JLabel audioQuality =
      new JLabel("Die PCM-Demo ermöglicht zusätzlich einen Hörvergleich des gesamten Durchgangs.");
  private final JLabel playbackLine = new JLabel("Keine Wiedergabe");
  private final JTextArea formula = note("f(t) = …", 4);
  private final JSpinner soundSpeed =
      new JSpinner(new SpinnerNumberModel(343.0, 300.0, 380.0, 0.5));
  private final JButton start = new JButton("Live-Aufnahme starten");
  private final JButton stop = new JButton("Aufnahme beenden");
  private final JButton evaluate = new JButton("Tonspur auswerten");
  private final JButton demo = new JButton("PCM-Demo: Vorbeifahrt");
  private final JButton cancel = new JButton("Abbrechen");
  private final JButton original = listenButton(ComparisonClip.Track.ORIGINAL);
  private final JButton model = listenButton(ComparisonClip.Track.MODEL);
  private final JButton residual = listenButton(ComparisonClip.Track.RESIDUAL);
  private final JSlider volume = new JSlider(0, 100, 25);
  private final Timer refreshTimer = new Timer(200, event -> refresh());
  private transient ComparisonClip clip;
  private boolean busy;
  private boolean haveResult;
  private int plottedPoints = -1;

  /** Creates an idle experiment. Live snapshots can be supplied from any analysis thread. */
  public DopplerPanel() {
    super(new BorderLayout(6, 8));
    setName("doppler-panel");
    setBorder(BorderFactory.createEmptyBorder(10, 10, 8, 10));
    add(header(), BorderLayout.NORTH);
    JPanel comparison = new JPanel(new GridLayout(1, 2, 12, 0));
    comparison.add(plot);
    comparison.add(results());
    add(comparison, BorderLayout.CENTER);
    add(listeningControls(), BorderLayout.SOUTH);
    start.addActionListener(event -> startCollection());
    stop.addActionListener(event -> collector.stop());
    evaluate.addActionListener(event -> fitCollection());
    demo.addActionListener(event -> runDemo());
    cancel.addActionListener(event -> cancelOperation());
    soundSpeed.addChangeListener(
        event -> {
          if (haveResult && !busy) {
            resetResult("Schallgeschwindigkeit geändert. Tonspur erneut auswerten.");
          }
        });
    addHierarchyListener(
        event -> {
          if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
            playback.stop();
          }
        });
    setAudioEnabled(false);
    refreshTimer.start();
    refresh();
  }

  /** Retains only a suitable, continuous ridge of the initially selected stable tone ID. */
  public void accept(SignalModelSnapshot snapshot) {
    Objects.requireNonNull(snapshot, "snapshot");
    if (!closed.get()) {
      collector.accept(snapshot);
    }
  }

  /** Invalidates a recording when the host changes source or resets its analysis clock. */
  public void clear(String message) {
    Objects.requireNonNull(message, "message");
    collector.reset(message + " · Doppler-Aufnahme zurückgesetzt.");
    clearRequested.set(message);
    cancelWork();
    playback.stop();
  }

  private JComponent header() {
    JPanel header = new JPanel();
    header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
    JTextArea assumptions =
        new JTextArea(
            "Konstanter Quellton, geradlinige Fahrt, konstante Geschwindigkeit; experimentell.\n"
                + "Motor-Drehzahländerungen können Doppler nachahmen. Annäherung und Entfernung"
                + " vollständig erfassen.\n"
                + "Die Schätzung ist durch Modellannahmen bedingt; keine validierte"
                + " Geschwindigkeitsmessung.",
            3,
            70);
    assumptions.setName("doppler-assumptions");
    assumptions.setEditable(false);
    assumptions.setLineWrap(true);
    assumptions.setWrapStyleWord(true);
    assumptions.setBackground(new Color(255, 246, 222));
    assumptions.setBorder(BorderFactory.createEmptyBorder(7, 9, 7, 9));
    assumptions.setAlignmentX(LEFT_ALIGNMENT);
    header.add(assumptions);
    JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
    start.setName("doppler-record-start");
    evaluate.setName("doppler-evaluate");
    demo.setName("doppler-demo");
    cancel.setName("doppler-cancel");
    controls.add(start);
    controls.add(stop);
    controls.add(evaluate);
    controls.add(demo);
    controls.add(cancel);
    controls.setAlignmentX(LEFT_ALIGNMENT);
    header.add(controls);
    JPanel propagation = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
    propagation.add(new JLabel("Schallgeschwindigkeit für Live-Daten [m/s]"));
    soundSpeed.setPreferredSize(new Dimension(80, 25));
    propagation.add(soundSpeed);
    propagation.add(
        new JLabel("Demo: 72 km/h, 5 m, 500 Hz, c = 343 m/s; nur PCM wird ausgewertet."));
    propagation.setAlignmentX(LEFT_ALIGNMENT);
    header.add(propagation);
    collectionLine.setForeground(MUTED);
    collectionLine.setAlignmentX(LEFT_ALIGNMENT);
    header.add(collectionLine);
    return header;
  }

  private JComponent results() {
    JPanel details = new JPanel();
    details.setLayout(new BoxLayout(details, BoxLayout.Y_AXIS));
    summary.setName("doppler-summary");
    summary.setFont(summary.getFont().deriveFont(Font.BOLD, 21f));
    summary.setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 0));
    parameters.setName("doppler-parameters");
    quality.setName("doppler-quality");
    sensitivity.setName("doppler-sensitivity");
    formula.setName("doppler-formula");
    formula.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
    formula.setBorder(BorderFactory.createEmptyBorder(5, 0, 2, 0));
    for (JTextArea value : List.of(summary, parameters, quality, sensitivity, formula)) {
      value.setMaximumSize(new Dimension(Integer.MAX_VALUE, value.getPreferredSize().height));
      details.add(value);
    }
    return details;
  }

  private static JTextArea note(String text, int rows) {
    JTextArea value = new JTextArea(text, rows, 30);
    value.setEditable(false);
    value.setLineWrap(true);
    value.setWrapStyleWord(true);
    value.setOpaque(false);
    value.setFont(UIManager.getFont("Label.font"));
    value.setAlignmentX(LEFT_ALIGNMENT);
    return value;
  }

  private JComponent listeningControls() {
    JPanel controls = new JPanel(new BorderLayout(3, 3));
    controls.setBorder(
        BorderFactory.createTitledBorder("Hörvergleich der synthetischen PCM-Demo · 4 Sekunden"));
    controls.add(audioQuality, BorderLayout.NORTH);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 7, 2));
    buttons.add(original);
    buttons.add(model);
    buttons.add(residual);
    JButton audioStop = new JButton("Stopp");
    audioStop.addActionListener(event -> playback.stop());
    buttons.add(audioStop);
    buttons.add(new JLabel("Gemeinsame Lautstärke"));
    volume.setPreferredSize(new Dimension(120, 25));
    volume.addChangeListener(event -> playback.stop());
    buttons.add(volume);
    controls.add(buttons, BorderLayout.CENTER);
    playbackLine.setForeground(MUTED);
    controls.add(playbackLine, BorderLayout.SOUTH);
    return controls;
  }

  private JButton listenButton(ComparisonClip.Track track) {
    JButton button = new JButton(track.label());
    button.setName("doppler-listen-" + track.name().toLowerCase(Locale.ROOT));
    button.addActionListener(
        event -> {
          if (clip != null) {
            playback.play(clip, track, volume.getValue() / 100.0, false);
          }
        });
    return button;
  }

  private void startCollection() {
    cancelWork();
    busy = false;
    collector.start();
    resetResult("Live-Aufnahme läuft. Geeigneten konstanten Ton verfolgen.");
    refresh();
  }

  private void fitCollection() {
    collector.stop();
    DopplerObservationCollector.State state = collector.state();
    List<FrequencyObservation> points = state.observations();
    DopplerSpeedEstimator.Options defaults = DopplerSpeedEstimator.Options.defaults();
    DopplerSpeedEstimator.Options options =
        new DopplerSpeedEstimator.Options(
            ((Number) soundSpeed.getValue()).doubleValue(), defaults.minimumSpeedMetresPerSecond(),
            defaults.maximumSpeedMetresPerSecond(), defaults.maximumRmsErrorHz(),
            defaults.minimumCoverageWidths(), defaults.maximumRelativeSensitivity());
    beginWork(
        () ->
            new ExperimentView(
                points,
                new DopplerSpeedEstimator().estimate(points, options),
                null,
                Double.NaN,
                state.rejected(),
                false));
  }

  private void runDemo() {
    collector.reset("Synthetische Vorbeifahrt: Tonspur wird aus PCM-Fenstern ermittelt.");
    beginWork(
        () -> {
          DopplerAudioExperiment.Result result = new DopplerAudioExperiment().syntheticDemo();
          ComparisonClip audio =
              result
                  .reconstruction()
                  .map(
                      reconstruction ->
                          new ComparisonClip(
                              result.sampleRateHz(),
                              result.original(),
                              reconstruction.model(),
                              reconstruction.residual()))
                  .orElse(null);
          double error =
              result
                  .reconstruction()
                  .map(DopplerAudioExperiment.Reconstruction::relativeError)
                  .orElse(Double.NaN);
          return new ExperimentView(
              result.observations(),
              result.estimate(),
              audio,
              error,
              result.rejectedWindows(),
              true);
        });
  }

  private void beginWork(Supplier<ExperimentView> analysis) {
    // Apply an earlier source reset before this explicit new operation sets its busy state.
    refresh();
    cancelWork();
    long token = operation.get();
    busy = true;
    resetResult("Auswertung läuft …");
    refresh();
    try {
      work.set(worker.submit(() -> executeAnalysis(analysis, token)));
    } catch (RejectedExecutionException exception) {
      if (!closed.get()) {
        busy = false;
        summary.setText("Auswertung konnte nicht gestartet werden.");
      }
    }
  }

  private void executeAnalysis(Supplier<ExperimentView> analysis, long token) {
    try {
      ExperimentView result = analysis.get();
      onEdt(
          () -> {
            if (!closed.get() && token == operation.get()) {
              busy = false;
              display(result);
              refresh();
            }
          });
    } catch (RuntimeException exception) {
      onEdt(
          () -> {
            if (!closed.get() && token == operation.get()) {
              busy = false;
              resetResult("Auswertung fehlgeschlagen: " + exception.getMessage());
              refresh();
            }
          });
    }
  }

  private void display(ExperimentView view) {
    haveResult = true;
    DopplerResultPresenter.ResultText text = DopplerResultPresenter.present(view.result());
    summary.setText(text.summary());
    parameters.setText(text.parameters());
    quality.setText(text.quality());
    sensitivity.setText(text.sensitivity());
    formula.setText(text.formula());
    plot.display(view.points(), view.result().model().orElse(null));
    collectionLine.setText(
        (view.pcmDemo() ? "PCM-Demo ausgewertet" : "Live-Tonspur ausgewertet")
            + " · "
            + view.points().size()
            + " Messpunkte · "
            + view.rejectedWindows()
            + " Fenster ausgelassen");
    clip = view.clip();
    if (clip != null) {
      audioQuality.setText(
          String.format(
              Locale.GERMAN,
              "Gesamtes PCM: relativer RMS-Fehler %.2f %% · %d Fenster ausgelassen · gleiche"
                  + " Pegelskalierung aller Hörproben",
              view.waveformError() * 100,
              view.rejectedWindows()));
    } else if (view.pcmDemo()) {
      audioQuality.setText(
          "Kein akzeptiertes Dopplermodell; kein synthetischer Hörvergleich verfügbar.");
    } else {
      audioQuality.setText(
          "Live-Tonspur: kein vollständiger PCM-Mitschnitt gespeichert; Hörvergleich im"
              + " Signalvergleich-Reiter.");
    }
    setAudioEnabled(clip != null);
  }

  private void resetResult(String message) {
    playback.stop();
    clip = null;
    haveResult = false;
    plottedPoints = -1;
    summary.setText(message);
    parameters.setText(
        "Eine Geschwindigkeit wird nur bei ausreichender Modellgüte und zeitlicher Abdeckung"
            + " angezeigt.");
    quality.setText("Frequenzfehler: noch keine abgeschlossene Auswertung");
    sensitivity.setText("Zeitblock-Auslassung: noch keine abgeschlossene Auswertung");
    formula.setText("f(t) = …");
    plot.display(List.of(), null);
    audioQuality.setText("Die PCM-Demo ermöglicht einen Hörvergleich des gesamten Durchgangs.");
    setAudioEnabled(false);
  }

  private void refresh() {
    if (closed.get()) {
      return;
    }
    String reset = clearRequested.getAndSet(null);
    if (reset != null) {
      busy = false;
      resetResult(reset + " · alte Tonspur verworfen.");
    }
    DopplerObservationCollector.State state = collector.state();
    if (!haveResult) {
      collectionLine.setText(
          state.message()
              + " · "
              + state.observations().size()
              + " Punkte · "
              + state.rejected()
              + " ausgelassen");
    }
    if (!haveResult && !busy && plottedPoints != state.observations().size()) {
      plot.display(state.observations(), null);
      plottedPoints = state.observations().size();
    }
    start.setEnabled(!busy && !state.collecting());
    stop.setEnabled(state.collecting());
    evaluate.setEnabled(!busy && !state.invalid() && state.observations().size() >= 24);
    demo.setEnabled(!busy && !state.collecting());
    cancel.setEnabled(busy);
    soundSpeed.setEnabled(!busy);
    playbackLine.setText(
        playback.status() + " · identische Randblenden · keine getrennte Normalisierung");
  }

  private void setAudioEnabled(boolean enabled) {
    original.setEnabled(enabled);
    model.setEnabled(enabled);
    residual.setEnabled(enabled);
  }

  private void cancelOperation() {
    cancelWork();
    busy = false;
    resetResult("Auswertung abgebrochen.");
    refresh();
  }

  private void cancelWork() {
    operation.incrementAndGet();
    Future<?> previous = work.getAndSet(null);
    if (previous != null) {
      previous.cancel(true);
    }
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      cancelWork();
      worker.shutdownNow();
      playback.close();
      collector.stop();
      onEdt(refreshTimer::stop);
    }
  }

  private static void onEdt(Runnable action) {
    if (SwingUtilities.isEventDispatchThread()) {
      action.run();
    } else {
      SwingUtilities.invokeLater(action);
    }
  }

  private record ExperimentView(
      List<FrequencyObservation> points,
      DopplerSpeedEstimator.Result result,
      ComparisonClip clip,
      double waveformError,
      int rejectedWindows,
      boolean pcmDemo) {
    private ExperimentView {
      points = List.copyOf(points);
    }
  }
}
