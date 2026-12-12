package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.hammer.audio.signalmodel.SignalFrame;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.ToneEstimate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class SignalModelPanelTest {

  @Test
  @Timeout(10)
  void rendersOffscreenAndSourceResetReleasesAFrozenComparison() throws Exception {
    AtomicReference<SignalModelPanel> reference = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> reference.set(new SignalModelPanel()));
    SignalModelPanel panel = reference.get();
    try {
      panel.accept(snapshot(1, "Erstes Fenster"));
      awaitEdt(() -> label(panel, "signal-model-status").getText().contains("Erstes Fenster"));
      SwingUtilities.invokeAndWait(
          () -> {
            JToggleButton freeze = (JToggleButton) find(panel, "signal-model-freeze");
            freeze.doClick();
            assertTrue(freeze.isSelected());
            panel.setSize(1000, 700);
            layout(panel);
            BufferedImage image = new BufferedImage(1000, 700, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            try {
              panel.printAll(graphics);
            } finally {
              graphics.dispose();
            }
            assertNotEquals(image.getRGB(0, 0), image.getRGB(200, 500));
            writeOptionalScreenshot(image, "signal-comparison.png");
          });
      panel.clear("Neue Quelle");
      awaitEdt(
          () ->
              label(panel, "signal-model-status")
                  .getText()
                  .contains("Auf ein neues Analysefenster"));
      SwingUtilities.invokeAndWait(
          () -> {
            JToggleButton freeze = (JToggleButton) find(panel, "signal-model-freeze");
            assertFalse(freeze.isSelected());
            assertFalse(freeze.isEnabled());
          });
      panel.accept(snapshot(2, "Zweites Fenster"));
      awaitEdt(() -> label(panel, "signal-model-status").getText().contains("Zweites Fenster"));
      SwingUtilities.invokeAndWait(
          () ->
              assertEquals(
                  "Status: Zweites Fenster", label(panel, "signal-model-status").getText()));
    } finally {
      panel.close();
    }
  }

  @Test
  @Timeout(30)
  void dopplerDemoAfterResetKeepsCancellationAndClearsItsListeningComparison() throws Exception {
    AtomicReference<DopplerPanel> reference = new AtomicReference<>();
    SwingUtilities.invokeAndWait(
        () -> {
          DopplerPanel panel = new DopplerPanel();
          reference.set(panel);
          JTextArea assumptions = (JTextArea) find(panel, "doppler-assumptions");
          assertTrue(assumptions.getText().contains("Konstanter Quellton"));
          assertTrue(assumptions.getText().contains("experimentell"));
          panel.clear("Vorherige Quelle beendet");
          ((JButton) find(panel, "doppler-demo")).doClick();
          assertTrue(((JButton) find(panel, "doppler-cancel")).isEnabled());
          assertFalse(((JButton) find(panel, "doppler-demo")).isEnabled());
        });
    DopplerPanel panel = reference.get();
    try {
      awaitEdt(
          () ->
              ((JTextArea) find(panel, "doppler-summary"))
                  .getText()
                  .contains("bedingte Modellschätzung"),
          20);
      SwingUtilities.invokeAndWait(
          () -> {
            assertTrue(((JButton) find(panel, "doppler-listen-model")).isEnabled());
            assertTrue(
                ((JTextArea) find(panel, "doppler-sensitivity"))
                    .getText()
                    .contains("kein Konfidenzintervall"));
            panel.setSize(1000, 570);
            layout(panel);
            BufferedImage image = new BufferedImage(1000, 570, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            try {
              panel.printAll(graphics);
            } finally {
              graphics.dispose();
            }
            writeOptionalScreenshot(image, "doppler-pcm-demo.png");
          });
      panel.clear("Neue Quelle");
      awaitEdt(
          () ->
              ((JTextArea) find(panel, "doppler-summary"))
                  .getText()
                  .contains("alte Tonspur verworfen"));
      SwingUtilities.invokeAndWait(
          () -> assertFalse(((JButton) find(panel, "doppler-listen-model")).isEnabled()));
    } finally {
      panel.close();
    }
  }

  private static void awaitEdt(BooleanSupplier condition) throws Exception {
    awaitEdt(condition, 3);
  }

  private static void awaitEdt(BooleanSupplier condition, long seconds) throws Exception {
    CountDownLatch ready = new CountDownLatch(1);
    AtomicReference<Timer> timer = new AtomicReference<>();
    SwingUtilities.invokeAndWait(
        () -> {
          Timer polling =
              new Timer(
                  20,
                  event -> {
                    if (condition.getAsBoolean()) {
                      ready.countDown();
                    }
                  });
          timer.set(polling);
          polling.start();
        });
    try {
      assertTrue(ready.await(seconds, TimeUnit.SECONDS), "Swing view did not receive its snapshot");
    } finally {
      SwingUtilities.invokeAndWait(() -> timer.get().stop());
    }
  }

  private static JLabel label(Container parent, String name) {
    return (JLabel) find(parent, name);
  }

  private static Component find(Container parent, String name) {
    for (Component component : parent.getComponents()) {
      if (name.equals(component.getName())) {
        return component;
      }
      if (component instanceof Container container) {
        Component found = find(container, name);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  private static void layout(Container parent) {
    parent.doLayout();
    for (Component component : parent.getComponents()) {
      if (component instanceof Container child) {
        layout(child);
      }
    }
  }

  private static void writeOptionalScreenshot(BufferedImage image, String fileName) {
    String directory = System.getProperty("signalModel.screenshotDir");
    if (directory != null && !directory.isBlank()) {
      try {
        Path target = Path.of(directory);
        Files.createDirectories(target);
        ImageIO.write(image, "png", target.resolve(fileName).toFile());
      } catch (IOException exception) {
        throw new IllegalStateException("Could not save the requested Swing screenshot", exception);
      }
    }
  }

  private static SignalModelSnapshot snapshot(long source, String status) {
    double[] original = new double[1024];
    double[] model = new double[1024];
    ToneEstimate tone = new ToneEstimate(1, 0.6, 437.2, 0.3);
    for (int i = 0; i < original.length; i++) {
      model[i] = tone.valueAt(i / 16_000.0);
      original[i] = model[i] + 0.025 * Math.sin(i * 0.73);
    }
    long now = System.nanoTime();
    return new SignalModelSnapshot(
        new SignalFrame(source, 0, 16_000, now, now),
        original,
        model,
        List.of(tone),
        0,
        status,
        Double.NaN);
  }
}
