package org.hammer.audio.signalmodel.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.hammer.audio.signalmodel.SignalModelSnapshot;
import org.hammer.audio.signalmodel.ToneEstimate;
import org.hammer.audio.signalmodel.doppler.FrequencyObservation;

/** Bounded recording of a single tracked tone; never silently switches sources or harmonics. */
final class DopplerObservationCollector {

  private static final int LIMIT = 2048;
  private final List<FrequencyObservation> observations = new ArrayList<>();
  private final ReentrantLock stateLock = new ReentrantLock();
  private boolean collecting;
  private boolean invalid;
  private long generation = -1;
  private long previousFrame = -1;
  private double sampleRate;
  private double firstTime;
  private int toneId;
  private int rejected;
  private String message = "Bereit. Annäherung und Entfernung vollständig aufnehmen.";

  record State(
      boolean collecting,
      boolean invalid,
      int toneId,
      int rejected,
      String message,
      List<FrequencyObservation> observations) {
    State {
      observations = List.copyOf(observations);
    }
  }

  void start() {
    stateLock.lock();
    try {
      resetState("Aufnahme läuft. Auf einen geeigneten Ton warten …");
      collecting = true;
    } finally {
      stateLock.unlock();
    }
  }

  void stop() {
    stateLock.lock();
    try {
      collecting = false;
      if (!invalid) {
        message = "Aufnahme beendet. Nur bei konstantem Quellton als Doppler auswerten.";
      }
    } finally {
      stateLock.unlock();
    }
  }

  void reset(String reason) {
    stateLock.lock();
    try {
      resetState(reason);
    } finally {
      stateLock.unlock();
    }
  }

  private void resetState(String reason) {
    collecting = false;
    invalid = false;
    generation = -1;
    previousFrame = -1;
    toneId = 0;
    rejected = 0;
    observations.clear();
    message = reason;
  }

  void accept(SignalModelSnapshot snapshot) {
    stateLock.lock();
    try {
      acceptLocked(snapshot);
    } finally {
      stateLock.unlock();
    }
  }

  private void acceptLocked(SignalModelSnapshot snapshot) {
    if (!collecting) {
      return;
    }
    if (generation >= 0
        && (generation != snapshot.sourceGeneration()
            || Double.compare(sampleRate, snapshot.sampleRate()) != 0)) {
      invalidate("Quelle oder Abtastrate geändert. Aufnahme verworfen; erneut beginnen.");
      return;
    }
    if (previousFrame >= 0 && snapshot.firstFrameIndex() <= previousFrame) {
      return;
    }
    if (previousFrame >= 0
        && snapshot.firstFrameIndex() - previousFrame > snapshot.sampleCount() * 4L) {
      invalidate("Zeitlücke in der Tonspur. Aufnahme verworfen; erneut beginnen.");
      return;
    }
    if (snapshot.relativeError() > 0.35 || snapshot.signalRms() < 1e-5) {
      rejected++;
      message = "Unzureichendes Signalmodell; dieses Fenster wurde ausgelassen.";
      return;
    }
    int selectedToneId = toneId;
    Optional<ToneEstimate> tone =
        selectedToneId == 0
            ? snapshot.tones().stream().max(Comparator.comparingDouble(ToneEstimate::amplitude))
            : snapshot.tones().stream()
                .filter(candidate -> candidate.id() == selectedToneId)
                .findFirst();
    if (tone.isEmpty()) {
      if (toneId != 0) {
        invalidate(
            "Verfolgter Ton verloren. Kein Wechsel auf einen anderen Oberton; erneut beginnen.");
      }
      return;
    }
    if (snapshot.residualRms() > 0.35 * tone.orElseThrow().amplitude() / Math.sqrt(2)) {
      rejected++;
      message = "Tonanteil zu schwach gegenüber der Differenz; dieses Fenster wurde ausgelassen.";
      return;
    }
    double midpoint =
        (snapshot.firstFrameIndex() + (snapshot.sampleCount() - 1) * 0.5) / snapshot.sampleRate();
    if (toneId == 0) {
      generation = snapshot.sourceGeneration();
      sampleRate = snapshot.sampleRate();
      firstTime = midpoint;
      toneId = tone.orElseThrow().id();
    }
    observations.add(
        new FrequencyObservation(midpoint - firstTime, tone.orElseThrow().frequencyHz()));
    previousFrame = snapshot.firstFrameIndex();
    message = "Ton " + toneId + " wird verfolgt. Erst nach vollständiger Vorbeifahrt auswerten.";
    if (observations.size() >= LIMIT) {
      collecting = false;
      message = "Aufnahmelimit erreicht. Gesammelte Tonspur kann ausgewertet werden.";
    }
  }

  State state() {
    stateLock.lock();
    try {
      return new State(collecting, invalid, toneId, rejected, message, observations);
    } finally {
      stateLock.unlock();
    }
  }

  private void invalidate(String reason) {
    observations.clear();
    collecting = false;
    invalid = true;
    message = reason;
  }
}
