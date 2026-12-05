package org.hammer.audio.experimental.acoustic.design;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.hammer.audio.acquisition.Microphone;
import org.hammer.audio.experimental.acoustic.simulation.Room2D;
import org.hammer.audio.experimental.acoustic.simulation.SimulatedMicrophoneArraySource;
import org.hammer.audio.experimental.acoustic.simulation.SimulationScenarios;
import org.hammer.audio.geometry.Vector2;

/**
 * Input to finite, direct-path integer-delay design. Coordinates and propagation speed use metres
 * and seconds.
 *
 * @param microphones candidate microphone positions in metres
 * @param microphonesToUse exact number of installed microphones per layout
 * @param training discrete source positions used to select the layout and probes
 * @param heldOut independent source positions used to evaluate the selected plan
 * @param pairBudget maximum number of simultaneously read microphone pairs
 * @param sampleRateHz delay quantization rate in samples per second
 * @param speedMetersPerSecond sound propagation speed in metres per second
 * @param errorSamples maximum absolute measurement error per pair after quantization
 */
public record DelayExperiment(
    List<Vector2> microphones,
    int microphonesToUse,
    List<Vector2> training,
    List<Vector2> heldOut,
    int pairBudget,
    int sampleRateHz,
    double speedMetersPerSecond,
    double errorSamples) {
  public DelayExperiment {
    microphones = List.copyOf(microphones);
    training = List.copyOf(training);
    heldOut = List.copyOf(heldOut);
    if (microphones.size() > 12
        || microphonesToUse < 2
        || microphonesToUse > 6
        || microphonesToUse > microphones.size()) {
      throw new IllegalArgumentException(
          "Select 2..6 microphones from at most 12 candidate positions");
    }
    if (new HashSet<>(microphones).size() != microphones.size()) {
      throw new IllegalArgumentException("Duplicate microphone position");
    }
    validatePoints(training);
    if (!heldOut.isEmpty()) {
      validatePoints(heldOut);
      if (!Collections.disjoint(training, heldOut)) {
        throw new IllegalArgumentException("Held-out positions must be disjoint from training");
      }
    }
    if (pairBudget < 0
        || pairBudget > microphonesToUse * (microphonesToUse - 1) / 2
        || sampleRateHz <= 0
        || speedMetersPerSecond <= 0
        || !Double.isFinite(speedMetersPerSecond)
        || errorSamples < 0
        || !Double.isFinite(errorSamples)) {
      throw new IllegalArgumentException("Invalid pair budget, rate, speed or error");
    }
  }

  private static void validatePoints(List<Vector2> points) {
    if (points.size() < 2 || points.size() > 512 || new HashSet<>(points).size() != points.size()) {
      throw new IllegalArgumentException("Supply 2..512 distinct source positions per grid");
    }
  }

  /** The project's single-source simulation geometry with training and shifted evaluation grids. */
  public static DelayExperiment simulation() {
    SimulationScenarios.SimulationScenario scenario = SimulationScenarios.singleSource();
    double width = scenario.room().widthMeters();
    double height = scenario.room().heightMeters();
    List<Vector2> microphones =
        scenario.array().microphones().stream().map(Microphone::positionMeters).toList();
    return new DelayExperiment(
        microphones,
        microphones.size(),
        grid(width, height, 9, 0),
        grid(width, height, 8, 0.5),
        microphones.size() * (microphones.size() - 1) / 2,
        (int) scenario.sampleRate(),
        SimulatedMicrophoneArraySource.DEFAULT_SPEED_OF_SOUND_METERS_PER_SECOND,
        0);
  }

  /** Four-of-eight search among corners and side midpoints, inset 15 cm in the simulation room. */
  public static DelayExperiment perimeter() {
    DelayExperiment base = simulation();
    Room2D room = SimulationScenarios.singleSource().room();
    double left = 0.15;
    double right = room.widthMeters() - left;
    double top = room.heightMeters() - left;
    double middleX = room.widthMeters() / 2;
    double middleY = room.heightMeters() / 2;
    List<Vector2> sites =
        List.of(
            new Vector2(left, left),
            new Vector2(right, left),
            new Vector2(right, top),
            new Vector2(left, top),
            new Vector2(middleX, left),
            new Vector2(right, middleY),
            new Vector2(middleX, top),
            new Vector2(left, middleY));
    return new DelayExperiment(
        sites,
        4,
        base.training(),
        base.heldOut(),
        2,
        base.sampleRateHz(),
        base.speedMetersPerSecond(),
        1);
  }

  private static List<Vector2> grid(double width, double height, int n, double offset) {
    List<Vector2> points = new ArrayList<>();
    for (int y = 0; y < n; y++) {
      for (int x = 0; x < n; x++) {
        points.add(
            new Vector2(
                width * (x + offset) / (n - 1 + 2 * offset),
                height * (y + offset) / (n - 1 + 2 * offset)));
      }
    }
    return points;
  }
}
