package org.hammer.audio;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Process-local registry for the capture service currently running in the desktop application.
 *
 * <p>This is an application-infrastructure bridge for host controls such as experiment recording;
 * it is not part of the audio-domain model and does not replace dependency injection inside views.
 */
public final class ActiveAudioCaptureRegistry {

  private static final Logger LOGGER = Logger.getLogger(ActiveAudioCaptureRegistry.class.getName());
  private static final ReentrantLock SOURCE_LOCK = new ReentrantLock();
  private static final AtomicReference<AudioCaptureService> ACTIVE = new AtomicReference<>();
  private static final List<SourceListener> LISTENERS = new CopyOnWriteArrayList<>();

  /** Removable observer of source identity and running-state transitions. */
  @FunctionalInterface
  public interface SourceSubscription extends AutoCloseable {

    /** Remove this observer without stopping the capture source. */
    @Override
    void close();
  }

  private ActiveAudioCaptureRegistry() {
    // utility class
  }

  /** Mark a service active after its producer has started successfully. */
  public static void activate(AudioCaptureService service) {
    Objects.requireNonNull(service, "service");
    SOURCE_LOCK.lock();
    try {
      ACTIVE.set(service);
      publishCurrentSource();
    } finally {
      SOURCE_LOCK.unlock();
    }
  }

  /** Remove a service only if it is still the active instance. */
  public static void deactivate(AudioCaptureService service) {
    SOURCE_LOCK.lock();
    try {
      if (ACTIVE.compareAndSet(service, null)) {
        publishCurrentSource();
      }
    } finally {
      SOURCE_LOCK.unlock();
    }
  }

  /**
   * Observe the current source, including its initial state. Callbacks run during source changes
   * and must only update subscriptions or enqueue work; they must never process audio or block.
   * Registration and notifications are ordered, so a newly registered observer cannot miss a
   * switch.
   */
  public static SourceSubscription subscribe(Consumer<Optional<AudioCaptureService>> observer) {
    SourceListener listener = new SourceListener(Objects.requireNonNull(observer, "observer"));
    SOURCE_LOCK.lock();
    try {
      LISTENERS.add(listener);
      listener.publish(current());
    } finally {
      SOURCE_LOCK.unlock();
    }
    return listener;
  }

  /** Return the currently running desktop capture service, if any. */
  public static Optional<AudioCaptureService> current() {
    AudioCaptureService service = ACTIVE.get();
    if (service == null || !service.isRunning()) {
      return Optional.empty();
    }
    return Optional.of(service);
  }

  // Existing registrations are borrowed here; their owners unsubscribe when their views close.
  @SuppressWarnings("PMD.CloseResource")
  private static void publishCurrentSource() {
    Optional<AudioCaptureService> source = current();
    for (SourceListener listener : LISTENERS) {
      listener.publish(source);
    }
  }

  private static final class SourceListener implements SourceSubscription {

    private final Consumer<Optional<AudioCaptureService>> observer;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private SourceListener(Consumer<Optional<AudioCaptureService>> observer) {
      this.observer = observer;
    }

    private void publish(Optional<AudioCaptureService> source) {
      if (closed.get()) {
        return;
      }
      try {
        observer.accept(source);
      } catch (RuntimeException exception) {
        LOGGER.log(Level.WARNING, "Active-audio observer failed; removing subscription", exception);
        close();
      }
    }

    @Override
    public void close() {
      if (closed.compareAndSet(false, true)) {
        LISTENERS.remove(this);
      }
    }
  }
}
