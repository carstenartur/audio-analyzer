package org.hammer.audio.signalmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JToggleButton;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/** Optional documentation captures from the session already opened by the integration test. */
final class SignalModelSessionScreenshots {
  private static final int WIDTH = 1000;
  private static final int HEIGHT = 700;

  private SignalModelSessionScreenshots() {
    // Static, opt-in capture helper; the integration test retains session ownership.
  }

  static void captureIfRequested(JComponent panel) throws Exception {
    String requested = System.getProperty("signalModel.sessionScreenshotDir");
    if (requested == null || requested.isBlank()) {
      return;
    }
    Path directory = Path.of(requested);
    Files.createDirectories(directory);
    SwingUtilities.invokeAndWait(
        () -> {
          panel.setSize(WIDTH, HEIGHT);
          panel.addNotify();
        });
    try {
      captureComparison(panel, directory);
      captureDoppler(panel, directory);
    } finally {
      SwingUtilities.invokeAndWait(panel::removeNotify);
    }
  }

  private static void captureComparison(JComponent panel, Path directory) throws Exception {
    awaitEdt(
        () ->
            named(panel, "signal-model-freeze", JToggleButton.class).isEnabled()
                && !named(panel, "signal-model-prediction", JLabel.class)
                    .getText()
                    .contains("ausstehend"));
    SwingUtilities.invokeAndWait(
        () -> named(panel, "signal-model-freeze", JToggleButton.class).doClick());
    awaitEdt(
        () ->
            named(panel, "signal-model-time", JLabel.class)
                .getText()
                .contains("Fixierter Ausschnitt"));
    SwingUtilities.invokeAndWait(
        () -> {
          assertEquals(1, named(panel, "signal-model-source", JComboBox.class).getSelectedIndex());
          assertEquals(3, named(panel, "signal-model-parameters", JTable.class).getRowCount());
          assertTrue(named(panel, "signal-model-freeze", JToggleButton.class).isSelected());
          assertTrue(named(panel, "signal-model-listen-model", JButton.class).isEnabled());
        });
    capture(panel, directory.resolve("signal-model-comparison.png"));
  }

  private static void captureDoppler(JComponent panel, Path directory) throws Exception {
    SwingUtilities.invokeAndWait(
        () -> {
          named(panel, "signal-model-source", JComboBox.class).setSelectedIndex(0);
          JTabbedPane tabs =
              (JTabbedPane)
                  Objects.requireNonNull(
                      find(panel, component -> component instanceof JTabbedPane));
          tabs.setSelectedIndex(1);
        });
    awaitEdt(
        () ->
            named(panel, "doppler-summary", JTextArea.class)
                .getText()
                .contains("alte Tonspur verworfen"));
    SwingUtilities.invokeAndWait(() -> named(panel, "doppler-demo", JButton.class).doClick());
    awaitEdt(
        () ->
            named(panel, "doppler-summary", JTextArea.class)
                .getText()
                .contains("bedingte Modellschätzung"));
    SwingUtilities.invokeAndWait(
        () -> {
          assertTrue(
              named(panel, "doppler-assumptions", JTextArea.class)
                  .getText()
                  .contains("experimentell"));
          assertTrue(
              named(panel, "doppler-sensitivity", JTextArea.class)
                  .getText()
                  .contains("kein Konfidenzintervall"));
          for (String track : new String[] {"original", "model", "residual"}) {
            assertTrue(named(panel, "doppler-listen-" + track, JButton.class).isEnabled());
          }
        });
    capture(panel, directory.resolve("signal-model-doppler.png"));
  }

  private static void capture(JComponent panel, Path file) throws Exception {
    AtomicReference<BufferedImage> captured = new AtomicReference<>();
    SwingUtilities.invokeAndWait(
        () -> {
          panel.validate();
          for (int pass = 0; pass < 3; pass++) {
            layout(panel);
          }
          JComponent window = named(panel, "signal-model-window", JComponent.class);
          Rectangle bounds =
              SwingUtilities.convertRectangle(window.getParent(), window.getBounds(), panel);
          assertTrue(window.isShowing(), "The real session's second controls row must be visible");
          assertTrue(new Rectangle(0, 0, WIDTH, HEIGHT).contains(bounds));
          BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
          Graphics2D graphics = image.createGraphics();
          try {
            panel.printAll(graphics);
          } finally {
            graphics.dispose();
          }
          captured.set(image);
        });
    if (!ImageIO.write(captured.get(), "png", file.toFile())) {
      throw new IOException("No PNG writer is available for the requested screenshot");
    }
  }

  private static void awaitEdt(BooleanSupplier condition) throws Exception {
    CountDownLatch ready = new CountDownLatch(1);
    AtomicReference<Timer> polling = new AtomicReference<>();
    SwingUtilities.invokeAndWait(
        () -> {
          Timer timer =
              new Timer(
                  50,
                  event -> {
                    if (condition.getAsBoolean()) {
                      ready.countDown();
                    }
                  });
          polling.set(timer);
          timer.start();
        });
    try {
      assertTrue(
          ready.await(30, TimeUnit.SECONDS),
          "The real session did not reach the documented UI state");
    } finally {
      SwingUtilities.invokeAndWait(() -> polling.get().stop());
    }
  }

  private static <T extends Component> T named(Component root, String name, Class<T> type) {
    return type.cast(
        Objects.requireNonNull(find(root, component -> name.equals(component.getName())), name));
  }

  private static Component find(Component component, Predicate<Component> predicate) {
    if (predicate.test(component)) {
      return component;
    }
    if (component instanceof Container container) {
      for (Component child : container.getComponents()) {
        Component found = find(child, predicate);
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
}
