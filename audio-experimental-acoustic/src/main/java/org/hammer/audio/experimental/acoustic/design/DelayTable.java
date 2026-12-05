package org.hammer.audio.experimental.acoustic.design;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import org.hammer.audio.geometry.Vector2;

/** Rounds the difference of direct-path propagation distances once, after conversion to samples. */
final class DelayTable {
  private final List<Pair> pairs;
  private final int[][] readings;

  /** Indices refer to candidate microphones, in increasing order. */
  record Pair(int a, int b) {
    String label() {
      return "m" + a + "-m" + b;
    }
  }

  record Score(int gap, int aliasedPairs, int first, int second) {
    // The first two indices realizing the minimum are retained as a witness.
  }

  DelayTable(DelayExperiment input, List<Vector2> points, List<Integer> microphones) {
    List<Pair> columns = new ArrayList<>();
    for (int a : microphones) {
      for (int b : microphones) {
        if (a < b) {
          columns.add(new Pair(a, b));
        }
      }
    }
    pairs = List.copyOf(columns);
    readings = new int[points.size()][pairs.size()];
    for (int i = 0; i < points.size(); i++) {
      for (int c = 0; c < pairs.size(); c++) {
        Pair pair = pairs.get(c);
        double first = points.get(i).distanceTo(input.microphones().get(pair.a()));
        double second = points.get(i).distanceTo(input.microphones().get(pair.b()));
        double delay = (first - second) * input.sampleRateHz() / input.speedMetersPerSecond();
        if (!Double.isFinite(delay) || Math.abs(delay) >= Integer.MAX_VALUE / 2) {
          throw new IllegalArgumentException("Delay out of supported integer range");
        }
        readings[i][c] = (int) Math.round(delay);
      }
    }
  }

  int columns() {
    return pairs.size();
  }

  List<String> labels(int[] columns) {
    List<String> names = new ArrayList<>();
    for (int column : columns) {
      Pair pair = pairs.get(column);
      names.add(pair.label());
    }
    return List.copyOf(names);
  }

  List<Integer> signature(int row, int[] columns) {
    List<Integer> values = new ArrayList<>();
    for (int column : columns) {
      values.add(readings[row][column]);
    }
    return List.copyOf(values);
  }

  Score score(int[] columns) {
    int minimum = Integer.MAX_VALUE;
    int aliases = 0;
    int first = 0;
    int second = 1;
    for (int a = 0; a < readings.length; a++) {
      for (int b = a + 1; b < readings.length; b++) {
        int gap = 0;
        for (int column : columns) {
          gap = Math.max(gap, Math.abs(readings[a][column] - readings[b][column]));
        }
        if (gap == 0) {
          aliases++;
        }
        if (gap < minimum) {
          minimum = gap;
          first = a;
          second = b;
        }
      }
    }
    return new Score(minimum, aliases, first, second);
  }

  /**
   * All available unit-cost pairs are exported, so the independent search can also reject cheaper
   * alternatives.
   */
  void export(Writer destination) throws IOException {
    destination.write("id\tclass\tbaseline");
    for (Pair p : pairs) {
      destination.write('\t');
      destination.write(p.label());
    }
    destination.write('\n');
    for (int i = 0; i < readings.length; i++) {
      destination.write("p" + i + "\tp" + i + "\t");
      for (int delay : readings[i]) {
        destination.write('\t');
        destination.write(Integer.toString(delay));
      }
      destination.write('\n');
    }
  }
}
