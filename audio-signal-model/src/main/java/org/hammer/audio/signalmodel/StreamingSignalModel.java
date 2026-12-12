package org.hammer.audio.signalmodel;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import org.hammer.audio.plugin.runtime.PluginAudioBlock;

/**
 * Collects contiguous windows quickly and fits only the latest pending window on its own worker.
 * Source changes and gaps invalidate old work; they never join disconnected audio into one fit.
 */
public final class StreamingSignalModel implements AutoCloseable {
  private final SignalModelSettings settings;
  private final Consumer<SignalModelSnapshot> output;
  private final Consumer<String> status;
  private final ExecutorService worker;
  private final double[] ring;
  private final AtomicReference<Window> pending = new AtomicReference<>();
  private final AtomicBoolean scheduled = new AtomicBoolean();
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicLong epoch = new AtomicLong();
  private final ReentrantLock stateLock = new ReentrantLock();
  private long generation = -1;
  private double sampleRate;
  private long expectedFrame = -1;
  private int ringSize;
  private int ringPosition;
  private int framesSinceFit;
  private long activeEpoch = -1;
  private TonalModelFitter fitter;
  private SignalModelSnapshot previous;

  public StreamingSignalModel(
      SignalModelSettings settings, Consumer<SignalModelSnapshot> output, Consumer<String> status) {
    this.settings = Objects.requireNonNull(settings, "settings");
    this.output = Objects.requireNonNull(output, "output");
    this.status = Objects.requireNonNull(status, "status");
    ring = new double[settings.windowSamples()];
    worker =
        Executors.newSingleThreadExecutor(
            task -> {
              Thread thread = new Thread(task, "SignalModelFit");
              thread.setDaemon(true);
              return thread;
            });
  }

  /** Fast bounded copy; numerical fitting never runs on the caller's thread. */
  public void accept(PluginAudioBlock block) {
    stateLock.lock();
    try {
      if (closed.get()) {
        return;
      }
      if (settings.channel() >= block.channels()) {
        reset("Gewählter Kanal ist in dieser Quelle nicht vorhanden");
        return;
      }
      if (generation != block.sourceGeneration()
          || Double.compare(sampleRate, block.sampleRate()) != 0
          || expectedFrame != block.firstFrameIndex()) {
        reset("Neues zusammenhängendes Analysefenster wird gesammelt");
        generation = block.sourceGeneration();
        sampleRate = block.sampleRate();
      }
      float[] channel = block.channelView(settings.channel());
      for (float value : channel) {
        if (!Float.isFinite(value)) {
          reset("Ungültiger Messwert – Fenster verworfen");
          return;
        }
        ring[ringPosition] = value;
        ringPosition = (ringPosition + 1) % ring.length;
        ringSize = Math.min(ring.length, ringSize + 1);
        framesSinceFit++;
      }
      expectedFrame = block.firstFrameIndex() + block.frameCount();
      if (ringSize == ring.length && framesSinceFit >= settings.hopSamples()) {
        double[] window = new double[ring.length];
        for (int i = 0; i < window.length; i++) {
          window[i] = ring[(ringPosition + i) % ring.length];
        }
        SignalFrame frame =
            new SignalFrame(
                generation,
                expectedFrame - ring.length,
                sampleRate,
                block.timestampNanos(),
                System.nanoTime());
        pending.set(new Window(frame, window, epoch.get()));
        framesSinceFit = 0;
        schedule();
      }

    } finally {
      stateLock.unlock();
    }
  }

  /** Invalidate pending results after stopping, seeking, changing channel or switching source. */
  public void reset(String message) {
    stateLock.lock();
    try {
      if (closed.get()) {
        return;
      }
      epoch.incrementAndGet();
      pending.set(null);
      ringSize = 0;
      ringPosition = 0;
      framesSinceFit = 0;
      expectedFrame = -1;
      status.accept(message);

    } finally {
      stateLock.unlock();
    }
  }

  private void schedule() {
    stateLock.lock();
    try {
      if (!closed.get() && scheduled.compareAndSet(false, true)) {
        worker.execute(this::drain);
      }

    } finally {
      stateLock.unlock();
    }
  }

  private void drain() {
    try {
      while (!closed.get()) {
        Window window = pending.getAndSet(null);
        if (window == null) {
          break;
        }
        if (window.epoch() != epoch.get()) {
          continue;
        }
        if (activeEpoch != window.epoch()) {
          activeEpoch = window.epoch();
          fitter = new TonalModelFitter(settings);
          previous = null;
        }
        SignalModelSnapshot fitted =
            Objects.requireNonNull(fitter).fit(window.frame(), window.samples(), previous);
        publish(window, fitted);
      }
    } catch (RuntimeException exception) {
      if (!closed.get()) {
        reset("Analyse konnte nicht fortgesetzt werden: " + exception.getMessage());
      }
    } finally {
      scheduled.set(false);
      if (!closed.get() && pending.get() != null) {
        schedule();
      }
    }
  }

  private void publish(Window window, SignalModelSnapshot fitted) {
    stateLock.lock();
    try {
      if (!closed.get() && window.epoch() == epoch.get()) {
        previous = fitted;
        output.accept(fitted);
      }

    } finally {
      stateLock.unlock();
    }
  }

  @Override
  public void close() {
    stateLock.lock();
    try {
      if (closed.compareAndSet(false, true)) {
        epoch.incrementAndGet();
        pending.set(null);
        worker.shutdownNow();
      }

    } finally {
      stateLock.unlock();
    }
  }

  private record Window(SignalFrame frame, double[] samples, long epoch) {
    // Owned by the analysis worker after a bounded copy from the input ring.
  }
}
