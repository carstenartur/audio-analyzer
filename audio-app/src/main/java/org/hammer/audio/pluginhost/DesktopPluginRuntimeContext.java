package org.hammer.audio.pluginhost;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.hammer.audio.ActiveAudioCaptureRegistry;
import org.hammer.audio.AudioBlockSubscription;
import org.hammer.audio.AudioCaptureService;
import org.hammer.audio.core.AudioBlock;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;
import org.hammer.audio.plugin.runtime.PluginAudioListener;
import org.hammer.audio.plugin.runtime.PluginAudioSourceState;
import org.hammer.audio.plugin.runtime.PluginAudioSubscription;
import org.hammer.audio.plugin.runtime.PluginRuntimeContext;

/** Supplies bounded, asynchronous access to the desktop's active live, demo or replay source. */
public final class DesktopPluginRuntimeContext implements PluginRuntimeContext, AutoCloseable {

  private static final Logger LOGGER =
      Logger.getLogger(DesktopPluginRuntimeContext.class.getName());
  private static final int QUEUE_CAPACITY = 8;
  private static final long SOURCE_POLL_MILLIS = 25;

  private final List<PluginAudioSubscription> subscriptions = new CopyOnWriteArrayList<>();
  private final AtomicBoolean closed = new AtomicBoolean(false);

  @Override
  public PluginAudioSubscription subscribeAudio(PluginAudioListener listener) {
    if (closed.get()) {
      throw new IllegalStateException("Plugin runtime context is closed");
    }
    CaptureSubscription subscription =
        new CaptureSubscription(Objects.requireNonNull(listener, "listener"));
    // Track ownership before callbacks can fail or close the subscription during startup.
    subscriptions.add(subscription);
    if (closed.get()) {
      subscription.close();
      throw new IllegalStateException("Plugin runtime context is closed");
    }
    try {
      subscription.start();
    } catch (RuntimeException exception) {
      subscription.close();
      throw exception;
    }
    if (closed.get()) {
      subscription.close();
      throw new IllegalStateException("Plugin runtime context is closed");
    }
    return subscription;
  }

  /** Number of active owned subscriptions, without retaining already closed listeners. */
  int subscriptionCount() {
    return subscriptions.size();
  }

  /**
   * Close all subscriptions owned by this view, including those a faulty plugin forgot to close.
   */
  @Override
  public void close() {
    if (closed.compareAndSet(false, true)) {
      subscriptions.forEach(PluginAudioSubscription::close);
      subscriptions.clear();
    }
  }

  private record PendingBlock(long generation, AudioBlock block, long arrivalNanos) {
    // Arrival uses this host's monotonic clock, including replay of old recording blocks.
  }

  private final class CaptureSubscription implements PluginAudioSubscription {

    private final PluginAudioListener listener;
    private final ReentrantLock lifecycleLock = new ReentrantLock();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final BlockingQueue<PendingBlock> pending = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicReference<PluginAudioSourceState> sourceState = new AtomicReference<>();
    private final Thread worker;
    private final AtomicLong generation = new AtomicLong();
    private AudioBlockSubscription sourceSubscription;
    private ActiveAudioCaptureRegistry.SourceSubscription registrySubscription;

    private CaptureSubscription(PluginAudioListener listener) {
      this.listener = listener;
      worker = new Thread(this::deliver, "PluginAudioAnalysis");
      worker.setDaemon(true);
    }

    // The returned registration is transferred to this subscription, or closed if startup raced
    // with close(). Register before taking lifecycleLock to preserve SOURCE_LOCK -> lifecycleLock.
    @SuppressWarnings("PMD.CloseResource")
    private void start() {
      if (closed.get()) {
        return;
      }
      worker.start();
      ActiveAudioCaptureRegistry.SourceSubscription registration =
          ActiveAudioCaptureRegistry.subscribe(this::sourceChanged);
      lifecycleLock.lock();
      try {
        if (closed.get()) {
          registration.close();
        } else {
          registrySubscription = registration;
        }
      } finally {
        lifecycleLock.unlock();
      }
    }

    private void sourceChanged(Optional<AudioCaptureService> source) {
      lifecycleLock.lock();
      try {
        if (closed.get()) {
          return;
        }
        closeSource();
        long nextGeneration = generation.incrementAndGet();
        pending.clear();
        sourceState.set(new PluginAudioSourceState(nextGeneration, source.isPresent()));
        if (source.isPresent()) {
          try {
            sourceSubscription = source.get().subscribe(block -> enqueue(nextGeneration, block));
          } catch (RuntimeException exception) {
            sourceState.set(new PluginAudioSourceState(nextGeneration, false));
            LOGGER.log(Level.WARNING, "Cannot subscribe plugin to active audio source", exception);
          }
        }
      } finally {
        lifecycleLock.unlock();
      }
    }

    private void enqueue(long sourceGeneration, AudioBlock block) {
      if (closed.get() || generation.get() != sourceGeneration) {
        return;
      }
      PendingBlock item = new PendingBlock(sourceGeneration, block, System.nanoTime());
      if (!pending.offer(item)) {
        pending.poll();
        if (!pending.offer(item)) {
          // A concurrent producer won the freed slot. Losing this block is permitted by the
          // bounded subscription contract; never wait or retry indefinitely on capture threads.
          return;
        }
      }
      if (closed.get() || generation.get() != sourceGeneration) {
        // A retired producer may have passed the first check before the queue was cleared.
        pending.remove(item);
      }
    }

    private void deliver() {
      try {
        while (!closed.get()) {
          deliverSourceState();
          PendingBlock item = pending.poll(SOURCE_POLL_MILLIS, TimeUnit.MILLISECONDS);
          deliverSourceState();
          if (item != null && item.generation() == generation.get() && !closed.get()) {
            AudioBlock block = item.block();
            float[][] channels = new float[block.channels()][];
            for (int channel = 0; channel < channels.length; channel++) {
              channels[channel] = block.channelView(channel);
            }
            PluginAudioBlock delivered =
                new PluginAudioBlock(
                    item.generation(),
                    block.format().sampleRate(),
                    channels,
                    block.frameIndex(),
                    item.arrivalNanos());
            // Copying a large block may overlap a source change or unsubscribe.
            if (item.generation() == generation.get() && !closed.get()) {
              listener.onAudioBlock(delivered);
            }
          }
        }
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
      } catch (RuntimeException exception) {
        LOGGER.log(Level.WARNING, "Plugin audio listener failed; stopping delivery", exception);
      } finally {
        close();
      }
    }

    private void deliverSourceState() {
      PluginAudioSourceState changed = sourceState.getAndSet(null);
      if (changed != null && !closed.get()) {
        listener.onSourceChanged(changed);
      }
    }

    private void closeSource() {
      if (sourceSubscription != null) {
        sourceSubscription.close();
        sourceSubscription = null;
      }
    }

    @Override
    public void close() {
      if (!closed.compareAndSet(false, true)) {
        return;
      }
      subscriptions.remove(this);
      lifecycleLock.lock();
      try {
        closeSource();
        if (registrySubscription != null) {
          registrySubscription.close();
          registrySubscription = null;
        }
        pending.clear();
      } finally {
        lifecycleLock.unlock();
      }
      worker.interrupt();
    }

    @Override
    public boolean isClosed() {
      return closed.get();
    }
  }
}
