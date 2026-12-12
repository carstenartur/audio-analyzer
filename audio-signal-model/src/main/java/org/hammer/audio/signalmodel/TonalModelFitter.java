package org.hammer.audio.signalmodel;

import de.regelsuche.math.algorithms.scientific.ConditionedWaveform;
import de.regelsuche.sdk.discovery.RegelsucheDiscovery;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.hammer.audio.analysis.Fft;

/**
 * Bounded stationary-tone profile: full-rate FFT starts and public Regelsuche waveform fits.
 * Instance state belongs to one analysis worker. This profile does not claim general AM/FM
 * recovery.
 */
public final class TonalModelFitter {
  private static final double TWO_PI = 2 * Math.PI;
  private static final double SILENCE_RMS = 1e-5;
  private final SignalModelSettings settings;
  private final Fft fft;
  private int nextId = 1;

  public TonalModelFitter(SignalModelSettings settings) {
    this.settings = settings;
    fft = new Fft(settings.windowSamples());
  }

  /** Fit an entire chronological window and evaluate the previous model on only fresh samples. */
  public SignalModelSnapshot fit(
      SignalFrame frame, double[] samples, SignalModelSnapshot previous) {
    if (samples.length != settings.windowSamples()) {
      throw new IllegalArgumentException("Expected exactly one configured window");
    }
    double[] times = new double[samples.length];
    for (int i = 0; i < samples.length; i++) {
      if (!Double.isFinite(samples[i])) {
        throw new IllegalArgumentException("Signal must contain finite samples");
      }
      times[i] = i / frame.sampleRate();
    }
    double[] residual = samples.clone();
    double offset = Arrays.stream(samples).average().orElseThrow();
    for (int i = 0; i < residual.length; i++) {
      residual[i] -= offset;
    }
    double originalRms = rms(residual);
    List<ConditionedWaveform> components = new ArrayList<>();
    offset += discoverComponents(times, residual, frame.sampleRate(), originalRms, components);
    offset += refineComponents(times, residual, frame.sampleRate(), components);

    List<ToneEstimate> tones = identify(components, previous, frame.sampleRate());
    double[] model = new double[samples.length];
    Arrays.fill(model, offset);
    for (ToneEstimate tone : tones) {
      for (int i = 0; i < model.length; i++) {
        model[i] += tone.valueAt(times[i]);
      }
    }
    double prediction = freshPredictionError(frame, samples, previous);
    double relative = rms(residual) / Math.max(originalRms, SILENCE_RMS);
    String status = status(originalRms, tones, relative, prediction);
    SignalFrame finished =
        new SignalFrame(
            frame.sourceGeneration(),
            frame.firstFrameIndex(),
            frame.sampleRate(),
            frame.capturedAtNanos(),
            System.nanoTime());
    return new SignalModelSnapshot(finished, samples, model, tones, offset, status, prediction);
  }

  // The arrays and component list are owned by this fit; accepted updates replace its residual.
  private double discoverComponents(
      double[] times,
      double[] residual,
      double sampleRate,
      double originalRms,
      List<ConditionedWaveform> components) {
    double offset = 0;
    for (int i = 0; i < settings.maximumTones() && !Thread.currentThread().isInterrupted(); i++) {
      if (rms(residual) < Math.max(SILENCE_RMS, originalRms * .015)) {
        break;
      }
      double frequency = dominantFrequency(residual, sampleRate);
      if (!Double.isFinite(frequency)) {
        break;
      }
      ConditionedWaveform fitted = fitAround(frequency, sampleRate, times, residual);
      if (fitted == null
          || fitted.tone().amplitude() < Math.max(2 * SILENCE_RMS, originalRms * .025)) {
        break;
      }
      double before = rms(residual);
      double[] nextResidual = subtract(residual, times, fitted);
      if (rms(nextResidual) > before * .98) {
        break;
      }
      System.arraycopy(nextResidual, 0, residual, 0, residual.length);
      offset += fitted.offset();
      components.add(fitted);
    }

    return offset;
  }

  private double refineComponents(
      double[] times, double[] residual, double sampleRate, List<ConditionedWaveform> components) {
    double offset = 0;
    // Two bounded coordinate passes remove cross-talk between non-orthogonal finite-window tones.
    for (int pass = 0; pass < 2 && components.size() > 1; pass++) {
      for (int k = 0; k < components.size() && !Thread.currentThread().isInterrupted(); k++) {
        ConditionedWaveform old = components.get(k);
        double[] target = residual.clone();
        for (int i = 0; i < target.length; i++) {
          target[i] += old.tone().valueAt(times[i]);
        }
        ConditionedWaveform fitted =
            fitAround(old.tone().angularFrequency() / TWO_PI, sampleRate, times, target);
        if (fitted != null) {
          double[] candidateResidual = subtract(target, times, fitted);
          if (rms(candidateResidual) <= rms(residual) + 1e-12) {
            System.arraycopy(candidateResidual, 0, residual, 0, residual.length);
            offset += fitted.offset();
            components.set(k, fitted);
          }
        }
      }
    }

    return offset;
  }

  private ConditionedWaveform fitAround(
      double frequency, double sampleRate, double[] times, double[] residual) {
    double binWidth = sampleRate / samplesPerWindow();
    double low = Math.max(settings.minimumFrequencyHz(), frequency - binWidth);
    double high =
        Math.min(Math.min(settings.maximumFrequencyHz(), sampleRate * .49), frequency + binWidth);
    if (high <= low) {
      return null;
    }
    return RegelsucheDiscovery.fitWaveform(times, residual, true, TWO_PI * low, TWO_PI * high, 6)
        .orElse(null);
  }

  private int samplesPerWindow() {
    return settings.windowSamples();
  }

  private double dominantFrequency(double[] residual, double sampleRate) {
    float[] real = new float[residual.length];
    float[] imaginary = new float[residual.length];
    for (int i = 0; i < real.length; i++) {
      double window = .5 - .5 * Math.cos(TWO_PI * i / (real.length - 1));
      real[i] = (float) (residual[i] * window);
    }
    fft.forward(real, imaginary);
    int low =
        Math.max(1, (int) Math.ceil(settings.minimumFrequencyHz() * real.length / sampleRate));
    int high =
        Math.min(
            real.length / 2 - 1,
            (int) Math.floor(settings.maximumFrequencyHz() * real.length / sampleRate));
    double total = 0;
    double best = 0;
    int selected = -1;
    for (int i = low; i <= high; i++) {
      double power = (double) real[i] * real[i] + (double) imaginary[i] * imaginary[i];
      total += power;
      if (power > best) {
        best = power;
        selected = i;
      }
    }
    // A broad noise spectrum should not become an arbitrarily chosen, plausible-looking tone.
    return selected >= 0 && best >= .08 * total && best > 1e-14
        ? selected * sampleRate / real.length
        : Double.NaN;
  }

  private List<ToneEstimate> identify(
      List<ConditionedWaveform> components, SignalModelSnapshot previous, double sampleRate) {
    List<ConditionedWaveform> sorted = new ArrayList<>(components);
    sorted.sort(Comparator.comparingDouble(component -> component.tone().angularFrequency()));
    Set<Integer> usedIds = new HashSet<>();
    List<ToneEstimate> result = new ArrayList<>();
    for (ConditionedWaveform component : sorted) {
      double frequency = component.tone().angularFrequency() / TWO_PI;
      int id = -1;
      double bestDistance = Math.max(2 * sampleRate / samplesPerWindow(), frequency * .08);
      if (previous != null) {
        for (ToneEstimate old : previous.tones()) {
          double distance = Math.abs(old.frequencyHz() - frequency);
          if (!usedIds.contains(old.id()) && distance < bestDistance) {
            bestDistance = distance;
            id = old.id();
          }
        }
      }
      if (id < 0) {
        id = nextId;
        nextId++;
      }
      usedIds.add(id);
      result.add(
          new ToneEstimate(id, component.tone().amplitude(), frequency, component.tone().phase()));
    }
    result.sort(Comparator.comparingInt(ToneEstimate::id));
    return List.copyOf(result);
  }

  private static double freshPredictionError(
      SignalFrame frame, double[] samples, SignalModelSnapshot previous) {
    if (previous == null
        || previous.sourceGeneration() != frame.sourceGeneration()
        || Double.compare(previous.sampleRate(), frame.sampleRate()) != 0) {
      return Double.NaN;
    }
    long freshStart = previous.firstFrameIndex() + previous.sampleCount();
    int start = (int) Math.max(0, Math.min(samples.length, freshStart - frame.firstFrameIndex()));
    if (start == samples.length) {
      return Double.NaN;
    }
    double energy = 0;
    double error = 0;
    double mean = 0;
    for (int i = start; i < samples.length; i++) {
      mean += samples[i];
    }
    mean /= samples.length - start;
    for (int i = start; i < samples.length; i++) {
      double time = (frame.firstFrameIndex() - previous.firstFrameIndex() + i) / frame.sampleRate();
      double difference = samples[i] - previous.predict(time);
      double centered = samples[i] - mean;
      energy += centered * centered;
      error += difference * difference;
    }
    return Math.sqrt(
        error / Math.max(energy, (samples.length - start) * SILENCE_RMS * SILENCE_RMS));
  }

  private static String status(
      double originalRms, List<ToneEstimate> tones, double relative, double prediction) {
    if (originalRms < SILENCE_RMS) {
      return "Stille / Gleichanteil";
    }
    if (tones.isEmpty() || relative > .35) {
      return "Kein ausreichend gutes Tonmodell";
    }
    if (relative > .12) {
      return "Teilmodell – deutlicher Restfehler";
    }
    if (Double.isNaN(prediction)) {
      return "Angepasst – nächster Abschnitt noch ungeprüft";
    }
    return prediction <= .25 ? "Tonmodell bestätigt" : "Signal verändert – Modell neu angepasst";
  }

  private static double[] subtract(double[] source, double[] times, ConditionedWaveform model) {
    double[] result = new double[source.length];
    for (int i = 0; i < result.length; i++) {
      result[i] = source[i] - model.predict(times[i]);
    }
    return result;
  }

  private static double rms(double[] values) {
    double energy = 0;
    for (double value : values) {
      energy += value * value;
    }
    return Math.sqrt(energy / values.length);
  }
}
