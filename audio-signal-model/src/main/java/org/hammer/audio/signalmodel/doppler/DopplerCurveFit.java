package org.hammer.audio.signalmodel.doppler;

import java.util.List;
import java.util.Optional;

/** Bounded variable projection: only passage time and log transition width are nonlinear. */
final class DopplerCurveFit {
  private static final int GRID_INTERVALS = 24;
  private static final int REFINEMENT_ROUNDS = 80;

  private DopplerCurveFit() {
    // Stateless bounded numerical fitting helpers.
  }

  record Fit(double passageTime, double width, double centreHz, double shiftHz, double error) {
    double beta() {
      return shiftHz / centreHz;
    }

    DopplerPassByModel model(double soundSpeed) {
      double beta = beta();
      double speed = soundSpeed * beta;
      return new DopplerPassByModel(
          speed,
          speed * width / Math.sqrt(1 - beta * beta),
          passageTime,
          centreHz * (1 - beta * beta),
          soundSpeed);
    }
  }

  static final class Work {
    private int candidateEvaluations;

    int evaluations() {
      return candidateEvaluations;
    }
  }

  static Optional<Fit> search(
      List<FrequencyObservation> observations, DopplerSpeedEstimator.Options options, Work work) {
    Search search = new Search(observations, options, work);
    Fit best = search.coarse();
    if (best == null || Thread.currentThread().isInterrupted()) {
      return Optional.empty();
    }
    best = search.refine(best);
    return Thread.currentThread().isInterrupted() ? Optional.empty() : Optional.of(best);
  }

  private static final class Search {
    private final List<FrequencyObservation> observations;
    private final DopplerSpeedEstimator.Options options;
    private final Work work;
    private final double origin;
    private final double span;
    private final double minimumWidth;

    Search(
        List<FrequencyObservation> observations, DopplerSpeedEstimator.Options options, Work work) {
      this.observations = observations;
      this.options = options;
      this.work = work;
      origin = observations.getFirst().timeSeconds();
      span = observations.getLast().timeSeconds() - origin;
      double gap = Double.POSITIVE_INFINITY;
      for (int i = 1; i < observations.size(); i++) {
        gap =
            Math.min(
                gap, observations.get(i).timeSeconds() - observations.get(i - 1).timeSeconds());
      }
      minimumWidth = Math.max(span / 100, 2 * gap);
    }

    Fit coarse() {
      Fit best = null;
      double logWidthRange = Math.log(span / minimumWidth);
      for (int t = 0; t <= GRID_INTERVALS; t++) {
        if (Thread.currentThread().isInterrupted()) {
          return null;
        }
        for (int w = 0; w <= GRID_INTERVALS; w++) {
          double time = span * t / GRID_INTERVALS;
          double width = minimumWidth * Math.exp(logWidthRange * w / GRID_INTERVALS);
          best = better(best, profile(time, width));
        }
      }
      return best;
    }

    Fit refine(Fit initial) {
      Fit best = initial;
      double timeStep = span / GRID_INTERVALS;
      double logStep = Math.log(span / minimumWidth) / GRID_INTERVALS;
      for (int round = 0; round < REFINEMENT_ROUNDS; round++) {
        if (Thread.currentThread().isInterrupted()) {
          return best;
        }
        Fit next = neighbors(best, timeStep, logStep);
        if (next.error() >= best.error()) {
          timeStep *= 0.5;
          logStep *= 0.5;
        } else {
          best = next;
        }
      }
      return best;
    }

    private Fit neighbors(Fit best, double timeStep, double logStep) {
      Fit next = best;
      for (int t = -1; t <= 1; t++) {
        for (int w = -1; w <= 1; w++) {
          if (t != 0 || w != 0) {
            double time = best.passageTime() - origin + t * timeStep;
            double width = best.width() * Math.exp(w * logStep);
            if (time >= 0 && time <= span && width >= minimumWidth && width <= span) {
              next = better(next, profile(time, width));
            }
          }
        }
      }
      return next;
    }

    private Fit profile(double time, double width) {
      work.candidateEvaluations++;
      double meanShape = 0;
      double meanFrequency = 0;
      int count = 0;
      for (FrequencyObservation point : observations) {
        count++;
        meanShape += (shape(point.timeSeconds() - origin - time, width) - meanShape) / count;
        meanFrequency += (point.frequencyHz() - meanFrequency) / count;
      }
      double shapeVariance = 0;
      double covariance = 0;
      for (FrequencyObservation point : observations) {
        double delta = shape(point.timeSeconds() - origin - time, width) - meanShape;
        shapeVariance += delta * delta;
        covariance += delta * (point.frequencyHz() - meanFrequency);
      }
      if (shapeVariance < observations.size() * 1.0e-12) {
        return null;
      }
      double shift = -covariance / shapeVariance;
      double centre = meanFrequency + shift * meanShape;
      double speed = options.soundSpeedMetresPerSecond() * shift / centre;
      if (!Double.isFinite(speed)
          || centre <= 0
          || speed < options.minimumSpeedMetresPerSecond()
          || speed > options.maximumSpeedMetresPerSecond()) {
        return null;
      }
      double error = 0;
      for (FrequencyObservation point : observations) {
        double predicted = centre - shift * shape(point.timeSeconds() - origin - time, width);
        double residual = point.frequencyHz() - predicted;
        error += residual * residual;
      }
      return Double.isFinite(error) ? new Fit(origin + time, width, centre, shift, error) : null;
    }
  }

  private static double shape(double offset, double width) {
    return offset / Math.hypot(offset, width);
  }

  private static Fit better(Fit first, Fit second) {
    return second != null && (first == null || second.error() < first.error()) ? second : first;
  }
}
