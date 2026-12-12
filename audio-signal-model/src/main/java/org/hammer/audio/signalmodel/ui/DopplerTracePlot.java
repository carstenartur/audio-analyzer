package org.hammer.audio.signalmodel.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.Locale;
import org.hammer.audio.signalmodel.doppler.DopplerPassByModel;
import org.hammer.audio.signalmodel.doppler.FrequencyObservation;

/** Measured frequency points and the conditional fit share one recording-time axis. */
final class DopplerTracePlot extends javax.swing.JPanel {
  private static final long serialVersionUID = 1L;
  private static final Color INK = new Color(50, 64, 82);
  private static final Color MEASURED = new Color(29, 104, 170);
  private static final Color MODEL = new Color(197, 107, 21);
  private static final Color RESIDUAL = new Color(132, 67, 151);
  private transient List<FrequencyObservation> observations = List.of();
  private transient DopplerPassByModel model;

  DopplerTracePlot() {
    setPreferredSize(new Dimension(900, 320));
    setMinimumSize(new Dimension(320, 220));
    setBackground(new Color(249, 251, 253));
    setName("doppler-trace-plot");
  }

  void display(List<FrequencyObservation> points, DopplerPassByModel fitted) {
    observations = List.copyOf(points);
    model = fitted;
    repaint();
  }

  @Override
  protected void paintComponent(Graphics graphics) {
    super.paintComponent(graphics);
    Graphics2D canvas = (Graphics2D) graphics.create();
    try {
      canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
      canvas.setColor(INK);
      if (observations.size() < 2) {
        canvas.drawString("Tonspur aufnehmen oder die PCM-Demo auswerten.", 22, 38);
        return;
      }
      paintData(canvas);
    } finally {
      canvas.dispose();
    }
  }

  private void paintData(Graphics2D canvas) {
    Rectangle upper =
        new Rectangle(
            76, 35, Math.max(1, getWidth() - 96), Math.max(70, (getHeight() - 110) * 2 / 3));
    Rectangle lower =
        new Rectangle(
            upper.x,
            upper.y + upper.height + 38,
            upper.width,
            Math.max(32, getHeight() - upper.y - upper.height - 78));
    double first = observations.getFirst().timeSeconds();
    double last = observations.getLast().timeSeconds();
    double minimum =
        observations.stream().mapToDouble(FrequencyObservation::frequencyHz).min().orElse(0);
    double maximum =
        observations.stream().mapToDouble(FrequencyObservation::frequencyHz).max().orElse(1);
    double padding = Math.max(1, (maximum - minimum) * 0.12);
    PlotScale frequencies = new PlotScale(upper, first, last, minimum - padding, maximum + padding);
    double errorBound = residualBound();
    PlotScale residuals = new PlotScale(lower, first, last, -errorBound, errorBound);
    drawGrid(canvas, frequencies, "Tonspur [Hz] · blau: Messung · orange: Modell");
    drawGrid(canvas, residuals, "Frequenzdifferenz [Hz]");
    drawObservations(canvas, frequencies, residuals);
    if (model != null) {
      drawModel(canvas, frequencies);
    } else {
      canvas.setColor(INK);
      canvas.drawString("Keine akzeptierte Modellkurve", lower.x + 8, lower.y + lower.height / 2);
    }
    drawTimeAxis(canvas, residuals);
  }

  private double residualBound() {
    double bound = 0.1;
    if (model != null) {
      for (FrequencyObservation point : observations) {
        bound =
            Math.max(
                bound,
                Math.abs(point.frequencyHz() - model.frequencyHz(point.timeSeconds())) * 1.15);
      }
    }
    return bound;
  }

  private static void drawGrid(Graphics2D canvas, PlotScale scale, String title) {
    Rectangle area = scale.area();
    canvas.setColor(INK);
    canvas.drawString(title, area.x, area.y - 12);
    for (int i = 0; i <= 2; i++) {
      double value = scale.minimum() + (scale.maximum() - scale.minimum()) * i / 2;
      int y = scale.y(value);
      canvas.setColor(new Color(218, 226, 234));
      canvas.drawLine(area.x, y, area.x + area.width, y);
      canvas.setColor(INK);
      canvas.drawString(String.format(Locale.GERMAN, "%7.1f", value), 7, y + 4);
    }
  }

  private void drawObservations(Graphics2D canvas, PlotScale frequencies, PlotScale residuals) {
    for (FrequencyObservation point : observations) {
      int x = frequencies.x(point.timeSeconds());
      canvas.setColor(MEASURED);
      canvas.fillOval(x - 2, frequencies.y(point.frequencyHz()) - 2, 4, 4);
      if (model != null) {
        double error = point.frequencyHz() - model.frequencyHz(point.timeSeconds());
        canvas.setColor(RESIDUAL);
        canvas.fillOval(x - 2, residuals.y(error) - 2, 4, 4);
      }
    }
  }

  private void drawModel(Graphics2D canvas, PlotScale scale) {
    Path2D line = new Path2D.Double();
    for (int i = 0; i <= scale.area().width; i++) {
      double time = scale.first() + (scale.last() - scale.first()) * i / scale.area().width;
      int y = scale.y(model.frequencyHz(time));
      if (i == 0) {
        line.moveTo(scale.area().x, y);
      } else {
        line.lineTo(scale.area().x + i, y);
      }
    }
    canvas.setColor(MODEL);
    canvas.setStroke(new BasicStroke(1.7f));
    canvas.draw(line);
  }

  private static void drawTimeAxis(Graphics2D canvas, PlotScale scale) {
    canvas.setColor(INK);
    for (int i = 0; i <= 4; i++) {
      double time = scale.first() + (scale.last() - scale.first()) * i / 4;
      canvas.drawString(
          String.format(Locale.GERMAN, "%.2f", time),
          scale.x(time) - 14,
          scale.area().y + scale.area().height + 17);
    }
    canvas.drawString(
        "Aufnahmezeit [s]",
        scale.area().x + scale.area().width / 2 - 46,
        scale.area().y + scale.area().height + 34);
  }

  private record PlotScale(
      Rectangle area, double first, double last, double minimum, double maximum) {
    private int x(double time) {
      return area.x + (int) Math.round((time - first) / (last - first) * area.width);
    }

    private int y(double value) {
      return area.y
          + area.height
          - (int) Math.round((value - minimum) / (maximum - minimum) * area.height);
    }
  }
}
