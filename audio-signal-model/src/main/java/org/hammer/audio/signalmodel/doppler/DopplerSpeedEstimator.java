package org.hammer.audio.signalmodel.doppler;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Fits one already-extracted frequency ridge to a constant-source pass-by model.
 *
 * <p>No result verifies that the source tone was constant. Intrinsic pitch changes can exactly
 * mimic Doppler, even in multiple harmonics. Accepted results are therefore conditional model
 * estimates. The bounded search runs outside audio callbacks and cooperatively respects thread
 * interruption.
 */
public final class DopplerSpeedEstimator {
  public static final int MAX_OBSERVATIONS = 4_096;
  private static final int MIN_OBSERVATIONS = 24;
  private static final int SENSITIVITY_BLOCKS = 4;

  /** Conditional success or the specific reason that a speed estimate was withheld. */
  public enum Status {
    CONDITIONAL_ESTIMATE,
    INSUFFICIENT_OBSERVATIONS,
    OBSERVATION_LIMIT,
    INSUFFICIENT_PASSAGE_COVERAGE,
    UNRESOLVED_FREQUENCY_SHIFT,
    ILL_CONDITIONED_PARAMETERS,
    MODEL_MISMATCH,
    PARAMETER_AT_SEARCH_BOUNDARY,
    CANCELLED
  }

  /**
   * Acceptance settings; the defaults are demonstration limits, not field-calibrated tolerances.
   *
   * @param soundSpeedMetresPerSecond assumed propagation speed
   * @param minimumSpeedMetresPerSecond lower speed bound of the search
   * @param maximumSpeedMetresPerSecond upper subsonic speed bound of the search
   * @param maximumRmsErrorHz maximum frequency-ridge RMS residual
   * @param minimumCoverageWidths required observed extent on each side of the passage
   * @param maximumRelativeSensitivity maximum fractional spread of omission refits
   */
  public record Options(
      double soundSpeedMetresPerSecond,
      double minimumSpeedMetresPerSecond,
      double maximumSpeedMetresPerSecond,
      double maximumRmsErrorHz,
      double minimumCoverageWidths,
      double maximumRelativeSensitivity) {
    public Options {
      if (!positive(soundSpeedMetresPerSecond)
          || !positive(minimumSpeedMetresPerSecond)
          || !positive(maximumSpeedMetresPerSecond)
          || maximumSpeedMetresPerSecond <= minimumSpeedMetresPerSecond
          || maximumSpeedMetresPerSecond >= soundSpeedMetresPerSecond
          || !positive(maximumRmsErrorHz)
          || !positive(minimumCoverageWidths)
          || !positive(maximumRelativeSensitivity)) {
        throw new IllegalArgumentException("Invalid Doppler search limits");
      }
    }

    public static Options defaults() {
      return new Options(343, 1, 100, 1.5, 1.5, 0.15);
    }

    private static boolean positive(double value) {
      return Double.isFinite(value) && value > 0;
    }
  }

  /**
   * Range across time-block omission refits; this is not a statistical confidence interval.
   *
   * @param minimumMetresPerSecond smallest speed across the full and omission fits
   * @param maximumMetresPerSecond largest speed across the full and omission fits
   */
  public record SpeedRange(double minimumMetresPerSecond, double maximumMetresPerSecond) {
    public SpeedRange {
      if (!Double.isFinite(minimumMetresPerSecond)
          || !Double.isFinite(maximumMetresPerSecond)
          || minimumMetresPerSecond <= 0
          || maximumMetresPerSecond < minimumMetresPerSecond) {
        throw new IllegalArgumentException("Invalid speed sensitivity range");
      }
    }
  }

  /**
   * NaN RMS means no numerical fit was available. Coverage is measured in fitted transition widths.
   *
   * @param observationCount number of ridge points considered
   * @param rmsErrorHz frequency-ridge RMS residual, or NaN without a fit
   * @param approachCoverageWidths observed extent before closest passage
   * @param departureCoverageWidths observed extent after closest passage
   * @param sensitivityRange optional spread of chronological omission refits
   * @param evaluatedCandidates number of bounded nonlinear profiles evaluated
   */
  public record Diagnostics(
      int observationCount,
      double rmsErrorHz,
      double approachCoverageWidths,
      double departureCoverageWidths,
      Optional<SpeedRange> sensitivityRange,
      int evaluatedCandidates) {
    public Diagnostics {
      Objects.requireNonNull(sensitivityRange, "sensitivityRange");
    }
  }

  /**
   * Only a conditional estimate exposes a model; rejected fits cannot be mistaken for speeds.
   *
   * @param status conditional acceptance or reason for withholding a model
   * @param model accepted model, absent for every rejected fit
   * @param diagnostics observed residual, coverage, sensitivity and bounded work
   */
  public record Result(Status status, Optional<DopplerPassByModel> model, Diagnostics diagnostics) {
    public Result {
      Objects.requireNonNull(status, "status");
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(diagnostics, "diagnostics");
      if ((status == Status.CONDITIONAL_ESTIMATE) != model.isPresent()) {
        throw new IllegalArgumentException("Only conditional estimates may expose a speed model");
      }
    }
  }

  public Result estimate(List<FrequencyObservation> observations) {
    return estimate(observations, Options.defaults());
  }

  /** Observations must have strictly increasing finite receive times and positive frequencies. */
  public Result estimate(List<FrequencyObservation> observations, Options options) {
    Objects.requireNonNull(observations, "observations");
    Objects.requireNonNull(options, "options");
    if (observations.size() < MIN_OBSERVATIONS) {
      return empty(Status.INSUFFICIENT_OBSERVATIONS, observations.size(), 0);
    }
    if (observations.size() > MAX_OBSERVATIONS) {
      return empty(Status.OBSERVATION_LIMIT, observations.size(), 0);
    }
    List<FrequencyObservation> points = List.copyOf(observations);
    validateTimes(points);
    DopplerCurveFit.Work work = new DopplerCurveFit.Work();
    Optional<DopplerCurveFit.Fit> fit = DopplerCurveFit.search(points, options, work);
    if (Thread.currentThread().isInterrupted()) {
      return empty(Status.CANCELLED, points.size(), work.evaluations());
    }
    if (fit.isEmpty()) {
      return empty(Status.UNRESOLVED_FREQUENCY_SHIFT, points.size(), work.evaluations());
    }
    return assess(points, options, fit.orElseThrow(), work);
  }

  private Result assess(
      List<FrequencyObservation> points,
      Options options,
      DopplerCurveFit.Fit fit,
      DopplerCurveFit.Work work) {
    double rms = Math.sqrt(fit.error() / points.size());
    double approach = (fit.passageTime() - points.getFirst().timeSeconds()) / fit.width();
    double departure = (points.getLast().timeSeconds() - fit.passageTime()) / fit.width();
    Diagnostics diagnostics =
        new Diagnostics(
            points.size(), rms, approach, departure, Optional.empty(), work.evaluations());
    Status rejection = rejection(points, options, fit, diagnostics);
    if (rejection != null) {
      return new Result(rejection, Optional.empty(), diagnostics);
    }
    Optional<SpeedRange> range = sensitivity(points, options, fit, work);
    diagnostics =
        new Diagnostics(points.size(), rms, approach, departure, range, work.evaluations());
    if (Thread.currentThread().isInterrupted()) {
      return new Result(Status.CANCELLED, Optional.empty(), diagnostics);
    }
    double speed = fit.beta() * options.soundSpeedMetresPerSecond();
    if (range.isEmpty()
        || (range.orElseThrow().maximumMetresPerSecond()
                    - range.orElseThrow().minimumMetresPerSecond())
                / speed
            > options.maximumRelativeSensitivity()) {
      return new Result(Status.ILL_CONDITIONED_PARAMETERS, Optional.empty(), diagnostics);
    }
    return new Result(
        Status.CONDITIONAL_ESTIMATE,
        Optional.of(fit.model(options.soundSpeedMetresPerSecond())),
        diagnostics);
  }

  private static Status rejection(
      List<FrequencyObservation> points,
      Options options,
      DopplerCurveFit.Fit fit,
      Diagnostics diagnostics) {
    if (diagnostics.approachCoverageWidths() < options.minimumCoverageWidths()
        || diagnostics.departureCoverageWidths() < options.minimumCoverageWidths()) {
      return Status.INSUFFICIENT_PASSAGE_COVERAGE;
    }
    if (diagnostics.rmsErrorHz() > options.maximumRmsErrorHz()) {
      return Status.MODEL_MISMATCH;
    }
    if (2 * fit.shiftHz() <= Math.max(0.01, 6 * diagnostics.rmsErrorHz())) {
      return Status.UNRESOLVED_FREQUENCY_SHIFT;
    }
    // A fitted S-curve must explain curvature that a mere pitch ramp does not.
    if (fit.error() >= 0.5 * linearError(points)) {
      return Status.MODEL_MISMATCH;
    }
    double speed = fit.beta() * options.soundSpeedMetresPerSecond();
    if (speed <= options.minimumSpeedMetresPerSecond() * 1.0001
        || speed >= options.maximumSpeedMetresPerSecond() * 0.9999) {
      return Status.PARAMETER_AT_SEARCH_BOUNDARY;
    }
    double gap = Double.POSITIVE_INFINITY;
    for (int i = 1; i < points.size(); i++) {
      gap = Math.min(gap, points.get(i).timeSeconds() - points.get(i - 1).timeSeconds());
    }
    double span = points.getLast().timeSeconds() - points.getFirst().timeSeconds();
    if (fit.width() <= Math.max(span / 100, 2 * gap) * 1.0001) {
      return Status.PARAMETER_AT_SEARCH_BOUNDARY;
    }
    return null;
  }

  private static Optional<SpeedRange> sensitivity(
      List<FrequencyObservation> points,
      Options options,
      DopplerCurveFit.Fit fit,
      DopplerCurveFit.Work work) {
    double minimum = fit.beta() * options.soundSpeedMetresPerSecond();
    double maximum = minimum;
    for (int block = 0; block < SENSITIVITY_BLOCKS; block++) {
      List<FrequencyObservation> retained = new ArrayList<>();
      for (int i = 0; i < points.size(); i++) {
        if (i * SENSITIVITY_BLOCKS / points.size() != block) {
          retained.add(points.get(i));
        }
      }
      Optional<DopplerCurveFit.Fit> next = DopplerCurveFit.search(retained, options, work);
      if (next.isEmpty()) {
        return Optional.empty();
      }
      double speed = next.orElseThrow().beta() * options.soundSpeedMetresPerSecond();
      minimum = Math.min(minimum, speed);
      maximum = Math.max(maximum, speed);
    }
    return Optional.of(new SpeedRange(minimum, maximum));
  }

  private static double linearError(List<FrequencyObservation> points) {
    double origin = points.getFirst().timeSeconds();
    double meanTime = 0;
    double meanFrequency = 0;
    for (int i = 0; i < points.size(); i++) {
      meanTime += (points.get(i).timeSeconds() - origin - meanTime) / (i + 1);
      meanFrequency += (points.get(i).frequencyHz() - meanFrequency) / (i + 1);
    }
    double variance = 0;
    double covariance = 0;
    for (FrequencyObservation point : points) {
      double delta = point.timeSeconds() - origin - meanTime;
      variance += delta * delta;
      covariance += delta * (point.frequencyHz() - meanFrequency);
    }
    double slope = covariance / variance;
    double error = 0;
    for (FrequencyObservation point : points) {
      double residual =
          point.frequencyHz() - meanFrequency - slope * (point.timeSeconds() - origin - meanTime);
      error += residual * residual;
    }
    return error;
  }

  private static void validateTimes(List<FrequencyObservation> observations) {
    for (int i = 1; i < observations.size(); i++) {
      if (observations.get(i).timeSeconds() <= observations.get(i - 1).timeSeconds()) {
        throw new IllegalArgumentException("Frequency observations need strictly increasing times");
      }
    }
    if (!Double.isFinite(
        observations.getLast().timeSeconds() - observations.getFirst().timeSeconds())) {
      throw new IllegalArgumentException("Observation time span is not representable");
    }
  }

  private static Result empty(Status status, int count, int work) {
    return new Result(
        status, Optional.empty(), new Diagnostics(count, Double.NaN, 0, 0, Optional.empty(), work));
  }
}
