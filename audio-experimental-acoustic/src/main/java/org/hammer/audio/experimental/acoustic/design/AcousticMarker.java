package org.hammer.audio.experimental.acoustic.design;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

/** Two-tone binary marker on an explicitly aligned 100 ms slot clock. */
public final class AcousticMarker {
  private static final int RATE = 16_000;
  private static final int FRAMES = RATE / 10;
  private static final int GUARD = RATE / 50;
  private static final int MAX_SLOTS = 1024;
  private static final int ACTIVE = FRAMES - 2 * GUARD;
  private static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);

  private AcousticMarker() {
    // Static operations only.
  }

  /** Write binary symbols; an underscore deliberately silences one whole slot for a loss trial. */
  public static void write(String slots, Path destination) throws IOException {
    if (slots.isEmpty() || slots.length() > MAX_SLOTS) {
      throw new IllegalArgumentException("Supply 1..1024 aligned slots");
    }
    byte[] pcm = new byte[slots.length() * FRAMES * 2];
    for (int k = 0; k < slots.length(); k++) {
      char symbol = slots.charAt(k);
      if (symbol == '_') {
        continue;
      }
      if (symbol != '0' && symbol != '1') {
        throw new IllegalArgumentException("Allowed marker symbols are 0, 1 and _");
      }
      double frequency = symbol == '0' ? 1000 : 2000;
      for (int i = 0; i < ACTIVE; i++) {
        int value = (int) Math.round(8000 * Math.sin(2 * Math.PI * frequency * i / RATE));
        int offset = 2 * (k * FRAMES + GUARD + i);
        pcm[offset] = (byte) value;
        pcm[offset + 1] = (byte) (value >> 8);
      }
    }
    try (AudioInputStream frames =
        new AudioInputStream(new ByteArrayInputStream(pcm), FORMAT, pcm.length / 2)) {
      AudioSystem.write(frames, AudioFileFormat.Type.WAVE, destination.toFile());
    }
  }

  /** Detect the two frequencies independently per slot; omit silent or low-confidence slots. */
  public static String read(Path source) throws IOException, UnsupportedAudioFileException {
    try (AudioInputStream frames = AudioSystem.getAudioInputStream(source.toFile())) {
      AudioFormat format = frames.getFormat();
      if (!format.matches(FORMAT)) {
        throw new IllegalArgumentException("Expected signed PCM16 little-endian, mono, 16000 Hz");
      }
      if (frames.getFrameLength() <= 0
          || frames.getFrameLength() > (long) FRAMES * MAX_SLOTS
          || frames.getFrameLength() % FRAMES != 0) {
        throw new IllegalArgumentException("Expected 1..1024 complete, aligned slots");
      }
      StringBuilder bits = new StringBuilder();
      byte[] buffer = new byte[2 * FRAMES];
      for (long i = 0; i < frames.getFrameLength(); i += FRAMES) {
        if (frames.readNBytes(buffer, 0, buffer.length) != buffer.length) {
          throw new IOException("Truncated acoustic marker slot");
        }
        double zero = fraction(buffer, 1000);
        double one = fraction(buffer, 2000);
        if (Math.max(zero, one) >= 0.75) {
          bits.append(zero > one ? '0' : '1');
        }
      }
      return bits.toString();
    }
  }

  private static double fraction(byte[] bytes, int frequency) {
    double energy = 0;
    double sine = 0;
    double cosine = 0;
    for (int i = 0; i < ACTIVE; i++) {
      int offset = 2 * (GUARD + i);
      int sample = (short) ((bytes[offset] & 255) | (bytes[offset + 1] << 8));
      double phase = 2 * Math.PI * frequency * i / RATE;
      sine += sample * Math.sin(phase);
      cosine += sample * Math.cos(phase);
      energy += (double) sample * sample;
    }
    // Require an RMS of at least 100 PCM units and 75% of the active-window energy in one tone.
    return energy < 100 * 100 * ACTIVE
        ? 0
        : 2 * (sine * sine + cosine * cosine) / (ACTIVE * energy);
  }
}
