package org.hammer.audio.signalmodel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;
import org.junit.jupiter.api.Test;

class StreamingSignalModelTest {
  @Test
  void fitsOffCallingThreadAndRetainsPreviousModelAcrossIdlePeriods() throws InterruptedException {
    LinkedBlockingQueue<SignalModelSnapshot> results = new LinkedBlockingQueue<>();
    AtomicReference<Thread> fittingThread = new AtomicReference<>();
    try (StreamingSignalModel model =
        new StreamingSignalModel(
            SignalModelSettings.defaults(),
            result -> {
              fittingThread.set(Thread.currentThread());
              results.add(result);
            },
            message -> {})) {
      model.accept(block(1, 0, 2048));
      SignalModelSnapshot first = results.poll(10, TimeUnit.SECONDS);
      assertTrue(first != null, "initial window must be analysed");
      assertNotEquals(Thread.currentThread(), fittingThread.get());
      model.accept(block(1, 2048, 1024));
      SignalModelSnapshot second = results.poll(10, TimeUnit.SECONDS);
      assertTrue(second != null, "new window must be analysed");
      assertEquals(1024, second.firstFrameIndex());
      assertEquals(first.tones().getFirst().id(), second.tones().getFirst().id());
      assertTrue(second.predictionError() < .001);
    }
  }

  @Test
  void resetIsOrderedAfterAnAlreadyPublishingResult() throws Exception {
    CountDownLatch publishing = new CountDownLatch(1);
    CountDownLatch finishPublication = new CountDownLatch(1);
    LinkedBlockingQueue<String> transitions = new LinkedBlockingQueue<>();
    try (var resetting = Executors.newSingleThreadExecutor();
        StreamingSignalModel model =
            new StreamingSignalModel(
                SignalModelSettings.defaults(),
                result -> {
                  publishing.countDown();
                  try {
                    if (!finishPublication.await(10, TimeUnit.SECONDS)) {
                      throw new IllegalStateException("Timed out waiting for publication handoff");
                    }
                    transitions.add("result");
                  } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                  }
                },
                message -> {
                  if ("reset requested".equals(message)) {
                    transitions.add("reset");
                  }
                })) {
      try {
        model.accept(block(1, 0, 2048));
        assertTrue(publishing.await(10, TimeUnit.SECONDS));
        CountDownLatch resetStarted = new CountDownLatch(1);
        var reset =
            resetting.submit(
                () -> {
                  resetStarted.countDown();
                  model.reset("reset requested");
                });
        assertTrue(resetStarted.await(10, TimeUnit.SECONDS));
        assertThrows(TimeoutException.class, () -> reset.get(100, TimeUnit.MILLISECONDS));
        finishPublication.countDown();
        reset.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("result", "reset"), List.copyOf(transitions));
      } finally {
        finishPublication.countDown();
      }
    }
  }

  @Test
  void gapsAndSourceSwitchesNeverCombineUnrelatedSamples() throws InterruptedException {
    LinkedBlockingQueue<SignalModelSnapshot> results = new LinkedBlockingQueue<>();
    try (StreamingSignalModel model =
        new StreamingSignalModel(SignalModelSettings.defaults(), results::add, message -> {})) {
      model.accept(block(1, 0, 1024));
      model.accept(block(1, 4096, 1024));
      model.accept(block(2, 0, 1024));
      model.accept(block(2, 1024, 1024));
      SignalModelSnapshot result = results.poll(10, TimeUnit.SECONDS);
      assertTrue(result != null, "new source must collect a complete window");
      assertEquals(2, result.sourceGeneration());
      assertEquals(0, result.firstFrameIndex());
      assertTrue(results.isEmpty());
    }
  }

  private static PluginAudioBlock block(long generation, long first, int size) {
    float[][] samples = new float[1][size];
    for (int i = 0; i < size; i++) {
      samples[0][i] = (float) (.6 * Math.cos(2 * Math.PI * 437.25 * (first + i) / 16000 + .4));
    }
    return new PluginAudioBlock(generation, 16000, samples, first, System.nanoTime());
  }
}
