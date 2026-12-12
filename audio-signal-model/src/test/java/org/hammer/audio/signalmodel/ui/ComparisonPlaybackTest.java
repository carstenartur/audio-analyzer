package org.hammer.audio.signalmodel.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.SourceDataLine;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class ComparisonPlaybackTest {

  @Test
  void audioDeviceAndWritesRunOffTheEdtAndAreReleasedAfterCompletion() throws Exception {
    FakeOutput output = new FakeOutput(false);
    AtomicBoolean openedOnEdt = new AtomicBoolean(true);
    try (ComparisonPlayback playback =
        new ComparisonPlayback(
            format -> {
              openedOnEdt.set(SwingUtilities.isEventDispatchThread());
              assertEquals(16, format.getSampleSizeInBits());
              assertFalse(format.isBigEndian());
              return output.line();
            })) {
      SwingUtilities.invokeAndWait(
          () -> playback.play(clip(), ComparisonClip.Track.MODEL, 0.25, false));
      assertTrue(output.closed.await(3, TimeUnit.SECONDS));
      assertFalse(openedOnEdt.get());
      assertFalse(output.wroteOnEdt.get());
      assertEquals(128, output.bytes.get());
      assertEquals(1, output.closeCount.get());
      assertEquals("Wiedergabe beendet", playback.status());
    }
  }

  @Test
  void stopReleasesABlockedWriterWithoutWaitingOnTheEdt() throws Exception {
    FakeOutput output = new FakeOutput(true);
    try (ComparisonPlayback playback = new ComparisonPlayback(format -> output.line())) {
      playback.play(clip(), ComparisonClip.Track.ORIGINAL, 0.25, true);
      assertTrue(output.writing.await(3, TimeUnit.SECONDS));
      SwingUtilities.invokeAndWait(playback::stop);
      assertTrue(output.closed.await(3, TimeUnit.SECONDS));
      assertEquals("Gestoppt", playback.status());
      assertEquals(1, output.closeCount.get());
    }
  }

  @Test
  void closingPreventsNewDeviceSessions() {
    AtomicInteger opens = new AtomicInteger();
    ComparisonPlayback playback =
        new ComparisonPlayback(
            format -> {
              opens.incrementAndGet();
              return new FakeOutput(false).line();
            });
    playback.close();
    playback.play(clip(), ComparisonClip.Track.ORIGINAL, 1, false);
    playback.stop();
    assertEquals(0, opens.get());
  }

  private static ComparisonClip clip() {
    return new ComparisonClip(16_000, new double[64], new double[64], new double[64]);
  }

  private static final class FakeOutput implements InvocationHandler {
    private final CountDownLatch closed = new CountDownLatch(1);
    private final CountDownLatch writing = new CountDownLatch(1);
    private final AtomicBoolean wroteOnEdt = new AtomicBoolean();
    private final AtomicInteger bytes = new AtomicInteger();
    private final AtomicInteger closeCount = new AtomicInteger();
    private final boolean blockWrite;

    private FakeOutput(boolean blockWrite) {
      this.blockWrite = blockWrite;
    }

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
          wroteOnEdt.set(SwingUtilities.isEventDispatchThread());
          writing.countDown();
          if (blockWrite) {
            assertTrue(closed.await(3, TimeUnit.SECONDS));
            yield 0;
          }
          int count = (Integer) arguments[2];
          bytes.addAndGet(count);
          yield count;
        }
        case "close" -> {
          closeCount.incrementAndGet();
          closed.countDown();
          yield null;
        }
        case "isOpen", "isRunning", "isActive" -> closed.getCount() != 0;
        case "toString" -> "Fake audio output";
        default -> null;
      };
    }
  }
}
