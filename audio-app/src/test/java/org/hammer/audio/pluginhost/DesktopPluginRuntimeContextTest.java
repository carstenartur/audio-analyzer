package org.hammer.audio.pluginhost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import org.hammer.audio.ActiveAudioCaptureRegistry;
import org.hammer.audio.AudioBlockListener;
import org.hammer.audio.AudioBlockSubscription;
import org.hammer.audio.AudioCaptureService;
import org.hammer.audio.core.AudioBlock;
import org.hammer.audio.core.AudioFormatDescriptor;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;
import org.hammer.audio.plugin.runtime.PluginAudioListener;
import org.hammer.audio.plugin.runtime.PluginAudioSourceState;
import org.hammer.audio.plugin.runtime.PluginAudioSubscription;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DesktopPluginRuntimeContextTest {

  @AfterEach
  void clearActiveSource() {
    ActiveAudioCaptureRegistry.current().ifPresent(ActiveAudioCaptureRegistry::deactivate);
  }

  @Test
  void switchesSourcesAndDeliversSamplesAwayFromCaptureAndSwingThreads() throws Exception {
    Fixture first = source();
    Fixture second = source();
    LinkedBlockingQueue<PluginAudioSourceState> states = new LinkedBlockingQueue<>();
    LinkedBlockingQueue<PluginAudioBlock> blocks = new LinkedBlockingQueue<>();
    AtomicReference<Thread> callbackThread = new AtomicReference<>();
    AtomicBoolean callbackOnSwing = new AtomicBoolean(true);
    try (DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext();
        PluginAudioSubscription subscription =
            context.subscribeAudio(
                new PluginAudioListener() {
                  @Override
                  public void onAudioBlock(PluginAudioBlock block) {
                    callbackThread.set(Thread.currentThread());
                    callbackOnSwing.set(SwingUtilities.isEventDispatchThread());
                    blocks.add(block);
                  }

                  @Override
                  public void onSourceChanged(PluginAudioSourceState state) {
                    states.add(state);
                  }
                })) {
      assertFalse(next(states).running());
      ActiveAudioCaptureRegistry.activate(first.service());
      PluginAudioSourceState firstState = next(states);
      AudioBlockListener retiredListener = first.listener().get();
      first.emit(12);
      PluginAudioBlock firstBlock = next(blocks);
      assertEquals(12, firstBlock.firstFrameIndex());
      assertEquals(firstState.sourceGeneration(), firstBlock.sourceGeneration());
      assertNotSame(Thread.currentThread(), callbackThread.get());
      assertFalse(callbackOnSwing.get());

      ActiveAudioCaptureRegistry.activate(second.service());
      PluginAudioSourceState secondState = next(states);
      assertTrue(secondState.sourceGeneration() > firstState.sourceGeneration());
      assertNull(first.listener().get());
      retiredListener.onAudioBlock(block(99));
      second.emit(0);
      PluginAudioBlock secondBlock = next(blocks);
      assertEquals(0, secondBlock.firstFrameIndex());
      assertEquals(secondState.sourceGeneration(), secondBlock.sourceGeneration());

      ActiveAudioCaptureRegistry.deactivate(first.service());
      assertTrue(ActiveAudioCaptureRegistry.current().isPresent());
      ActiveAudioCaptureRegistry.deactivate(second.service());
      assertFalse(next(states).running());
      assertNull(second.listener().get());
      assertFalse(subscription.isClosed());
    }
  }

  @Test
  void slowAnalysisRetainsBoundedRecentBlocksWithoutBlockingProducer() throws Exception {
    Fixture source = source();
    ActiveAudioCaptureRegistry.activate(source.service());
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    LinkedBlockingQueue<PluginAudioBlock> blocks = new LinkedBlockingQueue<>();
    try (DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext();
        PluginAudioSubscription subscription =
            context.subscribeAudio(
                item -> {
                  if (item.firstFrameIndex() == 0) {
                    entered.countDown();
                    try {
                      if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test did not release listener");
                      }
                    } catch (InterruptedException exception) {
                      Thread.currentThread().interrupt();
                      return;
                    }
                  }
                  blocks.add(item);
                })) {
      source.emit(0);
      assertTrue(entered.await(2, TimeUnit.SECONDS));
      for (int frame = 1; frame <= 100; frame++) {
        source.emit(frame);
      }
      release.countDown();
      List<Long> positions = new ArrayList<>();
      for (int index = 0; index < 9; index++) {
        positions.add(next(blocks).firstFrameIndex());
      }
      assertEquals(List.of(0L, 93L, 94L, 95L, 96L, 97L, 98L, 99L, 100L), positions);
      assertFalse(subscription.isClosed());
    } finally {
      release.countDown();
    }
    assertNull(source.listener().get());
  }

  @Test
  void closingSubscriptionsReleasesContextOwnershipImmediately() {
    Fixture source = source();
    ActiveAudioCaptureRegistry.activate(source.service());
    try (DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext()) {
      for (int attempt = 0; attempt < 8; attempt++) {
        PluginAudioSubscription subscription = context.subscribeAudio(block -> {});
        assertEquals(1, context.subscriptionCount());
        subscription.close();
        subscription.close();
        assertEquals(0, context.subscriptionCount());
        assertNull(source.listener().get());
      }
    }
  }

  @Test
  void initialStateFailureCannotEscapeOwnershipDuringStartup() throws Exception {
    CountDownLatch initialCallback = new CountDownLatch(1);
    Fixture source = source(initialCallback);
    ActiveAudioCaptureRegistry.activate(source.service());
    AtomicInteger observedOwners = new AtomicInteger(-1);
    try (DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext()) {
      PluginAudioSubscription subscription =
          context.subscribeAudio(
              new PluginAudioListener() {
                @Override
                public void onAudioBlock(PluginAudioBlock block) {
                  // This deliberately failing listener never processes audio.
                }

                @Override
                public void onSourceChanged(PluginAudioSourceState state) {
                  observedOwners.set(context.subscriptionCount());
                  initialCallback.countDown();
                  throw new IllegalStateException("deliberate initial-state failure");
                }
              });
      assertTrue(source.unsubscribed().await(2, TimeUnit.SECONDS));
      assertEquals(1, observedOwners.get(), "ownership must precede the initial callback");
      assertTrue(subscription.isClosed());
      assertEquals(0, context.subscriptionCount());
      assertNull(source.listener().get());
    }
  }

  @Test
  void replayTimestampsUseCurrentHostArrivalBeforeQueuedDelivery() throws Exception {
    Fixture source = source();
    ActiveAudioCaptureRegistry.activate(source.service());
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    LinkedBlockingQueue<PluginAudioBlock> blocks = new LinkedBlockingQueue<>();
    try (DesktopPluginRuntimeContext context = new DesktopPluginRuntimeContext();
        PluginAudioSubscription subscription =
            context.subscribeAudio(
                item -> {
                  if (item.firstFrameIndex() == 0) {
                    entered.countDown();
                    try {
                      if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test did not release listener");
                      }
                    } catch (InterruptedException exception) {
                      Thread.currentThread().interrupt();
                      return;
                    }
                  }
                  blocks.add(item);
                })) {
      source.emit(0);
      assertTrue(entered.await(2, TimeUnit.SECONDS));
      AudioBlock recorded =
          new AudioBlock(
              new AudioFormatDescriptor(16000, 1, 16),
              new float[][] {{0.25f}},
              1,
              Long.MIN_VALUE + 123);
      long beforeEnqueue = System.nanoTime();
      source.listener().get().onAudioBlock(recorded);
      long afterEnqueue = System.nanoTime();
      release.countDown();
      assertEquals(0, next(blocks).firstFrameIndex());
      PluginAudioBlock replayed = next(blocks);
      assertEquals(1, replayed.firstFrameIndex());
      assertTrue(replayed.timestampNanos() - beforeEnqueue >= 0);
      assertTrue(afterEnqueue - replayed.timestampNanos() >= 0);
      assertEquals(0.25f, replayed.channelView(0)[0]);
      assertFalse(subscription.isClosed());
    } finally {
      release.countDown();
    }
  }

  private static <T> T next(LinkedBlockingQueue<T> queue) throws InterruptedException {
    T value = queue.poll(2, TimeUnit.SECONDS);
    assertNotNull(value, "expected callback within timeout");
    return value;
  }

  private static AudioBlock block(long firstFrame) {
    return new AudioBlock(
        new AudioFormatDescriptor(16000, 1, 16),
        new float[][] {{0.5f}},
        firstFrame,
        System.nanoTime());
  }

  private static Fixture source() {
    return source(new CountDownLatch(0));
  }

  private static Fixture source(CountDownLatch beforeSubscriptionReturns) {
    AudioCaptureService service = mock(AudioCaptureService.class);
    AtomicReference<AudioBlockListener> listener = new AtomicReference<>();
    CountDownLatch unsubscribed = new CountDownLatch(1);
    when(service.isRunning()).thenReturn(true);
    when(service.subscribe(any()))
        .thenAnswer(
            invocation -> {
              AudioBlockListener registered = invocation.getArgument(0);
              listener.set(registered);
              if (!beforeSubscriptionReturns.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test did not release source registration");
              }
              return new AudioBlockSubscription() {
                @Override
                public void close() {
                  listener.compareAndSet(registered, null);
                  unsubscribed.countDown();
                }

                @Override
                public boolean isClosed() {
                  return listener.get() != registered;
                }
              };
            });
    return new Fixture(service, listener, unsubscribed);
  }

  private record Fixture(
      AudioCaptureService service,
      AtomicReference<AudioBlockListener> listener,
      CountDownLatch unsubscribed) {

    void emit(long firstFrame) {
      listener.get().onAudioBlock(block(firstFrame));
    }
  }
}
