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
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import javax.imageio.ImageIO;
import javax.sound.sampled.SourceDataLine;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTable;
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
  void formulaCatchesUpWithoutAnotherSnapshotAndKeepsTheFrozenWindow() throws Exception {
    AtomicLong clock = new AtomicLong(1_000_000_000L);
    SignalModelPanel panel = panel(new ComparisonPlayback(), clock::get);
    try {
      panel.accept(snapshot(1, "Erstes Fenster"));
      awaitEdt(() -> table(panel).getRowCount() == 2);
      clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
      panel.accept(
          snapshot(
              1,
              1024,
              "Letztes Fenster",
              List.of(new ToneEstimate(1, 0.5, 445, 0.3), new ToneEstimate(2, 0.2, 887.4, 0.7))));
      awaitEdt(() -> label(panel, "signal-model-status").getText().contains("Letztes Fenster"));
      SwingUtilities.invokeAndWait(
          () -> {
            assertTrue(
                label(panel, "signal-model-time").getText().contains("Fensterstart 0,064 s"));
            assertEquals(2, table(panel).getRowCount(), "the formula is still throttled at 100 ms");
            assertEquals("437,2", table(panel).getValueAt(1, 2).toString().trim());
          });

      clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(400));
      awaitEdt(() -> table(panel).getRowCount() == 3);
      SwingUtilities.invokeAndWait(
          () -> {
            assertEquals("445,0", table(panel).getValueAt(1, 2).toString().trim());
            assertEquals("887,4", table(panel).getValueAt(2, 2).toString().trim());
            assertTrue(((JTextArea) find(panel, "signal-model-formula")).getText().contains("A₂"));
            ((JToggleButton) find(panel, "signal-model-freeze")).doClick(0);
            clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(600));
            panel.accept(
                snapshot(1, 2048, "Drittes Fenster", List.of(new ToneEstimate(3, 0.4, 1200, 0.7))));
          });
      awaitEdt(() -> label(panel, "signal-model-time").getText().contains("Fixierter Ausschnitt"));
      SwingUtilities.invokeAndWait(
          () -> {
            assertEquals(
                3, table(panel).getRowCount(), "a later timer tick must keep the frozen formula");
            assertEquals("887,4", table(panel).getValueAt(2, 2).toString().trim());
            assertTrue(label(panel, "signal-model-status").getText().contains("Letztes Fenster"));
            ((JToggleButton) find(panel, "signal-model-freeze")).doClick(0);
            clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(500));
          });
      awaitEdt(
          () ->
              table(panel).getRowCount() == 2 && "Anteil 3".equals(table(panel).getValueAt(1, 0)));
    } finally {
      panel.close();
    }
  }

  @Test
  @Timeout(10)
  void clearingTheViewStopsAnOldClipStartedAfterTheInitialClear() throws Exception {
    BlockingAudioOutput output = new BlockingAudioOutput();
    SignalModelPanel panel =
        panel(new ComparisonPlayback(format -> output.line()), System::nanoTime);
    CountDownLatch allowRefresh = new CountDownLatch(1);
    CompletableFuture<Void> heldEdt = new CompletableFuture<>();
    try {
      panel.accept(snapshot(1, "Altes Fenster"));
      awaitEdt(() -> ((JButton) find(panel, "signal-model-listen-original")).isEnabled());
      SwingUtilities.invokeLater(
          () -> {
            try {
              panel.clear("Neue Quelle");
              ((JButton) find(panel, "signal-model-listen-original")).doClick(0);
              assertTrue(allowRefresh.await(5, TimeUnit.SECONDS), "the test must release the EDT");
              heldEdt.complete(null);
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
              heldEdt.completeExceptionally(exception);
            } catch (RuntimeException | AssertionError exception) {
              heldEdt.completeExceptionally(exception);
            }
          });
      assertTrue(
          output.writing.await(3, TimeUnit.SECONDS),
          "the late click must start the old clip before UI clearing");
      assertEquals(1, output.closed.getCount());
      allowRefresh.countDown();
      heldEdt.get(3, TimeUnit.SECONDS);
      awaitEdt(
          () ->
              label(panel, "signal-model-status")
                  .getText()
                  .contains("Auf ein neues Analysefenster"));
      assertTrue(
          output.closed.await(3, TimeUnit.SECONDS),
          "UI clearing must stop and release the restarted old clip");
      SwingUtilities.invokeAndWait(
          () -> {
            assertEquals(0, table(panel).getRowCount());
            assertFalse(((JButton) find(panel, "signal-model-listen-original")).isEnabled());
          });
    } finally {
      allowRefresh.countDown();
      panel.close();
    }
  }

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

  private static JTable table(Container parent) {
    return (JTable) find(parent, "signal-model-parameters");
  }

  private static SignalModelPanel panel(ComparisonPlayback playback, LongSupplier clock)
      throws Exception {
    AtomicReference<SignalModelPanel> reference = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> reference.set(new SignalModelPanel(playback, clock)));
    return reference.get();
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
    return snapshot(source, 0, status, List.of(new ToneEstimate(1, 0.6, 437.2, 0.3)));
  }

  private static SignalModelSnapshot snapshot(
      long source, long firstFrame, String status, List<ToneEstimate> tones) {
    double[] original = new double[1024];
    double[] model = new double[1024];
    for (int i = 0; i < original.length; i++) {
      for (ToneEstimate tone : tones) {
        model[i] += tone.valueAt(i / 16_000.0);
      }
      original[i] = model[i] + 0.025 * Math.sin(i * 0.73);
    }
    long now = System.nanoTime();
    return new SignalModelSnapshot(
        new SignalFrame(source, firstFrame, 16_000, now, now),
        original,
        model,
        tones,
        0,
        status,
        Double.NaN);
  }

  private static final class BlockingAudioOutput implements InvocationHandler {
    private final CountDownLatch writing = new CountDownLatch(1);
    private final CountDownLatch closed = new CountDownLatch(1);

    private SourceDataLine line() {
      return (SourceDataLine)
          Proxy.newProxyInstance(
              SourceDataLine.class.getClassLoader(), new Class<?>[] {SourceDataLine.class}, this);
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] arguments)
        throws InterruptedException {
      return switch (method.getName()) {
        case "write" -> {
          writing.countDown();
          closed.await();
          yield 0;
        }
        case "close" -> {
          closed.countDown();
          yield null;
        }
        case "isOpen", "isRunning", "isActive" -> closed.getCount() != 0;
        case "toString" -> "Blocking test audio output";
        default -> null;
      };
    }
  }
}
