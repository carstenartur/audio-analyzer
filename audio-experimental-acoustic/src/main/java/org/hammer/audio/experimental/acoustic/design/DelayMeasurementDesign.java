package org.hammer.audio.experimental.acoustic.design;

import java.io.IOException;
import java.io.Writer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.hammer.audio.geometry.Vector2;

/** Exact subset search on an explicitly quantized, finite, noiseless direct-propagation model. */
public final class DelayMeasurementDesign {
  private static final long MAXIMUM_WORK = 250_000_000L;

  private DelayMeasurementDesign() {
    // Static operations only.
  }

  /**
   * Points in a group have identical ideal readings under the selected microphone pairs.
   *
   * @param samples integer delay tuple in the selected pair order
   * @param pointIndices input indices of positions producing this tuple
   */
  public record Alias(List<Integer> samples, List<Integer> pointIndices) {
    public Alias {
      samples = List.copyOf(samples);
      pointIndices = List.copyOf(pointIndices);
    }
  }

  /**
   * Worst-case gap in samples, its first witness, and every exact signature collision.
   *
   * @param points source positions on this grid
   * @param distinctSignatures number of distinct delay tuples
   * @param gapSamples minimum pairwise maximum-coordinate separation
   * @param aliasedPairs number of unordered position pairs sharing a tuple
   * @param firstPoint index of the first position in a closest pair
   * @param secondPoint index of the second position in a closest pair
   * @param robust whether all closed measurement error boxes on this grid are disjoint
   * @param aliases groups of positions sharing one tuple
   */
  public record Evaluation(
      int points,
      int distinctSignatures,
      int gapSamples,
      int aliasedPairs,
      int firstPoint,
      int secondPoint,
      boolean robust,
      List<Alias> aliases) {
    public Evaluation {
      aliases = List.copyOf(aliases);
    }
  }

  /**
   * Physical layout and pair plan selected on the training grid.
   *
   * @param model propagation and quantization model identifier
   * @param input geometry and search conditions
   * @param microphones indices in the original candidate list
   * @param pairs names of the selected readouts in tuple order
   * @param layoutsChecked number of physical layouts evaluated
   * @param pairPlansChecked number of layout and readout combinations evaluated
   * @param training evaluation on the training positions
   * @param heldOut fixed-plan evaluation on independent positions, or null for an empty grid
   */
  public record Result(
      String model,
      DelayExperiment input,
      List<Integer> microphones,
      List<String> pairs,
      long layoutsChecked,
      long pairPlansChecked,
      Evaluation training,
      Evaluation heldOut) {
    public Result {
      microphones = List.copyOf(microphones);
      pairs = List.copyOf(pairs);
    }
  }

  private record Choice(List<Integer> layout, int mask, DelayTable.Score score) {
    boolean improves(Choice best) {
      if (best == null || score.gap() != best.score.gap()) {
        return best == null || score.gap() > best.score.gap();
      }
      if (score.aliasedPairs() != best.score.aliasedPairs()) {
        return score.aliasedPairs() < best.score.aliasedPairs();
      }
      return Integer.bitCount(mask) < Integer.bitCount(best.mask);
    }
  }

  /** Maximize the minimum gap, then minimize exact alias pairs, then minimize readout count. */
  public static Result analyze(DelayExperiment input) {
    long layouts = 0;
    long plans = 0;
    long spent = 0;
    Choice best = null;
    int n = input.training().size();
    for (int layout = 0; layout < 1 << input.microphones().size(); layout++) {
      if (Integer.bitCount(layout) != input.microphonesToUse()) {
        continue;
      }
      layouts++;
      List<Integer> microphones = IntStream.of(indices(layout)).boxed().toList();
      DelayTable table = new DelayTable(input, input.training(), microphones);
      for (int mask = 0; mask < 1 << table.columns(); mask++) {
        int cost = Integer.bitCount(mask);
        if (cost <= input.pairBudget()) {
          plans++;
          spent += (long) n * (n - 1) / 2 * (1 + cost);
          if (spent > MAXIMUM_WORK) {
            throw new IllegalArgumentException(
                "Search work limit reached; reduce the grid, layouts or pair budget");
          }
          Choice candidate = new Choice(microphones, mask, table.score(indices(mask)));
          if (candidate.improves(best)) {
            best = candidate;
          }
        }
      }
    }
    if (best == null) {
      throw new IllegalStateException("Empty search");
    }
    int[] selected = indices(best.mask);
    DelayTable training = new DelayTable(input, input.training(), best.layout);
    Evaluation held = null;
    if (!input.heldOut().isEmpty()) {
      held = evaluate(input, input.heldOut(), best.layout, selected);
    }
    return new Result(
        "direct-path-rounded-tdoa-v1",
        input,
        best.layout,
        training.labels(selected),
        layouts,
        plans,
        evaluate(input, input.training(), best.layout, selected),
        held);
  }

  private static Evaluation evaluate(
      DelayExperiment input, List<Vector2> points, List<Integer> microphones, int[] selected) {
    DelayTable table = new DelayTable(input, points, microphones);
    DelayTable.Score score = table.score(selected);
    Map<List<Integer>, List<Integer>> groups =
        IntStream.range(0, points.size())
            .boxed()
            .collect(
                Collectors.groupingBy(
                    index -> table.signature(index, selected),
                    LinkedHashMap::new,
                    Collectors.toList()));
    List<Alias> aliases =
        groups.entrySet().stream()
            .filter(group -> group.getValue().size() > 1)
            .map(group -> new Alias(group.getKey(), group.getValue()))
            .toList();
    return new Evaluation(
        points.size(),
        groups.size(),
        score.gap(),
        score.aliasedPairs(),
        score.first(),
        score.second(),
        score.gap() > 2.0 * input.errorSamples(),
        aliases);
  }

  private static int[] indices(int bits) {
    return IntStream.range(0, Integer.SIZE - 1).filter(i -> ((bits >>> i) & 1) != 0).toArray();
  }

  /**
   * Export every training position and every possible pair of the selected physical microphones.
   */
  public static void exportTable(Result design, Writer writer) throws IOException {
    new DelayTable(design.input(), design.input().training(), design.microphones()).export(writer);
  }
}
