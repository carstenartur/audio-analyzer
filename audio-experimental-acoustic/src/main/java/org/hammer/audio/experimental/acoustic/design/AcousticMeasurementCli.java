package org.hammer.audio.experimental.acoustic.design;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sound.sampled.UnsupportedAudioFileException;
import org.hammer.audio.plugin.HeadlessCommand;

/** Headless measurement commands shared with the desktop application's launcher. */
public final class AcousticMeasurementCli implements HeadlessCommand {
  private static final JsonMapper JSON =
      JsonMapper.builder()
          .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
          .enable(
              DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
              DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
              DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
              DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .build();

  @Override
  public String flag() {
    return "--measurement";
  }

  @Override
  public void execute(String[] arguments, PrintStream output) throws IOException {
    try {
      run(arguments, output);
    } catch (UnsupportedAudioFileException exception) {
      throw new IOException("Unsupported audio marker file", exception);
    }
  }

  /** Run a measurement command, with the command name as the first argument. */
  public static void run(String[] args, PrintStream output)
      throws IOException, UnsupportedAudioFileException {
    if ((args.length == 1 || args.length == 2) && "tdoa-example".equals(args[0])) {
      output.println(
          JSON.writerWithDefaultPrettyPrinter()
              .writeValueAsString(profile(args.length == 1 ? "default" : args[1])));
    } else if (args.length >= 2 && args.length <= 3 && "tdoa".equals(args[0])) {
      DelayExperiment experiment =
          isProfile(args[1])
              ? profile(args[1])
              : JSON.readValue(Path.of(args[1]).toFile(), DelayExperiment.class);
      DelayMeasurementDesign.Result design = DelayMeasurementDesign.analyze(experiment);
      if (args.length == 3) {
        Path destination = Path.of(args[2]);
        if (!isProfile(args[1])
            && Files.exists(destination)
            && Files.isSameFile(destination, Path.of(args[1]))) {
          throw new IllegalArgumentException("Choose a separate TSV output file");
        }
        try (BufferedWriter writer = Files.newBufferedWriter(destination)) {
          DelayMeasurementDesign.exportTable(design, writer);
        }
      }
      output.println(JSON.writeValueAsString(design));
    } else if (args.length == 3 && "tone-write".equals(args[0])) {
      AcousticMarker.write(args[1], Path.of(args[2]));
    } else if (args.length == 2 && "tone-read".equals(args[0])) {
      output.println(AcousticMarker.read(Path.of(args[1])));
    } else {
      throw new IllegalArgumentException(
          "Commands: tdoa-example [default|perimeter] | tdoa default|perimeter|INPUT.json"
              + " [TABLE.tsv] | tone-write SLOTS OUTPUT.wav | tone-read INPUT.wav");
    }
  }

  private static boolean isProfile(String name) {
    return "default".equals(name) || "perimeter".equals(name);
  }

  private static DelayExperiment profile(String name) {
    return switch (name) {
      case "default" -> DelayExperiment.simulation();
      case "perimeter" -> DelayExperiment.perimeter();
      default -> throw new IllegalArgumentException("Unknown TDOA profile " + name);
    };
  }
}
