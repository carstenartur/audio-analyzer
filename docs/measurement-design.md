# Acoustic measurement design

Use the unclassified desktop jar from the README build instructions. The measurement commands run headlessly.

## Reproduce a microphone layout search

```bash
java -jar "$DESKTOP_JAR" --measurement tdoa default compact.tsv > compact.json
java -jar "$DESKTOP_JAR" --measurement tdoa perimeter perimeter.tsv > perimeter.json
java -jar "$DESKTOP_JAR" --measurement tdoa-example perimeter > geometry.json
java -jar "$DESKTOP_JAR" --measurement tdoa geometry.json custom.tsv > result.json
```

The default profile reads the microphone coordinates, room size, rate and speed from the project's single-source simulation. Both profiles train on an inclusive 9 by 9 grid in the 3 by 2 metre room, and evaluate exactly the chosen microphones and pairs on a disjoint 8 by 8 grid of cell centres. The perimeter profile places four microphones among eight sites inset by 15 cm and allows two pair readouts. Edit the example JSON to supply measured microphone positions, a custom pair budget, sample rate, wave speed, absolute error bound or either grid. An empty held-out grid skips that evaluation.

The direct-path model rounds each signed path-length difference once, after multiplying by the sample rate and dividing by wave speed. For each pair of target points the separation is the largest absolute difference among the selected readouts. Search maximizes the smallest such separation, then minimizes exact collisions between target pairs and finally uses the fewest readouts. Each readout costs one. The search rejects requests above its work limit. The JSON report identifies the chosen microphones and pairs, all equal-signature groups and a closest pair of points by zero-based input indices. For independent additive errors bounded by `errorSamples` per reading, all listed points remain distinguishable precisely when `gapSamples > 2 * errorSamples`. A discrete-grid guarantee depends on that propagation and error model. Reflections, estimated channel lags, calibration error and continuous positions require measurements of their own.

The acoustic plugin computes the physical layouts and quantized delays. For each layout it passes that integer table to the Java 25 Regelsuche Optimization SDK (`MeasurementPlanning.selectColumns`) bundled in the desktop distribution. The SDK ranks pair subsets, breaks ties and scores the held-out measurements. The desktop needs no separate Regelsuche installation.

The optional UTF-8 TSV provides every training point and every candidate pair for the chosen physical array. Columns start with `id`, `class`, and `baseline`, followed by one integer column per pair. Each point has a separate class and all points share an empty baseline. The Regelsuche measurement table command can rescore these candidate readouts for its own cost and error limits.

## Paired audio and optical event markers

```bash
java -jar "$DESKTOP_JAR" --measurement tone-write 01_10 event.wav
java -jar "$DESKTOP_JAR" --measurement tone-read event.wav
```

Use the binary word supplied for the audio channel by the shared codebook. Each 100 ms slot contains 60 ms of a 1 kHz (0) or 2 kHz (1) tone between 20 ms silence guards. An underscore deliberately silences one slot for a deletion trial. Both bits are active tones. The reader expects signed little-endian mono PCM16 at 16 kHz and whole slots aligned to the first sample. It reports `0110` for the example. A slot below 100 PCM units RMS or below 75 percent energy in one tone is dropped. Pass the resulting ordered binary trace and the corresponding optical trace to the shared event decoder. This experiment assumes known timing, and experimental substitutions, clock drift and insertions require separate evaluation.
