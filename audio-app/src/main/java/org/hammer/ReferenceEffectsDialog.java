package org.hammer;

import java.awt.Component;
import java.awt.GridLayout;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import org.hammer.audio.dsp.ReferenceEffects;

/** Local, paired dry/wet identification and independent replay. */
final class ReferenceEffectsDialog {
  private ReferenceEffectsDialog() {
    // Utility class.
  }

  static double[][] read(Path path) throws IOException {
    if (Files.size(path) > 16000000) throw new IOException("Use a short probe under 16 MB.");
    List<double[]> rows = new ArrayList<>();
    try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
      for (String line = reader.readLine(); line != null; line = reader.readLine()) {
        String[] parts = line.split(",", -1);
        if (parts.length != 4 || rows.size() >= 96000) {
          throw new IOException("Expected four columns and at most 96000 samples.");
        }
        double[] row = new double[4];
        for (int i = 0; i < 4; i++) row[i] = Double.parseDouble(parts[i]);
        rows.add(row);
      }
    }
    double[][] data = new double[4][rows.size()];
    for (int i = 0; i < rows.size(); i++) {
      for (int k = 0; k < 4; k++) data[k][i] = rows.get(i)[k];
    }
    return data;
  }

  static void open(Component parent) {
    JFileChooser chooser = new JFileChooser();
    chooser.setDialogTitle("CSV without header: dry, wet, validation dry, validation wet");
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return;
    String value = JOptionPane.showInputDialog(parent, "Sample rate (Hz)", "48000");
    if (value == null) return;
    final int rate;
    try {
      rate = Integer.parseInt(value.trim());
    } catch (NumberFormatException ex) {
      JOptionPane.showMessageDialog(parent, "Enter an integer sample rate in Hz.");
      return;
    }
    Path file = chooser.getSelectedFile().toPath();
    new SwingWorker<ReferenceEffects.Fit, Void>() {
      private double[][] data;

      @Override
      protected ReferenceEffects.Fit doInBackground() throws IOException {
        data = read(file);
        return ReferenceEffects.identify(data[0], data[1], data[2], data[3], rate);
      }

      @Override
      protected void done() {
        try {
          edit(parent, get(), data, rate);
        } catch (ExecutionException ex) {
          JOptionPane.showMessageDialog(
              parent, ex.getCause().getMessage(), "Invalid probe", JOptionPane.ERROR_MESSAGE);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
        }
      }
    }.execute();
  }

  private static void edit(Component parent, ReferenceEffects.Fit fit, double[][] data, int rate) {
    JPanel panel = new JPanel(new GridLayout(0, 2));
    ReferenceEffects.Settings s = fit.settings();
    JTextField bass = new JTextField(Double.toString(s.bass()));
    JTextField ratio = new JTextField(Double.toString(s.ratio()));
    JTextField drive = new JTextField(Double.toString(s.drive()));
    JTextField feedback = new JTextField(Double.toString(s.feedback()));
    panel.add(new JLabel("Bass gain (0.25–4)"));
    panel.add(bass);
    panel.add(new JLabel("Ratio (1–8)"));
    panel.add(ratio);
    panel.add(new JLabel("Drive (0–5)"));
    panel.add(drive);
    panel.add(new JLabel("Feedback (0–0.75)"));
    panel.add(feedback);
    panel.add(new JLabel("Bypass MSE"));
    panel.add(new JLabel(Double.toString(fit.bypassValidationMse())));
    JLabel score = new JLabel(Double.toString(fit.validationMse()));
    panel.add(new JLabel("Validation MSE"));
    panel.add(score);
    JButton replay = new JButton("Recalculate error");
    panel.add(replay);
    replay.addActionListener(
        event -> {
          try {
            ReferenceEffects.Settings settings =
                new ReferenceEffects.Settings(
                    Double.parseDouble(bass.getText()),
                    Double.parseDouble(ratio.getText()),
                    Double.parseDouble(drive.getText()),
                    Double.parseDouble(feedback.getText()));
            double[] predicted = settings.render(data[2], rate);
            double sum = 0;
            for (int i = 0; i < predicted.length; i++) {
              double delta = predicted[i] - data[3][i];
              sum += delta * delta;
            }
            score.setText(Double.toString(sum / predicted.length));
          } catch (IllegalArgumentException ex) {
            score.setText("Check ranges");
          }
        });
    JOptionPane.showMessageDialog(parent, panel, "Reference effects", JOptionPane.PLAIN_MESSAGE);
  }
}
