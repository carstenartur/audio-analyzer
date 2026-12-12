package org.hammer.audio.signalmodel.ui;

import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/** Asynchronous listening comparison with explicit cancellation and audio-line cleanup. */
public final class ComparisonPlayback implements AutoCloseable {

  private static final int WRITE_BYTES = 1024;

  private final ExecutorService player =
      Executors.newSingleThreadExecutor(r -> daemon(r, "SignalModelPlayback"));
  private final ExecutorService closer =
      Executors.newSingleThreadExecutor(r -> daemon(r, "SignalModelPlaybackClose"));
  private final AtomicLong generation = new AtomicLong();
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicReference<PlaybackLine> activeLine = new AtomicReference<>();
  private final AtomicReference<String> statusMessage = new AtomicReference<>("Keine Wiedergabe");
  private final ReentrantLock lifecycleLock = new ReentrantLock();
  private final LineFactory lineFactory;

  @FunctionalInterface
  interface LineFactory {
    SourceDataLine open(AudioFormat format) throws LineUnavailableException;
  }

  /** Creates a player using the system's default audio output. */
  public ComparisonPlayback() {
    this(ComparisonPlayback::openSystemLine);
  }

  ComparisonPlayback(LineFactory lineFactory) {
    this.lineFactory = Objects.requireNonNull(lineFactory, "lineFactory");
  }

  /**
   * Starts or replaces playback without opening devices or writing samples on the caller thread.
   */
  public void play(ComparisonClip clip, ComparisonClip.Track track, double volume, boolean loop) {
    Objects.requireNonNull(clip, "clip");
    play(() -> clip, track, volume, loop);
  }

  void play(
      Supplier<ComparisonClip> supplier, ComparisonClip.Track track, double volume, boolean loop) {
    Objects.requireNonNull(supplier, "supplier");
    Objects.requireNonNull(track, "track");
    lifecycleLock.lock();
    try {
      if (closed.get()) {
        return;
      }
      long token = stopCurrent();
      statusMessage.set("Wiedergabe wird vorbereitet …");
      player.execute(() -> playClip(supplier, track, volume, loop, token));
    } finally {
      lifecycleLock.unlock();
    }
  }

  /** Cancels the current clip; potentially blocking device cleanup runs on a separate worker. */
  public void stop() {
    lifecycleLock.lock();
    try {
      stopCurrent();
      statusMessage.set("Gestoppt");
    } finally {
      lifecycleLock.unlock();
    }
  }

  /** Returns the latest playback message without blocking the UI. */
  public String status() {
    return statusMessage.get();
  }

  // The closer owns early release; the player's try-with-resources also guarantees final cleanup.
  // Closing here could block Swing while a device is writing or draining.
  @SuppressWarnings("PMD.CloseResource")
  private long stopCurrent() {
    long token = generation.incrementAndGet();
    PlaybackLine previous = activeLine.getAndSet(null);
    if (previous != null) {
      closer.execute(previous::close);
    }
    return token;
  }

  private void playClip(
      Supplier<ComparisonClip> supplier,
      ComparisonClip.Track track,
      double volume,
      boolean loop,
      long token) {
    if (!isCurrent(token)) {
      return;
    }
    try {
      ComparisonClip clip = supplier.get();
      byte[] samples = clip.pcm16(track, volume);
      AudioFormat format = new AudioFormat((float) clip.sampleRate(), 16, 1, true, false);
      if (!isCurrent(token)) {
        return;
      }
      try (PlaybackLine playbackLine = new PlaybackLine(lineFactory.open(format))) {
        lifecycleLock.lock();
        try {
          if (!isCurrent(token)) {
            return;
          }
          activeLine.set(playbackLine);
        } finally {
          lifecycleLock.unlock();
        }
        try {
          playbackLine.line.start();
          setStatus(
              token,
              track.label() + (loop ? " · wiederholter Ausschnitt" : " · fixierter Ausschnitt"));
          do {
            writeSamples(playbackLine.line, samples, token);
          } while (loop && isCurrent(token));
          if (isCurrent(token)) {
            playbackLine.line.drain();
            setStatus(token, "Wiedergabe beendet");
          }
        } finally {
          activeLine.compareAndSet(playbackLine, null);
        }
      }
    } catch (LineUnavailableException | RuntimeException exception) {
      setStatus(token, "Audioausgabe nicht verfügbar: " + exception.getMessage());
    }
  }

  private void writeSamples(SourceDataLine line, byte[] samples, long token) {
    int offset = 0;
    while (offset < samples.length && isCurrent(token)) {
      int written = line.write(samples, offset, Math.min(WRITE_BYTES, samples.length - offset));
      if (written <= 0) {
        throw new IllegalStateException("Die Audioausgabe hat keine Samples übernommen.");
      }
      offset += written;
    }
  }

  private boolean isCurrent(long token) {
    return !closed.get() && token == generation.get() && !Thread.currentThread().isInterrupted();
  }

  private void setStatus(long token, String message) {
    lifecycleLock.lock();
    try {
      if (isCurrent(token)) {
        statusMessage.set(message);
      }
    } finally {
      lifecycleLock.unlock();
    }
  }

  @Override
  public void close() {
    lifecycleLock.lock();
    try {
      if (closed.compareAndSet(false, true)) {
        stopCurrent();
        player.shutdownNow();
        closer.shutdown();
        statusMessage.set("Wiedergabe beendet");
      }
    } finally {
      lifecycleLock.unlock();
    }
  }

  // Successful open transfers ownership to PlaybackLine; a try-with-resources here would close
  // the device before playback. Failed opens are released on this same background worker.
  private static SourceDataLine openSystemLine(AudioFormat format) throws LineUnavailableException {
    SourceDataLine line = AudioSystem.getSourceDataLine(format);
    try {
      line.open(format, Math.max(1024, (int) format.getSampleRate() / 20) * 2);
      return line;
    } catch (LineUnavailableException | RuntimeException exception) {
      line.close();
      throw exception;
    }
  }

  private static Thread daemon(Runnable action, String name) {
    Thread thread = new Thread(action, name);
    thread.setDaemon(true);
    return thread;
  }

  private static final class PlaybackLine implements AutoCloseable {

    private final SourceDataLine line;
    private final AtomicBoolean released = new AtomicBoolean();

    private PlaybackLine(SourceDataLine line) {
      this.line = line;
    }

    @Override
    public void close() {
      if (released.compareAndSet(false, true)) {
        try (line) {
          line.stop();
          line.flush();
        }
      }
    }
  }
}
