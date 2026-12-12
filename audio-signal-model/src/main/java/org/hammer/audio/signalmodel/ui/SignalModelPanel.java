package org.hammer.audio.signalmodel.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.table.AbstractTableModel;
import org.hammer.audio.signalmodel.SignalModelSnapshot;

/** Live signal/model comparison with a stable symbolic formula and matched listening controls. */
@SuppressWarnings("PMD.CouplingBetweenObjects")
public final class SignalModelPanel extends JPanel implements AutoCloseable {

  private static final long serialVersionUID = 1L;
  private static final long FORMULA_INTERVAL_NANOS = 500_000_000L;
  private static final Color MUTED = new Color(90, 102, 117);

  private final transient AtomicReference<SignalModelSnapshot> latest = new AtomicReference<>();
  private final transient AtomicReference<String> sourceMessage =
      new AtomicReference<>("Quelle: wartet auf Audio");
  private final transient AtomicBoolean resetRequested = new AtomicBoolean();
  private final transient AtomicBoolean closed = new AtomicBoolean();
  private final transient StableFormulaPresenter presenter = new StableFormulaPresenter();
  private final transient ComparisonPlayback playback;
  private final transient LongSupplier clock;
  private final JTabbedPane tabs = new JTabbedPane();
  private final JPanel controlSlot = new JPanel(new BorderLayout());
  private final JLabel sourceLine = new JLabel("Quelle: wartet auf Audio");
  private final JLabel statusLine = new JLabel("Status: Noch kein Modell");
  private final JLabel errorLine = new JLabel("Fehler: noch keine Messwerte");
  private final JLabel predictionLine = new JLabel("Prüfung an neuen Daten: ausstehend");
  private final JLabel timeLine =
      new JLabel("Alle Kurven und Hörproben verwenden denselben Ausschnitt.");
  private final JLabel playbackLine =
      new JLabel("Original, Modell und Differenz verwenden dieselbe Lautstärke.");
  private final JTextArea formula = new JTextArea("x̂(τ) = …", 1, 60);
  private final ParameterTableModel parameterModel = new ParameterTableModel();
  private final SignalComparisonPlot plot = new SignalComparisonPlot();
  private final JToggleButton freeze = new JToggleButton("Ausschnitt fixieren");
  private final JCheckBox loop = new JCheckBox("Wiederholen", true);
  private final JSlider volume = new JSlider(0, 100, 25);
  private final JButton original = listenButton(ComparisonClip.Track.ORIGINAL);
  private final JButton model = listenButton(ComparisonClip.Track.MODEL);
  private final JButton residual = listenButton(ComparisonClip.Track.RESIDUAL);
  private final Timer refreshTimer = new Timer(100, event -> refreshView());
  private transient SignalModelSnapshot displayed;
  private boolean formulaUpdatePending;
  private long lastFormulaUpdate;
  private double formulaOriginSeconds;

  /** Creates an initially idle view. The host supplies data and optional experiment controls. */
  public SignalModelPanel() {
    this(new ComparisonPlayback(), System::nanoTime);
  }

  SignalModelPanel(ComparisonPlayback playback, LongSupplier clock) {
    super(new BorderLayout(8, 8));
    this.playback = Objects.requireNonNull(playback, "playback");
    this.clock = Objects.requireNonNull(clock, "clock");
    setName("signal-model-panel");
    setPreferredSize(new Dimension(1080, 780));
    setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
    add(controlSlot, BorderLayout.NORTH);
    JPanel comparison = new JPanel(new BorderLayout(6, 8));
    comparison.add(header(), BorderLayout.NORTH);
    comparison.add(plot, BorderLayout.CENTER);
    comparison.add(listeningControls(), BorderLayout.SOUTH);
    tabs.addTab("Signalvergleich", comparison);
    tabs.addChangeListener(event -> playback.stop());
    add(tabs, BorderLayout.CENTER);
    freeze.setName("signal-model-freeze");
    freeze.addActionListener(event -> changeFreeze());
    setListeningEnabled(false);
    refreshTimer.start();
  }

  /** Accepts a snapshot from any analysis thread; the EDT renders only the latest result. */
  public void accept(SignalModelSnapshot snapshot) {
    Objects.requireNonNull(snapshot, "snapshot");
    if (!closed.get()) {
      latest.set(snapshot);
    }
  }

  /** Updates the source description from any thread without touching Swing components. */
  public void sourceStatus(String message) {
    sourceMessage.set(Objects.requireNonNull(message, "message"));
  }

  /** Clears a previous source or run, including any frozen comparison. */
  public void clear(String message) {
    sourceStatus(message);
    latest.set(null);
    resetRequested.set(true);
    playback.stop();
  }

  /** Installs source, channel or deterministic-demo controls supplied by the session. */
  public void setControls(JComponent controls) {
    Objects.requireNonNull(controls, "controls");
    onEdt(
        () -> {
          controlSlot.removeAll();
          controlSlot.add(controls, BorderLayout.CENTER);
          controlSlot.revalidate();
          controlSlot.repaint();
        });
  }

  /** Adds an independent use-case view, for example the conditional Doppler demonstration. */
  public void addCaseTab(String title, JComponent component) {
    Objects.requireNonNull(title, "title");
    Objects.requireNonNull(component, "component");
    onEdt(() -> tabs.addTab(title, component));
  }

  private JComponent header() {
    JPanel header = new JPanel();
    header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
    sourceLine.setForeground(MUTED);
    sourceLine.setAlignmentX(LEFT_ALIGNMENT);
    header.add(sourceLine);
    formula.setName("signal-model-formula");
    formula.setEditable(false);
    formula.setFocusable(true);
    formula.setLineWrap(true);
    formula.setWrapStyleWord(true);
    formula.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 18));
    formula.setBackground(getBackground());
    formula.setBorder(BorderFactory.createEmptyBorder(8, 2, 3, 2));
    formula.setAlignmentX(LEFT_ALIGNMENT);
    header.add(formula);
    JTable parameters = new JTable(parameterModel);
    parameters.setName("signal-model-parameters");
    parameters.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
    parameters.setRowHeight(23);
    parameters.setFillsViewportHeight(true);
    parameters.setAutoCreateRowSorter(false);
    JScrollPane parameterScroll = new JScrollPane(parameters);
    parameterScroll.setColumnHeaderView(parameters.getTableHeader());
    parameterScroll.setPreferredSize(new Dimension(450, 118));
    JPanel parametersAndQuality = new JPanel(new GridLayout(1, 2, 12, 0));
    parametersAndQuality.add(parameterScroll);
    JPanel quality = new JPanel();
    quality.setLayout(new BoxLayout(quality, BoxLayout.Y_AXIS));
    statusLine.setName("signal-model-status");
    errorLine.setName("signal-model-error");
    errorLine.setToolTipText(
        "Relativer RMS-Fehler = RMS der Differenz / RMS des Originals. Alle Werte beziehen sich auf"
            + " dasselbe Fenster.");
    predictionLine.setName("signal-model-prediction");
    timeLine.setName("signal-model-time");
    quality.add(statusLine);
    quality.add(errorLine);
    quality.add(predictionLine);
    parametersAndQuality.add(quality);
    parametersAndQuality.setMaximumSize(new Dimension(Integer.MAX_VALUE, 118));
    parametersAndQuality.setAlignmentX(LEFT_ALIGNMENT);
    header.add(parametersAndQuality);
    JLabel explanation =
        new JLabel(
            "Stabile Anteil-IDs · gerundete Werte, höchstens 2×/s · Berechnung unverändert · Phase"
                + " am festen Zeitursprung τ = 0");
    explanation.setForeground(MUTED);
    explanation.setBorder(BorderFactory.createEmptyBorder(3, 0, 5, 0));
    explanation.setAlignmentX(LEFT_ALIGNMENT);
    header.add(explanation);
    timeLine.setAlignmentX(LEFT_ALIGNMENT);
    header.add(timeLine);
    return header;
  }

  private JComponent listeningControls() {
    JPanel controls = new JPanel(new BorderLayout());
    controls.setBorder(BorderFactory.createTitledBorder("Hörvergleich desselben Ausschnitts"));
    JPanel viewControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
    viewControls.add(freeze);
    JCheckBox enlarge = new JCheckBox("Differenzkurve vergrößern");
    enlarge.addActionListener(event -> plot.setMagnifyResidual(enlarge.isSelected()));
    viewControls.add(enlarge);
    JLabel hint = new JLabel("Abhören fixiert den aktuellen Ausschnitt.");
    hint.setForeground(MUTED);
    viewControls.add(hint);
    controls.add(viewControls, BorderLayout.NORTH);
    JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 7, 3));
    buttons.add(original);
    buttons.add(model);
    buttons.add(residual);
    JButton stop = new JButton("Stopp");
    stop.setName("signal-model-playback-stop");
    stop.addActionListener(event -> playback.stop());
    buttons.add(stop);
    buttons.add(loop);
    buttons.add(new JLabel("Gemeinsame Lautstärke"));
    volume.setPreferredSize(new Dimension(120, 25));
    volume.setToolTipText(
        "Die Lautstärke gilt gleich für alle drei Hörproben. Änderungen stoppen die laufende"
            + " Wiedergabe.");
    volume.addChangeListener(event -> playback.stop());
    buttons.add(volume);
    loop.addActionListener(event -> playback.stop());
    controls.add(buttons, BorderLayout.CENTER);
    playbackLine.setForeground(MUTED);
    playbackLine.setBorder(BorderFactory.createEmptyBorder(2, 8, 3, 8));
    controls.add(playbackLine, BorderLayout.SOUTH);
    return controls;
  }

  private JButton listenButton(ComparisonClip.Track track) {
    JButton button = new JButton(track.label());
    button.setName("signal-model-listen-" + track.name().toLowerCase(Locale.ROOT));
    button.addActionListener(event -> listen(track));
    return button;
  }

  private void listen(ComparisonClip.Track track) {
    if (displayed == null) {
      return;
    }
    freeze.setSelected(true);
    changeFreeze();
    SignalModelSnapshot selected = displayed;
    double selectedVolume = volume.getValue() / 100.0;
    playback.play(
        () ->
            new ComparisonClip(
                selected.sampleRate(),
                selected.original(),
                selected.reconstructed(),
                selected.residual()),
        track,
        selectedVolume,
        loop.isSelected());
  }

  private void changeFreeze() {
    playback.stop();
    freeze.setText(freeze.isSelected() ? "Live fortsetzen" : "Ausschnitt fixieren");
    if (displayed != null) {
      renderFormula(displayed);
    }
  }

  private void refreshView() {
    if (closed.get()) {
      return;
    }
    sourceLine.setText(sourceMessage.get());
    if (resetRequested.getAndSet(false)) {
      clearView();
    }
    SignalModelSnapshot current = latest.get();
    if (!freeze.isSelected() && current != null && !current.equals(displayed)) {
      displayed = current;
      plot.display(current);
      renderMetrics(current);
      formulaUpdatePending = true;
      setListeningEnabled(true);
    }
    if (displayed != null) {
      if (formulaUpdatePending
          && (lastFormulaUpdate == 0
              || clock.getAsLong() - lastFormulaUpdate >= FORMULA_INTERVAL_NANOS)) {
        renderFormula(displayed);
      }
      double ageMillis =
          Math.max(0, (clock.getAsLong() - displayed.capturedAtNanos()) / 1_000_000.0);
      double start = displayed.firstFrameIndex() / displayed.sampleRate();
      double duration = displayed.sampleCount() / displayed.sampleRate();
      timeLine.setText(
          String.format(
              Locale.GERMAN,
              "%s · τ = t − %.3f s · Fensterstart %.3f s · Dauer %.1f ms · Messdatenalter %.0f ms",
              freeze.isSelected() ? "Fixierter Ausschnitt" : "Live",
              formulaOriginSeconds,
              start,
              duration * 1000,
              ageMillis));
    }
    playbackLine.setText(
        playback.status() + " · gemeinsame Pegelskalierung · kurze, identische Randblenden");
  }

  private void renderMetrics(SignalModelSnapshot snapshot) {
    statusLine.setText("Status: " + snapshot.status());
    errorLine.setText(
        String.format(
            Locale.GERMAN,
            "<html>Signal-RMS %.5f · Differenz-RMS %.5f<br>Relativer RMS-Fehler: %.2f %%</html>",
            snapshot.signalRms(),
            snapshot.residualRms(),
            snapshot.relativeError() * 100));
    predictionLine.setText(
        Double.isFinite(snapshot.predictionError())
            ? String.format(
                Locale.GERMAN,
                "<html>Prüfung an neuen, zuvor unbenutzten Daten:<br>Relativer RMS-Fehler: %.2f"
                    + " %%</html>",
                snapshot.predictionError() * 100)
            : "<html>Prüfung an neuen, zuvor unbenutzten Daten:<br>noch ausstehend</html>");
  }

  private void renderFormula(SignalModelSnapshot snapshot) {
    StableFormulaPresenter.Presentation presentation = presenter.present(snapshot);
    formula.setRows(snapshot.tones().size() > 2 ? 2 : 1);
    formula.setText(presentation.formula());
    parameterModel.setRows(presentation.rows());
    formulaOriginSeconds = presentation.originSeconds();
    lastFormulaUpdate = clock.getAsLong();
    formulaUpdatePending = false;
  }

  private void clearView() {
    playback.stop();
    displayed = null;
    formulaUpdatePending = false;
    freeze.setSelected(false);
    freeze.setText("Ausschnitt fixieren");
    presenter.reset();
    lastFormulaUpdate = 0;
    formula.setText("x̂(τ) = …");
    formula.setRows(1);
    parameterModel.setRows(List.of());
    statusLine.setText("Status: Auf ein neues Analysefenster warten");
    errorLine.setText("Fehler: noch keine Messwerte");
    predictionLine.setText("Prüfung an neuen Daten: ausstehend");
    timeLine.setText("Alle Kurven und Hörproben verwenden denselben Ausschnitt.");
    plot.clear();
    setListeningEnabled(false);
  }

  private void setListeningEnabled(boolean enabled) {
    original.setEnabled(enabled);
    model.setEnabled(enabled);
    residual.setEnabled(enabled);
    freeze.setEnabled(enabled);
  }

  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      playback.close();
      latest.set(null);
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

  private static final class ParameterTableModel extends AbstractTableModel {
    private static final long serialVersionUID = 1L;
    private static final String[] COLUMNS = {"Anteil", "Amplitude", "Frequenz [Hz]", "Phase [rad]"};
    private transient List<StableFormulaPresenter.ParameterRow> rows = List.of();

    private void setRows(List<StableFormulaPresenter.ParameterRow> values) {
      rows = List.copyOf(values);
      fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
      return rows.size();
    }

    @Override
    public int getColumnCount() {
      return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
      return COLUMNS[column];
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
      StableFormulaPresenter.ParameterRow row = rows.get(rowIndex);
      return switch (columnIndex) {
        case 0 -> row.component();
        case 1 -> row.amplitude();
        case 2 -> row.frequency();
        case 3 -> row.phase();
        default -> throw new IndexOutOfBoundsException("Unknown parameter column");
      };
    }
  }
}
