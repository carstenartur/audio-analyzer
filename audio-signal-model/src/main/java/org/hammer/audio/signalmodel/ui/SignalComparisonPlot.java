package org.hammer.audio.signalmodel.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.Locale;
import javax.swing.JPanel;
import org.hammer.audio.signalmodel.SignalModelSnapshot;

/**
 * Three aligned waveforms; residual magnification is explicitly labelled and affects drawing only.
 */
final class SignalComparisonPlot extends JPanel {

  private static final long serialVersionUID = 1L;
  private static final Color ORIGINAL = new Color(32, 99, 164);
  private static final Color MODEL = new Color(196, 91, 13);
  private static final Color RESIDUAL = new Color(126, 67, 153);
  private static final Color INK = new Color(44, 58, 77);
  private static final Color GRID = new Color(218, 225, 233);
  private static final int LEFT = 68;
  private static final int RIGHT = 24;
  private static final int BOTTOM = 34;

  private transient double[][] signals;
  private double sampleRate;
  private boolean magnifyResidual;

  private record PlotRow(double[] samples, String label, Color color, double scale) {
    // Paint parameters for one aligned waveform.
  }

  SignalComparisonPlot() {
    setName("signal-model-curves");
    setPreferredSize(new Dimension(900, 360));
    setMinimumSize(new Dimension(320, 220));
    setBackground(new Color(249, 251, 253));
    setForeground(INK);
  }

  void display(SignalModelSnapshot snapshot) {
    signals = new double[][] {snapshot.original(), snapshot.reconstructed(), snapshot.residual()};
    sampleRate = snapshot.sampleRate();
    repaint();
  }

  void clear() {
    signals = null;
    repaint();
  }

  void setMagnifyResidual(boolean magnify) {
    magnifyResidual = magnify;
    repaint();
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    super.paintComponent(graphics);
    Graphics2D canvas = (Graphics2D) graphics.create();
    try {
      canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      canvas.setColor(INK);
      if (signals == null) {
        canvas.drawString("Auf ein zusammenhängendes Analysefenster warten …", 24, 40);
        return;
      }
      int width = Math.max(1, getWidth() - LEFT - RIGHT);
      int rowHeight = Math.max(40, (getHeight() - BOTTOM) / 3);
      double scale =
          Math.max(0.01, Math.max(peak(signals[0]), Math.max(peak(signals[1]), peak(signals[2]))));
      paintRow(canvas, new PlotRow(signals[0], "Original", ORIGINAL, scale), 0, rowHeight, width);
      paintRow(
          canvas, new PlotRow(signals[1], "Modell", MODEL, scale), rowHeight, rowHeight, width);
      double residualScale = magnifyResidual ? Math.max(scale / 1000, peak(signals[2])) : scale;
      double magnification = scale / residualScale;
      String label =
          magnifyResidual
              ? String.format(Locale.GERMAN, "Differenz · × %.1f", magnification)
              : "Differenz";
      paintRow(
          canvas,
          new PlotRow(signals[2], label, RESIDUAL, residualScale),
          rowHeight * 2,
          rowHeight,
          width);
      paintTimeAxis(canvas, width, rowHeight * 3);
    } finally {
      canvas.dispose();
    }
  }

  private static void paintRow(Graphics2D canvas, PlotRow row, int top, int height, int width) {
    double[] samples = row.samples();
    double scale = row.scale();
    int center = top + 24 + Math.max(1, height - 32) / 2;
    int half = Math.max(1, (height - 38) / 2);
    canvas.setColor(INK);
    canvas.drawString(row.label(), LEFT, top + 16);
    canvas.setColor(GRID);
    canvas.drawLine(LEFT, center, LEFT + width, center);
    canvas.drawLine(LEFT, top + 24, LEFT, top + height - 6);
    canvas.drawLine(LEFT, top + height - 2, LEFT + width, top + height - 2);
    canvas.setColor(INK);
    canvas.drawString(String.format(Locale.GERMAN, "%.3g", scale), 8, center - half + 5);
    canvas.drawString("0", 48, center + 4);
    canvas.setColor(row.color());
    canvas.setStroke(new BasicStroke(1.1f));
    if (samples.length <= width) {
      Path2D path = new Path2D.Double();
      for (int i = 0; i < samples.length; i++) {
        double x = LEFT + i * (double) width / Math.max(1, samples.length - 1);
        double y = center - half * samples[i] / scale;
        if (i == 0) {
          path.moveTo(x, y);
        } else {
          path.lineTo(x, y);
        }
      }
      canvas.draw(path);
      return;
    }
    for (int pixel = 0; pixel < width; pixel++) {
      int start = pixel * samples.length / width;
      int end = Math.max(start + 1, (pixel + 1) * samples.length / width);
      double low = samples[start];
      double high = low;
      for (int i = start + 1; i < end; i++) {
        low = Math.min(low, samples[i]);
        high = Math.max(high, samples[i]);
      }
      canvas.drawLine(
          LEFT + pixel,
          center - (int) (half * low / scale),
          LEFT + pixel,
          center - (int) (half * high / scale));
    }
  }

  private void paintTimeAxis(Graphics2D canvas, int width, int top) {
    double milliseconds = 1000 * (signals[0].length - 1) / sampleRate;
    canvas.setColor(INK);
    canvas.drawString("0", LEFT, top + 16);
    canvas.drawString(
        String.format(Locale.GERMAN, "%.1f", milliseconds / 2), LEFT + width / 2 - 15, top + 16);
    canvas.drawString(
        String.format(Locale.GERMAN, "%.1f ms", milliseconds), LEFT + width - 58, top + 16);
    canvas.drawString(
        "Zeit im gemeinsamen Ausschnitt", LEFT + Math.max(0, width / 2 - 90), top + 31);
  }

  private static double peak(double[] samples) {
    double peak = 0;
    for (double sample : samples) {
      peak = Math.max(peak, Math.abs(sample));
    }
    return peak;
  }
}
