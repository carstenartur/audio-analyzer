package org.hammer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExperimentWorkbenchLauncherTest {

  @Test
  void measurementFlagRunsWithoutOpeningTheDesktop(@TempDir Path directory) throws Exception {
    var wave = directory.resolve("event.wav");
    ExperimentWorkbenchLauncher.main(
        new String[] {"--measurement", "tone-write", "0_1", wave.toString()});
    try (var signal = AudioSystem.getAudioInputStream(wave.toFile())) {
      assertEquals(4800, signal.getFrameLength());
    }
  }

  @Test
  void startupArgumentsInspectEveryValidNonBlankPath() {
    ArrayList<Path> inspected = new ArrayList<>();
    String invalidPath = "invalid" + Character.MIN_VALUE;

    ExperimentWorkbenchLauncher.inspectStartupArguments(
        new String[] {"first.audioexp", " ", null, invalidPath, "nested/second.audioexp"},
        inspected::add);

    assertEquals(List.of(Path.of("first.audioexp"), Path.of("nested/second.audioexp")), inspected);
  }
}
