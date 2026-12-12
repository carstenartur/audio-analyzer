package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import org.hammer.audio.signalmodel.doppler.DopplerDemo;
import org.hammer.audio.signalmodel.doppler.DopplerSpeedEstimator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class DopplerPanelTest {

  @Test
  @Timeout(10)
  void resetCancelsBeforePublicationAndRejectsQueuedSuccess() throws Exception {
    assertResetWinsQueuedCompletion(false);
  }

  @Test
  @Timeout(10)
  void resetCancelsBeforePublicationAndRejectsQueuedFailure() throws Exception {
    assertResetWinsQueuedCompletion(true);
  }

  private static void assertResetWinsQueuedCompletion(boolean failure) throws Exception {
    AtomicReference<DopplerPanel> reference = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> reference.set(new DopplerPanel()));
    DopplerPanel panel = reference.get();
    CountDownLatch cancellationEntered = new CountDownLatch(1);
    CountDownLatch releaseCancellation = new CountDownLatch(1);
    CountDownLatch edtBlocked = new CountDownLatch(1);
    CountDownLatch releaseEdt = new CountDownLatch(1);
    Thread resetter = null;
    try {
      Timer timer = field(panel, "refreshTimer", Timer.class);
      Object successfulResult = successfulResult();
      SwingUtilities.invokeAndWait(
          () -> {
            timer.stop();
            executeAnalysis(panel, () -> successfulResult);
            assertTrue(button(panel, "doppler-listen-model").isEnabled());
          });
      installWork(panel, blockingCancellation(cancellationEntered, releaseCancellation));
      resetter = Thread.ofPlatform().daemon().start(() -> panel.clear("Neue Quelle"));
      assertTrue(cancellationEntered.await(2, TimeUnit.SECONDS));

      // This checks the publication order at a controllable cancellation boundary. It does not
      // claim to pause between the original two atomic instructions, which had no test hook.
      SwingUtilities.invokeAndWait(
          () -> {
            refresh(timer);
            assertTrue(
                summary(panel).contains("bedingte Modellschätzung"),
                "A reset must not become visible before current work has been cancelled");
          });

      SwingUtilities.invokeLater(
          () -> {
            edtBlocked.countDown();
            await(releaseEdt);
          });
      assertTrue(edtBlocked.await(2, TimeUnit.SECONDS));
      SwingUtilities.invokeLater(() -> refresh(timer));
      field(panel, "worker", ExecutorService.class)
          .submit(
              () ->
                  executeAnalysis(
                      panel,
                      () -> {
                        if (failure) {
                          throw new IllegalStateException("Veraltete Auswertung");
                        }
                        return successfulResult;
                      }))
          .get(2, TimeUnit.SECONDS);

      // The old completion is now already waiting behind the EDT reset. Neither its success nor
      // its failure branch may restore the old source's result or listening controls afterward.
      releaseCancellation.countDown();
      resetter.join(2_000);
      assertFalse(resetter.isAlive());
      releaseEdt.countDown();
      SwingUtilities.invokeAndWait(
          () -> {
            assertTrue(summary(panel).contains("Neue Quelle · alte Tonspur verworfen"));
            assertFalse(summary(panel).contains("Veraltete Auswertung"));
            assertFalse(button(panel, "doppler-listen-original").isEnabled());
            assertFalse(button(panel, "doppler-listen-model").isEnabled());
            assertFalse(button(panel, "doppler-listen-residual").isEnabled());
          });
    } finally {
      releaseCancellation.countDown();
      releaseEdt.countDown();
      if (resetter != null) {
        resetter.join(2_000);
      }
      panel.close();
    }
  }

  private static FutureTask<Void> blockingCancellation(
      CountDownLatch entered, CountDownLatch release) {
    return new FutureTask<Void>(() -> null) {
      @Override
      public boolean cancel(boolean mayInterruptIfRunning) {
        entered.countDown();
        await(release);
        return super.cancel(mayInterruptIfRunning);
      }
    };
  }

  @SuppressWarnings("unchecked")
  private static void installWork(DopplerPanel panel, Future<?> future) throws Exception {
    AtomicReference<Future<?>> work = field(panel, "work", AtomicReference.class);
    work.set(future);
  }

  private static Object successfulResult() throws Exception {
    DopplerSpeedEstimator.Result result =
        new DopplerSpeedEstimator.Result(
            DopplerSpeedEstimator.Status.CONDITIONAL_ESTIMATE,
            Optional.of(DopplerDemo.standardModel()),
            new DopplerSpeedEstimator.Diagnostics(24, 0, 4, 4, Optional.empty(), 40));
    double[] samples = {0, 0.5, 0, -0.5};
    ComparisonClip clip = new ComparisonClip(16_000, samples, samples, new double[4]);
    Class<?> view = Class.forName(DopplerPanel.class.getName() + "$ExperimentView");
    Constructor<?> constructor =
        view.getDeclaredConstructor(
            List.class,
            DopplerSpeedEstimator.Result.class,
            ComparisonClip.class,
            double.class,
            int.class,
            boolean.class);
    constructor.setAccessible(true);
    return constructor.newInstance(List.of(), result, clip, 0.0, 0, true);
  }

  private static void executeAnalysis(DopplerPanel panel, Supplier<?> result) {
    try {
      Method method =
          DopplerPanel.class.getDeclaredMethod("executeAnalysis", Supplier.class, long.class);
      method.setAccessible(true);
      method.invoke(panel, result, 0L);
    } catch (ReflectiveOperationException exception) {
      throw new IllegalStateException(
          "Could not schedule the original operation's completion", exception);
    }
  }

  private static <T> T field(DopplerPanel panel, String name, Class<T> type) throws Exception {
    Field field = DopplerPanel.class.getDeclaredField(name);
    field.setAccessible(true);
    return type.cast(field.get(panel));
  }

  private static void refresh(Timer timer) {
    ActionEvent event = new ActionEvent(timer, ActionEvent.ACTION_PERFORMED, "test-refresh");
    for (var listener : timer.getActionListeners()) {
      listener.actionPerformed(event);
    }
  }

  private static String summary(DopplerPanel panel) {
    return ((JTextArea) find(panel, "doppler-summary")).getText();
  }

  private static JButton button(DopplerPanel panel, String name) {
    return (JButton) find(panel, name);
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

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(3, TimeUnit.SECONDS), "Test did not release its scheduling barrier");
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Test scheduling was interrupted", exception);
    }
  }
}
